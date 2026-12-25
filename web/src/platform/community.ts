/** 话题代码由接口持久化，名称和表情用于发帖及浏览入口。 */
export const channels = [
  { code: 'TEA', name: '闲聊八卦', icon: '🍉', suggestions: ['工作日常', '趣闻', '影视闲聊'] },
  { code: 'TECH', name: '技术问答', icon: '💡', suggestions: ['电脑', '摄影', '办公技巧', '工艺经验'] },
  { code: 'CAMPUS', name: '社会与生活资讯', icon: '📰', suggestions: ['园区生活', '美食', '出行', '本地资讯'] },
  { code: 'HOBBY', name: '兴趣搭子', icon: '🎨', suggestions: ['电竞', '羽毛球', '篮球', '徒步'] },
  { code: 'MARKET', name: '闲置与拼单', icon: '🛍️', suggestions: ['数码', '书籍', '家居', '美食拼单'] },
  { code: 'IDEAS', name: '建议回音壁', icon: '📣', suggestions: ['办公环境', '流程改进', '园区服务'] },
] as const;
/** 社区提交与展示共用服务端审核状态。 */
export type ForumStatus = 'PUBLISHED' | 'PENDING' | 'REJECTED' | 'HIDDEN';
/** 作者本人查看的审核状态说明。 */
export const forumStatuses: Record<ForumStatus, string> = {
  PUBLISHED: '已发布', PENDING: '待审核', REJECTED: '未通过', HIDDEN: '已下架',
};
/** 员工能看到的评论；匿名时接口仅返回该条内容的独立马甲。 */
export interface ForumComment {
  /** 公开内容标识。 */ id: string;
  /** 评论正文。 */ body: string;
  /** 帖子或评论是否有随内容一起审核的图片。 */ hasImage: boolean;
  /** 是否使用马甲。 */ anonymous: boolean;
  /** 本条实名或随机花名。 */ displayName: string;
  /** 实名发言可展示的部门。 */ departmentName: string | null;
  /** 服务端记录的发表时刻。 */ createdAt: string;
  /** 当前审核结果。 */ status: ForumStatus;
}
/** 员工动态页所需的汇总，评论单独分页读取。 */
export interface ForumPost extends ForumComment {
  /** 历史附投票动态仍属于 POST；投票规则由同一份选票记录提供。 */
  kind: 'POST' | 'POLL' | 'BLOG';
  /** 新投票和问卷在列表只展示摘要，旧投票不携带题库。 */
  formKind?: 'POLL'|'SURVEY'|null;
  questionCount?: number|null;
  startsAt?: string|null;
  maxChoices: number | null;
  allowOptions: boolean | null;
  closesAt: string | null;
  closed: boolean;
  voters: number;
  /** 所属话题。 */ channel: string;
  /** 所属分类中的标签，沿用服务端的显示名称。 */ tags: string[];
  /** 员工选填的标题。 */ title: string;
  /** 公开评论数量。 */ commentCount: number;
  /** 各类表态计数及本人的选择。 */ reactions: { code: keyof typeof reactionLabels; count: number; selected: boolean }[];
  /** 本帖投票选项、统计与本人选票。 */ options: { id: string; label: string; votes: number; selected: boolean }[];
}
/** 分类内可供选择的标签；员工查询的计数仅含公开动态。 */
export interface CommunityTag {
  /** 筛选和管理员合并使用的稳定标识。 */ id: string;
  /** 帖子上实际显示的名称。 */ name: string;
  /** 当前使用该标签的帖子数。 */ count: number;
  /** 管理操作用于防止覆盖并发合并的版本。 */ rowVersion: number;
}
/** 左侧话题统计及右侧公开榜单。 */
export interface ForumOverview {
  /** 各话题当前公开动态总数。 */ channels: { code: string; count: number }[];
  /** 热度排序的帖子。 */ hot: { id: string; channel: string; title: string; heat: number }[];
  /** 管理员已办结的建议与反馈。 */ echo: { id: string; channel: string; title: string; resolution: string }[];
}
/** 发帖或评论后确认当前展示身份与审核结果。 */
export type ForumReceipt = Pick<ForumComment, 'id' | 'status' | 'displayName'>;
/** 有界列表查询。 */
export interface ForumPage<T> {
  /** 本页内容。 */ items: T[];
  /** 当前条件下的总数。 */ total: number;
}
/** 帖子快捷表态及其读屏名称，顺序来自服务端。 */
export const reactionLabels = {
  MELON: { emoji: '🍉', text: '吃瓜' },
  LIKE: { emoji: '👍', text: '赞同' },
  LAUGH: { emoji: '😂', text: '好笑' },
  WATCH: { emoji: '👀', text: '观望' },
} as const;
