-- 标准值和上下限随同一版规则保存，旧读数仍按原版本判定，不补推历史目标。
ALTER TABLE portal.production_rule
    ADD COLUMN standard_value numeric,
    ADD CONSTRAINT production_rule_standard_range CHECK (
        (low_limit IS NULL OR standard_value >= low_limit)
        AND (high_limit IS NULL OR standard_value <= high_limit)
    );
COMMENT ON COLUMN portal.production_rule.standard_value IS '可选工艺目标值，与记录项同单位，仅供对照，越限仍按上下限判定';

-- 趋势按不可变路线截取最近一组在线批次，未填报的批次也要占据横轴。
CREATE INDEX production_online_batch_trend ON portal.production_batch(route_code,created_at DESC,id DESC)
    WHERE data_origin='ONLINE' AND entry_mode='STRUCTURED' AND NOT is_sample;
