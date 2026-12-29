<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { ApiError } from "./api";
import { productionLocal as local, productionUtc as utc, productionWriter,
  type ExecutionMetric, type ExecutionStep, type StepReading } from "./productionApi";
import { durationViews, type ReadingGroup } from "./productionExecution";
import ProductionTrend from "./ProductionTrend.vue";
import ProductionProcessHint from "./ProductionProcessHint.vue";
import { processDeviation } from "./productionStandards";

const props = defineProps<{
  step: ExecutionStep;
  batchId: string;
  groups: ReadingGroup[];
  refresh: () => Promise<void>;
}>();
const emit = defineEmits<{ busy: [value: boolean]; dirty: [value: boolean] }>();
const write = productionWriter();
const byStep = computed(() => !!props.step.operations?.length);
const writable = computed(() => props.step.writer && props.step.state === "OPEN");
const selected = ref(props.groups.find(g => g.metrics.some(m => m.inputType !== "DURATION" && !m.readings.length))?.key
  ?? props.groups.find(g => g.metrics.length)?.key ?? props.groups[0]?.key);
const active = computed(() => props.groups.find(g => g.key === selected.value));
const trendId = ref(""), notice = ref(""), error = ref("");
// 同一工序内可切换步骤，未提交的数据按指标 ID 暂存，实测时间按步骤单独保留。
const draft = ref<Record<string, string>>({}), point = ref<Record<string, string>>({});
const measuredAt = ref<Record<string, string>>({});
const edit = ref<{ metric: ExecutionMetric; id: string; rev: number; value: string; at: string; reason: string }>();
const canEnter = (m: ExecutionMetric) => m.inputType !== "DURATION" && (m.mode === "MULTI" || !m.readings.length);
const hasDraft = (g: ReadingGroup) => g.metrics.some(m => canEnter(m) && draft.value[m.id]?.trim());
const dirty = computed(() => !!edit.value || props.groups.some(hasDraft));
watch(dirty, value => emit("dirty", value));
watch(selected, key => {
  if (key) measuredAt.value[key] ??= local();
  trendId.value = error.value = notice.value = "";
}, { immediate: true });
const pending = computed(() => {
  if (edit.value) return { [edit.value.metric.id]: edit.value.value };
  // 刷新后已由现场登记的单次项使用服务端值，保留其他尚未提交的输入。
  return Object.fromEntries(props.groups.flatMap(g => g.metrics)
    .filter(m => m.inputType === "DATETIME" && canEnter(m) && draft.value[m.id])
    .map(m => [m.id, draft.value[m.id]]));
});
const timers = computed(() => durationViews(props.groups, pending.value));
const numeric = computed(() => active.value?.metrics.filter(m => m.valueType === "NUMBER" && m.readings.length) || []);
const hasFields = computed(() => active.value?.metrics.some(canEnter));
const multiForm = computed(() => new Set(active.value?.metrics.map(m => m.formName)).size > 1);
const history = computed(() => (active.value?.metrics || []).flatMap(metric =>
  metric.readings.map(reading => ({ metric, reading, current: reading.revisions[0] })))
  .sort((a, b) => Date.parse(b.current.measuredAt) - Date.parse(a.current.measuredAt) || b.reading.occurrence - a.reading.occurrence));
const dateTime = (iso: string) => local(iso).replace("T", " ");
const display = (metric: ExecutionMetric, value: string) => metric.inputType === "DATETIME" ? value.replace("T", " ") : value;

function clearGroup(g: ReadingGroup) {
  for (const m of g.metrics) {
    delete draft.value[m.id];
    delete point.value[m.id];
  }
  measuredAt.value[g.key] = local();
  error.value = notice.value = "";
}
function timerValue(m: ExecutionMetric) {
  const t = timers.value.get(m.id);
  if (!t?.pending && m.readings.length) return m.readings[0].revisions[0].value;
  return t?.minutes != null && t.minutes >= 0 ? t.minutes : null;
}
function timerText(m: ExecutionMetric) {
  const value = timerValue(m);
  if (value != null) return value + " 分钟";
  return (timers.value.get(m.id)?.minutes ?? 0) < 0 ? "结束时间早于开始时间" : "待填起止时间";
}
function revise(metric: ExecutionMetric, reading: StepReading) {
  const current = reading.revisions[0];
  edit.value = { metric, id: reading.id, rev: current.rev, at: local(current.measuredAt), value: current.value, reason: "" };
  error.value = notice.value = "";
}

