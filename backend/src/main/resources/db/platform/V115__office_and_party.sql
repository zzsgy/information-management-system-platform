-- 现有实例在迁移时安装，新库由 PlatformSetup 建完第一个账号后安装。
-- 不给现有员工、IT 或其他业务角色附加使用权。管理包含本子项的使用能力。
CREATE FUNCTION iam.install_office_roles(grantor uuid) RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    item record; -- 每个子项两种独立任职，未任职即未授权
    rid uuid;
    pid uuid;
BEGIN
    FOR item IN
        SELECT section, section || suffix AS code, title || ' · ' || grade AS name
        FROM (VALUES ('VEHICLE','车辆管理'), ('PARTY_EVENT','三会一课'),
                     ('PARTY_DEVELOPMENT','党员发展'), ('PARTY_BRIEF','党建简报')) s(section,title)
        CROSS JOIN (VALUES ('_USE','使用'), ('_MANAGE','管理')) g(suffix,grade)
    LOOP
        INSERT INTO iam.permission(id,module,code,name,resource_type,action,sensitive_flag,assignable_scope_type)
        VALUES(gen_random_uuid(),'PLATFORM','PLATFORM.'||item.code,item.name,item.section,item.code,true,'MODULE')
        RETURNING id INTO pid;
        INSERT INTO iam.role(id,module,code,name) VALUES(gen_random_uuid(),'PLATFORM',item.code,item.name)
        RETURNING id INTO rid;
        INSERT INTO iam.role_permission(role_id,permission_id,scope_policy,effect,changed_by)
        VALUES(rid,pid,'COMPANY','ALLOW',grantor);
    END LOOP;
END; $$;
SELECT iam.install_office_roles(id) FROM iam.user_account ORDER BY created_at,id LIMIT 1;

-- 各表 id 为业务编号，version 为并发更新版本。人员外键只存平台账号，避免工号调整后串档。
CREATE TABLE portal.office_vehicle (
    id uuid PRIMARY KEY,
    plate varchar(16) UNIQUE NOT NULL, -- 大写车牌，登记后固定
    model varchar(60) NOT NULL, -- 车型
    seats integer NOT NULL CHECK (seats BETWEEN 2 AND 100), -- 核载人数含驾驶员
    state text NOT NULL CHECK (state IN ('ACTIVE','SERVICE','INACTIVE')), -- 可调度、维保、停用
    version integer NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE portal.office_trip (
    id uuid PRIMARY KEY,
    applicant_id uuid NOT NULL REFERENCES iam.user_account(id), -- 申请人取自登录身份
    destination varchar(120) NOT NULL,
    purpose varchar(500) NOT NULL, -- 用车事由
    passengers integer NOT NULL CHECK (passengers BETWEEN 1 AND 99), -- 不含驾驶员
    starts_at timestamptz NOT NULL, -- 计划出发
    ends_at timestamptz NOT NULL, -- 预计归还，右端点不占用
    state text NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING','DISPATCHED','RETURNED','REJECTED','CANCELLED')),
    vehicle_id uuid REFERENCES portal.office_vehicle(id), -- 派车时绑定，归还后保留
    driver varchar(60),
    reason varchar(500), -- 驳回理由
    returned_at timestamptz, -- 实际确认归还时刻
    version integer NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (ends_at > starts_at),
    CHECK ((state IN ('DISPATCHED','RETURNED')) = (vehicle_id IS NOT NULL AND driver IS NOT NULL)),
    CHECK ((state='RETURNED') = (returned_at IS NOT NULL)),
    CHECK ((state='REJECTED') = (reason IS NOT NULL))
);
CREATE INDEX office_trip_applicant ON portal.office_trip(applicant_id,created_at DESC);
CREATE INDEX office_trip_busy ON portal.office_trip(vehicle_id,starts_at,ends_at) WHERE state='DISPATCHED';

-- 活动未取消且未归档时，由服务端时间判断是否可以签到。
CREATE TABLE portal.party_event (
    id uuid PRIMARY KEY,
    kind text NOT NULL CHECK (kind IN ('ASSEMBLY','COMMITTEE','GROUP','CLASS')), -- 大会、支委会、小组会、党课
    title varchar(120) NOT NULL,
    location varchar(120) NOT NULL,
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    agenda varchar(3000) NOT NULL, -- 议程
    cancelled boolean NOT NULL DEFAULT false,
    minutes varchar(10000), -- 结束后一次性登记纪要并归档
    version integer NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (ends_at > starts_at AND NOT (cancelled AND minutes IS NOT NULL))
);
CREATE TABLE portal.party_attendance (
    event_id uuid NOT NULL REFERENCES portal.party_event(id),
    user_id uuid NOT NULL REFERENCES iam.user_account(id), -- 仅本人实时签到
    signed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(event_id,user_id)
);

-- 发展档案与记录分开保存，当前版本指向同一事务追加的最新一条培养记录。
CREATE TABLE portal.party_profile (
    id uuid PRIMARY KEY,
    user_id uuid UNIQUE NOT NULL REFERENCES iam.user_account(id), -- 每个员工只建一份
    version integer NOT NULL DEFAULT 1,
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE portal.party_record (
    profile_id uuid NOT NULL REFERENCES portal.party_profile(id),
    version integer NOT NULL,
    stage text NOT NULL CHECK (stage IN ('APPLICANT','ACTIVIST','CANDIDATE','PROBATION','MEMBER')), -- 本次确认的阶段
    recorded_on date NOT NULL, -- 业务记录日期
    note varchar(3000) NOT NULL, -- 培养和考察情况
    recorder_id uuid NOT NULL REFERENCES iam.user_account(id), -- 实际经办人
    PRIMARY KEY(profile_id,version)
);

-- 普通读者只能读取已发布的正文，撤回后保留供管理人员修订。
CREATE TABLE portal.party_brief (
    id uuid PRIMARY KEY,
    title varchar(120) NOT NULL,
    content varchar(20000) NOT NULL,
    editor_id uuid NOT NULL REFERENCES iam.user_account(id), -- 最后修订正文的人
    state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT','PUBLISHED','WITHDRAWN')),
    version integer NOT NULL DEFAULT 1,
    updated_at timestamptz NOT NULL DEFAULT now() -- 含发布与撤回
);
