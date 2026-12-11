-- 仅创建固定的路线模板、权限目录和空表；生产批号及业务事实均由岗位登记。
CREATE TABLE portal.production_route (
 code varchar(40) PRIMARY KEY, name text NOT NULL, workshop varchar(8) NOT NULL
);
CREATE TABLE portal.production_node (
 route_code varchar(40) NOT NULL REFERENCES portal.production_route, key varchar(40) NOT NULL,
 seq integer NOT NULL, name text NOT NULL, location text NOT NULL, stage varchar(12) NOT NULL,
 PRIMARY KEY(route_code,key), UNIQUE(route_code,seq)
);
CREATE TABLE portal.production_batch (
 id uuid PRIMARY KEY, route_code varchar(40) NOT NULL REFERENCES portal.production_route, product_name text NOT NULL,
 batch_no text NOT NULL, node_key varchar(40) NOT NULL, equipment text NOT NULL DEFAULT '', version integer NOT NULL DEFAULT 1,
 qc_result text, qc_document_no text, created_by uuid NOT NULL REFERENCES iam.user_account,
 created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
 FOREIGN KEY(route_code,node_key) REFERENCES portal.production_node(route_code,key), UNIQUE(route_code,product_name,batch_no)
);
CREATE TABLE portal.production_submission (
 id uuid PRIMARY KEY, batch_id uuid NOT NULL REFERENCES portal.production_batch, node_key varchar(40) NOT NULL,
 document_type text NOT NULL, document_no text NOT NULL, result text NOT NULL, note text NOT NULL,
 object_id uuid UNIQUE REFERENCES storage.object, submitted_by uuid NOT NULL REFERENCES iam.user_account,
 submitted_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE TABLE portal.production_node_event (
 id uuid PRIMARY KEY, batch_id uuid NOT NULL REFERENCES portal.production_batch, node_key varchar(40) NOT NULL,
 batch_version integer NOT NULL, equipment text NOT NULL, recorded_by uuid NOT NULL REFERENCES iam.user_account,
 changed_at timestamptz NOT NULL DEFAULT clock_timestamp(), UNIQUE(batch_id,batch_version)
);
COMMENT ON TABLE portal.production_node_event IS '同一批次每次管理员确认的节点和设备记录，不覆盖既往工序';
CREATE INDEX production_submission_batch_time ON portal.production_submission(batch_id,node_key,submitted_at DESC);
ALTER TABLE portal.production_batch ADD COLUMN qc_submission_id uuid REFERENCES portal.production_submission;
CREATE TABLE portal.production_alarm (
 id uuid PRIMARY KEY, batch_id uuid REFERENCES portal.production_batch, workshop varchar(8) NOT NULL,
 node_name text NOT NULL, equipment text NOT NULL, instrument text NOT NULL, value numeric NOT NULL,
 limit_value numeric NOT NULL, unit text NOT NULL, direction varchar(4) NOT NULL CHECK(direction IN('HIGH','LOW')),
 created_by uuid NOT NULL REFERENCES iam.user_account, occurred_at timestamptz NOT NULL DEFAULT now(),
 resolved_at timestamptz, resolved_by uuid REFERENCES iam.user_account
);
CREATE INDEX production_alarm_active ON portal.production_alarm(occurred_at DESC) WHERE resolved_at IS NULL;
CREATE INDEX production_alarm_batch ON portal.production_alarm(batch_id,occurred_at DESC);
CREATE TABLE portal.production_command (
 actor_id uuid NOT NULL REFERENCES iam.user_account, operation_id uuid NOT NULL, request_digest char(64) NOT NULL,
 result_id uuid NOT NULL, PRIMARY KEY(actor_id,operation_id)
);
COMMENT ON TABLE portal.production_batch IS '生产批次状态。变更当前节点只记录现场事实，不替代受控签审';
COMMENT ON COLUMN portal.production_batch.qc_result IS '管理员按单号核对的成品全检结论摘要，与QA放行凭据独立';
COMMENT ON COLUMN portal.production_batch.route_code IS '带版本的生产路线，已有批永远按原路线解释';
COMMENT ON COLUMN portal.production_node.key IS '同名工序依次编码，跨节点追加资料按此键区分';
COMMENT ON COLUMN portal.production_alarm.batch_id IS '仅填写已核准关联的生产批号，共用设备归属待核时留空';
COMMENT ON COLUMN portal.production_submission.object_id IS '仅绑定提交人上传且本批检测通过的原件';
COMMENT ON TABLE portal.production_command IS '同一人员同一操作号仅可对应一项业务请求，重试返回既有结果';

ALTER TABLE storage.upload_session DROP CONSTRAINT upload_session_purpose_check;
ALTER TABLE storage.upload_session ADD CONSTRAINT upload_session_purpose_check
 CHECK(purpose IN ('DRIVE_FILE','DRIVE_VERSION','ARCHIVE_PDF','EVIDENCE','IMPORT_XLSX','ARCHIVE_CHECKLIST','ARCHIVE_ATTACHMENT','ARCHIVE_REGISTRATION_CHECKLIST','PRODUCTION_RECORD'));

INSERT INTO iam.permission(id,module,code,name,resource_type,action,sensitive_flag,assignable_scope_type)
SELECT gen_random_uuid(),'PLATFORM','PLATFORM.'||action,name,'PRODUCTION',action,action<>'PRODUCTION_VIEW','MODULE'
FROM (VALUES ('PRODUCTION_VIEW','查看生产监控'),('PRODUCTION_SUBMIT','提交生产单据'),('PRODUCTION_MANAGE','管理生产批次')) p(action,name);

-- 安装时和从已有平台升级时使用同一份生产角色目录，避免新开环境缺失业务角色。
CREATE FUNCTION iam.install_production_roles(grantor uuid) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
 INSERT INTO iam.role (id,module,code,name)
 SELECT gen_random_uuid(),'PLATFORM',code,name FROM (VALUES
 ('PRODUCTION_MANAGER','生产监控管理员'),('PRODUCTION_STAFF','生产节点填报人员'),('PRODUCTION_VIEWER','生产看板观察员')) r(code,name)
 ON CONFLICT(module,code) DO NOTHING;
 INSERT INTO iam.role_permission(role_id,permission_id,scope_policy,effect,changed_by)
 SELECT r.id,p.id,'COMPANY','ALLOW',grantor FROM iam.role r JOIN iam.permission p ON p.module=r.module
 WHERE r.module='PLATFORM' AND r.code IN ('PRODUCTION_MANAGER','PRODUCTION_STAFF','PRODUCTION_VIEWER')
 AND (p.action='PRODUCTION_VIEW' OR p.action='PRODUCTION_SUBMIT' AND r.code IN ('PRODUCTION_MANAGER','PRODUCTION_STAFF')
 OR p.action='PRODUCTION_MANAGE' AND r.code='PRODUCTION_MANAGER')
 ON CONFLICT DO NOTHING;
END; $$;
SELECT iam.install_production_roles(id) FROM iam.user_account ORDER BY created_at,id LIMIT 1;
-- 保留现行固定 IT 权限，仅扩充本次授权的生产模块动作。
ALTER FUNCTION iam.it_management_action(text) RENAME TO it_management_action_before_production;
CREATE FUNCTION iam.it_management_action(action_code text) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
 SELECT iam.it_management_action_before_production(action_code) OR action_code IN
 ('PLATFORM.PRODUCTION_VIEW','PLATFORM.PRODUCTION_SUBMIT','PLATFORM.PRODUCTION_MANAGE');
$$;

INSERT INTO portal.production_route(code,name,workshop) VALUES
 ('B33_WHITE_V1','B33 白球','B33'),
 ('B33_FINISHED_V1','B33 成品','B33'),
 ('B15_AFFINITY_V1','亲和产品','B15'),
 ('B15_HAP_V1','羟基磷灰石填料','B15');
INSERT INTO portal.production_node(route_code,key,seq,name,location,stage) VALUES
 ('B33_WHITE_V1','instruction',1,'生产指令单','生产计划','prep'),
 ('B33_WHITE_V1','prepare',2,'仓库备料','仓库','prep'),
 ('B33_WHITE_V1','pick',3,'生产领料','B33 车间','prep'),
 ('B33_WHITE_V1','work_01',4,'溶糖','B33 车间','prod'),
 ('B33_WHITE_V1','work_02',5,'乳化','B33 车间','prod'),
 ('B33_WHITE_V1','work_03',6,'乳化后清洗','B33 车间','prod'),
 ('B33_WHITE_V1','work_04',7,'交联一','B33 车间','prod'),
 ('B33_WHITE_V1','work_05',8,'交联一后清洗','B33 车间','prod'),
 ('B33_WHITE_V1','work_06',9,'交联二','B33 车间','prod'),
 ('B33_WHITE_V1','work_07',10,'交联二后清洗','B33 车间','prod'),
 ('B33_WHITE_V1','work_08',11,'交联三','B33 车间','prod'),
 ('B33_WHITE_V1','work_09',12,'交联三后清洗','B33 车间','prod'),
 ('B33_WHITE_V1','work_10',13,'筛分','B33 车间','prod'),
 ('B33_WHITE_V1','work_11',14,'沉降','B33 车间','prod'),
 ('B33_WHITE_V1','transfer',15,'B33 移交 B15 分装间','B15 分装间','pack'),
 ('B33_WHITE_V1','settle',16,'分装前沉降（48小时）','B15 分装间','pack'),
 ('B33_WHITE_V1','blend',17,'去上清、称重及均浆','B15 分装间','pack'),
 ('B33_WHITE_V1','fill',18,'浆料分装及贴签','B15 分装间','pack'),
 ('B33_WHITE_V1','quarantine',19,'仓库待检区接收','仓库待检区','inspect'),
 ('B33_WHITE_V1','qc',20,'QC 成品全检','仓库待检区','inspect'),
 ('B33_WHITE_V1','release',21,'QA 放行登记','仓库待检区','qa'),
 ('B33_WHITE_V1','stored',22,'正式入库','成品仓库','stored'),
 ('B33_FINISHED_V1','instruction',1,'生产指令单','生产计划','prep'),
 ('B33_FINISHED_V1','prepare',2,'仓库备料','仓库','prep'),
 ('B33_FINISHED_V1','pick',3,'生产领料','B33 车间','prep'),
 ('B33_FINISHED_V1','work_01',4,'AGE活化','B33 车间','prod'),
 ('B33_FINISHED_V1','work_02',5,'AGE活化后清洗','B33 车间','prod'),
 ('B33_FINISHED_V1','work_03',6,'溴化','B33 车间','prod'),
 ('B33_FINISHED_V1','work_04',7,'溴化后清洗','B33 车间','prod'),
 ('B33_FINISHED_V1','work_05',8,'交联配基','B33 车间','prod'),
 ('B33_FINISHED_V1','work_06',9,'交联配基后清洗','B33 车间','prod'),
 ('B33_FINISHED_V1','work_07',10,'筛分','B33 车间','prod'),
 ('B33_FINISHED_V1','work_08',11,'沉降','B33 车间','prod'),
 ('B33_FINISHED_V1','transfer',12,'B33 移交 B15 分装间','B15 分装间','pack'),
 ('B33_FINISHED_V1','settle',13,'分装前沉降（48小时）','B15 分装间','pack'),
 ('B33_FINISHED_V1','blend',14,'去上清、称重及均浆','B15 分装间','pack'),
 ('B33_FINISHED_V1','fill',15,'浆料分装及贴签','B15 分装间','pack'),
 ('B33_FINISHED_V1','quarantine',16,'仓库待检区接收','仓库待检区','inspect'),
 ('B33_FINISHED_V1','qc',17,'QC 成品全检','仓库待检区','inspect'),
 ('B33_FINISHED_V1','release',18,'QA 放行登记','仓库待检区','qa'),
 ('B33_FINISHED_V1','stored',19,'正式入库','成品仓库','stored'),
 ('B15_AFFINITY_V1','instruction',1,'生产指令单','生产计划','prep'),
 ('B15_AFFINITY_V1','prepare',2,'仓库备料','仓库','prep'),
 ('B15_AFFINITY_V1','pick',3,'生产领料','B15 车间','prep'),
 ('B15_AFFINITY_V1','work_01',4,'ECH活化','B15 车间','prod'),
 ('B15_AFFINITY_V1','work_02',5,'ECH活化后清洗','B15 车间','prod'),
 ('B15_AFFINITY_V1','work_03',6,'还原蛋白','B15 车间','prod'),
 ('B15_AFFINITY_V1','work_04',7,'偶联蛋白','B15 车间','prod'),
 ('B15_AFFINITY_V1','work_05',8,'偶联蛋白后清洗','B15 车间','prod'),
 ('B15_AFFINITY_V1','work_06',9,'碱处理','B15 车间','prod'),
 ('B15_AFFINITY_V1','work_07',10,'碱处理后清洗','B15 车间','prod'),
 ('B15_AFFINITY_V1','work_08',11,'筛分','B15 车间','prod'),
 ('B15_AFFINITY_V1','work_09',12,'沉降','B15 车间','prod'),
 ('B15_AFFINITY_V1','transfer',13,'B15 分装间接收','B15 分装间','pack'),
 ('B15_AFFINITY_V1','settle',14,'分装前沉降（48小时）','B15 分装间','pack'),
 ('B15_AFFINITY_V1','blend',15,'去上清、称重及均浆','B15 分装间','pack'),
 ('B15_AFFINITY_V1','fill',16,'浆料分装及贴签','B15 分装间','pack'),
 ('B15_AFFINITY_V1','quarantine',17,'仓库待检区接收','仓库待检区','inspect'),
 ('B15_AFFINITY_V1','qc',18,'QC 成品全检','仓库待检区','inspect'),
 ('B15_AFFINITY_V1','release',19,'QA 放行登记','仓库待检区','qa'),
 ('B15_AFFINITY_V1','stored',20,'正式入库','成品仓库','stored'),
 ('B15_HAP_V1','instruction',1,'生产指令单','生产计划','prep'),
 ('B15_HAP_V1','prepare',2,'仓库备料','仓库','prep'),
 ('B15_HAP_V1','pick',3,'生产领料','B15 车间','prep'),
 ('B15_HAP_V1','work_01',4,'锥底罐A/B','B15 车间','prod'),
 ('B15_HAP_V1','work_02',5,'反应釜A–D','B15 车间','prod'),
 ('B15_HAP_V1','work_03',6,'沉降离心机A','B15 车间','prod'),
 ('B15_HAP_V1','work_04',7,'陈化与砂磨','B15 车间','prod'),
 ('B15_HAP_V1','work_05',8,'沉降离心机B','B15 车间','prod'),
 ('B15_HAP_V1','work_06',9,'配料与喷雾干燥','B15 车间','prod'),
 ('B15_HAP_V1','work_07',10,'第一次焙烧','B15 车间','prod'),
 ('B15_HAP_V1','work_08',11,'气流分级','B15 车间','prod'),
 ('B15_HAP_V1','work_09',12,'第二次焙烧','B15 车间','prod'),
 ('B15_HAP_V1','work_10',13,'双锥干燥','B15 车间','prod'),
 ('B15_HAP_V1','transfer',14,'B15 分装间接收','B15 分装间','pack'),
 ('B15_HAP_V1','fill',15,'干粉分装','B15 分装间','pack'),
 ('B15_HAP_V1','quarantine',16,'仓库待检区接收','仓库待检区','inspect'),
 ('B15_HAP_V1','qc',17,'QC 成品全检','仓库待检区','inspect'),
 ('B15_HAP_V1','release',18,'QA 放行登记','仓库待检区','qa'),
 ('B15_HAP_V1','stored',19,'正式入库','成品仓库','stored');
