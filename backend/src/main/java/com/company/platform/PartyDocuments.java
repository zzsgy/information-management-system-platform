package com.company.platform;

import jakarta.servlet.http.HttpServletRequest;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.io.*;
import java.util.*;

/** 支部组织资料和公开文件阅读页。照片与附件不进入公共静态目录。 */
@RestController
@RequestMapping("/api/v1/office")
public class PartyDocuments {
    private final Sql db;
    private final IdentityService identity;
    private final Audit audit;

    /** 与行政党建台账共用平台会话、数据库和审计。 */
    public PartyDocuments(Sql db, IdentityService identity, Audit audit) {
        this.db=db; this.identity=identity; this.audit=audit;
    }

    /** 本项使用者查看概况及按组织顺序排列的职位，不联查个人名册。 */
    @GetMapping("/branch")
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Object branch(HttpServletRequest request) {
        boolean manager=OfficeArea.PARTY_BRANCH.access(OfficeWorkController.actor(request));
        var result=db.required("SELECT name,summary,version FROM portal.party_branch WHERE id=1");
        result.put("officers",db.rows("""
                SELECT o.position,o.name,o.duty,o.group_name AS team,o.photo IS NOT NULL AS photo,CASE WHEN ? THEN o.member_id END AS "memberId"
                FROM portal.party_officer o ORDER BY o.position
                """,manager));
        return ApiController.envelope("OK","读取成功",result,ApiController.requestId(request));
    }

    /** 旧版本的照片链接不能指向调整顺序后的其他人。 */
    @GetMapping("/branch/{version}/photos/{position}")
    public ResponseEntity<byte[]> photo(@PathVariable int version,@PathVariable int position,HttpServletRequest request) {
        OfficeArea.PARTY_BRANCH.access(OfficeWorkController.actor(request));
        return image(db.required("""
                SELECT media_type,photo AS pixels FROM portal.party_officer
                WHERE position=? AND photo IS NOT NULL AND EXISTS(SELECT 1 FROM portal.party_branch WHERE version=?)
                """,position,version));
    }

    /** 管理者整体保存支委结构。原照片按旧位置复用，新图片重编码，版本过期或任一照片无效则全部回滚。 */
    @PutMapping("/branch")
    @Transactional
    public Object update(@RequestBody Map<String,Object> body,HttpServletRequest request) {
        Actor actor=OfficeWorkController.actor(request);
        if (!OfficeArea.PARTY_BRANCH.access(actor)) throw ApiFault.denied();
        identity.lockActor(actor);
        Inputs.only(body,"version","name","summary","officers");
        int version=Inputs.integer(body.get("version"),0,1,Integer.MAX_VALUE);
        if (db.update("UPDATE portal.party_branch SET name=?,summary=?,version=version+1 WHERE id=1 AND version=?",
                Inputs.text(body,"name",100),Inputs.text(body,"summary",6000),version)!=1)
            throw ApiFault.conflict("组织架构已更新，请刷新后重新编辑");
        var previous=db.rows("SELECT media_type,photo FROM portal.party_officer ORDER BY position");
        db.update("DELETE FROM portal.party_officer");
        int order=0;
        for (var member:Inputs.objects(body.get("officers"),30)) {
            Inputs.only(member,"name","duty","team","photo","position","memberId");
            UUID memberId=Inputs.nullableUuid(member.get("memberId"));
            String name=Inputs.text(member,"name",64);
            if(memberId!=null) {
                var official=db.required("""
                    SELECT u.name FROM portal.party_member m JOIN iam.user_account u ON m.user_id=u.id WHERE m.id=? AND m.stage='MEMBER' AND m.removed_at IS NULL FOR SHARE OF m
                    """,memberId);
                if(!name.equals(official.get("name"))) throw ApiFault.invalid("党员姓名已变化，请重新选取");
            }
            byte[] pixels=null;
            String type=null;
            if (member.containsKey("photo")) {
                var image=InlineImages.decode(Inputs.text(member,"photo",2796204));
                pixels=image.bytes();
                type=image.mediaType();
            } else if (member.get("position")!=null) {
                var old=previous.get(Inputs.integer(member.get("position"),0,1,previous.size())-1);
                pixels=(byte[])old.get("photo");
                type=(String)old.get("media_type");
            }
            db.update("INSERT INTO portal.party_officer(position,name,duty,group_name,media_type,photo,member_id) VALUES(?,?,?,?,?,?,?)",
                    ++order,name,Inputs.text(member,"duty",80),Inputs.text(member,"team",80),type,pixels,memberId);
        }
        UUID trace=ApiController.requestId(request);
        audit.event(actor.userId(),"PLATFORM","PARTY_BRANCH",ApiController.COLLECTION,"PARTY_BRANCH_EDIT","SUCCEEDED",trace);
        return ApiController.envelope("OK","保存成功",Sql.map("version",version+1),trace);
    }

