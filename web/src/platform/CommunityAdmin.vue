<script setup lang="ts">
import {type Sheet,questionTypes} from "./pollSheet";
/** 审核只读取已发布定义，不读取员工答卷。 */
function reviewSheet(value:string):Sheet{return JSON.parse(value)}
import CommunityMessageBody from './CommunityMessageBody.vue';
import { CommunityBlogBody } from './blogMarkdown';
import './blogEditor.css';
import { computed, inject, onMounted, ref } from "vue";
import EmptyState from "./EmptyState.vue";
import CommunityTagAdmin from "./CommunityTagAdmin.vue";
import { channels } from "./community";
import { api, can, COLLECTION, dateTime, mutate, query, type Page } from "./api";

/** 管理接口只投影公开名和内容，匿名记录也使用独立马甲。 */
interface ReviewItem {
  kind: 'BLOG' | 'POLL' | 'POST';
  /** 送审记录如有关联投票，可同时复核选项来源、数量和截止时间。 */
  sheet: string|null;
  maxChoices: number|null;
  allowOptions: boolean|null;
  closesAt: string|null;
  id: string;
  parentId: string | null;
  channel: string;
  status: string;
  displayName: string;
  anonymous: boolean;
  title: string | null;
  body: string;
  options: string[];
  /** 审核时可核对帖子所属的标签。 */ tags: string[];
  hasImage: boolean;
  parentTitle: string | null;
  createdAt: string;
  resolvedResponse: string | null;
  resolvedAt: string | null;
  rowVersion: number;
}
/** 词条按启用状态即时作用于之后提交的内容。 */
interface Term {
  id: string;
  term: string;
  enabled: boolean;
  rowVersion: number;
}
/** 审核、建议和词库共用分页；分类标签由独立管理面板处理。 */
type Tab = "review" | "echo" | "terms" | "tags";
const tabs: { key: Tab; label: string }[] = [
  { key: "review", label: "内容审核" },
  { key: "echo", label: "建议回音壁" },
  { key: "terms", label: "敏感词库" },
  { key: "tags", label: "分类标签" },
];
const states: Record<string, string> = {
  PENDING: "待审核",
  PUBLISHED: "已发布",
  REJECTED: "已驳回",
  HIDDEN: "已下架",
};
const channelNames: Record<string, string> = Object.fromEntries(
  channels.map((item) => [item.code, item.name]),
);
const props = defineProps<{ library?: boolean }>();
const configuring = !props.library && new URLSearchParams(location.hash.split("?")[1]).get("view") === "settings";
const visibleTabs = tabs.filter(item => {
  if (props.library) return item.key === "review";
  if (item.key === "review") return !configuring && can("PLATFORM.COMMUNITY_REVIEW");
  if (item.key === "echo") return !configuring && can("PLATFORM.COMMUNITY_SUGGESTIONS");
  return configuring && can("PLATFORM.COMMUNITY_CONFIG");
});
const tab = ref<Tab>(visibleTabs[0]!.key),
  status = ref("PENDING"),
  echo = ref("OPEN");
const kind = ref('');
const rows = ref<ReviewItem[]>([]),
  terms = ref<Term[]>([]);
const page = ref(1),
  pageSize = 12,
  total = ref(0);
const maxPage = computed(() => Math.max(1, Math.ceil(total.value / pageSize)));
const loading = ref(false),
  saving = ref(false),
  error = ref(""),
  notice = ref("");
const termDraft = ref(""),
  searchDraft = ref(""),
  search = ref("");
const replyId = ref<string | null>(null),
  reply = ref("");
const askPassword =
  inject<(prompt: string) => Promise<string | null>>("askPassword")!;

// 待审文章始终展示全文。已处理文章按需展开，长文和插图不再推远后面的标题。
const expandedArticles = ref(new Set<string>());
function toggleArticle(id: string) {
  if (expandedArticles.value.has(id)) expandedArticles.value.delete(id);
  else expandedArticles.value.add(id);
}
const base = props.library ? "/admin/technical-library" : "/admin/community";
/** 建议列表只含已公开的主帖，配图使用员工端接口，无需获取审核队列权限。 */
function imageUrl(id: string) {
  return tab.value === "echo" ? `/api/v1/community/posts/${id}/image` : `/api/v1${base}/content/${id}/image`;
}
/** 防止慢请求覆盖切换后的审核分组或页码。 */
let generation = 0;

