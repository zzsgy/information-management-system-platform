<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted } from "vue";
import ExpenseDesk from "./ExpenseDesk.vue";
import ExpenseForm from "./ExpenseForm.vue";
import VehicleTeam from "./VehicleTeam.vue";
import VehicleTripForm from "./VehicleTripForm.vue";
import { money } from "./expenses";
import { api, can, dateTime } from "./api";
import OfficeList from "./OfficeList.vue";
import OfficeDialog from "./OfficeDialog.vue";
import { saveOffice, type OfficeListRef } from "./office";
import {
  actions,
  carStates,
  stages,
  statuses,
  titles,
  issueLabel,
  type Action,
  type Team,
  type CarChoice,
  type Trip,
} from "./vehicleFlow";
import Icon from "../preview/PlatformIcon.vue";

/** 台账管理与调度岗位分别判断。 */
interface Vehicle {
  id: string;
  plate: string;
  model: string;
  seats: number;
  state: keyof typeof carStates;
  version: number;
}
const manager = computed(() => can("PLATFORM.VEHICLE_MANAGE"));
const team = ref<Team>({ version: 0, duties: [] }),
  editingTeam = ref(false);
const supervisor = computed(() => team.value.duties.includes("SUPERVISOR"));
const direct = computed(
  () => supervisor.value || team.value.duties.includes("ADMIN"),
);
const page = ref("trips");
const sections = computed(() => [
  { code: "trips", name: "用车调度" },
  { code: "pending", name: "待我办理" },
  { code: "vehicles", name: "车辆台账" },
  { code: "travel", name: "出行记录" },
  ...(manager.value ? [{ code: "costs", name: "费用与保养" }] : []),
]);
/** 站内消息与工作台直接定位本单，不能通过链接扩大列表权限。 */
const focusId =
  new URLSearchParams(location.hash.split("?")[1]).get("trip") || undefined;
const ledger = computed(() => page.value === "vehicles");
const list = ref<OfficeListRef>();
const expense = ref<Trip>();
const fleet = ref<CarChoice[]>([]),
  fleetError = ref("");
/** 逾期卡片置顶，台账行和行程同步使用最新状态。 */
const overduePlates = computed(
  () =>
    new Set(
      fleet.value.filter((v) => v.status === "OVERDUE").map((v) => v.plate),
    ),
);
let ticker: number,
  revision = 0;
