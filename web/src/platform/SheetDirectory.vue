<script setup lang="ts">
import { ref, watch } from "vue";
import { api, query } from "./api";
import { type Candidate, type Scope } from "./pollSheet";
/** 设计者预设候选时从全公司选取，参与者补项时按本人所属部门限定。 */
const props = defineProps<{
  candidate: Candidate;
  scope: Scope;
  selected: string[];
  multiple?: boolean;
  disabled?: boolean;
}>();
const emit = defineEmits<{ pick: [label: string] }>();
type Entry = { label: string; department: string };
const term = ref(""),
  expanded = ref(false),
  loading = ref(false),
  error = ref(""),
  page = ref(1);
const result = ref<{ items: Entry[]; hasNext: boolean }>();
let revision = 0;
async function search(n = 1) {
  const current = ++revision;
  loading.value = true;
  error.value = "";
  result.value = undefined;
  try {
    const data = await api<{ items: Entry[]; hasNext: boolean }>(
      "/community/polls/directory?" +
        query({
          candidate: props.candidate,
          scope: props.scope,
          keyword: term.value.trim(),
          page: n,
        }),
    );
    if (current === revision) {
      result.value = data;
      page.value = n;
    }
  } catch (e) {
    if (current === revision) error.value = (e as Error).message;
  } finally {
    if (current === revision) loading.value = false;
  }
}
watch(
  () => [props.candidate, props.scope],
  () => {
    revision++;
    expanded.value = false;
    term.value = "";
  },
);
function pick(label: string) {
  emit("pick", label);
  if (!props.multiple) {
    expanded.value = false;
    term.value = "";
  }
}
</script>
<template>
  <div class="directory-picker">
    <button
      type="button"
      class="secondary"
      :disabled="disabled"
      :aria-expanded="expanded"
      @click="
        expanded = !expanded;
        if (expanded) search();
      "
    >
      {{
        expanded
          ? "收起名册"
          : candidate === "PERSON"
            ? "从名册选人"
            : "选择部门"
      }}
    </button>
    <div v-if="expanded" class="picker-panel">
      <div class="sheet-flex">
        <input
          type="search"
          v-model="term"
          maxlength="80"
          :aria-label="candidate === 'PERSON' ? '搜索人员' : '搜索部门'"
          :placeholder="
            candidate === 'PERSON' ? '姓名、工号或部门' : '部门名称或编码'
          "
          @keydown.enter.stop.prevent="search()"
        />
        <button
          type="button"
          class="secondary"
          :disabled="loading"
          @click="search()"
        >
          搜索
        </button>
      </div>
      <small v-if="loading">正在查询…</small
      ><small v-else-if="error" role="alert">{{ error }}</small>
      <template v-else-if="result">
        <div class="people">
          <button
            v-for="entry in result.items"
            type="button"
            :key="entry.label"
            :disabled="disabled || selected.includes(entry.label)"
            @click="pick(entry.label)"
          >
            <span
              >{{ entry.label
              }}<small v-if="candidate === 'PERSON'">{{
                entry.department
              }}</small></span
            ><b>{{ selected.includes(entry.label) ? "已选" : "＋" }}</b>
          </button>
        </div>
        <small v-if="!result.items.length"
          >没有符合条件的{{ candidate === "PERSON" ? "人员" : "部门" }}</small
        >
        <div v-if="page > 1 || result.hasNext" class="sheet-row">
          <button
            type="button"
            class="forum-text"
            :disabled="page === 1"
            @click="search(page - 1)"
          >
            上一页</button
          ><small>第 {{ page }} 页</small
          ><button
            type="button"
            class="forum-text"
            :disabled="!result.hasNext"
            @click="search(page + 1)"
          >
            下一页
          </button>
        </div>
      </template>
    </div>
  </div>
</template>
<style scoped>
.directory-picker {
  min-width: 0;
}
.picker-panel {
  margin-top: 10px;
  background: var(--surface);
  padding: 12px;
  border-radius: 10px;
  border: 1px solid var(--line);
  display: grid;
  gap: 10px;
}
.people {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 214px), 1fr));
  overflow: auto;
  max-height: 230px;
  gap: 4px;
}
.people button {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  border: 0;
  border-radius: 7px;
  padding: 8px 10px;
  color: var(--ink);
  background: var(--surface-muted);
  font: inherit;
  text-align: left;
  white-space: normal;
}
.people small {
  display: block;
  font-size: 12px;
}
.people b {
  color: var(--brand);
  font-size: 13px;
  flex-shrink: 0;
}
.people button:enabled:hover {
  background: var(--brand-soft);
  cursor: pointer;
}
</style>
