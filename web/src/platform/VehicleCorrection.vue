<script setup lang="ts">
import { reactive, ref } from "vue";
import ConfirmedDateField from "../components/ConfirmedDateField.vue";
import OfficeDialog from "./OfficeDialog.vue";
import { officeTime, saveOffice } from "./office";
import {
  reviewFields,
  type Trip,
  type Team,
  type CarChoice,
} from "./vehicleFlow";
/** 已发生步骤才展示可维护字段，审批链和办理人不随快照修改。 */
const props = defineProps<{ row: Trip; team: Team; fleet: CarChoice[] }>();
defineEmits<{ close: []; saved: [] }>();
const t = props.row;
/** 未调整的时间保留服务器的秒及毫秒，避免只改备注就改变行程时长。 */
function local(value?: string) {
  return value
    ? new Date(Date.parse(value) + 8 * 3600000).toISOString().slice(0, 16)
    : "";
}
const arrival = t.arrivedAt || t.returnedAt;
const draft = reactive({
  ...t,
  startsAt: local(t.startsAt),
  endsAt: local(t.endsAt),
  departedAt: local(t.departedAt),
  arrivedAt: local(arrival),
  differences: (t.differences ?? []).filter(
    (k) => Object.hasOwn(reviewFields, k) || t.costs?.some((c) => c.id === k),
  ),
});
const driver = ref(""),
  different = ref(!!t.differences?.length);
function stamp(value: string | undefined, old?: string) {
  return value && value !== local(old) ? officeTime(value) : old;
}
function save() {
  return saveOffice("/office/trips/" + t.id + "/amend", {
    version: t.version,
    rider: draft.rider,
    department: draft.department,
    passengers: draft.passengers,
    destination: draft.destination,
    purpose: draft.purpose,
    startsAt: stamp(draft.startsAt, t.startsAt),
    endsAt: stamp(draft.endsAt, t.endsAt),
    plate: draft.plate,
    driverId: driver.value || undefined,
    dispatchNote: draft.dispatchNote,
    reason: draft.reason,
    departedAt: stamp(draft.departedAt, t.departedAt),
    outKm: draft.outKm,
    carCheck: draft.carCheck,
    cleanCheck: draft.cleanCheck,
    checkNote: draft.checkNote,
    arrivedAt: stamp(draft.arrivedAt, arrival),
    inKm: draft.inKm,
    parking: draft.parking,
    returnCheck: draft.returnCheck,
    review: different.value ? "DIFFERENT" : "OK",
    differences: different.value ? draft.differences : [],
    differenceNote: different.value ? draft.differenceNote : "",
  });
}
</script>
<template>
  <OfficeDialog
    title="更正行程"
    action="保存更正"
    :save="save"
    @saved="$emit('saved')"
    @close="$emit('close')"
  >
    <small
      >原申请账号、审批路径和派车编号保留。随车费用请在「费用与保养」中维护。</small
    >
    <strong>用车信息</strong>
    <div class="flow-dialog-fields">
      <label
        >用车人<input required maxlength="60" v-model="draft.rider"
      /></label>
      <label
        >用车部门<input required maxlength="120" v-model="draft.department"
      /></label>
      <label
        >目的地<input required maxlength="120" v-model="draft.destination"
      /></label>
      <label
        >乘车人数<input
          required
          type="number"
          min="1"
          max="99"
          v-model.number="draft.passengers"
      /></label>
      <label
        >计划出发<ConfirmedDateField
          time-zone="Asia/Shanghai"
          type="datetime-local"
          required
          v-model="draft.startsAt"
      /></label>
      <label
        >预计收车<ConfirmedDateField
          time-zone="Asia/Shanghai"
          type="datetime-local"
          required
          v-model="draft.endsAt"
      /></label>
      <template v-if="t.plate">
        <label
          >车牌号<select required v-model="draft.plate">
            <option>{{ t.plate }}</option>
            <option
              v-for="car in fleet.filter((v) => v.plate !== t.plate)"
              :key="car.plate"
            >
              {{ car.plate }}
            </option>
          </select></label
        >
        <label
          >驾驶员<select v-model="driver">
            <option value="">保留 · {{ t.driver }}</option>
            <option
              v-for="p in team.people?.filter(
                (p) => p.active && p.duty === 'DRIVER',
              )"
              :key="p.id"
              :value="p.id"
            >
              {{ p.name }} · {{ p.employeeNo }}
            </option>
          </select></label
        >
      </template>
    </div>
    <label
      >出车事宜<textarea
        required
        maxlength="500"
        rows="2"
        v-model="draft.purpose"
      />
    </label>
    <label v-if="t.plate"
      >调度备注<input maxlength="500" v-model="draft.dispatchNote"
    /></label>
    <label v-if="t.reason"
      >驳回原因<input required maxlength="500" v-model="draft.reason"
    /></label>
    <template v-if="t.departedAt">
      <strong>行驶与回厂</strong>
      <div class="flow-dialog-fields">
        <label
          >实际出车<ConfirmedDateField
            required
            type="datetime-local"
            time-zone="Asia/Shanghai"
            v-model="draft.departedAt"
        /></label>
        <label
          >出车公里数<input
            type="number"
            required
            min="0"
            step="0.1"
            v-model.number="draft.outKm"
        /></label>
        <label
          >出车前车况<select v-model="draft.carCheck">
            <option>正常</option>
            <option>已检修复核</option>
          </select></label
        >
        <label
          >卫生检查<select v-model="draft.cleanCheck">
            <option>合格</option>
            <option>已清洁复核</option>
          </select></label
        >
      </div>
      <label>检查说明<input maxlength="500" v-model="draft.checkNote" /></label>
      <div v-if="arrival" class="flow-dialog-fields">
        <label
          >实际回厂<ConfirmedDateField
            required
            type="datetime-local"
            time-zone="Asia/Shanghai"
            v-model="draft.arrivedAt"
        /></label>
        <label
          >收车公里数<input
            type="number"
            required
            min="0"
            step="0.1"
            v-model.number="draft.inKm"
        /></label>
        <label
          >停放位置<input required maxlength="160" v-model="draft.parking"
        /></label>
        <label
          >收车车况<input required maxlength="500" v-model="draft.returnCheck"
        /></label>
      </div>
    </template>
    <template v-if="t.checkedAt">
      <label
        >核对结果<select v-model="different">
          <option :value="false">相关信息核对无误</option>
          <option :value="true">信息偏差</option>
        </select></label
      >
      <template v-if="different">
        <div class="issues">
          <label v-for="(value, key) in reviewFields" :key="key"
            ><input
              type="checkbox"
              :value="key"
              v-model="draft.differences"
            />{{ value }}</label
          >
          <label v-for="c in t.costs" :key="c.id"
            ><input
              type="checkbox"
              :value="c.id"
              v-model="draft.differences"
            />{{ c.item }} {{ c.amount }} 元</label
          >
        </div>
        <label
          >偏差说明<input
            maxlength="500"
            required
            v-model="draft.differenceNote"
        /></label>
      </template> </template
  ></OfficeDialog>
</template>
<style scoped>
.issues,
.issues label {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  align-items: center;
}
.issues label {
  flex-direction: row;
  gap: 5px;
}
.issues input {
  width: 16px;
  height: 16px;
}
</style>