/** 每分钟刷新车辆状态及可用岗位，不重置已打开的表单。 */
async function refreshCars() {
  const token = ++revision;
  try {
    const [data, roles] = await Promise.all([
      api<CarChoice[]>("/office/fleet", {}, false),
      api<Team>("/office/vehicle-team", {}, false),
    ]);
    if (token === revision) {
      fleet.value = data.sort(
        (a, b) =>
          Number(b.status === "OVERDUE") - Number(a.status === "OVERDUE"),
      );
      team.value = roles;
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
/** 选择业务动作时保留带版本的原单。 */
const form = ref<{ mode: Action; trip?: Trip }>();
function open(mode: Action, trip?: Trip) {
  form.value = { mode, trip };
}
/** 台账新建和编辑继续使用现有车辆接口。 */
const car = ref<Partial<Vehicle>>();
function edit(item?: Vehicle) {
  car.value = item
    ? { ...item }
    : {
        id: crypto.randomUUID(),
        plate: "",
        model: "",
        seats: 5,
        state: "ACTIVE",
      };
}
function saveCar() {
  const { plate, model, seats, state, id, version } = car.value!;
  return saveOffice("/office/vehicles/" + id, {
    plate,
    model,
    seats,
    state,
    version,
  });
}
/** 新建用车或台账回到第一页，处理后保留查询条件。 */
function saved() {
  if ((form.value && !form.value.trip) || (car.value && !car.value.version))
    list.value?.reset();
  else void list.value?.refresh();
  form.value = undefined;
  car.value = undefined;
  editingTeam.value = false;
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
    description="部门审批、行政审批、派车、出车、回厂登记与收车核对"
    :focus-id="focusId"
    :path="ledger ? '/office/vehicles' : '/office/trips'"
    :filters="page === 'trips' ? stages : ledger ? carStates : undefined"
    :preset="
      page === 'travel' ? 'TRAVEL' : page === 'pending' ? 'TODO' : undefined
    "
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
      <template v-if="!focusId && page === 'trips'">
        <button
          v-if="manager"
          class="secondary"
          :disabled="!team.version"
          @click="editingTeam = true"
        >
          流程人员设置
        </button>
        <button v-if="direct" class="secondary" @click="open('direct')">
          直接派车
        </button>
        <button class="primary" @click="open('apply')">
          <Icon name="plus" :size="16" />申请用车
        </button>
      </template>
      <button v-if="manager && ledger" class="primary" @click="edit()">
        <Icon name="plus" :size="16" />登记车辆
      </button>
      <a v-if="focusId" href="#/vehicles" class="secondary">全部用车单</a>
    </template>
    <template v-if="!focusId" #tabs>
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
          <b v-if="overduePlates.size" class="overdue"
            >{{ overduePlates.size }} 辆逾期未归</b
          >
        </div>
        <div v-if="fleetError" role="alert">{{ fleetError }}</div>
        <div v-else-if="fleet.length" class="fleet-grid">
          <div
            v-for="v in fleet"
            :key="v.plate"
            class="fleet-card"
            :class="{ late: v.status === 'OVERDUE' }"
          >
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
              :class="{
                quiet: row.state !== 'ACTIVE',
                overdue: overduePlates.has(row.plate),
              }"
              >{{
                statuses[
                  fleet.find((v) => v.plate === row.plate)?.status ?? row.state
                ]
              }}</span
            >
          </div>
          <div class="office-meta">{{ row.model }} · {{ row.seats }} 座</div>
        </div>
        <button v-if="manager" class="secondary" @click="edit(row)">
          编辑车辆
        </button>
      </template>
      <template v-else>
        <div class="office-main">
          <div class="office-heading">
            <strong>{{ row.destination }}</strong
            ><span class="office-tag" :class="{ quiet: !actions[row.stage] }">{{
              stages[row.stage]
            }}</span>
            <span v-if="row.direct" class="office-tag quiet">直接派车</span>
            <span
              v-if="
                row.overdue ||
                (row.state === 'DISPATCHED' &&
                  row.departedAt &&
                  !row.arrivedAt &&
                  row.plate &&
                  overduePlates.has(row.plate))
              "
              class="overdue"
              >逾期未归</span
            >
          </div>
          <div class="office-meta">
            <span
              >{{ row.rider || row.applicant }} · {{ row.department }} ·
              {{ row.passengers }} 人</span
            >
            <span
              >{{ dateTime(row.startsAt) }} 至 {{ dateTime(row.endsAt) }}</span
            >
          </div>
          <span>{{ row.purpose }}</span>
          <div v-if="row.plate || row.dispatchNote" class="office-meta">
            <span v-if="row.plate"
              >{{ row.plate }} · 驾驶员 {{ row.driver }}</span
            >
            <span>{{ row.dispatchNote }}</span>
          </div>
          <div v-if="row.departedAt" class="travel-log">
            <span
              >出车　{{ dateTime(row.departedAt) }} · {{ row.outKm }} 公里</span
            >
            <span v-if="row.arrivedAt || row.returnedAt"
              >回厂　{{ dateTime((row.arrivedAt || row.returnedAt)!) }} ·
              {{ row.inKm }} 公里</span
            >
            <strong v-if="row.distance != null"
              >行驶 {{ row.distance }} 公里</strong
            >
            <small
              >出车检查　{{ row.carCheck }}　{{ row.cleanCheck }}　{{
                row.checkNote
              }}</small
            >
            <small v-if="row.parking"
              >停放位置　{{ row.parking }}　回厂车况　{{
                row.returnCheck
              }}</small
            >
            <span class="trip-amount" v-for="cost in row.costs" :key="cost.id"
              >{{ cost.item }} {{ money(cost.amount) }} {{ cost.note }}</span
            >
            <small v-if="row.differences?.length" class="overdue"
              >信息偏差　{{
                row.differences.map((key) => issueLabel(row, key)).join("、")
              }}　{{ row.differenceNote }}</small
            >
            <small v-else-if="row.checkedAt && row.differences"
              >相关信息核对无误</small
            >
          </div>
          <div v-else-if="row.returnedAt" class="office-meta">
            {{ dateTime(row.returnedAt) }} 归还 · 历史记录未登记公里数
          </div>
          <span v-if="row.reason" class="office-meta"
            >驳回原因　{{ row.reason }}</span
          >
          <details v-if="row.events.length" class="history">
            <summary>办理记录 · {{ row.events.length }}</summary>
            <div v-for="(event, index) in row.events" :key="index">
              {{ dateTime(event.createdAt) }}　{{ event.name }} ·
              {{ titles[event.action] }}
            </div>
          </details>
        </div>
        <div class="office-actions">
          <button
            v-if="row.mine && row.state === 'PENDING'"
            class="text-button"
            @click="open('cancel', row)"
          >
            取消申请
          </button>
          <button
            v-if="supervisor && row.state === 'DISPATCHED' && !row.departedAt"
            class="text-button"
            @click="open('void', row)"
          >
            撤销派车
          </button>
          <template v-if="row.handler && actions[row.stage]">
            <button
              v-if="row.state === 'PENDING'"
              class="secondary"
              @click="open('reject', row)"
            >
              驳回
            </button>
            <button class="primary" @click="open(actions[row.stage]!, row)">
              {{ titles[actions[row.stage]!] }}
            </button>
          </template>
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
  <VehicleTripForm
    v-if="form"
    v-bind="form"
    :team="team"
    @close="form = undefined"
    @saved="saved"
  />
  <VehicleTeam
    v-if="editingTeam"
    :team="team"
    @close="editingTeam = false"
    @saved="saved"
  />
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
    v-if="car"
    :title="car.version ? '编辑车辆' : '登记车辆'"
    :action="car.version ? '保存修改' : '登记车辆'"
    :save="saveCar"
    @close="car = undefined"
    @saved="saved"
  >
    <div class="flow-dialog-fields">
      <label
        >车牌号<input
          v-model.trim="car.plate"
          maxlength="16"
          required
          :readonly="!!car.version"
      /></label>
      <label
        >车型<input v-model.trim="car.model" maxlength="60" required
      /></label>
      <label
        >核定座位数（含驾驶员）<input
          v-model.number="car.seats"
          type="number"
          min="2"
          max="100"
          required
      /></label>
      <label
        >车辆状态<select v-model="car.state">
          <option v-for="(label, key) in carStates" :key="key" :value="key">
            {{ label }}
          </option>
        </select></label
      >
    </div>
  </OfficeDialog>
</template>
<style scoped>
.history {
  font-size: 13px;
  color: var(--text-secondary);
  line-height: 1.8;
}
.history summary {
  cursor: pointer;
  width: fit-content;
  color: var(--brand);
}
.fleet-card.late,
.office-heading .office-tag.overdue,
.overdue {
  color: var(--danger);
  background: var(--danger-soft);
  border-color: var(--danger);
}
.overdue {
  padding: 4px 8px;
  border-radius: 6px;
  font-size: 13px;
}
.fleet-card.late span,
.travel-log small.overdue {
  color: var(--danger);
  font-weight: 650;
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
  flex-wrap: wrap;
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
.fleet-card .SERVICE::before {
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
