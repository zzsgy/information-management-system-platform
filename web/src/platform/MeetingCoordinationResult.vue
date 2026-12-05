<script setup lang="ts">
import ConfirmedDateField from "../components/ConfirmedDateField.vue";
import { computed, reactive, ref, watch } from "vue";
import { ElOption, ElSelect } from "element-plus";
import { api } from "./api";
import MeetingPeoplePicker from "./MeetingPeoplePicker.vue";
import MeetingDepartmentAssignee from "./MeetingDepartmentAssignee.vue";
import {
  coordinationLabels,
  type CoordinationCategory,
  meetingDateInput,
  meetingInstant,
  type CoordinationResult,
  type MeetingDepartment,
  type MeetingOption,
} from "./meeting";

const props = defineProps<{
  meetingId: string;
  rowKey?: string;
  subject: string;
  category?: CoordinationCategory;
  support?: string;
  expected: string;
  reporterName: string;
  reportingDepartment: string;
  initial?: CoordinationResult;
  departmentId?: string | null;
  departmentName?: string | null;
  sourceDepartments?: MeetingOption[];
  assigneeId?: string | null;
  assigneeName?: string | null;
  sourceAssignees?: MeetingOption[];
  sourceCompanyWide?: boolean;
  deadlineText?: string;
  sourceDueAt?: string;
  trackFollowUp: boolean;
  departments: MeetingDepartment[];
  published?: boolean;
  triggerId?: string;
}>();
const emit = defineEmits<{ saved: [] }>();
const open = ref(false);
const dialog = ref<HTMLDialogElement>();
const busy = ref(false);
const error = ref("");
const assigneeSearch = ref("");
/** 协调截止时间保留文本，待办时间使用北京时间。 */
const draft = reactive({
  category: "DEPARTMENT" as CoordinationCategory, subject: "", expected: "", support: "",
  reporter: null as MeetingOption | null, reportingDepartmentId: "",
  conclusion: "",
  departmentIds: [] as string[],
  companyWide: false,
  assignees: [] as MeetingOption[],
  deadlines: {} as Record<string, string>,
  deadlineText: "",
  dueAt: "",
  followUp: false,
});
/** 旧记录可能没有配合部门，保留原来的全员选择。 */
const savedDepartments = computed(() => {
  const id = props.initial?.departmentId ?? props.departmentId;
  return props.initial?.departments ?? (!props.initial ? props.sourceDepartments : undefined)
    ?? (id ? [{ id, name: props.initial?.department ?? props.departmentName ?? "原配合部门" }] : []);
});
const availableDepartments = computed(() => [
  ...props.departments,
  ...savedDepartments.value.filter((unit) => !props.departments.some(({ id }) => id === unit.id)),
]);
const departmentChanged = computed(
  () => draft.departmentIds.join() !== savedDepartments.value.map(({ id }) => id).join(),
);
const canSelectCompanyWide = computed(() =>
  props.departments.some(unit => unit.companyWideEligible && draft.departmentIds.includes(unit.id)),
);
const needsAssignee = computed(
  () => draft.followUp || (!draft.companyWide && (departmentChanged.value || !!props.assigneeId
    || props.initial?.companyWide || props.sourceCompanyWide)),
);
watch(dialog, (value) => value?.showModal(), { flush: "post" });

