<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { ElOption, ElSelect } from "element-plus";
import "element-plus/es/components/select/style/css";
import { pinyin } from "pinyin-pro";
import { api, isConnectionFailure } from "./api";
import type { MeetingPerson } from "./meeting";

const props = defineProps<{
  departmentId?: string | null;
  departmentIds?: string[];
  excluded?: string[];
  selectedName?: string | null;
  allowCompanyWide?: boolean;
  /** 发起人在原生对话框内编辑时，下拉面板也需要挂在该对话框内。 */
  appendTo?: HTMLElement;
  label: string;
}>();
const emit = defineEmits<{ select: [person: MeetingPerson]; loadFailed: [failed: boolean] }>();
const assignee = defineModel<string>({ required: true });
const companyWide = defineModel<boolean>("companyWide");
const candidates = ref<MeetingPerson[]>([]);
const loading = ref(false);
const reload = ref(0);
const error = ref("");
const keyword = ref("");
const departments = computed(() => props.departmentIds ?? (props.departmentId ? [props.departmentId] : []));

/** 一次生成姓名拼音和首字母，输入时在完整名单内筛选。 */
const options = computed(() =>
  candidates.value.filter((person) => !props.excluded?.includes(person.id)).map((person) => {
    const syllables = pinyin(person.name, {
      type: "array",
      toneType: "none",
      surname: "head",
      v: true,
    });
    return {
      person,
      label: `${person.name} · ${person.employeeNo}`,
      fullPinyin: syllables.join("").toLowerCase(),
      initials: syllables
        .map((syllable) => syllable[0])
        .join("")
        .toLowerCase(),
    };
  }),
);
const matches = computed(() => {
  const query = keyword.value
    .toLowerCase()
    .replace(/[\s'-]+/g, "")
    .replace(/ü/g, "v");
  return query
    ? options.value.filter(
        ({ person, fullPinyin, initials }) =>
          person.name.toLowerCase().includes(query) ||
          person.employeeNo
            .toLowerCase()
            .includes(keyword.value.trim().toLowerCase()) ||
          fullPinyin.includes(query) ||
          initials.includes(query),
      )
    : options.value;
});
const missingSelection = computed(
  () =>
    assignee.value &&
    !candidates.value.some((person) => person.id === assignee.value),
);

/** 只重试读取失败的那一页，避免大部门临近加载完毕时从头再查。 */
async function readPeople(params: URLSearchParams, signal: AbortSignal) {
  const path = "/meetings/people?" + params;
  type PeoplePage = { items: MeetingPerson[]; hasNext: boolean };
  try {
    return await api<PeoplePage>(path, { signal });
  } catch (e) {
    if (signal.aborted || !isConnectionFailure(e) || !navigator.onLine) throw e;
    return api<PeoplePage>(path, { signal }, false);
  }
}

/** 按配合范围读取完整候选名单，切换部门或重新加载后取消旧请求。 */
watch(
  [departments, reload],
  async ([scope], _, onCleanup) => {
    candidates.value = [];
    keyword.value = "";
    error.value = "";
    emit("loadFailed", false);
    loading.value = scope.length > 0;
    if (!scope.length) return;
    const request = new AbortController();
    onCleanup(() => request.abort());
    try {
      const people = new Map<string, MeetingPerson>();
      for (const department of scope) {
        let hasNext = true;
        for (let page = 1; hasNext; page++) {
          const params = new URLSearchParams({ departmentId: department, scope: "COORDINATION", page: String(page) });
          const result = await readPeople(params, request.signal);
          for (const person of result.items) people.set(person.id, person);
          hasNext = result.hasNext;
        }
      }
      if (!request.signal.aborted) candidates.value = [...people.values()];
    } catch (e) {
      if (request.signal.aborted) return;
      emit("loadFailed", true);
      if (isConnectionFailure(e)) {
        error.value = "责任人名单加载失败，请检查网络后重新加载。";
        window.addEventListener("online", () => reload.value++, { once: true, signal: request.signal });
      } else {
        error.value = (e as Error).message;
      }
    } finally {
      if (!request.signal.aborted) loading.value = false;
    }
  },
  { immediate: true },
);

/** 全公司配合使用独立标记，员工字段只保存真实账号。 */
function select(value: string | boolean) {
  if (props.allowCompanyWide) companyWide.value = value === true;
  assignee.value = typeof value === "string" ? value : "";
  const person = candidates.value.find((candidate) => candidate.id === value);
  if (person) emit("select", person);
}
</script>

<template>
  <ElSelect
    :model-value="companyWide ? true : assignee"
    class="meeting-assignee"
    :aria-label="label"
    :append-to="appendTo"
    :disabled="!departments.length"
    :loading="loading && !allowCompanyWide"
    :placeholder="departments.length ? '姓名、拼音或工号' : '请先选配合部门'"
    filterable
    default-first-option
    loading-text="正在加载员工…"
    :no-data-text="error ? '责任人名单加载失败' : keyword.trim() ? '未找到匹配员工' : '暂无可选员工'"
    :filter-method="(value: string) => (keyword = value)"
    @visible-change="(open: boolean) => { keyword = ''; if (open && error) reload++; }"
    @change="select"
  >
    <template #label="{ label: selectedLabel }">
      <span :title="selectedLabel">{{ selectedLabel }}</span>
    </template>
    <ElOption
      v-if="allowCompanyWide && (!keyword.trim() || '全公司配合'.includes(keyword.trim()))"
      :value="true"
      label="全公司配合"
    />
    <ElOption
      v-if="missingSelection && !keyword"
      :value="assignee"
      :label="selectedName || '原责任人'"
      disabled
    />
    <ElOption
      v-for="{ person, label: optionLabel } in matches"
      :key="person.id"
      :value="person.id"
      :label="optionLabel"
    />
  </ElSelect>
  <div v-if="error" role="alert" class="assignee-error">
    <small>{{ error }}</small>
    <button class="text-button" type="button" @click="reload++">重新加载责任人</button>
  </div>
</template>

<style scoped>
.assignee-error { color: var(--danger); }
.meeting-assignee {
  width: 100%;
  min-width: 0;
  --el-color-primary: var(--brand);
  --el-border-color: var(--line);
  --el-border-radius-base: 7px;
  --el-fill-color-blank: var(--surface);
  --el-text-color-regular: var(--ink);
}
.meeting-assignee :deep(.el-select__wrapper) {
  min-height: 40px;
}
/* 表格里的选择框与其他单行字段等高，只由外框显示焦点。 */
.meeting-assignee :deep(.el-select__input) {
  height: 24px;
  min-height: 0;
  padding: 0;
  background: transparent;
  box-shadow: none;
}
</style>
