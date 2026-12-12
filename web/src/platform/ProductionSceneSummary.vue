<script setup lang="ts">
import { computed } from "vue";
import type { BoardInsights, ProductionBatch } from "./productionApi";
import { dailyStats, boardDay } from "./productionBoardStats";
import { timeInStep } from "./productionBoardView";
const props = defineProps<{
  scene: "quality" | "analysis";
  batches: ProductionBatch[];
  insights: BoardInsights | null;
  now: number;
}>();
const emit = defineEmits<{
  open: [id: string];
  pick: [key: string, label: string];
}>();
/** QA 节点只代表台账登记，不能从有报告推断已经同意放行。 */
const stages = [
  ["quarantine", "待检区接收"],
  ["qc", "QC 成品全检"],
  ["release", "QA 放行登记"],
] as const;
const quality = computed(() =>
  stages.map(([key, name]) => ({
    key,
    name,
    batches: props.batches.filter((b) => b.nodeKey === key),
  })),
);
const arrivals = computed(
  () => new Map(props.insights?.entered.map((e) => [e.batchId, e.at])),
);
const weeks = computed(() =>
  dailyStats(props.batches, props.insights?.days || [], boardDay(props.now), 7),
);
/** 以实际进入时间列出停留最久的批次，没有工艺基准时不标为逾期。 */
const longest = computed(() =>
  props.batches
    .filter((b) => b.stage !== "stored" && arrivals.value.has(b.id))
    .sort(
      (a, b) =>
        Date.parse(arrivals.value.get(a.id)!) -
        Date.parse(arrivals.value.get(b.id)!),
    )
    .slice(0, 8),
);
</script>
<template>
  <div v-if="scene === 'quality'" class="quality">
    <section v-for="s in quality" :key="s.key">
      <button class="stat" @click="emit('pick', s.key, s.name)">
        {{ s.name }}<b>{{ s.batches.length }} 批</b>
      </button>
      <button v-for="b in s.batches" :key="b.id" @click="emit('open', b.id)">
        <strong>{{ b.productName }}</strong
        ><span>{{ b.batchNo }}</span>
        <small>全检 · {{ b.qcResult || "尚未确认" }}</small>
        <small>停留 {{ timeInStep(arrivals.get(b.id), now) }}</small>
      </button>
      <p v-if="!s.batches.length">暂无批次</p>
    </section>
  </div>
  <div v-else-if="insights" class="analysis">
    <div class="totals">
      <button
        v-for="s in ['started', 'stored'] as const"
        :key="s"
        class="stat"
        @click="
          emit(
            'pick',
            'chart-' + s + '-7',
            s === 'started' ? '近7天投产' : '近7天入库',
          )
        "
      >
        近 7 天{{ s === "started" ? "投产" : "入库"
        }}<b>{{ weeks.reduce((total, d) => total + d[s].length, 0) }} 批</b>
      </button>
    </div>
    <p>当前工序停留时间较长的批次 · 含正常工艺用时</p>
    <button
      v-for="b in longest"
      :key="b.id"
      class="ranking"
      @click="emit('open', b.id)"
    >
      <strong>{{ b.batchNo }}</strong
      ><span>{{ b.productName }}</span
      ><span>{{ b.nodeName }}</span>
      <b>{{ timeInStep(arrivals.get(b.id), now) }}</b>
    </button>
    <p v-if="!longest.length">暂无在途批次的工序时间记录</p>
  </div>
  <p v-else>生产统计暂不可用</p>
</template>
<style scoped>
.quality,
.analysis {
  padding: 0.65em 1em 1em;
  min-height: 0;
  overflow: auto;
}
.quality,
.totals,
.ranking {
  display: grid;
  gap: 0.7em;
  grid-template-columns: repeat(3, minmax(0, 1fr));
}
.quality section {
  min-height: 0;
  overflow: auto;
}
button {
  font: inherit;
  color: inherit;
  border: 1px solid var(--f-edge);
  border-radius: 0.55em;
  background: var(--f-soft);
  cursor: pointer;
  padding: 0.7em 0.85em;
  display: grid;
  text-align: left;
  width: 100%;
  gap: 0.3em;
  margin-bottom: 0.5em;
  overflow-wrap: anywhere;
}
button:hover {
  border-color: var(--f-cyan);
}
.stat {
  position: sticky;
  top: 0;
  background: var(--f-bg);
  color: var(--f-muted);
}
.stat b {
  color: var(--f-cyan);
  font-size: 1.45em;
}
.totals {
  grid-template-columns: 1fr 1fr;
}
.totals .stat {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.ranking {
  grid-template-columns: 1.12fr 1fr 1fr 1fr;
  font-size: 0.95em;
}
.ranking b {
  color: var(--f-gold);
  text-align: right;
}
p,
small {
  color: var(--f-muted);
  font-size: 0.94em;
}
@media (max-width: 660px) {
  .quality {
    grid-template-columns: 1fr;
  }
  .quality section {
    overflow: visible;
  }
}
</style>
