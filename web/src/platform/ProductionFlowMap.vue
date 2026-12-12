<script setup lang="ts">
import { computed, ref, watch } from "vue";
import type { ProductionBatch, ProductionRoute } from "./productionApi";
import { flowKey, flowChanges } from "./productionFlow";

/** 父级给定车间与产品范围。地图筛选只联动明细，不改变全图其他分支的数量。 */
const props = defineProps<{
  batches: ProductionBatch[];
  routes: ProductionRoute[];
  mode: "all" | "B33" | "B15";
  selected: string;
  affected: Set<string>;
}>();
const emit = defineEmits<{
  pick: [key: string, label: string, ids: string[]];
  open: [id: string];
}>();

// 图形坐标均以 700 × 340 画布为基准。首尾保留共用节点，中段按实际四种模板分线。
const upstream = [
  ["instruction", "生产指令", "M6 4h12v17H3V4h3m1-2h7v5H7zM7 12h7m-7 4h5"],
  ["prepare", "仓库备料", "M2 21V8l10-6 10 6v13h-5V10H7v11H2zm5-7h10m-10 4h10"],
  [
    "pick",
    "生产领料",
    "M3 2h3l2 14h12m-10-3V5h10v8zM12 20a1.5 1.5 0 1 1-3 0 1.5 1.5 0 1 1 3 0m8 0a1.5 1.5 0 1 1-3 0 1.5 1.5 0 1 1 3 0",
  ],
];
const production = [
  ["B33_WHITE_V1", "白球", "B33", "mixer"],
  ["B33_FINISHED_V1", "成品", "B33", "tower"],
  ["B15_AFFINITY_V1", "亲和产品", "B15", "vessel"],
  ["B15_HAP_V1", "羟基磷灰石", "B15", "dryer"],
];
const downstream = [
  ["pack", "B15 分装间", "violet"],
  ["quarantine", "仓库待检区", "gold"],
  ["qc", "QC 全检", "gold"],
  ["release", "QA 放行", "blue"],
  ["stored", "正式入库", "cyan"],
];

/** 小范围多批次时仍保留每个具体批次的独立选择。 */
const positions = computed(() => {
  const groups = new Map<string, ProductionBatch[]>();
  for (const batch of props.batches) {
    const key = flowKey(batch);
    if (!groups.has(key)) groups.set(key, []);
    groups.get(key)!.push(batch);
  }
  function station(key: string, name: string, x: number, y: number) {
    const items = groups.get(key) || [];
    const alarm = items.some((b) => props.affected.has(b.id));
    const issue = items.some((b) => b.openIssues?.length);
    const state = alarm ? "关联报警" : issue ? "异常待办" : "";
    const caption = [...new Set(items.map((b) => b.nodeName))].join(" / ");
    return {
      key,
      name,
      x,
      y,
      items,
      count: items.length,
      caption,
      alarm,
      issue,
      title: [name, items.length + " 批", state, caption === name ? "" : caption].filter(Boolean).join(" · "),
    };
  }
  const first = upstream.map(([key, name, icon], i) => ({
    ...station(key, name, 104 + 246 * i, 29),
    icon,
  }));
  const lines = production.map(([key, name, shop, art], i) => ({
    ...station(key, shop + " " + name, 92 + 172 * i, 160),
    shop,
    label: name,
    art,
  }));
  const last = downstream.map(([key, name, tone], i) => ({
    ...station(key, name, 74 + 138 * i, 300),
    tone,
  }));
  return { first, lines, last };
});

type Station =
  | (typeof positions.value.first)[number]
  | (typeof positions.value.lines)[number]
  | (typeof positions.value.last)[number];
function pick(group: Station) {
  emit(
    "pick",
    group.key,
    group.name,
    group.items.map((b) => b.id),
  );
}
function state(group: Station) {
  return {
    chosen: group.key === props.selected,
    running: group.count > 0,
    alarm: group.alarm,
    issue: group.issue,
    arrival: arrivals.value.some((a) => a.key === group.key),
  };
}

