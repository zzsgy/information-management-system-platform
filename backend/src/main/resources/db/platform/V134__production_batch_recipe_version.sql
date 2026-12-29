-- 批次始终按 route_code 执行。版本号只在新建时取自锁定的产品，无法核实的旧批次不补写。
ALTER TABLE portal.production_batch ADD COLUMN recipe_version integer CHECK (recipe_version > 0);
COMMENT ON COLUMN portal.production_batch.recipe_version IS '建立批次时的产品工艺版本号，与批次进度版本及纸质规程版号分开保存';
