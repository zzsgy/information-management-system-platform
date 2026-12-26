-- 生产全链路监控一期。原批次保留原流程，结构化流程由后续服务显式启用。
-- 不生成演示人员、业务记录或阈值；升级与新装共用同一份独立角色目录。
-- 现有批次按录入模式和业务来源分流，不改变原主键和总批号
ALTER TABLE portal.production_batch
    ADD COLUMN entry_mode text NOT NULL DEFAULT 'LEGACY' CHECK (entry_mode IN ('LEGACY','STRUCTURED')),
    ADD COLUMN data_origin text NOT NULL DEFAULT 'ONLINE' CHECK (data_origin IN ('ONLINE','EXCEL','MANUAL'));
COMMENT ON COLUMN portal.production_batch.entry_mode IS '旧流程或结构化记录。旧数据及未升级客户端沿用旧流程。';
COMMENT ON COLUMN portal.production_batch.data_origin IS '在线、Excel 历史导入、手工历史补录。试用标识仍取 is_sample。';

-- 公共路线节点保留旧键，展示编号独立于排序
ALTER TABLE portal.production_node
    ADD COLUMN step_code text,
    ADD COLUMN display_no text,
    ADD COLUMN execution_site text;
COMMENT ON COLUMN portal.production_node.step_code IS '同产品可比工序编码。未确认跨版本口径时分开统计。';
COMMENT ON COLUMN portal.production_node.display_no IS '现场表单步骤号，保留前导零。';
COMMENT ON COLUMN portal.production_node.execution_site IS '实际执行地点编码，和归属车间分开。';

ALTER TABLE portal.production_batch ADD CONSTRAINT production_batch_route_pair UNIQUE (id,route_code);
ALTER TABLE portal.production_submission ADD CONSTRAINT production_submission_batch_pair UNIQUE (id,batch_id);
CREATE UNIQUE INDEX production_node_step_code ON portal.production_node(route_code,step_code) WHERE step_code IS NOT NULL;
-- 新动作由具名独立角色授予，不随旧生产综合权或 IT 固定权限展开。
INSERT INTO iam.permission(id,module,code,name,resource_type,action,sensitive_flag,assignable_scope_type)
SELECT gen_random_uuid(),'PLATFORM','PLATFORM.PRODUCTION_'||k,n,'PRODUCTION','PRODUCTION_'||k,true,'MODULE'
FROM (VALUES ('CREATE','中控独立建批'),('CORRECT','锁定记录更正'),('IMPORT','历史资料导入'),
 ('LEADER_VIEW','查看领导预警'),('RULE','维护领导阈值'),('HANDLE','处理领导预警')) AS p(k,n);

CREATE FUNCTION iam.install_production_monitor_roles(grantor uuid) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO iam.role(id,module,code,name)
    SELECT gen_random_uuid(),'PLATFORM',action,name FROM iam.permission
    WHERE module='PLATFORM' AND action IN ('PRODUCTION_CREATE','PRODUCTION_CORRECT','PRODUCTION_IMPORT',
        'PRODUCTION_LEADER_VIEW','PRODUCTION_RULE','PRODUCTION_HANDLE');
    INSERT INTO iam.role_permission(role_id,permission_id,scope_policy,effect,changed_by)
    SELECT r.id,p.id,'COMPANY','ALLOW',grantor FROM iam.role r
    JOIN iam.permission p ON p.module=r.module AND (p.action=r.code OR p.action='PRODUCTION_VIEW'
        OR (r.code IN ('PRODUCTION_RULE','PRODUCTION_HANDLE') AND p.action='PRODUCTION_LEADER_VIEW'))
    WHERE r.module='PLATFORM' AND r.code IN ('PRODUCTION_CREATE','PRODUCTION_CORRECT','PRODUCTION_IMPORT',
        'PRODUCTION_LEADER_VIEW','PRODUCTION_RULE','PRODUCTION_HANDLE');
END; $$;
SELECT iam.install_production_monitor_roles(id) FROM iam.user_account ORDER BY created_at,id LIMIT 1;

