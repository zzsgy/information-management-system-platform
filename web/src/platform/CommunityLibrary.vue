<script setup lang="ts">
import { ref, watch } from "vue";
import { api, query } from "./api";
import {pollHash} from "./pollLink";
import "./pollSheet.css";
import CommunityPost from "./CommunityPost.vue";
import CommunityPollEditor from "./CommunityPollEditor.vue";
import {
  type ForumPost,
  type ForumPage,
} from "./community";

/** 投票列表和独立投票详情共用筛选与分页。 */
const props = defineProps<{ article: string }>();
const tabs = [["all", "全部投票"], ["open", "进行中"], ["upcoming", "未开始"], ["closed", "已截止"], ["joined", "我参与的"], ["created", "我发起的"]];
const scope = ref("all"),
  page = ref(1),
  q = ref(""),
  search = ref(""),
  total = ref(0),
  loading = ref(false),
  error = ref(""),
  notice = ref("");
const posts = ref<ForumPost[]>([]),
  detail = ref<ForumPost | null>(null),
  revision = ref(0);
const editing = ref(false);

function browse(tab: string) {
  editing.value = false;
  scope.value = tab;
  page.value = 1;
  q.value = "";
  search.value = "";
  notice.value = "";
  revision.value++;
}
const kind = ref<"POLL"|"SURVEY">("POLL");
function edit(mode:"POLL"|"SURVEY") {
  kind.value = mode;
  editing.value = true;
  error.value = "";
  notice.value = "";
}
function saved(id:string) {
  editing.value=false;
  location.hash=pollHash(id);
}
function setSearch() {
  search.value = q.value.trim();
  page.value = 1;
  revision.value++;
}
watch(
  [scope, page, search, revision, () => props.article],
  async (_, __, cleanup) => {
    let live = true;
    cleanup(() => {
      live = false;
    });
    loading.value = true;
    error.value = "";
    detail.value = null;
    posts.value = [];
    try {
      if (props.article) {
        editing.value = false;
        const post = await api<ForumPost>(
          "/community/posts/" + encodeURIComponent(props.article),
        );
        if (!post.maxChoices)
          throw new Error("内容不存在");
        if (live) detail.value = post;
      } else {
        const params = query({
          section: "polls",
          page: page.value,
          pageSize: 12,
          q: search.value,
          pollState: scope.value,
        });
        const data = await api<ForumPage<ForumPost>>(
          "/community/posts?" + params,
        );
        if (live) {
          posts.value = data.items;
          total.value = data.total;
        }
      }
    } catch (e) {
      if (live) error.value = (e as Error).message;
    } finally {
      if (live) loading.value = false;
    }
  },
  { immediate: true },
);
function update(post: ForumPost) {
  if (detail.value?.id === post.id) detail.value = post;
  posts.value = posts.value.map((p) => (p.id === post.id ? post : p));
}
</script>
<template>
  <section class="hub-library">
    <aside class="forum-card hub-rail">
      <h2>投票广场</h2>
      <a
        v-if="article"
        href="#/community?section=polls"
        class="forum-text"
        >← 返回投票列表</a
      >
      <template v-else
        ><button
          v-for="[id, label] in tabs"
          :key="id"
          :aria-pressed="scope === id"
          @click="browse(id)"
        >
          {{ label }}
        </button></template
      >
    </aside>
    <div class="hub-main">
      <CommunityPost
        v-if="detail"
        :post="detail"
        detail
        in-polls
        @updated="update"
      />
      <CommunityPollEditor
        v-else-if="editing"
        :kind="kind"
        @published="saved"
        @cancel="editing = false"
      />
      <template v-else-if="!article">
        <div class="forum-card hub-toolbar">
          <div>
            <h2>投票与问卷</h2>
            <p>一个主题可设置多道题，提交后按题统计。</p>
          </div>
          <div class="sheet-row"><button class="secondary" @click="edit('SURVEY')">创建问卷</button><button class="primary" @click="edit('POLL')">发起投票</button></div>
        </div>
        <form
          class="hub-inline"
          role="search"
          @submit.prevent="setSearch"
        >
          <input
            v-model="q"
            type="search"
            maxlength="100"
            aria-label="搜索投票"
            placeholder="搜索投票或问卷主题"
          /><button class="secondary">搜索</button>
        </form>
        <p v-if="notice" role="status">{{ notice }}</p>
        <CommunityPost
          v-for="post in posts"
          :key="post.id"
          :post="post"
          in-polls
          @updated="update"
        />
        <p v-if="!loading && !error && !posts.length" class="forum-card hub-empty">当前没有符合条件的投票。</p>
        <div v-if="total > 12" class="hub-inline">
          <button class="secondary" :disabled="page <= 1" @click="page--">
            上一页</button
          >{{ page }} / {{ Math.ceil(total / 12)
          }}<button
            class="secondary"
            :disabled="page * 12 >= total"
            @click="page++"
          >
            下一页
          </button>
        </div>
      </template>
      <p v-if="loading && !editing" role="status">正在读取…</p>
      <p v-if="error" role="alert" class="form-error">
        {{ error }}
        <button class="forum-text" @click="revision++">重新读取</button>
      </p>
    </div>
  </section>
</template>
