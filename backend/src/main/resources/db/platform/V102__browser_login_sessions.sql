-- 新签发的会话随浏览器 Cookie 使用，原有会话仍按签发时的两项期限判断。
ALTER TABLE iam.session ALTER COLUMN expires_at DROP NOT NULL;
COMMENT ON COLUMN iam.session.expires_at IS '旧会话的绝对截止时刻；NULL 表示浏览器会话无固定时限';

CREATE VIEW iam.valid_login_session AS
SELECT id, user_id, token_hash, session_version, auth_version
FROM iam.session
WHERE revoked_at IS NULL
  AND (expires_at IS NULL OR
       (expires_at > CURRENT_TIMESTAMP AND last_activity_at > CURRENT_TIMESTAMP - interval '30 minutes'));
COMMENT ON VIEW iam.valid_login_session IS '过滤已撤销与已过期的登录会话；调用方另核对账号状态及授权代次';
