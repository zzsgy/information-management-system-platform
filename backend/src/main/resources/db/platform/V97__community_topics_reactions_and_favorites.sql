-- 扩展既有频道与表态取值，原主帖、评论及表态记录直接沿用。
ALTER TABLE portal.community_content
    DROP CONSTRAINT community_content_channel_check,
    ADD CONSTRAINT community_content_channel_check CHECK (
        channel IN ('TEA','TECH','CAMPUS','IDEAS','MARKET','DAILY','TIPS','HOBBY','EVENT')),
    -- V95 的 check3 限制只有主帖才能附图；check2 要求正文至少一字。
    DROP CONSTRAINT community_content_check3,
    DROP CONSTRAINT community_content_check2,
    ADD CONSTRAINT community_body_length_check CHECK (
        (has_image OR length(body) >= 1)
        AND length(body) <= CASE WHEN parent_id IS NULL THEN 3000 ELSE 1000 END);

ALTER TABLE portal.community_reaction
    DROP CONSTRAINT community_reaction_code_check,
    ADD CONSTRAINT community_reaction_code_check CHECK (code IN ('MELON','LIKE','LAUGH','WATCH'));

-- 表情收藏逐条归属员工。读写均以会话账号过滤，跨设备可见。
CREATE TABLE portal.community_emoji_favorite (
    user_id uuid NOT NULL REFERENCES iam.user_account(id) ON DELETE CASCADE,
    symbol text NOT NULL CHECK (char_length(symbol) BETWEEN 1 AND 16),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, symbol)
);
COMMENT ON TABLE portal.community_emoji_favorite IS '同事圈个人内置表情收藏';
COMMENT ON COLUMN portal.community_emoji_favorite.user_id IS '收藏归属的员工账号';
COMMENT ON COLUMN portal.community_emoji_favorite.symbol IS '内置表情目录中的 Unicode 表情';
COMMENT ON COLUMN portal.community_emoji_favorite.created_at IS '加入收藏的时间';

CREATE TABLE portal.community_favorite_image (
    user_id uuid NOT NULL REFERENCES iam.user_account(id) ON DELETE CASCADE,
    id uuid NOT NULL,
    media_type text NOT NULL CHECK (media_type IN ('image/png','image/jpeg')),
    pixels bytea NOT NULL CHECK (octet_length(pixels) BETWEEN 1 AND 2097152),
    content_hash bytea GENERATED ALWAYS AS (sha256(pixels)) STORED,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, id),
    UNIQUE (user_id, content_hash)
);
COMMENT ON TABLE portal.community_favorite_image IS '员工私有图片表情，引用到帖子或评论时另存独立快照';
COMMENT ON COLUMN portal.community_favorite_image.user_id IS '收藏图片归属的员工账号';
COMMENT ON COLUMN portal.community_favorite_image.id IS '该账号内的图片标识，用于幂等上传';
COMMENT ON COLUMN portal.community_favorite_image.media_type IS '服务端校验并重编码得到的实际图片格式';
COMMENT ON COLUMN portal.community_favorite_image.pixels IS '去除原图元数据后的图像';
COMMENT ON COLUMN portal.community_favorite_image.content_hash IS '同一账号内用于重复收藏检查的像素文件摘要';
COMMENT ON COLUMN portal.community_favorite_image.created_at IS '图片加入个人表情包的时间';
COMMENT ON TABLE portal.community_image IS '同事圈帖子或评论附图，读取权限随内容与所属主帖的审核状态变化';
COMMENT ON COLUMN portal.community_image.post_id IS '所属帖子或评论，每条内容最多一张图片';
COMMENT ON COLUMN portal.community_content.has_image IS '主帖或评论是否附带经过服务端处理的图片';
