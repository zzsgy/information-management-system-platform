<script setup lang="ts">
import { onMounted, onUnmounted, reactive } from "vue";
import Icon from "../preview/PlatformIcon.vue";
import { api, can, query, type Page } from "./api";
import type { ArchiveItem } from "./archiveFiles";
import { recentWeekFilters } from "./listDates";
import { portalParams, searchSources, type SearchSource } from "./portal";

/** 完整路由变更时页面重新挂载，每个来源独立记录加载状态和可见摘要。 */
const keyword = (portalParams().get("keyword") ?? "").slice(0, 100);
type Result = { id: string; title: string; context?: string | null };
type Group = { items: Result[]; total: number; busy: boolean; error: string };
function emptyGroup(): Group { return { items: [], total: 0, busy: true, error: "" }; }
const groups = reactive({ drive: emptyGroup(), archive: emptyGroup() });
const controller = new AbortController();

/** 摘要与对应模块采用相同的范围及服务端字段投影，完整列表仍由原模块提供。 */
async function load(source: SearchSource) {
  const group = groups[source];
  group.busy = true;
  group.error = "";
  const params = { keyword, page: 1, pageSize: 5 };
  const request = { signal: controller.signal };
  try {
    if (source === "drive") {
      const filters = { ...params, space: "ALL", ...recentWeekFilters("uploaded") };
      const data = await api<Page<{ id: string; name: string; folderName?: string }>>(
        `/drive/documents?${query(filters)}`, request);
      group.items = data.items.map(row => ({ id: row.id, title: row.name, context: row.folderName }));
      group.total = data.total;
    } else if (can("ARCHIVE.CATALOG_MANAGE")) {
      const data = await api<Page<{ id: string; title: string; boxNo: string }>>(
        `/archive/boxes?${query(params)}`, request);
      group.items = data.items.map(row => ({ id: row.id, title: row.title, context: row.boxNo }));
      group.total = data.total;
    } else {
      const data = await api<Page<ArchiveItem>>(`/archive/records?${query(params)}`, request);
      group.items = data.items.flatMap(({ record, summary }) => {
        if (record) return [{ id: record.id, title: record.title, context: record.fileNo }];
        return summary ? [{ id: summary.objectId, title: summary.safeTitle, context: "" }] : [];
      });
      group.total = data.total;
    }
  } catch (failure) {
    if (!controller.signal.aborted) group.error = (failure as Error).message;
  } finally {
    group.busy = false;
  }
}
onMounted(() => {
  for (const source of searchSources) if (can(source.action)) void load(source.code);
});
onUnmounted(() => controller.abort());
</script>

<template>
  <section class="global-results" aria-labelledby="global-results-title">
    <header class="page-heading">
      <div>
        <h1 id="global-results-title">搜索结果</h1>
        <p v-if="keyword">关键词「{{ keyword }}」</p>
      </div>
    </header>
    <div class="result-groups">
      <section v-for="source in searchSources" :key="source.code" class="panel result-group"
        :aria-label="source.label" :aria-busy="groups[source.code].busy">
        <header>
          <Icon :name="source.code === 'drive' ? 'folder' : 'archive'" :size="19" />
          <h2>{{ source.label }}</h2>
          <span v-if="!groups[source.code].busy && !groups[source.code].error">
            共 {{ groups[source.code].total }} 条<template v-if="groups[source.code].total > groups[source.code].items.length"> · 显示前 {{ groups[source.code].items.length }} 条</template>
          </span>
        </header>
        <p v-if="groups[source.code].busy" role="status">搜索中…</p>
        <div v-else-if="groups[source.code].error" role="alert">
          <p class="form-error">{{ groups[source.code].error }}</p>
          <button class="secondary" @click="load(source.code)">重试</button>
        </div>
        <ul v-else-if="groups[source.code].items.length">
          <li v-for="item in groups[source.code].items" :key="item.id">
            <span>{{ item.title }}</span><small v-if="item.context">{{ item.context }}</small>
          </li>
        </ul>
        <p v-else>暂无匹配的{{ source.label }}</p>
        <footer>
          <small>{{ source.code === "drive" ? "最近一周上传" : "" }}</small>
          <a :href="`#/${source.code}?keyword=${encodeURIComponent(keyword)}`">
            进入{{ source.label }}列表 <Icon name="arrow" :size="15" />
          </a>
        </footer>
      </section>
    </div>
  </section>
</template>

<style scoped>
.global-results { width: 100%; max-width: 76rem; margin-inline: auto; }
.global-results .page-heading p, .result-group li { overflow-wrap: anywhere; }
.result-groups { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 22rem), 1fr)); gap: 16px; }
.result-group { display: flex; flex-direction: column; padding: clamp(16px, 2vw, 24px); min-width: 0; }
.result-group header, .result-group footer, .result-group a { display: flex; align-items: center; gap: 8px; }
.result-group header { color: var(--brand); }
.result-group h2 { margin: 0; font-size: 1.1rem; color: var(--ink); }
.result-group header span { margin-inline-start: auto; }
.result-group p, .result-group small, .result-group header span { color: var(--text-secondary); }
.result-group ul { list-style: none; padding: 0; margin: 12px 0; }
.result-group li { display: grid; gap: 3px; padding: 8px 0; border-top: 1px solid var(--line); }
.result-group footer { justify-content: space-between; margin-top: auto; padding-top: 12px; border-top: 1px solid var(--line); }
.result-group a { color: var(--brand-hover); font-weight: 600; }
</style>
