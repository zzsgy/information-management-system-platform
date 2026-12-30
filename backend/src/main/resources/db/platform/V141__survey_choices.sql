-- 私密补项不进入公开题目 JSON，按问卷、题号和登录账号隔离。重名不会暴露他人曾添加过该选项。
CREATE TABLE portal.survey_private_option (
    post_id uuid NOT NULL REFERENCES portal.community_poll(post_id),
    question varchar(40) NOT NULL,
    user_id uuid NOT NULL REFERENCES iam.user_account(id),
    label varchar(80) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (post_id,user_id,question,label)
);
COMMENT ON TABLE portal.survey_private_option IS '私密问卷候选项，仅添加者和发起人可见，不返回添加账号';
COMMENT ON COLUMN portal.survey_private_option.question IS '已发布问卷内的固定题号';
COMMENT ON COLUMN portal.survey_private_option.user_id IS '添加者账号，仅服务端鉴权使用';
COMMENT ON COLUMN portal.survey_private_option.label IS '审核通过的补充选项文字';
-- 同名候选可能在其他人处公开出现。按提交时的选票标记私密项，后续同名公开补项不能改变旧票可见性。
ALTER TABLE portal.community_response ADD COLUMN private_choices jsonb NOT NULL DEFAULT '{}'::jsonb
    CHECK(jsonb_typeof(private_choices)='object');
COMMENT ON COLUMN portal.community_response.private_choices IS '本次已选的私密项，按题号分组。历史答卷默认没有私密项';

-- 仅包含识别候选所需的信息。员工用工号、部门用编码区分重名，部门范围始终取当前有效任职。
CREATE VIEW portal.survey_directory AS
    SELECT 'PERSON'::text AS kind,u.department_id,u.name||' · '||u.employee_no AS label,d.name AS department
    FROM iam.user_account u JOIN iam.department d ON d.id=u.department_id
    WHERE u.status='ACTIVE' AND NOT u.it_shared_account AND d.status='ACTIVE'
    UNION ALL
    SELECT 'DEPT',id,name||' · '||code,name FROM iam.department WHERE status='ACTIVE';