-- 账号在特定车间的业务范围，与平台许可取交集
CREATE TABLE portal.production_recorder_scope (
    user_id uuid NOT NULL REFERENCES iam.user_account,
    workshop text NOT NULL CHECK (workshop IN ('B33','B15')),
    purpose text NOT NULL CHECK (purpose IN ('ENTRY','CORRECT','IMPORT','LEADER')),
    enabled boolean NOT NULL DEFAULT true,
    PRIMARY KEY(user_id,workshop,purpose)
);
COMMENT ON TABLE portal.production_recorder_scope IS '账号在特定车间的业务范围，与平台许可取交集';
COMMENT ON COLUMN portal.production_recorder_scope.user_id IS '受权人员';
COMMENT ON COLUMN portal.production_recorder_scope.workshop IS '授权车间';
COMMENT ON COLUMN portal.production_recorder_scope.purpose IS '录入、更正、导入或领导查阅范围，各自独立';
COMMENT ON COLUMN portal.production_recorder_scope.enabled IS '是否生效';

-- 路线工序下的记录表，一步可以有多张表
CREATE TABLE portal.production_form (
    id uuid PRIMARY KEY,
    route_code varchar(40) NOT NULL,
    node_key varchar(40) NOT NULL,
    code text NOT NULL,
    name text NOT NULL,
    sort_order integer NOT NULL,
    FOREIGN KEY(route_code,node_key) REFERENCES portal.production_node(route_code,key),
    UNIQUE(route_code,node_key,code)
);
COMMENT ON TABLE portal.production_form IS '路线工序下的记录表，一步可以有多张表';
COMMENT ON COLUMN portal.production_form.id IS '记录表定义';
COMMENT ON COLUMN portal.production_form.route_code IS '不可变路线版本';
COMMENT ON COLUMN portal.production_form.node_key IS '版本内工序键';
COMMENT ON COLUMN portal.production_form.code IS '表单业务编码';
COMMENT ON COLUMN portal.production_form.name IS '表单显示名称';
COMMENT ON COLUMN portal.production_form.sort_order IS '同工序内显示顺序';

-- 指标目录。员工可读字段不含管理阈值
CREATE TABLE portal.production_metric (
    id uuid PRIMARY KEY,
    form_id uuid NOT NULL REFERENCES portal.production_form,
    code text NOT NULL,
    name text NOT NULL,
    value_type text NOT NULL CHECK (value_type IN ('NUMBER','TEXT')),
    unit text,
    mode text NOT NULL CHECK (mode IN ('ONCE','MULTI')),
    sort_order integer NOT NULL,
    UNIQUE(form_id,code)
);
COMMENT ON TABLE portal.production_metric IS '指标目录。员工可读字段不含管理阈值';
COMMENT ON COLUMN portal.production_metric.id IS '指标标识';
COMMENT ON COLUMN portal.production_metric.form_id IS '所属记录表';
COMMENT ON COLUMN portal.production_metric.code IS '表内稳定指标编码';
COMMENT ON COLUMN portal.production_metric.name IS '指标名称';
COMMENT ON COLUMN portal.production_metric.value_type IS '实际数值或文字结论';
COMMENT ON COLUMN portal.production_metric.unit IS '单位，无量纲可空';
COMMENT ON COLUMN portal.production_metric.mode IS '工序内单次或不定时多次';
COMMENT ON COLUMN portal.production_metric.sort_order IS '表内显示顺序';

-- 各版本节点可选的设备，一台设备可供多种产品使用
CREATE TABLE portal.production_node_equipment (
    route_code varchar(40) NOT NULL,
    node_key varchar(40) NOT NULL,
    equipment_id uuid NOT NULL REFERENCES portal.production_equipment,
    PRIMARY KEY(route_code,node_key,equipment_id),
    FOREIGN KEY(route_code,node_key) REFERENCES portal.production_node(route_code,key)
);
COMMENT ON TABLE portal.production_node_equipment IS '各版本节点可选的设备，一台设备可供多种产品使用';
COMMENT ON COLUMN portal.production_node_equipment.route_code IS '路线版本';
COMMENT ON COLUMN portal.production_node_equipment.node_key IS '工序键';
COMMENT ON COLUMN portal.production_node_equipment.equipment_id IS '台账主键';

