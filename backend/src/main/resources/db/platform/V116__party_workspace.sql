-- 沿用 V115 活动、发展、简报及已有任职。新库在初始化 IT 账号后再安装新增角色。
CREATE FUNCTION iam.install_party_roles(grantor uuid) RETURNS void LANGUAGE plpgsql AS $$
DECLARE item record; rid uuid; pid uuid;
BEGIN
    FOR item IN
        SELECT section,section||suffix AS code,title||' · '||grade AS name
        FROM (VALUES ('PARTY_BRANCH','支部概况'),('PARTY_MEMBER','支部党员')) s(section,title)
        CROSS JOIN (VALUES ('_USE','使用'),('_MANAGE','管理')) g(suffix,grade)
    LOOP
        INSERT INTO iam.permission(id,module,code,name,resource_type,action,sensitive_flag,assignable_scope_type)
        VALUES(gen_random_uuid(),'PLATFORM','PLATFORM.'||item.code,item.name,item.section,item.code,true,'MODULE') RETURNING id INTO pid;
        INSERT INTO iam.role(id,module,code,name) VALUES(gen_random_uuid(),'PLATFORM',item.code,item.name) RETURNING id INTO rid;
        INSERT INTO iam.role_permission(role_id,permission_id,scope_policy,effect,changed_by) VALUES(rid,pid,'COMPANY','ALLOW',grantor);
    END LOOP;
END; $$;
SELECT iam.install_party_roles(id) FROM iam.user_account ORDER BY created_at,id LIMIT 1;

-- 单支部的简介、岗位排列与支委照片。照片只允许从有权限的支部详情读取。
CREATE TABLE portal.party_branch (
    id integer PRIMARY KEY CHECK (id=1),
    name varchar(100) NOT NULL DEFAULT '',
    summary varchar(6000) NOT NULL DEFAULT '',
    version integer NOT NULL DEFAULT 1
);
INSERT INTO portal.party_branch(id) VALUES(1);
CREATE TABLE portal.party_officer (
    position integer PRIMARY KEY, -- 结构展示顺序，从 1 开始
    name varchar(64) NOT NULL, -- 姓名
    duty varchar(80) NOT NULL, -- 职务
    group_name varchar(80) NOT NULL, -- 所属组织层级或分组
    media_type text,
    photo bytea -- 服务端解码并移除原始元数据
);
ALTER TABLE portal.party_event DROP CONSTRAINT party_event_kind_check,
    ADD CONSTRAINT party_event_kind_check CHECK (kind IN ('ASSEMBLY','COMMITTEE','GROUP','CLASS','THEME','REVIEW'));
ALTER TABLE portal.party_brief ADD COLUMN kind text NOT NULL DEFAULT 'BRIEF'
    CHECK (kind IN ('SUPERIOR','BRANCH','NOTICE','BRIEF'));
-- 公示文件只保存可阅读的图片页，不向浏览器交付上传的原始文档。
CREATE TABLE portal.party_page (
    brief_id uuid NOT NULL REFERENCES portal.party_brief(id),
    page_no integer NOT NULL, -- 从 1 起的阅读页
    media_type text NOT NULL,
    pixels bytea NOT NULL,
    PRIMARY KEY(brief_id,page_no)
);

-- 名册字段和培养记录分开版本控制，资料修正不会覆盖阶段历史。
ALTER TABLE portal.party_profile ADD COLUMN fields jsonb NOT NULL DEFAULT '{}',
    ADD COLUMN details_version integer NOT NULL DEFAULT 1;
CREATE TABLE portal.party_member (
    id uuid PRIMARY KEY,
    user_id uuid UNIQUE NOT NULL REFERENCES iam.user_account(id), -- 人员关联不随工号变化
    fields jsonb NOT NULL DEFAULT '{}', -- 仅允许服务端列字典中的名册字段
    details_version integer NOT NULL DEFAULT 1,
    updated_at timestamptz NOT NULL DEFAULT now()
);
