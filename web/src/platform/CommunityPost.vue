<script setup lang="ts">
import { computed, ref } from 'vue';
import { api } from './api';
import { portalTime } from './portal';
import Icon from '../preview/PlatformIcon.vue';
import CommunityDiscussion from './CommunityDiscussion.vue';
import CommunitySheet from './CommunitySheet.vue';
import CommunityBallot from './CommunityBallot.vue';
import CommunityPollShare from './CommunityPollShare.vue';
import { pollHash } from './pollLink';
import CommunityAnimatedEmoji from './CommunityAnimatedEmoji.vue';
import CommunityMessageBody from './CommunityMessageBody.vue';
import { channels, forumStatuses, reactionLabels, type ForumPost } from './community';

/** 当前已通过权限过滤的动态，数据由上层随筛选刷新。 */
const props = defineProps<{ post: ForumPost; inPolls?: boolean; detail?: boolean }>();
/** 写操作后传回最新动态，供所在列表和热议榜更新。 */
const emit = defineEmits<{ updated: [post: ForumPost] }>();
/** 只允许在可公开参与的帖子上发表评论、投票、表态。 */
const published = computed(() => props.post.status === 'PUBLISHED');
/** 话题和本人是否投过票均以当前服务端记录为准。 */
const topic = computed(() => channels.find(item => item.code === props.post.channel));
const expanded = ref(false), visited = ref(false), busy = ref(false), error = ref('');
/** 从服务端读取最新计数，避免并发投票和表态覆盖他人的统计。 */
async function refreshPost() {
  const latest = await api<ForumPost>(`/community/posts/${props.post.id}`);
  emit('updated', latest);
}
/** 表态传入明确开关值；单选投票提交服务器分配的选项标识。 */
async function participate(path: string, data: object) {
  if (busy.value) return;
  busy.value = true; error.value = '';
  try {
    await api(`/community/posts/${props.post.id}/${path}`, { method: 'PUT', body: JSON.stringify(data) });
    await refreshPost();
  } catch (e) { error.value = (e as Error).message; }
  finally { busy.value = false; }
}
</script>
<template>
  <article class="forum-card forum-post">
    <header class="forum-post-head">
      <span class="forum-avatar" :class="{ 'is-anon': post.anonymous }" aria-hidden="true">{{ post.anonymous ? '🎭' : post.displayName.slice(-1) }}</span>
      <div class="forum-person">
        <strong>{{ post.displayName }}</strong>
        <small>{{ post.anonymous ? '匿名马甲' : (post.departmentName || '实名动态') }}<span class="forum-dot">·</span><a v-if="!inPolls && published" :href="'#/community?post='+post.id" aria-label="打开动态详情"><time :datetime="post.createdAt">{{ portalTime(post.createdAt) }}</time></a><time v-else :datetime="post.createdAt">{{ portalTime(post.createdAt) }}</time></small>
      </div>
      <span class="forum-topic-badge">{{ post.formKind==='SURVEY'?'问卷调查':post.kind==='POLL'?'社区投票':topic?.icon+' '+topic?.name }}</span>
      <CommunityPollShare v-if="published && post.maxChoices" :key="post.id" :id="post.id" :title="post.title" :survey="post.formKind==='SURVEY'" />
    </header>
    <div class="forum-post-copy">
      <span v-if="!published" class="forum-status">{{ forumStatuses[post.status] }}</span>
      <h3 v-if="post.title && (inPolls || post.title !== post.body)"><CommunityMessageBody compact :body="post.title" /></h3>
      <CommunityMessageBody v-if="!inPolls || post.body!==post.title" :body="post.body"/>
      <a v-if="post.hasImage" class="forum-post-image" :href="'/api/v1/community/posts/' + post.id + '/image'" target="_blank" rel="noopener" aria-label="打开动态配图">
        <img :src="'/api/v1/community/posts/' + post.id + '/image'" loading="lazy" alt="动态配图"/>
      </a>
    </div>
    <div v-if="post.tags?.length" class="forum-post-tags" aria-label="帖子标签">
      <span v-for="name in post.tags" :key="name"># {{ name }}</span>
    </div>
    <CommunitySheet v-if="post.formKind && inPolls && published" :key="post.id" :post="post" :detail="detail" @updated="emit('updated',$event)" />
    <CommunityBallot v-else-if="post.maxChoices && inPolls && !post.formKind" :post="post" @updated="emit('updated',$event)"/>
    <a v-else-if="post.maxChoices && published" class="forum-tool" :href="pollHash(post.id)"><Icon name="chart" :size="16"/>查看投票 · {{ post.voters }} 人参与</a>
    <footer v-if="published" class="forum-post-actions">
      <div class="forum-inline">
        <button v-for="r in post.reactions" :key="r.code" class="forum-react" type="button" :disabled="busy" :aria-pressed="r.selected"
          :aria-label="reactionLabels[r.code].text + ' ' + r.count" @click="participate('reactions/' + r.code, { selected: !r.selected })">
          <CommunityAnimatedEmoji :symbol="reactionLabels[r.code].emoji"/><span class="forum-react-label">{{ reactionLabels[r.code].text }}</span> {{ r.count }}
        </button>
      </div>
      <button class="forum-text" type="button" :aria-expanded="expanded" @click="expanded = !expanded; visited = true"><Icon name="message" :size="15"/>评论 {{ post.commentCount }}</button>
    </footer>
    <CommunityDiscussion v-if="visited && published" v-show="expanded" :post="post" :active="expanded" @updated="emit('updated', $event)"/>
    <p v-if="error" role="alert" class="form-error">{{ error }}</p>
  </article>
</template>