-- 实际设备和中控位号的核对关系，非采集接口
CREATE TABLE portal.production_equipment_point (
    id uuid PRIMARY KEY,
    equipment_id uuid NOT NULL REFERENCES portal.production_equipment,
    tag text NOT NULL,
    confirmed boolean NOT NULL DEFAULT false,
    UNIQUE(equipment_id,tag)
);
COMMENT ON TABLE portal.production_equipment_point IS '实际设备和中控位号的核对关系，非采集接口';
COMMENT ON COLUMN portal.production_equipment_point.id IS '位号关联';
COMMENT ON COLUMN portal.production_equipment_point.equipment_id IS '设备台账';
COMMENT ON COLUMN portal.production_equipment_point.tag IS '现场中控位号';
COMMENT ON COLUMN portal.production_equipment_point.confirmed IS '已现场核对才可供点位规则使用';

-- 一批一道工序只保存一条执行记录，历史记录不推测起止时刻
CREATE TABLE portal.production_step_run (
    id uuid PRIMARY KEY,
    batch_id uuid NOT NULL,
    route_code varchar(40) NOT NULL,
    node_key varchar(40) NOT NULL,
    execution_site text NOT NULL,
    equipment_id uuid REFERENCES portal.production_equipment,
    equipment_snapshot text,
    state text NOT NULL CHECK (state IN ('OPEN','CLOSED','HISTORY')),
    started_at timestamptz,
    ended_at timestamptz,
    version integer NOT NULL DEFAULT 1,
    UNIQUE(batch_id,node_key), UNIQUE(id,batch_id),
    FOREIGN KEY(batch_id,route_code) REFERENCES portal.production_batch(id,route_code),
    FOREIGN KEY(route_code,node_key) REFERENCES portal.production_node(route_code,key),
    CHECK (state='HISTORY' OR (started_at IS NOT NULL AND (state='CLOSED')=(ended_at IS NOT NULL))),
    CHECK (ended_at IS NULL OR started_at IS NULL OR ended_at>=started_at)
);
COMMENT ON TABLE portal.production_step_run IS '一批一道工序只保存一条执行记录，历史记录不推测起止时刻';
COMMENT ON COLUMN portal.production_step_run.id IS '执行标识';
COMMENT ON COLUMN portal.production_step_run.batch_id IS '总批次主键';
COMMENT ON COLUMN portal.production_step_run.route_code IS '建批锁定的路线版本';
COMMENT ON COLUMN portal.production_step_run.node_key IS '版本内节点';
COMMENT ON COLUMN portal.production_step_run.execution_site IS '当时执行地点';
COMMENT ON COLUMN portal.production_step_run.equipment_id IS '实际设备，可用于按设备筛选';
COMMENT ON COLUMN portal.production_step_run.equipment_snapshot IS '当时设备名称和编号';
COMMENT ON COLUMN portal.production_step_run.state IS '执行中、已锁定、只读历史';
COMMENT ON COLUMN portal.production_step_run.started_at IS '实际开始时间';
COMMENT ON COLUMN portal.production_step_run.ended_at IS '实际结束时间';
COMMENT ON COLUMN portal.production_step_run.version IS '并发版本';

CREATE UNIQUE INDEX production_one_active_step ON portal.production_step_run(batch_id) WHERE state='OPEN';
-- B33 向 B15 分装移交。B15 自产使用本车间接收节点
CREATE TABLE portal.production_handoff (
    batch_id uuid NOT NULL,
    node_key text NOT NULL,
    sent_by uuid NOT NULL REFERENCES iam.user_account,
    sent_at timestamptz NOT NULL,
    sender_name text NOT NULL,
    received_by uuid REFERENCES iam.user_account,
    received_at timestamptz,
    receiver_name text,
    version integer NOT NULL DEFAULT 1,
    PRIMARY KEY(batch_id,node_key),
    FOREIGN KEY(batch_id,node_key) REFERENCES portal.production_step_run(batch_id,node_key),
    CHECK (num_nonnulls(received_by,received_at,receiver_name) IN (0,3)),
    CHECK (received_at IS NULL OR received_at>=sent_at)
);
COMMENT ON TABLE portal.production_handoff IS 'B33 向 B15 分装移交。B15 自产使用本车间接收节点';
COMMENT ON COLUMN portal.production_handoff.batch_id IS '原批次';
COMMENT ON COLUMN portal.production_handoff.node_key IS '原移交节点';
COMMENT ON COLUMN portal.production_handoff.sent_by IS '移交登记人';
COMMENT ON COLUMN portal.production_handoff.sent_at IS '移交时间';
COMMENT ON COLUMN portal.production_handoff.sender_name IS '实际移交经办人';
COMMENT ON COLUMN portal.production_handoff.received_by IS '接收登记人';
COMMENT ON COLUMN portal.production_handoff.received_at IS '实际接收时刻';
COMMENT ON COLUMN portal.production_handoff.receiver_name IS '实际接收经办人';
COMMENT ON COLUMN portal.production_handoff.version IS '交接并发版本';

