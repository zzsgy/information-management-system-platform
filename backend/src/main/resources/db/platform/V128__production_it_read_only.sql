-- 平台 IT 只查看生产数据。保留既有任职，兼任业务岗位也不能以 IT 账号写生产记录。
ALTER FUNCTION iam.it_management_action(text) RENAME TO it_management_action_before_production_read_only;
CREATE FUNCTION iam.it_management_action(action_code text) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
 SELECT CASE WHEN starts_with(action_code,'PLATFORM.PRODUCTION_')
   THEN action_code IN ('PLATFORM.PRODUCTION_VIEW','PLATFORM.PRODUCTION_LEADER_VIEW')
   ELSE iam.it_management_action_before_production_read_only(action_code) END;
$$;

CREATE OR REPLACE FUNCTION iam.action_enabled(person uuid, action_code text) RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT (iam.it_management_action(action_code) AND iam.system_administrator(person))
     OR (action_code IN ('ARCHIVE.ACCESS','ARCHIVE.PHYSICAL_BORROW') AND iam.it_shared_borrower(person))
     OR (NOT (starts_with(action_code,'PLATFORM.PRODUCTION_') AND iam.system_administrator(person))
         AND EXISTS (SELECT 1 FROM iam.user_account u
                     WHERE u.id=person AND u.status='ACTIVE' AND NOT u.password_setup_required)
         AND iam.role_action_configured(person, action_code));
$$;

-- 只计算查看范围，不给 IT 写入领导岗位或车间授权记录。兼任时同一车间只返回一次。
CREATE FUNCTION portal.production_leader_workshops(person uuid) RETURNS TABLE(workshop text) LANGUAGE sql STABLE AS $$
 SELECT unnest(ARRAY['B33','B15']) WHERE iam.system_administrator(person)
 UNION
 SELECT s.workshop FROM portal.production_recorder_scope s
 WHERE s.user_id=person AND s.purpose='LEADER' AND s.enabled;
$$;
