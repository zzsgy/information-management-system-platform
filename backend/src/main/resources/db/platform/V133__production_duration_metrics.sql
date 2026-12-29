-- V131 的录入类型检查由 PostgreSQL 自动命名，按涉及的列找到原约束。
DO $$
DECLARE
    input_check text;
BEGIN
    SELECT c.conname INTO STRICT input_check
    FROM pg_constraint c
    JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=ANY(c.conkey)
    WHERE c.conrelid='portal.production_metric'::regclass AND c.contype='c' AND a.attname='input_type';
    EXECUTE format('ALTER TABLE portal.production_metric DROP CONSTRAINT %I',input_check);
END $$;

ALTER TABLE portal.production_metric
    ADD COLUMN duration_start_id uuid REFERENCES portal.production_metric(id),
    ADD COLUMN duration_end_id uuid REFERENCES portal.production_metric(id),
    ADD CONSTRAINT production_metric_input_type_check CHECK (
        CASE WHEN input_type='DURATION' THEN
            value_type='NUMBER' AND mode='ONCE' AND unit IS NOT DISTINCT FROM 'min' AND project='时长'
            AND duration_start_id IS NOT NULL AND duration_end_id IS NOT NULL AND duration_start_id<>duration_end_id
        ELSE
            (input_type IS NULL OR input_type=value_type OR (input_type='DATETIME' AND value_type='TEXT'))
            AND duration_start_id IS NULL AND duration_end_id IS NULL
        END
    );
COMMENT ON COLUMN portal.production_metric.duration_start_id IS '自动时长的开始时间，同一工序的单次日期时间记录项';
COMMENT ON COLUMN portal.production_metric.duration_end_id IS '自动时长的结束时间，同一工序的另一单次日期时间记录项';
COMMENT ON COLUMN portal.production_metric.input_type IS '录入类型，历史数据沿用原值类型，日期时间按文字保存，时长按分钟计算';
