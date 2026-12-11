-- 三种审批职责独立任职，复用人员角色变更的授权、审计和撤权机制。
INSERT INTO iam.permission(id,module,code,name,resource_type,action,sensitive_flag,assignable_scope_type)
SELECT gen_random_uuid(),'PLATFORM','PLATFORM.'||action,name,'APPROVAL_TEMPLATE',action,true,'MODULE'
FROM (VALUES ('APPROVAL_MANAGE_OWN','新增并管理本人流程'),
             ('APPROVAL_MANAGE_ALL','新增并管理全部流程'),
             ('APPROVAL_DELETE','删除管理范围内的流程')) p(action,name);

ALTER FUNCTION iam.it_management_action(text) RENAME TO it_management_action_before_approvals;
CREATE FUNCTION iam.it_management_action(action_code text) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
 SELECT iam.it_management_action_before_approvals(action_code) OR action_code IN
 ('PLATFORM.APPROVAL_MANAGE_OWN','PLATFORM.APPROVAL_MANAGE_ALL','PLATFORM.APPROVAL_DELETE');
$$;
CREATE FUNCTION iam.install_approval_roles(grantor uuid) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
 INSERT INTO iam.role(id,module,code,name)
 SELECT gen_random_uuid(),'PLATFORM',code,name FROM (VALUES
 ('APPROVAL_OWN_MANAGER','审批流程 · 管理本人'),('APPROVAL_ALL_MANAGER','审批流程 · 管理全部'),
 ('APPROVAL_DELETER','审批流程 · 删除')) roles(code,name);
 INSERT INTO iam.role_permission(role_id,permission_id,scope_policy,effect,changed_by)
 SELECT r.id,p.id,'COMPANY','ALLOW',grantor FROM (VALUES
 ('APPROVAL_OWN_MANAGER','APPROVAL_MANAGE_OWN'),('APPROVAL_ALL_MANAGER','APPROVAL_MANAGE_ALL'),
 ('APPROVAL_DELETER','APPROVAL_DELETE')) duties(code,action)
 JOIN iam.role r ON r.module='PLATFORM' AND r.code=duties.code
 JOIN iam.permission p ON p.module='PLATFORM' AND p.action=duties.action;
END; $$;
SELECT iam.install_approval_roles(id) FROM iam.user_account ORDER BY created_at,id LIMIT 1;

-- 删除仅停止新申请；历史申请显示发起时的名称和办理顺序。
ALTER TABLE portal.approval_template ADD COLUMN deleted_at timestamptz,
 ADD COLUMN row_version integer NOT NULL DEFAULT 1,
 DROP CONSTRAINT approval_template_name_key;
CREATE UNIQUE INDEX approval_template_active_name ON portal.approval_template(name) WHERE deleted_at IS NULL;
ALTER TABLE portal.approval_request ADD COLUMN template_name varchar(80);
UPDATE portal.approval_request r SET template_name=t.name FROM portal.approval_template t WHERE r.template_id=t.id;
ALTER TABLE portal.approval_request ALTER COLUMN template_name SET NOT NULL;