/** 从服务端读取当前分类，若最后一条被办结则返回剩余的最后一页。 */
async function load() {
  const current = ++generation;
  if (tab.value === "tags") { loading.value = false; error.value = ""; return; }
  loading.value = true;
  error.value = "";
  try {
    const params = { page: page.value, pageSize };
    const isTerms = tab.value === "terms";
    const filter =
      tab.value === "echo" ? { echo: echo.value } : { status: status.value, ...(kind.value ? {kind:kind.value} : {}) };
    const result = isTerms
      ? await api<Page<Term>>(
          `${base}/terms?${query({ ...params, search: search.value })}`,
        )
      : await api<Page<ReviewItem>>(
          `${base}/content?${query({ ...params, ...filter })}`,
        );
    if (current !== generation) return;
    total.value = result.total;
    if (page.value > maxPage.value) {
      page.value = maxPage.value;
      await load();
      return;
    }
    if (isTerms) terms.value = (result as Page<Term>).items;
    else rows.value = (result as Page<ReviewItem>).items;
  } catch (e) {
    if (current === generation) {
      rows.value = [];
      terms.value = [];
      total.value = 0;
      error.value = (e as Error).message;
    }
  } finally {
    if (current === generation) loading.value = false;
  }
}
/** 切换分组或筛选后清除旧结果，避免短暂显示上一页的身份或状态。 */
function change(next: Tab, nextPage = 1) {
  tab.value = next;
  page.value = nextPage;
  expandedArticles.value.clear();
  replyId.value = null;
  notice.value = "";
  rows.value = [];
  terms.value = [];
  void load();
}
/** 确认密码后绑定记录版本并提交；回执丢失时由平台写命令复用原操作号。 */
async function save(
  prompt: string,
  path: string,
  method: string,
  body: object,
  target: string,
  type: string,
  action: string,
  version?: number,
) {
  if (saving.value) return;
  saving.value = true;
  error.value = "";
  notice.value = "";
  try {
    const password = await askPassword(prompt);
    if (password === null) return;
    await mutate(
      base + path,
      method,
      body,
      target,
      type,
      action,
      password,
      version,
    );
    notice.value = "已保存";
    replyId.value = null;
    if (action === "CREATE_COMMUNITY_TERM") termDraft.value = "";
    await load();
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    saving.value = false;
  }
}
/** 状态转移的前置条件由服务端在事务中再次检查。 */
function review(
  item: ReviewItem,
  decision: "PUBLISHED" | "REJECTED" | "HIDDEN",
) {
  const verb = { PUBLISHED: "通过并发布", REJECTED: "驳回", HIDDEN: "下架" }[
    decision
  ];
  return save(
    verb + (props.library ? "这条文库内容" : "这条社区内容"),
    `/content/${item.id}/review`,
    "POST",
    { status: decision },
    item.id,
    "COMMUNITY_CONTENT",
    "REVIEW_COMMUNITY_CONTENT",
    item.rowVersion,
  );
}
/** 办结说明公开在员工回音壁，办理时核对帖子版本。 */
function resolve(item: ReviewItem) {
  return save(
    "公开办理说明并标记为已办结",
    `/content/${item.id}/resolve`,
    "POST",
    { response: reply.value.trim() },
    item.id,
    "COMMUNITY_CONTENT",
    "RESOLVE_COMMUNITY_IDEA",
    item.rowVersion,
  );
}
/** 保存新词或切换现有词启停；停用后，之后提交的内容按当前启用词库校验。 */
function addTerm() {
  return save(
    "新增敏感词并启用审核",
    "/terms",
    "POST",
    { term: termDraft.value.trim() },
    COLLECTION,
    "COMMUNITY_TERM",
    "CREATE_COMMUNITY_TERM",
  );
}
function toggleTerm(item: Term) {
  return save(
    item.enabled ? "停用这条敏感词" : "启用这条敏感词",
    `/terms/${item.id}`,
    "PUT",
    { enabled: !item.enabled },
    item.id,
    "COMMUNITY_TERM",
    "SET_COMMUNITY_TERM",
    item.rowVersion,
  );
}
onMounted(load);
</script>

