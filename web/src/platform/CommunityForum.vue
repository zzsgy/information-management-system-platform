<script setup lang="ts">
import CommunityMessageBody from "./CommunityMessageBody.vue";
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import Icon from '../preview/PlatformIcon.vue';
import { api, profile } from './api';
import CommunityComposer from './CommunityComposer.vue';
import CommunityPost from './CommunityPost.vue';
import CommunityTagFilters from './CommunityTagFilters.vue';
import { channels, type CommunityTag, type ForumOverview, type ForumPage, type ForumPost, type ForumReceipt } from './community';
import './community.css';
import './communityTags.css';

/** 公开动态按频道和发言身份组合筛选，本人动态可查看审核状态。 */
const props = defineProps<{ postId: string }>();
const tabs = [
  { id: 'all', label: '综合热议' }, { id: 'anon', label: '只看匿名' },
  { id: 'real', label: '只看实名' }, { id: 'mine', label: '我的动态' },
] as const;
const tab = ref<typeof tabs[number]['id']>('all'), channel = ref('');
const search = defineModel<string>('search', { required: true });
watch(search, scheduleSearch, { flush: 'sync' });
defineExpose({ submitSearch: () => loadPosts() });
/** 标签仅作用于其所属分类，切换大类时恢复浏览该分类的全部动态。 */
const selectedTag = ref<CommunityTag | null>(null);
function selectChannel(code: string) {
  channel.value = code; selectedTag.value = null; void loadPosts();
}
function selectTag(tag: CommunityTag | null) { selectedTag.value = tag; void loadPosts(); }
/** 帖流、榜单及当前单帖详情分别加载，以便独立重试。 */
const posts = ref<ForumPost[]>([]), overview = ref<ForumOverview>(), detail = ref<ForumPost | null>(null);
const loading = ref(true), error = ref(''), overviewError = ref(''), notice = ref('');
const page = ref(1), total = ref(0), pageSize = 10;
const feedStart = ref<HTMLElement>();
/** 防止连续搜索或切换频道时旧结果替换新页。 */
let generation = 0, overviewGeneration = 0, searchTimer: ReturnType<typeof setTimeout> | undefined;
/** 仅显示本次接口实际返回的公开数量。 */
const channelCounts = computed(() => Object.fromEntries((overview.value?.channels || []).map(item => [item.code, item.count])));
const allCount = computed(() => (overview.value?.channels || []).reduce((sum, item) => sum + item.count, 0));

