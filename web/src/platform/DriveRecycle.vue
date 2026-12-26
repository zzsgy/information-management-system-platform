<script setup lang="ts">
import ConfirmedDateField from "../components/ConfirmedDateField.vue";
import { computed, inject, onMounted, ref } from "vue";
import { api, mutate, dateTime, query } from "./api";
import DateRangePreset from "./DateRangePreset.vue";
interface Item {
  id: string;
  name: string;
  rowVersion: number;
  deletedAt: string;
  deletedByName: string;
  deletedReason?: string;
  remainingDays: number;
  folderName?: string;
  uploadedByName?: string;
  retentionElapsed: boolean;
  canRestore: boolean;
  canPurge: boolean;
}
const emit = defineEmits<{ changed: [] }>(),
  ask = inject<(title: string) => Promise<string | null>>("askPassword")!;
const items = ref<Item[]>([]),
  folders = ref<Item[]>([]),
  page = ref(1),
  total = ref(0),
  error = ref(""),
  busy = ref(false),
  loading = ref(false),
  chosen = ref<Item>(),
  action = ref(""),
  folder = ref(false),
  reason = ref("");
// 保留期已满的项目至少已回收 30 天。默认按所有日期查，避免与保留状态冲突。
const kind = ref("files"),
  folderPage = ref(1),
  folderTotal = ref(0),
  deletedBy = ref(""),
  keyword = ref(""),
  deletedFrom = ref(""),
  deletedTo = ref(""),
  retention = ref("");
const applied = ref({
  deletedBy: "",
  keyword: "",
  deletedFrom: "",
  deletedTo: "",
  retention: "",
});
const currentPage = computed(() =>
    kind.value === "files" ? page.value : folderPage.value,
  ),
  currentTotal = computed(() =>
    kind.value === "files" ? total.value : folderTotal.value,
  );
