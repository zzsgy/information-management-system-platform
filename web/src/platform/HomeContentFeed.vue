<script setup lang="ts">
import CommunityMessageBody from "./CommunityMessageBody.vue";
import { onActivated, onDeactivated, ref } from "vue";
import Icon from "../preview/PlatformIcon.vue";
import { api } from "./api";
import { channels } from "./community";
import { portalTime } from "./portal";

/** 两张卡片分别请求，单侧失败可单独重试。 */
const props = defineProps<{ section: "community" | "library" }>();
const library = props.section === "library";
const name = library ? "技术文库" : "百林社区";
const entry = library ? "#/technical-library" : "#/community";
interface Headline {
  id: string;
  title: string;
  createdAt: string;
}
interface CommunityHeadline extends Headline {
  kind: "POST" | "POLL";
  channel: string;
}
interface PopularArticle extends Headline {
  articleTopic: string;
  participantCount: number;
}
interface FeedRow extends Headline {
  href: string;
  category: string;
  participantCount?: number;
}
const rows = ref<FeedRow[]>([]);
const loading = ref(true), error = ref("");
let request = 0;

/** 返回工作台时重新读取公开快照，离开前发出的慢请求不能覆盖新结果。 */
async function refresh() {
  const current = ++request;
  loading.value = true;
  error.value = "";
  try {
    let next: FeedRow[];
    if (library) {
      const articles = await api<PopularArticle[]>("/technical-library/popular", {}, false);
      next = articles.map(article => ({
        ...article, href: entry + "?article=" + article.id, category: article.articleTopic,
      }));
    } else {
      const posts = await api<CommunityHeadline[]>("/community/headlines", {}, false);
      next = posts.map(post => ({
        ...post, href: entry + (post.kind === "POLL" ? "?section=polls&poll=" : "?post=") + post.id,
        category: post.kind === "POLL" ? "投票" : channels.find(channel => channel.code === post.channel)?.name || "同事圈",
      }));
    }
    if (current === request) rows.value = next;
  } catch (failure) {
    if (current === request) error.value = (failure as Error).message;
  } finally {
    if (current === request) loading.value = false;
  }
}
onActivated(refresh);
onDeactivated(() => { request++; });
</script>

<template>
  <section class="panel portal-panel home-feed" :aria-labelledby="section + '-title'">
    <div class="portal-heading">
      <h2 :id="section + '-title'"><Icon :name="library ? 'file' : 'message'" :size="18" />{{ name }}</h2>
      <a class="text-button" :href="entry">进入{{ name }} <Icon name="arrow" :size="15" /></a>
    </div>
    <p v-if="error" role="alert">{{ error }} <button class="text-button" @click="refresh">重试</button></p>
    <ol v-else-if="rows.length" :aria-label="library ? '技术文章互动人数排行' : '社区最新发布'">
      <li v-for="(item, index) in rows" :key="item.id">
        <a class="headline" :href="item.href">
          <span v-if="library" class="rank" aria-hidden="true">{{ index + 1 }}</span>
          <span class="headline-copy">
            <strong><CommunityMessageBody compact :body="item.title" /></strong>
            <span class="headline-meta">
              <span class="category">{{ item.category }}</span>
              <span v-if="library" class="participants" title="点赞或发表公开评论的去重人数">{{ item.participantCount }} 人互动</span>
              <time :datetime="item.createdAt" :title="portalTime(item.createdAt)">{{ portalTime(item.createdAt).split(" ")[0] }}</time>
            </span>
          </span>
        </a>
      </li>
    </ol>
    <p v-else role="status">{{ loading ? "正在读取…" : library ? "暂无已发布的技术文章。" : "暂无已发布的社区内容。" }}</p>
  </section>
</template>

<style scoped>
.home-feed h2 { display: flex; align-items: center; gap: 8px; margin: 0; }
.home-feed h2 .p-icon { color: var(--brand); }
.home-feed ol { padding: 0; margin: 0; list-style: none; }
.home-feed li + li { border-top: 1px solid var(--line); }
.headline { display: flex; align-items: flex-start; gap: 8px; padding: 7px 4px; border-radius: 4px; color: var(--ink); text-decoration: none; }
.headline:hover, .headline:focus-visible { background: var(--surface-muted); }
.headline:focus-visible { outline: 2px solid var(--brand); }
.headline-copy { display: grid; flex: 1; min-width: 0; gap: 2px; }
.headline-copy strong { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: .94rem; line-height: 1.4; font-weight: 600; }
.headline-meta { display: flex; align-items: baseline; gap: 8px; color: var(--text-secondary); font-size: .78rem; line-height: 1.4; }
.category { overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.participants, .headline-meta time { flex: none; white-space: nowrap; }
.headline-meta time { margin-inline-start: auto; font-variant-numeric: tabular-nums; }
.rank { flex: none; min-width: 1.5em; line-height: 1.6; text-align: center; font-size: .8rem; font-weight: 650; color: var(--brand-hover); background: var(--brand-soft); border-radius: 4px; }
.home-feed p { color: var(--text-secondary); font-size: .9rem; }
</style>
