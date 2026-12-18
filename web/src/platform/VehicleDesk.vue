<script setup lang="ts">
import { ref, reactive, computed } from "vue";
import { can, dateTime } from "./api";
import OfficeList from "./OfficeList.vue";
import OfficeDialog from "./OfficeDialog.vue";
import { officeTime, saveOffice, type OfficeListRef } from "./office";
import Icon from "../preview/PlatformIcon.vue";

/** 车辆台账和用车单有各自的状态与更新版本。 */
interface Vehicle {
  id: string;
  plate: string;
  model: string;
  seats: number;
  state: keyof typeof carStates;
  version: number;
}
interface Trip {
  id: string;
  applicant: string;
  mine: boolean;
  destination: string;
  purpose: string;
  passengers: number;
  startsAt: string;
  endsAt: string;
  state: keyof typeof tripStates;
  plate?: string;
  driver?: string;
  reason?: string;
  returnedAt?: string;
  version: number;
}
const carStates = { ACTIVE: "可调度", SERVICE: "维保中", INACTIVE: "已停用" };
const tripStates = {
  PENDING: "待派车",
  DISPATCHED: "已派车",
  RETURNED: "已归还",
  REJECTED: "已驳回",
  CANCELLED: "已取消",
};
/** 列表组件按当前用户权限读取自己的申请或全部用车记录。 */
const manager = computed(() => can("PLATFORM.VEHICLE_MANAGE"));
const ledger = ref(false),
  list = ref<OfficeListRef>();
const titles = {
  add: "登记车辆",
  edit: "编辑车辆",
  apply: "申请用车",
  dispatch: "安排派车",
  reject: "驳回申请",
  cancel: "取消申请",
  return: "确认归还",
};
const mode = ref<keyof typeof titles>(),
  target = ref<Trip>(),
  car = ref<Vehicle>();
/** 同一表单从空白默认值或选中记录开始，旧窗口输入不跨记录保留。 */
const fields = () => ({
  plate: "",
  model: "",
  seats: 5,
  state: "ACTIVE",
  destination: "",
  purpose: "",
  passengers: 1,
  startsAt: "",
  endsAt: "",
  driver: "",
  reason: "",
});
const draft = reactive(fields());
let id = "";
function open(action: keyof typeof titles, trip?: Trip, vehicle?: Vehicle) {
  mode.value = action;
  id = trip?.id ?? vehicle?.id ?? crypto.randomUUID();
  target.value = trip;
  car.value = vehicle;
  Object.assign(draft, fields(), vehicle);
}
/** 使用车牌匹配台账中的可用车辆，派车时由服务端复核时段和座位。 */
async function save() {
  if (mode.value === "add" || mode.value === "edit") {
    const { plate, model, seats, state } = draft;
    return saveOffice("/office/vehicles/" + id, {
      plate,
      model,
      seats,
      state,
      version: car.value?.version,
    });
  }
  const path = "/office/trips/" + id;
  if (mode.value === "apply") {
    const { destination, purpose, passengers, startsAt, endsAt } = draft;
    if (endsAt <= startsAt) throw new Error("预计归还时间须晚于出发时间。");
    return saveOffice(path, {
      destination,
      purpose,
      passengers,
      startsAt: officeTime(startsAt),
      endsAt: officeTime(endsAt),
    });
  }
  const change =
    mode.value === "dispatch"
      ? { plate: draft.plate, driver: draft.driver }
      : mode.value === "reject"
        ? { reason: draft.reason }
        : {};
  return saveOffice(path + "/" + mode.value, {
    version: target.value?.version,
    ...change,
  });
}
/** 新增回到最新一页，处理存量记录时保留查询条件。 */
function saved() {
  if (mode.value === "apply" || mode.value === "add") list.value?.reset();
  else void list.value?.refresh();
  mode.value = undefined;
}
</script>

