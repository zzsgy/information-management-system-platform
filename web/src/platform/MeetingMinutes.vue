<script setup lang="ts">
import ConfirmedDateField from "../components/ConfirmedDateField.vue";
import { computed, reactive, ref, watch } from "vue";
import { api } from "./api";
import RichTextEditor from "./RichTextEditor.vue";
import MeetingMinutesMaterial from "./MeetingMinutesMaterial.vue";
import { richMarkup } from "./formattedText";
import MeetingTrackersPicker from "./MeetingTrackersPicker.vue";
import {
  meetingDateInput,
  meetingInstant,
  type MeetingDetail,
  type MeetingOption,
} from "./meeting";

const props = defineProps<{
  meeting: MeetingDetail;
  departments: MeetingOption[];
}>();
const emit = defineEmits<{ saved: [published: boolean] }>();
const draft = props.meeting.minutes;
/** 历史富文本继续用原格式编辑，旧纯文本可直接作为 Markdown 输入。 */
function initialMarkdown(value: MeetingDetail["minutes"]) {
  const text = value?.materialsText ?? "";
  return value?.materialsMarkdown ?? (richMarkup(text) === undefined ? text : undefined);
}
const minutes = reactive({
  materialsText: draft?.materialsText ?? "",
  materialsMarkdown: initialMarkdown(draft),
  notes: draft?.notes ?? draft?.summary ?? "",
  decisions: draft?.decisions ?? "",
  noteReaderIds: draft?.noteReaderIds ?? [],
  shareReports: draft?.sharedSummaries?.REPORT ?? false,
  shareCoordination: draft?.sharedSummaries?.COORDINATION ?? false,
});
/** 补录后刷新自动生成的材料内容，发起人已经编辑的正文继续保留。 */
watch(() => props.meeting.minutes?.materialsText, (content, previous) => {
  if (minutes.materialsText === (previous ?? "")) minutes.materialsText = content ?? "";
});
watch(() => initialMarkdown(props.meeting.minutes), (value, previous) => {
  if (minutes.materialsMarkdown === previous) minutes.materialsMarkdown = value;
});
watch(() => props.meeting.minutes?.decisions, (value, previous) => {
  if (minutes.decisions === (previous ?? "")) minutes.decisions = value ?? "";
});
const readerSearch = ref("");
const readerOptions = computed(() => {
  const query = readerSearch.value.trim().toLowerCase();
  return props.meeting.attendees.filter((person) =>
    !person.materialOnly && (person.name + " " + person.employeeNo).toLowerCase().includes(query),
  );
});
let sequence = 0;
const items = ref(
  (draft?.items ?? []).map((item) => ({
    ...item,
    dueAt: meetingDateInput(item.dueAt),
    key: sequence++,
  })),
);
const extraTrackers = ref<Record<string, MeetingOption[]>>(
  Object.fromEntries((draft?.coordinationTrackers ?? []).map(({ key, trackers }) => [key, trackers])),
);
const busy = ref(false),
  error = ref("");
const publish = ref(false);
/** 全公司配合仅带入明确指定的人员，其他协调事项沿用原填报人和责任人。 */
const coordinationTasks = computed(() =>
  (props.meeting.coordinationResults ?? []).filter((result) => result.followUp).map((result) => {
    const author = props.meeting.attendees.find((person) => person.id === result.key.split(":")[0]);
    const defaults: MeetingOption[] = [];
    if (!result.companyWide) {
      if (result.reporterId) defaults.push({ id: result.reporterId, name: result.reporterName ?? "填报人" });
      else if (author) defaults.push({ id: author.userId, name: author.name });
    }
    const assignees = result.assignees ?? (result.assigneeId
      ? [{ id: result.assigneeId, name: result.assigneeName ?? "配合部门责任人" }] : []);
    defaults.push(...assignees.filter((person) => !defaults.some(({ id }) => id === person.id)));
    return { ...result, defaults };
  }),
);

