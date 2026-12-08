<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { api, ApiError } from './api';
import { portalTime } from './portal';
import Icon from '../preview/PlatformIcon.vue';
import CommunityEmojiPicker from './CommunityEmojiPicker.vue';
import CommunityAnimatedEmoji from './CommunityAnimatedEmoji.vue';
import CommunityMessageBody from './CommunityMessageBody.vue';
import { favoriteImages, favoriteImageSource } from './communityFavorites';
import { channels, forumStatuses, reactionLabels, type ForumComment, type ForumPage, type ForumPost, type ForumReceipt } from './community';

/** 当前已通过权限过滤的动态，数据由上层随筛选刷新。 */
const props = defineProps<{ post: ForumPost }>();
/** 写操作后传回最新动态，供所在列表和热议榜更新。 */
const emit = defineEmits<{ updated: [post: ForumPost] }>();
/** 只允许在可公开参与的帖子上发表评论、投票、表态。 */
const published = computed(() => props.post.status === 'PUBLISHED');
/** 话题和本人是否投过票均以当前服务端记录为准。 */
const topic = computed(() => channels.find(item => item.code === props.post.channel));
const voted = computed(() => props.post.options.some(option => option.selected));
const voteCount = computed(() => props.post.options.reduce((sum, option) => sum + option.votes, 0));
/** 每篇动态独立保存评论编辑身份及草稿。 */
const expanded = ref(false), anonymous = ref(false), draft = ref('');
/** 评论可附一张本人收藏图，文字和图片均由服务端共同审核。 */
const favoriteImageId = ref('');
/** 其他编辑器移除同一收藏时，当前草稿一起清除失效的图片引用。 */
watch(favoriteImages, images => {
  if (favoriteImageId.value && !images.some(item => item.id === favoriteImageId.value)) favoriteImageId.value = '';
});
/** 保留当前评论编辑器和打开表情面板的按钮，插入后恢复本条草稿的选区。 */
const picking = ref(false), editor = ref<HTMLTextAreaElement>(), emojiTrigger = ref<HTMLButtonElement>();
const rows = ref<ForumComment[]>([]), page = ref(1), total = ref(0);
/** 每页评论数，以及异步刷新请求代次。 */
const pageSize = 10;
let commentLoad = 0;
/** 操作期间阻止重复点击；公告提示与失败信息分开朗读。 */
const loading = ref(false), busy = ref(false), error = ref(''), notice = ref('');
/** 相同草稿发生网络错误可复用操作号查询最终结果。 */
let attempt: { json: string; id: string } | undefined;

