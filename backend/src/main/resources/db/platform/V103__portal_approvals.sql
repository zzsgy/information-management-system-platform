-- 通用审批与档案业务独立；发布后的模板和审批顺序固定。
CREATE TABLE portal.approval_template (
    id uuid PRIMARY KEY,
    name varchar(80) NOT NULL UNIQUE,
    instructions varchar(2000) NOT NULL,
    created_by uuid NOT NULL REFERENCES iam.user_account(id),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE portal.approval_template_step (
    template_id uuid NOT NULL REFERENCES portal.approval_template(id),
    position integer NOT NULL CHECK (position BETWEEN 1 AND 12),
    approver_id uuid NOT NULL REFERENCES iam.user_account(id),
    PRIMARY KEY (template_id, position),
    UNIQUE (template_id, approver_id)
);
-- 申请使用客户端稳定编号，重试不产生第二张申请单；当前节点从 1 开始。
CREATE TABLE portal.approval_request (
    id uuid PRIMARY KEY,
    template_id uuid NOT NULL REFERENCES portal.approval_template(id),
    applicant_id uuid NOT NULL REFERENCES iam.user_account(id),
    subject varchar(120) NOT NULL,
    details varchar(3000) NOT NULL,
    state varchar(12) NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING','APPROVED','REJECTED')),
    current_step integer NOT NULL DEFAULT 1 CHECK (current_step BETWEEN 1 AND 12),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX approval_request_applicant ON portal.approval_request(applicant_id, created_at DESC);
-- 发起时复制审批人；意见和办理时间仅在该节点首次办理时写入。
CREATE TABLE portal.approval_step (
    request_id uuid NOT NULL REFERENCES portal.approval_request(id),
    position integer NOT NULL CHECK (position BETWEEN 1 AND 12),
    approver_id uuid NOT NULL REFERENCES iam.user_account(id),
    result varchar(12) CHECK (result IN ('APPROVED','REJECTED')),
    note varchar(1000) NOT NULL DEFAULT '',
    decided_at timestamptz,
    CHECK ((result IS NULL) = (decided_at IS NULL)),
    PRIMARY KEY (request_id, position)
);
CREATE INDEX approval_step_assignee ON portal.approval_step(approver_id, request_id);
