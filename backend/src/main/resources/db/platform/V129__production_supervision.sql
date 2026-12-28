-- 依附不可变的规则版本，未配置的严重界限和时限不参与判断。
ALTER TABLE portal.production_rule ADD COLUMN severe_low numeric, ADD COLUMN severe_high numeric,
    ADD COLUMN stale_minutes integer CHECK (stale_minutes>0);
COMMENT ON COLUMN portal.production_rule.severe_low IS '可选严重预警下限';
COMMENT ON COLUMN portal.production_rule.severe_high IS '可选严重预警上限';
COMMENT ON COLUMN portal.production_rule.stale_minutes IS '重复采集点的未更新提示分钟数';

ALTER TABLE portal.production_alert ADD COLUMN episode uuid;
COMMENT ON COLUMN portal.production_alert.episode IS '同次连续越限的首条事件，旧记录各自保留';

CREATE TABLE portal.production_pause (
    id uuid PRIMARY KEY, run_id uuid NOT NULL REFERENCES portal.production_step_run,
    reason text NOT NULL, paused_at timestamptz NOT NULL, paused_by uuid NOT NULL REFERENCES iam.user_account,
    recorded_at timestamptz NOT NULL DEFAULT now(), resumed_at timestamptz, resumed_by uuid REFERENCES iam.user_account,
    resume_recorded_at timestamptz, CHECK(resumed_at>=paused_at)
);
CREATE UNIQUE INDEX production_one_pause ON portal.production_pause(run_id) WHERE resumed_at IS NULL;
COMMENT ON TABLE portal.production_pause IS '实际暂停与恢复区间，保留各自系统操作时间';

CREATE TABLE portal.production_plan_revision (
    id uuid PRIMARY KEY, batch_id uuid NOT NULL REFERENCES portal.production_batch,
    start_on date, finish_on date, stock_on date, author uuid NOT NULL REFERENCES iam.user_account,
    recorded_at timestamptz NOT NULL DEFAULT now()
);
COMMENT ON TABLE portal.production_plan_revision IS '计划日期原始版本及每次修改，不推算未填的计划';
CREATE TABLE portal.production_time_limit (
    route_code text NOT NULL, node_key text NOT NULL, work_minutes integer CHECK(work_minutes>0),
    wait_minutes integer CHECK(wait_minutes>0), author uuid NOT NULL REFERENCES iam.user_account,
    changed_at timestamptz NOT NULL DEFAULT now(), PRIMARY KEY(route_code,node_key),
    FOREIGN KEY(route_code,node_key) REFERENCES portal.production_node(route_code,key)
);
COMMENT ON TABLE portal.production_time_limit IS '同一工艺版本按节点分别配置总历时与结束后等待时限';

CREATE TABLE portal.production_follow (
    id uuid PRIMARY KEY, leader_id uuid NOT NULL REFERENCES iam.user_account, advice text NOT NULL,
    deadline timestamptz, state text NOT NULL DEFAULT 'OPEN' CHECK(state IN ('OPEN','REVIEW','DONE')),
    created_at timestamptz NOT NULL DEFAULT now()
);
COMMENT ON TABLE portal.production_follow IS '仅显式转交创建，反馈由发起人最终确认';
CREATE TABLE portal.production_follow_alert (
    alert_id uuid PRIMARY KEY REFERENCES portal.production_alert, follow_id uuid NOT NULL REFERENCES portal.production_follow
);
CREATE TABLE portal.production_follow_member (
    follow_id uuid NOT NULL REFERENCES portal.production_follow, user_id uuid NOT NULL REFERENCES iam.user_account,
    duty text NOT NULL CHECK(duty IN ('OWNER','HELP','CC')), submitted boolean NOT NULL DEFAULT false,
    draft text, PRIMARY KEY(follow_id,user_id)
);
CREATE TABLE portal.production_follow_event (
    id uuid PRIMARY KEY, follow_id uuid NOT NULL REFERENCES portal.production_follow, actor_id uuid NOT NULL REFERENCES iam.user_account,
    action text NOT NULL, content text NOT NULL, created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE TABLE portal.production_follow_notice (
    id uuid PRIMARY KEY, follow_id uuid NOT NULL REFERENCES portal.production_follow, user_id uuid NOT NULL REFERENCES iam.user_account,
    content text NOT NULL, created_at timestamptz NOT NULL DEFAULT clock_timestamp(), read_at timestamptz
);
CREATE INDEX production_follow_inbox ON portal.production_follow_notice(user_id,created_at);

CREATE TABLE portal.production_follow_file (
    event_id uuid NOT NULL REFERENCES portal.production_follow_event,
    object_id uuid PRIMARY KEY REFERENCES storage.object
);
COMMENT ON TABLE portal.production_follow_file IS '进展与反馈的附件按跟进事项核验访问权限';
ALTER TABLE portal.production_follow ADD COLUMN reminded_at timestamptz;
COMMENT ON COLUMN portal.production_follow.reminded_at IS '同一反馈期限仅发送一次超时消息，调整期限或要求补充时重置';

CREATE TABLE portal.production_site_owner (
    workshop text PRIMARY KEY CHECK(workshop IN ('B33','B15')),
    person_id uuid REFERENCES iam.user_account, changed_by uuid NOT NULL REFERENCES iam.user_account,
    changed_at timestamptz NOT NULL DEFAULT now()
);
COMMENT ON TABLE portal.production_site_owner IS '车间固定负责人，仅作为手动转交候选';
