<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { api, ApiError } from "./api";
import { productionTime } from "./productionApi";

/** 尚无有效读数的批次也可选择，实测值为空时不补零。 */
interface Sample {
  batchId: string; batchNo: string; equipmentSnapshot: string | null; runId: string;
  value: string | null; unit: string | null; measuredAt: string | null; recordedAt: string | null;
  occurrence: number | null; rev: number | null; pointTag: string | null; readingId: string | null;
}
const props = defineProps<{
  metricId: string; batchId?: string;
  /** 模拟指标切换时按指标重建图表，不向业务接口传递模拟编号。 */
  previewSamples?: Sample[]; previewReading?: string;
}>();
const emit = defineEmits<{ denied: [] }>();
const samples = ref<Sample[]>(props.previewSamples ?? []), batch = ref(props.batchId || ""), equipment = ref("");
const loading = ref(false), error = ref(""), selected = ref(props.previewReading || "");
async function load() {
  loading.value = true;
  error.value = "";
  try {
    samples.value = (await api<{items: Sample[]}>("/production/trends?metricId=" + props.metricId)).items;
  } catch (e) {
    samples.value = [];
    error.value = (e as Error).message;
    if (e instanceof ApiError && [401, 403].includes(e.status)) emit("denied");
  } finally { loading.value = false; }
}
onMounted(() => { if (!props.previewSamples) void load(); });
const batches = computed(() => new Map(samples.value.map(s => [s.batchId, s.batchNo])));
const devices = computed(() => [...new Set(samples.value.map(s => s.equipmentSnapshot).filter(Boolean))]);
const visible = computed(() => samples.value.filter(s => (!batch.value || batch.value === s.batchId)
  && (!equipment.value || equipment.value === s.equipmentSnapshot)));
const valid = computed(() => visible.value.filter(s => s.value !== null && s.measuredAt));
const palette = ["#168c84", "#628ae5", "#ba7924", "#af6ec1", "#1887bd", "#e07668"];
// 按实测时间定位。同一批次内连线，两个批次之间没有连续关系。
const chart = computed(() => {
  const rows = valid.value;
  if (!rows.length) return;
  const start = Date.parse(rows[0].measuredAt!), end = Date.parse(rows[rows.length - 1].measuredAt!);
  let min = Number(rows[0].value), max = min;
  for (const row of rows) {
    min = Math.min(min, Number(row.value));
    max = Math.max(max, Number(row.value));
  }
  const series = new Map<string, { batchNo: string; color: string; points: {x: number; y: number; row: Sample}[] }>();
  for (const row of rows) {
    let group = series.get(row.batchId);
    if (!group) {
      group = { batchNo: row.batchNo, color: palette[series.size % palette.length], points: [] };
      series.set(row.batchId, group);
    }
    group.points.push({
      row, x: start === end ? 475 : 110 + 730 * (Date.parse(row.measuredAt!) - start) / (end - start),
      y: min === max ? 110 : 190 - 160 * (Number(row.value) - min) / (max - min),
    });
  }
  return { series, start, end, ticks: min === max ? [{ y: 110, label: min }] :
    [0, 1, 2].map(i => ({ y: 190 - i * 80, label: i === 1 ? Number(((min + max) / 2).toPrecision(8)) : i === 0 ? min : max })) };
});
const active = computed(() => valid.value.find(s => s.readingId === selected.value) || valid.value.at(-1));
</script>