// 切换日期时两张列表一起更新，避免把上一次搜索的数量显示在新条件下。
let request = 0;
async function load() {
  const current = ++request;
  loading.value = true;
  error.value = "";
  try {
    const [files, directories] = await Promise.all([
      api<{ items: Item[]; total: number }>(
        `/drive/recycle?${query({ ...applied.value, page: page.value, pageSize: 20 })}`,
      ),
      api<{ items: Item[]; total: number }>(
        `/drive/recycle/folders?${query({ ...applied.value, page: folderPage.value, pageSize: 20 })}`,
      ),
    ]);
    if (current !== request) return;
    items.value = files.items;
    total.value = files.total;
    folders.value = directories.items;
    folderTotal.value = directories.total;
  } catch (failure) {
    if (current !== request) return;
    items.value = folders.value = [];
    total.value = folderTotal.value = 0;
    error.value = (failure as Error).message;
  } finally {
    if (current === request) loading.value = false;
  }
}
function search() {
  chosen.value = undefined;
  applied.value = {
    deletedBy: deletedBy.value.trim(),
    keyword: keyword.value,
    deletedFrom: deletedFrom.value,
    deletedTo: deletedTo.value,
    retention: retention.value,
  };
  page.value = folderPage.value = 1;
  void load();
}
function resetSearch() {
  keyword.value = deletedBy.value = deletedFrom.value = deletedTo.value = retention.value = "";
  search();
}
function switchTab(tab: string) {
  if (kind.value === tab) return;
  chosen.value = undefined;
  kind.value = tab;
}
function turn(next: number) {
  chosen.value = undefined;
  if (kind.value === "files") page.value = next;
  else folderPage.value = next;
  void load();
}
function choose(item: Item, kind: string, isFolder = false) {
  chosen.value = item;
  action.value = kind;
  folder.value = isFolder;
  reason.value = "";
}
async function apply() {
  if (!chosen.value) return;
  busy.value = true;
  try {
    const item = chosen.value,
      password = await ask(
        action.value === "RESTORE"
          ? "恢复回收站项目"
          : "确认保留期满后的业务清理",
      );
    if (!password) return;
    const type = folder.value ? "FOLDER" : "DRIVE_DOCUMENT",
      operation = folder.value ? action.value + "_FOLDER" : action.value;
    await mutate(
      `/drive/recycle/${folder.value ? "folders" : "documents"}/${item.id}${action.value === "RESTORE" ? "/restore" : ""}`,
      action.value === "RESTORE" ? "POST" : "DELETE",
      { reason: reason.value },
      item.id,
      type,
      operation,
      password,
      item.rowVersion,
    );
    chosen.value = undefined;
    page.value = folderPage.value = 1;
    await load();
    emit("changed");
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
  }
}
onMounted(load);
</script>
<template>
  <section>
    <div class="recycle-heading">
      <div>
        <h2>回收站</h2>
        <p class="muted">回收后保留 30 天，到期由负责人处理，不会自动清空。</p>
      </div>
    </div>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <form
      class="recycle-search"
      id="drive-recycle-filters"
      aria-label="回收站筛选"
      @submit.prevent="search"
    >
      <label class="list-filter-field"
        >名称<input
          v-model="keyword"
          maxlength="200"
          placeholder="文件或目录名称"
      /></label>
      <label class="list-filter-field">删除人<input v-model="deletedBy" maxlength="100" placeholder="输入姓名" /></label>
      <label class="list-filter-field"
        >保留状态<select v-model="retention">
          <option value="">全部状态</option>
          <option value="RETAINED">保留中</option>
          <option value="ELAPSED">保留期已满</option>
        </select></label
      >
      <DateRangePreset
        label="回收日期范围"
        :from="deletedFrom"
        :to="deletedTo"
        @apply="
          deletedFrom = $event.from;
          deletedTo = $event.to;
          search();
        "
      />
      <label class="list-filter-field"
        >回收开始日期<ConfirmedDateField
          v-model="deletedFrom"
          type="date"
          :max="deletedTo || undefined"
      /></label>
      <label class="list-filter-field"
        >回收结束日期<ConfirmedDateField
          v-model="deletedTo"
          type="date"
          :min="deletedFrom || undefined"
      /></label>
      <div class="recycle-filter-actions">
        <button class="primary">搜索</button
        ><button type="button" class="secondary" @click="resetSearch">
          重置
        </button>
      </div>
    </form>
    <div class="recycle-tabs" role="tablist" aria-label="回收项目类型">
      <button
        role="tab"
        :aria-selected="kind === 'files'"
        @click="switchTab('files')"
      >
        文件 <span v-if="!loading && !error">{{ total }}</span></button
      ><button
        role="tab"
        :aria-selected="kind === 'folders'"
        @click="switchTab('folders')"
      >
        目录 <span v-if="!loading && !error">{{ folderTotal }}</span>
      </button>
    </div>
    <form v-if="chosen" class="recycle-form" @submit.prevent="apply">
      <strong
        >{{ action === "RESTORE" ? "恢复" : "清理" }}：{{ chosen.name }}</strong
      >
      <p v-if="action === 'PURGE'" class="muted">
        清理后不再出现在业务回收站，历史引用和受保护备份仍按保留规则保存。
      </p>
      <label
        >原因<textarea
          v-model="reason"
          maxlength="1000"
          rows="2"
          required
        /></label
      ><button :class="action === 'PURGE' ? 'secondary danger' : 'primary'" :disabled="busy || loading">
        {{ action === "RESTORE" ? "确认恢复" : "确认清理" }}
      </button
      ><button
        type="button"
        class="secondary"
        :disabled="busy"
        @click="chosen = undefined"
      >
        取消
      </button>
    </form>
    <div class="table-scroll" :aria-busy="loading">
      <table aria-label="回收项目">
        <thead>
          <tr>
            <th>名称</th>
            <th>删除人</th><th>删除时间</th>
            <th>保留状态</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody v-if="loading">
          <tr><td colspan="5" role="status" class="muted">正在查询回收项目…</td></tr>
        </tbody>
        <tbody v-else>
          <tr v-for="item in kind === 'files' ? items : []" :key="item.id">
            <td>{{ item.name }}<div class="muted">{{ item.folderName || "目录未授权" }} · {{ item.uploadedByName }} 上传</div>
              <div v-if="item.deletedReason" class="muted">删除原因：{{ item.deletedReason }}</div>
            </td>
            <td>{{ item.deletedByName }}</td><td>{{ dateTime(item.deletedAt) }}</td>
            <td>{{ item.retentionElapsed ? "保留期已满" : `剩余 ${item.remainingDays} 天` }}</td>
            <td>
              <button
                v-if="item.canRestore"
                class="text-button"
                @click="choose(item, 'RESTORE')"
              >
                恢复</button
              ><button
                v-if="item.canPurge && item.retentionElapsed"
                class="text-button danger"
                @click="choose(item, 'PURGE')"
              >
                清理
              </button>
            </td>
          </tr>
          <tr v-for="item in kind === 'folders' ? folders : []" :key="item.id">
            <td>目录 · {{ item.name }}</td>
            <td>{{ item.deletedByName }}</td><td>{{ dateTime(item.deletedAt) }}</td>
            <td>{{ item.retentionElapsed ? "保留期已满" : `剩余 ${item.remainingDays} 天` }}</td>
            <td>
              <button
                class="text-button"
                @click="choose(item, 'RESTORE', true)"
              >
                恢复目录</button
              ><button
                v-if="item.canPurge && item.retentionElapsed"
                class="text-button danger"
                @click="choose(item, 'PURGE', true)"
              >
                清理目录
              </button>
            </td>
          </tr>
          <tr v-if="!error && !currentTotal">
            <td colspan="5" class="muted">
              当前条件下暂无有权处理的回收项目。
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <footer class="list-footer">
      <button
        type="button"
        class="secondary list-refresh"
        :disabled="busy || loading"
        @click="load()"
      >
        刷新列表
      </button>
      <div v-if="!loading && !error" class="list-pagination">
        <template v-if="currentTotal > 20">
          <button
            class="secondary"
            :disabled="currentPage <= 1"
            @click="turn(currentPage - 1)"
          >
            上一页</button
          ><span>{{ currentPage }} / {{ Math.ceil(currentTotal / 20) }}</span>
          <button
            class="secondary"
            :disabled="currentPage * 20 >= currentTotal"
            @click="turn(currentPage + 1)"
          >
            下一页
          </button> </template
        ><span class="list-total">共 {{ currentTotal }} 项</span>
      </div>
    </footer>
  </section>
