# 平台 HTTP 接口清单

由 [GenerateApiIndex.java](../../scripts/platform/GenerateApiIndex.java) 生成，重新生成与核验方法见[接口设计说明](platform-api.md)。

以 HTTP 方法和完整路径计，共 47 个控制器、517 条映射，其中 505 条在 `/api/v1/` 下。同一方法的不同入口各列一行。仅列平台启动包，不含独立档案应用、静态文件和框架自动响应。

花括号表示路径变量。输入栏摘录声明的查询参数与正文形式，通用请求头、业务校验和错误返回见接口设计说明。“见实现”表示参数由处理方法或服务读取，不能据此推断免验证。输出栏按控制器声明标识成功时的交付形式。点击方法名跳转到源码。说明摘自方法注释，权限以服务端实时检查为准。

| 控制器 | 路由数 |
| --- | ---: |
| [AccountController](#accountcontroller) | 9 |
| [ApiController](#apicontroller) | 29 |
| [ApprovalCenterController](#approvalcentercontroller) | 10 |
| [ArchiveChecklistController](#archivechecklistcontroller) | 10 |
| [ArchiveController](#archivecontroller) | 46 |
| [ArchiveExportController](#archiveexportcontroller) | 9 |
| [AuditSecurityController](#auditsecuritycontroller) | 9 |
| [AuditStorageController](#auditstoragecontroller) | 3 |
| [BorrowNotificationController](#borrownotificationcontroller) | 2 |
| [CatalogMaintenanceController](#catalogmaintenancecontroller) | 16 |
| [CommunityAdminController](#communityadmincontroller) | 8 |
| [CommunityController](#communitycontroller) | 17 |
| [CommunityFavoritesController](#communityfavoritescontroller) | 6 |
| [CommunityImageController](#communityimagecontroller) | 9 |
| [DriveAccessController](#driveaccesscontroller) | 8 |
| [DriveController](#drivecontroller) | 7 |
| [DriveFolderController](#drivefoldercontroller) | 5 |
| [DriveLifecycleController](#drivelifecyclecontroller) | 14 |
| [DriveWorkspaceController](#driveworkspacecontroller) | 8 |
| [EvidenceController](#evidencecontroller) | 8 |
| [HomeQuoteController](#homequotecontroller) | 1 |
| [HomeQuotePreferencesController](#homequotepreferencescontroller) | 2 |
| [HomeWeatherController](#homeweathercontroller) | 1 |
| [ImportController](#importcontroller) | 11 |
| [MeetingController](#meetingcontroller) | 39 |
| [NotificationController](#notificationcontroller) | 4 |
| [OfficeController](#officecontroller) | 8 |
| [OfficeConversionController](#officeconversioncontroller) | 2 |
| [OfficeExpenses](#officeexpenses) | 5 |
| [OfficeOptions](#officeoptions) | 2 |
| [OfficeReviewController](#officereviewcontroller) | 4 |
| [OfficeWorkController](#officeworkcontroller) | 4 |
| [OperationsController](#operationscontroller) | 8 |
| [PartyDocuments](#partydocuments) | 5 |
| [PartyRoster](#partyroster) | 5 |
| [PersonnelController](#personnelcontroller) | 19 |
| [PhysicalController](#physicalcontroller) | 10 |
| [PlatformWeb](#platformweb) | 1 |
| [PortalController](#portalcontroller) | 41 |
| [ProductionController](#productioncontroller) | 65 |
| [ScanController](#scancontroller) | 10 |
| [ScanGateway](#scangateway) | 6 |
| [ServiceAdministrationController](#serviceadministrationcontroller) | 7 |
| [SlotReadiness](#slotreadiness) | 1 |
| [TechnicalLibraryController](#technicallibrarycontroller) | 11 |
| [UploadController](#uploadcontroller) | 9 |
| [VehiclePeople](#vehiclepeople) | 3 |

## AccountController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| POST | `/api/v1/auth/password-recovery` | JSON | JSON | [request](../../backend/src/main/java/com/company/platform/AccountController.java#L14) 发码与重发统一返回已受理，不泄露账号状态或完整邮箱。 |
| POST | `/api/v1/auth/password-recovery/complete` | JSON | JSON | [complete](../../backend/src/main/java/com/company/platform/AccountController.java#L16) 验证成功仅设置密码，不建立匿名浏览器登录。员工必须重新登录。 |
| POST | `/api/v1/admin/users/{id}/password-reset` | JSON | JSON | [reset](../../backend/src/main/java/com/company/platform/AccountController.java#L18) 管理重置复用既有权限、再验证、版本与幂等事务，不直接返回临时密码。 |
| GET | `/api/v1/admin/users/pending-password-reset` | 查询参数表 | JSON | [previewPending](../../backend/src/main/java/com/company/platform/AccountController.java#L24) 仅可重置的 IT 管理员可按人员筛选分页核对名单，不读取凭据。 |
| POST | `/api/v1/admin/users/pending-password-reset` | JSON | JSON | [resetPending](../../backend/src/main/java/com/company/platform/AccountController.java#L31) 仅平台 IT 可操作。接收人员列表筛选，返回重置数量，失败沿用管理事务回滚。 |
| GET | `/api/v1/auth/profile` | 见实现 | JSON | [profile](../../backend/src/main/java/com/company/platform/AccountController.java#L40) 本人资料只读接口，基础身份和当前角色沿用现有投影。 |
| PATCH | `/api/v1/auth/profile` | JSON | JSON | [updateMobile](../../backend/src/main/java/com/company/platform/AccountController.java#L46) 登录员工可修改或清空本人手机号。其它字段和失效会话均拒绝。 |
| GET | `/api/v1/admin/account-messages` | 查询参数表 | JSON | [queue](../../backend/src/main/java/com/company/platform/AccountController.java#L51) IT查看受限技术状态，禁止读取凭据明文或邮箱服务秘密。 |
| POST | `/api/v1/admin/account-messages/{id}/retry` | JSON | JSON | [retry](../../backend/src/main/java/com/company/platform/AccountController.java#L53) 明确核对原因后重试，稳定操作号避免重复领取。口令到期后不得重新发送。 |

## ApiController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| POST | `/api/v1/auth/login` | JSON | JSON | [login](../../backend/src/main/java/com/company/platform/ApiController.java#L28) API-IAM-001：匿名工号登录，统一凭据失败语义。只在 HttpOnly Secure Cookie 交付会话。 |
| POST | `/api/v1/auth/logout` | 见实现 | JSON | [logout](../../backend/src/main/java/com/company/platform/ApiController.java#L34) API-IAM-002：幂等退出。清除服务端会话及当前浏览器 Cookie。 |
| GET | `/api/v1/auth/me` | 见实现 | JSON | [me](../../backend/src/main/java/com/company/platform/ApiController.java#L40) API-IAM-003：仅返回本人资料，资料轮询不计入显式用户活动。 |
| PUT | `/api/v1/auth/initial-password` | JSON | JSON | [initialPassword](../../backend/src/main/java/com/company/platform/ApiController.java#L42) API-IAM-004：临时会话只可设置本人密码，成功必须重新登录。 |
| PUT | `/api/v1/auth/password` | JSON | JSON | [password](../../backend/src/main/java/com/company/platform/ApiController.java#L44) API-IAM-005：验证本人旧密码。新密码至少八位且包含英文字母和数字。修改后立即使旧会话失效。 |
| POST | `/api/v1/auth/reauthentications` | JSON | JSON | [reauth](../../backend/src/main/java/com/company/platform/ApiController.java#L46) API-IAM-008：一次性再验证绑定本次对象和动作，失败采用相同试密保护。 |
| GET | `/api/v1/admin/users` | 查询参数表 | JSON | [users](../../backend/src/main/java/com/company/platform/ApiController.java#L48) API-IAM-009：管理全字段与授权选择视图分离，数据库分页上限 100。 |
| GET | `/api/v1/admin/users/{id}` | 见实现 | JSON | [user](../../backend/src/main/java/com/company/platform/ApiController.java#L50) API-IAM-010：IT 管理详情，不包含密码、验证码或会话令牌。 |
| POST | `/api/v1/admin/users` | JSON | JSON | [createUser](../../backend/src/main/java/com/company/platform/ApiController.java#L52) API-IAM-011：创建账号需管理授权、稳定操作号和本人再验证。重复提交不生成第二个员工。 |
| PATCH | `/api/v1/admin/users/{id}` | JSON | JSON | [updateUser](../../backend/src/main/java/com/company/platform/ApiController.java#L57) API-IAM-012：IT 可改工号、姓名、部门、邮箱。部门变更须附原因，重复工号、未交接职责或版本冲突返回 409。 |
| PUT | `/api/v1/admin/users/{id}/status` | JSON | JSON | [status](../../backend/src/main/java/com/company/platform/ApiController.java#L62) API-IAM-014：启停不物理删除。停用回收角色并使旧会话立即失效。 |
| DELETE | `/api/v1/admin/users/{id}/session` | 见实现 | JSON | [revoke](../../backend/src/main/java/com/company/platform/ApiController.java#L67) API-IAM-015：只终止指定账号会话，不删除历史。关键操作需本人再验证。 |
| GET | `/api/v1/admin/departments` | 查询参数表 | JSON | [departments](../../backend/src/main/java/com/company/platform/ApiController.java#L76) API-IAM-017：按权限返回部门管理树数据或最小选择对象。 |
| POST | `/api/v1/admin/departments` | JSON | JSON | [createDepartment](../../backend/src/main/java/com/company/platform/ApiController.java#L78) API-IAM-018：创建部门仅改变组织，不隐含授予员工业务权限。 |
| PATCH | `/api/v1/admin/departments/{id}` | JSON | JSON | [updateDepartment](../../backend/src/main/java/com/company/platform/ApiController.java#L83) API-IAM-019：递归核验层级循环、停用引用和读取版本。 |
| GET | `/api/v1/admin/departments/{id}` | 见实现 | JSON | [department](../../backend/src/main/java/com/company/platform/ApiController.java#L88) API-IAM-020：部门详情仅组织管理员可见。 |
| GET | `/api/v1/admin/settings-overview` | 见实现 | JSON | [settingsOverview](../../backend/src/main/java/com/company/platform/ApiController.java#L91) 系统设置首屏只读取汇总和近期授权变更。 |
| GET | `/api/v1/admin/roles` | 查询参数表 | JSON | [roles](../../backend/src/main/java/com/company/platform/ApiController.java#L93) |
| GET | `/api/v1/admin/roles/{id}` | 见实现 | JSON | [role](../../backend/src/main/java/com/company/platform/ApiController.java#L95) API-IAM-023：读取获准模块角色详情。 |
| GET | `/api/v1/admin/users/{id}/effective-permissions` | 见实现 | JSON | [effectivePermissions](../../backend/src/main/java/com/company/platform/ApiController.java#L97) 仅具备角色管理的平台主管可按账号 UUID 查询当前动作来源。越权拒绝，账号不存在返回未找到，不切换员工会话。 |
| GET | `/api/v1/admin/grant-history` | 查询参数表 | JSON | [grants](../../backend/src/main/java/com/company/platform/ApiController.java#L99) 按当前可管理模块回查人员和模板授权，仅返回成功变更。 |
| GET | `/api/v1/admin/holders` | 查询参数表 | JSON | [holders](../../backend/src/main/java/com/company/platform/ApiController.java#L104) 角色管理人员查看模板影响名单或有效职责名单，按工号分页。 |
| PUT | `/api/v1/admin/duties/{id}/contacts` | JSON | JSON | [contacts](../../backend/src/main/java/com/company/platform/ApiController.java#L109) 分工仅限具备人员与授权管理权的 IT。未获得有效职责的员工不能被指定为联系人。 |
| GET | `/api/v1/admin/drive-diagnosis` | 查询参数表 | JSON | [diagnosis](../../backend/src/main/java/com/company/platform/ApiController.java#L120) 平台和公盘授权管理员在本人可见的范围内查找文件或目录，指定对象后核对权限。 |
| PUT | `/api/v1/admin/roles/{id}/permissions` | JSON | JSON | [rolePermissions](../../backend/src/main/java/com/company/platform/ApiController.java#L125) API-IAM-024：改角色权限需再验证和配置版本。使全部关联账号原会话失效。 |
| GET | `/api/v1/admin/permissions` | 查询参数表 | JSON | [permissions](../../backend/src/main/java/com/company/platform/ApiController.java#L132) API-IAM-025：权限代码来自受控字典，并在查询前验证模块范围。 |
| GET | `/api/v1/admin/users/{id}/roles` | 见实现 | JSON | [userRoles](../../backend/src/main/java/com/company/platform/ApiController.java#L134) API-IAM-026：只返回当前操作者可管理模块内的任职。 |
| PUT | `/api/v1/admin/users/{id}/roles` | JSON | JSON | [assignRoles](../../backend/src/main/java/com/company/platform/ApiController.java#L136) API-IAM-027：禁止自我增权和跨模块分配。首位档案超级管理员的初始化例外单独核验。 |
| GET | `/api/v1/portal/home` | 见实现 | JSON | [home](../../backend/src/main/java/com/company/platform/ApiController.java#L142) API-PORTAL-001：工作台仅接入已实现且获权的入口。后续模块不制造模拟待办。 |

## ApprovalCenterController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/approvals/templates` | 查询 approverId | JSON | [templates](../../backend/src/main/java/com/company/platform/ApprovalCenterController.java#L20) 所有员工可查已上线流程。按办理人筛选只允许管理人员查询自己可维护的流程。 |
| GET | `/api/v1/admin/approvals/person` | 查询 employeeNo | JSON | [person](../../backend/src/main/java/com/company/platform/ApprovalCenterController.java#L26) 管理员按完整工号核对拟选审批人，停用或未知工号不可选。 |
| POST | `/api/v1/admin/approvals/templates` | JSON | JSON | [publish](../../backend/src/main/java/com/company/platform/ApprovalCenterController.java#L32) 平台 IT 通过一次性再验证后发布模板。同一操作号仅发布一次。 |
| GET | `/api/v1/admin/approvals/templates/{id}` | 见实现 | JSON | [editor](../../backend/src/main/java/com/company/platform/ApprovalCenterController.java#L42) 管理者按授权范围读取或修改模板。重复提交沿用统一审计与再验证。 |
| PUT | `/api/v1/admin/approvals/templates/{id}` | JSON | JSON | [change](../../backend/src/main/java/com/company/platform/ApprovalCenterController.java#L47) |
| DELETE | `/api/v1/admin/approvals/templates/{id}` | JSON | JSON | [change](../../backend/src/main/java/com/company/platform/ApprovalCenterController.java#L47) |
| GET | `/api/v1/approvals/requests` | 查询 scope、查询 page | JSON | [requests](../../backend/src/main/java/com/company/platform/ApprovalCenterController.java#L59) 仅返回本人发起、当前待办或已办理的分页记录。 |
| GET | `/api/v1/approvals/requests/{id}` | 见实现 | JSON | [detail](../../backend/src/main/java/com/company/platform/ApprovalCenterController.java#L65) 只有申请人及此流程指定的审批人可读详情，其他员工收到 404。 |
| PUT | `/api/v1/approvals/requests/{id}` | JSON | JSON | [submit](../../backend/src/main/java/com/company/platform/ApprovalCenterController.java#L71) 使用稳定编号发起申请，服务端按模板生成节点。 |
| PUT | `/api/v1/approvals/requests/{id}/steps/{position}` | JSON | JSON | [decide](../../backend/src/main/java/com/company/platform/ApprovalCenterController.java#L77) 只有当前节点的经办人可提交决定，重复异载荷或越序办理返回冲突。 |

## ArchiveChecklistController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/archive/boxes/{box}/checklist-items` | 见实现 | JSON | [items](../../backend/src/main/java/com/company/platform/archive/ArchiveChecklistController.java#L15) |
| POST | `/api/v1/archive/registration-checklist-preview` | JSON | JSON | [registrationPreview](../../backend/src/main/java/com/company/platform/archive/ArchiveChecklistController.java#L17) 在获权部门读取本人检测通过的登记清单，仅预览、不创建档案盒。 |
| POST | `/api/v1/archive/boxes/{box}/checklist-items` | JSON | JSON | [appendItem](../../backend/src/main/java/com/company/platform/archive/ArchiveChecklistController.java#L23) 草稿盒的单条补录需要再验证与版本一致，序号由服务端分配。 |
| POST | `/api/v1/archive/boxes/{box}/checklist-preview` | JSON | JSON | [preview](../../backend/src/main/java/com/company/platform/archive/ArchiveChecklistController.java#L27) |
| POST | `/api/v1/archive/boxes/{box}/checklists` | JSON | JSON | [create](../../backend/src/main/java/com/company/platform/archive/ArchiveChecklistController.java#L28) |
| GET | `/api/v1/archive/boxes/{box}/drive-filings` | 见实现 | JSON | [filings](../../backend/src/main/java/com/company/platform/archive/ArchiveChecklistController.java#L30) 本部门档案员在可编辑盒中查看待接收版本。 |
| POST | `/api/v1/archive/boxes/{box}/drive-filings` | JSON | JSON | [handle](../../backend/src/main/java/com/company/platform/archive/ArchiveChecklistController.java#L35) 办理一份申请，须再验证身份，清单已占用时拒绝覆盖。 |
| POST | `/api/v1/archive/boxes/{box}/electronic-files` | JSON | JSON | [bind](../../backend/src/main/java/com/company/platform/archive/ArchiveChecklistController.java#L39) |
| POST | `/api/v1/archive/records/{record}/prepare-electronic` | JSON | JSON | [prepare](../../backend/src/main/java/com/company/platform/archive/ArchiveChecklistController.java#L40) |
| GET | `/integrations/onlyoffice/archive-source/{id}` | 见实现 | 直接响应 | [source](../../backend/src/main/java/com/company/platform/archive/ArchiveChecklistController.java#L42) 独立签名源地址只用于当前档案转换，浏览器会话不能代替文档服务签名。 |

## ArchiveController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/archive/borrowable-boxes` | 查询参数表 | JSON | [borrowableBoxes](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L20) 员工查询获准的档案盒题名及可借载体。 |
| GET | `/api/v1/archive/borrow-options` | 查询 objectType、查询 objectId | JSON | [borrowOptions](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L25) 选择当前可申请的载体，写入时再次按原流程核对权限与版本。 |
| GET | `/api/v1/admin/archive/file-types` | 见实现 | JSON | [fileTypes](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L30) IT 管理员读取文件类型配置，不需要档案业务角色。 |
| POST | `/api/v1/admin/archive/file-types` | JSON | JSON | [addFileType](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L35) IT 管理员经本人再验证追加唯一的文件类型名称。 |
| GET | `/api/v1/archive/records` | 查询参数表 | JSON | [records](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L40) 档案列表先按字段授权过滤、匹配再分页。无权摘要不参与关键词命中。 |
| GET | `/api/v1/archive/catalog-options` | 见实现 | JSON | [options](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L42) 目录管理选项独立于账号管理接口，不借业务登记开放人员全字段。 |
| GET | `/api/v1/archive/owners` | 查询 departmentId、查询 keyword | JSON | [owners](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L43) |
| GET | `/api/v1/archive/department-options` | 见实现 | JSON | [departmentOptions](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L45) 仅提供公司部门名称供业务申请选择受众，不提供组织管理字段。 |
| GET | `/api/v1/archive/records/{id}` | 见实现 | JSON | [record](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L47) 详情由服务端决定MANAGE/METADATA/TITLE_ONLY表示，不能用投影参数扩大字段。 |
| GET | `/api/v1/archive/boxes` | 查询参数表 | JSON | [boxes](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L49) 维护范围内按台账字段筛选后分页，每页最多100条，盒内容不继承阅读权。 |
| PUT | `/api/v1/archive/boxes/{id}/legacy-ledger-status` | JSON | JSON | [markLegacyLedger](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L51) 目录维护人标记原台账补录进度，归档状态与历史修订不随标记修改。 |
| GET | `/api/v1/archive/box-filter-options` | 见实现 | JSON | [boxFilterOptions](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L56) 下拉类型只读取当前人员有权维护的台账，不受当前列表页或其他筛选条件影响。 |
| POST | `/api/v1/archive/boxes` | JSON | JSON | [box](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L58) 按部门授权及本人再验证登记盒。若提交清单上传会话，清单与盒同时保存。 |
| POST | `/api/v1/archive/records` | JSON | JSON | [createRecord](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L64) 同盒独立文件草稿，目录维护权不授予正文。 |
| POST | `/api/v1/archive/records/{id}/pdf-versions` | JSON | JSON | [pdf](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L66) 检测通过后绑定完整PDF候选。版本和本人再验证均需匹配。 |
| POST | `/api/v1/archive/quality-checks` | JSON | JSON | [quality](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L68) 获权人员完成逐页人工检查后确认，不把病毒检测当作质量检查。 |
| POST | `/api/v1/archive/registration-reviews` | JSON | JSON | [registration](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L70) 提交固定候选及人工证据，超管本人登记直接归档，其余由必要审批节点发布。 |
| GET | `/api/v1/admin/archive/directory-templates` | 见实现 | JSON | [templates](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L72) 基础模板仅固定字段，不接受未经定义的扩展值。 |
| POST | `/api/v1/admin/archive/directory-templates` | JSON | JSON | [template](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L73) |
| POST | `/api/v1/archive/access-policy-requests` | JSON | JSON | [policy](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L75) 新增基础开放申请，而非未经业务审批的直接增权入口。 |
| GET | `/api/v1/archive/access-policy-subjects` | 查询 recordId、查询 keyword | JSON | [policySubjects](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L77) 获权目录维护人按具体文件选择待审批人员名单。普通借阅人和IT不得借道检索。 |
| GET | `/api/v1/archive/access-grants` | 查询参数表 | JSON | [grants](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L79) 当前员工本人授权摘要。其他人员需独立档案安全管理能力。 |
| POST | `/api/v1/admin/archive/access-grants/{id}/revoke` | JSON | JSON | [revoke](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L81) 只撤目标来源，保留其他已批准来源及完整历史。 |
| GET | `/api/v1/admin/archive/access-policies` | 查询参数表 | JSON | [policies](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L82) |
| POST | `/api/v1/admin/archive/access-policies/{id}/revoke` | JSON | JSON | [revokePolicy](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L83) |
| POST | `/api/v1/archive/borrow-batches` | JSON | JSON | [borrow](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L85) 电子VIEW单份或整批申请，服务端展开盒清单并固定最高密级。 |
| POST | `/api/v1/archive/borrow-batches/{id}/renewals` | JSON | JSON | [renew](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L87) 原借阅人续借固定批准范围。同一操作号重放原结果，待审不提前延权。 |
| GET | `/api/v1/archive/borrow-batches/{id}` | 见实现 | JSON | [batch](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L88) |
| GET | `/api/v1/archive/borrow-requests/{id}` | 见实现 | JSON | [request](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L89) |
| POST | `/api/v1/archive/borrow-requests/{id}/withdraw` | JSON | JSON | [withdraw](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L91) 申请人只能撤回尚未完成的本人子单，不能撤销已批准结果。 |
| GET | `/api/v1/portal/requests` | 查询参数表 | JSON | [requests](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L92) |
| GET | `/api/v1/portal/tasks` | 查询参数表 | JSON | [tasks](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L93) |
| GET | `/api/v1/workflow/steps/{id}` | 见实现 | JSON | [step](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L94) |
| GET | `/api/v1/workflow/progress` | 查询参数表 | JSON | [progress](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L96) 技术管理视图只返回审批状态、职责和时间。 |
| GET | `/api/v1/workflow/attention` | 查询参数表 | JSON | [attention](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L97) |
| GET | `/api/v1/workflow/steps/{id}/assignment-options` | 见实现 | JSON | [assignmentOptions](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L98) |
| POST | `/api/v1/workflow/steps/{id}/decisions` | JSON | JSON | [decide](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L100) 真实当前处理人在线决定。拒绝本人审批、重复决定及失效任职。 |
| POST | `/api/v1/workflow/steps/{id}/reassign` | JSON | JSON | [reassign](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L102) 只可改派给该职责当前合法非申请人，历史决定不可改写。 |
| GET | `/api/v1/admin/archive/grant-subjects` | 查询 keyword | JSON | [grantSubjects](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L104) 撤权人员选择只面向档案安全管理者，返回最小必要姓名和工号。 |
| POST | `/api/v1/archive/view-sessions` | JSON | JSON | [createView](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L106) 普通批准版本或必要候选检查二选一，后台结果不能替代最终读取鉴权。 |
| GET | `/api/v1/archive/view-sessions/{id}` | 见实现 | JSON | [view](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L107) |
| GET | `/api/v1/archive/view-sessions/{id}/pages/{page}` | 见实现 | PNG | [page](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L109) 每页返回已嵌入本人水印的PNG，源PDF路径从不公开，不允许共享缓存。 |
| GET | `/api/v1/admin/organization-duties` | 见实现 | JSON | [organization](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L111) 组织配置查询与人员候选只给平台组织管理者，不复用公盘角色。 |
| GET | `/api/v1/admin/organization-duties/candidates` | 查询参数表 | JSON | [candidates](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L113) 返回符合对应任职条件的组织审批候选，最多100人。 |
| PUT | `/api/v1/admin/company-duties/general-manager` | JSON | JSON | [generalManager](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L115) 公司总经理审批职责独立配置，不引用公盘角色作为批准来源。 |
| PUT | `/api/v1/admin/departments/{id}/management-duties` | JSON | JSON | [duties](../../backend/src/main/java/com/company/platform/archive/ArchiveController.java#L116) |

## ArchiveExportController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| POST | `/api/v1/archive/download-requests` | JSON | JSON | [download](../../backend/src/main/java/com/company/platform/archive/ArchiveExportController.java#L16) |
| POST | `/api/v1/archive/print-requests` | JSON | JSON | [print](../../backend/src/main/java/com/company/platform/archive/ArchiveExportController.java#L18) |
| GET | `/api/v1/archive/download-requests/{id}` | 见实现 | JSON | [downloadState](../../backend/src/main/java/com/company/platform/archive/ArchiveExportController.java#L21) 元数据与正文均重新核验固定来源。知道任务号不授予内容权。 |
| GET | `/api/v1/archive/print-requests/{id}` | 见实现 | JSON | [printState](../../backend/src/main/java/com/company/platform/archive/ArchiveExportController.java#L22) |
| GET | `/api/v1/archive/export-requests` | 见实现 | JSON | [history](../../backend/src/main/java/com/company/platform/archive/ArchiveExportController.java#L23) |
| GET | `/api/v1/archive/download-requests/{id}/content` | 见实现 | 按响应头 | [content](../../backend/src/main/java/com/company/platform/archive/ArchiveExportController.java#L25) 单份交付水印PDF，批量下载交付完整ZIP。不允许公共静态缓存。 |
| GET | `/api/v1/archive/print-requests/{id}/content` | 见实现 | 按响应头 | [printContent](../../backend/src/main/java/com/company/platform/archive/ArchiveExportController.java#L26) |
| GET | `/api/v1/archive/print-requests/{id}/pages/{page}` | 见实现 | PNG | [page](../../backend/src/main/java/com/company/platform/archive/ArchiveExportController.java#L28) 电脑端打印页含烘入像素的个人水印，页序已展开批准份数。 |
| POST | `/api/v1/archive/print-requests/{id}/feedback` | JSON | JSON | [feedback](../../backend/src/main/java/com/company/platform/archive/ArchiveExportController.java#L30) 仅记录浏览器声明，VERIFIED_PRINTED没有可信设备适配器时必定拒绝。 |

## AuditSecurityController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/admin/audit-events` | 查询参数表 | JSON | [query](../../backend/src/main/java/com/company/platform/AuditSecurityController.java#L14) |
| GET | `/api/v1/admin/audit-events/{id}/count` | 见实现 | JSON | [count](../../backend/src/main/java/com/company/platform/AuditSecurityController.java#L16) 仅原查询本人按需统计，重用原条件与当前权限，不接受另传筛选范围。 |
| POST | `/api/v1/admin/audit-exports/{id}` | 见实现 | JSON | [prepare](../../backend/src/main/java/com/company/platform/AuditSecurityController.java#L18) 仅本人查询票据，需模块独立AUDIT_EXPORT权限和本人再验证，重复提交不会扩大条件。 |
| GET | `/api/v1/admin/audit-exports/{id}/file` | 见实现 | 二进制 | [file](../../backend/src/main/java/com/company/platform/AuditSecurityController.java#L20) CSV固定名称，不拼接员工输入。响应准备记录不宣称客户端已收到或已打开文件。 |
| POST | `/api/v1/me/interactions` | JSON | JSON | [interaction](../../backend/src/main/java/com/company/platform/AuditSecurityController.java#L21) |
| GET | `/api/v1/admin/security` | 查询参数表 | JSON | [overview](../../backend/src/main/java/com/company/platform/AuditSecurityController.java#L22) |
| GET | `/api/v1/admin/security/{id}/history` | 见实现 | JSON | [history](../../backend/src/main/java/com/company/platform/AuditSecurityController.java#L23) |
| POST | `/api/v1/admin/security/{id}/disposition` | JSON | JSON | [dispose](../../backend/src/main/java/com/company/platform/AuditSecurityController.java#L25) 处置状态与解除限流同事务。不自动停用账号。 |
| PUT | `/api/v1/admin/audit-retention` | JSON | JSON | [retention](../../backend/src/main/java/com/company/platform/AuditSecurityController.java#L26) |

## AuditStorageController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/admin/audit-storage` | 见实现 | JSON | [overview](../../backend/src/main/java/com/company/platform/AuditStorageController.java#L13) |
| POST | `/api/v1/admin/audit-storage/sample` | 见实现 | JSON | [sample](../../backend/src/main/java/com/company/platform/AuditStorageController.java#L15) 仅采样系统目录与已配置数据库卷，失败不影响原日志的追加和读取。 |
| POST | `/api/v1/admin/audit-storage/archives` | JSON | JSON | [archive](../../backend/src/main/java/com/company/platform/AuditStorageController.java#L17) 只允许已结束的冷月份。重复操作号复用原任务，副本失败保留在线原记录。 |

## BorrowNotificationController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/portal/notifications` | 查询参数表 | JSON | [list](../../backend/src/main/java/com/company/platform/archive/BorrowNotificationController.java#L16) 已登录档案员工分页读取。秘密题名不进入通知内容，旧期限提醒实时隐藏。 |
| POST | `/api/v1/portal/notifications/{id}/read` | 见实现 | JSON | [read](../../backend/src/main/java/com/company/platform/archive/BorrowNotificationController.java#L18) 本人确认已读，重复提交不增加通知、不改变截止时间。他人标识返回404。 |

## CatalogMaintenanceController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/archive/catalog/{type}` | 查询参数表 | JSON | [list](../../backend/src/main/java/com/company/platform/archive/CatalogMaintenanceController.java#L16) 分页维护列表，普通阅档者不能借此搜索未授权扩展字段。 |
| GET | `/api/v1/archive/records/{id}/revisions` | 查询参数表 | JSON | [recordRevisions](../../backend/src/main/java/com/company/platform/archive/CatalogMaintenanceController.java#L18) 已发布及候选的不可变目录/PDF版本摘要，不以历史记录授予旧正文访问。 |
| GET | `/api/v1/archive/boxes/{id}/revisions` | 查询参数表 | JSON | [boxRevisions](../../backend/src/main/java/com/company/platform/archive/CatalogMaintenanceController.java#L20) 盒修订版本独立分页，普通编辑另保存在更正历史。 |
| GET | `/api/v1/archive/catalog/{type}/{id}` | 见实现 | JSON | [detail](../../backend/src/main/java/com/company/platform/archive/CatalogMaintenanceController.java#L22) 获取维护详情。无本部门维护权返回拒绝，不含原件路径。 |
| GET | `/api/v1/archive/catalog/{type}/{id}/changes` | 查询参数表 | JSON | [history](../../backend/src/main/java/com/company/platform/archive/CatalogMaintenanceController.java#L24) 分页查询更正与撤下历史，查询仍以当前范围为准。 |
| PUT | `/api/v1/archive/catalog/{type}/{id}/draft` | JSON | JSON | [updateDraft](../../backend/src/main/java/com/company/platform/archive/CatalogMaintenanceController.java#L26) 新增候选或普通编辑。必须给出原版本和更正原因，关键字段不直接生效。 |
| POST | `/api/v1/archive/catalog/{type}/{id}/delete` | JSON | JSON | [deleteDraft](../../backend/src/main/java/com/company/platform/archive/CatalogMaintenanceController.java#L28) 撤回草稿盒及盒内草稿。已归档或在途资料仍走原流程，历史与附件原件保留。 |
| POST | `/api/v1/archive/catalog/{type}/{id}/changes` | JSON | JSON | [create](../../backend/src/main/java/com/company/platform/archive/CatalogMaintenanceController.java#L30) 已发布资料通过固定更正候选办理。 |
| GET | `/api/v1/archive/catalog-changes/{id}` | 见实现 | JSON | [change](../../backend/src/main/java/com/company/platform/archive/CatalogMaintenanceController.java#L32) 更正详情不向非管理人员开放，审批者从固定当前节点读取。 |
| POST | `/api/v1/archive/catalog-changes/{id}/quality` | JSON | JSON | [quality](../../backend/src/main/java/com/company/platform/archive/CatalogMaintenanceController.java#L34) 只对本人的固定PDF候选登记逐页人工确认。 |
| POST | `/api/v1/archive/catalog-changes/{id}/submit` | JSON | JSON | [submit](../../backend/src/main/java/com/company/platform/archive/CatalogMaintenanceController.java#L36) 送必要职责复核。候选和原对象失效时返回冲突，不跳过节点。 |
| POST | `/api/v1/archive/catalog-changes/{id}/cancel` | JSON | JSON | [cancel](../../backend/src/main/java/com/company/platform/archive/CatalogMaintenanceController.java#L38) 原申请人撤回尚未结束事项，已发生的审批和候选原件保留。 |
| GET | `/api/v1/archive/retention` | 查询参数表 | JSON | [retention](../../backend/src/main/java/com/company/platform/archive/CatalogMaintenanceController.java#L40) 只返回有效维护范围的到期清单。接口本身不删除或撤下。 |
| GET | `/api/v1/admin/archive/directory-template-versions` | 见实现 | JSON | [versions](../../backend/src/main/java/com/company/platform/archive/CatalogMaintenanceController.java#L42) 模板历史定义可读取，旧档案不因停用失去字段解释。 |
| POST | `/api/v1/admin/archive/directory-templates/{id}/versions` | JSON | JSON | [revise](../../backend/src/main/java/com/company/platform/archive/CatalogMaintenanceController.java#L44) 在最新模板后追加不可变版本，禁止改写历史定义。 |
| PUT | `/api/v1/admin/archive/directory-templates/{id}/state` | JSON | JSON | [state](../../backend/src/main/java/com/company/platform/archive/CatalogMaintenanceController.java#L46) 模板启停需要配置权限和并发版本，新登记不能选择停用版本。 |

## CommunityAdminController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/admin/community/tags` | 查询参数表 | JSON | [tags](../../backend/src/main/java/com/company/platform/community/CommunityAdminController.java#L24) 管理员按分类分页读取全部已用标签。包括仅见于待审或下架主帖的标签。 |
| POST | `/api/v1/admin/community/tags/{id}/merge` | JSON | JSON | [merge](../../backend/src/main/java/com/company/platform/community/CommunityAdminController.java#L30) 合并本分类同义标签，绑定源标签再验证、版本和操作号。版本过期返回 409。 |
| GET | `/api/v1/admin/{area:community\|technical-library}/content` | 查询参数表 | JSON | [contents](../../backend/src/main/java/com/company/platform/community/CommunityAdminController.java#L39) 有权限的管理员按状态读取有界内容列表，匿名帖始终仅返回马甲。 |
| GET | `/api/v1/admin/community/terms` | 查询参数表 | JSON | [terms](../../backend/src/main/java/com/company/platform/community/CommunityAdminController.java#L44) 有权限的管理员按字面搜索词库，未授权返回 403。 |
| POST | `/api/v1/admin/{area:community\|technical-library}/content/{id}/review` | JSON | JSON | [review](../../backend/src/main/java/com/company/platform/community/CommunityAdminController.java#L49) 审核通过、驳回或下架须提供一次性再验证、当前版本及稳定操作号。 |
| POST | `/api/v1/admin/community/content/{id}/resolve` | JSON | JSON | [resolve](../../backend/src/main/java/com/company/platform/community/CommunityAdminController.java#L58) 管理员发布办理说明，非建议主帖和已办结记录拒绝重复办理。 |
| POST | `/api/v1/admin/community/terms` | JSON | JSON | [addTerm](../../backend/src/main/java/com/company/platform/community/CommunityAdminController.java#L66) 管理员新增并启用一个敏感词。重复词返回冲突，首次添加绑定集合对象再验证。 |
| PUT | `/api/v1/admin/community/terms/{id}` | JSON | JSON | [setTerm](../../backend/src/main/java/com/company/platform/community/CommunityAdminController.java#L74) 管理员启停词条，省略或使用旧版本无法覆盖当前值。 |

## CommunityController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/community/tags` | 查询参数表 | JSON | [tags](../../backend/src/main/java/com/company/platform/community/CommunityController.java#L31) 员工按分类和可选关键词分页取标签，未知分类或无效页码返回 400。 |
| GET | `/api/v1/community/overview` | 见实现 | JSON | [overview](../../backend/src/main/java/com/company/platform/community/CommunityController.java#L37) 读取公开内容的频道计数、最近 30 天热议与已办结建议。 |
| GET | `/api/v1/community/headlines` | 见实现 | JSON | [headlines](../../backend/src/main/java/com/company/platform/community/CommunityController.java#L43) 已登录员工首页的最近五条公开社区内容，仅返回标题行所需资料。 |
| GET | `/api/v1/community/posts` | 查询参数表 | JSON | [posts](../../backend/src/main/java/com/company/platform/community/CommunityController.java#L49) 分页按频道、模式及关键词检索帖子。无效筛选条件返回 400。 |
| GET | `/api/v1/community/posts/{id}` | 见实现 | JSON | [post](../../backend/src/main/java/com/company/platform/community/CommunityController.java#L55) 直接打开热议、回音壁等链接时再次检查可见性，未公开的他人内容返回 404。 |
| PUT | `/api/v1/community/posts/{id}/view` | 见实现 | JSON | [recordView](../../backend/src/main/java/com/company/platform/community/CommunityController.java#L61) 员工显式打开已公开同事圈主帖时记一次浏览，同日重复调用幂等。不可见时返回 404。 |
| POST | `/api/v1/community/posts` | JSON | JSON | [publish](../../backend/src/main/java/com/company/platform/community/CommunityController.java#L68) 创建主帖须选择分类和一至三个标签。受限词返回 422，图片先待审，同一操作号可重试。 |
| POST | `/api/v1/community/posts/{id}/comments` | JSON | JSON | [comment](../../backend/src/main/java/com/company/platform/community/CommunityController.java#L74) 对公开主帖发表评论，匿名开关独立于主帖。与主帖相同的审核和重试规则。 |
| GET | `/api/v1/community/posts/{id}/comments` | 查询参数表 | JSON | [comments](../../backend/src/main/java/com/company/platform/community/CommunityController.java#L80) 读取公开评论和本人的评论，只可在本人能访问的主帖下分页。 |
| PUT | `/api/v1/community/posts/{id}/reactions/{code}` | JSON | JSON | [react](../../backend/src/main/java/com/company/platform/community/CommunityController.java#L86) 每位员工可设置或取消各类表态。主帖不可公开访问时返回 404。 |
| PUT | `/api/v1/community/posts/{id}/vote` | JSON | JSON | [vote](../../backend/src/main/java/com/company/platform/community/CommunityController.java#L93) 每帖只接受本人对其中一个选项的投票。首次投票后选择其他选项返回 409。 |
| GET | `/api/v1/community/polls/directory` | 查询 candidate、查询 scope、查询 keyword、查询 page | JSON | [directory](../../backend/src/main/java/com/company/platform/community/CommunityController.java#L102) 已登录员工按姓名、工号或部门查候选，每页二十项。范围仅相对本人计算，不接受代查身份。非法参数返回 400。 |
| POST | `/api/v1/community/polls` | JSON | JSON | [createPoll](../../backend/src/main/java/com/company/platform/community/CommunityController.java#L109) 员工发起独立投票，沿用操作号重试及敏感词拒发。 |
| POST | `/api/v1/community/polls/{id}/options` | JSON | JSON | [suggest](../../backend/src/main/java/com/company/platform/community/CommunityController.java#L114) 开放征集逐题校验部门及补项公开范围，封闭或已截止时返回冲突。 |
| PUT | `/api/v1/community/polls/{id}/ballot` | JSON | JSON | [ballot](../../backend/src/main/java/com/company/platform/community/CommunityController.java#L120) 单选、多选均一次提交完整选票，服务端按账号校验及去重。 |
| GET | `/api/v1/community/polls/{id}/sheet` | 见实现 | JSON | [sheet](../../backend/src/main/java/com/company/platform/community/CommunityController.java#L128) 员工查看公开问卷、本人当轮答卷和获准公开的逐题结果。不可见或旧投票返回 404。 |
| GET | `/api/v1/community/polls/{id}/responses` | 查询 after、查询 until | JSON | [responses](../../backend/src/main/java/com/company/platform/community/CommunityController.java#L133) 仅发起人可按非负游标分批读取无账号的答卷，每次至多 25 份，其他人返回 403。 |

## CommunityFavoritesController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/community/emoji-favorites` | 查询参数表 | JSON | [list](../../backend/src/main/java/com/company/platform/community/CommunityFavoritesController.java#L19) 只列出当前登录员工自己的内置表情和图片标识，不接收账号参数。 |
| PUT | `/api/v1/community/emoji-favorites/{symbol}` | JSON | JSON | [add](../../backend/src/main/java/com/company/platform/community/CommunityFavoritesController.java#L27) 收藏内置表情。不支持的符号返回 400。 |
| DELETE | `/api/v1/community/emoji-favorites/{symbol}` | JSON | JSON | [remove](../../backend/src/main/java/com/company/platform/community/CommunityFavoritesController.java#L35) 取消自己的内置表情收藏，重复取消返回相同状态。 |
| PUT | `/api/v1/community/emoji-favorites/images/{id}` | JSON | JSON | [upload](../../backend/src/main/java/com/company/platform/community/CommunityFavoritesController.java#L43) 创建或重试上传本人选择的单张图片，原图及重编码后均需在 2 MiB 以内。 |
| GET | `/api/v1/community/emoji-favorites/images/{id}` | 见实现 | 二进制 | [image](../../backend/src/main/java/com/company/platform/community/CommunityFavoritesController.java#L50) 本人读取私有图片二进制，禁止共享缓存。资源不存在或属于他人均返回 404。 |
| DELETE | `/api/v1/community/emoji-favorites/images/{id}` | JSON | JSON | [delete](../../backend/src/main/java/com/company/platform/community/CommunityFavoritesController.java#L58) 仅从本人的图片收藏夹移除，不影响已公开、待审的内容或其他账号。 |

## CommunityImageController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/community/blogs/{id}/draft/images/{key}` | 见实现 | 二进制 | [draftImage](../../backend/src/main/java/com/company/platform/community/CommunityImageController.java#L25) 本人工作稿插图。编号必须同时属于这篇草稿和这一版正文。 |
| GET | `/api/v1/technical-library/articles/{id}/draft/images/{key}` | 见实现 | 二进制 | [draftImage](../../backend/src/main/java/com/company/platform/community/CommunityImageController.java#L25) 本人工作稿插图。编号必须同时属于这篇草稿和这一版正文。 |
| GET | `/api/v1/community/blogs/{id}/images/{key}` | 见实现 | 二进制 | [articleImage](../../backend/src/main/java/com/company/platform/community/CommunityImageController.java#L31) 已登录员工只能读取已通过审核的当前文章插图。 |
| GET | `/api/v1/technical-library/articles/{id}/images/{key}` | 见实现 | 二进制 | [articleImage](../../backend/src/main/java/com/company/platform/community/CommunityImageController.java#L31) 已登录员工只能读取已通过审核的当前文章插图。 |
| GET | `/api/v1/admin/community/blogs/{id}/images/{key}` | 见实现 | 二进制 | [reviewBlogImage](../../backend/src/main/java/com/company/platform/community/CommunityImageController.java#L37) 有文库审核权限的管理员可读取已送审快照中的插图。 |
| GET | `/api/v1/admin/technical-library/articles/{id}/images/{key}` | 见实现 | 二进制 | [reviewBlogImage](../../backend/src/main/java/com/company/platform/community/CommunityImageController.java#L37) 有文库审核权限的管理员可读取已送审快照中的插图。 |
| GET | `/api/v1/community/posts/{id}/image` | 见实现 | 二进制 | [image](../../backend/src/main/java/com/company/platform/community/CommunityImageController.java#L43) 员工只能查看已公开帖子或本人帖子的图片。无权和缺失均返回 404。 |
| GET | `/api/v1/community/comments/{id}/image` | 见实现 | 二进制 | [commentImage](../../backend/src/main/java/com/company/platform/community/CommunityImageController.java#L49) 评论图片继承主帖的访问边界。待审时只有本人和获授权的审核员可见。 |
| GET | `/api/v1/admin/{area:community\|technical-library}/content/{id}/image` | 见实现 | 二进制 | [reviewImage](../../backend/src/main/java/com/company/platform/community/CommunityImageController.java#L55) 审核人员可查看待审原帖的处理后图片，权限不符返回 403。 |

## DriveAccessController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| POST | `/api/v1/drive/folders` | JSON | JSON | [folder](../../backend/src/main/java/com/company/platform/storage/DriveAccessController.java#L16) API-DRV-003：IT建立顶层，负责人只能建立委托范围内子目录。 |
| POST | `/api/v1/admin/drive/delegations` | JSON | JSON | [delegation](../../backend/src/main/java/com/company/platform/storage/DriveAccessController.java#L19) API-DRV-025：仅IT建立部门负责人角色委托，不能直接取得内容写权。 |
| DELETE | `/api/v1/admin/drive/delegations/{id}` | 见实现 | JSON | [revokeDelegation](../../backend/src/main/java/com/company/platform/storage/DriveAccessController.java#L22) API-DRV-027：撤销委托及其派生会话，保留授权历史。 |
| POST | `/api/v1/drive/resource-grants` | JSON | JSON | [grant](../../backend/src/main/java/com/company/platform/storage/DriveAccessController.java#L25) API-DRV-029：负责人按委托上界新增具体人员动作或明确拒绝。 |
| DELETE | `/api/v1/drive/resource-grants/{id}` | 见实现 | JSON | [revokeGrant](../../backend/src/main/java/com/company/platform/storage/DriveAccessController.java#L28) API-DRV-031：预期版本和再验证均匹配才撤销。 |
| GET | `/api/v1/drive/resource-grants` | 查询 resourceId、查询 resourceType、查询 subjectId | JSON | [grants](../../backend/src/main/java/com/company/platform/storage/DriveAccessController.java#L31) 负责人查本资源的个人设置，其他人仅查本人。可按员工 subjectId 筛选，标识非法返回 400，超过 100 项返回 hasNext。 |
| GET | `/api/v1/drive/access-options` | 查询 folderId、查询 keyword | JSON | [options](../../backend/src/main/java/com/company/platform/storage/DriveAccessController.java#L37) |
| GET | `/api/v1/admin/drive/delegations` | 见实现 | JSON | [delegations](../../backend/src/main/java/com/company/platform/storage/DriveAccessController.java#L38) |

## DriveController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/drive/folders` | 查询 parentId, page, pageSize, zone, departmentId, space | JSON | [folders](../../backend/src/main/java/com/company/platform/storage/DriveController.java#L17) 目录分页前过滤权限。每层有界加载，避免逐项授权查询和无权数量泄露。 |
| GET | `/api/v1/drive/documents` | 查询参数表 | JSON | [list](../../backend/src/main/java/com/company/platform/storage/DriveController.java#L40) 当前目录正式文档分页，文档级拒绝在计数前生效。 |
| POST | `/api/v1/drive/documents` | JSON | JSON | [publish](../../backend/src/main/java/com/company/platform/storage/DriveController.java#L42) 检测通过后由有权上传人正式发布，同一操作号防止重复发布。 |
| GET | `/api/v1/drive/documents/{id}` | 见实现 | JSON | [detail](../../backend/src/main/java/com/company/platform/storage/DriveController.java#L45) 详情只投影受权字段，不能取得内部对象键。 |
| POST | `/api/v1/drive/documents/{id}/previews` | 查询 purpose, saveReceiptId、JSON | JSON | [create](../../backend/src/main/java/com/company/platform/storage/DriveController.java#L47) 当前已发布PDF版本的异步预览，候选版本不适用此接口。 |
| GET | `/api/v1/drive/documents/{documentId}/previews/{id}` | 见实现 | JSON | [manifest](../../backend/src/main/java/com/company/platform/storage/DriveController.java#L54) 只有本人固定会话可取得页数和准备结果。 |
| GET | `/api/v1/drive/documents/{documentId}/previews/{id}/pages/{number}` | 查询 quality | 二进制 | [page](../../backend/src/main/java/com/company/platform/storage/DriveController.java#L56) 仅本人已授权会话可取固定版本页图，未准备的缩略图返回 409，不提供原件地址。 |

## DriveFolderController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| PATCH | `/api/v1/drive/folders/{id}` | JSON | JSON | [rename](../../backend/src/main/java/com/company/platform/storage/DriveFolderController.java#L12) |
| DELETE | `/api/v1/drive/folders/{id}` | JSON | JSON | [recycle](../../backend/src/main/java/com/company/platform/storage/DriveFolderController.java#L13) |
| GET | `/api/v1/drive/recycle/folders` | 查询参数表 | JSON | [list](../../backend/src/main/java/com/company/platform/storage/DriveFolderController.java#L14) |
| POST | `/api/v1/drive/recycle/folders/{id}/restore` | JSON | JSON | [restore](../../backend/src/main/java/com/company/platform/storage/DriveFolderController.java#L15) |
| DELETE | `/api/v1/drive/recycle/folders/{id}` | JSON | JSON | [purge](../../backend/src/main/java/com/company/platform/storage/DriveFolderController.java#L16) |

## DriveLifecycleController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| PATCH | `/api/v1/drive/documents/{id}` | JSON | JSON | [patch](../../backend/src/main/java/com/company/platform/storage/DriveLifecycleController.java#L18) 重命名与负责人协作开关不可混用同一次再验证动作。 |
| POST | `/api/v1/drive/documents/{id}/versions` | JSON | JSON | [append](../../backend/src/main/java/com/company/platform/storage/DriveLifecycleController.java#L20) 版本上传仅引用同文档EDIT会话中的检测通过原件。 |
| GET | `/api/v1/drive/documents/{id}/versions` | 查询参数表 | JSON | [versions](../../backend/src/main/java/com/company/platform/storage/DriveLifecycleController.java#L22) 当前VIEW权限下分页读取不可变历史。 |
| POST | `/api/v1/drive/documents/{id}/restore-version` | JSON | JSON | [restoreVersion](../../backend/src/main/java/com/company/platform/storage/DriveLifecycleController.java#L24) 恢复历史追加新版本，不回退版本序号。 |
| GET | `/api/v1/drive/documents/{id}/move-check` | 查询 targetFolderId | JSON | [moveCheck](../../backend/src/main/java/com/company/platform/storage/DriveLifecycleController.java#L26) 移动前确认会变化的可见范围，不对无权目标返回目录信息。 |
| POST | `/api/v1/drive/documents/{id}/move` | JSON | JSON | [move](../../backend/src/main/java/com/company/platform/storage/DriveLifecycleController.java#L28) 确认摘要过期或目标权限撤销时拒绝移动。 |
| DELETE | `/api/v1/drive/documents/{id}` | JSON | JSON | [recycle](../../backend/src/main/java/com/company/platform/storage/DriveLifecycleController.java#L30) 回收只改业务状态，正式原件保留。 |
| GET | `/api/v1/drive/recycle` | 查询参数表 | JSON | [recycleList](../../backend/src/main/java/com/company/platform/storage/DriveLifecycleController.java#L32) 回收站计数不包含无权恢复或清理对象。 |
| POST | `/api/v1/drive/recycle/documents/{id}/restore` | JSON | JSON | [restore](../../backend/src/main/java/com/company/platform/storage/DriveLifecycleController.java#L34) 恢复仍按当前目录与独立RESTORE授权检查。 |
| DELETE | `/api/v1/drive/recycle/documents/{id}` | JSON | JSON | [purge](../../backend/src/main/java/com/company/platform/storage/DriveLifecycleController.java#L36) 保留期满后负责人可逻辑清理。绝不自动擦除历史和备份。 |
| GET | `/api/v1/drive/folders/{id}/selection` | 查询 action | JSON | [selection](../../backend/src/main/java/com/company/platform/storage/DriveLifecycleController.java#L38) 展开当前目录下可见且有操作权的文件，超过单批上限时提示进入子目录。 |
| GET | `/api/v1/drive/downloads/batch/check` | 查询 versions、查询 root | JSON | [checkBatch](../../backend/src/main/java/com/company/platform/storage/DriveLifecycleController.java#L43) 在当前公盘页面先显示整批授权或额度错误，避免让浏览器跳转到错误响应。 |
| GET | `/api/v1/drive/downloads/batch` | 查询 versions、查询 root | 直接响应 | [downloadBatch](../../backend/src/main/java/com/company/platform/storage/DriveLifecycleController.java#L49) 按勾选顺序流式交付 1 至 50 份当前版本。直接访问也会先逐一核对权限。 |
| GET | `/api/v1/drive/documents/{id}/download` | 查询 versionId | 直接响应 | [download](../../backend/src/main/java/com/company/platform/storage/DriveLifecycleController.java#L62) 单区间续传200/206。无DOWNLOAD或撤权后均拒绝，下载原件不默认添加个人水印。 |

## DriveWorkspaceController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/drive/scopes` | 见实现 | JSON | [scopes](../../backend/src/main/java/com/company/platform/storage/DriveWorkspaceController.java#L26) 管理员不在名单内也能维护受限目录，仅返回配置所需的目录路径和人员。 |
| POST | `/api/v1/drive/folders/{id}/scope` | JSON | JSON | [saveScope](../../backend/src/main/java/com/company/platform/storage/DriveWorkspaceController.java#L43) 名单须为本部门有效个人账号。显式恢复普通访问才会删除规则，空名单不能解除限制。 |
| POST | `/api/v1/drive/folders/{id}/conflicts` | JSON | JSON | [conflicts](../../backend/src/main/java/com/company/platform/storage/DriveWorkspaceController.java#L81) 上传前按完整相对路径匹配目录，隐藏无查看权的同名文件，不通过同名查询获得编辑权。 |
| GET | `/api/v1/drive/personal-folders` | 见实现 | JSON | [personal](../../backend/src/main/java/com/company/platform/storage/DriveWorkspaceController.java#L116) 仅展示仍有查看权限的个人收藏或订阅。 |
| POST | `/api/v1/drive/folders/{id}/preference` | JSON | JSON | [preference](../../backend/src/main/java/com/company/platform/storage/DriveWorkspaceController.java#L131) 仅更新本人偏好，不产生任何业务授权。 |
| POST | `/api/v1/drive/documents/{id}/due` | JSON | JSON | [due](../../backend/src/main/java/com/company/platform/storage/DriveWorkspaceController.java#L143) 仅上传人登记或清除合同到期日，目录读者按日期查看。 |
| POST | `/api/v1/drive/documents/{id}/filings` | JSON | JSON | [submit](../../backend/src/main/java/com/company/platform/storage/DriveWorkspaceController.java#L160) 固定员工确认时的文档版本，旧页面提交时提示刷新。 |
| GET | `/api/v1/drive/documents/{id}/activity` | 见实现 | JSON | [activity](../../backend/src/main/java/com/company/platform/storage/DriveWorkspaceController.java#L180) 上传人可追溯最近五十次文件操作，普通读者不得查看同事活动。 |

## EvidenceController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| POST | `/api/v1/workflow/steps/{id}/evidence` | JSON | JSON | [submit](../../backend/src/main/java/com/company/platform/workflow/EvidenceController.java#L17) 最多十份已检测原件。版本或节点失效返回冲突，提交不自动同意。 |
| GET | `/api/v1/workflow/steps/{id}/evidence` | 见实现 | JSON | [step](../../backend/src/main/java/com/company/platform/workflow/EvidenceController.java#L20) 本人或原合法处理人查看本节点提交记录。 |
| GET | `/api/v1/admin/workflow/evidence` | 查询参数表 | JSON | [queue](../../backend/src/main/java/com/company/platform/workflow/EvidenceController.java#L22) 分页核验队列仅向 PLATFORM.EVIDENCE_RECORD 开放。 |
| GET | `/api/v1/workflow/evidence-submissions/{id}` | 见实现 | JSON | [detail](../../backend/src/main/java/com/company/platform/workflow/EvidenceController.java#L24) 已提交快照是本次明确核验范围，不开放其他档案全文。 |
| POST | `/api/v1/workflow/steps/{id}/evidence-decisions` | JSON | JSON | [decide](../../backend/src/main/java/com/company/platform/workflow/EvidenceController.java#L26) 绑定 WORKFLOW_STEP / EVIDENCE_RECORD 再验证。当前节点批准后仍执行下一必要节点。 |
| POST | `/api/v1/workflow/evidence-submissions/{id}/reject` | JSON | JSON | [reject](../../backend/src/main/java/com/company/platform/workflow/EvidenceController.java#L28) 核验退回不代替业务审批驳回，申请人可重新准备材料。 |
| POST | `/api/v1/workflow/evidence-submissions/{id}/cancel` | JSON | JSON | [cancel](../../backend/src/main/java/com/company/platform/workflow/EvidenceController.java#L30) 申请人仅能撤回自己的待核验凭据，历史决定保持不可变。 |
| GET | `/api/v1/workflow/evidence/{id}/content` | 见实现 | 二进制 | [content](../../backend/src/main/java/com/company/platform/workflow/EvidenceController.java#L32) 已检测原件支持单字节区间。多区间和越界返回 416，禁止共享缓存及内容嗅探。 |

## HomeQuoteController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/portal/home/quote` | 见实现 | JSON | [quote](../../backend/src/main/java/com/company/platform/portal/HomeQuoteController.java#L34) /api/v1 统一会话边界负责鉴权。无需输入参数，离线且无缓存时 data 为 null，客户端可用内置词。 |

## HomeQuotePreferencesController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/portal/home/quote-preferences` | 见实现 | JSON | [read](../../backend/src/main/java/com/company/platform/portal/HomeQuotePreferencesController.java#L27) 登录员工读取本人偏好。首次读取返回网络随机与空清单，失效会话由平台返回 401。 |
| PUT | `/api/v1/portal/home/quote-preferences` | JSON | JSON | [save](../../backend/src/main/java/com/company/platform/portal/HomeQuotePreferencesController.java#L37) 登录员工整体替换自己的偏好。清单限 50 条，每句限 120 个 UTF-16 单元，校验失败返回 400 并保留旧值。 |

## HomeWeatherController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/portal/home/weather` | 查询 lat, lon | JSON | [weather](../../backend/src/main/java/com/company/platform/HomeWeatherController.java#L23) 登录后按城市附近的区域查询预报。无定位、限流或上游故障时返回空值，前端展示时段表情。 |

## ImportController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/imports/templates/{type}` | 查询 format | 二进制 | [template](../../backend/src/main/java/com/company/platform/intake/ImportController.java#L16) 当前模板为标准 XLSX，下载不授予导入范围。 |
| GET | `/api/v1/imports/options/{type}` | 查询 format | JSON | [options](../../backend/src/main/java/com/company/platform/intake/ImportController.java#L18) 只返回相应类型的字段说明和部门选择范围。 |
| GET | `/api/v1/imports/employee-email-sources/{id}` | 见实现 | JSON | [employeeEmailSources](../../backend/src/main/java/com/company/platform/intake/ImportController.java#L20) 仅人员维护者可读取本人已检测员工表中的姓名和行号，供网页生成公司邮箱。 |
| POST | `/api/v1/imports/batches` | JSON | JSON | [create](../../backend/src/main/java/com/company/platform/intake/ImportController.java#L22) 已完成真实检测的 XLSX 才可建立预检批次，结构错误以批次错误显示。 |
| POST | `/api/v1/imports/employee-workbook/inspect` | 字节流 | JSON | [inspectEmployeeWorkbook](../../backend/src/main/java/com/company/platform/intake/ImportController.java#L24) 仅单机员工导入启用时，账号管理员可读取缺邮箱的行号与姓名。 |
| POST | `/api/v1/imports/employee-workbook/batches` | JSON | JSON | [createEmployeeWorkbook](../../backend/src/main/java/com/company/platform/intake/ImportController.java#L26) 本人再验证后保存员工预检批次，确认前不新建账号。 |
| GET | `/api/v1/imports/batches` | 查询参数表 | JSON | [list](../../backend/src/main/java/com/company/platform/intake/ImportController.java#L28) 分页仅列当前仍有权读取的本人批次。 |
| GET | `/api/v1/imports/batches/{id}` | 见实现 | JSON | [detail](../../backend/src/main/java/com/company/platform/intake/ImportController.java#L30) 当前批次汇总与预检摘要。 |
| GET | `/api/v1/imports/batches/{id}/rows` | 查询参数表 | JSON | [rows](../../backend/src/main/java/com/company/platform/intake/ImportController.java#L32) 按原表行号分页返回字段错误和新增对象。 |
| POST | `/api/v1/imports/batches/{id}/confirm` | JSON | JSON | [confirm](../../backend/src/main/java/com/company/platform/intake/ImportController.java#L34) 重新鉴权及整批校验后才写业务。相同操作号返回原批次。 |
| POST | `/api/v1/imports/batches/{id}/withdraw` | JSON | JSON | [withdraw](../../backend/src/main/java/com/company/platform/intake/ImportController.java#L36) 未发布且无外部关联的档案批次才可原子撤回。 |

## MeetingController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/meetings/options` | 见实现 | JSON | [options](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L41) |
| GET | `/api/v1/meetings/latest-settings` | 见实现 | JSON | [latestSettings](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L47) 返回本人最近发起的会议设置，无记录返回 null，在职员工校验失败返回 403。 |
| GET | `/api/v1/meetings/creation-sources` | 查询参数表 | JSON | [creationSources](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L53) 在职员工查询本人发起的会议，可按名称筛选，每页最多 100 条。 |
| GET | `/api/v1/meetings/{id}/creation-settings` | 见实现 | JSON | [creationSettings](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L59) 在职发起人以会议 ID 读取可复用字段，非本人发起或不存在时返回 404。 |
| GET | `/api/v1/meetings/room-schedule` | 查询 date | JSON | [roomSchedule](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L65) 按北京时间的日历日期获取首页会议室占用，日期缺失或格式错误由参数绑定拒绝。 |
| GET | `/api/v1/meetings/people` | 查询参数表 | JSON | [people](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L72) |
| GET | `/api/v1/meetings` | 查询参数表 | JSON | [list](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L77) |
| GET | `/api/v1/meetings/{id}` | 见实现 | JSON | [detail](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L82) |
| POST | `/api/v1/meetings` | JSON | JSON | [create](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L87) |
| PUT | `/api/v1/meetings/{id}` | JSON | JSON | [change](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L92) |
| POST | `/api/v1/meetings/{id}/start` | 见实现 | JSON | [start](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L100) 发起人开始会议。预约过期或提前占用冲突时保留原状态。 |
| POST | `/api/v1/meetings/{id}/end` | 见实现 | JSON | [end](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L108) 发起人结束进行中的会议，之后可填写纪要。 |
| PUT | `/api/v1/meetings/{id}/live-notes` | JSON | JSON | [liveNotes](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L116) 保存现场会议记录，仅发起人可在会议进行中操作。 |
| PUT | `/api/v1/meetings/{id}/live-decisions` | JSON | JSON | [liveDecisions](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L124) 进行中的会议只允许发起人保存决议。 |
| POST | `/api/v1/meetings/{id}/cancel` | JSON | JSON | [cancel](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L131) |
| POST | `/api/v1/meetings/{id}/reply` | JSON | JSON | [reply](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L138) |
| PUT | `/api/v1/meetings/{id}/materials` | JSON | JSON | [materials](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L145) |
| GET | `/api/v1/meetings/{id}/materials/{attendee}/{kind}/images/{image}` | 见实现 | 二进制 | [materialImage](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L153) 读取受会议材料可见范围限制的内联图片。 |
| POST | `/api/v1/meetings/{id}/reading` | JSON | JSON | [confirmReading](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L162) 本场受邀员工确认阅读。版本过期须刷新后再次确认。 |
| POST | `/api/v1/meetings/{id}/coordination` | JSON | JSON | [addCoordination](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L172) 发起人会中或会后补录独立事项，行标识由服务端分配。 |
| PUT | `/api/v1/meetings/{id}/coordination` | JSON | JSON | [coordination](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L182) 只有发起人可在开会后更正事项，发布后同步关联待办。 |
| GET | `/api/v1/meetings/incomplete-export` | 见实现 | 二进制 | [incomplete](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L192) 发起人随时导出本场或本人全部会议的未完成事项，普通受邀人和其他发起人不可越权。 |
| GET | `/api/v1/meetings/{id}/incomplete-export` | 见实现 | 二进制 | [incomplete](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L192) 发起人随时导出本场或本人全部会议的未完成事项，普通受邀人和其他发起人不可越权。 |
| GET | `/api/v1/meetings/{id}/workbooks/{mode}` | 见实现 | 二进制 | [workbook](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L200) 发起人下载会前填报模板，或导出当前材料和会中结论。 |
| POST | `/api/v1/meetings/{id}/workbooks/import` | JSON | JSON | [importWorkbook](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L212) 发起人会前预检或确认导入，发现行错误或预检失效时不写入。 |
| POST | `/api/v1/meetings/{id}/workbooks/weekly-summary` | 查询 date、查询 preview、请求流 | JSON | [importWeeklySummary](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L219) 上传某日的周会汇总，确认参数取该场会议的预览响应。 |
| PUT | `/api/v1/meetings/{id}/minutes` | JSON | JSON | [minutes](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L227) |
| GET | `/api/v1/meetings/items/{id}` | 见实现 | JSON | [item](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L234) |
| PUT | `/api/v1/meetings/{id}/minutes/decisions` | JSON | JSON | [reviseDecisions](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L240) 纪要发布后仅发起人能更正决议，旧版本返回409。 |
| PUT | `/api/v1/meetings/items/{id}` | JSON | JSON | [reviseItem](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L248) 发起人更正独立待办。属于协调事项的待办须从协调结果修改。 |
| POST | `/api/v1/meetings/items/{id}/feedback` | JSON | JSON | [feedback](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L255) |
| POST | `/api/v1/meetings/items/{id}/remind` | 见实现 | JSON | [remind](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L263) 发起人可催办未反馈或待补充的有效分派，状态已变更时返回 409。 |
| POST | `/api/v1/meetings/items/{id}/review` | JSON | JSON | [review](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L270) |
| POST | `/api/v1/meetings/{id}/close` | 见实现 | JSON | [close](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L277) |
| GET | `/api/v1/admin/meetings/rooms` | 见实现 | JSON | [rooms](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L284) |
| POST | `/api/v1/admin/meetings/rooms` | JSON | JSON | [createRoom](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L289) |
| PUT | `/api/v1/admin/meetings/rooms/{id}` | JSON | JSON | [updateRoom](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L294) |
| GET | `/api/v1/admin/meetings/permissions` | 见实现 | JSON | [permissions](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L300) 查看配置中的周会与紧急会议授权名单。 |
| PUT | `/api/v1/admin/meetings/permissions/{id}` | JSON | JSON | [permission](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java#L306) 本人验证绑定目标员工及授权动作，任职变更使用平台命令事务。 |

## NotificationController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/portal/business-notifications` | 查询参数表 | JSON | [list](../../backend/src/main/java/com/company/platform/operations/NotificationController.java#L15) 档案员工分页查询本人当前有效通知，最多100条，不允许指定其他接收人。 |
| POST | `/api/v1/portal/business-notifications/{id}/read` | 见实现 | JSON | [read](../../backend/src/main/java/com/company/platform/operations/NotificationController.java#L17) 本人重复确认已读保留首次时间，不推进流程或延长借阅。越权返回404。 |
| GET | `/api/v1/admin/archive/notification-deliveries` | 查询参数表 | JSON | [queue](../../backend/src/main/java/com/company/platform/operations/NotificationController.java#L19) 仅有配置权限的档案超级管理员查看投递队列，口令、消息正文和本机路径均不返回。 |
| POST | `/api/v1/admin/archive/notification-deliveries/{id}/retry` | JSON | JSON | [retry](../../backend/src/main/java/com/company/platform/operations/NotificationController.java#L21) 人工重试必须携带原版本、稳定操作号、实际原因和绑定本动作的本人再验证凭据。 |

## OfficeController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/drive/office/status` | 见实现 | JSON | [status](../../backend/src/main/java/com/company/platform/storage/OfficeController.java#L17) 返回不含密钥的可用性，电脑端据此解释未部署状态。 |
| POST | `/api/v1/drive/documents/{id}/edit-sessions` | JSON | JSON | [open](../../backend/src/main/java/com/company/platform/storage/OfficeController.java#L19) 单文档加入协作。当前VIEW和EDIT、协作开关与版本必须同时有效。 |
| GET | `/api/v1/drive/edit-sessions/{id}` | 见实现 | JSON | [detail](../../backend/src/main/java/com/company/platform/storage/OfficeController.java#L21) 状态轮询不续登录会话，发现撤权时电脑端关闭编辑器。 |
| POST | `/api/v1/drive/edit-sessions/{id}/checkpoints` | 见实现 | JSON | [checkpoint](../../backend/src/main/java/com/company/platform/storage/OfficeController.java#L23) 202只表示保存命令受理，正式版本成功需回执为SAVED。 |
| DELETE | `/api/v1/drive/edit-sessions/{id}/participants/me` | 见实现 | JSON | [leave](../../backend/src/main/java/com/company/platform/storage/OfficeController.java#L26) 最后一人离开后等待最终保存，不提前显示保存成功。 |
| GET | `/api/v1/drive/save-receipts` | 查询 sessionId | JSON | [receipts](../../backend/src/main/java/com/company/platform/storage/OfficeController.java#L28) 回执列表只对当前参与者公开，最多100项。 |
| POST | `/integrations/onlyoffice/callback/{id}` | 请求流 | JSON | [callback](../../backend/src/main/java/com/company/platform/storage/OfficeController.java#L30) 原生回调返回ONLYOFFICE要求的error格式。JWT之外的字段不参与保存决定。 |
| GET | `/integrations/onlyoffice/source/{id}` | 见实现 | 直接响应 | [source](../../backend/src/main/java/com/company/platform/storage/OfficeController.java#L37) 专用服务器读取固定原件。浏览器即使看到地址也没有outbox签名，不能绕过DOWNLOAD。 |

## OfficeConversionController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| POST | `/api/v1/drive/documents/{id}/convert` | JSON | JSON | [convert](../../backend/src/main/java/com/company/platform/storage/OfficeConversionController.java#L14) |
| GET | `/integrations/onlyoffice/conversion-source/{id}` | 见实现 | 直接响应 | [source](../../backend/src/main/java/com/company/platform/storage/OfficeConversionController.java#L17) outbox签名与服务预登记的版本同时有效才允许取源，不接受浏览器Cookie替代。 |

## OfficeExpenses

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/office/expenses/plates` | 见实现 | JSON | [plates](../../backend/src/main/java/com/company/platform/OfficeExpenses.java#L36) 行政费用录入选车只需车牌，不开放行程和调度状态。 |
| GET | `/api/v1/office/{section:expenses\|car-costs}` | 查询 from, to, category, page, keyword, item, plate, department, editor, note, source, minAmount, maxAmount, minKm, maxKm, serviceFrom, serviceTo | JSON | [list](../../backend/src/main/java/com/company/platform/OfficeExpenses.java#L65) 车辆管理员、主管或费用使用者按所授权的范围查账。列表、分类金额和总计共用筛选，隐藏列不影响查询。 |
| PUT | `/api/v1/office/{section:expenses\|car-costs}/{id}` | JSON | JSON | [save](../../backend/src/main/java/com/company/platform/OfficeExpenses.java#L123) 版本冲突返回 409。车辆费用须核对已登记车牌和关联行程，不允许跨来源改写或重复创建。 |
| PUT | `/api/v1/office/car-costs/{id}/remove` | JSON | JSON | [remove](../../backend/src/main/java/com/company/platform/OfficeExpenses.java#L138) 行政经理按版本移除车辆费用和保养，不接受其他行政支出。行程复核和统计同步更新。 |
| PUT | `/api/v1/office/car-costs/batch/{id}` | JSON | JSON | [batch](../../backend/src/main/java/com/company/platform/OfficeExpenses.java#L170) 车辆管理员、行政经理和主管按同车、同日、同部门提交 1 至 50 笔。单据及流水任一校验失败，整批回滚。 批次号用作首笔主键，网络重试冲突时不再落账。每笔流水仍可沿用原入口更正。 |

## OfficeOptions

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/office/candidates` | 查询 scope、查询 keyword、查询 page | JSON | [candidates](../../backend/src/main/java/com/company/platform/OfficeOptions.java#L16) 管理者按姓名或工号搜索在职人员。支委候选只查正式党员，不返回联系方式和其他档案信息。 |
| GET | `/api/v1/office/fleet` | 查询 trip | JSON | [fleet](../../backend/src/main/java/com/company/platform/OfficeOptions.java#L42) 车辆使用者查看车况，行程摘要只对该单有权者可见。获权调度人员指定待派申请时核对时段和座位。 |

## OfficeReviewController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/drive/documents/{id}/office-history` | 查询参数表 | JSON | [history](../../backend/src/main/java/com/company/platform/storage/OfficeReviewController.java#L14) 编辑批次与保存回执各自分页，只返回当前有权查看的记录。 |
| POST | `/api/v1/drive/edit-sessions/{id}/terminate` | JSON | JSON | [terminate](../../backend/src/main/java/com/company/platform/storage/OfficeReviewController.java#L15) |
| POST | `/api/v1/drive/save-receipts/{id}/resolve` | JSON | JSON | [resolve](../../backend/src/main/java/com/company/platform/storage/OfficeReviewController.java#L16) |
| GET | `/api/v1/drive/save-receipts/{id}/candidate` | 见实现 | 直接响应 | [candidate](../../backend/src/main/java/com/company/platform/storage/OfficeReviewController.java#L17) |

## OfficeWorkController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/office/{section:vehicles\|trips\|members\|development\|events\|briefs}` | 查询参数表 | JSON | [list](../../backend/src/main/java/com/company/platform/OfficeWorkController.java#L24) 本项使用或管理权可查。仅支持页码、关键字与单项筛选，非法参数返回 400。 |
| GET | `/api/v1/office/trip-export` | 查询 id, from, to | 二进制 | [export](../../backend/src/main/java/com/company/platform/OfficeWorkController.java#L32) 仅导出当前车辆账号可见的单据。传 id 下载单张 A4 PDF 表单，或传 from、to 导出计划出发区间。 参数冲突、日期不完整返回 400，无权限返回 403，不可见的单号返回 404。 |
| PUT | `/api/v1/office/{section:vehicles\|trips\|development\|events\|briefs}/{id}` | JSON | JSON | [save](../../backend/src/main/java/com/company/platform/OfficeWorkController.java#L59) UUID 标识单据。行程按当前节点验权，行政经理可更正移除车辆与行程，主管可维护保险和保养，其他业务除签到外要求本项管理权。越权 403、不可见 404、版本或状态冲突 409。 |
| PUT | `/api/v1/office/{section:vehicles\|trips\|development\|events\|briefs}/{id}/{action}` | JSON | JSON | [save](../../backend/src/main/java/com/company/platform/OfficeWorkController.java#L59) UUID 标识单据。行程按当前节点验权，行政经理可更正移除车辆与行程，主管可维护保险和保养，其他业务除签到外要求本项管理权。越权 403、不可见 404、版本或状态冲突 409。 |

## OperationsController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/admin/operations/service-health` | 见实现 | JSON | [health](../../backend/src/main/java/com/company/platform/operations/OperationsController.java#L12) |
| GET | `/api/v1/admin/operations` | 见实现 | JSON | [overview](../../backend/src/main/java/com/company/platform/operations/OperationsController.java#L13) |
| GET | `/api/v1/admin/operations/lists/{section}` | 查询参数表 | JSON | [list](../../backend/src/main/java/com/company/platform/operations/OperationsController.java#L14) |
| GET | `/api/v1/admin/operations/runs/{id}` | 见实现 | JSON | [run](../../backend/src/main/java/com/company/platform/operations/OperationsController.java#L15) |
| POST | `/api/v1/admin/operations/runs` | JSON | JSON | [create](../../backend/src/main/java/com/company/platform/operations/OperationsController.java#L17) 排队不等于完成。备份和恢复返回WAITING_WINDOW等待源服务停止。 |
| POST | `/api/v1/admin/operations/runs/{id}/retry` | JSON | JSON | [retry](../../backend/src/main/java/com/company/platform/operations/OperationsController.java#L18) |
| POST | `/api/v1/admin/operations/runs/{id}/cancel` | JSON | JSON | [cancel](../../backend/src/main/java/com/company/platform/operations/OperationsController.java#L19) |
| PUT | `/api/v1/admin/operations/backup-plan` | JSON | JSON | [plan](../../backend/src/main/java/com/company/platform/operations/OperationsController.java#L20) |

## PartyDocuments

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/office/branch` | 见实现 | JSON | [branch](../../backend/src/main/java/com/company/platform/PartyDocuments.java#L28) 本项使用者查看概况及按组织顺序排列的职位，不联查个人名册。 |
| GET | `/api/v1/office/branch/{version}/photos/{position}` | 见实现 | 二进制 | [photo](../../backend/src/main/java/com/company/platform/PartyDocuments.java#L41) 旧版本的照片链接不能指向调整顺序后的其他人。 |
| PUT | `/api/v1/office/branch` | JSON | JSON | [update](../../backend/src/main/java/com/company/platform/PartyDocuments.java#L51) 管理者整体保存支委结构。原照片按旧位置复用，新图片重编码，版本过期或任一照片无效则全部回滚。 |
| GET | `/api/v1/office/briefs/{id}/pages/{page}` | 查询 slot | 二进制 | [page](../../backend/src/main/java/com/company/platform/PartyDocuments.java#L95) 读取时重新核对发布状态及权限，撤回后原链接同样失效。 |
| GET | `/api/v1/office/briefs/{id}` | 见实现 | JSON | [detail](../../backend/src/main/java/com/company/platform/PartyDocuments.java#L113) 按编号打开编辑页和阅读页。草稿或撤回件只允许本项管理人员读取，普通读者收到 404。 |

## PartyRoster

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/office/roster/{section}/{id}` | 见实现 | JSON | [detail](../../backend/src/main/java/com/company/platform/PartyRoster.java#L62) 每次原文读取均复核管理权限并记录审计，不将字段内容写入日志。 |
| GET | `/api/v1/office/roster/{section}/template` | 见实现 | 二进制 | [template](../../backend/src/main/java/com/company/platform/PartyRoster.java#L100) 两份模板附独立类型标记，避免把发展人员误导入正式党员名册。 |
| PUT | `/api/v1/office/roster/{section}/{id}` | JSON | JSON | [save](../../backend/src/main/java/com/company/platform/PartyRoster.java#L207) 不可改绑员工。支部身份独立维护，发展阶段通过培养记录变更。 |
| PUT | `/api/v1/office/roster/{section}/{id}/remove` | JSON | JSON | [remove](../../backend/src/main/java/com/company/platform/PartyRoster.java#L256) 仅本名册管理者可移除。核对资料及培养版本，支委、已转入或已变化的记录拒绝移除。 |
| POST | `/api/v1/office/roster/{section}/import` | JSON | JSON | [upload](../../backend/src/main/java/com/company/platform/PartyRoster.java#L378) 仅名册管理者可导入 4 MiB、1000 行以内的模板。未完成同名核对时返回待确认项，任一行失败整批回滚。 |

## PersonnelController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/admin/approvals/handovers` | 查询参数表 | JSON | [approvals](../../backend/src/main/java/com/company/platform/workflow/PersonnelController.java#L19) 审批改派人员按原办理人和状态查看未办节点或交接历史。 |
| GET | `/api/v1/admin/archive/draft-handovers` | 查询参数表 | JSON | [drafts](../../backend/src/main/java/com/company/platform/workflow/PersonnelController.java#L24) 档案超级管理员查看已停用或已离职人员的遗留草稿及交接历史。 |
| GET | `/api/v1/admin/approvals/handovers/{id}/candidate` | 查询 employeeNo | JSON | [approver](../../backend/src/main/java/com/company/platform/workflow/PersonnelController.java#L29) 按完整工号和申请编号核对审批人，申请人或重复审批人不可选。 |
| GET | `/api/v1/admin/archive/draft-handovers/{id}/candidate` | 查询 employeeNo | JSON | [manager](../../backend/src/main/java/com/company/platform/workflow/PersonnelController.java#L34) 按完整工号和草稿编号核对接任人，无该部门目录权时拒绝。 |
| POST | `/api/v1/admin/approvals/handovers/{id}` | JSON | JSON | [reassign](../../backend/src/main/java/com/company/platform/workflow/PersonnelController.java#L39) 需审批改派权与本人再验证。原经办人或状态变化时不得覆盖。 |
| POST | `/api/v1/admin/archive/draft-handovers/{id}` | JSON | JSON | [takeOver](../../backend/src/main/java/com/company/platform/workflow/PersonnelController.java#L44) 需档案超级管理员、档案配置权和本人再验证。版本变化或原人仍在职时拒绝。 |
| GET | `/api/v1/admin/personnel-department-options` | 见实现 | JSON | [departments](../../backend/src/main/java/com/company/platform/workflow/PersonnelController.java#L49) 人员管理可选目标部门，不返回组织管理字段或关系配置。 |
| GET | `/api/v1/admin/archive/archivist-handover-options` | 查询 departmentId | JSON | [options](../../backend/src/main/java/com/company/platform/workflow/PersonnelController.java#L51) 最小候选资料。接任人需要在本部门有效任职资格，不能继承原人的个人授权。 |
| POST | `/api/v1/admin/archive/archivist-handovers/preview` | JSON | JSON | [preview](../../backend/src/main/java/com/company/platform/workflow/PersonnelController.java#L53) 只读影响预览，返回人员代次和未完事项摘要以防确认期间变化。 |
| POST | `/api/v1/admin/archive/archivist-handovers` | JSON | JSON | [handover](../../backend/src/main/java/com/company/platform/workflow/PersonnelController.java#L55) 再验证绑定 DEPARTMENT / HANDOVER_ARCHIVIST，摘要不一致则整体拒绝。 |
| GET | `/api/v1/admin/workflow/assignment-events` | 查询参数表 | JSON | [events](../../backend/src/main/java/com/company/platform/workflow/PersonnelController.java#L57) 交接事件保留原人与实际经办人，历史决定不修改。 |
| GET | `/api/v1/admin/users/{id}/department-change-preview` | 见实现 | JSON | [transferPreview](../../backend/src/main/java/com/company/platform/workflow/PersonnelController.java#L59) IT 仅看转岗影响数量和未交接职责，不获取档案内容。 |
| POST | `/api/v1/admin/users/{id}/department-changes` | JSON | JSON | [transfer](../../backend/src/main/java/com/company/platform/workflow/PersonnelController.java#L61) 再验证绑定 USER / CHANGE_DEPARTMENT，并要求用户版本。旧个人授权和会话原子失效。 |
| GET | `/api/v1/admin/employee-departures/candidates` | 查询参数表 | JSON | [departureCandidates](../../backend/src/main/java/com/company/platform/workflow/PersonnelController.java#L63) 具名员工离职候选，按姓名或工号查询，并支持已临时停用的员工。 |
| GET | `/api/v1/admin/users/{id}/departure-preview` | 见实现 | JSON | [departurePreview](../../backend/src/main/java/com/company/platform/workflow/PersonnelController.java#L68) 核对撤权影响，提交时绑定该员工和账号版本。 |
| POST | `/api/v1/admin/users/{id}/departure` | JSON | JSON | [depart](../../backend/src/main/java/com/company/platform/workflow/PersonnelController.java#L73) 以本人再验证凭据提交员工离职，成功后返回独立归档编号。 |
| GET | `/api/v1/admin/employee-departures` | 查询参数表 | JSON | [departureHistory](../../backend/src/main/java/com/company/platform/workflow/PersonnelController.java#L78) 仅平台 IT 人员管理员可查询已生效的离职主档。 |
| POST | `/api/v1/admin/employee-departures/{id}/handovers` | JSON | JSON | [transferRemaining](../../backend/src/main/java/com/company/platform/workflow/PersonnelController.java#L83) 平台 IT 以绑定离职档案的再验证补办遗留责任交接。接手人必须仍在职。 |
| GET | `/api/v1/admin/employee-departures/{id}/records` | 查询参数表 | JSON | [departureRecords](../../backend/src/main/java/com/company/platform/workflow/PersonnelController.java#L88) 分页读取指定员工独立保存的历史快照。 |

## PhysicalController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/archive/physical-items` | 查询参数表 | JSON | [items](../../backend/src/main/java/com/company/platform/archive/PhysicalController.java#L16) 已批准可检索的盒件原件，位置和完整编号仅向实际维护范围投影。 |
| PATCH | `/api/v1/archive/physical-items/{id}/location` | JSON | JSON | [location](../../backend/src/main/java/com/company/platform/archive/PhysicalController.java#L18) 原件借出期间拒绝位置变更。版本号和本人再验证均必须匹配。 |
| GET | `/api/v1/archive/physical-delivery-requests` | 查询参数表 | JSON | [requests](../../backend/src/main/java/com/company/platform/archive/PhysicalController.java#L20) 申请人或所属部门经办人读取固定交付范围，批准不表示已借出。 |
| POST | `/api/v1/archive/borrow-requests/{id}/deliveries` | JSON | JSON | [deliver](../../backend/src/main/java/com/company/platform/archive/PhysicalController.java#L22) 实际交付建立原件占用。返回待补批时可沿原操作号继续，不能伪造完成。 |
| GET | `/api/v1/archive/physical-loans` | 查询参数表 | JSON | [list](../../backend/src/main/java/com/company/platform/archive/PhysicalController.java#L24) 个人或职责范围列表，分页上限100，逾期与待复核始终保持占用。 |
| GET | `/api/v1/archive/physical-loans/{id}` | 见实现 | JSON | [detail](../../backend/src/main/java/com/company/platform/archive/PhysicalController.java#L26) 仅本人或有范围职责的经办人可查借出与核验历史，其他人知道标识仍被拒绝。 |
| POST | `/api/v1/archive/physical-loans/{id}/return-requests` | JSON | JSON | [returnRequest](../../backend/src/main/java/com/company/platform/archive/PhysicalController.java#L28) 借阅人本人声明归还。离职后仅原件所属部门档案员可代登记，两者均须继续办理实收。 |
| POST | `/api/v1/archive/physical-loans/{id}/return-reviews` | JSON | JSON | [review](../../backend/src/main/java/com/company/platform/archive/PhysicalController.java#L30) 非借阅人本人且有复核能力的档案超级管理员确认实收或记录异常。 |
| POST | `/api/v1/archive/physical-loans/{id}/renewals` | JSON | JSON | [renew](../../backend/src/main/java/com/company/platform/archive/PhysicalController.java#L32) 原件续借保留原实际借出和占用，未批准或驳回不修改原截止。 |
| GET | `/api/v1/archive/physical-notifications` | 见实现 | JSON | [notices](../../backend/src/main/java/com/company/platform/archive/PhysicalController.java#L34) 站内实物事项，不向其他员工公开原件归还或催还记录。 |

## PlatformWeb

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/` | 见实现 | 页面 / 文本 | [home](../../backend/src/main/java/com/company/platform/PlatformWeb.java#L10) 根地址只转发本批构建入口，不复用旧档案 index.html。 |

## PortalController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/portal/announcements` | 查询参数表 | JSON | [announcements](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L24) 可见公告分页，范围、状态及有效期由当前数据库事实决定。 |
| GET | `/api/v1/portal/announcements/pending` | 见实现 | JSON | [pendingAnnouncement](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L26) 登录员工查询本人待确认公告，无待阅读公告时 id 为空。 |
| GET | `/api/v1/portal/announcements/{id}` | 见实现 | JSON | [announcement](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L29) 查询正文并重验当前可见范围，越权返回404。 |
| POST | `/api/v1/portal/announcements/{id}/read` | 见实现 | JSON | [readAnnouncement](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L31) 兼容旧页面打开正文时的请求。打开和关闭弹窗都不产生确认记录。 |
| POST | `/api/v1/portal/announcements/{id}/confirm-read` | 查询 version | JSON | [confirmAnnouncementRead](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L33) 当前受众明确确认阅读，重复点击保留首次确认时间，越权返回404。 |
| GET | `/api/v1/portal/announcements/{id}/readership` | 查询参数表 | JSON | [creatorReadership](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L38) 发起人查看本人历史公告的已读和未读名单，其他员工访问返回404。 |
| GET | `/api/v1/admin/portal/announcements` | 查询参数表 | JSON | [managedAnnouncements](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L43) 全部内容仅公告维护人员可见。 |
| GET | `/api/v1/admin/portal/announcements/{id}` | 见实现 | JSON | [managedAnnouncement](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L45) 管理详情包含正文和部门选择，不授予其他管理权限。 |
| GET | `/api/v1/portal/announcements/{id}/images/{key}` | 见实现 | 二进制 | [announcementImage](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L47) 员工按当前公告范围读取正文图片。 |
| GET | `/api/v1/admin/portal/announcements/{id}/images/{key}` | 见实现 | 二进制 | [managedAnnouncementImage](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L52) 公告维护人员可在发布前预览已保存的附件。 |
| GET | `/api/v1/admin/portal/announcements/{id}/readership` | 查询参数表 | JSON | [announcementReadership](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L57) 公告维护人员查看范围内的阅读人数和分页名单。未开放的公告返回404，无维护权返回403。 |
| GET | `/api/v1/admin/portal/departments` | 见实现 | JSON | [departments](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L62) 公告范围选择使用最小部门投影。 |
| POST | `/api/v1/admin/portal/announcements` | JSON | JSON | [createAnnouncement](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L64) 创建只接收声明字段，稳定操作号避免重复发布。 |
| PUT | `/api/v1/admin/portal/announcements/{id}` | JSON | JSON | [updateAnnouncement](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L66) 编辑、撤下及重新发布均须带当前版本，冲突返回409。 |
| GET | `/api/v1/portal/sites` | 见实现 | JSON | [sites](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L69) 员工网站只返回启用配置。 |
| GET | `/api/v1/admin/portal/sites` | 见实现 | JSON | [managedSites](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L71) IT读取启停和顺序配置。 |
| POST | `/api/v1/admin/portal/sites` | JSON | JSON | [createSite](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L73) 新增网站限100个，拒绝脚本地址。 |
| PUT | `/api/v1/admin/portal/sites/{id}` | JSON | JSON | [updateSite](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L75) 网站编辑含停用，保留稳定标识。 |
| DELETE | `/api/v1/admin/portal/sites/{id}` | 见实现 | JSON | [deleteSite](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L78) IT 经本人密码再验证后删除网站，版本不符返回409。 |
| POST | `/api/v1/portal/feedback` | JSON | JSON | [submit](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L85) 员工反馈可附带截图，正文和图片一次保存，无需管理再验证。 |
| GET | `/api/v1/portal/feedback` | 查询参数表 | JSON | [feedbackList](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L87) 本人反馈分页。 |
| GET | `/api/v1/portal/feedback/{id}` | 见实现 | JSON | [feedback](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L89) 他人反馈统一404。 |
| GET | `/api/v1/portal/feedback/{id}/images/{message}/{image}` | 见实现 | 二进制 | [feedbackImage](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L91) 截图仅反馈人或反馈办理人员可见，返回经过校验的图片格式。 |
| GET | `/api/v1/admin/portal/feedback` | 查询参数表 | JSON | [feedbackQueue](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L100) IT反馈办理分页，不依赖档案身份。 |
| GET | `/api/v1/admin/portal/feedback/{id}` | 见实现 | JSON | [feedbackDetail](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L102) IT读取员工提交的反馈和答复历史。 |
| POST | `/api/v1/admin/portal/feedback/{id}/replies` | JSON | JSON | [reply](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L104) 答复与办理状态原子提交，重放不生成第二条消息。 |
| GET | `/api/v1/portal/dashboard-tasks` | 查询参数表 | JSON | [tasks](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L106) 待审批和待办理有界分页，过期原任职不计入待办。 |
| POST | `/api/v1/portal/todos` | JSON | JSON | [createTodo](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L108) 个人与分派待办的创建使用本人会话及稳定提交号。 |
| GET | `/api/v1/portal/todos/candidates` | 查询参数表 | JSON | [todoCandidates](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L110) 人员选项只包含当前组织任职允许的范围。 |
| GET | `/api/v1/portal/todos/{id}` | 见实现 | JSON | [todo](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L111) |
| PUT | `/api/v1/portal/todos/{id}` | JSON | JSON | [editTodo](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L112) |
| POST | `/api/v1/portal/todos/{id}/actions` | JSON | JSON | [todoAction](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L113) |
| GET | `/api/v1/portal/todo-reminders` | 见实现 | JSON | [reminders](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L115) 网页轮询使用登录会话，只返回本人到时的提醒。 |
| POST | `/api/v1/portal/todo-reminders/ack` | JSON | JSON | [acknowledgeReminder](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L116) |
| GET | `/api/v1/portal/todo-reminders/desktop` | 见实现 | JSON | [desktopStatus](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L117) |
| POST | `/api/v1/portal/todo-reminders/desktop` | 见实现 | JSON | [pairDesktop](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L118) |
| PUT | `/api/v1/portal/todo-reminders/desktop` | JSON | JSON | [setDesktopEnabled](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L120) 保存本人桌面提醒开关，配对凭据保持有效。 |
| DELETE | `/api/v1/portal/todo-reminders/desktop` | 见实现 | JSON | [unpairDesktop](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L121) |
| POST | `/api/v1/desktop/todo-reminders` | JSON | JSON | [desktopReminders](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L123) 单独的桌面身份边界，只允许读取和确认提醒，凭据无效返回401。 |
| GET | `/api/v1/portal/inbox` | 查询参数表 | JSON | [inbox](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L125) 员工统一消息列表，业务权限在计数前执行。 |
| POST | `/api/v1/portal/inbox/{id}/read` | 见实现 | JSON | [read](../../backend/src/main/java/com/company/platform/portal/PortalController.java#L127) 标记本人已读并返回受控路由。业务目标打开后继续鉴权。 |

## ProductionController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/production/history` | 见实现 | JSON | [versions](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L24) 仅历史导入岗返回已授权车间的结构化版本，未分配车间返回空列表。 |
| GET | `/api/v1/production/history/fields` | 查询 productId、查询 routeCode | JSON | [fields](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L29) 按产品与不可变路线取补录列及可选项。无对应关系或车间范围时返回 404。 |
| GET | `/api/v1/production/history/template` | 查询 productId、查询 routeCode | 二进制 | [template](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L34) 与补录共用版本和车间范围。模板首行绑定产品和路线，下载内容不含预警规则。 |
| POST | `/api/v1/production/history/preview` | JSON | JSON | [preview](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L41) 预检本人上传且已检测的工作簿。版本不符拒绝整份文件，业务错误按总批号返回。 |
| POST | `/api/v1/production/history/manual` | JSON | JSON | [manual](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L46) 仅导入岗可一次提交一个批号。材料有误时返回未写入的回执。 |
| POST | `/api/v1/production/history/{id}/commit` | 见实现 | JSON | [commit](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L51) 按本人任务号确认，重试返回原结果。预检失败的批次须修正后重传。 |
| GET | `/api/v1/production/history/{id}` | 见实现 | JSON | [report](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L56) 任务回执含原始错误值，仅本人在原授权范围内可查。 |
| GET | `/api/v1/production/history/batches` | 查询 productId、查询 routeCode、查询 search | JSON | [ledger](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L59) 导入岗按版本和总批号片段查同车间历史记录，最多 100 批。 |
| GET | `/api/v1/production/history/batches/{id}` | 见实现 | JSON | [historyBatch](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L64) 返回授权批次的只读测量与检验轮次，在线批次与范围外批次均返回 404。 |
| GET | `/api/v1/production/routes/{code}/steps` | 见实现 | JSON | [steps](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L68) 按不可变路线版本读取生产表单。须有生产查看权，未知版本返回 404。 |
| GET | `/api/v1/production/alarms` | 查询 batchId | JSON | [alarms](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L73) 旧设备报警只对批次管理岗开放，传入批次标识可取该批完整历史。 |
| GET | `/api/v1/production/leader/batches` | 见实现 | JSON | [leaderBatches](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L78) 领导可查看本人获授权车间的结构化批次，撤权时拒绝读取。 |
| GET | `/api/v1/production/leader/batches/records` | 查询 ids | JSON | [leaderRecords](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L83) 一次读取当前批、五个对照批和一个点选批。越权批号不返回记录。 |
| GET | `/api/v1/production/leader/batches/{id}/trace` | 见实现 | JSON | [leaderTrace](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L88) 单批追溯要求领导及车间权限。未获领导授权返回 403，批次不存在或超出车间范围统一返回 404。 |
| GET | `/api/v1/production/leader/batches/{id}/references` | 见实现 | JSON | [leaderReferences](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L93) 授权生产工序下各监测子项的本批代表值及前五个可比批次，历史偏离不触发预警。 |
| GET | `/api/v1/production/leader/trends` | 查询 ids、查询 limit、查询 from、查询 to、查询 batchId、查询 source | JSON | [leaderTrends](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L98) 按领导授权车间查询 1 至 20 个同组子项。来源可选全部、在线或历史，批数最多 30，日期为上海当地日期。 |
| GET | `/api/v1/production/leader/overview` | 见实现 | JSON | [board](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L104) |
| GET | `/api/v1/production/leader/recipients` | 见实现 | JSON | [recipients](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L106) |
| POST | `/api/v1/production/leader/site-owner` | JSON | JSON | [setOwner](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L108) |
| GET | `/api/v1/production/leader/schedule/{id}` | 见实现 | JSON | [timing](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L112) |
| POST | `/api/v1/production/leader/schedule/{id}` | JSON | JSON | [schedule](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L114) |
| POST | `/api/v1/production/leader/transfer` | JSON | JSON | [transfer](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L118) |
| GET | `/api/v1/production/follow/{id}` | 见实现 | JSON | [follow](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L122) |
| POST | `/api/v1/production/follow/{id}` | JSON | JSON | [respond](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L124) |
| GET | `/api/v1/production/leader/alerts` | 查询 done | JSON | [leaderAlerts](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L130) 按实际车间列出待处理预警，done=true 单独查历史，无查看权或车间范围返回 403。 |
| GET | `/api/v1/production/leader/alerts/{id}` | 见实现 | JSON | [leaderAlert](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L136) 仅返回本人授权范围内的触发快照及处理轨迹。 |
| POST | `/api/v1/production/leader/alerts/{id}/actions` | JSON | JSON | [handleAlert](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L141) 处理岗按预警版本确认、备注或处理。重复操作号复用回执，过期版本返回冲突。 |
| GET | `/api/v1/production/leader/rules` | 见实现 | JSON | [leaderRules](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L146) 仅领导授权范围内的数值指标、已核位号和规则版本。 |
| POST | `/api/v1/production/leader/rules` | JSON | JSON | [saveRule](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L149) 维护岗按当前版本设定标准值、上下限或停用规则，越权、标准值越界和版本冲突均不写入。 |
| GET | `/api/v1/production/trends` | 查询 metricId、查询 batchId | JSON | [trends](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L154) 精确到工艺版本的指标可比值，可选批次。按执行地点或岗位过滤，不返回阈值。 |
| GET | `/api/v1/production/catalog` | 见实现 | JSON | [catalog](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L159) 生产岗位选择产品及人员。 |
| GET | `/api/v1/production/product-drafts` | 见实现 | JSON | [productDrafts](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L163) 有生产查看权时按登记权和负责范围返回本人可编辑的草稿及版本。 |
| POST | `/api/v1/production/product-drafts` | JSON | JSON | [saveProductDraft](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L169) 登记岗指定负责人后可暂存未完成工艺，负责人可续存本人任务。草稿版本冲突返回 409。 |
| POST | `/api/v1/production/product-drafts/{id}/discard` | JSON | JSON | [discardProductDraft](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L175) 登记岗或负责人凭草稿标识及 draftVersion 放弃编辑，不影响当前工艺。 |
| POST | `/api/v1/production/products` | JSON | JSON | [product](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L181) 登记岗可直接启用，负责人须附所指派新产品草稿的标识和版本。 |
| PUT | `/api/v1/production/products/{id}` | JSON | JSON | [product](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L186) 登记岗或原产品负责人提交当前产品版本和在编草稿版本，版本过期返回 409。 |
| POST | `/api/v1/production/batches/{id}/jobs/{action}` | JSON | JSON | [job](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L191) 服务端依据批次绑定的负责人办理，操作号重试不会产生第二次交接。 |
| GET | `/api/v1/production/batches/{id}/attachments/{attachmentId}/text` | 见实现 | JSON | [preview](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L196) 使用与下载相同的原件授权，展开受支持的电子文档供岗位核对。 |
| GET | `/api/v1/production/equipment` | 见实现 | JSON | [equipment](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L205) 生产查看权可读取启用设备。持管理权时一并返回停用项。 |
| POST | `/api/v1/production/equipment` | JSON | JSON | [createEquipment](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L208) 管理员新增设备。同车间编号重复返回冲突，操作号重试复用回执。 |
| PUT | `/api/v1/production/equipment/{id}` | JSON | JSON | [updateEquipment](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L213) 管理员按原版本更新设备及启用状态。过期版本返回冲突，已有批次和报警仍保留旧编号。 |
| GET | `/api/v1/production/overview` | 见实现 | JSON | [overview](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L218) 有生产查看权者可查看企业级批次摘要和报警。 |
| GET | `/api/v1/production/board-insights` | 见实现 | JSON | [boardInsights](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L221) 只读经营大屏的投产入库、现场动态和当前工序起点。无查询参数，缺少生产查看权返回 403。 |
| GET | `/api/v1/production/batches/{id}` | 见实现 | JSON | [detail](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L224) 单批详情只返回本人或管理员获准查看的单据。 |
| GET | `/api/v1/production/batches/{id}/record-book` | 见实现 | JSON | [book](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L227) 按本批工艺读取步骤和时长，实测及修订按实际岗位、车间或平台只读权限返回。 |
| POST | `/api/v1/production/batches/{id}/runs` | JSON | JSON | [start](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L232) 完成领料签字后按版本顺序开始工序，越序或重复开始返回冲突。 |
| POST | `/api/v1/production/runs/{id}/readings` | JSON | JSON | [readings](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L237) 当前工序的填报岗按步骤或原记录表提交实测，起止齐全时自动计算时长，任一项无效则整次回滚。 |
| PUT | `/api/v1/production/readings/{id}` | JSON | JSON | [revise](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L242) 携带读数版本和原因修订实测，时间变更联动重算。锁定后须有车间更正权，时长不能直接修订。 |
| POST | `/api/v1/production/runs/{id}/interruption` | JSON | JSON | [interruption](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L246) |
| POST | `/api/v1/production/runs/{id}/finish` | JSON | JSON | [finish](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L251) 当前填报岗位按工序版本结束并锁定，版本过期、缺少必填值或起止时间不完整时不能结束。 |
| POST | `/api/v1/production/runs/{id}/requests` | JSON | JSON | [request](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L257) 发起请验。本工序岗位填写请验点及送样信息，锁定后不能增加。 |
| POST | `/api/v1/production/requests/{id}/rounds` | JSON | JSON | [round](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L262) 追加纸质反馈。授权岗位在原请验下增加一轮结果，不能跨表录入。 |
| PUT | `/api/v1/production/requests/{id}` | JSON | JSON | [correctRequest](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L267) 更正送样信息。所属车间更正岗须提供原因和当前版本。 |
| PUT | `/api/v1/production/rounds/{id}` | JSON | JSON | [correctRound](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L272) 更正检验结果。更正岗保留原轮次和变更依据，不替代复检。 |
| POST | `/api/v1/production/batches/{id}/handoffs` | JSON | JSON | [send](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L277) 发出分装移交。B33 末道工序完成后由原车间办理。 |
| POST | `/api/v1/production/handoffs/{id}/receive` | JSON | JSON | [receive](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L282) 接收分装移交。按总批次 ID 办理，B15 自产不登记虚构的发出方。 |
| POST | `/api/v1/production/batches/{id}/milestones` | JSON | JSON | [advance](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L287) 登记后续节点。按当前节点岗位或分装车间授权核对顺序、时间和凭据。 |
| POST | `/api/v1/production/batches` | JSON | JSON | [create](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L293) 管理员创建批次，重复批号返回冲突。 |
| PUT | `/api/v1/production/batches/{id}/node` | JSON | JSON | [node](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L296) 管理员提交当前版本并登记设备或进度。 |
| POST | `/api/v1/production/batches/{id}/qc-confirm` | JSON | JSON | [confirmQc](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L299) 管理员选择本批全检资料确认公开摘要，单据关联错误或进度已改变时拒绝。 |
| POST | `/api/v1/production/batches/{id}/submissions` | JSON | JSON | [submit](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L302) 岗位人员提交本批一个节点的单据或填写信息，关联本人已检测原件。 |
| GET | `/api/v1/production/batches/{id}/attachments/{attachmentId}` | 见实现 | 二进制 | [download](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L305) 同时核验批次和文件标识。无对应原单或无权限使用同一 404。 |
| GET | `/api/v1/production/follow/{id}/files/{object}` | 见实现 | 二进制 | [file](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L309) |
| POST | `/api/v1/production/alarms` | JSON | JSON | [alarm](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L319) 管理员手工登记确定或未关联批号的现场报警。 |
| POST | `/api/v1/production/alarms/{id}/resolve` | JSON | JSON | [resolve](../../backend/src/main/java/com/company/platform/production/ProductionController.java#L322) 保留原始报警读数，另外记录恢复时刻。 |

## ScanController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/admin/archive/scan-options` | 见实现 | JSON | [options](../../backend/src/main/java/com/company/platform/intake/ScanController.java#L15) IT 的部门最小选择列表。 |
| GET | `/api/v1/admin/archive/scan-devices` | 见实现 | JSON | [devices](../../backend/src/main/java/com/company/platform/intake/ScanController.java#L17) IT 可配置设备，档案员只读适用设备。 |
| POST | `/api/v1/admin/archive/scan-devices` | JSON | JSON | [createDevice](../../backend/src/main/java/com/company/platform/intake/ScanController.java#L19) 新建设备时密钥仅写受控部署目录。 |
| PATCH | `/api/v1/admin/archive/scan-devices/{id}` | JSON | JSON | [updateDevice](../../backend/src/main/java/com/company/platform/intake/ScanController.java#L21) 停用立即阻断新分片和回执，不删除既有记录。 |
| GET | `/api/v1/archive/scan-batches` | 查询参数表 | JSON | [batches](../../backend/src/main/java/com/company/platform/intake/ScanController.java#L23) 分页前按明确部门鉴权。 |
| POST | `/api/v1/archive/scan-batches` | JSON | JSON | [create](../../backend/src/main/java/com/company/platform/intake/ScanController.java#L25) 创建固定原件清单，最多 50 件。 |
| GET | `/api/v1/archive/scan-batches/{id}` | 见实现 | JSON | [detail](../../backend/src/main/java/com/company/platform/intake/ScanController.java#L27) 当前业务人员可读交接、返工与接收状态。 |
| POST | `/api/v1/archive/scan-batches/{id}/events` | JSON | JSON | [event](../../backend/src/main/java/com/company/platform/intake/ScanController.java#L29) 事件追加保存，不覆盖先前交接或处理意见。 |
| PATCH | `/api/v1/archive/scan-items/{id}` | JSON | JSON | [correct](../../backend/src/main/java/com/company/platform/intake/ScanController.java#L31) 待接收或返工项可更正页数。已有 PDF 时不能改挂档案，旧上传轮次随更正失效。 |
| POST | `/api/v1/archive/scan-items/{id}/quality-reviews` | JSON | JSON | [quality](../../backend/src/main/java/com/company/platform/intake/ScanController.java#L33) 人工检查不是发布复核。全部页数和内容确认后才能通过。 |

## ScanGateway

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| POST | `/internal/archive/scan-upload-sessions` | JSON | JSON | [create](../../backend/src/main/java/com/company/platform/intake/ScanGateway.java#L17) 签名正文含稳定操作号。响应仅给分片会话。 |
| GET | `/internal/archive/scan-upload-sessions/{id}` | 见实现 | JSON | [status](../../backend/src/main/java/com/company/platform/intake/ScanGateway.java#L19) 断线恢复先核对当前轮次及已接收分片。 |
| PUT | `/internal/archive/scan-upload-sessions/{id}/parts/{number}` | 请求流 | JSON | [part](../../backend/src/main/java/com/company/platform/intake/ScanGateway.java#L21) 实测字节摘要必须等于签名固定的摘要。范围与固定分片大小一致。 |
| POST | `/internal/archive/scan-upload-sessions/{id}/complete` | JSON | JSON | [complete](../../backend/src/main/java/com/company/platform/intake/ScanGateway.java#L23) 后台检测的重复提交重用同一任务。 |
| POST | `/internal/archive/scan-receipts` | JSON | JSON | [receive](../../backend/src/main/java/com/company/platform/intake/ScanGateway.java#L25) 检测完成后绑定候选并返回业务回执，人工质检与发布分别办理。 |
| GET | `/internal/archive/scan-batches/{id}` | 见实现 | JSON | [receipt](../../backend/src/main/java/com/company/platform/intake/ScanGateway.java#L27) 设备读取最小回执，不能获取题名或正文。 |

## ServiceAdministrationController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/admin/operations/service-configurations/pdf-progress` | 见实现 | JSON | [pdfProgress](../../backend/src/main/java/com/company/platform/operations/ServiceAdministrationController.java#L21) 仅现任平台 IT 可读公盘预览总量，不返回其他部门的文件明细。 |
| GET | `/api/v1/admin/operations/service-configurations/deployment-agent.zip` | 见实现 | 二进制 | [agent](../../backend/src/main/java/com/company/platform/operations/ServiceAdministrationController.java#L26) 仅IT可下载公开安装脚本。包内不含当前数据库密码、路径或任何密钥。 |
| GET | `/api/v1/admin/operations/service-configurations/deployment` | 见实现 | JSON | [deployment](../../backend/src/main/java/com/company/platform/operations/ServiceAdministrationController.java#L38) |
| PUT | `/api/v1/admin/operations/service-configurations/deployment/{id}` | JSON | JSON | [configure](../../backend/src/main/java/com/company/platform/operations/ServiceAdministrationController.java#L39) |
| GET | `/api/v1/admin/operations/service-configurations` | 见实现 | JSON | [list](../../backend/src/main/java/com/company/platform/operations/ServiceAdministrationController.java#L43) |
| PUT | `/api/v1/admin/operations/service-configurations/{id}` | JSON | JSON | [save](../../backend/src/main/java/com/company/platform/operations/ServiceAdministrationController.java#L44) |
| POST | `/api/v1/admin/operations/service-configurations/check` | 见实现 | JSON | [check](../../backend/src/main/java/com/company/platform/operations/ServiceAdministrationController.java#L48) |

## SlotReadiness

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/_ims/ready` | 见实现 | 页面 / 文本 | [ready](../../backend/src/main/java/com/company/platform/SlotRuntime.java#L138) |

## TechnicalLibraryController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/technical-library/articles` | 查询 topic, q, page, pageSize | JSON | [catalog](../../backend/src/main/java/com/company/platform/technical/TechnicalLibraryController.java#L25) 登录员工按专题和关键字浏览已审核文章。分页上限由公共内容查询统一处理。 |
| GET | `/api/v1/technical-library/articles/{id}` | 见实现 | JSON | [article](../../backend/src/main/java/com/company/platform/technical/TechnicalLibraryController.java#L34) 未公开、已下架或不是文章的编号统一返回不可见。 |
| GET | `/api/v1/technical-library/popular` | 见实现 | JSON | [popular](../../backend/src/main/java/com/company/platform/technical/TechnicalLibraryController.java#L40) 登录员工首页的热门文章，按公开互动人数排序，不公开参与人的身份。 |
| GET | `/api/v1/technical-library/topics` | 见实现 | JSON | [topics](../../backend/src/main/java/com/company/platform/technical/TechnicalLibraryController.java#L44) 专题目录只统计公开快照。 |
| POST | `/api/v1/technical-library/import` | 查询 format、字节流 | JSON | [importArticle](../../backend/src/main/java/com/company/platform/technical/TechnicalLibraryController.java#L48) 预览本地文档的转换结果，保存工作稿时才写入本人的账号。 |
| GET | `/api/v1/technical-library/mine` | 查询 page | JSON | [mine](../../backend/src/main/java/com/company/platform/technical/TechnicalLibraryController.java#L54) 私稿目录和版本仅对作者可见。 |
| GET | `/api/v1/community/blogs/mine` | 查询 page | JSON | [mine](../../backend/src/main/java/com/company/platform/technical/TechnicalLibraryController.java#L54) 私稿目录和版本仅对作者可见。 |
| GET | `/api/v1/technical-library/articles/{id}/draft` | 见实现 | JSON | [draft](../../backend/src/main/java/com/company/platform/technical/TechnicalLibraryController.java#L59) |
| GET | `/api/v1/community/blogs/{id}/draft` | 见实现 | JSON | [draft](../../backend/src/main/java/com/company/platform/technical/TechnicalLibraryController.java#L59) |
| PUT | `/api/v1/technical-library/articles/{id}/draft` | JSON | JSON | [save](../../backend/src/main/java/com/company/platform/technical/TechnicalLibraryController.java#L65) 本人保存或送审。写入冲突、敏感词拒绝和无权访问均保留原有版本。 |
| PUT | `/api/v1/community/blogs/{id}/draft` | JSON | JSON | [save](../../backend/src/main/java/com/company/platform/technical/TechnicalLibraryController.java#L65) 本人保存或送审。写入冲突、敏感词拒绝和无权访问均保留原有版本。 |

## UploadController

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| POST | `/api/v1/storage/upload-sessions` | JSON | JSON | [create](../../backend/src/main/java/com/company/platform/storage/UploadController.java#L17) 创建上传会话。需要本人会话、领域上传授权和实时写保护。 |
| GET | `/api/v1/drive/uploads/progress` | 查询 uploads | JSON | [progress](../../backend/src/main/java/com/company/platform/storage/UploadController.java#L20) 批量上传合并查询进度，其他人的任务和已撤权的任务不返回。 |
| GET | `/api/v1/drive/uploads/pending` | 查询 page | JSON | [pending](../../backend/src/main/java/com/company/platform/storage/UploadController.java#L25) 公盘待办仅返回当前员工仍可续办的上传记录。 |
| GET | `/api/v1/storage/upload-sessions/{uploadId}` | 见实现 | JSON | [get](../../backend/src/main/java/com/company/platform/storage/UploadController.java#L30) 读取本人会话和已收分片序号。不能读取内部路径或原件。 |
| PUT | `/api/v1/storage/upload-sessions/{uploadId}/parts/{partNo}` | 请求流 | JSON | [part](../../backend/src/main/java/com/company/platform/storage/UploadController.java#L33) 接收一片 octet-stream。校验长度、范围和内容摘要，拒绝超过固定上限。 |
| POST | `/api/v1/storage/upload-sessions/{uploadId}/complete` | JSON | JSON | [complete](../../backend/src/main/java/com/company/platform/storage/UploadController.java#L38) 完成接收并受理异步处理。202 只表示任务已登记。 |
| DELETE | `/api/v1/storage/upload-sessions/{uploadId}` | 见实现 | JSON | [cancel](../../backend/src/main/java/com/company/platform/storage/UploadController.java#L41) 取消尚未提交的本人上传，不删除正式对象或历史。 |
| GET | `/api/v1/jobs/{jobId}` | 见实现 | JSON | [job](../../backend/src/main/java/com/company/platform/storage/UploadController.java#L44) 查询本人后台任务，重查当前业务授权，不暴露内部处理地址。 |
| POST | `/api/v1/jobs/{jobId}/retry` | 见实现 | JSON | [retry](../../backend/src/main/java/com/company/platform/storage/UploadController.java#L47) 仅本人、仍有原目录上传权且保护正常时重试检测技术失败，不放行可疑对象。 |

## VehiclePeople

| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/office/vehicle-team` | 见实现 | JSON | [team](../../backend/src/main/java/com/company/platform/VehiclePeople.java#L37) 车辆账号只读本人职责。派车岗额外获得驾驶员名单，管理者可查看三项完整配置。 |
| GET | `/api/v1/office/vehicle-team/candidates` | 查询 keyword | JSON | [candidates](../../backend/src/main/java/com/company/platform/VehiclePeople.java#L57) 仅车辆管理员按姓名工号查询有效车辆账号，每次返回前 30 个精简结果。 |
| PUT | `/api/v1/office/vehicle-team` | JSON | JSON | [save](../../backend/src/main/java/com/company/platform/VehiclePeople.java#L69) 只允许车辆管理员提交版本和三类人员。并发变更拒绝覆盖。需先补任再撤掉未完节点最后一人。 |
