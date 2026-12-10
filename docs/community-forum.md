# 百林社区

工作台提供同事圈、投票和博客圈三个入口，进入社区后也可用顶部页签切换。管理员从「管理中心 → 业务管理 → 社区管理」访问 `#/community-admin`。

## 投票与博客

在「投票」中可发起固定选项或开放征集。开放征集允许只发主题，员工先添加候选项，再提交整张选票。固定投票最少两项，每场最多五十项。每人提交一次，可设单选或多选上限，并可设置截止时间。统计分别显示参与人数、各选项票数和参与者选择该项的比例。

「博客圈」适合教程、实践笔记及论文解读。在「我的文章」可跨设备继续写作，预览 Markdown，保存草稿或提交审核。草稿仅作者可见，保存修订草稿时读者仍能阅读已发布版本。提交修订后文章重新进入待审，管理员通过后重新公开。文章支持标题、列表、表格、代码块和参考链接，正文最多五万字。

## 分类与标签

同事圈发帖时先选择一个分类，再选择或输入 1–3 个标签。「摄影」既可用来查找「技术问答」中的摄影问题，也可在「兴趣搭子」中查找摄影约伴。原技术帖和标签继续使用原有标识。

| 分类 | 接口代码 | 可选标签举例 |
| --- | --- | --- |
| 闲聊八卦 | `TEA` | 工作日常、趣闻 |
| 技术问答 | `TECH` | 电脑、摄影、办公技巧 |
| 社会与生活资讯 | `CAMPUS` | 园区生活、出行 |
| 兴趣搭子 | `HOBBY` | 电竞、羽毛球、篮球 |
| 闲置与拼单 | `MARKET` | 数码、书籍、美食拼单 |
| 建议回音壁 | `IDEAS` | 办公环境、流程改进 |

从「话题广场」进入分类后，可点选热门标签，或展开「全部标签」搜索和翻页。员工标签目录只列出至少有一篇公开帖子使用的标签，按公开帖数从高到低排列。新标签随帖子一起保存，纯文字帖公开后即可筛选，含图帖在审核通过后进入公开目录。

## 发布与审核

- 每篇帖子和每条评论分别选择实名或匿名。服务端为每条匿名内容独立生成马甲，并在主帖和评论之间统一排重。本人以后回看仍看到该条发言原有的马甲。
- 发帖标签、标题、正文、投票选项和评论逐项检查启用的词条。匹配统一全半角和大小写，并忽略空白与常见分隔符。命中返回 HTTP 422 和 `COMMUNITY_TERM_BLOCKED`，整次投稿连同新标签一起回滚。词库内置五条示例规则，管理员可新增和启停。
- 文字检查通过后，纯文字动态和评论立即公开。员工可随帖上传一张 PNG 或 JPEG，最大 2 MiB、1200 万像素。服务端重编码并去除图片元数据，附图帖须由管理员审图后公开。作者可在「我的动态」查看进度。
- 发帖和评论的「表情」面板共用账号收藏夹，可跨电脑使用。「社区贴纸」按主题展示，灵狮收录全部 18 款，萌芽收录 8 款。在「管理收藏」中可收藏这些贴纸和 32 个常用 Emoji。
- 贴纸可插入文字中，正文保存可读标记，例如 `[灵狮·当场石化]`、`[贴纸·蹲一个]`。员工页面和审核页面按标记显示贴纸，历史发言也能显示动效。启用系统「减少动态效果」后显示静帧。仅使用内置贴纸的发言按文字审核。
- 「我的收藏」还可上传最多 40 张 PNG 或 JPEG，单张大小和尺寸限额与发帖相同。图片表情可以单独发表，附图评论也须审图。移除个人收藏后，已提交发言中的图片继续按原审核状态展示。
- 管理台可通过或驳回待审内容、下架或恢复已发布内容、填写回音壁办理结果。批准发布时按最新词库复核。词库变动不会批量修改历史帖子。审核页面的匿名记录只显示马甲。数据库保留账号关联，用于本人可见性和重复提交校验。

