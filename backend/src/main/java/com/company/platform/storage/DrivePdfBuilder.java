package com.company.platform.storage;

import com.company.platform.*;
import com.company.platform.operations.DeploymentSettings;
import java.nio.file.Path;
import java.util.*;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** 仅处理已发布、检测通过的当前公盘 PDF；后台转换不代表任何用户阅读，不产生阅读回执。 */
@Service
public class DrivePdfBuilder {
    private final Sql db;
    private final StorageBoundaries protection;
    private final StorageFiles files;
    private final ReadingRuntime runtime;
    private final DrivePdfPages pages;
    private final Environment env;
    private long nextScan;
    private static final String ELIGIBLE="""
         FROM drive.document d
         JOIN drive.document_version v ON v.id=d.current_version_id
         JOIN storage.object o ON o.id=v.object_id
         LEFT JOIN drive.pdf_preview b ON b.version_id=v.id AND b.source_sha=o.sha256
         LEFT JOIN LATERAL (SELECT count(*) done,count(*) FILTER (WHERE NOT layered) plain,
                            coalesce(sum(byte_size),0) bytes FROM drive.pdf_page WHERE version_id=v.id) p ON true
         WHERE d.status='ACTIVE' AND o.media_type='application/pdf' AND o.state='READY'
           AND o.check_result_ref IS NOT NULL AND o.byte_size<=1073741824
        """;

    public DrivePdfBuilder(Sql db,StorageBoundaries protection,StorageFiles files,ReadingRuntime runtime,DrivePdfPages pages,Environment env) {
        this.db=db;this.protection=protection;this.files=files;this.runtime=runtime;this.pages=pages;this.env=env;
    }
    private boolean enabled() {
        return env.getProperty(DeploymentSettings.FILE_WORKER_ENABLED,Boolean.class,false)
            && env.getProperty("platform.reading.prebuild",Boolean.class,true);
    }

    /** 管理界面只展示总量及错误码，不返回目录、文件名和任何正文。 */
    public Map<String,Object> progress() {
        var row=db.required("""
            SELECT count(*) AS total,count(*) FILTER(WHERE b.page_count=p.done AND b.last_error IS NULL) AS ready,
            count(*) FILTER(WHERE b.last_error IS NOT NULL) AS failed,
            coalesce(sum(p.done),0) AS pages,coalesce(sum(p.bytes),0) AS bytes,
            count(*) FILTER(WHERE b.lease_until>now()) AS running,max(b.last_error) AS error
            """+ELIGIBLE);
        row.put("enabled",enabled());
        return row;
    }

    /** 优先处理正在浏览的目录，其次生成前五页，最后补齐存量。空队列每 15 秒再查一次。 */
    @Scheduled(fixedDelay=750)
    synchronized void warm() {
        if(!enabled() || !pages.idle()) return;
        UUID preferred=pages.nextPriority();
        if(preferred==null && System.nanoTime()<nextScan) return;
        if(!runtime.tryAcquireIdle()) return;
        UUID version=null;
        pages.warming(true);
        try {
            var renderer=runtime.get();
            boolean layered=renderer.supportsBook();
            var row=db.one("""
                SELECT v.id AS version_id,o.storage_key,o.sha256,o.byte_size,b.page_count,p.done,p.plain
                """+ELIGIBLE+"""
                AND (b.retry_at IS NULL OR b.retry_at<=now()) AND (b.lease_until IS NULL OR b.lease_until<=now())
                AND (b.page_count IS NULL OR p.done<b.page_count OR (? AND p.plain>0)
                    OR b.checked_at IS NULL OR b.checked_at<now()-interval '1 day')
                ORDER BY (v.id=?::uuid) DESC,
                    CASE WHEN p.done=0 THEN 0 WHEN p.done<LEAST(5,b.page_count) THEN 1
                         WHEN p.done<b.page_count THEN 2 ELSE 3 END,d.updated_at DESC LIMIT 1
                """,layered,preferred);
            if(row==null) {
                nextScan=System.nanoTime()+15_000_000_000L;
                return;
            }
            protection.requireReadable("DRIVE");
            UUID candidate=(UUID)row.get("version_id");
            db.update("INSERT INTO drive.pdf_preview(version_id,source_sha) VALUES(?,?) ON CONFLICT DO NOTHING",candidate,row.get("sha256"));
            if(db.update("UPDATE drive.pdf_preview SET lease_until=now()+interval '5 minutes' WHERE version_id=? AND (lease_until IS NULL OR lease_until<=now())",candidate)!=1) return;
            version=candidate;
            fill(row,renderer,layered);
            db.update("""
                UPDATE drive.pdf_preview SET lease_until=NULL,failures=0,last_error=NULL,checked_at=now(),retry_at=now()
                WHERE version_id=?
                """,version);
        } catch(RuntimeException failure) {
            var fault=ApiErrors.classify(failure);
            if(version!=null) db.update("""
                UPDATE drive.pdf_preview SET lease_until=NULL,failures=failures+1,last_error=?,
                retry_at=now()+CASE WHEN failures<2 THEN interval '1 minute' ELSE interval '1 hour' END
                WHERE version_id=?
                """,fault.code,version);
            else nextScan=System.nanoTime()+60_000_000_000L;
            FailureDiagnostics.log(UUID.randomUUID(),"DRIVE_PDF_BUILD",fault);
        } finally {
            pages.warming(false);
            runtime.release();
        }
    }

