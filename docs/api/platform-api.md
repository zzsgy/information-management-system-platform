# 信息管理系统平台接口设计与联调说明

更新于 2026-12-29。适用范围为 [PlatformApplication](../../backend/src/main/java/com/company/platform/PlatformApplication.java) 启动的后端及 [web/src/platform](../../web/src/platform) 页面。本文按办理顺序说明要调用哪些接口、谁能操作、成功后如何判断下一步。查具体路径、输入、输出及实现位置，请打开[全量接口清单](platform-endpoints.md)。

## 1. 接口范围

| 入口 | 条数 | 谁在用 |
| --- | ---: | --- |
| `/api/v1/` | 503 | 平台页面、桌面待办等客户端。下文业务路径均省略这个前缀 |
| `/internal/archive/` | 6 | 扫描端查询批次、上传分片、完成上传和提交回执，使用扫描服务的独立认证 |
| `/integrations/onlyoffice/` | 4 | 文档服务获取公盘、档案或转换源文件，以及回传保存结果。按编辑或转换会话校验 |
| `/` 和 `/_ims/ready` | 2 | 首页转发到 `/platform.html`。就绪检查用于部署切换，未就绪时返回 503 |

47 个控制器共 515 条映射，按 HTTP 方法与路径模板的组合统计。一个方法支持两个地址时各计一次。带正则的路径变量算一条模板。独立档案应用、静态资源和框架自动处理的 HEAD、OPTIONS 不在统计内。接口清单按代码版本生成，现场实例可能处于更早版本。

## 2. 通用调用约定

[浏览器请求封装](../../web/src/platform/api.ts) 负责补路径前缀、处理登录状态和提取错误。后端在 [HttpBoundary](../../backend/src/main/java/com/company/platform/HttpBoundary.java) 统一检查请求来源、正文长度、会话及防伪标识，再由各业务服务检查角色、资源范围和当前进度。

1. 登录使用 `POST /auth/login`，浏览器保管 `IMS_SESSION` 安全 Cookie。刷新页面用 `GET /auth/me` 恢复本人资料、权限和 `csrfToken`。首次设密期间只开放本人资料、`PUT /auth/initial-password` 和退出。修改密码后重新登录。
2. 同源调用。普通写入携带 `X-CSRF-Token`。登录、找回密码两步使用单独的未登录入口。`POST /desktop/todo-reminders` 使用桌面专用凭据。用户主动读取数据时，带 `X-User-Activity: 1` 和有效防伪标识才更新活跃时间。大屏轮询不应伪造人工活动。
3. 通常发送 `application/json`。下载、图片、预览页看返回的内容类型与文件名。上传分片及原始文档导入直接发送字节，不能按 JSON 解码。请求应提供确定的正文长度。
4. 退出用 `POST /auth/logout`。遇到 `SESSION_INVALID` 或 `SECURITY_VERSION_REVOKED`，清掉旧的登录资料和权限缓存。日志保留请求编号，避开口令、会话标识、验证令牌和文件正文。

| 字段 | 使用方法 |
| --- | --- |
| `X-Request-Id` | 每次 HTTP 请求一个追踪编号。排障以响应中的请求编号为准 |
| `X-Operation-Id` | 要求操作号的写接口使用 UUID。同一提交网络超时后保留原操作号与正文重试，内容或目标改变时换新号 |
| `X-Expected-Version` | 接口要求时传入读取到的当前版本。生产等接口在正文中传 `version` 或 `productVersion`，以对应业务约定为准 |
| `X-Reauth-Token` | 敏感操作先用 `POST /auth/reauthentications` 获取 `verificationToken`。管理操作由前端 `mutate` 传 `password`、`purpose=MANAGE`、`objectIds` 和 `scopeItems`，后者指定对象类型、ID 及动作。令牌只用于对应操作 |

标准 JSON 响应由 [ApiController.envelope](../../backend/src/main/java/com/company/platform/ApiController.java) 生成。以下为示意，省略具体记录。

```json
{
  "code": "OK",
  "message": "操作成功",
  "data": { "items": [], "page": 1, "pageSize": 20, "total": 0, "hasNext": false },
  "requestId": "65d7a9eb-eaa9-4b3a-9ebe-f56df029f11d",
  "timestamp": "2026-12-14T00:00:00Z"
}
```

