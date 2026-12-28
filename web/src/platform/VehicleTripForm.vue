<script setup lang="ts">
import ConfirmedDateField from "../components/ConfirmedDateField.vue";
import { computed, reactive, ref, onMounted } from "vue";
import { api, dateTime } from "./api";
import { localMinute, money } from "./expenses";
import { officeTime, saveOffice } from "./office";
import OfficeDialog from "./OfficeDialog.vue";
import VehicleCharges from "./VehicleCharges.vue";
import { chargeTotal, type TripCharge } from "./vehicleCosts";
import {
  titles,
  statuses,
  reviewFields,
  type Action,
  type Trip,
  type Team,
  type CarChoice,
} from "./vehicleFlow";

/** 每次打开表单固定单据版本，后端拒绝覆盖其他人已处理的节点。 */
const props = defineProps<{ mode: Action; trip?: Trip; team: Team }>();
const emit = defineEmits<{ close: []; saved: [] }>();
const id = props.trip?.id || crypto.randomUUID();
const path = "/office/trips/" + id;
const version = props.trip?.version;
/** 派车沿用申请信息，允许调度时补充最终目的地、事宜与备注。 */
const draft = reactive({
  destination: props.trip?.destination || "",
  purpose: props.trip?.purpose || "",
  passengers: 1,
  startsAt: "",
  endsAt: "",
  plate: "",
  driverId: "",
  dispatchNote: "",
  initialKm: "",
  reason: "",
  time: localMinute(),
  km: "",
  carCheck: "",
  cleanCheck: "",
  checkNote: "",
  parking: "",
  returnCheck: "",
  costs: [] as TripCharge[],
  review: "",
  differences: [] as string[],
  differenceNote: "",
});
const planned = props.mode === "apply" || props.mode === "direct";
const dispatch = props.mode === "direct" || props.mode === "dispatch";
const drivers = computed(
  () => props.team.people?.filter((p) => p.active && p.duty === "DRIVER") ?? [],
);
const cars = ref<CarChoice[]>([]),
  error = ref("");
