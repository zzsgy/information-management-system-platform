<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from "vue";
import Icon from "../preview/PlatformIcon.vue";
import { ApiError, pageImage } from "./api";
import PdfThumbnails from "./PdfThumbnails.vue";
import type { openOriginal } from "./drivePdfSource";

const props = defineProps<{
  title: string;
  version: number;
  pageCount: number;
  pagePath: string;
  loading: boolean;
  loadingMessage?: string;
  retryPageErrors?: boolean;
  prefetchPages?: number;
  /** 只有公盘可下载原件的当前版本才提供。 */
  originalSource?: { url: string; size: number };
}>();
const emit = defineEmits<{ close: []; error: [message: string] }>();
const viewport = ref<HTMLElement>(),
  closeButton = ref<HTMLButtonElement>();
// 只在当前 PDF 页等待超过两秒时显示本地计时，便于区分页面排队、服务端和传输耗时。
const showThumbnails = ref(false), direct = ref(false), switching = ref(false);
let original: ReturnType<typeof openOriginal> | undefined;
let direction = 1;
let readingSince = performance.now();
const slowPage = ref("");
const currentPage = ref(1),
  scale = ref(window.matchMedia("(max-width: 760px)").matches ? "width" : "100"),
  viewportWidth = ref(1000);
watch(currentPage, (next, previous) => {
  direction = next < previous ? -1 : 1;
  readingSince = performance.now();
  slowPage.value = "";
}, { flush: "sync" });
const images = ref<Record<number, string>>({}),
  ratios = ref<Record<number, string>>({}),
  pageErrors = ref<Record<number, string>>({});
const width = computed(() =>
  scale.value === "width"
    ? viewportWidth.value
    : (816 * Number(scale.value)) / 100,
);
const pages = new Map<number, HTMLElement>(),
  visible = new Set<number>(),
  controllers = new Map<number, AbortController>();
let observer: IntersectionObserver,
  resize: ResizeObserver,
  active = true,
  frame = 0,
  prefetchTimer = 0;
let previousFocus: HTMLElement | null,
  previousOverflow = "";

/** 公盘只在阅读器打开期间保留视口前后各两页。档案沿用原来的可见范围。 */
function inWindow(number: number) {
  return visible.has(number) || (props.prefetchPages && Math.abs(currentPage.value - number) <= props.prefetchPages);
}

const highResolution = computed(() => props.prefetchPages && width.value > 1020);
function display(number: number, blob: Blob) {
  const old = images.value[number];
  images.value[number] = URL.createObjectURL(blob);
  if (old) URL.revokeObjectURL(old);
}

/** 改变读取方式时释放旧页面，避免后台返回的旧图覆盖新模式。 */
function reloadPages() {
  clearTimeout(prefetchTimer);
  for (const controller of controllers.values()) controller.abort();
  for (const url of Object.values(images.value)) URL.revokeObjectURL(url);
  images.value = {};
  pageErrors.value = {};
  drain();
}
async function toggleOriginal() {
  switching.value = true;
  try {
    if (original) {
      void original.close();
      original = undefined;
    } else if (props.originalSource) {
      const module = await import("./drivePdfSource");
      if (!active) return;
      original = module.openOriginal(props.originalSource);
    }
    readingSince = performance.now();
    slowPage.value = "";
    direct.value = Boolean(original);
    reloadPages();
  } catch {
    slowPage.value = "原件阅读加载失败，继续使用预览";
  } finally { switching.value = false; }
}
watch(highResolution, () => {
  if (active && !props.loading) {
    readingSince = performance.now();
    slowPage.value = "";
    reloadPages();
  }
});

