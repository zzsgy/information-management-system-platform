<script setup lang="ts">
import { computed, ref } from "vue";
import { api, can } from "./api";
import { partyFile, saveOffice, type OfficeListRef } from "./office";
import OfficePicker from "./OfficePicker.vue";
import OfficeList from "./OfficeList.vue";
import OfficeDialog from "./OfficeDialog.vue";
import Icon from "../preview/PlatformIcon.vue";

/** 两种名册使用相同列，发展人员另有不可覆盖的培养历程。 */
const props = defineProps<{ members: boolean }>();
const stages = {
  APPLICANT: "入党申请人",
  ACTIVIST: "入党积极分子",
  CANDIDATE: "发展对象",
  PROBATION: "预备党员",
  MEMBER: "正式党员",
};
type Stage = keyof typeof stages;
const order = Object.keys(stages) as Stage[];
interface Profile {
  id: string;
  employeeNo: string;
  name: string;
  fields: Record<string, string>;
  stage: Stage;
  version: number;
  recordedOn: string;
  history: {
    stage: Stage;
    recordedOn: string;
    note: string;
    recorder: string;
  }[];
}
const section = props.members ? "members" : "development";
const heading = props.members ? "支部党员" : "党员发展";
const base = "/office/roster/" + section;
const manager = computed(() =>
  can(
    props.members
      ? "PLATFORM.PARTY_MEMBER_MANAGE"
      : "PLATFORM.PARTY_DEVELOPMENT_MANAGE",
  ),
);
const list = ref<OfficeListRef>(),
  target = ref<Profile>();
const titles = {
  add: props.members ? "录入正式党员" : "录入发展人员",
  edit: "编辑资料",
  read: "人员资料",
  upload: "批量导入",
  view: "发展历程",
  append: "新增培养记录",
};
type Mode = keyof typeof titles;
const mode = ref<Mode>(),
  draft = ref<Record<string, string>>({}),
  stage = ref<Stage>("APPLICANT"),
  day = ref(""),
  note = ref("");
const file = ref<File>(),
  error = ref(""),
  result = ref(""),
  busy = ref(false);
let id = "",
  version = 0;
const columns = [
  "类别",
  "序号",
  "姓名",
  "性别",
  "民族",
  "身份证号码",
  "出生年月",
  "年龄",
  "联系电话",
  "家庭具体地址",
  "籍贯",
  "户口性质",
  "学历",
  "毕业学校",
  "专业",
  "职务",
  "申请入党时间",
  "确定入党积极分子时间",
  "参加积极分子培训时间",
  "积极分子结业证时间",
  "拟确定发展对象时间",
  "确定为发展对象时间",
  "支部发展对象公示时间",
  "发展对象上级备案时间",
  "发展对象结业证时间",
  "支部接收为预备党员时间",
  "预备党员上级备案时间",
  "预备党员转正时间",
  "培养联系人／入党介绍人",
  "所在支部",
  "备注",
];
const parts = [
  { title: "基本信息", keys: columns.slice(0, 12) },
  { title: "学历与任职", keys: columns.slice(12, 16) },
  { title: "入党与培养时间", keys: columns.slice(16, 28) },
  { title: "联系人与支部", keys: columns.slice(28) },
];
const choices = computed(() => {
  const i = order.indexOf(target.value?.stage ?? "APPLICANT");
  return order.slice(i, i + 2);
});
const read = computed(() => mode.value === "view" || mode.value === "read");

