# 信息管理系统平台数据字典

PostgreSQL 16 · Flyway V1 至 V111 · 111 项版本迁移 · 8 个模式

从 [平台数据库设计](platform-database.md) 进入业务关系说明。本文由 [目录导出脚本](../../scripts/platform/export_platform_schema.py) 生成，更新源代码后再生成。

统计包含 Flyway 历史表。分区表只统计父表，子分区及其复制的索引和触发器不重复计数。视图列单独统计。索引含主键和唯一约束对应的索引。触发器排除 PostgreSQL 内部实现。

字段说明优先使用数据库注释，缺失处由导出脚本的中文释义补齐。默认值栏的短横线表示未声明默认表达式。约束和索引来自 PostgreSQL 目录，不能代替可执行的迁移文件。

| 模式 | 逻辑表 | 表字段 | 视图 | 视图列 | 约束 | 索引 | 触发器 | 函数 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| [archive](#archive) | 43 | 477 | 0 | 0 | 324 | 126 | 22 | 18 |
| [drive](#drive) | 9 | 109 | 0 | 0 | 69 | 33 | 2 | 8 |
| [iam](#iam) | 20 | 186 | 1 | 5 | 93 | 48 | 6 | 16 |
| [ops](#ops) | 34 | 290 | 0 | 0 | 137 | 84 | 25 | 23 |
| [platform_meta](#platform_meta) | 2 | 13 | 0 | 0 | 3 | 3 | 0 | 0 |
| [portal](#portal) | 60 | 450 | 1 | 8 | 259 | 124 | 1 | 2 |
| [storage](#storage) | 5 | 68 | 0 | 0 | 43 | 15 | 4 | 4 |
| [workflow](#workflow) | 9 | 99 | 0 | 0 | 55 | 24 | 9 | 5 |
| 合计 | 182 | 1692 | 2 | 13 | 983 | 457 | 69 | 76 |

## archive

### archive.access_grant

指定员工具体版本和动作的基础或借阅来源授权

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `user_id` | `uuid` | 否 | — | 获权或任职员工 |
| 3 | `record_id` | `uuid` | 否 | — | 独立业务文件 |
| 4 | `record_revision_id` | `uuid` | 否 | — | 固定文件目录修订 |
| 5 | `pdf_version_id` | `uuid` | 否 | — | 固定批准PDF版本 |
| 6 | `action` | `character varying(16)` | 否 | — | 独立使用动作 |
| 7 | `source_type` | `character varying(16)` | 否 | — | 基础或借阅批准来源 |
| 8 | `source_request_id` | `uuid` | 是 | — | 借阅批准子单 |
| 9 | `source_policy_id` | `uuid` | 是 | — | 基础批准策略 |
| 10 | `approval_reference` | `character varying(256)` | 否 | — | 真实业务批准引用 |
| 11 | `valid_from` | `timestamp with time zone` | 否 | — | 业务生效时刻 |
| 12 | `valid_until` | `timestamp with time zone` | 否 | — | 业务失效时刻 |
| 13 | `state` | `character varying(16)` | 否 | `'ACTIVE'::character varying` | 当前受控业务状态 |
| 14 | `policy_version` | `integer` | 否 | `1` | 授权来源版本 |
| 15 | `revoked_by` | `uuid` | 是 | — | 撤权经办人 |
| 16 | `revoked_at` | `timestamp with time zone` | 是 | — | 实际撤权时刻 |
| 17 | `revocation_reason` | `text` | 是 | — | 撤权业务原因 |
| 18 | `parent_grant_id` | `uuid` | 是 | — | 已批准续借的原来源授权，仅保留关联历史，不回写原截止时间 |
| 19 | `approved_pages` | `integer[]` | 是 | — | 实际批准的PRINT页码，须与不可变业务快照一致 |
| 20 | `approved_copies` | `integer` | 是 | — | PRINT累计受理份数上限，不推定实际出纸 |
| 21 | `consumed_copies` | `integer` | 否 | `0` | 已原子占用的打印份数，重放和未知打印结果不自动归零 |

**约束**

- `access_grant_action_check`　`CHECK (((action)::text = ANY ((ARRAY['VIEW'::character varying, 'DOWNLOAD'::character varying, 'PRINT'::character varying])::text[])))`
- `access_grant_check`　`CHECK ((valid_until > valid_from))`
- `access_grant_check1`　`CHECK (((((source_type)::text = 'BORROW'::text) AND (source_request_id IS NOT NULL) AND (source_policy_id IS NULL)) OR (((source_type)::text = 'BASELINE'::text) AND (source_policy_id IS NOT NULL) AND (source_request_id IS NULL))))`
- `access_grant_check2`　`CHECK (((((action)::text = 'PRINT'::text) AND (cardinality(approved_pages) > 0) AND ((approved_copies >= 1) AND (approved_copies <= 100)) AND ((consumed_copies >= 0) AND (consumed_copies <= approved_copies))) OR (((action)::text <> 'PRINT'::text) AND (approved_pages IS NULL) AND (approved_copies IS NULL) AND (consumed_copies = 0))))`
- `access_grant_parent_grant_id_fkey`　`FOREIGN KEY (parent_grant_id) REFERENCES archive.access_grant(id)`
- `access_grant_pkey`　`PRIMARY KEY (id)`
- `access_grant_record_id_fkey`　`FOREIGN KEY (record_id) REFERENCES archive.record(id)`
- `access_grant_record_id_record_revision_id_pdf_version_id_fkey`　`FOREIGN KEY (record_id, record_revision_id, pdf_version_id) REFERENCES archive.record_revision(record_id, id, pdf_version_id)`
- `access_grant_revoked_by_fkey`　`FOREIGN KEY (revoked_by) REFERENCES iam.user_account(id)`
- `access_grant_source_policy_id_fkey`　`FOREIGN KEY (source_policy_id) REFERENCES archive.access_policy(id)`
- `access_grant_source_request_id_fkey`　`FOREIGN KEY (source_request_id) REFERENCES archive.borrow_request(id)`
- `access_grant_source_type_check`　`CHECK (((source_type)::text = ANY ((ARRAY['BASELINE'::character varying, 'BORROW'::character varying])::text[])))`
- `access_grant_state_check`　`CHECK (((state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'REVOKED'::character varying, 'EXPIRED'::character varying])::text[])))`
- `access_grant_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX access_grant_pkey ON archive.access_grant USING btree (id)`
- `CREATE INDEX ix_archive_grant_read ON archive.access_grant USING btree (user_id, record_id, action, valid_until) WHERE ((state)::text = 'ACTIVE'::text)`
- `CREATE INDEX ix_archive_grant_source ON archive.access_grant USING btree (source_request_id, source_policy_id, state)`
- `CREATE INDEX ix_grant_expiration ON archive.access_grant USING btree (valid_until, id) WHERE ((state)::text = 'ACTIVE'::text)`
- `CREATE INDEX ix_grant_renewal_parent ON archive.access_grant USING btree (parent_grant_id) WHERE (parent_grant_id IS NOT NULL)`
- `CREATE UNIQUE INDEX ux_archive_live_grant ON archive.access_grant USING btree (user_id, record_revision_id, pdf_version_id, action, source_request_id, source_policy_id) NULLS NOT DISTINCT WHERE ((state)::text = 'ACTIVE'::text)`

### archive.access_policy

已经真实流程批准的安全检索和本部门基础阅读策略

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `object_type` | `character varying(16)` | 否 | — | 档案盒或文件类型 |
| 3 | `object_id` | `uuid` | 否 | — | 不可变文件对象或策略对象 |
| 4 | `department_scope` | `uuid[]` | 否 | — | 批准安全检索的受众部门集合 |
| 5 | `title_visibility` | `character varying(32)` | 否 | — | 是否开放批准安全题名 |
| 6 | `safe_search_fields` | `character varying(64)[]` | 否 | — | 允许检索的安全字段 |
| 7 | `policy_version` | `integer` | 否 | — | 授权来源版本 |
| 8 | `approval_reference` | `character varying(256)` | 否 | — | 真实业务批准引用 |
| 9 | `approved_by` | `uuid` | 否 | — | 真实最终业务批准人 |
| 10 | `workflow_instance_id` | `uuid` | 否 | — | 有效批准来源流程 |
| 11 | `valid_from` | `timestamp with time zone` | 否 | — | 业务生效时刻 |
| 12 | `valid_until` | `timestamp with time zone` | 是 | — | 业务失效时刻 |
| 13 | `state` | `character varying(16)` | 否 | `'ACTIVE'::character varying` | 当前受控业务状态 |
| 14 | `allow_owner_department_view` | `boolean` | 否 | `false` | 是否批准本部门一般文件基础阅读 |
| 15 | `record_revision_id` | `uuid` | 是 | — | 固定文件目录修订 |
| 16 | `pdf_version_id` | `uuid` | 是 | — | 固定批准PDF版本 |

**约束**

- `access_policy_approved_by_fkey`　`FOREIGN KEY (approved_by) REFERENCES iam.user_account(id)`
- `access_policy_check`　`CHECK (((valid_until IS NULL) OR (valid_until > valid_from)))`
- `access_policy_check1`　`CHECK (((NOT allow_owner_department_view) OR (((object_type)::text = 'RECORD'::text) AND (record_revision_id IS NOT NULL) AND (pdf_version_id IS NOT NULL))))`
- `access_policy_object_type_check`　`CHECK (((object_type)::text = ANY ((ARRAY['BOX'::character varying, 'RECORD'::character varying])::text[])))`
- `access_policy_object_type_object_id_policy_version_key`　`UNIQUE (object_type, object_id, policy_version)`
- `access_policy_pdf_version_id_fkey`　`FOREIGN KEY (pdf_version_id) REFERENCES archive.pdf_version(id)`
- `access_policy_pkey`　`PRIMARY KEY (id)`
- `access_policy_record_revision_id_fkey`　`FOREIGN KEY (record_revision_id) REFERENCES archive.record_revision(id)`
- `access_policy_state_check`　`CHECK (((state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'REVOKED'::character varying, 'EXPIRED'::character varying])::text[])))`
- `access_policy_title_visibility_check`　`CHECK (((title_visibility)::text = ANY ((ARRAY['OWNER_DEPARTMENT'::character varying, 'SAFE_TITLE'::character varying, 'HIDDEN'::character varying])::text[])))`
- `access_policy_workflow_instance_id_fkey`　`FOREIGN KEY (workflow_instance_id) REFERENCES workflow.instance(id)`

**索引**

- `CREATE UNIQUE INDEX access_policy_object_type_object_id_policy_version_key ON archive.access_policy USING btree (object_type, object_id, policy_version)`
- `CREATE UNIQUE INDEX access_policy_pkey ON archive.access_policy USING btree (id)`
- `CREATE INDEX ix_archive_policy_lookup ON archive.access_policy USING btree (object_type, object_id, state)`
- `CREATE UNIQUE INDEX ux_archive_current_policy ON archive.access_policy USING btree (object_type, object_id) WHERE ((state)::text = 'ACTIVE'::text)`

### archive.borrow_batch

冻结原清单最高等级和日历版本的电子借阅父批次

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `applicant_id` | `uuid` | 否 | — | 真实申请人 |
| 3 | `applicant_department_id` | `uuid` | 否 | — | 送审时申请人所属部门 |
| 4 | `form` | `character varying(16)` | 否 | — | 借阅形式：ELECTRONIC为电子使用，PAPER为实际纸质原件 |
| 5 | `actions` | `character varying(16)[]` | 否 | — | 批准动作集合 |
| 6 | `purpose` | `character varying(2000)` | 否 | — | 借阅业务用途 |
| 7 | `parent_max_classification` | `character varying(16)` | 否 | — | 完整父清单最高保密等级 |
| 8 | `item_count` | `integer` | 否 | — | 原批次不同文件数 |
| 9 | `calendar_version` | `integer` | 否 | — | 固定公司工作日历版本 |
| 10 | `requested_period` | `jsonb` | 否 | — | 送审期限规则快照 |
| 11 | `requested_until` | `timestamp with time zone` | 是 | — | 申请最迟自然日截止时刻 |
| 12 | `state` | `character varying(16)` | 否 | `'PENDING'::character varying` | 当前受控业务状态 |
| 13 | `submitted_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 实际送审时刻 |
| 14 | `renewal_of_batch_id` | `uuid` | 是 | — | 本次续借关联的原批准批次，空值表示首次申请 |
| 15 | `renewal_reason` | `character varying(1000)` | 是 | — | 续借实际业务原因，不包含秘密正文 |
| 16 | `row_version` | `integer` | 否 | `1` | 批次进度变化时递增的并发版本 |

**约束**

- `borrow_batch_applicant_department_id_fkey`　`FOREIGN KEY (applicant_department_id) REFERENCES iam.department(id)`
- `borrow_batch_applicant_id_fkey`　`FOREIGN KEY (applicant_id) REFERENCES iam.user_account(id)`
- `borrow_batch_check`　`CHECK (((((form)::text = 'ELECTRONIC'::text) AND ((cardinality(actions) >= 1) AND (cardinality(actions) <= 3)) AND (actions <@ ARRAY['VIEW'::character varying, 'DOWNLOAD'::character varying, 'PRINT'::character varying])) OR (((form)::text = 'PAPER'::text) AND (actions = ARRAY['BORROW_PHYSICAL'::character varying]))))`
- `borrow_batch_form_check`　`CHECK (((form)::text = ANY ((ARRAY['ELECTRONIC'::character varying, 'PAPER'::character varying])::text[])))`
- `borrow_batch_item_count_check`　`CHECK (((item_count >= 1) AND (item_count <= 50)))`
- `borrow_batch_parent_max_classification_check`　`CHECK (((parent_max_classification)::text = ANY ((ARRAY['GENERAL'::character varying, 'IMPORTANT'::character varying, 'CORE'::character varying])::text[])))`
- `borrow_batch_pkey`　`PRIMARY KEY (id)`
- `borrow_batch_renewal_of_batch_id_fkey`　`FOREIGN KEY (renewal_of_batch_id) REFERENCES archive.borrow_batch(id)`
- `borrow_batch_state_check`　`CHECK (((state)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED'::character varying, 'PARTIAL'::character varying, 'REJECTED'::character varying, 'WITHDRAWN'::character varying, 'CLOSED'::character varying])::text[])))`

**索引**

- `CREATE UNIQUE INDEX borrow_batch_pkey ON archive.borrow_batch USING btree (id)`
- `CREATE INDEX ix_archive_request_actor ON archive.borrow_batch USING btree (applicant_id, submitted_at DESC, id)`
- `CREATE INDEX ix_borrow_renewal_history ON archive.borrow_batch USING btree (renewal_of_batch_id, submitted_at DESC)`
- `CREATE UNIQUE INDEX ux_borrow_live_renewal ON archive.borrow_batch USING btree (renewal_of_batch_id) WHERE ((renewal_of_batch_id IS NOT NULL) AND ((state)::text = ANY ((ARRAY['PENDING'::character varying, 'PARTIAL'::character varying, 'APPROVED'::character varying])::text[])))`

### archive.borrow_request

按所属部门拆分且继承父批次最高等级的批准子单

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `batch_id` | `uuid` | 否 | — | 原借阅父批次 |
| 3 | `owner_department_id` | `uuid` | 否 | — | 档案所属部门 |
| 4 | `applicant_id` | `uuid` | 否 | — | 真实申请人 |
| 5 | `workflow_instance_id` | `uuid` | 否 | — | 有效批准来源流程 |
| 6 | `route_snapshot_id` | `uuid` | 否 | — | 固定送审路线快照 |
| 7 | `round_no` | `integer` | 否 | `1` | 本次送审轮次 |
| 8 | `state` | `character varying(16)` | 否 | `'PENDING'::character varying` | 当前受控业务状态 |
| 9 | `approved_until` | `timestamp with time zone` | 是 | — | 最终批准截止时刻 |
| 10 | `approved_actions` | `character varying(16)[]` | 否 | — | 最终批准动作 |

**约束**

- `borrow_request_applicant_id_fkey`　`FOREIGN KEY (applicant_id) REFERENCES iam.user_account(id)`
- `borrow_request_batch_id_fkey`　`FOREIGN KEY (batch_id) REFERENCES archive.borrow_batch(id)`
- `borrow_request_batch_id_owner_department_id_round_no_key`　`UNIQUE (batch_id, owner_department_id, round_no)`
- `borrow_request_owner_department_id_fkey`　`FOREIGN KEY (owner_department_id) REFERENCES iam.department(id)`
- `borrow_request_pkey`　`PRIMARY KEY (id)`
- `borrow_request_route_snapshot_id_fkey`　`FOREIGN KEY (route_snapshot_id) REFERENCES workflow.route_snapshot(id)`
- `borrow_request_state_check`　`CHECK (((state)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED'::character varying, 'REJECTED'::character varying, 'WITHDRAWN'::character varying, 'CLOSED'::character varying])::text[])))`
- `borrow_request_workflow_instance_id_fkey`　`FOREIGN KEY (workflow_instance_id) REFERENCES workflow.instance(id)`

**索引**

- `CREATE UNIQUE INDEX borrow_request_batch_id_owner_department_id_round_no_key ON archive.borrow_request USING btree (batch_id, owner_department_id, round_no)`
- `CREATE UNIQUE INDEX borrow_request_pkey ON archive.borrow_request USING btree (id)`

### archive.box

两层档案目录中的盒，编号永久唯一且不产生正文继承授权

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `box_no` | `character varying(64)` | 否 | — | 公司唯一档案盒号 |
| 3 | `department_id` | `uuid` | 否 | — | 所属部门 |
| 4 | `title` | `character varying(512)` | 否 | — | 受控完整题名 |
| 5 | `safe_title` | `character varying(512)` | 是 | — | 需另经批准的安全题名 |
| 6 | `classification` | `character varying(16)` | 否 | — | 一般重要或核心保密等级 |
| 7 | `retention_code` | `character varying(2)` | 否 | — | 保管年限或永久代码 |
| 8 | `archive_date` | `date` | 否 | — | 原始实际存档日期 |
| 9 | `expiry_date` | `date` | 是 | — | 按日历年计算的保管到期日 |
| 10 | `physical_file_count` | `integer` | 否 | `0` | 实物清点总件数 |
| 11 | `location` | `character varying(512)` | 是 | — | 受控物理存放位置 |
| 12 | `category_code` | `character varying(64)` | 否 | — | 六类档案业务类别 |
| 13 | `carrier_type` | `character varying(16)` | 否 | — | 电子纸质或混合载体 |
| 14 | `owner_id` | `uuid` | 否 | — | 业务责任人 |
| 15 | `number_month` | `date` | 否 | — | 盒号所属编号月份首日 |
| 16 | `keywords` | `text[]` | 否 | — | 获权检索关键词 |
| 17 | `abstract` | `text` | 是 | — | 受控摘要 |
| 18 | `formed_date` | `date` | 是 | — | 原始形成日期 |
| 19 | `notes` | `text` | 是 | — | 受控目录备注 |
| 20 | `template_version_id` | `uuid` | 否 | — | 固定模板版本 |
| 21 | `extension_values` | `jsonb` | 否 | `'{}'::jsonb` | 按模板校验的扩展值 |
| 22 | `state` | `character varying(32)` | 否 | `'DRAFT'::character varying` | 当前受控业务状态 |
| 23 | `row_version` | `integer` | 否 | `1` | 并发记录版本 |
| 24 | `current_revision_id` | `uuid` | 是 | — | 当前已发布目录修订 |
| 25 | `candidate_revision_id` | `uuid` | 是 | — | 本轮待审目录修订 |
| 26 | `created_by` | `uuid` | 否 | — | 实际创建人 |
| 27 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻 |
| 28 | `updated_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 最近更新时刻 |
| 29 | `legacy_ledger_status` | `character varying(16)` | 否 | `'PENDING'::character varying` | 原台账补录状态：待补录、已补录或无需补录，由目录维护人核对后标记 |

**约束**

- `box_box_no_key`　`UNIQUE (box_no)`
- `box_carrier_type_check`　`CHECK (((carrier_type)::text = ANY ((ARRAY['ELECTRONIC'::character varying, 'PAPER'::character varying, 'MIXED'::character varying])::text[])))`
- `box_category_code_check`　`CHECK (((category_code)::text = ANY ((ARRAY['COMMON'::character varying, 'ADMIN'::character varying, 'SALES_CONTRACT'::character varying, 'PURCHASE_CONTRACT'::character varying, 'PROJECT_CONTRACT'::character varying, 'QUALITY'::character varying, 'WORK_RECORD'::character varying])::text[])))`
- `box_check`　`CHECK ((((retention_code)::text = 'YJ'::text) = (expiry_date IS NULL)))`
- `box_classification_check`　`CHECK (((classification)::text = ANY ((ARRAY['GENERAL'::character varying, 'IMPORTANT'::character varying, 'CORE'::character varying])::text[])))`
- `box_created_by_fkey`　`FOREIGN KEY (created_by) REFERENCES iam.user_account(id)`
- `box_department_id_fkey`　`FOREIGN KEY (department_id) REFERENCES iam.department(id)`
- `box_id_candidate_revision_id_fkey`　`FOREIGN KEY (id, candidate_revision_id) REFERENCES archive.box_revision(box_id, id)`
- `box_id_current_revision_id_fkey`　`FOREIGN KEY (id, current_revision_id) REFERENCES archive.box_revision(box_id, id)`
- `box_id_department_id_classification_key`　`UNIQUE (id, department_id, classification)`
- `box_keywords_check`　`CHECK (((cardinality(keywords) >= 1) AND (cardinality(keywords) <= 20)))`
- `box_legacy_ledger_status_check`　`CHECK (((legacy_ledger_status)::text = ANY ((ARRAY['PENDING'::character varying, 'COMPLETED'::character varying, 'NOT_REQUIRED'::character varying])::text[])))`
- `box_number_month_check`　`CHECK ((EXTRACT(day FROM number_month) = (1)::numeric))`
- `box_owner_id_fkey`　`FOREIGN KEY (owner_id) REFERENCES iam.user_account(id)`
- `box_physical_file_count_check`　`CHECK ((physical_file_count >= 0))`
- `box_pkey`　`PRIMARY KEY (id)`
- `box_retention_code_check`　`CHECK (((retention_code)::text = ANY ((ARRAY['05'::character varying, '10'::character varying, '30'::character varying, 'YJ'::character varying])::text[])))`
- `box_state_check`　`CHECK (((state)::text = ANY ((ARRAY['DRAFT'::character varying, 'PENDING_REVIEW'::character varying, 'PUBLISHED'::character varying, 'WITHDRAWN'::character varying])::text[])))`
- `box_template_version_id_fkey`　`FOREIGN KEY (template_version_id) REFERENCES archive.directory_template(id)`

**索引**

- `CREATE UNIQUE INDEX box_box_no_key ON archive.box USING btree (box_no)`
- `CREATE UNIQUE INDEX box_id_department_id_classification_key ON archive.box USING btree (id, department_id, classification)`
- `CREATE UNIQUE INDEX box_pkey ON archive.box USING btree (id)`
- `CREATE INDEX ix_archive_retention_box ON archive.box USING btree (expiry_date, id) WHERE (((state)::text = 'PUBLISHED'::text) AND (expiry_date IS NOT NULL))`

**触发器**

- `CREATE TRIGGER box_number_reservation BEFORE INSERT OR UPDATE OF box_no ON archive.box FOR EACH ROW EXECUTE FUNCTION archive.reserve_catalog_identity()`

### archive.box_revision

不可覆盖的盒目录与原成员复核快照

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `box_id` | `uuid` | 否 | — | 所属档案盒 |
| 3 | `revision_no` | `integer` | 否 | — | 目录修订序号 |
| 4 | `metadata_snapshot` | `jsonb` | 否 | — | 不可变完整目录快照 |
| 5 | `template_version_id` | `uuid` | 否 | — | 固定模板版本 |
| 6 | `review_instance_id` | `uuid` | 是 | — | 关联归档复核流程 |
| 7 | `created_by` | `uuid` | 否 | — | 实际创建人 |
| 8 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻 |

**约束**

- `box_revision_box_id_fkey`　`FOREIGN KEY (box_id) REFERENCES archive.box(id)`
- `box_revision_box_id_id_key`　`UNIQUE (box_id, id)`
- `box_revision_box_id_revision_no_key`　`UNIQUE (box_id, revision_no)`
- `box_revision_created_by_fkey`　`FOREIGN KEY (created_by) REFERENCES iam.user_account(id)`
- `box_revision_pkey`　`PRIMARY KEY (id)`
- `box_revision_review_instance_id_fkey`　`FOREIGN KEY (review_instance_id) REFERENCES workflow.instance(id)`
- `box_revision_template_version_id_fkey`　`FOREIGN KEY (template_version_id) REFERENCES archive.directory_template(id)`

**索引**

- `CREATE INDEX audit_box_review_scope ON archive.box_revision USING btree (review_instance_id) WHERE (review_instance_id IS NOT NULL)`
- `CREATE UNIQUE INDEX box_revision_box_id_id_key ON archive.box_revision USING btree (box_id, id)`
- `CREATE UNIQUE INDEX box_revision_box_id_revision_no_key ON archive.box_revision USING btree (box_id, revision_no)`
- `CREATE UNIQUE INDEX box_revision_pkey ON archive.box_revision USING btree (id)`

**触发器**

- `CREATE TRIGGER box_revision_immutable BEFORE DELETE OR UPDATE ON archive.box_revision FOR EACH ROW EXECUTE FUNCTION workflow.reject_rewrite()`

### archive.catalog_change

目录普通编辑、关键更正及撤下的不可变前后证据；未批准不改变发布内容

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 更正事项标识 |
| 2 | `object_type` | `character varying(16)` | 否 | — | 盒或文件类型 |
| 3 | `object_id` | `uuid` | 否 | — | 目标稳定标识 |
| 4 | `department_id` | `uuid` | 否 | — | 提交时所属部门 |
| 5 | `kind` | `character varying(16)` | 否 | — | 普通编辑、审批更正或审批撤下 |
| 6 | `state` | `character varying(16)` | 否 | — | 候选及办理状态 |
| 7 | `before_snapshot` | `jsonb` | 否 | — | 提交前完整目录快照 |
| 8 | `after_snapshot` | `jsonb` | 否 | — | 固定拟生效目录快照 |
| 9 | `member_snapshot` | `jsonb` | 否 | `'[]'::jsonb` | 整盒操作的冻结成员及版本 |
| 10 | `base_version` | `integer` | 否 | — | 原对象并发版本 |
| 11 | `candidate_pdf_id` | `uuid` | 是 | — | 新PDF候选，原版仍保留 |
| 12 | `candidate_revision_id` | `uuid` | 是 | — | 新PDF候选对应不可变修订 |
| 13 | `reason` | `character varying(2000)` | 否 | — | 更正或撤下的真实业务原因 |
| 14 | `created_by` | `uuid` | 否 | — | 实际提交员工 |
| 15 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 提交时间 |
| 16 | `quality_confirmed_at` | `timestamp with time zone` | 是 | — | 候选逐页人工确认时间 |
| 17 | `quality_notes` | `character varying(2000)` | 是 | — | 人工检查说明 |
| 18 | `workflow_id` | `uuid` | 是 | — | 固定复核流程 |
| 19 | `applied_at` | `timestamp with time zone` | 是 | — | 实际生效时间 |
| 20 | `row_version` | `integer` | 否 | `1` | 事项并发版本 |
| 21 | `managed_by` | `uuid` | 是 | — | 交接后的事项经办人；创建人及已发生审批不改写，空值表示原创建人 |

**约束**

- `catalog_change_candidate_pdf_id_fkey`　`FOREIGN KEY (candidate_pdf_id) REFERENCES archive.pdf_version(id)`
- `catalog_change_created_by_fkey`　`FOREIGN KEY (created_by) REFERENCES iam.user_account(id)`
- `catalog_change_department_id_fkey`　`FOREIGN KEY (department_id) REFERENCES iam.department(id)`
- `catalog_change_kind_check`　`CHECK (((kind)::text = ANY ((ARRAY['GENERAL'::character varying, 'CORRECTION'::character varying, 'WITHDRAWAL'::character varying])::text[])))`
- `catalog_change_managed_by_fkey`　`FOREIGN KEY (managed_by) REFERENCES iam.user_account(id)`
- `catalog_change_object_type_check`　`CHECK (((object_type)::text = ANY ((ARRAY['BOX'::character varying, 'RECORD'::character varying])::text[])))`
- `catalog_change_pkey`　`PRIMARY KEY (id)`
- `catalog_change_state_check`　`CHECK (((state)::text = ANY ((ARRAY['DRAFT'::character varying, 'PENDING'::character varying, 'APPLIED'::character varying, 'REJECTED'::character varying, 'WITHDRAWN'::character varying])::text[])))`
- `catalog_change_workflow_id_fkey`　`FOREIGN KEY (workflow_id) REFERENCES workflow.instance(id)`

**索引**

- `CREATE UNIQUE INDEX catalog_change_pkey ON archive.catalog_change USING btree (id)`
- `CREATE INDEX ix_catalog_changes_scope ON archive.catalog_change USING btree (department_id, created_at DESC, id)`
- `CREATE INDEX ix_catalog_record_history ON archive.catalog_change USING btree (object_type, object_id, created_at DESC, id)`
- `CREATE UNIQUE INDEX ux_catalog_pending ON archive.catalog_change USING btree (object_type, object_id) WHERE ((state)::text = ANY ((ARRAY['DRAFT'::character varying, 'PENDING'::character varying])::text[]))`

**触发器**

- `CREATE TRIGGER catalog_change_evidence BEFORE DELETE OR UPDATE ON archive.catalog_change FOR EACH ROW EXECUTE FUNCTION archive.guard_catalog_change()`

### archive.catalog_number_reservation

编号更正及移盒后原编号、盒内件号永久保留，禁止再次分配给其他对象

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `identity_key` | `character varying(256)` | 否 | — | 带类型的盒号、文件号或盒内件号唯一键 |
| 2 | `object_id` | `uuid` | 否 | — | 首次占用此编号的稳定业务对象 |
| 3 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 首次登记保留时间 |

**约束**

- `catalog_number_reservation_pkey`　`PRIMARY KEY (identity_key)`

**索引**

- `CREATE UNIQUE INDEX catalog_number_reservation_pkey ON archive.catalog_number_reservation USING btree (identity_key)`

### archive.departure_loan_followup

离职未还纸质档案的逐人跟进待办和站内通知

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | `gen_random_uuid()` | 待办和站内通知共用编号 |
| 2 | `departure_id` | `uuid` | 否 | — | 离职办理主档 |
| 3 | `loan_id` | `uuid` | 否 | — | 原始实物借阅单 |
| 4 | `assignee_id` | `uuid` | 否 | — | 有实际批准记录的原审批人 |
| 5 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 跟进通知生成时间 |
| 6 | `read_at` | `timestamp with time zone` | 是 | — | 本人首次查看时间 |

**约束**

- `departure_loan_followup_assignee_id_fkey`　`FOREIGN KEY (assignee_id) REFERENCES iam.user_account(id)`
- `departure_loan_followup_departure_id_fkey`　`FOREIGN KEY (departure_id) REFERENCES iam.employee_departure(id)`
- `departure_loan_followup_departure_id_loan_id_assignee_id_key`　`UNIQUE (departure_id, loan_id, assignee_id)`
- `departure_loan_followup_loan_id_fkey`　`FOREIGN KEY (loan_id) REFERENCES archive.physical_loan(id)`
- `departure_loan_followup_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX departure_loan_followup_departure_id_loan_id_assignee_id_key ON archive.departure_loan_followup USING btree (departure_id, loan_id, assignee_id)`
- `CREATE UNIQUE INDEX departure_loan_followup_pkey ON archive.departure_loan_followup USING btree (id)`
- `CREATE INDEX ix_departure_loan_followup_assignee ON archive.departure_loan_followup USING btree (assignee_id, created_at DESC)`

### archive.directory_template

按盒件和六类业务区分的固定字段目录模板版本

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `template_key` | `character varying(256)` | 否 | — | 固定模板代码 |
| 3 | `version_no` | `integer` | 否 | — | 不可变内容版本序号 |
| 4 | `category_code` | `character varying(64)` | 否 | — | 六类档案业务类别 |
| 5 | `object_type` | `character varying(16)` | 否 | — | 档案盒或文件类型 |
| 6 | `name` | `character varying(128)` | 否 | — | 显示名称 |
| 7 | `state` | `character varying(16)` | 否 | `'ACTIVE'::character varying` | 当前受控业务状态 |
| 8 | `created_by` | `uuid` | 否 | — | 实际创建人 |
| 9 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻 |
| 10 | `fields` | `jsonb` | 否 | `'[]'::jsonb` | 不可变字段定义：代码、名称、类型、必填、关键、查询显示、顺序、选项及停用标记 |
| 11 | `row_version` | `integer` | 否 | `1` | 启停并发版本，定义修订必须另建模板版本 |

**约束**

- `directory_template_created_by_fkey`　`FOREIGN KEY (created_by) REFERENCES iam.user_account(id)`
- `directory_template_object_type_check`　`CHECK (((object_type)::text = ANY ((ARRAY['BOX'::character varying, 'RECORD'::character varying])::text[])))`
- `directory_template_pkey`　`PRIMARY KEY (id)`
- `directory_template_state_check`　`CHECK (((state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))`
- `directory_template_template_key_version_no_key`　`UNIQUE (template_key, version_no)`
- `directory_template_version_no_check`　`CHECK ((version_no > 0))`

**索引**

- `CREATE UNIQUE INDEX directory_template_pkey ON archive.directory_template USING btree (id)`
- `CREATE UNIQUE INDEX directory_template_template_key_version_no_key ON archive.directory_template USING btree (template_key, version_no)`

**触发器**

- `CREATE TRIGGER directory_definition_immutable BEFORE DELETE OR UPDATE ON archive.directory_template FOR EACH ROW EXECUTE FUNCTION archive.guard_directory_definition()`

### archive.electronic_checklist

档案盒电子清单导入来源；保留真实检测后的Excel原件，不按纸质份数复制电子文件

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `box_id` | `uuid` | 否 | — | 档案盒标识 |
| 3 | `object_id` | `uuid` | 是 | — | 经检测的 XLSX 原件；手工补录为 NULL |
| 4 | `row_count` | `integer` | 否 | — | 行数 |
| 5 | `created_by` | `uuid` | 否 | — | 创建人标识 |
| 6 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时间 |

**约束**

- `electronic_checklist_box_id_fkey`　`FOREIGN KEY (box_id) REFERENCES archive.box(id)`
- `electronic_checklist_box_id_object_id_key`　`UNIQUE (box_id, object_id)`
- `electronic_checklist_created_by_fkey`　`FOREIGN KEY (created_by) REFERENCES iam.user_account(id)`
- `electronic_checklist_object_id_fkey`　`FOREIGN KEY (object_id) REFERENCES storage.object(id)`
- `electronic_checklist_pkey`　`PRIMARY KEY (id)`
- `electronic_checklist_row_count_check`　`CHECK (((row_count >= 1) AND (row_count <= 1000)))`

**索引**

- `CREATE UNIQUE INDEX electronic_checklist_box_id_object_id_key ON archive.electronic_checklist USING btree (box_id, object_id)`
- `CREATE UNIQUE INDEX electronic_checklist_pkey ON archive.electronic_checklist USING btree (id)`

### archive.electronic_version

每条清单只挂接一份当前电子文件；重新上传追加历史版本，Office原件及受控PDF分别保留

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `record_id` | `uuid` | 否 | — | 档案记录标识 |
| 3 | `version_no` | `integer` | 否 | — | 版本号 |
| 4 | `original_object_id` | `uuid` | 否 | — | 原始文件对象标识 |
| 5 | `pdf_version_id` | `uuid` | 是 | — | 对应的 PDF 版本 |
| 6 | `state` | `character varying(16)` | 否 | `'PENDING'::character varying` | 状态 |
| 7 | `error_message` | `character varying(512)` | 是 | — | 错误说明 |
| 8 | `created_by` | `uuid` | 否 | — | 创建人标识 |
| 9 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时间 |

**约束**

- `electronic_version_created_by_fkey`　`FOREIGN KEY (created_by) REFERENCES iam.user_account(id)`
- `electronic_version_original_object_id_fkey`　`FOREIGN KEY (original_object_id) REFERENCES storage.object(id)`
- `electronic_version_pdf_version_id_fkey`　`FOREIGN KEY (pdf_version_id) REFERENCES archive.pdf_version(id)`
- `electronic_version_pkey`　`PRIMARY KEY (id)`
- `electronic_version_record_id_fkey`　`FOREIGN KEY (record_id) REFERENCES archive.record(id)`
- `electronic_version_record_id_original_object_id_key`　`UNIQUE (record_id, original_object_id)`
- `electronic_version_record_id_version_no_key`　`UNIQUE (record_id, version_no)`
- `electronic_version_state_check`　`CHECK (((state)::text = ANY ((ARRAY['PENDING'::character varying, 'READY'::character varying, 'FAILED'::character varying])::text[])))`
- `electronic_version_version_no_check`　`CHECK ((version_no > 0))`

**索引**

- `CREATE UNIQUE INDEX electronic_version_pkey ON archive.electronic_version USING btree (id)`
- `CREATE UNIQUE INDEX electronic_version_record_id_original_object_id_key ON archive.electronic_version USING btree (record_id, original_object_id)`
- `CREATE UNIQUE INDEX electronic_version_record_id_version_no_key ON archive.electronic_version USING btree (record_id, version_no)`

### archive.export_asset

可重建的私有双副本输出，绑定任务租约，不与其他人共享成品

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定内部标识 |
| 2 | `usage_id` | `uuid` | 否 | — | 所属副本任务 |
| 3 | `lease_token` | `uuid` | 否 | — | 本次处理租约标识 |
| 4 | `kind` | `character varying(16)` | 否 | — | 派生PDF、整包或打印页 |
| 5 | `sequence_no` | `integer` | 否 | `0` | 冻结清单或输出页顺序 |
| 6 | `storage_key` | `character varying(64)` | 否 | — | 仅供服务内部使用的随机私有键 |
| 7 | `sha256` | `character varying(64)` | 否 | — | 实际派生内容SHA256 |
| 8 | `byte_size` | `bigint` | 否 | — | 派生字节数 |
| 9 | `media_type` | `character varying(64)` | 否 | — | 实际媒体类型 |
| 10 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 实际受理时刻 |
| 11 | `purge_after` | `timestamp with time zone` | 否 | — | 受控缓存清理保护期 |
| 12 | `storage_state` | `character varying(16)` | 否 | `'LIVE'::character varying` | 私有派生缓存是否仍在 |

**约束**

- `export_asset_byte_size_check`　`CHECK ((byte_size > 0))`
- `export_asset_kind_check`　`CHECK (((kind)::text = ANY ((ARRAY['PDF'::character varying, 'ZIP'::character varying, 'PAGE'::character varying])::text[])))`
- `export_asset_pkey`　`PRIMARY KEY (id)`
- `export_asset_storage_key_key`　`UNIQUE (storage_key)`
- `export_asset_storage_state_check`　`CHECK (((storage_state)::text = ANY ((ARRAY['LIVE'::character varying, 'PURGED'::character varying])::text[])))`
- `export_asset_usage_id_fkey`　`FOREIGN KEY (usage_id) REFERENCES archive.export_request(id)`
- `export_asset_usage_id_lease_token_kind_sequence_no_key`　`UNIQUE (usage_id, lease_token, kind, sequence_no)`

**索引**

- `CREATE UNIQUE INDEX export_asset_pkey ON archive.export_asset USING btree (id)`
- `CREATE UNIQUE INDEX export_asset_storage_key_key ON archive.export_asset USING btree (storage_key)`
- `CREATE UNIQUE INDEX export_asset_usage_id_lease_token_kind_sequence_no_key ON archive.export_asset USING btree (usage_id, lease_token, kind, sequence_no)`
- `CREATE INDEX ix_export_purge ON archive.export_asset USING btree (purge_after, id) WHERE ((storage_state)::text = 'LIVE'::text)`

### archive.export_delivery

取得库外刷盘回执后的服务端交付许可；不证明客户端收全或实际出纸

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定内部标识 |
| 2 | `usage_id` | `uuid` | 否 | — | 所属副本任务 |
| 3 | `asset_id` | `uuid` | 否 | — | 实际交付输出 |
| 4 | `operation_id` | `uuid` | 否 | — | 客户端重试复用的操作号 |
| 5 | `receipt_id` | `uuid` | 否 | — | 库外持久回执 |
| 6 | `request_id` | `uuid` | 否 | — | 实际请求追踪号 |
| 7 | `authorized_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 交付前完成授权的时刻 |
| 8 | `result` | `character varying(32)` | 否 | `'AUTHORIZED_FOR_DELIVERY'::character varying` | 服务端准许交付的事实 |

**约束**

- `export_delivery_asset_id_fkey`　`FOREIGN KEY (asset_id) REFERENCES archive.export_asset(id)`
- `export_delivery_pkey`　`PRIMARY KEY (id)`
- `export_delivery_result_check`　`CHECK (((result)::text = 'AUTHORIZED_FOR_DELIVERY'::text))`
- `export_delivery_usage_id_asset_id_operation_id_key`　`UNIQUE (usage_id, asset_id, operation_id)`
- `export_delivery_usage_id_fkey`　`FOREIGN KEY (usage_id) REFERENCES archive.export_request(id)`

**索引**

- `CREATE UNIQUE INDEX export_delivery_pkey ON archive.export_delivery USING btree (id)`
- `CREATE UNIQUE INDEX export_delivery_usage_id_asset_id_operation_id_key ON archive.export_delivery USING btree (usage_id, asset_id, operation_id)`

**触发器**

- `CREATE TRIGGER export_delivery_immutable BEFORE DELETE OR UPDATE ON archive.export_delivery FOR EACH ROW EXECUTE FUNCTION workflow.reject_rewrite()`

### archive.export_item

每个副本任务固定的文件版本、批准来源及打印范围，不接受客户路径

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定内部标识 |
| 2 | `usage_id` | `uuid` | 否 | — | 所属副本任务 |
| 3 | `sequence_no` | `integer` | 否 | — | 冻结清单或输出页顺序 |
| 4 | `record_id` | `uuid` | 否 | — | 独立档案文件 |
| 5 | `record_revision_id` | `uuid` | 否 | — | 批准目录修订 |
| 6 | `pdf_version_id` | `uuid` | 否 | — | 批准完整PDF版本 |
| 7 | `object_id` | `uuid` | 否 | — | 已检测的原件对象 |
| 8 | `grant_id` | `uuid` | 否 | — | 固定具体动作批准来源 |
| 9 | `source_version` | `integer` | 否 | — | 批准来源版本 |
| 10 | `file_no` | `character varying(64)` | 否 | — | 不可变独立文件号 |
| 11 | `pages` | `integer[]` | 否 | — | 规范化页码集合 |
| 12 | `copies` | `integer` | 否 | — | 本次占用的打印份数 |

**约束**

- `export_item_copies_check`　`CHECK (((copies >= 1) AND (copies <= 100)))`
- `export_item_grant_id_fkey`　`FOREIGN KEY (grant_id) REFERENCES archive.access_grant(id)`
- `export_item_object_id_fkey`　`FOREIGN KEY (object_id) REFERENCES storage.object(id)`
- `export_item_pages_check`　`CHECK ((cardinality(pages) > 0))`
- `export_item_pkey`　`PRIMARY KEY (id)`
- `export_item_record_id_fkey`　`FOREIGN KEY (record_id) REFERENCES archive.record(id)`
- `export_item_record_id_record_revision_id_pdf_version_id_fkey`　`FOREIGN KEY (record_id, record_revision_id, pdf_version_id) REFERENCES archive.record_revision(record_id, id, pdf_version_id)`
- `export_item_usage_id_fkey`　`FOREIGN KEY (usage_id) REFERENCES archive.export_request(id)`
- `export_item_usage_id_record_id_key`　`UNIQUE (usage_id, record_id)`
- `export_item_usage_id_sequence_no_key`　`UNIQUE (usage_id, sequence_no)`

**索引**

- `CREATE UNIQUE INDEX export_item_pkey ON archive.export_item USING btree (id)`
- `CREATE UNIQUE INDEX export_item_usage_id_record_id_key ON archive.export_item USING btree (usage_id, record_id)`
- `CREATE UNIQUE INDEX export_item_usage_id_sequence_no_key ON archive.export_item USING btree (usage_id, sequence_no)`
- `CREATE INDEX ix_export_item_grant ON archive.export_item USING btree (grant_id, usage_id)`

**触发器**

- `CREATE TRIGGER export_item_immutable BEFORE DELETE OR UPDATE ON archive.export_item FOR EACH ROW EXECUTE FUNCTION workflow.reject_rewrite()`

### archive.export_request

固定本人会话、动作、操作号和水印身份的受控副本任务

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定内部标识 |
| 2 | `user_id` | `uuid` | 否 | — | 本次获权员工 |
| 3 | `session_id` | `uuid` | 否 | — | 固定发起会话 |
| 4 | `auth_version` | `integer` | 否 | — | 固定授权代次 |
| 5 | `action` | `character varying(16)` | 否 | — | 独立批准动作 |
| 6 | `operation_id` | `uuid` | 否 | — | 客户端重试复用的操作号 |
| 7 | `request_digest` | `character varying(64)` | 否 | — | 不含凭据秘密的冻结输入摘要 |
| 8 | `borrow_batch_id` | `uuid` | 是 | — | 可选原批准批次 |
| 9 | `state` | `character varying(16)` | 否 | `'PENDING'::character varying` | 本次技术处理状态 |
| 10 | `job_id` | `uuid` | 是 | — | 异步任务引用 |
| 11 | `expires_at` | `timestamp with time zone` | 否 | — | 本次使用截止时刻 |
| 12 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 实际受理时刻 |
| 13 | `generated_at` | `timestamp with time zone` | 是 | — | 固定的服务端水印生成时刻 |
| 14 | `watermark_name` | `character varying(128)` | 否 | — | 水印姓名快照 |
| 15 | `watermark_employee_no` | `character varying(64)` | 否 | — | 水印工号快照 |
| 16 | `template_version` | `integer` | 否 | `1` | 水印算法模板版本 |
| 17 | `lease_token` | `uuid` | 是 | — | 本次处理租约标识 |
| 18 | `lease_until` | `timestamp with time zone` | 是 | — | 处理租约截止 |
| 19 | `error_code` | `character varying(64)` | 是 | — | 清洗后的失败代码 |
| 20 | `unwatermarked` | `boolean` | 否 | `false` | 本次下载或打印明确使用带总经理批准的无水印电子授权 |

**约束**

- `export_request_action_check`　`CHECK (((action)::text = ANY ((ARRAY['DOWNLOAD'::character varying, 'PRINT'::character varying])::text[])))`
- `export_request_borrow_batch_id_fkey`　`FOREIGN KEY (borrow_batch_id) REFERENCES archive.borrow_batch(id)`
- `export_request_job_id_fkey`　`FOREIGN KEY (job_id) REFERENCES ops.job(id)`
- `export_request_pkey`　`PRIMARY KEY (id)`
- `export_request_session_id_fkey`　`FOREIGN KEY (session_id) REFERENCES iam.session(id)`
- `export_request_state_check`　`CHECK (((state)::text = ANY ((ARRAY['PENDING'::character varying, 'RUNNING'::character varying, 'READY'::character varying, 'FAILED'::character varying])::text[])))`
- `export_request_user_id_action_operation_id_key`　`UNIQUE (user_id, action, operation_id)`
- `export_request_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX export_request_pkey ON archive.export_request USING btree (id)`
- `CREATE UNIQUE INDEX export_request_user_id_action_operation_id_key ON archive.export_request USING btree (user_id, action, operation_id)`
- `CREATE INDEX ix_export_actor ON archive.export_request USING btree (user_id, created_at DESC, id)`
- `CREATE INDEX ix_export_work ON archive.export_request USING btree (state, lease_until)`

### archive.file_type_option

档案盒新登记的文件类型选项，由平台 IT 管理员追加

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | `gen_random_uuid()` | 记录标识 |
| 2 | `name` | `character varying(100)` | 否 | — | 名称 |
| 3 | `sort_order` | `bigint` | 否 | `IDENTITY ALWAYS` | 登记下拉选项的添加顺序 |

**约束**

- `file_type_option_name_check`　`CHECK ((btrim((name)::text) <> ''::text))`
- `file_type_option_name_key`　`UNIQUE (name)`
- `file_type_option_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX file_type_option_name_key ON archive.file_type_option USING btree (name)`
- `CREATE UNIQUE INDEX file_type_option_pkey ON archive.file_type_option USING btree (id)`

### archive.legacy_number_map

旧盒件编号到新系统稳定对象的不可变映射

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定内部标识 |
| 2 | `department_id` | `uuid` | 否 | — | 获准所属部门 |
| 3 | `object_type` | `character varying(16)` | 否 | — | 新增领域对象类型 |
| 4 | `legacy_number` | `character varying(256)` | 否 | — | 原有稳定编号 |
| 5 | `object_id` | `uuid` | 否 | — | 新增稳定对象标识 |
| 6 | `batch_id` | `uuid` | 否 | — | 所属固定批次 |

**约束**

- `legacy_number_map_batch_id_fkey`　`FOREIGN KEY (batch_id) REFERENCES ops.import_batch(id)`
- `legacy_number_map_department_id_fkey`　`FOREIGN KEY (department_id) REFERENCES iam.department(id)`
- `legacy_number_map_department_id_object_type_legacy_number_key`　`UNIQUE (department_id, object_type, legacy_number)`
- `legacy_number_map_object_type_check`　`CHECK (((object_type)::text = ANY ((ARRAY['BOX'::character varying, 'RECORD'::character varying])::text[])))`
- `legacy_number_map_object_type_object_id_key`　`UNIQUE (object_type, object_id)`
- `legacy_number_map_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX legacy_number_map_department_id_object_type_legacy_number_key ON archive.legacy_number_map USING btree (department_id, object_type, legacy_number)`
- `CREATE UNIQUE INDEX legacy_number_map_object_type_object_id_key ON archive.legacy_number_map USING btree (object_type, object_id)`
- `CREATE UNIQUE INDEX legacy_number_map_pkey ON archive.legacy_number_map USING btree (id)`

**触发器**

- `CREATE TRIGGER legacy_number_immutable BEFORE DELETE OR UPDATE ON archive.legacy_number_map FOR EACH ROW EXECUTE FUNCTION archive.intake_history_immutable()`

### archive.loan_event

只追加的交付、位置、归还、异常和续借事件

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 不可复用的稳定业务标识 |
| 2 | `loan_id` | `uuid` | 是 | — | 同一笔实际借出标识；续借和每轮归还沿用该标识 |
| 3 | `physical_item_id` | `uuid` | 否 | — | 固定实际盒件原件标识，不以PDF或电子授权替代 |
| 4 | `actor_id` | `uuid` | 否 | — | 发起并经本人身份核验的实际操作者 |
| 5 | `event_type` | `character varying(64)` | 否 | — | 只追加的原件位置、交付、归还、异常或续借事件类型 |
| 6 | `details` | `jsonb` | 否 | — | 事件业务事实，不含正文、口令、会话令牌或原始文件路径 |
| 7 | `occurred_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 该业务事件写入数据库的时间 |

**约束**

- `loan_event_actor_id_fkey`　`FOREIGN KEY (actor_id) REFERENCES iam.user_account(id)`
- `loan_event_loan_id_fkey`　`FOREIGN KEY (loan_id) REFERENCES archive.physical_loan(id)`
- `loan_event_physical_item_id_fkey`　`FOREIGN KEY (physical_item_id) REFERENCES archive.physical_item(id)`
- `loan_event_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX loan_event_pkey ON archive.loan_event USING btree (id)`

**触发器**

- `CREATE TRIGGER loan_event_immutable BEFORE DELETE OR UPDATE ON archive.loan_event FOR EACH ROW EXECUTE FUNCTION workflow.reject_rewrite()`

### archive.number_rule

盒号分区与公司文件号流水的原子分配水位

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `scope_key` | `character varying(256)` | 否 | — | 编号分区键 |
| 2 | `last_value` | `bigint` | 否 | — | 已分配流水上界 |

**约束**

- `number_rule_last_value_check`　`CHECK ((last_value >= 0))`
- `number_rule_pkey`　`PRIMARY KEY (scope_key)`

**索引**

- `CREATE UNIQUE INDEX number_rule_pkey ON archive.number_rule USING btree (scope_key)`

### archive.office_conversion

档案Office转换的限时签名取源上下文，不复用公盘文档权限

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `version_id` | `uuid` | 否 | — | 版本标识 |
| 3 | `session_id` | `uuid` | 否 | — | 会话标识 |
| 4 | `requester_id` | `uuid` | 否 | — | 发起人标识 |
| 5 | `expires_at` | `timestamp with time zone` | 否 | — | 失效时间 |
| 6 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时间 |

**约束**

- `office_conversion_pkey`　`PRIMARY KEY (id)`
- `office_conversion_requester_id_fkey`　`FOREIGN KEY (requester_id) REFERENCES iam.user_account(id)`
- `office_conversion_session_id_fkey`　`FOREIGN KEY (session_id) REFERENCES iam.session(id)`
- `office_conversion_version_id_fkey`　`FOREIGN KEY (version_id) REFERENCES archive.electronic_version(id)`
- `office_conversion_version_id_key`　`UNIQUE (version_id)`

**索引**

- `CREATE UNIQUE INDEX office_conversion_pkey ON archive.office_conversion USING btree (id)`
- `CREATE UNIQUE INDEX office_conversion_version_id_key ON archive.office_conversion USING btree (version_id)`

### archive.paper_loan_scope

原审批和每次续借关联到同一实际借出，不创建第二份占用

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `request_id` | `uuid` | 否 | — | 批准来源部门子单；续借通过范围关联沿用实际借出 |
| 2 | `loan_id` | `uuid` | 否 | — | 同一笔实际借出标识；续借和每轮归还沿用该标识 |

**约束**

- `paper_loan_scope_loan_id_fkey`　`FOREIGN KEY (loan_id) REFERENCES archive.physical_loan(id)`
- `paper_loan_scope_pkey`　`PRIMARY KEY (request_id, loan_id)`
- `paper_loan_scope_request_id_fkey`　`FOREIGN KEY (request_id) REFERENCES archive.borrow_request(id)`

**索引**

- `CREATE INDEX ix_paper_loan_scope_loan ON archive.paper_loan_scope USING btree (loan_id, request_id)`
- `CREATE UNIQUE INDEX paper_loan_scope_pkey ON archive.paper_loan_scope USING btree (request_id, loan_id)`

**触发器**

- `CREATE TRIGGER paper_scope_immutable BEFORE DELETE OR UPDATE ON archive.paper_loan_scope FOR EACH ROW EXECUTE FUNCTION workflow.reject_rewrite()`

### archive.paper_request_item

送审冻结的实际原件与盒件成员清单

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 不可复用的稳定业务标识 |
| 2 | `request_id` | `uuid` | 否 | — | 批准来源部门子单；续借通过范围关联沿用实际借出 |
| 3 | `physical_item_id` | `uuid` | 否 | — | 固定实际盒件原件标识，不以PDF或电子授权替代 |
| 4 | `box_id` | `uuid` | 否 | — | 原件所属档案盒标识；并发操作先锁此盒 |
| 5 | `box_revision_id` | `uuid` | 否 | — | 送审时冻结的已发布盒目录修订 |
| 6 | `members` | `jsonb` | 否 | — | 不可改写的完整文件成员、目录修订、PDF版本及等级快照 |
| 7 | `label` | `character varying(512)` | 否 | — | 提交时按申请人可见范围裁剪的题名 |

**约束**

- `paper_request_item_box_id_box_revision_id_fkey`　`FOREIGN KEY (box_id, box_revision_id) REFERENCES archive.box_revision(box_id, id)`
- `paper_request_item_box_id_fkey`　`FOREIGN KEY (box_id) REFERENCES archive.box(id)`
- `paper_request_item_physical_item_id_fkey`　`FOREIGN KEY (physical_item_id) REFERENCES archive.physical_item(id)`
- `paper_request_item_pkey`　`PRIMARY KEY (id)`
- `paper_request_item_request_id_fkey`　`FOREIGN KEY (request_id) REFERENCES archive.borrow_request(id)`
- `paper_request_item_request_id_physical_item_id_key`　`UNIQUE (request_id, physical_item_id)`

**索引**

- `CREATE INDEX ix_paper_item_request ON archive.paper_request_item USING btree (request_id)`
- `CREATE UNIQUE INDEX paper_request_item_pkey ON archive.paper_request_item USING btree (id)`
- `CREATE UNIQUE INDEX paper_request_item_request_id_physical_item_id_key ON archive.paper_request_item USING btree (request_id, physical_item_id)`

**触发器**

- `CREATE TRIGGER paper_request_item_immutable BEFORE DELETE OR UPDATE ON archive.paper_request_item FOR EACH ROW EXECUTE FUNCTION workflow.reject_rewrite()`

### archive.pdf_version

不可变完整PDF对象版本，技术检查与独立复核状态分开

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `record_id` | `uuid` | 否 | — | 独立业务文件 |
| 3 | `version_no` | `integer` | 否 | — | 不可变内容版本序号 |
| 4 | `object_id` | `uuid` | 否 | — | 不可变文件对象或策略对象 |
| 5 | `source` | `character varying(64)` | 否 | — | PDF来源 |
| 6 | `correction_reason` | `text` | 是 | — | 替换PDF的业务原因 |
| 7 | `source_signature_info` | `jsonb` | 是 | — | 来源签名原始资料而非通过结论 |
| 8 | `review_state` | `character varying(32)` | 否 | `'CHECK_PASSED'::character varying` | 技术与业务复核状态 |
| 9 | `created_by` | `uuid` | 否 | — | 实际创建人 |
| 10 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻 |
| 11 | `page_count` | `integer` | 否 | `0` | 隔离PDF进程实测页数，人工质量确认须覆盖全部页 |

**约束**

- `pdf_version_created_by_fkey`　`FOREIGN KEY (created_by) REFERENCES iam.user_account(id)`
- `pdf_version_object_id_fkey`　`FOREIGN KEY (object_id) REFERENCES storage.object(id)`
- `pdf_version_page_count_check`　`CHECK ((page_count >= 0))`
- `pdf_version_pkey`　`PRIMARY KEY (id)`
- `pdf_version_record_id_fkey`　`FOREIGN KEY (record_id) REFERENCES archive.record(id)`
- `pdf_version_record_id_id_key`　`UNIQUE (record_id, id)`
- `pdf_version_record_id_version_no_key`　`UNIQUE (record_id, version_no)`
- `pdf_version_review_state_check`　`CHECK (((review_state)::text = ANY ((ARRAY['CHECK_PASSED'::character varying, 'PENDING_REVIEW'::character varying, 'APPROVED'::character varying, 'REJECTED'::character varying])::text[])))`
- `pdf_version_version_no_check`　`CHECK ((version_no > 0))`

**索引**

- `CREATE UNIQUE INDEX pdf_version_pkey ON archive.pdf_version USING btree (id)`
- `CREATE UNIQUE INDEX pdf_version_record_id_id_key ON archive.pdf_version USING btree (record_id, id)`
- `CREATE UNIQUE INDEX pdf_version_record_id_version_no_key ON archive.pdf_version USING btree (record_id, version_no)`

**触发器**

- `CREATE TRIGGER archive_pdf_identity BEFORE DELETE OR UPDATE ON archive.pdf_version FOR EACH ROW EXECUTE FUNCTION archive.guard_pdf_identity()`

### archive.physical_delivery

可等待补批并以原操作号继续的交付命令

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 不可复用的稳定业务标识 |
| 2 | `request_id` | `uuid` | 否 | — | 批准来源部门子单；续借通过范围关联沿用实际借出 |
| 3 | `actor_id` | `uuid` | 否 | — | 发起并经本人身份核验的实际操作者 |
| 4 | `operation_id` | `uuid` | 否 | — | 操作者本次业务操作幂等号，重试不得更换固定范围 |
| 5 | `scope_digest` | `character varying(64)` | 否 | — | 冻结清单、数量与情况说明的摘要，待补批仅允许更新实际时间 |
| 6 | `final_digest` | `character varying(64)` | 是 | — | 实际交付成功后的完整输入摘要，完成后时间亦不可变更 |
| 7 | `body_snapshot` | `jsonb` | 否 | — | 原交付输入快照，保留完整批量范围，不含密码或再验证令牌 |
| 8 | `state` | `character varying(32)` | 否 | — | 服务端维护的本表业务状态，不接受页面直接指定最终结论 |
| 9 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 本业务记录首次写入数据库的时间 |

**约束**

- `physical_delivery_actor_id_fkey`　`FOREIGN KEY (actor_id) REFERENCES iam.user_account(id)`
- `physical_delivery_actor_id_operation_id_key`　`UNIQUE (actor_id, operation_id)`
- `physical_delivery_pkey`　`PRIMARY KEY (id)`
- `physical_delivery_request_id_fkey`　`FOREIGN KEY (request_id) REFERENCES archive.borrow_request(id)`
- `physical_delivery_state_check`　`CHECK (((state)::text = ANY ((ARRAY['WAITING_APPROVAL'::character varying, 'DELIVERED'::character varying])::text[])))`

**索引**

- `CREATE UNIQUE INDEX physical_delivery_actor_id_operation_id_key ON archive.physical_delivery USING btree (actor_id, operation_id)`
- `CREATE UNIQUE INDEX physical_delivery_pkey ON archive.physical_delivery USING btree (id)`

### archive.physical_delivery_loan

交付操作与实际借出的不可改写关联；一次操作可交付多个盒件

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `delivery_id` | `uuid` | 否 | — | 实际交付命令标识，与借出关联表共同证明本次结果 |
| 2 | `loan_id` | `uuid` | 否 | — | 同一笔实际借出标识；续借和每轮归还沿用该标识 |

**约束**

- `physical_delivery_loan_delivery_id_fkey`　`FOREIGN KEY (delivery_id) REFERENCES archive.physical_delivery(id)`
- `physical_delivery_loan_loan_id_fkey`　`FOREIGN KEY (loan_id) REFERENCES archive.physical_loan(id)`
- `physical_delivery_loan_pkey`　`PRIMARY KEY (delivery_id, loan_id)`

**索引**

- `CREATE UNIQUE INDEX physical_delivery_loan_pkey ON archive.physical_delivery_loan USING btree (delivery_id, loan_id)`

**触发器**

- `CREATE TRIGGER delivery_scope_immutable BEFORE DELETE OR UPDATE ON archive.physical_delivery_loan FOR EACH ROW EXECUTE FUNCTION workflow.reject_rewrite()`

### archive.physical_item

独立盒或文件原件位置；电子载体不能生成虚构实物

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 不可复用的稳定业务标识 |
| 2 | `box_id` | `uuid` | 否 | — | 原件所属档案盒标识；并发操作先锁此盒 |
| 3 | `record_id` | `uuid` | 是 | — | 对应盒内文件标识；整盒原件为空 |
| 4 | `object_type` | `character varying(16)` | 否 | — | 实物单位：BOX为整盒，RECORD为单件原件 |
| 5 | `barcode` | `character varying(128)` | 否 | — | 服务端生成的唯一原件编号；不授予目录或使用权限 |
| 6 | `location` | `character varying(512)` | 否 | — | 原件实际库房、柜号及层位，仅向合法经办范围返回 |
| 7 | `quantity` | `integer` | 否 | `1` | 原件单位数量固定为1；整盒与盒内文件数分开计量 |
| 8 | `row_version` | `integer` | 否 | `1` | 并发版本，拒绝覆盖已发生的原件或借还变更 |
| 9 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 本业务记录首次写入数据库的时间 |

**约束**

- `physical_item_barcode_key`　`UNIQUE (barcode)`
- `physical_item_box_id_fkey`　`FOREIGN KEY (box_id) REFERENCES archive.box(id)`
- `physical_item_check`　`CHECK (((((object_type)::text = 'BOX'::text) AND (record_id IS NULL)) OR (((object_type)::text = 'RECORD'::text) AND (record_id IS NOT NULL))))`
- `physical_item_object_type_check`　`CHECK (((object_type)::text = ANY ((ARRAY['BOX'::character varying, 'RECORD'::character varying])::text[])))`
- `physical_item_pkey`　`PRIMARY KEY (id)`
- `physical_item_quantity_check`　`CHECK ((quantity = 1))`
- `physical_item_record_id_box_id_fkey`　`FOREIGN KEY (record_id, box_id) REFERENCES archive.record(id, box_id) DEFERRABLE INITIALLY DEFERRED`
- `physical_item_record_id_key`　`UNIQUE (record_id)`

**索引**

- `CREATE UNIQUE INDEX physical_item_barcode_key ON archive.physical_item USING btree (barcode)`
- `CREATE UNIQUE INDEX physical_item_pkey ON archive.physical_item USING btree (id)`
- `CREATE UNIQUE INDEX physical_item_record_id_key ON archive.physical_item USING btree (record_id)`
- `CREATE UNIQUE INDEX ux_physical_box ON archive.physical_item USING btree (box_id) WHERE ((object_type)::text = 'BOX'::text)`

### archive.physical_loan

实际交付才建立占用，逾期和归还待复核仍占用

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 不可复用的稳定业务标识 |
| 2 | `request_id` | `uuid` | 否 | — | 批准来源部门子单；续借通过范围关联沿用实际借出 |
| 3 | `current_request_id` | `uuid` | 否 | — | 当前借出期限所依据的最新有效初借或续借子单 |
| 4 | `physical_item_id` | `uuid` | 否 | — | 固定实际盒件原件标识，不以PDF或电子授权替代 |
| 5 | `box_id` | `uuid` | 否 | — | 原件所属档案盒标识；并发操作先锁此盒 |
| 6 | `borrower_id` | `uuid` | 否 | — | 实际借阅人账号标识；本人归还申请与续借均据此核验 |
| 7 | `delivered_by` | `uuid` | 是 | — | 核对实际交付的经办人，必须与借阅人不同 |
| 8 | `delivery_receipt_id` | `uuid` | 是 | — | 库外独立刷盘的交接记录意图凭证标识 |
| 9 | `actual_delivery_at` | `timestamp with time zone` | 是 | — | 已核验的实际交付时刻，原始累计借出期限从此起算 |
| 10 | `due_at` | `timestamp with time zone` | 否 | — | 固定公司日历计算的应还截止，逾期不会释放原件占用 |
| 11 | `actual_quantity` | `integer` | 否 | — | 本笔实际交出的盒或件数量，固定为1 |
| 12 | `condition` | `character varying(2000)` | 否 | — | 本次申报或交付时对数量、附件与完好情况的核对说明 |
| 13 | `state` | `character varying(16)` | 否 | `'IN_USE'::character varying` | 服务端维护的本表业务状态，不接受页面直接指定最终结论 |
| 14 | `returned_at` | `timestamp with time zone` | 是 | — | 完成实际实收核验的归还时刻；未完成实收为空 |
| 15 | `row_version` | `integer` | 否 | `1` | 并发版本，拒绝覆盖已发生的原件或借还变更 |
| 16 | `reserved_at` | `timestamp with time zone` | 是 | — | 新流程的末级批准及占用起点；空值沿用旧流程 |
| 17 | `pickup_by` | `uuid` | 是 | — | 同一次实际交付中先确认的经办人 |
| 18 | `pickup_role` | `character varying(16)` | 是 | — | 先确认人本次承担的档案员或档案超级管理员职责 |
| 19 | `pickup_at` | `timestamp with time zone` | 是 | — | 先确认人登记的实际交付时刻，第二人须确认同一记录 |

**约束**

- `physical_loan_actual_quantity_check`　`CHECK ((actual_quantity = 1))`
- `physical_loan_borrower_id_fkey`　`FOREIGN KEY (borrower_id) REFERENCES iam.user_account(id)`
- `physical_loan_box_id_fkey`　`FOREIGN KEY (box_id) REFERENCES archive.box(id)`
- `physical_loan_check`　`CHECK ((due_at > actual_delivery_at))`
- `physical_loan_check1`　`CHECK (((((state)::text = 'IN_USE'::text) AND (returned_at IS NULL)) OR (((state)::text = 'RETURNED'::text) AND (returned_at >= actual_delivery_at))))`
- `physical_loan_current_request_id_fkey`　`FOREIGN KEY (current_request_id) REFERENCES archive.borrow_request(id)`
- `physical_loan_delivered_by_fkey`　`FOREIGN KEY (delivered_by) REFERENCES iam.user_account(id)`
- `physical_loan_physical_item_id_fkey`　`FOREIGN KEY (physical_item_id) REFERENCES archive.physical_item(id)`
- `physical_loan_pickup_by_fkey`　`FOREIGN KEY (pickup_by) REFERENCES iam.user_account(id)`
- `physical_loan_pickup_role_check`　`CHECK (((pickup_role)::text = ANY ((ARRAY['ARCHIVIST'::character varying, 'ARCHIVE_ADMIN'::character varying])::text[])))`
- `physical_loan_pkey`　`PRIMARY KEY (id)`
- `physical_loan_request_id_fkey`　`FOREIGN KEY (request_id) REFERENCES archive.borrow_request(id)`
- `physical_loan_state_check`　`CHECK (((state)::text = ANY ((ARRAY['IN_USE'::character varying, 'RETURNED'::character varying])::text[])))`

**索引**

- `CREATE INDEX ix_physical_active_box ON archive.physical_loan USING btree (box_id, physical_item_id) WHERE ((state)::text = 'IN_USE'::text)`
- `CREATE INDEX ix_physical_actor ON archive.physical_loan USING btree (borrower_id, due_at, id)`
- `CREATE INDEX ix_physical_due ON archive.physical_loan USING btree (due_at, id) WHERE ((state)::text = 'IN_USE'::text)`
- `CREATE UNIQUE INDEX physical_loan_pkey ON archive.physical_loan USING btree (id)`
- `CREATE UNIQUE INDEX ux_active_physical_item ON archive.physical_loan USING btree (physical_item_id) WHERE ((state)::text = 'IN_USE'::text)`

### archive.physical_notice

纸质到期与逾期站内事项，通知不改变占用和截止时间

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 不可复用的稳定业务标识 |
| 2 | `loan_id` | `uuid` | 否 | — | 同一笔实际借出标识；续借和每轮归还沿用该标识 |
| 3 | `user_id` | `uuid` | 否 | — | 站内事项的明确接收人，不向其他员工开放 |
| 4 | `kind` | `character varying(32)` | 否 | — | 到期、逾期、归还待办或复核结果事项类型 |
| 5 | `deadline` | `timestamp with time zone` | 否 | — | 此事项固定对应的应还截止，续借后旧截止事项失效 |
| 6 | `notice_day` | `date` | 否 | — | 按上海日期计算的本轮通知去重日期 |
| 7 | `state` | `character varying(16)` | 否 | `'UNREAD'::character varying` | 服务端维护的本表业务状态，不接受页面直接指定最终结论 |
| 8 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 本业务记录首次写入数据库的时间 |

**约束**

- `physical_notice_loan_id_fkey`　`FOREIGN KEY (loan_id) REFERENCES archive.physical_loan(id)`
- `physical_notice_loan_id_user_id_kind_deadline_notice_day_key`　`UNIQUE (loan_id, user_id, kind, deadline, notice_day)`
- `physical_notice_pkey`　`PRIMARY KEY (id)`
- `physical_notice_state_check`　`CHECK (((state)::text = ANY ((ARRAY['UNREAD'::character varying, 'READ'::character varying, 'CANCELLED'::character varying])::text[])))`
- `physical_notice_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE INDEX ix_physical_notice_person ON archive.physical_notice USING btree (user_id, state, created_at DESC)`
- `CREATE UNIQUE INDEX physical_notice_loan_id_user_id_kind_deadline_notice_day_key ON archive.physical_notice USING btree (loan_id, user_id, kind, deadline, notice_day)`
- `CREATE UNIQUE INDEX physical_notice_pkey ON archive.physical_notice USING btree (id)`

**触发器**

- `CREATE TRIGGER physical_notification AFTER INSERT OR UPDATE OF state ON archive.physical_notice FOR EACH ROW EXECUTE FUNCTION ops.reminder_notification()`

### archive.physical_return

每轮归还申报与实物复核，异常不释放占用

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 不可复用的稳定业务标识 |
| 2 | `loan_id` | `uuid` | 否 | — | 同一笔实际借出标识；续借和每轮归还沿用该标识 |
| 3 | `reported_quantity` | `integer` | 否 | — | 借阅人申报交回的盒或件数，0或1，不代表已经实收 |
| 4 | `condition` | `character varying(2000)` | 否 | — | 本次申报或交付时对数量、附件与完好情况的核对说明 |
| 5 | `note` | `character varying(2000)` | 是 | — | 借阅人可选的归还补充说明 |
| 6 | `state` | `character varying(16)` | 否 | `'PENDING'::character varying` | 服务端维护的本表业务状态，不接受页面直接指定最终结论 |
| 7 | `submitted_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 本轮归还声明提交时间，不能代替实际收到时间 |
| 8 | `reviewed_by` | `uuid` | 是 | — | 本轮实际实收复核的档案超级管理员，必须与借阅人不同 |
| 9 | `receipt_id` | `uuid` | 是 | — | 本轮实收核验或异常记录的库外意图凭证 |
| 10 | `actual_received_at` | `timestamp with time zone` | 是 | — | 经办人核验的实际收到时刻，不得早于借出或晚于当前时刻 |
| 11 | `received_quantity` | `integer` | 是 | — | 复核实际收到的盒或件数；确认归还时必须为1 |
| 12 | `review_condition` | `character varying(2000)` | 是 | — | 实收数量、附件、完好或异常情况的实际复核说明 |
| 13 | `reviewed_at` | `timestamp with time zone` | 是 | — | 本轮实收复核记录提交到数据库的时间 |
| 14 | `workflow_instance_id` | `uuid` | 是 | — | 新流程归还审批，空值为旧流程直接实收 |
| 15 | `registered_by` | `uuid` | 是 | — | 归还获批后登记交接的档案所属部门档案员 |
| 16 | `registration` | `jsonb` | 是 | — | 实际收回或未取件的登记内容，由另一位档案超级管理员确认 |
| 17 | `departure_id` | `uuid` | 是 | — | 由档案员代报时绑定原借阅人的离职档案 |
| 18 | `recorded_by` | `uuid` | 是 | — | 离职归还的实际登记人，普通本人归还为空 |

**约束**

- `departure_return_receipt_matches`　`CHECK (((departure_id IS NULL) OR (((state)::text = ANY ((ARRAY['PENDING'::character varying, 'EXCEPTION'::character varying])::text[])) AND (reviewed_at IS NULL)) OR COALESCE(((reviewed_at IS NOT NULL) AND (registered_by IS NOT NULL) AND (reviewed_by <> registered_by) AND (workflow_instance_id IS NOT NULL) AND ((registration ->> 'result'::text) = CASE state     WHEN 'CONFIRMED'::text THEN 'CONFIRM'::text     ELSE 'EXCEPTION'::text END) AND (((registration ->> 'actualReceivedAt'::text))::timestamp with time zone = actual_received_at) AND (((registration ->> 'actualQuantity'::text))::integer = received_quantity) AND ((registration ->> 'condition'::text) = (review_condition)::text)), false)))`
- `physical_return_check`　`CHECK (((departure_id IS NULL) = (recorded_by IS NULL)))`
- `physical_return_departure_id_fkey`　`FOREIGN KEY (departure_id) REFERENCES iam.employee_departure(id)`
- `physical_return_loan_id_fkey`　`FOREIGN KEY (loan_id) REFERENCES archive.physical_loan(id)`
- `physical_return_pkey`　`PRIMARY KEY (id)`
- `physical_return_received_quantity_check`　`CHECK (((received_quantity >= 0) AND (received_quantity <= 1)))`
- `physical_return_recorded_by_fkey`　`FOREIGN KEY (recorded_by) REFERENCES iam.user_account(id)`
- `physical_return_registered_by_fkey`　`FOREIGN KEY (registered_by) REFERENCES iam.user_account(id)`
- `physical_return_reported_quantity_check`　`CHECK (((reported_quantity >= 0) AND (reported_quantity <= 1)))`
- `physical_return_reviewed_by_fkey`　`FOREIGN KEY (reviewed_by) REFERENCES iam.user_account(id)`
- `physical_return_state_check`　`CHECK (((state)::text = ANY ((ARRAY['PENDING'::character varying, 'CONFIRMED'::character varying, 'EXCEPTION'::character varying])::text[])))`
- `physical_return_workflow_instance_id_fkey`　`FOREIGN KEY (workflow_instance_id) REFERENCES workflow.instance(id)`
- `physical_return_workflow_instance_id_key`　`UNIQUE (workflow_instance_id)`

**索引**

- `CREATE UNIQUE INDEX physical_return_pkey ON archive.physical_return USING btree (id)`
- `CREATE UNIQUE INDEX physical_return_workflow_instance_id_key ON archive.physical_return USING btree (workflow_instance_id)`
- `CREATE UNIQUE INDEX ux_pending_physical_return ON archive.physical_return USING btree (loan_id) WHERE ((state)::text = 'PENDING'::text)`

### archive.print_feedback

浏览器声明的打印过程反馈，不能当作可核验的设备出纸事实

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定内部标识 |
| 2 | `usage_id` | `uuid` | 否 | — | 所属副本任务 |
| 3 | `operator_id` | `uuid` | 否 | — | 实际反馈人 |
| 4 | `operation_id` | `uuid` | 否 | — | 客户端重试复用的操作号 |
| 5 | `feedback` | `character varying(32)` | 否 | — | 已提交客户端、失败或未知 |
| 6 | `source` | `character varying(32)` | 否 | `'BROWSER_CLAIM'::character varying` | 不可冒充设备证明的浏览器声明来源 |
| 7 | `submitted_at` | `timestamp with time zone` | 是 | — | 客户端声明提交时刻 |
| 8 | `recorded_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 服务器记录反馈时刻 |
| 9 | `evidence_ref` | `character varying(256)` | 是 | — | 未验证的客户端证据引用 |
| 10 | `client_job_ref` | `character varying(128)` | 是 | — | 客户端打印关联标识 |
| 11 | `request_digest` | `character varying(64)` | 否 | — | 不含凭据秘密的冻结输入摘要 |

**约束**

- `print_feedback_feedback_check`　`CHECK (((feedback)::text = ANY ((ARRAY['SUBMITTED'::character varying, 'CLIENT_FAILED'::character varying, 'UNKNOWN'::character varying])::text[])))`
- `print_feedback_operator_id_fkey`　`FOREIGN KEY (operator_id) REFERENCES iam.user_account(id)`
- `print_feedback_pkey`　`PRIMARY KEY (id)`
- `print_feedback_source_check`　`CHECK (((source)::text = 'BROWSER_CLAIM'::text))`
- `print_feedback_usage_id_fkey`　`FOREIGN KEY (usage_id) REFERENCES archive.export_request(id)`
- `print_feedback_usage_id_operation_id_key`　`UNIQUE (usage_id, operation_id)`

**索引**

- `CREATE UNIQUE INDEX print_feedback_pkey ON archive.print_feedback USING btree (id)`
- `CREATE UNIQUE INDEX print_feedback_usage_id_operation_id_key ON archive.print_feedback USING btree (usage_id, operation_id)`

**触发器**

- `CREATE TRIGGER print_feedback_immutable BEFORE DELETE OR UPDATE ON archive.print_feedback FOR EACH ROW EXECUTE FUNCTION workflow.reject_rewrite()`

### archive.quality_check

获权人员完成逐页人工检查后的责任确认，独立于病毒检测与最终复核

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 人工质量确认标识 |
| 2 | `object_type` | `character varying(16)` | 否 | — | 档案盒或文件类型 |
| 3 | `object_id` | `uuid` | 否 | — | 质量检查所属业务对象 |
| 4 | `revision_id` | `uuid` | 否 | — | 固定受检目录修订 |
| 5 | `pdf_version_id` | `uuid` | 是 | — | 固定受检PDF版本，盒确认时为空 |
| 6 | `checked_by` | `uuid` | 否 | — | 真实人工检查责任人 |
| 7 | `checked_page_count` | `integer` | 否 | — | 本次人工确认已逐页核验的页数 |
| 8 | `result` | `character varying(16)` | 否 | — | 人工明确确认结果 |
| 9 | `notes` | `character varying(2000)` | 否 | — | 清晰度页序完整性等人工检查结论 |
| 10 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 检查责任确认时刻 |

**约束**

- `quality_check_checked_by_fkey`　`FOREIGN KEY (checked_by) REFERENCES iam.user_account(id)`
- `quality_check_checked_page_count_check`　`CHECK ((checked_page_count >= 0))`
- `quality_check_object_type_check`　`CHECK (((object_type)::text = ANY ((ARRAY['BOX'::character varying, 'RECORD'::character varying])::text[])))`
- `quality_check_pdf_version_id_fkey`　`FOREIGN KEY (pdf_version_id) REFERENCES archive.pdf_version(id)`
- `quality_check_pkey`　`PRIMARY KEY (id)`
- `quality_check_result_check`　`CHECK (((result)::text = 'PASS'::text))`

**索引**

- `CREATE UNIQUE INDEX quality_check_pkey ON archive.quality_check USING btree (id)`

**触发器**

- `CREATE TRIGGER quality_immutable BEFORE DELETE OR UPDATE ON archive.quality_check FOR EACH ROW EXECUTE FUNCTION workflow.reject_rewrite()`

### archive.record

独立稳定文件号、所属盒及当前批准版本指针

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `file_no` | `character varying(64)` | 否 | — | 公司唯一独立文件号 |
| 3 | `box_id` | `uuid` | 否 | — | 所属档案盒 |
| 4 | `item_no` | `integer` | 否 | — | 同盒不复用件号 |
| 5 | `department_id` | `uuid` | 否 | — | 所属部门 |
| 6 | `classification` | `character varying(16)` | 否 | — | 一般重要或核心保密等级 |
| 7 | `category_code` | `character varying(64)` | 否 | — | 六类档案业务类别 |
| 8 | `carrier_type` | `character varying(16)` | 否 | — | 电子纸质或混合载体 |
| 9 | `title` | `character varying(512)` | 否 | — | 受控完整题名 |
| 10 | `safe_title` | `character varying(512)` | 是 | — | 需另经批准的安全题名 |
| 11 | `keywords` | `text[]` | 否 | — | 获权检索关键词 |
| 12 | `abstract` | `text` | 是 | — | 受控摘要 |
| 13 | `owner_id` | `uuid` | 否 | — | 业务责任人 |
| 14 | `archive_date` | `date` | 否 | — | 原始实际存档日期 |
| 15 | `retention_code` | `character varying(2)` | 否 | — | 保管年限或永久代码 |
| 16 | `expiry_date` | `date` | 是 | — | 按日历年计算的保管到期日 |
| 17 | `formed_date` | `date` | 是 | — | 原始形成日期 |
| 18 | `notes` | `text` | 是 | — | 受控目录备注 |
| 19 | `template_version_id` | `uuid` | 否 | — | 固定模板版本 |
| 20 | `extension_values` | `jsonb` | 否 | `'{}'::jsonb` | 按模板校验的扩展值 |
| 21 | `current_revision_id` | `uuid` | 是 | — | 当前已发布目录修订 |
| 22 | `current_pdf_version_id` | `uuid` | 是 | — | 当前已发布PDF版本 |
| 23 | `candidate_revision_id` | `uuid` | 是 | — | 本轮待审目录修订 |
| 24 | `state` | `character varying(32)` | 否 | `'DRAFT'::character varying` | 当前受控业务状态 |
| 25 | `row_version` | `integer` | 否 | `1` | 并发记录版本 |
| 26 | `created_by` | `uuid` | 否 | — | 实际创建人 |
| 27 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻 |
| 28 | `updated_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 最近更新时刻 |
| 29 | `checklist_id` | `uuid` | 是 | — | 来源电子清单；序号沿用item_no，日期沿用formed_date，纸质份数沿用extension_values.copyCount |
| 30 | `electronic_version_id` | `uuid` | 是 | — | 当前清单电子文件版本；仅草稿可替换，旧原件和PDF历史保留 |

**约束**

- `record_box_id_department_id_classification_fkey`　`FOREIGN KEY (box_id, department_id, classification) REFERENCES archive.box(id, department_id, classification) DEFERRABLE INITIALLY DEFERRED`
- `record_box_id_item_no_key`　`UNIQUE (box_id, item_no)`
- `record_carrier_type_check`　`CHECK (((carrier_type)::text = ANY ((ARRAY['ELECTRONIC'::character varying, 'PAPER'::character varying, 'MIXED'::character varying])::text[])))`
- `record_category_code_check`　`CHECK (((category_code)::text = ANY ((ARRAY['COMMON'::character varying, 'ADMIN'::character varying, 'SALES_CONTRACT'::character varying, 'PURCHASE_CONTRACT'::character varying, 'PROJECT_CONTRACT'::character varying, 'QUALITY'::character varying, 'WORK_RECORD'::character varying])::text[])))`
- `record_check`　`CHECK ((((retention_code)::text = 'YJ'::text) = (expiry_date IS NULL)))`
- `record_checklist_id_fkey`　`FOREIGN KEY (checklist_id) REFERENCES archive.electronic_checklist(id)`
- `record_created_by_fkey`　`FOREIGN KEY (created_by) REFERENCES iam.user_account(id)`
- `record_electronic_version_id_fkey`　`FOREIGN KEY (electronic_version_id) REFERENCES archive.electronic_version(id)`
- `record_file_no_key`　`UNIQUE (file_no)`
- `record_id_box_id_key`　`UNIQUE (id, box_id)`
- `record_id_candidate_revision_id_fkey`　`FOREIGN KEY (id, candidate_revision_id) REFERENCES archive.record_revision(record_id, id)`
- `record_id_current_pdf_version_id_fkey`　`FOREIGN KEY (id, current_pdf_version_id) REFERENCES archive.pdf_version(record_id, id)`
- `record_id_current_revision_id_fkey`　`FOREIGN KEY (id, current_revision_id) REFERENCES archive.record_revision(record_id, id)`
- `record_item_no_check`　`CHECK ((item_no > 0))`
- `record_keywords_check`　`CHECK (((cardinality(keywords) >= 1) AND (cardinality(keywords) <= 20)))`
- `record_owner_id_fkey`　`FOREIGN KEY (owner_id) REFERENCES iam.user_account(id)`
- `record_pkey`　`PRIMARY KEY (id)`
- `record_retention_code_check`　`CHECK (((retention_code)::text = ANY ((ARRAY['05'::character varying, '10'::character varying, '30'::character varying, 'YJ'::character varying])::text[])))`
- `record_state_check`　`CHECK (((state)::text = ANY ((ARRAY['DRAFT'::character varying, 'PENDING_REVIEW'::character varying, 'PUBLISHED'::character varying, 'WITHDRAWN'::character varying])::text[])))`
- `record_template_version_id_fkey`　`FOREIGN KEY (template_version_id) REFERENCES archive.directory_template(id)`

**索引**

- `CREATE INDEX ix_archive_record_box ON archive.record USING btree (box_id, state, id)`
- `CREATE INDEX ix_archive_record_checklist ON archive.record USING btree (checklist_id, item_no)`
- `CREATE INDEX ix_archive_record_scope ON archive.record USING btree (department_id, state, created_at DESC, id)`
- `CREATE INDEX ix_archive_retention_record ON archive.record USING btree (expiry_date, id) WHERE (((state)::text = 'PUBLISHED'::text) AND (expiry_date IS NOT NULL))`
- `CREATE UNIQUE INDEX record_box_id_item_no_key ON archive.record USING btree (box_id, item_no)`
- `CREATE UNIQUE INDEX record_file_no_key ON archive.record USING btree (file_no)`
- `CREATE UNIQUE INDEX record_id_box_id_key ON archive.record USING btree (id, box_id)`
- `CREATE UNIQUE INDEX record_pkey ON archive.record USING btree (id)`

**触发器**

- `CREATE TRIGGER record_number_reservation BEFORE INSERT OR UPDATE OF file_no, box_id, item_no ON archive.record FOR EACH ROW EXECUTE FUNCTION archive.reserve_catalog_identity()`

### archive.record_revision

不可覆盖的文件目录与固定PDF版本快照

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `record_id` | `uuid` | 否 | — | 独立业务文件 |
| 3 | `revision_no` | `integer` | 否 | — | 目录修订序号 |
| 4 | `pdf_version_id` | `uuid` | 是 | — | 固定批准PDF版本 |
| 5 | `metadata_snapshot` | `jsonb` | 否 | — | 不可变完整目录快照 |
| 6 | `template_version_id` | `uuid` | 否 | — | 固定模板版本 |
| 7 | `review_instance_id` | `uuid` | 是 | — | 关联归档复核流程 |
| 8 | `created_by` | `uuid` | 否 | — | 实际创建人 |
| 9 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻 |

**约束**

- `record_revision_created_by_fkey`　`FOREIGN KEY (created_by) REFERENCES iam.user_account(id)`
- `record_revision_pkey`　`PRIMARY KEY (id)`
- `record_revision_record_id_fkey`　`FOREIGN KEY (record_id) REFERENCES archive.record(id)`
- `record_revision_record_id_id_key`　`UNIQUE (record_id, id)`
- `record_revision_record_id_id_pdf_version_id_key`　`UNIQUE (record_id, id, pdf_version_id)`
- `record_revision_record_id_pdf_version_id_fkey`　`FOREIGN KEY (record_id, pdf_version_id) REFERENCES archive.pdf_version(record_id, id)`
- `record_revision_record_id_revision_no_key`　`UNIQUE (record_id, revision_no)`
- `record_revision_review_instance_id_fkey`　`FOREIGN KEY (review_instance_id) REFERENCES workflow.instance(id)`
- `record_revision_template_version_id_fkey`　`FOREIGN KEY (template_version_id) REFERENCES archive.directory_template(id)`

**索引**

- `CREATE INDEX audit_record_review_scope ON archive.record_revision USING btree (review_instance_id) WHERE (review_instance_id IS NOT NULL)`
- `CREATE UNIQUE INDEX record_revision_pkey ON archive.record_revision USING btree (id)`
- `CREATE UNIQUE INDEX record_revision_record_id_id_key ON archive.record_revision USING btree (record_id, id)`
- `CREATE UNIQUE INDEX record_revision_record_id_id_pdf_version_id_key ON archive.record_revision USING btree (record_id, id, pdf_version_id)`
- `CREATE UNIQUE INDEX record_revision_record_id_revision_no_key ON archive.record_revision USING btree (record_id, revision_no)`

**触发器**

- `CREATE TRIGGER record_revision_immutable BEFORE DELETE OR UPDATE ON archive.record_revision FOR EACH ROW EXECUTE FUNCTION workflow.reject_rewrite()`

### archive.request_item

电子借阅中固定文件、目录修订、PDF和动作的不可扩大清单

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `batch_id` | `uuid` | 否 | — | 原借阅父批次 |
| 3 | `request_id` | `uuid` | 否 | — | 所属部门借阅子单 |
| 4 | `record_id` | `uuid` | 否 | — | 独立业务文件 |
| 5 | `record_revision_id` | `uuid` | 否 | — | 固定文件目录修订 |
| 6 | `pdf_version_id` | `uuid` | 否 | — | 固定批准PDF版本 |
| 7 | `action` | `character varying(16)` | 否 | — | 独立使用动作 |
| 8 | `classification_snapshot` | `character varying(16)` | 否 | — | 送审等级快照 |
| 9 | `renewed_grant_id` | `uuid` | 是 | — | 续借送审冻结的原借阅授权，不能从其他批准来源替换 |
| 10 | `approved_pages` | `integer[]` | 是 | — | 送审冻结的打印页码，默认完整PDF全部页；非打印为空 |
| 11 | `copies` | `integer` | 是 | — | 送审冻结的累计打印份数上限，非打印为空 |

**约束**

- `request_item_action_check`　`CHECK (((action)::text = ANY ((ARRAY['VIEW'::character varying, 'DOWNLOAD'::character varying, 'PRINT'::character varying])::text[])))`
- `request_item_batch_id_fkey`　`FOREIGN KEY (batch_id) REFERENCES archive.borrow_batch(id)`
- `request_item_pkey`　`PRIMARY KEY (id)`
- `request_item_record_id_fkey`　`FOREIGN KEY (record_id) REFERENCES archive.record(id)`
- `request_item_record_id_record_revision_id_pdf_version_id_fkey`　`FOREIGN KEY (record_id, record_revision_id, pdf_version_id) REFERENCES archive.record_revision(record_id, id, pdf_version_id)`
- `request_item_renewed_grant_id_fkey`　`FOREIGN KEY (renewed_grant_id) REFERENCES archive.access_grant(id)`
- `request_item_request_id_fkey`　`FOREIGN KEY (request_id) REFERENCES archive.borrow_request(id)`
- `request_item_request_id_record_revision_id_action_key`　`UNIQUE (request_id, record_revision_id, action)`

**索引**

- `CREATE UNIQUE INDEX request_item_pkey ON archive.request_item USING btree (id)`
- `CREATE UNIQUE INDEX request_item_request_id_record_revision_id_action_key ON archive.request_item USING btree (request_id, record_revision_id, action)`

### archive.sample_search_access

演示档案的限定账号检索，不生成正文查看、下载、打印或实物借出授权

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `record_id` | `uuid` | 否 | — | 档案记录标识 |
| 2 | `revision_id` | `uuid` | 否 | — | 修订记录标识 |
| 3 | `user_id` | `uuid` | 否 | — | 账号标识 |
| 4 | `valid_until` | `timestamp with time zone` | 否 | — | 有效截止时间 |
| 5 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时间 |

**约束**

- `sample_search_access_pkey`　`PRIMARY KEY (record_id, user_id)`
- `sample_search_access_record_id_revision_id_fkey`　`FOREIGN KEY (record_id, revision_id) REFERENCES archive.record_revision(record_id, id)`
- `sample_search_access_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX sample_search_access_pkey ON archive.sample_search_access USING btree (record_id, user_id)`

### archive.scan_batch

固定部门和设备的扫描批次，实体归还与电子质检分别记录

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定内部标识 |
| 2 | `department_id` | `uuid` | 否 | — | 获准所属部门 |
| 3 | `device_id` | `uuid` | 否 | — | 固定接收设备 |
| 4 | `external_key` | `character varying(128)` | 否 | — | 设备稳定批次键 |
| 5 | `request_digest` | `character(64)` | 否 | — | 非秘密输入规范摘要 |
| 6 | `expected_count` | `integer` | 否 | — | 预期文件件数 |
| 7 | `expected_pages` | `integer` | 否 | — | 预期页数 |
| 8 | `state` | `character varying(24)` | 否 | `'OPEN'::character varying` | 受控业务状态 |
| 9 | `paused` | `boolean` | 否 | `false` | 异常暂停标志 |
| 10 | `originals_state` | `character varying(16)` | 否 | `'STORED'::character varying` | 原件保管归还状态 |
| 11 | `special_approved` | `boolean` | 否 | `false` | 特殊作业是否获独立批准 |
| 12 | `cleanup_approved` | `boolean` | 否 | `false` | 暂存清理是否获独立批准 |
| 13 | `row_version` | `integer` | 否 | `1` | 并发修改版本 |
| 14 | `created_by` | `uuid` | 否 | — | 实际登记员工 |
| 15 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 登记时刻 |

**约束**

- `scan_batch_created_by_fkey`　`FOREIGN KEY (created_by) REFERENCES iam.user_account(id)`
- `scan_batch_department_id_fkey`　`FOREIGN KEY (department_id) REFERENCES iam.department(id)`
- `scan_batch_device_id_external_key_key`　`UNIQUE (device_id, external_key)`
- `scan_batch_device_id_fkey`　`FOREIGN KEY (device_id) REFERENCES archive.scan_device(id)`
- `scan_batch_expected_count_check`　`CHECK (((expected_count >= 1) AND (expected_count <= 50)))`
- `scan_batch_expected_pages_check`　`CHECK (((expected_pages >= 1) AND (expected_pages <= 500000)))`
- `scan_batch_originals_state_check`　`CHECK (((originals_state)::text = ANY ((ARRAY['STORED'::character varying, 'OUT'::character varying, 'RETURNED'::character varying])::text[])))`
- `scan_batch_pkey`　`PRIMARY KEY (id)`
- `scan_batch_state_check`　`CHECK (((state)::text = ANY ((ARRAY['OPEN'::character varying, 'RECEIVING'::character varying, 'QUALITY_REVIEW'::character varying, 'READY'::character varying, 'CLOSED'::character varying])::text[])))`

**索引**

- `CREATE INDEX ix_scan_department ON archive.scan_batch USING btree (department_id, created_at DESC, id)`
- `CREATE INDEX ix_scan_unreturned ON archive.scan_batch USING btree (created_at, id) WHERE ((originals_state)::text = 'OUT'::text)`
- `CREATE UNIQUE INDEX scan_batch_device_id_external_key_key ON archive.scan_batch USING btree (device_id, external_key)`
- `CREATE UNIQUE INDEX scan_batch_pkey ON archive.scan_batch USING btree (id)`

**触发器**

- `CREATE TRIGGER scan_batch_identity BEFORE DELETE OR UPDATE ON archive.scan_batch FOR EACH ROW EXECUTE FUNCTION archive.guard_scan_batch_identity()`

### archive.scan_device

设备批准范围和受控暂存登记，现场出口须由 IT 核验

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定内部标识 |
| 2 | `service_identity_id` | `uuid` | 否 | — | 专用扫描服务身份 |
| 3 | `department_id` | `uuid` | 否 | — | 获准所属部门 |
| 4 | `name` | `character varying(128)` | 否 | — | 设备显示名称 |
| 5 | `software` | `character varying(256)` | 否 | — | 设备软件版本摘要 |
| 6 | `staging_location` | `character varying(512)` | 否 | — | 受控暂存位置登记 |
| 7 | `allowed_output_notes` | `text` | 否 | — | 批准输出渠道及现场检查说明 |
| 8 | `state` | `character varying(16)` | 否 | `'ACTIVE'::character varying` | 受控业务状态 |
| 9 | `row_version` | `integer` | 否 | `1` | 并发修改版本 |
| 10 | `created_by` | `uuid` | 否 | — | 实际登记员工 |
| 11 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 登记时刻 |

**约束**

- `scan_device_created_by_fkey`　`FOREIGN KEY (created_by) REFERENCES iam.user_account(id)`
- `scan_device_department_id_fkey`　`FOREIGN KEY (department_id) REFERENCES iam.department(id)`
- `scan_device_pkey`　`PRIMARY KEY (id)`
- `scan_device_service_identity_id_fkey`　`FOREIGN KEY (service_identity_id) REFERENCES iam.service_identity(id)`
- `scan_device_service_identity_id_key`　`UNIQUE (service_identity_id)`
- `scan_device_state_check`　`CHECK (((state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))`

**索引**

- `CREATE UNIQUE INDEX scan_device_pkey ON archive.scan_device USING btree (id)`
- `CREATE UNIQUE INDEX scan_device_service_identity_id_key ON archive.scan_device USING btree (service_identity_id)`

### archive.scan_event

不可变原件交接、特殊批准、返工、暂停与暂存清理历史

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定内部标识 |
| 2 | `batch_id` | `uuid` | 否 | — | 所属固定批次 |
| 3 | `item_id` | `uuid` | 是 | — | 固定扫描明细 |
| 4 | `event_type` | `character varying(32)` | 否 | — | 交接或处理事件类型 |
| 5 | `actor_id` | `uuid` | 是 | — | 实际操作员工 |
| 6 | `actor_service_id` | `uuid` | 是 | — | 实际扫描专用身份 |
| 7 | `details` | `jsonb` | 否 | — | 本次不可变处理证据摘要 |
| 8 | `occurred_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 事件发生时刻 |

**约束**

- `scan_event_actor_id_fkey`　`FOREIGN KEY (actor_id) REFERENCES iam.user_account(id)`
- `scan_event_actor_service_id_fkey`　`FOREIGN KEY (actor_service_id) REFERENCES iam.service_identity(id)`
- `scan_event_batch_id_fkey`　`FOREIGN KEY (batch_id) REFERENCES archive.scan_batch(id)`
- `scan_event_check`　`CHECK (((((actor_id IS NOT NULL))::integer + ((actor_service_id IS NOT NULL))::integer) = 1))`
- `scan_event_item_id_fkey`　`FOREIGN KEY (item_id) REFERENCES archive.scan_item(id)`
- `scan_event_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE INDEX ix_scan_events ON archive.scan_event USING btree (batch_id, occurred_at, id)`
- `CREATE UNIQUE INDEX scan_event_pkey ON archive.scan_event USING btree (id)`

**触发器**

- `CREATE TRIGGER scan_event_immutable BEFORE DELETE OR UPDATE ON archive.scan_event FOR EACH ROW EXECUTE FUNCTION archive.intake_history_immutable()`

### archive.scan_item

逐件原件状态、返工轮次及固定 PDF 候选

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定内部标识 |
| 2 | `batch_id` | `uuid` | 否 | — | 所属固定批次 |
| 3 | `record_id` | `uuid` | 否 | — | 绑定档案文件 |
| 4 | `expected_pages` | `integer` | 否 | — | 预期页数 |
| 5 | `source_condition` | `text` | 否 | — | 原件破损折页印章等情况 |
| 6 | `attachments` | `text` | 否 | — | 附件及来源核对说明 |
| 7 | `special_handling` | `boolean` | 否 | `false` | 是否需要特殊作业批准 |
| 8 | `state` | `character varying(24)` | 否 | `'WAITING'::character varying` | 受控业务状态 |
| 9 | `generation` | `integer` | 否 | `1` | 返工接收轮次 |
| 10 | `pdf_version_id` | `uuid` | 是 | — | 本轮固定 PDF 版本 |
| 11 | `received_pages` | `integer` | 是 | — | 隔离解析实测页数 |
| 12 | `quality_check_id` | `uuid` | 是 | — | 正式归档可引用的人工检查记录 |
| 13 | `row_version` | `integer` | 否 | `1` | 并发修改版本 |

**约束**

- `scan_item_batch_id_fkey`　`FOREIGN KEY (batch_id) REFERENCES archive.scan_batch(id)`
- `scan_item_batch_id_record_id_key`　`UNIQUE (batch_id, record_id)`
- `scan_item_expected_pages_check`　`CHECK (((expected_pages >= 1) AND (expected_pages <= 10000)))`
- `scan_item_pdf_version_id_fkey`　`FOREIGN KEY (pdf_version_id) REFERENCES archive.pdf_version(id)`
- `scan_item_pkey`　`PRIMARY KEY (id)`
- `scan_item_quality_check_id_fkey`　`FOREIGN KEY (quality_check_id) REFERENCES archive.quality_check(id)`
- `scan_item_record_id_fkey`　`FOREIGN KEY (record_id) REFERENCES archive.record(id)`
- `scan_item_state_check`　`CHECK (((state)::text = ANY ((ARRAY['WAITING'::character varying, 'RECEIVED'::character varying, 'REWORK'::character varying, 'PASSED'::character varying])::text[])))`

**索引**

- `CREATE INDEX ix_scan_items ON archive.scan_item USING btree (batch_id, id)`
- `CREATE UNIQUE INDEX scan_item_batch_id_record_id_key ON archive.scan_item USING btree (batch_id, record_id)`
- `CREATE UNIQUE INDEX scan_item_pkey ON archive.scan_item USING btree (id)`
- `CREATE UNIQUE INDEX ux_scan_live_record ON archive.scan_item USING btree (record_id) WHERE ((state)::text <> 'PASSED'::text)`

### archive.scan_receipt

专用服务的稳定业务回执，重传不重复挂接或发布

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定内部标识 |
| 2 | `service_identity_id` | `uuid` | 否 | — | 专用扫描服务身份 |
| 3 | `event_id` | `uuid` | 否 | — | 服务业务事件去重标识 |
| 4 | `batch_id` | `uuid` | 否 | — | 所属固定批次 |
| 5 | `item_id` | `uuid` | 否 | — | 固定扫描明细 |
| 6 | `upload_session_id` | `uuid` | 否 | — | 固定上传会话 |
| 7 | `receipt_key` | `character varying(128)` | 否 | — | 设备持久化回执键 |
| 8 | `request_digest` | `character(64)` | 否 | — | 非秘密输入规范摘要 |
| 9 | `pdf_version_id` | `uuid` | 否 | — | 本轮固定 PDF 版本 |
| 10 | `received_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 接收确认时刻 |

**约束**

- `scan_receipt_batch_id_fkey`　`FOREIGN KEY (batch_id) REFERENCES archive.scan_batch(id)`
- `scan_receipt_item_id_fkey`　`FOREIGN KEY (item_id) REFERENCES archive.scan_item(id)`
- `scan_receipt_pdf_version_id_fkey`　`FOREIGN KEY (pdf_version_id) REFERENCES archive.pdf_version(id)`
- `scan_receipt_pkey`　`PRIMARY KEY (id)`
- `scan_receipt_service_identity_id_event_id_key`　`UNIQUE (service_identity_id, event_id)`
- `scan_receipt_service_identity_id_fkey`　`FOREIGN KEY (service_identity_id) REFERENCES iam.service_identity(id)`
- `scan_receipt_service_identity_id_receipt_key_key`　`UNIQUE (service_identity_id, receipt_key)`
- `scan_receipt_upload_session_id_fkey`　`FOREIGN KEY (upload_session_id) REFERENCES storage.upload_session(id)`
- `scan_receipt_upload_session_id_key`　`UNIQUE (upload_session_id)`

**索引**

- `CREATE UNIQUE INDEX scan_receipt_pkey ON archive.scan_receipt USING btree (id)`
- `CREATE UNIQUE INDEX scan_receipt_service_identity_id_event_id_key ON archive.scan_receipt USING btree (service_identity_id, event_id)`
- `CREATE UNIQUE INDEX scan_receipt_service_identity_id_receipt_key_key ON archive.scan_receipt USING btree (service_identity_id, receipt_key)`
- `CREATE UNIQUE INDEX scan_receipt_upload_session_id_key ON archive.scan_receipt USING btree (upload_session_id)`

**触发器**

- `CREATE TRIGGER scan_receipt_immutable BEFORE DELETE OR UPDATE ON archive.scan_receipt FOR EACH ROW EXECUTE FUNCTION archive.intake_history_immutable()`

### archive.scan_upload_binding

上传创建时冻结扫描项轮次和目录版本，纠正后旧上传失效

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `upload_session_id` | `uuid` | 否 | — | 固定上传会话 |
| 2 | `item_id` | `uuid` | 否 | — | 固定扫描明细 |
| 3 | `generation` | `integer` | 否 | — | 返工接收轮次 |
| 4 | `item_version` | `integer` | 否 | — | 创建上传时扫描项版本 |
| 5 | `record_version` | `integer` | 否 | — | 创建上传时目录版本 |

**约束**

- `scan_upload_binding_item_id_fkey`　`FOREIGN KEY (item_id) REFERENCES archive.scan_item(id)`
- `scan_upload_binding_pkey`　`PRIMARY KEY (upload_session_id)`
- `scan_upload_binding_upload_session_id_fkey`　`FOREIGN KEY (upload_session_id) REFERENCES storage.upload_session(id)`

**索引**

- `CREATE UNIQUE INDEX scan_upload_binding_pkey ON archive.scan_upload_binding USING btree (upload_session_id)`

**触发器**

- `CREATE TRIGGER scan_upload_binding_immutable BEFORE DELETE OR UPDATE ON archive.scan_upload_binding FOR EACH ROW EXECUTE FUNCTION archive.intake_history_immutable()`

### archive.usage_request

绑定本人会话、具体批准来源与版本的水印逐页阅读会话

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `user_id` | `uuid` | 否 | — | 获权或任职员工 |
| 3 | `session_id` | `uuid` | 否 | — | 固定发起登录会话 |
| 4 | `auth_version` | `integer` | 否 | — | 固定用户授权代次 |
| 5 | `record_id` | `uuid` | 否 | — | 独立业务文件 |
| 6 | `record_revision_id` | `uuid` | 否 | — | 固定文件目录修订 |
| 7 | `pdf_version_id` | `uuid` | 否 | — | 固定批准PDF版本 |
| 8 | `object_id` | `uuid` | 否 | — | 不可变文件对象或策略对象 |
| 9 | `grant_id` | `uuid` | 是 | — | 本次选定的具体人员授权 |
| 10 | `source_policy_id` | `uuid` | 是 | — | 基础批准策略 |
| 11 | `review_context_id` | `uuid` | 是 | — | 固定候选复核流程上下文 |
| 12 | `review_context_type` | `character varying(32)` | 是 | — | 归档复核或送审前质量整理上下文类型 |
| 13 | `source_version` | `integer` | 否 | — | 固定批准来源版本 |
| 14 | `action` | `character varying(16)` | 否 | — | 独立使用动作 |
| 15 | `state` | `character varying(16)` | 否 | `'PENDING'::character varying` | 当前受控业务状态 |
| 16 | `expires_at` | `timestamp with time zone` | 否 | — | 阅读会话截止时刻 |
| 17 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻 |
| 18 | `page_count` | `integer` | 否 | `0` | 隔离进程实测页数 |
| 19 | `job_id` | `uuid` | 是 | — | 本人派生技术任务 |
| 20 | `request_digest` | `character(64)` | 否 | — | 普通或候选阅读输入的规范摘要，防止相同操作号切换来源 |
| 21 | `system_admin_source` | `boolean` | 否 | `false` | 是否使用全系统 IT 资格阅读；每次访问重新检查资格及授权代次 |
| 22 | `unwatermarked` | `boolean` | 否 | `false` | 本次阅读明确使用带总经理批准的无水印电子授权 |

**约束**

- `usage_exactly_one_source`　`CHECK (((((((grant_id IS NOT NULL))::integer + ((source_policy_id IS NOT NULL))::integer) + ((review_context_id IS NOT NULL))::integer) + (system_admin_source)::integer) = 1))`
- `usage_request_action_check`　`CHECK (((action)::text = 'VIEW'::text))`
- `usage_request_grant_id_fkey`　`FOREIGN KEY (grant_id) REFERENCES archive.access_grant(id)`
- `usage_request_job_id_fkey`　`FOREIGN KEY (job_id) REFERENCES ops.job(id)`
- `usage_request_object_id_fkey`　`FOREIGN KEY (object_id) REFERENCES storage.object(id)`
- `usage_request_pkey`　`PRIMARY KEY (id)`
- `usage_request_record_id_fkey`　`FOREIGN KEY (record_id) REFERENCES archive.record(id)`
- `usage_request_record_id_record_revision_id_pdf_version_id_fkey`　`FOREIGN KEY (record_id, record_revision_id, pdf_version_id) REFERENCES archive.record_revision(record_id, id, pdf_version_id)`
- `usage_request_session_id_fkey`　`FOREIGN KEY (session_id) REFERENCES iam.session(id)`
- `usage_request_source_policy_id_fkey`　`FOREIGN KEY (source_policy_id) REFERENCES archive.access_policy(id)`
- `usage_request_state_check`　`CHECK (((state)::text = ANY ((ARRAY['PENDING'::character varying, 'READY'::character varying, 'FAILED'::character varying, 'INVALIDATED'::character varying])::text[])))`
- `usage_request_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE INDEX ix_archive_usage_user ON archive.usage_request USING btree (user_id, expires_at)`
- `CREATE UNIQUE INDEX usage_request_pkey ON archive.usage_request USING btree (id)`

**触发器**

- `CREATE TRIGGER usage_binding_immutable BEFORE UPDATE ON archive.usage_request FOR EACH ROW EXECUTE FUNCTION archive.guard_usage_identity()`


## drive

### drive.delegation

IT配置的部门负责人内容管理委托上界

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定内部标识 |
| 2 | `department_id` | `uuid` | 否 | — | 所属部门标识 |
| 3 | `folder_id` | `uuid` | 否 | — | 所在或委托目录 |
| 4 | `role_id` | `uuid` | 否 | — | 受委托的部门负责人角色 |
| 5 | `allowed_actions` | `character varying(32)[]` | 否 | — | 明确委托的动作上界 |
| 6 | `version` | `integer` | 否 | `1` | 授权配置版本 |
| 7 | `state` | `character varying(32)` | 否 | `'ACTIVE'::character varying` | 当前业务状态 |
| 8 | `created_by` | `uuid` | 否 | — | 实际创建者 |
| 9 | `revoked_at` | `timestamp with time zone` | 是 | — | 撤销时刻 |

**约束**

- `delegation_created_by_fkey`　`FOREIGN KEY (created_by) REFERENCES iam.user_account(id)`
- `delegation_department_id_fkey`　`FOREIGN KEY (department_id) REFERENCES iam.department(id)`
- `delegation_folder_id_fkey`　`FOREIGN KEY (folder_id) REFERENCES drive.folder(id)`
- `delegation_pkey`　`PRIMARY KEY (id)`
- `delegation_role_id_fkey`　`FOREIGN KEY (role_id) REFERENCES iam.role(id)`
- `delegation_state_check`　`CHECK (((state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'REVOKED'::character varying])::text[])))`

**索引**

- `CREATE UNIQUE INDEX delegation_pkey ON drive.delegation USING btree (id)`
- `CREATE UNIQUE INDEX ux_drive_active_delegation ON drive.delegation USING btree (department_id, folder_id, role_id) WHERE ((state)::text = 'ACTIVE'::text)`

### drive.document

公盘业务文档及当前不可变版本指针

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定内部标识 |
| 2 | `folder_id` | `uuid` | 否 | — | 所在或委托目录 |
| 3 | `publishing_department_id` | `uuid` | 否 | — | 内容发布归属部门 |
| 4 | `uploaded_by` | `uuid` | 否 | — | 最初上传人，不推导管理权 |
| 5 | `name` | `character varying(512)` | 否 | — | 显示名称 |
| 6 | `name_key` | `character varying(512)` | 否 | — | 规范化名称冲突键 |
| 7 | `current_version_id` | `uuid` | 是 | — | 当前已发布版本指针 |
| 8 | `status` | `character varying(32)` | 否 | `'ACTIVE'::character varying` | 当前文档状态 |
| 9 | `collaboration_enabled` | `boolean` | 否 | `false` | 是否开启协作 |
| 10 | `edit_epoch` | `integer` | 否 | `1` | 编辑批次代次 |
| 11 | `row_version` | `integer` | 否 | `1` | 并发记录版本 |
| 12 | `deleted_at` | `timestamp with time zone` | 是 | — | 进入回收状态时刻 |
| 13 | `deleted_by` | `uuid` | 是 | — | 回收经办人 |
| 14 | `recycle_group_id` | `uuid` | 是 | — | 同一次回收对象组 |
| 15 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻 |
| 16 | `updated_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 最近修改时刻 |

**约束**

- `document_deleted_by_fkey`　`FOREIGN KEY (deleted_by) REFERENCES iam.user_account(id)`
- `document_folder_id_fkey`　`FOREIGN KEY (folder_id) REFERENCES drive.folder(id)`
- `document_id_current_version_id_fkey`　`FOREIGN KEY (id, current_version_id) REFERENCES drive.document_version(document_id, id)`
- `document_pkey`　`PRIMARY KEY (id)`
- `document_publishing_department_id_fkey`　`FOREIGN KEY (publishing_department_id) REFERENCES iam.department(id)`
- `document_status_check`　`CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'RECYCLED'::character varying, 'PURGED'::character varying])::text[])))`
- `document_uploaded_by_fkey`　`FOREIGN KEY (uploaded_by) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX document_pkey ON drive.document USING btree (id)`
- `CREATE INDEX ix_drive_document_folder ON drive.document USING btree (folder_id, status, id)`
- `CREATE INDEX ix_drive_recycle ON drive.document USING btree (folder_id, deleted_at, id) WHERE ((status)::text = 'RECYCLED'::text)`
- `CREATE UNIQUE INDEX ux_drive_document_name ON drive.document USING btree (folder_id, name_key) WHERE ((status)::text = 'ACTIVE'::text)`

### drive.document_version

公盘不可变文件版本，发布必须引用检测通过对象

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定内部标识 |
| 2 | `document_id` | `uuid` | 否 | — | 所属业务文档 |
| 3 | `version_no` | `integer` | 否 | — | 同文档版本序号 |
| 4 | `object_id` | `uuid` | 否 | — | 检测通过的不可变对象 |
| 5 | `parent_version_id` | `uuid` | 是 | — | 来源历史版本 |
| 6 | `source_type` | `character varying(64)` | 否 | — | 本地上传、协作或历史恢复来源 |
| 7 | `created_by` | `uuid` | 否 | — | 实际创建者 |
| 8 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻 |

**约束**

- `document_version_created_by_fkey`　`FOREIGN KEY (created_by) REFERENCES iam.user_account(id)`
- `document_version_document_id_fkey`　`FOREIGN KEY (document_id) REFERENCES drive.document(id)`
- `document_version_document_id_id_key`　`UNIQUE (document_id, id)`
- `document_version_document_id_version_no_key`　`UNIQUE (document_id, version_no)`
- `document_version_object_id_fkey`　`FOREIGN KEY (object_id) REFERENCES storage.object(id)`
- `document_version_parent_version_id_fkey`　`FOREIGN KEY (parent_version_id) REFERENCES drive.document_version(id)`
- `document_version_pkey`　`PRIMARY KEY (id)`
- `document_version_version_no_check`　`CHECK ((version_no > 0))`

**索引**

- `CREATE UNIQUE INDEX document_version_document_id_id_key ON drive.document_version USING btree (document_id, id)`
- `CREATE UNIQUE INDEX document_version_document_id_version_no_key ON drive.document_version USING btree (document_id, version_no)`
- `CREATE UNIQUE INDEX document_version_pkey ON drive.document_version USING btree (id)`
- `CREATE INDEX ix_drive_version_history ON drive.document_version USING btree (document_id, version_no DESC)`
- `CREATE INDEX ix_drive_version_source_object ON drive.document_version USING btree (object_id) WHERE ((source_type)::text = 'LOCAL_UPLOAD'::text)`

**触发器**

- `CREATE TRIGGER drive_version_immutable BEFORE DELETE OR UPDATE ON drive.document_version FOR EACH ROW EXECUTE FUNCTION drive.keep_version_immutable()`

### drive.edit_participant

平台掌握的完整参与者快照，不信任原生回调users为完整名单

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `session_id` | `uuid` | 否 | — | 所属协作批次 |
| 2 | `user_id` | `uuid` | 否 | — | 实际参与员工 |
| 3 | `login_session_id` | `uuid` | 否 | — | 加入时绑定的登录会话 |
| 4 | `auth_version` | `integer` | 否 | — | 加入时员工授权代次 |
| 5 | `state` | `character varying(16)` | 否 | — | 当前业务状态 |
| 6 | `joined_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 加入时刻 |

**约束**

- `edit_participant_login_session_id_fkey`　`FOREIGN KEY (login_session_id) REFERENCES iam.session(id)`
- `edit_participant_pkey`　`PRIMARY KEY (session_id, user_id)`
- `edit_participant_session_id_fkey`　`FOREIGN KEY (session_id) REFERENCES drive.edit_session(id)`
- `edit_participant_state_check`　`CHECK (((state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'LEFT'::character varying, 'REVOKED'::character varying])::text[])))`
- `edit_participant_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX edit_participant_pkey ON drive.edit_participant USING btree (session_id, user_id)`
- `CREATE INDEX ix_drive_edit_person ON drive.edit_participant USING btree (user_id, session_id)`

### drive.edit_session

每文档最多一个有效协作批次，固定原版本、授权代次和最终保存状态

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `document_id` | `uuid` | 否 | — | 所属公盘文档 |
| 3 | `base_version_id` | `uuid` | 否 | — | 编辑开始时固定正式版本 |
| 4 | `last_version_id` | `uuid` | 否 | — | 最近成功保存的正式版本 |
| 5 | `edit_epoch` | `integer` | 否 | — | 文档编辑授权代次 |
| 6 | `editor_key` | `character varying(100)` | 否 | — | 仅本批次使用的编辑器文档键 |
| 7 | `state` | `character varying(16)` | 否 | — | 当前业务状态 |
| 8 | `created_by` | `uuid` | 否 | — | 实际发起人 |
| 9 | `next_save_seq` | `integer` | 否 | `1` | 下一次平台保存序号 |
| 10 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻 |
| 11 | `expires_at` | `timestamp with time zone` | 否 | — | 会话最晚有效时刻 |
| 12 | `row_version` | `integer` | 否 | `1` | 并发状态版本 |

**约束**

- `edit_session_base_version_id_fkey`　`FOREIGN KEY (base_version_id) REFERENCES drive.document_version(id)`
- `edit_session_created_by_fkey`　`FOREIGN KEY (created_by) REFERENCES iam.user_account(id)`
- `edit_session_document_id_fkey`　`FOREIGN KEY (document_id) REFERENCES drive.document(id)`
- `edit_session_editor_key_key`　`UNIQUE (editor_key)`
- `edit_session_last_version_id_fkey`　`FOREIGN KEY (last_version_id) REFERENCES drive.document_version(id)`
- `edit_session_pkey`　`PRIMARY KEY (id)`
- `edit_session_state_check`　`CHECK (((state)::text = ANY ((ARRAY['OPEN'::character varying, 'CLOSING'::character varying, 'CLOSED'::character varying, 'UNKNOWN'::character varying, 'REVOKED'::character varying])::text[])))`

**索引**

- `CREATE UNIQUE INDEX edit_session_editor_key_key ON drive.edit_session USING btree (editor_key)`
- `CREATE UNIQUE INDEX edit_session_pkey ON drive.edit_session USING btree (id)`
- `CREATE UNIQUE INDEX ux_drive_edit_live ON drive.edit_session USING btree (document_id) WHERE ((state)::text = ANY ((ARRAY['OPEN'::character varying, 'CLOSING'::character varying, 'UNKNOWN'::character varying])::text[]))`

### drive.folder

公盘分区和部门目录，所有权与内容动作分别核验

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定内部标识 |
| 2 | `parent_id` | `uuid` | 是 | — | 上级目录标识 |
| 3 | `zone` | `character varying(64)` | 否 | — | 公司共享、部门共享或部门内部区 |
| 4 | `department_id` | `uuid` | 是 | — | 所属部门标识 |
| 5 | `folder_level` | `character varying(16)` | 否 | — | 顶层或内部子目录层级 |
| 6 | `delegation_id` | `uuid` | 是 | — | 有效委托依据 |
| 7 | `name` | `character varying(128)` | 否 | — | 显示名称 |
| 8 | `name_key` | `character varying(256)` | 否 | — | 规范化名称冲突键 |
| 9 | `state` | `character varying(32)` | 否 | `'ACTIVE'::character varying` | 当前业务状态 |
| 10 | `row_version` | `integer` | 否 | `1` | 并发记录版本 |
| 11 | `deleted_at` | `timestamp with time zone` | 是 | — | 进入回收状态时刻 |
| 12 | `deleted_by` | `uuid` | 是 | — | 回收经办人 |
| 13 | `recycle_group_id` | `uuid` | 是 | — | 同一次回收对象组 |
| 14 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻 |
| 15 | `updated_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 最近修改时刻 |

**约束**

- `folder_check`　`CHECK ((id IS DISTINCT FROM parent_id))`
- `folder_check1`　`CHECK (((department_id IS NOT NULL) OR (((zone)::text = 'COMPANY_SHARED'::text) AND ((folder_level)::text = 'TOP'::text) AND (parent_id IS NULL))))`
- `folder_delegation_id_fkey`　`FOREIGN KEY (delegation_id) REFERENCES drive.delegation(id)`
- `folder_deleted_by_fkey`　`FOREIGN KEY (deleted_by) REFERENCES iam.user_account(id)`
- `folder_department_id_fkey`　`FOREIGN KEY (department_id) REFERENCES iam.department(id)`
- `folder_folder_level_check`　`CHECK (((folder_level)::text = ANY ((ARRAY['TOP'::character varying, 'CHILD'::character varying])::text[])))`
- `folder_parent_id_fkey`　`FOREIGN KEY (parent_id) REFERENCES drive.folder(id)`
- `folder_pkey`　`PRIMARY KEY (id)`
- `folder_state_check`　`CHECK (((state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying, 'RECYCLED'::character varying, 'PURGED'::character varying])::text[])))`
- `folder_zone_check`　`CHECK (((zone)::text = ANY ((ARRAY['COMPANY_SHARED'::character varying, 'DEPARTMENT_SHARED'::character varying, 'DEPARTMENT_INTERNAL'::character varying])::text[])))`

**索引**

- `CREATE UNIQUE INDEX folder_pkey ON drive.folder USING btree (id)`
- `CREATE INDEX ix_drive_folder_parent ON drive.folder USING btree (parent_id, state)`
- `CREATE UNIQUE INDEX ux_drive_company_root ON drive.folder USING btree (zone) WHERE ((department_id IS NULL) AND ((state)::text = 'ACTIVE'::text))`
- `CREATE UNIQUE INDEX ux_drive_department_top ON drive.folder USING btree (department_id, zone) WHERE (((folder_level)::text = 'TOP'::text) AND ((state)::text = 'ACTIVE'::text) AND (department_id IS NOT NULL))`
- `CREATE UNIQUE INDEX ux_drive_folder_name ON drive.folder USING btree (parent_id, name_key) NULLS NOT DISTINCT WHERE ((state)::text = 'ACTIVE'::text)`

### drive.office_conversion

Office固定来源转换与检测结果；READY派生文件可在当前权限下复用，原件和历史版本保留

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 转换标识，同时固定文档服务重试键 |
| 2 | `document_id` | `uuid` | 否 | — | 所属公盘文档 |
| 3 | `source_version_id` | `uuid` | 否 | — | 转换时固定的不可变原件版本 |
| 4 | `input_type` | `character varying(8)` | 否 | — | 由实际已检测原件确定的输入扩展名 |
| 5 | `output_type` | `character varying(8)` | 否 | — | 平台允许的目标OOXML或PDF格式 |
| 6 | `converter_version` | `character varying(64)` | 否 | — | 已配置并经探测匹配的ONLYOFFICE版本 |
| 7 | `state` | `character varying(16)` | 否 | — | PENDING待确认、READY检测通过、REJECTED内容被拒绝 |
| 8 | `requester_id` | `uuid` | 否 | — | 最近请求该转换的当前获权人员 |
| 9 | `login_session_id` | `uuid` | 否 | — | 服务取源文件时必须仍有效的请求人登录会话 |
| 10 | `required_action` | `character varying(16)` | 否 | — | 取源文件所需动作，阅读派生为VIEW，编辑格式转换为EDIT |
| 11 | `object_id` | `uuid` | 是 | — | 检测后双份保存的转换对象，拒绝内容亦保留隔离记录 |
| 12 | `result_code` | `character varying(64)` | 是 | — | 脱敏转换或检测结果 |
| 13 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 首次发起时刻 |
| 14 | `expires_at` | `timestamp with time zone` | 否 | — | 专用服务取原件入口的有效截止时刻 |

**约束**

- `office_conversion_document_id_fkey`　`FOREIGN KEY (document_id) REFERENCES drive.document(id)`
- `office_conversion_login_session_id_fkey`　`FOREIGN KEY (login_session_id) REFERENCES iam.session(id)`
- `office_conversion_object_id_fkey`　`FOREIGN KEY (object_id) REFERENCES storage.object(id)`
- `office_conversion_pkey`　`PRIMARY KEY (id)`
- `office_conversion_requester_id_fkey`　`FOREIGN KEY (requester_id) REFERENCES iam.user_account(id)`
- `office_conversion_required_action_check`　`CHECK (((required_action)::text = ANY ((ARRAY['VIEW'::character varying, 'EDIT'::character varying])::text[])))`
- `office_conversion_source_version_id_fkey`　`FOREIGN KEY (source_version_id) REFERENCES drive.document_version(id)`
- `office_conversion_source_version_id_output_type_converter_v_key`　`UNIQUE (source_version_id, output_type, converter_version)`
- `office_conversion_state_check`　`CHECK (((state)::text = ANY ((ARRAY['PENDING'::character varying, 'READY'::character varying, 'REJECTED'::character varying])::text[])))`

**索引**

- `CREATE INDEX ix_office_conversion_document ON drive.office_conversion USING btree (document_id, created_at DESC)`
- `CREATE UNIQUE INDEX office_conversion_pkey ON drive.office_conversion USING btree (id)`
- `CREATE UNIQUE INDEX office_conversion_source_version_id_output_type_converter_v_key ON drive.office_conversion USING btree (source_version_id, output_type, converter_version)`

### drive.resource_grant

具体用户针对目录或文档的动作允许与明确拒绝

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定内部标识 |
| 2 | `subject_id` | `uuid` | 否 | — | 被授权员工 |
| 3 | `resource_type` | `character varying(32)` | 否 | — | 目录或文档资源类型 |
| 4 | `resource_id` | `uuid` | 否 | — | 具体业务资源标识 |
| 5 | `action` | `character varying(32)` | 否 | — | 独立内容动作 |
| 6 | `effect` | `character varying(16)` | 否 | — | 允许或明确拒绝 |
| 7 | `delegation_id` | `uuid` | 否 | — | 有效委托依据 |
| 8 | `granted_by` | `uuid` | 否 | — | 实际授权人 |
| 9 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻 |
| 10 | `state` | `character varying(32)` | 否 | `'ACTIVE'::character varying` | 当前业务状态 |
| 11 | `revoked_by` | `uuid` | 是 | — | 撤权经办人 |
| 12 | `revoked_at` | `timestamp with time zone` | 是 | — | 撤销时刻 |
| 13 | `version` | `integer` | 否 | `1` | 授权配置版本 |

**约束**

- `resource_grant_delegation_id_fkey`　`FOREIGN KEY (delegation_id) REFERENCES drive.delegation(id)`
- `resource_grant_effect_check`　`CHECK (((effect)::text = ANY ((ARRAY['ALLOW'::character varying, 'DENY'::character varying])::text[])))`
- `resource_grant_granted_by_fkey`　`FOREIGN KEY (granted_by) REFERENCES iam.user_account(id)`
- `resource_grant_pkey`　`PRIMARY KEY (id)`
- `resource_grant_resource_type_check`　`CHECK (((resource_type)::text = ANY ((ARRAY['FOLDER'::character varying, 'DOCUMENT'::character varying])::text[])))`
- `resource_grant_revoked_by_fkey`　`FOREIGN KEY (revoked_by) REFERENCES iam.user_account(id)`
- `resource_grant_state_check`　`CHECK (((state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'REVOKED'::character varying])::text[])))`
- `resource_grant_subject_id_fkey`　`FOREIGN KEY (subject_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE INDEX ix_drive_grant_resource ON drive.resource_grant USING btree (resource_type, resource_id, action, subject_id) WHERE ((state)::text = 'ACTIVE'::text)`
- `CREATE INDEX ix_drive_grant_subject ON drive.resource_grant USING btree (subject_id, state, resource_type, resource_id, action)`
- `CREATE UNIQUE INDEX resource_grant_pkey ON drive.resource_grant USING btree (id)`
- `CREATE UNIQUE INDEX ux_drive_active_grant ON drive.resource_grant USING btree (subject_id, resource_type, resource_id, action, effect) WHERE ((state)::text = 'ACTIVE'::text)`

### drive.save_receipt

平台保存序号、原生事件去重、候选与正式版本的可追溯回执

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `session_id` | `uuid` | 否 | — | 所属协作批次 |
| 3 | `save_seq` | `integer` | 否 | — | 本批次单调递增保存序号 |
| 4 | `operation_id` | `uuid` | 否 | — | 客户端重试复用的稳定操作号 |
| 5 | `state` | `character varying(24)` | 否 | — | 当前业务状态 |
| 6 | `event_key` | `character(64)` | 是 | — | 已验证原生回调语义摘要 |
| 7 | `object_id` | `uuid` | 是 | — | 独立检测并双份保存的候选对象 |
| 8 | `published_version_id` | `uuid` | 是 | — | 成功发布的新版本 |
| 9 | `result_code` | `character varying(64)` | 是 | — | 脱敏结果或阻断原因 |
| 10 | `requested_by` | `uuid` | 否 | — | 申请保存的实际员工 |
| 11 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻 |
| 12 | `resolved_by` | `uuid` | 是 | — | 待确认稿件处置负责人 |
| 13 | `resolved_at` | `timestamp with time zone` | 是 | — | 完成处置时刻 |
| 14 | `resolution` | `character varying(32)` | 是 | — | 接受或舍弃候选的处置结论 |
| 15 | `reason` | `character varying(1000)` | 是 | — | 实际业务原因 |
| 16 | `receiving_until` | `timestamp with time zone` | 是 | — | 协作保存回调接收时限，超时后转人工核对并阻止旧回调覆盖结论 |

**约束**

- `save_receipt_object_id_fkey`　`FOREIGN KEY (object_id) REFERENCES storage.object(id)`
- `save_receipt_pkey`　`PRIMARY KEY (id)`
- `save_receipt_published_version_id_fkey`　`FOREIGN KEY (published_version_id) REFERENCES drive.document_version(id)`
- `save_receipt_requested_by_fkey`　`FOREIGN KEY (requested_by) REFERENCES iam.user_account(id)`
- `save_receipt_resolved_by_fkey`　`FOREIGN KEY (resolved_by) REFERENCES iam.user_account(id)`
- `save_receipt_session_id_fkey`　`FOREIGN KEY (session_id) REFERENCES drive.edit_session(id)`
- `save_receipt_session_id_operation_id_key`　`UNIQUE (session_id, operation_id)`
- `save_receipt_session_id_save_seq_key`　`UNIQUE (session_id, save_seq)`
- `save_receipt_state_check`　`CHECK (((state)::text = ANY ((ARRAY['REQUESTED'::character varying, 'RECEIVING'::character varying, 'SAVED'::character varying, 'NO_CHANGES'::character varying, 'UNKNOWN'::character varying, 'REJECTED'::character varying, 'RESOLVED'::character varying])::text[])))`

**索引**

- `CREATE UNIQUE INDEX save_receipt_pkey ON drive.save_receipt USING btree (id)`
- `CREATE UNIQUE INDEX save_receipt_session_id_operation_id_key ON drive.save_receipt USING btree (session_id, operation_id)`
- `CREATE UNIQUE INDEX save_receipt_session_id_save_seq_key ON drive.save_receipt USING btree (session_id, save_seq)`
- `CREATE UNIQUE INDEX ux_drive_save_event ON drive.save_receipt USING btree (session_id, event_key) WHERE (event_key IS NOT NULL)`
- `CREATE UNIQUE INDEX ux_drive_save_pending ON drive.save_receipt USING btree (session_id) WHERE ((state)::text = ANY ((ARRAY['REQUESTED'::character varying, 'RECEIVING'::character varying])::text[]))`

**触发器**

- `CREATE TRIGGER set_receiving_deadline BEFORE INSERT OR UPDATE OF state ON drive.save_receipt FOR EACH ROW EXECUTE FUNCTION drive.set_receiving_deadline()`


## iam

### iam.company_duty

独立于模块角色的公司总经理组织审批职责历史

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `duty_code` | `character varying(64)` | 否 | — | 必要审批职责 |
| 3 | `user_id` | `uuid` | 否 | — | 获权或任职员工 |
| 4 | `valid_from` | `timestamp with time zone` | 否 | — | 业务生效时刻 |
| 5 | `valid_until` | `timestamp with time zone` | 是 | — | 业务失效时刻 |
| 6 | `changed_by` | `uuid` | 否 | — | 职责变更经办人 |
| 7 | `change_reason` | `text` | 否 | — | 变更依据说明 |
| 8 | `approval_reference` | `character varying(256)` | 是 | — | 公司职责变更的批准依据 |

**约束**

- `company_duty_changed_by_fkey`　`FOREIGN KEY (changed_by) REFERENCES iam.user_account(id)`
- `company_duty_check`　`CHECK (((valid_until IS NULL) OR (valid_until >= valid_from)))`
- `company_duty_duty_code_check`　`CHECK (((duty_code)::text = 'GENERAL_MANAGER'::text))`
- `company_duty_pkey`　`PRIMARY KEY (id)`
- `company_duty_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX company_duty_pkey ON iam.company_duty USING btree (id)`
- `CREATE UNIQUE INDEX ux_company_current_duty ON iam.company_duty USING btree (duty_code) WHERE (valid_until IS NULL)`

### iam.credential_challenge

临时设密、邮箱找回及高风险操作再验证的一次性凭据

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | PK；稳定内部标识 |
| 2 | `user_id` | `uuid` | 否 | — | 员工标识；FK → iam.user_account.id |
| 3 | `session_id` | `uuid` | 是 | — | 再次验证绑定的当前会话；找回、初始及重置设密时为空，不能伪造登录会话；FK → iam.session.id |
| 4 | `purpose` | `character varying(64)` | 否 | — | 访问或验证用途 |
| 5 | `credential_hash` | `character varying(255)` | 否 | — | 一次性凭据摘要 |
| 6 | `expires_at` | `timestamp with time zone` | 否 | — | 截止时刻 |
| 7 | `error_count` | `integer` | 否 | `0` | 当前流程累计错误次数 |
| 8 | `resend_count` | `integer` | 否 | `0` | 重发次数 |
| 9 | `last_sent_at` | `timestamp with time zone` | 是 | — | 最近发送时刻 |
| 10 | `scope_digest` | `character(64)` | 是 | — | 对象清单及用途摘要 |
| 11 | `consumed_at` | `timestamp with time zone` | 是 | — | 成功消费时刻 |
| 12 | `flow_id` | `uuid` | 否 | — | 验证码流程稳定标识 |
| 13 | `issued_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 本次凭据实际签发时间；V1.1复核补充 |

**约束**

- `credential_challenge_check`　`CHECK ((expires_at > issued_at))`
- `credential_challenge_check1`　`CHECK ((((purpose)::text <> 'REAUTH'::text) OR ((session_id IS NOT NULL) AND (scope_digest IS NOT NULL))))`
- `credential_challenge_credential_hash_key`　`UNIQUE (credential_hash)`
- `credential_challenge_pkey`　`PRIMARY KEY (id)`
- `credential_challenge_purpose_check`　`CHECK (((purpose)::text = ANY ((ARRAY['TEMP_PASSWORD'::character varying, 'EMAIL_RECOVERY'::character varying, 'REAUTH'::character varying])::text[])))`
- `credential_challenge_session_id_fkey`　`FOREIGN KEY (session_id) REFERENCES iam.session(id) ON DELETE RESTRICT`
- `credential_challenge_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id) ON DELETE RESTRICT`

**索引**

- `CREATE UNIQUE INDEX credential_challenge_credential_hash_key ON iam.credential_challenge USING btree (credential_hash)`
- `CREATE UNIQUE INDEX credential_challenge_pkey ON iam.credential_challenge USING btree (id)`
- `CREATE INDEX ix_challenge_user ON iam.credential_challenge USING btree (user_id, purpose, expires_at)`

### iam.department

无环的多级部门组织与部门编码

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | PK；稳定内部标识 |
| 2 | `code` | `character varying(64)` | 否 | — | 稳定业务代码 |
| 3 | `name` | `character varying(128)` | 否 | — | 显示名称 |
| 4 | `parent_id` | `uuid` | 是 | — | 父级标识；FK → iam.department.id |
| 5 | `status` | `character varying(64)` | 否 | `'ACTIVE'::character varying` | 当前状态；枚举 ACTIVE/DISABLED |
| 6 | `sort_order` | `integer` | 否 | `0` | 显示顺序 |
| 7 | `row_version` | `integer` | 否 | `1` | 乐观锁版本 |
| 8 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻；本次详细设计补充 |
| 9 | `updated_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 最近修改时间；本次详细设计补充 |

**约束**

- `department_check`　`CHECK ((id IS DISTINCT FROM parent_id))`
- `department_code_key`　`UNIQUE (code)`
- `department_parent_id_fkey`　`FOREIGN KEY (parent_id) REFERENCES iam.department(id) ON DELETE RESTRICT`
- `department_pkey`　`PRIMARY KEY (id)`
- `department_status_check`　`CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))`

**索引**

- `CREATE UNIQUE INDEX department_code_key ON iam.department USING btree (code)`
- `CREATE UNIQUE INDEX department_pkey ON iam.department USING btree (id)`
- `CREATE INDEX ix_department_parent ON iam.department USING btree (parent_id, id)`

### iam.department_change

员工转岗与旧个人授权回收记录，保留历史借还与实物责任

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定记录标识 |
| 2 | `user_id` | `uuid` | 否 | — | 转岗员工 |
| 3 | `from_department_id` | `uuid` | 否 | — | 原部门 |
| 4 | `to_department_id` | `uuid` | 否 | — | 批准的新部门 |
| 5 | `operator_id` | `uuid` | 否 | — | 实际管理操作人 |
| 6 | `approval_ref` | `character varying(256)` | 否 | — | 转岗批准依据 |
| 7 | `handover_note` | `character varying(2000)` | 否 | — | 资料及实物责任核对说明 |
| 8 | `revoked_counts` | `jsonb` | 否 | — | 各领域实际回收数量 |
| 9 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 服务器登记时间 |

**约束**

- `department_change_from_department_id_fkey`　`FOREIGN KEY (from_department_id) REFERENCES iam.department(id)`
- `department_change_operator_id_fkey`　`FOREIGN KEY (operator_id) REFERENCES iam.user_account(id)`
- `department_change_pkey`　`PRIMARY KEY (id)`
- `department_change_to_department_id_fkey`　`FOREIGN KEY (to_department_id) REFERENCES iam.department(id)`
- `department_change_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX department_change_pkey ON iam.department_change USING btree (id)`
- `CREATE INDEX ix_person_department_change ON iam.department_change USING btree (user_id, created_at DESC, id)`

**触发器**

- `CREATE TRIGGER department_change_immutable BEFORE DELETE OR UPDATE ON iam.department_change FOR EACH ROW EXECUTE FUNCTION workflow.reject_rewrite()`

### iam.department_manager

部门负责人及独立分管领导职责的任职历史

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | PK；稳定内部标识 |
| 2 | `department_id` | `uuid` | 否 | — | 所属部门标识；FK → iam.department.id |
| 3 | `user_id` | `uuid` | 否 | — | 员工标识；FK → iam.user_account.id |
| 4 | `duty_type` | `character varying(64)` | 否 | — | 任职职责代码；枚举 DEPARTMENT_MANAGER/SUPERVISING_LEADER |
| 5 | `valid_from` | `timestamp with time zone` | 否 | — | 生效时刻 |
| 6 | `valid_until` | `timestamp with time zone` | 是 | — | 失效时刻 |
| 7 | `replaced_assignment_id` | `uuid` | 是 | — | 被替换的任职记录；FK → iam.department_manager.id |
| 8 | `change_reason` | `text` | 否 | — | 变更原因 |
| 9 | `changed_by` | `uuid` | 否 | — | 变更经办人；FK → iam.user_account.id |
| 10 | `approval_reference` | `character varying(256)` | 是 | — | 组织职责变更的批准依据 |

**约束**

- `department_manager_changed_by_fkey`　`FOREIGN KEY (changed_by) REFERENCES iam.user_account(id) ON DELETE RESTRICT`
- `department_manager_department_id_fkey`　`FOREIGN KEY (department_id) REFERENCES iam.department(id) ON DELETE RESTRICT`
- `department_manager_duty_type_check`　`CHECK (((duty_type)::text = ANY ((ARRAY['DEPARTMENT_MANAGER'::character varying, 'SUPERVISING_LEADER'::character varying])::text[])))`
- `department_manager_pkey`　`PRIMARY KEY (id)`
- `department_manager_replaced_assignment_id_fkey`　`FOREIGN KEY (replaced_assignment_id) REFERENCES iam.department_manager(id) ON DELETE RESTRICT`
- `department_manager_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id) ON DELETE RESTRICT`

**索引**

- `CREATE UNIQUE INDEX department_manager_pkey ON iam.department_manager USING btree (id)`
- `CREATE UNIQUE INDEX ux_department_duty ON iam.department_manager USING btree (department_id, duty_type) WHERE (valid_until IS NULL)`

### iam.departure_work_handover

离职会议及分派待办交接，每条原对象保留前任和真实接手人

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `departure_id` | `uuid` | 否 | — | 前任的离职主档 |
| 2 | `work_type` | `text` | 否 | — | 会议负责人、待办确认人或待办接收人 |
| 3 | `object_id` | `uuid` | 否 | — | 被交接的会议或分派待办原始标识 |
| 4 | `successor_id` | `uuid` | 否 | — | 本次指定的在职个人接手人 |
| 5 | `operator_id` | `uuid` | 否 | — | 执行本次交接的IT人员管理账号 |
| 6 | `handed_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 实际交接生效时间 |

**约束**

- `departure_work_handover_departure_id_fkey`　`FOREIGN KEY (departure_id) REFERENCES iam.employee_departure(id)`
- `departure_work_handover_operator_id_fkey`　`FOREIGN KEY (operator_id) REFERENCES iam.user_account(id)`
- `departure_work_handover_pkey`　`PRIMARY KEY (departure_id, work_type, object_id)`
- `departure_work_handover_successor_id_fkey`　`FOREIGN KEY (successor_id) REFERENCES iam.user_account(id)`
- `departure_work_handover_work_type_check`　`CHECK ((work_type = ANY (ARRAY['MEETING'::text, 'TODO_CREATOR'::text, 'TODO_ASSIGNEE'::text])))`

**索引**

- `CREATE INDEX departure_handover_origin ON iam.departure_work_handover USING btree (object_id, work_type, handed_at)`
- `CREATE UNIQUE INDEX departure_work_handover_pkey ON iam.departure_work_handover USING btree (departure_id, work_type, object_id)`

**触发器**

- `CREATE TRIGGER departure_work_handover_immutable BEFORE DELETE OR UPDATE ON iam.departure_work_handover FOR EACH ROW EXECUTE FUNCTION ops.reject_audit_rewrite()`

### iam.employee_departure

一人一份不可覆盖的离职主档，保存离职生效时的人事资料与撤权影响

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `user_id` | `uuid` | 否 | — | 不因离职而删除的历史账号标识 |
| 3 | `employee_no` | `character varying(64)` | 否 | — | 工号 |
| 4 | `employee_name` | `character varying(128)` | 否 | — | 员工姓名 |
| 5 | `department_id` | `uuid` | 否 | — | 部门标识 |
| 6 | `department_name` | `character varying(128)` | 否 | — | 部门名称 |
| 7 | `previous_status` | `character varying(16)` | 否 | — | 原状态 |
| 8 | `operator_id` | `uuid` | 否 | — | 操作人标识 |
| 9 | `request_id` | `uuid` | 否 | — | 请求标识 |
| 10 | `reason` | `character varying(1000)` | 否 | — | 原因 |
| 11 | `impact` | `jsonb` | 否 | — | 办理前的授权、待交接事项和实物责任数量 |
| 12 | `departed_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 离职时间 |

**约束**

- `employee_departure_department_id_fkey`　`FOREIGN KEY (department_id) REFERENCES iam.department(id)`
- `employee_departure_operator_id_fkey`　`FOREIGN KEY (operator_id) REFERENCES iam.user_account(id)`
- `employee_departure_pkey`　`PRIMARY KEY (id)`
- `employee_departure_previous_status_check`　`CHECK (((previous_status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))`
- `employee_departure_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`
- `employee_departure_user_id_key`　`UNIQUE (user_id)`

**索引**

- `CREATE UNIQUE INDEX employee_departure_pkey ON iam.employee_departure USING btree (id)`
- `CREATE INDEX employee_departure_recent ON iam.employee_departure USING btree (departed_at DESC, id DESC)`
- `CREATE UNIQUE INDEX employee_departure_user_id_key ON iam.employee_departure USING btree (user_id)`

**触发器**

- `CREATE TRIGGER departure_immutable BEFORE DELETE OR UPDATE ON iam.employee_departure FOR EACH ROW EXECUTE FUNCTION ops.reject_audit_rewrite()`

### iam.employee_departure_record

独立离职留痕：保存操作日志及业务元数据；原业务表继续保有正文、附件和原经办人

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `departure_id` | `uuid` | 否 | — | 离职记录标识 |
| 2 | `record_type` | `character varying(32)` | 否 | — | 稳定的历史来源类别 |
| 3 | `source_id` | `uuid` | 否 | — | 原表记录标识，不因原表留存策略删除快照 |
| 4 | `occurred_at` | `timestamp with time zone` | 否 | — | 原事件时刻或记录建立时刻 |
| 5 | `snapshot` | `jsonb` | 否 | — | 明确列出的业务元数据，不保存密码、令牌、凭据或业务文件副本 |

**约束**

- `employee_departure_record_departure_id_fkey`　`FOREIGN KEY (departure_id) REFERENCES iam.employee_departure(id)`
- `employee_departure_record_pkey`　`PRIMARY KEY (departure_id, record_type, source_id)`
- `employee_departure_record_snapshot_check`　`CHECK ((jsonb_typeof(snapshot) = 'object'::text))`

**索引**

- `CREATE UNIQUE INDEX employee_departure_record_pkey ON iam.employee_departure_record USING btree (departure_id, record_type, source_id)`
- `CREATE INDEX employee_departure_record_recent ON iam.employee_departure_record USING btree (departure_id, occurred_at DESC, record_type, source_id)`

**触发器**

- `CREATE TRIGGER departure_record_immutable BEFORE DELETE OR UPDATE ON iam.employee_departure_record FOR EACH ROW EXECUTE FUNCTION ops.reject_audit_rewrite()`

### iam.password_recovery

匿名找回流程；同一流程重发不重置失败次数，验证码仅保存带秘密键的摘要

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 服务器生成的稳定标识 |
| 2 | `user_id` | `uuid` | 是 | — | 关联账号；未知账号流程为空 |
| 3 | `account_bucket` | `character varying(64)` | 否 | — | 不可枚举的账号摘要 |
| 4 | `code_hash` | `character varying(64)` | 是 | — | 绑定流程和随机码的HMAC摘要 |
| 5 | `auth_version` | `integer` | 是 | — | 发码时账号安全代次 |
| 6 | `email_snapshot` | `character varying(254)` | 是 | — | 发码时绑定公司邮箱，变更即失效 |
| 7 | `failures` | `integer` | 否 | `0` | 流程累计错误次数，重发不清零 |
| 8 | `sent_at` | `timestamp with time zone` | 是 | — | 最近发码或通道接受时刻 |
| 9 | `expires_at` | `timestamp with time zone` | 否 | — | 到期后不可验证或投递 |
| 10 | `closed_at` | `timestamp with time zone` | 是 | — | 已消费、作废或失败耗尽时间 |
| 11 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 实际创建时间 |

**约束**

- `password_recovery_pkey`　`PRIMARY KEY (id)`
- `password_recovery_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX password_recovery_pkey ON iam.password_recovery USING btree (id)`
- `CREATE INDEX recovery_account_time ON iam.password_recovery USING btree (account_bucket, created_at DESC)`

### iam.permission

可分配管理能力的受控权限字典

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | PK；稳定内部标识 |
| 2 | `module` | `character varying(64)` | 否 | — | 所属模块 |
| 3 | `code` | `character varying(64)` | 否 | — | 稳定业务代码 |
| 4 | `name` | `character varying(128)` | 否 | — | 显示名称 |
| 5 | `resource_type` | `character varying(64)` | 否 | — | 资源类别 |
| 6 | `action` | `character varying(64)` | 否 | — | 获准或实际执行的动作 |
| 7 | `sensitive_flag` | `boolean` | 否 | `false` | 是否属于敏感操作 |
| 8 | `assignable_scope_type` | `character varying(64)` | 否 | — | 允许配置的范围类型 |

**约束**

- `permission_module_code_key`　`UNIQUE (module, code)`
- `permission_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX permission_module_code_key ON iam.permission USING btree (module, code)`
- `CREATE UNIQUE INDEX permission_pkey ON iam.permission USING btree (id)`

### iam.permission_assignment

平台管理等非业务对象权限的个人允许、拒绝及期限

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | PK；稳定内部标识 |
| 2 | `user_id` | `uuid` | 否 | — | 员工标识；FK → iam.user_account.id |
| 3 | `permission_id` | `uuid` | 否 | — | 权限项标识；FK → iam.permission.id |
| 4 | `scope_type` | `character varying(64)` | 否 | — | 对象范围类型 |
| 5 | `scope_id` | `uuid` | 是 | — | 范围对象标识 |
| 6 | `effect` | `character varying(64)` | 否 | — | 允许或拒绝；枚举 ALLOW/DENY |
| 7 | `valid_from` | `timestamp with time zone` | 否 | — | 生效时刻 |
| 8 | `valid_until` | `timestamp with time zone` | 是 | — | 失效时刻 |
| 9 | `granted_by` | `uuid` | 否 | — | 授予人；FK → iam.user_account.id |
| 10 | `approval_ref` | `character varying(256)` | 是 | — | 批准依据标识 |
| 11 | `state` | `character varying(64)` | 否 | `'ACTIVE'::character varying` | 业务状态；枚举 ACTIVE/REVOKED/EXPIRED |

**约束**

- `permission_assignment_effect_check`　`CHECK (((effect)::text = ANY ((ARRAY['ALLOW'::character varying, 'DENY'::character varying])::text[])))`
- `permission_assignment_granted_by_fkey`　`FOREIGN KEY (granted_by) REFERENCES iam.user_account(id) ON DELETE RESTRICT`
- `permission_assignment_permission_id_fkey`　`FOREIGN KEY (permission_id) REFERENCES iam.permission(id) ON DELETE RESTRICT`
- `permission_assignment_pkey`　`PRIMARY KEY (id)`
- `permission_assignment_state_check`　`CHECK (((state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'REVOKED'::character varying, 'EXPIRED'::character varying])::text[])))`
- `permission_assignment_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id) ON DELETE RESTRICT`

**索引**

- `CREATE INDEX ix_personal_permission ON iam.permission_assignment USING btree (user_id, state)`
- `CREATE UNIQUE INDEX permission_assignment_pkey ON iam.permission_assignment USING btree (id)`

### iam.role

平台、公盘、档案分域的基础角色定义

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | PK；稳定内部标识 |
| 2 | `module` | `character varying(64)` | 否 | — | 所属模块 |
| 3 | `code` | `character varying(64)` | 否 | — | 稳定业务代码 |
| 4 | `name` | `character varying(128)` | 否 | — | 显示名称 |
| 5 | `status` | `character varying(64)` | 否 | `'ACTIVE'::character varying` | 当前状态；枚举 ACTIVE/DISABLED |
| 6 | `permission_version` | `integer` | 否 | `1` | 权限配置版本 |
| 7 | `row_version` | `integer` | 否 | `1` | 乐观锁版本 |

**约束**

- `role_id_module_code_key`　`UNIQUE (id, module, code)`
- `role_module_code_key`　`UNIQUE (module, code)`
- `role_pkey`　`PRIMARY KEY (id)`
- `role_status_check`　`CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))`

**索引**

- `CREATE UNIQUE INDEX role_id_module_code_key ON iam.role USING btree (id, module, code)`
- `CREATE UNIQUE INDEX role_module_code_key ON iam.role USING btree (module, code)`
- `CREATE UNIQUE INDEX role_pkey ON iam.role USING btree (id)`

### iam.role_permission

角色与权限的多对多配置关系

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `role_id` | `uuid` | 否 | — | PK；角色标识；FK → iam.role.id |
| 2 | `permission_id` | `uuid` | 否 | — | PK；权限项标识；FK → iam.permission.id |
| 3 | `scope_policy` | `character varying(32)` | 否 | — | 受控范围策略 |
| 4 | `effect` | `character varying(64)` | 否 | — | 允许或拒绝；枚举 ALLOW/DENY |
| 5 | `version` | `integer` | 否 | `1` | 配置或授权版本 |
| 6 | `changed_by` | `uuid` | 否 | — | 变更经办人；FK → iam.user_account.id |
| 7 | `changed_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 变更时刻 |

**约束**

- `role_permission_changed_by_fkey`　`FOREIGN KEY (changed_by) REFERENCES iam.user_account(id) ON DELETE RESTRICT`
- `role_permission_effect_check`　`CHECK (((effect)::text = ANY ((ARRAY['ALLOW'::character varying, 'DENY'::character varying])::text[])))`
- `role_permission_permission_id_fkey`　`FOREIGN KEY (permission_id) REFERENCES iam.permission(id) ON DELETE RESTRICT`
- `role_permission_pkey`　`PRIMARY KEY (role_id, permission_id)`
- `role_permission_role_id_fkey`　`FOREIGN KEY (role_id) REFERENCES iam.role(id) ON DELETE RESTRICT`
- `role_permission_scope_policy_check`　`CHECK (((scope_policy)::text = ANY ((ARRAY['SELF'::character varying, 'OWN_DEPARTMENT'::character varying, 'DEPARTMENT_TREE'::character varying, 'COMPANY'::character varying, 'DELEGATED'::character varying])::text[])))`

**索引**

- `CREATE UNIQUE INDEX role_permission_pkey ON iam.role_permission USING btree (role_id, permission_id)`

### iam.service_binding

IT 管理的固定业务服务绑定；未维护时沿用部署配置，修改后无需重启

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 固定业务服务配置标识，用于再验证和并发版本检查 |
| 2 | `slot` | `character varying(32)` | 否 | — | 固定服务用途，禁止客户端扩展为任意程序或外部服务 |
| 3 | `service_identity_id` | `uuid` | 是 | — | 当前启用的专用身份；空值沿用环境配置 |
| 4 | `row_version` | `integer` | 否 | `1` | 并发修改版本 |
| 5 | `changed_by` | `uuid` | 是 | — | 最后维护的 IT 管理员 |
| 6 | `changed_at` | `timestamp with time zone` | 是 | — | 最后维护时间 |

**约束**

- `service_binding_changed_by_fkey`　`FOREIGN KEY (changed_by) REFERENCES iam.user_account(id)`
- `service_binding_pkey`　`PRIMARY KEY (id)`
- `service_binding_service_identity_id_fkey`　`FOREIGN KEY (service_identity_id) REFERENCES iam.service_identity(id)`
- `service_binding_slot_check`　`CHECK (((slot)::text = ANY ((ARRAY['DRIVE_SCANNER'::character varying, 'ARCHIVE_SCANNER'::character varying, 'PLATFORM_SCANNER'::character varying, 'OFFICE'::character varying])::text[])))`
- `service_binding_slot_key`　`UNIQUE (slot)`

**索引**

- `CREATE UNIQUE INDEX service_binding_pkey ON iam.service_binding USING btree (id)`
- `CREATE UNIQUE INDEX service_binding_slot_key ON iam.service_binding USING btree (slot)`

### iam.service_identity

扫描、处理、通知、备份等专用服务身份的范围和密钥引用

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | PK；稳定内部标识 |
| 2 | `service_type` | `character varying(64)` | 否 | — | 专用服务类别 |
| 3 | `name` | `character varying(128)` | 否 | — | 显示名称 |
| 4 | `allowed_module` | `character varying(64)` | 否 | — | 允许服务的模块 |
| 5 | `department_scope` | `uuid[]` | 否 | — | 获准部门标识集合 |
| 6 | `allowed_actions` | `character varying(32)[]` | 否 | — | 允许动作集合 |
| 7 | `credential_ref` | `character varying(256)` | 否 | — | 凭据库引用而非秘密值 |
| 8 | `credential_version` | `integer` | 否 | `1` | 凭据轮换版本 |
| 9 | `valid_until` | `timestamp with time zone` | 否 | — | 失效时刻 |
| 10 | `status` | `character varying(64)` | 否 | `'ACTIVE'::character varying` | 当前状态；枚举 ACTIVE/DISABLED |
| 11 | `row_version` | `integer` | 否 | `1` | 乐观锁版本 |

**约束**

- `service_identity_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX service_identity_pkey ON iam.service_identity USING btree (id)`

### iam.service_nonce

签名请求防重放随机数，有效窗口结束后可清理

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `service_identity_id` | `uuid` | 否 | — | 专用扫描服务身份 |
| 2 | `nonce` | `uuid` | 否 | — | 单次签名请求随机数 |
| 3 | `expires_at` | `timestamp with time zone` | 否 | — | 防重放窗口截止时刻 |

**约束**

- `service_nonce_pkey`　`PRIMARY KEY (service_identity_id, nonce)`
- `service_nonce_service_identity_id_fkey`　`FOREIGN KEY (service_identity_id) REFERENCES iam.service_identity(id)`

**索引**

- `CREATE INDEX ix_service_nonce_expiry ON iam.service_nonce USING btree (expires_at)`
- `CREATE UNIQUE INDEX service_nonce_pkey ON iam.service_nonce USING btree (service_identity_id, nonce)`

### iam.session

员工唯一有效登录会话

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | PK；稳定内部标识 |
| 2 | `user_id` | `uuid` | 否 | — | 员工标识；FK → iam.user_account.id |
| 3 | `token_hash` | `character varying(255)` | 否 | — | 会话令牌摘要 |
| 4 | `session_version` | `integer` | 否 | `1` | 登录代次 |
| 5 | `auth_version` | `integer` | 否 | `1` | 授权代次 |
| 6 | `last_activity_at` | `timestamp with time zone` | 否 | — | 最近有效业务操作时刻 |
| 7 | `issued_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 签发时刻 |
| 8 | `expires_at` | `timestamp with time zone` | 是 | — | 旧会话的绝对截止时刻；NULL 表示浏览器会话无固定时限 |
| 9 | `revoked_at` | `timestamp with time zone` | 是 | — | 撤销时刻 |
| 10 | `client_summary` | `jsonb` | 否 | — | 最少必要的客户端摘要 |

**约束**

- `session_check`　`CHECK ((expires_at > issued_at))`
- `session_pkey`　`PRIMARY KEY (id)`
- `session_token_hash_key`　`UNIQUE (token_hash)`
- `session_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id) ON DELETE RESTRICT`

**索引**

- `CREATE UNIQUE INDEX session_pkey ON iam.session USING btree (id)`
- `CREATE UNIQUE INDEX session_token_hash_key ON iam.session USING btree (token_hash)`
- `CREATE UNIQUE INDEX ux_live_session ON iam.session USING btree (user_id) WHERE (revoked_at IS NULL)`

### iam.user_account

员工统一账号及有效会话、授权版本的根状态

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | PK；稳定内部标识 |
| 2 | `employee_no` | `character varying(64)` | 否 | — | 公司工号 |
| 3 | `name` | `character varying(128)` | 否 | — | 显示名称 |
| 4 | `department_id` | `uuid` | 否 | — | 所属部门标识；FK → iam.department.id |
| 5 | `company_email` | `character varying(254)` | 否 | — | 固定公司邮箱 |
| 6 | `status` | `character varying(64)` | 否 | `'ACTIVE'::character varying` | 在职可用、临时停用或已离职；后两种均禁止认证 |
| 7 | `password_hash` | `character varying(255)` | 否 | — | 带独立盐的自适应密码散列 |
| 8 | `session_version` | `integer` | 否 | `1` | 登录代次 |
| 9 | `auth_version` | `integer` | 否 | `1` | 授权代次 |
| 10 | `password_setup_required` | `boolean` | 否 | `true` | 是否仅允许首次设密 |
| 11 | `login_lock_until` | `timestamp with time zone` | 是 | — | 密码登录暂停截止时间 |
| 12 | `row_version` | `integer` | 否 | `1` | 乐观锁版本 |
| 13 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻；本次详细设计补充 |
| 14 | `updated_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 最近修改时间；本次详细设计补充 |
| 15 | `it_shared_account` | `boolean` | 否 | `false` | 首次建库的 IT 通用账号，用于限定档案借阅特例 |
| 16 | `organization_name` | `character varying(200)` | 是 | — | 组织名称 |
| 17 | `job_title` | `character varying(128)` | 是 | — | 岗位名称 |
| 18 | `supervisor_id` | `uuid` | 是 | — | 直属上级标识 |
| 19 | `mobile_phone` | `character varying(32)` | 是 | — | 手机号码 |
| 20 | `contact_email` | `character varying(254)` | 是 | — | 联系邮箱 |

**约束**

- `user_account_check`　`CHECK (((auth_version > 0) AND (session_version > 0) AND (row_version > 0)))`
- `user_account_company_email_check`　`CHECK (((company_email)::text ~ '^[^@[:space:]]+@biolink[.]com$'::text))`
- `user_account_company_email_key`　`UNIQUE (company_email)`
- `user_account_department_id_fkey`　`FOREIGN KEY (department_id) REFERENCES iam.department(id) ON DELETE RESTRICT`
- `user_account_employee_no_key`　`UNIQUE (employee_no)`
- `user_account_pkey`　`PRIMARY KEY (id)`
- `user_account_status_check`　`CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying, 'DEPARTED'::character varying])::text[])))`
- `user_account_supervisor_id_fkey`　`FOREIGN KEY (supervisor_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE INDEX ix_user_department ON iam.user_account USING btree (department_id, id)`
- `CREATE UNIQUE INDEX user_account_company_email_key ON iam.user_account USING btree (company_email)`
- `CREATE UNIQUE INDEX user_account_employee_no_key ON iam.user_account USING btree (employee_no)`
- `CREATE UNIQUE INDEX user_account_pkey ON iam.user_account USING btree (id)`

**触发器**

- `CREATE TRIGGER drive_editor_identity_guard AFTER UPDATE OF auth_version, status ON iam.user_account FOR EACH ROW EXECUTE FUNCTION drive.revoke_editor_on_identity_change()`

### iam.user_role

员工在各模块和部门范围内的角色任职及历史

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | PK；稳定内部标识 |
| 2 | `user_id` | `uuid` | 否 | — | 员工标识；FK → iam.user_account.id |
| 3 | `role_id` | `uuid` | 否 | — | 角色标识；FK → iam.role.id |
| 4 | `department_id` | `uuid` | 是 | — | 所属部门标识；FK → iam.department.id |
| 5 | `valid_from` | `timestamp with time zone` | 否 | — | 生效时刻 |
| 6 | `valid_until` | `timestamp with time zone` | 是 | — | 失效时刻 |
| 7 | `state` | `character varying(64)` | 否 | `'ACTIVE'::character varying` | 业务状态；枚举 ACTIVE/ENDED |
| 8 | `assigned_by` | `uuid` | 否 | — | 任职配置人；FK → iam.user_account.id |
| 9 | `approval_ref` | `character varying(256)` | 是 | — | 批准依据标识 |
| 10 | `handover_ref` | `character varying(256)` | 是 | — | 交接记录标识 |
| 11 | `module` | `character varying(64)` | 否 | — | 所属模块；本次详细设计补充 |
| 12 | `role_code` | `character varying(64)` | 否 | — | 角色稳定代码的受控冗余列；本次详细设计补充 |

**约束**

- `user_role_assigned_by_fkey`　`FOREIGN KEY (assigned_by) REFERENCES iam.user_account(id) ON DELETE RESTRICT`
- `user_role_check`　`CHECK (((valid_until IS NULL) OR (valid_until >= valid_from)))`
- `user_role_department_id_fkey`　`FOREIGN KEY (department_id) REFERENCES iam.department(id) ON DELETE RESTRICT`
- `user_role_pkey`　`PRIMARY KEY (id)`
- `user_role_role_id_fkey`　`FOREIGN KEY (role_id) REFERENCES iam.role(id) ON DELETE RESTRICT`
- `user_role_role_id_module_role_code_fkey`　`FOREIGN KEY (role_id, module, role_code) REFERENCES iam.role(id, module, code)`
- `user_role_state_check`　`CHECK (((state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'ENDED'::character varying])::text[])))`
- `user_role_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id) ON DELETE RESTRICT`

**索引**

- `CREATE INDEX ix_role_users ON iam.user_role USING btree (role_id, state, user_id)`
- `CREATE INDEX ix_user_role_lookup ON iam.user_role USING btree (user_id, state, module)`
- `CREATE UNIQUE INDEX user_role_pkey ON iam.user_role USING btree (id)`
- `CREATE UNIQUE INDEX ux_department_archivist ON iam.user_role USING btree (department_id) WHERE (((module)::text = 'ARCHIVE'::text) AND ((role_code)::text = 'DEPARTMENT_ARCHIVIST'::text) AND ((state)::text = 'ACTIVE'::text))`
- `CREATE UNIQUE INDEX ux_drive_single_role ON iam.user_role USING btree (user_id) WHERE (((module)::text = 'DRIVE'::text) AND ((state)::text = 'ACTIVE'::text))`
- `CREATE UNIQUE INDEX ux_user_role_active ON iam.user_role USING btree (user_id, role_id, COALESCE(department_id, '00000000-0000-0000-0000-000000000000'::uuid)) WHERE ((state)::text = 'ACTIVE'::text)`

### iam.valid_login_session

过滤已撤销与已过期的登录会话；调用方另核对账号状态及授权代次

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 由视图决定 | — | 记录标识 |
| 2 | `user_id` | `uuid` | 由视图决定 | — | 账号标识 |
| 3 | `token_hash` | `character varying(255)` | 由视图决定 | — | 凭据摘要 |
| 4 | `session_version` | `integer` | 由视图决定 | — | 会话版本 |
| 5 | `auth_version` | `integer` | 由视图决定 | — | 授权版本 |

```sql
SELECT id,
    user_id,
    token_hash,
    session_version,
    auth_version
   FROM iam.session
  WHERE revoked_at IS NULL AND (expires_at IS NULL OR expires_at > CURRENT_TIMESTAMP AND last_activity_at > (CURRENT_TIMESTAMP - '00:30:00'::interval));
```

### iam.work_calendar

借阅计算固定引用的公司工作日与调休日历版本

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `calendar_version` | `integer` | 否 | — | 固定公司工作日历版本 |
| 2 | `calendar_date` | `date` | 否 | — | 公司日历日期 |
| 3 | `is_workday` | `boolean` | 否 | — | 是否计入工作日 |
| 4 | `holiday_name` | `character varying(64)` | 是 | — | 节假日或调休说明 |
| 5 | `published_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 版本发布时刻 |
| 6 | `published_by` | `uuid` | 否 | — | 版本发布人 |
| 7 | `change_reason` | `text` | 否 | — | 变更依据说明 |
| 8 | `approval_reference` | `character varying(256)` | 是 | — | 该日历版本的公司批准依据 |

**约束**

- `work_calendar_calendar_version_check`　`CHECK ((calendar_version > 0))`
- `work_calendar_pkey`　`PRIMARY KEY (calendar_version, calendar_date)`
- `work_calendar_published_by_fkey`　`FOREIGN KEY (published_by) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX work_calendar_pkey ON iam.work_calendar USING btree (calendar_version, calendar_date)`

**触发器**

- `CREATE TRIGGER calendar_immutable BEFORE DELETE OR UPDATE ON iam.work_calendar FOR EACH ROW EXECUTE FUNCTION workflow.reject_rewrite()`


## ops

### ops.account_message

账号凭据和技术告警事务发件箱；凭据AES-GCM加密，发送或过期后清除密文

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 服务器生成的稳定标识 |
| 2 | `user_id` | `uuid` | 是 | — | 关联账号；未知账号流程为空 |
| 3 | `challenge_id` | `uuid` | 是 | — | 临时密码或找回流程引用 |
| 4 | `kind` | `character varying(32)` | 否 | — | 受控消息类型 |
| 5 | `channel` | `character varying(16)` | 否 | — | 邮件或钉钉通道 |
| 6 | `recipient` | `character varying(254)` | 是 | — | 绑定公司邮箱，不由匿名请求指定 |
| 7 | `payload` | `text` | 是 | — | 短期AES-GCM密文，不存明文凭据 |
| 8 | `state` | `character varying(16)` | 否 | `'PENDING'::character varying` | 真实投递状态 |
| 9 | `attempts` | `integer` | 否 | `0` | 累计发送尝试次数 |
| 10 | `next_run_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 最早重试时间 |
| 11 | `lease_token` | `uuid` | 是 | — | 当前领取者租约 |
| 12 | `lease_until` | `timestamp with time zone` | 是 | — | 领取截止时间 |
| 13 | `expires_at` | `timestamp with time zone` | 否 | — | 到期后不可验证或投递 |
| 14 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 实际创建时间 |
| 15 | `sent_at` | `timestamp with time zone` | 是 | — | 最近发码或通道接受时刻 |
| 16 | `last_error` | `character varying(64)` | 是 | — | 不含外部响应和秘密的错误代码 |
| 17 | `row_version` | `integer` | 否 | `1` | 管理重试并发版本 |
| 18 | `cycle_attempts` | `integer` | 否 | `0` | 本轮自动尝试次数；人工重试只重置本字段，累计attempts保留 |

**约束**

- `account_message_channel_check`　`CHECK (((channel)::text = ANY ((ARRAY['MAIL'::character varying, 'DINGTALK'::character varying])::text[])))`
- `account_message_pkey`　`PRIMARY KEY (id)`
- `account_message_state_check`　`CHECK (((state)::text = ANY ((ARRAY['PENDING'::character varying, 'RUNNING'::character varying, 'RETRY'::character varying, 'SENT'::character varying, 'MANUAL'::character varying, 'CANCELLED'::character varying])::text[])))`
- `account_message_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE INDEX account_message_due ON ops.account_message USING btree (next_run_at, id) WHERE ((state)::text = ANY ((ARRAY['PENDING'::character varying, 'RETRY'::character varying, 'RUNNING'::character varying])::text[]))`
- `CREATE UNIQUE INDEX account_message_pkey ON ops.account_message USING btree (id)`
- `CREATE INDEX account_message_user_time ON ops.account_message USING btree (user_id, kind, created_at DESC)`

**触发器**

- `CREATE TRIGGER account_login_alert AFTER INSERT ON ops.account_message FOR EACH ROW EXECUTE FUNCTION ops.capture_login_alert()`

### ops.audit_archive_run

封存月份的双副本归档任务；核验失败保留原在线记录，不自动删除

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `month_start` | `date` | 否 | — | 月份起始日 |
| 3 | `requester_id` | `uuid` | 否 | — | 发起人标识 |
| 4 | `auth_version` | `integer` | 否 | — | 授权版本 |
| 5 | `state` | `character varying(16)` | 否 | `'QUEUED'::character varying` | 状态 |
| 6 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时间 |
| 7 | `finished_at` | `timestamp with time zone` | 是 | — | 结束时间 |
| 8 | `lease_token` | `uuid` | 是 | — | 任务租约标识 |
| 9 | `lease_until` | `timestamp with time zone` | 是 | — | 租约截止时间 |
| 10 | `sha256` | `character(64)` | 是 | — | 两份压缩归档共同的SHA256摘要，不包含本地私有路径 |
| 11 | `byte_size` | `bigint` | 是 | — | 字节数 |
| 12 | `row_counts` | `jsonb` | 是 | — | 归档文件逐行解压复核后的各表数量 |
| 13 | `error_code` | `character varying(64)` | 是 | — | 失败代码 |

**约束**

- `audit_archive_run_month_start_fkey`　`FOREIGN KEY (month_start) REFERENCES ops.audit_month(month_start)`
- `audit_archive_run_pkey`　`PRIMARY KEY (id)`
- `audit_archive_run_requester_id_fkey`　`FOREIGN KEY (requester_id) REFERENCES iam.user_account(id)`
- `audit_archive_run_state_check`　`CHECK (((state)::text = ANY ((ARRAY['QUEUED'::character varying, 'RUNNING'::character varying, 'ARCHIVED'::character varying, 'FAILED'::character varying, 'MANUAL'::character varying])::text[])))`

**索引**

- `CREATE UNIQUE INDEX audit_archive_active_month ON ops.audit_archive_run USING btree (month_start) WHERE ((state)::text = ANY ((ARRAY['QUEUED'::character varying, 'RUNNING'::character varying, 'ARCHIVED'::character varying])::text[]))`
- `CREATE UNIQUE INDEX audit_archive_run_pkey ON ops.audit_archive_run USING btree (id)`

### ops.audit_capacity_sample

后台按小时采样表及索引容量、数据库所在卷剩余量；估算条数不替代精确审计统计

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `sampled_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 采样时间 |
| 3 | `total_bytes` | `bigint` | 否 | — | 总字节数 |
| 4 | `available_bytes` | `bigint` | 否 | — | 可用空间，字节 |
| 5 | `filesystem_total_bytes` | `bigint` | 否 | — | 文件系统总大小，字节 |
| 6 | `estimated_rows` | `bigint` | 否 | — | 估计行数 |
| 7 | `state` | `character varying(16)` | 否 | — | 状态 |
| 8 | `details` | `jsonb` | 否 | — | 详情 |

**约束**

- `audit_capacity_sample_pkey`　`PRIMARY KEY (id)`
- `audit_capacity_sample_state_check`　`CHECK (((state)::text = ANY ((ARRAY['NORMAL'::character varying, 'WARNING'::character varying, 'CRITICAL'::character varying])::text[])))`

**索引**

- `CREATE UNIQUE INDEX audit_capacity_sample_pkey ON ops.audit_capacity_sample USING btree (id)`
- `CREATE INDEX audit_capacity_time ON ops.audit_capacity_sample USING btree (sampled_at DESC)`

### ops.audit_event

审计事实，按发生时间分区

分区键为 `RANGE (occurred_at)`。

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | PK；稳定内部标识 |
| 2 | `event_id` | `uuid` | 否 | — | 业务事件去重标识 |
| 3 | `occurred_at` | `timestamp with time zone` | 否 | — | 实际发生时刻 |
| 4 | `ingested_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 服务接收入库时刻 |
| 5 | `actor_id` | `uuid` | 是 | — | 实际操作者 |
| 6 | `on_behalf_of_id` | `uuid` | 是 | — | 被代办的原批准人 |
| 7 | `module` | `character varying(64)` | 否 | — | 所属模块 |
| 8 | `resource_type` | `character varying(64)` | 否 | — | 资源类别 |
| 9 | `resource_id` | `uuid` | 是 | — | 业务对象标识 |
| 10 | `resource_version` | `integer` | 是 | — | 动作对应的业务版本 |
| 11 | `action` | `character varying(64)` | 否 | — | 获准或实际执行的动作 |
| 12 | `result` | `character varying(64)` | 否 | — | 真实操作或处理结果 |
| 13 | `authorization_source` | `character varying(64)` | 是 | — | 授权来源标识摘要 |
| 14 | `request_id` | `uuid` | 否 | — | 请求追踪标识 |
| 15 | `application_id` | `uuid` | 是 | — | 关联业务申请标识 |
| 16 | `retention_until` | `timestamp with time zone` | 是 | — | 记录保留截止时间 |
| 17 | `record_kind` | `character varying(64)` | 否 | — | 审计事实或幂等回执类别；枚举 BUSINESS_EVENT/SECURITY_EVENT/IDEMPOTENCY_RECEIPT；本次详细设计补充 |
| 18 | `operation_key` | `character varying(256)` | 是 | — | 本次写操作的稳定幂等键；本次详细设计补充 |
| 19 | `request_digest` | `character(64)` | 是 | — | 规范化请求载荷摘要；本次详细设计补充 |
| 20 | `operation_result` | `jsonb` | 是 | — | 仅保存对象标识状态及错误码的幂等回执；本次详细设计补充 |
| 21 | `severity` | `character varying(16)` | 否 | `'INFO'::character varying` | 实际事件级别；不影响必须记录的事件；枚举 INFO/WARN/ERROR/CRITICAL；V1.1复核补充 |
| 22 | `actor_service_id` | `uuid` | 是 | — | 内部专用服务实际主体，与员工actor_id互斥；匿名拒绝事件可均空；V1.1复核补充；FK → iam.service_identity.id |

**约束**

- `audit_event_actor_service_id_fkey1`　`FOREIGN KEY (actor_service_id) REFERENCES iam.service_identity(id)`
- `audit_event_check`　`CHECK (((actor_id IS NULL) OR (actor_service_id IS NULL)))`
- `audit_event_record_kind_check`　`CHECK (((record_kind)::text = ANY ((ARRAY['BUSINESS_EVENT'::character varying, 'SECURITY_EVENT'::character varying, 'IDEMPOTENCY_RECEIPT'::character varying])::text[])))`
- `audit_event_severity_check`　`CHECK (((severity)::text = ANY ((ARRAY['INFO'::character varying, 'WARN'::character varying, 'ERROR'::character varying, 'CRITICAL'::character varying])::text[])))`
- `audit_event_time_pk`　`PRIMARY KEY (id, occurred_at)`

**索引**

- `CREATE UNIQUE INDEX audit_event_time_pk ON ONLY ops.audit_event USING btree (id, occurred_at)`
- `CREATE INDEX audit_month_actor_time ON ONLY ops.audit_event USING btree (actor_id, occurred_at DESC, id DESC)`
- `CREATE INDEX audit_month_export ON ONLY ops.audit_event USING btree (actor_id, resource_id) WHERE (((resource_type)::text = 'AUDIT_EXPORT'::text) AND ((action)::text = 'EXPORT_AUDIT'::text) AND ((result)::text = 'SUCCEEDED'::text))`
- `CREATE INDEX audit_month_module_time ON ONLY ops.audit_event USING btree (module, occurred_at DESC, id DESC) WHERE ((record_kind)::text <> 'IDEMPOTENCY_RECEIPT'::text)`
- `CREATE INDEX audit_month_operation ON ONLY ops.audit_event USING btree (actor_id, operation_key) WHERE ((record_kind)::text = 'IDEMPOTENCY_RECEIPT'::text)`
- `CREATE INDEX audit_month_request ON ONLY ops.audit_event USING btree (request_id)`
- `CREATE INDEX audit_month_resource ON ONLY ops.audit_event USING btree (module, resource_type, resource_id, occurred_at DESC)`

**触发器**

- `CREATE TRIGGER audit_00_month_open BEFORE INSERT ON ops.audit_event FOR EACH ROW EXECUTE FUNCTION ops.audit_month_open()`
- `CREATE TRIGGER audit_01_global_identity BEFORE INSERT ON ops.audit_event FOR EACH ROW EXECUTE FUNCTION ops.audit_global_identity()`
- `CREATE TRIGGER audit_immutable BEFORE DELETE OR UPDATE ON ops.audit_event FOR EACH ROW EXECUTE FUNCTION ops.reject_audit_rewrite()`
- `CREATE TRIGGER audit_no_truncate BEFORE TRUNCATE ON ops.audit_event FOR EACH STATEMENT EXECUTE FUNCTION ops.reject_audit_rewrite()`
- `CREATE TRIGGER audit_scope_capture AFTER INSERT ON ops.audit_event FOR EACH ROW EXECUTE FUNCTION ops.capture_audit_scope()`
- `CREATE TRIGGER audit_security_signal AFTER INSERT ON ops.audit_event FOR EACH ROW EXECUTE FUNCTION ops.capture_security_signal()`

### ops.audit_export

绑定查询条件和时间截点的短期导出票据，交付时重新鉴权

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 随机查询票据标识，不单独构成下载授权 |
| 2 | `user_id` | `uuid` | 否 | — | 只允许发起查询的本人申请和下载 |
| 3 | `filters` | `jsonb` | 否 | — | 入口已校验的查询条件，导出不可替换 |
| 4 | `cutoff` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 查询时点，后续新增记录不混入本次导出 |
| 5 | `expires_at` | `timestamp with time zone` | 否 | `(CURRENT_TIMESTAMP + '00:10:00'::interval)` | 十分钟有效期，失效票据不延寿 |

**约束**

- `audit_export_pkey`　`PRIMARY KEY (id)`
- `audit_export_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE INDEX audit_export_expiry ON ops.audit_export USING btree (expires_at, id)`
- `CREATE UNIQUE INDEX audit_export_pkey ON ops.audit_export USING btree (id)`

### ops.audit_identity

跨月事件编号与幂等键全局去重，只追加且纳入备份

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `event_id` | `uuid` | 否 | — | 关联事件标识 |
| 3 | `occurred_at` | `timestamp with time zone` | 否 | — | 业务发生时间 |
| 4 | `actor_id` | `uuid` | 是 | — | 操作人标识 |
| 5 | `operation_key` | `character varying(256)` | 是 | — | 操作关联键 |

**约束**

- `audit_identity_event_id_key`　`UNIQUE (event_id)`
- `audit_identity_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX audit_identity_event_id_key ON ops.audit_identity USING btree (event_id)`
- `CREATE INDEX audit_identity_month ON ops.audit_identity USING btree (occurred_at, id)`
- `CREATE UNIQUE INDEX audit_identity_operation ON ops.audit_identity USING btree (actor_id, operation_key) WHERE (operation_key IS NOT NULL)`
- `CREATE UNIQUE INDEX audit_identity_pkey ON ops.audit_identity USING btree (id)`

**触发器**

- `CREATE TRIGGER audit_immutable BEFORE DELETE OR UPDATE ON ops.audit_identity FOR EACH ROW EXECUTE FUNCTION ops.reject_audit_rewrite()`
- `CREATE TRIGGER audit_no_truncate BEFORE TRUNCATE ON ops.audit_identity FOR EACH STATEMENT EXECUTE FUNCTION ops.reject_audit_rewrite()`

### ops.audit_month

UTC自然月；封存后禁止追加，归档仍保持在线查询，不自动分离或删除

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `month_start` | `date` | 否 | — | UTC月初日期，同时作为分区及归档批次边界 |
| 2 | `state` | `character varying(16)` | 否 | `'OPEN'::character varying` | 可追加、已封存、双副本归档完成 |
| 3 | `sealed_at` | `timestamp with time zone` | 是 | — | 等所有在途追加事务完成后封存的时刻 |
| 4 | `archived_at` | `timestamp with time zone` | 是 | — | 两份归档均完成摘要及逐行核验的时刻 |

**约束**

- `audit_month_month_start_check`　`CHECK ((EXTRACT(day FROM month_start) = (1)::numeric))`
- `audit_month_pkey`　`PRIMARY KEY (month_start)`
- `audit_month_state_check`　`CHECK (((state)::text = ANY ((ARRAY['OPEN'::character varying, 'SEALED'::character varying, 'ARCHIVED'::character varying])::text[])))`

**索引**

- `CREATE UNIQUE INDEX audit_month_pkey ON ops.audit_month USING btree (month_start)`

### ops.audit_page_cursor

随机游标绑定本人查询票据及稳定排序锚点；十分钟后随票据回收

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `query_id` | `uuid` | 否 | — | 查询标识 |
| 3 | `anchor_time` | `timestamp with time zone` | 是 | — | 翻页锚点时间 |
| 4 | `anchor_id` | `uuid` | 是 | — | 翻页锚点标识 |
| 5 | `page_ids` | `uuid[]` | 是 | — | 首次读取时固定的有权记录编号；NULL为未读取，空数组为已读取的空页，每次返回仍重新授权 |
| 6 | `next_cursor_id` | `uuid` | 是 | — | 同一查询内下一页的随机游标；随原票据到期回收，不对外接受修改 |

**约束**

- `audit_page_cursor_check`　`CHECK (((anchor_time IS NULL) = (anchor_id IS NULL)))`
- `audit_page_cursor_pkey`　`PRIMARY KEY (id)`
- `audit_page_cursor_query_id_fkey`　`FOREIGN KEY (query_id) REFERENCES ops.audit_export(id) ON DELETE CASCADE`

**索引**

- `CREATE INDEX audit_cursor_ticket ON ops.audit_page_cursor USING btree (query_id)`
- `CREATE UNIQUE INDEX audit_page_cursor_pkey ON ops.audit_page_cursor USING btree (id)`

### ops.audit_retention

最低保留年限，只能延长；本期不自动删除日志

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `boolean` | 否 | `true` | 单一全局保留策略 |
| 2 | `interaction_years` | `integer` | 否 | `3` | 界面意图最低保留年数，不小于三年 |
| 3 | `business_years` | `integer` | 否 | `3` | 平台与公盘关键事实最低保留年数，档案不受此上限约束 |
| 4 | `row_version` | `integer` | 否 | `1` | 策略并发修改版本 |

**约束**

- `audit_retention_business_years_check`　`CHECK ((business_years >= 3))`
- `audit_retention_id_check`　`CHECK (id)`
- `audit_retention_interaction_years_check`　`CHECK ((interaction_years >= 3))`
- `audit_retention_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX audit_retention_pkey ON ops.audit_retention USING btree (id)`

**触发器**

- `CREATE TRIGGER retention_extend_only BEFORE UPDATE ON ops.audit_retention FOR EACH ROW EXECUTE FUNCTION ops.retention_extend_only()`

### ops.audit_scope

审计事件发生时的目录和部门范围快照

分区键为 `RANGE (occurred_at)`。

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `event_id` | `uuid` | 否 | — | 关联事件标识 |
| 2 | `department_ids` | `uuid[]` | 否 | `'{}'::uuid[]` | 部门标识集合 |
| 3 | `folder_id` | `uuid` | 是 | — | 目录标识 |
| 4 | `occurred_at` | `timestamp with time zone` | 否 | — | 与原事实一致的分区时间，查询不得只凭事件编号跨月联接 |

**约束**

- `audit_scope_event_id_occurred_at_fkey`　`FOREIGN KEY (event_id, occurred_at) REFERENCES ops.audit_event(id, occurred_at)`
- `audit_scope_event_id_occurred_at_fkey1`　`FOREIGN KEY (event_id, occurred_at) REFERENCES ops.audit_event_202612(id, occurred_at)`
- `audit_scope_event_id_occurred_at_fkey10`　`FOREIGN KEY (event_id, occurred_at) REFERENCES ops.audit_event_202709(id, occurred_at)`
- `audit_scope_event_id_occurred_at_fkey11`　`FOREIGN KEY (event_id, occurred_at) REFERENCES ops.audit_event_202710(id, occurred_at)`
- `audit_scope_event_id_occurred_at_fkey12`　`FOREIGN KEY (event_id, occurred_at) REFERENCES ops.audit_event_202711(id, occurred_at)`
- `audit_scope_event_id_occurred_at_fkey13`　`FOREIGN KEY (event_id, occurred_at) REFERENCES ops.audit_event_202712(id, occurred_at)`
- `audit_scope_event_id_occurred_at_fkey2`　`FOREIGN KEY (event_id, occurred_at) REFERENCES ops.audit_event_202701(id, occurred_at)`
- `audit_scope_event_id_occurred_at_fkey3`　`FOREIGN KEY (event_id, occurred_at) REFERENCES ops.audit_event_202702(id, occurred_at)`
- `audit_scope_event_id_occurred_at_fkey4`　`FOREIGN KEY (event_id, occurred_at) REFERENCES ops.audit_event_202703(id, occurred_at)`
- `audit_scope_event_id_occurred_at_fkey5`　`FOREIGN KEY (event_id, occurred_at) REFERENCES ops.audit_event_202704(id, occurred_at)`
- `audit_scope_event_id_occurred_at_fkey6`　`FOREIGN KEY (event_id, occurred_at) REFERENCES ops.audit_event_202705(id, occurred_at)`
- `audit_scope_event_id_occurred_at_fkey7`　`FOREIGN KEY (event_id, occurred_at) REFERENCES ops.audit_event_202706(id, occurred_at)`
- `audit_scope_event_id_occurred_at_fkey8`　`FOREIGN KEY (event_id, occurred_at) REFERENCES ops.audit_event_202707(id, occurred_at)`
- `audit_scope_event_id_occurred_at_fkey9`　`FOREIGN KEY (event_id, occurred_at) REFERENCES ops.audit_event_202708(id, occurred_at)`
- `audit_scope_time_pk`　`PRIMARY KEY (event_id, occurred_at)`

**索引**

- `CREATE INDEX audit_month_scope_departments ON ONLY ops.audit_scope USING gin (department_ids)`
- `CREATE INDEX audit_month_scope_folder ON ONLY ops.audit_scope USING btree (folder_id, event_id)`
- `CREATE UNIQUE INDEX audit_scope_time_pk ON ONLY ops.audit_scope USING btree (event_id, occurred_at)`

**触发器**

- `CREATE TRIGGER audit_immutable BEFORE DELETE OR UPDATE ON ops.audit_scope FOR EACH ROW EXECUTE FUNCTION ops.reject_audit_rewrite()`
- `CREATE TRIGGER audit_no_truncate BEFORE TRUNCATE ON ops.audit_scope FOR EACH STATEMENT EXECUTE FUNCTION ops.reject_audit_rewrite()`
- `CREATE TRIGGER audit_scope_month_open BEFORE INSERT ON ops.audit_scope FOR EACH ROW EXECUTE FUNCTION ops.audit_month_open()`

### ops.auth_throttle

多实例共享的认证失败保护计数器，窗口过期可清理

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `bucket` | `character varying(64)` | 否 | — | HMAC 化账号或来源标识，不是身份凭据 |
| 2 | `attempts` | `integer` | 否 | `0` | 十五分钟窗口的失败次数 |
| 3 | `window_start` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 计数窗口开始时刻 |
| 4 | `blocked_until` | `timestamp with time zone` | 是 | — | 五次失败后的暂停截止时刻 |

**约束**

- `auth_throttle_pkey`　`PRIMARY KEY (bucket)`

**索引**

- `CREATE UNIQUE INDEX auth_throttle_pkey ON ops.auth_throttle USING btree (bucket)`

### ops.backup_plan

每日排队计划，执行仍需要停机维护窗口，默认保留30天

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `boolean` | 否 | `true` | 记录标识 |
| 2 | `enabled` | `boolean` | 否 | `false` | 启用标记 |
| 3 | `hour_shanghai` | `integer` | 否 | `2` | 上海时间的维护窗口开始小时，以后一小时内可启动手工维护和每日备份 |
| 4 | `retention_days` | `integer` | 否 | `30` | 新备份最低保留天数，修改不缩短已有备份期限 |
| 5 | `changed_by` | `uuid` | 是 | — | 变更人标识 |
| 6 | `row_version` | `integer` | 否 | `1` | 行版本 |

**约束**

- `backup_plan_changed_by_fkey`　`FOREIGN KEY (changed_by) REFERENCES iam.user_account(id)`
- `backup_plan_hour_shanghai_check`　`CHECK (((hour_shanghai >= 0) AND (hour_shanghai <= 23)))`
- `backup_plan_id_check`　`CHECK (id)`
- `backup_plan_pkey`　`PRIMARY KEY (id)`
- `backup_plan_retention_days_check`　`CHECK (((retention_days >= 1) AND (retention_days <= 3650)))`

**索引**

- `CREATE UNIQUE INDEX backup_plan_pkey ON ops.backup_plan USING btree (id)`

### ops.backup_point

实际完整核验后登记的独立备份；不等于生产高可用保护点

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时间 |
| 3 | `verified_at` | `timestamp with time zone` | 否 | — | 核验时间 |
| 4 | `retain_until` | `timestamp with time zone` | 否 | — | 备份保留截止，当前只提醒到期，不自动删除业务或备份 |
| 5 | `dump_sha256` | `character(64)` | 否 | — | 数据库备份文件 SHA-256 |
| 6 | `table_count` | `integer` | 否 | — | 表数 |
| 7 | `object_count` | `bigint` | 否 | — | 存储对象数 |
| 8 | `file_count` | `bigint` | 否 | — | 文件数 |
| 9 | `scope` | `character varying(32)` | 否 | `'LOCAL_ISOLATED_REHEARSAL'::character varying` | 备份范围 |

**约束**

- `backup_point_check`　`CHECK ((retain_until > created_at))`
- `backup_point_id_fkey`　`FOREIGN KEY (id) REFERENCES ops.maintenance_run(id)`
- `backup_point_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX backup_point_pkey ON ops.backup_point USING btree (id)`

**触发器**

- `CREATE TRIGGER backup_point_immutable BEFORE DELETE OR UPDATE ON ops.backup_point FOR EACH ROW EXECUTE FUNCTION ops.reject_audit_rewrite()`

### ops.business_notification

事务内生成的最小业务通知，只含类型与受控引用，不复制秘密题名

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定记录标识 |
| 2 | `event_key` | `character varying(512)` | 否 | — | 同一业务事实和接收人的去重键 |
| 3 | `user_id` | `uuid` | 否 | — | 明确的通知接收员工 |
| 4 | `source_kind` | `character varying(32)` | 否 | — | 受支持的流程、电子提醒或实物事项来源 |
| 5 | `source_id` | `uuid` | 否 | — | 来源标识，通知引用不授予读取权限 |
| 6 | `source_version` | `character varying(128)` | 是 | — | 待办绑定原审批任职记录；结果绑定原不可变路线，补批不会复活或吞并旧通知 |
| 7 | `source_state` | `character varying(32)` | 是 | — | 结果通知所对应的真实流程状态 |
| 8 | `kind` | `character varying(64)` | 否 | — | 由固定安全模板解释的通知种类 |
| 9 | `state` | `character varying(16)` | 否 | `'UNREAD'::character varying` | 本人已读状态或独立投递状态 |
| 10 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 首次创建时间 |
| 11 | `read_at` | `timestamp with time zone` | 是 | — | 本人首次确认已读时间 |

**约束**

- `business_notification_event_key_key`　`UNIQUE (event_key)`
- `business_notification_pkey`　`PRIMARY KEY (id)`
- `business_notification_source_kind_check`　`CHECK (((source_kind)::text = ANY ((ARRAY['WORKFLOW_STEP'::character varying, 'WORKFLOW_INSTANCE'::character varying, 'ELECTRONIC_REMINDER'::character varying, 'PHYSICAL_NOTICE'::character varying, 'CATALOG_CHANGE'::character varying, 'RETENTION'::character varying, 'EVIDENCE_DECISION'::character varying])::text[])))`
- `business_notification_state_check`　`CHECK (((state)::text = ANY ((ARRAY['UNREAD'::character varying, 'READ'::character varying, 'CANCELLED'::character varying])::text[])))`
- `business_notification_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX business_notification_event_key_key ON ops.business_notification USING btree (event_key)`
- `CREATE UNIQUE INDEX business_notification_pkey ON ops.business_notification USING btree (id)`
- `CREATE INDEX ix_business_notice_person ON ops.business_notification USING btree (user_id, state, created_at DESC, id)`

### ops.deployment_settings

平台IT受再验证、版本控制和审计约束的部署运行配置，不保存明文密码

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `section` | `character varying(24)` | 否 | — | 配置分区 |
| 3 | `settings` | `jsonb` | 否 | `'{}'::jsonb` | 固定配置白名单，空字符串明确清除已有配置 |
| 4 | `row_version` | `integer` | 否 | `1` | 行版本 |
| 5 | `changed_by` | `uuid` | 是 | — | 变更人标识 |
| 6 | `changed_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 变更时间 |

**约束**

- `deployment_settings_changed_by_fkey`　`FOREIGN KEY (changed_by) REFERENCES iam.user_account(id)`
- `deployment_settings_pkey`　`PRIMARY KEY (id)`
- `deployment_settings_section_key`　`UNIQUE (section)`

**索引**

- `CREATE UNIQUE INDEX deployment_settings_pkey ON ops.deployment_settings USING btree (id)`
- `CREATE UNIQUE INDEX deployment_settings_section_key ON ops.deployment_settings USING btree (section)`

### ops.import_batch

受范围限制的台账预检批次；档案全部新增后仍须质量检查及独立复核

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定内部标识 |
| 2 | `import_type` | `character varying(16)` | 否 | — | 导入领域类型 |
| 3 | `upload_object_id` | `uuid` | 是 | — | 通过真实检测的台账对象 |
| 4 | `template_version` | `character varying(64)` | 否 | — | 固定模板版本 |
| 5 | `department_scope` | `uuid[]` | 否 | — | 批准的部门集合 |
| 6 | `created_by` | `uuid` | 否 | — | 实际登记员工 |
| 7 | `state` | `character varying(24)` | 否 | — | 受控业务状态 |
| 8 | `row_count` | `integer` | 否 | — | 有效原表行数 |
| 9 | `error_count` | `integer` | 否 | — | 错误行数 |
| 10 | `validation_digest` | `character(64)` | 否 | — | 整批输入与规则预检摘要 |
| 11 | `row_version` | `integer` | 否 | `1` | 并发修改版本 |
| 12 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 登记时刻 |
| 13 | `confirmed_at` | `timestamp with time zone` | 是 | — | 确认提交时刻 |
| 14 | `withdrawn_at` | `timestamp with time zone` | 是 | — | 撤回时刻 |
| 15 | `reason` | `text` | 是 | — | 操作原因 |

**约束**

- `ck_import_batch_source`　`CHECK (((upload_object_id IS NOT NULL) OR ((import_type)::text = 'EMPLOYEE'::text)))`
- `import_batch_created_by_fkey`　`FOREIGN KEY (created_by) REFERENCES iam.user_account(id)`
- `import_batch_created_by_upload_object_id_import_type_key`　`UNIQUE (created_by, upload_object_id, import_type)`
- `import_batch_import_type_check`　`CHECK (((import_type)::text = ANY ((ARRAY['EMPLOYEE'::character varying, 'DEPARTMENT'::character varying, 'ARCHIVE'::character varying])::text[])))`
- `import_batch_pkey`　`PRIMARY KEY (id)`
- `import_batch_row_count_check`　`CHECK (((row_count >= 0) AND (row_count <= 1000)))`
- `import_batch_state_check`　`CHECK (((state)::text = ANY ((ARRAY['INVALID'::character varying, 'READY'::character varying, 'CONFIRMED'::character varying, 'WITHDRAWN'::character varying])::text[])))`
- `import_batch_upload_object_id_fkey`　`FOREIGN KEY (upload_object_id) REFERENCES storage.object(id)`

**索引**

- `CREATE UNIQUE INDEX import_batch_created_by_upload_object_id_import_type_key ON ops.import_batch USING btree (created_by, upload_object_id, import_type)`
- `CREATE UNIQUE INDEX import_batch_pkey ON ops.import_batch USING btree (id)`
- `CREATE INDEX ix_import_owner ON ops.import_batch USING btree (created_by, created_at DESC, id)`
- `CREATE INDEX ix_import_scope ON ops.import_batch USING gin (department_scope)`

**触发器**

- `CREATE TRIGGER import_batch_snapshot BEFORE DELETE OR UPDATE ON ops.import_batch FOR EACH ROW EXECUTE FUNCTION ops.guard_import_snapshot()`

### ops.import_row

原表行号、只读输入、字段错误及逐行结果，不存口令

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `batch_id` | `uuid` | 否 | — | 所属固定批次 |
| 2 | `row_no` | `integer` | 否 | — | Excel 原行号 |
| 3 | `input_data` | `jsonb` | 否 | — | 原始固定字段快照 |
| 4 | `errors` | `jsonb` | 否 | — | 行号字段错误集合 |
| 5 | `object_type` | `character varying(24)` | 是 | — | 新增领域对象类型 |
| 6 | `object_id` | `uuid` | 是 | — | 新增稳定对象标识 |
| 7 | `result` | `character varying(24)` | 否 | `'VALIDATED'::character varying` | 逐行真实处理结果 |

**约束**

- `import_row_batch_id_fkey`　`FOREIGN KEY (batch_id) REFERENCES ops.import_batch(id)`
- `import_row_pkey`　`PRIMARY KEY (batch_id, row_no)`

**索引**

- `CREATE UNIQUE INDEX import_row_pkey ON ops.import_row USING btree (batch_id, row_no)`

**触发器**

- `CREATE TRIGGER import_row_snapshot BEFORE DELETE OR UPDATE ON ops.import_row FOR EACH ROW EXECUTE FUNCTION ops.guard_import_snapshot()`

### ops.inbox_notification

电子借阅站内到期提醒；业务事务独立于用户阅读，重跑按来源期限去重

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定提醒标识 |
| 2 | `user_id` | `uuid` | 否 | — | 仅本人可读的提醒接收员工 |
| 3 | `request_id` | `uuid` | 否 | — | 原所属部门借阅子单 |
| 4 | `batch_id` | `uuid` | 否 | — | 跳转时仍需鉴权的借阅批次 |
| 5 | `deadline` | `timestamp with time zone` | 否 | — | 提醒冻结截止时刻，发送和查看时重验 |
| 6 | `reminder_day` | `date` | 否 | — | 上海时区的预定提醒日 |
| 7 | `days_before` | `integer` | 否 | — | 到期前一天或当天，单位为自然日 |
| 8 | `state` | `character varying(16)` | 否 | `'UNREAD'::character varying` | 未读、已读或因授权期限变化而取消 |
| 9 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 站内投递实际提交时刻 |
| 10 | `read_at` | `timestamp with time zone` | 是 | — | 本人首次确认已读时刻 |

**约束**

- `inbox_notification_batch_id_fkey`　`FOREIGN KEY (batch_id) REFERENCES archive.borrow_batch(id)`
- `inbox_notification_days_before_check`　`CHECK ((days_before = ANY (ARRAY[0, 1])))`
- `inbox_notification_pkey`　`PRIMARY KEY (id)`
- `inbox_notification_request_id_fkey`　`FOREIGN KEY (request_id) REFERENCES archive.borrow_request(id)`
- `inbox_notification_state_check`　`CHECK (((state)::text = ANY ((ARRAY['UNREAD'::character varying, 'READ'::character varying, 'CANCELLED'::character varying])::text[])))`
- `inbox_notification_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`
- `inbox_notification_user_id_request_id_deadline_days_before_key`　`UNIQUE (user_id, request_id, deadline, days_before)`

**索引**

- `CREATE UNIQUE INDEX inbox_notification_pkey ON ops.inbox_notification USING btree (id)`
- `CREATE UNIQUE INDEX inbox_notification_user_id_request_id_deadline_days_before_key ON ops.inbox_notification USING btree (user_id, request_id, deadline, days_before)`
- `CREATE INDEX ix_inbox_person ON ops.inbox_notification USING btree (user_id, created_at DESC, id)`

**触发器**

- `CREATE TRIGGER electronic_notification AFTER INSERT OR UPDATE OF state ON ops.inbox_notification FOR EACH ROW EXECUTE FUNCTION ops.reminder_notification()`

### ops.interaction_identity

跨月界面意图去重，只追加且纳入备份

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `occurred_at` | `timestamp with time zone` | 否 | — | 业务发生时间 |

**约束**

- `interaction_identity_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE INDEX interaction_identity_month ON ops.interaction_identity USING btree (occurred_at, id)`
- `CREATE UNIQUE INDEX interaction_identity_pkey ON ops.interaction_identity USING btree (id)`

**触发器**

- `CREATE TRIGGER audit_immutable BEFORE DELETE OR UPDATE ON ops.interaction_identity FOR EACH ROW EXECUTE FUNCTION ops.reject_audit_rewrite()`
- `CREATE TRIGGER audit_no_truncate BEFORE TRUNCATE ON ops.interaction_identity FOR EACH STATEMENT EXECUTE FUNCTION ops.reject_audit_rewrite()`

### ops.job

公共后台任务、租约及脱敏结果，待检测不等于业务发布

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 后台任务标识 |
| 2 | `job_type` | `character varying(64)` | 否 | — | 任务类别 |
| 3 | `module` | `character varying(64)` | 否 | — | 所属模块 |
| 4 | `requester_id` | `uuid` | 是 | — | 任务发起人 |
| 5 | `business_ref` | `character varying(256)` | 否 | — | 固定业务上下文引用 |
| 6 | `input_version` | `integer` | 否 | — | 输入版本 |
| 7 | `authorization_version` | `integer` | 否 | — | 发起时授权代次 |
| 8 | `idempotency_key` | `character varying(256)` | 否 | — | 稳定操作号 |
| 9 | `state` | `character varying(64)` | 否 | `'PENDING'::character varying` | 任务状态 |
| 10 | `lease_owner` | `character varying(64)` | 是 | — | 租约持有者 |
| 11 | `lease_until` | `timestamp with time zone` | 是 | — | 租约截止时刻 |
| 12 | `attempt_count` | `integer` | 否 | `0` | 已尝试次数 |
| 13 | `next_run_at` | `timestamp with time zone` | 是 | — | 下次执行时间 |
| 14 | `result_ref` | `character varying(256)` | 是 | — | 受控结果引用 |
| 15 | `error_code` | `character varying(64)` | 是 | — | 脱敏失败代码 |
| 16 | `requester_session_id` | `uuid` | 是 | — | 发起任务的固定用户会话，后台处理不绕过会话失效 |
| 17 | `pending_since` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 最近一次进入待处理状态的时刻；旧作业从升级时刻起统计 |

**约束**

- `job_attempt_count_check`　`CHECK ((attempt_count >= 0))`
- `job_authorization_version_check`　`CHECK ((authorization_version > 0))`
- `job_input_version_check`　`CHECK ((input_version > 0))`
- `job_pkey`　`PRIMARY KEY (id)`
- `job_requester_id_fkey`　`FOREIGN KEY (requester_id) REFERENCES iam.user_account(id)`
- `job_requester_id_job_type_idempotency_key_key`　`UNIQUE (requester_id, job_type, idempotency_key)`
- `job_requester_session_id_fkey`　`FOREIGN KEY (requester_session_id) REFERENCES iam.session(id)`
- `job_state_check`　`CHECK (((state)::text = ANY ((ARRAY['PENDING'::character varying, 'RUNNING'::character varying, 'SUCCEEDED'::character varying, 'FAILED'::character varying, 'CANCELLED'::character varying, 'UNKNOWN'::character varying])::text[])))`

**索引**

- `CREATE INDEX ix_file_job_pending_since ON ops.job USING btree (pending_since) WHERE (((state)::text = 'PENDING'::text) AND ((job_type)::text = ANY ((ARRAY['FILE_ASSEMBLY_CHECK'::character varying, 'FILE_CHECK'::character varying, 'ARCHIVE_PREVIEW'::character varying, 'ARCHIVE_EXPORT'::character varying, 'PREVIEW_METADATA'::character varying, 'SCAN_FILE_CHECK'::character varying])::text[])))`
- `CREATE INDEX ix_job_pending ON ops.job USING btree (state, next_run_at)`
- `CREATE INDEX ix_job_requester ON ops.job USING btree (requester_id, job_type)`
- `CREATE UNIQUE INDEX job_pkey ON ops.job USING btree (id)`
- `CREATE UNIQUE INDEX job_requester_id_job_type_idempotency_key_key ON ops.job USING btree (requester_id, job_type, idempotency_key)`

**触发器**

- `CREATE TRIGGER mark_job_pending_since BEFORE UPDATE OF state ON ops.job FOR EACH ROW EXECUTE FUNCTION ops.mark_job_pending_since()`

### ops.job_attempt

文件处理服务每次执行及租约的独立历史

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 尝试标识 |
| 2 | `job_id` | `uuid` | 否 | — | 固定原任务 |
| 3 | `attempt_no` | `integer` | 否 | — | 任务尝试序号 |
| 4 | `worker_identity_id` | `uuid` | 否 | — | 实际受限处理服务身份 |
| 5 | `started_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 本次开始时间 |
| 6 | `ended_at` | `timestamp with time zone` | 是 | — | 本次完成或失败时间 |
| 7 | `state` | `character varying(32)` | 否 | `'RUNNING'::character varying` | 本次执行状态 |
| 8 | `result_ref` | `character varying(256)` | 是 | — | 脱敏结果引用 |
| 9 | `sanitized_error` | `text` | 是 | — | 不含路径或秘密的失败代码 |
| 10 | `lease_token` | `character varying(255)` | 否 | — | 固定租约令牌摘要 |

**约束**

- `job_attempt_attempt_no_check`　`CHECK ((attempt_no > 0))`
- `job_attempt_job_id_attempt_no_key`　`UNIQUE (job_id, attempt_no)`
- `job_attempt_job_id_fkey`　`FOREIGN KEY (job_id) REFERENCES ops.job(id)`
- `job_attempt_pkey`　`PRIMARY KEY (id)`
- `job_attempt_state_check`　`CHECK (((state)::text = ANY ((ARRAY['RUNNING'::character varying, 'SUCCEEDED'::character varying, 'FAILED'::character varying, 'ABANDONED'::character varying])::text[])))`
- `job_attempt_worker_identity_id_fkey`　`FOREIGN KEY (worker_identity_id) REFERENCES iam.service_identity(id)`

**索引**

- `CREATE INDEX ix_job_attempt_worker ON ops.job_attempt USING btree (worker_identity_id, state)`
- `CREATE UNIQUE INDEX job_attempt_job_id_attempt_no_key ON ops.job_attempt USING btree (job_id, attempt_no)`
- `CREATE UNIQUE INDEX job_attempt_pkey ON ops.job_attempt USING btree (id)`

### ops.login_lock_event

账号一小时累计锁定事件；不记录工号、密码或来源原文

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 服务器生成的稳定标识 |
| 2 | `account_bucket` | `character varying(64)` | 否 | — | 不可枚举的账号摘要 |
| 3 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 实际创建时间 |

**约束**

- `login_lock_event_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX login_lock_event_pkey ON ops.login_lock_event USING btree (id)`
- `CREATE INDEX login_lock_window ON ops.login_lock_event USING btree (account_bucket, created_at DESC)`

### ops.maintenance_agent

独立Windows维护执行器的实测心跳，网页不可直接写入

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `boolean` | 否 | `true` | 记录标识 |
| 2 | `seen_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 最近在线时间 |
| 3 | `state` | `character varying(24)` | 否 | — | 状态 |
| 4 | `error_code` | `character varying(64)` | 是 | — | 失败代码 |

**约束**

- `maintenance_agent_id_check`　`CHECK (id)`
- `maintenance_agent_pkey`　`PRIMARY KEY (id)`
- `maintenance_agent_state_check`　`CHECK (((state)::text = ANY ((ARRAY['READY'::character varying, 'NOT_READY'::character varying])::text[])))`

**索引**

- `CREATE UNIQUE INDEX maintenance_agent_pkey ON ops.maintenance_agent USING btree (id)`

### ops.maintenance_run

技术运维任务，浏览器不可提供路径、命令或恢复库名

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `kind` | `character varying(32)` | 否 | — | 保护检查、双副本检查、备份或隔离恢复 |
| 3 | `state` | `character varying(24)` | 否 | — | 等待窗口与正在执行分开显示，过期租约转人工核对 |
| 4 | `requester_id` | `uuid` | 否 | — | 发起人标识 |
| 5 | `auth_version` | `integer` | 否 | — | 发起人的授权代次，撤权后待执行任务关闭 |
| 6 | `reason` | `character varying(1000)` | 否 | — | 申请依据，不应填入档案正文或秘密 |
| 7 | `source_backup_id` | `uuid` | 是 | — | 恢复固定使用的已验证备份 |
| 8 | `parent_run_id` | `uuid` | 是 | — | 重试产生新任务，保留原失败记录与输出目录 |
| 9 | `schedule_key` | `character varying(64)` | 是 | — | 上海日期每日排队去重键 |
| 10 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时间 |
| 11 | `started_at` | `timestamp with time zone` | 是 | — | 开始时间 |
| 12 | `finished_at` | `timestamp with time zone` | 是 | — | 结束时间 |
| 13 | `lease_token` | `uuid` | 是 | — | 领取随机标识，旧执行器不能确认新租约结果 |
| 14 | `lease_until` | `timestamp with time zone` | 是 | — | 执行租约；长任务只续本人的有效租约 |
| 15 | `checked_count` | `bigint` | 否 | `0` | 已实测对象数 |
| 16 | `failed_count` | `bigint` | 否 | `0` | 实测异常对象数 |
| 17 | `total_count` | `bigint` | 否 | `0` | 创建任务时点的待验原件数量 |
| 18 | `cursor_id` | `uuid` | 是 | — | 副本核验游标，按对象ID分批而非一次加载全库 |
| 19 | `summary` | `jsonb` | 否 | `'{}'::jsonb` | 受控技术摘要，不包含数据库口令、本地路径和文件名 |
| 20 | `error_code` | `character varying(64)` | 是 | — | 失败代码 |
| 21 | `row_version` | `integer` | 否 | `1` | 行版本 |

**约束**

- `maintenance_run_kind_check`　`CHECK (((kind)::text = ANY ((ARRAY['PROTECTION_CHECK'::character varying, 'REPLICA_CHECK'::character varying, 'BACKUP'::character varying, 'RESTORE_VERIFY'::character varying])::text[])))`
- `maintenance_run_parent_run_id_fkey`　`FOREIGN KEY (parent_run_id) REFERENCES ops.maintenance_run(id)`
- `maintenance_run_pkey`　`PRIMARY KEY (id)`
- `maintenance_run_requester_id_fkey`　`FOREIGN KEY (requester_id) REFERENCES iam.user_account(id)`
- `maintenance_run_schedule_key_key`　`UNIQUE (schedule_key)`
- `maintenance_run_source_backup_id_fkey`　`FOREIGN KEY (source_backup_id) REFERENCES ops.backup_point(id)`
- `maintenance_run_state_check`　`CHECK (((state)::text = ANY ((ARRAY['QUEUED'::character varying, 'WAITING_WINDOW'::character varying, 'RUNNING'::character varying, 'SUCCEEDED'::character varying, 'FAILED'::character varying, 'CANCELLED'::character varying, 'MANUAL'::character varying])::text[])))`

**索引**

- `CREATE INDEX maintenance_queue ON ops.maintenance_run USING btree (state, created_at, id)`
- `CREATE UNIQUE INDEX maintenance_run_pkey ON ops.maintenance_run USING btree (id)`
- `CREATE UNIQUE INDEX maintenance_run_schedule_key_key ON ops.maintenance_run USING btree (schedule_key)`

### ops.notification_attempt

逐次投递尝试及结果，超时不假定已成功或未发送

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定记录标识 |
| 2 | `delivery_id` | `uuid` | 否 | — | 对应独立投递任务 |
| 3 | `attempt_no` | `integer` | 否 | — | 该任务历史递增的尝试编号 |
| 4 | `lease_hash` | `character varying(64)` | 否 | — | 当前尝试租约摘要，不保存明文令牌 |
| 5 | `outcome` | `character varying(16)` | 否 | — | 尝试结果；UNKNOWN表示中断后无法认定实际发送结果 |
| 6 | `started_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 本次领取时间 |
| 7 | `ended_at` | `timestamp with time zone` | 是 | — | 本次结果确认时间 |
| 8 | `error_code` | `character varying(64)` | 是 | — | 本次脱敏失败原因 |
| 9 | `receipt_id` | `character varying(128)` | 是 | — | 投递适配器返回的稳定回执 |

**约束**

- `notification_attempt_delivery_id_attempt_no_key`　`UNIQUE (delivery_id, attempt_no)`
- `notification_attempt_delivery_id_fkey`　`FOREIGN KEY (delivery_id) REFERENCES ops.notification_delivery(id)`
- `notification_attempt_outcome_check`　`CHECK (((outcome)::text = ANY ((ARRAY['RUNNING'::character varying, 'SENT'::character varying, 'FAILED'::character varying, 'UNKNOWN'::character varying, 'CANCELLED'::character varying])::text[])))`
- `notification_attempt_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX notification_attempt_delivery_id_attempt_no_key ON ops.notification_attempt USING btree (delivery_id, attempt_no)`
- `CREATE UNIQUE INDEX notification_attempt_pkey ON ops.notification_attempt USING btree (id)`

### ops.notification_delivery

独立投递状态、可重入租约、重试及人工队列，不影响业务批准

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定记录标识 |
| 2 | `notification_id` | `uuid` | 否 | — | 对应唯一站内通知 |
| 3 | `channel` | `character varying(16)` | 否 | `'LOCAL_MAIL'::character varying` | 本批仅LOCAL_MAIL私有本机投递，不声称已发公司邮箱 |
| 4 | `state` | `character varying(16)` | 否 | `'PENDING'::character varying` | 本人已读状态或独立投递状态 |
| 5 | `attempt_count` | `integer` | 否 | `0` | 历史投递尝试累计次数，不因人工重试归零 |
| 6 | `cycle_attempts` | `integer` | 否 | `0` | 本轮自动尝试数，初次加三次重试共四次 |
| 7 | `next_run_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 下次允许领取的时刻 |
| 8 | `lease_token` | `uuid` | 是 | — | 当前领取者随机租约，旧领取者不得确认新任务 |
| 9 | `lease_until` | `timestamp with time zone` | 是 | — | 租约到期时刻，过期任务可重领并按稳定幂等键去重 |
| 10 | `last_error` | `character varying(64)` | 是 | — | 脱敏错误码，不保存外部响应、正文或口令 |
| 11 | `receipt_id` | `character varying(128)` | 是 | — | 投递适配器返回的稳定回执 |
| 12 | `row_version` | `integer` | 否 | `1` | 人工操作和投递并发控制版本 |
| 13 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 首次创建时间 |
| 14 | `sent_at` | `timestamp with time zone` | 是 | — | 适配器确认后的提交时间 |

**约束**

- `notification_delivery_channel_check`　`CHECK (((channel)::text = 'LOCAL_MAIL'::text))`
- `notification_delivery_notification_id_fkey`　`FOREIGN KEY (notification_id) REFERENCES ops.business_notification(id)`
- `notification_delivery_notification_id_key`　`UNIQUE (notification_id)`
- `notification_delivery_pkey`　`PRIMARY KEY (id)`
- `notification_delivery_state_check`　`CHECK (((state)::text = ANY ((ARRAY['PENDING'::character varying, 'RUNNING'::character varying, 'RETRY'::character varying, 'SENT'::character varying, 'MANUAL'::character varying, 'CANCELLED'::character varying])::text[])))`

**索引**

- `CREATE INDEX ix_delivery_due ON ops.notification_delivery USING btree (next_run_at, id) WHERE ((state)::text = ANY ((ARRAY['PENDING'::character varying, 'RETRY'::character varying])::text[]))`
- `CREATE INDEX ix_delivery_lease ON ops.notification_delivery USING btree (lease_until, id) WHERE ((state)::text = 'RUNNING'::text)`
- `CREATE UNIQUE INDEX notification_delivery_notification_id_key ON ops.notification_delivery USING btree (notification_id)`
- `CREATE UNIQUE INDEX notification_delivery_pkey ON ops.notification_delivery USING btree (id)`

### ops.outbox_event

与业务事务一起提交的事件引用，投递不重复执行业务

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `event_id` | `uuid` | 否 | — | 事件幂等标识 |
| 3 | `module` | `character varying(32)` | 否 | — | 独立业务模块 |
| 4 | `aggregate_type` | `character varying(64)` | 否 | — | 业务聚合类型 |
| 5 | `aggregate_id` | `uuid` | 否 | — | 业务聚合标识 |
| 6 | `aggregate_version` | `integer` | 否 | — | 业务状态版本 |
| 7 | `event_type` | `character varying(64)` | 否 | — | 业务事件种类 |
| 8 | `payload_ref` | `character varying(256)` | 否 | — | 受控业务引用而非敏感正文 |
| 9 | `status` | `character varying(16)` | 否 | `'PENDING'::character varying` | 待处理事件状态 |
| 10 | `next_run_at` | `timestamp with time zone` | 是 | — | 下次投递时刻 |
| 11 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻 |

**约束**

- `outbox_event_event_id_key`　`UNIQUE (event_id)`
- `outbox_event_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE INDEX ix_outbox_pending ON ops.outbox_event USING btree (status, next_run_at)`
- `CREATE UNIQUE INDEX outbox_event_event_id_key ON ops.outbox_event USING btree (event_id)`
- `CREATE UNIQUE INDEX outbox_event_pkey ON ops.outbox_event USING btree (id)`

### ops.recovery_send_event

发码限次事实；含匿名账号相同计数，不记录验证码

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 服务器生成的稳定标识 |
| 2 | `account_bucket` | `character varying(64)` | 否 | — | 不可枚举的账号摘要 |
| 3 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 实际创建时间 |

**约束**

- `recovery_send_event_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX recovery_send_event_pkey ON ops.recovery_send_event USING btree (id)`
- `CREATE INDEX recovery_send_window ON ops.recovery_send_event USING btree (account_bucket, created_at DESC)`

### ops.replica_check

逐原件双副本实测结果，不从文件数量推定摘要一致

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `object_id` | `uuid` | 否 | — | 存储对象标识 |
| 2 | `run_id` | `uuid` | 否 | — | 执行记录标识 |
| 3 | `state` | `character varying(16)` | 否 | — | 状态 |
| 4 | `checked_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 核验时间 |
| 5 | `byte_size` | `bigint` | 否 | — | 字节数 |
| 6 | `sha256` | `character(64)` | 否 | — | 本次核验使用的数据库登记摘要 |
| 7 | `error_code` | `character varying(64)` | 是 | — | 固定错误代码，不回显磁盘或解析器原始异常 |

**约束**

- `replica_check_object_id_fkey`　`FOREIGN KEY (object_id) REFERENCES storage.object(id)`
- `replica_check_pkey`　`PRIMARY KEY (object_id)`
- `replica_check_run_id_fkey`　`FOREIGN KEY (run_id) REFERENCES ops.maintenance_run(id)`
- `replica_check_state_check`　`CHECK (((state)::text = ANY ((ARRAY['PASSED'::character varying, 'FAILED'::character varying])::text[])))`

**索引**

- `CREATE UNIQUE INDEX replica_check_pkey ON ops.replica_check USING btree (object_id)`
- `CREATE INDEX replica_check_status ON ops.replica_check USING btree (state, checked_at, object_id)`

### ops.security_alert

每账号每类型一小时最多创建一条告警，不自动停用账号

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 告警与事务消息共用编号 |
| 2 | `user_id` | `uuid` | 否 | — | 告警涉及账号，机器人消息不携带此字段 |
| 3 | `kind` | `character varying(24)` | 否 | — | 固定告警类别 |
| 4 | `observed_count` | `integer` | 否 | — | 首次触发时观察数量 |
| 5 | `threshold_count` | `integer` | 否 | — | 触发规则阈值 |
| 6 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 首次触发时间，按滚动一小时去重 |
| 7 | `state` | `character varying(16)` | 否 | `'OPEN'::character varying` | 待核对、处理中或已完成 |
| 8 | `row_version` | `integer` | 否 | `1` | 处置并发版本 |

**约束**

- `security_alert_pkey`　`PRIMARY KEY (id)`
- `security_alert_state_check`　`CHECK (((state)::text = ANY ((ARRAY['OPEN'::character varying, 'REVIEWING'::character varying, 'RESOLVED'::character varying])::text[])))`
- `security_alert_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX security_alert_pkey ON ops.security_alert USING btree (id)`
- `CREATE INDEX security_alert_queue ON ops.security_alert USING btree (state, created_at DESC, id)`
- `CREATE INDEX security_alert_window ON ops.security_alert USING btree (user_id, kind, created_at DESC)`

### ops.security_disposition

IT处理及解除限流的追加证据

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 不可变处置记录编号 |
| 2 | `alert_id` | `uuid` | 否 | — | 关联安全告警 |
| 3 | `operator_id` | `uuid` | 否 | — | 实际IT处置人 |
| 4 | `state` | `character varying(16)` | 否 | — | 本次处置后的状态 |
| 5 | `reason` | `character varying(1000)` | 否 | — | 核对依据与结论，不应填写密码或档案正文 |
| 6 | `released` | `boolean` | 否 | — | 本次是否人工解除动作限制 |
| 7 | `occurred_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 处置提交时间 |

**约束**

- `security_disposition_alert_id_fkey`　`FOREIGN KEY (alert_id) REFERENCES ops.security_alert(id)`
- `security_disposition_operator_id_fkey`　`FOREIGN KEY (operator_id) REFERENCES iam.user_account(id)`
- `security_disposition_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX security_disposition_pkey ON ops.security_disposition USING btree (id)`

**触发器**

- `CREATE TRIGGER security_disposition_immutable BEFORE DELETE OR UPDATE ON ops.security_disposition FOR EACH ROW EXECUTE FUNCTION ops.reject_audit_rewrite()`

### ops.security_limit

十分钟临时限流，受限动作与恢复均可核查

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `user_id` | `uuid` | 否 | — | 被临时限制的账号，不改变账号启停状态 |
| 2 | `kind` | `character varying(24)` | 否 | — | 只限制对应动作类别 |
| 3 | `blocked_until` | `timestamp with time zone` | 否 | — | 十分钟期限或人工解除时点 |
| 4 | `alert_id` | `uuid` | 否 | — | 限制来源告警 |

**约束**

- `security_limit_alert_id_fkey`　`FOREIGN KEY (alert_id) REFERENCES ops.security_alert(id)`
- `security_limit_pkey`　`PRIMARY KEY (user_id, kind)`
- `security_limit_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX security_limit_pkey ON ops.security_limit USING btree (user_id, kind)`

### ops.security_signal

服务端真实事件窗口，去重键使用文件ID或被拒请求ID

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 服务端计数事件编号 |
| 2 | `user_id` | `uuid` | 否 | — | 实际操作账号 |
| 3 | `kind` | `character varying(24)` | 否 | — | 越权访问、下载、打印分别计算 |
| 4 | `file_id` | `uuid` | 否 | — | 文件去重编号；越权访问使用请求编号 |
| 5 | `request_id` | `uuid` | 否 | — | 来源审计追踪编号 |
| 6 | `occurred_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 数据库窗口计数时间 |

**约束**

- `security_signal_kind_check`　`CHECK (((kind)::text = ANY ((ARRAY['ACCESS_DENIED'::character varying, 'BULK_DOWNLOAD'::character varying, 'BULK_PRINT'::character varying])::text[])))`
- `security_signal_pkey`　`PRIMARY KEY (id)`
- `security_signal_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`
- `security_signal_user_id_kind_file_id_request_id_key`　`UNIQUE (user_id, kind, file_id, request_id)`

**索引**

- `CREATE UNIQUE INDEX security_signal_pkey ON ops.security_signal USING btree (id)`
- `CREATE UNIQUE INDEX security_signal_user_id_kind_file_id_request_id_key ON ops.security_signal USING btree (user_id, kind, file_id, request_id)`
- `CREATE INDEX security_signal_window ON ops.security_signal USING btree (user_id, kind, occurred_at DESC, file_id)`

### ops.ui_interaction

页面交互记录，按发生时间分区

分区键为 `RANGE (occurred_at)`。

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 浏览器意图幂等标识 |
| 2 | `user_id` | `uuid` | 否 | — | 服务端当前会话主体 |
| 3 | `request_id` | `uuid` | 否 | — | 与后续服务端实际处理事件关联 |
| 4 | `page` | `character varying(40)` | 否 | — | 固定页面代码，禁止URL参数和业务文字 |
| 5 | `action` | `character varying(24)` | 否 | — | 控件触发意图，不能代表业务成功 |
| 6 | `control` | `character varying(24)` | 否 | — | 控件类型枚举，不保存控件内容 |
| 7 | `occurred_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 服务器收到意图的时间，客户端不可改写 |

**约束**

- `interaction_time_pk`　`PRIMARY KEY (id, occurred_at)`
- `ui_interaction_action_check`　`CHECK (((action)::text = ANY ((ARRAY['ACTIVATE'::character varying, 'SUBMIT'::character varying, 'CHANGE'::character varying, 'EXPAND'::character varying, 'NAVIGATE'::character varying, 'CANCEL'::character varying])::text[])))`
- `ui_interaction_control_check`　`CHECK (((control)::text = ANY ((ARRAY['BUTTON'::character varying, 'LINK'::character varying, 'FORM'::character varying, 'SELECT'::character varying, 'SEARCH'::character varying, 'INPUT'::character varying, 'DETAILS'::character varying, 'DIALOG'::character varying, 'ROUTE'::character varying])::text[])))`
- `ui_interaction_user_id_fkey1`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE INDEX interaction_month_request ON ONLY ops.ui_interaction USING btree (request_id)`
- `CREATE INDEX interaction_month_time ON ONLY ops.ui_interaction USING btree (occurred_at DESC, id DESC)`
- `CREATE INDEX interaction_month_user_time ON ONLY ops.ui_interaction USING btree (user_id, occurred_at DESC)`
- `CREATE UNIQUE INDEX interaction_time_pk ON ONLY ops.ui_interaction USING btree (id, occurred_at)`

**触发器**

- `CREATE TRIGGER audit_immutable BEFORE DELETE OR UPDATE ON ops.ui_interaction FOR EACH ROW EXECUTE FUNCTION ops.reject_audit_rewrite()`
- `CREATE TRIGGER audit_no_truncate BEFORE TRUNCATE ON ops.ui_interaction FOR EACH STATEMENT EXECUTE FUNCTION ops.reject_audit_rewrite()`
- `CREATE TRIGGER interaction_00_month_open BEFORE INSERT ON ops.ui_interaction FOR EACH ROW EXECUTE FUNCTION ops.audit_month_open()`
- `CREATE TRIGGER interaction_01_identity BEFORE INSERT ON ops.ui_interaction FOR EACH ROW EXECUTE FUNCTION ops.interaction_global_identity()`


## platform_meta

### platform_meta.flyway_schema_history

Flyway 安装顺序、版本、脚本和校验结果

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `installed_rank` | `integer` | 否 | — | Flyway 安装顺序 |
| 2 | `version` | `character varying(50)` | 是 | — | 版本 |
| 3 | `description` | `character varying(200)` | 否 | — | 迁移说明 |
| 4 | `type` | `character varying(20)` | 否 | — | 迁移类型 |
| 5 | `script` | `character varying(1000)` | 否 | — | 迁移脚本名称 |
| 6 | `checksum` | `integer` | 是 | — | Flyway 校验值 |
| 7 | `installed_by` | `character varying(100)` | 否 | — | 执行迁移的数据库账号 |
| 8 | `installed_on` | `timestamp without time zone` | 否 | `now()` | 迁移执行时间 |
| 9 | `execution_time` | `integer` | 否 | — | 迁移耗时，毫秒 |
| 10 | `success` | `boolean` | 否 | — | 执行是否成功 |

**约束**

- `flyway_schema_history_pk`　`PRIMARY KEY (installed_rank)`

**索引**

- `CREATE UNIQUE INDEX flyway_schema_history_pk ON platform_meta.flyway_schema_history USING btree (installed_rank)`
- `CREATE INDEX flyway_schema_history_s_idx ON platform_meta.flyway_schema_history USING btree (success)`

### platform_meta.instance

独立新库与库外安全账本的配对标识

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 应用生成的数据库实例 UUID |
| 2 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 首次初始化时刻 |
| 3 | `catalog_epoch` | `integer` | 否 | `0` | 目录安全变更水位；与库外账本比对，旧备份不得复活撤下或旧版本访问 |

**约束**

- `instance_catalog_epoch_check`　`CHECK ((catalog_epoch >= 0))`
- `instance_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX instance_pkey ON platform_meta.instance USING btree (id)`


## portal

### portal.announcement

可维护公告；部门范围和展示有效期每次读取即时核验

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `title` | `character varying(200)` | 否 | — | 公告标题，最多200字符 |
| 3 | `category` | `character varying(32)` | 否 | — | 受控公告或反馈分类 |
| 4 | `body` | `text` | 否 | — | 公告纯文本正文或IT答复；按入口分别限制长度 |
| 5 | `state` | `character varying(16)` | 否 | — | 公告发布或反馈办理状态，不等同于权限 |
| 6 | `scope` | `character varying(16)` | 否 | — | 公司或精确部门范围 |
| 7 | `valid_from` | `timestamp with time zone` | 否 | — | 展示开始时刻，含此时刻 |
| 8 | `valid_until` | `timestamp with time zone` | 是 | — | 展示截止时刻，不含此时刻，空表示不设截止 |
| 9 | `pinned` | `boolean` | 否 | `false` | 是否置顶；仍受展示范围和有效期限制 |
| 10 | `publisher_name` | `character varying(128)` | 是 | — | 实际首次发布者姓名快照 |
| 11 | `publisher_department` | `character varying(128)` | 是 | — | 首次发布者所属部门名称快照 |
| 12 | `published_at` | `timestamp with time zone` | 是 | — | 首次发布时刻，后续编辑另存修订 |
| 13 | `created_by` | `uuid` | 否 | — | 创建员工标识 |
| 14 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 服务端首次写入时刻 |
| 15 | `row_version` | `integer` | 否 | `1` | 并发更新版本，管理提交必须匹配 |
| 16 | `content_format` | `character varying(16)` | 否 | `'LEGACY'::character varying` | 旧公告沿用原正文格式，新编辑器保存 Markdown 源文 |
| 17 | `image_keys` | `uuid[]` | 否 | `'{}'::uuid[]` | 当前正文中的图片标识，随公告版本记录留存 |
| 18 | `ack_version` | `integer` | 否 | `0` | 公告签收轮次 |

**约束**

- `announcement_check`　`CHECK (((valid_until IS NULL) OR (valid_until > valid_from)))`
- `announcement_content_format_check`　`CHECK (((content_format)::text = ANY ((ARRAY['LEGACY'::character varying, 'MARKDOWN'::character varying])::text[])))`
- `announcement_created_by_fkey`　`FOREIGN KEY (created_by) REFERENCES iam.user_account(id)`
- `announcement_image_keys_check`　`CHECK ((cardinality(image_keys) <= 3))`
- `announcement_pkey`　`PRIMARY KEY (id)`
- `announcement_scope_check`　`CHECK (((scope)::text = ANY ((ARRAY['COMPANY'::character varying, 'DEPARTMENTS'::character varying])::text[])))`
- `announcement_state_check`　`CHECK (((state)::text = ANY ((ARRAY['DRAFT'::character varying, 'PUBLISHED'::character varying, 'WITHDRAWN'::character varying])::text[])))`

**索引**

- `CREATE UNIQUE INDEX announcement_pkey ON portal.announcement USING btree (id)`
- `CREATE INDEX announcement_published ON portal.announcement USING btree (pinned DESC, published_at DESC, id) WHERE ((state)::text = 'PUBLISHED'::text)`

**触发器**

- `CREATE TRIGGER close_reclassified_signature BEFORE UPDATE OF category ON portal.announcement FOR EACH ROW WHEN ((((new.category)::text <> '制度通知'::text) AND (old.ack_version > 0))) EXECUTE FUNCTION portal.close_reclassified_signature()`

### portal.announcement_department

公告与可见部门的关系

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `announcement_id` | `uuid` | 否 | — | 关联的稳定公告标识 |
| 2 | `department_id` | `uuid` | 否 | — | 公告可见的精确部门标识 |

**约束**

- `announcement_department_announcement_id_fkey`　`FOREIGN KEY (announcement_id) REFERENCES portal.announcement(id)`
- `announcement_department_department_id_fkey`　`FOREIGN KEY (department_id) REFERENCES iam.department(id)`
- `announcement_department_pkey`　`PRIMARY KEY (announcement_id, department_id)`

**索引**

- `CREATE INDEX announcement_department_lookup ON portal.announcement_department USING btree (department_id, announcement_id)`
- `CREATE UNIQUE INDEX announcement_department_pkey ON portal.announcement_department USING btree (announcement_id, department_id)`

### portal.announcement_image

公告各版本的内联图片，当前正文只公开 image_keys 引用的图片

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `announcement_id` | `uuid` | 否 | — | 公告标识 |
| 2 | `image_key` | `uuid` | 否 | — | 图片引用键 |
| 3 | `media_type` | `character varying(16)` | 否 | — | 媒体类型 |
| 4 | `image_bytes` | `bytea` | 否 | — | 图片二进制内容 |

**约束**

- `announcement_image_announcement_id_fkey`　`FOREIGN KEY (announcement_id) REFERENCES portal.announcement(id) ON DELETE CASCADE`
- `announcement_image_image_bytes_check`　`CHECK (((octet_length(image_bytes) >= 1) AND (octet_length(image_bytes) <= 2097152)))`
- `announcement_image_media_type_check`　`CHECK (((media_type)::text = ANY ((ARRAY['image/png'::character varying, 'image/jpeg'::character varying])::text[])))`
- `announcement_image_pkey`　`PRIMARY KEY (announcement_id, image_key)`

**索引**

- `CREATE UNIQUE INDEX announcement_image_pkey ON portal.announcement_image USING btree (announcement_id, image_key)`

### portal.announcement_read

员工本人查看过的公告索引

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `user_id` | `uuid` | 否 | — | 账号标识 |
| 2 | `announcement_id` | `uuid` | 否 | — | 公告标识 |
| 3 | `read_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 员工首次确认已读的时间；启用明确确认前的既有阅读时间保留 |
| 4 | `ack_version` | `integer` | 否 | `0` | 公告签收轮次 |

**约束**

- `announcement_read_announcement_id_fkey`　`FOREIGN KEY (announcement_id) REFERENCES portal.announcement(id)`
- `announcement_read_pkey`　`PRIMARY KEY (user_id, announcement_id)`
- `announcement_read_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX announcement_read_pkey ON portal.announcement_read USING btree (user_id, announcement_id)`

### portal.announcement_revision

每次管理操作留存正文及范围快照，用于追溯

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `announcement_id` | `uuid` | 否 | — | 关联的稳定公告标识 |
| 2 | `version` | `integer` | 否 | — | 对应公告修订版本 |
| 3 | `snapshot` | `jsonb` | 否 | — | 该版本完整正文、范围和发布信息快照 |
| 4 | `changed_by` | `uuid` | 否 | — | 本次修订操作者 |
| 5 | `changed_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 修订提交时刻 |
| 6 | `requires_signature` | `boolean` | 否 | `false` | 是否需要签收 |

**约束**

- `announcement_revision_announcement_id_fkey`　`FOREIGN KEY (announcement_id) REFERENCES portal.announcement(id)`
- `announcement_revision_changed_by_fkey`　`FOREIGN KEY (changed_by) REFERENCES iam.user_account(id)`
- `announcement_revision_pkey`　`PRIMARY KEY (announcement_id, version)`

**索引**

- `CREATE UNIQUE INDEX announcement_revision_pkey ON portal.announcement_revision USING btree (announcement_id, version)`

### portal.announcement_signer

制度签收发布时冻结的受众、人员资料和首次确认记录；调岗及离职不改变历史名单

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `announcement_id` | `uuid` | 否 | — | 公告标识 |
| 2 | `version` | `integer` | 否 | — | 版本 |
| 3 | `user_id` | `uuid` | 否 | — | 账号标识 |
| 4 | `employee_no` | `text` | 否 | — | 工号 |
| 5 | `name` | `text` | 否 | — | 名称 |
| 6 | `department_name` | `text` | 否 | — | 部门名称 |
| 7 | `read_at` | `timestamp with time zone` | 是 | — | 已读时间 |
| 8 | `confirmed_version` | `integer` | 是 | — | 员工实际看到的修订号，允许发布人未重新发起签收时继续修订 |

**约束**

- `announcement_signer_announcement_id_confirmed_version_fkey`　`FOREIGN KEY (announcement_id, confirmed_version) REFERENCES portal.announcement_revision(announcement_id, version)`
- `announcement_signer_announcement_id_version_fkey`　`FOREIGN KEY (announcement_id, version) REFERENCES portal.announcement_revision(announcement_id, version)`
- `announcement_signer_check`　`CHECK (((read_at IS NULL) = (confirmed_version IS NULL)))`
- `announcement_signer_pkey`　`PRIMARY KEY (announcement_id, version, user_id)`
- `announcement_signer_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX announcement_signer_pkey ON portal.announcement_signer USING btree (announcement_id, version, user_id)`

### portal.approval_request

一次审批申请及当前进度

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `template_id` | `uuid` | 否 | — | 模板标识 |
| 3 | `applicant_id` | `uuid` | 否 | — | 申请人标识 |
| 4 | `subject` | `character varying(120)` | 否 | — | 主题 |
| 5 | `details` | `character varying(3000)` | 否 | — | 详情 |
| 6 | `state` | `character varying(12)` | 否 | `'PENDING'::character varying` | 状态 |
| 7 | `current_step` | `integer` | 否 | `1` | 当前审批步骤 |
| 8 | `created_at` | `timestamp with time zone` | 否 | `now()` | 创建时间 |
| 9 | `template_name` | `character varying(80)` | 否 | — | 发起时保留的流程名称 |

**约束**

- `approval_request_applicant_id_fkey`　`FOREIGN KEY (applicant_id) REFERENCES iam.user_account(id)`
- `approval_request_current_step_check`　`CHECK (((current_step >= 1) AND (current_step <= 12)))`
- `approval_request_pkey`　`PRIMARY KEY (id)`
- `approval_request_state_check`　`CHECK (((state)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED'::character varying, 'REJECTED'::character varying])::text[])))`
- `approval_request_template_id_fkey`　`FOREIGN KEY (template_id) REFERENCES portal.approval_template(id)`

**索引**

- `CREATE INDEX approval_request_applicant ON portal.approval_request USING btree (applicant_id, created_at DESC)`
- `CREATE UNIQUE INDEX approval_request_pkey ON portal.approval_request USING btree (id)`

### portal.approval_step

提交时保留的各步审批人和实际决定

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `request_id` | `uuid` | 否 | — | 请求标识 |
| 2 | `position` | `integer` | 否 | — | 审批步骤顺序 |
| 3 | `approver_id` | `uuid` | 否 | — | 审批人标识 |
| 4 | `result` | `character varying(12)` | 是 | — | 处理结果 |
| 5 | `note` | `character varying(1000)` | 否 | `''::character varying` | 备注 |
| 6 | `decided_at` | `timestamp with time zone` | 是 | — | 作出决定的时间 |

**约束**

- `approval_step_approver_id_fkey`　`FOREIGN KEY (approver_id) REFERENCES iam.user_account(id)`
- `approval_step_check`　`CHECK (((result IS NULL) = (decided_at IS NULL)))`
- `approval_step_pkey`　`PRIMARY KEY (request_id, "position")`
- `approval_step_position_check`　`CHECK ((("position" >= 1) AND ("position" <= 12)))`
- `approval_step_request_id_fkey`　`FOREIGN KEY (request_id) REFERENCES portal.approval_request(id)`
- `approval_step_result_check`　`CHECK (((result)::text = ANY ((ARRAY['APPROVED'::character varying, 'REJECTED'::character varying])::text[])))`

**索引**

- `CREATE INDEX approval_step_assignee ON portal.approval_step USING btree (approver_id, request_id)`
- `CREATE UNIQUE INDEX approval_step_pkey ON portal.approval_step USING btree (request_id, "position")`

### portal.approval_template

通用审批流程定义及删除标记

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `name` | `character varying(80)` | 否 | — | 名称 |
| 3 | `instructions` | `character varying(2000)` | 否 | — | 申请填写说明 |
| 4 | `created_by` | `uuid` | 否 | — | 创建人标识 |
| 5 | `created_at` | `timestamp with time zone` | 否 | `now()` | 创建时间 |
| 6 | `deleted_at` | `timestamp with time zone` | 是 | — | 删除时间 |
| 7 | `row_version` | `integer` | 否 | `1` | 行版本 |

**约束**

- `approval_template_created_by_fkey`　`FOREIGN KEY (created_by) REFERENCES iam.user_account(id)`
- `approval_template_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX approval_template_active_name ON portal.approval_template USING btree (name) WHERE (deleted_at IS NULL)`
- `CREATE UNIQUE INDEX approval_template_pkey ON portal.approval_template USING btree (id)`

### portal.approval_template_step

审批模板中按顺序指定的审批人

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `template_id` | `uuid` | 否 | — | 模板标识 |
| 2 | `position` | `integer` | 否 | — | 审批步骤顺序 |
| 3 | `approver_id` | `uuid` | 否 | — | 审批人标识 |

**约束**

- `approval_template_step_approver_id_fkey`　`FOREIGN KEY (approver_id) REFERENCES iam.user_account(id)`
- `approval_template_step_pkey`　`PRIMARY KEY (template_id, "position")`
- `approval_template_step_position_check`　`CHECK ((("position" >= 1) AND ("position" <= 12)))`
- `approval_template_step_template_id_approver_id_key`　`UNIQUE (template_id, approver_id)`
- `approval_template_step_template_id_fkey`　`FOREIGN KEY (template_id) REFERENCES portal.approval_template(id)`

**索引**

- `CREATE UNIQUE INDEX approval_template_step_pkey ON portal.approval_template_step USING btree (template_id, "position")`
- `CREATE UNIQUE INDEX approval_template_step_template_id_approver_id_key ON portal.approval_template_step USING btree (template_id, approver_id)`

### portal.community_blog_draft

实名作者私有的 Markdown 工作稿，与提交审核的正文独立

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `author_id` | `uuid` | 否 | — | 作者标识 |
| 3 | `title` | `character varying(120)` | 否 | — | 标题 |
| 4 | `body` | `text` | 否 | — | 正文 |
| 5 | `version` | `integer` | 否 | — | 写入版本，防止不同设备覆盖草稿 |
| 6 | `submitted_version` | `integer` | 否 | `0` | 最近送审的草稿版本 |
| 7 | `updated_at` | `timestamp with time zone` | 否 | `now()` | 更新时间 |
| 8 | `topic` | `character varying(60)` | 否 | `'综合技术'::character varying` | 主题 |

**约束**

- `community_blog_draft_author_id_fkey`　`FOREIGN KEY (author_id) REFERENCES iam.user_account(id)`
- `community_blog_draft_body_check`　`CHECK ((length(body) <= 500000))`
- `community_blog_draft_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX community_blog_draft_pkey ON portal.community_blog_draft USING btree (id)`
- `CREATE INDEX community_personal_drafts ON portal.community_blog_draft USING btree (author_id, updated_at DESC)`

### portal.community_blog_image

按文章分配访问权限的 Markdown 正文图片

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `blog_id` | `uuid` | 否 | — | 博文标识 |
| 2 | `image_id` | `uuid` | 否 | — | 图片标识 |
| 3 | `media_type` | `text` | 否 | — | 媒体类型 |
| 4 | `pixels` | `bytea` | 否 | — | 图片内容 |
| 5 | `in_draft` | `boolean` | 否 | `true` | 当前作者工作稿是否包含该图 |
| 6 | `in_submission` | `boolean` | 否 | `false` | 当前送审或已公开版本是否包含该图 |

**约束**

- `community_blog_image_blog_id_fkey`　`FOREIGN KEY (blog_id) REFERENCES portal.community_blog_draft(id) ON DELETE CASCADE`
- `community_blog_image_media_type_check`　`CHECK ((media_type = ANY (ARRAY['image/jpeg'::text, 'image/png'::text])))`
- `community_blog_image_pixels_check`　`CHECK (((octet_length(pixels) >= 1) AND (octet_length(pixels) <= 2097152)))`
- `community_blog_image_pkey`　`PRIMARY KEY (blog_id, image_id)`

**索引**

- `CREATE UNIQUE INDEX community_blog_image_pkey ON portal.community_blog_image USING btree (blog_id, image_id)`

### portal.community_content

同事圈主帖和评论；匿名展示字段在提交时独立生成，身份绑定仅供内部授权

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 业务记录标识 |
| 2 | `parent_id` | `uuid` | 是 | — | 所属公开主帖，空值为主帖自身 |
| 3 | `channel` | `text` | 否 | — | 固定话题频道 |
| 4 | `author_id` | `uuid` | 否 | — | 服务端绑定的作者，仅用于本人授权 |
| 5 | `anonymous` | `boolean` | 否 | — | 是否按独立马甲展示 |
| 6 | `display_name` | `text` | 否 | — | 发布时的姓名或独立随机马甲 |
| 7 | `department_name` | `text` | 是 | — | 实名作者的部门快照，匿名内容一律为空 |
| 8 | `title` | `character varying(120)` | 是 | — | 主帖标题 |
| 9 | `body` | `text` | 否 | — | 员工提交的纯文本 |
| 10 | `has_image` | `boolean` | 否 | `false` | 主帖或评论是否附带经过服务端处理的图片 |
| 11 | `status` | `text` | 否 | — | 公开、待审图、驳回或下架状态 |
| 12 | `row_version` | `integer` | 否 | `1` | 并发更新版本 |
| 13 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 提交时间 |
| 14 | `resolved_response` | `text` | 是 | — | 回音壁已办结的公开说明 |
| 15 | `resolved_at` | `timestamp with time zone` | 是 | — | 办结时间 |
| 16 | `operation_id` | `uuid` | 否 | — | 客户端提交去重标识 |
| 17 | `request_digest` | `character(64)` | 否 | — | 校验请求重放一致性的摘要 |
| 18 | `kind` | `text` | 否 | `'POST'::text` | 同事动态、独立投票或实名 Markdown 博客 |
| 19 | `article_topic` | `character varying(60)` | 是 | — | 文库文章专题 |

**约束**

- `community_body_length_check`　`CHECK (((has_image OR (length(body) >= 1)) AND (length(body) <= CASE     WHEN (parent_id IS NOT NULL) THEN 1000     WHEN (kind = 'BLOG'::text) THEN 500000     ELSE 3000 END)))`
- `community_content_author_id_fkey`　`FOREIGN KEY (author_id) REFERENCES iam.user_account(id)`
- `community_content_author_id_operation_id_key`　`UNIQUE (author_id, operation_id)`
- `community_content_channel_check`　`CHECK ((channel = ANY (ARRAY['TEA'::text, 'TECH'::text, 'CAMPUS'::text, 'HOBBY'::text, 'MARKET'::text, 'IDEAS'::text])))`
- `community_content_check`　`CHECK (((NOT anonymous) OR (department_name IS NULL)))`
- `community_content_check1`　`CHECK (((parent_id IS NULL) = (title IS NOT NULL)))`
- `community_content_check4`　`CHECK (((resolved_response IS NULL) = (resolved_at IS NULL)))`
- `community_content_check5`　`CHECK (((resolved_at IS NULL) OR ((parent_id IS NULL) AND (channel = 'IDEAS'::text))))`
- `community_content_kind_check`　`CHECK ((kind = ANY (ARRAY['POST'::text, 'POLL'::text, 'BLOG'::text])))`
- `community_content_parent_id_fkey`　`FOREIGN KEY (parent_id) REFERENCES portal.community_content(id)`
- `community_content_pkey`　`PRIMARY KEY (id)`
- `community_content_status_check`　`CHECK ((status = ANY (ARRAY['PUBLISHED'::text, 'PENDING'::text, 'REJECTED'::text, 'HIDDEN'::text])))`

**索引**

- `CREATE UNIQUE INDEX community_alias_unique ON portal.community_content USING btree (display_name) WHERE anonymous`
- `CREATE UNIQUE INDEX community_content_author_id_operation_id_key ON portal.community_content USING btree (author_id, operation_id)`
- `CREATE UNIQUE INDEX community_content_pkey ON portal.community_content USING btree (id)`
- `CREATE INDEX community_feed ON portal.community_content USING btree (created_at DESC, id DESC) WHERE ((parent_id IS NULL) AND (status = 'PUBLISHED'::text))`
- `CREATE INDEX community_mine ON portal.community_content USING btree (author_id, parent_id)`
- `CREATE INDEX community_moderation ON portal.community_content USING btree (status, created_at DESC, id DESC)`
- `CREATE INDEX community_section_feed ON portal.community_content USING btree (kind, status, created_at DESC) WHERE (parent_id IS NULL)`
- `CREATE INDEX community_thread ON portal.community_content USING btree (parent_id, created_at DESC, id DESC) WHERE (parent_id IS NOT NULL)`
- `CREATE INDEX technical_article_topics ON portal.community_content USING btree (article_topic, created_at DESC) WHERE ((kind = 'BLOG'::text) AND (status = 'PUBLISHED'::text))`

### portal.community_emoji_favorite

同事圈个人内置表情收藏

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `user_id` | `uuid` | 否 | — | 收藏归属的员工账号 |
| 2 | `symbol` | `text` | 否 | — | 内置表情目录中的 Unicode 表情 |
| 3 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 加入收藏的时间 |

**约束**

- `community_emoji_favorite_pkey`　`PRIMARY KEY (user_id, symbol)`
- `community_emoji_favorite_symbol_check`　`CHECK (((char_length(symbol) >= 1) AND (char_length(symbol) <= 16)))`
- `community_emoji_favorite_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id) ON DELETE CASCADE`

**索引**

- `CREATE UNIQUE INDEX community_emoji_favorite_pkey ON portal.community_emoji_favorite USING btree (user_id, symbol)`

### portal.community_favorite_image

员工私有图片表情，引用到帖子或评论时另存独立快照

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `user_id` | `uuid` | 否 | — | 收藏图片归属的员工账号 |
| 2 | `id` | `uuid` | 否 | — | 该账号内的图片标识，用于幂等上传 |
| 3 | `media_type` | `text` | 否 | — | 服务端校验并重编码得到的实际图片格式 |
| 4 | `pixels` | `bytea` | 否 | — | 去除原图元数据后的图像 |
| 5 | `content_hash` | `bytea` | 是 | `GENERATED ALWAYS AS sha256(pixels)` | 同一账号内用于重复收藏检查的像素文件摘要 |
| 6 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 图片加入个人表情包的时间 |

**约束**

- `community_favorite_image_media_type_check`　`CHECK ((media_type = ANY (ARRAY['image/png'::text, 'image/jpeg'::text])))`
- `community_favorite_image_pixels_check`　`CHECK (((octet_length(pixels) >= 1) AND (octet_length(pixels) <= 2097152)))`
- `community_favorite_image_pkey`　`PRIMARY KEY (user_id, id)`
- `community_favorite_image_user_id_content_hash_key`　`UNIQUE (user_id, content_hash)`
- `community_favorite_image_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id) ON DELETE CASCADE`

**索引**

- `CREATE UNIQUE INDEX community_favorite_image_pkey ON portal.community_favorite_image USING btree (user_id, id)`
- `CREATE UNIQUE INDEX community_favorite_image_user_id_content_hash_key ON portal.community_favorite_image USING btree (user_id, content_hash)`

### portal.community_image

同事圈帖子或评论附图，读取权限随内容与所属主帖的审核状态变化

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `post_id` | `uuid` | 否 | — | 所属帖子或评论，每条内容最多一张图片 |
| 2 | `media_type` | `text` | 否 | — | 服务端解码确认的图片媒体类型 |
| 3 | `pixels` | `bytea` | 否 | — | 解码后重新编码的图片内容 |

**约束**

- `community_image_media_type_check`　`CHECK ((media_type = ANY (ARRAY['image/png'::text, 'image/jpeg'::text])))`
- `community_image_pixels_check`　`CHECK (((octet_length(pixels) >= 1) AND (octet_length(pixels) <= 2097152)))`
- `community_image_pkey`　`PRIMARY KEY (post_id)`
- `community_image_post_id_fkey`　`FOREIGN KEY (post_id) REFERENCES portal.community_content(id) ON DELETE CASCADE`

**索引**

- `CREATE UNIQUE INDEX community_image_pkey ON portal.community_image USING btree (post_id)`

### portal.community_option

主帖的固定投票选项与显示顺序

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 业务记录标识 |
| 2 | `post_id` | `uuid` | 否 | — | 所属主帖标识 |
| 3 | `label` | `character varying(80)` | 否 | — | 投票选项文字 |
| 4 | `position` | `integer` | 否 | — | 选项从一开始的顺序 |

**约束**

- `community_option_pkey`　`PRIMARY KEY (id)`
- `community_option_position_check`　`CHECK ((("position" >= 1) AND ("position" <= 50)))`
- `community_option_post_id_fkey`　`FOREIGN KEY (post_id) REFERENCES portal.community_content(id)`
- `community_option_post_id_id_key`　`UNIQUE (post_id, id)`
- `community_option_post_id_position_key`　`UNIQUE (post_id, "position")`

**索引**

- `CREATE UNIQUE INDEX community_option_pkey ON portal.community_option USING btree (id)`
- `CREATE UNIQUE INDEX community_option_post_id_id_key ON portal.community_option USING btree (post_id, id)`
- `CREATE UNIQUE INDEX community_option_post_id_position_key ON portal.community_option USING btree (post_id, "position")`

### portal.community_poll

独立投票及历史帖投票共用的规则

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `post_id` | `uuid` | 否 | — | 帖子标识 |
| 2 | `allow_options` | `boolean` | 否 | `false` | 参与人可在截止前补充选项 |
| 3 | `max_choices` | `integer` | 否 | `1` | 每人一张选票中可选的最大项数 |
| 4 | `closes_at` | `timestamp with time zone` | 是 | — | 停止新增选项与投票的时刻，空表示长期开放 |

**约束**

- `community_poll_max_choices_check`　`CHECK (((max_choices >= 1) AND (max_choices <= 20)))`
- `community_poll_pkey`　`PRIMARY KEY (post_id)`
- `community_poll_post_id_fkey`　`FOREIGN KEY (post_id) REFERENCES portal.community_content(id)`

**索引**

- `CREATE UNIQUE INDEX community_poll_pkey ON portal.community_poll USING btree (post_id)`

### portal.community_post_tag

社区主帖的有序标签；公开数量由主帖当前审核状态实时决定

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `post_id` | `uuid` | 否 | — | 标签所属的主帖 |
| 2 | `tag_id` | `uuid` | 否 | — | 当前有效的正式标签 |
| 3 | `position` | `smallint` | 否 | — | 主帖发布时的标签顺序，从一至三 |

**约束**

- `community_post_tag_pkey`　`PRIMARY KEY (post_id, tag_id)`
- `community_post_tag_position_check`　`CHECK ((("position" >= 1) AND ("position" <= 3)))`
- `community_post_tag_post_id_fkey`　`FOREIGN KEY (post_id) REFERENCES portal.community_content(id) ON DELETE CASCADE`
- `community_post_tag_post_id_position_key`　`UNIQUE (post_id, "position")`
- `community_post_tag_tag_id_fkey`　`FOREIGN KEY (tag_id) REFERENCES portal.community_tag(id)`

**索引**

- `CREATE UNIQUE INDEX community_post_tag_pkey ON portal.community_post_tag USING btree (post_id, tag_id)`
- `CREATE UNIQUE INDEX community_post_tag_post_id_position_key ON portal.community_post_tag USING btree (post_id, "position")`
- `CREATE INDEX community_posts_by_tag ON portal.community_post_tag USING btree (tag_id, post_id)`

### portal.community_post_view

同事圈月榜的按帖子、账号和北京时间日期去重的浏览记录

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `post_id` | `uuid` | 否 | — | 帖子标识 |
| 2 | `user_id` | `uuid` | 否 | — | 账号标识 |
| 3 | `viewed_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 浏览时间 |
| 4 | `view_day` | `date` | 否 | `GENERATED ALWAYS AS ((viewed_at AT TIME ZONE 'Asia/Shanghai'::text))::date` | 浏览统计日 |

**约束**

- `community_post_view_pkey`　`PRIMARY KEY (post_id, user_id, view_day)`
- `community_post_view_post_id_fkey`　`FOREIGN KEY (post_id) REFERENCES portal.community_content(id) ON DELETE CASCADE`
- `community_post_view_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id) ON DELETE CASCADE`

**索引**

- `CREATE INDEX community_monthly_views ON portal.community_post_view USING btree (viewed_at, post_id)`
- `CREATE UNIQUE INDEX community_post_view_pkey ON portal.community_post_view USING btree (post_id, user_id, view_day)`

### portal.community_reaction

员工在公开主帖上选择的表态

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `post_id` | `uuid` | 否 | — | 所属主帖标识 |
| 2 | `user_id` | `uuid` | 否 | — | 提交投票或表态的内部账号标识 |
| 3 | `code` | `text` | 否 | — | 表态种类 |
| 4 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 提交时间 |

**约束**

- `community_reaction_code_check`　`CHECK ((code = ANY (ARRAY['MELON'::text, 'LIKE'::text, 'LAUGH'::text, 'WATCH'::text])))`
- `community_reaction_pkey`　`PRIMARY KEY (post_id, user_id, code)`
- `community_reaction_post_id_fkey`　`FOREIGN KEY (post_id) REFERENCES portal.community_content(id)`
- `community_reaction_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX community_reaction_pkey ON portal.community_reaction USING btree (post_id, user_id, code)`
- `CREATE INDEX community_reaction_today ON portal.community_reaction USING btree (created_at, post_id)`

### portal.community_tag

社区分类内共享的标签；合并后的名称永久指向本分类保留的标签

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | `gen_random_uuid()` | 标签稳定标识 |
| 2 | `channel` | `text` | 否 | — | 所属六大话题分类之一 |
| 3 | `name` | `character varying(24)` | 否 | — | 员工发布时保存的展示名称 |
| 4 | `normalized_name` | `text` | 否 | — | 分类内去重的规范化名称 |
| 5 | `merged_into` | `uuid` | 是 | — | 合并后保留的正式标签标识，正式标签自身为空 |
| 6 | `row_version` | `integer` | 否 | `1` | 管理员合并时的乐观锁版本 |

**约束**

- `community_tag_channel_check`　`CHECK ((channel = ANY (ARRAY['TEA'::text, 'TECH'::text, 'CAMPUS'::text, 'HOBBY'::text, 'MARKET'::text, 'IDEAS'::text])))`
- `community_tag_channel_id_key`　`UNIQUE (channel, id)`
- `community_tag_channel_merged_into_fkey`　`FOREIGN KEY (channel, merged_into) REFERENCES portal.community_tag(channel, id)`
- `community_tag_channel_normalized_name_key`　`UNIQUE (channel, normalized_name)`
- `community_tag_check`　`CHECK ((id <> merged_into))`
- `community_tag_name_check`　`CHECK ((length(btrim((name)::text)) > 0))`
- `community_tag_normalized_name_check`　`CHECK ((normalized_name <> ''::text))`
- `community_tag_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE INDEX community_tag_aliases ON portal.community_tag USING btree (merged_into) WHERE (merged_into IS NOT NULL)`
- `CREATE UNIQUE INDEX community_tag_channel_id_key ON portal.community_tag USING btree (channel, id)`
- `CREATE UNIQUE INDEX community_tag_channel_normalized_name_key ON portal.community_tag USING btree (channel, normalized_name)`
- `CREATE UNIQUE INDEX community_tag_pkey ON portal.community_tag USING btree (id)`

### portal.community_term

社区审核词表；启用词在每次发布前检查，命中直接拒绝入库

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | `gen_random_uuid()` | 业务记录标识 |
| 2 | `term` | `character varying(120)` | 否 | — | 管理员维护的词条 |
| 3 | `normalized_term` | `text` | 否 | — | 规范化后唯一的匹配键 |
| 4 | `enabled` | `boolean` | 否 | `true` | 是否参与新发布审核 |
| 5 | `row_version` | `integer` | 否 | `1` | 并发更新版本 |
| 6 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 提交时间 |

**约束**

- `community_term_normalized_term_check`　`CHECK ((normalized_term <> ''::text))`
- `community_term_normalized_term_key`　`UNIQUE (normalized_term)`
- `community_term_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX community_term_normalized_term_key ON portal.community_term USING btree (normalized_term)`
- `CREATE UNIQUE INDEX community_term_pkey ON portal.community_term USING btree (id)`

### portal.community_vote

每名员工每帖一票，公开接口只返回计数与本人选择

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `post_id` | `uuid` | 否 | — | 所属主帖标识 |
| 2 | `user_id` | `uuid` | 否 | — | 提交投票或表态的内部账号标识 |
| 3 | `option_id` | `uuid` | 否 | — | 所选项标识 |
| 4 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 提交时间 |

**约束**

- `community_vote_pkey`　`PRIMARY KEY (post_id, user_id, option_id)`
- `community_vote_post_id_option_id_fkey`　`FOREIGN KEY (post_id, option_id) REFERENCES portal.community_option(post_id, id)`
- `community_vote_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX community_vote_pkey ON portal.community_vote USING btree (post_id, user_id, option_id)`
- `CREATE INDEX community_vote_today ON portal.community_vote USING btree (created_at, post_id)`

### portal.employee_todo

员工待办：本人创建本人负责为个人待办，分派事项由原分派人确认

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `creator_id` | `uuid` | 否 | — | 创建人标识 |
| 3 | `assignee_id` | `uuid` | 否 | — | 经办人标识 |
| 4 | `title` | `character varying(160)` | 否 | — | 标题 |
| 5 | `description` | `character varying(2000)` | 否 | `''::character varying` | 描述 |
| 6 | `state` | `character varying(16)` | 否 | `'OPEN'::character varying` | 状态 |
| 7 | `completion_note` | `character varying(2000)` | 否 | `''::character varying` | 接收人提交的完成说明 |
| 8 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时间 |
| 9 | `submitted_at` | `timestamp with time zone` | 是 | — | 提交时间 |
| 10 | `completed_at` | `timestamp with time zone` | 是 | — | 完成时间 |
| 11 | `row_version` | `integer` | 否 | `1` | 行版本 |
| 12 | `operation_id` | `uuid` | 否 | — | 创建待办的幂等操作标识 |
| 13 | `request_digest` | `character varying(64)` | 否 | — | 请求内容摘要 |
| 14 | `remind_at` | `timestamp with time zone` | 是 | — | 接收人可选的提醒时刻 |
| 15 | `reminder_seen_at` | `timestamp with time zone` | 是 | — | 接收人确认当前提醒的时刻，独立于待办办结 |

**约束**

- `employee_todo_assignee_id_fkey`　`FOREIGN KEY (assignee_id) REFERENCES iam.user_account(id)`
- `employee_todo_creator_id_fkey`　`FOREIGN KEY (creator_id) REFERENCES iam.user_account(id)`
- `employee_todo_creator_id_operation_id_key`　`UNIQUE (creator_id, operation_id)`
- `employee_todo_pkey`　`PRIMARY KEY (id)`
- `employee_todo_state_check`　`CHECK (((state)::text = ANY ((ARRAY['OPEN'::character varying, 'SUBMITTED'::character varying, 'COMPLETED'::character varying, 'DELETED'::character varying])::text[])))`

**索引**

- `CREATE UNIQUE INDEX employee_todo_creator_id_operation_id_key ON portal.employee_todo USING btree (creator_id, operation_id)`
- `CREATE INDEX employee_todo_due_reminders ON portal.employee_todo USING btree (assignee_id, remind_at, id) WHERE (((state)::text = 'OPEN'::text) AND (remind_at IS NOT NULL) AND (reminder_seen_at IS NULL))`
- `CREATE UNIQUE INDEX employee_todo_pkey ON portal.employee_todo USING btree (id)`
- `CREATE INDEX ix_employee_todo_assignee ON portal.employee_todo USING btree (assignee_id, state, id)`
- `CREATE INDEX ix_employee_todo_creator ON portal.employee_todo USING btree (creator_id, state, id)`

### portal.feedback

员工意见反馈；本人读取，IT办理，操作号防重复提交

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `applicant_id` | `uuid` | 否 | — | 反馈申请人，只能读取本人记录 |
| 3 | `category` | `character varying(16)` | 否 | — | 受控公告或反馈分类 |
| 4 | `content` | `character varying(1000)` | 否 | — | 员工反馈正文，最多1000字符 |
| 5 | `state` | `character varying(16)` | 否 | `'OPEN'::character varying` | 公告发布或反馈办理状态，不等同于权限 |
| 6 | `operation_id` | `uuid` | 否 | — | 同一员工重试复用的操作号 |
| 7 | `request_digest` | `character varying(64)` | 否 | — | 规范化请求摘要，防止同一操作号替换内容 |
| 8 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 服务端首次写入时刻 |
| 9 | `row_version` | `integer` | 否 | `1` | 并发更新版本，管理提交必须匹配 |
| 10 | `content_format` | `character varying(16)` | 否 | `'LEGACY'::character varying` | 内容格式 |

**约束**

- `feedback_applicant_id_fkey`　`FOREIGN KEY (applicant_id) REFERENCES iam.user_account(id)`
- `feedback_applicant_id_operation_id_key`　`UNIQUE (applicant_id, operation_id)`
- `feedback_content_format_check`　`CHECK (((content_format)::text = ANY ((ARRAY['LEGACY'::character varying, 'MARKDOWN'::character varying])::text[])))`
- `feedback_pkey`　`PRIMARY KEY (id)`
- `feedback_state_check`　`CHECK (((state)::text = ANY ((ARRAY['OPEN'::character varying, 'PROCESSING'::character varying, 'RESOLVED'::character varying])::text[])))`

**索引**

- `CREATE INDEX feedback_applicant ON portal.feedback USING btree (applicant_id, created_at DESC, id)`
- `CREATE UNIQUE INDEX feedback_applicant_id_operation_id_key ON portal.feedback USING btree (applicant_id, operation_id)`
- `CREATE INDEX feedback_pending ON portal.feedback USING btree (created_at, id) WHERE ((state)::text <> 'RESOLVED'::text)`
- `CREATE UNIQUE INDEX feedback_pkey ON portal.feedback USING btree (id)`

### portal.feedback_image

随反馈或答复一起提交的截图，读取权限继承反馈

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `feedback_id` | `uuid` | 否 | — | 反馈标识 |
| 2 | `reply_id` | `uuid` | 是 | — | 为空时截图属于反馈正文 |
| 3 | `image_key` | `uuid` | 否 | — | Markdown 中引用的消息内截图标识 |
| 4 | `media_type` | `character varying(16)` | 否 | — | 媒体类型 |
| 5 | `image_bytes` | `bytea` | 否 | — | 经解码和重新编码的截图，单张上限 2 MiB |

**约束**

- `feedback_image_feedback_id_fkey`　`FOREIGN KEY (feedback_id) REFERENCES portal.feedback(id)`
- `feedback_image_feedback_id_reply_id_image_key_key`　`UNIQUE NULLS NOT DISTINCT (feedback_id, reply_id, image_key)`
- `feedback_image_image_bytes_check`　`CHECK (((octet_length(image_bytes) >= 1) AND (octet_length(image_bytes) <= 2097152)))`
- `feedback_image_media_type_check`　`CHECK (((media_type)::text = ANY ((ARRAY['image/png'::character varying, 'image/jpeg'::character varying])::text[])))`
- `feedback_image_reply_id_fkey`　`FOREIGN KEY (reply_id) REFERENCES portal.feedback_reply(id)`

**索引**

- `CREATE UNIQUE INDEX feedback_image_feedback_id_reply_id_image_key_key ON portal.feedback_image USING btree (feedback_id, reply_id, image_key) NULLS NOT DISTINCT`

### portal.feedback_reply

IT答复历史，也是员工站内消息来源；已读不改变办理状态

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `feedback_id` | `uuid` | 否 | — | 答复关联的反馈标识 |
| 3 | `body` | `character varying(2000)` | 否 | — | 公告纯文本正文或IT答复；按入口分别限制长度 |
| 4 | `author_id` | `uuid` | 否 | — | IT答复员工标识 |
| 5 | `author_name` | `character varying(128)` | 否 | — | 答复时实际姓名快照 |
| 6 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 服务端首次写入时刻 |
| 7 | `read_at` | `timestamp with time zone` | 是 | — | 申请人首次确认阅读答复的时刻 |
| 8 | `content_format` | `character varying(16)` | 否 | `'LEGACY'::character varying` | 内容格式 |

**约束**

- `feedback_reply_author_id_fkey`　`FOREIGN KEY (author_id) REFERENCES iam.user_account(id)`
- `feedback_reply_content_format_check`　`CHECK (((content_format)::text = ANY ((ARRAY['LEGACY'::character varying, 'MARKDOWN'::character varying])::text[])))`
- `feedback_reply_feedback_id_fkey`　`FOREIGN KEY (feedback_id) REFERENCES portal.feedback(id)`
- `feedback_reply_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE INDEX feedback_reply_lookup ON portal.feedback_reply USING btree (feedback_id, created_at, id)`
- `CREATE UNIQUE INDEX feedback_reply_pkey ON portal.feedback_reply USING btree (id)`

### portal.home_quote_preferences

员工个人首页语句偏好，同一账号跨浏览器使用

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `user_id` | `uuid` | 否 | — | 当前会话所属的账号，每人仅一行 |
| 2 | `mode` | `character varying(8)` | 否 | — | 首页语句来源：在线、个人固定、个人随机或混合随机 |
| 3 | `personal_quotes` | `character varying(120)[]` | 否 | — | 按添加顺序保存的个人句子清单，最多五十句 |
| 4 | `fixed_quote` | `character varying(120)` | 否 | — | 个人清单中选定的固定句子，空清单使用空字符串 |

**约束**

- `home_quote_preferences_check`　`CHECK ((((mode)::text = 'online'::text) OR (cardinality(personal_quotes) > 0)))`
- `home_quote_preferences_check1`　`CHECK ((((cardinality(personal_quotes) = 0) AND ((fixed_quote)::text = ''::text)) OR ((fixed_quote)::text = ANY ((personal_quotes)::text[]))))`
- `home_quote_preferences_mode_check`　`CHECK (((mode)::text = ANY ((ARRAY['online'::character varying, 'fixed'::character varying, 'personal'::character varying, 'mixed'::character varying])::text[])))`
- `home_quote_preferences_personal_quotes_check`　`CHECK ((cardinality(personal_quotes) <= 50))`
- `home_quote_preferences_personal_quotes_check1`　`CHECK (((array_position(personal_quotes, NULL::character varying) IS NULL) AND (array_position(personal_quotes, ''::character varying) IS NULL)))`
- `home_quote_preferences_pkey`　`PRIMARY KEY (user_id)`
- `home_quote_preferences_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id) ON DELETE CASCADE`

**索引**

- `CREATE UNIQUE INDEX home_quote_preferences_pkey ON portal.home_quote_preferences USING btree (user_id)`

### portal.meeting_attendee

受邀关系、个人回复和原始会前材料

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `meeting_id` | `uuid` | 否 | — | 会议标识 |
| 3 | `user_id` | `uuid` | 否 | — | 账号标识 |
| 4 | `reply` | `text` | 否 | `'PENDING'::text` | 参会回复 |
| 5 | `decline_reason` | `text` | 是 | — | 拒绝参会原因 |
| 6 | `material_required` | `boolean` | 否 | — | 发起时确定的部门经理或普通会议指定人员 |
| 7 | `report` | `text` | 是 | — | 汇报内容 |
| 8 | `topics` | `text` | 是 | — | 议题 |
| 9 | `invited_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 邀请时间 |
| 10 | `replied_at` | `timestamp with time zone` | 是 | — | 回复时间 |
| 11 | `material_at` | `timestamp with time zone` | 是 | — | 材料提交时间 |
| 12 | `removed_at` | `timestamp with time zone` | 是 | — | 移除后终止原邀请权限和待办 |
| 13 | `read_material_revision` | `text` | 是 | — | 本人确认的其他员工会前资料版本 |
| 14 | `read_material_at` | `timestamp with time zone` | 是 | — | 本人对该版本确认已阅读的时间 |
| 15 | `weekly_department_id` | `uuid` | 是 | — | 邀请时归属的周报部门，保留历史及子部门边界 |
| 16 | `material_only` | `boolean` | 否 | `false` | 仅作为补录材料的归属人，不构成会议邀请、占用或详情权限 |

**约束**

- `meeting_attendee_check`　`CHECK (((reply = 'DECLINED'::text) = (decline_reason IS NOT NULL)))`
- `meeting_attendee_meeting_id_fkey`　`FOREIGN KEY (meeting_id) REFERENCES portal.meeting_booking(id)`
- `meeting_attendee_meeting_id_user_id_key`　`UNIQUE (meeting_id, user_id)`
- `meeting_attendee_pkey`　`PRIMARY KEY (id)`
- `meeting_attendee_reply_check`　`CHECK ((reply = ANY (ARRAY['PENDING'::text, 'ACCEPTED'::text, 'DECLINED'::text])))`
- `meeting_attendee_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`
- `meeting_attendee_weekly_department_id_fkey`　`FOREIGN KEY (weekly_department_id) REFERENCES iam.department(id)`

**索引**

- `CREATE UNIQUE INDEX meeting_attendee_meeting_id_user_id_key ON portal.meeting_attendee USING btree (meeting_id, user_id)`
- `CREATE UNIQUE INDEX meeting_attendee_pkey ON portal.meeting_attendee USING btree (id)`
- `CREATE INDEX meeting_attendee_user ON portal.meeting_attendee USING btree (user_id, meeting_id) WHERE (removed_at IS NULL)`

### portal.meeting_booking

预约及纪要根记录，改期保留原会议标识

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `organizer_id` | `uuid` | 否 | — | 会议发起人标识 |
| 3 | `room_id` | `uuid` | 是 | — | 为空时使用会议说明中的其他地点，不占用配置会议室 |
| 4 | `kind` | `text` | 否 | — | 业务分类 |
| 5 | `subject` | `text` | 否 | — | 主题 |
| 6 | `description` | `text` | 是 | — | 描述 |
| 7 | `urgent` | `boolean` | 否 | — | 是否紧急 |
| 8 | `collect_materials` | `boolean` | 否 | — | 是否收集会前材料 |
| 9 | `track_follow_up` | `boolean` | 否 | — | 是否跟踪会后事项 |
| 10 | `starts_at` | `timestamp with time zone` | 否 | — | 计划开始时间 |
| 11 | `ends_at` | `timestamp with time zone` | 否 | — | 计划结束时间 |
| 12 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时间 |
| 13 | `cancelled_at` | `timestamp with time zone` | 是 | — | 取消时间 |
| 14 | `cancel_reason` | `text` | 是 | — | 取消原因 |
| 15 | `minutes` | `jsonb` | 是 | — | 底稿、总结、决议及发布前待办草稿 |
| 16 | `minutes_published_at` | `timestamp with time zone` | 是 | — | 纪要发布时间 |
| 17 | `closed_at` | `timestamp with time zone` | 是 | — | 发起人确认办结时刻；普通会议自动办结由预定结束时刻计算 |
| 18 | `row_version` | `integer` | 否 | `1` | 行版本 |
| 19 | `material_types` | `text[]` | 是 | — | 会前材料类别 |
| 20 | `actual_started_at` | `timestamp with time zone` | 是 | — | 发起人实际开始会议的时刻，也是回复和会前材料截止时刻 |
| 21 | `actual_ended_at` | `timestamp with time zone` | 是 | — | 发起人实际结束会议的时刻，用于开放纪要填写 |
| 22 | `live_notes` | `text` | 是 | — | 发起人开会期间保存的会议记录，发布纪要时使用独立文本快照及共享名单 |
| 23 | `share_all` | `boolean` | 是 | — | 新会议发起时设置的全程共享开关；为空时沿用历史纪要的逐项权限 |
| 24 | `live_decisions` | `text` | 是 | — | 发起人在会议进行时保存的决议，带入纪要底稿 |
| 25 | `coordination_results` | `jsonb` | 否 | `'[]'::jsonb` | 会中逐条保存的协调事项结论、责任人与会后跟踪决定 |
| 26 | `online_weekly_report` | `boolean` | 否 | `false` | 启用部门协作周报，由发起人提取为会前材料 |

**约束**

- `meeting_actual_time_order`　`CHECK (((actual_ended_at IS NULL) OR ((actual_started_at IS NOT NULL) AND (actual_ended_at >= actual_started_at))))`
- `meeting_booking_check`　`CHECK ((ends_at > starts_at))`
- `meeting_booking_check1`　`CHECK (((kind <> 'WEEKLY'::text) OR (collect_materials AND track_follow_up)))`
- `meeting_booking_check2`　`CHECK (((cancelled_at IS NULL) = (cancel_reason IS NULL)))`
- `meeting_booking_kind_check`　`CHECK ((kind = ANY (ARRAY['ORDINARY'::text, 'WEEKLY'::text])))`
- `meeting_booking_organizer_id_fkey`　`FOREIGN KEY (organizer_id) REFERENCES iam.user_account(id)`
- `meeting_booking_pkey`　`PRIMARY KEY (id)`
- `meeting_booking_room_id_fkey`　`FOREIGN KEY (room_id) REFERENCES portal.meeting_room(id)`
- `meeting_booking_subject_check`　`CHECK ((btrim(subject) <> ''::text))`
- `meeting_location_required`　`CHECK (((room_id IS NOT NULL) OR (NULLIF(btrim(description), ''::text) IS NOT NULL)))`

**索引**

- `CREATE UNIQUE INDEX meeting_booking_pkey ON portal.meeting_booking USING btree (id)`
- `CREATE INDEX meeting_organizer_time ON portal.meeting_booking USING btree (organizer_id, starts_at, ends_at) WHERE (cancelled_at IS NULL)`
- `CREATE INDEX meeting_room_time ON portal.meeting_booking USING btree (room_id, starts_at, ends_at) WHERE (cancelled_at IS NULL)`

### portal.meeting_item

纪要待办的个人跟踪记录，同一事项共用分组标识并独立反馈

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `meeting_id` | `uuid` | 否 | — | 会议标识 |
| 3 | `assignee_id` | `uuid` | 否 | — | 经办人标识 |
| 4 | `content` | `text` | 否 | — | 内容 |
| 5 | `due_at` | `timestamp with time zone` | 否 | — | 截止时间 |
| 6 | `state` | `text` | 否 | `'PENDING'::text` | 状态 |
| 7 | `history` | `jsonb` | 否 | `'[]'::jsonb` | 按提交顺序保存每次反馈、退回原因和确认 |
| 8 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时间 |
| 9 | `confirmed_at` | `timestamp with time zone` | 是 | — | 会议事项确认时间 |
| 10 | `coordination_key` | `character varying(48)` | 是 | — | 生成该待办的协调事项行标识；手工待办为空 |
| 11 | `group_id` | `uuid` | 否 | — | 同一会后事项的分组标识，原单人待办以原记录 ID 分组 |
| 12 | `removed_at` | `timestamp with time zone` | 是 | — | 取消跟踪人员的时间，保留已提交的反馈历史 |

**约束**

- `meeting_item_assignee_id_fkey`　`FOREIGN KEY (assignee_id) REFERENCES iam.user_account(id)`
- `meeting_item_content_check`　`CHECK ((btrim(content) <> ''::text))`
- `meeting_item_meeting_id_fkey`　`FOREIGN KEY (meeting_id) REFERENCES portal.meeting_booking(id)`
- `meeting_item_pkey`　`PRIMARY KEY (id)`
- `meeting_item_state_check`　`CHECK ((state = ANY (ARRAY['PENDING'::text, 'SUBMITTED'::text, 'RETURNED'::text, 'CONFIRMED'::text])))`

**索引**

- `CREATE INDEX meeting_item_assignee ON portal.meeting_item USING btree (assignee_id, state, due_at)`
- `CREATE INDEX meeting_item_booking ON portal.meeting_item USING btree (meeting_id)`
- `CREATE UNIQUE INDEX meeting_item_coordination_tracker ON portal.meeting_item USING btree (meeting_id, coordination_key, assignee_id) WHERE ((coordination_key IS NOT NULL) AND (removed_at IS NULL))`
- `CREATE UNIQUE INDEX meeting_item_group_tracker ON portal.meeting_item USING btree (group_id, assignee_id) WHERE (removed_at IS NULL)`
- `CREATE UNIQUE INDEX meeting_item_pkey ON portal.meeting_item USING btree (id)`

### portal.meeting_material

按受邀员工和材料类型保存会前提交与提交时的员工资料

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `attendee_id` | `uuid` | 否 | — | 参会记录标识 |
| 2 | `kind` | `text` | 否 | — | 业务分类 |
| 3 | `payload` | `jsonb` | 否 | — | 材料内容 |
| 4 | `submitted_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 提交时间 |

**约束**

- `meeting_material_attendee_id_fkey`　`FOREIGN KEY (attendee_id) REFERENCES portal.meeting_attendee(id) ON DELETE CASCADE`
- `meeting_material_kind_check`　`CHECK ((kind = ANY (ARRAY['REPORT'::text, 'WEEKLY_PLAN'::text, 'TOPICS'::text, 'COORDINATION'::text])))`
- `meeting_material_pkey`　`PRIMARY KEY (attendee_id, kind)`

**索引**

- `CREATE UNIQUE INDEX meeting_material_pkey ON portal.meeting_material USING btree (attendee_id, kind)`

### portal.meeting_material_image

会前周报内联图片，随材料保存，访问权限继承对应材料

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `attendee_id` | `uuid` | 否 | — | 参会记录标识 |
| 2 | `kind` | `text` | 否 | — | 业务分类 |
| 3 | `image_key` | `uuid` | 否 | — | 图片引用键 |
| 4 | `media_type` | `character varying(16)` | 否 | — | 媒体类型 |
| 5 | `image_bytes` | `bytea` | 否 | — | 图片二进制内容 |

**约束**

- `meeting_material_image_attendee_id_kind_fkey`　`FOREIGN KEY (attendee_id, kind) REFERENCES portal.meeting_material(attendee_id, kind) ON DELETE CASCADE`
- `meeting_material_image_image_bytes_check`　`CHECK (((octet_length(image_bytes) >= 1) AND (octet_length(image_bytes) <= 2097152)))`
- `meeting_material_image_kind_check`　`CHECK ((kind = ANY (ARRAY['REPORT'::text, 'WEEKLY_PLAN'::text])))`
- `meeting_material_image_media_type_check`　`CHECK (((media_type)::text = ANY ((ARRAY['image/png'::character varying, 'image/jpeg'::character varying])::text[])))`
- `meeting_material_image_pkey`　`PRIMARY KEY (attendee_id, kind, image_key)`

**索引**

- `CREATE UNIQUE INDEX meeting_material_image_pkey ON portal.meeting_material_image USING btree (attendee_id, kind, image_key)`

### portal.meeting_message

会议站内消息，阅读不改变会议办理状态

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `user_id` | `uuid` | 否 | — | 账号标识 |
| 3 | `meeting_id` | `uuid` | 否 | — | 会议标识 |
| 4 | `item_id` | `uuid` | 是 | — | 事项标识 |
| 5 | `kind` | `text` | 否 | — | 业务分类 |
| 6 | `content` | `text` | 否 | — | 内容 |
| 7 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时间 |
| 8 | `read_at` | `timestamp with time zone` | 是 | — | 已读时间 |

**约束**

- `meeting_message_item_id_fkey`　`FOREIGN KEY (item_id) REFERENCES portal.meeting_item(id)`
- `meeting_message_meeting_id_fkey`　`FOREIGN KEY (meeting_id) REFERENCES portal.meeting_booking(id)`
- `meeting_message_pkey`　`PRIMARY KEY (id)`
- `meeting_message_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX meeting_message_pkey ON portal.meeting_message USING btree (id)`
- `CREATE INDEX meeting_message_recipient ON portal.meeting_message USING btree (user_id, created_at DESC)`

### portal.meeting_room

会议地点选项，停用后保留历史引用

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `name` | `text` | 否 | — | 名称 |
| 3 | `enabled` | `boolean` | 否 | `true` | 启用标记 |

**约束**

- `meeting_room_name_check`　`CHECK ((btrim(name) <> ''::text))`
- `meeting_room_name_key`　`UNIQUE (name)`
- `meeting_room_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX meeting_room_name_key ON portal.meeting_room USING btree (name)`
- `CREATE UNIQUE INDEX meeting_room_pkey ON portal.meeting_room USING btree (id)`

### portal.meeting_weekly_department

每场周会每个受邀部门一张表，提交及提取版本独立记录

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `meeting_id` | `uuid` | 否 | — | 会议标识 |
| 2 | `department_id` | `uuid` | 否 | — | 部门标识 |
| 3 | `name` | `text` | 否 | — | 名称 |
| 4 | `submitted_version` | `integer` | 是 | — | 已提交版本 |
| 5 | `extracted_version` | `integer` | 是 | — | 发起人已提取的周报版本 |

**约束**

- `meeting_weekly_department_department_id_fkey`　`FOREIGN KEY (department_id) REFERENCES iam.department(id)`
- `meeting_weekly_department_meeting_id_fkey`　`FOREIGN KEY (meeting_id) REFERENCES portal.meeting_booking(id)`
- `meeting_weekly_department_pkey`　`PRIMARY KEY (meeting_id, department_id)`

**索引**

- `CREATE UNIQUE INDEX meeting_weekly_department_pkey ON portal.meeting_weekly_department USING btree (meeting_id, department_id)`

### portal.meeting_weekly_excel

本场周会本部门原生 XLSX 草稿，文档服务最终保存后更新

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `meeting_id` | `uuid` | 否 | — | 会议标识 |
| 2 | `department_id` | `uuid` | 否 | — | 部门标识 |
| 3 | `workbook` | `bytea` | 否 | — | 周报工作簿 |
| 4 | `saved_at` | `timestamp with time zone` | 是 | — | 保存时间 |
| 5 | `revision` | `integer` | 否 | `1` | 修订版本 |

**约束**

- `meeting_weekly_excel_meeting_id_department_id_fkey`　`FOREIGN KEY (meeting_id, department_id) REFERENCES portal.meeting_weekly_department(meeting_id, department_id)`
- `meeting_weekly_excel_pkey`　`PRIMARY KEY (meeting_id, department_id)`

**索引**

- `CREATE UNIQUE INDEX meeting_weekly_excel_pkey ON portal.meeting_weekly_excel USING btree (meeting_id, department_id)`

### portal.meeting_weekly_excel_participant

原生编辑或阅览必须绑定当前登录和受邀范围

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `session_id` | `uuid` | 否 | — | 会话标识 |
| 2 | `user_id` | `uuid` | 否 | — | 账号标识 |
| 3 | `login_session_id` | `uuid` | 否 | — | 登录会话标识 |

**约束**

- `meeting_weekly_excel_participant_login_session_id_fkey`　`FOREIGN KEY (login_session_id) REFERENCES iam.session(id)`
- `meeting_weekly_excel_participant_pkey`　`PRIMARY KEY (session_id, user_id)`
- `meeting_weekly_excel_participant_session_id_fkey`　`FOREIGN KEY (session_id) REFERENCES portal.meeting_weekly_excel_session(id) ON DELETE CASCADE`
- `meeting_weekly_excel_participant_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX meeting_weekly_excel_participant_pkey ON portal.meeting_weekly_excel_participant USING btree (session_id, user_id)`

### portal.meeting_weekly_excel_session

部门 Excel 的协作批次及阅览票据，固定来源版本

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `meeting_id` | `uuid` | 否 | — | 会议标识 |
| 3 | `department_id` | `uuid` | 否 | — | 部门标识 |
| 4 | `state` | `text` | 否 | — | 状态 |
| 5 | `base_revision` | `integer` | 否 | — | 开始编辑时的版本 |
| 6 | `submission_version` | `integer` | 是 | — | 提交版本 |
| 7 | `message` | `text` | 是 | — | 提示信息 |
| 8 | `expires_at` | `timestamp with time zone` | 否 | `(CURRENT_TIMESTAMP + '02:00:00'::interval)` | 失效时间 |

**约束**

- `meeting_weekly_excel_session_meeting_id_department_id_fkey`　`FOREIGN KEY (meeting_id, department_id) REFERENCES portal.meeting_weekly_excel(meeting_id, department_id)`
- `meeting_weekly_excel_session_pkey`　`PRIMARY KEY (id)`
- `meeting_weekly_excel_session_state_check`　`CHECK ((state = ANY (ARRAY['EDITING'::text, 'READING'::text, 'CLOSED'::text, 'FAILED'::text])))`

**索引**

- `CREATE UNIQUE INDEX meeting_weekly_excel_active ON portal.meeting_weekly_excel_session USING btree (meeting_id, department_id) WHERE (state = 'EDITING'::text)`
- `CREATE UNIQUE INDEX meeting_weekly_excel_session_pkey ON portal.meeting_weekly_excel_session USING btree (id)`

### portal.meeting_weekly_image

周报草稿及已提交版本引用的截图

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `row_id` | `uuid` | 否 | — | 周报行标识 |
| 2 | `image_key` | `uuid` | 否 | — | 图片引用键 |
| 3 | `media_type` | `character varying(16)` | 否 | — | 媒体类型 |
| 4 | `image_bytes` | `bytea` | 否 | — | 图片二进制内容 |

**约束**

- `meeting_weekly_image_image_bytes_check`　`CHECK (((octet_length(image_bytes) >= 1) AND (octet_length(image_bytes) <= 2097152)))`
- `meeting_weekly_image_media_type_check`　`CHECK (((media_type)::text = ANY ((ARRAY['image/png'::character varying, 'image/jpeg'::character varying])::text[])))`
- `meeting_weekly_image_pkey`　`PRIMARY KEY (row_id, image_key)`
- `meeting_weekly_image_row_id_fkey`　`FOREIGN KEY (row_id) REFERENCES portal.meeting_weekly_row(id)`

**索引**

- `CREATE UNIQUE INDEX meeting_weekly_image_pkey ON portal.meeting_weekly_image USING btree (row_id, image_key)`

### portal.meeting_weekly_row

协作草稿行，保留原填报人、最后修改人及并发版本

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `meeting_id` | `uuid` | 否 | — | 会议标识 |
| 3 | `department_id` | `uuid` | 否 | — | 部门标识 |
| 4 | `kind` | `text` | 否 | — | 业务分类 |
| 5 | `author_id` | `uuid` | 否 | — | 作者标识 |
| 6 | `author_name` | `text` | 否 | — | 作者姓名 |
| 7 | `employee_no` | `text` | 否 | — | 工号 |
| 8 | `updated_by` | `text` | 否 | — | 更新人标识 |
| 9 | `updated_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 更新时间 |
| 10 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时间 |
| 11 | `version` | `integer` | 否 | `1` | 版本 |
| 12 | `deleted` | `boolean` | 否 | `false` | 删除标记 |
| 13 | `data` | `jsonb` | 否 | — | 本行业务内容 |

**约束**

- `meeting_weekly_row_author_id_fkey`　`FOREIGN KEY (author_id) REFERENCES portal.meeting_attendee(id)`
- `meeting_weekly_row_kind_check`　`CHECK ((kind = ANY (ARRAY['REPORT'::text, 'WEEKLY_PLAN'::text, 'COORDINATION'::text])))`
- `meeting_weekly_row_meeting_id_department_id_fkey`　`FOREIGN KEY (meeting_id, department_id) REFERENCES portal.meeting_weekly_department(meeting_id, department_id)`
- `meeting_weekly_row_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX meeting_weekly_row_pkey ON portal.meeting_weekly_row USING btree (id)`
- `CREATE INDEX meeting_weekly_row_sheet ON portal.meeting_weekly_row USING btree (meeting_id, department_id, created_at, id) WHERE (NOT deleted)`

### portal.meeting_weekly_submission

部门负责人提交的不可变周报版本，重开和提取不会删除历史

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `meeting_id` | `uuid` | 否 | — | 会议标识 |
| 2 | `department_id` | `uuid` | 否 | — | 部门标识 |
| 3 | `version` | `integer` | 否 | — | 版本 |
| 4 | `submitted_by` | `text` | 否 | — | 提交人标识 |
| 5 | `submitted_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 提交时间 |
| 6 | `rows` | `jsonb` | 否 | — | 本次提交时的周报行快照 |
| 7 | `workbook` | `bytea` | 是 | — | 提交时经校验的原始 XLSX，保留原格式和截图 |

**约束**

- `meeting_weekly_submission_meeting_id_department_id_fkey`　`FOREIGN KEY (meeting_id, department_id) REFERENCES portal.meeting_weekly_department(meeting_id, department_id)`
- `meeting_weekly_submission_pkey`　`PRIMARY KEY (meeting_id, department_id, version)`

**索引**

- `CREATE UNIQUE INDEX meeting_weekly_submission_pkey ON portal.meeting_weekly_submission USING btree (meeting_id, department_id, version)`

### portal.production_alarm

设备仪表报警、触发读数与恢复记录

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `batch_id` | `uuid` | 是 | — | 仅填写已核准关联的生产批号，共用设备归属待核时留空 |
| 3 | `workshop` | `character varying(8)` | 否 | — | 生产车间 |
| 4 | `node_name` | `text` | 否 | — | 节点名称 |
| 5 | `equipment` | `text` | 否 | — | 设备或罐号 |
| 6 | `instrument` | `text` | 否 | — | 仪表或监测项目 |
| 7 | `value` | `numeric` | 否 | — | 触发时仪表示值 |
| 8 | `limit_value` | `numeric` | 否 | — | 报警限值 |
| 9 | `unit` | `text` | 否 | — | 计量单位 |
| 10 | `direction` | `character varying(4)` | 否 | — | 报警方向 |
| 11 | `created_by` | `uuid` | 否 | — | 创建人标识 |
| 12 | `occurred_at` | `timestamp with time zone` | 否 | `now()` | 业务发生时间 |
| 13 | `resolved_at` | `timestamp with time zone` | 是 | — | 恢复时间 |
| 14 | `resolved_by` | `uuid` | 是 | — | 恢复登记人标识 |
| 15 | `is_sample` | `boolean` | 否 | `false` | 随版本导入的模拟仪表报警，含未关联批号的公用设备报警 |

**约束**

- `production_alarm_batch_id_fkey`　`FOREIGN KEY (batch_id) REFERENCES portal.production_batch(id)`
- `production_alarm_created_by_fkey`　`FOREIGN KEY (created_by) REFERENCES iam.user_account(id)`
- `production_alarm_direction_check`　`CHECK (((direction)::text = ANY ((ARRAY['HIGH'::character varying, 'LOW'::character varying])::text[])))`
- `production_alarm_pkey`　`PRIMARY KEY (id)`
- `production_alarm_resolved_by_fkey`　`FOREIGN KEY (resolved_by) REFERENCES iam.user_account(id)`

**索引**

- `CREATE INDEX production_alarm_active ON portal.production_alarm USING btree (occurred_at DESC) WHERE (resolved_at IS NULL)`
- `CREATE INDEX production_alarm_batch ON portal.production_alarm USING btree (batch_id, occurred_at DESC)`
- `CREATE UNIQUE INDEX production_alarm_pkey ON portal.production_alarm USING btree (id)`

### portal.production_batch

生产批次状态。变更当前节点只记录现场事实，不替代受控签审

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `route_code` | `character varying(40)` | 否 | — | 带版本的生产路线，已有批永远按原路线解释 |
| 3 | `product_name` | `text` | 否 | — | 产品名称 |
| 4 | `batch_no` | `text` | 否 | — | 生产批号 |
| 5 | `node_key` | `character varying(40)` | 否 | — | 路线内的节点键 |
| 6 | `equipment` | `text` | 否 | `''::text` | 设备或罐号 |
| 7 | `version` | `integer` | 否 | `1` | 版本 |
| 8 | `qc_result` | `text` | 是 | — | 管理员按单号核对的成品全检结论摘要，与QA放行凭据独立 |
| 9 | `qc_document_no` | `text` | 是 | — | 全检单据编号 |
| 10 | `created_by` | `uuid` | 否 | — | 创建人标识 |
| 11 | `created_at` | `timestamp with time zone` | 否 | `now()` | 创建时间 |
| 12 | `updated_at` | `timestamp with time zone` | 否 | `now()` | 更新时间 |
| 13 | `qc_submission_id` | `uuid` | 是 | — | 全检凭据标识 |
| 14 | `is_sample` | `boolean` | 否 | `false` | 随版本导入的试用批次 |
| 15 | `product_id` | `uuid` | 是 | — | 产品标识 |
| 16 | `lead_id` | `uuid` | 是 | — | 建批时指定的批次负责人 |
| 17 | `batch_quantity` | `numeric` | 是 | — | 生产批量 |
| 18 | `batch_unit` | `text` | 是 | — | 生产批量单位 |
| 19 | `procedure_no` | `text` | 是 | — | 执行工艺规程编号 |
| 20 | `procedure_version` | `text` | 是 | — | 工艺规程版本号 |
| 21 | `record_no` | `text` | 是 | — | 执行批生产记录编号 |
| 22 | `author_name` | `text` | 是 | — | 生产指令单制定人 |
| 23 | `approver_name` | `text` | 是 | — | 批准人姓名 |
| 24 | `reviewer_name` | `text` | 是 | — | 生产指令单 QA 审核人 |
| 25 | `picking_state` | `text` | 是 | — | 空表示原台账；新批次以实物交接、签收和逐项核对推进 |

**约束**

- `production_batch_created_by_fkey`　`FOREIGN KEY (created_by) REFERENCES iam.user_account(id)`
- `production_batch_lead_id_fkey`　`FOREIGN KEY (lead_id) REFERENCES iam.user_account(id)`
- `production_batch_pkey`　`PRIMARY KEY (id)`
- `production_batch_product_id_fkey`　`FOREIGN KEY (product_id) REFERENCES portal.production_product(id)`
- `production_batch_qc_submission_id_fkey`　`FOREIGN KEY (qc_submission_id) REFERENCES portal.production_submission(id)`
- `production_batch_route_code_fkey`　`FOREIGN KEY (route_code) REFERENCES portal.production_route(code)`
- `production_batch_route_code_node_key_fkey`　`FOREIGN KEY (route_code, node_key) REFERENCES portal.production_node(route_code, key)`
- `production_batch_route_code_product_name_batch_no_key`　`UNIQUE (route_code, product_name, batch_no)`

**索引**

- `CREATE UNIQUE INDEX production_batch_pkey ON portal.production_batch USING btree (id)`
- `CREATE UNIQUE INDEX production_batch_route_code_product_name_batch_no_key ON portal.production_batch USING btree (route_code, product_name, batch_no)`
- `CREATE UNIQUE INDEX production_registered_batch_no ON portal.production_batch USING btree (product_id, batch_no) WHERE (product_id IS NOT NULL)`

### portal.production_command

同一人员同一操作号仅可对应一项业务请求，重试返回既有结果

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `actor_id` | `uuid` | 否 | — | 操作人标识 |
| 2 | `operation_id` | `uuid` | 否 | — | 幂等操作标识 |
| 3 | `request_digest` | `character(64)` | 否 | — | 请求内容摘要 |
| 4 | `result_id` | `uuid` | 否 | — | 操作结果标识 |

**约束**

- `production_command_actor_id_fkey`　`FOREIGN KEY (actor_id) REFERENCES iam.user_account(id)`
- `production_command_pkey`　`PRIMARY KEY (actor_id, operation_id)`

**索引**

- `CREATE UNIQUE INDEX production_command_pkey ON portal.production_command USING btree (actor_id, operation_id)`

### portal.production_delivery

交接事件对应的实际物料、批号和数量

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `event_id` | `uuid` | 否 | — | 关联事件标识 |
| 2 | `material_id` | `uuid` | 否 | — | 物料行标识 |
| 3 | `lot` | `text` | 否 | — | 本次交接的物料批号 |
| 4 | `quantity` | `numeric` | 否 | — | 实际交接数量 |

**约束**

- `production_delivery_event_id_fkey`　`FOREIGN KEY (event_id) REFERENCES portal.production_job_event(id)`
- `production_delivery_material_id_fkey`　`FOREIGN KEY (material_id) REFERENCES portal.production_material(id)`
- `production_delivery_pkey`　`PRIMARY KEY (event_id, material_id, lot)`
- `production_delivery_quantity_check`　`CHECK ((quantity > (0)::numeric))`

**索引**

- `CREATE INDEX production_delivery_material ON portal.production_delivery USING btree (material_id)`
- `CREATE UNIQUE INDEX production_delivery_pkey ON portal.production_delivery USING btree (event_id, material_id, lot)`

### portal.production_duty

批次各节点的指定负责人

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `batch_id` | `uuid` | 否 | — | 生产批次标识 |
| 2 | `node_key` | `character varying(40)` | 否 | — | 路线内的节点键 |
| 3 | `person_id` | `uuid` | 否 | — | 岗位人员标识 |

**约束**

- `production_duty_batch_id_fkey`　`FOREIGN KEY (batch_id) REFERENCES portal.production_batch(id)`
- `production_duty_person_id_fkey`　`FOREIGN KEY (person_id) REFERENCES iam.user_account(id)`
- `production_duty_pkey`　`PRIMARY KEY (batch_id, node_key)`

**索引**

- `CREATE UNIQUE INDEX production_duty_pkey ON portal.production_duty USING btree (batch_id, node_key)`

### portal.production_equipment

按车间识别设备的基础配置

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | `gen_random_uuid()` | 记录标识 |
| 2 | `workshop` | `character varying(8)` | 否 | — | 设备所在车间，可以与产品原生产车间不同 |
| 3 | `code` | `character varying(64)` | 否 | — | 业务编码 |
| 4 | `name` | `character varying(80)` | 否 | — | 名称 |
| 5 | `node_name` | `character varying(120)` | 否 | — | 该设备适用的工序或公用系统名称 |
| 6 | `status` | `character varying(12)` | 否 | — | CONFIRMED 为现场已确认，EXAMPLE 为可编辑的示例 |
| 7 | `enabled` | `boolean` | 否 | `true` | 停用后只在管理台账显示，不改写历史记录 |
| 8 | `version` | `integer` | 否 | `1` | 管理员保存时核对的版本，避免覆盖另一人的修改 |

**约束**

- `production_equipment_pkey`　`PRIMARY KEY (id)`
- `production_equipment_status_check`　`CHECK (((status)::text = ANY ((ARRAY['CONFIRMED'::character varying, 'EXAMPLE'::character varying])::text[])))`
- `production_equipment_workshop_check`　`CHECK (((workshop)::text = ANY ((ARRAY['B33'::character varying, 'B15'::character varying])::text[])))`

**索引**

- `CREATE UNIQUE INDEX production_equipment_pkey ON portal.production_equipment USING btree (id)`
- `CREATE UNIQUE INDEX production_equipment_workshop_code ON portal.production_equipment USING btree (workshop, lower((code)::text))`

### portal.production_issue

负责人待办、站内消息、经营大屏共用同一条异常；已读与已处理分别保存

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `batch_id` | `uuid` | 否 | — | 生产批次标识 |
| 3 | `node_key` | `text` | 否 | — | 路线内的节点键 |
| 4 | `description` | `text` | 否 | — | 描述 |
| 5 | `reported_by` | `uuid` | 否 | — | 异常上报人标识 |
| 6 | `created_at` | `timestamp with time zone` | 否 | `clock_timestamp()` | 创建时间 |
| 7 | `assignee_id` | `uuid` | 否 | — | 异常处理负责人 |
| 8 | `read_at` | `timestamp with time zone` | 是 | — | 已读时间 |
| 9 | `decision` | `text` | 是 | — | 处理决定 |
| 10 | `resolution` | `text` | 是 | — | 处理说明 |
| 11 | `decided_by` | `uuid` | 是 | — | 决定人标识 |
| 12 | `decided_at` | `timestamp with time zone` | 是 | — | 作出决定的时间 |

**约束**

- `production_issue_assignee_id_fkey`　`FOREIGN KEY (assignee_id) REFERENCES iam.user_account(id)`
- `production_issue_batch_id_fkey`　`FOREIGN KEY (batch_id) REFERENCES portal.production_batch(id)`
- `production_issue_decided_by_fkey`　`FOREIGN KEY (decided_by) REFERENCES iam.user_account(id)`
- `production_issue_pkey`　`PRIMARY KEY (id)`
- `production_issue_reported_by_fkey`　`FOREIGN KEY (reported_by) REFERENCES iam.user_account(id)`

**索引**

- `CREATE INDEX production_issue_assignee ON portal.production_issue USING btree (assignee_id) WHERE (decision IS NULL)`
- `CREATE INDEX production_issue_batch ON portal.production_issue USING btree (batch_id)`
- `CREATE UNIQUE INDEX production_issue_pkey ON portal.production_issue USING btree (id)`

### portal.production_issue_decision

批次异常的历次处理决定

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `issue_id` | `uuid` | 否 | — | 批次异常标识 |
| 3 | `decision` | `text` | 否 | — | 处理决定 |
| 4 | `resolution` | `text` | 否 | — | 处理说明 |
| 5 | `decided_by` | `uuid` | 否 | — | 决定人标识 |
| 6 | `decided_at` | `timestamp with time zone` | 否 | `clock_timestamp()` | 作出决定的时间 |

**约束**

- `production_issue_decision_decided_by_fkey`　`FOREIGN KEY (decided_by) REFERENCES iam.user_account(id)`
- `production_issue_decision_issue_id_fkey`　`FOREIGN KEY (issue_id) REFERENCES portal.production_issue(id)`
- `production_issue_decision_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE INDEX production_issue_decision_issue ON portal.production_issue_decision USING btree (issue_id)`
- `CREATE UNIQUE INDEX production_issue_decision_pkey ON portal.production_issue_decision USING btree (id)`

### portal.production_job_event

岗位办理及交接事件，区分现场发生与登记时间

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `batch_id` | `uuid` | 否 | — | 生产批次标识 |
| 3 | `kind` | `text` | 否 | — | 业务分类 |
| 4 | `occurred_at` | `timestamp with time zone` | 否 | — | 业务发生时间 |
| 5 | `recorded_at` | `timestamp with time zone` | 否 | `clock_timestamp()` | 系统登记时间 |
| 6 | `recorder_id` | `uuid` | 否 | — | 实际登记人标识 |
| 7 | `owner_id` | `uuid` | 否 | — | 办理时的指定负责人，实际参与人员和平台提交人另行保存 |
| 8 | `givers` | `text` | 否 | — | 交出人员 |
| 9 | `receivers` | `text` | 否 | — | 接收人员 |
| 10 | `document_no` | `text` | 否 | — | 办理凭据编号 |
| 11 | `note` | `text` | 否 | — | 备注 |
| 12 | `evidence_id` | `uuid` | 是 | — | 岗位办理关联的单据记录 |

**约束**

- `production_job_event_batch_id_fkey`　`FOREIGN KEY (batch_id) REFERENCES portal.production_batch(id)`
- `production_job_event_evidence_id_fkey`　`FOREIGN KEY (evidence_id) REFERENCES portal.production_submission(id)`
- `production_job_event_owner_id_fkey`　`FOREIGN KEY (owner_id) REFERENCES iam.user_account(id)`
- `production_job_event_pkey`　`PRIMARY KEY (id)`
- `production_job_event_recorder_id_fkey`　`FOREIGN KEY (recorder_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE INDEX production_job_batch_time ON portal.production_job_event USING btree (batch_id, occurred_at)`
- `CREATE UNIQUE INDEX production_job_event_pkey ON portal.production_job_event USING btree (id)`

### portal.production_material

本批计划领用的物料明细

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `batch_id` | `uuid` | 否 | — | 生产批次标识 |
| 3 | `seq` | `integer` | 否 | — | 排序号 |
| 4 | `name` | `text` | 否 | — | 名称 |
| 5 | `unit` | `text` | 否 | — | 计量单位 |
| 6 | `planned` | `numeric` | 否 | — | 计划数量 |

**约束**

- `production_material_batch_id_fkey`　`FOREIGN KEY (batch_id) REFERENCES portal.production_batch(id)`
- `production_material_batch_id_seq_key`　`UNIQUE (batch_id, seq)`
- `production_material_pkey`　`PRIMARY KEY (id)`
- `production_material_planned_check`　`CHECK ((planned > (0)::numeric))`

**索引**

- `CREATE UNIQUE INDEX production_material_batch_id_seq_key ON portal.production_material USING btree (batch_id, seq)`
- `CREATE UNIQUE INDEX production_material_pkey ON portal.production_material USING btree (id)`

### portal.production_material_balance

每项物料计划量、累计实收量与剩余量

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 由视图决定 | — | 计划物料行标识 |
| 2 | `batch_id` | `uuid` | 由视图决定 | — | 生产批次标识 |
| 3 | `seq` | `integer` | 由视图决定 | — | 排序号 |
| 4 | `name` | `text` | 由视图决定 | — | 名称 |
| 5 | `unit` | `text` | 由视图决定 | — | 计量单位 |
| 6 | `planned` | `numeric` | 由视图决定 | — | 计划数量 |
| 7 | `received` | `numeric` | 由视图决定 | — | 累计实收数量 |
| 8 | `remaining` | `numeric` | 由视图决定 | — | 计划量减累计实收量 |

```sql
SELECT m.id,
    m.batch_id,
    m.seq,
    m.name,
    m.unit,
    m.planned,
    COALESCE(sum(d.quantity), 0::numeric) AS received,
    m.planned - COALESCE(sum(d.quantity), 0::numeric) AS remaining
   FROM portal.production_material m
     LEFT JOIN portal.production_delivery d ON d.material_id = m.id
  GROUP BY m.id;
```

### portal.production_node

各路线的节点、顺序、位置和工艺参数

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `route_code` | `character varying(40)` | 否 | — | 生产路线编码 |
| 2 | `key` | `character varying(40)` | 否 | — | 同名工序依次编码，跨节点追加资料按此键区分 |
| 3 | `seq` | `integer` | 否 | — | 排序号 |
| 4 | `name` | `text` | 否 | — | 名称 |
| 5 | `location` | `text` | 否 | — | 所在位置 |
| 6 | `stage` | `character varying(12)` | 否 | — | 生产阶段 |
| 7 | `parameters` | `text` | 否 | `''::text` | 工艺参数 |

**约束**

- `production_node_pkey`　`PRIMARY KEY (route_code, key)`
- `production_node_route_code_fkey`　`FOREIGN KEY (route_code) REFERENCES portal.production_route(code)`
- `production_node_route_code_seq_key`　`UNIQUE (route_code, seq)`

**索引**

- `CREATE UNIQUE INDEX production_node_pkey ON portal.production_node USING btree (route_code, key)`
- `CREATE UNIQUE INDEX production_node_route_code_seq_key ON portal.production_node USING btree (route_code, seq)`

### portal.production_node_event

同一批次每次管理员确认的节点和设备记录，不覆盖既往工序

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `batch_id` | `uuid` | 否 | — | 生产批次标识 |
| 3 | `node_key` | `character varying(40)` | 否 | — | 路线内的节点键 |
| 4 | `batch_version` | `integer` | 否 | — | 记录节点变动时的批次版本 |
| 5 | `equipment` | `text` | 否 | — | 设备或罐号 |
| 6 | `recorded_by` | `uuid` | 否 | — | 登记人标识 |
| 7 | `changed_at` | `timestamp with time zone` | 否 | `clock_timestamp()` | 变更时间 |

**约束**

- `production_node_event_batch_id_batch_version_key`　`UNIQUE (batch_id, batch_version)`
- `production_node_event_batch_id_fkey`　`FOREIGN KEY (batch_id) REFERENCES portal.production_batch(id)`
- `production_node_event_pkey`　`PRIMARY KEY (id)`
- `production_node_event_recorded_by_fkey`　`FOREIGN KEY (recorded_by) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX production_node_event_batch_id_batch_version_key ON portal.production_node_event USING btree (batch_id, batch_version)`
- `CREATE UNIQUE INDEX production_node_event_pkey ON portal.production_node_event USING btree (id)`

### portal.production_product

产品名称、当前路线、负责人和版本

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `name` | `text` | 否 | — | 名称 |
| 3 | `route_code` | `character varying(40)` | 否 | — | 生产路线编码 |
| 4 | `owner_id` | `uuid` | 否 | — | 负责人标识 |
| 5 | `registered_by` | `uuid` | 否 | — | 登记人标识 |
| 6 | `version` | `integer` | 否 | `1` | 版本 |

**约束**

- `production_product_name_key`　`UNIQUE (name)`
- `production_product_owner_id_fkey`　`FOREIGN KEY (owner_id) REFERENCES iam.user_account(id)`
- `production_product_pkey`　`PRIMARY KEY (id)`
- `production_product_registered_by_fkey`　`FOREIGN KEY (registered_by) REFERENCES iam.user_account(id)`
- `production_product_route_code_fkey`　`FOREIGN KEY (route_code) REFERENCES portal.production_route(code)`

**索引**

- `CREATE UNIQUE INDEX production_product_name_key ON portal.production_product USING btree (name)`
- `CREATE UNIQUE INDEX production_product_pkey ON portal.production_product USING btree (id)`

### portal.production_route

生产路线及来源模板

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `code` | `character varying(40)` | 否 | — | 业务编码 |
| 2 | `name` | `text` | 否 | — | 名称 |
| 3 | `workshop` | `character varying(8)` | 否 | — | 生产车间 |
| 4 | `template_code` | `character varying(40)` | 是 | — | 模板路线编码 |

**约束**

- `production_route_pkey`　`PRIMARY KEY (code)`
- `production_route_template_code_fkey`　`FOREIGN KEY (template_code) REFERENCES portal.production_route(code)`

**索引**

- `CREATE UNIQUE INDEX production_route_pkey ON portal.production_route USING btree (code)`

### portal.production_submission

批次节点的单据、结论和受控附件引用

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 记录标识 |
| 2 | `batch_id` | `uuid` | 否 | — | 生产批次标识 |
| 3 | `node_key` | `character varying(40)` | 否 | — | 路线内的节点键 |
| 4 | `document_type` | `text` | 否 | — | 单据类型 |
| 5 | `document_no` | `text` | 否 | — | 单据编号 |
| 6 | `result` | `text` | 否 | — | 处理结果 |
| 7 | `note` | `text` | 否 | — | 备注 |
| 8 | `object_id` | `uuid` | 是 | — | 仅绑定提交人上传且本批检测通过的原件 |
| 9 | `submitted_by` | `uuid` | 否 | — | 提交人标识 |
| 10 | `submitted_at` | `timestamp with time zone` | 否 | `clock_timestamp()` | 提交时间 |

**约束**

- `production_submission_batch_id_fkey`　`FOREIGN KEY (batch_id) REFERENCES portal.production_batch(id)`
- `production_submission_object_id_fkey`　`FOREIGN KEY (object_id) REFERENCES storage.object(id)`
- `production_submission_object_id_key`　`UNIQUE (object_id)`
- `production_submission_pkey`　`PRIMARY KEY (id)`
- `production_submission_submitted_by_fkey`　`FOREIGN KEY (submitted_by) REFERENCES iam.user_account(id)`

**索引**

- `CREATE INDEX production_submission_batch_time ON portal.production_submission USING btree (batch_id, node_key, submitted_at DESC)`
- `CREATE UNIQUE INDEX production_submission_object_id_key ON portal.production_submission USING btree (object_id)`
- `CREATE UNIQUE INDEX production_submission_pkey ON portal.production_submission USING btree (id)`

### portal.site

IT维护的常用网站；只允许HTTP和HTTPS链接，不在服务端抓取

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `name` | `character varying(80)` | 否 | — | 常用网站显示名称 |
| 3 | `url` | `character varying(2000)` | 否 | — | 完整HTTP或HTTPS地址，不含登录凭据 |
| 4 | `sort_order` | `integer` | 否 | `0` | 显示顺序升序权重 |
| 5 | `enabled` | `boolean` | 否 | `true` | 是否向员工展示 |
| 6 | `row_version` | `integer` | 否 | `1` | 并发更新版本，管理提交必须匹配 |
| 7 | `category` | `text` | 否 | `'QUICK_LINK'::text` | 分类 |

**约束**

- `site_category_check`　`CHECK ((category = ANY (ARRAY['QUICK_LINK'::text, 'COMMON_SITE'::text, 'ONLINE_TOOL'::text, 'SOFTWARE_DOWNLOAD'::text])))`
- `site_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX site_pkey ON portal.site USING btree (id)`

### portal.todo_desktop

桌面待办连接身份与版本

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `user_id` | `uuid` | 否 | — | 账号标识 |
| 2 | `token_hash` | `character(64)` | 否 | — | 凭据摘要 |
| 3 | `auth_version` | `integer` | 否 | — | 授权版本 |
| 4 | `last_poll_at` | `timestamp with time zone` | 是 | — | 最近一次桌面轮询，用于将提醒优先交给在线助手 |
| 5 | `enabled` | `boolean` | 是 | — | 桌面提醒偏好；NULL 等待助手首次连接，false 保留配对并使用网页提醒 |
| 6 | `client_version` | `character varying(15)` | 是 | — | 最近一次连接的助手版本，旧版未上报时为空 |

**约束**

- `todo_desktop_pkey`　`PRIMARY KEY (user_id)`
- `todo_desktop_token_hash_key`　`UNIQUE (token_hash)`
- `todo_desktop_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX todo_desktop_pkey ON portal.todo_desktop USING btree (user_id)`
- `CREATE UNIQUE INDEX todo_desktop_token_hash_key ON portal.todo_desktop USING btree (token_hash)`


## storage

### storage.object

不可变文件对象的元数据，原件在隔离检测通过前不可交付

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 对象标识 |
| 2 | `module` | `character varying(64)` | 否 | — | 所属业务模块 |
| 3 | `storage_key` | `character varying(256)` | 否 | — | 内部随机存储键 |
| 4 | `sha256` | `character(64)` | 否 | — | 完整内容的SHA256摘要 |
| 5 | `byte_size` | `bigint` | 否 | — | 完整文件字节数 |
| 6 | `media_type` | `character varying(255)` | 否 | — | 声明或检测后的媒体类型 |
| 7 | `original_name` | `character varying(512)` | 否 | — | 固定来源文件名 |
| 8 | `object_kind` | `character varying(64)` | 否 | — | 原件或派生对象类别 |
| 9 | `state` | `character varying(64)` | 否 | — | 对象隔离及可用状态 |
| 10 | `created_by` | `uuid` | 是 | — | 员工创建者 |
| 11 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻 |
| 12 | `check_result_ref` | `character varying(256)` | 是 | — | 受控检测结果引用 |
| 13 | `retention_guard` | `boolean` | 否 | `true` | 保留与引用保护标记 |
| 14 | `service_identity_id` | `uuid` | 是 | — | 服务创建者 |

**约束**

- `object_byte_size_check`　`CHECK ((byte_size > 0))`
- `object_check`　`CHECK (((((created_by IS NOT NULL))::integer + ((service_identity_id IS NOT NULL))::integer) = 1))`
- `object_created_by_fkey`　`FOREIGN KEY (created_by) REFERENCES iam.user_account(id)`
- `object_object_kind_check`　`CHECK (((object_kind)::text = ANY ((ARRAY['ORIGINAL'::character varying, 'DERIVED'::character varying])::text[])))`
- `object_pkey`　`PRIMARY KEY (id)`
- `object_service_identity_id_fkey`　`FOREIGN KEY (service_identity_id) REFERENCES iam.service_identity(id)`
- `object_sha256_check`　`CHECK ((sha256 ~ '^[0-9a-f]{64}$'::text))`
- `object_state_check`　`CHECK (((state)::text = ANY ((ARRAY['STAGED'::character varying, 'QUARANTINED'::character varying, 'CHECK_PENDING'::character varying, 'READY'::character varying, 'RETAINED'::character varying, 'GC_PENDING'::character varying, 'DELETED'::character varying])::text[])))`
- `object_storage_key_key`　`UNIQUE (storage_key)`

**索引**

- `CREATE INDEX ix_storage_object_state ON storage.object USING btree (state, created_at DESC)`
- `CREATE UNIQUE INDEX object_pkey ON storage.object USING btree (id)`
- `CREATE UNIQUE INDEX object_storage_key_key ON storage.object USING btree (storage_key)`

**触发器**

- `CREATE TRIGGER object_identity_immutable BEFORE UPDATE ON storage.object FOR EACH ROW EXECUTE FUNCTION storage.reject_object_identity_change()`

### storage.object_reference

业务版本引用的不可变文件保护索引，业务清除不立即删除实体

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 引用记录标识 |
| 2 | `object_id` | `uuid` | 否 | — | 被保留的不可变文件对象 |
| 3 | `owner_type` | `character varying(64)` | 否 | — | 来源对象类型 |
| 4 | `owner_id` | `uuid` | 否 | — | 来源业务对象 |
| 5 | `reference_kind` | `character varying(64)` | 否 | — | 业务或恢复引用类型 |
| 6 | `retain_until` | `timestamp with time zone` | 是 | — | 引用保护期限 |
| 7 | `state` | `character varying(32)` | 否 | `'ACTIVE'::character varying` | 引用状态 |
| 8 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻 |
| 9 | `released_at` | `timestamp with time zone` | 是 | — | 解除时刻 |

**约束**

- `object_reference_object_id_fkey`　`FOREIGN KEY (object_id) REFERENCES storage.object(id)`
- `object_reference_pkey`　`PRIMARY KEY (id)`
- `object_reference_state_check`　`CHECK (((state)::text = ANY ((ARRAY['ACTIVE'::character varying, 'RELEASED'::character varying])::text[])))`

**索引**

- `CREATE UNIQUE INDEX object_reference_pkey ON storage.object_reference USING btree (id)`
- `CREATE UNIQUE INDEX ux_storage_reference ON storage.object_reference USING btree (object_id, owner_type, owner_id, reference_kind) WHERE ((state)::text = 'ACTIVE'::text)`

### storage.preview_session

绑定用户、登录会话和业务版本的短期受控页面阅读会话

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定内部标识 |
| 2 | `user_id` | `uuid` | 否 | — | 阅读会话所属员工 |
| 3 | `session_id` | `uuid` | 否 | — | 阅读时绑定的有效登录会话 |
| 4 | `module` | `character varying(32)` | 否 | — | 所属独立业务模块 |
| 5 | `document_id` | `uuid` | 否 | — | 所属业务文档 |
| 6 | `version_id` | `uuid` | 否 | — | 固定内容版本 |
| 7 | `object_id` | `uuid` | 否 | — | 检测通过的不可变对象 |
| 8 | `auth_version` | `integer` | 否 | — | 当前员工授权代次 |
| 9 | `document_version` | `integer` | 否 | — | 创建阅读时的文档状态版本 |
| 10 | `expires_at` | `timestamp with time zone` | 否 | — | 阅读会话失效时刻 |
| 11 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻 |
| 12 | `state` | `character varying(32)` | 否 | `'PENDING'::character varying` | 页数处理和阅读会话的当前状态 |
| 13 | `page_count` | `integer` | 否 | `0` | 隔离进程解析的真实页数 |
| 14 | `job_id` | `uuid` | 是 | — | 关联的页面元数据任务 |
| 15 | `render_object_id` | `uuid` | 是 | — | Office受控预览内部派生PDF；原PDF和图片直接使用object_id，不对外提供该对象下载地址 |

**约束**

- `preview_session_document_id_fkey`　`FOREIGN KEY (document_id) REFERENCES drive.document(id)`
- `preview_session_job_id_fkey`　`FOREIGN KEY (job_id) REFERENCES ops.job(id)`
- `preview_session_object_id_fkey`　`FOREIGN KEY (object_id) REFERENCES storage.object(id)`
- `preview_session_page_count_check`　`CHECK ((page_count >= 0))`
- `preview_session_pkey`　`PRIMARY KEY (id)`
- `preview_session_render_object_id_fkey`　`FOREIGN KEY (render_object_id) REFERENCES storage.object(id)`
- `preview_session_session_id_fkey`　`FOREIGN KEY (session_id) REFERENCES iam.session(id)`
- `preview_session_state_check`　`CHECK (((state)::text = ANY ((ARRAY['PENDING'::character varying, 'READY'::character varying, 'FAILED'::character varying, 'INVALIDATED'::character varying])::text[])))`
- `preview_session_user_id_fkey`　`FOREIGN KEY (user_id) REFERENCES iam.user_account(id)`
- `preview_session_version_id_fkey`　`FOREIGN KEY (version_id) REFERENCES drive.document_version(id)`

**索引**

- `CREATE INDEX ix_preview_user ON storage.preview_session USING btree (user_id, expires_at)`
- `CREATE UNIQUE INDEX preview_session_pkey ON storage.preview_session USING btree (id)`

### storage.upload_part

固定范围和摘要的已接收分片，不允许覆盖已有分片

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `upload_session_id` | `uuid` | 否 | — | 所属上传会话 |
| 2 | `part_no` | `integer` | 否 | — | 从1开始的分片序号 |
| 3 | `offset` | `bigint` | 否 | — | 分片起始字节 |
| 4 | `byte_size` | `bigint` | 否 | — | 分片字节数 |
| 5 | `sha256` | `character(64)` | 否 | — | 分片SHA256摘要 |
| 6 | `staging_key` | `character varying(256)` | 否 | — | 内部随机暂存键 |
| 7 | `received_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 分片完成接收时刻 |

**约束**

- `upload_part_byte_size_check`　`CHECK (((byte_size > 0) AND (byte_size <= 8388608)))`
- `upload_part_offset_check`　`CHECK (("offset" >= 0))`
- `upload_part_part_no_check`　`CHECK ((part_no > 0))`
- `upload_part_pkey`　`PRIMARY KEY (upload_session_id, part_no)`
- `upload_part_sha256_check`　`CHECK ((sha256 ~ '^[0-9a-f]{64}$'::text))`
- `upload_part_staging_key_key`　`UNIQUE (staging_key)`
- `upload_part_upload_session_id_fkey`　`FOREIGN KEY (upload_session_id) REFERENCES storage.upload_session(id)`

**索引**

- `CREATE UNIQUE INDEX upload_part_pkey ON storage.upload_part USING btree (upload_session_id, part_no)`
- `CREATE UNIQUE INDEX upload_part_staging_key_key ON storage.upload_part USING btree (staging_key)`

**触发器**

- `CREATE TRIGGER upload_part_immutable BEFORE DELETE OR UPDATE ON storage.upload_part FOR EACH ROW EXECUTE FUNCTION storage.reject_part_rewrite()`

### storage.upload_session

绑定领域上下文、上传人、用途及预期摘要的分片会话

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 上传会话标识 |
| 2 | `module` | `character varying(64)` | 否 | — | 所属业务模块 |
| 3 | `business_context_id` | `uuid` | 否 | — | 领域上下文标识 |
| 4 | `uploader_id` | `uuid` | 是 | — | 员工上传者 |
| 5 | `service_identity_id` | `uuid` | 是 | — | 服务上传者 |
| 6 | `expected_sha256` | `character(64)` | 否 | — | 声明的完整摘要 |
| 7 | `expected_size` | `bigint` | 否 | — | 声明的完整字节数 |
| 8 | `expected_media_type` | `character varying(255)` | 否 | — | 声明媒体类型 |
| 9 | `idempotency_key` | `character varying(256)` | 否 | — | 创建操作稳定幂等键 |
| 10 | `request_digest` | `character(64)` | 否 | — | 创建请求的非秘密规范摘要 |
| 11 | `state` | `character varying(64)` | 否 | `'OPEN'::character varying` | 上传会话状态 |
| 12 | `expires_at` | `timestamp with time zone` | 否 | — | 上传会话截止时刻 |
| 13 | `object_id` | `uuid` | 是 | — | 最终隔离对象标识 |
| 14 | `job_id` | `uuid` | 是 | — | 检测任务标识 |
| 15 | `result_code` | `character varying(64)` | 是 | — | 脱敏处理结果代码 |
| 16 | `cancellation_operation_id` | `uuid` | 是 | — | 取消操作的稳定标识 |
| 17 | `purpose` | `character varying(32)` | 否 | — | 受控业务用途 |
| 18 | `original_name` | `character varying(512)` | 否 | — | 固定来源文件名 |
| 19 | `part_size` | `bigint` | 否 | `8388608` | 固定分片字节数 |
| 20 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻 |
| 21 | `staging_purged_at` | `timestamp with time zone` | 是 | — | 终态上传全部分片的两份临时实体已清除的时刻，不影响原件和历史分片摘要 |
| 22 | `staging_cleanup_after` | `timestamp with time zone` | 是 | — | 公盘终态分片至少保留24小时；历史终态从升级时刻起计算 |
| 23 | `drive_relative_folder` | `text` | 是 | — | 本部门内部上传的公盘相对目录，仅作为目录名称序列，不作为服务器文件路径 |

**约束**

- `drive_version_module_check`　`CHECK ((((purpose)::text <> 'DRIVE_VERSION'::text) OR ((module)::text = 'DRIVE'::text)))`
- `upload_session_check`　`CHECK (((((uploader_id IS NOT NULL))::integer + ((service_identity_id IS NOT NULL))::integer) = 1))`
- `upload_session_check1`　`CHECK ((expires_at > created_at))`
- `upload_session_check2`　`CHECK (((drive_relative_folder IS NULL) OR (((module)::text = 'DRIVE'::text) AND ((purpose)::text = 'DRIVE_FILE'::text))))`
- `upload_session_expected_sha256_check`　`CHECK ((expected_sha256 ~ '^[0-9a-f]{64}$'::text))`
- `upload_session_expected_size_check`　`CHECK ((expected_size > 0))`
- `upload_session_job_id_fkey`　`FOREIGN KEY (job_id) REFERENCES ops.job(id)`
- `upload_session_object_id_fkey`　`FOREIGN KEY (object_id) REFERENCES storage.object(id)`
- `upload_session_part_size_check`　`CHECK ((part_size = 8388608))`
- `upload_session_pkey`　`PRIMARY KEY (id)`
- `upload_session_purpose_check`　`CHECK (((purpose)::text = ANY ((ARRAY['DRIVE_FILE'::character varying, 'DRIVE_VERSION'::character varying, 'ARCHIVE_PDF'::character varying, 'EVIDENCE'::character varying, 'IMPORT_XLSX'::character varying, 'ARCHIVE_CHECKLIST'::character varying, 'ARCHIVE_ATTACHMENT'::character varying, 'ARCHIVE_REGISTRATION_CHECKLIST'::character varying, 'PRODUCTION_RECORD'::character varying])::text[])))`
- `upload_session_service_identity_id_fkey`　`FOREIGN KEY (service_identity_id) REFERENCES iam.service_identity(id)`
- `upload_session_state_check`　`CHECK (((state)::text = ANY ((ARRAY['OPEN'::character varying, 'CHECK_PENDING'::character varying, 'COMPLETE'::character varying, 'REJECTED'::character varying, 'CANCELLED'::character varying, 'EXPIRED'::character varying])::text[])))`
- `upload_session_uploader_id_fkey`　`FOREIGN KEY (uploader_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE INDEX ix_drive_upload_cleanup ON storage.upload_session USING btree (staging_cleanup_after, id) WHERE (((module)::text = 'DRIVE'::text) AND (staging_purged_at IS NULL))`
- `CREATE INDEX ix_upload_object ON storage.upload_session USING btree (object_id)`
- `CREATE INDEX ix_upload_owner_state ON storage.upload_session USING btree (uploader_id, state, created_at DESC)`
- `CREATE UNIQUE INDEX upload_session_pkey ON storage.upload_session USING btree (id)`
- `CREATE UNIQUE INDEX ux_upload_service_operation ON storage.upload_session USING btree (service_identity_id, idempotency_key) WHERE (service_identity_id IS NOT NULL)`
- `CREATE UNIQUE INDEX ux_upload_user_operation ON storage.upload_session USING btree (uploader_id, idempotency_key) WHERE (uploader_id IS NOT NULL)`

**触发器**

- `CREATE TRIGGER schedule_drive_staging_cleanup BEFORE UPDATE OF state ON storage.upload_session FOR EACH ROW EXECUTE FUNCTION storage.schedule_drive_staging_cleanup()`
- `CREATE TRIGGER upload_identity_immutable BEFORE UPDATE ON storage.upload_session FOR EACH ROW EXECUTE FUNCTION storage.reject_upload_identity_change()`


## workflow

### workflow.archivist_handover

原子任职替换与未完事项交接的固定清单，不转移个人使用授权

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定记录标识 |
| 2 | `department_id` | `uuid` | 否 | — | 交接部门 |
| 3 | `from_user_id` | `uuid` | 否 | — | 原经办人 |
| 4 | `to_user_id` | `uuid` | 否 | — | 新经办人 |
| 5 | `operator_id` | `uuid` | 否 | — | 实际管理操作人 |
| 6 | `preview_digest` | `character(64)` | 否 | — | 前后人员及固定事项版本摘要 |
| 7 | `approval_reference` | `character varying(256)` | 否 | — | 批准交接依据 |
| 8 | `reason` | `character varying(1000)` | 否 | — | 交接原因 |
| 9 | `items_snapshot` | `jsonb` | 否 | — | 固定未完事项和版本清单 |
| 10 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 服务器登记时间 |

**约束**

- `archivist_handover_check`　`CHECK ((from_user_id <> to_user_id))`
- `archivist_handover_department_id_fkey`　`FOREIGN KEY (department_id) REFERENCES iam.department(id)`
- `archivist_handover_from_user_id_fkey`　`FOREIGN KEY (from_user_id) REFERENCES iam.user_account(id)`
- `archivist_handover_operator_id_fkey`　`FOREIGN KEY (operator_id) REFERENCES iam.user_account(id)`
- `archivist_handover_pkey`　`PRIMARY KEY (id)`
- `archivist_handover_to_user_id_fkey`　`FOREIGN KEY (to_user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX archivist_handover_pkey ON workflow.archivist_handover USING btree (id)`
- `CREATE INDEX ix_handover_department ON workflow.archivist_handover USING btree (department_id, created_at DESC, id)`

**触发器**

- `CREATE TRIGGER archivist_handover_immutable BEFORE DELETE OR UPDATE ON workflow.archivist_handover FOR EACH ROW EXECUTE FUNCTION workflow.reject_rewrite()`

### workflow.assignment_event

职责更替或本人回避时不跳节点的合法改派历史

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `step_id` | `uuid` | 否 | — | 本次决定或改派的节点 |
| 3 | `from_user_id` | `uuid` | 否 | — | 原处理人 |
| 4 | `to_user_id` | `uuid` | 否 | — | 合法新处理人 |
| 5 | `operator_id` | `uuid` | 否 | — | 实际操作人 |
| 6 | `reason` | `text` | 否 | — | 业务原因 |
| 7 | `approval_reference` | `character varying(256)` | 否 | — | 真实业务批准引用 |
| 8 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻 |
| 9 | `department_id` | `uuid` | 是 | — | 交接涉及的部门；普通历史改派可为空 |
| 10 | `handover_batch_id` | `uuid` | 是 | — | 同次原子交接批次；单节点改派为空 |

**约束**

- `assignment_event_department_id_fkey`　`FOREIGN KEY (department_id) REFERENCES iam.department(id)`
- `assignment_event_from_user_id_fkey`　`FOREIGN KEY (from_user_id) REFERENCES iam.user_account(id)`
- `assignment_event_handover_batch_id_fkey`　`FOREIGN KEY (handover_batch_id) REFERENCES workflow.archivist_handover(id)`
- `assignment_event_operator_id_fkey`　`FOREIGN KEY (operator_id) REFERENCES iam.user_account(id)`
- `assignment_event_pkey`　`PRIMARY KEY (id)`
- `assignment_event_step_id_fkey`　`FOREIGN KEY (step_id) REFERENCES workflow.step(id)`
- `assignment_event_to_user_id_fkey`　`FOREIGN KEY (to_user_id) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX assignment_event_pkey ON workflow.assignment_event USING btree (id)`
- `CREATE INDEX ix_assignment_handover ON workflow.assignment_event USING btree (handover_batch_id, step_id)`

**触发器**

- `CREATE TRIGGER assignment_immutable BEFORE DELETE OR UPDATE ON workflow.assignment_event FOR EACH ROW EXECUTE FUNCTION workflow.reject_rewrite()`

### workflow.decision

每个节点唯一且不可覆盖的本人真实在线决定

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `step_id` | `uuid` | 否 | — | 本次决定或改派的节点 |
| 3 | `result` | `character varying(16)` | 否 | — | 明确批准或驳回结果 |
| 4 | `original_approver_id` | `uuid` | 否 | — | 真实业务审批人 |
| 5 | `operator_id` | `uuid` | 否 | — | 实际操作人 |
| 6 | `decision_mode` | `character varying(32)` | 否 | — | 在线决定方式 |
| 7 | `agreed_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 业务审批发生时刻 |
| 8 | `recorded_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 决定入库时刻 |
| 9 | `comment` | `text` | 否 | — | 仅流程获权人员可见的审批意见 |
| 10 | `idempotency_key` | `character varying(256)` | 否 | — | 稳定操作去重键 |

**约束**

- `decision_decision_mode_check`　`CHECK (((decision_mode)::text = ANY ((ARRAY['ONLINE'::character varying, 'EVIDENCE_RECORD'::character varying])::text[])))`
- `decision_operator_id_fkey`　`FOREIGN KEY (operator_id) REFERENCES iam.user_account(id)`
- `decision_operator_id_idempotency_key_key`　`UNIQUE (operator_id, idempotency_key)`
- `decision_original_approver_id_fkey`　`FOREIGN KEY (original_approver_id) REFERENCES iam.user_account(id)`
- `decision_pkey`　`PRIMARY KEY (id)`
- `decision_result_check`　`CHECK (((result)::text = ANY ((ARRAY['APPROVE'::character varying, 'REJECT'::character varying])::text[])))`
- `decision_step_id_fkey`　`FOREIGN KEY (step_id) REFERENCES workflow.step(id)`
- `decision_step_id_key`　`UNIQUE (step_id)`

**索引**

- `CREATE UNIQUE INDEX decision_operator_id_idempotency_key_key ON workflow.decision USING btree (operator_id, idempotency_key)`
- `CREATE UNIQUE INDEX decision_pkey ON workflow.decision USING btree (id)`
- `CREATE UNIQUE INDEX decision_step_id_key ON workflow.decision USING btree (step_id)`

**触发器**

- `CREATE TRIGGER decision_immutable BEFORE DELETE OR UPDATE ON workflow.decision FOR EACH ROW EXECUTE FUNCTION workflow.reject_rewrite()`

### workflow.evidence

通过真实检测的凭据原件及不可覆盖校验值，不作为正式归档PDF

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定记录标识 |
| 2 | `submission_id` | `uuid` | 否 | — | 同次凭据提交批次 |
| 3 | `object_id` | `uuid` | 否 | — | 已检测不可变文件对象 |
| 4 | `digest` | `character(64)` | 否 | — | 原始字节SHA256 |
| 5 | `format` | `character varying(128)` | 否 | — | 真实检测媒体格式 |
| 6 | `size` | `bigint` | 否 | — | 原件字节数 |
| 7 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 服务器登记时间 |

**约束**

- `evidence_object_id_fkey`　`FOREIGN KEY (object_id) REFERENCES storage.object(id)`
- `evidence_pkey`　`PRIMARY KEY (id)`
- `evidence_size_check`　`CHECK (((size >= 1) AND (size <= 52428800)))`
- `evidence_submission_id_fkey`　`FOREIGN KEY (submission_id) REFERENCES workflow.evidence_submission(id)`
- `evidence_submission_id_object_id_key`　`UNIQUE (submission_id, object_id)`

**索引**

- `CREATE UNIQUE INDEX evidence_pkey ON workflow.evidence USING btree (id)`
- `CREATE UNIQUE INDEX evidence_submission_id_object_id_key ON workflow.evidence USING btree (submission_id, object_id)`

**触发器**

- `CREATE TRIGGER evidence_immutable BEFORE DELETE OR UPDATE ON workflow.evidence FOR EACH ROW EXECUTE FUNCTION workflow.reject_rewrite()`

### workflow.evidence_submission

申请人提交的固定节点同意事实，只有核验后才能补录当前节点

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定记录标识 |
| 2 | `step_id` | `uuid` | 否 | — | 固定审批节点 |
| 3 | `submitted_by` | `uuid` | 否 | — | 实际提交申请人 |
| 4 | `original_approver_id` | `uuid` | 否 | — | 原业务同意人 |
| 5 | `assignment_ref` | `uuid` | 否 | — | 提交时固定任职来源 |
| 6 | `step_version` | `integer` | 否 | — | 提交时节点版本 |
| 7 | `agreed_at` | `timestamp with time zone` | 否 | — | 实际同意时间 |
| 8 | `description` | `character varying(2000)` | 否 | — | 与本次对象动作期限对应的说明 |
| 9 | `business_snapshot` | `jsonb` | 否 | — | 冻结业务清单与用途期限 |
| 10 | `state` | `character varying(16)` | 否 | `'PENDING'::character varying` | 凭据办理状态 |
| 11 | `reviewed_by` | `uuid` | 是 | — | 实际IT核验经办人 |
| 12 | `review_note` | `character varying(2000)` | 是 | — | 核验意见及未通过原因 |
| 13 | `reviewed_at` | `timestamp with time zone` | 是 | — | 实际核验时间 |
| 14 | `decision_id` | `uuid` | 是 | — | 唯一有效补录决定 |
| 15 | `row_version` | `integer` | 否 | `1` | 并发操作版本 |
| 16 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 服务器登记时间 |

**约束**

- `evidence_submission_decision_id_fkey`　`FOREIGN KEY (decision_id) REFERENCES workflow.decision(id)`
- `evidence_submission_decision_id_key`　`UNIQUE (decision_id)`
- `evidence_submission_original_approver_id_fkey`　`FOREIGN KEY (original_approver_id) REFERENCES iam.user_account(id)`
- `evidence_submission_pkey`　`PRIMARY KEY (id)`
- `evidence_submission_reviewed_by_fkey`　`FOREIGN KEY (reviewed_by) REFERENCES iam.user_account(id)`
- `evidence_submission_state_check`　`CHECK (((state)::text = ANY ((ARRAY['PENDING'::character varying, 'USED'::character varying, 'REJECTED'::character varying, 'CANCELLED'::character varying])::text[])))`
- `evidence_submission_step_id_fkey`　`FOREIGN KEY (step_id) REFERENCES workflow.step(id)`
- `evidence_submission_submitted_by_fkey`　`FOREIGN KEY (submitted_by) REFERENCES iam.user_account(id)`

**索引**

- `CREATE UNIQUE INDEX evidence_submission_decision_id_key ON workflow.evidence_submission USING btree (decision_id)`
- `CREATE UNIQUE INDEX evidence_submission_pkey ON workflow.evidence_submission USING btree (id)`
- `CREATE INDEX ix_evidence_review_queue ON workflow.evidence_submission USING btree (state, created_at, id)`
- `CREATE UNIQUE INDEX ux_evidence_pending_step ON workflow.evidence_submission USING btree (step_id) WHERE ((state)::text = 'PENDING'::text)`

**触发器**

- `CREATE TRIGGER evidence_submission_guard BEFORE DELETE OR UPDATE ON workflow.evidence_submission FOR EACH ROW EXECUTE FUNCTION workflow.guard_evidence_submission()`

### workflow.instance

固定业务快照及当前必要节点的流程状态

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `business_type` | `character varying(64)` | 否 | — | 固定流程业务类型 |
| 3 | `business_id` | `uuid` | 否 | — | 流程业务对象 |
| 4 | `applicant_id` | `uuid` | 否 | — | 真实申请人 |
| 5 | `template_version_id` | `uuid` | 否 | — | 固定模板版本 |
| 6 | `route_snapshot_id` | `uuid` | 否 | — | 固定送审路线快照 |
| 7 | `current_step_id` | `uuid` | 是 | — | 当前待办节点 |
| 8 | `round_no` | `integer` | 否 | `1` | 本次送审轮次 |
| 9 | `state` | `character varying(32)` | 否 | `'PENDING'::character varying` | 当前受控业务状态 |
| 10 | `row_version` | `integer` | 否 | `1` | 并发记录版本 |
| 11 | `business_snapshot` | `jsonb` | 否 | — | 固定业务输入清单 |
| 12 | `created_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 创建时刻 |

**约束**

- `instance_applicant_id_fkey`　`FOREIGN KEY (applicant_id) REFERENCES iam.user_account(id)`
- `instance_business_type_business_id_round_no_key`　`UNIQUE (business_type, business_id, round_no)`
- `instance_business_type_check`　`CHECK (((business_type)::text = ANY ((ARRAY['REGISTRATION'::character varying, 'BORROW'::character varying, 'ACCESS_POLICY'::character varying, 'CATALOG_CHANGE'::character varying, 'PHYSICAL_RETURN'::character varying])::text[])))`
- `instance_id_current_step_id_fkey`　`FOREIGN KEY (id, current_step_id) REFERENCES workflow.step(instance_id, id)`
- `instance_id_route_snapshot_id_fkey`　`FOREIGN KEY (id, route_snapshot_id) REFERENCES workflow.route_snapshot(instance_id, id) DEFERRABLE INITIALLY DEFERRED`
- `instance_pkey`　`PRIMARY KEY (id)`
- `instance_state_check`　`CHECK (((state)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED'::character varying, 'REJECTED'::character varying, 'WITHDRAWN'::character varying, 'CLOSED'::character varying])::text[])))`
- `instance_template_version_id_fkey`　`FOREIGN KEY (template_version_id) REFERENCES workflow.template_version(id)`

**索引**

- `CREATE UNIQUE INDEX instance_business_type_business_id_round_no_key ON workflow.instance USING btree (business_type, business_id, round_no)`
- `CREATE UNIQUE INDEX instance_pkey ON workflow.instance USING btree (id)`
- `CREATE INDEX ix_workflow_current ON workflow.instance USING btree (current_step_id, state)`

**触发器**

- `CREATE TRIGGER workflow_notification AFTER INSERT OR UPDATE OF state, current_step_id ON workflow.instance FOR EACH ROW EXECUTE FUNCTION ops.workflow_notification()`

### workflow.route_snapshot

送审时不可覆盖的原最高等级和完整必要职责路线

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `instance_id` | `uuid` | 否 | — | 固定流程实例 |
| 3 | `batch_id` | `uuid` | 是 | — | 原借阅父批次 |
| 4 | `highest_classification` | `character varying(16)` | 否 | — | 完整原清单最高等级 |
| 5 | `form` | `character varying(16)` | 是 | — | 电子或纸质借阅形式 |
| 6 | `applicant_role` | `character varying(64)` | 否 | — | 申请人送审身份 |
| 7 | `department_context` | `jsonb` | 否 | — | 路由关联部门快照 |
| 8 | `over_week` | `boolean` | 否 | `false` | 纸质超过七自然日条件 |
| 9 | `calendar_version` | `integer` | 是 | — | 固定公司工作日历版本 |
| 10 | `template_version` | `integer` | 否 | — | 使用的固定路线版本 |
| 11 | `nodes_snapshot` | `jsonb` | 否 | — | 送审职责及人员不可变快照 |
| 12 | `parent_snapshot_id` | `uuid` | 是 | — | 补批前的原路线快照；保留原决定和完整路线继承链 |
| 13 | `supplement_reason` | `character varying(1000)` | 是 | — | 实际期限重算触发补充批准的业务原因 |

**约束**

- `route_snapshot_instance_id_fkey`　`FOREIGN KEY (instance_id) REFERENCES workflow.instance(id)`
- `route_snapshot_instance_id_id_key`　`UNIQUE (instance_id, id)`
- `route_snapshot_parent_snapshot_id_fkey`　`FOREIGN KEY (parent_snapshot_id) REFERENCES workflow.route_snapshot(id)`
- `route_snapshot_pkey`　`PRIMARY KEY (id)`

**索引**

- `CREATE UNIQUE INDEX route_snapshot_instance_id_id_key ON workflow.route_snapshot USING btree (instance_id, id)`
- `CREATE UNIQUE INDEX route_snapshot_pkey ON workflow.route_snapshot USING btree (id)`

**触发器**

- `CREATE TRIGGER route_immutable BEFORE DELETE OR UPDATE ON workflow.route_snapshot FOR EACH ROW EXECUTE FUNCTION workflow.reject_rewrite()`

### workflow.step

必要职责和当前合法人员分离的有序待办节点

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `instance_id` | `uuid` | 否 | — | 固定流程实例 |
| 3 | `sequence_no` | `integer` | 否 | — | 必要节点顺序 |
| 4 | `duty_code` | `character varying(64)` | 否 | — | 必要审批职责 |
| 5 | `department_id` | `uuid` | 是 | — | 所属部门 |
| 6 | `assignee_id` | `uuid` | 否 | — | 当前合法处理人 |
| 7 | `assignment_type` | `character varying(32)` | 否 | — | 任职来源种类 |
| 8 | `assignment_ref` | `uuid` | 否 | — | 当前具体任职记录 |
| 9 | `state` | `character varying(16)` | 否 | `'WAITING'::character varying` | 当前受控业务状态 |
| 10 | `due_at` | `timestamp with time zone` | 是 | — | 待办提醒时刻 |
| 11 | `completed_at` | `timestamp with time zone` | 是 | — | 节点完成时刻 |
| 12 | `row_version` | `integer` | 否 | `1` | 并发记录版本 |

**约束**

- `step_assignee_id_fkey`　`FOREIGN KEY (assignee_id) REFERENCES iam.user_account(id)`
- `step_department_id_fkey`　`FOREIGN KEY (department_id) REFERENCES iam.department(id)`
- `step_instance_id_fkey`　`FOREIGN KEY (instance_id) REFERENCES workflow.instance(id)`
- `step_instance_id_id_key`　`UNIQUE (instance_id, id)`
- `step_instance_id_sequence_no_key`　`UNIQUE (instance_id, sequence_no)`
- `step_pkey`　`PRIMARY KEY (id)`
- `step_state_check`　`CHECK (((state)::text = ANY ((ARRAY['WAITING'::character varying, 'PENDING'::character varying, 'APPROVED'::character varying, 'REJECTED'::character varying, 'SKIPPED'::character varying])::text[])))`

**索引**

- `CREATE INDEX ix_workflow_actor_task ON workflow.step USING btree (assignee_id, state, instance_id)`
- `CREATE UNIQUE INDEX step_instance_id_id_key ON workflow.step USING btree (instance_id, id)`
- `CREATE UNIQUE INDEX step_instance_id_sequence_no_key ON workflow.step USING btree (instance_id, sequence_no)`
- `CREATE UNIQUE INDEX step_pkey ON workflow.step USING btree (id)`

**触发器**

- `CREATE TRIGGER reassignment_notification AFTER UPDATE OF assignee_id, assignment_ref ON workflow.step FOR EACH ROW EXECUTE FUNCTION ops.reassignment_notification()`

### workflow.template_version

随代码交付的固定流程模板，不支持任意客户端编排

| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |
| ---: | --- | --- | --- | --- | --- |
| 1 | `id` | `uuid` | 否 | — | 稳定业务标识 |
| 2 | `template_key` | `character varying(256)` | 否 | — | 固定模板代码 |
| 3 | `version_no` | `integer` | 否 | — | 不可变内容版本序号 |
| 4 | `business_type` | `character varying(64)` | 否 | — | 固定流程业务类型 |
| 5 | `route_kind` | `character varying(64)` | 否 | — | 受控路线类别 |
| 6 | `nodes_definition` | `jsonb` | 否 | — | 随版本发布的必要职责定义 |
| 7 | `effective_at` | `timestamp with time zone` | 否 | `CURRENT_TIMESTAMP` | 模板生效时刻 |
| 8 | `state` | `character varying(16)` | 否 | `'ACTIVE'::character varying` | 当前受控业务状态 |
| 9 | `checksum` | `character(64)` | 否 | — | 固定模板内容摘要 |

**约束**

- `template_version_pkey`　`PRIMARY KEY (id)`
- `template_version_template_key_version_no_key`　`UNIQUE (template_key, version_no)`

**索引**

- `CREATE UNIQUE INDEX template_version_pkey ON workflow.template_version USING btree (id)`
- `CREATE UNIQUE INDEX template_version_template_key_version_no_key ON workflow.template_version USING btree (template_key, version_no)`

**触发器**

- `CREATE TRIGGER template_immutable BEFORE DELETE OR UPDATE ON workflow.template_version FOR EACH ROW EXECUTE FUNCTION workflow.reject_rewrite()`

## 函数和序列

下表列出函数签名和返回类型。授权判断、状态校验和触发器的实现见对应版本迁移。

| 函数 | 返回 | 数据库注释 |
| --- | --- | --- |
| `archive.action_allowed(record_id uuid, person uuid, verb text)` | `boolean` | 界面动作分别投影，下载或打印的元数据可见性不等于取得查看权 |
| `archive.baseline_valid(policy_id uuid, person uuid)` | `boolean` | 一般本部门固定版本基础阅读的实时完整批准检查 |
| `archive.borrow_proof_valid(grant_id uuid, person uuid)` | `boolean` | 续借核验原借阅真实批准和固定版本，不把自然到期误当作永久撤权 |
| `archive.catalog_manager(person uuid, department uuid)` | `boolean` | — |
| `archive.grant_valid(grant_id uuid, person uuid)` | `boolean` | 具体人员授权及原借阅或基础批准的实时检查 |
| `archive.guard_catalog_change()` | `trigger` | — |
| `archive.guard_directory_definition()` | `trigger` | — |
| `archive.guard_pdf_identity()` | `trigger` | — |
| `archive.guard_scan_batch_identity()` | `trigger` | — |
| `archive.guard_usage_identity()` | `trigger` | — |
| `archive.intake_history_immutable()` | `trigger` | — |
| `archive.paper_due_recipient(loan uuid, person uuid)` | `boolean` | — |
| `archive.policy_approved(policy uuid)` | `boolean` | 基础策略全部字段须与真实业务审批快照逐项一致 |
| `archive.record_paper_occupied(record uuid, box uuid)` | `boolean` | — |
| `archive.reminder_current(request uuid, person uuid, deadline timestamp with time zone)` | `boolean` | 站内投递与查看共用当前期限和批准核验，续借或撤权后取消旧提醒 |
| `archive.reserve_catalog_identity()` | `trigger` | — |
| `archive.unwatermarked_grant(grant_key uuid, person uuid)` | `boolean` | — |
| `archive.visibility(record_id uuid, person uuid, catalog_allowed boolean)` | `text` | 先限定字段表示，再进行检索计数和分页 |
| `drive.active_path(target uuid)` | `SETOF drive.folder` | 只返回完整有效祖先链；停用、回收、循环和过深路径一律关闭 |
| `drive.can_document(person uuid, target uuid, act text)` | `boolean` | 独立文档动作权限，调用入口另验状态；幂等重试仍核当前权限，员工删除移动恢复仅限本人上传 |
| `drive.can_folder(person uuid, target uuid, act text)` | `boolean` | 独立目录动作授权；IT默认可读可下载但不推导内容写权 |
| `drive.keep_version_immutable()` | `trigger` | 强制历史版本不可变，防止回滚编号或绕过服务改写文件 |
| `drive.manager_scope(person uuid, target uuid, act text)` | `boolean` | 当前唯一负责人职责、有效角色与IT委托动作的交集 |
| `drive.revoke_editor_on_identity_change()` | `trigger` | 账号或授权变化使涉及的协作代次失效，保留旧候选供负责人处理 |
| `drive.set_receiving_deadline()` | `trigger` | — |
| `drive.visible_documents(person uuid, target_folder uuid)` | `SETOF drive.document` | 批量文件可见性：复用目录规则，文档拒绝优先，跨部门具体文档允许不暴露父目录 |
| `iam.action_enabled(person uuid, action_code text)` | `boolean` | — |
| `iam.archive_access_enabled(person uuid)` | `boolean` | 与实时登录主体一致的档案入口：公司范围有效角色ALLOW减角色及个人DENY，首次设密账号不参与审批 |
| `iam.assign_employee_default_roles(target_employee uuid, grantor uuid)` | `void` | — |
| `iam.capture_departure_records(departure uuid, person uuid)` | `void` | — |
| `iam.install_approval_roles(grantor uuid)` | `void` | — |
| `iam.install_business_roles(grantor uuid)` | `void` | — |
| `iam.install_production_roles(grantor uuid)` | `void` | — |
| `iam.install_production_roles_v104(grantor uuid)` | `void` | — |
| `iam.it_management_action(action_code text)` | `boolean` | — |
| `iam.it_management_action_before_approvals(action_code text)` | `boolean` | — |
| `iam.it_management_action_before_business_admin(action_code text)` | `boolean` | — |
| `iam.it_management_action_before_product_register(action_code text)` | `boolean` | — |
| `iam.it_management_action_before_production(action_code text)` | `boolean` | 平台 IT 管理权限清单。业务权限由独立的业务角色或借阅批准产生 |
| `iam.it_shared_borrower(person uuid)` | `boolean` | 通用账号必须仍有有效平台 IT 资格才可使用单节点借阅 |
| `iam.role_action_configured(person uuid, action_code text)` | `boolean` | 按当前角色允许和明确拒绝计算权限配置，不用于判定账号可办理业务 |
| `iam.system_administrator(person uuid)` | `boolean` | 全系统 IT 权限来自当前有效平台 IT 任职，不能由账号名或普通公盘管理员身份推导 |
| `ops.audit_departments(target uuid)` | `uuid[]` | — |
| `ops.audit_folder(target uuid)` | `uuid` | — |
| `ops.audit_global_identity()` | `trigger` | — |
| `ops.audit_month_open()` | `trigger` | — |
| `ops.capture_audit_scope()` | `trigger` | — |
| `ops.capture_login_alert()` | `trigger` | — |
| `ops.capture_security_signal()` | `trigger` | — |
| `ops.ensure_audit_month(target date)` | `void` | — |
| `ops.guard_import_snapshot()` | `trigger` | — |
| `ops.interaction_global_identity()` | `trigger` | — |
| `ops.maintenance_window_open(window_hour integer, observation timestamp with time zone)` | `boolean` | 按上海时间判断允许发起停机的小时，不受数据库会话时区影响 |
| `ops.mark_job_pending_since()` | `trigger` | — |
| `ops.notification_current(notice uuid, person uuid)` | `boolean` | — |
| `ops.notification_current_v21(notice uuid, person uuid)` | `boolean` | — |
| `ops.notification_current_v22(notice uuid, person uuid)` | `boolean` | — |
| `ops.notification_current_v23(notice uuid, person uuid)` | `boolean` | — |
| `ops.publish_notification(event text, person uuid, source text, object_id uuid, version text, expected text, category text)` | `void` | — |
| `ops.reassignment_notification()` | `trigger` | — |
| `ops.reject_audit_rewrite()` | `trigger` | — |
| `ops.reminder_notification()` | `trigger` | — |
| `ops.retention_extend_only()` | `trigger` | — |
| `ops.security_signal_add(person uuid, category text, file uuid, request uuid)` | `void` | — |
| `ops.workflow_notification()` | `trigger` | — |
| `portal.close_reclassified_signature()` | `trigger` | — |
| `portal.install_production_trial_batches(import_account uuid)` | `void` | — |
| `storage.reject_object_identity_change()` | `trigger` | 禁止原地修改原件和派生文件的内容身份，检测状态可按规则更新 |
| `storage.reject_part_rewrite()` | `trigger` | 阻止普通业务操作覆盖或删除已接收分片，保留策略通过专门受控维护处理 |
| `storage.reject_upload_identity_change()` | `trigger` | 禁止修改已创建的上传业务上下文及固定文件声明 |
| `storage.schedule_drive_staging_cleanup()` | `trigger` | — |
| `workflow.approval_valid(flow uuid, kind text, business uuid)` | `boolean` | 同一业务来源与原固定路线逐节点真实批准同时成立，单独状态字段不能充当批准 |
| `workflow.assignment_valid(kind text, reference uuid, person uuid)` | `boolean` | — |
| `workflow.decision_valid(decision uuid, flow uuid, node uuid)` | `boolean` | — |
| `workflow.guard_evidence_submission()` | `trigger` | — |
| `workflow.reject_rewrite()` | `trigger` | — |

- 序列 `archive.file_type_option_sort_order_seq`，类型 `bigint`，起点 1，步长 1。

## 已核对的迁移

迁移按版本排序。只列已与仓库 SQL 文件名、版本号和校验值核对一致的版本迁移。

| 版本 | 脚本 | Flyway 校验值 |
| --- | --- | ---: |
| V1 | [V1__platform_identity.sql](../../backend/src/main/resources/db/platform/V1__platform_identity.sql) | -336320583 |
| V2 | [V2__identity_constraints.sql](../../backend/src/main/resources/db/platform/V2__identity_constraints.sql) | -774782362 |
| V3 | [V3__controlled_storage.sql](../../backend/src/main/resources/db/platform/V3__controlled_storage.sql) | 1708857890 |
| V4 | [V4__storage_immutability.sql](../../backend/src/main/resources/db/platform/V4__storage_immutability.sql) | -1352432922 |
| V5 | [V5__drive_file_access.sql](../../backend/src/main/resources/db/platform/V5__drive_file_access.sql) | -1881012576 |
| V6 | [V6__file_processing_attempts.sql](../../backend/src/main/resources/db/platform/V6__file_processing_attempts.sql) | 200182347 |
| V7 | [V7__controlled_preview_jobs.sql](../../backend/src/main/resources/db/platform/V7__controlled_preview_jobs.sql) | -394472930 |
| V8 | [V8__archive_workflow.sql](../../backend/src/main/resources/db/platform/V8__archive_workflow.sql) | 1534649245 |
| V9 | [V9__archive_fixed_templates.sql](../../backend/src/main/resources/db/platform/V9__archive_fixed_templates.sql) | -844526633 |
| V10 | [V10__archive_authorization_functions.sql](../../backend/src/main/resources/db/platform/V10__archive_authorization_functions.sql) | 2000152433 |
| V11 | [V11__archive_quality_and_version_guards.sql](../../backend/src/main/resources/db/platform/V11__archive_quality_and_version_guards.sql) | 1111553544 |
| V12 | [V12__archive_policy_dictionary.sql](../../backend/src/main/resources/db/platform/V12__archive_policy_dictionary.sql) | 1649196105 |
| V13 | [V13__archive_reading_binding.sql](../../backend/src/main/resources/db/platform/V13__archive_reading_binding.sql) | 767641274 |
| V14 | [V14__archive_approval_proof.sql](../../backend/src/main/resources/db/platform/V14__archive_approval_proof.sql) | 1731403843 |
| V15 | [V15__borrow_lifecycle.sql](../../backend/src/main/resources/db/platform/V15__borrow_lifecycle.sql) | 177586897 |
| V16 | [V16__archive_assignment_entry_guard.sql](../../backend/src/main/resources/db/platform/V16__archive_assignment_entry_guard.sql) | -1443423802 |
| V17 | [V17__archive_approved_exports.sql](../../backend/src/main/resources/db/platform/V17__archive_approved_exports.sql) | 677222005 |
| V18 | [V18__physical_archive_loans.sql](../../backend/src/main/resources/db/platform/V18__physical_archive_loans.sql) | -336207871 |
| V19 | [V19__physical_field_descriptions.sql](../../backend/src/main/resources/db/platform/V19__physical_field_descriptions.sql) | 2039189754 |
| V20 | [V20__reliable_business_notifications.sql](../../backend/src/main/resources/db/platform/V20__reliable_business_notifications.sql) | 1010235797 |
| V21 | [V21__notification_route_binding.sql](../../backend/src/main/resources/db/platform/V21__notification_route_binding.sql) | -1995398118 |
| V22 | [V22__archive_catalog_maintenance.sql](../../backend/src/main/resources/db/platform/V22__archive_catalog_maintenance.sql) | 2058372200 |
| V23 | [V23__catalog_notification_scope.sql](../../backend/src/main/resources/db/platform/V23__catalog_notification_scope.sql) | -1843789332 |
| V24 | [V24__evidence_and_personnel_continuity.sql](../../backend/src/main/resources/db/platform/V24__evidence_and_personnel_continuity.sql) | 1547072408 |
| V25 | [V25__imports_and_scan_intake.sql](../../backend/src/main/resources/db/platform/V25__imports_and_scan_intake.sql) | 1292749787 |
| V26 | [V26__intake_snapshot_guards.sql](../../backend/src/main/resources/db/platform/V26__intake_snapshot_guards.sql) | 471758508 |
| V27 | [V27__drive_lifecycle.sql](../../backend/src/main/resources/db/platform/V27__drive_lifecycle.sql) | -843975058 |
| V28 | [V28__drive_office_sessions.sql](../../backend/src/main/resources/db/platform/V28__drive_office_sessions.sql) | 999512078 |
| V29 | [V29__drive_path_and_office_revocation.sql](../../backend/src/main/resources/db/platform/V29__drive_path_and_office_revocation.sql) | -1258726552 |
| V30 | [V30__drive_version_upload_context.sql](../../backend/src/main/resources/db/platform/V30__drive_version_upload_context.sql) | 1832135109 |
| V31 | [V31__drive_bulk_visibility.sql](../../backend/src/main/resources/db/platform/V31__drive_bulk_visibility.sql) | -1846531396 |
| V32 | [V32__office_conversions.sql](../../backend/src/main/resources/db/platform/V32__office_conversions.sql) | 1911915669 |
| V33 | [V33__drive_preview_render_source.sql](../../backend/src/main/resources/db/platform/V33__drive_preview_render_source.sql) | 1155146615 |
| V34 | [V34__account_recovery_messages.sql](../../backend/src/main/resources/db/platform/V34__account_recovery_messages.sql) | -239725934 |
| V35 | [V35__account_message_retry_cycles.sql](../../backend/src/main/resources/db/platform/V35__account_message_retry_cycles.sql) | 359226033 |
| V36 | [V36__employee_portal.sql](../../backend/src/main/resources/db/platform/V36__employee_portal.sql) | -1153371388 |
| V37 | [V37__portal_field_descriptions.sql](../../backend/src/main/resources/db/platform/V37__portal_field_descriptions.sql) | -773675768 |
| V38 | [V38__audit_security.sql](../../backend/src/main/resources/db/platform/V38__audit_security.sql) | 680973378 |
| V39 | [V39__audit_query_indexes.sql](../../backend/src/main/resources/db/platform/V39__audit_query_indexes.sql) | 1518043361 |
| V40 | [V40__audit_physical_scope.sql](../../backend/src/main/resources/db/platform/V40__audit_physical_scope.sql) | 289417575 |
| V41 | [V41__operations_console.sql](../../backend/src/main/resources/db/platform/V41__operations_console.sql) | -705472585 |
| V42 | [V42__company_directory_and_system_administrator.sql](../../backend/src/main/resources/db/platform/V42__company_directory_and_system_administrator.sql) | -1819967174 |
| V43 | [V43__audit_partition_lifecycle.sql](../../backend/src/main/resources/db/platform/V43__audit_partition_lifecycle.sql) | -274431184 |
| V44 | [V44__audit_cursor_page_membership.sql](../../backend/src/main/resources/db/platform/V44__audit_cursor_page_membership.sql) | -981658843 |
| V45 | [V45__common_archive_ledger_templates.sql](../../backend/src/main/resources/db/platform/V45__common_archive_ledger_templates.sql) | -743650345 |
| V46 | [V46__archive_electronic_checklists.sql](../../backend/src/main/resources/db/platform/V46__archive_electronic_checklists.sql) | 1363878172 |
| V47 | [V47__contract_checklist_fields.sql](../../backend/src/main/resources/db/platform/V47__contract_checklist_fields.sql) | -631364171 |
| V48 | [V48__separate_it_management_from_business.sql](../../backend/src/main/resources/db/platform/V48__separate_it_management_from_business.sql) | -2105692564 |
| V49 | [V49__employee_todos.sql](../../backend/src/main/resources/db/platform/V49__employee_todos.sql) | -1187870135 |
| V50 | [V50__it_announcement_management.sql](../../backend/src/main/resources/db/platform/V50__it_announcement_management.sql) | 1735564499 |
| V51 | [V51__announcement_read_history.sql](../../backend/src/main/resources/db/platform/V51__announcement_read_history.sql) | 1221064624 |
| V52 | [V52__todo_reminders.sql](../../backend/src/main/resources/db/platform/V52__todo_reminders.sql) | -383769309 |
| V53 | [V53__todo_desktop_preference.sql](../../backend/src/main/resources/db/platform/V53__todo_desktop_preference.sql) | -360367553 |
| V54 | [V54__todo_helper_version.sql](../../backend/src/main/resources/db/platform/V54__todo_helper_version.sql) | 1042452993 |
| V55 | [V55__archive_registration_checklists.sql](../../backend/src/main/resources/db/platform/V55__archive_registration_checklists.sql) | -1664608423 |
| V56 | [V56__archive_file_type_options.sql](../../backend/src/main/resources/db/platform/V56__archive_file_type_options.sql) | 1103320473 |
| V57 | [V57__archive_legacy_ledger_status.sql](../../backend/src/main/resources/db/platform/V57__archive_legacy_ledger_status.sql) | -615689611 |
| V58 | [V58__archive_sample_search_access.sql](../../backend/src/main/resources/db/platform/V58__archive_sample_search_access.sql) | -670697632 |
| V59 | [V59__paper_borrow_handoffs.sql](../../backend/src/main/resources/db/platform/V59__paper_borrow_handoffs.sql) | 757575854 |
| V60 | [V60__approved_unwatermarked_usage.sql](../../backend/src/main/resources/db/platform/V60__approved_unwatermarked_usage.sql) | 367089866 |
| V61 | [V61__borrow_manager_first_template.sql](../../backend/src/main/resources/db/platform/V61__borrow_manager_first_template.sql) | 346211326 |
| V62 | [V62__portal_site_categories.sql](../../backend/src/main/resources/db/platform/V62__portal_site_categories.sql) | 337346611 |
| V63 | [V63__meeting_booking.sql](../../backend/src/main/resources/db/platform/V63__meeting_booking.sql) | 993442108 |
| V64 | [V64__meeting_location_options.sql](../../backend/src/main/resources/db/platform/V64__meeting_location_options.sql) | -1583379253 |
| V65 | [V65__employee_directory_profile.sql](../../backend/src/main/resources/db/platform/V65__employee_directory_profile.sql) | -1631990629 |
| V66 | [V66__meeting_materials.sql](../../backend/src/main/resources/db/platform/V66__meeting_materials.sql) | -1164513079 |
| V67 | [V67__manual_meeting_lifecycle.sql](../../backend/src/main/resources/db/platform/V67__manual_meeting_lifecycle.sql) | 1856755056 |
| V68 | [V68__meeting_live_notes.sql](../../backend/src/main/resources/db/platform/V68__meeting_live_notes.sql) | 937391570 |
| V69 | [V69__meeting_share_all.sql](../../backend/src/main/resources/db/platform/V69__meeting_share_all.sql) | -1174204248 |
| V70 | [V70__single_node_employee_import.sql](../../backend/src/main/resources/db/platform/V70__single_node_employee_import.sql) | 956279903 |
| V71 | [V71__meeting_decisions_and_weekly_plan.sql](../../backend/src/main/resources/db/platform/V71__meeting_decisions_and_weekly_plan.sql) | 1009648910 |
| V72 | [V72__meeting_reading_and_coordination.sql](../../backend/src/main/resources/db/platform/V72__meeting_reading_and_coordination.sql) | 1859978430 |
| V73 | [V73__drive_department_manager_default_upload.sql](../../backend/src/main/resources/db/platform/V73__drive_department_manager_default_upload.sql) | -1373664301 |
| V74 | [V74__drive_department_members_internal_upload.sql](../../backend/src/main/resources/db/platform/V74__drive_department_members_internal_upload.sql) | 697954993 |
| V75 | [V75__managed_service_bindings.sql](../../backend/src/main/resources/db/platform/V75__managed_service_bindings.sql) | -2061635369 |
| V76 | [V76__deployment_settings.sql](../../backend/src/main/resources/db/platform/V76__deployment_settings.sql) | 1091871170 |
| V77 | [V77__default_employee_roles.sql](../../backend/src/main/resources/db/platform/V77__default_employee_roles.sql) | 126586036 |
| V78 | [V78__feedback_markdown_and_images.sql](../../backend/src/main/resources/db/platform/V78__feedback_markdown_and_images.sql) | 1126381545 |
| V79 | [V79__meeting_coordination_item_links.sql](../../backend/src/main/resources/db/platform/V79__meeting_coordination_item_links.sql) | 870141190 |
| V80 | [V80__meeting_material_images.sql](../../backend/src/main/resources/db/platform/V80__meeting_material_images.sql) | -1894157800 |
| V81 | [V81__online_weekly_report.sql](../../backend/src/main/resources/db/platform/V81__online_weekly_report.sql) | -1859110948 |
| V82 | [V82__meeting_weekly_excel.sql](../../backend/src/main/resources/db/platform/V82__meeting_weekly_excel.sql) | 625852160 |
| V83 | [V83__meeting_item_trackers.sql](../../backend/src/main/resources/db/platform/V83__meeting_item_trackers.sql) | -81940642 |
| V84 | [V84__meeting_workbook_material_authors.sql](../../backend/src/main/resources/db/platform/V84__meeting_workbook_material_authors.sql) | -1576211952 |
| V85 | [V85__department_manager_before_password_setup.sql](../../backend/src/main/resources/db/platform/V85__department_manager_before_password_setup.sql) | -164349389 |
| V86 | [V86__announcement_markdown_images.sql](../../backend/src/main/resources/db/platform/V86__announcement_markdown_images.sql) | -2140231190 |
| V87 | [V87__employee_departure.sql](../../backend/src/main/resources/db/platform/V87__employee_departure.sql) | -1851290515 |
| V88 | [V88__departure_paper_loan_followup.sql](../../backend/src/main/resources/db/platform/V88__departure_paper_loan_followup.sql) | 455632498 |
| V89 | [V89__portal_common_sites.sql](../../backend/src/main/resources/db/platform/V89__portal_common_sites.sql) | 599969254 |
| V90 | [V90__drive_upload_lifecycle.sql](../../backend/src/main/resources/db/platform/V90__drive_upload_lifecycle.sql) | -832813526 |
| V91 | [V91__departure_handover.sql](../../backend/src/main/resources/db/platform/V91__departure_handover.sql) | -464877568 |
| V92 | [V92__maintenance_window.sql](../../backend/src/main/resources/db/platform/V92__maintenance_window.sql) | -1480589341 |
| V93 | [V93__announcement_signature_rounds.sql](../../backend/src/main/resources/db/platform/V93__announcement_signature_rounds.sql) | -2065916551 |
| V94 | [V94__home_quote_preferences.sql](../../backend/src/main/resources/db/platform/V94__home_quote_preferences.sql) | -2024279666 |
| V95 | [V95__community_forum.sql](../../backend/src/main/resources/db/platform/V95__community_forum.sql) | -2012854505 |
| V96 | [V96__community_images.sql](../../backend/src/main/resources/db/platform/V96__community_images.sql) | 826799847 |
| V97 | [V97__community_topics_reactions_and_favorites.sql](../../backend/src/main/resources/db/platform/V97__community_topics_reactions_and_favorites.sql) | -1997096621 |
| V98 | [V98__community_categories_and_tags.sql](../../backend/src/main/resources/db/platform/V98__community_categories_and_tags.sql) | -1229171644 |
| V99 | [V99__community_polls_and_blogs.sql](../../backend/src/main/resources/db/platform/V99__community_polls_and_blogs.sql) | 1785953268 |
| V100 | [V100__community_blog_images.sql](../../backend/src/main/resources/db/platform/V100__community_blog_images.sql) | 1714258306 |
| V101 | [V101__community_post_views.sql](../../backend/src/main/resources/db/platform/V101__community_post_views.sql) | -1368680466 |
| V102 | [V102__browser_login_sessions.sql](../../backend/src/main/resources/db/platform/V102__browser_login_sessions.sql) | 2019319441 |
| V103 | [V103__portal_approvals.sql](../../backend/src/main/resources/db/platform/V103__portal_approvals.sql) | 505890675 |
| V104 | [V104__production_tracking.sql](../../backend/src/main/resources/db/platform/V104__production_tracking.sql) | 1539329028 |
| V105 | [V105__technical_library.sql](../../backend/src/main/resources/db/platform/V105__technical_library.sql) | 482408338 |
| V106 | [V106__business_administration.sql](../../backend/src/main/resources/db/platform/V106__business_administration.sql) | 1903999658 |
| V107 | [V107__production_equipment.sql](../../backend/src/main/resources/db/platform/V107__production_equipment.sql) | 830454361 |
| V108 | [V108__production_trial_batches.sql](../../backend/src/main/resources/db/platform/V108__production_trial_batches.sql) | 4165295 |
| V109 | [V109__production_material_workflow.sql](../../backend/src/main/resources/db/platform/V109__production_material_workflow.sql) | 1760992611 |
| V110 | [V110__approval_management.sql](../../backend/src/main/resources/db/platform/V110__approval_management.sql) | 827471635 |
| V111 | [V111__drive_upload_relative_folder.sql](../../backend/src/main/resources/db/platform/V111__drive_upload_relative_folder.sql) | -805222449 |
