-- 取消独立派车岗位，不迁升其他账号。经办人快照、已结单据及审批轨迹保持原样。
DELETE FROM portal.vehicle_duty WHERE duty='DISPATCHER';
ALTER TABLE portal.vehicle_duty DROP CONSTRAINT vehicle_duty_duty_check,
  ADD CONSTRAINT vehicle_duty_duty_check CHECK(duty IN ('ADMIN','SUPERVISOR','DRIVER'));
UPDATE portal.vehicle_policy SET version=version+1;

-- 主管办理待派与司机补派，部门和行政审批、司机节点仍按原规则判定。
CREATE OR REPLACE VIEW portal.trip_handler AS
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
  OR (a.stage IN ('DISPATCH','ASSIGN') AND s.duty='SUPERVISOR')
  OR (a.stage IN ('METER','CHECK') AND s.duty='SUPERVISOR')
  OR (a.stage IN ('DEPART','RETURN') AND s.duty='DRIVER' AND s.user_id=a.driver_id);

-- 原派车人的待办立即退出收件箱，补齐现任主管的任务。无人任职时保留单据等待重新配置。
UPDATE portal.trip_notice n SET retired_at=now()
WHERE is_task AND retired_at IS NULL AND kind IN ('DISPATCH','ASSIGN')
  AND NOT EXISTS(SELECT 1 FROM portal.trip_handler h
    WHERE h.id=n.trip_id AND h.user_id=n.user_id AND h.stage=n.kind);
INSERT INTO portal.trip_notice(trip_id,user_id,kind,content,is_task)
SELECT t.id,h.user_id,h.stage,
       CASE h.stage WHEN 'DISPATCH' THEN '安排派车' ELSE '关联驾驶员' END
       ||' · '||coalesce(v.plate,t.rider)||' · '||t.destination,true
FROM portal.trip_handler h JOIN portal.office_trip t ON t.id=h.id
LEFT JOIN portal.office_vehicle v ON v.id=t.vehicle_id
WHERE h.stage IN ('DISPATCH','ASSIGN') ON CONFLICT DO NOTHING;

-- 车险期间为含起止日的一对自然日，允许历史车辆暂未登记。下次保养按日期管理。
ALTER TABLE portal.office_vehicle
    ADD COLUMN insurance_from date,
    ADD COLUMN insurance_to date,
    ADD COLUMN next_service date,
    ADD CONSTRAINT vehicle_insurance_period CHECK(
      (insurance_from IS NULL AND insurance_to IS NULL) OR
      (insurance_from IS NOT NULL AND insurance_to IS NOT NULL AND insurance_from<=insurance_to));
-- 保养履历复用原费用明细，初始计划取每辆车最近一次填写的有效计划，不新增费用。
CREATE INDEX vehicle_maintenance_history ON portal.office_expense(vehicle_id,occurred_on DESC,updated_at DESC,id DESC)
    WHERE item='保养' AND vehicle_id IS NOT NULL;
UPDATE portal.office_vehicle v SET next_service=e.next_service
FROM (SELECT DISTINCT ON (vehicle_id) vehicle_id,next_service FROM portal.office_expense
      WHERE vehicle_id IS NOT NULL AND item='保养' AND next_service IS NOT NULL
      ORDER BY vehicle_id,occurred_on DESC,updated_at DESC,id DESC) e
WHERE v.id=e.vehicle_id;
-- 按计划出发时刻和单号稳定分段导出。
CREATE INDEX trip_export_period ON portal.office_trip(starts_at,id);