-- 工序内请验点。检验项目复用对应表单的指标定义
CREATE TABLE portal.production_test_point (
    id uuid PRIMARY KEY,
    form_id uuid NOT NULL REFERENCES portal.production_form,
    code text NOT NULL,
    name text NOT NULL,
    UNIQUE(form_id,code)
);
COMMENT ON TABLE portal.production_test_point IS '工序内请验点。检验项目复用对应表单的指标定义';
COMMENT ON COLUMN portal.production_test_point.id IS '请验点标识';
COMMENT ON COLUMN portal.production_test_point.form_id IS '关联检验表单，继承路线与节点';
COMMENT ON COLUMN portal.production_test_point.code IS '表内请验点编码';
COMMENT ON COLUMN portal.production_test_point.name IS '请验点名称';

-- 生产现场送样，中控录入的请验事实
CREATE TABLE portal.production_test_request (
    id uuid PRIMARY KEY,
    run_id uuid NOT NULL,
    batch_id uuid NOT NULL,
    point_id uuid NOT NULL REFERENCES portal.production_test_point,
    seq integer NOT NULL CHECK(seq>0),
    sent_at timestamptz,
    sender_name text,
    recorded_by uuid NOT NULL REFERENCES iam.user_account,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY(run_id,batch_id) REFERENCES portal.production_step_run(id,batch_id),
    UNIQUE(run_id,point_id,seq), UNIQUE(id,batch_id,run_id)
);
COMMENT ON TABLE portal.production_test_request IS '生产现场送样，中控录入的请验事实';
COMMENT ON COLUMN portal.production_test_request.id IS '请验单';
COMMENT ON COLUMN portal.production_test_request.run_id IS '工序执行标识';
COMMENT ON COLUMN portal.production_test_request.batch_id IS '原批次';
COMMENT ON COLUMN portal.production_test_request.point_id IS '请验点';
COMMENT ON COLUMN portal.production_test_request.seq IS '该请验点第几次送样';
COMMENT ON COLUMN portal.production_test_request.sent_at IS '送检时间';
COMMENT ON COLUMN portal.production_test_request.sender_name IS '现场送样人';
COMMENT ON COLUMN portal.production_test_request.recorded_by IS '中控录入人';
COMMENT ON COLUMN portal.production_test_request.recorded_at IS '系统登记时间';

-- 原始检验与各次复检。纸质反馈和系统回填时间分别记录
CREATE TABLE portal.production_test_round (
    id uuid PRIMARY KEY,
    request_id uuid NOT NULL,
    batch_id uuid NOT NULL,
    run_id uuid NOT NULL,
    round_no integer NOT NULL CHECK(round_no>0),
    report_no text,
    finished_at timestamptz,
    conclusion text NOT NULL,
    recorded_by uuid NOT NULL REFERENCES iam.user_account,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    submission_id uuid,
    FOREIGN KEY(request_id,batch_id,run_id) REFERENCES portal.production_test_request(id,batch_id,run_id),
    FOREIGN KEY(submission_id,batch_id) REFERENCES portal.production_submission(id,batch_id),
    UNIQUE(request_id,round_no), UNIQUE(id,run_id)
);
COMMENT ON TABLE portal.production_test_round IS '原始检验与各次复检。纸质反馈和系统回填时间分别记录';
COMMENT ON COLUMN portal.production_test_round.id IS '轮次标识';
COMMENT ON COLUMN portal.production_test_round.request_id IS '请验单';
COMMENT ON COLUMN portal.production_test_round.batch_id IS '关联原批';
COMMENT ON COLUMN portal.production_test_round.run_id IS '原工序';
COMMENT ON COLUMN portal.production_test_round.round_no IS '初检为 1，后续为复检';
COMMENT ON COLUMN portal.production_test_round.report_no IS '纸质报告编号';
COMMENT ON COLUMN portal.production_test_round.finished_at IS '检验完成时间';
COMMENT ON COLUMN portal.production_test_round.conclusion IS '纸质反馈的结论';
COMMENT ON COLUMN portal.production_test_round.recorded_by IS '中控录入人';
COMMENT ON COLUMN portal.production_test_round.recorded_at IS '系统回填时间';
COMMENT ON COLUMN portal.production_test_round.submission_id IS '可选原始单据';

