-- 费用统计单独任职，升级不向已有账号自动授权。
CREATE FUNCTION iam.install_expense_roles(grantor uuid) RETURNS void LANGUAGE plpgsql AS $$
DECLARE item record; rid uuid; pid uuid;
BEGIN
    FOR item IN
        SELECT section,section||suffix AS code,title||' · '||grade AS name
        FROM (VALUES ('EXPENSE','费用统计')) s(section,title)
        CROSS JOIN (VALUES ('_USE','使用'),('_MANAGE','管理')) g(suffix,grade)
    LOOP
        INSERT INTO iam.permission(id,module,code,name,resource_type,action,sensitive_flag,assignable_scope_type)
        VALUES(gen_random_uuid(),'PLATFORM','PLATFORM.'||item.code,item.name,item.section,item.code,true,'MODULE') RETURNING id INTO pid;
        INSERT INTO iam.role(id,module,code,name) VALUES(gen_random_uuid(),'PLATFORM',item.code,item.name) RETURNING id INTO rid;
        INSERT INTO iam.role_permission(role_id,permission_id,scope_policy,effect,changed_by) VALUES(rid,pid,'COMPANY','ALLOW',grantor);
    END LOOP;
END; $$;
SELECT iam.install_expense_roles(id) FROM iam.user_account ORDER BY created_at,id LIMIT 1;



-- 支委可以关联正式党员，保留历史手填姓名。旧图片页均为普通附件。
ALTER TABLE portal.party_officer ADD COLUMN member_id uuid REFERENCES portal.party_member(id);
ALTER TABLE portal.party_page DROP CONSTRAINT party_page_pkey,
    ADD COLUMN slot text NOT NULL DEFAULT 'attachment' CHECK(slot IN ('attachment','stamp','inline')),
    ADD COLUMN text_offset integer, -- 正文插图在 UTF-16 字符串中的位置
    ADD PRIMARY KEY(brief_id,slot,page_no);

-- 实际出车和归还数据与派单计划分开。历史记录没有实际读数时不推算里程。
ALTER TABLE portal.office_trip
    ADD COLUMN rider text, -- 用车人快照
    ADD COLUMN department text, -- 用车时所在部门
    ADD COLUMN departed_at timestamptz,
    ADD COLUMN out_km numeric(10,1) CHECK(out_km>=0),
    ADD COLUMN in_km numeric(10,1) CHECK(in_km>=out_km),
    ADD COLUMN distance numeric(10,1) GENERATED ALWAYS AS (in_km-out_km) STORED,
    ADD COLUMN car_check text, -- 出车前车况
    ADD COLUMN clean_check text, -- 出车前卫生
    ADD COLUMN check_note text, -- 检查处理说明
    ADD CONSTRAINT trip_meter_pair CHECK ((departed_at IS NULL)=(out_km IS NULL)),
    ADD CONSTRAINT trip_actual_period CHECK (departed_at IS NULL OR returned_at IS NULL OR returned_at>departed_at);
UPDATE portal.office_trip t SET rider=u.name,department=d.name
FROM iam.user_account u JOIN iam.department d ON d.id=u.department_id WHERE u.id=t.applicant_id;
CREATE UNIQUE INDEX office_car_out ON portal.office_trip(vehicle_id) WHERE departed_at IS NOT NULL AND state='DISPATCHED';
CREATE INDEX office_car_history ON portal.office_trip(vehicle_id,returned_at DESC) WHERE in_km IS NOT NULL;

-- 行政费用和车辆费用使用同一流水。保养可登记零费用，费用统计仅按实付金额合计。
CREATE TABLE portal.office_expense (
    id uuid PRIMARY KEY,
    occurred_on date NOT NULL, -- 北京时间业务日期
    category text NOT NULL, -- 行政大类
    item text NOT NULL, -- 明细项目
    amount numeric(12,2) NOT NULL CHECK(amount>=0),
    department text NOT NULL, -- 费用承担部门
    note text NOT NULL, -- 用途、保养内容等
    vehicle_id uuid REFERENCES portal.office_vehicle(id),
    trip_id uuid REFERENCES portal.office_trip(id), -- 随车费用可关联具体行程
    odometer numeric(10,1) CHECK(odometer>=0), -- 保养时读数
    next_service date, -- 下次保养日期
    editor_id uuid NOT NULL REFERENCES iam.user_account(id),
    version integer NOT NULL DEFAULT 1,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((category='车辆费用')=(vehicle_id IS NOT NULL)),
    CHECK (trip_id IS NULL OR vehicle_id IS NOT NULL)
);
CREATE INDEX office_cost_by_date ON portal.office_expense(occurred_on DESC,category);
CREATE INDEX office_cost_by_vehicle ON portal.office_expense(vehicle_id,occurred_on DESC);
