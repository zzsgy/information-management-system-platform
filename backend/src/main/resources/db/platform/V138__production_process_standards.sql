-- 操作人员依据建批时的工艺核对实测值。旧工艺沿用未设置状态，不从领导管理规则推断生产标准。
ALTER TABLE portal.production_metric
    ADD COLUMN process_target numeric,
    ADD COLUMN process_low numeric,
    ADD COLUMN process_high numeric,
    ADD CONSTRAINT production_process_range CHECK (
        process_low <= process_high AND process_target >= process_low AND process_target <= process_high
    ),
    ADD CONSTRAINT production_process_numeric CHECK (
        value_type='NUMBER' OR (process_target IS NULL AND process_low IS NULL AND process_high IS NULL)
    );
COMMENT ON COLUMN portal.production_metric.process_target IS '本工艺版本的目标值，与记录项同单位，可单独设置，仅供核对';
COMMENT ON COLUMN portal.production_metric.process_low IS '工艺下限，等于下限视为范围内，留空不限制下界';
COMMENT ON COLUMN portal.production_metric.process_high IS '工艺上限，等于上限视为范围内，留空不限制上界';
