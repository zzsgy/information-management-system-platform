-- ims:rolling-compatible
CREATE TABLE drive.document_deletion (
 document_id uuid NOT NULL REFERENCES drive.document(id),
 deleted_at timestamptz NOT NULL,
 deleted_by uuid NOT NULL REFERENCES iam.user_account(id),
 reason varchar(1000) NOT NULL,
 PRIMARY KEY(document_id,deleted_at)
);
COMMENT ON TABLE drive.document_deletion IS '每次文件移入回收站的记录，恢复后仍保留';
COMMENT ON COLUMN drive.document_deletion.document_id IS '原公盘文件';
COMMENT ON COLUMN drive.document_deletion.deleted_at IS '与文件回收标记和操作记录相同的事务时间';
COMMENT ON COLUMN drive.document_deletion.deleted_by IS '执行删除的员工';
COMMENT ON COLUMN drive.document_deletion.reason IS '删除时选择或填写的原因';

-- 归档申请绑定具体版本。即使公盘已经换版，也要保护仍在接收或审批的旧版本。
CREATE FUNCTION drive.filing_pending(target uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT EXISTS (
  SELECT FROM drive.document_version v JOIN drive.filing t ON t.version_id=v.id
  LEFT JOIN archive.electronic_version e ON e.id=t.electronic_id
  LEFT JOIN archive.record r ON r.id=e.record_id AND r.electronic_version_id=e.id
  WHERE v.document_id=target AND (t.state='WAITING' OR
   (t.state='RECEIVED' AND r.id IS NOT NULL AND
    (r.state<>'PUBLISHED' OR r.current_pdf_version_id IS DISTINCT FROM e.pdf_version_id)))
 )
$$;
COMMENT ON FUNCTION drive.filing_pending IS '任一版本待接收或已接收且当前附件尚未正式发布时禁止删除';

CREATE OR REPLACE FUNCTION drive.can_document(person uuid,target uuid,act text) RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT EXISTS (
  SELECT FROM drive.document d
  WHERE d.id=target AND drive.scope_allows(person,d.folder_id,act)
  AND (act<>'DELETE' OR NOT drive.filing_pending(target))
  AND (drive.base_document(person,target,act) OR (
   act IN ('DELETE','RESTORE') AND d.uploaded_by=person
   AND (act<>'RESTORE' OR d.deleted_by IS NULL OR d.deleted_by=person)
   AND drive.base_document(person,target,'VIEW')
   AND NOT EXISTS (
    SELECT FROM drive.resource_grant g
    WHERE g.subject_id=person AND g.action=act AND g.effect='DENY' AND g.state='ACTIVE'
    AND ((g.resource_type='DOCUMENT' AND g.resource_id=target) OR
         (g.resource_type='FOLDER' AND g.resource_id IN (SELECT id FROM drive.active_path(d.folder_id))))
   )
  ))
 )
$$;
COMMENT ON FUNCTION drive.can_document IS '保留原授权，上传人仍可查看时默认可删除和恢复本人误删文件，受名单、动作禁止和归档状态约束';