function addItem() {
  items.value.push({
    content: "",
    trackers: [],
    dueAt: "",
    key: sequence++,
  });
}
async function save(submit: boolean) {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  try {
    if (submit && !minutes.decisions.trim() && !props.meeting.coordinationResults?.length)
      throw Error("请填写会议决议");
    await api("/meetings/" + props.meeting.id + "/minutes", {
      method: "PUT",
      headers: { "X-Expected-Version": String(props.meeting.rowVersion) },
      body: JSON.stringify({
        ...minutes,
        publish: submit,
        items: items.value.map((item) => ({
          content: item.content,
          assigneeIds: item.trackers.map((person) => person.id),
          dueAt: meetingInstant(item.dueAt),
        })),
        coordinationTrackers: coordinationTasks.value
          .filter((task) => extraTrackers.value[task.key]?.length)
          .map((task) => ({
            key: task.key,
            assigneeIds: extraTrackers.value[task.key].map((person) => person.id),
          })),
      }),
    });
    emit("saved", submit);
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <form class="meeting-section minutes-panel" @submit.prevent="save(publish)">
    <h2>会议纪要底稿</h2>
    <MeetingMinutesMaterial :meeting="meeting" :legacy="minutes.materialsText"
      :markdown="minutes.materialsMarkdown" editable
      @update:legacy="minutes.materialsText = $event ?? ''"
      @update:markdown="minutes.materialsMarkdown = $event ?? undefined" />
    <RichTextEditor v-model="minutes.decisions" label="会议决议" :rows="3" :limit="4100000" tables
      :required="publish && !meeting.coordinationResults?.length" />
    <fieldset v-if="meeting.shareAll == null" class="meeting-fieldset">
      <legend>发布后的共享范围</legend>
      <details v-if="minutes.notes" class="minutes-readers">
        <summary>
          会议记录共享对象 · 已选 {{ minutes.noteReaderIds.length }} 人
        </summary>
        <p>勾选可查看会议记录的受邀员工。</p>
        <label
          >查找受邀员工<input
            v-model="readerSearch"
            type="search"
            placeholder="姓名或工号"
        /></label>
        <div class="minutes-reader-list">
          <label
            v-for="person in readerOptions"
            :key="person.userId"
            class="minutes-check"
          >
            <input
              v-model="minutes.noteReaderIds"
              type="checkbox"
              :value="person.userId"
            />
            {{ person.name }} · {{ person.employeeNo }}
          </label>
          <p v-if="!readerOptions.length">没有匹配的受邀员工。</p>
        </div>
      </details>
      <label class="minutes-check">
        <input
          v-model="minutes.shareReports"
          type="checkbox"
        />向所有受邀员工共享工作汇报
      </label>
      <label
        v-if="meeting.materialTypes?.includes('COORDINATION')"
        class="minutes-check"
      >
        <input
          v-model="minutes.shareCoordination"
          type="checkbox"
        />向所有受邀员工共享协调事宜汇总
      </label>
    </fieldset>
    <template v-if="meeting.trackFollowUp">
      <div class="meeting-actions meeting-spread">
        <h3>会后待办</h3>
        <button type="button" class="secondary" @click="addItem">
          添加事项
        </button>
      </div>
      <fieldset v-for="task in coordinationTasks" :key="task.key" class="meeting-fieldset">
        <legend>协调事宜 · {{ task.subject }}</legend>
        <p v-if="task.conclusion">{{ task.conclusion }}</p>
        <MeetingTrackersPicker
          :model-value="extraTrackers[task.key] ?? []"
          :defaults="task.defaults"
          :departments="departments"
          @update:model-value="(people) => (extraTrackers[task.key] = people)"
        />
      </fieldset>
      <p v-if="!coordinationTasks.length && !items.length">
        点击「添加事项」填写内容、跟踪人员和期限。纪要发布后，每人都会收到反馈待办。
      </p>
      <fieldset
        v-for="(item, index) in items"
        :key="item.key"
        class="meeting-fieldset"
      >
        <legend>事项 {{ index + 1 }}</legend>
        <RichTextEditor v-model="item.content" label="事项内容" :limit="4000" :rows="2" required />
        <div class="meeting-form-row">
          <MeetingTrackersPicker v-model="item.trackers" :departments="departments" />
          <label
            >完成期限（北京时间）<ConfirmedDateField
              v-model="item.dueAt"
              type="datetime-local" time-zone="Asia/Shanghai"
              step="1"
              required
          /></label>
        </div>
        <button type="button" class="secondary" @click="items.splice(index, 1)">
          移除事项
        </button>
      </fieldset>
    </template>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <div class="meeting-actions">
      <button
        type="submit"
        class="secondary"
        :disabled="busy"
        @click="publish = false"
      >
        保存草稿
      </button>
      <button
        v-if="!publish"
        type="button"
        class="primary"
        :disabled="busy"
        @click="publish = true"
      >
        发布纪要
      </button>
      <template v-else>
        <span>{{
          meeting.trackFollowUp
            ? items.length + coordinationTasks.length
              ? "本次将分派 " +
                (items.length + coordinationTasks.length) +
                " 项会后待办。跟踪人员将分别收到反馈待办。"
              : "本次未添加会后待办，发布后不会向成员发送反馈待办。"
            : "发布纪要后会议自动办结。"
        }}</span>
        <button type="button" class="secondary" @click="publish = false">
          返回编辑
        </button>
        <button type="submit" class="primary" :disabled="busy">确认发布</button>
      </template>
    </div>
  </form>
</template>

<style scoped>
.minutes-panel {
  padding: 16px;
  background: var(--surface-muted);
  border: 1px solid var(--line);
  border-radius: 10px;
}
.minutes-panel h2 {
  font-size: 16px;
}
.minutes-panel .meeting-fieldset {
  background: var(--surface);
}
.minutes-readers {
  margin-bottom: 12px;
}
.minutes-readers summary {
  cursor: pointer;
  font-weight: 600;
}
.minutes-reader-list {
  max-height: 180px;
  overflow: auto;
  margin-top: 8px;
}
.minutes-panel .minutes-check {
  display: flex;
  flex-direction: row;
  align-items: center;
  gap: 8px;
  margin: 8px 0;
}
.minutes-check input[type="checkbox"] {
  width: 16px;
  height: 16px;
  min-height: 0;
}
</style>
