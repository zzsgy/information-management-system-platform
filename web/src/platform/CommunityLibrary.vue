<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { api, query } from "./api";
import { portalTime } from "./portal";
import CommunityPost from "./CommunityPost.vue";
import CommunityDiscussion from "./CommunityDiscussion.vue";
import { CommunityBlogBody } from "./blogMarkdown";
import CommunityPollEditor from "./CommunityPollEditor.vue";
import CommunityBlogEditor from "./CommunityBlogEditor.vue";
import {
  forumStatuses,
  type ForumPost,
  type ForumPage,
  type ForumStatus,
} from "./community";

/** 投票使用可直接参与的卡片，博客按摘要阅读，私稿目录仅访问本人接口。 */
const props = defineProps<{ section: "polls" | "blogs"; article: string }>();
interface DraftRow {
  id: string;
  title: string;
  version: number;
  submittedVersion: number;
  updatedAt: string;
  status: ForumStatus | null;
}
const polls = computed(() => props.section === "polls");
const tabs = computed(() =>
  polls.value
    ? [
        ["all", "全部投票"],
        ["open", "进行中"],
        ["closed", "已截止"],
        ["joined", "我参与的"],
        ["created", "我发起的"],
      ]
    : [
        ["all", "最新文章"],
        ["mine", "我的文章"],
      ],
);
const scope = ref("all"),
  page = ref(1),
  q = ref(""),
  search = ref(""),
  total = ref(0),
  loading = ref(false),
  error = ref(""),
  notice = ref("");
const posts = ref<ForumPost[]>([]),
  drafts = ref<DraftRow[]>([]),
  detail = ref<ForumPost | null>(null),
  revision = ref(0);
const editing = ref(""),
  existing = ref(false);
function browse(tab: string) {
  editing.value = "";
  scope.value = tab;
  page.value = 1;
  q.value = "";
  search.value = "";
  notice.value = "";
  revision.value++;
}
function edit(id = "") {
  existing.value = Boolean(id);
  editing.value = id || crypto.randomUUID();
  error.value = "";
  notice.value = "";
}
function saved() {
  browse(polls.value ? "all" : "mine");
  notice.value = polls.value
    ? "投票已发布。"
    : "文章已提交审核，可在「我的文章」查看进度。";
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
    drafts.value = [];
    try {
      if (props.article) {
        editing.value = "";
        const post = await api<ForumPost>(
          "/community/posts/" + encodeURIComponent(props.article),
        );
        if (polls.value ? !post.maxChoices : post.kind !== "BLOG")
          throw new Error("内容不存在");
        if (live) detail.value = post;
      } else if (!polls.value && scope.value === "mine") {
        const data = await api<ForumPage<DraftRow>>(
          "/community/blogs/mine?page=" + page.value,
        );
        if (live) {
          drafts.value = data.items;
          total.value = data.total;
        }
      } else {
        const params = query({
          section: props.section,
          page: page.value,
          pageSize: 12,
          q: search.value,
          ...(polls.value ? { pollState: scope.value } : {}),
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
      <h2>{{ polls ? "投票广场" : "博客圈" }}</h2>
      <a
        v-if="article"
        :href="'#/community?section=' + section"
        class="forum-text"
        >← 返回{{ polls ? "投票" : "博客" }}列表</a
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
        v-if="detail && polls"
        :post="detail"
        in-polls
        @updated="update"
      />
      <article v-else-if="detail" class="forum-card hub-article">
        <h2>{{ detail.title }}</h2>
        <p class="muted">
          {{ detail.displayName }} · {{ portalTime(detail.createdAt) }}
        </p>
        <CommunityBlogBody :value="detail.body" :image-base="'/api/v1/community/blogs/' + detail.id + '/images'" />
        <CommunityDiscussion v-if="detail.status === 'PUBLISHED'" :key="detail.id" :post="detail" @updated="update" />
      </article>
      <CommunityBlogEditor
        v-else-if="editing && !polls"
        :key="editing"
        :id="editing"
        :existing="existing"
        @done="saved"
        @cancel="browse('mine')"
      />
      <CommunityPollEditor
        v-else-if="editing && polls"
        @published="saved"
        @cancel="editing = ''"
      />
      <template v-else-if="!article">
        <div class="forum-card hub-toolbar">
          <div>
            <h2>
              {{
                polls ? "社区投票" : scope === "mine" ? "我的文章" : "最新文章"
              }}
            </h2>
            <p>
              {{
                polls
                  ? "发起议题、征集选项，一起投票。"
                  : scope === "mine"
                    ? "管理草稿，查看审核进度。"
                    : "同事分享的技能教程、实践笔记和论文解读。"
              }}
            </p>
          </div>
          <button class="primary" @click="edit()">
            {{ polls ? "发起投票" : "写博客" }}
          </button>
        </div>
        <form
          v-if="scope !== 'mine'"
          class="hub-inline"
          role="search"
          @submit.prevent="setSearch"
        >
          <input
            v-model="q"
            type="search"
            maxlength="100"
            :aria-label="polls ? '搜索投票' : '搜索文章'"
            :placeholder="polls ? '搜索投票主题' : '搜索文章标题或正文'"
          /><button class="secondary">搜索</button>
        </form>
        <p v-if="notice" role="status">{{ notice }}</p>
        <CommunityPost
          v-if="polls"
          v-for="post in posts"
          :key="post.id"
          :post="post"
          in-polls
          @updated="update"
        />
        <article
          v-else-if="scope === 'mine'"
          v-for="draft in drafts"
          :key="draft.id"
          class="forum-card hub-summary"
        >
          <small
            >{{ draft.status ? forumStatuses[draft.status] : "草稿"
            }}{{
              draft.status && draft.version > draft.submittedVersion
                ? " · 有未提交的修改"
                : ""
            }}
            · {{ portalTime(draft.updatedAt) }}</small
          >
          <button type="button" class="hub-title" @click="edit(draft.id)">
            {{ draft.title }}
          </button>
        </article>
        <article
          v-else
          v-for="post in posts"
          :key="post.id"
          class="forum-card hub-summary"
        >
          <small
            >{{ post.displayName }} · {{ portalTime(post.createdAt) }}</small
          ><a
            class="hub-title"
            :href="'#/community?section=blogs&article=' + post.id"
            >{{ post.title }}</a
          >
          <p>{{ post.body }}</p>
        </article>
        <p
          v-if="!loading && !error && !posts.length && !drafts.length"
          class="forum-card hub-empty"
        >
          {{
            polls
              ? "当前没有符合条件的投票。"
              : scope === "mine"
                ? "还没有文章，点击「写博客」开始。"
                : "暂无符合条件的公开文章。"
          }}
        </p>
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