/** 仅在管理者主动打开编辑页时取回未脱敏内容，关闭后清空。 */
async function open(action: Mode, row?: Profile) {
  if (busy.value) return;
  error.value = result.value = "";
  target.value = row;
  id = row?.id ?? crypto.randomUUID();
  day.value = note.value = "";
  file.value = undefined;
  stage.value = row?.stage ?? "APPLICANT";
  draft.value = row
    ? { ...row.fields, 工号: row.employeeNo }
    : { 类别: props.members ? "正式党员" : stages.APPLICANT };
  if (action === "edit" && row) {
    busy.value = true;
    try {
      const detail = await api<{
        version: number;
        fields: Record<string, string>;
      }>(base + "/" + id);
      version = detail.version;
      draft.value = { ...detail.fields, 工号: row.employeeNo };
    } catch (e) {
      error.value = (e as Error).message;
      return;
    } finally {
      busy.value = false;
    }
  }
  mode.value = action;
}
function close() {
  mode.value = undefined;
  target.value = undefined;
  draft.value = {};
  file.value = undefined;
  note.value = "";
}
/** 一次只提交一种业务，修改资料不改变人员关联和阶段。 */
async function save() {
  if (mode.value === "upload") {
    if (!file.value) throw new Error("请先选择填写完成的 Excel 模板");
    const data = await partyFile(file.value, 4);
    const batch = await api<{ count: number }>(base + "/import", {
      method: "POST",
      body: JSON.stringify({ data }),
    });
    result.value = "本次成功导入 " + batch.count + " 人。";
    return;
  }
  if (mode.value === "append")
    return saveOffice("/office/development/" + id + "/records", {
      stage: stage.value,
      recordedOn: day.value,
      note: note.value,
      version: target.value!.version,
    });
  const fields: Record<string, string | number> = { ...draft.value };
  if (mode.value === "edit") {
    delete fields.姓名;
    delete fields.类别;
    delete fields.工号;
    fields.version = version;
  } else {
    if (!fields.姓名) delete fields.姓名;
    if (!props.members) {
      fields.记录日期 = day.value;
      fields.培养记录 = note.value;
    }
  }
  return saveOffice(base + "/" + id, fields);
}
function saved() {
  if (mode.value === "append") void list.value?.refresh();
  else list.value?.reset();
  close();
}
</script>
<template>
  <!-- @vue-generic {Profile} -->
  <OfficeList
    ref="list"
    section="党建工作"
    :heading="heading"
    icon="people"
    :filters="members ? undefined : stages"
    :path="'/office/' + section"
    :description="
      manager
        ? '按工号关联在职员工，可横向滚动查看完整信息。'
        : '仅展示本人资料，敏感信息已遮挡。'
    "
    placeholder="搜索工号、姓名或所在支部"
    :empty="'暂无' + heading + '记录'"
  >
    <template #actions>
      <template v-if="manager">
        <a class="text-button" :href="'/api/v1' + base + '/template'" download
          >下载模板</a
        >
        <button class="secondary" @click="open('upload')">批量导入</button>
        <button class="primary" @click="open('add')">
          <Icon name="plus" :size="16" />{{ titles.add }}
        </button>
      </template>
    </template>
    <template #tabs>
      <p v-if="error" class="form-error" role="alert">{{ error }}</p>
      <p v-if="result" role="status" class="imported">{{ result }}</p>
    </template>
    <template #table="{ rows, page, size }">
      <div
        class="party-scroll"
        tabindex="0"
        :aria-label="heading + '名册，可横向滚动'"
      >
        <table class="party-sheet">
          <thead>
            <tr>
              <th v-for="key in columns" :key="key">{{ key }}</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(row, i) in rows" :key="row.id">
              <td v-for="key in columns" :key="key">
                <template v-if="key === '姓名'"
                  ><button class="person-link" @click="open('read', row)">
                    {{ row.name }}</button
                  ><small>{{ row.employeeNo }}</small></template
                >
                <span v-else-if="key === '类别'" class="office-tag">{{
                  row.fields[key]
                }}</span>
                <template v-else-if="key === '序号'">{{
                  row.fields[key] || (page - 1) * size + i + 1
                }}</template>
                <template v-else>{{ row.fields[key] || "—" }}</template>
              </td>
              <td>
                <div class="buttons">
                  <button
                    v-if="manager"
                    class="text-button"
                    :disabled="busy"
                    @click="open('edit', row)"
                  >
                    编辑
                  </button>
                  <button v-else class="text-button" @click="open('read', row)">
                    资料
                  </button>
                  <template v-if="!members"
                    ><button class="text-button" @click="open('view', row)">
                      历程
                    </button>
                    <button
                      v-if="manager"
                      class="text-button"
                      @click="open('append', row)"
                    >
                      新增培养记录
                    </button></template
                  >
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>
  </OfficeList>
  <OfficeDialog
    v-if="mode"
    :title="titles[mode]"
    :action="
      mode === 'upload'
        ? '确认导入'
        : mode === 'append'
          ? '保存记录'
          : '保存资料'
    "
    :save="read ? undefined : save"
    @close="close"
    @saved="saved"
  >
    <template v-if="mode === 'upload'">
      <p class="office-note">
        仅导入本表尚未登记的人员，工号须对应在职账号。姓名如填写须与账号一致。第一行标记和表头请保留，从第
        3 行开始填写。
      </p>
      <p v-if="!members">
        类别请填写{{
          Object.values(stages).join("、")
        }}。未填记录日期时按导入当天建档。
      </p>
      <p>
        身份证号请设为文本。出生年月格式为 YYYY-MM，其他日期为
        YYYY-MM-DD。单次最多 1000 行，4 MB。任一行失败，本批不写入。
      </p>
      <a :href="'/api/v1' + base + '/template'" download
        >下载{{ heading }}模板</a
      >
      <label
        >选择 Excel 文件<input
          type="file"
          accept=".xlsx"
          required
          @change="file = ($event.target as HTMLInputElement).files?.[0]"
      /></label>
    </template>
    <template v-else-if="target && (mode === 'view' || mode === 'append')">
      <p class="office-note">
        {{ target.name }}　{{ target.employeeNo }}　{{ stages[target.stage] }}
      </p>
      <ol v-if="mode === 'view'" class="development-track">
        <li v-for="(item, i) in target.history" :key="i">
          <h3>{{ stages[item.stage] }}</h3>
          <span class="office-meta"
            >{{ item.recordedOn }} · 记录人 {{ item.recorder }}</span
          >
          <p class="office-text">{{ item.note }}</p>
        </li>
      </ol>
      <template v-else>
        <label
          >发展阶段<select v-model="stage">
            <option v-for="key in choices" :key="key" :value="key">
              {{ stages[key] }}
            </option>
          </select></label
        >
        <label
          >记录日期<input
            v-model="day"
            :min="target.recordedOn"
            type="date"
            required
        /></label>
        <label
          >培养记录<textarea
            v-model.trim="note"
            maxlength="3000"
            rows="5"
            required
          />
        </label>
      </template>
    </template>
    <template v-else>
      <p v-if="mode === 'edit'" class="office-note">
        仅供核对及更正本人负责的资料。工号与姓名跟随账号{{
          members ? "。" : "，发展阶段通过新增培养记录更新。"
        }}
      </p>
      <p v-else-if="mode === 'add'" class="office-note">
        工号必填，姓名可留空，系统按工号匹配。其余资料可稍后补充。
      </p>
      <OfficePicker
        v-if="mode === 'add'"
        :scope="members ? 'members' : 'development'"
        label="从公司人员中选择"
        @select="
          (p) => {
            draft.工号 = p.employeeNo;
            draft.姓名 = p.name;
          }
        "
      />
      <label
        >员工工号<input
          v-model.trim="draft.工号"
          required
          maxlength="64"
          :readonly="mode !== 'add'"
      /></label>
      <section v-for="part in parts" :key="part.title">
        <h3>{{ part.title }}</h3>
        <div class="roster-fields">
          <label v-for="key in part.keys" :key="key"
            >{{ key }}
            <span v-if="read">{{ draft[key] || "—" }}</span>
            <select
              v-else-if="key === '类别' && mode === 'add' && !members"
              v-model="draft[key]"
            >
              <option v-for="value in stages" :key="value">{{ value }}</option>
            </select>
            <textarea
              v-else-if="key === '备注'"
              v-model.trim="draft[key]"
              rows="3"
              maxlength="2000"
            />
            <input
              v-else
              v-model.trim="draft[key]"
              :readonly="key === '类别' || (key === '姓名' && mode !== 'add')"
              :type="
                key.endsWith('时间')
                  ? 'date'
                  : key === '出生年月'
                    ? 'month'
                    : 'text'
              "
              :maxlength="key === '姓名' ? 128 : 256"
            />
          </label>
        </div>
      </section>
      <template v-if="mode === 'add' && !members">
        <h3>初次培养记录</h3>
        <label>记录日期<input v-model="day" type="date" required /></label>
        <label
          >培养记录<textarea
            v-model.trim="note"
            maxlength="3000"
            rows="4"
            placeholder="选填"
          />
        </label>
      </template>
    </template>
  </OfficeDialog>