ALTER TABLE portal.production_metric ADD CONSTRAINT production_metric_mode_pair UNIQUE (id,mode);
-- 请验单或检验轮次表头更正记录。实测指标仍走读数版本
CREATE TABLE portal.production_quality_change (
    id uuid PRIMARY KEY,
    request_id uuid REFERENCES portal.production_test_request,
    round_id uuid REFERENCES portal.production_test_round,
    old_fields jsonb NOT NULL,
    new_fields jsonb NOT NULL,
    reason text NOT NULL CHECK(nullif(btrim(reason),'') IS NOT NULL),
    actor_id uuid NOT NULL REFERENCES iam.user_account,
    changed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    CHECK(num_nonnulls(request_id,round_id)=1)
);
COMMENT ON TABLE portal.production_quality_change IS '请验单或检验轮次表头更正记录。实测指标仍走读数版本';
COMMENT ON COLUMN portal.production_quality_change.id IS '更正事件标识';
COMMENT ON COLUMN portal.production_quality_change.request_id IS '更正请验单表头时填写';
COMMENT ON COLUMN portal.production_quality_change.round_id IS '更正报告表头时填写';
COMMENT ON COLUMN portal.production_quality_change.old_fields IS '改动前的字段与值';
COMMENT ON COLUMN portal.production_quality_change.new_fields IS '更正后的字段与值';
COMMENT ON COLUMN portal.production_quality_change.reason IS '更正原因';
COMMENT ON COLUMN portal.production_quality_change.actor_id IS '执行授权更正的账号';
COMMENT ON COLUMN portal.production_quality_change.changed_at IS '更正时间';

-- 测量事实。追加新测量产生新标识，更正只改变当前版本指针
CREATE TABLE portal.production_reading (
    id uuid PRIMARY KEY,
    run_id uuid NOT NULL REFERENCES portal.production_step_run,
    metric_id uuid NOT NULL,
    mode text NOT NULL,
    round_id uuid,
    occurrence integer NOT NULL CHECK (occurrence>0),
    current_rev integer NOT NULL DEFAULT 1,
    FOREIGN KEY(metric_id,mode) REFERENCES portal.production_metric(id,mode),
    FOREIGN KEY(round_id,run_id) REFERENCES portal.production_test_round(id,run_id),
    CHECK (mode='MULTI' OR occurrence=1),
    UNIQUE NULLS NOT DISTINCT (run_id,metric_id,round_id,occurrence)
);
COMMENT ON TABLE portal.production_reading IS '测量事实。追加新测量产生新标识，更正只改变当前版本指针';
COMMENT ON COLUMN portal.production_reading.id IS '测量标识';
COMMENT ON COLUMN portal.production_reading.run_id IS '执行记录';
COMMENT ON COLUMN portal.production_reading.metric_id IS '指标定义';
COMMENT ON COLUMN portal.production_reading.mode IS '随指标定义固定的次数模式';
COMMENT ON COLUMN portal.production_reading.round_id IS '检验结果对应轮次，普通生产数据为空';
COMMENT ON COLUMN portal.production_reading.occurrence IS '同一记录范围内的测量序号';
COMMENT ON COLUMN portal.production_reading.current_rev IS '当前有效版本，提交事务时必须存在';