    /** 读取时重新核对发布状态及权限，撤回后原链接同样失效。 */
    @GetMapping("/briefs/{id}/pages/{page}")
    public ResponseEntity<byte[]> page(@PathVariable UUID id,@PathVariable int page,
            @RequestParam(defaultValue="attachment") String slot,HttpServletRequest request) {
        Inputs.choice(slot,"attachment","stamp","inline");
        boolean manager=OfficeArea.PARTY_BRIEF.access(OfficeWorkController.actor(request));
        return image(db.required("""
                SELECT p.media_type,p.pixels FROM portal.party_page p JOIN portal.party_brief b ON b.id=p.brief_id
                WHERE b.id=? AND p.page_no=? AND p.slot=? AND (b.state='PUBLISHED' OR ?)
                """,id,page,slot,manager));
    }

    /** 只返回服务端生成的图片，禁用共享缓存。 */
    private ResponseEntity<byte[]> image(Map<String,Object> row) {
        return ResponseEntity.ok().header("Content-Type",(String)row.get("media_type"))
                .header("Cache-Control","private, no-store").body((byte[])row.get("pixels"));
    }

    /** 按编号打开编辑页和阅读页。草稿或撤回件只允许本项管理人员读取，普通读者收到 404。 */
    @GetMapping("/briefs/{id}")
    public Object detail(@PathVariable UUID id,HttpServletRequest request){
        boolean manager=OfficeArea.PARTY_BRIEF.access(OfficeWorkController.actor(request));
        var row=db.required("""
            SELECT b.id,b.title,b.content,b.kind,b.state,b.version,b.formats::text AS formats,
                   (SELECT count(*) FROM portal.party_page WHERE brief_id=b.id AND slot='attachment') AS pages,
                   (SELECT count(*) FROM portal.party_page WHERE brief_id=b.id AND slot='stamp') AS stamps,
                   ARRAY(SELECT text_offset FROM portal.party_page WHERE brief_id=b.id AND slot='inline' ORDER BY page_no) AS offsets
            FROM portal.party_brief b WHERE b.id=? AND (? OR b.state='PUBLISHED')
            """,id,manager);
        row.put("formats",Crypto.JSON.readTree((String)row.get("formats")));
        return ApiController.envelope("OK","读取成功",row,ApiController.requestId(request));
    }

    /** 仅存样式白名单，不接收 HTML、任意 CSS 或 URL。每幅图片与段尾各占一个编辑位置。 */
    static String formats(Map<String,Object> body){
        if(!body.containsKey("formats"))return "[]";
        var runs=Inputs.objects(body.get("formats"),4000);
        int end=content(body).length()+1+(body.containsKey("images")?Inputs.objects(body.get("images"),6).size():0);
        int last=0;
        for(var run:runs){
            Inputs.only(run,"from","to","styles");
            if(!(run.get("from") instanceof Integer from) || !(run.get("to") instanceof Integer to)
                    || from<last || to<=from || to>end || !(run.get("styles") instanceof Map<?,?> styles) || styles.isEmpty())
                throw ApiFault.invalid("正文排版范围无效");
            last=to;
            for(var entry:styles.entrySet()){
                Object value=entry.getValue();
                boolean valid=switch(entry.getKey().toString()){
                    case "bold","italic","underline","strike","blockquote" -> Boolean.TRUE.equals(value);
                    case "font" -> value instanceof String s && Set.of("noto-sans","noto-serif","wenkai",
                            "fz-title","fangsong-gb","simhei","kaiti-gb","times-new","simsun","puhui").contains(s);
                    case "size" -> value instanceof String s && s.matches("(12|14|16|18|20|22|24|28|32|36|42|48)px");
                    case "color","background" -> value instanceof String s && s.matches("#[a-fA-F0-9]{6}");
                    case "header" -> value instanceof Integer i && i>=1 && i<=4;
                    case "indent" -> value instanceof Integer i && i>=1 && i<=8;
                    case "align" -> value instanceof String s && Set.of("center","right","justify").contains(s);
                    case "list" -> "ordered".equals(value)||"bullet".equals(value);
                    case "script" -> "super".equals(value)||"sub".equals(value);
                    default -> false;
                };
                if(!valid)throw ApiFault.invalid("包含不支持的文字样式，请清除格式后重试");
            }
        }
        String json=Crypto.json(runs);
        if(json.length()>512000)throw ApiFault.invalid("格式过多，请简化后重试");
        return json;
    }

    /** 兼容旧版简报请求。 */
    static String kind(Map<String,Object> body,String fallback) {
        return Inputs.choice(body.getOrDefault("kind",fallback),"SUPERIOR","BRANCH","NOTICE","BRIEF");
    }

