<script setup lang="ts">
import { computed, ref, watch, onBeforeUnmount, onMounted } from "vue";
import { api, ApiError } from "./api";
import ProductionQuality from "./ProductionQuality.vue";
import ProductionDelivery from "./ProductionDelivery.vue";
import ProductionStepEntries from "./ProductionStepEntries.vue";
import { minutesBetween, missingReadings, readingGroups } from "./productionExecution";
import { productionLocal as local, productionUtc as utc, productionWriter, type ProductionDetail, type RecordBook } from "./productionApi";

const props = defineProps<{ batch: ProductionDetail; correctionOnly: boolean }>();
const emit = defineEmits<{ busy: [value: boolean]; saved: [] }>();
const write = productionWriter();
const book = ref<RecordBook>();
const selected = ref(""), equipment = ref("");
const busy = ref(false), notice = ref(""), error = ref("");
const step = computed(() => book.value?.items.find(s => s.key === selected.value));
const open = computed(() => step.value?.state === "OPEN" && step.value.writer);
const changingPause = ref(false), pauseReason = ref(""), pauseTime = ref("");
watch(() => step.value?.runVersion, () => { changingPause.value = false; pauseReason.value = ""; });
const finished = computed(() => book.value?.items.filter(s => s.state === "CLOSED").length || 0);
const groups = computed(() => readingGroups(step.value));
const missing = computed(() => missingReadings(groups.value));
const dirty = ref(false), closing = ref(false), qualityEditing = ref(false);
const startAt = ref(""), endAt = ref("");
const elapsed = computed(() => minutesBetween(step.value?.startedAt && local(step.value.startedAt), endAt.value));
const dateTime = (iso: string) => local(iso).replace("T", " ");
const checks = computed(() => book.value?.quality.filter(g => g.nodeKey === selected.value || g.nodeKey === "qc") || []);
const blocked = computed(() => dirty.value || closing.value || changingPause.value);

// 有未保存的输入时保留当前批次，避免轮询、切换岗位或侧栏导航丢失记录。
watch(() => busy.value || blocked.value || qualityEditing.value, value => emit("busy", value));
function beforeUnload(event: BeforeUnloadEvent) {
  if (dirty.value) {
    event.preventDefault();
    event.returnValue = "";
  }
}
onMounted(() => window.addEventListener("beforeunload", beforeUnload));
onBeforeUnmount(() => {
  window.removeEventListener("beforeunload", beforeUnload);
  emit("busy", false);
});
defineExpose({ canLeave: () => !busy.value && (!dirty.value || window.confirm("生产记录尚未保存，确定放弃本次输入并离开吗？")) });
async function followupSaved() {
  await refresh();
  emit("saved");
}
function followupBusy(value: boolean) {
  busy.value = value;
  if (value) notice.value = error.value = "";
}
function selectStep(key: string) {
  selected.value = key;
  equipment.value = "";
  closing.value = false;
  startAt.value = local();
  error.value = notice.value = "";
}
async function refresh(focusNext = false) {
  try {
    const result = await api<RecordBook>("/production/batches/" + props.batch.id + "/record-book");
    book.value = result;
    const active = result.items.find(s => s.state === "OPEN" || s.ready);
    const first = props.correctionOnly ? result.items.find(s => s.corrector) : active;
    if (!selected.value || focusNext) selectStep((first || active || result.items.at(-1))?.key || "");
  } catch (failure) {
    error.value = (failure as Error).message;
  }
}
watch(() => props.batch.version, value => {
  if (value !== book.value?.batchVersion && !busy.value) void refresh();
}, { immediate: true });


