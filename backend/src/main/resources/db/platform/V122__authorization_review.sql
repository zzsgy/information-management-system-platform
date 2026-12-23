-- ims:rolling-compatible
-- 每个模块按审计事件保存实际变化。旧记录无法还原的差异留空，避免拿当前配置倒推历史。
CREATE TABLE iam.authorization_change (
    event_id uuid PRIMARY KEY,
    target_name text NOT NULL,
    changes jsonb NOT NULL CHECK (jsonb_typeof(changes)='array'),
    reason text
);
COMMENT ON TABLE iam.authorization_change IS '人员和模板授权变更明细，与审计事件在同一事务写入';
COMMENT ON COLUMN iam.authorization_change.event_id IS '关联现有业务审计事件的 id';
COMMENT ON COLUMN iam.authorization_change.target_name IS '办理时目标员工姓名工号或角色名称';
COMMENT ON COLUMN iam.authorization_change.changes IS '仅保存角色或动作名称、编码和调整前后结果';
COMMENT ON COLUMN iam.authorization_change.reason IS '管理员填写的变更原因';

-- 负责分工不授予权限。转岗、离职或撤权后，名单只展示仍有办理权的在任人员。
CREATE TABLE iam.duty_contact (
    permission_id uuid PRIMARY KEY REFERENCES iam.permission(id),
    principal uuid REFERENCES iam.user_account(id),
    alternate uuid REFERENCES iam.user_account(id),
    changed_by uuid NOT NULL REFERENCES iam.user_account(id),
    changed_at timestamptz NOT NULL DEFAULT now(),
    CHECK (alternate IS NULL OR (principal IS NOT NULL AND alternate <> principal))
);
COMMENT ON TABLE iam.duty_contact IS '业务交接主办及备份分工，不参与实际权限判定';
COMMENT ON COLUMN iam.duty_contact.permission_id IS '平台业务动作';
COMMENT ON COLUMN iam.duty_contact.principal IS '主办人';
COMMENT ON COLUMN iam.duty_contact.alternate IS '备份人员';
COMMENT ON COLUMN iam.duty_contact.changed_by IS '最近调整分工的管理员';
COMMENT ON COLUMN iam.duty_contact.changed_at IS '分工修改时间';

CREATE VIEW iam.duty_holder AS
WITH candidates AS (
    SELECT DISTINCT ur.user_id,iam.expand_management_action(p.code) AS code
    FROM iam.user_role ur JOIN iam.role_permission rp ON rp.role_id=ur.role_id
    JOIN iam.permission p ON p.id=rp.permission_id
    WHERE ur.module='PLATFORM' AND ur.role_code<>'IT_ADMIN' AND ur.state='ACTIVE' AND rp.effect='ALLOW'
      AND NOT iam.system_administrator(ur.user_id)
)
SELECT user_id,code FROM candidates c
WHERE iam.action_enabled(c.user_id,c.code)
  AND (c.code NOT IN ('PLATFORM.PRODUCTION_SUBMIT','PLATFORM.PRODUCTION_REGISTER','PLATFORM.PRODUCTION_BATCH',
       'PLATFORM.PRODUCTION_EQUIPMENT') OR iam.action_enabled(c.user_id,'PLATFORM.PRODUCTION_VIEW'))
  AND (c.code<>'PLATFORM.APPROVAL_DELETE' OR iam.action_enabled(c.user_id,'PLATFORM.APPROVAL_MANAGE_OWN')
       OR iam.action_enabled(c.user_id,'PLATFORM.APPROVAL_MANAGE_ALL'));
COMMENT ON VIEW iam.duty_holder IS '交接人数、明细和分工选人共用非 IT 有效职责名单';
