-- 保留用户选中的相对目录，续办和改名发布时仍落在同一层。旧会话及普通单文件不填。
ALTER TABLE storage.upload_session ADD COLUMN drive_relative_folder text
    CHECK (drive_relative_folder IS NULL OR (module='DRIVE' AND purpose='DRIVE_FILE'));
COMMENT ON COLUMN storage.upload_session.drive_relative_folder IS '本部门内部上传的公盘相对目录，仅作为目录名称序列，不作为服务器文件路径';