## 接口接入

接口前缀为 `/api/v1`。JSON 响应沿用平台信封，图片接口直接返回受权限控制的图像。写请求使用平台 CSRF 令牌。

| 员工操作 | 路径与方法 |
| --- | --- |
| 频道计数、滚动 30 天热议、已办结建议 | `GET /community/overview` |
| 获取所选分类的公开标签 | `GET /community/tags`，必填 `channel`，可选 `q`、`page`、`pageSize` |
| 按分类、标签、身份、关键词或本人参与情况分页 | `GET /community/posts`，支持 `channel`、`tagId`、`identity`、`scope`、`q`、`page`、`pageSize` |
| 发帖、读取帖子 | `POST /community/posts`、`GET /community/posts/{id}` |
| 浏览投票或博客 | `GET /community/posts?section=polls` 或 `section=blogs`，支持分页与关键词；投票可按 `pollState=all/open/closed/joined/created` 筛选 |
| 发起投票 | `POST /community/polls`，携带操作号、主题、选项列表、`allowOptions`、`maxChoices` 及可选 ISO 截止时间 `closesAt` |
| 补充选项、提交整张选票 | `POST /community/polls/{id}/options` 提交 `label`，`PUT /community/polls/{id}/ballot` 提交 `optionIds` 数组 |
| 本人文章与工作稿 | `GET /community/blogs/mine?page=1`、`GET /community/blogs/{id}/draft` |
| 保存或送审 | `PUT /community/blogs/{id}/draft`，携带 `title`、`body`、`version`、`publish`；创建时采用新 UUID 和版本 0 |
| 评论列表、发表评论 | `GET` 或 `POST /community/posts/{id}/comments` |
| 设置表态、投票 | `PUT /community/posts/{id}/reactions/{code}`、`PUT /community/posts/{id}/vote` |
| 查看帖子或评论配图 | `GET /community/posts/{id}/image`、`GET /community/comments/{id}/image` |
| 读取本人的表情收藏夹 | `GET /community/emoji-favorites`，`items` 为 Emoji 和贴纸标记，`images` 为个人图片标识列表 |
| 收藏、取消一个内置 Emoji 或原创贴纸 | `PUT` 或 `DELETE /community/emoji-favorites/{symbol}`，对 Emoji 字符或完整贴纸标记做 URL 路径段编码 |
| 上传、读取、移除私有图片表情 | `PUT`、`GET` 或 `DELETE /community/emoji-favorites/images/{id}`，上传携带 `image` data URL，同一上传重试复用 UUID |

发帖至少提交 `channel`、`tags`、`body` 和布尔值 `anonymous`，可附 `title`、`options`。例如，约打羽毛球的帖子可传 `{"channel":"HOBBY","tags":["羽毛球"],"body":"周五下班一起打球吗？","anonymous":false}`。每个标签最多 24 个 UTF-16 单元，须含文字或数字，不允许控制字符与不可见格式字符。服务端统一全半角、空白和大小写后比较名称，同帖标签须互不重复。帖子列表、详情及管理内容中的 `tags` 均为展示名称数组。

标签目录返回 `items`、`total`、`page`、`pageSize`、`hasNext`。每项含 `id`、`name`、`count`、`rowVersion`。读取标签时默认每页 20 项，最多 80 项。筛选帖子时传回所选标签的 UUID 作为 `tagId`。

配图可用 `image` 提交图片 data URL，或用 `favoriteImageId` 选用一张本人收藏。评论提交 `body` 和 `anonymous`，也可携带 `favoriteImageId`。有图时允许 `body` 为空字符串。发帖和评论均须携带 `X-Operation-Id`，同一账号重试相同提交会取得已有记录。同一操作号用于不同内容返回 409。投票按账号限每帖一票。

