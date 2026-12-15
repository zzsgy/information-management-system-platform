# 信息管理系统平台文档总索引

2026 年 12 月 14 日整理。本文覆盖统一平台的需求、设计、岗位办理、部署和验证资料，也保留旧版独立档案程序的入口。准备在本机运行项目时，先看[仓库首页](../README.md)。

## 1. 按当前任务选文档

| 想解决的问题 | 从哪里开始 |
| --- | --- |
| 哪个岗位能做什么，怎样判断办完了 | [业务需求说明书](design/platform-requirements.md)按模块列出业务要求、验收场景及需由现场确认的事项 |
| 系统如何组成，服务和数据怎样衔接 | [总体架构设计](design/platform-architecture.md)说明网页、Java 服务、数据库、文件服务和外部依赖 |
| 需要提交给业务或评审的 Word 版本 | [规格说明与设计文件目录](specifications/README.md)统一列出现行交付件及历史版本 |
| 怎样分配公盘权限、上传文件和追查版本 | [企业公盘架构](design/platform-drive.md)覆盖资料空间、目录与单文件授权、上传、编辑和回收 |
| 如何核对档案登记、审批和原件交接 | [档案管理架构](design/platform-archive.md)说明档案盒、清单、原件、借阅和归还的关系 |
| 哪批产品办到哪里，谁负责处理异常 | [生产批次跟踪与异常监控一期详细架构 V1.3](specifications/生产批次跟踪与异常监控一期详细架构设计_V1.3.md)涵盖 B33、B15、岗位办理和经营大屏 V2。B39 按建设期预留 |
| 准备升级、判断停机影响或安排恢复演练 | [平台部署、运维与恢复架构](design/platform-operations.md)说明实际部署组件、切换条件、运行参数和验收证据 |

**怎样判断资料是否适用**　先看本页列出的现行设计，再结合专项操作。文中标为“历史”“初期交付”或带特定日期的记录，用于追溯当时的处理和测试结果。历史记录中的地址、测试账号范围、表数量和验收结论只对应当次环境。涉及权限、放行、正式发布和数据恢复时，还要核对实际系统版本与现场凭据。

## 2. 技术设计、接口与数据库

| 文档 | 用途 |
| --- | --- |
| [平台接口设计与联调说明](api/platform-api.md) | 核对业务调用顺序、身份校验、版本、请求与响应、错误处理及联调办法 |
| [HTTP 接口清单](api/platform-endpoints.md) | 按控制器查 HTTP 方法和完整路径。由代码生成，维护方法见接口设计说明 |
| [数据库设计](design/platform-database.md) | 从业务动作找到数据归属、关键关系、事务、权限和迁移要求 |
| [数据字典](design/platform-schema.md) | 从 PostgreSQL 模式定位表、字段及约束。当前版本依据 V1 至 V111 迁移生成 |
| [网页设计语言](web-design-language.md) | 新建或改版页面时核对层级、控件、操作和视觉规范 |
| [主题与界面字体](frontend/appearance.md) | 确认主题、字体、首页词和大屏配色各自如何保存，查阅随包字体来源与许可证 |
| [平台操作体验跟踪](platform-usability.md) | 查看公盘、系统设置和文库的近期优化、两轮验证范围及后续观察项 |

## 3. 工作台、组织、协作与业务配置

| 资料 | 适合处理的问题 |
| --- | --- |
| [员工工作台、公告与待办](platform-employee-portal.md) | 首页内容、公告发布与签收、站点维护、反馈、个人和分派待办 |
| [账号自助与消息服务](platform-account-messaging.md) | 员工登录、初始密码、邮箱找回、批量重置、账号邮件与技术告警 |
| [员工离职与历史归档](employee-departure.md) | 区分临时停用、转岗和离职，核对撤权、未结责任交接、实物借阅及历史档案 |
| [业务需求第 2、5、10 章](design/platform-requirements.md) | 组织任职、角色配置、通用审批模板、申请与逐级办理、转岗及交接的现行规则 |
| [会议未完成情况导出](meeting-incomplete-export.md) | 发起人导出一场或全部会议，区分参会回复、材料提交、阅读确认、反馈与待确认 |
| [百林社区与技术文库](community-forum.md) | 帖子、评论、投票、标签、文章导入、草稿、公开版本和两个审核台的权限 |
| [生产后台设备与报警核对](production-equipment.md) | 建立车间设备台账，核对设备编号、报警与批次的关联，识别试用数据 |
| [百林科空白信纸模板](templates/百林科信纸-空.docx) | 公告信纸的版式来源，供核对品牌图像和模板样式 |

### 3.1 组织与权限变更记录