    /** 仅有盖章正文或插图时允许文本为空。正文按原样存储，以便与浏览器的 UTF-16 光标偏移一致。 */
    static String content(Map<String,Object> body) {
        if (!(body.get("content") instanceof String content) || content.length()>20000)
            throw ApiFault.invalid("正文最多 20000 字");
        return content;
    }

    /** 同一事务分别保存插图、盖章文件和普通附件，旧接口不传文件则保留。 */
    static void replacePages(Sql db,UUID id,Map<String,Object> body) {
        String content=content(body);
        if(body.containsKey("images")) {
            var images=Inputs.objects(body.get("images"),6);
            var old=db.rows("SELECT media_type,pixels FROM portal.party_page WHERE brief_id=? AND slot='inline' ORDER BY page_no",id);
            db.update("DELETE FROM portal.party_page WHERE brief_id=? AND slot='inline'",id);
            int page=0,last=0;
            for(var entry:images) {
                Inputs.only(entry,"offset","page","data");
                int offset=Inputs.integer(entry.get("offset"),-1,0,content.length());
                if(offset<last || (offset<content.length() && Character.isLowSurrogate(content.charAt(offset))))
                    throw ApiFault.invalid("请检查插图位置");
                last=offset;
                InlineImages.Image image;
                if(entry.containsKey("page")){
                    int index=Inputs.integer(entry.get("page"),0,1,old.size());
                    if(index<1 || entry.containsKey("data")) throw ApiFault.invalid("插图引用无效");
                    var orig=old.get(index-1);
                    image=new InlineImages.Image((String)orig.get("media_type"),(byte[])orig.get("pixels"));
                } else image=InlineImages.decode(Inputs.text(entry,"data",2796204));
                db.update("INSERT INTO portal.party_page(brief_id,slot,page_no,media_type,pixels,text_offset) VALUES(?,'inline',?,?,?,?)",
                    id,++page,image.mediaType(),image.bytes(),offset);
            }
        } else if(db.count("SELECT count(*) FROM portal.party_page WHERE brief_id=? AND slot='inline'",id)>0)
            throw ApiFault.invalid("请刷新页面后编辑带插图的文件");
        if(body.containsKey("file")) document(db,id,body,"file","attachment");
        if(body.containsKey("stamp")) document(db,id,body,"stamp","stamp");
        if(content.isBlank() && db.count("SELECT count(*) FROM portal.party_page WHERE brief_id=? AND slot<>'attachment'",id)==0)
            throw ApiFault.invalid("请填写正文、插入图片或上传盖章文件");
    }

    /** 两种文件共用受控渲染流程，显式空值移除本栏，失败回滚原页。 */
    private static void document(Sql db,UUID id,Map<String,Object> body,String key,String slot) {
        db.update("DELETE FROM portal.party_page WHERE brief_id=? AND slot=?",id,slot);
        if (body.get(key)==null) return;
        String data=Inputs.text(body,key,11184812);
        if (!data.startsWith("JVBERi0")) {
            var image=InlineImages.decode(data);
            db.update("INSERT INTO portal.party_page(brief_id,slot,page_no,media_type,pixels) VALUES(?,?,?,?,?)",id,slot,1,image.mediaType(),image.bytes());
            return;
        }
        try {
            byte[] bytes=Base64.getDecoder().decode(data);
            if (bytes.length>8388608) throw ApiFault.invalid("PDF 超过 8 MB");
            try (var document=Loader.loadPDF(bytes)) {
                if (document.isEncrypted() || document.getNumberOfPages()<1 || document.getNumberOfPages()>20)
                    throw ApiFault.invalid("仅支持未加密且不超过 20 页的 PDF");
                var renderer=new PDFRenderer(document);
                renderer.setSubsamplingAllowed(true);
                int total=0;
                for (int i=0;i<document.getNumberOfPages();i++) {
                    var box=document.getPage(i).getCropBox();
                    float edge=Math.max(box.getWidth(),box.getHeight());
                    if (!Float.isFinite(edge) || edge<1) throw ApiFault.invalid("PDF 页面尺寸无效");
                    var page=renderer.renderImage(i,Math.min(2.5f,2048f/edge));
                    var bytesOut=new ByteArrayOutputStream();
                    try (var stream=new MemoryCacheImageOutputStream(bytesOut)) {
                        ImageIO.write(page,"png",stream);
                    } finally { page.flush(); }
                    total+=bytesOut.size();
                    if (total>32*1024*1024) throw ApiFault.invalid("文档图片过大，请压缩或拆分后上传");
                    db.update("INSERT INTO portal.party_page(brief_id,slot,page_no,media_type,pixels) VALUES(?,?,?,?,?)",id,slot,i+1,"image/png",bytesOut.toByteArray());
                }
            }
        } catch (IOException | IllegalArgumentException invalid) {
            throw ApiFault.invalid("文档无法读取，请检查 PDF 格式或解除加密");
        }
    }
}