<template>
  <!-- @vue-generic {Vehicle | Trip} -->
  <OfficeList
    ref="list"
    section="行政管理"
    heading="车辆管理"
    icon="briefcase"
    :description="
      manager
        ? '维护车辆台账，按申请时段安排车辆和驾驶员。'
        : '提交用车需求，查看派车结果和归还记录。'
    "
    :path="ledger ? '/office/vehicles' : '/office/trips'"
    :filters="ledger ? carStates : tripStates"
    :placeholder="ledger ? '搜索车牌号、车型' : '搜索目的地、事由或车牌号'"
    :empty="ledger ? '尚未登记车辆' : '暂无用车申请'"
  >
    <template #actions>
      <button v-if="!ledger" class="primary" @click="open('apply')">
        <Icon name="plus" :size="16" />申请用车
      </button>
      <button v-else-if="manager" class="primary" @click="open('add')">
        <Icon name="plus" :size="16" />登记车辆
      </button>
    </template>
    <template #tabs>
      <div class="office-tabs">
        <button :aria-pressed="!ledger" @click="ledger = false">
          {{ manager ? "用车调度" : "我的用车" }}
        </button>
        <button :aria-pressed="ledger" @click="ledger = true">车辆台账</button>
      </div>
    </template>
    <template #default="{ row }">
      <template v-if="'model' in row">
        <div class="office-main">
          <div class="office-heading">
            <strong>{{ row.plate }}</strong
            ><span
              class="office-tag"
              :class="{ quiet: row.state !== 'ACTIVE' }"
              >{{ carStates[row.state] }}</span
            >
          </div>
          <div class="office-meta">{{ row.model }} · {{ row.seats }} 座</div>
        </div>
        <button
          v-if="manager"
          class="secondary"
          @click="open('edit', undefined, row)"
        >
          编辑车辆
        </button>
      </template>
      <template v-else>
        <div class="office-main">
          <div class="office-heading">
            <strong>{{ row.destination }}</strong
            ><span
              class="office-tag"
              :class="{ quiet: !['PENDING', 'DISPATCHED'].includes(row.state) }"
              >{{ tripStates[row.state] }}</span
            >
          </div>
          <div class="office-meta">
            <span>{{ row.applicant }} · {{ row.passengers }} 人</span
            ><span
              >{{ dateTime(row.startsAt) }} 至 {{ dateTime(row.endsAt) }}</span
            >
          </div>
          <span>{{ row.purpose }}</span>
          <div v-if="row.plate" class="office-meta">
            <span>{{ row.plate }} · 驾驶员 {{ row.driver }}</span
            ><span v-if="row.returnedAt"
              >{{ dateTime(row.returnedAt) }} 归还</span
            >
          </div>
          <span v-if="row.reason">驳回原因　{{ row.reason }}</span>
        </div>
        <div class="office-actions">
          <template v-if="row.state === 'PENDING'">
            <button
              v-if="row.mine"
              class="text-button"
              @click="open('cancel', row)"
            >
              取消申请
            </button>
            <template v-if="manager">
              <button class="secondary" @click="open('reject', row)">
                驳回
              </button>
              <button class="primary" @click="open('dispatch', row)">
                派车
              </button>
            </template>
          </template>
          <button
            v-if="manager && row.state === 'DISPATCHED'"
            class="secondary"
            @click="open('return', row)"
          >
            确认归还
          </button>
        </div>
      </template>
    </template>
  </OfficeList>
  <OfficeDialog
    v-if="mode"
    :title="titles[mode]"
    :action="mode === 'edit' ? '保存修改' : titles[mode]"
    :save="save"
    @close="mode = undefined"
    @saved="saved"
  >
    <template v-if="mode === 'add' || mode === 'edit'">
      <div class="flow-dialog-fields">
        <label
          >车牌号<input
            v-model.trim="draft.plate"
            maxlength="16"
            required
            :readonly="!!car"
        /></label>
        <label
          >车型<input v-model.trim="draft.model" maxlength="60" required
        /></label>
        <label
          >核定座位数（含驾驶员）<input
            v-model.number="draft.seats"
            type="number"
            min="2"
            max="100"
            required
        /></label>
        <label
          >车辆状态<select v-model="draft.state">
            <option v-for="(label, key) in carStates" :key="key" :value="key">
              {{ label }}
            </option>
          </select></label
        >
      </div>
    </template>
    <template v-else-if="mode === 'apply'">
      <div class="flow-dialog-fields">
        <label
          >目的地<input
            v-model.trim="draft.destination"
            maxlength="120"
            required
        /></label>
        <label
          >乘车人数（不含驾驶员）<input
            v-model.number="draft.passengers"
            type="number"
            min="1"
            max="99"
            required
        /></label>
        <label
          >出发时间<input
            v-model="draft.startsAt"
            type="datetime-local"
            required
        /></label>
        <label
          >预计归还时间<input
            v-model="draft.endsAt"
            type="datetime-local"
            required
        /></label>
      </div>
      <label
        >用车事由<textarea
          v-model.trim="draft.purpose"
          rows="4"
          maxlength="500"
          required
        />
      </label>
    </template>
    <template v-else-if="target">
      <p class="office-note">
        {{ target.applicant }} · {{ target.destination }} ·
        {{ target.passengers }} 人<br />{{ dateTime(target.startsAt) }} 至
        {{ dateTime(target.endsAt) }}
      </p>
      <div v-if="mode === 'dispatch'" class="flow-dialog-fields">
        <label
          >调度车牌号<input
            v-model.trim="draft.plate"
            placeholder="输入已登记的车牌号"
            maxlength="16"
            required
        /></label>
        <label
          >驾驶员<input v-model.trim="draft.driver" maxlength="60" required
        /></label>
      </div>
      <label v-else-if="mode === 'reject'"
        >驳回原因<textarea
          v-model.trim="draft.reason"
          rows="3"
          maxlength="500"
          required
        />
      </label>
      <p v-else-if="mode === 'return'">
        确认 {{ target.plate }} 已归还？系统将记录当前归还时间。
      </p>
      <p v-else>确认取消本次用车申请？</p>
    </template>
  </OfficeDialog>
</template>
