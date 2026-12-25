<script setup lang="ts" generic="T extends { id: string }">
import { ref, shallowRef, watch } from "vue";
import { api, query, type Page } from "./api";
import Icon from "../preview/PlatformIcon.vue";

/** 业务台账的标题、授权后的列表地址和本页可选筛选项。具体记录由各业务组件渲染。 */
const props = defineProps<{
  heading: string;
  section: string;
  description: string;
  icon: string;
  path: string;
  placeholder: string;
  empty: string;
  categories?: Record<string, string>;
  filters?: Record<string, string>;
  preset?: string;
  /** 从消息直达单条记录时使用固定查询条件，退出后恢复正常列表。 */
  focusId?: string;
}>();
/** 暂存搜索词，回车或点击查询后才替换当前分页条件。 */
const keyword = ref(""),
  filter = ref(""),
  category = ref("");
let applied = "",
  revision = 0;
const records = shallowRef<Page<T> & { columns?: string[] }>(),
  loading = ref(false),
  error = ref("");
/** 请求按本页序号提交，切换页面或筛选后忽略过期响应。 */
async function load(page = 1) {
  const current = ++revision;
  loading.value = true;
  error.value = "";
  try {
    const result = await api<Page<T>>(
      props.path +
        "?" +
        query({
          page,
          keyword: props.focusId || applied,
          filter: props.preset || filter.value,
          category: category.value || undefined,
        }),
    );
    if (current !== revision) return;
    if (!result.items.length && page > 1) return load(1);
    records.value = result;
  } catch (failure) {
    if (current !== revision) return;
    records.value = undefined;
    error.value = (failure as Error).message;
  } finally {
    if (current === revision) loading.value = false;
  }
}
/** 切换业务或清空搜索时不沿用此前选择。 */
function reset() {
  applied = keyword.value = filter.value = category.value = "";
  records.value = undefined;
  void load();
}
watch([() => props.path, () => props.preset, () => props.focusId], reset, {
  immediate: true,
});
defineExpose({ reset, refresh: () => load(records.value?.page) });
</script>

<template>
  <section class="office-page">
    <header class="page-heading">
      <div>
        <div class="eyebrow">{{ section }}</div>
        <h1>{{ heading }}</h1>
        <p>{{ description }}</p>
      </div>
      <div class="office-actions"><slot name="actions" /></div>
    </header>
    <div class="panel office-panel">
      <slot name="tabs" />
      <div
        v-if="categories"
        class="office-tabs party-categories"
        aria-label="分类筛选"
      >
        <button
          type="button"
          v-for="(label, key) in { '': '全部', ...categories }"
          :key="key"
          :aria-pressed="category === key"
          @click="
            category = String(key);
            load();
          "
        >
          {{ label }}
        </button>
      </div>
      <form
        v-if="!focusId"
        class="office-tools"
        role="search"
        @submit.prevent="
          applied = keyword.trim();
          load();
        "
      >
        <input
          v-model="keyword"
          type="search"
          :aria-label="placeholder"
          :placeholder="placeholder"
          maxlength="80"
        />
        <select
          v-if="filters"
          v-model="filter"
          aria-label="筛选记录"
          @change="load()"
        >
          <option value="">全部</option>
          <option v-for="(label, key) in filters" :key="key" :value="key">
            {{ label }}
          </option>
        </select>
        <button type="submit" class="secondary">
          <Icon name="search" :size="15" />查询
        </button>
        <button
          v-if="applied || filter || keyword || category"
          type="button"
          class="text-button"
          @click="reset"
        >
          重置
        </button>
        <span class="office-count" v-if="records"
          >共 {{ records.total }} 条</span
        >
      </form>
      <div v-if="error" role="alert" class="office-empty">
        <span>{{ error }}</span
        ><button class="secondary" @click="load()">重新加载</button>
      </div>
      <div v-else-if="loading" class="office-empty" role="status">
        正在加载…
      </div>
      <div
        v-else-if="!records?.items.length"
        class="office-empty"
        role="status"
      >
        <Icon :name="icon" :size="30" />{{
          applied || filter ? "未找到匹配的记录" : empty
        }}
      </div>
      <template v-else>
        <slot
          v-if="$slots.table"
          name="table"
          :rows="records.items"
          :columns="records.columns ?? []"
          :page="records.page"
          :size="records.pageSize"
        />
        <article
          v-else
          v-for="row in records.items"
          :key="row.id"
          class="office-row"
        >
          <slot :row="row" />
        </article>
        <footer
          v-if="records.hasNext || records.page > 1"
          class="office-actions office-pages"
        >
          <button
            class="secondary"
            :disabled="records.page === 1"
            @click="load(records.page - 1)"
          >
            上一页
          </button>
          <span>第 {{ records.page }} 页</span>
          <button
            class="secondary"
            :disabled="!records.hasNext"
            @click="load(records.page + 1)"
          >
            下一页
          </button>
        </footer>
      </template>
    </div>
  </section>