-- 读数的不可覆盖版本。有效值由 reading.current_rev 确定
CREATE TABLE portal.production_reading_revision (
    reading_id uuid NOT NULL REFERENCES portal.production_reading,
    rev integer NOT NULL CHECK (rev>0),
    numeric_value numeric,
    text_value text,
    unit text,
    point_id uuid REFERENCES portal.production_equipment_point,
    point_tag text,
    measured_at timestamptz,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    recorded_by uuid NOT NULL REFERENCES iam.user_account,
    reason text,
    PRIMARY KEY(reading_id,rev),
    CHECK (num_nonnulls(numeric_value,text_value)=1),
    CHECK (rev=1 OR nullif(btrim(reason),'') IS NOT NULL)
);
COMMENT ON TABLE portal.production_reading_revision IS '读数的不可覆盖版本。有效值由 reading.current_rev 确定';
COMMENT ON COLUMN portal.production_reading_revision.reading_id IS '同一次测量';
COMMENT ON COLUMN portal.production_reading_revision.rev IS '版次从 1 开始';
COMMENT ON COLUMN portal.production_reading_revision.numeric_value IS '按原精度保存的数值，真实零有效';
COMMENT ON COLUMN portal.production_reading_revision.text_value IS '文字记录，不与数值同时填写';
COMMENT ON COLUMN portal.production_reading_revision.unit IS '录入时的单位';
COMMENT ON COLUMN portal.production_reading_revision.point_id IS '已核对的位号，可空';
COMMENT ON COLUMN portal.production_reading_revision.point_tag IS '当时的位号快照';
COMMENT ON COLUMN portal.production_reading_revision.measured_at IS '实测时间，历史纸单缺失时保留未知';
COMMENT ON COLUMN portal.production_reading_revision.recorded_at IS '系统录入时间';
COMMENT ON COLUMN portal.production_reading_revision.recorded_by IS '系统录入人';
COMMENT ON COLUMN portal.production_reading_revision.reason IS '第二版起必须说明原因';

-- 创建首个读数和首版需要两次写入，版本引用在本事务提交时核对。
ALTER TABLE portal.production_reading ADD CONSTRAINT production_reading_current
    FOREIGN KEY (id,current_rev) REFERENCES portal.production_reading_revision(reading_id,rev)
    DEFERRABLE INITIALLY DEFERRED;
CREATE INDEX production_reading_metrics ON portal.production_reading(metric_id,run_id);

-- 领导预警规则的生效版本。表单和工序通过指标反查
CREATE TABLE portal.production_rule (
    id uuid PRIMARY KEY,
    metric_id uuid NOT NULL REFERENCES portal.production_metric,
    point_id uuid REFERENCES portal.production_equipment_point,
    version integer NOT NULL CHECK(version>0),
    low_limit numeric,
    high_limit numeric,
    unit text,
    enabled boolean NOT NULL,
    valid_from timestamptz NOT NULL,
    valid_until timestamptz,
    created_by uuid NOT NULL REFERENCES iam.user_account,
    CHECK(low_limit IS NOT NULL OR high_limit IS NOT NULL),
    CHECK(low_limit IS NULL OR high_limit IS NULL OR low_limit<=high_limit),
    CHECK(valid_until IS NULL OR valid_until>=valid_from),
    UNIQUE NULLS NOT DISTINCT(metric_id,point_id,version)
);
COMMENT ON TABLE portal.production_rule IS '领导预警规则的生效版本。表单和工序通过指标反查';
COMMENT ON COLUMN portal.production_rule.id IS '某一版规则标识';
COMMENT ON COLUMN portal.production_rule.metric_id IS '规则限定到该版本的指标';
COMMENT ON COLUMN portal.production_rule.point_id IS '专用位号，为空表示通用规则';
COMMENT ON COLUMN portal.production_rule.version IS '同指标同点位的版本号';
COMMENT ON COLUMN portal.production_rule.low_limit IS '下限，可空';
COMMENT ON COLUMN portal.production_rule.high_limit IS '上限，可空';
COMMENT ON COLUMN portal.production_rule.unit IS '与指标匹配的单位';
COMMENT ON COLUMN portal.production_rule.enabled IS '该版本是否启用';
COMMENT ON COLUMN portal.production_rule.valid_from IS '生效时间';
COMMENT ON COLUMN portal.production_rule.valid_until IS '被替代时间，现行版本为空';
COMMENT ON COLUMN portal.production_rule.created_by IS '领导设置账号';