读取成功后按接口解析 `data`。201 表示记录已创建，202 常表示已接收任务，还要继续查询。任务可能在 HTTP 成功响应内返回 `errorCode`、`errorMessage` 和请求编号。代理故障也可能只返回 HTML，保留响应头和请求编号便于定位。

| 常见现象 | 客户端处理 |
| --- | --- |
| 400 参数错误或请求体异常 | 对照清单检查方法、路径、字段、枚举和正文长度。修正后再提交 |
| 401 会话无效 | 重新登录后再读权限和目标记录 |
| 403 权限不足或 `CSRF_INVALID` | 防伪标识失效时刷新。权限问题核查账号角色、负责岗位、目录和具体文件 |
| 404 找不到记录 | 先返回有权查看的列表核对对象是否仍可用 |
| 409 版本或状态冲突 | 重读目标与最新进度，保留尚未提交的输入并人工核对，避免覆盖他人变更 |
| 503 服务暂不可用 | 核对就绪状态、服务可用性和相关依赖。写操作先核实执行结果再决定是否重试 |

### 正文大小

下表是请求进入平台时的上限。反向代理、内容格式、上传用途和业务校验可能进一步限制。Base64 包装后要计入 JSON 和编码开销。

| 场景 | 单次请求上限 |
| --- | ---: |
| 默认写请求 | 64 KiB |
| 通用导入批次 `POST /imports/batches` | 512 KiB |
| 会议回复 | 1 MiB |
| 社区带图发帖、自定义表情 | 3 MiB |
| 员工工作簿预检与建批、会议工作簿导入 | 6 MiB |
| 存储上传分片 | 8 MiB |
| 反馈及回复、公告、会议材料 | 9 MiB |
| 文库文档导入、会议纪要 | 16 MiB |
| 博客或技术文章工作稿 | 20 MiB |
| 周总结原始工作簿 | 50 MiB |

## 3. 企业公盘

### 找资料、确定能做什么

[公盘页面](../../web/src/platform/Drive.vue) 分别请求 `GET /drive/folders` 和 `GET /drive/documents`。目录层级参数为 `parentId`，文件目录参数为 `folderId`。两者的 `space` 取 `ALL`、`OWN_INTERNAL`、`COMPANY_SHARED` 或 `OTHER_DEPARTMENT_SHARED`。查看其他部门共享时可传 `departmentId`，可见范围仍按本人授权过滤。

目录支持 `zone`，默认每页 100 项，上限 200。文件支持 `keyword`、`fileType`、`uploader`、`folderName`、`uploadedFrom`、`uploadedTo`，默认每页 20 项，上限 100。列表按 `items`、`page`、`pageSize`、`total`、`hasNext` 读取。切换目录或筛选条件时回到第一页。

- 当前目录能否上传、授权分别看 `folderCanUpload` 和 `folderCanGrant`。子目录上的 `canManage` 和 `canUpload` 只说明该行对象的能力。
- `GET /drive/documents/{id}` 的 `actions` 与 `canGrant` 决定文件操作和授权入口。单文件可见时不要在客户端补出无权查看的父目录。
- 平台角色、公盘管理范围、文件实际动作分开判断。单凭 IT 管理员身份无法推导所有文件的写权限。

### 管理员设置范围，部门负责人安排人员

对照 [DriveManagement.vue](../../web/src/platform/DriveManagement.vue) 和 [DriveAccessController](../../backend/src/main/java/com/company/platform/storage/DriveAccessController.java) 操作。

