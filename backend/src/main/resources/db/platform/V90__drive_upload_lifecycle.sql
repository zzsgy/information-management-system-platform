-- ims:rolling-compatible
-- 保留不可变上传元数据；双份临时实体清除成功后记录在会话上。
ALTER TABLE storage.upload_session ADD COLUMN staging_purged_at timestamptz;
COMMENT ON COLUMN storage.upload_session.staging_purged_at IS '终态上传全部分片的两份临时实体已清除的时刻，不影响原件和历史分片摘要';
ALTER TABLE storage.upload_session ADD COLUMN staging_cleanup_after timestamptz;
COMMENT ON COLUMN storage.upload_session.staging_cleanup_after IS '公盘终态分片至少保留24小时；历史终态从升级时刻起计算';
CREATE FUNCTION storage.schedule_drive_staging_cleanup() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.module='DRIVE' AND OLD.state IS DISTINCT FROM NEW.state AND NEW.state IN ('COMPLETE','REJECTED','CANCELLED','EXPIRED')
 THEN NEW.staging_cleanup_after=CURRENT_TIMESTAMP+interval '24 hours'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER schedule_drive_staging_cleanup BEFORE UPDATE OF state ON storage.upload_session
 FOR EACH ROW EXECUTE FUNCTION storage.schedule_drive_staging_cleanup();
UPDATE storage.upload_session SET staging_cleanup_after=CURRENT_TIMESTAMP+interval '24 hours'
 WHERE module='DRIVE' AND state IN ('COMPLETE','REJECTED','CANCELLED','EXPIRED');
CREATE INDEX ix_drive_upload_cleanup ON storage.upload_session(staging_cleanup_after,id)
 WHERE module='DRIVE' AND staging_purged_at IS NULL;
CREATE INDEX ix_drive_version_source_object ON drive.document_version(object_id)
 WHERE source_type='LOCAL_UPLOAD';
ALTER TABLE drive.save_receipt ADD COLUMN receiving_until timestamptz;
COMMENT ON COLUMN drive.save_receipt.receiving_until IS '协作保存回调接收时限，超时后转人工核对并阻止旧回调覆盖结论';
CREATE FUNCTION drive.set_receiving_deadline() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.state='RECEIVING' AND (NEW.receiving_until IS NULL OR
      (TG_OP='UPDATE' AND OLD.state IS DISTINCT FROM NEW.state AND NEW.receiving_until IS NOT DISTINCT FROM OLD.receiving_until))
 THEN NEW.receiving_until=clock_timestamp()+interval '30 minutes'; END IF;
 RETURN NEW;
END $$;
-- 蓝绿交接时旧版本只更新 RECEIVING 状态；每次重新领取都要得到独立的有效时限。
CREATE TRIGGER set_receiving_deadline BEFORE INSERT OR UPDATE OF state ON drive.save_receipt
 FOR EACH ROW EXECUTE FUNCTION drive.set_receiving_deadline();
UPDATE drive.save_receipt SET receiving_until=CURRENT_TIMESTAMP+interval '30 minutes' WHERE state='RECEIVING';

-- 旧作业未记录历史入队时间，首次等待时长从本次升级开始。
ALTER TABLE ops.job ADD COLUMN pending_since timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP;
COMMENT ON COLUMN ops.job.pending_since IS '最近一次进入待处理状态的时刻；旧作业从升级时刻起统计';
CREATE FUNCTION ops.mark_job_pending_since() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.state='PENDING' AND OLD.state IS DISTINCT FROM 'PENDING' THEN NEW.pending_since=CURRENT_TIMESTAMP; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER mark_job_pending_since BEFORE UPDATE OF state ON ops.job
 FOR EACH ROW EXECUTE FUNCTION ops.mark_job_pending_since();
CREATE INDEX ix_file_job_pending_since ON ops.job(pending_since)
 WHERE state='PENDING' AND job_type IN ('FILE_ASSEMBLY_CHECK','FILE_CHECK','ARCHIVE_PREVIEW','ARCHIVE_EXPORT','PREVIEW_METADATA','SCAN_FILE_CHECK');