function edit() {
  const current = props.initial;
  draft.category = props.category ?? "DEPARTMENT";
  draft.subject = props.subject;
  draft.expected = props.expected;
  draft.support = props.support ?? "";
  draft.reporter = null;
  draft.reportingDepartmentId = current?.reportingDepartmentId ?? "";
  draft.conclusion = current?.conclusion ?? "";
  draft.departmentIds = savedDepartments.value.map(({ id }) => id);
  draft.companyWide = current?.companyWide ?? !!props.sourceCompanyWide;
  const id = current ? current.assigneeId : props.assigneeId;
  const name = current ? current.assigneeName : props.assigneeName;
  draft.assignees = [...((current ? current.assignees : props.sourceAssignees)
    ?? (id ? [{ id, name: name ?? "原责任人" }] : []))];
  assigneeSearch.value = "";
  draft.deadlineText = props.deadlineText ?? "";
  const due = current ? current.dueAt : props.sourceDueAt;
  draft.dueAt = due ? meetingDateInput(due) : "";
  draft.deadlines = Object.fromEntries(draft.assignees.map(({ id }) => {
    const personal = current?.assigneeDeadlines?.[id];
    return [id, personal ? meetingDateInput(personal) : current?.assigneeDeadlines ? "" : draft.dueAt];
  }));
  draft.followUp = current?.followUp ?? false;
  error.value = "";
  open.value = true;
}

function addAssignee(person: MeetingOption) {
  draft.assignees.push({ id: person.id, name: person.name });
  assigneeSearch.value = "";
}