/** 同一步骤的多个记录表合并提交。自动时长只用于预览，最终值由服务端生成。 */
async function save(g: ReadingGroup) {
  notice.value = error.value = "";
  emit("busy", true);
  try {
    if (edit.value) {
      const { id, rev, value, at, reason } = edit.value;
      await write("/readings/" + id, "PUT", { rev, value, measuredAt: utc(at), reason });
      edit.value = undefined;
      notice.value = "修订已保存。";
    } else {
      const values = g.metrics.filter(m => canEnter(m) && draft.value[m.id]?.trim()).map(m => ({
        metricId: m.id, value: draft.value[m.id].trim(), pointId: point.value[m.id] || null,
      }));
      await write("/runs/" + props.step.runId + "/readings", "POST", {
        ...g.scope, runVersion: props.step.runVersion, measuredAt: utc(measuredAt.value[g.key]), values,
      });
      clearGroup(g);
      notice.value = "已保存 " + values.length + " 项记录。";
    }
    await props.refresh();
  } catch (failure) {
    if (failure instanceof ApiError && failure.status === 409) await props.refresh();
    error.value = (failure as Error).message;
  } finally {
    emit("busy", false);
  }
}
</script>

<template>
  <div class="pr-span run-groups">
    <div class="run-top">
      <h3>{{ byStep ? "详细步骤" : "记录表" }} <small>{{ groups.length }}</small></h3>
      <small v-if="writable">可分次保存，带 * 的记录项须在工序结束前填完</small>
    </div>
    <article v-for="(g, i) in groups" :key="g.key" class="run-group" :class="{ 'run-selected': selected === g.key }">
      <button type="button" class="run-toggle" :aria-expanded="g.metrics.length ? selected === g.key : undefined" :disabled="!!edit" @click="selected = g.key">
        <span class="run-no">{{ String(i + 1).padStart(2, "0") }}</span>
        <span class="run-caption">
          <strong>{{ g.name }}</strong>
          <small v-if="g.note">{{ g.note }}</small>
          <small v-else-if="selected !== g.key">{{ g.metrics.map(m => m.name).join('、') }}</small>
        </span>
        <span v-if="hasDraft(g)" class="pr-pill">未保存</span>
        <small v-else-if="g.metrics.length">{{ step.state ? '已填 ' + g.metrics.filter(m => m.readings.length).length + ' / ' : '' }}{{ g.metrics.length }} 项</small>
        <small v-else>操作说明</small>
        <span aria-hidden="true">{{ !g.metrics.length ? '' : selected === g.key ? '⌃' : '⌄' }}</span>
      </button>
      <div v-if="g.key === selected && g.metrics.length" class="run-entry" @input="notice = error = ''">
        <form class="pr-form" @submit.prevent="save(g)">
          <div class="run-grid">
            <template v-for="m in g.metrics" :key="m.id">
              <div v-if="m.inputType === 'DURATION'" class="run-time">
                <div class="run-top">
                  <strong>{{ m.name }}{{ m.required ? ' *' : '' }}</strong>
                  <small>{{ timers.get(m.id)?.pending ? '自动计算 · 预览' : '自动计算' }}</small>
                </div>
                <output :aria-label="m.name">{{ timerText(m) }}</output>
                <ProductionProcessHint :metric="m" :value="timerValue(m)" />
                <small>{{ timers.get(m.id)?.from }} → {{ timers.get(m.id)?.to }}</small>
              </div>
              <div v-else class="run-field">
                <label>
                  <span>{{ m.name }}{{ m.unit ? '（' + m.unit + '）' : '' }} <b v-if="m.required" class="run-required">*</b>
                    <small v-if="multiForm"> · {{ m.formName }}</small>
                    <small v-if="m.mode === 'MULTI'"> · 可多次记录</small>
                  </span>
                  <template v-if="writable && !edit && canEnter(m)">
                    <input v-if="m.inputType === 'DATETIME'" v-model="draft[m.id]" :aria-label="m.name" type="datetime-local" step="1" />
                    <input v-else v-model="draft[m.id]" :aria-label="m.name" :inputmode="m.inputType === 'NUMBER' ? 'decimal' : 'text'" maxlength="1500"
                      :placeholder="m.inputType === 'NUMBER' ? '填写数值' : '填写文本'" />
                  </template>
                  <span v-else class="run-value">{{ m.readings.length ? display(m, m.readings.at(-1)!.revisions[0].value) : step.state ? "未记录" : "待开始" }}</span>
                </label>
                <ProductionProcessHint v-if="m.valueType === 'NUMBER'" :metric="m"
                  :value="writable && !edit && canEnter(m) ? draft[m.id] : m.readings.at(-1)?.revisions[0].value" />
                <small v-if="m.mode === 'MULTI' && m.readings.length">已记录 {{ m.readings.length }} 次</small>
                <label v-if="writable && !edit && canEnter(m) && step.points?.length">中控位号
                  <select v-model="point[m.id]">
                    <option :value="undefined">不关联位号</option>
                    <option v-for="p in step.points" :key="p.id" :value="p.id">{{ p.tag }}</option>
                  </select>
                </label>
              </div>
            </template>
          </div>
          <div v-if="writable && !edit && hasFields" class="run-bar">
            <label>实测时间<input type="datetime-local" step="1" v-model="measuredAt[g.key]" required /></label>
            <button type="button" class="text-button" @click="measuredAt[g.key] = local()">使用当前时间</button>
            <button type="submit" class="primary" :disabled="!hasDraft(g)">{{ byStep ? "保存本步骤" : "保存本次记录" }}</button>
          </div>
        </form>
        <p v-if="error" class="pr-error" role="alert">{{ error }}</p>
        <p v-if="notice" class="pr-success" role="status">{{ notice }}</p>
        <div v-if="hasDraft(g) || (!edit && i + 1 < groups.length)" class="run-top">
          <button v-if="hasDraft(g)" class="text-button" type="button" @click="clearGroup(g)">清空本次未保存的输入</button>
          <button v-if="!edit && i + 1 < groups.length" type="button" class="text-button" @click="selected = groups[i+1].key">
            {{ byStep ? '下一步' : '下一张表' }} · {{ groups[i+1].name }} →
          </button>
        </div>
        <div v-if="history.length" class="pr-reading-history">
          <div class="run-top">
            <h3>已存记录 · {{ history.length }}</h3>
            <select v-if="numeric.length" v-model="trendId" aria-label="历史趋势">
              <option value="">查看历史趋势</option>
              <option v-for="m in numeric" :key="m.id" :value="m.id">{{ m.name }} {{ m.unit }}</option>
            </select>
          </div>
          <ProductionTrend v-if="trendId" :key="trendId + ':' + step.runVersion" :metric-id="trendId" :batch-id="batchId" />
          <article v-for="{metric, reading, current} in history" :key="reading.id" class="pr-record">
            <div class="pr-reading-title">
              <strong>{{ metric.name }} · {{ metric.inputType === 'DURATION' ? '自动计算' : '第 ' + reading.occurrence + ' 次' }}</strong>
              <b>{{ display(metric, current.value) }} {{ current.unit }}</b>
              <strong v-if="processDeviation(metric, current.value)" class="run-deviation">{{ processDeviation(metric, current.value) }}</strong>
              <button type="button" v-if="metric.inputType !== 'DURATION' && (writable || step.corrector)" :disabled="dirty" class="text-button"
                @click="revise(metric, reading)">{{ writable ? '修改记录' : '授权更正' }}</button>
            </div>
            <small>{{ metric.inputType === 'DURATION' ? '结束' : '实测' }} {{ dateTime(current.measuredAt) }} · {{ current.recorder }} {{ metric.inputType === 'DURATION' ? '触发计算' : '录入' }}{{ current.pointTag ? ' · ' + current.pointTag : '' }}</small>
            <form v-if="edit && edit.id === reading.id" class="pr-fieldset" @submit.prevent="save(g)">
              <label>修订值<input v-if="metric.inputType === 'DATETIME'" type="datetime-local" step="1" v-model="edit.value" required />
                <input v-else v-model.trim="edit.value" :inputmode="metric.inputType === 'NUMBER' ? 'decimal' : 'text'" required maxlength="1500" />
              </label>
              <label>修订实测时间<input type="datetime-local" step="1" v-model="edit.at" required /></label>
              <ProductionProcessHint class="pr-span" :metric="metric" :value="edit.value" />
              <label class="pr-span">修改原因<input v-model.trim="edit.reason" required maxlength="600" /></label>
              <div class="pr-span pr-actions">
                <button class="primary" type="submit">{{ writable ? '保存修改' : '提交更正' }}</button>
                <button type="button" class="secondary" @click="edit = undefined; error = ''">取消修改</button>
              </div>
            </form>
            <details>
              <summary>版本记录（{{ reading.revisions.length }}）</summary>
              <p v-for="v in reading.revisions" :key="v.rev">
                V{{ v.rev }} · {{ display(metric, v.value) }} {{ v.unit }} · 实测 {{ dateTime(v.measuredAt) }}
                · {{ v.recorder }} 于 {{ dateTime(v.recordedAt) }} 登记 · {{ v.reason || '首次录入' }}
              </p>
            </details>
          </article>
        </div>
      </div>
    </article>
  </div>
</template>