| 办理步骤 | 接口与关键字段 | 如何判断结果 |
| --- | --- | --- |
| 选目录和人员 | `GET /drive/access-options?folderId=…&keyword=…` | `people` 按姓名或工号查在职账号，排除本人，最多 50 人。IT 还可核对 `managers` 中的 `hasRole`、`currentDelegation` 与 `managerRoleId`。定位某目录时优先看该目录的结果，全局委派列表只返回最多 200 条 |
| 创建目录 | `POST /drive/folders` 传 `name`、`zone`、`departmentId`，子目录带 `parentId` | 顶层由 IT 按部门和区域建立。子目录需要相应管理权限 |
| 指定负责人能分配的动作 | `POST /admin/drive/delegations` 传 `departmentId, folderId, roleId, allowedActions, reason` | 使用有效部门顶层目录和部门负责人角色。核对该部门实际负责人是否已具有对应角色 |
| 查看已有设置 | `GET /drive/resource-grants?resourceType=FOLDER&resourceId=…`，单文件使用 `DOCUMENT` | 可加 `subjectId` 按员工筛选，在可见范围内先筛选再取最近 100 条，`hasNext` 表示还有记录。`delegationActive` 仅说明原目录委托是否有效。原委托失效时个人允许随之失效，明确禁止仍保留。这一列表无法单独反映默认权限与继承后的最终结果 |
| 给员工设置权限 | `POST /drive/resource-grants` 传 `subjectId, resourceType, resourceId, action, effect, delegationId, reason` | 一条请求处理一项动作，`effect` 为 `ALLOW` 或 `DENY`。不能给自己设置。`UPLOAD` 对应目录，`EDIT` 对应文件且受协作条件限制 |
| 撤销 | `DELETE /drive/resource-grants/{id}` 或 `DELETE /admin/drive/delegations/{id}` | 传设置记录自身的 ID 和当前版本。刷新目录、文件和账号权限。撤销一项设置后，默认共享或其他来源仍可能保留访问权 |

管理再验证范围如下。建立目录和委派用 `DRIVE_COLLECTION`，集合 ID 为 `00000000-0000-0000-0000-000000000001`，动作分别为 `CREATE_FOLDER` 和 `CREATE_DELEGATION`。建立授权用 `FOLDER` 和 `CREATE_GRANT`，即便给单文件授权，验证对象也是所在目录，正文目标仍填文件 ID。撤销用 `DRIVE_GRANT / REVOKE_GRANT` 或 `DRIVE_DELEGATION / REVOKE_DELEGATION`。

### 上传、处理、发布

[上传实现](../../web/src/platform/driveUpload.ts) 将单文件上限与每次传输大小分开。公盘单文件上限为 5 GiB，具体类型仍受校验。新文件按下列顺序处理。

1. `POST /storage/upload-sessions` 传 `module=DRIVE`、`purpose=DRIVE_FILE`、目标目录 `businessContextId`、`originalName`、`expectedSize`、`expectedSha256` 和 `expectedMediaType=application/octet-stream`。批量上传为每份文件建立会话。本部门内部上传文件夹可加 `relativeFolder`，例如 `年度协议/一月`。只传目录部分，使用正斜杠分隔。发布时仍传最初选择的目标目录 ID，服务器按会话记录在该目录下补齐子目录。新版本改用 `DRIVE_VERSION` 和原文档 ID，不传相对目录。
2. 读取 `uploadId, partSize, receivedParts`。每个分片用服务端给出的大小，编号从 1 开始。网页同时最多传两片，使用 `PUT /storage/upload-sessions/{uploadId}/parts/{partNo}`，发送字节、`Content-Range` 和 `X-Content-SHA256`。续传先查 `GET /drive/uploads/pending` 和上传会话，核对原文件摘要，跳过已收到的分片。
3. `POST /storage/upload-sessions/{uploadId}/complete` 返回任务号。收到回执后即可传下一份。公盘新文件用 `GET /drive/uploads/progress?uploads=…` 查询进度，参数为逗号分隔的上传会话 UUID，每组最多 100 份，只返回本人当前有权限的任务。单个任务也可以按 `GET /jobs/{jobId}` 查询。进度达到 100% 只说明数据已传完。待处理任务出现 `SERVICE_IDENTITY_SCOPE_MISMATCH` 时，由 IT 核对检测身份的部门范围和 `FILE_CHECK` 操作，员工保留原上传记录。
4. 任务 `SUCCEEDED` 后，`POST /drive/documents` 传 `folderId, uploadSessionId, name`，以上传 ID 作为该次发布操作号。新增版本走 `POST /drive/documents/{id}/versions`。发布成功后刷新文件与版本列表。

IT 在 `GET /admin/operations/service-configurations` 的 `departments[].pendingDriveChecks` 查看各启用部门因服务授权问题等待检测的公盘文件数。新文件按目标目录所属部门统计，新版本按原发布部门统计。`items[].fileCheckAllowed` 表示绑定身份是否包含文件检测操作。保存有效的公盘检测授权后，已覆盖部门的相关任务重新排队，仍需通过检测和发布校验。