async function submit(path: string, body: object, action: "开始" | "结束" | "暂停" | "恢复") {
  busy.value = true;
  notice.value = error.value = "";
  try {
    await write(path, "POST", body);
    closing.value = false;
    await refresh(action === "结束");
    notice.value = action === "结束" ? "工序已结束，记录已锁定。" : "工序已" + action + "。";
    if (action === "开始" || action === "结束") emit("saved");
  } catch (failure) {
    if (failure instanceof ApiError && failure.status === 409) {
      await refresh();
      closing.value = false;
    }
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <section class="pr-card pr-form pr-book" aria-label="生产工序记录">
    <header>
      <div><h2>{{ correctionOnly ? "锁定记录更正" : "生产工序记录" }}</h2>
        <p class="muted">{{ batch.productName }} · 总批号 {{ batch.batchNo }}<template v-if="batch.recipeVersion"> · 工艺 V{{ batch.recipeVersion }}</template></p>
      </div>
      <button type="button" class="text-button" :disabled="busy || blocked || qualityEditing" @click="refresh()">刷新记录</button>
    </header>
    <p v-if="error" class="pr-error" role="alert">{{ error }}</p>
    <p v-if="notice" class="pr-success" role="status">{{ notice }}</p>
    <fieldset v-if="book && step" :disabled="busy" class="pr-fieldset">
      <ProductionDelivery v-if="finished === book.items.length && !correctionOnly" :key="book.delivery.version"
        :batch="batch" :delivery="book.delivery" :blocked="blocked || qualityEditing"
        @busy="followupBusy" @saved="followupSaved" />
      <ProductionQuality v-for="g in checks" :key="g.id" :group="g" :batch="batch"
        :blocked="blocked || qualityEditing" @editing="qualityEditing = $event"
        @busy="followupBusy" @saved="followupSaved" />
      <label class="pr-span">生产工序 · 已结束 {{ finished }} / {{ book.items.length }}
        <select :value="selected" :disabled="blocked || qualityEditing" @change="selectStep(($event.target as HTMLSelectElement).value)">
          <option v-for="s in book.items" :key="s.key" :value="s.key">
            {{ s.displayNo }} · {{ s.name }} · {{ s.state === "CLOSED" ? "已锁定" : s.state === "OPEN" ? "进行中" : s.ready ? "待开始" : "未开始" }}
          </option>
        </select>
      </label>
      <div class="pr-span pr-run-summary">
        <strong>{{ step.executionSite }} · {{ step.displayNo }} {{ step.name }}</strong>
        <span v-if="step.equipmentSnapshot">{{ step.equipmentSnapshot }}</span>
        <span v-if="step.startedAt">开始 {{ dateTime(step.startedAt) }}</span>
        <span v-if="step.endedAt">结束 {{ dateTime(step.endedAt) }}</span>
        <span v-if="step.elapsedMinutes != null" class="pr-pill">工序总时长 {{ step.elapsedMinutes }} 分钟</span>
        <span v-if="step.state === 'CLOSED'" class="pr-pill">已锁定</span>
      </div>
      <p v-if="finished === book.items.length" class="pr-span muted">生产段已全部结束，可查阅已锁定的工序记录。</p>
      <p v-if="!step.forms" class="pr-span muted">{{ correctionOnly ? "请选择已锁定且在授权车间内的工序。" : "当前账号没有这道工序的记录权限。" }}</p>
      <p v-else-if="!step.state && !step.ready" class="pr-span muted">请先完成上一道工序。</p>
      <template v-else-if="!qualityEditing">
        <p v-if="step.parameters" class="pr-span">{{ step.parameters }}</p>
        <form v-if="step.ready && step.writer" class="pr-span pr-fieldset" @submit.prevent="submit('/batches/' + batch.id + '/runs',
          { nodeKey: step.key, batchVersion: book.batchVersion, startedAt: utc(startAt), equipmentId: equipment || null }, '开始')">
          <label>实际开始时间<input type="datetime-local" step="1" v-model="startAt" required /></label>
          <label v-if="step.equipment?.length">本批实际设备
            <select v-model="equipment" required>
              <option value="">选择一台设备</option>
              <option v-for="e in step.equipment" :key="e.id" :value="e.id" :disabled="!e.enabled">{{ e.code }} · {{ e.name }}{{ e.enabled ? "" : "（停用）" }}</option>
            </select>
          </label>
          <small v-else>本工序未指定候选设备。</small>
          <div class="pr-span"><button class="primary" type="submit">开始工序</button></div>
        </form>
        <ProductionStepEntries v-if="groups.length && !closing" :key="step.runId || step.key" :groups="groups"
          :step="step" :batch-id="batch.id" :refresh="refresh" @busy="followupBusy" @dirty="dirty = $event" />
        <template v-if="step.state">
          <p v-if="open && !closing && !dirty && missing.length" class="pr-span run-missing">结束前待补齐　{{ missing.join('、') }}</p>
          <div v-if="open && !closing" class="pr-span pr-actions">
            <span v-if="step.pausedAt">已暂停 · {{ local(step.pausedAt).replace("T"," ") }}</span>
            <button type="button" class="secondary" :disabled="dirty" @click="changingPause = !changingPause; pauseTime = local()">
              {{ changingPause ? "取消" : step.pausedAt ? "恢复工序" : "暂停工序" }}
            </button>
            <form v-if="changingPause" class="pr-actions" @submit.prevent="submit('/runs/'+step.runId+'/interruption',
              { runVersion:step.runVersion, at:utc(pauseTime), resume:!!step.pausedAt, reason:pauseReason },step.pausedAt?'恢复':'暂停')">
              <label>实际时间<input type="datetime-local" v-model="pauseTime" step="1" required /></label>
              <input v-if="!step.pausedAt" v-model.trim="pauseReason" placeholder="填写暂停原因" required maxlength="500"/>
              <button class="primary">确定</button>
            </form>
            <button type="button" v-if="!step.pausedAt && !changingPause" class="secondary" :disabled="dirty || !!missing.length" @click="endAt = local(); closing = true; notice = error = ''">结束工序</button>
            <small v-if="dirty">请先保存或清空未提交的记录。</small>
          </div>
          <form v-if="open && closing" class="pr-span pr-form pr-run-close"
            @submit.prevent="submit('/runs/' + step.runId + '/finish', {runVersion: step.runVersion, endedAt: utc(endAt)}, '结束')">
            <p>结束后生产读数锁定，只有获授权的人员能更正。已送样的请验仍可回填。</p>
            <label>实际结束时间<input type="datetime-local" step="1" v-model="endAt" required /></label>
            <p v-if="elapsed != null" :class="elapsed < 0 ? 'pr-error' : 'muted'" role="status">
              {{ elapsed < 0 ? '结束时间不能早于工序开始时间' : '工序总时长 ' + elapsed + ' 分钟（按实际起止时间计算，含暂停）' }}
            </p>
            <div class="pr-actions">
              <button type="submit" class="primary" :disabled="elapsed == null || elapsed < 0">确认结束并锁定</button>
              <button type="button" class="secondary" @click="closing = false; error = ''">继续填写</button>
            </div>
          </form>
        </template>
      </template>
    </fieldset>
  </section>
</template>
