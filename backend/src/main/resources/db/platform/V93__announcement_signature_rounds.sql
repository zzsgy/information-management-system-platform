-- ims:rolling-compatible
-- 旧版写入使用默认批次 0；按版签收只接受携带正文版本的新确认。
ALTER TABLE portal.announcement ADD COLUMN ack_version integer NOT NULL DEFAULT 0;
ALTER TABLE portal.announcement_read ADD COLUMN ack_version integer NOT NULL DEFAULT 0;
ALTER TABLE portal.announcement_revision ADD COLUMN requires_signature boolean NOT NULL DEFAULT false;
CREATE TABLE portal.announcement_signer (
    announcement_id uuid NOT NULL,
    version integer NOT NULL,
    user_id uuid NOT NULL REFERENCES iam.user_account(id),
    employee_no text NOT NULL,
    name text NOT NULL,
    department_name text NOT NULL,
    read_at timestamptz,
    confirmed_version integer,
    PRIMARY KEY (announcement_id,version,user_id),
    FOREIGN KEY (announcement_id,version) REFERENCES portal.announcement_revision(announcement_id,version),
    FOREIGN KEY (announcement_id,confirmed_version) REFERENCES portal.announcement_revision(announcement_id,version),
    CHECK ((read_at IS NULL) = (confirmed_version IS NULL))
);
COMMENT ON TABLE portal.announcement_signer IS '制度签收发布时冻结的受众、人员资料和首次确认记录；调岗及离职不改变历史名单';
COMMENT ON COLUMN portal.announcement_signer.confirmed_version IS '员工实际看到的修订号，允许发布人未重新发起签收时继续修订';

-- 蓝绿并行期间，旧编辑入口也能改变分类。结束本轮后普通通知的阅读不能写进历史签收名单。
CREATE FUNCTION portal.close_reclassified_signature() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.ack_version := 0;
    RETURN NEW;
END $$;
CREATE TRIGGER close_reclassified_signature BEFORE UPDATE OF category ON portal.announcement
    FOR EACH ROW WHEN (NEW.category <> '制度通知' AND OLD.ack_version > 0)
    EXECUTE FUNCTION portal.close_reclassified_signature();
