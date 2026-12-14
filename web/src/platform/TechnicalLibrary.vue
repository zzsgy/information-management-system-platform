<script lang="ts">
import { reactive } from "vue";
/** 同一标签页切换文章时沿用两侧目录的选择，窄屏的展开菜单单独控制。 */
const readerPanels = reactive({
  catalog: { width: 0, collapsed: false },
  outline: { width: 0, collapsed: false },
});
</script>
<script setup lang="ts">
import CommunityMessageBody from "./CommunityMessageBody.vue";
import {
  computed,
  nextTick,
  onBeforeUnmount,
  onMounted,
  ref,
  watch,
} from "vue";
import Icon from "../preview/PlatformIcon.vue";
import EmptyState from "./EmptyState.vue";
import { api, can } from "./api";
import { portalTime } from "./portal";
import { CommunityBlogBody } from "./blogMarkdown";
import CommunityBlogEditor from "./CommunityBlogEditor.vue";
import CommunityDiscussion from "./CommunityDiscussion.vue";
import ReaderSidebarControls from "./ReaderSidebarControls.vue";
import {
  forumStatuses,
  type ForumPost,
  type ForumPage,
  type ForumStatus,
} from "./community";
import "./community.css";
import "./communityHub.css";
import "./blogEditor.css";
import "./technicalLibrary.css";

const props = defineProps<{ route: string }>();
interface Article extends ForumPost {
  articleTopic: string;
}
interface Draft {
  id: string;
  title: string;
  topic: string;
  status: ForumStatus | null;
  updatedAt: string;
  version: number;
  submittedVersion: number;
}
interface Section {
  id: string;
  text: string;
  level: number;
  element: HTMLElement;
}
const params = new URLSearchParams(props.route.split("?")[1]);
const articleId = params.get("article") || "";
const editId = params.get("edit") || "";
const mode = params.get("mode") || "";
const writing = ["write", "import", "edit"].includes(mode);
const mine = mode === "mine";
const draftId = editId || crypto.randomUUID();
const selectedTopic = params.get("topic") || "";
const queryText = params.get("q") || "";
const search = ref(queryText);
const page = Math.max(1, Number.parseInt(params.get("page") || "1", 10) || 1);
const topics = ref<{ name: string; total: number }[]>([]);
const articles = ref<Article[]>([]),
  drafts = ref<Draft[]>([]),
  detail = ref<Article>();
const total = ref(0),
  loading = ref(true),
  error = ref("");
const body = ref<HTMLElement>(),
  sections = ref<Section[]>([]),
  current = ref("");
const imageDialog = ref<HTMLDialogElement>(),
  enlarged = ref({ src: "", alt: "" });
const catalogOpen = ref(false),
  outlineOpen = ref(false);
// 从列表进入的链接带有页码，跨专题搜索不能被当前文章的专题缩小。首页直达仍按文章专题浏览。
const fromList = params.has("page") || !!queryText;
const topic = computed(() => selectedTopic || (!fromList && detail.value?.articleTopic) || "");
const description = computed(() => mine ? "我的文章" : queryText ? "搜索结果" : topic.value || "全部文章");
const catalogItems = computed(() => [
  { name: "", total: topics.value.reduce((sum, item) => sum + item.total, 0) },
  ...topics.value,
]);
const pageSize = 12;
const pages = computed(() => Math.ceil(total.value / pageSize));
const index = computed(() =>
  articles.value.findIndex((item) => item.id === articleId),
);
/** 阅读者的点赞使用与首页排行一致的 LIKE 表态。 */
const like = computed(() => detail.value?.reactions.find(item => item.code === "LIKE"));
const liking = ref(false), likeError = ref("");
async function toggleLike() {
  const reaction = like.value;
  if (!reaction || liking.value) return;
  liking.value = true;
  likeError.value = "";
  try {
    const result = await api<{ selected: boolean; count: number }>(`/community/posts/${articleId}/reactions/LIKE`, {
      method: "PUT", body: JSON.stringify({ selected: !reaction.selected }),
    });
    if (like.value) Object.assign(like.value, result);
  } catch (failure) {
    likeError.value = (failure as Error).message;
  } finally {
    liking.value = false;
  }
}