</template>
<style scoped>
.recycle-heading > div {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 14px;
  align-items: baseline;
}
.recycle-heading h2, .recycle-heading p { margin: 0; }
.recycle-heading h2 { font-size: 19px; }
.recycle-heading p { font-size: 13px; }
.recycle-form {
  padding: 20px;
  background: var(--surface-muted);
  border-radius: 10px;
  margin: 16px 0;
}
.recycle-form label {
  display: grid;
  gap: 8px;
  margin: 16px 0;
}
.recycle-form button {
  margin-right: 10px;
}
.recycle-search {
  display: grid;
  grid-template-columns: minmax(166px, 1.5fr) minmax(114px, .9fr) repeat(4, minmax(120px, 1fr)) auto;
  align-items: end;
  gap: 12px;
  margin: 16px 0 8px;
}
#drive-recycle-filters :deep(.list-filter-field) {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 6px;
  font-size: 13px;
}
#drive-recycle-filters :deep(input),
#drive-recycle-filters :deep(select),
#drive-recycle-filters :deep(.time-choice) {
  min-width: 0;
  width: 100%;
  height: 40px;
  box-sizing: border-box;
  font: inherit;
}
.recycle-filter-actions {
  display: flex;
  gap: 8px;
}
.recycle-tabs {
  display: flex;
  gap: 20px;
  border-bottom: 1px solid var(--line);
  margin-bottom: 12px;
}
.recycle-tabs button {
  border: 0;
  border-bottom: 2px solid transparent;
  padding: 10px 0;
  background: none;
  font: inherit;
  cursor: pointer;
  color: var(--muted);
}
.recycle-tabs button[aria-selected="true"] {
  border-color: var(--brand);
  color: var(--brand);
  font-weight: 600;
}
@media (max-width: 1240px) {
  .recycle-search { grid-template-columns: repeat(3, minmax(0, 1fr)); }
}
@media (max-width: 860px) {
  .recycle-search { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 560px) {
  .recycle-search > label:first-child,
  .recycle-filter-actions { grid-column: 1 / -1; }
  .recycle-filter-actions button { flex: 1; }
}
@media (max-width: 359px) {
  .recycle-search { grid-template-columns: minmax(0, 1fr); }
}
table {
  width: 100%;
  border-collapse: collapse;
}
th,
td {
  padding: 11px 8px;
  overflow-wrap: anywhere;
  text-align: left;
  border-bottom: 1px solid var(--line);
  font-size: 14px;
}
td button {
  margin-right: 12px;
}
@media (max-width: 760px) {
  table, tbody { display: block; min-width: 0; }
  thead { display: none; }
  tr { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 12px; padding: 12px 0; border-bottom: 1px solid var(--line); }
  td { border: 0; padding: 0; font-size: 13px; }
  td:first-child, td:last-child { width: 100%; }
  td:first-child { font-weight: 600; font-size: 14px; }
  td button { padding-left: 0; }
}
</style>
