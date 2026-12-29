-- 派车时固化车牌和北京时间下的计划出发日期。未派车申请没有流水号，撤销不回收旧号。
ALTER TABLE portal.office_trip
    ADD COLUMN dispatch_prefix text,
    ADD COLUMN dispatch_serial integer,
    ADD CONSTRAINT office_trip_serial_pair CHECK (
        (dispatch_prefix IS NULL) = (dispatch_serial IS NULL) AND dispatch_serial > 0
    );
COMMENT ON COLUMN portal.office_trip.dispatch_prefix IS '派车单号前缀 BLK27-车牌-计划出发年月日';
COMMENT ON COLUMN portal.office_trip.dispatch_serial IS '同一车牌同一计划出发日的正整数流水，展示时至少三位';

-- 历史撤销单已解除车辆关联，按原撤销记录中留存的车牌归组。先按实际派车时间排序，旧系统缺失时间时使用创建时间。
WITH dispatched AS (
    SELECT t.id,'BLK27-' || v.plate || '-' || to_char(t.starts_at AT TIME ZONE 'Asia/Shanghai','YYYYMMDD') AS prefix,
           coalesce((SELECT min(e.created_at) FROM portal.trip_event e
                     WHERE e.trip_id=t.id AND e.action IN ('direct','dispatch')), t.created_at) AS issued
    FROM portal.office_trip t
    JOIN portal.office_vehicle v ON v.id=t.vehicle_id OR
        (t.vehicle_id IS NULL AND t.state='CANCELLED' AND t.dispatch_note LIKE '% · 撤销原因 %'
         AND v.plate=split_part(t.dispatch_note,' · ',1))
), numbered AS (
    SELECT id,prefix,row_number() OVER (PARTITION BY prefix ORDER BY issued,id) AS serial FROM dispatched
)
UPDATE portal.office_trip t SET dispatch_prefix=n.prefix,dispatch_serial=n.serial
FROM numbered n WHERE n.id=t.id;

CREATE UNIQUE INDEX office_trip_dispatch_number ON portal.office_trip(dispatch_prefix,dispatch_serial)
    WHERE dispatch_prefix IS NOT NULL;