const headerHeight = ref(80);
const layout = ref<HTMLElement>();
const layoutWidth = ref(0);
let layoutSize: ResizeObserver | undefined;
// 每侧最多使用阅读区的四分之一，双栏同时拉宽时仍给正文留出空间。
const maxPanelWidth = computed(() => Math.max(160, Math.min(420, Math.floor(layoutWidth.value / 4))));
function panelWidth(side: keyof typeof readerPanels) {
  const preferred = readerPanels[side].width;
  const [min, max] = side === "catalog" ? [176, 256] as const : [200, 268] as const;
  const automatic = Math.min(max, Math.max(min, Math.round(layoutWidth.value * 0.16)));
  return Math.min(maxPanelWidth.value, preferred || automatic);
}
/** 文章可从任意标题级别起笔，本文目录以最外层实际标题为起点。 */
const outlineBase = computed(() => sections.value.reduce((level, item) => Math.min(level, item.level), 6));
let headerSize: ResizeObserver | undefined;
let frame = 0,
  live = true;

function link(values: Record<string, string | number | undefined> = {}) {
  const query = new URLSearchParams();
  for (const [key, value] of Object.entries(values))
    if (value) query.set(key, String(value));
  return "#/technical-library" + (query.size ? "?" + query : "");
}
function articleLink(id: string, targetPage = page) {
  return link({
    topic: topic.value,
    q: queryText,
    page: targetPage,
    article: id,
  });
}
function listLink(targetPage = 1) {
  return link({
    topic: topic.value,
    q: queryText,
    mode: mine ? "mine" : "",
    page: targetPage,
  });
}
function findArticles() {
  location.hash = link({ topic: topic.value, q: search.value.trim() });
}
function historyDraft(id: string) {
  history.replaceState(history.state, "", link({ mode: "edit", edit: id }));
}
function submitted() {
  location.hash = link({ mode: "mine" });
}
const previous = ref<Article>(), following = ref<Article>();
function catalogPage(number: number, size = pageSize) {
  const query = new URLSearchParams({ page: String(number), pageSize: String(size) });
  if (topic.value) query.set("topic", topic.value);
  if (queryText) query.set("q", queryText);
  return api<ForumPage<Article>>("/technical-library/articles?" + query);
}

async function loadNeighbors() {
  const i = index.value;
  if (i < 0) return;
  previous.value = articles.value[i - 1];
  following.value = articles.value[i + 1];
  // 只在跨页处补查相邻的一篇。每页取 1 条时，页码就是文章在当前结果中的序号。
  const position = (page - 1) * pageSize + i + 1;
  try {
    if (!previous.value && position > 1) previous.value = (await catalogPage(position - 1, 1)).items[0];
    if (!following.value && position < total.value) following.value = (await catalogPage(position + 1, 1)).items[0];
  } catch {
    // 相邻页暂不可用时仍可通过页码链接浏览，正文和讨论保持可用。
  }
}