</template>
<style scoped>
.party-scroll {
  max-height: 64vh;
  overflow: auto;
  border: 1px solid var(--line);
  border-radius: 10px;
  margin-bottom: 20px;
}
.party-sheet {
  width: max-content;
  min-width: 100%;
  border-collapse: separate;
  border-spacing: 0;
  font-size: 14px;
}
.party-sheet :is(td, th) {
  background: var(--surface);
  padding: 13px 14px;
  max-width: 220px;
  line-height: 1.6;
  overflow-wrap: anywhere;
  white-space: normal;
  vertical-align: middle;
  text-align: left;
  border-bottom: 1px solid var(--line);
}
.party-sheet th {
  position: sticky;
  top: 0;
  background: var(--surface-muted);
  z-index: 2;
  max-width: 148px;
  font-weight: 600;
  color: var(--ink);
}
.party-sheet tr:hover td {
  background: var(--brand-soft);
}
.party-sheet :is(td, th):nth-child(3) {
  position: sticky;
  left: 0;
  z-index: 1;
  border-right: 1px solid var(--line);
}
.party-sheet :is(td, th):last-child {
  position: sticky;
  right: 0;
  z-index: 1;
  border-left: 1px solid var(--line);
}
.party-sheet th:is(:nth-child(3), :last-child) {
  z-index: 3;
}
.person-link {
  border: none;
  background: none;
  font-weight: 650;
  color: var(--brand);
  padding: 0;
}
.party-sheet small {
  display: block;
  color: var(--text-secondary);
  font-size: 12px;
}
.buttons {
  display: flex;
  gap: 5px;
  white-space: nowrap;
}
.buttons button {
  padding: 4px 5px;
  color: var(--brand);
}
.roster-fields {
  margin-top: 12px;
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(188px, 100%), 1fr));
  gap: 14px;
}
.roster-fields label {
  min-width: 0;
  display: grid;
  gap: 5px;
  align-content: end;
}
.roster-fields span {
  display: block;
  font-weight: 400;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}
.roster-fields :is(input, select, textarea) {
  margin: 0;
}
.roster-fields input:read-only {
  background: var(--surface-muted);
}
.imported {
  color: var(--brand);
  padding-top: 12px;
}
@media (max-width: 750px) {
  .party-sheet :is(td, th):last-child {
    position: static;
  }
  .party-sheet th:last-child {
    position: sticky;
    right: auto;
  }
}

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
