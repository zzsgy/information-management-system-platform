# 百林社区 · 同事圈

员工从工作台的「进入同事圈」访问 `#/community`。管理人员从「管理中心 → 业务管理 → 社区管理」访问 `#/community-admin`。两处都使用平台的登录会话。

## 发布与审核

- 每篇帖子和每条评论分别选择实名或匿名。服务端为每条匿名内容独立生成马甲，并在主帖和评论之间统一排重。本人以后回看仍看到该条发言原有的马甲。
- 发帖标题、正文、投票选项和评论逐项检查启用的词条。匹配统一全半角和大小写，并忽略空白与常见分隔符。命中返回 HTTP 422 和 `COMMUNITY_TERM_BLOCKED`，提交内容不会写入。词库内置五条示例规则，管理员可新增和启停。
- 文字检查通过后，纯文字动态和评论立即公开。员工可随帖上传一张 PNG 或 JPEG，最大 2 MiB、1200 万像素。服务端重编码并去除图片元数据，附图帖须由管理员审图后公开。作者可在「我的动态」查看进度。
- 发帖和评论的「表情」面板共用账号收藏夹。员工可在 32 个内置 Emoji 中点「管理收藏」选出常用表情，也可在「我的收藏」上传最多 40 张 PNG 或 JPEG，单张大小和尺寸限额与发帖相同。图片表情可以单独发表，附图评论也须审图。移除个人收藏后，已提交发言中的图片继续按原审核状态展示。
- 管理台可通过或驳回待审内容、下架或恢复已发布内容、填写回音壁办理结果。批准发布时按最新词库复核。词库变动不会批量修改历史帖子。审核页面的匿名记录只显示马甲。数据库保留账号关联，用于本人可见性和重复提交校验。

## 接口接入

接口前缀为 `/api/v1`。JSON 响应沿用平台信封，图片接口直接返回受权限控制的图像。写请求使用平台 CSRF 令牌。

| 员工操作 | 路径与方法 |
| --- | --- |
| 频道计数、近 24 小时热议、已办结建议 | `GET /community/overview` |
| 按频道、身份、关键词或本人参与情况分页 | `GET /community/posts`，支持 `channel`、`identity`、`scope`、`q`、`page`、`pageSize` |
| 发帖、读取帖子 | `POST /community/posts`、`GET /community/posts/{id}` |
| 评论列表、发表评论 | `GET` 或 `POST /community/posts/{id}/comments` |
| 设置表态、投票 | `PUT /community/posts/{id}/reactions/{code}`、`PUT /community/posts/{id}/vote` |
| 查看帖子或评论配图 | `GET /community/posts/{id}/image`、`GET /community/comments/{id}/image` |
| 读取本人的表情收藏夹 | `GET /community/emoji-favorites` |
| 收藏、取消一个内置 Emoji | `PUT` 或 `DELETE /community/emoji-favorites/{symbol}` |
| 上传、读取、移除私有图片表情 | `PUT`、`GET` 或 `DELETE /community/emoji-favorites/images/{id}`，上传携带 `image` data URL，同一上传重试复用 UUID |

发帖至少提交 `channel`、`body` 和布尔值 `anonymous`，可附 `title`、`options`。配图可用 `image` 提交图片 data URL，或用 `favoriteImageId` 选用一张本人收藏。评论提交 `body` 和 `anonymous`，也可携带 `favoriteImageId`。有图时允许 `body` 为空字符串。两者均须携带 `X-Operation-Id`，同一账号重试相同提交会取得已有记录。同一操作号用于不同内容返回 409。投票按账号限每帖一票。

| 管理操作 | 路径与方法 |
| --- | --- |
| 分页查看内容或建议、读取送审图片 | `GET /admin/community/content`、`GET /admin/community/content/{id}/image` |
| 审核或下架、办结建议 | `POST /admin/community/content/{id}/review`、`POST /admin/community/content/{id}/resolve` |
| 分页搜索、添加、启停敏感词 | `GET` 或 `POST /admin/community/terms`、`PUT /admin/community/terms/{id}` |

管理接口要求 `PLATFORM.COMMUNITY_MANAGE`。平台 IT 默认具备该权限，也可通过平台角色显式授予。管理写操作沿用平台的本人再验证与操作号，更新已有记录时还须提供记录版本。

## 数据库与验收

Flyway V95 建立社区内容与权限，V96 将附图绑定到帖子。V97 增加四个话题（工作日常、经验分享、兴趣搭子、活动约伴）、可取消的「👀 观望」表态和个人表情收藏，并允许评论附图。迁移位于 `db/platform`，公开附图和个人收藏均随现有 PostgreSQL 整库备份保存。

`CommunityIntegrationTest` 使用真实 PostgreSQL 和 HTTP 会话验证敏感词拒发、逐条马甲、重复提交、投票及审核前后可见性。运行时须设置 `IMS_COMMUNITY_INTEGRATION=yes` 并使用该测试校验的专用隔离库。