</template>

<style>
.office-page {
  width: 100%;
  max-width: 1440px;
  margin-inline: auto;
  container-type: inline-size;
}
.office-page .page-heading {
  align-items: center;
  flex-wrap: wrap;
  gap: 16px;
}
.office-page .page-heading h1 {
  margin: 0;
}
.office-page .page-heading p {
  margin-top: 6px;
}
.office-panel {
  padding: 0 clamp(16px, 2.2cqw, 28px);
}
.office-actions,
.office-tools,
.office-row,
.office-heading,
.office-meta {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  min-width: 0;
}
.office-actions button,
.office-tools button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
}
.office-pages {
  padding: 16px 0;
  border-top: 1px solid var(--line);
  justify-content: flex-end;
}
.office-page .office-tools {
  padding: 18px 0;
  margin: 0;
}
.office-tools input {
  width: min(100%, 310px);
}
.office-tools select {
  width: auto;
  max-width: 100%;
}
.office-count {
  margin-inline-start: auto;
  color: var(--text-secondary);
  font-size: 13px;
}
.office-row {
  padding: 19px 0;
  border-top: 1px solid var(--line);
  gap: 12px 24px;
}
.office-main {
  flex: 1 1 320px;
  overflow-wrap: anywhere;
  min-width: 0;
  display: grid;
  gap: 6px;
}
.office-heading strong {
  font-size: 16px;
  color: var(--ink);
}
.office-meta {
  color: var(--text-secondary);
  font-size: 13px;
  gap: 5px 16px;
}
.office-tag {
  border-radius: 6px;
  background: var(--brand-soft);
  color: var(--brand);
  font-size: 12px;
  padding: 4px 9px;
}
.office-tag.quiet {
  color: var(--text-secondary);
  background: var(--surface-muted);
}
.office-empty {
  display: grid;
  place-items: center;
  align-content: center;
  gap: 14px;
  padding: 40px 12px;
  min-height: 230px;
  border-top: 1px solid var(--line);
  color: var(--text-secondary);
}
.office-empty svg {
  color: var(--brand);
}
.office-text {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  line-height: 1.9;
  margin: 0;
}
.office-tabs {
  display: flex;
  gap: 18px;
  border-bottom: 1px solid var(--line);
}
.office-tabs button {
  border: 0;
  background: none;
  padding: 16px 4px;
  font-size: 14px;
  color: var(--text-secondary);
}
.office-tabs button[aria-pressed="true"] {
  color: var(--brand);
  box-shadow: inset 0 -2px var(--brand);
  font-weight: 650;
}
.office-tabs.party-categories {
  flex-wrap: wrap;
  gap: 8px;
  padding: 18px 0;
}
.office-tabs.party-categories button {
  padding: 8px 15px;
  border: 1px solid var(--line);
  border-radius: 9px;
  color: var(--ink);
  background: var(--surface);
  line-height: 1.4;
  transition:
    background 160ms,
    border-color 160ms;
}
.office-tabs.party-categories button:hover {
  border-color: var(--brand);
}
.office-tabs.party-categories button[aria-pressed="true"] {
  background: var(--brand-soft);
  color: var(--brand);
  border-color: var(--brand);
  box-shadow: none;
}
@container (max-width: 600px) {
  .office-tools input {
    width: 100%;
  }
  .office-page .office-actions {
    gap: 8px;
  }
  .office-main {
    flex-basis: 100%;
  }
}
</style>
