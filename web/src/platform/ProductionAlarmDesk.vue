<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { dateTime } from "./api";
import ProductionEquipmentField from "./ProductionEquipmentField.vue";
import {
  nodeWorkshop,
  productionWriter,
  type ProductionAlarm,
  type ProductionEquipment,
  type ProductionOverview,
} from "./productionApi";
import EmptyState from "./EmptyState.vue";

/** 管理员查看设备报警和对应批次，共用设备报警可以稍后核实批号。 */
const props = defineProps<{ data: ProductionOverview; equipmentItems: ProductionEquipment[] }>();
const emit = defineEmits<{ saved: []; batch: [id: string] }>();
const open = ref(false),
  busy = ref(false),
  error = ref(""),
  message = ref("");
const workshop = ref("B33"),
  batchId = ref(""),
  nodeName = ref("");
const equipment = ref(""),
  instrument = ref(""),
  unit = ref(""),
  direction = ref<"HIGH" | "LOW">("HIGH");
const reading = ref<number | string>(""),
  limit = ref<number | string>("");
const showResolved = ref(false);
const availableWorkshops = computed(() => [
  ...new Set(props.data.routes.map((route) => route.workshop)),
]);
const alarms = computed(() =>
  (props.data.alarms ?? []).filter((row) => row.active || showResolved.value),
);
const equipmentNodes = computed(() => [...new Set(props.equipmentItems
  .filter(item => item.enabled && item.workshop === workshop.value).map(item => item.nodeName))]);
const write = productionWriter();
watch(batchId, (id) => {
  const batch = props.data.batches.find((row) => row.id === id);
  nodeName.value = batch?.nodeName || "";
  equipment.value = batch?.equipment || "";
  if (batch)
    workshop.value = nodeWorkshop(batch.location) || batch.workshop;
});
/** 人工登记触发快照。恢复与触发分别保存，不修改原来的读数。 */
async function createAlarm() {
  busy.value = true;
  error.value = "";
  message.value = "";
  try {
    await write("/alarms", "POST", {
      batchId: batchId.value || undefined,
      workshop: workshop.value,
      nodeName: nodeName.value.trim(),
      equipment: equipment.value.trim(),
      instrument: instrument.value.trim(),
      unit: unit.value.trim(),
      value: Number(reading.value),
      limitValue: Number(limit.value),
      direction: direction.value,
    });
    message.value = "设备报警已登记。";
    reading.value = "";
    limit.value = "";
    open.value = false;
    emit("saved");
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
  }
}
/** 只在现场已核实恢复后手工登记，保留历史报警。 */
async function resolveAlarm(item: ProductionAlarm) {
  busy.value = true;
  error.value = "";
  message.value = "";
  try {
    await write("/alarms/" + item.id + "/resolve", "POST", {});
    message.value = "已登记恢复，可勾选“显示已恢复”查看原记录。";
    emit("saved");
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <section class="pr-card pr-alarms">
    <header>
      <h2>设备报警</h2>
      <div class="pr-actions">
        <label class="pr-inline"
          ><input type="checkbox" v-model="showResolved" /> 显示已恢复</label
        ><button v-if="data.canManage"
          class="secondary"
          type="button"
          :disabled="busy"
          :aria-expanded="open"
          @click="open = !open"
        >
          {{ open ? "收起登记" : "登记设备报警" }}
        </button>
      </div>
    </header>
    <form v-if="open" class="pr-form" @submit.prevent="createAlarm">
      <fieldset class="pr-fieldset" :disabled="busy">
        <label
          >关联批号<select v-model="batchId">
            <option value="">批次待核实</option>
            <option v-for="r in data.batches.filter(b => b.entryMode === 'LEGACY')" :key="r.id" :value="r.id">
              {{ r.workshop }} · {{ r.batchNo }} · {{ r.productName }}
            </option>
          </select></label
        >
        <label
          >报警所在车间<select v-model="workshop" @change="equipment = ''">
            <option v-for="shop in availableWorkshops" :key="shop">
              {{ shop }}
            </option>
          </select></label
        >
        <label
          >触发时工序<input
            v-model="nodeName"
            list="production-alarm-equipment-nodes"
            @input="equipment = ''"
            maxlength="100"
            required
            placeholder="如溶糖"
        /></label>
        <datalist id="production-alarm-equipment-nodes">
          <option v-for="node in equipmentNodes" :key="node" :value="node" />
        </datalist>
        <ProductionEquipmentField v-model="equipment" :items="equipmentItems" :workshop="workshop"
          :node-name="nodeName" required />
        <label
          >仪表或测点<input
            v-model="instrument"
            maxlength="100"
            required
            placeholder="如温度、压力、重量"
        /></label>
        <label
          >单位<input
            v-model="unit"
            maxlength="24"
            required
            placeholder="如 ℃、MPa、kg"
        /></label>
        <label
          >触发读数<input v-model="reading" type="number" required step="any"
        /></label>
        <label
          >限值类型<select v-model="direction">
            <option value="HIGH">高于上限</option>
            <option value="LOW">低于下限</option>
          </select></label
        >
        <label
          >报警限值<input v-model="limit" type="number" required step="any"
        /></label>
        <div class="pr-span">
          <button class="primary" type="submit">保存报警记录</button>
        </div>
      </fieldset>
    </form>
    <p v-if="error" role="alert" class="form-error">{{ error }}</p>
    <p v-if="message" role="status" class="pr-success">{{ message }}</p>
    <EmptyState
      v-if="!alarms.length"
      :title="showResolved ? '暂无报警记录' : '暂无未恢复的报警'"
      icon="bell"
    />
    <article v-for="item in alarms" :key="item.id" class="pr-record">
      <div>
        <strong>{{ item.sampleAlarm ? "模拟报警 · " : "" }}{{ item.equipment }} · {{ item.instrument }}</strong
        ><span :class="item.active ? 'pr-warn' : 'muted'">{{
          item.active ? "未恢复" : "已恢复"
        }}</span>
      </div>
      <p>
        {{ item.workshop }} · {{ item.nodeName }} ·
        <button
          v-if="item.batchId"
          type="button"
          class="text-button"
          @click="emit('batch', item.batchId)"
        >
          {{ item.batchNo }}</button
        ><span v-else>批号待核实</span>
      </p>
      <p>
        触发 {{ item.value }} {{ item.unit }} /
        {{ item.direction === "HIGH" ? "上限" : "下限" }} {{ item.limitValue }}
        {{ item.unit }}
      </p>
      <small
        >发生于 {{ dateTime(item.occurredAt)
        }}<template v-if="item.resolvedAt">
          · 恢复于 {{ dateTime(item.resolvedAt) }}</template
        ></small
      >
      <button
        v-if="data.canManage && item.active"
        type="button"
        class="secondary"
        :disabled="busy"
        @click="resolveAlarm(item)"
      >
        登记已恢复
      </button>
    </article>
  </section>
</template>
