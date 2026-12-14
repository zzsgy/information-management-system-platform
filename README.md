# 信息管理系统平台

员工从工作台进入企业公盘、档案管理、生产中心、会议预约、技术文库、百林社区和审批中心。待办、消息、通知公告和意见反馈集中在工作台。获授权人员从「系统设置」维护组织与角色、业务配置、运维和审计。

本仓库保留两套可独立构建的 Java 应用。开发、测试和发布统一平台时使用 `scripts/platform/`。根目录下的文档入口见[系统文档总索引](docs/README.md)。

## 先找对应资料

| 要做的事 | 阅读入口 |
| --- | --- |
| 核对功能、岗位和验收要求 | [业务需求说明书](docs/design/platform-requirements.md) |
| 了解系统组成和数据流 | [总体架构](docs/design/platform-architecture.md) · [数据库设计](docs/design/platform-database.md) · [结构清单](docs/design/platform-schema.md) |
| 查阅模块设计和现行规则 | [企业公盘](docs/design/platform-drive.md) · [档案管理](docs/design/platform-archive.md) · [生产设备配置](docs/production-equipment.md) · [社区与文库](docs/community-forum.md) |
| 查阅可交付版本 | [规格说明和设计文档](docs/specifications/README.md) |
| 构建和上线 | [平台构建与发布](docs/web-deployment.md) · [部署与运维架构](docs/design/platform-operations.md) · [日常预览](docs/platform-local-background-start.md) |
| 配置服务或处理故障 | [服务配置](docs/service-configuration.md) · [故障诊断](docs/error-diagnostics.md) · [备份与恢复](docs/deployment-backup-restore/备份恢复操作说明.md) |

## 统一平台的源码和产物

| 内容 | 路径与用途 |
| --- | --- |
| 网页 | [web/src/platform](web/src/platform) 使用 Vue 3 和 TypeScript。平台构建生成 `web/dist-platform/platform.html` |
| 后端 | [com.company.platform](backend/src/main/java/com/company/platform) 使用 Java 21、Spring Boot 和 JDBC。入口为 `PlatformApplication` |
| 数据库 | [db/platform](backend/src/main/resources/db/platform) 保存 PostgreSQL 的 Flyway 迁移。当前源码至 V110，实际部署版本以目标环境记录为准 |
| 运行参数 | [platform.yml](backend/src/main/resources/platform.yml) 给出缺省值。数据库、私钥、证书和实例目录按环境独立维护 |
| 应用包 | [backend/pom.xml](backend/pom.xml) 的 `platform` 配置将平台网页和服务打入 `backend/target-platform/archive-service-0.1.0.jar` |
| 文件阅读 | [PDF 工作器](processing/pdf-renderer) 独立构建为 `processing/pdf-renderer/target/pdf-page-worker-0.1.0.jar`。实际阅读能力还取决于服务配置 |

## 在 Windows 上首次运行独立开发环境

以下命令仅用于全新的本机隔离环境。已有实例按下节启动。正式平台使用[专用发布流程](docs/web-deployment.md)。

1. 准备 PowerShell 7、JDK 21、Maven、Node.js、npm、Windows .NET Framework 4.8 编译器和 PostgreSQL 工具。将 `JAVA_HOME` 指向 JDK。请从仓库根目录打开 PowerShell 7。
2. [构建脚本](scripts/platform/build.ps1)按锁文件安装网页依赖，运行前端测试和平台构建，编译 Windows 待办助手，执行 Maven 平台验证，再单独构建 PDF 工作器。检查测试日志中的跳过项，构建成功只说明本次构建所覆盖的检查通过。

```powershell
.\scripts\platform\build.ps1
```

3. 将示例中的 PostgreSQL 工具目录替换为本机实际位置。`-Root` 选择一个尚不存在、路径仅含英文等 ASCII 字符的绝对目录。脚本创建并启动本机 PostgreSQL 集群，生成独立数据库、开发证书和私有启动文件。端口占用时，通过 `-DatabasePort` 和 `-ApplicationPort` 指定空闲端口。

```powershell
.\scripts\platform\create-local-environment.ps1 -Root D:\ims-local -PostgresBin D:\PostgreSQL\pgsql16\bin
.\scripts\platform\start.ps1 -ConfigPath D:\ims-local\platform.private.json
```

