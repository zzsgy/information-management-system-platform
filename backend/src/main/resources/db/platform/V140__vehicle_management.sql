-- 业务移除保留原单、办理轨迹及编号。软删除的派单不再占用车辆；已移除台账允许重新登记车牌。
ALTER TABLE portal.office_vehicle ADD COLUMN removed_at timestamptz,
    DROP CONSTRAINT office_vehicle_plate_key;
ALTER TABLE portal.office_expense ADD COLUMN removed_at timestamptz;
ALTER TABLE portal.office_trip ADD COLUMN removed_at timestamptz;
CREATE UNIQUE INDEX vehicle_current_plate ON portal.office_vehicle(plate) WHERE removed_at IS NULL;
DROP INDEX portal.office_car_out;
CREATE UNIQUE INDEX office_car_out ON portal.office_trip(vehicle_id)
    WHERE departed_at IS NOT NULL AND state='DISPATCHED' AND removed_at IS NULL;
COMMENT ON COLUMN portal.office_vehicle.removed_at IS '行政经理移除台账时间，历史费用及行程仍可追溯';
COMMENT ON COLUMN portal.office_trip.removed_at IS '移除后不计入调度、用车里程或导出';
COMMENT ON COLUMN portal.office_expense.removed_at IS '移除后不计入车辆或行政支出';

-- 行政经理增补业务岗位仅在没有有效主管时生效，原任职表仍单独维护。
CREATE OR REPLACE VIEW portal.vehicle_staff AS
WITH assigned AS (
    SELECT a.user_id,a.duty,p.name,p.employee_no FROM portal.vehicle_duty a JOIN portal.vehicle_person p ON p.id=a.user_id
)
SELECT * FROM assigned
UNION ALL
SELECT user_id,'SUPERVISOR',name,employee_no FROM assigned
WHERE duty='ADMIN' AND NOT EXISTS (SELECT 1 FROM assigned WHERE duty='SUPERVISOR');

-- 同一去点车牌当日流水唯一。仅对点号不同而产生冲突的历史分组，将后出现的重复号续排到末尾。
DROP INDEX portal.office_trip_dispatch_number;
WITH grouped AS (
    SELECT id,translate(dispatch_prefix,'·.．•・','') AS prefix,dispatch_serial AS serial
    FROM portal.office_trip WHERE dispatch_prefix IS NOT NULL
), numbered AS (
    SELECT *,row_number() OVER(PARTITION BY prefix,serial ORDER BY id) AS rn FROM grouped
), mapped AS (
    SELECT id,prefix,CASE WHEN rn=1 THEN serial ELSE max(serial) OVER (PARTITION BY prefix)
      + count(*) FILTER (WHERE rn>1) OVER(PARTITION BY prefix ORDER BY serial,id) END AS serial FROM numbered
)
UPDATE portal.office_trip t SET dispatch_prefix=m.prefix,dispatch_serial=m.serial
FROM mapped m WHERE t.id=m.id AND (t.dispatch_prefix,t.dispatch_serial) IS DISTINCT FROM (m.prefix,m.serial);
CREATE UNIQUE INDEX office_trip_dispatch_number ON portal.office_trip(dispatch_prefix,dispatch_serial)
    WHERE dispatch_prefix IS NOT NULL;
COMMENT ON COLUMN portal.office_trip.dispatch_serial IS '同一去点车牌同一计划出发日的正整数流水，展示时至少两位';

-- 已移除行程不影响司机里程和待办节点。
CREATE OR REPLACE VIEW portal.vehicle_meter AS
SELECT v.id,coalesce(last_trip.in_km,v.first_km) AS km FROM portal.office_vehicle v
LEFT JOIN LATERAL (
    SELECT in_km FROM portal.office_trip t WHERE t.removed_at IS NULL AND t.vehicle_id=v.id AND t.state='RETURNED' AND t.in_km IS NOT NULL
    ORDER BY returned_at DESC,id LIMIT 1
) last_trip ON true;

-- 老申请重新走审批，旧派车单先关联司机，已结束的记录保持原样。
CREATE OR REPLACE VIEW portal.trip_stage AS
SELECT t.id,t.department_id,t.applicant_id,t.driver_id,
 CASE WHEN t.state='PENDING' THEN CASE WHEN t.dept_by IS NULL THEN 'DEPT' WHEN t.admin_by IS NULL THEN 'ADMIN' ELSE 'DISPATCH' END
      WHEN t.state<>'DISPATCHED' THEN t.state
      WHEN t.arrived_at IS NOT NULL THEN 'CHECK'
      WHEN NOT EXISTS(SELECT 1 FROM portal.vehicle_staff s WHERE s.user_id=t.driver_id AND s.duty='DRIVER') THEN 'ASSIGN'
      WHEN t.departed_at IS NOT NULL THEN 'RETURN'
      WHEN m.km IS NULL THEN 'METER'
      ELSE 'DEPART' END AS stage
FROM portal.office_trip t LEFT JOIN portal.vehicle_meter m ON m.id=t.vehicle_id WHERE t.removed_at IS NULL;