待处理列表的 `folderName, departmentName, zone, documentName` 均可为空。无目录查看权时隐藏位置信息。新文件发布遇到同名冲突（409，`DUPLICATE_RECORD`），保留原 `folderId`、`uploadSessionId` 及操作号，只改文件主名重新提交。已经成功的发布不能用同一操作号改名重放。

文件列表的 `canDownload` 表示当前能否勾选下载。批量下载先请求 `GET /drive/downloads/batch/check?versions=…`，成功后用相同参数请求 `GET /drive/downloads/batch?versions=…`。传 1 至 50 个不同的当前版本 UUID，以逗号分隔。两个接口都会检查权限、版本和最近十分钟的下载量。权限或版本变化返回 403，超出额度返回 429。服务端逐份交付并审计，ZIP 内不含目录路径，同名文件按勾选顺序加序号。

文件预览从 `POST /drive/documents/{id}/previews` 建立会话，再按预览 ID 查询状态和分页内容。在线编辑走 `POST /drive/documents/{id}/edit-sessions`，出现待确认保存结果时查 `GET /drive/save-receipts`。文件与目录回收列表分别是 `GET /drive/recycle`、`GET /drive/recycle/folders`。恢复与永久删除是不同请求，操作前核对目标类型及 ID。

公盘 PDF 已有首页时，创建预览可直接返回 `SUCCEEDED` 和本人 `previewId`。若响应包含 `preparingPreviewId`，客户端可在轮询任务的同时请求该会话的 `pages/1`。交付前要求会话已就绪且当前用户仍有查看权。收到 `PREVIEW_NOT_READY` 时，等待任务成功再正常取页。

`GET /drive/documents/{id}/previews/{previewId}/pages/{number}` 支持 `quality=normal|quick|thumb|hd`。默认返回标准 PNG，快速页和缩略图优先返回 JPEG，已有标准页但缺少小图时返回 PNG。缩略图缺页时返回 `PREVIEW_NOT_READY`。高清页由隔离处理程序按需生成。原件阅读仅向有下载权的用户提供入口，使用带版本号的下载接口和 HTTP Range。

平台 IT 可通过 `GET /admin/operations/service-configurations/pdf-progress` 查看当前版本总量、完成量、页数、字节数、运行任务、等待重试数量和错误码。开关 `platform.reading.prebuild` 属于 `READING` 配置组，默认启用，沿用部署配置的保存授权和重新验证。

公盘页图成功响应通过 `Server-Timing` 返回毫秒耗时。`access` 表示用户和文档核验，`verify` 表示原件校验，`render` 表示生成页面，复用页图时显示 `cached`，`delivery` 表示交付复核与回执。服务端处理达到 2 秒会按请求编号记录分段耗时，不含正文和路径。阅读器对等待达到 2 秒的当前 PDF 页在底部显示实际等待、接收和显示时间，浏览器能读取分段时一并标明其中较慢的服务端步骤。

## 4. 生产中心、经营大屏与岗位办理

从 V128 起，平台 IT 只读查看 B33 与 B15。生产权限仅含 `PLATFORM.PRODUCTION_VIEW`、`PLATFORM.PRODUCTION_LEADER_VIEW`。IT 目录查询不返回供指派的人员列表，预警规则接口返回 `canManage=false`、`canHandle=false`。即使兼任业务角色，IT 账号调用生产写入接口仍返回 403。业务岗位的车间范围和写入条件保持不变。

[生产前端数据类型](../../web/src/platform/productionApi.ts) 对应 [Production](../../backend/src/main/java/com/company/platform/production/Production.java) 和 [ProductionWork](../../backend/src/main/java/com/company/platform/production/ProductionWork.java)。ProductionController 有 65 条映射。写操作带 `X-Operation-Id`，服务端同时核验查看权限与具体动作。