/** 拍平快照保留上一次节点，兼容离线演示原地更新批次。移动标签只对应已登记的变更。 */
const arrivals = ref<{ id: string; key: string; path: string; label: string }[]>([]);
// 切换巡览页面时不重放之前的转序。
watch(
  () => props.mode,
  () => {
    arrivals.value = [];
  },
);
watch(
  () =>
    props.batches.map(({ id, stage, nodeName, nodeKey, batchNo, routeCode }) => ({
      id,
      stage,
      nodeName,
      nodeKey,
      batchNo,
      routeCode,
    })),
  (next, previous) => {
    if (props.mode !== "all") return;
    const { first, lines, last } = positions.value;
    const stations = [...first, ...lines, ...last];
    const changes = flowChanges(previous, next);
    const moves: typeof arrivals.value = [];
    for (const { from, to, batch } of changes) {
      const start = stations.find((s) => s.key === from);
      const end = stations.find((s) => s.key === to);
      if (!start || !end || moves.some((move) => move.key === to)) continue;
      // 溶糖→乳化等同一分线内的操作只在本卡片里下移，避免误解为跨线转运。
      const path =
        from === to
          ? "M" + end.x + " " + (end.y - 21) + "v45"
          : "M" +
            start.x +
            " " +
            start.y +
            (start.y === end.y ? "" : "V" + (end.y === 160 ? 67 : 251)) +
            "H" +
            end.x +
            "V" +
            end.y;
      moves.push({
        id: batch.id + batch.nodeKey,
        key: to,
        path,
        label: from === to ? batch.batchNo + " · " + batch.nodeName : batch.batchNo,
      });
    }
    arrivals.value = moves;
  },
);

/** 使用各批建批时的工序版本；车间页按原路线保留跨车间移交、待检和待放行中的批次。 */
const workshop = computed(() => {
  const routes = new Map(props.routes.map((r) => [r.code, r]));
  return positions.value.lines
    .filter((line) => line.shop === props.mode)
    .map((line) => {
      const batches = props.batches
        .filter((b) => b.routeCode === line.key && b.stage !== "stored")
        .map((batch) => {
          const route = routes.get(batch.executionRoute || batch.routeCode);
          const steps = route?.nodes || [];
          const index = steps.findIndex((s) => s.key === batch.nodeKey);
          return { batch, next: index >= 0 ? steps[index + 1]?.name : "" };
        });
      return { ...line, batches };
    });
});
</script>