/** 更新本条事项，保存成功后重新加载发起人详情。 */
async function save() {
  busy.value = true;
  error.value = "";
  try {
    await api("/meetings/" + props.meetingId + "/coordination", {
      method: props.rowKey ? "PUT" : "POST",
      body: JSON.stringify({
        key: props.rowKey,
        category: draft.category, subject: draft.subject, support: draft.support, expected: draft.expected,
        ...(draft.reporter ? { reporterId: draft.reporter.id } : {}),
        ...(draft.reportingDepartmentId && draft.reportingDepartmentId !== props.initial?.reportingDepartmentId
          ? { reportingDepartmentId: draft.reportingDepartmentId } : {}),
        conclusion: draft.conclusion,
        ...(departmentChanged.value
          ? { departmentIds: draft.departmentIds }
          : {}),
        assigneeIds: draft.assignees.map(({ id }) => id),
        companyWide: draft.companyWide,
        assigneeDeadlines: Object.fromEntries(draft.assignees.filter(({ id }) => draft.deadlines[id])
          .map(({ id }) => [id, meetingInstant(draft.deadlines[id])])),
        deadlineText: draft.deadlineText,
        dueAt: draft.followUp && draft.dueAt ? meetingInstant(draft.dueAt) : null,
        followUp: draft.followUp,
      }),
    });
    open.value = false;
    emit("saved");
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <button :id="triggerId" type="button" class="secondary" :class="{ 'coordination-add': !rowKey }" @click="edit">{{ rowKey ? "编辑协调结果" : "＋ 新增行" }}</button>
  <dialog
    v-if="open"
    ref="dialog"
    class="flow-dialog form-dialog flow-dialog-compact"
    :aria-label="rowKey ? '编辑协调结果' : '新增协调事宜'"
    @cancel.prevent="!busy && (open = false)"
  >
    <form class="flow-dialog-shell" @submit.prevent="save">
      <header class="flow-dialog-header"><h2>{{ rowKey ? "编辑协调结果" : "新增协调事宜" }}</h2></header>
      <div class="flow-dialog-body">
        <label>事项类别
          <select v-model="draft.category"><option v-for="(name, value) in coordinationLabels" :key="value" :value="value">{{ name }}</option></select>
        </label>
        <label>具体事宜<textarea v-model="draft.subject" required maxlength="500" rows="2" /></label>
        <label>需协调或配合内容<textarea v-model="draft.support" maxlength="1000" rows="2" /></label>
        <label>期望结果 / 验收标准<textarea v-model="draft.expected" required maxlength="1000" rows="2" /></label>
        <div class="flow-dialog-fields">
          <label>填报部门
            <select v-model="draft.reportingDepartmentId" :required="!rowKey">
              <option value="" disabled>{{ reportingDepartment }}</option>
              <option v-for="unit in departments" :key="unit.id" :value="unit.id">{{ unit.name }}</option>
            </select>
          </label>
          <div><span>填报人 · {{ draft.reporter?.name ?? reporterName }}</span>
            <MeetingPeoplePicker :departments="departments" label="更换填报人" @select="person => draft.reporter = person" />
          </div>
        </div>
        <label
          >会议结论
          <textarea
            v-model="draft.conclusion"
            :required="draft.followUp"
            maxlength="3000"
            rows="4"
          />
        </label>
        <div class="flow-dialog-fields">
          <label>
            配合部门
            <ElSelect
              v-model="draft.departmentIds"
              :append-to="dialog"
              aria-label="配合部门"
              placeholder="选择配合部门"
              multiple
              filterable
              @change="draft.assignees = []; if (!canSelectCompanyWide) draft.companyWide = false"
            >
              <ElOption
                v-for="department in availableDepartments"
                :key="department.id"
                :value="department.id"
                :label="department.name"
                :disabled="!departments.some(({ id }) => id === department.id)"
              />
            </ElSelect>
          </label>
          <div>
            <span>责任人</span>
            <label v-if="canSelectCompanyWide" class="company-wide-choice">
              <input v-model="draft.companyWide" type="checkbox" />全公司配合
            </label>
            <small v-if="draft.companyWide">如需生成待办，请与填报人商定后，在下方选择具体责任人。</small>
            <ul v-if="draft.assignees.length" aria-label="已选责任人">
              <li v-for="person in draft.assignees" :key="person.id">
                <label>{{ person.name }} · 完成截止时间（北京时间）
                  <ConfirmedDateField v-model="draft.deadlines[person.id]" type="datetime-local" time-zone="Asia/Shanghai" step="1" :required="draft.followUp" />
                </label>
                <button type="button" class="icon-button" :aria-label="'移除' + person.name"
                  @click="draft.assignees = draft.assignees.filter(({ id }) => id !== person.id)">×</button>
              </li>
            </ul>
            <MeetingDepartmentAssignee
              v-if="draft.departmentIds.length"
              v-model="assigneeSearch"
              :department-ids="draft.departmentIds"
              :excluded="draft.assignees.map(({ id }) => id)"
              :append-to="dialog"
              label="添加责任人"
              @select="addAssignee"
            />
            <MeetingPeoplePicker
              v-else
              :departments="departments"
              :excluded="draft.assignees.map(({ id }) => id)"
              multiple
              label="添加责任人"
              @confirm="(people) => people.forEach(addAssignee)"
            />
          </div>
        </div>
        <label>
          协调期限说明（选填）
          <input v-model="draft.deadlineText" type="text" maxlength="3000" placeholder="例如 两周或 12 月底" />
        </label>
        <label v-if="trackFollowUp">
          <input
            v-model="draft.followUp"
            type="checkbox"
          />{{ published ? "跟踪会后待办" : "发布纪要时生成会后待办" }}
        </label>
        <small v-if="published && initial?.followUp && !draft.followUp">保存后将结束此事项当前的跟踪待办，已有反馈记录会保留。</small>
        <label v-if="draft.followUp">
          其他跟踪人截止时间（北京时间，留空取责任人最晚期限）
          <ConfirmedDateField v-model="draft.dueAt" type="datetime-local" time-zone="Asia/Shanghai" step="1" />
        </label>
        <p v-if="error" role="alert" class="form-error">{{ error }}</p>
      </div>
      <footer class="flow-dialog-footer">
        <button
          type="button"
          class="secondary"
          :disabled="busy"
          @click="open = false"
        >
          取消
        </button>
        <button
          type="submit"
          class="primary"
          :disabled="busy || ((!rowKey || departmentChanged) && !draft.departmentIds.length) || (needsAssignee && !draft.assignees.length)"
        >
          保存
        </button>
      </footer>
    </form>
  </dialog>
</template>

<style scoped>
.coordination-add { margin-top: 12px; }
.company-wide-choice { display: flex; flex-direction: row; align-items: center; gap: 6px; }
.company-wide-choice input { width: auto; min-height: auto; }
</style>