| 用途 | 接口及权限 | 输入与读回结果 |
| --- | --- | --- |
| 总览与批次详情 | `GET /production/overview`、`GET /production/batches/{id}`，需 `PLATFORM.PRODUCTION_VIEW` | 按 `canManage, canRegister, canSubmit` 控制入口。详情核对岗位、交接、单据和异常处理记录。批次与报警分别识别 `isSample`、`sampleAlarm` |
| 大屏统计 | `GET /production/board-insights` | `days` 提供日期、批次和开工入库标记，`events` 为流转记录，`entered` 记录进入时间。以批次 ID 关联总览，切换筛选时同步更新图表 |
| 生产监控趋势 | `GET /production/leader/rules`、`GET /production/leader/trends` | `ids` 选择同产品工艺版本、同工序、同项目和单位的子项，`limit` 取 1 到 30 批，`source` 可选 `ALL`、`ONLINE` 或 `HISTORY`，支持按批次日期及截止批次筛选。详见[生产监控大屏](../production-monitor-trends.md) |
| 批次追溯与历史参考 | `GET /production/leader/batches/{id}/trace`、`GET /production/leader/batches/{id}/references` | 按批次和授权车间查看工艺执行、原始读数、修订及预警处理。参考值与趋势共用取样规则，只取之前最近 5 批有效值。详见[工艺标准、管理预警和历史参考](../production-monitor-trends.md) |
| 产品目录与工艺 | `GET /production/catalog`、`GET /production/routes/{code}/steps` | 总览中的 `canEditProducts` 表示可维护产品，目录按每个产品返回 `canEdit`。登记岗可查负责人当前的 `ownerAccess`。按指定工艺版本读取工序、详细步骤、记录表和请验点 |
| 产品草稿 | `GET /production/product-drafts`、`POST /production/product-drafts`、`POST /production/product-drafts/{id}/discard` | 登记岗新建，负责人可续编自己负责的产品或指派给自己的新产品草稿。暂存已有产品带 `productId, version`，续存带 `draftId, draftVersion`，放弃传 `draftVersion`。暂存回执含 `id, version` |
| 启用产品 | `POST /production/products` 或 `PUT /production/products/{id}` | 登记岗或指定负责人提交 `name, specification, template, ownerId, steps`。规格选填，更新带 `version`。有草稿时带 `draftId, draftVersion`。同名或版本冲突返回 409。详见[工艺编排及版本规则](../production-product-recipes.md) |
| 建批 | `POST /production/batches`，需 `PLATFORM.PRODUCTION_MANAGE`，或 `PLATFORM.PRODUCTION_CREATE` 和本车间 ENTRY 授权 | `productId, productVersion, batchNo, quantity, unit, procedureNo, procedureVersion, recordNo, author, approver, reviewer`。`materials` 为 1 至 200 行，每行 `name, quantity, unit`。保存时固定生产路线和负责人，修改产品不会追改历史批次 |
| 工序与步骤 | `GET /production/batches/{id}/record-book`、`POST /production/batches/{id}/runs` | 新建批次详情的 `recipeVersion` 为建批时的工艺版本号。岗位按办理权限获取 `operations` 和 `forms`，工序结束后可查看 `elapsedMinutes` |
| 步骤填报与时长 | `POST /production/runs/{id}/readings`、`PUT /production/readings/{id}`、`POST /production/runs/{id}/finish` | 填报提交 `runVersion, measuredAt, values` 和 `operationCode` 或 `formId` 其中之一。服务端生成时长并在修订时间时重算。详见[生产步骤填报](../production-step-execution.md) |
| 岗位办理 | `POST /production/batches/{id}/jobs/{action}`，需 `PLATFORM.PRODUCTION_SUBMIT` 和对应职责 | 批次负责人用 `ASSIGN` 指定 `nodeKey, personId`。岗位用 `MATERIAL` 记录交接，`REPORT` 报异常，负责人用 `DECIDE` 处理 |
| 单据凭证 | `POST /production/batches/{id}/submissions` | `nodeKey, documentType, documentNo, result, note, uploadId`。上传会话使用 `PLATFORM / PRODUCTION_RECORD`。原件与识别文本分别从批次附件和附件的 `/text` 入口读取 |
| 推进及质检 | `PUT /production/batches/{id}/node`、`POST /production/batches/{id}/qc-confirm` | 前者传 `nodeKey, equipment, version`，后者传 `submissionId, version`。关联产品的批次校验办理岗位，质检核验 QC 负责人。旧批次采用管理权限路径。报告上传、QC 确认、QA 放行和实际入库分别核对 |
| 设备与报警 | `GET /production/equipment`、`POST /production/equipment`、`PUT /production/equipment/{id}`、`POST /production/alarms` 和 `POST /production/alarms/{id}/resolve` | 设备及报警维护需管理权限。报警包含车间、节点、设备、仪表、读数、限值、单位、方向，可关联批次。未关联批次时按设备展示，不按同名工序猜测归属。登记接口本身不能证明已接通中控 |

