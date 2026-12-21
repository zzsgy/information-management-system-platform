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
        OfficeArea.PARTY_BRANCH.access(OfficeWorkController.actor(request));
        var result=db.required("SELECT name,summary,version FROM portal.party_branch WHERE id=1");
        result.put("officers",db.rows("""
                SELECT position,name,duty,group_name AS team,photo IS NOT NULL AS photo FROM portal.party_officer ORDER BY position
                """));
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
            Inputs.only(member,"name","duty","team","photo","position");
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
            db.update("INSERT INTO portal.party_officer(position,name,duty,group_name,media_type,photo) VALUES(?,?,?,?,?,?)",
                    ++order,Inputs.text(member,"name",64),Inputs.text(member,"duty",80),Inputs.text(member,"team",80),type,pixels);
        }
        UUID trace=ApiController.requestId(request);
        audit.event(actor.userId(),"PLATFORM","PARTY_BRANCH",ApiController.COLLECTION,"PARTY_BRANCH_EDIT","SUCCEEDED",trace);
        return ApiController.envelope("OK","保存成功",Sql.map("version",version+1),trace);
    }

    /** 读取时重新核对发布状态及权限，撤回后原链接同样失效。 */
    @GetMapping("/briefs/{id}/pages/{page}")
    public ResponseEntity<byte[]> page(@PathVariable UUID id,@PathVariable int page,HttpServletRequest request) {
        boolean manager=OfficeArea.PARTY_BRIEF.access(OfficeWorkController.actor(request));
        return image(db.required("""
                SELECT p.media_type,p.pixels FROM portal.party_page p JOIN portal.party_brief b ON b.id=p.brief_id
                WHERE b.id=? AND p.page_no=? AND (b.state='PUBLISHED' OR ?)
                """,id,page,manager));
    }

    /** 只返回服务端生成的图片，禁用共享缓存。 */
    private ResponseEntity<byte[]> image(Map<String,Object> row) {
        return ResponseEntity.ok().header("Content-Type",(String)row.get("media_type"))
                .header("Cache-Control","private, no-store").body((byte[])row.get("pixels"));
    }

    /** 兼容旧版简报请求。 */
    static String kind(Map<String,Object> body,String fallback) {
        return Inputs.choice(body.getOrDefault("kind",fallback),"SUPERIOR","BRANCH","NOTICE","BRIEF");
    }

    /** 未传附件时保留原页，显式传空才移除。仅 PDF 或静态图片，页数和渲染结果均受限。 */
    static void replacePages(Sql db,UUID id,Map<String,Object> body) {
        if (!body.containsKey("file")) return;
        db.update("DELETE FROM portal.party_page WHERE brief_id=?",id);
        if (body.get("file")==null) return;
        String data=Inputs.text(body,"file",11184812);
        if (!data.startsWith("JVBERi0")) {
            var image=InlineImages.decode(data);
            db.update("INSERT INTO portal.party_page VALUES(?,?,?,?)",id,1,image.mediaType(),image.bytes());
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
                    db.update("INSERT INTO portal.party_page VALUES(?,?,?,?)",id,i+1,"image/png",bytesOut.toByteArray());
                }
            }
        } catch (IOException | IllegalArgumentException invalid) {
            throw ApiFault.invalid("文档无法读取，请检查 PDF 格式或解除加密");
        }
    }
}