<template>
  <section class="community-admin" :class="{ 'library-admin': library }">
    <header class="portal-heading">
      <div>
        <h1>{{ library ? "技术文库管理" : configuring ? "社区配置" : visibleTabs.length === 2 ? "内容审核与建议" : tab === "echo" ? "建议办理" : "内容审核" }}</h1>
        <p class="muted">{{ library ? "审核技术文章和文章评论，管理已发布的内容。" : configuring ? "维护敏感词库和社区分类标签。" : tab === "echo" ? "查看员工建议，公开回复办理结果。" : "审核动态、评论和投票。" }}</p>
      </div>
      <a v-if="library" class="return-library" href="#/technical-library">返回技术文库</a>
    </header>
    <nav v-if="visibleTabs.length > 1" class="module-tabs" aria-label="社区管理分类">
      <button
        v-for="item in visibleTabs"
        :key="item.key"
        class="secondary"
        :class="{ selected: tab === item.key }"
        :aria-pressed="tab === item.key"
        :disabled="saving"
        @click="change(item.key)"
      >
        {{ item.label }}
      </button>
    </nav>
    <CommunityTagAdmin v-if="tab === 'tags'" @busy="saving = $event" />
    <div v-else class="review-panel" :aria-busy="loading || saving">
      <div class="review-toolbar">
        <div v-if="tab === 'review'" class="controls">
          <label>内容类型<select v-model="kind" :disabled="saving" @change="change(tab)">
            <option value="">全部类型</option>
            <template v-if="library"><option value="BLOG">技术文章</option><option value="COMMENT">文章评论</option></template>
            <template v-else><option value="POST">同事动态与评论</option><option value="POLL">投票</option></template>
          </select></label>
          <label
            >审核状态
            <select v-model="status" :disabled="saving" @change="change(tab)">
              <option v-for="(label, key) in states" :key="key" :value="key">
                {{ label }}
              </option>
            </select></label
          >
        </div>
        <div v-else-if="tab === 'echo'" class="controls">
          <label
            >办理状态
            <select v-model="echo" :disabled="saving" @change="change(tab)">
              <option value="OPEN">待办理</option>
              <option value="RESOLVED">已办结</option>
            </select></label
          >
        </div>
        <form
          v-else
          class="controls"
          @submit.prevent="
            search = searchDraft.trim();
            change(tab);
          "
        >
          <input
            v-model="searchDraft"
            type="search"
            maxlength="64"
            placeholder="按敏感词搜索"
            aria-label="按敏感词搜索"
          /><button class="secondary" :disabled="saving">搜索</button>
        </form>
        <span v-if="library && !loading && !error" class="review-count" role="status">{{ states[status] }} {{ total }} 条</span>
        <button class="secondary" :disabled="loading || saving" @click="load">
          刷新
        </button>
      </div>
      <div v-if="tab === 'terms'" class="term-create">
        <form class="controls" @submit.prevent="addTerm">
          <label
            >新增敏感词
            <input
              v-model="termDraft"
              maxlength="64"
              placeholder="输入需审核的词语"
              required /></label
          ><button class="primary" :disabled="saving || !termDraft.trim()">
            添加并启用
          </button>
        </form>
        <small
          >帖子、标签、评论及投票选项命中启用词时将直接拒发。通过文字检查的配图帖仍须人工审核。</small
        >
      </div>
      <p v-if="error" class="form-error" role="alert">{{ error }}</p>
      <p v-if="notice" class="review-notice" role="status">{{ notice }}</p>
      <p v-if="loading" class="muted" role="status">正在读取…</p>
      <template v-else-if="tab === 'terms'">
        <ul v-if="terms.length" class="term-list">
          <li v-for="item in terms" :key="item.id">
            <strong>{{ item.term }}</strong
            ><span class="state" :class="{ published: item.enabled }">{{
              item.enabled ? "已启用" : "已停用"
            }}</span
            ><button
              class="secondary"
              :disabled="saving"
              @click="toggleTerm(item)"
            >
              {{ item.enabled ? "停用" : "启用" }}
            </button>
          </li>
        </ul>
        <EmptyState v-else-if="!error" title="未找到敏感词" icon="search" />
      </template>
      <template v-else>
        <article v-for="item in rows" :key="item.id" class="review-item"
          :class="{ 'review-brief': library && item.kind === 'BLOG' && item.status !== 'PENDING' }">
          <div class="meta">
            <span
              class="state"
              :class="{
                published: item.status === 'PUBLISHED',
                pending: item.status === 'PENDING',
              }"
              >{{ states[item.status] }}</span
            ><span
              >{{ library ? (item.parentId ? '文章评论' : '技术文章') : item.kind==='POLL' ? '社区投票' : channelNames[item.channel] + ' · ' + (item.parentId ? '评论' : '帖子') }}</span
            ><span v-if="library">{{ item.anonymous ? "马甲" : "发布人" }} · {{ item.displayName }}</span>
            <time>{{ dateTime(item.createdAt) }}</time>
          </div>
          <h3 v-if="item.title"><CommunityMessageBody compact :body="item.title" /></h3>
          <details v-if="item.sheet">
            <summary>{{reviewSheet(item.sheet).formKind==='SURVEY'?'调查问卷':'多题投票'}} · {{reviewSheet(item.sheet).questions.length}} 题 · {{item.closesAt?dateTime(item.closesAt)+' 截止':'长期开放'}}</summary>
            <ol><li v-for="q in reviewSheet(item.sheet).questions" :key="q.id">
              <strong>{{q.title}}</strong> · {{questionTypes[q.type]}} {{q.open?' · 开放征集':''}}
              <p v-if="q.rows.length">{{q.rows.join('、')}}</p>
              <CommunityMessageBody v-if="q.options.length" compact :body="q.options.join('、')"/>
            </li></ol>
          </details>
          <p v-else-if="item.maxChoices" class="muted">{{ item.allowOptions?'开放征集':'固定选项' }} · {{ item.maxChoices===1?'单选':'最多选 '+item.maxChoices+' 项' }} · {{ item.closesAt?dateTime(item.closesAt)+' 截止':'长期开放' }}</p>
          <div v-if="item.tags?.length" class="review-tags" aria-label="帖子标签">
            <span v-for="name in item.tags" :key="name"># {{ name }}</span>
          </div>
          <p v-if="item.parentId && item.parentTitle" class="muted">
            评论于「<CommunityMessageBody compact :body="item.parentTitle" />」
          </p>
          <template v-if="item.kind === 'BLOG'">
            <button v-if="library && item.status !== 'PENDING'" type="button" class="text-button review-toggle"
              :aria-expanded="expandedArticles.has(item.id)" @click="toggleArticle(item.id)">
              {{ expandedArticles.has(item.id) ? '收起全文' : '查看全文' }}
            </button>
            <CommunityBlogBody v-if="!library || item.status === 'PENDING' || expandedArticles.has(item.id)"
              :value="item.body" :image-base="'/api/v1/admin/technical-library/articles/'+item.id+'/images'" />
          </template>
          <CommunityMessageBody v-else class="content-text" :body="item.body"/>
          <ul
            v-if="item.options.length"
            class="poll-options"
            aria-label="投票选项"
          >
            <li v-for="(option, index) in item.options" :key="index">
              <CommunityMessageBody compact :body="option" />
            </li>
          </ul>
          <a
            v-if="item.hasImage"
            :href="imageUrl(item.id)"
            target="_blank"
            rel="noopener"
            aria-label="查看原图（新窗口）"
            ><img
              class="review-image"
              :src="imageUrl(item.id)"
              alt="提交审核的配图"
              loading="lazy"
          /></a>
          <div v-if="!library" class="meta">
            <span
              >{{ item.anonymous ? "马甲" : "发布人" }} ·
              {{ item.displayName }}</span
            ><span v-if="item.hasImage" class="state pending">含图片</span>
          </div>
          <p v-if="item.resolvedResponse" class="response">
            <b>办理结果</b> <CommunityMessageBody compact :body="item.resolvedResponse" />
          </p>
          <div v-if="tab === 'review'" class="review-actions">
            <button
              v-if="item.status === 'PENDING' || item.status === 'HIDDEN'"
              class="primary"
              :disabled="saving"
              @click="review(item, 'PUBLISHED')"
            >
              {{ item.status === "HIDDEN" ? "恢复发布" : "审核通过" }}
            </button>
            <button
              v-if="item.status === 'PENDING'"
              class="secondary"
              :disabled="saving"
              @click="review(item, 'REJECTED')"
            >
              驳回
            </button>
            <button
              v-if="item.status === 'PUBLISHED'"
              class="secondary"
              :disabled="saving"
              @click="review(item, 'HIDDEN')"
            >
              下架
            </button>
          </div>
          <template v-else-if="!item.resolvedAt">
            <form
              v-if="replyId === item.id"
              class="resolution-form"
              @submit.prevent="resolve(item)"
            >
              <label
                >办理说明<textarea
                  v-model="reply"
                  maxlength="500"
                  required
                  placeholder="填写办理结果，办结后将展示在回音壁"
                />
              </label>
              <div class="controls">
                <button class="primary" :disabled="saving || !reply.trim()">
                  公开并办结</button
                ><button
                  type="button"
                  class="secondary"
                  :disabled="saving"
                  @click="replyId = null"
                >
                  取消
                </button>
              </div>
            </form>
            <button
              v-else
              class="secondary"
              :disabled="saving"
              @click="
                replyId = item.id;
                reply = '';
              "
            >
              填写办理结果
            </button>
          </template>
        </article>
        <EmptyState
          v-if="!rows.length && !error"
          :title="tab === 'review' ? '暂无该状态的内容' : '暂无该状态的建议'"
        />
      </template>
      <footer v-if="!loading && total > 0" class="list-footer">
        <span>共 {{ total }} 条 · 第 {{ page }} / {{ maxPage }} 页</span>
        <div class="controls">
          <button
            class="secondary"
            :disabled="saving || page <= 1"
            @click="change(tab, page - 1)"
          >
            上一页</button
          ><button
            class="secondary"
            :disabled="saving || page >= maxPage"
            @click="change(tab, page + 1)"
          >
            下一页
          </button>
        </div>
      </footer>
    </div>
  </section>