### 分次领料如何显示

`MATERIAL` 每次记录实际时间 `occurredAt` 和 `receivers`。时间传带时区的 ISO 8601 时间点，不早于上一条记录。`DISPATCH`、`READY`、`CHECK` 需要单据编号 `documentNo` 或本批节点已提交的 `evidenceId`。

| 动作 | 办理人 | 成功后的 `pickingState` |
| --- | --- | --- |
| `DISPATCH` | 指令岗位 | `DRAFT → SENT`，指令已发出 |
| `RECEIVE` | 仓库备料岗位 | `SENT → RECEIVED`，仓库已收单 |
| `READY` | 仓库备料岗位 | `RECEIVED → READY`，备料完成，等待交接 |
| `HANDOVER` | 仓库备料或生产领料岗位 | 从 `READY` 或 `PARTIAL` 办理。仍有余量时为 `PARTIAL`，全部交清为 `DELIVERED` |
| `CHECK` | 生产领料岗位 | 核对签字 `signed=true` 后转为 `CHECKED`。短收结案另有条件 |

一次交接可列多人。`givers` 和 `receivers` 填实际交接人，`slipPicker` 填单据所列领料人。负责人未到场或标明 `substitute=true` 时，`note` 说明代领人和情况。`lines` 的每行传 `materialId, lot, quantity`，其中数量只填本次交付量。

例如某项物料应交 100，上午交 40 时，中心与大屏都按 `PARTIAL` 体现仓库尚欠 60、生产已接收 40。下午再交 60 且其他物料均交清后，显示 `DELIVERED`，仍等生产签字。只看当前节点 `pick` 会漏掉仓库还有待交物料这一事实。

有差异时，岗位以 `REPORT` 提交 `nodeKey, description`，批次负责人根据 `openIssues` 用 `DECIDE` 提交 `issueId, decision, resolution`。选择“暂停跟进”时限制后续推进。“继续办理”保留处理记录。部分交接后确需短收结案时，备料或领料节点要有“继续办理”的决定，核对时另传 `acceptShort=true`、说明和签字确认。更新后重读批次、总览和统计，避免只改本地进度。

## 5. 会议和技术文库

### 会议

[MeetingController](../../backend/src/main/java/com/company/platform/meeting/MeetingController.java) 将会议安排、参会回复、材料、纪要和跟进事项分开处理。每次操作读取当前会议或事项，按组织人、参会人、事项责任人及审核职责显示入口。要求版本的请求用最新 `rowVersion` 构造 `X-Expected-Version`。

| 场景 | 操作顺序 |
| --- | --- |
| 创建和改期 | `GET /meetings/options`、`/meetings/people`、`/meetings/room-schedule` 选人和会议室。复用历史安排查 `/meetings/creation-sources` 或 `/meetings/latest-settings`。创建 `POST /meetings`，调整 `PUT /meetings/{id}`，重新读取会议及各人回复 |
| 参会与会中记录 | `POST /meetings/{id}/reply` 处理参会回复。`PUT` 同一会议下的 `/materials` 保存材料，`/live-notes` 和 `/live-decisions` 分别保存记录与决议。协调内容有独立的 `POST` 和 `PUT` 入口 |
| 纪要及事项 | `PUT /meetings/{id}/minutes` 和 `/minutes/decisions` 分别处理纪要和已发布决议。`GET /meetings/items/{id}` 用事项 ID，反馈、催办、审核分别 `POST` 到 `/feedback`、`/remind`、`/review` |
| 工作簿 | `GET /meetings/{id}/workbooks/{mode}` 下载，`POST /meetings/{id}/workbooks/import` 导入。周总结 `POST /meetings/{id}/workbooks/weekly-summary` 直接发送文件字节。单会与跨会未完成事项分别查 `/meetings/{id}/incomplete-export` 和 `/meetings/incomplete-export` |

### 技术文库

