package com.company.platform.storage;

import com.company.platform.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;
import static com.company.platform.storage.DriveLifecycleController.*;

/** 目录名单仅供公盘管理员配置，个人收藏和移交均按当前登录员工的可见范围办理。 */
@RestController
@RequestMapping("/api/v1/drive")
public class DriveWorkspaceController {
    private final Sql db;
    private final DriveAccessService access;
    private final DriveFilePolicy policy;
    private final Commands commands;
    private final StorageBoundaries protection;

    public DriveWorkspaceController(Sql db,DriveAccessService access,DriveFilePolicy policy,Commands commands,StorageBoundaries protection){
        this.db=db;this.access=access;this.policy=policy;this.commands=commands;this.protection=protection;
    }

    /** 管理员不在名单内也能维护受限目录，仅返回配置所需的目录路径和人员。 */
    @GetMapping("/scopes")
    public Map<String,Object> scopes(HttpServletRequest request){
        access.it(actor(request));
        var folders=db.rows("""
            SELECT f.id,f.department_id,f.row_version,s.mode,
              dep.name||' / '||(SELECT string_agg(a.name,' / ' ORDER BY a.ordinality DESC) FROM drive.active_path(f.id) WITH ORDINALITY a WHERE a.ordinality>0) AS path,
              array_to_string(s.members,',') AS members
            FROM drive.folder f JOIN iam.department dep ON dep.id=f.department_id
            LEFT JOIN drive.folder_scope s ON s.folder_id=f.id
            WHERE f.zone='DEPARTMENT_INTERNAL' AND f.state='ACTIVE' ORDER BY path
            """);
        var people=db.rows("SELECT id,name,employee_no,department_id FROM iam.user_account WHERE status='ACTIVE' AND NOT it_shared_account ORDER BY name,employee_no");
        return ok(Sql.map("folders",folders.stream().map(f->Sql.view(f,"id,path,row_version,department_id,mode,members")).toList(),
            "people",people.stream().map(p->Sql.view(p,"id,name,employee_no,department_id")).toList()),request);
    }

    /** 名单须为本部门有效个人账号。显式恢复普通访问才会删除规则，空名单不能解除限制。 */
    @PostMapping("/folders/{id}/scope")
    public Map<String,Object> saveScope(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest request){
        return ok(configure(context(request),id,body),request);
    }

    Map<String,Object> configure(Commands.Context ctx,UUID id,Map<String,Object> body){
        Inputs.only(body,"mode","members");
        String mode=Inputs.choice(body.get("mode"),"NORMAL","NAMED","CONFIDENTIAL");
        if(!(body.get("members") instanceof List<?> list)||list.isEmpty()!=mode.equals("NORMAL"))throw ApiFault.invalid("请选择指定人员");
        String members=String.join(",",list.stream().map(Inputs::uuid).map(UUID::toString).toList());
        return commands.run(ctx,body,"FOLDER",id,"SET_SCOPE",()->access.it(ctx.actor()),()->{
            var folder=db.required("SELECT * FROM drive.folder WHERE id=? AND state='ACTIVE' AND zone='DEPARTMENT_INTERNAL' FOR UPDATE",id);
            Commands.version(ctx,folder);
            if(mode.equals("NORMAL")){
                db.update("DELETE FROM drive.folder_scope WHERE folder_id=?",id);
            }else{
                if(db.count("SELECT count(*) FROM iam.user_account WHERE department_id=? AND id=ANY(string_to_array(?,',')::uuid[]) AND status='ACTIVE' AND NOT it_shared_account",folder.get("department_id"),members)!=list.size())
                    throw ApiFault.invalid("名单包含重复或非本部门的有效员工");
                if(db.count("""
                    SELECT count(*) FROM drive.filing t JOIN drive.document_version v ON v.id=t.version_id JOIN drive.document d ON d.id=v.document_id
                    WHERE t.state='WAITING' AND EXISTS(SELECT FROM drive.active_path(d.folder_id) a WHERE a.id=?)
                    """,id)>0)throw ApiFault.conflict("请先办理或退回该目录中的归档申请");
                db.update("""
                    INSERT INTO drive.folder_scope(folder_id,mode,members,changed_by) VALUES(?,?,string_to_array(?,',')::uuid[],?)
                    ON CONFLICT(folder_id) DO UPDATE SET mode=excluded.mode,members=excluded.members,changed_by=excluded.changed_by,changed_at=now()
                    """,id,mode,members,ctx.actor().userId());
            }
            db.update("UPDATE drive.folder SET row_version=row_version+1,updated_at=now() WHERE id=?",id);
            db.update("""
                UPDATE storage.preview_session p SET expires_at=now() FROM drive.document d
                WHERE p.module='DRIVE' AND p.document_id=d.id AND p.expires_at>now()
                  AND EXISTS(SELECT FROM drive.active_path(d.folder_id) a WHERE a.id=?)
                """,id);
            return Sql.map("id",id);
        },key->Sql.map("id",key));
    }