CREATE UNIQUE INDEX production_current_rule ON portal.production_rule(metric_id,point_id)
    NULLS NOT DISTINCT WHERE valid_until IS NULL;
-- 领导侧判定依据。正常值也保留当时采用的规则，便于事后更正复判
CREATE TABLE portal.production_evaluation (
    reading_id uuid NOT NULL,
    rev integer NOT NULL,
    rule_id uuid REFERENCES portal.production_rule,
    outcome text NOT NULL CHECK(outcome IN ('NO_RULE','IN_RANGE','HIGH','LOW')),
    evaluated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(reading_id,rev),
    FOREIGN KEY(reading_id,rev) REFERENCES portal.production_reading_revision(reading_id,rev),
    UNIQUE (reading_id,rev,outcome),
    CHECK ((outcome='NO_RULE')=(rule_id IS NULL))
);
COMMENT ON TABLE portal.production_evaluation IS '领导侧判定依据。正常值也保留当时采用的规则，便于事后更正复判';
COMMENT ON COLUMN portal.production_evaluation.reading_id IS '测量标识';
COMMENT ON COLUMN portal.production_evaluation.rev IS '测量版次';
COMMENT ON COLUMN portal.production_evaluation.rule_id IS '采用的规则版本，未配置时为空';
COMMENT ON COLUMN portal.production_evaluation.outcome IS '未配置、范围内、高值或低值';
COMMENT ON COLUMN portal.production_evaluation.evaluated_at IS '后台判定时间';

-- 领导端超限事件。来源与阈值快照不写回旧设备报警或岗位异常
CREATE TABLE portal.production_alert (
    id uuid PRIMARY KEY,
    reading_id uuid NOT NULL,
    rev integer NOT NULL,
    direction text NOT NULL CHECK(direction IN ('HIGH','LOW')),
    trigger_value numeric NOT NULL,
    low_limit numeric,
    high_limit numeric,
    unit text,
    triggered_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    status text NOT NULL DEFAULT 'NEW' CHECK(status IN ('NEW','ACK','DONE')),
    version integer NOT NULL DEFAULT 1,
    FOREIGN KEY(reading_id,rev,direction) REFERENCES portal.production_evaluation(reading_id,rev,outcome),
    UNIQUE(reading_id,rev)
);
COMMENT ON TABLE portal.production_alert IS '领导端超限事件。来源与阈值快照不写回旧设备报警或岗位异常';
COMMENT ON COLUMN portal.production_alert.id IS '预警标识';
COMMENT ON COLUMN portal.production_alert.reading_id IS '测量标识';
COMMENT ON COLUMN portal.production_alert.rev IS '触发时的读数版本';
COMMENT ON COLUMN portal.production_alert.direction IS '对应高值或低值判定';
COMMENT ON COLUMN portal.production_alert.trigger_value IS '触发数值';
COMMENT ON COLUMN portal.production_alert.low_limit IS '触发时下限';
COMMENT ON COLUMN portal.production_alert.high_limit IS '触发时上限';
COMMENT ON COLUMN portal.production_alert.unit IS '触发时单位';
COMMENT ON COLUMN portal.production_alert.triggered_at IS '报警时间';
COMMENT ON COLUMN portal.production_alert.status IS '未确认、已确认、已处理';
COMMENT ON COLUMN portal.production_alert.version IS '处理并发版本';

