-- 移除仅结束当前名册记录。保留原账号、详细资料、培养记录和操作人，重新建档时使用新的记录标识。
ALTER TABLE portal.party_member
    DROP CONSTRAINT party_member_user_id_key,
    ADD COLUMN removed_at timestamptz, -- 确认移除的时间，空值表示在册
    ADD COLUMN removed_by uuid REFERENCES iam.user_account(id), -- 执行移除的管理员
    ADD CHECK ((removed_at IS NULL) = (removed_by IS NULL));
CREATE UNIQUE INDEX party_member_current_user ON portal.party_member(user_id) WHERE removed_at IS NULL;

ALTER TABLE portal.party_profile
    DROP CONSTRAINT party_profile_user_id_key,
    ADD COLUMN removed_at timestamptz, -- 主动移除时间，与正常转入分开留存
    ADD COLUMN removed_by uuid REFERENCES iam.user_account(id), -- 发展名册管理者
    ADD COLUMN member_id uuid UNIQUE REFERENCES portal.party_member(id), -- 本轮培养实际转入的支部名册记录
    ADD CHECK ((removed_at IS NULL) = (removed_by IS NULL)),
    ADD CHECK (removed_at IS NULL OR member_id IS NULL);

-- 固定历史转入关系，避免移除支部党员后旧档案重现，或重建后串入其他轮次的培养记录。
UPDATE portal.party_profile p SET member_id=m.id FROM portal.party_member m WHERE m.user_id=p.user_id;
CREATE UNIQUE INDEX party_profile_current_user ON portal.party_profile(user_id)
    WHERE removed_at IS NULL AND member_id IS NULL;
