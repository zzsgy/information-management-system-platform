-- 配置随工艺版本保存。旧工艺的普通数值沿用最近一次实测，原始记录和预警规则保持不变。
ALTER TABLE portal.production_metric
    ADD COLUMN trend_enabled boolean NOT NULL DEFAULT true,
    ADD COLUMN trend_default boolean NOT NULL DEFAULT false,
    ADD COLUMN trend_color varchar(7),
    ADD COLUMN trend_method text NOT NULL DEFAULT 'LAST',
    ADD COLUMN trend_occurrence integer,
    ADD CONSTRAINT production_trend_default_enabled CHECK (NOT trend_default OR trend_enabled),
    ADD CONSTRAINT production_trend_color_hex CHECK (trend_color ~ '^#[0-9a-fA-F]{6}$'),
    ADD CONSTRAINT production_trend_method CHECK (
        trend_method='LAST' OR (mode='MULTI' AND trend_method IN ('MAX','MIN','AVG','OCCURRENCE'))
    ),
    ADD CONSTRAINT production_trend_occurrence CHECK (
        (trend_method='OCCURRENCE' AND trend_occurrence IS NOT NULL AND trend_occurrence>0)
        OR (trend_method<>'OCCURRENCE' AND trend_occurrence IS NULL)
    );
COMMENT ON COLUMN portal.production_metric.trend_enabled IS '普通数值和自动时长是否参与本版本的跨批次趋势，关闭不影响原始填报及预警';
COMMENT ON COLUMN portal.production_metric.trend_default IS '该工序同项目同单位的初始曲线，组内未指定时取可见项的前 3 项';
COMMENT ON COLUMN portal.production_metric.trend_color IS '曲线固定颜色 #RRGGBB，留空采用大屏自动配色';
COMMENT ON COLUMN portal.production_metric.trend_method IS '每批代表值，LAST 末次实测、MAX 最大、MIN 最小、AVG 平均、OCCURRENCE 指定检测序号';
COMMENT ON COLUMN portal.production_metric.trend_occurrence IS '指定检测序号，从 1 开始，对应原始记录的 occurrence';