</template>
<style scoped>
.community-admin {
  width: min(100%, 1140px);
  margin-inline: auto;
  color: var(--ink);
}
.review-panel {
  padding: clamp(16px, 2vw, 28px);
  border: 1px solid var(--line);
  background: var(--surface);
  border-radius: var(--radius-panel);
}
.review-toolbar,
.list-footer,
.controls,
.meta,
.review-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.review-toolbar,
.list-footer {
  justify-content: space-between;
}
.controls label {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.term-create {
  margin: 18px 0;
  background: var(--surface-muted);
  padding: 14px;
  border-radius: var(--radius-control);
}
.term-create small,
.meta,
.list-footer {
  color: var(--text-secondary);
  font-size: 13px;
}
.term-create small {
  display: block;
  margin-top: 8px;
}
.review-item,
.term-list li {
  border-top: 1px solid var(--line);
  padding: 17px 0;
}
.review-item {
  display: grid;
  justify-items: start;
  gap: 9px;
  overflow-wrap: anywhere;
}
.return-library { color: var(--brand-hover); font-size: 14px; text-underline-offset: 3px; }
.library-admin .review-panel { padding: clamp(14px, 1.45vw, 22px); }
.library-admin .review-toolbar .controls label { display: flex; flex-direction: row; align-items: center; }
.library-admin .controls select { width: auto; }
.review-count { margin-inline-start: auto; color: var(--text-secondary); font-size: 13px; }
.library-admin .review-item { grid-template-columns: minmax(0, 1fr); }
.library-admin .review-item > * { max-width: 100%; }
.review-brief.review-item {
  padding: 14px 0;
  grid-template-columns: minmax(0, 1fr) auto auto;
  gap: 6px 18px;
}
.review-brief h3 { grid-area: 1 / 1; font-size: 15px; }
.review-brief .meta { grid-area: 2 / 1; }
.review-brief .review-toggle { grid-area: 1 / 2 / 3 / 3; align-self: center; font-size: 14px; }
.review-brief .review-actions { grid-area: 1 / 3 / 3 / 4; align-self: center; }
.review-brief > :not(h3, .meta, .review-toggle, .review-actions) { grid-column: 1 / -1; }
@media (max-width: 760px) {
  .library-admin .review-toolbar .controls { width: 100%; justify-content: space-between; }
  .library-admin .review-toolbar .controls label { flex-direction: column; align-items: flex-start; }
  .review-brief.review-item { grid-template-columns: minmax(0, 1fr) auto; }
  .review-brief .meta, .review-brief h3 { grid-column: 1 / -1; }
  .review-brief .review-toggle { grid-area: 3 / 1; padding-left: 0; }
  .review-brief .review-actions { grid-area: 3 / 2; }
}
.review-tags { display: flex; flex-wrap: wrap; gap: 5px; }
.review-tags span { padding: 3px 8px; border-radius: 6px; background: var(--brand-soft); color: var(--brand); font-size: 13px; }
.review-item:first-of-type,
.term-list {
  margin-top: 16px;
}
.review-item h3,
.review-item p,
.poll-options {
  margin: 0;
}
.content-text,
.response {
  white-space: pre-wrap;
  line-height: 1.7;
}
.review-image {
  max-height: 160px;
  max-width: 100%;
  border-radius: var(--radius-control);
}
.term-list {
  list-style: none;
  padding: 0;
}
.term-list li {
  display: flex;
  align-items: center;
  gap: 12px;
  overflow-wrap: anywhere;
}
.term-list li button {
  margin-left: auto;
}
.state {
  border-radius: 4px;
  padding: 3px 8px;
  font-size: 12px;
  background: var(--surface-muted);
}
.published,
.review-notice {
  color: var(--success);
}
.published {
  background: var(--success-soft);
}
.pending {
  color: var(--warning);
  background: var(--warning-soft);
}
.resolution-form {
  display: grid;
  gap: 8px;
  width: min(100%, 620px);
}
.resolution-form textarea {
  display: block;
  width: 100%;
  min-height: 76px;
  margin-top: 6px;
}
.list-footer {
  padding-top: 14px;
  border-top: 1px solid var(--line);
}
</style>
