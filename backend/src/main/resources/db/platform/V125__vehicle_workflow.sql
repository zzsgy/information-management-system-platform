-- 车辆子项的使用/管理任职保持原样。模块内按账号维护四种独立职责，锁定版本行防止并发改派覆盖。
CREATE TABLE portal.vehicle_policy (
    singleton boolean PRIMARY KEY DEFAULT true CHECK(singleton),
    version integer NOT NULL DEFAULT 1
);
INSERT INTO portal.vehicle_policy DEFAULT VALUES;
CREATE TABLE portal.vehicle_duty (
    user_id uuid NOT NULL REFERENCES iam.user_account(id),
    duty text NOT NULL CHECK(duty IN ('ADMIN','SUPERVISOR','DISPATCHER','DRIVER')),
    PRIMARY KEY (user_id,duty)
);
-- 候选、节点及提醒只使用生效的具名车辆账号。撤权不要求修改平台任职接口。
CREATE VIEW portal.vehicle_person AS
SELECT u.id,u.name,u.employee_no,u.department_id,d.name AS department
FROM iam.user_account u JOIN iam.department d ON d.id=u.department_id
WHERE u.status='ACTIVE' AND NOT u.it_shared_account AND NOT u.password_setup_required AND d.status='ACTIVE'
AND EXISTS (
    SELECT 1 FROM iam.user_role a JOIN iam.role r ON r.id=a.role_id
    WHERE a.user_id=u.id AND a.module='PLATFORM' AND a.role_code IN ('VEHICLE_USE','VEHICLE_MANAGE')
      AND a.state='ACTIVE' AND r.status='ACTIVE' AND a.valid_from<=now() AND (a.valid_until IS NULL OR a.valid_until>now())
      AND iam.action_enabled(u.id,'PLATFORM.'||a.role_code)
);
CREATE VIEW portal.vehicle_staff AS
SELECT a.user_id,a.duty,p.name,p.employee_no FROM portal.vehicle_duty a JOIN portal.vehicle_person p ON p.id=a.user_id;

-- 每辆车第一次没有历史收车读数时只允许主管初始化，后续优先用上次实际读数。
ALTER TABLE portal.office_vehicle ADD COLUMN first_km numeric(10,1) CHECK(first_km>=0);
ALTER TABLE portal.office_trip
    ADD COLUMN department_id uuid REFERENCES iam.department(id), -- 提交时部门，人员调动不改变已提交的审批路径
    ADD COLUMN dept_by uuid REFERENCES iam.user_account(id), -- 部门审批人
    ADD COLUMN admin_by uuid REFERENCES iam.user_account(id), -- 行政审批人
    ADD COLUMN dispatched_by uuid REFERENCES iam.user_account(id), -- 调度经办人
    ADD COLUMN direct boolean NOT NULL DEFAULT false, -- 管理岗位直派
    ADD COLUMN dispatch_note varchar(500), -- 主管调度备注
    ADD COLUMN driver_id uuid REFERENCES iam.user_account(id), -- 旧司机姓名不强行匹配账号
    ADD COLUMN arrived_at timestamptz, -- 司机实际回厂，主管确认后再结单
    ADD COLUMN parking varchar(160), -- 停放库位
    ADD COLUMN return_check varchar(500), -- 回厂车况及卫生记录
    ADD COLUMN differences text[], -- 偏差信息字段或随车流水编号
    ADD COLUMN difference_note varchar(1000), -- 核对说明
    ADD COLUMN checked_by uuid REFERENCES iam.user_account(id), -- 收车主管
    ADD COLUMN checked_at timestamptz, -- 确认时间独立于回厂时间
    ADD COLUMN changed_at timestamptz NOT NULL DEFAULT now(), -- 当前节点开始时间
    ADD CONSTRAINT trip_arrival_order CHECK(arrived_at IS NULL OR
      (departed_at IS NOT NULL AND arrived_at>departed_at AND in_km IS NOT NULL AND parking IS NOT NULL AND return_check IS NOT NULL));
UPDATE portal.office_trip t SET department_id=u.department_id FROM iam.user_account u WHERE t.applicant_id=u.id;
CREATE INDEX trip_open_node ON portal.office_trip(state,ends_at) WHERE state IN ('PENDING','DISPATCHED');
CREATE INDEX trip_charge_lookup ON portal.office_expense(trip_id) WHERE trip_id IS NOT NULL;

