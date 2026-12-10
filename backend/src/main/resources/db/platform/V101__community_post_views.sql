-- 员工实际打开同事圈详情时记一次；北京时间同一自然日重复打开同一帖不重复计数。
CREATE TABLE portal.community_post_view (
    post_id uuid NOT NULL REFERENCES portal.community_content(id) ON DELETE CASCADE,
    user_id uuid NOT NULL REFERENCES iam.user_account(id) ON DELETE CASCADE,
    viewed_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    view_day date GENERATED ALWAYS AS ((viewed_at AT TIME ZONE 'Asia/Shanghai')::date) STORED,
    PRIMARY KEY(post_id,user_id,view_day)
);
CREATE INDEX community_monthly_views ON portal.community_post_view(viewed_at,post_id);
COMMENT ON TABLE portal.community_post_view IS '同事圈月榜的按帖子、账号和北京时间日期去重的浏览记录';
