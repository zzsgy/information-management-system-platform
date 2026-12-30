<script setup lang="ts">
import ConfirmedDateField from "../components/ConfirmedDateField.vue";
import { ref, onMounted, computed } from "vue";
import VehicleCharges from "./VehicleCharges.vue";
import { chargeTotal, type TripCharge } from "./vehicleCosts";
import { api } from "./api";
import { saveOffice } from "./office";
import OfficeDialog from "./OfficeDialog.vue";
import {
  categories,
  vehicleItems,
  localMinute,
  type Expense,
} from "./expenses";
/** 从行程登记的费用固定车牌，编辑不改变车次或业务来源。 */
const props = defineProps<{
  vehicle: boolean;
  row?: Expense;
  /** 从台账进入时锁定本车，默认增加保养记录。 */
  servicePlate?: string;
  trip?: { id: string; plate?: string; department: string };
}>();
defineEmits<{ close: []; saved: [] }>();
const source = props.row;
/** 新增车辆费用按整表提交，更正延用原有单笔版本检查。 */
const batch = props.vehicle && !source;
const lines = ref<TripCharge[]>([
  { item: props.servicePlate ? "保养" : "加油", amount: "", note: "" },
]);
const id = source?.id ?? crypto.randomUUID();
const tripId = props.trip?.id ?? source?.tripId;
const category = ref(
  source?.category ?? (props.vehicle ? "车辆费用" : "接待费用"),
);
const car = computed(() => category.value === "车辆费用");
const item = ref(source?.item ?? (props.vehicle ? "加油" : ""));
const amount = ref(String(source?.amount ?? ""));
const plate = ref(
  source?.plate ?? props.trip?.plate ?? props.servicePlate ?? "",
);
const day = ref(source?.occurredOn ?? localMinute().slice(0, 10));
const department = ref(source?.department ?? props.trip?.department ?? "");
const note = ref(source?.note ?? "");
const meter = ref(String(source?.odometer ?? ""));
const next = ref(source?.nextService ?? "");
const maintenance = computed(() => car.value && item.value === "保养");
const plates = ref<{ plate: string }[]>([]),
  error = ref("");
onMounted(async () => {
  if (tripId || props.servicePlate) return;
  try {
    plates.value = await api(
      props.vehicle ? "/office/fleet" : "/office/expenses/plates",
    );
  } catch (e) {
    error.value = (e as Error).message;
  }
});
/** 保存时以十进制字符串传递金额，并携带旧流水版本防止覆盖。 */
async function save() {
  if (batch) {
    if (chargeTotal(lines.value) == null)
      throw new Error("请核对各项金额，最多保留两位小数");
    await saveOffice("/office/car-costs/batch/" + id, {
      plate: plate.value,
      department: department.value,
      occurredOn: day.value,
      tripId,
      lines: lines.value.map(
        ({ item, amount, note, odometer, nextService }) => ({
          item,
          amount: String(amount),
          note,
          odometer: item === "保养" && odometer ? String(odometer) : undefined,
          nextService: item === "保养" && nextService ? nextService : undefined,
        }),
      ),
    });
    return;
  }
  await saveOffice(
    "/office/" + (props.vehicle ? "car-costs" : "expenses") + "/" + id,
    {
      category: category.value,
      item: item.value,
      amount: String(amount.value),
      occurredOn: day.value,
      department: department.value,
      note: note.value,
      version: source?.version,
      plate: car.value ? plate.value : undefined,
      tripId: tripId ?? undefined,
      odometer:
        maintenance.value && meter.value !== ""
          ? String(meter.value)
          : undefined,
      nextService: maintenance.value && next.value ? next.value : undefined,
    },
  );
}
</script>
<template>
  <OfficeDialog
    :title="
      source ? '更正费用' : vehicle ? '登记车辆费用或保养' : '登记行政费用'
    "
    action="保存记录"
    :save="save"
    @close="$emit('close')"
    @saved="$emit('saved')"
  >
    <div class="flow-dialog-fields">
      <label v-if="!vehicle"
        >费用类别<select
          v-model="category"
          :disabled="source?.category === '车辆费用'"
          @change="item = car ? '加油' : ''"
        >
          <option
            v-for="c in categories"
            :key="c"
            :disabled="!!source && c === '车辆费用'"
          >
            {{ c }}
          </option>
        </select></label
      >
      <label v-if="!batch && car"
        >费用项目<select v-model="item">
          <option v-for="i in vehicleItems" :key="i">{{ i }}</option>
        </select></label
      >
      <label v-else-if="!batch"
        >费用项目<input
          v-model.trim="item"
          required
          maxlength="100"
          placeholder="填写费用用途"
      /></label>
      <label v-if="car"
        >车辆<select
          v-model="plate"
          required
          :disabled="!!tripId || !!servicePlate"
        >
          <option value="" disabled>请选择车牌</option>
          <option
            v-if="
              tripId ||
              servicePlate ||
              (source && !plates.some((v) => v.plate === plate))
            "
          >
            {{ plate }}
          </option>
          <option v-for="v in plates" :key="v.plate">{{ v.plate }}</option>
        </select></label
      >
      <label
        >发生日期<ConfirmedDateField
          time-zone="Asia/Shanghai"
          v-model="day"
          type="date"
          required
      /></label>
      <label v-if="!batch"
        >金额（元）<input
          v-model="amount"
          type="text"
          inputmode="decimal"
          maxlength="13"
          required
          placeholder="0.00"
      /></label>
      <label
        >费用部门<input v-model.trim="department" required maxlength="120"
      /></label>
      <template v-if="maintenance">
        <label
          >保养公里数<input
            v-model="meter"
            inputmode="decimal"
            maxlength="11"
            placeholder="选填"
        /></label>
        <label
          >下次保养日期<ConfirmedDateField
            time-zone="Asia/Shanghai"
            type="date"
            v-model="next"
            :min="day"
        /></label>
      </template>
    </div>
    <p role="alert" v-if="car && error" class="form-error">{{ error }}</p>
    <VehicleCharges v-if="batch" v-model="lines" standalone>
      <template #maintenance="{ line }">
        <div class="flow-dialog-fields">
          <label
            >保养公里数<input
              v-model.trim="line.odometer"
              inputmode="decimal"
              maxlength="11"
              placeholder="选填"
          /></label>
          <label
            >下次保养日期<ConfirmedDateField
              time-zone="Asia/Shanghai"
              type="date"
              v-model="line.nextService"
              :min="day"
          /></label>
        </div>
      </template>
    </VehicleCharges>
    <label v-else
      >{{ maintenance ? "保养内容" : "备注"
      }}<textarea v-model.trim="note" rows="3" maxlength="500" />
    </label>
    <small v-if="car"
      >车辆记录同步计入行政费用，无需重复登记。{{
        maintenance || lines.some((l) => l.item === "保养")
          ? "免费保养请填 0 元。"
          : ""
      }}</small
    >
  </OfficeDialog>
</template>
