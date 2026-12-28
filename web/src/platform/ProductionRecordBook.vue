<script setup lang="ts">
import { computed, ref, watch } from "vue";
import ProductionTrend from "./ProductionTrend.vue";
import { api, ApiError } from "./api";
import ProductionQuality from "./ProductionQuality.vue";
import ProductionDelivery from "./ProductionDelivery.vue";
import { productionLocal as local, productionUtc as utc, productionWriter, type ProductionDetail, type RecordBook, type StepReading } from "./productionApi";

const props = defineProps<{ batch: ProductionDetail; correctionOnly: boolean }>();
const emit = defineEmits<{ busy: [value: boolean]; saved: [] }>();
const write = productionWriter();
const book = ref<RecordBook>();
const selected = ref(""), formId = ref(""), equipment = ref("");
const busy = ref(false), notice = ref(""), error = ref("");
const step = computed(() => book.value?.items.find(s => s.key === selected.value));
const form = computed(() => step.value?.forms?.find(f => f.id === formId.value));
const open = computed(() => step.value?.state === "OPEN" && step.value.writer);
const changingPause = ref(false), pauseReason = ref(""), pauseTime = ref("");
watch(() => step.value?.runVersion, () => { changingPause.value = false; pauseReason.value = ""; });
const finished = computed(() => book.value?.items.filter(s => s.state === "CLOSED").length || 0);
const visibleMetrics = computed(() => form.value?.metrics.filter(m => m.mode === "MULTI" || !m.readings.length) || []);
const trendId = ref("");
const numeric = computed(() => form.value?.metrics.filter(m => m.valueType === "NUMBER") || []);
watch(formId, () => { trendId.value = ""; });
const history = computed(() => (form.value?.metrics || []).flatMap(metric =>
  metric.readings.map(reading => ({metric, reading, current: reading.revisions[0]})))
  .sort((a, b) => Date.parse(b.current.measuredAt) - Date.parse(a.current.measuredAt) || b.reading.occurrence - a.reading.occurrence));
const draft = ref<Record<string, string>>({}), point = ref<Record<string, string>>({});
const edit = ref<{ id: string; rev: number; value: string; at: string; reason: string }>();
const closing = ref(false);
const dirty = computed(() => Object.values(draft.value).some(v => v?.trim()) || !!edit.value);
const startAt = ref(""), endAt = ref("");
// 同一工序切换表单时保留各表自己的实测时间，保存一表不重置另一表。
const measuredAt = ref<Record<string, string>>({});
watch(formId, id => {
  if (id) measuredAt.value[id] ??= local();
});
const dateTime = (iso: string) => local(iso).replace("T", " ");
const qualityEditing = ref(false);
const checks = computed(() => book.value?.quality.filter(g => g.nodeKey === selected.value || g.nodeKey === "qc") || []);
const blocked = computed(() => dirty.value || closing.value);
async function followupSaved() {
  await refresh();
  emit("saved");
}
function followupBusy(value: boolean) {
  busy.value = value;
  emit("busy", value);
}