4. 按默认配置访问 `https://127.0.0.1:18443/platform.html`，数据库监听本机 55437。首次启动执行迁移并初始化账号。全新环境管理员工号为 `admin`，初始凭据见本人受限目录中的 `platform.private.json` 的 `IMS_PLATFORM_ADMIN_PASSWORD`。本机初始化凭据仅限回环访问。首次登录后及时修改密码，已有账号仍沿用数据库中的凭据。
5. 确认网页能登录并打开工作台。检查授予的入口和数据来源。V108 引入十批生产试用数据及模拟报警，试用记录应与实际生产记录区分。涉及真实文件的上传、转换、阅读和备份还需核对[运行服务配置](docs/service-configuration.md)。

## 再次启动、测试与部署

- **已有本机实例**。先确认原数据库实例已经启动，沿用原运行目录和 `platform.private.json` 执行 [start.ps1](scripts/platform/start.ps1)。Ctrl+C 停止该终端启动的 Java 应用，数据库由独立进程运行。需要测试新代码时先重新构建。
- **日常预览**。已由 Windows 计划任务托管的预览使用专用运行目录及批准的数据库目标版本。按[预览说明](docs/platform-local-background-start.md)核对，避免重复初始化。
- **自动化验收**。浏览器用例和多项数据库回归会写入测试数据。按[验收入口](docs/design/platform-operations.md)准备专用测试库及目录。测试配置、证书、业务库、上传附件、备份和测试产物保存在仓库之外。
- **现有部署机**。发布脚本从 `zzsgy/information-management-system-platform` 的 `main` 获取代码。发布前核对当前生效版本、目标迁移、验收回执和恢复能力。构建通过与业务已经切换是两个独立结果。新增迁移不满足滚动条件时另行安排维护窗口。

## 独立档案工作台与历史实现

以下资料供维护独立档案程序或追溯早期设计使用。统一平台中的档案业务见[现行档案架构](docs/design/platform-archive.md)。两套 Java 应用使用不同的网页入口、启动类、数据目录和配置项，构建产物文件名相同，取包时先核对所在目录。

| 独立档案工作台 | 对应实现 |
| --- | --- |
| 网页与后端 | Vue 3、TypeScript、Element Plus，Java 21 和 Spring Boot，默认启动类 `com.company.ims.ArchiveApplication` |
| 构建 | Windows 使用 `./scripts/java/build.ps1`，Linux 使用 `bash scripts/java/build.sh`。默认网页目录为 `web/dist`，应用包为 `backend/target/archive-service-0.1.0.jar` |
| 初始化与访问 | 按[独立档案部署与恢复](docs/java-deployment.md)准备独立库、附件目录及显式提供的初始密码。默认访问 `http://服务器地址:8000/`。单独开发该网页可在 `web` 目录运行 `npm run dev` |
| 初期建设范围 | 从空库起步，未迁移旧 Python 数据。当时的设计边界、兼容接口和后续计划见[独立档案架构](docs/design/java-archive-architecture.md) |
| 验收记录 | [Java 重构](docs/java-refactor-validation.md) · [独立 Web 改造](docs/web-validation.md) · [旧客户端适配](docs/client-java-adaptation.md) |

`client/`、`server/` 和 `installer/` 保留早期 PySide6 客户端、Python 服务和安装器作历史对照。维护前后端代码时，沿用仓库的中文注释和验证说明约定，依赖版本以构建清单及锁文件为准。

### 平台档案能力的历次交付

以下文档保留不同阶段的功能和验证范围。借阅、归档、实物占用与交接按当前版本及原单据保存的流程核对。

- [管理配置与电子借阅](docs/platform-borrow-lifecycle.md)、[受批下载和打印](docs/platform-approved-exports.md)、[纸质档案借还](docs/platform-physical-loans.md)。
- [通知投递与恢复演练](docs/platform-operations-rehearsal.md)、[目录更正与保管](docs/platform-catalog-maintenance.md)、[凭据与人员交接](docs/platform-evidence-personnel.md)。
- [批量导入与扫描作业](docs/platform-imports-scanning.md)和[专项验收记录](docs/platform-imports-scanning-validation.md)。