[TechnicalLibraryController](../../backend/src/main/java/com/company/platform/technical/TechnicalLibraryController.java) 将公开阅读与本人工作稿分开。[阅读页](../../web/src/platform/TechnicalLibrary.vue) 调用 `GET /technical-library/articles`，携带 `topic, q, page, pageSize`。专题、热门、文章详情分别取 `/technical-library/topics`、`/technical-library/popular`、`/technical-library/articles/{id}`。返回列表时保留搜索和页码。

- 导入文档先 `POST /technical-library/import?format=…`，`Content-Type` 用 `application/octet-stream`。返回转换预览，保存工作稿后才写入本人名下。
- 本人的稿件从 `GET /technical-library/mine` 查看。`GET` 或 `PUT /technical-library/articles/{id}/draft` 读写工作稿。`/community/blogs` 仍提供对应入口，避免对两个地址重复提交。
- 审核人从 `GET /admin/technical-library/content` 获取送审内容，以 `POST /admin/technical-library/content/{id}/review` 处理，需再验证、版本与操作号。工作稿、送审版本、公开文章各有插图读取地址，应使用对应版本返回的图片键。

## 6. 跨模块流程和系统设置

| 办理事项 | 接口及边界 |
| --- | --- |
| 组织、人事和角色 | `GET /admin/departments`、`/admin/users`、`/admin/roles` 分别查部门、账号和角色。转岗与离职分别读取用户下的 `/department-change-preview`、`/departure-preview`，核对影响后进入对应办理流程。平台、公盘、档案角色按所属模块区分 |
| 审批及凭据 | `GET /approvals/templates` 和 `/approvals/requests` 读模板及申请。办理某个步骤用 `PUT /approvals/requests/{id}/steps/{position}`。工作流待处理和进度另查 `GET /workflow/attention`、`/workflow/progress`，步骤证据用 `/workflow/steps/{id}/evidence`。步骤 ID、申请 ID 和证据提交 ID 各有用途 |
| 档案登记与电子清单 | `POST /archive/registration-checklist-preview` 预检，`GET /archive/boxes/{box}/checklist-items` 读取盒内清单。档案条目查 `GET /archive/records/{id}`，变更版本查其 `/revisions`。公盘文件权限不赋予档案借阅或导出权 |
| 借阅与发放 | 在线阅读走 `POST /archive/view-sessions` 再取页。下载、打印分别提交 `/archive/download-requests`、`/archive/print-requests`，根据申请状态读取对应内容。实物借阅按 `/archive/physical-loans/{id}` 追踪，申请归还与确认归还分两步 |
| 消息、任务和审计 | `GET /portal/business-notifications` 与 `/portal/notifications` 分别读取消息，标记已读不会改变业务结论。异步作业按 `/jobs/{jobId}` 跟踪，获准重试时使用 `POST /jobs/{jobId}/retry`。有权限的管理员可查 `/admin/audit-events` 和 `/admin/operations/service-health`，用请求编号定位问题 |

## 7. 更新与核对

在仓库根目录使用完整的 JDK 21。第一条命令更新清单，第二条只核对当前文件，内容不一致时返回失败。两条命令都不连接数据库，也不启动平台。

```powershell
java scripts/platform/GenerateApiIndex.java
java scripts/platform/GenerateApiIndex.java --check
```

[生成器](../../scripts/platform/GenerateApiIndex.java) 用 Java 语法树提取控制器声明中的方法、路径、参数和返回类型。本版使用生成器核对接口清单，上传进度、批量下载检查和 ZIP 下载已通过浏览器实际调用验证。该检查覆盖入口，未逐个发送业务请求。新增自定义组合注解、动态路由、扫描包或返回格式时，需重新与编译结果比对。业务服务中动态读取的字段、权限及状态条件仍需结合源码和页面联调检查。

建议每次升级后用独立测试数据走一次以下场景，保存请求编号、对象 ID、最终状态与失败信息。

1. 公盘同一用户先浏览、再获上传授权、上传续传、撤销，核对文件可见性与操作按钮。
2. 生产同一批次分两次交接，模拟代领和数量差异，核对生产中心、待办与大屏。
3. 会议改期后检查原回复和新邀请，导出再导入含多行内容的工作簿。
4. 文库导入后分别以作者、审核人和读者检查正文与插图，再核对下架后的可见性。
5. 档案与公盘使用同一名员工，分别验证两套权限。并发更新同一记录，确认旧版本无法覆盖新的决定。
