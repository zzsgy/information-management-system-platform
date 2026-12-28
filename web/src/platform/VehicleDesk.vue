<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted, watch } from "vue";
import ExpenseDesk from "./ExpenseDesk.vue";
import ExpenseForm from "./ExpenseForm.vue";
import VehicleTeam from "./VehicleTeam.vue";
import VehicleTripForm from "./VehicleTripForm.vue";
import VehicleFleet from "./VehicleFleet.vue";
import VehicleRecord from "./VehicleRecord.vue";
import { api, can, type Page } from "./api";
import OfficeList from "./OfficeList.vue";
import OfficeDialog from "./OfficeDialog.vue";
import { saveOffice, type OfficeListRef } from "./office";
import {
  actions,
  withVisibleRoutes,
  carStates,
  stages,
  titles,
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
/** 逾期未归、未按时发车依次置顶。 */
function urgency(v: CarChoice) {
  return v.status === "OVERDUE" ? 2 : v.status === "BUSY" ? 1 : 0;
}
let ticker: number,
  revision = 0;
/** 车辆状态接口不含人员资料。仅从当前员工有权查看的在途单据中补齐派车信息。 */
async function attachRoutes(cars: CarChoice[], token: number) {
  if (
    !cars.some((v) =>
      ["BUSY", "OUT", "OVERDUE", "BOOKED", "REVIEW"].includes(v.status),
    )
  )
    return;
  const routes: Trip[] = [];
  // 只读取已派出的在途单，不遍历历史记录，离开调度页后停止翻页。
  for (let n = 1; ; n++) {
    const result = await api<Page<Trip>>(
      "/office/trips?filter=DISPATCHED&page=" + n,
      {},
      false,
    );
    if (token !== revision || page.value !== "trips") return;
    routes.push(...result.items);
    if (!result.hasNext || !result.items.length) break;
  }
  fleet.value = withVisibleRoutes(cars, routes);
}
/** 每分钟刷新车辆状态及可用岗位，不重置已打开的表单。 */
async function refreshCars() {
  const token = ++revision;
  try {
    const [data, roles] = await Promise.all([
      api<CarChoice[]>("/office/fleet", {}, false),
      api<Team>("/office/vehicle-team", {}, false),
    ]);
    if (token === revision) {
      fleet.value = data.sort((a, b) => urgency(b) - urgency(a));
      team.value = roles;
      fleetError.value = "";
      if (page.value === "trips" && !focusId) {
        try {
          await attachRoutes(fleet.value, token);
        } catch {
          /* 详情不可用时保留本次最新车况，不沿用上次人员资料。 */
        }
      }
    }
  } catch (e) {
    if (token === revision) fleetError.value = (e as Error).message;
  }
}
watch(page, (value) => {
  if (value === "trips") void refreshCars();
});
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
      <VehicleFleet v-if="page === 'trips'" :cars="fleet" :error="fleetError" />
    </template>
    <template #default="{ row }">
      <template v-if="'model' in row">
        <div class="office-main">
          <div class="office-heading">
            <strong>{{ row.plate }}</strong
            ><span class="office-meta"
              >{{ row.model }} · {{ row.seats }} 座</span
            >
            <span v-if="row.state !== 'ACTIVE'" class="office-tag quiet">{{
              carStates[row.state]
            }}</span>
          </div>
        </div>
        <button v-if="manager" class="secondary" @click="edit(row)">
          编辑车辆
        </button>
      </template>
      <VehicleRecord
        v-else
        :row="row"
        :focused="!!focusId"
        :late="
          !!(
            row.overdue ||
            (row.stage === 'RETURN' &&
              row.plate &&
              overduePlates.has(row.plate))
          )
        "
      >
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
      </VehicleRecord>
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
.travel-tabs {
  flex-wrap: wrap;
  gap: 0 20px;
}
</style>