/** 刷新话题公开计数、热议榜及已办结回音。 */
async function loadOverview() {
  const request = ++overviewGeneration;
  try {
    const result = await api<ForumOverview>('/community/overview');
    if (request === overviewGeneration) { overview.value = result; overviewError.value = ''; }
  } catch (e) { if (request === overviewGeneration) overviewError.value = (e as Error).message; }
}
/** 从服务端取分页动态；仅当前请求能改变加载状态。 */
async function loadPosts(target = 1) {
  clearTimeout(searchTimer);
  const request = ++generation;
  detail.value = null; loading.value = true; error.value = ''; posts.value = [];
  const params = new URLSearchParams({ page: String(target), pageSize: String(pageSize),
    identity: tab.value === 'mine' ? 'all' : tab.value, scope: tab.value === 'mine' ? 'mine' : 'all' });
  if (channel.value) params.set('channel', channel.value);
  if (selectedTag.value) params.set('tagId', selectedTag.value.id);
  if (search.value.trim()) params.set('q', search.value.trim());
  try {
    const result = await api<ForumPage<ForumPost>>('/community/posts?' + params.toString());
    if (request !== generation) return;
    posts.value = result.items; total.value = result.total; page.value = target;
  } catch (e) { if (request === generation) error.value = (e as Error).message; }
  finally { if (request === generation) loading.value = false; }
}
/** 间隔搜索输入时才发请求，按回车可立即查询。 */
function scheduleSearch() {
  clearTimeout(searchTimer);
  ++generation;
  loading.value = true;
  searchTimer = setTimeout(() => { void loadPosts(); }, 280);
}
/** 榜单指向对应帖子，返回时回到原有筛选页。 */
async function openPost(id: string) {
  clearTimeout(searchTimer);
  const request = ++generation;
  error.value = ''; loading.value = true; detail.value = null;
  try {
    const result = await api<ForumPost>('/community/posts/' + id);
    if (request !== generation) return;
    detail.value = result;
    // 独立写入显式浏览；列表加载、表态后的数据刷新均不会产生点击。
    if (result.kind === 'POST' && result.status === 'PUBLISHED') {
      void api('/community/posts/' + id + '/view', {method: 'PUT'}, false)
        .then(() => loadOverview()).catch(() => { /* 浏览统计失败时保留已打开的内容。 */ });
    }
    await nextTick(); feedStart.value?.focus({ preventScroll: true }); feedStart.value?.scrollIntoView({ block: 'nearest' });
  } catch (e) { if (request === generation) error.value = (e as Error).message; }
  finally { if (request === generation) loading.value = false; }
}
/** 发帖后让当前作者立即看到发布或待审结果。 */
function published(receipt: ForumReceipt) {
  notice.value = receipt.status === 'PENDING' ? '含图动态已提交审核，可在「我的动态」查看进度。' : '动态已发布。';
  tab.value = receipt.status === 'PENDING' ? 'mine' : 'all'; search.value = ''; channel.value = ''; selectedTag.value = null;
  void loadPosts(); void loadOverview();
}
/** 局部替换交互后的帖子，保留回复草稿及当前展开状态。 */
function updatePost(post: ForumPost) {
  if (detail.value?.id === post.id) detail.value = post;
  posts.value = posts.value.map(item => item.id === post.id ? post : item);
  void loadOverview();
}
onMounted(() => { if (props.postId) void openPost(props.postId); else void loadPosts(); void loadOverview(); });
onBeforeUnmount(() => { clearTimeout(searchTimer); ++generation; ++overviewGeneration; });
</script>
<template>
  <section class="community-forum">

    <div class="forum-layout">
      <aside class="forum-left">
        <nav class="forum-card forum-section forum-channels" aria-label="话题广场">
          <h2>话题广场</h2>
          <button type="button" :aria-pressed="!channel" @click="selectChannel('')"><span class="forum-chan-icon">🔥</span><span>全部动态</span><small v-if="overview">{{ allCount }}</small></button>
          <button v-for="c in channels" :key="c.code" type="button" :aria-pressed="channel === c.code" @click="selectChannel(c.code)">
            <span class="forum-chan-icon">{{ c.icon }}</span><span>{{ c.name }}</span><small v-if="overview">{{ channelCounts[c.code] ?? 0 }}</small>
          </button>
        </nav>
        <div class="forum-card forum-section forum-privacy"><Icon name="shield" :size="23"/><h2>匿名马甲保护</h2><p>每次匿名发帖或评论都会分配一个新马甲。其他同事看到的是这次发言的花名。</p></div>
      </aside>
      <div class="forum-center">
        <CommunityComposer @published="published"/>
        <p v-if="notice" class="forum-success" role="status">{{ notice }}<button type="button" class="forum-text" aria-label="关闭提示" @click="notice = ''"><Icon name="close" :size="14"/></button></p>
        <div ref="feedStart" tabindex="-1" class="forum-feed-nav">
          <nav v-if="!detail" class="forum-feed-tabs" aria-label="动态筛选">
            <button v-for="t in tabs" :key="t.id" type="button" :aria-pressed="tab === t.id" @click="tab = t.id; loadPosts()">{{ t.label }}</button>
          </nav>
          <a v-else-if="props.postId" class="forum-text" href="#/community">← 返回动态列表</a>
          <button v-else type="button" class="forum-text" @click="loadPosts(page)">← 返回动态列表</button>
        </div>
        <CommunityTagFilters v-if="channel && !detail" :key="channel" :channel="channel" :selected="selectedTag" @select="selectTag"/>
        <p v-if="error" role="alert" class="form-error">{{ error }} <button class="forum-text" type="button" @click="loadPosts(page)">重新读取动态</button></p>
        <CommunityPost v-if="detail" :key="detail.id" :post="detail" @updated="updatePost"/>
        <div v-else-if="loading" class="forum-card forum-empty" role="status">正在读取动态…</div>
        <template v-else-if="!error">
          <CommunityPost v-for="p in posts" :key="p.id" :post="p" @updated="updatePost"/>
          <div v-if="!posts.length" class="forum-card forum-empty">
            <span class="forum-empty-icon"><Icon name="message" :size="24"/></span><strong>{{ search.trim() ? '没有找到相关动态' : '暂无动态' }}</strong>
            <span>{{ search.trim() ? '可以更换关键词或话题。' : tab === 'mine' ? '你发布的动态将在这里展示。' : '分享一个想法，开启这个话题的讨论。' }}</span>
          </div>
          <nav v-if="total > pageSize" class="forum-pager" aria-label="动态分页">
            <button class="secondary" :disabled="page <= 1" @click="loadPosts(page - 1)">上一页</button>
            <span>第 {{ page }} / {{ Math.ceil(total / pageSize) }} 页</span>
            <button class="secondary" :disabled="page * pageSize >= total" @click="loadPosts(page + 1)">下一页</button>
          </nav>
        </template>
      </div>
      <aside class="forum-right">
        <section class="forum-card forum-section">
          <h2>我的社区双身份</h2>
          <div class="forum-identities">
          <div class="forum-id"><span class="forum-id-icon"><Icon name="user" :size="18"/></span><div><strong>{{ profile?.user.name }}</strong><small>实名身份</small></div></div>
          <div class="forum-id forum-id-anon"><span class="forum-id-icon">🎭</span><div><strong>匿名马甲</strong><small>每条发言独立分配</small></div></div>
          </div>
        </section>
        <p v-if="overviewError" role="alert" class="form-error">{{ overviewError }} <button class="forum-text" @click="loadOverview">重试</button></p>
        <section class="forum-card forum-section"><h2><span aria-hidden="true">🔥</span> 热议吃瓜榜 <small class="forum-period">近 30 天</small></h2>
          <ol v-if="overview?.hot.length" class="forum-ranking"><li v-for="(p, index) in overview.hot" :key="p.id">
            <button @click="openPost(p.id)"><b>{{ index + 1 }}</b><span><CommunityMessageBody compact :body="p.title" /></span><small :title="'热度 ' + p.heat">{{ p.heat }}</small></button>
          </li></ol><p v-else-if="overview" class="forum-side-empty">近 30 天暂无热议动态</p>
        </section>
        <section class="forum-card forum-section"><h2><span aria-hidden="true">📣</span> 建议回音壁</h2>
          <button v-for="p in overview?.echo" :key="p.id" type="button" class="forum-echo" @click="openPost(p.id)">
            <strong><CommunityMessageBody compact :body="p.title" /></strong><small><Icon name="check" :size="13"/>已办结</small><span><CommunityMessageBody compact :body="p.resolution || ''" /></span>
          </button><p v-if="overview && !overview.echo.length" class="forum-side-empty">暂无已办结的建议</p>
        </section>
      </aside>
    </div>
  </section>
</template>