async function load() {
  loading.value = true;
  error.value = "";
  try {
    const requests: Promise<unknown>[] = [
      api<{ name: string; total: number }[]>("/technical-library/topics").then(
        (result) => (topics.value = result),
      ),
    ];
    if (articleId)
      requests.push(
        api<Article>("/technical-library/articles/" + encodeURIComponent(articleId)).then(
          (result) => {
            if (result.kind !== "BLOG" || result.status !== "PUBLISHED")
              throw new Error("文章尚未公开或已下架");
            detail.value = result;
          },
        ),
      );
    await Promise.all(requests);
    if (!writing) {
      if (mine) {
        const result = await api<ForumPage<Draft>>(
          "/technical-library/mine?page=" + page,
        );
        drafts.value = result.items;
        total.value = result.total;
      } else {
        const result = await catalogPage(page);
        articles.value = result.items;
        total.value = result.total;
        if (articleId) void loadNeighbors();
      }
    }
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    loading.value = false;
  }
  await nextTick();
  if (!live || !body.value) return;
  const headings =
    body.value.querySelectorAll<HTMLElement>("h1,h2,h3,h4,h5,h6");
  const counts = new Map<string, number>();
  sections.value = Array.from(headings, (element) => {
    const text = element.textContent?.trim() || "章节";
    const stem =
      text
        .toLowerCase()
        .replace(/[^\p{L}\p{N}]+/gu, "-")
        .replace(/^-|-$/g, "") || "section";
    const sequence = (counts.get(stem) ?? 0) + 1;
    counts.set(stem, sequence);
    const id = "section-" + stem + (sequence > 1 ? "-" + sequence : "");
    element.id = id;
    return { id, text, level: Number(element.tagName.slice(1)), element };
  });
  for (const anchor of body.value.querySelectorAll<HTMLAnchorElement>(
    "a[href]",
  )) {
    const href = anchor.getAttribute("href")!;
    if (href.startsWith("#") && !href.startsWith("#/")) {
      let fragment = href.slice(1);
      try {
        fragment = decodeURIComponent(fragment);
      } catch {
        continue;
      }
      const section = sections.value.find(
        (s) => s.id === "section-" + fragment || s.text === fragment,
      );
      if (section) {
        anchor.href = headingLink(section.id);
        anchor.dataset.section = section.id;
      }
    } else if (/^https?:/i.test(href)) {
      anchor.target = "_blank";
      anchor.rel = "noopener noreferrer";
    }
  }
  for (const img of body.value.querySelectorAll("img"))
    if (!img.closest("a") && img.getAttribute("src")?.includes("/technical-library/articles/")) {
      img.tabIndex = 0;
      img.setAttribute("role", "button");
      img.setAttribute("aria-label", "放大图片：" + (img.alt || "正文插图"));
    }
  const initial = sections.value.find((s) => s.id === params.get("heading"));
  if (initial) initial.element.scrollIntoView();
  track();
}
function track() {
  if (frame) return;
  frame = requestAnimationFrame(() => {
    frame = 0;
    const top = headerHeight.value + 28;
    let selected = sections.value[0];
    for (const section of sections.value) {
      if (section.element.getBoundingClientRect().top > top) break;
      selected = section;
    }
    current.value = selected?.id || "";
  });
}
async function jump(section: Section) {
  outlineOpen.value = false;
  const url = new URLSearchParams(location.hash.split("?")[1]);
  url.set("heading", section.id);
  history.replaceState(history.state, "", "#/technical-library?" + url);
  await nextTick();
  section.element.scrollIntoView();
  current.value = section.id;
}
async function activateContent(event: MouseEvent | KeyboardEvent) {
  const target = event.target;
  if (!(target instanceof Element)) return;
  if (event instanceof KeyboardEvent && !["Enter", " "].includes(event.key))
    return;
  if (target instanceof HTMLImageElement && target.hasAttribute("role")) {
    event.preventDefault();
    enlarged.value = { src: target.currentSrc, alt: target.alt };
    await nextTick();
    imageDialog.value?.showModal();
  } else if (
    event instanceof MouseEvent &&
    !event.ctrlKey &&
    !event.metaKey &&
    !event.shiftKey
  ) {
    const id =
      target.closest<HTMLAnchorElement>("a[data-section]")?.dataset.section;
    const section = sections.value.find((item) => item.id === id);
    if (section) {
      event.preventDefault();
      jump(section);
    }
  }
}
function headingLink(id: string) {
  return articleLink(articleId) + "&heading=" + encodeURIComponent(id);
}
onMounted(() => {
  if (articleId && layout.value) {
    layoutWidth.value = layout.value.clientWidth;
    layoutSize = new ResizeObserver(([entry]) => { layoutWidth.value = (entry!.target as HTMLElement).clientWidth; });
    layoutSize.observe(layout.value);
  }
  const header = document.querySelector(".topbar");
  if (header) {
    const measure = () => {
      headerHeight.value = Math.ceil(header.getBoundingClientRect().height);
      track();
    };
    measure();
    headerSize = new ResizeObserver(measure);
    headerSize.observe(header);
  }
  void load();
  window.addEventListener("scroll", track, { passive: true });
});
onBeforeUnmount(() => {
  live = false;
  headerSize?.disconnect();
  layoutSize?.disconnect();
  cancelAnimationFrame(frame);
  window.removeEventListener("scroll", track);
});
watch(body, track);
</script>
<template>
  <section
    class="tech-library"
    :class="{ 'tech-reader': !!articleId }"
    :style="{ '--tech-sticky-top': headerHeight + 'px' }"
  >
    <header class="tech-header">
      <div class="tech-heading">
        <a class="tech-brand" :href="link()"><h1>技术文库</h1></a>
        <a v-if="can('PLATFORM.LIBRARY_MANAGE')" class="tech-manage" href="#/library-admin" aria-label="技术文库管理">
          <Icon name="settings" :size="15" />管理
        </a>
      </div>
      <form role="search" aria-label="技术文库" class="tech-search" @submit.prevent="findArticles">
        <label>
          <Icon name="search" :size="16" />
          <input v-model="search" type="search" maxlength="100" aria-label="搜索技术文章"
            :placeholder="topic ? '在「' + topic + '」中搜索' : '搜索公开文章标题或正文'" />
        </label>
        <button class="secondary">搜索</button>
      </form>
      <nav aria-label="文章操作">
        <a :href="link({ mode: 'mine' })" :aria-current="mine ? 'page' : undefined">
          <Icon name="user" :size="16" />我的文章
        </a>
        <a class="tech-action" :href="link({ mode: 'import' })">
          <Icon name="upload" :size="16" />导入文档
        </a>
        <a class="tech-action primary" :href="link({ mode: 'write' })">
          <Icon name="edit" :size="16" />写文章
        </a>
      </nav>
    </header>
    <p v-if="error" class="form-error" role="alert">
      {{ error }}
      <button type="button" class="text-button" @click="load">重试</button>
    </p>
    <div ref="layout" class="tech-layout" :class="{ 'has-outline': !!sections.length }"
      :style="articleId ? {
        '--tech-catalog-width': (readerPanels.catalog.collapsed ? 32 : panelWidth('catalog')) + 'px',
        '--tech-outline-width': (readerPanels.outline.collapsed ? 32 : panelWidth('outline')) + 'px',
      } : undefined">
      <aside class="tech-catalog" :class="{ expanded: catalogOpen, 'rail-closed': readerPanels.catalog.collapsed }">
        <ReaderSidebarControls v-if="articleId" side="catalog" label="文库目录" :width="panelWidth('catalog')"
          :max-width="maxPanelWidth" :collapsed="readerPanels.catalog.collapsed"
          @resize="readerPanels.catalog.width = $event" @toggle="readerPanels.catalog.collapsed = !readerPanels.catalog.collapsed" />
        <button
          class="tech-toggle"
          :aria-expanded="catalogOpen"
          @click="catalogOpen = !catalogOpen"
        >
          文库目录
        </button>
        <nav id="reader-catalog" aria-label="文库目录">
          <h2>文库目录</h2>
          <template v-for="group in catalogItems" :key="group.name">
            <a :href="link({ topic: group.name, q: queryText })"
              :title="(group.name || '全部文章') + ' · 共 ' + group.total + ' 篇公开文章'"
              :aria-current="topic === group.name && !mine && !writing && !articleId ? 'page' : undefined">
              <span>{{ group.name || '全部文章' }}</span>
              <small>{{ group.total }}</small>
            </a>
            <div v-if="articleId && topic === group.name" class="tech-children">
              <span v-if="queryText" class="tech-result-label">“{{ queryText }}” 的搜索结果</span>
              <a
                v-for="post in articles"
                :key="post.id"
                :href="articleLink(post.id)"
                :aria-current="articleId === post.id ? 'page' : undefined"
                ><CommunityMessageBody compact :body="post.title" /></a
              >
              <a
                v-if="articleId && detail && index < 0"
                :href="articleLink(articleId)"
                aria-current="page"
                ><CommunityMessageBody compact :body="detail.title" /></a
              >
              <div v-if="pages > 1" class="tech-pager">
                <a v-if="page > 1" :href="listLink(page - 1)">上一页</a
                ><a v-if="page < pages" :href="listLink(page + 1)">下一页</a>
              </div>
            </div>
          </template>
        </nav>
      </aside>
      <aside
        v-if="sections.length"
        class="tech-outline"
        :class="{ expanded: outlineOpen, 'rail-closed': readerPanels.outline.collapsed }"
      >
        <ReaderSidebarControls side="outline" label="本文目录" :width="panelWidth('outline')"
          :max-width="maxPanelWidth" :collapsed="readerPanels.outline.collapsed"
          @resize="readerPanels.outline.width = $event" @toggle="readerPanels.outline.collapsed = !readerPanels.outline.collapsed" />
        <button
          class="tech-toggle"
          :aria-expanded="outlineOpen"
          @click="outlineOpen = !outlineOpen"
        >
          本文目录
        </button>
        <nav id="reader-outline" aria-label="本文目录">
          <h2>本文目录</h2>
          <a
            v-for="section in sections"
            :key="section.id"
            :href="headingLink(section.id)"
            :style="{ '--depth': section.level - outlineBase }"
            :aria-current="current === section.id ? 'location' : undefined"
            @click.prevent="jump(section)"
            >{{ section.text }}</a
          >
        </nav>
      </aside>
      <div class="tech-main">
        <CommunityBlogEditor
          v-if="writing"
          :key="draftId"
          :id="draftId"
          :existing="!!editId"
          :import-mode="mode === 'import'"
          :topics="topics.map((t) => t.name)"
          @draft-saved="historyDraft"
          @done="submitted"
          @cancel="submitted"
        />
        <template v-else-if="detail">
          <article class="tech-paper">
            <nav class="tech-crumb" aria-label="文章位置">
              <a :href="listLink(page)" class="tech-back">
                <Icon name="arrow" :size="15" />{{ queryText ? '返回搜索结果' : '返回文章列表' }}
              </a>
              <span v-if="pages > 1">第 {{ page }} 页</span>
              <Icon name="chevron" :size="14" />
              <a :href="link({ topic: detail.articleTopic })">{{ detail.articleTopic }}</a>
            </nav>
            <h2 class="tech-title"><CommunityMessageBody compact :body="detail.title" /></h2>
            <div class="tech-byline">
              <span>{{ detail.displayName }} · {{ portalTime(detail.createdAt) }}</span>
              <button v-if="like" class="secondary" type="button" :aria-pressed="like.selected"
                :disabled="liking" @click="toggleLike">{{ like.selected ? "已点赞" : "点赞" }} {{ like.count }}</button>
            </div>
            <p v-if="likeError" class="form-error" role="alert">{{ likeError }}</p>
            <div
              ref="body"
              class="tech-prose"
              @click="activateContent"
              @keydown="activateContent"
            >
              <CommunityBlogBody
                :value="detail.body"
                :image-base="'/api/v1/technical-library/articles/' + detail.id + '/images'"
              />
            </div>
            <nav class="tech-neighbors" aria-label="相邻文章">
              <a v-if="previous" rel="prev" :href="articleLink(previous.id, index === 0 ? page - 1 : page)">
                <span>上一篇</span><CommunityMessageBody compact :body="previous.title" />
              </a>
              <a v-else-if="index === 0 && page > 1" :href="listLink(page - 1)">上一页文章</a>
              <a v-if="following" rel="next"
                :href="articleLink(following.id, index === articles.length - 1 ? page + 1 : page)">
                <span>下一篇</span><CommunityMessageBody compact :body="following.title" />
              </a>
              <a v-else-if="index >= 0 && index === articles.length - 1 && page < pages"
                :href="listLink(page + 1)">下一页文章</a>
            </nav>
          </article>
          <CommunityDiscussion
            :key="detail.id"
            :post="detail"
            @updated="(post) => Object.assign(detail!, post)"
          />
        </template>
        <p v-else-if="loading" role="status">正在读取文章…</p>
        <section v-else-if="!error" class="tech-index">
          <header class="tech-index-heading">
            <h2>{{ description }}</h2>
            <span role="status">{{ total }} 篇</span>
            <span v-if="pages > 1">第 {{ page }} / {{ pages }} 页</span>
          </header>
          <div v-if="queryText" class="tech-filter">
            <span>{{ topic || "全部文章" }} · “{{ queryText }}”</span>
            <a v-if="topic" :href="link({ q: queryText })">在全部文章中查找</a>
            <a :href="link({ topic })">清除搜索</a>
          </div>
          <template v-if="mine">
            <a
              v-for="item in drafts"
              :key="item.id"
              class="tech-entry"
              :href="link({ mode: 'edit', edit: item.id })"
            >
              <strong><CommunityMessageBody compact :body="item.title" /></strong>
              <small>{{ item.topic }} · {{ portalTime(item.updatedAt) }}</small>
              <span class="tech-draft-status" :data-status="item.status">
                {{ item.status ? forumStatuses[item.status] : "草稿" }}
                <span v-if="item.status && item.version > item.submittedVersion"> · 有未提交修改</span>
              </span>
              <Icon name="chevron" :size="16" />
            </a>
          </template>
          <template v-else>
            <a
              v-for="item in articles"
              :key="item.id"
              class="tech-entry"
              :href="articleLink(item.id)"
            >
              <strong><CommunityMessageBody compact :body="item.title" /></strong>
              <small>
                <span class="tech-topic-label">{{ item.articleTopic }}</span>
                <span>{{ item.displayName }}</span>
                <span v-if="item.commentCount">{{ item.commentCount }} 条评论</span>
              </small>
              <time :datetime="item.createdAt">{{ portalTime(item.createdAt) }}</time>
              <Icon name="chevron" :size="16" />
            </a>
          </template>
          <div v-if="!total" class="tech-empty">
            <EmptyState v-if="mine" icon="edit" title="还没有写过文章" hint="可以在线写作，也可以导入已有文档。" />
            <EmptyState v-else-if="queryText" icon="search" title="没有匹配的文章"
              :hint="topic ? '可在全部文章中查找，或换个关键词。' : '试试更短的关键词，或清除搜索查看全部文章。'" />
            <EmptyState v-else icon="file" title="暂无已公开的文章" />
            <a v-if="mine" :href="link({ mode: 'write' })">写第一篇文章</a>
            <a v-else-if="queryText || topic" :href="link()">查看全部文章</a>
          </div>
          <nav v-if="pages > 1" class="tech-pager" aria-label="文章分页">
            <a v-if="page > 1" :href="listLink(page - 1)">上一页</a
            ><span>{{ page }} / {{ pages }}</span
            ><a v-if="page < pages" :href="listLink(page + 1)">下一页</a>
          </nav>
        </section>
      </div>
    </div>
    <dialog
      ref="imageDialog"
      class="tech-image-dialog"
      aria-label="查看正文大图"
    >
      <form method="dialog"><button class="secondary">关闭大图</button></form>
      <img v-if="enlarged.src" :src="enlarged.src" :alt="enlarged.alt" />
    </dialog>
  </section>
</template>
