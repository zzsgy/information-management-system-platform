<script setup lang="ts">
import { computed, ref } from "vue";
import { ApiError } from "./api";
import { productionLocal, productionUtc, productionTime, productionWriter, type Delivery, type ProductionDetail } from "./productionApi";

const props = defineProps<{ delivery: Delivery; batch: ProductionDetail; blocked: boolean }>();
const emit = defineEmits<{ saved: []; busy: [value: boolean] }>();
const busy = ref(false), error = ref(""), at = ref(productionLocal()), person = ref(""), document = ref("");
const write = productionWriter();
const needsPaper = computed(() => ["release", "stored"].includes(props.delivery.key || ""));
const title = computed(() => {
  if (props.delivery.action === "SEND") return "B33 移交至 B15 分装间";
  if (props.delivery.action === "RECEIVE") return "B15 分装间接收";
  return props.delivery.name;
});
// 移交与接收共用原总批号。后续节点只提交服务端给出的下一步，不能自行跳转。
async function save() {
  const d = props.delivery;
  const path = d.action === "RECEIVE" ? "/handoffs/" + props.batch.id + "/receive"
    : "/batches/" + props.batch.id + (d.action === "SEND" ? "/handoffs" : "/milestones");
  busy.value = true;
  emit("busy", true);
  error.value = "";
  try {
    await write(path, "POST", { batchVersion: d.version, nodeKey: d.key, personName: person.value,
      documentNo: document.value, occurredAt: productionUtc(at.value) });
    emit("saved");
  } catch (e) {
    error.value = (e as Error).message;
    if (e instanceof ApiError && e.status === 409) emit("saved");
  } finally { busy.value = false; emit("busy", false); }
}
</script>
<template>
  <section class="pr-span pr-quality" aria-label="分装交接及后续办理">
    <div class="pr-actions"><h3>分装交接及后续办理</h3><span class="pr-pill">{{ delivery.workshop }} · {{ batch.batchNo }}</span></div>
    <div class="pr-feedback" v-if="delivery.handoff">
      <span>B33 移交 · {{ delivery.handoff.senderName }} · {{ productionTime(delivery.handoff.sentAt) }} · {{ delivery.handoff.sentBy }} 登记</span>
      <span v-if="delivery.handoff.receivedAt">B15 接收 · {{ delivery.handoff.receiverName }} · {{ productionTime(delivery.handoff.receivedAt) }} · {{ delivery.handoff.receivedBy }} 登记</span>
      <strong v-else>待 B15 接收</strong>
    </div>
    <p v-if="!delivery.key" class="pr-success">本批已正式入库</p>
    <template v-else-if="delivery.ready">
      <strong>下一步 · {{ title }}</strong>
      <p v-if="error" role="alert" class="pr-error">{{ error }}</p>
      <form v-if="delivery.allowed" @submit.prevent="save" class="pr-fieldset">
        <label>办理时间<input required v-model="at" type="datetime-local" step="1" /></label>
        <label>{{ delivery.action === "SEND" ? '实际移交人' : delivery.action === "RECEIVE" ? '实际接收人' : '节点经办人' }}
          <input required maxlength="100" v-model.trim="person" /></label>
        <label class="pr-span" v-if="needsPaper">{{ delivery.key === 'release' ? 'QA 放行单号' : '正式入库单号' }}
          <input required maxlength="120" v-model.trim="document" /></label>
        <div class="pr-span pr-actions">
          <button class="primary" type="submit" :disabled="blocked || busy">{{ delivery.action === 'SEND' ? '登记移交' :
            delivery.action === 'RECEIVE' ? '确认接收' : delivery.key === 'qc' ? '进入成品全检' : '登记完成' }}</button>
          <small v-if="delivery.key === 'release'">请按 QA 实际放行凭据登记，检验报告不代替放行单。</small>
        </div>
      </form>
      <p v-else class="muted">等待对应岗位或授权车间办理。</p>
    </template>
    <p v-else-if="batch.nodeKey === 'qc'" class="muted">等待全检岗位确认本批成品报告。</p>
  </section>
</template>
