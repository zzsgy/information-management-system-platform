-- ims:rolling-compatible
-- 名单是现有权限的上限。部门调整后旧部门名单立即失效，父子名单取交集。
CREATE TABLE drive.folder_scope (
 folder_id uuid PRIMARY KEY REFERENCES drive.folder(id),
 mode text NOT NULL CHECK (mode IN ('NAMED','CONFIDENTIAL')),
 members uuid[] NOT NULL CHECK (cardinality(members)>0),
 changed_by uuid NOT NULL REFERENCES iam.user_account(id),
 changed_at timestamptz NOT NULL DEFAULT now()
);
COMMENT ON TABLE drive.folder_scope IS '受限目录，仅保存直接配置的名单，普通目录不建记录';
COMMENT ON COLUMN drive.folder_scope.folder_id IS '名单生效的目录及全部后代';
COMMENT ON COLUMN drive.folder_scope.mode IS '指定人员或机密，机密默认关闭原件出口';
COMMENT ON COLUMN drive.folder_scope.members IS '必须仍在本部门任职的账号';
COMMENT ON COLUMN drive.folder_scope.changed_by IS '最后修改名单的公盘管理员';
COMMENT ON COLUMN drive.folder_scope.changed_at IS '最后保存时间';

CREATE FUNCTION drive.scope_allows(person uuid,target uuid,act text) RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT NOT EXISTS(SELECT FROM drive.folder_scope)
 OR NOT EXISTS (
  SELECT FROM drive.active_path(target) f JOIN drive.folder_scope s ON s.folder_id=f.id
  WHERE NOT EXISTS (SELECT FROM iam.user_account u WHERE u.id=person AND u.department_id=f.department_id
    AND u.id=ANY(s.members) AND u.status='ACTIVE')
    OR (s.mode='CONFIDENTIAL' AND act IN ('DOWNLOAD','EDIT','COLLABORATE'))
 )
$$;
COMMENT ON FUNCTION drive.scope_allows IS '先检查整条路径的名单限制，仍须通过原公盘动作授权';
ALTER FUNCTION drive.can_folder(uuid,uuid,text) RENAME TO base_folder;
ALTER FUNCTION drive.can_document(uuid,uuid,text) RENAME TO base_document;
CREATE FUNCTION drive.can_folder(person uuid,target uuid,act text) RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT drive.scope_allows(person,target,act) AND drive.base_folder(person,target,act)
$$;
CREATE FUNCTION drive.can_document(person uuid,target uuid,act text) RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT EXISTS(SELECT FROM drive.document d WHERE d.id=target AND drive.scope_allows(person,d.folder_id,act))
 AND drive.base_document(person,target,act)
$$;
COMMENT ON FUNCTION drive.can_folder IS '所有业务人员和管理员先通过范围限制后核验目录授权';
COMMENT ON FUNCTION drive.can_document IS '单文件授权不能绕过机密目录，覆盖预览、下载与修改';

-- 一条申请固定公盘版本，档案员接收后关联独立电子附件版本。
CREATE TABLE drive.filing (
 id uuid PRIMARY KEY, version_id uuid NOT NULL REFERENCES drive.document_version(id),
 requester_id uuid NOT NULL REFERENCES iam.user_account(id), submitted_at timestamptz NOT NULL DEFAULT now(),
 destination text NOT NULL, state text NOT NULL DEFAULT 'WAITING' CHECK(state IN ('WAITING','RETURNED','RECEIVED')),
 reason text, handled_by uuid REFERENCES iam.user_account(id), handled_at timestamptz,
 electronic_id uuid UNIQUE REFERENCES archive.electronic_version(id)
);
CREATE UNIQUE INDEX drive_one_filing ON drive.filing(version_id) WHERE state<>'RETURNED';
CREATE INDEX drive_filing_waiting ON drive.filing(submitted_at) WHERE state='WAITING';
COMMENT ON TABLE drive.filing IS '公盘向本部门档案员递交的版本，审批状态依据档案记录即时计算';
COMMENT ON COLUMN drive.filing.id IS '移交申请编号';
COMMENT ON COLUMN drive.filing.version_id IS '原始公盘不可变版本';
COMMENT ON COLUMN drive.filing.requester_id IS '发起移交的员工';
COMMENT ON COLUMN drive.filing.submitted_at IS '申请时间';
COMMENT ON COLUMN drive.filing.destination IS '员工建议的档案类别或档案盒';
COMMENT ON COLUMN drive.filing.state IS '待接收、退回或已挂接';
COMMENT ON COLUMN drive.filing.reason IS '退回理由';
COMMENT ON COLUMN drive.filing.handled_by IS '实际接收或退回人';
COMMENT ON COLUMN drive.filing.handled_at IS '办理时间';
COMMENT ON COLUMN drive.filing.electronic_id IS '独立归档附件版本';

CREATE TABLE drive.personal_folder(
 user_id uuid NOT NULL REFERENCES iam.user_account(id), folder_id uuid NOT NULL REFERENCES drive.folder(id),
 favorite boolean NOT NULL DEFAULT false, subscribed boolean NOT NULL DEFAULT false,
 PRIMARY KEY(user_id,folder_id)
);
COMMENT ON TABLE drive.personal_folder IS '个人收藏和更新订阅，不授予目录权限';
COMMENT ON COLUMN drive.personal_folder.user_id IS '订阅或收藏人';
COMMENT ON COLUMN drive.personal_folder.folder_id IS '目标目录';
COMMENT ON COLUMN drive.personal_folder.favorite IS '是否收藏';
COMMENT ON COLUMN drive.personal_folder.subscribed IS '是否显示文件更新';

CREATE TABLE drive.contract_reminder (
 document_id uuid PRIMARY KEY REFERENCES drive.document(id),
 due_on date NOT NULL, changed_by uuid NOT NULL REFERENCES iam.user_account(id)
);
COMMENT ON TABLE drive.contract_reminder IS '合同到期日期，按当前查看权限筛选';
COMMENT ON COLUMN drive.contract_reminder.document_id IS '公盘文档';
COMMENT ON COLUMN drive.contract_reminder.due_on IS '合同到期日';
COMMENT ON COLUMN drive.contract_reminder.changed_by IS '登记人员';

-- 只向本部门移交本人有权导出的普通文件，机密名单不能随附件转化为普通档案权限。
CREATE FUNCTION drive.can_file(person uuid,doc drive.document) RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT doc.status='ACTIVE' AND doc.uploaded_by=person AND drive.can_document(person,doc.id,'DOWNLOAD')
 AND EXISTS(SELECT FROM iam.user_account u WHERE u.id=person AND u.department_id=doc.publishing_department_id)
 AND NOT EXISTS(SELECT FROM drive.active_path(doc.folder_id) f JOIN drive.folder_scope s ON s.folder_id=f.id)
 AND EXISTS(SELECT FROM drive.document_version v JOIN storage.object o ON o.id=v.object_id
   WHERE v.id=doc.current_version_id AND o.state='READY' AND o.byte_size<=1073741824
   AND lower(o.original_name) ~ '[.](pdf|docx?|xlsx?|pptx?)$')
 AND NOT EXISTS(SELECT FROM drive.filing t WHERE t.version_id=doc.current_version_id AND t.state<>'RETURNED')
$$;
COMMENT ON FUNCTION drive.can_file IS '只允许上传人将本部门未移交的普通文档当前版本送交档案员';
