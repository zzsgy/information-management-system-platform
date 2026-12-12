<script setup lang="ts">
import { computed, ref, watch } from "vue";
import type { BoardInsights, ProductionBatch } from "./productionApi";
import { boardDay, dailyStats, stageStats } from "./productionBoardStats";

const props = defineProps<{
  /** 与大屏范围一致的全部批次，包含已入库批次。 */
  batches: ProductionBatch[];
  /** 履历不可用时保留状态分布，不将失败当成零产出。 */
  insights: BoardInsights | null;
  /** 主屏当前选中的筛选键。 */
  selected: string;
  /** 主屏时间，毫秒。 */
  now: number;
  /** 进入分析视图时优先显示当前节点停留时长。 */
  analysis: boolean;
}>();
/** 点击图形后交给主屏筛选批次，重复点击的清除规则也由主屏负责。 */
const emit = defineEmits<{
  pick: [key: string, label: string, ids: string[]];
}>();

const dwell = ref(props.analysis);
const range = ref<7 | 30>(7);
const activeStage = ref("");
const activeDay = ref("");
watch(
  () => props.analysis,
  (value) => {
    dwell.value = value;
  },
);
watch(dwell, () => {
  activeDay.value = "";
});

// 各阶段份额按真实批数计算，分隔缝最多占本段的五分之一，保留小份额。
const stages = computed(() =>
  stageStats(props.batches, props.insights?.entered ?? [], props.now),
);
const total = computed(() =>
  stages.value.reduce((sum, s) => sum + s.ids.length, 0),
);
const ring = computed(() => {
  let start = 0;
  return stages.value.map((stage) => {
    const share = (stage.ids.length * 100) / (total.value || 1);
    const gap = share === 100 ? 0 : Math.min(0.95, share * 0.2);
    const offset = -(start + gap / 2);
    start += share;
    return { ...stage, share, arc: share - gap + " 100", offset };
  });
});
const highlighted = computed(() =>
  ring.value.find(
    (s) => s.ids.length && s.key === (activeStage.value || props.selected),
  ),
);
const longest = computed(() =>
  Math.max(1, ...stages.value.map((s) => s.mean ?? 0)),
);

/** 小于 1 分钟保留提示，避免短时停留显示零小时。 */
function duration(ms: number | null) {
  if (ms === null) return "—";
  if (ms < 60_000) return "<1 分钟";
  if (ms < 3_600_000) return Math.floor(ms / 60_000) + " 分";
  return Number((ms / 3_600_000).toFixed(1)) + " 小时";
}

// 双线共用纵轴，上海日期变化时才重算窗口；当前日计入今天已发生的记录。
const today = computed(() => boardDay(props.now));
const points = computed(() =>
  dailyStats(
    props.batches,
    props.insights?.days ?? [],
    today.value,
    range.value,
  ),
);
const peak = computed(() =>
  Math.max(...points.value.flatMap((p) => [p.started.length, p.stored.length])),
);
const axis = computed(() => Math.max(2, Math.ceil(peak.value / 2) * 2));
const focus = computed(() =>
  points.value.find((p) => p.day === activeDay.value),
);
const series = computed(() =>
  (["started", "stored"] as const).map((key) => ({
    key,
    label: key === "started" ? "投产" : "入库",
    color: key === "started" ? "var(--f-cyan)" : "var(--f-blue)",
    filter: "chart-" + key + "-" + range.value,
    ids: [...new Set(points.value.flatMap((p) => p[key]))],
    // 每日取等宽列的中点，让折线拐点、日期与鼠标热区对齐。
    line: points.value
      .map(
        (p, i) =>
          ((i + 0.5) * 100) / range.value +
          "," +
          (100 - (p[key].length * 100) / axis.value),
      )
      .join(" "),
  })),
);
</script>

