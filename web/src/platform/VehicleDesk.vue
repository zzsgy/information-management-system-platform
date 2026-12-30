<script setup lang="ts">
import ConfirmedDateField from "../components/ConfirmedDateField.vue";
import { ref, computed, onMounted, onUnmounted, watch } from "vue";
import ExpenseDesk from "./ExpenseDesk.vue";
import ExpenseForm from "./ExpenseForm.vue";
import VehicleTeam from "./VehicleTeam.vue";
import VehicleTripForm from "./VehicleTripForm.vue";
import VehicleFleet from "./VehicleFleet.vue";
import VehicleExport from "./VehicleExport.vue";
import VehicleCorrection from "./VehicleCorrection.vue";
import VehicleRemove from "./VehicleRemove.vue";
import VehicleRecord from "./VehicleRecord.vue";
import { api, can } from "./api";
import OfficeList from "./OfficeList.vue";
import OfficeDialog from "./OfficeDialog.vue";
import { saveOffice, type OfficeListRef } from "./office";
import {
  actions,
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
  /** 保险周期与保养计划由车辆主管维护，历史关联保养支出。 */
  insuranceFrom?: string;
  insuranceTo?: string;
  nextService?: string;
  services?: {
    id: string;
    occurredOn: string;
    note: string;
    odometer?: number;
    nextService?: string;
  }[];
  version: number;
}
const manager = computed(() => can("PLATFORM.VEHICLE_MANAGE"));
const team = ref<Team>({ version: 0, duties: [] }),
  editingTeam = ref(false);
const supervisor = computed(() => team.value.duties.includes("SUPERVISOR"));
/** 业务维护不授予流程人员配置权。主管空缺时，服务端另返回生效的主管职责。 */
const admin = computed(() => team.value.duties.includes("ADMIN"));
const ledgerEditor = computed(() => manager.value || admin.value);
const care = computed(() => supervisor.value || admin.value);
const correction = ref<Trip>();
const direct = computed(
  () => supervisor.value || team.value.duties.includes("ADMIN"),
);
/** 车辆主管可登记本模块费用，不据此开放行政费用或流程人员设置。 */
const costsAllowed = computed(() => ledgerEditor.value || supervisor.value);
const exported = ref<{ row?: Trip }>();
const servicePlate = ref<string>();
const page = ref("trips");
/** 已派车筛选沿用原出行记录口径，包括已收车记录。 */
const tripFilters = { TRAVEL: "已关联车辆", ...stages };
const sections = computed(() => [
  { code: "trips", name: "用车调度" },
  { code: "pending", name: "待我办理" },
  { code: "vehicles", name: "车辆台账" },
  ...(costsAllowed.value ? [{ code: "costs", name: "费用与保养" }] : []),
]);
/** 站内消息与工作台直接定位本单，不能通过链接扩大列表权限。 */
const focusId =
  new URLSearchParams(location.hash.split("?")[1]).get("trip") || undefined;
const ledger = computed(() => page.value === "vehicles");
const list = ref<OfficeListRef>();
const expense = ref<Trip>();
/** 任职刷新后，及时关闭已无权使用的费用入口。 */
watch(costsAllowed, (allowed) => {
  if (allowed) return;
  expense.value = undefined;
  servicePlate.value = undefined;
  if (page.value === "costs") page.value = "trips";
});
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
  return v.status === "OVERDUE" ? 2 : v.status === "LATE_START" ? 1 : 0;
}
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
      fleet.value = data.sort((a, b) => urgency(b) - urgency(a));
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
  const {
    plate,
    model,
    seats,
    state,
    id,
    version,
    insuranceFrom,
    insuranceTo,
    nextService,
  } = car.value!;
  const care =
    supervisor.value || admin.value
      ? {
          insuranceFrom: insuranceFrom || null,
          insuranceTo: insuranceTo || null,
          nextService: nextService || null,
        }
      : undefined;
  if (!ledgerEditor.value)
    return saveOffice("/office/vehicles/" + id + "/care", { version, ...care });
  return saveOffice("/office/vehicles/" + id, {
    plate,
    model,
    seats,
    state,
    version,
    ...care,
  });
}
/** 新建用车或台账回到第一页，处理后保留查询条件。 */
function saved() {
  if ((form.value && !form.value.trip) || (car.value && !car.value.version))
    list.value?.reset();
  else void list.value?.refresh();
  correction.value = undefined;
  form.value = undefined;
  car.value = undefined;
  editingTeam.value = false;
  void refreshCars();
}
</script>