const vehicle = computed(() => cars.value.find((v) => v.plate === draft.plate));
/** 首次出车且没有历史仪表读数，只有车辆主管可初始化。 */
const first = computed(
  () =>
    !!vehicle.value &&
    vehicle.value.previousKm == null &&
    props.team.duties.includes("SUPERVISOR"),
);
const total = computed(
  () =>
    props.trip?.costs?.reduce(
      (sum, c) => sum + Math.round(c.amount * 100),
      0,
    ) ?? 0,
);
/** 审批单预先检查冲突；直接派车提交时以服务端锁车复核为准。 */
onMounted(async () => {
  if (!dispatch) return;
  try {
    cars.value = await api<CarChoice[]>(
      "/office/fleet" + (props.trip ? "?trip=" + id : ""),
    );
    if (!cars.value.length) error.value = "请先登记车辆。";
  } catch (e) {
    error.value = (e as Error).message;
  }
});
/** 按实际动作组装白名单，不从出车表单提交只读里程。 */
async function save() {
  const {
    destination,
    purpose,
    passengers,
    startsAt,
    endsAt,
    plate,
    driverId,
    dispatchNote,
    initialKm,
    time,
    km,
    carCheck,
    cleanCheck,
    checkNote,
    parking,
    returnCheck,
    costs,
    review,
    differences,
    differenceNote,
  } = draft;
  if (planned && endsAt <= startsAt)
    throw new Error("预计归还时间须晚于出发时间。");
  const plan = planned
    ? { passengers, startsAt: officeTime(startsAt), endsAt: officeTime(endsAt) }
    : { version };
  if (props.mode === "apply")
    return saveOffice(path, { ...plan, destination, purpose });
  const send = (data: object = {}) =>
    saveOffice(path + "/" + props.mode, { version, ...data });
  if (dispatch)
    return send({
      ...plan,
      destination,
      purpose,
      plate,
      driverId,
      dispatchNote,
      ...(first.value && initialKm ? { initialKm } : {}),
    });
  switch (props.mode) {
    case "reject":
    case "void":
      return send({ reason: draft.reason });
    case "assign":
      return send({ driverId });
    case "meter":
      return send({ initialKm });
    case "depart":
      return send({ time: officeTime(time), carCheck, cleanCheck, checkNote });
    case "return":
      if (chargeTotal(costs) == null)
        throw new Error("请逐行核对费用金额，最多两位小数。");
      return send({ time: officeTime(time), km, parking, returnCheck, costs });
    case "check":
      if (review === "DIFFERENT" && (!differences.length || !differenceNote))
        throw new Error("请选择偏差项目并填写说明。");
      return send({ review, differences, differenceNote });
    default:
      return send();
  }
}
</script>
<template>
  <OfficeDialog
    :title="titles[mode]"
    :action="titles[mode]"
    :save="save"
    @close="emit('close')"
    @saved="emit('saved')"
  >
    <div class="office-note" v-if="trip">
      <strong
        >{{ trip.rider }} · {{ trip.department }} ·
        {{ trip.passengers }} 人</strong
      >　{{ trip.destination }}<br />
      {{ dateTime(trip.startsAt) }} 至 {{ dateTime(trip.endsAt) }}<br />{{
        trip.purpose
      }}
      <template v-if="trip.plate"
        ><br />{{ trip.plate }} · {{ trip.driver }}　{{
          trip.dispatchNote
        }}</template
      >
    </div>
    <p v-else class="office-note">
      {{
        mode === "direct"
          ? "直接派车将跳过两级审批，并通知行政经理。"
          : "提交后由本部门经理、行政经理依次审批，再由调度人员派车。"
      }}
    </p>
    <template v-if="planned || dispatch">
      <div class="flow-dialog-fields">
        <label
          >目的地<input
            v-model.trim="draft.destination"
            maxlength="120"
            required
        /></label>
        <template v-if="planned">
          <label
            >乘车人数（不含驾驶员）<input
              v-model.number="draft.passengers"
              type="number"
              min="1"
              max="99"
              required
          /></label>
          <label
            >出发时间<ConfirmedDateField
              time-zone="Asia/Shanghai"
              type="datetime-local"
              v-model="draft.startsAt"
              required
          /></label>
          <label
            >预计归还时间<ConfirmedDateField
              time-zone="Asia/Shanghai"
              type="datetime-local"
              v-model="draft.endsAt"
              required
          /></label>
        </template>
      </div>
      <label
        >{{ dispatch ? "出车事宜" : "用车事由"
        }}<textarea
          v-model.trim="draft.purpose"
          maxlength="500"
          rows="2"
          required
        />
      </label>
    </template>
    <div v-if="dispatch || mode === 'assign'" class="flow-dialog-fields">
      <label v-if="dispatch"
        >调度车牌号<select
          v-model="draft.plate"
          @change="draft.initialKm = ''"
          required
        >
          <option value="" disabled>选择车辆</option>
          <option
            v-for="v in cars"
            :key="v.plate"
            :value="v.plate"
            :disabled="
              !!v.reason ||
              ['INACTIVE', 'SERVICE', 'OVERDUE'].includes(v.status) ||
              v.seats <= draft.passengers
            "
          >
            {{ v.plate }} · {{ v.seats }} 座 ·
            {{ v.reason || statuses[v.status] }}
          </option>
        </select></label
      >
      <label
        >驾驶员<select v-model="draft.driverId" required>
          <option value="" disabled>选择司机账号</option>
          <option v-for="p in drivers" :key="p.id" :value="p.id">
            {{ p.name }} · {{ p.employeeNo }}
          </option>
        </select></label
      >
    </div>
    <p role="alert" v-if="error">{{ error }}</p>
    <p
      v-if="vehicle && vehicle.previousKm == null && !first"
      class="office-note"
    >
      本车暂无收车读数，派车后将通知车辆主管登记初始公里数。
    </p>
    <label v-if="mode === 'meter' || first"
      >首次出车公里数<input
        v-model.trim="draft.initialKm"
        inputmode="decimal"
        maxlength="11"
        placeholder="仅首次登记，精确到 0.1 公里"
        required
    /></label>
    <label v-if="dispatch"
      >备注信息<textarea
        v-model.trim="draft.dispatchNote"
        rows="2"
        maxlength="500"
        placeholder="选填"
      />
    </label>
    <template v-if="trip && (mode === 'depart' || mode === 'return')">
      <div class="flow-dialog-fields">
        <label
          >{{ mode === "depart" ? "实际出车时间" : "实际收车时间"
          }}<ConfirmedDateField
            time-zone="Asia/Shanghai"
            type="datetime-local"
            v-model="draft.time"
            required
        /></label>
        <template v-if="mode === 'depart'">
          <label>出车前公里数<input readonly :value="trip.previousKm" /></label>
          <label
            >出车前车况<select v-model="draft.carCheck" required>
              <option disabled value="">请选择</option>
              <option>正常</option>
              <option>已检修复核</option>
            </select></label
          >
          <label
            >卫生检查<select v-model="draft.cleanCheck" required>
              <option disabled value="">请选择</option>
              <option>合格</option>
              <option>已清洁复核</option>
            </select></label
          >
        </template>
        <label v-else
          >收车后公里数<input
            inputmode="decimal"
            v-model.trim="draft.km"
            maxlength="11"
            required
        /></label>
      </div>
      <label v-if="mode === 'depart'"
        >检查及处理说明<textarea
          v-model.trim="draft.checkNote"
          maxlength="500"
          rows="3"
          placeholder="如有复核，请填写处理情况"
        />
      </label>
      <template v-else>
        <p>
          出车读数 {{ trip.outKm }} 公里　<strong
            v-if="
              trip.outKm != null && draft.km && Number(draft.km) >= trip.outKm
            "
            >本次行驶
            {{ (Number(draft.km) - trip.outKm).toFixed(1) }} 公里</strong
          >
        </p>
        <label
          >车辆停放位置<input
            v-model.trim="draft.parking"
            maxlength="160"
            placeholder="车库、区域及车位号"
            required
        /></label>
        <label
          >回厂车况及卫生情况<textarea
            v-model.trim="draft.returnCheck"
            rows="2"
            maxlength="500"
            required
          />
        </label>
        <VehicleCharges v-model="draft.costs" />
      </template>
    </template>
    <template v-if="trip && mode === 'check'">
      <section class="inspection">
        <strong>车库及行车信息</strong>
        <div>{{ trip.parking }} · {{ trip.returnCheck }}</div>
        <div>
          出车 {{ dateTime(trip.departedAt!) }} · {{ trip.outKm }} 公里 ·
          {{ trip.carCheck }} · {{ trip.cleanCheck }} {{ trip.checkNote }}
        </div>
        <div>
          回厂 {{ dateTime(trip.arrivedAt!) }} · {{ trip.inKm }} 公里 · 行驶
          {{ trip.distance }} 公里
        </div>
        <strong>随车费用　{{ money(total / 100) }}</strong>
        <div v-for="c in trip.costs" :key="c.id">
          {{ c.item }}　{{ money(c.amount) }}　{{ c.note }}
        </div>
      </section>
      <label
        >核对结果<select
          v-model="draft.review"
          required
          @change="
            draft.differences = [];
            draft.differenceNote = '';
          "
        >
          <option value="" disabled>请选择</option>
          <option value="OK">相关信息核对无误</option>
          <option value="DIFFERENT">信息偏差</option>
        </select></label
      >
      <section v-if="draft.review === 'DIFFERENT'" class="inspection mismatch">
        <strong>请选择偏差项目（可多选）</strong>
        <div class="check-grid">
          <label v-for="(label, key) in reviewFields" :key="key"
            ><input
              type="checkbox"
              v-model="draft.differences"
              :value="key"
            />{{ label }}</label
          >
          <label v-for="c in trip.costs" :key="c.id"
            ><input
              type="checkbox"
              v-model="draft.differences"
              :value="c.id"
            />{{ c.item }} {{ money(c.amount) }} {{ c.note }}</label
          >
        </div>
        <label
          >偏差说明<textarea
            v-model.trim="draft.differenceNote"
            required
            maxlength="500"
            rows="2"
          />
        </label>
      </section>
    </template>
    <label v-if="mode === 'reject' || mode === 'void'"
      >{{ mode === "reject" ? "驳回原因" : "撤销原因"
      }}<textarea
        v-model.trim="draft.reason"
        rows="3"
        :maxlength="mode === 'void' ? 420 : 500"
        required
      />
    </label>
    <p v-if="mode === 'cancel'">确认取消本次用车申请？</p>
    <p v-if="mode === 'approve'">
      通过后将转交{{
        trip?.stage === "DEPT" ? "行政经理审批" : "调度人员派车"
      }}。
    </p>
  </OfficeDialog>
</template>
<style scoped>
.inspection {
  display: grid;
  gap: 8px;
  font-size: 14px;
  line-height: 1.65;
  overflow-wrap: anywhere;
}
.inspection strong {
  color: var(--brand);
}
.mismatch {
  background: var(--surface-muted);
  padding: 14px;
  border-radius: 10px;
}
.check-grid {
  display: grid;
  gap: 10px;
  grid-template-columns: repeat(auto-fit, minmax(min(190px, 100%), 1fr));
}
.inspection .check-grid label {
  display: flex;
  flex-direction: row;
  align-items: center;
  gap: 8px;
  cursor: pointer;
}
.inspection .check-grid label input[type="checkbox"] {
  width: 16px;
  height: 16px;
  min-height: 16px;
  flex: none;
  accent-color: var(--brand);
}
input[readonly] {
  background: var(--surface-muted);
  color: var(--text-secondary);
}
</style>
