-- ims:rolling-compatible
-- 手工维护与计划备份共用上海时区的一个整点小时；执行中跨过窗口继续完成。
CREATE FUNCTION ops.maintenance_window_open(window_hour integer, observation timestamptz)
RETURNS boolean LANGUAGE sql STABLE STRICT AS $$
 SELECT EXTRACT(HOUR FROM observation AT TIME ZONE 'Asia/Shanghai')::integer = window_hour
$$;
COMMENT ON FUNCTION ops.maintenance_window_open(integer,timestamptz) IS '按上海时间判断允许发起停机的小时，不受数据库会话时区影响';
COMMENT ON COLUMN ops.backup_plan.hour_shanghai IS '上海时间的维护窗口开始小时，以后一小时内可启动手工维护和每日备份';