    /** 上传前按完整相对路径匹配目录，隐藏无查看权的同名文件，不通过同名查询获得编辑权。 */
    @PostMapping("/folders/{id}/conflicts")
    public Map<String,Object> conflicts(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest request){
        Inputs.only(body,"files");
        return ok(conflicts(actor(request),id,Inputs.objects(body.get("files"),100)),request);
    }

    List<Map<String,Object>> conflicts(Actor actor,UUID id,List<Map<String,Object>> files){
        policy.requireFolder(actor,id,"UPLOAD");
        policy.requireFolder(actor,id,"VIEW");
        List<Map<String,Object>> keys=new ArrayList<>();
        for(var file:files){
            Inputs.only(file,"name","relativeFolder");
            String path=UploadRules.relativeFolder(file,"DRIVE_FILE");
            keys.add(Sql.map("idx",keys.size(),"name",DriveLifecycle.nameKey(DriveLifecycle.name(file)),
                "path",path==null?"":DriveLifecycle.nameKey(path)));
        }
        return db.rows("""
            WITH RECURSIVE incoming AS (
                SELECT idx,name,string_to_array(path,'/') AS parts FROM jsonb_to_recordset(?::jsonb) AS i(idx int,name text,path text)
            ), targets AS (
                SELECT idx,name,parts,?::uuid AS folder,1 AS level FROM incoming
                UNION ALL
                SELECT t.idx,t.name,t.parts,f.id,t.level+1 FROM targets t
                JOIN drive.folder f ON f.parent_id=t.folder AND f.name_key=t.parts[t.level] AND f.state='ACTIVE'
                WHERE drive.can_folder(?,f.id,'VIEW') AND drive.can_folder(?,f.id,'UPLOAD')
            )
            SELECT t.idx,d.id,d.row_version,d.folder_id,v.version_no,drive.can_document(?,d.id,'EDIT') AS can_edit
            FROM targets t JOIN drive.document d ON d.folder_id=t.folder AND d.name_key=t.name AND d.status='ACTIVE'
            JOIN drive.document_version v ON v.id=d.current_version_id
            WHERE t.level>cardinality(t.parts) AND drive.can_document(?,d.id,'VIEW')
            """,Crypto.json(keys),id,actor.userId(),actor.userId(),actor.userId(),actor.userId()).stream()
            .map(r->Sql.view(r,"idx,id,row_version,folder_id,version_no,can_edit")).toList();
    }

    /** 仅展示仍有查看权限的个人收藏或订阅。 */
    @GetMapping("/personal-folders")
    public Map<String,Object> personal(HttpServletRequest request){
        var user=actor(request);user.require("DRIVE.ACCESS");
        return ok(db.rows("""
            SELECT f.id,f.name,p.favorite,p.subscribed,f.zone,f.department_id,f.row_version,
             EXISTS(SELECT FROM drive.active_path(f.id) a JOIN drive.folder_scope s ON s.folder_id=a.id) AS restricted,
             drive.can_folder(?,f.id,'UPLOAD') AS can_upload,drive.manager_scope(?,f.id,'FOLDER_MANAGE') AS can_manage,
             """+DriveFolders.INTERNAL_RECYCLE+"""
             AS can_recycle_folder FROM drive.personal_folder p JOIN drive.folder f ON f.id=p.folder_id
            WHERE p.user_id=? AND (p.favorite OR p.subscribed) AND drive.can_folder(?,f.id,'VIEW') ORDER BY f.name
            """,user.userId(),user.userId(),user.userId(),user.userId(),user.userId()).stream()
            .map(r->Sql.view(r,"id,name,favorite,subscribed,restricted,zone,department_id,row_version,can_upload,can_manage,can_recycle_folder")).toList(),request);
    }