function selectStep(key: string) {
  selected.value = key;
  formId.value = step.value?.forms?.[0]?.id || "";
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

async function submit(path: string, body: object, action: "开始" | "记录" | "修改" | "结束" | "暂停" | "恢复") {
  busy.value = true;
  emit("busy", true);
  notice.value = error.value = "";
  try {
    await write(path, action === "修改" ? "PUT" : "POST", body);
    if (action === "记录") {
      for (const metric of form.value!.metrics) {
        delete draft.value[metric.id];
        delete point.value[metric.id];
      }
    }
    if (action === "记录" || action === "开始") measuredAt.value[formId.value] = local();
    edit.value = undefined;
    closing.value = false;
    await refresh(action === "结束");
    notice.value = action === "结束" ? "工序已结束，记录已锁定。" : action === "开始" ? "工序已开始。" : "记录已保存。";
    if (action === "开始" || action === "结束") emit("saved");
  } catch (failure) {
    if (failure instanceof ApiError && failure.status === 409) {
      await refresh();
      closing.value = false;
    }
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
    emit("busy", false);
  }
}
function saveValues() {
  const values = visibleMetrics.value.filter(m => draft.value[m.id]?.trim()).map(m => ({
    metricId: m.id, value: draft.value[m.id].trim(), pointId: point.value[m.id] || null,
  }));
  if (!values.length) {
    error.value = "请至少填写一项实测值。";
    return;
  }
  void submit("/runs/" + step.value!.runId + "/readings", {
    formId: formId.value, runVersion: step.value!.runVersion, measuredAt: utc(measuredAt.value[formId.value]), values,
  }, "记录");
}
function revise(reading: StepReading) {
  const current = reading.revisions[0];
  edit.value = { id: reading.id, rev: current.rev, at: local(current.measuredAt), value: current.value, reason: "" };
  error.value = notice.value = "";
}
function saveRevision() {
  const {id, rev, at, value, reason} = edit.value!;
  void submit("/readings/" + id, { rev, measuredAt: utc(at), value, reason }, "修改");
}
</script>

<template>
  <section class="pr-card pr-form pr-book" aria-label="生产工序记录">
    <header>
      <div><h2>{{ correctionOnly ? "锁定记录更正" : "生产工序记录" }}</h2>
        <p class="muted">{{ batch.productName }} · 总批号 {{ batch.batchNo }}</p>
      </div>
      <button type="button" class="text-button" :disabled="busy" @click="refresh()">刷新记录</button>
    </header>
    <p v-if="error" class="pr-error" role="alert">{{ error }}</p>
    <p v-if="notice" class="pr-success" role="status">{{ notice }}</p>
    <button v-if="error && dirty" type="button" class="text-button" :disabled="busy"
      @click="draft = {}; point = {}; edit = undefined; error = ''">清空本次未保存的输入</button>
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
        <template v-if="step.state">
          <div v-if="step.forms?.length" class="pr-span pr-actions pr-record-tabs">
            <button v-for="f in step.forms" :key="f.id" type="button" class="secondary" :aria-pressed="formId === f.id"
              :disabled="!!edit || closing" @click="formId = f.id; notice = error = ''">{{ f.name }}{{ f.metrics.some(m => draft[m.id]?.trim()) ? ' · 未保存' : '' }}</button>
          </div>
          <p v-else class="pr-span muted">本工序没有普通录入表。</p>
          <form v-if="form && open && !edit && !closing && visibleMetrics.length" class="pr-span pr-form" @submit.prevent="saveValues">
            <div class="pr-actions">
              <label>实测时间<input type="datetime-local" step="1" v-model="measuredAt[formId]" required /></label>
              <button type="button" class="text-button" @click="measuredAt[formId] = local()">使用当前时间</button>
            </div>
            <div v-for="metric in visibleMetrics" :key="metric.id" class="pr-reading-line">
              <label><span>{{ metric.name }}{{ metric.unit ? '（' + metric.unit + '）' : '' }} · {{ metric.mode === 'MULTI' ? '不定时多次' : '单次' }}</span>
                <input v-model="draft[metric.id]" :inputmode="metric.valueType === 'NUMBER' ? 'decimal' : 'text'" maxlength="1500"
                  :placeholder="metric.valueType === 'NUMBER' ? '填写数值' : '填写文本'" />
              </label>
              <label v-if="step.points?.length">中控位号
                <select v-model="point[metric.id]">
                  <option :value="undefined">不关联位号</option>
                  <option v-for="p in step.points" :key="p.id" :value="p.id">{{ p.tag }}</option>
                </select>
              </label>
            </div>
            <div class="pr-actions">
              <button class="primary" type="submit">保存本次记录</button>
              <small>只保存本表已填写的项目。</small>
            </div>
          </form>
          <div v-if="form" class="pr-span pr-reading-history">
            <label v-if="numeric.length">历史趋势
              <select v-model="trendId" aria-label="历史趋势">
                <option value="">选择数值指标查看</option>
                <option v-for="m in numeric" :key="m.id" :value="m.id">{{ m.name }} {{ m.unit }}</option>
              </select>
            </label>
            <ProductionTrend v-if="trendId" :key="trendId + history.length + ':' + step.runVersion"
              :metric-id="trendId" :batch-id="batch.id" />
            <h3>已存记录 · {{ history.length }}</h3>
            <p v-if="!history.length" class="muted">此表尚无已存记录。</p>
            <article v-for="{metric, reading, current} in history" :key="reading.id" class="pr-record">
              <div class="pr-reading-title">
                <strong>{{ metric.name }} · 第 {{ reading.occurrence }} 次</strong>
                <b>{{ current.value }} {{ current.unit }}</b>
                <button type="button" v-if="open || step.corrector" :disabled="dirty || closing" class="text-button"
                  @click="revise(reading)">{{ open ? '修改记录' : '授权更正' }}</button>
              </div>
              <small>实测 {{ dateTime(current.measuredAt) }} · {{ current.recorder }} 录入{{ current.pointTag ? ' · ' + current.pointTag : '' }}</small>
              <form v-if="edit && edit.id === reading.id" class="pr-fieldset" @submit.prevent="saveRevision">
                <label>修订值<input v-model.trim="edit.value" required maxlength="1500" /></label>
                <label>修订实测时间<input type="datetime-local" step="1" v-model="edit.at" required /></label>
                <label class="pr-span">修改原因<input v-model.trim="edit.reason" required maxlength="600" /></label>
                <div class="pr-span pr-actions">
                  <button class="primary" type="submit">{{ open ? '保存修改' : '提交更正' }}</button>
                  <button type="button" class="secondary" @click="edit = undefined; error = ''">取消修改</button>
                </div>
              </form>
              <details>
                <summary>版本记录（{{ reading.revisions.length }}）</summary>
                <p v-for="v in reading.revisions" :key="v.rev">
                  V{{ v.rev }} · {{ v.value }} {{ v.unit }} · 实测 {{ dateTime(v.measuredAt) }}
                  · {{ v.recorder }} 于 {{ dateTime(v.recordedAt) }} 登记 · {{ v.reason || '首次录入' }}
                </p>
              </details>
            </article>
          </div>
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
            <button type="button" v-if="!step.pausedAt && !changingPause" class="secondary" :disabled="dirty" @click="endAt = local(); closing = true; notice = error = ''">结束工序</button>
            <small v-if="dirty">请先保存或清空未提交的记录。</small>
          </div>
          <form v-if="open && closing" class="pr-span pr-form pr-run-close"
            @submit.prevent="submit('/runs/' + step.runId + '/finish', {runVersion: step.runVersion, endedAt: utc(endAt)}, '结束')">
            <p>结束后生产读数锁定，只有获授权的人员能更正。已送样的请验仍可回填。</p>
            <label>实际结束时间<input type="datetime-local" step="1" v-model="endAt" required /></label>
            <div class="pr-actions">
              <button type="submit" class="primary">确认结束并锁定</button>
              <button type="button" class="secondary" @click="closing = false; error = ''">继续填写</button>
            </div>
          </form>
        </template>
      </template>
    </fieldset>
  </section>
</template>