| 管理操作 | 路径与方法 |
| --- | --- |
| 分页查看内容或建议、读取送审图片 | `GET /admin/community/content`、`GET /admin/community/content/{id}/image` |
| 审核或下架、办结建议 | `POST /admin/community/content/{id}/review`、`POST /admin/community/content/{id}/resolve` |
| 分页搜索、添加、启停敏感词 | `GET` 或 `POST /admin/community/terms`、`PUT /admin/community/terms/{id}` |
| 分页查找分类标签，含未公开帖子所用的词 | `GET /admin/community/tags`，参数和返回结构同员工标签目录，`count` 统计全部关联主帖 |
| 将同分类的源标签并入保留标签 | `POST /admin/community/tags/{sourceId}/merge`，请求体为 `{"targetId":"保留标签的 UUID"}` |

管理接口要求 `PLATFORM.COMMUNITY_MANAGE`。平台 IT 默认具备该权限，也可通过平台角色显式授予。管理写操作沿用平台的本人再验证与操作号，更新已有记录时还须提供记录版本。

在「分类标签」中，选择分类，在待合并词旁点「合并到…」，再选保留标签并确认。合并调用携带 `X-Operation-Id`、`X-Reauth-Token` 和源标签的 `X-Expected-Version`。再验证范围绑定源标识、对象类型 `COMMUNITY_TAG` 和动作 `MERGE_COMMUNITY_TAG`。同一帖子上的重复关联会合为一项。原名称作为别名继续指向保留标签，已有页面持旧标签标识仍可筛选对应帖子。

工作台「百林社区」按发布时间展示三个版面最近的十条公开内容，历史投票去重，点击标题直达详情。已公开博客的评论使用同事圈的评论接口、马甲、表情收藏与审核规则。

博客支持 Markdown 工具栏、主题文字颜色、动态表情及上传或粘贴 PNG/JPEG 图片。每篇最多六张，每张最大 2 MiB。保存工作稿时随正文提交 `imageKeys` 和本次新增的 `images`（每项为 `id` 和 Base64 `data`）。V100 按文章独立存储图片，工作稿和送审版本分别保留引用。作者从 `/community/blogs/{id}/draft/images/{key}` 读取工作稿图片，读者从 `/community/blogs/{id}/images/{key}` 读取已公开图片，审核人员从 `/admin/community/blogs/{id}/images/{key}` 读取送审图片。

热议吃瓜榜取最近 30 天热度最高的五篇公开同事圈主帖。每条公开评论 3 分，每个当前有效表态、每人一张选票各 2 分；员工显式打开详情时调用 `PUT /community/posts/{id}/view`，同一账号对同一帖按北京时间每天计 1 分。新发布的主帖可以零分入榜，同分按发帖时间从新到旧排列。V101 启用浏览统计，既有评论、表态和投票按原时间参与排名。

## 数据库与验收

V99 建立投票规则和本人博客草稿表。历史投票在独立版面沿用同一主帖、选项和选票；旧客户端仍可用原单选接口。独立投票和博客进入既有社区管理权限范围，管理员可按内容类型和审核状态筛选。

Flyway V95 建立社区内容与权限，V96 将附图绑定到帖子。V97 增加四个话题（工作日常、经验分享、兴趣搭子、活动约伴）、可取消的「👀 观望」表态和个人表情收藏，并允许评论附图。迁移位于 `db/platform`，公开附图和个人收藏均随现有 PostgreSQL 整库备份保存。

V98 将原九个话题归入六个分类，新增 `portal.community_tag`（分类词库及别名）和 `portal.community_post_tag`（主帖与标签的有序关联）。历史「工作日常」并入「闲聊八卦」，「经验分享」并入「技术与经验分享」，「活动约伴」并入「兴趣搭子」。迁移按原分类为每篇旧主帖回填一个标签，保留原正文、评论、马甲和审核状态。原创贴纸使用既有的账号 Emoji 收藏表。

`CommunityIntegrationTest` 使用真实 PostgreSQL 和 HTTP 会话验证敏感词拒发、逐条马甲、重复提交、投票及审核前后可见性。运行时须设置 `IMS_COMMUNITY_INTEGRATION=yes` 并使用该测试校验的专用隔离库。
