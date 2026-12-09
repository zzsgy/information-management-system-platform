<script setup lang="ts">
import { onActivated, onDeactivated, ref } from 'vue';
import { api } from './api';
import { portalTime } from './portal';
import type { ForumPost, ForumPage } from './community';

/** 主页取各版面最近十条公开内容，再按时间合并；旧帖所附投票可同时出现在两个版面。 */
const items = ref<ForumPost[]>([]), loading = ref(true), error = ref('');
const names = { POST: '同事圈', POLL: '投票', BLOG: '博客圈' };
let request = 0;
async function refresh() {
  const current = ++request;
  loading.value = true;
  error.value = '';
  try {
    const pages = await Promise.all(['forum', 'polls', 'blogs'].map(section =>
      api<ForumPage<ForumPost>>('/community/posts?section=' + section + '&pageSize=10', {}, false)));
    if (current !== request) return;
    const unique = new Map(pages.flatMap(page => page.items).map(item => [item.id, item]));
    items.value = [...unique.values()].sort((a, b) =>
      Date.parse(b.createdAt) - Date.parse(a.createdAt) || b.id.localeCompare(a.id)).slice(0, 10);
  } catch (failure) {
    if (current === request) error.value = (failure as Error).message;
  } finally {
    if (current === request) loading.value = false;
  }
}
/** 每个入口直接打开该内容；工作台返回时刷新，下架内容及时移除。 */
function href(post: ForumPost) {
  const key = post.kind === 'BLOG' ? 'section=blogs&article=' : post.kind === 'POLL' ? 'section=polls&poll=' : 'post=';
  return '#/community?' + key + post.id;
}
onActivated(refresh);
onDeactivated(() => { request++; });
</script>
<template>
  <div class="community-headlines">
    <p v-if="error" role="alert">{{ error }} <button class="text-button" @click="refresh">重试</button></p>
    <ol v-else-if="items.length" aria-label="社区最新发布">
      <li v-for="item in items" :key="item.id"><a :href="href(item)">
        <span class="headline-type">{{ names[item.kind] }}</span>
        <span class="headline-title">{{ item.title || item.body || '图片动态' }}</span>
        <time :datetime="item.createdAt" :title="portalTime(item.createdAt)">{{ portalTime(item.createdAt).split(' ')[0] }}</time>
      </a></li>
    </ol>
    <p v-else role="status">{{ loading ? '正在读取社区动态…' : '暂无已发布的社区内容。' }}</p>
  </div>
</template>
<style scoped>
.community-headlines ol { list-style: none; padding: 0; margin: 0; }
.community-headlines li + li { border-top: 1px solid var(--line); }
.community-headlines a { display: grid; grid-template-columns: 3.7em minmax(0,1fr) auto; align-items: center; gap: 12px; min-height: 36px; padding: 4px; color: var(--ink); text-decoration: none; }
.community-headlines a:is(:hover,:focus-visible) .headline-title { color: var(--brand); text-decoration: underline; }
.headline-title { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.headline-type { text-align: center; background: var(--brand-soft); color: var(--brand-hover); border-radius: 4px; font-size: .77rem; }
.community-headlines time,.community-headlines p { color: var(--text-secondary); font-size: .83rem; }
</style>