    /** 仅更新本人偏好，不产生任何业务授权。 */
    @PostMapping("/folders/{id}/preference")
    public Map<String,Object> preference(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest request){
        var user=actor(request);policy.requireFolder(user,id,"VIEW");Inputs.only(body,"favorite","subscribed");
        if(!(body.get("favorite") instanceof Boolean favorite)||!(body.get("subscribed") instanceof Boolean subscribed))throw ApiFault.invalid("请选择收藏或订阅状态");
        db.update("""
            INSERT INTO drive.personal_folder(user_id,folder_id,favorite,subscribed) VALUES(?,?,?,?)
            ON CONFLICT(user_id,folder_id) DO UPDATE SET favorite=excluded.favorite,subscribed=excluded.subscribed
            """,user.userId(),id,favorite,subscribed);
        return ok(Sql.map("id",id),request);
    }

    /** 仅上传人登记或清除合同到期日，目录读者按日期查看。 */
    @PostMapping("/documents/{id}/due")
    public Map<String,Object> due(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest request){
        Inputs.only(body,"dueOn");
        var ctx=context(request);
        return ok(commands.run(ctx,body,"DRIVE_COLLECTION",id,"SET_DUE",()->{
            if(!ctx.actor().userId().equals(policy.requireDocument(ctx.actor(),id,"VIEW").get("uploaded_by")))throw ApiFault.denied();
        },()->{
            if(body.get("dueOn")==null)db.update("DELETE FROM drive.contract_reminder WHERE document_id=?",id);
            else try{
                var date=LocalDate.parse(Inputs.text(body,"dueOn",10));
                db.update("INSERT INTO drive.contract_reminder(document_id,due_on,changed_by) VALUES(?,?,?) ON CONFLICT(document_id) DO UPDATE SET due_on=excluded.due_on,changed_by=excluded.changed_by",id,date,ctx.actor().userId());
            }catch(DateTimeParseException e){throw ApiFault.invalid("到期日期格式错误");}
            return Sql.map("id",id);
        },key->Sql.map("id",key)),request);
    }

    /** 固定员工确认时的文档版本，旧页面提交时提示刷新。 */
    @PostMapping("/documents/{id}/filings")
    public Map<String,Object> submit(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest request){
        return ok(file(context(request),id,body),request);
    }

    Map<String,Object> file(Commands.Context ctx,UUID id,Map<String,Object> body){
        Inputs.only(body,"versionId","destination");
        var version=Inputs.uuid(body.get("versionId"));
        String destination=Inputs.text(body,"destination",200);
        return commands.run(ctx,body,"DRIVE_COLLECTION",id,"SUBMIT_FILING",()->policy.requireDocument(ctx.actor(),id,"VIEW"),()->{
            protection.requireWritable("DRIVE","SUBMIT_FILING");
            var row=db.required("SELECT d.current_version_id,drive.can_file(?,d) AS allowed FROM drive.document d WHERE id=? FOR UPDATE",ctx.actor().userId(),id);
            if(!version.equals(row.get("current_version_id")))throw ApiFault.conflict("已有新版本，请刷新后重新选择");
            if(!Boolean.TRUE.equals(row.get("allowed")))throw ApiFault.conflict("仅可移交本人上传、有下载权且未移交的本部门普通 PDF 或 Office 文件");
            db.update("INSERT INTO drive.filing(id,version_id,requester_id,destination) VALUES(?,?,?,?)",UUID.randomUUID(),version,ctx.actor().userId(),destination);
            return Sql.map("id",id);
        },key->Sql.map("id",key));
    }

    /** 上传人可追溯最近五十次文件操作，普通读者不得查看同事活动。 */
    @GetMapping("/documents/{id}/activity")
    public Map<String,Object> activity(@PathVariable UUID id,HttpServletRequest request){
        var user=actor(request);
        if(!user.userId().equals(policy.requireDocument(user,id,"VIEW").get("uploaded_by")))throw ApiFault.denied();
        return ok(db.rows("""
            SELECT a.action,a.occurred_at,u.name,x.reason FROM ops.audit_event a LEFT JOIN iam.user_account u ON u.id=a.actor_id
            LEFT JOIN drive.document_deletion x ON a.action='DELETE' AND a.resource_type='DOCUMENT'
                AND x.document_id=a.resource_id AND x.deleted_at=a.occurred_at AND x.deleted_by=a.actor_id
            WHERE a.module='DRIVE' AND a.record_kind='BUSINESS_EVENT' AND a.resource_type IN ('DOCUMENT','DRIVE_COLLECTION') AND a.resource_id=?
            ORDER BY a.occurred_at DESC LIMIT 50
            """,id).stream().map(r->Sql.view(r,"action,occurred_at,name,reason")).toList(),request);
    }
}
