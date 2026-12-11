-- 文章沿用原标识和审核快照，历史文章显示在“综合技术”专题。
ALTER TABLE portal.community_blog_draft ADD COLUMN topic varchar(60) NOT NULL DEFAULT '综合技术';
ALTER TABLE portal.community_content ADD COLUMN article_topic varchar(60);
UPDATE portal.community_content SET article_topic='综合技术' WHERE kind='BLOG';
ALTER TABLE portal.community_blog_draft DROP CONSTRAINT community_blog_draft_body_check,
    ADD CHECK (length(body)<=500000);
ALTER TABLE portal.community_content DROP CONSTRAINT community_body_length_check,
    ADD CONSTRAINT community_body_length_check CHECK ((has_image OR length(body)>=1)
    AND length(body)<=CASE WHEN parent_id IS NOT NULL THEN 1000 WHEN kind='BLOG' THEN 500000 ELSE 3000 END);
CREATE INDEX technical_article_topics ON portal.community_content(article_topic,created_at DESC)
    WHERE kind='BLOG' AND status='PUBLISHED';
