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
import { api } from "./api";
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
const search = ref(params.get("q") || "");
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
const topic = computed(() => selectedTopic || detail.value?.articleTopic || "");
const description = computed(() =>
  mine ? "我的文章" : topic.value || "全部文章",
);
const pages = computed(() => Math.ceil(total.value / 12));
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
function articleLink(id: string) {
  return link({
    topic: topic.value,
    q: params.get("q") || "",
    page,
    article: id,
  });
}
function listLink(targetPage = 1) {
  return link({
    topic: topic.value,
    q: params.get("q") || "",
    mode: mine ? "mine" : "",
    page: targetPage,
  });
}
function findArticles() {
  location.hash = link({ q: search.value.trim() });
}
function historyDraft(id: string) {
  history.replaceState(history.state, "", link({ mode: "edit", edit: id }));
}
function submitted() {
  location.hash = link({ mode: "mine" });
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
        const query = new URLSearchParams({
          page: String(page),
          pageSize: "12",
        });
        if (topic.value) query.set("topic", topic.value);
        if (params.get("q")) query.set("q", params.get("q")!);
        const result = await api<ForumPage<Article>>(
          "/technical-library/articles?" + query,
        );
        articles.value = result.items;
        total.value = result.total;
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
      <a class="tech-brand" :href="link()"
        ><Icon name="file" :size="25" />
        <h1>技术文库</h1></a
      >
      <form role="search" class="tech-search" @submit.prevent="findArticles">
        <input
          v-model="search"
          type="search"
          maxlength="100"
          aria-label="搜索技术文章"
          placeholder="搜索文章标题或正文"
        /><button class="secondary">搜索</button>
      </form>
      <nav aria-label="文章操作">
        <a :href="link({ mode: 'mine' })">我的文章</a
        ><a class="tech-action" :href="link({ mode: 'import' })">导入文档</a
        ><a class="tech-action primary" :href="link({ mode: 'write' })"
          >写文章</a
        >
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
          <a
            :href="link()"
            :aria-current="
              !topic && !mine && !writing && !articleId ? 'page' : undefined
            "
            >全部文章</a
          >
          <template v-for="group in topics" :key="group.name">
            <a
              :href="link({ topic: group.name })"
              :aria-current="
                topic === group.name && !articleId ? 'page' : undefined
              "
              ><span>{{ group.name }}</span
              ><small>{{ group.total }}</small></a
            >
            <div v-if="topic === group.name" class="tech-children">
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
            <a class="tech-crumb" :href="link({ topic })">{{
              detail.articleTopic
            }}</a>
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
              <a v-if="index > 0" :href="articleLink(articles[index - 1]!.id)"
                >上一篇 · <CommunityMessageBody compact :body="articles[index - 1]!.title" /></a
              >
              <a
                v-if="index >= 0 && index < articles.length - 1"
                :href="articleLink(articles[index + 1]!.id)"
                >下一篇 · <CommunityMessageBody compact :body="articles[index + 1]!.title" /></a
              >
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
          <h2>{{ description }}</h2>
          <template v-if="mine">
            <a
              v-for="item in drafts"
              :key="item.id"
              class="tech-entry"
              :href="link({ mode: 'edit', edit: item.id })"
            >
              <strong><CommunityMessageBody compact :body="item.title" /></strong
              ><small
                >{{ item.topic }} ·
                {{ item.status ? forumStatuses[item.status] : "草稿"
                }}{{
                  item.status && item.version > item.submittedVersion
                    ? " · 有未提交修改"
                    : ""
                }}
                · {{ portalTime(item.updatedAt) }}</small
              >
            </a>
          </template>
          <template v-else>
            <a
              v-for="item in articles"
              :key="item.id"
              class="tech-entry"
              :href="articleLink(item.id)"
            >
              <strong><CommunityMessageBody compact :body="item.title" /></strong
              ><small
                >{{ item.articleTopic }} · {{ item.displayName }} ·
                {{ portalTime(item.createdAt) }}</small
              >
            </a>
          </template>
          <p v-if="!total">
            {{
              mine
                ? "还没有文章草稿。"
                : search
                  ? "没有找到匹配的文章。"
                  : "暂无已公开的文章。"
            }}
          </p>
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