<template>
  <section class="read-trend" aria-label="历史趋势图">
    <div class="trend-controls">
      <label>批次对比<select v-model="batch">
        <option value="">全部可见批次</option>
        <option v-for="[id, no] in batches" :key="id" :value="id">{{ no }}</option>
      </select></label>
      <label>使用设备<select v-model="equipment">
        <option value="">全部设备</option>
        <option v-for="d in devices" :key="d!" :value="d">{{ d }}</option>
      </select></label>
      <button v-if="!previewSamples" type="button" class="secondary" :disabled="loading" @click="load">刷新趋势</button>
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-else-if="loading">正在读取记录…</p>
    <template v-else>
      <p>{{ valid.length }} 次实测 · {{ visible.length - valid.length }} 条缺测 · 仅显示最新有效版本</p>
      <template v-if="chart && active">
        <svg viewBox="0 0 880 238" role="img" :aria-label="'实测时间趋势，单位 ' + (active.unit || '无')">
          <g v-for="t in chart.ticks" :key="t.y">
            <text x="94" :y="t.y + 5" text-anchor="end">{{ t.label }}</text>
            <path :d="'M110 ' + t.y + ' H840'" stroke="currentColor" opacity=".18" stroke-dasharray="5 5" />
          </g>
          <text x="110" y="224">{{ productionTime(new Date(chart.start).toISOString()) }}</text>
          <text v-if="chart.start !== chart.end" x="840" y="224" text-anchor="end">{{ productionTime(new Date(chart.end).toISOString()) }}</text>
          <g v-for="[id, group] in chart.series" :key="id" :stroke="group.color">
            <polyline fill="none" :points="group.points.map(p => p.x + ',' + p.y).join(' ')" stroke-width="3" />
            <circle v-for="p in group.points" :key="p.row.readingId!" :cx="p.x" :cy="p.y"
              :r="active.readingId === p.row.readingId ? 7 : 5" :fill="group.color" stroke="white" stroke-width="2"
              @click="selected = p.row.readingId!" @mouseenter="selected = p.row.readingId!">
              <title>{{ group.batchNo }} · {{ productionTime(p.row.measuredAt!) }} · {{ p.row.value }} {{ p.row.unit }}</title>
            </circle>
          </g>
        </svg>
        <div class="legend"><span v-for="[id, group] in chart.series" :key="id"><i :style="{background: group.color}"></i>{{ group.batchNo }}</span></div>
        <p><b>{{ active.value }} {{ active.unit }}</b> · {{ active.batchNo }} · 第 {{ active.occurrence }} 次 · V{{ active.rev }}
          · 实测 {{ productionTime(active.measuredAt!) }} · 录入 {{ productionTime(active.recordedAt!) }}
          · {{ active.equipmentSnapshot || '无设备' }} {{ active.pointTag }}</p>
      </template>
      <p v-else>所选范围内暂无有效读数。</p>
      <div v-if="visible.length" class="trend-data">
        <table>
          <thead><tr><th>总产品批号</th><th>实测时间</th><th>设备 / 位号</th><th>实测值</th><th>记录版本</th></tr></thead>
          <tbody><tr v-for="s in visible" :key="s.readingId || s.runId" :class="{ current: active?.readingId === s.readingId }">
            <td>{{ s.batchNo }}</td><td>{{ s.measuredAt ? productionTime(s.measuredAt) : '未记录' }}</td>
            <td>{{ s.equipmentSnapshot || '—' }} {{ s.pointTag }}</td>
            <td><button v-if="s.value !== null" type="button" @click="selected = s.readingId!">{{ s.value }} {{ s.unit }}</button><span v-else>缺测</span></td>
            <td>{{ s.rev ? '第 ' + s.occurrence + ' 次 · V' + s.rev : '—' }}</td>
          </tr></tbody>
        </table>
      </div>
    </template>
  </section>
</template>

<style scoped>
.read-trend { min-width: 0; padding: 16px; border: 1px solid color-mix(in srgb, currentColor 19%, transparent); border-radius: 12px; }
.read-trend > p { margin: 12px 0; }
.trend-controls, .legend { display: flex; flex-wrap: wrap; align-items: end; gap: 12px; }
.trend-controls label { display: grid; gap: 6px; max-width: 100%; }
.trend-controls select { width: 240px; max-width: 100%; }
svg { width: 100%; max-height: 310px; display: block; }
text { font-size: 14px; fill: currentColor; }
circle { cursor: pointer; }
.legend { justify-content: center; font-size: 13px; }
.legend i { display: inline-block; width: 14px; height: 4px; margin: 0 6px 3px 0; }
.trend-data { overflow: auto; max-height: 265px; }
table { width: 100%; white-space: nowrap; text-align: left; border-collapse: collapse; color: inherit; background: transparent; }
.read-trend table :is(td, th) { padding: 9px; color: inherit; background: transparent; border-color: color-mix(in srgb, currentColor 17%, transparent); }
.read-trend table thead { background: #63869a20; }
.read-trend table tbody tr:is(:hover, :focus-within) { background: #3988b22b; }
.current { background: #1abda21c; }
td button { color: inherit; background: transparent; border: none; text-decoration: underline; cursor: pointer; }
</style>
