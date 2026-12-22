<script setup lang="ts">
import { ref, reactive, computed, onMounted, onUnmounted } from "vue";
import ExpenseDesk from "./ExpenseDesk.vue";
import ExpenseForm from "./ExpenseForm.vue";
import OfficePicker from "./OfficePicker.vue";
import { localMinute, money } from "./expenses";
import { api, can, dateTime } from "./api";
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
  rider: string;
  department: string;
  departedAt?: string;
  outKm?: number;
  inKm?: number;
  distance?: number;
  carCheck?: string;
  cleanCheck?: string;
  checkNote?: string;
  costs?: { item: string; amount: number }[];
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
const page = ref("trips");
const sections = computed(() => [
  { code: "trips", name: manager.value ? "用车调度" : "我的用车" },
  { code: "vehicles", name: "车辆台账" },
  { code: "travel", name: "出行记录" },
  ...(manager.value ? [{ code: "costs", name: "费用与保养" }] : []),
]);
const ledger = computed(() => page.value === "vehicles");
const list = ref<OfficeListRef>();
const expense = ref<Trip>();
const statuses = {
  ...carStates,
  OVERDUE: "逾期未归",
  OUT: "已出车",
  BUSY: "已派车",
  BOOKED: "有预约",
};
interface CarChoice {
  plate: string;
  model: string;
  seats: number;
  status: keyof typeof statuses;
  reason?: string;
}
const fleet = ref<CarChoice[]>([]),
  choices = ref<CarChoice[]>([]),
  fleetError = ref(""),
  choiceError = ref("");
let ticker: number,
  revision = 0;
