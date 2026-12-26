-- 历史工作簿按产品授权，与人员导入和在线批次原件分开检测。
ALTER TABLE storage.upload_session DROP CONSTRAINT upload_session_purpose_check;
ALTER TABLE storage.upload_session ADD CONSTRAINT upload_session_purpose_check
 CHECK(purpose IN ('DRIVE_FILE','DRIVE_VERSION','ARCHIVE_PDF','EVIDENCE','IMPORT_XLSX','ARCHIVE_CHECKLIST','ARCHIVE_ATTACHMENT','ARCHIVE_REGISTRATION_CHECKLIST','PRODUCTION_RECORD','PRODUCTION_HISTORY'));

-- 旧版仅回填有明确产品外键的路线，禁止用可变的产品名称猜测归属。
CREATE TABLE portal.production_product_route (
    product_id uuid NOT NULL REFERENCES portal.production_product,
    route_code varchar(40) NOT NULL REFERENCES portal.production_route,
    PRIMARY KEY(product_id,route_code)
);
COMMENT ON TABLE portal.production_product_route IS '历史纸单可选的产品工艺版本';
COMMENT ON COLUMN portal.production_product_route.product_id IS '登记产品';
COMMENT ON COLUMN portal.production_product_route.route_code IS '不可变工艺版本';
INSERT INTO portal.production_product_route
SELECT id,route_code FROM portal.production_product
UNION SELECT product_id,route_code FROM portal.production_batch WHERE product_id IS NOT NULL;

ALTER TABLE portal.production_import_batch ADD COLUMN row_count integer NOT NULL DEFAULT 0;
COMMENT ON COLUMN portal.production_import_batch.row_count IS '本批原始数据行数，含批次表头记录';
