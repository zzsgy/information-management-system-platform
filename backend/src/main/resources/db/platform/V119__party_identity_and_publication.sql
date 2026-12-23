-- 旧支部名册只登记正式党员。发展名册的原始培养记录始终保留，归档后不再进入发展列表。
ALTER TABLE portal.party_member ADD COLUMN stage text NOT NULL DEFAULT 'MEMBER'
    CHECK (stage IN ('PROBATION','MEMBER'));

-- 每人只对应一条支部记录。两份名册都有资料时，已有支部身份和维护过的字段（含主动清空）优先。
INSERT INTO portal.party_member AS member(id,user_id,fields,stage)
SELECT gen_random_uuid(),p.user_id,p.fields,r.stage
FROM portal.party_profile p
JOIN portal.party_record r ON r.profile_id=p.id AND r.version=p.version
WHERE r.stage IN ('PROBATION','MEMBER')
ON CONFLICT (user_id) DO UPDATE SET
    fields=EXCLUDED.fields || member.fields, details_version=member.details_version+1, updated_at=now();

-- 保留可检索的原正文。样式只保存校验过的区间和属性，旧稿按无格式正文原样阅读。
ALTER TABLE portal.party_brief ADD COLUMN formats jsonb NOT NULL DEFAULT '[]'
    CHECK (jsonb_typeof(formats)='array');
