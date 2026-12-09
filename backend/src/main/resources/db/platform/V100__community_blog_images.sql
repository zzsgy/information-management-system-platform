-- 图片内容在同一篇博客内不可变，工作稿和送审稿分别引用，避免草稿覆盖读者可见的配图。
CREATE TABLE portal.community_blog_image (
    blog_id uuid NOT NULL REFERENCES portal.community_blog_draft(id) ON DELETE CASCADE,
    image_id uuid NOT NULL,
    media_type text NOT NULL CHECK (media_type IN ('image/jpeg','image/png')),
    pixels bytea NOT NULL CHECK (octet_length(pixels) BETWEEN 1 AND 2097152),
    in_draft boolean NOT NULL DEFAULT true,
    in_submission boolean NOT NULL DEFAULT false,
    PRIMARY KEY(blog_id,image_id)
);
COMMENT ON TABLE portal.community_blog_image IS '按文章分配访问权限的 Markdown 正文图片';
COMMENT ON COLUMN portal.community_blog_image.in_draft IS '当前作者工作稿是否包含该图';
COMMENT ON COLUMN portal.community_blog_image.in_submission IS '当前送审或已公开版本是否包含该图';