/** 忙碌通常是旧页仍在服务器渲染。仅当前可见页短暂退避，权限失败直接清屏。 */
async function loadPage(number: number, preparing = false) {
  const controller = new AbortController();
  controllers.set(number, controller);
  try {
    for (let attempt = 0; active && !controller.signal.aborted; attempt++) {
      try {
        const signal = controller.signal;
        const url = `${props.pagePath}/${number}`;
        const quick = props.prefetchPages && number === currentPage.value && !highResolution.value;
        const query = highResolution.value ? "?quality=hd" : quick ? "?quality=quick" : "";
        const blob = original
          ? await original.render(number, highResolution.value ? 1800 : 1200, signal)
          : await pageImage(url + query, signal);
        if (!active || signal.aborted || !inWindow(number)) return;
        display(number, blob);
        // 快速图立即可读；停留后原位替换标准图，快速跳过的页面不再拉取大图。
        if (blob.type === "image/jpeg") {
          await new Promise(resolve => setTimeout(resolve, 150));
          if (!active || signal.aborted || !inWindow(number)) return;
          const full = await pageImage(url, signal);
          if (active && !signal.aborted && inWindow(number)) display(number, full);
        }
        return;
      } catch (failure) {
        if (!active || controller.signal.aborted) return;
        if (original) {
          void original.close();
          original = undefined;
          direct.value = false;
          reloadPages();
          slowPage.value = "原件阅读不可用，已恢复受控预览";
          return;
        }
        // 页数任务比第一页慢或没有空闲名额时，等清单就绪再走正常取页。
        if (preparing && failure instanceof ApiError && failure.code === "PREVIEW_NOT_READY") return;
        const retryable = failure instanceof ApiError && props.retryPageErrors &&
          ["NETWORK_UNAVAILABLE", "READING_BUSY", "RENDER_TIMEOUT"].includes(failure.code);
        if (!retryable) {
          emit("error", (failure as Error).message);
          return;
        }
        if (!inWindow(number)) return;
        if (failure.code === "READING_BUSY" && visible.has(number) && attempt < 3) {
          await new Promise(resolve => setTimeout(resolve, 200 * (attempt + 1)));
          if (!visible.has(number)) return;
          continue;
        }
        pageErrors.value[number] = failure.message;
        return;
      }
    }
  } finally {
    controllers.delete(number);
    drain();
  }
}

function missing(number: number) {
  return !images.value[number] && !controllers.has(number) && !pageErrors.value[number];
}

/** 取消 HTTP 并不能终止已启动的隔离进程。保留在途计数，只允许新阅读页越过一个旧请求。 */
function drain() {
  clearTimeout(prefetchTimer);
  if (!active || !visible.size) return;
  const current = currentPage.value;
  if (visible.has(current) && missing(current) && controllers.size < (props.prefetchPages ? 2 : 1)) {
    // 合并快速滚动经过的中间页，避免它们同时占满两个渲染名额。
    if (props.prefetchPages && current > 1)
      prefetchTimer = window.setTimeout(() => void loadPage(current), 80);
    else void loadPage(current);
    return;
  }
  if (controllers.size) return;
  for (const number of visible) {
    if (missing(number)) {
      void loadPage(number);
      return;
    }
  }
  if (!props.prefetchPages || !images.value[current]) return;
  // 阅读位置稳定后再顺序预取，快速跳页时不为途经的页面启动渲染。
  for (let step = 1; step <= props.prefetchPages; step++) {
    const next = current + direction * step;
    if (next < 1 || next > props.pageCount) break;
    if (missing(next)) {
      prefetchTimer = window.setTimeout(() => void loadPage(next), 140);
      break;
    }
  }
}

