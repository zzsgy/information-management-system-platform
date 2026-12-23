-- 只记录发生过的责任交接，不复制审批正文、档案内容或个人权限。
CREATE TABLE iam.pending_work_handover (
    id uuid PRIMARY KEY,
    approval_id uuid,
    step_position integer,
    draft_id uuid REFERENCES archive.catalog_change(id),
    from_user_id uuid NOT NULL REFERENCES iam.user_account(id),
    to_user_id uuid NOT NULL REFERENCES iam.user_account(id),
    operator_id uuid NOT NULL REFERENCES iam.user_account(id),
    reason varchar(1000) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    request_id uuid NOT NULL,
    FOREIGN KEY (approval_id,step_position) REFERENCES portal.approval_step(request_id,position) MATCH FULL,
    CHECK ((approval_id IS NULL) <> (draft_id IS NULL)),
    CHECK (from_user_id <> to_user_id)
);
CREATE INDEX pending_work_handover_created ON iam.pending_work_handover(created_at DESC,id);
COMMENT ON TABLE iam.pending_work_handover IS '在途通用审批改派和离职停用人员的档案更正草稿接管记录';
COMMENT ON COLUMN iam.pending_work_handover.id IS '交接记录编号';
COMMENT ON COLUMN iam.pending_work_handover.approval_id IS '审批申请编号，与草稿编号互斥';
COMMENT ON COLUMN iam.pending_work_handover.step_position IS '改派的审批节点序号，从一开始';
COMMENT ON COLUMN iam.pending_work_handover.draft_id IS '被接管的目录更正草稿编号';
COMMENT ON COLUMN iam.pending_work_handover.from_user_id IS '原办理人';
COMMENT ON COLUMN iam.pending_work_handover.to_user_id IS '新办理人';
COMMENT ON COLUMN iam.pending_work_handover.operator_id IS '确认交接的管理员';
COMMENT ON COLUMN iam.pending_work_handover.reason IS '改派或接管的业务依据';
COMMENT ON COLUMN iam.pending_work_handover.created_at IS '交接生效时间';
COMMENT ON COLUMN iam.pending_work_handover.request_id IS '平台审计请求编号';
