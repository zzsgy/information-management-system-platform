# 统一信息管理平台的构建与发布

适用于 `web/src/platform` 和 `com.company.platform`。部署机上的固定入口、开发机的独立启动和日常预览使用不同的配置。先按下表找到所处环境，再执行相应步骤。

| 使用场景 | 启动入口 | 检查位置 |
|---|---|---|
| 现有 Windows 部署机 | 主机上的 `Update-IMSPlatform.ps1` | 固定 HTTPS 入口 5200、发布回执、当前槽 |
| 开发机独立实例 | `scripts/platform/start.ps1` | 私有配置指定的地址、端口、数据库及目录 |
| 本机日常预览 | [用户任务计划](platform-local-background-start.md) | 当前预览指针、任务状态、预览专用库 |
| 自动化写入测试 | 隔离数据库与临时文件目录 | [验证范围和验收入口](design/platform-operations.md) |

## 构建平台包

在仓库根目录运行。准备 JDK 21、Maven、Node.js、npm 和 Windows 的 .NET Framework 编译器。构建脚本会按锁文件重装网页依赖并重新生成构建目录。

```powershell
.\scripts\platform\build.ps1
```

1. 依次执行 `npm ci`、`npm test`、`npm run build:platform`。网页入口是 `web/dist-platform/platform.html`。
2. 构建 Windows 待办助手，执行 Maven 的 `-Pplatform clean verify`。平台包为 `backend/target-platform/archive-service-0.1.0.jar`，内含网页和待办助手下载资源。Maven 日志中的跳过项要单独检查。
3. PDF 预览程序独立于平台主包。将 `processing/pdf-renderer/target/pdf-page-worker-0.1.0.jar` 和同级的 `lib/` 完整放入服务器的新目录，确认服务账号可读。只替换平台主包不会更新另外配置的 PDF 预览程序。按[阅读与导出配置](service-configuration.md#更新-pdf-预览程序)切换和验收。

开发机已有独立数据库、私有配置和证书后，在设置好 `JAVA_HOME` 的 PowerShell 7 终端启动。示例路径需改为该实例的实际配置文件。

```powershell
pwsh -NoProfile -File scripts/platform/start.ps1 -ConfigPath D:\private\platform.private.json
```

启动脚本限定 `IMS_PLATFORM_*` 配置，并要求 `IMS_PLATFORM_ISOLATED=true`。按实际配置访问网页，默认地址为 `https://127.0.0.1:18443/platform.html`。检查连接的库与原件目录，再登录测试。

## 192.168.20.222 单机蓝绿发布

员工入口为 `https://192.168.20.222:5200`。宿主机管理员沿用同一条命令。

```powershell
& 'E:\XinxiGuanliXitong\updates\Update-IMSPlatform.ps1'
```

这套脚本面向已安装 NSSM 服务 `IMS-Platform` 的主机。部署源固定为 `zzsgy/information-management-system-platform` 的 `main`，工作目录为 `E:\XinxiGuanliXitong\updates\platform-git-source`。使用管理员终端，避免带入 `IMS_PLATFORM_DB_URL`、`IMS_TEST_DB_URL`、`SPRING_DATASOURCE_URL` 等数据库覆盖项。先执行 `-CheckOnly` 检查环境，再执行 `-BuildOnly` 拉取构建和验收，确认结果后不带参数运行正式切换。

首次切换到蓝绿入口在维护窗口进行。先将已发布版本的同名部署脚本更新到上述路径，并确认主机有同时运行两套 Java 应用及数据库连接池的余量。脚本先完成构建、核对数据库迁移、检查本机 15201 和 15202 端口并试读原 HTTPS 证书，再短暂停止服务，让同一 NSSM 服务托管固定 HTTPS 入口。接管失败会恢复原 Java 启动参数并复查服务。`-BuildOnly` 可单独构建，`-CheckOnly` 可核对当前服务和 Git 访问。

发布和 `-BuildOnly` 会核对同一提交的会议、档案 HTTP、文件上传、门户和工作日历回归，记录各套件的执行数、跳过数，以及隔离库实际达到的 Flyway 版本。运维可在干净的发布仓库检出目录中提前执行以下命令，再将生成的 JSON 交给部署账号，并在更新命令中指定 `-AcceptanceReceipt`。验收机需要 PowerShell 7、Java、Maven，以及 PostgreSQL 工具和空闲的本机端口 55514、18514。示例中的 PostgreSQL 路径按验收机安装位置填写。

```powershell
pwsh -NoProfile -File scripts/platform/Test-ReleaseAcceptance.ps1 -Receipt D:/ims-qa/acceptance.json -PostgresBin D:/PostgreSQL/bin
```

沿用默认更新命令时，仓库中的蓝绿发布脚本查找 `updates/acceptance/<提交号>.json`。缺少凭据时会自动创建独立测试集群，PostgreSQL 工具通过 `IMS_TEST_POSTGRES_BIN` 或 PATH 定位。正式切换前，脚本核对提交、测试结果，并逐一核对 JAR 内的数据库迁移与验收源码。`updates/platform-built-<提交号>.json` 记录候选 JAR 和包内 `platform.html` 的 SHA-256。

已安装上版蓝绿脚本的主机继续运行原更新命令，正式切换同样会经过仓库中的验收步骤。可预先将验收机出具的凭据放到上述默认路径。将新版 `scripts/platform/Update-IMSPlatform.ps1` 复制到宿主机原入口后，便可用 `-BuildOnly` 在切换前单独取得带指纹的构建凭据，用 `-AcceptanceReceipt` 指定外部凭据，并在切换成功后的 `platform-deployed.json` 中查看完整验收明细。上版外置脚本的 `-BuildOnly` 在调用蓝绿发布步骤前结束。

以后发布时，入口继续服务。候选 JVM 仅绑定回环地址，复用原数据库、证书配置和会话。候选应用的数据库、首页和会话接口通过检查后，入口将新请求转给它，原实例等正在处理的请求结束再退出。后台定时任务使用进程间文件锁交接。旧页面仍能加载原先的带哈希静态资源。入口程序本身如有升级，在下一次维护重启时生效。

V89 是首次蓝绿升级的历史基线。旧环境需先核对现有运行包和脚本是否支持当前的切换流程。新数据库迁移须能与旧版同时读写，才可在 SQL 第一行标注 `-- ims:rolling-compatible`。脚本会拒绝已发布迁移的修改、删除，以及未经标注的新迁移。删列、改字段含义等不兼容改动需单独安排维护窗口。

发布状态、版本 JAR、旧网页资源及两个槽的日志位于 `updates\blue-green`。其中 `active` 是生效版本，`result.json` 保存最近的切换结果。首次接管保留原应用，后续发布回执记录上一版路径。

### 按当前迁移判断能否切换

截至 2026-12-15，源码的迁移上限为 V112。对照当前运行包与候选包逐项检查，实际库版本另查部署记录。V94 至 V106、V109 至 V111 的首行没有滚动兼容标记。若这些文件中有任何一个是本次新增迁移，脚本会拒绝滚动切换。应另行安排停机升级、完整备份及恢复演练，保留现有 SQL 原文。已经包含相同迁移的两个包之间无需再次执行这些迁移。

V112 仅增加公盘 PDF 预览索引和页图记录表，旧应用仍可读写原有文档和版本，允许从 V111 滚动切换。平台更新后按[阅读与导出配置](service-configuration.md#更新-pdf-预览程序)切换独立工作器，确认缩略图、快速预览和标准页均可用。

V111 为公盘上传会话新增相对目录，历史记录无需补填。先确认后端完成迁移，再使用新网页上传文件夹。验证时用本部门员工账号上传不同子目录下的两份同名文件，确认各自的实际目录。回退前核对是否还有 `drive_relative_folder` 非空的未发布会话，避免旧后端续办时把文件放入上层目录。

部署前还应核对 V108 引入的试用批次对生产中心和经营大屏的影响。切换后从员工入口验证登录、权限、业务列表和文件阅读，确认旧槽退出、后台任务正常。故障时核对活动槽、数据库版本和持久文件。将请求切回旧槽只改变访问路径，数据库和已产生的文件仍需独立核对。详见[运维架构与核查流程](design/platform-operations.md)。

---

## 旧版独立档案工作台

以下命令仅供维护独立档案程序时参考。它使用单独的构建配置、登录机制和测试端口。统一平台按本文前半部分操作。

主入口已切换为浏览器网页，覆盖当前档案模块的登录、工作概览、台账、附件版本、共享、CSV导入导出、借阅、销毁、异常、审批、规则、公告、组织、基础配置、日志、备份校验。原`client/`和`/web/`轻量只读页面保留兼容，完整功能请使用服务根地址`/`。

### 构建和访问

构建电脑需要Node.js、npm、JDK与Maven。本次验证使用Node 24.19.0、npm 11.17.0；依赖锁定在`web/package-lock.json`。Java编译目标仍为21。部署服务器只需要Java、PostgreSQL及备份工具，不需要Node或Python。

Windows在仓库根目录执行：

```powershell
# 从锁文件安装网页依赖，执行前后端测试并打包。
./scripts/java/build.ps1
# 数据库、目录和初始管理员的环境变量按 java-deployment.md 设置。
./scripts/java/start.ps1 -InitializeAdmin
```

Linux对应执行`bash scripts/java/build.sh`和`bash scripts/java/start.sh --initialize-admin`。首次初始化后移除管理员初始化密码。以后正常启动无需初始化参数。默认产物`backend/target/archive-service-0.1.0.jar`包含全部网页资源。不要只运行Maven就宣称网页已更新：须先完成`web`的构建。

本机使用默认设置时访问`http://127.0.0.1:8000/`。允许公司内网访问时，将`IMS_HOST`设置为服务器内网地址或`0.0.0.0`，按公司网络规则放行应用端口。员工只需打开`http://服务器内网地址:8000/`。正式内网部署应在反向代理配置HTTPS，数据库端口不面向客户端电脑开放。统一反向代理`/`、`/assets/`和`/api/`，当前构建使用根路径，不能只代理`/api/`。

Web采用同源请求，无需开放CORS。登录令牌放在当前页签的sessionStorage，刷新时向服务端验证；退出、改密、禁用账号使令牌失效。所有权限最终由Java接口检查。浏览器无法替代密码管理或公司身份治理。

### 前端开发

```powershell
# 在 web 目录运行；开发代理指向本机Java服务8000端口。
npm ci
npm run dev
```

开发地址为`http://127.0.0.1:5173/`。生产环境不使用Vite开发服务器。需要调整本机后端端口时修改`vite.config.ts`的开发代理，生产请求地址仍为同源`/api`。

配置说明：`package.json`中`private`防止误发布npm包，`scripts`提供开发、检查、打包、单元测试和浏览器验收入口；`dependencies`为浏览器运行库，`devDependencies`为构建及测试工具。JSON清单不能合法加入注释，以上说明代替清单内注释。`tsconfig.json`使用JSONC注释说明编译选项，`vite.config.ts`和测试配置使用中文注释。

### 验证与数据边界

`npm test`仅运行不联网单元测试；`npm run build`包含严格类型检查。浏览器测试必须先启动连接**独立新库**的Java程序，限定`http://127.0.0.1:18091`，设置`IMS_E2E_ALLOW_WRITES=yes`以及测试管理员密码`IMS_E2E_PASSWORD`，再运行`npm run test:e2e`。测试会创建用户、角色、部门、档案和业务单，不能使用业务库。Edge需安装；测试不上传记录，关闭包含认证请求的追踪文件。

如Windows旧构建文件被占用，可使用Maven参数`-Dims.build.directory=新构建目录绝对路径`输出隔离产物，并在启动脚本传`-JarPath`（Linux为`--jar`）；不要强行覆盖正在运行的程序。备份恢复流程继续使用原Java运维说明，网页“恢复前校验”只检查备份包，实际恢复仍到新库和新附件目录离线完成。

前端采用Vue 3组合式API、TypeScript、Vite和Element Plus；参考[Vue官方快速开始](https://vuejs.org/guide/quick-start.html)、[Vite官方说明](https://vite.dev/guide/)和[Element Plus组件文档](https://element-plus.org/en-US/component/overview.html)。本轮未扩展公司门户、公盘和新的档案业务流程，也未开展100人并发压测。
