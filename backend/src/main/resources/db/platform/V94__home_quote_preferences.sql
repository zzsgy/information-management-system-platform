-- 仅在账号第一次保存时建行，升级前已有账号无需回填。
CREATE TABLE portal.home_quote_preferences (
    user_id uuid PRIMARY KEY REFERENCES iam.user_account(id) ON DELETE CASCADE,
    mode varchar(8) NOT NULL CHECK (mode IN ('online', 'fixed', 'personal', 'mixed')),
    personal_quotes varchar(120)[] NOT NULL CHECK (cardinality(personal_quotes) <= 50),
    fixed_quote varchar(120) NOT NULL,
    CHECK (mode = 'online' OR cardinality(personal_quotes) > 0),
    CHECK (array_position(personal_quotes, NULL) IS NULL AND array_position(personal_quotes, '') IS NULL),
    CHECK ((cardinality(personal_quotes) = 0 AND fixed_quote = '') OR fixed_quote = ANY(personal_quotes))
);
COMMENT ON TABLE portal.home_quote_preferences IS '员工个人首页语句偏好，同一账号跨浏览器使用';
COMMENT ON COLUMN portal.home_quote_preferences.user_id IS '当前会话所属的账号，每人仅一行';
COMMENT ON COLUMN portal.home_quote_preferences.mode IS '首页语句来源：在线、个人固定、个人随机或混合随机';
COMMENT ON COLUMN portal.home_quote_preferences.personal_quotes IS '按添加顺序保存的个人句子清单，最多五十句';
COMMENT ON COLUMN portal.home_quote_preferences.fixed_quote IS '个人清单中选定的固定句子，空清单使用空字符串';
