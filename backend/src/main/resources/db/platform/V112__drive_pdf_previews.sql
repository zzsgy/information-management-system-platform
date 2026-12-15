-- ims:rolling-compatible
-- 只登记可重新生成的公盘预览，文件内容保存在服务私有目录，和原件版本一一对应。
CREATE TABLE drive.pdf_preview (
 version_id uuid PRIMARY KEY REFERENCES drive.document_version(id) ON DELETE CASCADE,
 source_sha varchar(64) NOT NULL,
 page_count integer CHECK(page_count BETWEEN 1 AND 10000),
 requested_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
 retry_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
 failures integer NOT NULL DEFAULT 0,
 last_error varchar(80),
 lease_until timestamptz,
 checked_at timestamptz
);
COMMENT ON TABLE drive.pdf_preview IS '公盘 PDF 后台准备及断点续作，每个已发布版本独立登记';
COMMENT ON COLUMN drive.pdf_preview.version_id IS '不可变文件版本';
COMMENT ON COLUMN drive.pdf_preview.source_sha IS '发布时原件 SHA-256';
COMMENT ON COLUMN drive.pdf_preview.page_count IS '隔离解析器确认的总页数，待解析时为空';
COMMENT ON COLUMN drive.pdf_preview.requested_at IS '最近请求准备的时间，新版本和当前目录优先';
COMMENT ON COLUMN drive.pdf_preview.retry_at IS '失败或完成一批后允许再次领取的时间';
COMMENT ON COLUMN drive.pdf_preview.failures IS '连续生成失败次数';
COMMENT ON COLUMN drive.pdf_preview.last_error IS '最后一次失败的业务错误码，不保存路径';
COMMENT ON COLUMN drive.pdf_preview.lease_until IS '领取租约到期时间，进程终止后可接续';
COMMENT ON COLUMN drive.pdf_preview.checked_at IS '最近一次完整复核原件双副本的时间';

CREATE TABLE drive.pdf_page (
 version_id uuid NOT NULL REFERENCES drive.pdf_preview(version_id) ON DELETE CASCADE,
 page_no integer NOT NULL CHECK(page_no BETWEEN 1 AND 10000),
 storage_key uuid NOT NULL UNIQUE,
 digest varchar(64) NOT NULL,
 source_stamp varchar(64) NOT NULL,
 byte_size integer NOT NULL CHECK(byte_size BETWEEN 1 AND 46137360),
 layered boolean NOT NULL,
 PRIMARY KEY(version_id,page_no)
);
COMMENT ON TABLE drive.pdf_page IS '已原子写入的公盘 PDF 预览页，每次交付前校验文件摘要';
COMMENT ON COLUMN drive.pdf_page.version_id IS '预览所属版本';
COMMENT ON COLUMN drive.pdf_page.page_no IS '从 1 开始的原件页码';
COMMENT ON COLUMN drive.pdf_page.storage_key IS '服务私有目录内的随机文件名';
COMMENT ON COLUMN drive.pdf_page.digest IS '三档图像文件的 SHA-256';
COMMENT ON COLUMN drive.pdf_page.source_stamp IS '生成时两个已验证原件的文件标识、长度和修改时间的摘要';
COMMENT ON COLUMN drive.pdf_page.byte_size IS '预览文件字节数';
COMMENT ON COLUMN drive.pdf_page.layered IS '该页是否包含缩略图和快速预览';
