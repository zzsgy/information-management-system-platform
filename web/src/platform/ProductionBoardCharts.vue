<script setup lang="ts">
import { computed, ref, watch } from "vue";
import type { BoardInsights, ProductionBatch } from "./productionApi";
import { boardDay, dailyStats, stageStats } from "./productionBoardStats";

const props = defineProps<{
  /** 环图与趋势使用全厂可见批次，明细筛选不会缩小统计范围。 */
  batches: ProductionBatch[];
  /** 履历不可用时保留状态分布，不将失败当成零产出。 */
  insights: BoardInsights | null;
  /** 明细区域当前选中的筛选键。 */
  selected: string;
  /** 主屏时间，毫秒。 */
  now: number;
  /** 分析场景进入时优先展示停留时长。 */
  analysis: boolean;
  /** 中央分析区与左侧折线图共用统计窗口。 */
  range: 7 | 30;
}>();
const emit = defineEmits<{
  pick: [key: string, label: string];
  range: [days: 7 | 30];
}>();

const dwell = ref(props.analysis);
const activeStage = ref("");
const activeDay = ref("");
watch(
  () => props.analysis,
  (value) => {
    dwell.value = value;
  },
);
watch([dwell, () => props.range], () => {
  activeDay.value = "";
});

const stages = computed(() =>
  stageStats(props.batches, props.insights?.entered ?? [], props.now),
);
const total = computed(() =>
  stages.value.reduce((sum, s) => sum + s.ids.length, 0),
);
// 环图缝隙最多占本段的五分之一，批次很少的阶段依然可见。
const ring = computed(() => {
  let start = 0;
  return stages.value.map((stage) => {
    const share = (stage.ids.length * 100) / (total.value || 1);
    const gap = share === 100 ? 0 : Math.min(1, share / 5);
    const offset = -start - gap / 2;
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

/** 无进入时间的节点不参与均值。小于一分钟时保留提示。 */
function duration(ms: number | null) {
  if (ms === null) return "—";
  if (ms < 60_000) return "<1 分钟";
  const minutes = Math.floor(ms / 60_000);
  if (minutes < 60) return minutes + " 分钟";
  return (
    Math.floor(minutes / 60) +
    " 小时" +
    (minutes % 60 ? " " + (minutes % 60) + " 分" : "")
  );
}

// 投产、入库按上海自然日分组，计时器跳秒时不重算折线。
const today = computed(() => boardDay(props.now));
const days = computed(() =>
  dailyStats(
    props.batches,
    props.insights?.days ?? [],
    today.value,
    props.range,
  ),
);
const current = computed(() =>
  days.value.find((d) => d.day === activeDay.value),
);
const peak = computed(() =>
  Math.max(...days.value.flatMap((d) => [d.started.length, d.stored.length])),
);
const axis = computed(() => {
  const count = peak.value <= 2 || peak.value === 4 ? 2 : 3;
  const unit = Math.max(1, Math.ceil(peak.value / count));
  return {
    max: count * unit,
    lines: Array.from({ length: count + 1 }, (_, i) => (count - i) * unit),
  };
});
// 双线共用纵轴，曲线拐点、日期与每一日的点击区取同一列中心。
const curves = computed(() =>
  (["started", "stored"] as const).map((key) => {
    const points = days.value.map((day, i) => ({
      date: day.day,
      x: (300 * (i + 0.5)) / props.range,
      y: 100 * (1 - day[key].length / axis.value.max),
    }));
    return {
      key,
      points,
      label: key === "started" ? "投产" : "入库",
      color: key === "started" ? "var(--accent)" : "var(--blue)",
      filter: "chart-" + key + "-" + props.range,
      total: new Set(days.value.flatMap((d) => d[key])).size,
      path: points.map((p, i) => (i ? "L" : "M") + p.x + " " + p.y).join(" "),
    };
  }),
);
const dates = computed(() =>
  [0, 1, 2, 3].map((i) => {
    const index = Math.round((i * (props.range - 1)) / 3);
    return {
      label: days.value[index].label,
      x: ((index + 0.5) * 100) / props.range,
    };
  }),
);
</script>

<template>
  <aside class="visuals">
    <section class="panel distribution" aria-label="跟踪批次分布">
      <header class="bar">
        <h2>批次阶段分布</h2>
        <span class="quiet">不含已入库</span>
      </header>
      <div class="ring-box">
        <div class="ring">
          <svg viewBox="0 0 120 120" aria-hidden="true">
            <circle
              cx="60"
              cy="60"
              r="51"
              fill="none"
              stroke="var(--line)"
              stroke-width="11"
            />
            <template v-for="s in ring" :key="s.key">
              <circle
                v-if="s.ids.length"
                cx="60"
                cy="60"
                r="51"
                pathLength="100"
                fill="none"
                :stroke="s.color"
                :stroke-width="highlighted?.key === s.key ? 14 : 11"
                transform="rotate(-90 60 60)"
                :stroke-dasharray="s.arc"
                :stroke-dashoffset="s.offset"
                :opacity="highlighted && highlighted.key !== s.key ? 0.45 : 1"
                @mouseenter="activeStage = s.key"
                @mouseleave="activeStage = ''"
                @click="emit('pick', s.key, s.label)"
              >
                <title>
                  {{ s.label }} {{ s.ids.length }} 批 ·
                  {{ s.share.toFixed(1) }}%
                </title>
              </circle>
            </template>
          </svg>
          <span>
            <b>{{ highlighted?.ids.length ?? total }}</b>
            {{ highlighted?.label ?? (total ? "跟踪中" : "暂无批次") }}
          </span>
        </div>
        <div class="legend">
          <button
            v-for="s in ring"
            :key="s.key"
            :disabled="!s.ids.length"
            :aria-pressed="selected === s.key"
            @mouseenter="activeStage = s.key"
            @mouseleave="activeStage = ''"
            @focus="activeStage = s.key"
            @blur="activeStage = ''"
            @click="emit('pick', s.key, s.label)"
          >
            <i :style="{ background: s.color }"></i>{{ s.label
            }}<b>{{ s.ids.length }}</b>
            <span>{{
              total
                ? (s.share > 0 && s.share < 1 ? "<1" : Math.round(s.share)) +
                  "%"
                : "—"
            }}</span>
          </button>
        </div>
      </div>
    </section>
    <section class="panel trends" aria-label="生产趋势与停留分析">
      <div class="tr-head">
        <div class="tr-tabs">
          <button :aria-pressed="!dwell" @click="dwell = false">
            投产与入库
          </button>
          <button :aria-pressed="dwell" @click="dwell = true">平均停留</button>
        </div>
        <span v-if="dwell" class="tr-note">按当前工序</span>
        <div v-else class="tr-pick">
          <button
            v-for="n in [7, 30] as const"
            :key="n"
            :aria-pressed="range === n"
            @click="emit('range', n)"
          >
            {{ n }}天
          </button>
        </div>
      </div>
      <div v-if="!insights" class="tr-none" role="status">
        暂时无法读取生产履历
      </div>
      <div v-else-if="dwell && !stages.some((s) => s.measured)" class="tr-none">
        暂无当前节点进入记录
      </div>
      <div v-else-if="dwell" class="tr-bars">
        <button
          v-for="s in stages"
          :key="s.key"
          :disabled="!s.ids.length"
          :aria-pressed="selected === s.key"
          :title="
            s.label +
            ' · ' +
            s.measured +
            ' / ' +
            s.ids.length +
            ' 批有记录，停留时间不代表超时'
          "
          @click="emit('pick', s.key, s.label)"
        >
          <span>{{ s.label }}</span>
          <span class="tr-track"
            ><i
              :style="{ transform: 'scaleX(' + (s.mean ?? 0) / longest + ')' }"
            ></i
          ></span>
          <strong>{{ duration(s.mean) }}</strong>
        </button>
      </div>
      <div v-else-if="!peak" class="tr-none">
        近 {{ range }} 天暂无投产或入库记录
      </div>
      <template v-else>
        <div class="tr-keys">
          <button
            v-for="s in curves"
            :key="s.key"
            :style="{ '--ink': s.color }"
            :class="s.key"
            :aria-pressed="selected === s.filter"
            :disabled="!s.total"
            :title="'查看近' + range + '天' + s.label + '批次'"
            @click="emit('pick', s.filter, '近' + range + '天' + s.label)"
          >
            <i></i>{{ s.label
            }}<strong>{{ current ? current[s.key].length : s.total }}</strong
            >批
          </button>
          <span>{{ current?.label ?? "合计" }}</span>
        </div>
        <div class="tr-plot">
          <div class="tr-grid">
            <div v-for="n in axis.lines" :key="n">
              <span>{{ n }}</span>
            </div>
          </div>
          <svg
            viewBox="0 0 300 100"
            preserveAspectRatio="none"
            aria-hidden="true"
          >
            <defs>
              <linearGradient
                id="tr-started-shade"
                gradientUnits="userSpaceOnUse"
                x1="0"
                y1="0"
                x2="0"
                y2="100"
              >
                <stop stop-color="var(--accent)" stop-opacity=".22" />
                <stop
                  offset="1"
                  stop-color="var(--accent)"
                  stop-opacity=".01"
                />
              </linearGradient>
            </defs>
            <path
              :d="curves[0].path + 'V100H' + curves[0].points[0].x + 'Z'"
              fill="url(#tr-started-shade)"
            />
            <path
              v-for="s in curves"
              :key="s.key"
              :d="s.path"
              fill="none"
              :stroke="s.color"
              :stroke-width="s.key === 'started' ? 2.3 : 1.8"
              :stroke-dasharray="s.key === 'stored' ? '5 5' : undefined"
              stroke-linejoin="round"
              stroke-linecap="round"
              vector-effect="non-scaling-stroke"
            />
          </svg>
          <div
            v-for="s in curves"
            :key="s.key"
            class="tr-points"
            :style="{ '--ink': s.color }"
          >
            <i
              v-for="p in s.points"
              :key="p.date"
              v-show="
                range === 7 || activeDay === p.date || (p.y < 100 && !activeDay)
              "
              :class="{ traced: activeDay === p.date }"
              :style="{ left: p.x / 3 + '%', top: p.y + '%' }"
            ></i>
          </div>
          <div class="tr-hit" @pointerleave="activeDay = ''">
            <button
              v-for="d in days"
              :key="d.day"
              :class="{ traced: activeDay === d.day }"
              :aria-label="
                d.day +
                ' 投产 ' +
                d.started.length +
                ' 批，入库 ' +
                d.stored.length +
                ' 批'
              "
              :aria-pressed="selected === 'chart-day-' + d.day"
              :aria-disabled="!d.ids.length"
              :tabindex="d.ids.length ? 0 : -1"
              @pointerenter="activeDay = d.day"
              @focus="activeDay = d.day"
              @blur="activeDay = ''"
              @click="
                d.ids.length &&
                emit('pick', 'chart-day-' + d.day, d.label + ' 投产或入库')
              "
            ></button>
          </div>
          <div class="tr-dates">
            <span
              v-for="d in dates"
              :key="d.label"
              :style="{ '--tick': d.x + '%' }"
              >{{ d.label }}</span
            >
          </div>
        </div>
      </template>
    </section>
  </aside>
</template>
<style scoped>
.visuals {
  --f-blue: var(--prep);
  --f-cyan: var(--accent);
  --f-violet: var(--blue);
  --f-gold: var(--inspect);
  --qa-tone: var(--qa);
}
.tr-keys button[aria-pressed="true"],
.tr-bars button[aria-pressed="true"] {
  color: var(--accent);
}
.tr-hit button[aria-pressed="true"] {
  background: color-mix(in srgb, var(--accent) 12%, transparent);
}
.tr-hit button[aria-disabled="true"] {
  cursor: default;
}
.trends {
  display: flex;
  flex-direction: column;
  min-height: 0;
  min-width: 0;
  padding: 0.85rem 1rem 1rem;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.tr-head,
.tr-tabs,
.tr-pick,
.tr-keys,
.tr-keys button {
  display: flex;
  align-items: center;
}
.tr-head {
  justify-content: space-between;
  min-height: 1.75rem;
}
.tr-tabs {
  gap: 0.8rem;
}
.tr-tabs button {
  position: relative;
  line-height: 1.75rem;
  font-size: 1rem;
  color: var(--sub);
  font-weight: 500;
}
.tr-tabs button[aria-pressed="true"] {
  color: var(--text);
  font-weight: 600;
}
.tr-tabs button[aria-pressed="true"]::after {
  content: "";
  position: absolute;
  height: 2px;
  background: var(--accent);
  bottom: -0.18rem;
  inset-inline: 0;
}
.tr-pick {
  padding: 2px;
  background: var(--raised);
  border-radius: 7px;
}
.tr-pick button,
.tr-note {
  font-size: max(0.83rem, 11px);
  color: var(--sub);
}
.tr-pick button {
  padding: 0 0.38rem;
  line-height: 1.45rem;
  border-radius: 5px;
}
.tr-pick button[aria-pressed="true"] {
  color: var(--accent);
  background: color-mix(in srgb, var(--accent) 12%, transparent);
  font-weight: 600;
}
.tr-keys {
  margin: 0.82rem 0 1rem;
  gap: 0.86rem;
  color: var(--sub);
  font-size: max(0.85rem, 11px);
}
.tr-keys button {
  gap: 0.24rem;
  font-size: inherit;
  color: inherit;
}
.tr-keys i {
  width: 1rem;
  border-top: 2px solid var(--ink);
  margin-right: 0.1rem;
}
.tr-keys .stored i {
  border-top-style: dashed;
}
.tr-keys strong {
  font-size: 1.07rem;
  font-weight: 600;
  color: var(--text);
}
.tr-keys > span {
  margin-left: auto;
  color: var(--muted);
}
.tr-plot {
  flex: 1;
  position: relative;
  min-height: 0;
  margin: 0 0 1.46rem 1.5rem;
  font-size: max(0.8rem, 11px);
  color: var(--muted);
}
.tr-plot svg,
.tr-grid,
.tr-hit,
.tr-points {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  overflow: visible;
}
.tr-grid {
  display: flex;
  justify-content: space-between;
  flex-direction: column;
}
.tr-grid div {
  height: 0;
  box-sizing: content-box;
  border-top: 1px dashed var(--line);
}
.tr-grid div:last-child {
  border-top-style: solid;
}
.tr-grid span {
  display: block;
  width: 1.25rem;
  transform: translate(-1.7rem, -50%);
  line-height: 1;
  text-align: right;
}
.tr-dates {
  position: absolute;
  top: 100%;
  inset-inline: 0;
  padding-top: 0.5rem;
  line-height: 1.2;
}
.tr-dates span {
  position: absolute;
  left: var(--tick);
  transform: translateX(-50%);
}
.tr-dates span:first-child {
  left: 0;
  transform: none;
}
.tr-dates span:last-child {
  left: auto;
  right: 0;
  transform: none;
}
.tr-points {
  pointer-events: none;
  z-index: 1;
}
.tr-points i {
  width: 0.48rem;
  height: 0.48rem;
  background: var(--ink);
  border: 1px solid var(--panel);
  border-radius: 50%;
  position: absolute;
  transform: translate(-50%, -50%);
}
.tr-points i.traced {
  width: 0.68rem;
  height: 0.68rem;
}
.tr-hit {
  display: flex;
}
.tr-hit button {
  flex: 1;
  position: relative;
  min-width: 0;
  height: 100%;
}
.tr-hit .traced::before {
  content: "";
  position: absolute;
  top: 0;
  bottom: 0;
  left: 50%;
  border-left: 1px dashed var(--muted);
}
.tr-bars {
  display: grid;
  grid-template-rows: repeat(5, 1fr);
  flex: 1;
  min-height: 0;
  margin-top: 0.7rem;
}
.tr-bars button {
  display: grid;
  grid-template-columns: 5.3em 1fr 6.7em;
  align-items: center;
  gap: 0.6em;
  text-align: left;
  color: var(--sub);
  font-size: max(0.85rem, 11px);
}
.tr-bars strong {
  font-weight: 500;
  color: var(--text);
  text-align: right;
}
.tr-track,
.tr-track i {
  display: block;
  height: 0.46rem;
  background: var(--line);
  border-radius: 2px;
  overflow: hidden;
}
.tr-track i {
  background: var(--accent);
  transform-origin: left;
}
.tr-none {
  margin: auto;
  white-space: normal;
  text-align: center;
  color: var(--sub);
}
.trends button:hover:not(:disabled) {
  color: var(--accent);
}
@media (prefers-reduced-motion: no-preference) {
  .tr-track i {
    transition: transform 320ms cubic-bezier(0.22, 1, 0.36, 1);
  }
}
</style>