    /** 每批最多五页，共用一个隔离进程；批次前后完整核验，暂停或前台打开时在当前页后让行。 */
    private void fill(Map<String,Object> row,PdfRenderClient renderer,boolean layered) {
        UUID version=(UUID)row.get("version_id");
        String sha=(String)row.get("sha256"),key=(String)row.get("storage_key");
        long size=((Number)row.get("byte_size")).longValue();
        var store=files.get();
        String stamp=store.pdfStamp(key,size);
        Path source=store.verifiedPdf(key,size,sha);
        if(row.get("page_count")!=null && ((Number)row.get("done")).intValue()==(int)row.get("page_count")
            && (!layered || ((Number)row.get("plain")).intValue()==0)) return;
        var batch=new LinkedHashMap<Integer,PdfRenderClient.Images>();
        var previous=new HashMap<Integer,UUID>();
        try(var book=layered?renderer.new Book(source):null) {
            int count=book==null?renderer.drivePageCount(()->source,false):book.count();
            pages.register(version,sha,count);
            var needed=db.rows("""
                SELECT n.number,p.storage_key FROM generate_series(1,?) n(number)
                LEFT JOIN drive.pdf_page p ON p.version_id=? AND p.page_no=n.number
                WHERE p.page_no IS NULL OR (? AND NOT p.layered)
                ORDER BY (p.page_no IS NULL) DESC,n.number LIMIT 5
                """,count,version,layered);
            long bytes=0;
            for(var item:needed) {
                if(!enabled() || !pages.idle() || runtime.hasForeground()) break;
                int n=(int)item.get("number");
                var images=book==null?new PdfRenderClient.Images(renderer.drivePage(()->source,false,n)):book.page(n);
                batch.put(n,images);
                if(item.get("storage_key")!=null) previous.put(n,(UUID)item.get("storage_key"));
                bytes+=images.png().length+images.quick().length+images.thumb().length;
                if(bytes>=12*1024*1024 || n==1) break;
            }
        }
        if(batch.isEmpty()) return;
        if(!source.equals(store.verifiedPdf(key,size,sha)) || !stamp.equals(store.pdfStamp(key,size)))
            throw SystemFailure.STORAGE_INTEGRITY_FAILED.fault();
        if(db.count("SELECT count(*) FROM drive.document WHERE current_version_id=? AND status='ACTIVE'",version)==0) return;
        for(var item:batch.entrySet()) {
            int number=item.getKey();
            if(previous.containsKey(number)) pages.remove(previous.get(number));
            pages.save(version,number,stamp,item.getValue());
        }
    }

    /** 回收已彻底清除的公盘文档的派生页，回收站内仍保留以便恢复。 */
    @Scheduled(fixedDelay=60000)
    void reclaim() {
        if(!enabled()) return;
        for(var row:db.rows("""
            SELECT p.storage_key FROM drive.pdf_page p JOIN drive.document_version v ON v.id=p.version_id
            JOIN drive.document d ON d.id=v.document_id WHERE d.status='PURGED' LIMIT 100
            """)) pages.remove((UUID)row.get("storage_key"));
    }
}
