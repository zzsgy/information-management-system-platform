-- 旧投票的题目与选票保持原样。新试卷只允许向开放题末尾追加选项，不改写已发布的题序。
ALTER TABLE portal.community_poll ADD COLUMN sheet jsonb,
    ADD COLUMN starts_at timestamptz,
    ADD CONSTRAINT poll_sheet_type CHECK (sheet IS NULL OR jsonb_typeof(sheet)='object'),
    ADD CONSTRAINT poll_period CHECK (starts_at IS NULL OR closes_at IS NULL OR starts_at<closes_at);
COMMENT ON COLUMN portal.community_poll.sheet IS '多题投票或调查的题目和结果可见规则。空表示旧单题投票';
COMMENT ON COLUMN portal.community_poll.starts_at IS '允许作答的开始时间，空表示发布即开放';

-- 每次整份提交只插入一行。永久轮次与按北京时间计算的每日轮次由服务端决定。
CREATE TABLE portal.community_response (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    post_id uuid NOT NULL REFERENCES portal.community_poll(post_id),
    user_id uuid NOT NULL REFERENCES iam.user_account(id),
    round_key date NOT NULL,
    answers jsonb NOT NULL CHECK (jsonb_typeof(answers)='object' AND answers<>'{}'::jsonb),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE(post_id,user_id,round_key)
);
CREATE INDEX community_response_export ON portal.community_response(post_id,id);
COMMENT ON TABLE portal.community_response IS '每份投票或问卷的完整答卷，不向发起人或其他员工展示参与账号';
COMMENT ON COLUMN portal.community_response.id IS '导出分页游标';
COMMENT ON COLUMN portal.community_response.post_id IS '共享社区主帖、审核状态和分享标识';
COMMENT ON COLUMN portal.community_response.user_id IS '仅用于去重、本人回显和已参与筛选';
COMMENT ON COLUMN portal.community_response.round_key IS '每天一次使用北京时间日期，整期一次固定使用 1970-01-01';
COMMENT ON COLUMN portal.community_response.answers IS '以题目标识索引的答案数组，未作答或分支跳过的题不入库';
COMMENT ON COLUMN portal.community_response.created_at IS '整份答卷提交时刻';