function updateWindow() {
  for (const number of Object.keys(images.value).map(Number)) {
    if (inWindow(number)) continue;
    URL.revokeObjectURL(images.value[number]);
    delete images.value[number];
  }
  for (const number of Object.keys(pageErrors.value).map(Number)) {
    if (!inWindow(number)) delete pageErrors.value[number];
  }
  drain();
}
function observePages() {
  if (!observer) return;
  observer.disconnect();
  for (const element of pages.values()) observer.observe(element);
}
function pageElement(element: unknown, number: number) {
  if (element instanceof HTMLElement) pages.set(number, element);
  else pages.delete(number);
}
function updatePage() {
  if (frame) return;
  frame = requestAnimationFrame(() => {
    frame = 0;
    if (!viewport.value) return;
    const line =
      viewport.value.getBoundingClientRect().top +
      Math.min(200, viewport.value.clientHeight / 3);
    // 页框按文档顺序排列，长文档跳到末页时无需逐一读取前面数千个元素的布局。
    let number = 1, end = props.pageCount;
    while (number < end) {
      const middle = Math.ceil((number + end) / 2);
      if (pages.get(middle)!.getBoundingClientRect().top <= line) number = middle;
      else end = middle - 1;
    }
    if (currentPage.value !== number) {
      currentPage.value = number;
      updateWindow();
    }
  });
}
/** 页码输入是唯一的数值入口；定位后仍可继续上下滚动。 */
function jump(event: Event) {
  const input = event.target as HTMLInputElement;
  const number = Math.max(
    1,
    Math.min(
      props.pageCount,
      Math.round(Number(input.value) || currentPage.value),
    ),
  );
  input.value = String(number);
  goToPage(number);
}
function goToPage(number: number) {
  pages.get(number)?.scrollIntoView({ block: "start" });
  currentPage.value = number;
  clearTimeout(prefetchTimer);
  if (visible.has(number)) updateWindow();
}
async function zoom(value: string) {
  const number = currentPage.value;
  scale.value = value;
  await nextTick();
  pages.get(number)?.scrollIntoView({ block: "start" });
}
function stepZoom(direction: number) {
  const current =
    scale.value === "width" ? (width.value / 816) * 100 : Number(scale.value);
  void zoom(
    String(
      Math.max(
        50,
        Math.min(200, Math.round(current / 25) * 25 + direction * 25),
      ),
    ),
  );
}
function dimensions(event: Event, number: number) {
  const image = event.target as HTMLImageElement;
  ratios.value[number] = `${image.naturalWidth} / ${image.naturalHeight}`;
  const now = performance.now();
  if (!props.prefetchPages || currentPage.value !== number || now - readingSince < 2000) return;
  const url = new URL(`/api/v1${props.pagePath}/${number}`, location.origin);
  const entry = performance.getEntriesByType("resource").filter(row => row.name.split("?")[0] === url.href).at(-1) as PerformanceResourceTiming | undefined;
  const seconds = (ms: number) => (ms / 1000).toFixed(1) + " 秒";
  const parts = [`第 ${number} 页用时 ${seconds(now - readingSince)}`];
  if (entry && entry.responseStart >= readingSince) {
    const start = Math.max(readingSince, entry.startTime);
    parts.push("取页前 " + seconds(start - readingSince));
    const server: string[] = [];
    const labels: Record<string, string> = { access: "授权", verify: "文件校验", render: "生成页面", delivery: "交付复核" };
    for (const { name, duration } of entry.serverTiming ?? []) {
      if (labels[name] && duration >= 200) server.push(labels[name] + " " + seconds(duration));
    }
    const detail = server.length ? "（其中" + server.join("，") + "）" : "";
    parts.push("等待响应 " + seconds(entry.responseStart - start) + detail);
    parts.push("接收与显示 " + seconds(now - entry.responseStart));
  }
  slowPage.value = parts.join(" · ");
}
function keys(event: KeyboardEvent) {
  if (event.key === "Escape") emit("close");
  if (event.key !== "Tab") return;
  const elements = [
    ...(event.currentTarget as HTMLElement).querySelectorAll<HTMLElement>(
      'button:not(:disabled), input:not(:disabled), select:not(:disabled), [tabindex="0"]',
    ),
  ];
  const first = elements[0],
    last = elements.at(-1);
  if (event.shiftKey && document.activeElement === first) {
    event.preventDefault();
    last?.focus();
  } else if (!event.shiftKey && document.activeElement === last) {
    event.preventDefault();
    first?.focus();
  }
}
// 只有公盘原生 PDF 在准备期间提供了受控读页地址。清单就绪前不展示图像。
watch(() => props.pagePath, path => {
  if (path && props.loading && props.prefetchPages) void loadPage(1, true);
});
watch(
  () => props.pageCount,
  async () => {
    await nextTick();
    observePages();
  },
);
onMounted(() => {
  previousFocus = document.activeElement as HTMLElement;
  previousOverflow = document.body.style.overflow;
  document.body.style.overflow = "hidden";
  closeButton.value?.focus();
  observer = new IntersectionObserver(
    (entries) => {
      for (const entry of entries) {
        const number = Number((entry.target as HTMLElement).dataset.page);
        if (entry.isIntersecting) {
          visible.add(number);
          delete pageErrors.value[number];
        }
        else visible.delete(number);
      }
      updateWindow();
    },
    { root: viewport.value, rootMargin: props.prefetchPages ? "0px" : "600px 0px" },
  );
  // 内容盒已经扣除桌面和窄屏各自的内边距，“适合宽度”直接使用正文可用空间。
  resize = new ResizeObserver(([entry]) => {
    viewportWidth.value = entry.contentRect.width;
  });
  resize.observe(viewport.value!);
  observePages();
});
onUnmounted(() => {
  active = false;
  void original?.close();
  observer.disconnect();
  resize.disconnect();
  cancelAnimationFrame(frame);
  clearTimeout(prefetchTimer);
  for (const controller of controllers.values()) controller.abort();
  for (const url of Object.values(images.value)) URL.revokeObjectURL(url);
  document.body.style.overflow = previousOverflow;
  if (previousFocus?.isConnected) previousFocus.focus();
});
</script>

