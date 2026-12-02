package com.company.platform.storage;

import com.company.platform.*;
import com.company.platform.operations.DeploymentSettings;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.util.UUID;

/** 回收公盘终态上传的临时双份分片；保留原件、不可变分片摘要和领取记录。 */
@Component
public class DriveStagingCleanup {
    private final Sql db;
    private final StorageFiles files;
    private final StorageBoundaries protection;
    private final Environment environment;

    public DriveStagingCleanup(Sql db,StorageFiles files,StorageBoundaries protection,Environment environment) {
        this.db=db; this.files=files; this.protection=protection; this.environment=environment;
    }

    /** 每次取少量终态；中断后按同一分片键重试，两侧均不存在才登记已清理。 */
    @Scheduled(fixedDelay=60000)
    public void tick() {
        if(!environment.getProperty(DeploymentSettings.FILE_WORKER_ENABLED,Boolean.class,false))return;
        collect();
    }

    void collect() {
        db.update("""
            UPDATE storage.upload_session SET state='EXPIRED' WHERE id IN (
              SELECT id FROM storage.upload_session WHERE module='DRIVE' AND state='OPEN'
              AND expires_at<=CURRENT_TIMESTAMP ORDER BY expires_at LIMIT 100)
              AND state='OPEN'
            """);
        var pending=db.rows("""
            SELECT s.id,s.object_id,o.storage_key,o.byte_size,o.sha256
            FROM storage.upload_session s LEFT JOIN storage.object o ON o.id=s.object_id
            WHERE s.module='DRIVE' AND s.staging_cleanup_after<=CURRENT_TIMESTAMP
              AND s.staging_purged_at IS NULL AND s.state IN ('COMPLETE','REJECTED','CANCELLED','EXPIRED')
            ORDER BY s.staging_cleanup_after,s.id LIMIT 10
            """);
        for(var row:pending) {
            UUID id=(UUID)row.get("id");
            try {
                protection.requireWritable("DRIVE","UPLOAD_STAGING_CLEANUP");
                var store=files.get();
                if(row.get("object_id")!=null&&!store.verified((String)row.get("storage_key"),((Number)row.get("byte_size")).longValue(),(String)row.get("sha256")))
                    throw SystemFailure.STORAGE_INTEGRITY_FAILED.fault();
                for(var part:db.rows("SELECT staging_key FROM storage.upload_part WHERE upload_session_id=? ORDER BY part_no",id))
                    if(!store.purgeTemporary((String)part.get("staging_key")))throw SystemFailure.STORAGE_WRITE_FAILED.fault();
                db.update("UPDATE storage.upload_session SET staging_purged_at=CURRENT_TIMESTAMP WHERE id=? AND staging_purged_at IS NULL",id);
            } catch(ApiFault failure) {
                db.update("UPDATE storage.upload_session SET staging_cleanup_after=CURRENT_TIMESTAMP+interval '1 hour' WHERE id=? AND staging_purged_at IS NULL",id);
                FailureDiagnostics.log(id,"UPLOAD_STAGING_CLEANUP",failure);
            }
        }
    }
}