<template>
  <div class="flow-art">
    <svg v-if="mode === 'all'" class="network" viewBox="0 0 700 340" aria-label="生产主线，按节点查看批次">
      <defs>
        <linearGradient id="pf-metal">
          <stop stop-color="currentColor" stop-opacity=".4" />
          <stop offset=".25" stop-color="currentColor" stop-opacity=".11" />
          <stop offset=".68" stop-color="currentColor" stop-opacity=".25" />
          <stop offset="1" stop-color="currentColor" stop-opacity=".05" />
        </linearGradient>
        <linearGradient
          v-for="tone in ['cyan', 'blue']"
          :id="'pf-lit-' + tone"
          :key="tone"
          :style="{ color: 'var(--f-' + tone + ')' }"
          x2="0"
          y2="1"
        >
          <stop stop-color="currentColor" stop-opacity=".13" />
          <stop offset="1" stop-color="currentColor" stop-opacity=".01" />
        </linearGradient>
        <!-- 设备轮廓用于识别路线，未接入液位或实际运行状态。 -->
        <g id="pf-mixer">
          <path d="M23 63v11h5v-8m27 0v8h5v-11M36 17V5h12v12m-10-3h8m-8-4h8M28 19V9H16v8M55 19v-7h12v-6" />
          <path fill="url(#pf-metal)" d="M18 24c0-13 48-13 48 0v34c0 13-48 13-48 0z" />
          <ellipse cx="42" cy="24" rx="24" ry="8" />
          <path
            d="M18 28c0 11 48 11 48 0M18 54c0 12 48 12 48 0M23 34v21m36-21v21M42 18v34m-12-4 12 4 12-4M14 34h4m-4 6h4m-4 6h4M66 38h6v17h-6M42 68v4"
          />
        </g>
        <g id="pf-tower">
          <path
            fill="url(#pf-metal)"
            d="M27 14c0-8 30-8 30 0v50c0 8-30 8-30 0zM10 45c0-5 13-5 13 0v19c0 6-13 6-13 0zM61 45c0-5 13-5 13 0v19c0 6-13 6-13 0z"
          />
          <path
            d="M34 10V5h16v5m-23 4c0 8 30 8 30 0M27 29c0 8 30 8 30 0M27 33c0 8 30 8 30 0M27 50c0 8 30 8 30 0M27 54c0 8 30 8 30 0M32 69v5h5v-4m10 0v4h5v-5M16 42V25h11m30 0h10v17M10 45q6 6 13 0m38 0q6 6 13 0M33 21v8m0 9v12m0 8v6"
          />
        </g>
        <g id="pf-vessel">
          <path fill="url(#pf-metal)" d="M20 30a22 16 0 0 1 44 0v21c0 22-44 22-44 0z" />
          <path
            d="M17 30q24 12 50 0v4q-25 12-50 0zM17 48q24 12 50 0v4q-25 12-50 0zM25 62v11h5v-8m24 0v8h5V62M36 15V6h12v9M42 15v36m-9-7 9 4 9-4M42 67v5M20 41H9V13h17v6M64 40h9V18H59M68 13h10"
          />
          <circle cx="73" cy="13" r="4" />
          <path d="M73 13l2-2M25 27q1-6 7-8" />
        </g>
        <g id="pf-dryer">
          <path
            fill="url(#pf-metal)"
            d="M12 20c0-10 42-10 42 0v20L36 67h-6L12 40zM61 31c0-6 14-6 14 0v18l-7 11-7-11z"
          />
          <path
            d="M12 20c0 10 42 10 42 0m-42 20c0 10 42 10 42 0M20 28v12m3 7 9 16M18 49v24h5V57m20 0v16h5V49m-18 18v5h6v-5M12 28H6V7h31v6M54 28h6V17h8v11m0 32v10H51V38m10-6q7 5 14 0M26 14V9h14v5"
          />
        </g>
      </defs>
      <g class="feed">
        <path
          d="M198 29H256M444 29H502M596 50V60Q596 67 589 67H100Q92 67 92 75V86M264 67V86M436 67V86M596 67Q608 67 608 79V86"
        />
        <path
          d="M92 232V244Q92 251 99 251H600Q608 251 608 243V232M264 232V251M436 232V251M99 251H82Q74 251 74 259V269"
        />
        <path v-for="x in [131, 269, 407, 545]" :key="x" :d="'M' + x + ' 300h24'" />
        <path class="arrow" v-for="x in [256, 502]" :key="x" :d="'M' + x + ' 29l-8-4v8z'" />
        <path class="arrow" v-for="x in [92, 264, 436, 608]" :key="x" :d="'M' + x + ' 86l-4-7h8z'" />
        <path
          class="arrow"
          d="M74 269l-4-7h8zM492 67l8-4v8zM339 251l8-4v8zM155 300l-7-4v8zM293 300l-7-4v8zM431 300l-7-4v8zM569 300l-7-4v8z"
        />
      </g>
      <g
        v-for="station in positions.first"
        :key="station.key"
        class="station start"
        :class="state(station)"
        :transform="'translate(' + station.x + ' 29)'"
        role="button"
        tabindex="0"
        :aria-label="station.title"
        :aria-pressed="selected === station.key"
        @click="pick(station)"
        @keydown.enter.prevent="pick(station)"
        @keydown.space.prevent="pick(station)"
      >
        <title>{{ station.title }}</title>
        <rect class="plate" x="-94" y="-21" width="188" height="42" rx="9" />
        <path class="glyph" transform="translate(-78 -12)" :d="station.icon" />
        <text x="-44" y="5">{{ station.name }}</text>
        <text
          class="amount"
          :style="{ fontSize: station.count > 999 ? '15px' : '22px' }"
          x="74"
          y="7"
          text-anchor="end"
        >
          {{ station.count }}
        </text>
        <circle class="lamp" cx="85" cy="-14" r="3" />
      </g>
      <g
        v-for="line in positions.lines"
        :key="line.key"
        :transform="'translate(' + line.x + ' 160)'"
        :class="[state(line), line.shop]"
        class="station route"
        role="button"
        tabindex="0"
        :aria-label="line.title"
        :aria-pressed="selected === line.key"
        @click="pick(line)"
        @keydown.enter.prevent="pick(line)"
        @keydown.space.prevent="pick(line)"
      >
        <title>{{ line.title }}</title>
        <rect class="plate" x="-82" y="-72" width="164" height="144" rx="10" />
        <rect
          :fill="line.shop === 'B33' ? 'url(#pf-lit-cyan)' : 'url(#pf-lit-blue)'"
          x="-81"
          y="-71"
          width="162"
          height="142"
          rx="10"
        />
        <path d="M-68-71h30" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" />
        <text class="shop" x="-68" y="-47">{{ line.shop }}</text>
        <text x="-27" y="-47">{{ line.label }}</text>
        <circle v-if="line.alarm || line.issue" class="lamp" cx="70" cy="-59" r="4" />
        <g class="glyph machine" transform="translate(-78 -40)">
          <ellipse cx="42" cy="71" rx="38" ry="11" fill="url(#pf-metal)" opacity=".4" />
          <ellipse cx="42" cy="71" rx="41" ry="14" stroke-dasharray="38 8 4 7" class="halo" />
          <use :href="'#pf-' + line.art" />
        </g>
        <text class="quantity" :style="{ fontSize: line.count > 999 ? '22px' : '32px' }" x="42" y="-4">
          {{ line.count }}
        </text>
        <text class="unit" x="42" y="19">在产批次</text>
        <text class="summary" text-anchor="middle" y="60">
          {{ line.caption.length > 10 ? line.caption.slice(0, 9) + "…" : line.caption || "暂无在产" }}
        </text>
      </g>
      <g
        v-for="station in positions.last"
        :key="station.key"
        :transform="'translate(' + station.x + ' 300)'"
        class="station final"
        :class="state(station)"
        :style="{ '--tone': 'var(--f-' + station.tone + ')' }"
        role="button"
        tabindex="0"
        :aria-label="station.title"
        :aria-pressed="selected === station.key"
        @click="pick(station)"
        @keydown.enter.prevent="pick(station)"
        @keydown.space.prevent="pick(station)"
      >
        <title>{{ station.title }}</title>
        <rect class="plate" x="-57" y="-30" width="114" height="60" rx="9" />
        <text text-anchor="middle" y="-7">{{ station.name }}</text>
        <text
          class="amount"
          text-anchor="middle"
          y="18"
          :style="{ fontSize: station.count > 99999 ? '16px' : '22px' }"
        >
          {{ station.count }}
          <tspan dx="3" class="unit">批</tspan>
        </text>
        <circle class="lamp" cx="49" cy="-22" r="3" />
      </g>
      <g
        v-for="move in arrivals"
        :key="move.id + move.path"
        class="parcel"
        :style="{ offsetPath: 'path(&quot;' + move.path + '&quot;)' }"
        aria-hidden="true"
      >
        <rect x="-75" y="-14" width="150" height="28" rx="13" />
        <text text-anchor="middle" :style="{ fontSize: move.label.length > 11 ? '11px' : '13px' }" y="5">
          {{ move.label.length > 14 ? move.label.slice(0, 5) + "…" + move.label.slice(-7) : move.label }}
        </text>
      </g>
    </svg>
    <div v-else class="workshops">
      <div v-for="line in workshop" :key="line.key" :class="line.shop" class="workshop">
        <div class="heading">
          <strong>{{ line.name }}</strong
          ><span>跟踪中 {{ line.batches.length }} 批</span>
        </div>
        <div class="jobs">
          <button
            v-for="{ batch: b, next } in line.batches"
            :key="b.id"
            class="job"
            @click="emit('open', b.id)"
          >
            <span class="row"
              ><b>{{ b.batchNo }}</b
              ><span v-if="affected.has(b.id)" class="warn">关联报警</span
              ><span v-else-if="b.openIssues?.length" class="pending">异常待办</span></span
            >
            <span class="row"
              ><small>{{ b.productName }}</small></span
            ><span class="row"
              ><b class="here">{{ b.nodeName }}</b
              ><small v-if="next">→ {{ next }}</small></span
            >
            <span class="row"
              ><small>{{ b.location }}</small
              ><span v-if="b.equipment">{{ b.equipment }}</span></span
            >
          </button>
          <p v-if="!line.batches.length">当前没有跟踪中的批次</p>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.flow-art {
  position: relative;
  width: 100%;
  height: 100%;
  min-height: 0;
  overflow: auto;
  color: var(--f-ink);
  background:
    radial-gradient(color-mix(in srgb, var(--f-muted) 18%, transparent) 0.65px, transparent 0.9px) center / 13px
      13px,
    radial-gradient(ellipse at 45% 50%, color-mix(in srgb, var(--f-cyan) 6%, transparent), transparent 70%);
}
.network {
  width: 100%;
  height: 100%;
  min-width: 540px;
  display: block;
}
.feed {
  color: color-mix(in srgb, var(--f-cyan) 56%, var(--f-edge));
  stroke: currentColor;
  stroke-width: 1.6;
  fill: none;
}
.arrow {
  fill: currentColor;
  stroke: none;
}
.B33,
.start {
  --tone: var(--f-cyan);
}
.B15 {
  --tone: var(--f-blue);
}
.station {
  color: var(--tone);
  cursor: pointer;
  outline: none;
}
.station text {
  font-size: 16px;
  font-weight: 600;
  fill: var(--f-ink);
  user-select: none;
}
.plate {
  fill: color-mix(in srgb, var(--tone) 4%, var(--f-panel));
  stroke: color-mix(in srgb, var(--tone) 20%, var(--f-edge));
  transition:
    fill 0.2s,
    stroke 0.2s;
}
.running .plate {
  stroke: color-mix(in srgb, var(--tone) 65%, var(--f-edge));
}
.station:is(.chosen, :hover, :focus-visible) .plate {
  stroke: var(--tone);
  stroke-width: 2.5;
  fill: color-mix(in srgb, var(--tone) 18%, var(--f-panel));
}
.glyph {
  fill: none;
  stroke: currentColor;
  stroke-width: 1.7;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.machine {
  stroke-width: 1.35;
}
.route:not(.running) .machine {
  opacity: 0.67;
}
.halo {
  opacity: 0.5;
}
.running .halo {
  animation: orbit 12s linear infinite;
}
.station .shop,
.station .amount,
.station .quantity {
  font-family: "Segoe UI", Arial, sans-serif;
  fill: currentColor;
  font-weight: 700;
}
.station .shop {
  font-size: 15px;
  letter-spacing: 0.35px;
}
.station .amount {
  font-size: 22px;
}
.quantity,
.route .unit {
  text-anchor: middle;
}
.station .unit,
.station .summary {
  font-size: 14px;
  font-weight: 500;
  fill: var(--f-muted);
}
.running .summary {
  fill: var(--f-ink);
}
.lamp {
  fill: currentColor;
  opacity: 0;
}
.running .lamp {
  opacity: 1;
  animation: breath 3.5s ease-in-out infinite;
}
.issue .lamp {
  color: var(--f-gold);
}
.alarm .lamp {
  color: var(--f-red);
}
.alarm .lamp,
.issue .lamp {
  filter: drop-shadow(0 0 3px currentColor);
}
@keyframes orbit {
  to {
    stroke-dashoffset: -114;
  }
}
@keyframes breath {
  50% {
    opacity: 0.4;
  }
}
/* 只有刷新后新进入的批号才在连线移动。静止的线路表示工序顺序。 */
.parcel {
  offset-rotate: 0deg;
  pointer-events: none;
  animation: handoff 2.8s ease-in-out both;
}
.parcel rect {
  fill: var(--f-panel);
  stroke: var(--f-cyan);
  stroke-width: 1.4;
}
.parcel text {
  font-size: 13px;
  fill: var(--f-cyan);
  font-weight: 700;
}
.arrival .plate {
  animation: glow 1.3s 1.7s ease-out;
}
@keyframes handoff {
  0% {
    offset-distance: 0%;
    opacity: 0;
  }
  10% {
    opacity: 1;
  }
  70%,
  90% {
    offset-distance: 100%;
    opacity: 1;
  }
  100% {
    offset-distance: 100%;
    opacity: 0;
  }
}
@keyframes glow {
  from {
    stroke-width: 3px;
    fill: color-mix(in srgb, var(--tone) 38%, var(--f-panel));
  }
}
@media (prefers-reduced-motion: reduce) {
  .running .lamp,
  .running .halo,
  .arrival .plate,
  .parcel {
    animation: none;
  }
  .parcel {
    display: none;
  }
}
.workshops {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0.9em;
  height: 100%;
  box-sizing: border-box;
  padding: 0.55em;
}
.workshop {
  display: grid;
  grid-template-rows: auto minmax(0, 1fr);
  min-height: 0;
  gap: 0.5em;
}
.heading,
.row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 0.45em;
}
.heading {
  padding: 0.5em 0.7em;
  border-left: 3px solid var(--tone);
  background: color-mix(in srgb, var(--tone) 10%, var(--f-panel));
  color: var(--tone);
}
.heading strong {
  font-size: 1.08em;
}
.jobs {
  display: flex;
  flex-direction: column;
  gap: 0.45em;
  overflow: auto;
  scrollbar-width: thin;
}
.jobs p {
  color: var(--f-muted);
  text-align: center;
}
.jobs .job {
  display: grid;
  gap: 0.35em;
  text-align: left;
  cursor: pointer;
  padding: 0.65em 0.75em;
  width: 100%;
  height: auto;
  border: 1px solid var(--f-edge);
  border-radius: 0.65em;
  background: var(--f-panel);
  color: var(--f-ink);
  white-space: normal;
  font: inherit;
  overflow-wrap: anywhere;
}
.job:hover,
.job:focus-visible {
  border-color: var(--tone);
}
.here {
  color: var(--tone);
  font-size: 1.15em;
}
.job b,
.job small {
  min-width: 0;
}
.job small,
.heading span {
  font-size: 0.95em;
  color: var(--f-muted);
}
.warn,
.pending {
  flex: none;
  font-size: 0.9em;
}
.warn {
  color: var(--f-red);
}
.pending {
  color: var(--f-gold);
}
@media (max-width: 600px) {
  .workshops {
    grid-template-columns: 1fr;
    height: auto;
  }
  .jobs {
    max-height: 21em;
  }
}
</style>