<template>
  <div class="board-charts">
    <section class="stats" aria-label="跟踪批次分布">
      <div class="heading">
        <h3>跟踪批次分布</h3>
        <span class="caption">不含已入库</span>
      </div>
      <div class="breakdown">
        <div class="ring">
          <svg viewBox="0 0 120 120" aria-hidden="true">
            <circle cx="60" cy="60" r="58" class="rim" />
            <circle cx="60" cy="60" r="36" class="rim" />
            <circle
              cx="60"
              cy="60"
              r="47"
              stroke-width="12"
              stroke="var(--f-edge)"
            />
            <g transform="rotate(-90 60 60)" @mouseleave="activeStage = ''">
              <template v-for="s in ring" :key="s.key">
                <circle
                  v-if="s.ids.length"
                  cx="60"
                  cy="60"
                  r="47"
                  pathLength="100"
                  class="slice"
                  :class="{
                    emphasized: highlighted?.key === s.key,
                    subdued: highlighted && highlighted.key !== s.key,
                  }"
                  :stroke="s.color"
                  :stroke-dasharray="s.arc"
                  :stroke-dashoffset="s.offset"
                  @mouseenter="activeStage = s.key"
                  @click="emit('pick', s.key, s.label, s.ids)"
                >
                  <title>
                    {{ s.label }} {{ s.ids.length }} 批 ·
                    {{ s.share.toFixed(1) }}%
                  </title>
                </circle>
              </template>
            </g>
          </svg>
          <div class="ring-label">
            <b>{{ highlighted?.ids.length ?? total }}</b>
            <span>{{
              highlighted?.label ?? (total ? "跟踪中" : "暂无批次")
            }}</span>
          </div>
        </div>
        <div class="legend">
          <button
            v-for="s in ring"
            :key="s.key"
            type="button"
            :disabled="!s.ids.length"
            :aria-pressed="selected === s.key"
            :style="{ '--tone': s.color }"
            @mouseenter="activeStage = s.key"
            @mouseleave="activeStage = ''"
            @focus="activeStage = s.key"
            @blur="activeStage = ''"
            @click="emit('pick', s.key, s.label, s.ids)"
          >
            <i></i><span>{{ s.label }}</span
            ><strong>{{ s.ids.length }}</strong>
            <span class="pct">{{
              total
                ? (s.share > 0 && s.share < 1 ? "<1" : Math.round(s.share)) +
                  "%"
                : "—"
            }}</span>
          </button>
        </div>
      </div>
    </section>

    <section class="stats" aria-label="生产趋势与停留分析">
      <div class="heading">
        <div class="tabs">
          <button type="button" :aria-pressed="!dwell" @click="dwell = false">
            投产与入库
          </button>
          <button type="button" :aria-pressed="dwell" @click="dwell = true">
            平均停留
          </button>
        </div>
        <div v-if="!dwell" class="ranges">
          <button
            v-for="n in [7, 30] as const"
            :key="n"
            type="button"
            :aria-pressed="range === n"
            @click="
              range = n;
              activeDay = '';
            "
          >
            {{ n }}天
          </button>
        </div>
        <span v-else class="caption">非超时判定</span>
      </div>
      <div v-if="!insights" class="empty" role="status">
        暂时无法读取生产履历
      </div>
      <template v-else-if="dwell">
        <div v-if="!stages.some((s) => s.measured)" class="empty">
          暂无当前节点进入记录
        </div>
        <div v-else class="dwell">
          <span class="caption">当前节点 · 仅统计有进入记录的批次</span>
          <button
            v-for="s in stages"
            :key="s.key"
            type="button"
            :disabled="!s.ids.length"
            :aria-pressed="selected === s.key"
            :title="
              s.label + ' · ' + s.measured + ' / ' + s.ids.length + ' 批有记录'
            "
            @click="emit('pick', s.key, s.label, s.ids)"
          >
            <span>{{ s.label }}</span>
            <span class="bar"
              ><i
                :style="{
                  width: ((s.mean ?? 0) / longest) * 100 + '%',
                  background: s.color,
                }"
              ></i
            ></span>
            <strong>{{ duration(s.mean) }}</strong>
          </button>
        </div>
      </template>
      <div v-else-if="!peak" class="empty">
        近 {{ range }} 天暂无投产或入库记录
      </div>
      <div v-else class="history">
        <div class="keys">
          <button
            v-for="s in series"
            :key="s.key"
            type="button"
            :aria-pressed="selected === s.filter"
            :style="{ '--tone': s.color }"
            :disabled="!s.ids.length"
            @click="
              emit('pick', s.filter, '近' + range + '天' + s.label, s.ids)
            "
          >
            <i></i>{{ s.label }}
            <b>{{ (focus?.[s.key] ?? s.ids).length }}</b> 批
          </button>
          <span class="caption">{{ focus?.label ?? "近" + range + "天" }}</span>
        </div>
        <div class="plot" @mouseleave="activeDay = ''">
          <div
            v-for="level in [0, 0.5, 1]"
            :key="level"
            class="guide"
            :style="{ bottom: level * 100 + '%' }"
          >
            <span>{{ level * axis }}</span>
          </div>
          <svg
            viewBox="0 0 100 100"
            preserveAspectRatio="none"
            aria-hidden="true"
          >
            <polyline
              v-for="s in series"
              :key="s.key"
              :points="s.line"
              :stroke="s.color"
              vector-effect="non-scaling-stroke"
              :stroke-dasharray="s.key === 'stored' ? '5 3' : undefined"
            />
          </svg>
          <button
            v-for="(p, i) in points"
            :key="p.day"
            type="button"
            class="day-hit"
            :aria-label="
              p.day +
              ' 投产 ' +
              p.started.length +
              ' 批，入库 ' +
              p.stored.length +
              ' 批'
            "
            :aria-pressed="selected === 'chart-day-' + p.day"
            :aria-disabled="!p.ids.length"
            :tabindex="p.ids.length ? 0 : -1"
            @mouseenter="activeDay = p.day"
            @focus="activeDay = p.day"
            @blur="activeDay = ''"
            @click="
              p.ids.length &&
              emit('pick', 'chart-day-' + p.day, p.label + ' 投产或入库', p.ids)
            "
          >
            <span
              v-for="s in series"
              :key="s.key"
              class="marker"
              :class="{ hot: activeDay === p.day || p[s.key].length > 0 }"
              :style="{
                bottom: (p[s.key].length / axis) * 100 + '%',
                color: s.color,
              }"
            ></span>
            <span
              v-if="i === 0 || i === Math.floor(range / 2) || i === range - 1"
              class="date"
              >{{ p.label }}</span
            >
          </button>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.board-charts {
  --qa-tone: #80cd8e;
  display: grid;
  gap: var(--f-gap);
  grid-template-rows: repeat(2, minmax(0, 1fr));
  min-width: 0;
  min-height: 0;
  height: 100%;
  color: var(--f-ink);
  font-variant-numeric: tabular-nums;
  line-height: 1.3;
}
.day .board-charts {
  --qa-tone: #497a27;
}
.stats {
  display: grid;
  grid-template-rows: 2.75em minmax(0, 1fr);
  min-width: 0;
  min-height: 0;
  padding: 0 0.9em 0.55em;
  background: var(--f-panel);
  border: 1px solid var(--f-edge);
  border-radius: var(--f-radius);
}
.heading,
.tabs,
.keys,
.ranges {
  display: flex;
  align-items: center;
}
.heading {
  justify-content: space-between;
  gap: 0.35em;
  white-space: nowrap;
}
.heading h3,
.tabs button {
  font: inherit;
  font-size: 1.06em;
  color: var(--f-ink);
  font-weight: 650;
  margin: 0;
}
.caption,
.date,
.guide span,
.pct {
  color: var(--f-muted);
  font-size: 0.87em;
}
.stats button {
  border: 0;
  box-shadow: none;
  min-width: 0;
  min-height: 0;
  padding: 0;
  margin: 0;
  cursor: pointer;
  background: none;
  color: inherit;
  font: inherit;
  line-height: inherit;
  white-space: nowrap;
  border-radius: 0.32em;
  transition:
    background 0.18s,
    color 0.18s;
}
.stats button:focus-visible {
  outline: 2px solid var(--f-cyan);
  outline-offset: 1px;
}
.stats button:disabled,
.stats button[aria-disabled="true"] {
  cursor: default;
}
.breakdown {
  display: grid;
  grid-template-columns: 44% 1fr;
  min-height: 0;
  gap: 0.6em;
  align-items: stretch;
}
.ring {
  position: relative;
  min-height: 0;
}
.ring svg,
.plot svg {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  fill: none;
  overflow: visible;
}
.rim {
  stroke: var(--f-edge);
  stroke-width: 0.7;
}
.slice {
  stroke-width: 12;
  cursor: pointer;
  transition:
    opacity 0.24s,
    stroke-width 0.24s,
    stroke-dasharray 0.6s,
    stroke-dashoffset 0.6s;
}
.slice.emphasized {
  stroke-width: 15;
}
.slice.subdued {
  opacity: 0.44;
}
.ring-label {
  position: absolute;
  inset: 0;
  display: grid;
  justify-items: center;
  align-content: center;
  pointer-events: none;
}
.ring-label b {
  font-size: 1.86em;
  font-weight: 620;
  line-height: 1.15;
}
.ring-label span {
  font-size: 0.83em;
  color: var(--f-muted);
  margin-top: 0.23em;
}
.legend,
.dwell {
  display: grid;
  grid-template-rows: repeat(5, minmax(0, 1fr));
  min-height: 0;
}
.legend button,
.dwell button {
  display: grid;
  grid-template-columns: 0.6em auto 1fr 2.85em;
  align-items: center;
  text-align: left;
  font-size: 0.94em;
  padding: 0 0.4em;
  gap: 0.5em;
}
.legend button:hover:not(:disabled),
.dwell button:hover:not(:disabled),
.legend button[aria-pressed="true"],
.dwell button[aria-pressed="true"],
.keys button:hover:not(:disabled),
.keys button[aria-pressed="true"] {
  background: color-mix(in srgb, var(--f-cyan) 10%, transparent);
}
.legend i,
.keys i {
  display: block;
  height: 0.6em;
  border-radius: 0.16em;
  background: var(--tone);
}
.legend strong,
.dwell strong,
.legend .pct {
  text-align: right;
}
.legend strong,
.keys b {
  font-weight: 650;
  font-size: 1.1em;
}
.tabs {
  gap: 0.8em;
}
.tabs button {
  position: relative;
  color: var(--f-muted);
  font-weight: 550;
}
.tabs button[aria-pressed="true"] {
  font-weight: 650;
  color: var(--f-ink);
}
.tabs button[aria-pressed="true"]::after {
  content: "";
  position: absolute;
  left: 0;
  right: 0;
  bottom: -0.36em;
  height: 2px;
  background: var(--f-cyan);
  border-radius: 2px;
}
.ranges {
  background: var(--f-bg);
  border: 1px solid var(--f-edge);
  border-radius: 0.5em;
  padding: 0.12em;
}
.ranges button {
  font-size: 0.85em;
  color: var(--f-muted);
  padding: 0.2em 0.55em;
}
.ranges button[aria-pressed="true"] {
  background: color-mix(in srgb, var(--f-cyan) 14%, transparent);
  color: var(--f-cyan);
  font-weight: 650;
}
.dwell {
  grid-template-rows: 1.66em repeat(5, minmax(0, 1fr));
}
.dwell .caption {
  align-self: center;
}
.dwell button {
  grid-template-columns: 4.6em 1fr minmax(5.8em, auto);
  padding: 0;
}
.dwell strong {
  font-weight: 600;
}
.bar {
  background: var(--f-edge);
  overflow: hidden;
  border-radius: 0.5em;
}
.bar i {
  height: 0.55em;
  display: block;
  border-radius: inherit;
  transition: width 0.5s;
}
.history {
  display: grid;
  min-height: 0;
  grid-template-rows: 1.95em minmax(0, 1fr);
}
.keys {
  gap: 0.75em;
  white-space: nowrap;
}
.keys button {
  display: flex;
  align-items: center;
  gap: 0.35em;
  font-size: 0.91em;
  padding: 0.24em;
}
.keys i {
  height: 0.24em;
  width: 1.1em;
}
.keys button:nth-child(2) i {
  background: linear-gradient(
    90deg,
    var(--tone) 43%,
    transparent 43% 60%,
    var(--tone) 60%
  );
}
.keys .caption {
  margin-left: auto;
}
.plot {
  display: flex;
  position: relative;
  margin: 0.92em 1.14em 1.87em 2.25em;
}
.guide {
  position: absolute;
  left: 0;
  right: 0;
  border-top: 1px dashed var(--f-edge);
  pointer-events: none;
}
.guide span {
  position: absolute;
  right: calc(100% + 0.66em);
  transform: translateY(-50%);
}
.plot svg {
  pointer-events: none;
  stroke-width: 2.2;
  stroke-linejoin: round;
}
.plot .day-hit {
  flex: 1;
  position: relative;
  overflow: visible;
}
.day-hit:hover,
.day-hit[aria-pressed="true"] {
  background: color-mix(in srgb, var(--f-cyan) 10%, transparent);
}
.date,
.marker {
  position: absolute;
  left: 50%;
}
.date {
  top: calc(100% + 0.64em);
  transform: translateX(-50%);
}
.marker {
  width: 0.45em;
  height: 0.45em;
  border-radius: 50%;
  background: currentColor;
  transform: translate(-50%, 50%);
  opacity: 0;
  pointer-events: none;
}
.marker.hot {
  opacity: 1;
}
.day-hit:hover .marker,
.day-hit[aria-pressed="true"] .marker {
  box-shadow:
    0 0 0 0.16em var(--f-panel),
    0 0 0 0.24em currentColor;
}
.empty {
  display: grid;
  place-items: center;
  text-align: center;
  font-size: 0.95em;
  color: var(--f-muted);
}
@media (prefers-reduced-motion: reduce) {
  .slice,
  .bar i,
  .stats button {
    transition: none;
  }
}
</style>