| 记录 | 追溯内容 |
| --- | --- |
| [公司组织与 IT 管理权限调整](platform-company-and-it-admin-20261030.md) | 公司层级和平台 IT 管理职责的初期调整依据 |
| [IT 人员资料编辑](platform-employee-profile-edit-20261030.md) | 工号、姓名、部门及公司邮箱的编辑变更 |
| [工号初始密码与强制改密](platform-password-policy-20261031.md) | 初始凭据及本人设密规则的调整过程 |
| [人员角色按实际差异保存](platform-role-assignment-diffs-20261103.md) | 为什么保留未变化任职，只处理新增与撤销项目 |
| [权限与校验逻辑对照清单](platform-permission-validation-review-20261103.md) | 同时包含已落实、撤回和待确认项。按各条目后续决定核对，未决项目不能直接作为上线规则 |

## 4. 企业公盘与在线文档

当前的员工操作和管理员授权以[企业公盘架构](design/platform-drive.md)为主。以下专项记录保留界面变更、文件状态和特定故障的实测背景。

| 专项记录 | 排查或复核内容 |
| --- | --- |
| [公盘管理弹窗与文件列表](platform-drive-ui-20261102.md) | 追溯原版目录管理、弹窗和列表交互 |
| [文件描述筛选与相邻入口](platform-drive-filters-20261102.md) | 核对历史筛选行为、查询范围和当次验证 |
| [文件人员与编辑保存记录](platform-drive-history-20261102.md) | 追溯上传、编辑、保存及操作人与版本的对应关系 |
| [连续文档阅读器](platform-document-reader-20261102.md) | 连续阅读、文档详情与页面样式的专项调整 |
| [公盘预览故障与服务可用性](platform-service-reliability-20261031.md) | 阅读准备失败时对照当时的服务原因和处理办法 |
| [在线编辑加载与 WPS 兼容](platform-office-editor-recovery-20261102.md) | 文档加载故障、不同来源文件的兼容性和恢复处理 |
| [在线编辑退出与重开](platform-office-session-lifecycle-20261102.md) | 退出、登录失效、重新打开与会话边界 |
| [公盘与 Office 稳定性、并发验证](platform-drive-office-stability.md) | 特定环境中断网、恢复和并发场景的结果。当前容量需按实际部署复测 |

## 5. 档案、专门审批、导入与扫描

档案使用申请依照[档案管理架构](design/platform-archive.md)中的专项流程办理。通用审批与档案业务的批准、原件交付分别记录。

| 办理环节 | 操作与规则 |
| --- | --- |
| 登记档案盒和文件 | [档案台账、电子清单与附件](platform-archive-checklists.md)说明新建、追加导入、去重、手工补录和整盒归档 |
| 复核与电子查看 | [档案与流程模块](platform-archive-workflow.md)说明现行审批次序、查看申请及其早期实现 |
| 电子借阅与续借 | [管理配置与电子借阅生命周期](platform-borrow-lifecycle.md)核对授权、期限、续借和到期处理 |
| 受批文件交付 | [受批下载和打印](platform-approved-exports.md)核对批准范围、版本、水印及副本交付 |
| 借出纸质档案 | [纸质档案借还与原件台账](platform-physical-loans.md)区分批准占用、实物交接、归还登记和实收确认 |
| 维护已发布资料 | [目录更正、撤下与保管提醒](platform-catalog-maintenance.md)核对更正内容、复核、历史记录和到期提醒 |
| 线下凭据与人员交接 | [凭据补录与人员交接](platform-evidence-personnel.md)核对原申请、补录、责任接手和离职借阅跟进 |
| 批量录入和设备接收 | [批量导入与扫描批次管理](platform-imports-scanning.md)涵盖部门、人员、档案模板、预检、扫描批次、设备接收与质检 |

### 5.1 档案变更、待定与专项验证

| 资料 | 追溯内容 |
| --- | --- |
| [档案管理需求补充记录](design/档案管理需求补充_2026-11-03_待补充.md) | 原始需求、界面示意和当时待补充的内容。电子清单及审批优先核对现行专册 |
| [审批详情中的借阅人信息](platform-approval-applicant-20261104.md) | 追踪申请人和实际借阅人的显示调整 |
| [档案盒台账字段筛选](platform-archive-ledger-filters-20261104.md) | 查询条件、可见范围和筛选验证 |
| [草稿盒整盒撤回与二次确认](platform-draft-box-withdrawal-20261104.md) | 草稿撤回范围、确认和通知查询问题 |
| [档案保存类型与纸质标签](platform-archive-paper-tags-20261111.md) | 纸质、电子、混合载体与纸质原件及复印件标签 |
| [审批凭据与人员交接验证](platform-evidence-personnel-validation.md) | 复核历史交接、凭据与权限测试范围 |
| [批量导入与扫描本机验收](platform-imports-scanning-validation.md) | 查阅隔离环境、失败场景和另需现场设备确认的部分 |

