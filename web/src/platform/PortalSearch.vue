<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from "vue";
import Icon from "../preview/PlatformIcon.vue";
import { can } from "./api";
import { searchSources, type SearchSource } from "./portal";

/** 顶栏在页面切换间保留；仅从当前账号有入口权限的模块中选择。 */
const props = defineProps<{ route: string }>();
const emit = defineEmits<{ repeatDriveSearch: [keyword: string] }>();
const available = computed(() => searchSources.filter(source => can(source.action)));
const selected = ref<SearchSource[]>([]);
const keyword = ref("");
/** 关键词输入框引用，供快捷键聚焦与清空后恢复输入使用。 */
const searchInput = ref<HTMLInputElement>();
const picker = ref<HTMLDetailsElement>();
const trigger = ref<HTMLElement>();
const checked = computed(() => available.value.filter(source => selected.value.includes(source.code)));
const caption = computed(() => checked.value.length > 1 ? "已选两处" : checked.value[0]?.label ?? "选择范围");

/**
 * 监听全局 Ctrl+K / Cmd+K 快捷键并聚焦顶栏资料搜索框；已打开模态弹窗时不抢占焦点。
 * @param event 键盘按键事件
 */
function handleGlobalShortcut(event: KeyboardEvent) {
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === "k") {
    event.preventDefault();
    if (document.querySelector('dialog[open], [role="dialog"][aria-modal="true"]')) return;
    searchInput.value?.focus();
    searchInput.value?.select();
  }
}

/** 浏览器前进、后退及直接打开搜索链接时，恢复已提交的关键词与范围。 */
watch([available, () => props.route], ([sources, route]) => {
  const [page, params] = route.split("?");
  const value = new URLSearchParams(params).get("keyword");
  if (value !== null && (page === "search" || sources.some(source => source.code === page))) {
    keyword.value = value.slice(0, 100);
    selected.value = sources.filter(source => page === "search" || source.code === page).map(source => source.code);
  } else {
    const permitted = sources.filter(source => selected.value.includes(source.code));
    selected.value = (permitted.length ? permitted : sources.slice(0, 1)).map(source => source.code);
  }
}, { immediate: true });

/** 离开选择器、按 Esc 或提交后收起选项。 */
function close() {
  if (picker.value) picker.value.open = false;
}
/** 点击与键盘移焦共用外部关闭逻辑。 */
function outside(event: Event) {
  if (event.target instanceof Node && !picker.value?.contains(event.target)) close();
}
/** 键盘关闭后返回范围按钮，以便继续输入或提交。 */
function escape() {
  close();
  trigger.value?.focus();
}
/** 单选进入原模块；双选进入并列结果页，关键词用 URL 编码以支持历史导航。 */
function submit() {
  if (!checked.value.length) return;
  close();
  const page = checked.value.length > 1 ? "search" : checked.value[0].code;
  const value = keyword.value.trim();
  const target = `#/${page}?keyword=${encodeURIComponent(value)}`;
  // 公盘允许就地改筛选。再次提交相同地址不会触发 hashchange，直接让当前公盘恢复顶栏查询。
  if (page === "drive" && location.hash === target) emit("repeatDriveSearch", value);
  else location.hash = target;
}
onMounted(() => {
  document.addEventListener("pointerdown", outside);
  document.addEventListener("focusin", outside);
  window.addEventListener("keydown", handleGlobalShortcut);
});
onUnmounted(() => {
  document.removeEventListener("pointerdown", outside);
  document.removeEventListener("focusin", outside);
  window.removeEventListener("keydown", handleGlobalShortcut);
});
</script>

<template>
  <form class="portal-search" role="search" aria-label="资料搜索" @submit.prevent="submit">
    <details ref="picker" class="search-picker" @keydown.esc.stop="escape">
      <summary ref="trigger" :aria-label="'搜索范围，' + caption">
        {{ caption }} <Icon name="chevron" :size="13" aria-hidden="true" />
      </summary>
      <fieldset class="search-options">
        <legend>搜索范围（可多选）</legend>
        <label v-for="source in available" :key="source.code">
          <input v-model="selected" type="checkbox" :value="source.code" />{{ source.label }}
        </label>
      </fieldset>
    </details>
    <span class="search-leading-icon" aria-hidden="true"><Icon name="search" :size="15" /></span>
    <input ref="searchInput" v-model="keyword" aria-label="搜索关键词" maxlength="100" placeholder="搜索有权查看的公盘资料或档案目录…" />
    <kbd class="search-kbd" aria-hidden="true">Ctrl K</kbd>
    <button class="primary" :disabled="!checked.length">搜索</button>
  </form>
</template>

<style scoped>
.search-leading-icon {
  display: inline-flex;
  align-items: center;
  color: var(--text-secondary);
  margin-inline: 4px -2px;
  pointer-events: none;
}
.search-kbd {
  flex: none;
  padding: 1px 6px;
  border: 1px solid var(--line);
  border-radius: 5px;
  background: var(--surface);
  color: var(--text-secondary);
  font-family: inherit;
  font-size: 11px;
  line-height: 1.45;
  white-space: nowrap;
}
@media (max-width: 1120px) {
  .search-kbd { display: none; }
}
.search-picker { position: relative; flex: none; border-inline-end: 1px solid var(--line); }
.search-picker summary {
  display: flex; align-items: center; justify-content: space-between; gap: 6px;
  min-height: 32px; padding: 0 10px; border-radius: 7px;
  color: var(--ink); cursor: pointer; font-size: 12.5px; font-weight: 600; list-style: none;
}
.search-picker summary::-webkit-details-marker { display: none; }
.search-picker summary svg { transform: rotate(90deg); }
.search-picker[open] summary svg { transform: rotate(-90deg); }
.search-picker[open] summary, .search-picker summary:hover { background: var(--brand-soft); }
.search-options {
  position: absolute; z-index: 5; inset: calc(100% + 6px) auto auto 0;
  width: max-content; min-width: 10rem; margin: 0; padding: 10px;
  border: 1px solid var(--line); border-radius: 10px; background: var(--surface);
  box-shadow: 0 6px 20px color-mix(in srgb, var(--ink) 13%, transparent);
}
.search-options legend { float: left; width: 100%; padding: 2px 6px 5px; color: var(--text-secondary); font-size: 12px; }
/* 范围选项使用整行标签，让复选框和文字横向对齐，并共享点击区域。 */
.search-options label {
  clear: both; display: flex; flex-direction: row; align-items: center; gap: 9px;
  min-height: 36px; padding: 7px 6px; border-radius: 5px; color: var(--ink); cursor: pointer;
}
.search-options label:hover,
.search-options label:has(input:focus-visible) { background: var(--brand-soft); }
.search-options input:focus-visible { outline: 2px solid var(--brand); outline-offset: 2px; }
</style>
