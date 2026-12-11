-- ims:rolling-compatible
-- 设备目录按所在车间维护；生产批次、工序历程和报警继续保存登记时的设备文字。
CREATE TABLE portal.production_equipment (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    workshop varchar(8) NOT NULL CHECK (workshop IN ('B33', 'B15')),
    code varchar(64) NOT NULL,
    name varchar(80) NOT NULL,
    node_name varchar(120) NOT NULL,
    status varchar(12) NOT NULL CHECK (status IN ('CONFIRMED', 'EXAMPLE')),
    enabled boolean NOT NULL DEFAULT true,
    version integer NOT NULL DEFAULT 1
);
CREATE UNIQUE INDEX production_equipment_workshop_code
    ON portal.production_equipment (workshop, lower(code));
COMMENT ON COLUMN portal.production_equipment.workshop IS '设备所在车间，可以与产品原生产车间不同';
COMMENT ON COLUMN portal.production_equipment.node_name IS '该设备适用的工序或公用系统名称';
COMMENT ON COLUMN portal.production_equipment.status IS 'CONFIRMED 为现场已确认，EXAMPLE 为可编辑的示例';
COMMENT ON COLUMN portal.production_equipment.enabled IS '停用后只在管理台账显示，不改写历史记录';
COMMENT ON COLUMN portal.production_equipment.version IS '管理员保存时核对的版本，避免覆盖另一人的修改';

-- 四条为车间已确认的基础配置；示例设备通过管理界面另行添加。
INSERT INTO portal.production_equipment (workshop, code, name, node_name, status)
VALUES ('B33', 'TK101', '溶糖罐', '溶糖', 'CONFIRMED'),
       ('B33', 'TK102', '溶糖罐', '溶糖', 'CONFIRMED'),
       ('B33', 'TK201', '乳化管', '乳化', 'CONFIRMED'),
       ('B33', 'TK202', '乳化管', '乳化', 'CONFIRMED')
ON CONFLICT (workshop, lower(code)) DO NOTHING;
