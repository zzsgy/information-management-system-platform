<script setup lang="ts">
import { computed, reactive, ref } from "vue";
import { can } from "./api";
import { saveOffice, type OfficeListRef } from "./office";
import OfficeList from "./OfficeList.vue";
import OfficeDialog from "./OfficeDialog.vue";
import Icon from "../preview/PlatformIcon.vue";

/** 顺序仅用于显示进度和提示下一阶段，不依据时间自动变更人员身份。 */
const stages = {
  APPLICANT: "入党申请人",
  ACTIVIST: "入党积极分子",
  CANDIDATE: "发展对象",
  PROBATION: "预备党员",
  MEMBER: "正式党员",
};
type Stage = keyof typeof stages;
interface RecordItem {
  stage: Stage;
  recordedOn: string;
  note: string;
  recorder: string;
}
interface Profile {
  id: string;
  employeeNo: string;
  name: string;
  stage: Stage;
  recordedOn: string;
  version: number;
  history: RecordItem[];
}
/** 只读员工查看本人，管理人员负责建档和追加培养记录。 */
const manager = computed(() => can("PLATFORM.PARTY_DEVELOPMENT_MANAGE"));
const list = ref<OfficeListRef>(),
  target = ref<Profile>();
const titles = {
  add: "新建发展档案",
  view: "发展历程",
  append: "新增培养记录",
};
const mode = ref<keyof typeof titles>();
const draft = reactive({
  employeeNo: "",
  stage: "APPLICANT" as Stage,
  recordedOn: "",
  note: "",
});
const order = Object.keys(stages) as Stage[];
let id = "";
/** 已建档人员只允许记录当前阶段或推进至下一阶段。 */
const choices = computed(() => {
  if (!target.value) return order;
  const position = order.indexOf(target.value.stage);
  return order.slice(position, position + 2);
});
function open(action: keyof typeof titles, row?: Profile) {
  mode.value = action;
  target.value = row;
  id = row?.id ?? crypto.randomUUID();
  Object.assign(draft, {
    employeeNo: "",
    stage: row?.stage ?? "APPLICANT",
    recordedOn: "",
    note: "",
  });
}
/** 历史记录只增不改，版本不一致保留填写内容并提示。 */
async function save() {
  const path = "/office/development/" + id;
  const { employeeNo, stage, recordedOn, note } = draft;
  if (!target.value)
    return saveOffice(path, { employeeNo, stage, recordedOn, note });
  return saveOffice(path + "/records", {
    version: target.value.version,
    stage,
    recordedOn,
    note,
  });
}
function saved() {
  if (target.value) void list.value?.refresh();
  else list.value?.reset();
  mode.value = undefined;
}
</script>

<template>
  <!-- @vue-generic {Profile} -->
  <OfficeList
    ref="list"
    section="党建工作"
    heading="党员发展"
    icon="people"
    :filters="stages"
    path="/office/development"
    :description="
      manager
        ? '按工号建档，跟踪发展阶段，记录培养和考察情况。'
        : '查看本人的发展阶段与培养记录。'
    "
    placeholder="搜索工号或姓名"
    empty="暂无发展档案"
  >
    <template #actions
      ><button v-if="manager" class="primary" @click="open('add')">
        <Icon name="plus" :size="16" />新建发展档案
      </button></template
    >
    <template #default="{ row }">
      <div class="office-main">
        <div class="office-heading">
          <strong>{{ row.name }}</strong
          ><span class="office-meta">{{ row.employeeNo }}</span
          ><span class="office-tag">{{ stages[row.stage] }}</span>
        </div>
        <div class="office-meta">
          最近记录　{{ row.recordedOn }}　共 {{ row.history.length }} 条
        </div>
      </div>
      <div class="office-actions">
        <button class="secondary" @click="open('view', row)">发展历程</button>
        <button v-if="manager" class="secondary" @click="open('append', row)">
          新增培养记录
        </button>
      </div>
    </template>
  </OfficeList>
  <OfficeDialog
    v-if="mode"
    :title="titles[mode]"
    :action="mode === 'add' ? '确认建档' : '保存记录'"
    :save="mode === 'view' ? undefined : save"
    @close="mode = undefined"
    @saved="saved"
  >
    <p v-if="target" class="office-note">
      {{ target.name }}　{{ target.employeeNo }}　{{ stages[target.stage] }}
    </p>
    <ol v-if="mode === 'view'" class="development-track">
      <li v-for="(item, index) in target?.history" :key="index">
        <h3>{{ stages[item.stage] }}</h3>
        <span class="office-meta"
          >{{ item.recordedOn }} · 记录人 {{ item.recorder }}</span
        >
        <p class="office-text">{{ item.note }}</p>
      </li>
    </ol>
    <template v-else>
      <label v-if="!target"
        >员工工号<input
          v-model.trim="draft.employeeNo"
          required
          maxlength="64"
          placeholder="填写在职员工的完整工号"
      /></label>
      <div class="flow-dialog-fields">
        <label
          >发展阶段<select v-model="draft.stage">
            <option v-for="key in choices" :key="key" :value="key">
              {{ stages[key] }}
            </option>
          </select></label
        >
        <label
          >记录日期<input
            v-model="draft.recordedOn"
            :min="target?.recordedOn"
            type="date"
            required
        /></label>
      </div>
      <label
        >培养记录<textarea
          v-model.trim="draft.note"
          maxlength="3000"
          rows="6"
          required
        /><small>记录将保留在发展历程中，本人获授权后可查看。</small></label
      >
    </template>
  </OfficeDialog>
</template>

<style scoped>
.development-track {
  list-style: none;
  padding: 0 0 0 8px;
  margin: 0;
}
.development-track li {
  border-left: 2px solid var(--line);
  position: relative;
  padding: 0 0 22px 20px;
}
.development-track li:last-child {
  padding-bottom: 0;
}
.development-track li::before {
  content: "";
  position: absolute;
  left: -6px;
  top: 5px;
  border-radius: 50%;
  background: var(--brand);
  width: 10px;
  height: 10px;
}
.development-track .office-meta {
  margin: 4px 0;
}
</style>