<template>
  <section
    class="document-reader"
    role="dialog"
    aria-modal="true"
    :aria-label="`文档阅读器：${title}`"
    @keydown="keys"
  >
    <header class="reader-heading">
      <span class="reader-file-icon"><Icon name="file" :size="25" /></span>
      <div class="reader-title">
        <h2 :title="title">{{ title }}</h2>
        <span>文档阅读器 <i>·</i> V{{ version }}</span>
      </div>
      <button
        ref="closeButton"
        class="secondary reader-close"
        @click="emit('close')"
      >
        <Icon name="close" :size="18" />关闭阅读
      </button>
    </header>
    <div class="reader-toolbar" aria-label="阅读工具栏">
      <button v-if="prefetchPages" class="reader-option" :aria-pressed="showThumbnails" :disabled="loading"
        @click="showThumbnails = !showThumbnails">缩略图</button>
      <span v-else class="reader-mode"><Icon name="file" :size="16" />连续阅读</span>
      <button v-if="originalSource" class="reader-option" :disabled="loading || switching" :aria-pressed="direct"
        title="使用下载权限分段读取原始 PDF，计入下载记录" @click="toggleOriginal">
        {{ direct ? "返回预览" : "原件阅读" }}
      </button>
      <div class="reader-position">
        <span>页码</span
        ><input
          :value="currentPage"
          aria-label="跳转页码"
          type="number"
          min="1"
          :max="pageCount || 1"
          :disabled="!pageCount"
          @change="jump"
          @keydown.enter="($event.target as HTMLInputElement).blur()"
        /><span>/ {{ pageCount || "…" }}</span>
      </div>
      <div class="reader-zoom">
        <button
          class="reader-tool"
          aria-label="缩小"
          :disabled="loading || scale === '50'"
          @click="stepZoom(-1)"
        >
          −
        </button>
        <select
          aria-label="缩放比例"
          :value="scale"
          @change="zoom(($event.target as HTMLSelectElement).value)"
        >
          <option value="width">适合宽度</option>
          <option
            v-for="value in [50, 75, 100, 125, 150, 175, 200]"
            :key="value"
            :value="String(value)"
          >
            {{ value }}%
          </option>
          <option
            v-if="
              scale !== 'width' &&
              ![50, 75, 100, 125, 150, 175, 200].includes(Number(scale))
            "
            :value="scale"
          >
            {{ scale }}%
          </option>
        </select>
        <button
          class="reader-tool"
          aria-label="放大"
          :disabled="loading || scale === '200'"
          @click="stepZoom(1)"
        >
          +
        </button>
      </div>
    </div>
    <div class="reader-body">
    <PdfThumbnails v-if="showThumbnails && !loading" :path="pagePath" :current="currentPage"
      :count="pageCount" @select="goToPage" @error="emit('error', $event)" />
    <main
      ref="viewport"
      class="reader-viewport"
      tabindex="0"
      aria-label="文档连续阅读区"
      @scroll.passive="updatePage"
    >
      <div v-if="loading" class="reader-loading" role="status">
        <span class="reader-spinner" />{{ loadingMessage ?? "正在准备文档…" }}
      </div>
      <div v-else class="reader-pages" :style="{ width: `${width}px` }">
        <figure
          v-for="number in pageCount"
          :key="number"
          :ref="(element) => pageElement(element, number)"
          :data-page="number"
          class="reader-page"
          :aria-label="`第${number}页`"
          :style="{ aspectRatio: ratios[number] || '210 / 297' }"
        >
          <img
            v-if="images[number]"
            :src="images[number]"
            :alt="`第${number}页`"
            draggable="false"
            @load="dimensions($event, number)"
          />
          <div v-else-if="pageErrors[number]" class="reader-page-loading reader-page-error" role="status">
            <span>{{ pageErrors[number] }}</span>
            <button class="secondary" @click="delete pageErrors[number]; drain()">重试这一页</button>
          </div>
          <span v-else class="reader-page-loading">第 {{ number }} 页 · 正在加载</span>
          <figcaption>{{ number }} / {{ pageCount }}</figcaption>
        </figure>
      </div>
    </main>
    </div>
    <footer class="reader-status">
      <span>{{ slowPage || "上下滚动，连续浏览文档" }}</span
      ><span>{{
        pageCount ? `第 ${currentPage} 页，共 ${pageCount} 页` : "正在准备"
      }}</span>
    </footer>
  </section>
</template>

