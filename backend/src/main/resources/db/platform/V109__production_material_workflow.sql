-- 每次修改产品工艺生成一份独立路线。批次引用建批当时的路线和负责人。
ALTER TABLE portal.production_route ADD COLUMN template_code varchar(40) REFERENCES portal.production_route;
ALTER TABLE portal.production_node ADD COLUMN parameters text NOT NULL DEFAULT '';
CREATE TABLE portal.production_product (
 id uuid PRIMARY KEY, name text UNIQUE NOT NULL, route_code varchar(40) NOT NULL REFERENCES portal.production_route,
 owner_id uuid NOT NULL REFERENCES iam.user_account, registered_by uuid NOT NULL REFERENCES iam.user_account,
 version integer NOT NULL DEFAULT 1
);
ALTER TABLE portal.production_batch
 ADD COLUMN product_id uuid REFERENCES portal.production_product,
 ADD COLUMN lead_id uuid REFERENCES iam.user_account,
 ADD COLUMN batch_quantity numeric, ADD COLUMN batch_unit text, ADD COLUMN procedure_no text,
 ADD COLUMN procedure_version text, ADD COLUMN record_no text, ADD COLUMN author_name text,
 ADD COLUMN approver_name text, ADD COLUMN reviewer_name text,
 ADD COLUMN picking_state text;
CREATE UNIQUE INDEX production_registered_batch_no ON portal.production_batch(product_id,batch_no) WHERE product_id IS NOT NULL;
CREATE TABLE portal.production_duty (
 batch_id uuid REFERENCES portal.production_batch, node_key varchar(40) NOT NULL,
 person_id uuid NOT NULL REFERENCES iam.user_account, PRIMARY KEY(batch_id,node_key)
);
CREATE TABLE portal.production_material (
 id uuid PRIMARY KEY, batch_id uuid NOT NULL REFERENCES portal.production_batch, seq integer NOT NULL,
 name text NOT NULL, unit text NOT NULL, planned numeric NOT NULL CHECK(planned>0),
 UNIQUE(batch_id,seq)
);
CREATE TABLE portal.production_job_event (
 id uuid PRIMARY KEY, batch_id uuid NOT NULL REFERENCES portal.production_batch, kind text NOT NULL,
 occurred_at timestamptz NOT NULL, recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 recorder_id uuid NOT NULL REFERENCES iam.user_account, owner_id uuid NOT NULL REFERENCES iam.user_account,
 givers text NOT NULL, receivers text NOT NULL, document_no text NOT NULL, note text NOT NULL,
 evidence_id uuid REFERENCES portal.production_submission
);
CREATE INDEX production_job_batch_time ON portal.production_job_event(batch_id,occurred_at);
CREATE TABLE portal.production_delivery (
 event_id uuid REFERENCES portal.production_job_event, material_id uuid REFERENCES portal.production_material,
 lot text NOT NULL, quantity numeric NOT NULL CHECK(quantity>0), PRIMARY KEY(event_id,material_id,lot)
);
CREATE INDEX production_delivery_material ON portal.production_delivery(material_id);
CREATE VIEW portal.production_material_balance AS
 SELECT m.*,COALESCE(sum(d.quantity),0) AS received,m.planned-COALESCE(sum(d.quantity),0) AS remaining
 FROM portal.production_material m LEFT JOIN portal.production_delivery d ON d.material_id=m.id GROUP BY m.id;
CREATE TABLE portal.production_issue (
 id uuid PRIMARY KEY, batch_id uuid NOT NULL REFERENCES portal.production_batch, node_key text NOT NULL,
 description text NOT NULL, reported_by uuid NOT NULL REFERENCES iam.user_account, created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 assignee_id uuid NOT NULL REFERENCES iam.user_account, read_at timestamptz,
 decision text, resolution text, decided_by uuid REFERENCES iam.user_account, decided_at timestamptz
);
CREATE TABLE portal.production_issue_decision (
 id uuid PRIMARY KEY, issue_id uuid NOT NULL REFERENCES portal.production_issue, decision text NOT NULL,
 resolution text NOT NULL, decided_by uuid NOT NULL REFERENCES iam.user_account, decided_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX production_issue_decision_issue ON portal.production_issue_decision(issue_id);
CREATE INDEX production_issue_batch ON portal.production_issue(batch_id);
CREATE INDEX production_issue_assignee ON portal.production_issue(assignee_id) WHERE decision IS NULL;
COMMENT ON COLUMN portal.production_batch.picking_state IS '空表示原台账；新批次以实物交接、签收和逐项核对推进';
COMMENT ON COLUMN portal.production_job_event.owner_id IS '办理时的指定负责人，实际参与人员和平台提交人另行保存';
COMMENT ON TABLE portal.production_issue IS '负责人待办、站内消息、经营大屏共用同一条异常；已读与已处理分别保存';

-- 产品登记员单独授权，能够维护工艺，不能借此取得建批或设备管理权。
INSERT INTO iam.permission(id,module,code,name,resource_type,action,sensitive_flag,assignable_scope_type)
 VALUES(gen_random_uuid(),'PLATFORM','PLATFORM.PRODUCTION_REGISTER','登记生产产品','PRODUCTION','PRODUCTION_REGISTER',true,'MODULE');
ALTER FUNCTION iam.install_production_roles(uuid) RENAME TO install_production_roles_v104;
CREATE FUNCTION iam.install_production_roles(grantor uuid) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
 PERFORM iam.install_production_roles_v104(grantor);
 INSERT INTO iam.role(id,module,code,name) VALUES(gen_random_uuid(),'PLATFORM','PRODUCTION_REGISTRAR','生产产品登记员') ON CONFLICT(module,code) DO NOTHING;
 INSERT INTO iam.role_permission(role_id,permission_id,scope_policy,effect,changed_by)
 SELECT r.id,p.id,'COMPANY','ALLOW',grantor FROM iam.role r JOIN iam.permission p ON p.module=r.module
 WHERE r.module='PLATFORM' AND r.code='PRODUCTION_REGISTRAR' AND p.action IN ('PRODUCTION_VIEW','PRODUCTION_SUBMIT','PRODUCTION_REGISTER') ON CONFLICT DO NOTHING;
END; $$;
-- 升级时只安装新增角色，保留管理员对现有生产职责的配置。
DO $$ DECLARE grantor uuid; BEGIN
 SELECT id INTO grantor FROM iam.user_account ORDER BY created_at,id LIMIT 1;
 IF grantor IS NOT NULL THEN
 INSERT INTO iam.role(id,module,code,name) VALUES(gen_random_uuid(),'PLATFORM','PRODUCTION_REGISTRAR','生产产品登记员');
 INSERT INTO iam.role_permission(role_id,permission_id,scope_policy,effect,changed_by)
 SELECT r.id,p.id,'COMPANY','ALLOW',grantor FROM iam.role r JOIN iam.permission p ON r.module=p.module
 WHERE r.module='PLATFORM' AND r.code='PRODUCTION_REGISTRAR' AND p.action IN ('PRODUCTION_VIEW','PRODUCTION_SUBMIT','PRODUCTION_REGISTER');
 END IF; END; $$;
ALTER FUNCTION iam.it_management_action(text) RENAME TO it_management_action_before_product_register;
CREATE FUNCTION iam.it_management_action(action_code text) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
 SELECT iam.it_management_action_before_product_register(action_code) OR action_code='PLATFORM.PRODUCTION_REGISTER';
$$;
