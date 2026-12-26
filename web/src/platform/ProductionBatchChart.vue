<script setup lang="ts">
import { computed } from "vue";
import type { compareBatches, LeaderBatch } from "./productionBatchComparison";

const props = defineProps<{
  comparison: ReturnType<typeof compareBatches>[number];
  current: LeaderBatch;
  selectedId: string;
}>();
defineEmits<{select: [batch: LeaderBatch]}>();

// 各批独立取样。横轴按先后等距排列，虚线把当前值和历史读数区分开。
const plot = computed(() => {
  const { points, value, range } = props.comparison;
  const values = [...points.map(p => p.value), value];
  const max = Math.max(...values), min = Math.min(...values);
  const y = (v: number) => max === min ? 50 : 82 - (v - min) / (max - min) * 64;
  const dots = [...points,{ batch: props.current, value }].map((p,i) => ({
    ...p, x: (i + .5) * 100 / values.length, y: y(p.value),
  }));
  return {
    dots, top: range && y(range.high), bottom: range && y(range.low),
    line: dots.slice(0,-1).map(p => p.x + "," + p.y).join(" "),
    last: dots.slice(-2).map(p => p.x + "," + p.y).join(" "),
  };
});
const difference = computed(() => {
  const { range, value, status } = props.comparison;
  if (!range) return "历史读数不足 3 批";
  if (status === "范围内") return "当前值在历史范围内";
  const high = status === "偏高";
  const diff = Math.abs(value - (high ? range.high : range.low));
  return (high ? "高于历史最高值 " : "低于历史最低值 ") + Number(diff.toPrecision(8)) + " " + (props.comparison.row.unit || "");
});
</script>

<template>
  <section class="chart" :class="{above: comparison.status === '偏高', below: comparison.status === '偏低', sparse: !comparison.range}" aria-label="批次指标对比图">
    <div class="chart-title">
      <strong>{{ comparison.row.metricName }} {{ comparison.row.unit ? '（' + comparison.row.unit + '）' : '' }}</strong>
      <b>{{ difference }}</b>
    </div>
    <div class="plot-area">
      <div v-if="plot.top !== null && plot.bottom !== null" class="band"
        :style="{ top: plot.top + '%', height: (plot.bottom - plot.top) + '%' }"></div>
      <svg viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true">
        <polyline :points="plot.line" />
        <polyline class="to-current" :points="plot.last" />
      </svg>
      <button v-for="(p,i) in plot.dots" :key="p.batch.id" :title="p.batch.batchNo + ' · 查看工序明细'"
        class="hit" :class="{latest: p.batch.id === current.id}" :aria-pressed="p.batch.id === selectedId"
        :aria-label="'查看 ' + p.batch.batchNo + '，' + p.value + (comparison.row.unit || '')"
        :style="{left: p.x + '%', width: (100 / plot.dots.length) + '%'}" @click="$emit('select', p.batch)">
        <span class="dot" :style="{top: p.y + '%'}"><b>{{ p.value }}</b></span>
        <span class="caption">{{ i === plot.dots.length - 1 ? '当前批次' : p.batch.batchNo }}</span>
        <span class="compact">{{ i === plot.dots.length - 1 ? '当前' : p.batch.batchNo.slice(-3) }}</span>
      </button>
    </div>
    <div class="legend">
      <span v-if="comparison.range">历史范围 {{ comparison.range.low }} – {{ comparison.range.high }} {{ comparison.row.unit }}</span>
      <span v-else>{{ comparison.points.length }} 批有读数</span>
      <span>点击批号查看工序明细</span>
    </div>
  </section>
</template>

<style scoped>
.chart { --point: var(--jade); position: relative; min-width: 0; display: flex; flex-direction: column; padding: 5px 4px; }
.chart.above { --point: var(--red); }
.chart.below { --point: var(--orange); }
.chart.sparse { --point: var(--muted); }
.chart-title, .legend { display: flex; align-items: center; gap: 6px 14px; justify-content: space-between; flex-wrap: wrap; }
.chart-title strong { font-size: 1.1em; }
.chart-title b { color: var(--point); font-size: .97em; }
.plot-area { position: relative; flex: 1; min-height: 164px; margin: 20px 0 42px; border-bottom: 1px solid var(--edge);
  background: repeating-linear-gradient(to bottom, var(--edge) 0 1px, transparent 1px 25%); }
.band { position: absolute; width: 100%; min-height: 2px; background: #2dbe9c26; border-block: 1px dashed #58bca8a6; }
svg { position: absolute; inset: 0; width: 100%; height: 100%; overflow: visible; }
polyline { fill: none; stroke: var(--jade); stroke-width: 2.4px; vector-effect: non-scaling-stroke; stroke-linejoin: round; }
.to-current { stroke: var(--point); stroke-dasharray: 7 5; }
.chart button.hit, .chart button.hit:hover:not(:disabled) { position: absolute; top: 0; transform: translateX(-50%);
  height: 100%; padding: 0; overflow: visible; color: var(--jade); border: none; border-radius: 0; background: transparent; }
.chart button.hit:hover:not(:disabled) { background: #94c8ed10; }
.chart button.hit.latest { color: var(--point); }
.dot { width: 11px; height: 11px; border: 2px solid currentColor; background: var(--surface); border-radius: 50%;
  position: absolute; left: 50%; transform: translate(-50%,-50%); }
.dot b { position: absolute; left: 50%; bottom: 8px; transform: translateX(-50%); font-size: 1.08em; color: var(--ink);
  text-shadow: 0 1px 4px var(--surface); white-space: nowrap; }
.hit[aria-pressed=true] .dot, .hit.latest .dot { background: currentColor; box-shadow: 0 0 0 5px color-mix(in srgb, currentColor 17%, transparent); }
.hit.latest .dot b { color: var(--point); font-size: 1.24em; }
.compact { display: none; }
.caption, .compact { position: absolute; top: calc(100% + 10px); left: 0; width: 100%; white-space: nowrap; text-overflow: ellipsis;
  overflow: hidden; direction: rtl; color: var(--muted); font-size: .82em; }
.hit[aria-pressed=true] .caption, .hit:hover .caption, .hit.latest .caption { color: inherit; font-weight: 650; }
.legend { font-size: .86em; color: var(--muted); }
.legend span:first-child::before { content: ""; width: 16px; height: 9px; background: #2dbe9c3d; border: 1px solid #58bca8a6; display: inline-block; margin-right: 7px; }
@media(max-width: 680px) {
  .caption { display: none; }
  .compact { display: block; }
  .hit[aria-pressed=true] .compact, .hit.latest .compact { color: inherit; }
  .dot b { font-size: .9em; }
  .plot-area { min-height: 125px; }
}
</style>