<style scoped>
.document-reader {
  position: fixed;
  inset: 0;
  z-index: 100;
  display: flex;
  flex-direction: column;
  background: var(--canvas);
  color: var(--ink);
}
.reader-heading {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 18px 28px;
  background: var(--surface);
  border-bottom: 1px solid var(--line);
}
.reader-file-icon {
  width: 44px;
  height: 48px;
  display: grid;
  place-items: center;
  border-radius: 10px;
  background: var(--brand-soft);
  color: var(--brand);
  flex-shrink: 0;
}
.reader-title {
  flex: 1;
  min-width: 0;
}
.reader-title h2 {
  margin: 0 0 4px;
  font-size: 17px;
  font-weight: 600;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.reader-title span {
  color: var(--text-secondary);
  font-size: 12px;
}
.reader-title i {
  margin: 0 7px;
  font-style: normal;
}
.reader-close {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
.reader-toolbar {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-wrap: wrap;
  gap: 8px 24px;
  padding: 9px 24px;
  background: var(--surface-muted);
  border-bottom: 1px solid var(--line);
  font-size: 13px;
}
.reader-mode,
.reader-position,
.reader-zoom {
  display: flex;
  align-items: center;
  gap: 10px;
}
.reader-mode {
  color: var(--text-secondary);
}
.reader-position {
  margin: 0;
}
.reader-toolbar .reader-position {
  display: flex;
  align-items: center;
}
.reader-position input {
  width: 62px;
  min-width: 0;
  padding: 6px;
  text-align: center;
  border: 1px solid var(--line);
  border-radius: 5px;
  background: var(--surface);
  height: 32px;
}
.reader-zoom {
  padding-left: 24px;
  border-left: 1px solid var(--line);
  gap: 4px;
}
.reader-zoom select {
  height: 32px;
  border: 1px solid var(--line);
  border-radius: 5px;
  background: var(--surface);
  padding: 0 10px;
  color: inherit;
}
.reader-tool {
  width: 32px;
  height: 32px;
  border: 0;
  border-radius: 5px;
  background: transparent;
  font-size: 21px;
  cursor: pointer;
  color: inherit;
}
.reader-tool:hover {
  background: var(--brand-soft);
}
.reader-tool:disabled {
  opacity: 0.35;
  cursor: default;
}
.reader-body { flex: 1; min-height: 0; display: flex; }
.reader-option {
  border: 1px solid var(--line); background: var(--surface); color: var(--ink);
  padding: 6px 12px; border-radius: 6px; cursor: pointer; font-size: 13px;
}
.reader-option[aria-pressed="true"] { background: var(--brand-soft); color: var(--brand); border-color: var(--brand); }
.reader-viewport {
  min-width: 0;
  flex: 1;
  min-height: 0;
  overflow: auto;
  overscroll-behavior: contain;
  padding: 32px 40px 48px;
  scroll-padding-top: 28px;
  outline-offset: -3px;
}
.reader-pages {
  margin: 0 auto;
  max-width: none;
}
.reader-page {
  position: relative;
  width: 100%;
  margin: 0 0 36px;
  background: white;
  box-shadow: 0 2px 9px #23384b20;
  scroll-margin-top: 0;
}
.reader-page img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: contain;
}
.reader-page-error {
  align-content: center;
  gap: 12px;
  padding: 20px;
  text-align: center;
}
.reader-page-loading {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  color: #475569;
  font-size: 14px;
}
.reader-page figcaption {
  position: absolute;
  top: 100%;
  width: 100%;
  padding-top: 8px;
  text-align: center;
  font-size: 11px;
  color: var(--text-secondary);
}
.reader-loading {
  min-height: 50vh;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 12px;
  color: var(--text-secondary);
}
.reader-spinner {
  width: 18px;
  height: 18px;
  border: 2px solid var(--line);
  border-top-color: var(--brand);
  border-radius: 50%;
  animation: reader-spin 1s linear infinite;
}
@media (prefers-reduced-motion: reduce) {
  .reader-spinner { animation: none; }
}
@keyframes reader-spin {
  to {
    transform: rotate(360deg);
  }
}
.reader-status {
  padding: 8px 28px;
  display: flex;
  justify-content: space-between;
  background: var(--surface-muted);
  border-top: 1px solid var(--line);
  color: var(--text-secondary);
  font-size: 12px;
}
@media (max-width: 760px) {
  .reader-heading {
    padding: 12px 16px;
  }
  .reader-toolbar {
    gap: 14px;
    padding-inline: 12px;
  }
  .reader-mode {
    display: none;
  }
  .reader-zoom {
    padding-left: 14px;
  }
  .reader-viewport {
    padding-inline: 24px;
  }
  .reader-close {
    padding-inline: 10px;
  }
}
</style>