<template>
  <ExpenseDesk
    v-if="page === 'costs' && costsAllowed"
    vehicle
    :supervisor="supervisor"
    :admin="admin"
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
    :filters="page === 'trips' ? tripFilters : ledger ? carStates : undefined"
    :preset="page === 'pending' ? 'TODO' : undefined"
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
      <button
        v-if="!focusId && page === 'trips'"
        class="secondary"
        @click="exported = {}"
      >
        批量导出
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
      <button v-if="ledgerEditor && ledger" class="primary" @click="edit()">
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
      <h2 v-if="page === 'trips'" class="trip-heading">出行记录</h2>
    </template>
    <template #default="{ row }">
      <section class="ledger" v-if="'model' in row">
        <div class="office-heading">
          <strong>{{ row.plate }}</strong
          ><span class="office-meta">{{ row.model }} · {{ row.seats }} 座</span>
          <span v-if="row.state !== 'ACTIVE'" class="office-tag quiet">{{
            carStates[row.state]
          }}</span>
        </div>
        <div class="schedule">
          <small>保险有效期</small
          ><span>{{
            row.insuranceFrom
              ? row.insuranceFrom + " 至 " + row.insuranceTo
              : "未登记"
          }}</span>
        </div>
        <div class="schedule">
          <small>下次保养</small><span>{{ row.nextService || "未登记" }}</span>
        </div>
        <div class="office-actions">
          <button
            v-if="care"
            class="secondary"
            @click="servicePlate = row.plate"
          >
            登记保养
          </button>
          <button
            v-if="ledgerEditor || supervisor"
            class="secondary"
            @click="edit(row)"
          >
            {{ ledgerEditor ? "编辑车辆" : "维护档案" }}
          </button>
          <VehicleRemove
            v-if="admin"
            section="vehicles"
            :row="row"
            :label="'车辆 ' + row.plate"
            @saved="saved"
          />
        </div>
        <details v-if="row.services?.length">
          <summary>
            保养记录 · {{ row.services.length }} 次　最近
            {{ row.services[0].occurredOn }}
          </summary>
          <div v-for="entry in row.services" :key="entry.id" class="service">
            <b>{{ entry.occurredOn }}</b
            ><span>{{ entry.note || "保养" }}</span
            ><span v-if="entry.odometer != null">{{ entry.odometer }} 公里</span
            ><span v-if="entry.nextService"
              >下次保养 {{ entry.nextService }}</span
            >
          </div>
        </details>
        <small v-else-if="row.services">暂无保养记录</small>
      </section>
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
          v-if="costsAllowed && row.departedAt"
          class="secondary"
          @click="expense = row"
        >
          登记费用
        </button>
        <button class="secondary" @click="exported = { row }">导出表单</button>
        <template v-if="admin" #corrections>
          <button type="button" class="text-button" @click="correction = row">
            更正行程
          </button>
          <VehicleRemove
            section="trips"
            :row="row"
            :label="
              '行程 ' + (row.plate || row.rider) + ' · ' + row.destination
            "
            @saved="saved"
          />
        </template>
      </VehicleRecord>
    </template>
  </OfficeList>
  <VehicleCorrection
    v-if="correction && admin"
    :row="correction"
    :team="team"
    :fleet="fleet"
    @close="correction = undefined"
    @saved="saved"
  />
  <VehicleExport
    v-if="exported"
    :row="exported.row"
    @close="exported = undefined"
  />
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
    v-if="expense || servicePlate"
    :service-plate="servicePlate"
    vehicle
    :trip="expense"
    @close="
      expense = undefined;
      servicePlate = undefined;
    "
    @saved="
      expense = undefined;
      servicePlate = undefined;
      list?.refresh();
    "
  />
  <OfficeDialog
    v-if="car"
    :title="
      !ledgerEditor ? '维护车辆档案' : car.version ? '编辑车辆' : '登记车辆'
    "
    :action="car.version ? '保存修改' : '登记车辆'"
    :save="saveCar"
    @close="car = undefined"
    @saved="saved"
  >
    <div v-if="ledgerEditor" class="flow-dialog-fields">
      <label
        >车牌号<input
          v-model.trim="car.plate"
          maxlength="16"
          required
          :readonly="!!car.version && !admin"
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
    <strong v-else>{{ car.plate }} · {{ car.model }}</strong>
    <template v-if="care">
      <strong>保险与保养</strong>
      <div class="flow-dialog-fields">
        <label
          >保险开始日期<ConfirmedDateField
            time-zone="Asia/Shanghai"
            v-model="car.insuranceFrom"
            type="date"
            :required="!!car.insuranceTo"
            :max="car.insuranceTo || undefined"
        /></label>
        <label
          >保险结束日期<ConfirmedDateField
            time-zone="Asia/Shanghai"
            v-model="car.insuranceTo"
            type="date"
            :required="!!car.insuranceFrom"
            :min="car.insuranceFrom || undefined"
        /></label>
        <label
          >下次保养日期<ConfirmedDateField
            time-zone="Asia/Shanghai"
            v-model="car.nextService"
            type="date"
        /></label>
      </div>
    </template>
  </OfficeDialog>
</template>
<style scoped>
.trip-heading {
  font-size: 16px;
  margin: 20px 0 0;
}
.travel-tabs {
  flex-wrap: wrap;
  gap: 0 20px;
}
.ledger {
  width: 100%;
  display: grid;
  grid-template-columns: 1.1fr 1fr 0.7fr auto;
  align-items: center;
  gap: 12px 20px;
  font-size: 14px;
}
.ledger small {
  font-size: 13px;
  color: var(--text-secondary);
}
.ledger details {
  grid-column: 1/-1;
  font-size: 13px;
}
.ledger summary {
  width: fit-content;
  cursor: pointer;
  color: var(--brand);
  padding-block: 4px;
}
.schedule {
  display: grid;
  gap: 6px;
}
.service {
  display: flex;
  gap: 8px 24px;
  padding: 10px;
  background: var(--surface-muted);
  border-bottom: 1px solid var(--line);
  flex-wrap: wrap;
  overflow-wrap: anywhere;
}
@container (max-width:1000px) {
  .ledger {
    grid-template-columns: 1fr 1fr;
  }
}
@container (max-width:600px) {
  .ledger {
    grid-template-columns: 1fr;
  }
}
</style>
