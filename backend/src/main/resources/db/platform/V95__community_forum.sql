-- 同事圈主帖与评论共用标识、马甲唯一约束和审核状态；正式库只预置可维护的初始词库。
CREATE TABLE portal.community_content (
    id uuid PRIMARY KEY,
    parent_id uuid REFERENCES portal.community_content(id),
    channel text NOT NULL CHECK (channel IN ('TEA','TECH','CAMPUS','IDEAS','MARKET')),
    author_id uuid NOT NULL REFERENCES iam.user_account(id),
    anonymous boolean NOT NULL,
    display_name text NOT NULL,
    department_name text,
    title varchar(120),
    body text NOT NULL,
    has_image boolean NOT NULL DEFAULT false,
    status text NOT NULL CHECK (status IN ('PUBLISHED','PENDING','REJECTED','HIDDEN')),
    row_version integer NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    resolved_response text,
    resolved_at timestamptz,
    operation_id uuid NOT NULL,
    request_digest char(64) NOT NULL,
    UNIQUE (author_id, operation_id),
    CHECK (NOT anonymous OR department_name IS NULL),
    CHECK ((parent_id IS NULL) = (title IS NOT NULL)),
    CHECK (length(body) BETWEEN 1 AND CASE WHEN parent_id IS NULL THEN 3000 ELSE 1000 END),
    CHECK (NOT has_image OR parent_id IS NULL),
    CHECK ((resolved_response IS NULL) = (resolved_at IS NULL)),
    CHECK (resolved_at IS NULL OR (parent_id IS NULL AND channel='IDEAS'))
);
CREATE UNIQUE INDEX community_alias_unique ON portal.community_content(display_name) WHERE anonymous;
CREATE INDEX community_feed ON portal.community_content(created_at DESC,id DESC) WHERE parent_id IS NULL AND status='PUBLISHED';
CREATE INDEX community_thread ON portal.community_content(parent_id,created_at DESC,id DESC) WHERE parent_id IS NOT NULL;
CREATE INDEX community_moderation ON portal.community_content(status,created_at DESC,id DESC);
CREATE INDEX community_mine ON portal.community_content(author_id,parent_id);
CREATE TABLE portal.community_term (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    term varchar(120) NOT NULL,
    normalized_term text NOT NULL UNIQUE CHECK (normalized_term <> ''),
    enabled boolean NOT NULL DEFAULT true,
    row_version integer NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
INSERT INTO portal.community_term(term,normalized_term) SELECT t,t FROM
    (VALUES ('刷单返利'),('网络赌博'),('人肉搜索'),('代开发票'),('买卖个人信息')) AS seed(t);
CREATE TABLE portal.community_option (
    id uuid PRIMARY KEY,
    post_id uuid NOT NULL REFERENCES portal.community_content(id),
    label varchar(80) NOT NULL,
    position integer NOT NULL CHECK (position BETWEEN 1 AND 6),
    UNIQUE (post_id, position), UNIQUE (post_id, id)
);
CREATE TABLE portal.community_vote (
    post_id uuid NOT NULL,
    user_id uuid NOT NULL REFERENCES iam.user_account(id),
    option_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (post_id,user_id),
    FOREIGN KEY (post_id,option_id) REFERENCES portal.community_option(post_id,id)
);
CREATE INDEX community_vote_today ON portal.community_vote(created_at,post_id);
CREATE TABLE portal.community_reaction (
    post_id uuid NOT NULL REFERENCES portal.community_content(id),
    user_id uuid NOT NULL REFERENCES iam.user_account(id),
    code text NOT NULL CHECK (code IN ('MELON','LIKE','LAUGH')),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (post_id,user_id,code)
);
CREATE INDEX community_reaction_today ON portal.community_reaction(created_at,post_id);

COMMENT ON TABLE portal.community_content IS '同事圈主帖和评论；匿名展示字段在提交时独立生成，身份绑定仅供内部授权';
COMMENT ON TABLE portal.community_term IS '社区审核词表；启用词在每次发布前检查，命中直接拒绝入库';
COMMENT ON TABLE portal.community_option IS '主帖的固定投票选项与显示顺序';
COMMENT ON TABLE portal.community_vote IS '每名员工每帖一票，公开接口只返回计数与本人选择';
COMMENT ON TABLE portal.community_reaction IS '员工在公开主帖上选择的表态';
-- 同名字段在这些表中语义一致，集中维护中文说明。
DO $$ DECLARE c record; labels jsonb := '{
"id":"业务记录标识","parent_id":"所属公开主帖，空值为主帖自身","channel":"固定话题频道",
"author_id":"服务端绑定的作者，仅用于本人授权","anonymous":"是否按独立马甲展示","display_name":"发布时的姓名或独立随机马甲",
"department_name":"实名作者的部门快照，匿名内容一律为空","title":"主帖标题","body":"员工提交的纯文本",
"has_image":"主帖是否附一张经服务端处理的图片","status":"公开、待审图、驳回或下架状态",
"row_version":"并发更新版本","created_at":"提交时间","resolved_response":"回音壁已办结的公开说明","resolved_at":"办结时间",
"operation_id":"客户端提交去重标识","request_digest":"校验请求重放一致性的摘要","term":"管理员维护的词条",
"normalized_term":"规范化后唯一的匹配键","enabled":"是否参与新发布审核","post_id":"所属主帖标识",
"label":"投票选项文字","position":"选项从一开始的顺序","user_id":"提交投票或表态的内部账号标识",
"option_id":"所选项标识","code":"表态种类"}'::jsonb;
BEGIN
 FOR c IN SELECT table_name,column_name FROM information_schema.columns
 WHERE table_schema='portal' AND table_name IN ('community_content','community_term','community_option','community_vote','community_reaction')
 LOOP
   EXECUTE format('COMMENT ON COLUMN portal.%I.%I IS %L',c.table_name,c.column_name,labels->>c.column_name);
 END LOOP;
END $$;

-- IT 管理权限采用平台固定允许清单，其他角色可明确分配此能力。
INSERT INTO iam.permission(id,module,code,name,resource_type,action,sensitive_flag,assignable_scope_type)
VALUES ('00000000-0000-0000-0000-000000009501','PLATFORM','PLATFORM.COMMUNITY_MANAGE','同事圈管理','COMMUNITY_CONTENT','COMMUNITY_MANAGE',true,'MODULE');
CREATE OR REPLACE FUNCTION iam.it_management_action(action_code text) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
 SELECT action_code IN (
 'PLATFORM.USERS_MANAGE','PLATFORM.DEPARTMENTS_MANAGE','PLATFORM.ROLES_MANAGE',
 'PLATFORM.AUDIT_READ','PLATFORM.AUDIT_EXPORT','PLATFORM.SECURITY_MANAGE',
 'PLATFORM.OPERATIONS_MANAGE','PLATFORM.BACKUP_MANAGE','PLATFORM.RESTORE_VERIFY',
 'PLATFORM.EVIDENCE_RECORD','PLATFORM.SCAN_DEVICES_MANAGE','PLATFORM.ANNOUNCEMENTS_MANAGE','PLATFORM.SITES_MANAGE','PLATFORM.FEEDBACK_MANAGE',
 'PLATFORM.COMMUNITY_MANAGE','DRIVE.ACCESS','DRIVE.ROLES_MANAGE','DRIVE.AUDIT_READ','DRIVE.AUDIT_EXPORT',
 'ARCHIVE.ROLES_MANAGE','ARCHIVE.AUDIT_READ','ARCHIVE.AUDIT_EXPORT');
$$;
