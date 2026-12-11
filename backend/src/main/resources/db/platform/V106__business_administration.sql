-- 文库审核和员工转岗分别授权。升级时将原审核职责的允许与拒绝同时迁移到文库。
INSERT INTO iam.permission(id,module,code,name,resource_type,action,sensitive_flag,assignable_scope_type)
SELECT gen_random_uuid(),'PLATFORM','PLATFORM.'||action,name,resource,action,true,'MODULE'
FROM (VALUES ('LIBRARY_MANAGE','技术文库管理','COMMUNITY_CONTENT'),
             ('PERSONNEL_TRANSFER','员工转岗办理','USER')) p(action,name,resource);

INSERT INTO iam.role_permission(role_id,permission_id,effect,scope_policy,changed_by)
SELECT rp.role_id,lib.id,rp.effect,rp.scope_policy,rp.changed_by FROM iam.role_permission rp
JOIN iam.permission old ON old.id=rp.permission_id AND old.code='PLATFORM.COMMUNITY_MANAGE'
JOIN iam.permission lib ON lib.code='PLATFORM.LIBRARY_MANAGE';

INSERT INTO iam.permission_assignment(id,user_id,permission_id,effect,scope_type,scope_id,valid_from,valid_until,state,granted_by,approval_ref)
SELECT gen_random_uuid(),pa.user_id,lib.id,'DENY',pa.scope_type,pa.scope_id,pa.valid_from,pa.valid_until,pa.state,pa.granted_by,pa.approval_ref
FROM iam.permission_assignment pa JOIN iam.permission old ON old.id=pa.permission_id AND old.code='PLATFORM.COMMUNITY_MANAGE'
JOIN iam.permission lib ON lib.code='PLATFORM.LIBRARY_MANAGE' WHERE pa.effect='DENY' AND pa.state='ACTIVE';

ALTER FUNCTION iam.it_management_action(text) RENAME TO it_management_action_before_business_admin;
CREATE FUNCTION iam.it_management_action(action_code text) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
 SELECT iam.it_management_action_before_business_admin(action_code) OR action_code IN ('PLATFORM.LIBRARY_MANAGE','PLATFORM.PERSONNEL_TRANSFER');
$$;

-- 人员职责复用平台角色任职和失效机制。业务管理员身份本身不附带全局权限。
CREATE FUNCTION iam.install_business_roles(grantor uuid) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
 INSERT INTO iam.role(id,module,code,name) SELECT gen_random_uuid(),'PLATFORM',code,name FROM (VALUES
 ('BUSINESS_ADMIN','业务管理员'),('COMMUNITY_MANAGER','社区管理'),
 ('LIBRARY_MANAGER','技术文库管理'),('TRANSFER_MANAGER','员工转岗办理')) r(code,name);
 INSERT INTO iam.role_permission(role_id,permission_id,scope_policy,effect,changed_by)
 SELECT r.id,p.id,'COMPANY','ALLOW',grantor FROM (VALUES
 ('COMMUNITY_MANAGER','COMMUNITY_MANAGE'),('LIBRARY_MANAGER','LIBRARY_MANAGE'),('TRANSFER_MANAGER','PERSONNEL_TRANSFER')) d(role_code,action)
 JOIN iam.role r ON r.module='PLATFORM' AND r.code=d.role_code
 JOIN iam.permission p ON p.module='PLATFORM' AND p.action=d.action;
END; $$;
SELECT iam.install_business_roles(id) FROM iam.user_account ORDER BY created_at,id LIMIT 1;

-- 生产管理员已有独立职责，沿用原任职的有效期、授予人与依据。
INSERT INTO iam.user_role(id,user_id,role_id,module,role_code,valid_from,valid_until,state,assigned_by,approval_ref)
SELECT gen_random_uuid(),ur.user_id,r.id,r.module,r.code,ur.valid_from,ur.valid_until,ur.state,ur.assigned_by,ur.approval_ref
FROM iam.user_role ur JOIN iam.role r ON r.module='PLATFORM' AND r.code='BUSINESS_ADMIN'
WHERE ur.module='PLATFORM' AND ur.role_code='PRODUCTION_MANAGER' AND ur.state='ACTIVE';