CREATE INDEX production_alert_pending ON portal.production_alert(triggered_at DESC,id) WHERE status <> 'DONE';
-- 预警处理流水。允许直接处理，无审批环节
CREATE TABLE portal.production_alert_action (
    alert_id uuid NOT NULL REFERENCES portal.production_alert,
    seq integer NOT NULL CHECK(seq>0),
    action text NOT NULL CHECK(action IN ('ACK','NOTE','DONE')),
    before_status text NOT NULL,
    after_status text NOT NULL,
    note text,
    actor_id uuid NOT NULL REFERENCES iam.user_account,
    acted_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(alert_id,seq)
);
COMMENT ON TABLE portal.production_alert_action IS '预警处理流水。允许直接处理，无审批环节';
COMMENT ON COLUMN portal.production_alert_action.alert_id IS '领导预警';
COMMENT ON COLUMN portal.production_alert_action.seq IS '操作次序';
COMMENT ON COLUMN portal.production_alert_action.action IS '确认、备注或标记处理';
COMMENT ON COLUMN portal.production_alert_action.before_status IS '处理前状态';
COMMENT ON COLUMN portal.production_alert_action.after_status IS '处理后状态';
COMMENT ON COLUMN portal.production_alert_action.note IS '处理备注，确认或处理时可空';
COMMENT ON COLUMN portal.production_alert_action.actor_id IS '操作人';
COMMENT ON COLUMN portal.production_alert_action.acted_at IS '操作时间';

-- 隔离历史数据导入任务，不触发在产统计或实时预警
CREATE TABLE portal.production_import_job (
    id uuid PRIMARY KEY,
    source text NOT NULL CHECK(source IN ('EXCEL','MANUAL')),
    object_id uuid REFERENCES storage.object,
    route_code varchar(40) NOT NULL REFERENCES portal.production_route,
    actor_id uuid NOT NULL REFERENCES iam.user_account,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    state text NOT NULL CHECK(state IN ('PREVIEW','RUNNING','FINISHED','FAILED')),
    CHECK ((source='EXCEL')=(object_id IS NOT NULL))
);
COMMENT ON TABLE portal.production_import_job IS '隔离历史数据导入任务，不触发在产统计或实时预警';
COMMENT ON COLUMN portal.production_import_job.id IS '任务标识';
COMMENT ON COLUMN portal.production_import_job.source IS '导入来源';
COMMENT ON COLUMN portal.production_import_job.object_id IS '已检测的 Excel 文件引用';
COMMENT ON COLUMN portal.production_import_job.route_code IS '选择的版本';
COMMENT ON COLUMN portal.production_import_job.actor_id IS '导入人员';
COMMENT ON COLUMN portal.production_import_job.created_at IS '预检时间';
COMMENT ON COLUMN portal.production_import_job.state IS '任务状态';

-- 每个历史批次独立写入并记录结果，失败批次可单独重试
CREATE TABLE portal.production_import_batch (
    job_id uuid NOT NULL REFERENCES portal.production_import_job,
    product_id uuid NOT NULL REFERENCES portal.production_product,
    batch_no text NOT NULL,
    batch_id uuid REFERENCES portal.production_batch,
    state text NOT NULL CHECK(state IN ('READY','DONE','FAILED')),
    errors jsonb,
    PRIMARY KEY(job_id,product_id,batch_no),
    CHECK((state='DONE')=(batch_id IS NOT NULL))
);
COMMENT ON TABLE portal.production_import_batch IS '每个历史批次独立写入并记录结果，失败批次可单独重试';
COMMENT ON COLUMN portal.production_import_batch.job_id IS '导入任务';
COMMENT ON COLUMN portal.production_import_batch.product_id IS '选定产品';
COMMENT ON COLUMN portal.production_import_batch.batch_no IS '纸质总批号，保留前导零';
COMMENT ON COLUMN portal.production_import_batch.batch_id IS '成功写入后的批次';
COMMENT ON COLUMN portal.production_import_batch.state IS '预检通过、成功或失败';
COMMENT ON COLUMN portal.production_import_batch.errors IS '工作表、行号、列与原因，仅供导入详情查询';

-- 用于按测量标识读取唯一有效值。实际调用还要在服务端按车间和岗位授权。
CREATE VIEW portal.production_current_reading AS
 SELECT r.id,r.run_id,r.metric_id,r.round_id,r.occurrence,v.rev,v.numeric_value,v.text_value,v.unit,
        v.measured_at,v.recorded_at,v.recorded_by,v.point_tag
 FROM portal.production_reading r JOIN portal.production_reading_revision v
   ON v.reading_id=r.id AND v.rev=r.current_rev;
COMMENT ON VIEW portal.production_current_reading IS '有效读数投影，不含预警规则、触发字段或领导处理信息';
