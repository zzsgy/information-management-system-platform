# 信息管理系统平台数据库设计

**核对基线**　2026 年 12 月 15 日，平台后端，PostgreSQL 16.14，Flyway V1 至 V111。结构来自独立测试库，已逐项比对仓库迁移文件名与校验和。正式环境的版本、行数、磁盘占用及响应时间需在相应环境另行核对。

本文说明业务对象如何关联、权限如何生效、写入如何防重，以及升级时需要验证哪些数据。[完整数据字典](platform-schema.md) 列出表、字段、类型、默认值、可空性、约束、索引、触发器、视图及函数签名。数据库对象的可执行定义以 [平台迁移目录](../../backend/src/main/resources/db/platform) 为准。

## 1. 从业务入口定位数据

后台通过 Spring JDBC 访问同一个 PostgreSQL 数据库。八个模式按职责组织对象，跨模式外键保留人员、文件、审批和审计之间的关联。一个模式的表数量不能直接代表它的存储量或访问量。

| 模式 | 表数 | 现场问题 | 先查什么 |
| --- | ---: | --- | --- |
| [iam](platform-schema.md#iam) | 20 | 人员调岗后还能操作哪些资料？ | 账号、当前部门、角色有效期、授权范围和会话版本 |
| [drive](platform-schema.md#drive) | 9 | 员工能打开文件却无法上传新版？ | 当前目录路径、文件授权、委托范围、版本和协同编辑状态 |
| [storage](platform-schema.md#storage) | 5 | 文件传完了为何还没出现在列表？ | 上传会话、分片、检测任务、正式对象及业务引用 |
| [archive](platform-schema.md#archive) | 43 | 借出的纸件有没有归还？电子档看的是哪一版？ | 在借实物、交付与归还记录、申请明细和版本授权 |
| [workflow](platform-schema.md#workflow) | 9 | 当时由谁审批，代办依据是什么？ | 模板版本、实例、路线快照、步骤、改派和证据 |
| [portal](platform-schema.md#portal) | 60 | 生产批次、技术文库、会议、公告和通用审批处于什么状态？ | 对应业务主表、参与人、明细及状态记录 |
| [ops](platform-schema.md#ops) | 34 | 通知发送失败还是未读？操作记录能否追溯？ | 消息、投递尝试、后台作业、审计、安全与运维记录 |
| [platform_meta](platform-schema.md#platform_meta) | 2 | 连接的实例和应用版本是否匹配？ | 实例标识和 Flyway 迁移历史 |

统计共 **182 张逻辑表、1,692 个表字段、2 个视图和 13 个视图列**。计入 Flyway 历史表及 3 张分区父表，排除随运行月份变化的子表。457 个索引含主键和唯一约束索引。983 个约束包括 181 个主键、421 个外键、103 个唯一约束和 278 个检查约束。另有 69 个用户触发器、76 个函数和 1 个序列。

下图按信息流向说明几个常见入口。箭头包括应用层调用，逐列外键关系见数据字典。

```mermaid
flowchart TB
  User["iam · 账号、组织和角色"] --> Drive["drive · 目录、授权、文件版本"]
  User --> Archive["archive · 档案、借阅与交付"]
  User --> Portal["portal · 门户、会议、文库与生产"]
  Archive --> Flow["workflow · 审批路线与证据"]
  Drive --> Store["storage · 上传、对象与引用"]
  Archive --> Store
  Portal --> Store
  Store --> Jobs["ops · 异步作业与尝试记录"]
  Drive --> Audit["ops · 审计与追踪"]
  Flow --> Audit
  Portal --> Audit
  Meta["platform_meta · 实例与迁移版本"] -.-> App["平台启动检查"]
```

## 2. 账号、权限与事务

### 2.1 账号和角色的生效条件

- `iam.user_account` 以内部 ID 关联人员，员工编号用于业务识别。用户所属部门与担任的部门负责人职务分别保存在账号和 `iam.department_manager`。公司级职务另查 `iam.company_duty`。
- 角色从 `user_role` 关联到 `role`，再由 `role_permission` 关联到 `permission`。检查模块、有效状态、起止时间和范围。个人权限分配见 `permission_assignment`。同一个人可以在平台、公盘和档案承担不同职责。
- `iam.session` 保存令牌摘要，`iam.valid_login_session` 提供有效会话视图。排查权限变动时区分账号的授权版本、会话版本和用于并发更新的行版本。
- 离职从 `employee_departure` 和 `employee_departure_record` 追溯，工作交接看 `departure_work_handover`，未还纸质档案看 `archive.departure_loan_followup`。历史经办人应保留原始身份。

### 2.2 同一条请求提交两次会怎样

[Commands.java](../../backend/src/main/java/com/company/platform/Commands.java) 对采用该入口的管理写操作开启事务，锁定操作人并重新检查权限。除门户公告外，该入口还使用事务级咨询锁 `61427002` 串行处理管理写入。常规列表查询不经过这把锁。

1. 用操作人、路由和操作号查回执。摘要覆盖请求正文与预期版本。同一操作号内容改变时返回冲突，内容相同时按当前权限重读对象。
2. 首次提交按动作验证本人凭据。调用 `Commands.version` 的更新还会比较 `X-Expected-Version` 和 `row_version`，发现旧版本时要求刷新。
3. 同一事务写入业务结果、审计及幂等回执。请求超时重试应复用原操作号。用户修改内容后重新提交应使用新操作号。

生产模块另用 `portal.production_command` 的 `(actor_id, operation_id)` 主键、请求摘要和结果 ID 防重，用 `production_batch.version` 区分批次版本。排查重复提交应先确定实际写入入口。

## 3. 企业公盘和文件存储

### 3.1 目录授权如何定位

| 对象 | 关系与约束 | 排查要点 |
| --- | --- | --- |
| `drive.folder` | 父目录组成路径。活动目录按同级名称键唯一，根目录的空父键也参加去重。部门顶层活动目录按部门和区域唯一 | 路径中上级目录的状态与规则同样影响子级 |
| `drive.delegation` | 活动委托按部门、目录和角色唯一，记录允许管理的动作 | 先确认当前角色及有效职务，再核对目录范围和可分配动作 |
| `drive.resource_grant` | 活动规则按人员、资源类型、资源 ID、动作和效果去重 | 允许与拒绝可同时存在。普通员工遇到有效的明确拒绝时优先按拒绝处理。撤销额外允许后仍可能有默认权限 |
| `drive.document` 与 `drive.document_version` | 文件主记录定位所属目录和当前版本，版本记录关联存储对象 | 区分管理目录、管理文件、上传新版和在线编辑等不同动作 |

普通部门成员在本部门内部目录默认可上传，IT 共用账号不适用该默认规则。公司共享及部门共享目录的查看、下载与上传分开判断。系统管理员的查看和下载有单独分支。目录检查见 [V74](../../backend/src/main/resources/db/platform/V74__drive_department_members_internal_upload.sql) 的 `drive.can_folder`，文件还要检查 `drive.can_document`。

后台返回的可授权标志、可选管理人和当前委托根据实时权限计算，相关查询见 [DriveAccessService.java](../../backend/src/main/java/com/company/platform/storage/DriveAccessService.java)。界面调整授权入口无需新增一份权限表。员工反馈“我为什么可以看，不能传”时，要分别检查目录上传动作和具体文件操作权限。

### 3.2 上传、预览和编辑

1. `storage.upload_session` 记录上传人、用途和状态。分片记录在 `storage.upload_part`，后台作业及每次尝试分别在 `ops.job` 和 `ops.job_attempt`。
2. 对象检测及业务确认后，通过 `storage.object` 保存对象元数据，以 `storage.object_reference` 追踪业务引用。文件版本和生产单据等业务表也保留对象关联。上传成功、检测完成、业务可见应分别核对。
3. 预览会话查 `storage.preview_session`。公盘在线编辑查 `drive.edit_session`、`edit_participant` 和 `save_receipt`，格式转换查 `office_conversion`。编辑保存后还需核对文件当前版本。
4. 回收与清理需尊重业务引用、旧版本和未完成的上传。数据库备份需与实际对象文件配套恢复。门户部分图片和工作簿直接以二进制列保存，容量测算需同时覆盖数据库和文件目录。

## 4. 档案与审批

| 业务动作 | 关键关系 | 设计含义 |
| --- | --- | --- |
| 修改档案盒或文件目录 | `archive.box` → `box_revision`，`record` → `record_revision` | 分开处理当前和候选修订。核查既往借阅时应查当时批准的修订 |
| 电子清单与附件 | `electronic_checklist`、`electronic_version`、`file_type_option`、`legacy_number_map` | 以记录关联的清单与电子版本定位附件，保留原编号的追溯关系 |
| 扫描与质检 | `scan_batch`、`scan_receipt`、`scan_item`、`scan_upload_binding`、`quality_check`、`pdf_version` | 分开查找扫描接收、上传绑定、质检与批准的 PDF 版本 |
| 借阅与授权 | `borrow_batch` → `borrow_request` → `request_item`，另查 `access_policy` 和 `access_grant` | 重新核对获权人、动作、记录修订、PDF 版本、有效期和授权来源 |
| 实物交付与归还 | `physical_item`、`physical_loan`、`physical_delivery_loan`、`physical_delivery`、`physical_return` | 同一次交付可能涉及多笔借阅，逐件检查归还状态 |
| 导出 | `export_request`、`export_item`、`export_asset`、`export_delivery` | 申请、导出内容、生成文件和实际交付可以分别追溯 |

档案审批由 `workflow.template_version`、`instance`、`route_snapshot` 和 `step` 记录实际执行路线。改派、决定、补充依据分别看 `assignment_event`、`decision`、`evidence` 和 `evidence_submission`。门户通用审批另用 `portal.approval_template`、`approval_template_step`、`approval_request` 和 `approval_step`。V110 将流程管理权限分成管理本人、管理全部和在授权范围内删除三项，排查时要检查对应角色。

## 5. 门户、会议与技术文库

- **工作台**　公告正文和修订分别查 `announcement`、`announcement_revision`。发布范围、阅读和签署分别查 `announcement_department`、`announcement_read`、`announcement_signer`。反馈与回复的图片见 `feedback_image`，这是当前唯一未单设主键的表，通过 `(feedback_id, reply_id, image_key)` 唯一约束去重，空回复 ID 也参与比较。
- **会议**　以 `meeting_booking` 为入口，关联会议室、参会人、资料、消息及 `meeting_item`。保留计划时间和实际时间。共享开关 `share_all` 为空时需兼容历史条目设置。协调事项通过关联键追溯，不能按同名标题合并。
- **周报与待办**　周报明细、提交记录和在线工作簿分别查 `meeting_weekly_row`、`meeting_weekly_submission`、`meeting_weekly_excel`。在线编辑另有会话和参与者。个人待办看 `employee_todo`，生产异常的处理状态看 `production_issue`。
- **社区与技术文库**　帖子、回复和文章共享 `community_content`。技术文库取 `kind='BLOG'` 的文章，专题字段为 `article_topic`，已发布专题列表可使用部分索引 `technical_article_topics`。草稿与文章图片另查 `community_blog_draft` 和 `community_blog_image`。V105 给历史文章补充“综合技术”专题。投票、互动、标签及阅读记录在相应的 `community_*` 表中。

## 6. 生产批次、岗位办理与经营大屏

生产使用 `portal` 下的 15 张 `production_*` 表和 1 个余额视图。生产中心、后台和大屏由同一组业务记录提供数据。下表省略 `portal.production_` 前缀。

| 业务问题 | 读取顺序 | 一致性要求 |
| --- | --- | --- |
| 产品工艺更新后老批次怎么查？ | `product` → `route` → `node`，历史批次从 `batch.route_code` 进入 | 产品名唯一。路线记录来源模板，节点按路线与键唯一，顺序号在路线内唯一。重复工序用节点键区分 |
| 谁对本批负责？ | `batch.lead_id`、`duty.person_id`、`job_event` | 每批每节点有一个指定岗位责任人。现场交接人员、实际登记人、岗位责任人和发生时间、登记时间各自保留 |
| 批次走到哪里？ | `batch` 当前节点、`node_event` 历程、`submission` 单据 | 当前路线和节点受复合外键约束。已登记产品的批号受 `(product_id, batch_no)` 部分唯一索引约束。原台账允许 `picking_state` 为空 |
| 为什么有的料还没领完？ | `material` → `delivery` → `material_balance` | 计划量与单次交接量均须大于零。交接明细主键为事件、物料及来料批号，可多次交接。累计接收量按物料汇总 |
| 异常读过后还显示待办？ | `issue`、`issue_decision` | 已读时间与处置决定分开，处置过程可回查。未处置记录可走负责人部分索引 `production_issue_assignee` |
| 哪台设备在报警？ | `equipment`、`alarm`，有明确关联再查 `batch` | 保留车间、工序、设备、仪表及触发和恢复信息。共用设备可暂不关联批号。批次和报警分别以 `is_sample` 标记试用数据 |
| 检验报告能否说明已放行？ | `batch.qc_submission_id`、`qc_result`、`submission` 和节点历程 | 需分别核对全检记录、QA 放行凭据和仓库入库记录。上传报告本身不能证明已经放行或正式入库 |

例如一项物料计划 100，上午交接 60 后，视图显示已收 60、剩余 40。此时仓库待交和生产已接收部分可以同时成立。下午再次交接 40 后，余量变为零。领料完成还要核对签收及逐项核对记录。不同计量单位的数量不能直接相加。

以下示例只用于已授权的隔离环境核对。在 psql 中将 `batch_id` 变量设为测试批次 UUID。查询只显示该批各物料的数量，不修改记录。

```sql
SELECT seq, name, unit, planned, received, remaining
FROM portal.production_material_balance
WHERE batch_id = :'batch_id'::uuid
ORDER BY seq;
```

## 7. 运维、审计与性能

### 7.1 审计如何跨月追溯

`ops.audit_event`、`ops.audit_scope` 和 `ops.ui_interaction` 按 `occurred_at` 分月组织。通过 `audit_identity` 和 `interaction_identity` 定位跨月份的身份记录，`audit_month` 管理月份，`audit_page_cursor` 保存分页锚点。按 UTC 月份核对边界。物理分区数量会随时间变化，不计入稳定逻辑表数。

- 后台工作先查 `ops.job` 的状态和 `job_attempt` 的逐次执行情况。导入批次与逐行结果见 `import_batch`、`import_row`。
- 消息从 `business_notification`、`inbox_notification` 到 `notification_delivery`、`notification_attempt` 分别核对业务产生、站内可见和外部投递。
- 安全处置由 `security_signal`、`security_alert` 和 `security_disposition` 留存。备份计划、备份点和副本检查对应 `backup_plan`、`backup_point`、`replica_check`。封存流程见 [审计存储生命周期](../platform-audit-storage-lifecycle.md)。

### 7.2 数据库连接与慢查询排查

[平台配置](../../backend/src/main/resources/platform.yml) 中，每个后端实例的 Hikari 连接池最多 12 个连接、最少 2 个空闲连接，取连接超时 5 秒。会话使用 UTC，SQL 执行超时 10 秒，锁等待超时 5 秒。[Sql.java](../../backend/src/main/java/com/company/platform/Sql.java) 还为 JdbcTemplate 设置 10 秒查询超时。多实例部署时按实例数乘以池上限估算连接需求，另留迁移、运维及其他客户端的连接预算。

| 现象 | 核对方法 |
| --- | --- |
| 大屏刷新慢 | 分开测量活动报警、按批次查看报警、未处置异常和交接汇总。重点看 `production_alarm_active`、`production_alarm_batch`、`production_delivery_material` 对应的过滤条件 |
| 列表翻页慢 | 在相近数据量的测试库用实际筛选条件查看执行计划。检查排序、分页、部门范围、有效状态和月份范围，注意部分索引的使用条件 |
| 管理变更等待时间长 | 区分连接获取、事务锁等待和语句执行耗时。检查同一管理锁上的并发写入、慢事务和后台任务占用 |
| 磁盘增长快 | 分别统计主表、索引、二进制列、每月审计分区、库外对象及备份。按每天净增量乘保留天数估算，并为索引重建、迁移和恢复留空间 |

索引数量与连接池大小都不能证明实际吞吐量。上线前要结合业务高峰的并发上传、权限查询、会议保存及大屏轮询测量等待时间和响应分位值。

## 8. 版本演进、升级与复核

### 8.1 关键变化

| 版本 | 对已有数据的影响 |
| --- | --- |
| V1 至 V42 | 建立账号、文件对象、公盘、档案、工作流和运维对象的基础关系。后续版本多次调整约束和授权函数，排查现行规则应看最终定义 |
| V43 至 V74 | 分月审计、档案电子清单、会议与公盘权限陆续演进。重点核对历史修订、纸质借阅、部门任职及默认上传范围 |
| V75 至 V94 | 增加服务绑定、部署设置、周报、离职及工作移交、上传生命周期与公告签署等记录 |
| V95 至 V103 | 增加社区内容及互动、浏览器会话和门户通用审批 |
| V104 至 V106 | 引入生产路线、生产批次与单据，增加技术文库专题和业务管理权限 |
| V107 至 V110 | 增加设备、试用批次、产品登记、分次领料、异常处理及审批管理分权。V108 会安装带试用标记的批次及模拟报警，统计时需说明是否包含这些记录 |
| V111 | `storage.upload_session.drive_relative_folder` 记录本部门内部文件夹上传的相对目录，仅公盘新文件可填写。旧会话为空，不需要补数据。先升级后端并完成迁移，再启用新版网页，避免旧服务发布时忽略子目录 |

### 8.2 升级检查

1. **确认目标**　[PlatformSetup.java](../../backend/src/main/java/com/company/platform/PlatformSetup.java) 对平台独立库执行保护检查。需显式开启隔离配置，目标为本机 `127.0.0.1` 或 `localhost`，数据库名匹配 `ims_platform_(dev|test|trial)[a-z0-9_]*`。若 `public` 已有业务表，启动会拒绝初始化。
2. **保留恢复点**　升级前按 [备份恢复操作说明](../deployment-backup-restore/备份恢复操作说明.md) 保存数据库、对象目录和运行所需配置，确认能在隔离位置配套还原。旧程序是否还能读取新结构取决于具体迁移。
3. **执行迁移**　应用从 `classpath:db/platform` 加载版本，历史表位于 `platform_meta`。当前配置禁止 Flyway clean，关闭自动基线。已执行脚本保留原文，结构调整以新的版本文件提交。迁移失败时保留错误信息和当前版本，核实原因后选择修复部署或整套恢复。
4. **复核结果**　下列只读查询在本次基线的预期值依次为 110、1、110、0。首尾版本和数量只做快速判断，完整校验还需逐项比较脚本名和校验和。
5. **验证业务**　在测试环境分别验证普通员工上传和明确拒绝、档案修订及借阅、历史周报、技术文库专题、试用数据标记、分次领料余额、异常已读和处置、审批管理分权。升级验证和恢复演练分开记录结果。

```sql
SELECT count(*) FILTER (WHERE success AND version IS NOT NULL) AS applied,
       min(version::int) FILTER (WHERE success) AS first_version,
       max(version::int) FILTER (WHERE success) AS last_version,
       count(*) FILTER (WHERE NOT success) AS failures
FROM platform_meta.flyway_schema_history;
```

### 8.3 在隔离测试库重建数据字典

使用已迁移到当前代码版本的本机测试库、Python 3.11 和 PostgreSQL 16 的 psql。从仓库根目录运行。将 `$configPath` 指向测试环境的 `platform.private.json`，`$psqlPath` 指向 `psql.exe`。私有配置保留在仓库外。

```powershell
# 只验证，不覆盖现有字典
python scripts/platform/export_platform_schema.py --config $configPath --psql $psqlPath --check

# 新增迁移并完成测试库升级后重新生成
python scripts/platform/export_platform_schema.py --config $configPath --psql $psqlPath
git diff -- docs/design/platform-schema.md
```

[导出脚本](../../scripts/platform/export_platform_schema.py) 以只读会话查询数据库目录和 Flyway 历史。核对每个迁移的版本、文件名、执行结果及校验和后，生成稳定的逻辑结构并排除逐月变化的分区副本。数据库已有注释优先，需补充术语时更新脚本或通过迁移增加注释。字典校验只覆盖列出的结构和迁移记录，业务数据、现场授权结果和恢复可用性需要另行验证。