/** 所有用车人可看车况，不披露其他申请人的行程。选车时使用该申请的独立核对结果。 */
async function refreshCars() {
  const token = ++revision;
  try {
    const data = await api<CarChoice[]>("/office/fleet", {}, false);
    if (token === revision) {
      fleet.value = data;
      fleetError.value = "";
    }
  } catch (e) {
    if (token === revision) fleetError.value = (e as Error).message;
  }
}
onMounted(() => {
  void refreshCars();
  ticker = window.setInterval(() => {
    if (!document.hidden) void refreshCars();
  }, 60000);
});
onUnmounted(() => window.clearInterval(ticker));
async function available(trip: string) {
  choices.value = [];
  choiceError.value = "";
  try {
    const data = await api<CarChoice[]>("/office/fleet?trip=" + trip);
    if (id === trip) {
      choices.value = data;
      if (!data.some((v) => !v.reason))
        choiceError.value =
          "当前时段暂无符合要求的车辆，请检查时段、座位和车辆状态。";
    }
  } catch (e) {
    if (id === trip) choiceError.value = (e as Error).message;
  }
}
const titles = {
  add: "登记车辆",
  edit: "编辑车辆",
  apply: "申请用车",
  dispatch: "安排派车",
  reject: "驳回申请",
  cancel: "取消申请",
  depart: "登记出车",
  return: "登记收车",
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
  time: localMinute(),
  km: "",
  carCheck: "",
  cleanCheck: "",
  checkNote: "",
});
const draft = reactive(fields());
let id = "";
function open(action: keyof typeof titles, trip?: Trip, vehicle?: Vehicle) {
  mode.value = action;
  id = trip?.id ?? vehicle?.id ?? crypto.randomUUID();
  target.value = trip;
  car.value = vehicle;
  Object.assign(draft, fields(), vehicle);
  if (action === "dispatch") void available(id);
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
  if (mode.value === "depart" || mode.value === "return") {
    const { km, time, carCheck, cleanCheck, checkNote } = draft;
    const check =
      mode.value === "depart" ? { carCheck, cleanCheck, checkNote } : {};
    return saveOffice(path + "/" + mode.value, {
      version: target.value?.version,
      time: officeTime(time),
      km: String(km),
      ...check,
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
  void refreshCars();
}
</script>

<template>
  <ExpenseDesk v-if="page === 'costs' && manager" vehicle
    ><div class="office-tabs travel-tabs">
      <button
        v-for="tab in sections"
        :key="tab.code"
        :aria-pressed="page === tab.code"
        @click="page = tab.code"
      >
        {{ tab.name }}
      </button>
    </div></ExpenseDesk
  >
  <!-- @vue-generic {Vehicle | Trip} -->
  <OfficeList
    v-else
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
    :filters="page === 'travel' ? undefined : ledger ? carStates : tripStates"
    :preset="page === 'travel' ? 'TRAVEL' : undefined"
    :placeholder="ledger ? '搜索车牌号、车型' : '搜索目的地、事由或车牌号'"
    :empty="ledger ? '尚未登记车辆' : '暂无用车申请'"
  >
    <template #actions>
      <button
        class="secondary"
        @click="
          refreshCars();
          list?.refresh();
        "
      >
        刷新
      </button>
      <button v-if="page === 'trips'" class="primary" @click="open('apply')">
        <Icon name="plus" :size="16" />申请用车
      </button>
      <button
        v-else-if="manager && ledger"
        class="primary"
        @click="open('add')"
      >
        <Icon name="plus" :size="16" />登记车辆
      </button>
    </template>
    <template #tabs>
      <div class="office-tabs travel-tabs">
        <button
          v-for="tab in sections"
          :key="tab.code"
          :aria-pressed="page === tab.code"
          @click="page = tab.code"
        >
          {{ tab.name }}
        </button>
      </div>
      <div v-if="page !== 'travel'" class="fleet">
        <div class="fleet-title">
          <strong>车辆状态</strong
          ><span
            >{{ fleet.length }} 辆 · 暂无安排
            {{ fleet.filter((v) => v.status === "ACTIVE").length }} 辆</span
          >
        </div>
        <div v-if="fleetError" role="alert">{{ fleetError }}</div>
        <div v-else-if="fleet.length" class="fleet-grid">
          <div v-for="v in fleet" :key="v.plate" class="fleet-card">
            <strong>{{ v.plate }}</strong
            ><span :class="v.status">{{ statuses[v.status] }}</span>
            <small>{{ v.model }} · {{ v.seats }} 座</small>
          </div>
        </div>
        <small v-else>尚未登记车辆</small>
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
              >{{
                statuses[
                  fleet.find((v) => v.plate === row.plate)?.status ?? row.state
                ]
              }}</span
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
              >{{
                row.state === "DISPATCHED" && row.departedAt
                  ? "已出车"
                  : tripStates[row.state]
              }}</span
            >
          </div>
          <div class="office-meta">
            <span
              >{{ row.rider || row.applicant }} · {{ row.department }} ·
              {{ row.passengers }} 人</span
            ><span
              >{{ dateTime(row.startsAt) }} 至 {{ dateTime(row.endsAt) }}</span
            >
          </div>
          <span>{{ row.purpose }}</span>
          <div v-if="row.plate" class="office-meta">
            <span>{{ row.plate }} · 驾驶员 {{ row.driver }}</span>
          </div>
          <div v-if="row.departedAt" class="travel-log">
            <span
              >出车　{{ dateTime(row.departedAt) }} · {{ row.outKm }} 公里</span
            >
            <span v-if="row.returnedAt"
              >收车　{{ dateTime(row.returnedAt) }} · {{ row.inKm }} 公里</span
            >
            <strong v-if="row.distance != null"
              >行驶 {{ row.distance }} 公里</strong
            >
            <small
              >车况 {{ row.carCheck }}　卫生 {{ row.cleanCheck }}　{{
                row.checkNote
              }}</small
            >
            <span class="trip-amount" v-for="cost in row.costs" :key="cost.item"
              >{{ cost.item }} {{ money(cost.amount) }}</span
            >
          </div>
          <span v-else-if="row.returnedAt" class="office-meta"
            >{{ dateTime(row.returnedAt) }} 归还 · 历史记录未登记公里数</span
          >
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
            @click="open(row.departedAt ? 'return' : 'depart', row)"
          >
            {{ row.departedAt ? "登记收车" : "登记出车" }}
          </button>
          <button
            v-if="manager && row.departedAt"
            class="secondary"
            @click="expense = row"
          >
            登记费用
          </button>
        </div>
      </template>
    </template>
  </OfficeList>
  <ExpenseForm
    v-if="expense"
    vehicle
    :trip="expense"
    @close="expense = undefined"
    @saved="
      expense = undefined;
      list?.refresh();
    "
  />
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
        {{ target.rider || target.applicant }} · {{ target.department }} ·
        {{ target.destination }} · {{ target.passengers }} 人<br />{{
          dateTime(target.startsAt)
        }}
        至
        {{ dateTime(target.endsAt) }}
      </p>
      <div v-if="mode === 'dispatch'" class="flow-dialog-fields">
        <label
          >调度车牌号<select v-model="draft.plate" required>
            <option value="" disabled>选择已核对的车辆</option>
            <option
              v-for="v in choices"
              :key="v.plate"
              :value="v.plate"
              :disabled="!!v.reason"
            >
              {{ v.plate }} · {{ v.seats }} 座 · {{ v.reason || "时段可用" }}
            </option>
          </select></label
        >
        <label
          >驾驶员<input
            v-model.trim="draft.driver"
            placeholder="可输入姓名或从下方选取"
            maxlength="60"
            required
        /></label>
        <OfficePicker
          class="driver-pick"
          scope="driver"
          label="选择驾驶员"
          @select="(p) => (draft.driver = p.name)"
        />
        <span
          v-if="choiceError"
          role="alert"
          class="form-error"
          style="grid-column: 1/-1"
          >{{ choiceError }}</span
        >
      </div>
      <template v-else-if="mode === 'depart' || mode === 'return'">
        <strong
          >{{ target.plate }}　驾驶员 {{ target.driver }}　{{
            target.department
          }}</strong
        >
        <div class="flow-dialog-fields">
          <label
            >{{ mode === "depart" ? "实际出车时间" : "实际收车时间"
            }}<input type="datetime-local" v-model="draft.time" required
          /></label>
          <label
            >{{ mode === "depart" ? "出车前公里数" : "收车后公里数"
            }}<input
              inputmode="decimal"
              placeholder="读取仪表盘，精确到 0.1 公里"
              v-model="draft.km"
              required
              maxlength="11"
          /></label>
          <template v-if="mode === 'depart'">
            <label
              >出车前车况<select v-model="draft.carCheck" required>
                <option value="" disabled>请选择</option>
                <option>正常</option>
                <option>已检修复核</option>
              </select></label
            >
            <label
              >卫生检查<select v-model="draft.cleanCheck" required>
                <option value="" disabled>请选择</option>
                <option>合格</option>
                <option>已清洁复核</option>
              </select></label
            >
          </template>
        </div>
        <label v-if="mode === 'depart'"
          >检查及处理说明<textarea
            v-model.trim="draft.checkNote"
            maxlength="500"
            rows="3"
            placeholder="如有复核，请填写具体情况"
          />
        </label>
        <p v-else class="office-note">
          出车读数 {{ target.outKm }} 公里　<span
            v-if="
              target.outKm != null &&
              draft.km &&
              Number(draft.km) >= target.outKm
            "
            >本次行驶
            {{ (Number(draft.km) - target.outKm).toFixed(1) }} 公里</span
          >
        </p>
      </template>
      <label v-else-if="mode === 'reject'"
        >驳回原因<textarea
          v-model.trim="draft.reason"
          rows="3"
          maxlength="500"
          required
        />
      </label>
      <p v-else>确认取消本次用车申请？</p>
    </template>
  </OfficeDialog>
</template>
<style scoped>
.driver-pick :deep(> button) {
  margin-left: auto;
}
.trip-amount {
  font-size: 13px;
  color: var(--brand);
  font-weight: 550;
}
.travel-tabs {
  flex-wrap: wrap;
  gap: 0 20px;
}
.fleet {
  padding: 18px 0;
  border-bottom: 1px solid var(--line);
}
.fleet-title {
  display: flex;
  gap: 14px;
  align-items: baseline;
  margin-bottom: 12px;
}
.fleet-title span,
.fleet-card small {
  font-size: 13px;
  color: var(--text-secondary);
}
.fleet-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(min(214px, 100%), 1fr));
  gap: 10px;
  max-height: 195px;
  overflow: auto;
}
.fleet-card {
  background: var(--surface-muted);
  border-radius: 10px;
  border: 1px solid var(--line);
  padding: 14px;
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  gap: 8px;
  align-items: center;
  overflow-wrap: anywhere;
}
.fleet-card small {
  grid-column: 1/-1;
}
.fleet-card span {
  font-size: 12px;
  color: var(--text-secondary);
  display: flex;
  align-items: center;
  gap: 5px;
}
.fleet-card span::before {
  content: "";
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: currentColor;
}
.fleet-card .ACTIVE::before {
  background: #23926d;
}
.fleet-card :is(.BUSY, .OUT, .BOOKED) {
  color: var(--brand);
}
.fleet-card :is(.SERVICE, .OVERDUE)::before {
  background: #e48e21;
}
.travel-log {
  display: flex;
  align-items: center;
  gap: 8px 20px;
  flex-wrap: wrap;
  padding: 10px 14px;
  background: var(--surface-muted);
  border-radius: 8px;
  font-size: 13px;
}
.travel-log strong {
  color: var(--brand);
}
.travel-log small {
  width: 100%;
  font-size: 13px;
  color: var(--text-secondary);
}
</style>
