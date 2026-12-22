<script setup lang="ts">
import { computed, reactive, ref } from "vue";
import { can, dateTime } from "./api";
import { officeTime, saveOffice, type OfficeListRef } from "./office";
import OfficeList from "./OfficeList.vue";
import OfficeDialog from "./OfficeDialog.vue";
import Icon from "../preview/PlatformIcon.vue";

/** 组织生活类型与活动状态分别记录。普通参会者只能看到自己的签到状态。 */
const kinds = {
  COMMITTEE: "支委会会议",
  THEME: "主题党日",
  ASSEMBLY: "党员大会",
  CLASS: "党课",
  REVIEW: "组织生活会及民主评议党员",
  GROUP: "党小组会",
};
const states = {
  UPCOMING: "未开始",
  OPEN: "签到中",
  ENDED: "已结束",
  FILED: "已归档",
  CANCELLED: "已取消",
};
interface EventRow {
  id: string;
  version: number;
  title: string;
  kind: keyof typeof kinds;
  location: string;
  startsAt: string;
  endsAt: string;
  agenda: string;
  state: keyof typeof states;
  signed: boolean;
  attendees?: string[];
  minutes?: string;
}
const manager = computed(() => can("PLATFORM.PARTY_EVENT_MANAGE"));
const list = ref<OfficeListRef>(),
  target = ref<EventRow>();
const titles = {
  add: "发起会议",
  view: "活动详情",
  attend: "本人签到",
  cancel: "取消活动",
  minutes: "登记纪要",
};
const mode = ref<keyof typeof titles>();
/** 每次新安排使用独立编号，签到身份由服务端会话推导。 */
const blank = () => ({
  title: "",
  kind: "ASSEMBLY",
  startsAt: "",
  endsAt: "",
  location: "",
  agenda: "",
});
const draft = reactive(blank()),
  minutes = ref("");
let id = "";
function open(action: keyof typeof titles, row?: EventRow) {
  mode.value = action;
  target.value = row;
  id = row?.id ?? crypto.randomUUID();
  Object.assign(draft, blank());
  minutes.value = "";
}
/** 不在本地伪造签到时间或活动状态，保存后重新读取可见记录。 */
async function save() {
  const path = "/office/events/" + id;
  if (mode.value === "add") {
    if (draft.endsAt <= draft.startsAt)
      throw new Error("结束时间须晚于开始时间。");
    return saveOffice(path, {
      ...draft,
      startsAt: officeTime(draft.startsAt),
      endsAt: officeTime(draft.endsAt),
    });
  }
  return saveOffice(
    path + "/" + mode.value,
    mode.value === "attend"
      ? {}
      : {
          version: target.value?.version,
          minutes: mode.value === "minutes" ? minutes.value : undefined,
        },
  );
}
function saved() {
  if (mode.value === "add") list.value?.reset();
  else void list.value?.refresh();
  mode.value = undefined;
}
</script>

<template>
  <!-- @vue-generic {EventRow} -->
  <OfficeList
    ref="list"
    section="党建工作"
    heading="组织生活"
    icon="calendar"
    :categories="kinds"
    path="/office/events"
    description="查看活动安排，在活动期间签到，结束后查阅纪要。"
    placeholder="搜索主题或地点"
    empty="暂无组织生活安排"
  >
    <template #actions>
      <button class="secondary" @click="list?.refresh()">刷新</button>
      <button v-if="manager" class="primary" @click="open('add')">
        <Icon name="plus" :size="16" />发起会议
      </button>
    </template>
    <template #default="{ row }">
      <div class="office-main">
        <div class="office-heading">
          <strong>{{ row.title }}</strong
          ><span class="office-tag" :class="{ quiet: row.state !== 'OPEN' }">{{
            states[row.state]
          }}</span>
        </div>
        <div class="office-meta">
          <span>{{ kinds[row.kind] }}</span
          ><span
            >{{ dateTime(row.startsAt) }} 至 {{ dateTime(row.endsAt) }}</span
          ><span>{{ row.location }}</span>
        </div>
        <span v-if="row.signed">已签到</span>
      </div>
      <div class="office-actions">
        <button class="secondary" @click="open('view', row)">
          {{ row.minutes ? "查看纪要" : "活动详情" }}
        </button>
        <button
          v-if="row.state === 'OPEN' && !row.signed"
          class="primary"
          @click="open('attend', row)"
        >
          本人签到
        </button>
        <button
          v-if="manager && row.state === 'UPCOMING'"
          class="text-button"
          @click="open('cancel', row)"
        >
          取消活动
        </button>
        <button
          v-if="manager && row.state === 'ENDED'"
          class="primary"
          @click="open('minutes', row)"
        >
          登记纪要
        </button>
      </div>
    </template>
  </OfficeList>
  <OfficeDialog
    v-if="mode"
    :title="titles[mode]"
    :save="mode === 'view' ? undefined : save"
    :action="titles[mode]"
    @close="mode = undefined"
    @saved="saved"
  >
    <template v-if="mode === 'add'">
      <label
        >会议主题<input v-model.trim="draft.title" required maxlength="120"
      /></label>
      <div class="flow-dialog-fields">
        <label
          >会议类型<select v-model="draft.kind">
            <option v-for="(label, key) in kinds" :value="key" :key="key">
              {{ label }}
            </option>
          </select></label
        >
        <label
          >会议地点<input
            v-model.trim="draft.location"
            required
            maxlength="120"
        /></label>
        <label
          >开始时间<input
            v-model="draft.startsAt"
            type="datetime-local"
            required
        /></label>
        <label
          >结束时间<input v-model="draft.endsAt" type="datetime-local" required
        /></label>
      </div>
      <label
        >活动议程<textarea
          v-model.trim="draft.agenda"
          rows="5"
          maxlength="3000"
          required
        />
      </label>
    </template>
    <template v-else-if="target">
      <h3>{{ target.title }}</h3>
      <div class="office-note">
        {{ kinds[target.kind] }} · {{ target.location }}<br />{{
          dateTime(target.startsAt)
        }}
        至 {{ dateTime(target.endsAt) }}
      </div>
      <template v-if="mode === 'view'">
        <h3>活动议程</h3>
        <p class="office-text">{{ target.agenda }}</p>
        <template v-if="target.minutes"
          ><h3>活动纪要</h3>
          <p class="office-text">{{ target.minutes }}</p></template
        >
      </template>
      <p v-if="target.attendees && (mode === 'view' || mode === 'minutes')">
        已签到 {{ target.attendees.length }} 人　{{
          target.attendees.join("、")
        }}
      </p>
      <label v-if="mode === 'minutes'"
        >活动纪要<textarea
          v-model.trim="minutes"
          rows="8"
          maxlength="10000"
          required
        /><small>提交后活动归档，拥有三会一课权限的人员可以查阅。</small></label
      >
      <p v-else-if="mode === 'attend'">确认以当前登录账号签到？</p>
      <p v-else-if="mode === 'cancel'">确认取消本次活动？取消后将停止签到。</p>
    </template>
  </OfficeDialog>
</template>
