-- 三个版面共用原有身份、评论和审核。历史附投票的动态仍可从原帖查看。
ALTER TABLE portal.community_content ADD COLUMN kind text NOT NULL DEFAULT 'POST'
    CHECK (kind IN ('POST','POLL','BLOG'));
ALTER TABLE portal.community_content DROP CONSTRAINT community_body_length_check,
    ADD CONSTRAINT community_body_length_check CHECK ((has_image OR length(body)>=1)
    AND length(body)<=CASE WHEN parent_id IS NOT NULL THEN 1000 WHEN kind='BLOG' THEN 50000 ELSE 3000 END);
CREATE INDEX community_section_feed ON portal.community_content(kind,status,created_at DESC) WHERE parent_id IS NULL;
CREATE TABLE portal.community_poll (
    post_id uuid PRIMARY KEY REFERENCES portal.community_content(id),
    allow_options boolean NOT NULL DEFAULT false,
    max_choices integer NOT NULL DEFAULT 1 CHECK (max_choices BETWEEN 1 AND 20),
    closes_at timestamptz
);
INSERT INTO portal.community_poll(post_id) SELECT DISTINCT post_id FROM portal.community_option;
ALTER TABLE portal.community_option DROP CONSTRAINT community_option_position_check,
    ADD CONSTRAINT community_option_position_check CHECK (position BETWEEN 1 AND 50);
ALTER TABLE portal.community_vote DROP CONSTRAINT community_vote_pkey,
    ADD PRIMARY KEY(post_id,user_id,option_id);
CREATE TABLE portal.community_blog_draft (
    id uuid PRIMARY KEY,
    author_id uuid NOT NULL REFERENCES iam.user_account(id),
    title varchar(120) NOT NULL,
    body text NOT NULL CHECK(length(body)<=50000),
    version integer NOT NULL,
    submitted_version integer NOT NULL DEFAULT 0,
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX community_personal_drafts ON portal.community_blog_draft(author_id,updated_at DESC);
COMMENT ON COLUMN portal.community_content.kind IS '同事动态、独立投票或实名 Markdown 博客';
COMMENT ON TABLE portal.community_poll IS '独立投票及历史帖投票共用的规则';
COMMENT ON COLUMN portal.community_poll.allow_options IS '参与人可在截止前补充选项';
COMMENT ON COLUMN portal.community_poll.max_choices IS '每人一张选票中可选的最大项数';
COMMENT ON COLUMN portal.community_poll.closes_at IS '停止新增选项与投票的时刻，空表示长期开放';
COMMENT ON TABLE portal.community_blog_draft IS '实名作者私有的 Markdown 工作稿，与提交审核的正文独立';
COMMENT ON COLUMN portal.community_blog_draft.version IS '写入版本，防止不同设备覆盖草稿';
COMMENT ON COLUMN portal.community_blog_draft.submitted_version IS '最近送审的草稿版本';