-- 保留原派车占用约束。已登记回厂的车辆在主管确认前仍锁定，逾期提醒到司机实际回厂为止。
CREATE VIEW portal.vehicle_meter AS
SELECT v.id,coalesce(last_trip.in_km,v.first_km) AS km FROM portal.office_vehicle v
LEFT JOIN LATERAL (
    SELECT in_km FROM portal.office_trip t WHERE t.vehicle_id=v.id AND t.state='RETURNED' AND t.in_km IS NOT NULL
    ORDER BY returned_at DESC,id LIMIT 1
) last_trip ON true;

-- 老申请重新走审批，旧派车单先关联司机，已结束的记录保持原样。
CREATE VIEW portal.trip_stage AS
SELECT t.id,t.department_id,t.applicant_id,t.driver_id,
 CASE WHEN t.state='PENDING' THEN CASE WHEN t.dept_by IS NULL THEN 'DEPT' WHEN t.admin_by IS NULL THEN 'ADMIN' ELSE 'DISPATCH' END
      WHEN t.state<>'DISPATCHED' THEN t.state
      WHEN t.arrived_at IS NOT NULL THEN 'CHECK'
      WHEN NOT EXISTS(SELECT 1 FROM portal.vehicle_staff s WHERE s.user_id=t.driver_id AND s.duty='DRIVER') THEN 'ASSIGN'
      WHEN t.departed_at IS NOT NULL THEN 'RETURN'
      WHEN m.km IS NULL THEN 'METER'
      ELSE 'DEPART' END AS stage
FROM portal.office_trip t LEFT JOIN portal.vehicle_meter m ON m.id=t.vehicle_id;

-- 只取本部门在任负责人，申请人不能自审。节点权限、首页待办与通知共用同一组经办人。
CREATE VIEW portal.trip_handler AS
WITH active AS (
  SELECT s.* FROM portal.trip_stage s JOIN portal.office_trip t ON t.id=s.id WHERE t.state IN ('PENDING','DISPATCHED')
)
SELECT a.id,a.stage,m.user_id FROM active a JOIN iam.department_manager m ON m.department_id=a.department_id
 JOIN portal.vehicle_person p ON p.id=m.user_id AND p.department_id=m.department_id
 WHERE a.stage='DEPT' AND m.duty_type='DEPARTMENT_MANAGER' AND m.valid_from<=now()
   AND (m.valid_until IS NULL OR m.valid_until>now()) AND m.user_id<>a.applicant_id
UNION
SELECT a.id,a.stage,s.user_id FROM active a JOIN portal.vehicle_staff s ON
  (a.stage='ADMIN' AND s.duty='ADMIN' AND s.user_id<>a.applicant_id)
  OR (a.stage IN ('DISPATCH','ASSIGN') AND s.duty IN ('SUPERVISOR','DISPATCHER'))
  OR (a.stage IN ('METER','CHECK') AND s.duty='SUPERVISOR')
  OR (a.stage IN ('DEPART','RETURN') AND s.duty='DRIVER' AND s.user_id=a.driver_id);

-- 每次进入节点时生成站内消息。相同事件、收件人只写一次，重复扫描和多重身份不会重复提醒。
CREATE TABLE portal.trip_notice (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    trip_id uuid NOT NULL REFERENCES portal.office_trip(id),
    user_id uuid NOT NULL REFERENCES iam.user_account(id),
    kind text NOT NULL, -- 节点、抄送或超时事件
    content text NOT NULL, -- 消息摘要
    created_at timestamptz NOT NULL DEFAULT now(),
    read_at timestamptz,
    is_task boolean NOT NULL DEFAULT false, -- 节点通知随节点结束退出收件箱
    retired_at timestamptz
);
CREATE UNIQUE INDEX trip_notice_once ON portal.trip_notice(trip_id,user_id,kind) WHERE retired_at IS NULL;
-- 业务处理轨迹按单据版本留存，换人后仍可核对实际办理者。
CREATE TABLE portal.trip_event (
    trip_id uuid NOT NULL REFERENCES portal.office_trip(id),
    version integer NOT NULL,
    actor_id uuid NOT NULL REFERENCES iam.user_account(id),
    action text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(trip_id,version)
);
CREATE INDEX trip_inbox ON portal.trip_notice(user_id,created_at DESC);
