-- 详细操作随产品工艺版本保存，不改动已建批次及原版本。
CREATE TABLE portal.production_operation (
    id uuid PRIMARY KEY,
    route_code varchar(40) NOT NULL,
    node_key varchar(40) NOT NULL,
    code text NOT NULL,
    name text NOT NULL,
    note text NOT NULL DEFAULT '',
    sort_order integer NOT NULL,
    FOREIGN KEY(route_code,node_key) REFERENCES portal.production_node(route_code,key),
    UNIQUE(route_code,node_key,code)
);
COMMENT ON TABLE portal.production_operation IS '生产工序内按执行顺序配置的操作步骤';
COMMENT ON COLUMN portal.production_operation.id IS '当前版本的操作步骤标识';
COMMENT ON COLUMN portal.production_operation.route_code IS '不可变路线版本';
COMMENT ON COLUMN portal.production_operation.node_key IS '版本内工序键';
COMMENT ON COLUMN portal.production_operation.code IS '工序内操作编码';
COMMENT ON COLUMN portal.production_operation.name IS '操作名称';
COMMENT ON COLUMN portal.production_operation.note IS '操作说明，可独立于记录项配置';
COMMENT ON COLUMN portal.production_operation.sort_order IS '工序内操作顺序';

ALTER TABLE portal.production_metric
    ADD COLUMN operation_id uuid REFERENCES portal.production_operation,
    ADD COLUMN input_type text CHECK (input_type=value_type OR (input_type='DATETIME' AND value_type='TEXT')),
    ADD COLUMN required boolean NOT NULL DEFAULT false,
    ADD COLUMN project text NOT NULL DEFAULT '';
COMMENT ON COLUMN portal.production_metric.operation_id IS '所属操作步骤，旧版记录与请验表可为空';
COMMENT ON COLUMN portal.production_metric.input_type IS '录入类型，历史数据沿用原值类型，日期时间按文字保存';
COMMENT ON COLUMN portal.production_metric.required IS '该记录项在工艺配置中是否必填';
COMMENT ON COLUMN portal.production_metric.project IS '当前工序下的数值监测项目，留空表示未分类';
