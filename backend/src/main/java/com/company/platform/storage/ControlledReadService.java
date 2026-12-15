package com.company.platform.storage;

import com.company.platform.*;
import com.company.platform.operations.DeploymentSettings;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.Semaphore;

/** 公盘固定版本受控阅读：隔离解析、逐页重验、双副本核验和库外交付回执缺一不可。 */
@Service
public class ControlledReadService {
    /** 当前身份、领域授权及保护提供者，所有结果都只在本次请求内使用。 */
    private final Sql db; private final IdentityService identity; private final DriveFilePolicy policy; private final StorageBoundaries boundaries;
    /** 原件仅在内部路径访问，预生成的公盘页图只保存在服务私有目录。 */
    private final StorageFiles files; private final ReadingRuntime runtime; private final DeliveryReceipts receipts; private final Audit audit;
    private final OfficeConversions conversions;
    private final Environment environment;
    /** 限制提前渲染的首屏最多占一个名额，页数任务已在运行时也可利用剩余名额。 */
    private final Semaphore firstPage=new Semaphore(1);
    private static final Set<String> IMAGE_MEDIA=Set.of("image/png","image/jpeg","image/tiff");
    private static final Set<String> OFFICE_MEDIA=Set.of("application/msword","application/vnd.ms-excel","application/vnd.ms-powerpoint",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet","application/vnd.openxmlformats-officedocument.presentationml.presentation");
    /** 文件IO在短事务外执行，最多两个隔离渲染进程保护主服务资源。 */
    private final TransactionTemplate transaction;
    private final DrivePdfPages pdfPages;
    public ControlledReadService(Sql db,IdentityService identity,DriveFilePolicy policy,StorageBoundaries boundaries,StorageFiles files,ReadingRuntime runtime,DeliveryReceipts receipts,Audit audit,OfficeConversions conversions,PlatformTransactionManager manager,Environment environment,DrivePdfPages pdfPages) {
        this.pdfPages=pdfPages;
        this.db=db;this.identity=identity;this.policy=policy;this.boundaries=boundaries;this.files=files;this.runtime=runtime;this.receipts=receipts;this.audit=audit;this.conversions=conversions;this.transaction=new TransactionTemplate(manager);this.environment=environment;
    }
    /** 固定已发布版本创建15分钟阅读会话；Office转换与图片解析都在后台，202不声称成功。 */
    public Map<String,Object> create(Actor actor,UUID document,Map<String,Object> body,UUID operation,UUID request) {
        Inputs.only(body,"versionId");
        return transaction.execute(status->{
            identity.lockActor(actor); var doc=policy.requireDocument(actor,document,"VIEW"); boundaries.requireReadable("DRIVE");
            UUID version=body.get("versionId")==null?(UUID)doc.get("current_version_id"):Inputs.uuid(body.get("versionId"));
            var object=db.required("SELECT o.* FROM drive.document_version v JOIN storage.object o ON o.id=v.object_id WHERE v.id=? AND v.document_id=? AND o.state='READY' AND o.check_result_ref IS NOT NULL",version,document);
            String media=(String)object.get("media_type");
            if(!"application/pdf".equals(media)&&!OFFICE_MEDIA.contains(media)&&!IMAGE_MEDIA.contains(media)) throw new ApiFault(415,"PREVIEW_UNSUPPORTED","当前格式仅支持原件管理，不能受控阅读");
            String key="PREVIEW:"+document+":"+operation;
            db.rows("SELECT pg_advisory_xact_lock(hashtextextended(?,0))",actor.userId()+":"+key);
            var prior=db.one("SELECT * FROM ops.job WHERE requester_id=? AND idempotency_key=?",actor.userId(),key);
            if(prior!=null) { bound(actor,Inputs.uuid(prior.get("business_ref")),false);return task(prior); }
            // 同一登录会话重开同一版本时复用已授权的页数和转换结果，省去后台排队。
            var ready=db.one("""
                SELECT j.id,j.state,j.business_ref FROM storage.preview_session p
                JOIN ops.job j ON j.id=p.job_id
                WHERE p.module='DRIVE' AND p.user_id=? AND p.session_id=? AND p.document_id=?
                  AND p.version_id=? AND p.auth_version=? AND p.document_version=?
                  AND p.state='READY' AND p.expires_at>CURRENT_TIMESTAMP AND j.state='SUCCEEDED'
                ORDER BY p.expires_at DESC LIMIT 1
                """,actor.userId(),actor.sessionId(),document,version,actor.authVersion(),doc.get("row_version"));
            if(ready!=null) {
                db.update("UPDATE storage.preview_session SET expires_at=CURRENT_TIMESTAMP+interval '15 minutes' WHERE id=?",
                    Inputs.uuid(ready.get("business_ref")));
                return task(ready);
            }
            UUID preview=UUID.randomUUID(),job=UUID.randomUUID();
            db.update("INSERT INTO storage.preview_session(id,user_id,session_id,module,document_id,version_id,object_id,auth_version,document_version,expires_at) VALUES(?,?,?,'DRIVE',?,?,?,?,?,CURRENT_TIMESTAMP+interval '15 minutes')",preview,actor.userId(),actor.sessionId(),document,version,object.get("id"),actor.authVersion(),doc.get("row_version"));
            db.update("INSERT INTO ops.job(id,job_type,module,requester_id,business_ref,input_version,authorization_version,idempotency_key,state,requester_session_id) VALUES(?,'PREVIEW_METADATA','DRIVE',?,?,?,?,?,'PENDING',?)",job,actor.userId(),preview.toString(),1,actor.authVersion(),key,actor.sessionId());
            db.update("UPDATE storage.preview_session SET job_id=? WHERE id=?",job,preview);
            audit.event(actor.userId(),"DRIVE","DOCUMENT",document,"PREVIEW_REQUESTED","SUCCEEDED",request);
            boolean pdf="application/pdf".equals(media);
            boolean early=pdf && pdfPages.open(version);
            // 预生成结果已绑定已检测的不可变版本，仍为每个员工独立建立会话和审计。
            var built=pdf?db.one("""
                SELECT b.page_count FROM drive.pdf_preview b JOIN drive.pdf_page p USING(version_id)
                WHERE b.version_id=? AND b.source_sha=? AND p.page_no=1 AND b.last_error IS NULL
                """,version,object.get("sha256")):null;
            if(built!=null) {
                db.update("UPDATE storage.preview_session SET state='READY',page_count=? WHERE id=?",built.get("page_count"),preview);
                db.update("UPDATE ops.job SET state='SUCCEEDED' WHERE id=?",job);
                audit.event(actor.userId(),"DRIVE","PREVIEW",preview,"PREVIEW_READY","SUCCEEDED",request);
            }
            var result=task(db.required("SELECT * FROM ops.job WHERE id=?",job));
            if(built==null && early && environment.getProperty(DeploymentSettings.FILE_WORKER_ENABLED,Boolean.class,false))
                result.put("preparingPreviewId",preview);
            return result;
        });
    }
    /** 元数据处理绑定原会话、任务租约和同一版本；超时或损坏不产生READY页面。 */
    public void prepare(Actor actor,UUID jobId,UUID request) {
        String lease=UUID.randomUUID().toString();
        UUID preview=transaction.execute(status->{
            identity.lockActor(actor);
            var job=db.required("SELECT *,lease_until<CURRENT_TIMESTAMP AS expired FROM ops.job WHERE id=? AND requester_id=? FOR UPDATE",jobId,actor.userId());
            if(!"PREVIEW_METADATA".equals(job.get("job_type")) || !("PENDING".equals(job.get("state")) || ("RUNNING".equals(job.get("state"))&&Boolean.TRUE.equals(job.get("expired"))))) throw ApiFault.conflict("阅读任务不可领取");
            UUID id=Inputs.uuid(job.get("business_ref"));bound(actor,id,false);
            // Office转换包含远程处理和真实文件检测，租约需覆盖现有检测器最长处理窗口。
            db.update("UPDATE ops.job SET state='RUNNING',attempt_count=attempt_count+1,lease_owner=?,lease_until=CURRENT_TIMESTAMP+interval '15 minutes' WHERE id=?",lease,jobId);return id;
        });
        if(preview==null) throw SystemFailure.PREVIEW_NOT_READY.fault();
        try {
            var fixed=bound(actor,preview,false);
            if(OFFICE_MEDIA.contains(fixed.get("media_type"))) {
                UUID rendered=conversions.previewPdf(actor,(UUID)fixed.get("document_id"),(UUID)fixed.get("version_id"),request);
                fixed.put("render_object_id",rendered);
            }
            var first=cached(fixed,1);
            int pages;
            if(first!=null) {
                pdfPages.checkSource(fixed,first,1);
                pages=first.count();
            } else {
                pages=runtime.withClient(renderer->renderer.drivePageCount(
                    ()->renderInput(fixed),IMAGE_MEDIA.contains(fixed.get("media_type"))));
            }
            transaction.executeWithoutResult(status->{
                identity.lockActor(actor);bound(actor,preview,false);
                if(db.update("UPDATE ops.job SET state='SUCCEEDED',lease_owner=NULL,lease_until=NULL,error_code=NULL WHERE id=? AND lease_owner=? AND state='RUNNING' AND lease_until>CURRENT_TIMESTAMP",jobId,lease)!=1) throw ApiFault.conflict("阅读任务租约失效");
                db.update("UPDATE storage.preview_session SET state='READY',page_count=?,render_object_id=? WHERE id=?",pages,fixed.get("render_object_id"),preview);
                audit.event(actor.userId(),"DRIVE","PREVIEW",preview,"PREVIEW_READY","SUCCEEDED",request);
            });
        } catch(ApiFault failure) {
            // 在用的两条渲染通道都未释放时，元数据任务仍可由下一轮领取。
            if(SystemFailure.READING_BUSY.name().equals(failure.code)) {
                db.update("UPDATE ops.job SET state='PENDING',lease_owner=NULL,lease_until=NULL WHERE id=? AND lease_owner=? AND state='RUNNING'",jobId,lease);
                return;
            }
            FailureDiagnostics.log(request,"PREVIEW task="+jobId,failure);fail(jobId,preview,lease,failure.code);throw failure;
        }
        catch(RuntimeException failure) { FailureDiagnostics.log(request,"PREVIEW task="+jobId,ApiErrors.classify(failure));fail(jobId,preview,lease,"PREVIEW_FAILED");throw failure; }
    }
    /** 查询本人固定阅读会话；撤权后不能继续取得旧的页数与版本信息。 */
    public Map<String,Object> manifest(Actor actor,UUID preview) {
        var row=bound(actor,preview,false);return Sql.map("previewId",preview,"documentId",row.get("document_id"),"versionId",row.get("version_id"),"state",row.get("state"),"pageCount",row.get("page_count"),"expiresAt",row.get("expires_at"),"jobId",row.get("job_id"));
    }
    /** 只有无水印的公盘原生 PDF 可复用渲染结果，图片和 Office 转换仍走原路径。 */
    private DrivePdfPages.Page cached(Map<String,Object> fixed,int page) {
        return "application/pdf".equals(fixed.get("media_type"))
            ?pdfPages.get((UUID)fixed.get("version_id"),(String)fixed.get("sha256"),page):null;
    }

    /** 接口只返回本次耗时，计时不包含文件名、存储路径或用户标识。 */
    record Delivery(byte[] image,String timing,boolean jpeg) { }
    /** 每次交付前再次锁定会话并重验业务权；渲染期间撤权、换版或坏副本都拒绝交付。 */
    public byte[] page(Actor actor,UUID preview,int page,UUID request) {
        return deliver(actor,null,preview,page,request).image();
    }

    Delivery deliver(Actor actor,UUID document,UUID preview,int page,UUID request) {
        return deliver(actor,document,preview,page,request,"normal");
    }

    /** 缩略图和快速预览与标准页共享逐页授权。高清仅在放大时按需渲染。 */
    Delivery deliver(Actor actor,UUID document,UUID preview,int page,UUID request,String quality) {
        long started=System.nanoTime();
        var fixed=bound(actor,preview,false);
        if(document!=null && !document.equals(fixed.get("document_id"))) throw ApiFault.hidden();
        long authorized=System.nanoTime();
        boolean preparing=!"READY".equals(fixed.get("state"));
        if(preparing) {
            if(page!=1 || !"PENDING".equals(fixed.get("state")) || !"application/pdf".equals(fixed.get("media_type"))
                || !environment.getProperty(DeploymentSettings.FILE_WORKER_ENABLED,Boolean.class,false)
                || !firstPage.tryAcquire()) throw SystemFailure.PREVIEW_NOT_READY.fault();
        } else if(page<1 || page>((Number)fixed.get("page_count")).intValue()) {
            throw new ApiFault(416,"PAGE_OUT_OF_RANGE","页码超出范围");
        }
        try {
            boolean pdf="application/pdf".equals(fixed.get("media_type"));
            boolean hd=pdf && "hd".equals(quality);
            var saved=hd?null:cached(fixed,page);
            byte[] image;
            boolean jpeg=false;
            String stamp=null;
            // 工作器同步调用同一输入校验两次，单独累计磁盘与摘要耗时。
            var verification=new org.springframework.util.StopWatch();
            if(saved!=null) {
                verification.start();
                pdfPages.checkSource(fixed,saved,page);
                verification.stop();
                byte[] small=switch(quality){
                    case "thumb" -> saved.images().thumb();
                    case "quick" -> saved.images().quick();
                    default -> null;
                };
                jpeg=small!=null && small.length>0;
                image=jpeg?small:saved.png();
            } else {
                if("thumb".equals(quality)) throw SystemFailure.PREVIEW_NOT_READY.fault();
                if(pdf) stamp=files.get().pdfStamp((String)fixed.get("storage_key"),((Number)fixed.get("byte_size")).longValue());
                image=runtime.withClient(renderer->renderer.drivePage(
                    ()->{
                        verification.start();
                        Path input=renderInput(fixed);
                        verification.stop();
                        return input;
                    },IMAGE_MEDIA.contains(fixed.get("media_type")),page,hd?150:120));
            }
            long rendered=System.nanoTime();
            int pages=transaction.execute(status->{
                identity.lockActor(actor);var current=bound(actor,preview,true);
                UUID receipt=receipts.persist(actor,(UUID)current.get("object_id"),(UUID)current.get("version_id"),page,request);
                audit.event(actor.userId(),"DRIVE","PREVIEW",preview,"PAGE_AUTHORIZED","SUCCEEDED",receipt);
                return ((Number)current.get("page_count")).intValue();
            });
            if(saved==null && pdf && !hd) pdfPages.remember(fixed,page,pages,stamp,image,request);
            long done=System.nanoTime();
            long verify=verification.getTotalTimeNanos();
            String timing="access;dur="+(authorized-started)/1_000_000+", verify;dur="+verify/1_000_000
                +", "+(saved==null?"render":"cached")+";dur="+(rendered-authorized-verify)/1_000_000
                +", delivery;dur="+(done-rendered)/1_000_000;
            if(done-started>=2_000_000_000L)
                org.slf4j.LoggerFactory.getLogger(getClass()).warn("公盘读页较慢，请求 {}，分段耗时（毫秒） {}",request,timing);
            return new Delivery(image,timing,jpeg);
        } finally { if(preparing) firstPage.release(); }
    }
    /** 任务查询复用同一授权，返回允许客户端跳转的受控预览标识。 */
    public Map<String,Object> job(Actor actor,Map<String,Object> job) {
        UUID preview=Inputs.uuid(job.get("business_ref"));bound(actor,preview,false);
        Object error=job.get("error_code");
        if(error==null && "PENDING".equals(job.get("state"))
            && !environment.getProperty(DeploymentSettings.FILE_WORKER_ENABLED,Boolean.class,false))
            error=SystemFailure.FILE_WORKER_DISABLED.name();
        return Sql.map("id",job.get("id"),"jobType",job.get("job_type"),"state",job.get("state"),
            "errorCode",error,"result",Sql.map("previewId",preview));
    }
    /** 正文不可跨人、跨会话、跨授权代次或跨版本复用；正式文档状态每次重读。 */
    private Map<String,Object> bound(Actor actor,UUID id,boolean ready) {
        identity.background(actor.sessionId());
        var row=db.required("SELECT p.*,o.storage_key,o.byte_size,o.sha256,o.media_type,o.state AS object_state,p.expires_at>CURRENT_TIMESTAMP AS valid FROM storage.preview_session p JOIN storage.object o ON o.id=p.object_id WHERE p.id=? AND p.user_id=? AND p.session_id=?",id,actor.userId(),actor.sessionId());
        var doc=policy.requireDocument(actor,(UUID)row.get("document_id"),"VIEW");boundaries.requireReadable("DRIVE");
        if(!Boolean.TRUE.equals(row.get("valid")) || ((Number)row.get("auth_version")).intValue()!=actor.authVersion() || !"READY".equals(row.get("object_state")) || !row.get("document_version").equals(doc.get("row_version"))) throw ApiFault.hidden();
        if(ready && !"READY".equals(row.get("state"))) throw SystemFailure.PREVIEW_NOT_READY.fault();return row;
    }
    /** 仅内部受控存储产生可信路径，外部API不接受路径参数。 */
    private Path source(Map<String,Object> row) {
        String key=(String)row.get("storage_key"),sha=(String)row.get("sha256");
        long size=((Number)row.get("byte_size")).longValue();
        return "application/pdf".equals(row.get("media_type"))?files.get().verifiedPdf(key,size,sha):files.get().verifiedPrimary(key,size,sha);
    }
    /** 渲染前后均核验原件与派生 PDF 的双副本，不能用正常的派生文件掩盖原件损坏。 */
    private Path renderInput(Map<String,Object> row) {
        Path original=source(row);
        if(row.get("render_object_id")==null) {
            if(OFFICE_MEDIA.contains(row.get("media_type")))throw ApiFault.conflict("Office预览转换尚未就绪");
            return original;
        }
        var rendered=db.required("SELECT * FROM storage.object WHERE id=? AND state='READY' AND media_type='application/pdf' AND check_result_ref IS NOT NULL",row.get("render_object_id"));
        return source(rendered);
    }
    /** 只修改仍属于本租约的任务，防止旧进程覆盖新进程处理结果。 */
    private void fail(UUID job,UUID preview,String lease,String error) { transaction.executeWithoutResult(status->{
        if(db.update("UPDATE ops.job SET state='FAILED',error_code=?,lease_owner=NULL,lease_until=NULL WHERE id=? AND lease_owner=? AND state='RUNNING'",error,job,lease)==1) db.update("UPDATE storage.preview_session SET state='FAILED' WHERE id=?",preview);
    }); }
    /** 接口回执只暴露业务任务地址，不暴露物理文件位置。 */
    private Map<String,Object> task(Map<String,Object> job) {
        return Sql.map("jobId",job.get("id"),"state",job.get("state"),"statusPath","/api/v1/jobs/"+job.get("id"),
            "previewId","SUCCEEDED".equals(job.get("state"))?Inputs.uuid(job.get("business_ref")):null);
    }
}
