-- 附图与帖子同事务保存，删除帖子时级联清除，仅存一份重编码的显示图。
CREATE TABLE portal.community_image (
    post_id uuid PRIMARY KEY REFERENCES portal.community_content(id) ON DELETE CASCADE,
    media_type text NOT NULL CHECK (media_type IN ('image/png','image/jpeg')),
    pixels bytea NOT NULL CHECK (octet_length(pixels) BETWEEN 1 AND 2097152)
);
COMMENT ON TABLE portal.community_image IS '同事圈帖子附图，读取权限随帖子审核状态变化';
COMMENT ON COLUMN portal.community_image.post_id IS '所属帖子，每帖最多一张';
COMMENT ON COLUMN portal.community_image.media_type IS '服务端解码确认的图片媒体类型';
COMMENT ON COLUMN portal.community_image.pixels IS '解码后重新编码的图片内容';
