-- 旧纸单可能没有日期，不以系统录入时间回填生产日期。
ALTER TABLE portal.production_batch ADD COLUMN history_date date;
COMMENT ON COLUMN portal.production_batch.history_date IS '历史批次原件上的生产日期（北京时间），Excel 导入和手工补录时可填，未知留空';
