package com.company.platform.storage;

import com.company.platform.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.text.Normalizer;
import java.util.*;

/** 公盘发布和查询的最小业务闭环；检测通过、上传完成和正式发布分别提交。 */
@Service
public class DriveDocumentService {
    private final Sql db;private final IdentityService identity;private final DriveFilePolicy policy;private final StorageBoundaries boundaries;private final StorageFiles files;private final Audit audit;
    private final TransactionTemplate transaction;
    private final DriveUploadFolders driveFolders;
    private final DrivePdfPages pdfPages;
    public DriveDocumentService(Sql db,IdentityService identity,DriveFilePolicy policy,StorageBoundaries boundaries,StorageFiles files,Audit audit,PlatformTransactionManager manager,DriveUploadFolders driveFolders,DrivePdfPages pdfPages) {
        this.pdfPages=pdfPages;
        this.db=db;this.identity=identity;this.policy=policy;this.boundaries=boundaries;this.files=files;this.audit=audit;this.transaction=new TransactionTemplate(manager);this.driveFolders=driveFolders;
    }
    /** 文件校验在事务外，发布前再核验原目录、当前上传权、干净对象和保护状态。 */
    public Map<String,Object> publish(Actor actor,Map<String,Object> body,UUID operation,UUID request) {
        Inputs.only(body,"folderId","uploadSessionId","name"); UUID folder=Inputs.uuid(body.get("folderId")),upload=Inputs.uuid(body.get("uploadSessionId")); String name=Inputs.text(body,"name",512);
        if(name.indexOf('/')>=0||name.indexOf('\\')>=0||name.chars().anyMatch(Character::isISOControl)) throw ApiFault.invalid("文档名称不合法");
        policy.requireFolder(actor,folder,"UPLOAD"); boundaries.requireWritable("DRIVE","PUBLISH");
        var object=cleanUpload(actor,folder,upload);
        if(!files.get().verified((String)object.get("storage_key"),((Number)object.get("byte_size")).longValue(),(String)object.get("sha256"))) throw SystemFailure.STORAGE_INTEGRITY_FAILED.fault();
        return transaction.execute(status->{
            identity.lockActor(actor); policy.requireFolder(actor,folder,"UPLOAD");boundaries.requireWritable("DRIVE","PUBLISH");
            String key="DRIVE_PUBLISH:"+operation,digest=Crypto.hash(Crypto.json(body));
            db.rows("SELECT pg_advisory_xact_lock(hashtextextended(?,0))",actor.userId()+":"+key);
            var receipt=audit.receipt(actor.userId(),key);
            if(receipt!=null) {
                if(!Crypto.equal(digest,(String)receipt.get("request_digest"))) throw ApiFault.conflict("同一发布操作号不能用于不同内容");
                Map<?,?> saved=Crypto.JSON.readValue((String)receipt.get("operation_result"),Map.class);return detail(actor,Inputs.uuid(saved.get("objectId")));
            }
            var current=cleanUpload(actor,folder,upload); if(!current.get("id").equals(object.get("id"))) throw ApiFault.conflict("上传对象发生变化");
            // 同一完整上传只能产生一个正式首版，兼容旧客户端和跨页重试使用不同操作号。
            var published=db.one("SELECT document_id FROM drive.document_version WHERE object_id=? AND source_type='LOCAL_UPLOAD' ORDER BY version_no LIMIT 1",object.get("id"));
            if(published!=null)return detail(actor,(UUID)published.get("document_id"));
            String path=(String)current.get("drive_relative_folder");
            UUID destination=path==null?folder:driveFolders.resolve(actor,folder,path,true,request);
            var target=db.required("SELECT * FROM drive.folder WHERE id=? FOR SHARE",destination);
            if(target.get("department_id")==null) throw ApiFault.denied(); // 公司共享根不能产生无发布部门的内容。
            UUID document=UUID.randomUUID(),version=UUID.randomUUID();String nameKey=Normalizer.normalize(name,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
            db.update("INSERT INTO drive.document(id,folder_id,publishing_department_id,uploaded_by,name,name_key) VALUES(?,?,?,?,?,?)",document,destination,target.get("department_id"),actor.userId(),name,nameKey);
            db.update("INSERT INTO drive.document_version(id,document_id,version_no,object_id,source_type,created_by) VALUES(?,?,1,?,'LOCAL_UPLOAD',?)",version,document,object.get("id"),actor.userId());
            db.update("UPDATE drive.document SET current_version_id=? WHERE id=?",version,document);
            db.update("INSERT INTO storage.object_reference(id,object_id,owner_type,owner_id,reference_kind) VALUES(?,?,'DRIVE_VERSION',?,'BUSINESS')",UUID.randomUUID(),object.get("id"),version);
            audit.event(actor.userId(),"DRIVE","DOCUMENT",document,"PUBLISH","SUCCEEDED",request);
            db.update("INSERT INTO ops.audit_event(id,event_id,occurred_at,actor_id,module,resource_type,resource_id,action,result,request_id,record_kind,operation_key,request_digest,operation_result) VALUES(?,?,CURRENT_TIMESTAMP,?,'DRIVE','DOCUMENT',?,'PUBLISH','SUCCEEDED',?,'IDEMPOTENCY_RECEIPT',?,?,?::jsonb)",UUID.randomUUID(),UUID.randomUUID(),actor.userId(),document,request,key,digest,Crypto.json(Sql.map("objectId",document)));
            return detail(actor,document);
        });
    }
    /** 正式版本必须来自本人、同一目录、同一模块并已完成真实检测。 */
    private Map<String,Object> cleanUpload(Actor actor,UUID folder,UUID upload) {
        return db.required("SELECT o.*,s.drive_relative_folder FROM storage.upload_session s JOIN storage.object o ON o.id=s.object_id WHERE s.id=? AND s.uploader_id=? AND s.module='DRIVE' AND s.purpose='DRIVE_FILE' AND s.business_context_id=? AND s.state='COMPLETE' AND o.state='READY' AND o.check_result_ref IS NOT NULL",upload,actor.userId(),folder);
    }
    /** 返回受权当前版本，不含实体路径、服务凭据和内部存储键。 */
    public Map<String,Object> detail(Actor actor,UUID document) {
        var doc=policy.requireDocument(actor,document,"VIEW");
        var version=db.required("SELECT v.id,v.version_no,o.media_type,o.byte_size,o.sha256 FROM drive.document_version v JOIN storage.object o ON o.id=v.object_id WHERE v.id=? AND v.document_id=? AND o.state='READY'",doc.get("current_version_id"),document);
        var result=Sql.view(doc,"id,folder_id,publishing_department_id,uploaded_by,name,current_version_id,status,row_version,collaboration_enabled,created_at,updated_at");
        result.put("uploadedByName",db.required("SELECT name FROM iam.user_account WHERE id=?",doc.get("uploaded_by")).get("name"));
        result.put("canGrant",canGrant(actor,(UUID)doc.get("folder_id"),true));
        result.put("currentVersion",Sql.view(version,"id,version_no,media_type,byte_size,sha256"));result.put("actions",actions(actor,document));return result;
    }
    /** 当前动作仅帮助电脑端显示按钮，实际写入和下载仍重新授权。 */
    public List<String> actions(Actor actor,UUID document) {return db.rows("SELECT act FROM unnest(ARRAY['DOWNLOAD','EDIT','DELETE','MOVE','COLLABORATE']) AS a(act) WHERE drive.can_document(?,?,act)",actor.userId(),document).stream().map(r->(String)r.get("act")).toList();}
    /** 文件描述联合筛选在权限过滤后、分页前执行，目录名称也遵守独立目录可见范围。 */
    public Map<String,Object> documents(Actor actor,Map<String,String> query) {
        actor.require("DRIVE.ACCESS");Inputs.only(query,"folderId","page","pageSize","keyword","departmentId","fileType","uploader","folderName","uploadedFrom","uploadedTo","space","view","sort");
        UUID folder=query.get("folderId")==null?null:Inputs.uuid(query.get("folderId"));if(folder!=null)policy.requireFolder(actor,folder,"VIEW");
        UUID department=query.get("departmentId")==null?null:Inputs.uuid(query.get("departmentId"));
        int page=Inputs.integer(query.get("page"),1,1,100000),size=Inputs.integer(query.get("pageSize"),20,1,100);String keyword=query.getOrDefault("keyword",""),type=query.getOrDefault("fileType","").toLowerCase(Locale.ROOT);
        String uploader=query.getOrDefault("uploader","").trim(),folderName=query.getOrDefault("folderName","").trim();
        if(keyword.length()>200||uploader.length()>100||folderName.length()>128||!type.matches("[a-z0-9]{0,12}"))throw ApiFault.invalid("检索条件不合法");
        var dates=ListDateRange.parse(query,"uploadedFrom","uploadedTo");
        String prefix="WITH visible AS MATERIALIZED (SELECT * FROM drive.visible_documents(?,?)) ";
        List<Object> parameters=new ArrayList<>();
        Collections.addAll(parameters,actor.userId(),folder,keyword,department,department,type,type,uploader,uploader,folderName,actor.userId(),folderName,dates.from(),dates.from(),dates.until(),dates.until());
        String where=" FROM visible d JOIN drive.document_version v ON v.id=d.current_version_id AND v.document_id=d.id JOIN storage.object o ON o.id=v.object_id AND o.state='READY' JOIN iam.user_account uploader ON uploader.id=d.uploaded_by JOIN drive.folder f ON f.id=d.folder_id WHERE position(lower(?) in lower(d.name))>0 AND (?::uuid IS NULL OR d.publishing_department_id=?) AND (?='' OR lower(d.name) LIKE '%.'||?) AND (?='' OR position(lower(?) in lower(uploader.name||' '||uploader.employee_no))>0) AND (?='' OR (drive.can_folder(?,d.folder_id,'VIEW') AND position(lower(?) in lower(f.name))>0)) AND (?::timestamptz IS NULL OR d.created_at>=?) AND (?::timestamptz IS NULL OR d.created_at<?)"+DriveSpace.from(query).condition(actor,parameters);
        String view=Inputs.choice(query.getOrDefault("view",""),"","RECENT","SUBSCRIBED","DUE","DUPLICATE","WAITING");
        String sort=Inputs.choice(query.getOrDefault("sort",""),"","NAME","SIZE");
        String order=switch(sort){case "NAME" -> "lower(d.name)";case "SIZE" -> "o.byte_size DESC";default -> "d.updated_at DESC";};
        if(view.equals("RECENT")){
            where+=" AND EXISTS(SELECT FROM storage.preview_session ps WHERE ps.document_id=d.id AND ps.user_id=?)";
            parameters.add(actor.userId());
            order="(SELECT max(ps.expires_at) FROM storage.preview_session ps WHERE ps.document_id=d.id AND ps.user_id=?) DESC";
        }else if(view.equals("SUBSCRIBED")){
            where+=" AND EXISTS(SELECT FROM drive.personal_folder pf JOIN drive.active_path(d.folder_id) a ON a.id=pf.folder_id WHERE pf.user_id=? AND pf.subscribed)";
            parameters.add(actor.userId());
        }else if(view.equals("DUE")){
            where+=" AND EXISTS(SELECT FROM drive.contract_reminder r WHERE r.document_id=d.id AND r.due_on<=current_date+30)";
        }else if(view.equals("DUPLICATE")){
            where+=" AND o.sha256 IN (SELECT oo.sha256 FROM visible dd JOIN drive.document_version vv ON vv.id=dd.current_version_id JOIN storage.object oo ON oo.id=vv.object_id GROUP BY oo.sha256 HAVING count(*)>1)";
            order="o.sha256";
        }else if(view.equals("WAITING")){
            where+=" AND EXISTS(SELECT FROM drive.filing t JOIN drive.document_version dv ON dv.id=t.version_id WHERE dv.document_id=d.id AND t.state='WAITING')";
        }
        long total=db.count(prefix+"SELECT count(*)"+where,parameters.toArray());
        if(view.equals("RECENT"))parameters.add(2,actor.userId());
        Collections.addAll(parameters,size,(page-1)*size);
        // 仅对当前页补充人员及目录信息；单文件授权不能顺带公开未授权的目录名。
        parameters.add(actor.userId());
        parameters.add(actor.userId());
        Collections.addAll(parameters,actor.userId(),actor.userId(),actor.userId(),actor.userId());
        var rows=db.rows(prefix+", listed AS (SELECT d.*,v.id AS version_id,v.version_no,o.media_type,o.byte_size,o.sha256,row_number() OVER (ORDER BY "+order+",d.id) AS pos"+where+" ORDER BY pos LIMIT ? OFFSET ?) "+"""
            SELECT p.*,u.name AS uploaded_by_name,CASE WHEN drive.can_folder(?,p.folder_id,'VIEW') THEN f.name END AS folder_name,
              drive.can_document(?,p.id,'DOWNLOAD') AS can_download,drive.can_document(?,p.id,'DELETE') AS can_delete,
              drive.can_document(?,p.id,'MOVE') AS can_move,drive.can_file(?,live) AS can_file,r.due_on,
              t.filing_state,t.filing_version,CASE WHEN p.uploaded_by=? THEN t.reason END AS return_reason
            FROM listed p JOIN drive.document live ON live.id=p.id JOIN iam.user_account u ON u.id=p.uploaded_by JOIN drive.folder f ON f.id=p.folder_id
            LEFT JOIN drive.contract_reminder r ON r.document_id=p.id
            LEFT JOIN LATERAL (
              SELECT v.version_no AS filing_version,t.reason,CASE
                WHEN t.state<>'RECEIVED' THEN t.state
                WHEN ar.electronic_version_id IS DISTINCT FROM t.electronic_id THEN 'REPLACED'
                WHEN ar.state='PUBLISHED' AND ar.current_pdf_version_id=e.pdf_version_id
                  THEN CASE WHEN t.version_id=p.current_version_id THEN 'FILED' ELSE 'NEW_VERSION' END
                WHEN ar.state='DRAFT' THEN 'RECEIVED' ELSE 'REVIEW' END AS filing_state
              FROM drive.document_version v JOIN drive.filing t ON t.version_id=v.id
              LEFT JOIN archive.electronic_version e ON e.id=t.electronic_id LEFT JOIN archive.record ar ON ar.id=e.record_id
              WHERE v.document_id=p.id ORDER BY v.version_no DESC,t.submitted_at DESC LIMIT 1
            ) t ON true ORDER BY p.pos
            """,parameters.toArray());
        if(folder!=null) pdfPages.offer(rows);
        // 刷新文件列表时重取已打开目录的上传权，避免页面沿用委托变更前的判断。
        boolean folderCanUpload=folder!=null&&Boolean.TRUE.equals(db.required(
                "SELECT drive.can_folder(?,?,'UPLOAD') AS allowed",actor.userId(),folder).get("allowed"));
        return Sql.map("items",rows.stream().map(row->{var item=Sql.view(row,"id,folder_id,folder_name,can_download,can_delete,can_move,can_file,due_on,filing_state,filing_version,return_reason,publishing_department_id,uploaded_by,uploaded_by_name,name,current_version_id,status,row_version,collaboration_enabled,created_at,updated_at");item.put("currentVersion",Sql.map("id",row.get("version_id"),"versionNo",row.get("version_no"),"mediaType",row.get("media_type"),"byteSize",row.get("byte_size"),"sha256",row.get("sha256")));return item;}).toList(),"page",page,"pageSize",size,"total",total,"hasNext",(long)page*size<total,"folderCanUpload",folderCanUpload,
                "folderCanGrant",folder!=null && canGrant(actor,folder,false));
    }
    /** 只决定当前目录或文档是否展示个人授权入口。子目录管理、协作管理与个人授权相互独立。 */
    private boolean canGrant(Actor actor,UUID folder,boolean document) {
        if(actor.roles().stream().noneMatch(r -> "DRIVE".equals(r.get("module")) && "DEPARTMENT_MANAGER".equals(r.get("code")))) return false;
        return Boolean.TRUE.equals(db.required("""
                SELECT EXISTS (
                    SELECT FROM unnest(ARRAY['VIEW','DOWNLOAD','DELETE','MOVE','RESTORE',?::text]) AS a(act)
                    WHERE drive.manager_scope(?,?,act)
                ) AS allowed
                """,document?"EDIT":"UPLOAD",actor.userId(),folder).get("allowed"));
    }
}