/** 展开评论时获取公开评论和本人可查看的审核中记录。 */
async function loadComments(target: number) {
  const request = ++commentLoad;
  loading.value = true;
  error.value = '';
  try {
    const result = await api<ForumPage<ForumComment>>(`/community/posts/${props.post.id}/comments?page=${target}&pageSize=${pageSize}`);
    if (request !== commentLoad) return;
    rows.value = result.items; total.value = result.total; page.value = target;
  } catch (e) { if (request === commentLoad) error.value = (e as Error).message; }
  finally { if (request === commentLoad) loading.value = false; }
}
/** 从服务端读取最新计数，避免并发投票和表态覆盖他人的统计。 */
async function refreshPost() {
  const latest = await api<ForumPost>(`/community/posts/${props.post.id}`);
  emit('updated', latest);
}
/** 提交独立身份的评论，服务端决定审核状态与新马甲。 */
async function comment() {
  if (busy.value || (!draft.value.trim() && !favoriteImageId.value)) return;
  error.value = ''; notice.value = ''; busy.value = true;
  const json = JSON.stringify({ body: draft.value.trim(), anonymous: anonymous.value,
    ...(favoriteImageId.value ? { favoriteImageId: favoriteImageId.value } : {}) });
  if (attempt?.json !== json) attempt = { json, id: crypto.randomUUID() };
  try {
    const result = await api<ForumReceipt>(`/community/posts/${props.post.id}/comments`, {
      method: 'POST', headers: { 'X-Operation-Id': attempt.id }, body: json,
    });
    notice.value = result.status === 'PENDING' ? '含图评论已提交审核，通过后其他同事即可看到。'
      : anonymous.value ? `已使用马甲「${result.displayName}」发表评论。` : '评论已发布。';
    draft.value = ''; favoriteImageId.value = ''; attempt = undefined; picking.value = false;
    await Promise.all([loadComments(1), refreshPost()]);
  } catch (e) {
    error.value = e instanceof ApiError && e.code === 'COMMUNITY_TERM_BLOCKED'
      ? '评论包含敏感词，请修改后重新提交。' : (e as Error).message;
  }
  finally { busy.value = false; }
}
/** 表态传入明确开关值；单选投票提交服务器分配的选项标识。 */
async function participate(path: string, data: object) {
  if (busy.value) return;
  busy.value = true; error.value = ''; notice.value = '';
  try {
    await api(`/community/posts/${props.post.id}/${path}`, { method: 'PUT', body: JSON.stringify(data) });
    await refreshPost();
  } catch (e) { error.value = (e as Error).message; }
  finally { busy.value = false; }
}
/** 开关评论区；再次展开时从第一页获取最新讨论。 */
function toggleComments() {
  expanded.value = !expanded.value;
  picking.value = false;
  if (expanded.value) void loadComments(1);
}
</script>
<template>
  <article class="forum-card forum-post">
    <header class="forum-post-head">
      <span class="forum-avatar" :class="{ 'is-anon': post.anonymous }" aria-hidden="true">{{ post.anonymous ? '🎭' : post.displayName.slice(-1) }}</span>
      <div class="forum-person">
        <strong>{{ post.displayName }}</strong>
        <small>{{ post.anonymous ? '匿名马甲' : (post.departmentName || '实名动态') }}<span class="forum-dot">·</span><time :datetime="post.createdAt">{{ portalTime(post.createdAt) }}</time></small>
      </div>
      <span class="forum-topic-badge">{{ topic?.icon }} {{ topic?.name }}</span>
    </header>
    <div class="forum-post-copy">
      <span v-if="!published" class="forum-status">{{ forumStatuses[post.status] }}</span>
      <h3 v-if="post.title && post.title !== post.body">{{ post.title }}</h3>
      <CommunityMessageBody :body="post.body"/>
      <a v-if="post.hasImage" class="forum-post-image" :href="'/api/v1/community/posts/' + post.id + '/image'" target="_blank" rel="noopener" aria-label="打开动态配图">
        <img :src="'/api/v1/community/posts/' + post.id + '/image'" loading="lazy" alt="动态配图"/>
      </a>
    </div>
    <div v-if="post.tags?.length" class="forum-post-tags" aria-label="帖子标签">
      <span v-for="name in post.tags" :key="name"># {{ name }}</span>
    </div>
    <section v-if="post.options.length" class="forum-poll">
      <div class="forum-line"><strong><Icon name="chart" :size="16"/> 单选投票</strong><small>{{ voteCount }} 人参与</small></div>
      <button v-for="option in post.options" :key="option.id" type="button" :disabled="busy || voted || !published"
        class="forum-ballot" :class="{ chosen: option.selected }" @click="participate('vote', { optionId: option.id })">
        <span>{{ option.label }}</span><small>{{ option.selected ? '已选 · ' : '' }}{{ option.votes }} 票</small>
      </button>
    </section>
    <footer v-if="published" class="forum-post-actions">
      <div class="forum-inline">
        <button v-for="r in post.reactions" :key="r.code" class="forum-react" type="button" :disabled="busy" :aria-pressed="r.selected"
          :aria-label="reactionLabels[r.code].text + ' ' + r.count" @click="participate('reactions/' + r.code, { selected: !r.selected })">
          <CommunityAnimatedEmoji :symbol="reactionLabels[r.code].emoji"/><span class="forum-react-label">{{ reactionLabels[r.code].text }}</span> {{ r.count }}
        </button>
      </div>
      <button class="forum-text" type="button" :aria-expanded="expanded" @click="toggleComments"><Icon name="message" :size="15"/>评论 {{ post.commentCount }}</button>
    </footer>
    <div v-if="expanded && published" class="forum-discussion">
      <div class="forum-line"><h4>评论</h4><button type="button" class="forum-text" :disabled="loading" @click="loadComments(1)">刷新</button></div>
      <p v-if="loading" class="forum-muted">正在读取评论…</p>
      <p v-else-if="!rows.length && !error" class="forum-muted">还没有评论。</p>
      <div v-for="c in rows" :key="c.id" class="forum-comment">
        <div class="forum-comment-meta"><strong>{{ c.displayName }}</strong><small>{{ c.anonymous ? '匿名马甲' : c.departmentName }}</small><time :datetime="c.createdAt">{{ portalTime(c.createdAt) }}</time></div>
        <span v-if="c.status !== 'PUBLISHED'" class="forum-status">{{ forumStatuses[c.status] }}</span>
        <CommunityMessageBody v-if="c.body" :body="c.body"/>
        <a v-if="c.hasImage" class="forum-post-image" :href="'/api/v1/community/comments/' + c.id + '/image'" target="_blank" rel="noopener" aria-label="打开评论配图">
          <img :src="'/api/v1/community/comments/' + c.id + '/image'" alt="评论配图" loading="lazy"/>
        </a>
      </div>
      <nav v-if="total > pageSize" class="forum-pager" aria-label="评论分页">
        <button class="forum-text" :disabled="loading || page <= 1" @click="loadComments(page - 1)">上一页</button>
        <small>{{ page }} / {{ Math.ceil(total / pageSize) }}</small>
        <button class="forum-text" :disabled="loading || page * pageSize >= total" @click="loadComments(page + 1)">下一页</button>
      </nav>
      <form class="forum-reply" @submit.prevent="comment">
        <textarea ref="editor" v-model="draft" maxlength="1000" rows="2" aria-label="评论内容" placeholder="写下你的评论…" :disabled="busy"/>
        <div v-if="favoriteImageId" class="forum-preview">
          <img :src="favoriteImageSource(favoriteImageId)" alt="待发送评论图片"/>
          <div><strong>收藏的图片表情</strong><small>含图评论经审核后展示</small></div>
          <button type="button" class="forum-tool" aria-label="移除评论图片" :disabled="busy" @click="favoriteImageId = ''"><Icon name="close" :size="15"/></button>
        </div>
        <div class="forum-line">
          <div class="forum-inline">
            <button ref="emojiTrigger" class="forum-tool" type="button" :aria-expanded="picking" :disabled="busy" @click="picking = !picking">😊 表情</button>
            <label class="forum-anon-toggle"><input v-model="anonymous" type="checkbox" :disabled="busy"/><span>匿名评论</span></label>
          </div>
          <button class="primary" type="submit" :disabled="busy || (!draft.trim() && !favoriteImageId)">发表评论</button>
        </div>
        <CommunityEmojiPicker v-if="picking && !busy" :editor="editor" :trigger="emojiTrigger" @close="picking = false" @image="id => favoriteImageId = id"/>
      </form>
    </div>
    <p v-if="notice" role="status" class="forum-success">{{ notice }}</p>
    <p v-if="error" role="alert" class="form-error">{{ error }}</p>
  </article>
</template>