## 6. 发布、服务、备份与安全

| 任务 | 对应资料 |
| --- | --- |
| 构建、验收和发布 | [统一平台构建与发布](web-deployment.md)说明平台包、蓝绿切换、迁移判断和独立档案构建差异 |
| 启动日常预览 | [本机独立后台启动](platform-local-background-start.md)核对预览指针、任务计划和数据库目标版本 |
| 复查同事测试链路 | [局域网辅助测试记录](platform-lan-access-20261102.md)保留当时的证书、网络桥和访问验证。地址需重新核对 |
| 配置运行服务 | [IT 配置与独立维护](service-configuration.md)说明服务参数、保护、独立代理和恢复配置 |
| 提交检查或维护 | [运维与数据保护管理](platform-operations-console.md)说明网页申请、权限、任务、备份计划和结果判定 |
| 定位失败操作 | [错误提示与后台诊断](error-diagnostics.md)按请求号、任务号和错误码排查上传、发布、阅读及保护问题 |
| 执行手工恢复演练 | [备份恢复操作说明](deployment-backup-restore/备份恢复操作说明.md)说明部署机手工检查、停机备份、隔离恢复及结果复核 |
| 准备工具 | [维护命令入口](deployment-backup-restore/Invoke-IMS-Maintenance.ps1)和[私有配置模板](deployment-backup-restore/maintenance.template.json)配套使用。填写后的真实配置保存在受限目录 |
| 对照历次演练 | [通知投递与本机隔离恢复演练](platform-operations-rehearsal.md)查阅历史案例中的通知重试、人工处理和恢复验证 |

### 6.1 审计与安全记录

现行查询、导出和安全管理职责见[部署与运维架构第 4 章](design/platform-operations.md)。旧记录中的查询范围只对应原版本。

| 资料 | 主要内容 |
| --- | --- |
| [审计与安全管理验收](platform-audit-security.md) | 早期操作记录、导出、安全处置与测试范围 |
| [日志分页、分区与归档](platform-audit-storage-lifecycle.md) | 游标、月份分区、容量预警和双副本归档的设计与历史验证 |
| [操作日志大数据量与保护验收](platform-audit-storage-validation.md) | 专项压测、异常场景、数据核对和恢复证据 |

## 7. 历史交付与独立程序

### 7.1 统一平台早期批次

| 记录 | 适用范围 |
| --- | --- |
| [第一批开发与验收](platform-batch1.md) | 统一平台初建时的账号、基础能力和数据隔离边界 |
| [第一批验收结果](platform-batch1-validation.md) | 原始环境、接口覆盖及当时已完成的检查 |
| [第二批公共文件与公盘阅读](platform-batch2.md) | 公共文件处理、原件和阅读接入的初期实现 |
| [工作台入口调整](platform-home-entries-20261031.md) | 当时的首页应用入口及分组变更 |
| [模块分类栏与查询布局](platform-module-controls-20261031.md) | 历史筛选控件和页面布局整理 |
| [桌面界面统一优化](platform-ui-refresh-20261031.md) | 界面统一阶段的视觉调整与验证 |
| [全平台表单样式整理](platform-form-consistency-20261102.md) | 不同业务表单的一致性检查与样式修复 |

### 7.2 独立档案程序及更早的仓库资料

此组对应独立档案工作台、桌面适配和早期仓库。部署统一平台时请回到第 6 节，避免误用旧启动脚本、数据库配置或备份包。

| 资料 | 用途 |
| --- | --- |
| [独立 Java 档案架构](design/java-archive-architecture.md) | 阅读独立启动类、技术边界、兼容接口与当时的规划 |
| [独立 Java 档案部署与恢复](java-deployment.md) | 维护独立档案工作台和旧环境的库、文件与服务 |
| [PySide6 接入 Java](client-java-adaptation.md) | 追溯早期桌面客户端兼容层 |
| [Java 档案重构验证](java-refactor-validation.md) | 旧后端与桌面适配阶段的验证记录 |
| [独立 Web 改造验证](web-validation.md) | 档案界面从桌面迁往浏览器时的验证记录 |
| [仓库健康检查](repository_health_check_20260831.md) | 2026 年 8 月仓库结构、忽略项和清理记录 |

早期目录用途说明保留在[文档根目录说明](a说明.txt)、[设计目录说明](design/a说明.txt)和[接口目录说明](api/a说明.txt)。
