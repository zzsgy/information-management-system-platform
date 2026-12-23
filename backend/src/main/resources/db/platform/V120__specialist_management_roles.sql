-- 原有任职和个人拒绝保留原编号、任期和依据，只有新增单项职责需要单独分配。
INSERT INTO iam.permission(id,module,code,name,resource_type,action,sensitive_flag,assignable_scope_type)
SELECT gen_random_uuid(),'PLATFORM','PLATFORM.'||action,name,resource,action,true,'MODULE'
FROM (VALUES
 ('COMMUNITY_REVIEW','社区内容审核','COMMUNITY_CONTENT'),
 ('COMMUNITY_SUGGESTIONS','社区建议办理','COMMUNITY_CONTENT'),
 ('COMMUNITY_CONFIG','社区敏感词与分类配置','COMMUNITY_CONTENT'),
 ('PRODUCTION_BATCH','生产批次与报警管理','PRODUCTION'),
 ('PRODUCTION_EQUIPMENT','生产设备维护','PRODUCTION'),
 ('APPROVAL_REASSIGN','在途审批改派','APPROVAL_REQUEST')
) item(action,name,resource);
UPDATE iam.permission SET name='社区综合管理（审核、建议和配置）' WHERE code='PLATFORM.COMMUNITY_MANAGE';
UPDATE iam.permission SET name='生产综合管理（批次、报警和设备）' WHERE code='PLATFORM.PRODUCTION_MANAGE';

-- 授予与拒绝共用展开规则。旧综合职责仍然可撤回，指定单项拒绝不会被综合允许覆盖。
CREATE FUNCTION iam.expand_management_action(action_code text) RETURNS SETOF text
LANGUAGE sql IMMUTABLE ROWS 1 AS $$
 SELECT unnest(CASE action_code
    WHEN 'PLATFORM.COMMUNITY_MANAGE' THEN ARRAY[action_code,'PLATFORM.COMMUNITY_REVIEW','PLATFORM.COMMUNITY_SUGGESTIONS','PLATFORM.COMMUNITY_CONFIG']
    WHEN 'PLATFORM.PRODUCTION_MANAGE' THEN ARRAY[action_code,'PLATFORM.PRODUCTION_BATCH','PLATFORM.PRODUCTION_EQUIPMENT']
    ELSE ARRAY[action_code] END);
$$;

CREATE OR REPLACE FUNCTION iam.role_action_configured(person uuid, action_code text) RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT COALESCE(bool_or(rp.effect='ALLOW'), false) AND NOT COALESCE(bool_or(rp.effect='DENY'), false)
    AND NOT EXISTS (
        SELECT 1 FROM iam.permission_assignment pa JOIN iam.permission p ON p.id=pa.permission_id
        WHERE pa.user_id=person AND action_code IN (SELECT iam.expand_management_action(p.code))
          AND pa.state='ACTIVE' AND pa.effect='DENY'
          AND pa.valid_from<=CURRENT_TIMESTAMP AND (pa.valid_until IS NULL OR pa.valid_until>CURRENT_TIMESTAMP)
    )
 FROM iam.user_role a JOIN iam.role r ON r.id=a.role_id
 JOIN iam.role_permission rp ON rp.role_id=r.id
 JOIN iam.permission p ON p.id=rp.permission_id AND p.module=r.module
 JOIN iam.user_account u ON u.id=a.user_id
 WHERE a.user_id=person AND u.status='ACTIVE' AND a.state='ACTIVE' AND r.status='ACTIVE'
   AND (r.module,r.code)<>('PLATFORM','IT_ADMIN') AND rp.scope_policy='COMPANY'
   AND action_code IN (SELECT iam.expand_management_action(p.code))
   AND a.valid_from<=CURRENT_TIMESTAMP AND (a.valid_until IS NULL OR a.valid_until>CURRENT_TIMESTAMP);
$$;

ALTER FUNCTION iam.it_management_action(text) RENAME TO it_management_action_before_specialists;
CREATE FUNCTION iam.it_management_action(action_code text) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
 SELECT iam.it_management_action_before_specialists(action_code) OR action_code IN (
   'PLATFORM.COMMUNITY_REVIEW','PLATFORM.COMMUNITY_SUGGESTIONS','PLATFORM.COMMUNITY_CONFIG',
   'PLATFORM.PRODUCTION_BATCH','PLATFORM.PRODUCTION_EQUIPMENT','PLATFORM.APPROVAL_REASSIGN');
$$;

-- 升级已有库与首次安装共用角色目录。设备和批次人员需要查看生产数据，不附带岗位提交资格。
CREATE FUNCTION iam.install_specialist_roles(grantor uuid) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
 UPDATE iam.role SET name='社区综合管理（审核、建议和配置）' WHERE module='PLATFORM' AND code='COMMUNITY_MANAGER';
 UPDATE iam.role SET name='生产综合管理（批次、报警和设备）' WHERE module='PLATFORM' AND code='PRODUCTION_MANAGER';
 INSERT INTO iam.role(id,module,code,name)
 SELECT gen_random_uuid(),'PLATFORM',action,name FROM iam.permission
 WHERE module='PLATFORM' AND action IN ('COMMUNITY_REVIEW','COMMUNITY_SUGGESTIONS','COMMUNITY_CONFIG',
     'PRODUCTION_BATCH','PRODUCTION_EQUIPMENT','APPROVAL_REASSIGN');
 INSERT INTO iam.role_permission(role_id,permission_id,scope_policy,effect,changed_by)
 SELECT r.id,p.id,'COMPANY','ALLOW',grantor FROM iam.role r JOIN iam.permission p ON p.module=r.module
 WHERE r.module='PLATFORM' AND r.code IN ('COMMUNITY_REVIEW','COMMUNITY_SUGGESTIONS','COMMUNITY_CONFIG',
     'PRODUCTION_BATCH','PRODUCTION_EQUIPMENT','APPROVAL_REASSIGN')
 AND (p.action=r.code OR (p.action='PRODUCTION_VIEW' AND r.code IN ('PRODUCTION_BATCH','PRODUCTION_EQUIPMENT')));
END; $$;
SELECT iam.install_specialist_roles(id) FROM iam.user_account ORDER BY created_at,id LIMIT 1;
