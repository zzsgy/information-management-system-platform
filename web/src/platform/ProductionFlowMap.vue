<script setup lang="ts">
import { computed, ref, watch } from "vue";
import type {
  BoardInsights,
  ProductionAlarm,
  ProductionBatch,
  ProductionRoute,
} from "./productionApi";
import {
  flowChanges,
  matchesFlowNode,
  partialHandover,
} from "./productionFlow";
import {
  boardScenes,
  displayEquipment,
  routeBatches,
  timeInStep,
  type BoardScene,
} from "./productionBoardView";
import { boardDay, dailyStats } from "./productionBoardStats";
import { batchAlarmLabel, isCurrentAlarm } from "./productionBoardAlarms";
import EquipmentArt from "./ProductionEquipmentArt.vue";
import Icon from "./ProductionBoardIcon.vue";

/** 地图使用全厂快照，底部表格的筛选不改变各路线、岗位的总数。 */
const props = defineProps<{
  batches: ProductionBatch[];
  routes: ProductionRoute[];
  scene: BoardScene;
  selected: string;
  byBatch: Map<string, ProductionAlarm[]>;
  insights: BoardInsights | null;
  now: number;
  range: 7 | 30;
}>();
const emit = defineEmits<{
  pick: [key: string, label: string];
  open: [id: string];
  scene: [key: BoardScene];
  route: [code: string, name: string];
}>();
const front = [
  ["instruction", "生产指令", "doc"],
  ["prepare", "仓库备料", "store"],
  ["pick", "生产领料", "cart"],
];
const end = [
  ["pack", "B15 分装"],
  ["quarantine", "仓库待检"],
  ["qc", "QC 全检"],
  ["release", "QA 放行"],
  ["stored", "正式入库"],
];
// 各产品的执行版本可增减工序，工序名称和下一步均取本批路线。
const lines = [
  { code: "B33_WHITE_V1", shop: "B33", name: "白球", kind: "white" },
  { code: "B33_FINISHED_V1", shop: "B33", name: "成品", kind: "finished" },
  { code: "B15_AFFINITY_V1", shop: "B15", name: "亲和产品", kind: "affinity" },
  { code: "B15_HAP_V1", shop: "B15", name: "羟基磷灰石", kind: "hap" },
] as const;
const heading = {
  all: "生产动态流转",
  B33: "B33 车间进度",
  B15: "B15 车间进度",
  quality: "质量与放行",
  analysis: "生产分析",
};
const routes = computed(
  () => new Map(props.routes.map((r) => [r.code, r.nodes])),
);
function nextStep(batch: ProductionBatch) {
  const steps = routes.value.get(batch.executionRoute || batch.routeCode);
  const index = steps?.findIndex((n) => n.key === batch.nodeKey) ?? -1;
  return index < 0 ? undefined : steps?.[index + 1]?.name;
}
/** 提示标签只缩短公共节点，生产段始终保留该批工序名。 */
function stageName(b: ProductionBatch) {
  switch (b.nodeKey) {
    case "quarantine":
      return "待检区接收";
    case "qc":
      return "QC 全检";
    case "fill":
      return b.nodeName.replace("浆料分装及贴签", "浆料分装");
    case "pick":
      return b.pickingState === "CHECKED" ? "待投产" : b.nodeName;
    default:
      return b.nodeName;
  }
}
function compactNo(b: ProductionBatch) {
  return b.isSample ? b.batchNo.replace(/^试用-/, "") : b.batchNo;
}

// 历史工序仍未恢复的报警只标记批次，不能标红转序后的新设备。
function currentEquipmentAlert(b: ProductionBatch) {
  return props.byBatch.get(b.id)?.some((a) => isCurrentAlarm(b, a));
}
function status(b: ProductionBatch) {
  const alarm = props.byBatch.get(b.id)?.[0];
  return [
    b.openIssues?.length ? "异常待办" : "",
    alarm ? batchAlarmLabel(b, alarm) : "",
  ]
    .filter(Boolean)
    .join(" · ");
}
const workshops = computed(() => {
  const affected = new Set(props.byBatch.keys());
  return ["B33", "B15"]
    .filter((shop) => props.scene === "all" || shop === props.scene)
    .map((shop) => {
      const groups = lines
        .filter((g) => g.shop === shop)
        .map((g) => {
          const items = routeBatches(props.batches, g.code, affected);
          return {
            ...g,
            items,
            prod: items.filter((b) => b.stage === "prod").length,
          };
        });
      return { shop, groups, prod: groups.reduce((n, g) => n + g.prod, 0) };
    });
});
/** 岗位数量与下方筛选共用同一规则，分次领用在仓库待交和生产已收同时可见。 */
function stations(nodes: string[][]) {
  return nodes.map(([key, label, icon]) => {
    const items = props.batches.filter((b) => matchesFlowNode(b, key));
    return {
      key,
      label,
      icon,
      items,
      issue: items.some((b) => b.openIssues?.length),
      alarm: items.some((b) => props.byBatch.has(b.id)),
    };
  });
}
const upstream = computed(() => stations(front));
const downstream = computed(() => stations(end));
const quality = computed(() =>
  downstream.value.filter((n) =>
    ["quarantine", "qc", "release"].includes(n.key),
  ),
);
const partials = computed(() => props.batches.filter(partialHandover));
// 同时存在备料中或已签字的其他批次时，用环节名概括总数，分次状态在交接行单列。
function stationLabel(n: (typeof upstream.value)[number]) {
  if (partials.value.length && n.items.length === partials.value.length) {
    if (n.key === "prepare") return "仓库待交";
    if (n.key === "pick") return "生产已收";
  }
  return n.label;
}
const handover = computed(() => {
  const batch = partials.value[0];
  if (!batch) return null;
  // 多项物料分别核对各自数量，不把千克、升和件数合并。
  const materials = batch.materials || [];
  return {
    batch,
    material: materials.length === 1 ? materials[0] : null,
    remaining: materials.filter((m) => m.remaining > 0).length,
    received: materials.filter((m) => m.received > 0).length,
  };
});
const entered = computed(
  () => new Map(props.insights?.entered.map((e) => [e.batchId, e.at])),
);
/** 停留时间含正常工艺耗时，未记录进入时间的批次不参与排序。 */
const longest = computed(() =>
  props.batches
    .filter((b) => b.stage !== "stored" && entered.value.has(b.id))
    .sort(
      (a, b) =>
        Date.parse(entered.value.get(a.id)!) -
        Date.parse(entered.value.get(b.id)!),
    )
    .slice(0, 8),
);
const totals = computed(() => {
  const days = dailyStats(
    props.batches,
    props.insights?.days || [],
    boardDay(props.now),
    props.range,
  );
  return (["started", "stored"] as const).map((key) => ({
    key: "chart-" + key + "-" + props.range,
    label: "近 " + props.range + " 天" + (key === "started" ? "投产" : "入库"),
    count: days.reduce((n, d) => n + d[key].length, 0),
  }));
});

/** 仅标出两次全厂快照间同批号的实际转序。离开总览立即清理动画，巡览返回不重播。 */
const moves = ref<ReturnType<typeof flowChanges>>([]);
watch(
  () =>
    props.scene === "all"
      ? props.batches.map(
          ({ id, stage, nodeKey, nodeName, batchNo, routeCode }) => ({
            id,
            stage,
            nodeKey,
            nodeName,
            batchNo,
            routeCode,
          }),
        )
      : [],
  (next, previous, onCleanup) => {
    moves.value = flowChanges(previous, next);
    if (!moves.value.length) return;
    const clear = setTimeout(() => (moves.value = []), 3500);
    onCleanup(() => clearTimeout(clear));
  },
);
const movingTo = (key: string) => moves.value.some((m) => m.to === key);
</script>

<template>
  <section class="panel mainflow">
    <header class="bar">
      <h2>{{ heading[scene] }}</h2>
      <div class="segments">
        <button
          v-for="s in boardScenes"
          :key="s.key"
          @click="emit('scene', s.key)"
          :aria-pressed="s.key === scene"
        >
          {{ s.label }}
        </button>
      </div>
    </header>
    <div
      class="map"
      v-if="scene === 'all'"
      aria-label="生产主线，按节点查看批次"
    >
      <div class="ends entry">
        <template v-for="(n, i) in upstream" :key="n.key">
          <Icon v-if="i" name="arr" :class="{ passing: movingTo(n.key) }" />
          <button
            :class="{ chosen: selected === n.key, moving: movingTo(n.key) }"
            :aria-pressed="selected === n.key"
            :title="
              handover && n.key !== 'instruction'
                ? n.label + '含分次交接 ' + partials.length + ' 批'
                : n.label
            "
            @click="emit('pick', n.key, n.label)"
          >
            <Icon :name="n.icon" />{{ stationLabel(n) }}
            <b
              :class="{
                red: n.alarm,
                orange: !n.alarm && (n.issue || (handover && i === 1)),
              }"
              >{{ n.items.length }}</b
            >
          </button>
        </template>
      </div>
      <div class="rail" :class="{ split: handover }">
        <svg
          viewBox="0 0 1000 40"
          preserveAspectRatio="none"
          aria-hidden="true"
        >
          <path
            d="M845 0 V7 Q845 12 839 12 H256 Q250 12 250 18 V39 M750 12 V39"
          />
          <path d="m245 31 5 7 5-7m490 0 5 7 5-7" />
        </svg>
        <button
          v-if="handover"
          @click="emit('open', handover.batch.id)"
          class="handover"
          :class="{ flash: movingTo('pick') }"
          :title="
            handover.batch.batchNo +
            ' · ' +
            (handover.material?.name || '查看分项交接')
          "
        >
          <strong>{{ handover.batch.batchNo }}</strong>
          <template v-if="handover.material">
            <span
              >仓库待交 {{ handover.material.remaining }}
              {{ handover.material.unit }}</span
            >
            <i
              ><i
                :style="{
                  transform:
                    'scaleX(' +
                    handover.material.received / handover.material.planned +
                    ')',
                }"
              ></i
            ></i>
            <span
              >生产已收 {{ handover.material.received }}
              {{ handover.material.unit }}</span
            >
          </template>
          <template v-else
            ><span>仓库待交 {{ handover.remaining }} 项</span
            ><span>生产已收 {{ handover.received }} 项</span></template
          >
        </button>
        <button
          v-if="partials.length > 1"
          class="more"
          @click="emit('pick', 'partial', '分次领料')"
        >
          共 {{ partials.length }} 批 <Icon name="next" />
        </button>
      </div>
      <div class="branches">
        <div class="branch" v-for="w in workshops" :key="w.shop">
          <header>
            <b>{{ w.shop }} 车间</b
            ><span>{{ w.prod ? "在产 " + w.prod + " 批" : "暂无在产" }}</span>
          </header>
          <article
            v-for="g in w.groups"
            :key="g.code"
            :class="{
              live: g.prod,
              moving: movingTo(g.code),
              chosen: selected === g.code || selected === 'route:' + g.code,
            }"
          >
            <button
              class="art"
              :title="'筛选' + g.name + '在产批次 · ' + g.prod + ' 批'"
              :aria-label="g.name + '在产 ' + g.prod + ' 批'"
              :aria-pressed="selected === g.code"
              @click="emit('pick', g.code, g.shop + ' ' + g.name + '在产')"
            >
              <EquipmentArt :kind="g.kind" />
            </button>
            <div class="info">
              <button class="lineHead" @click="emit('route', g.code, g.name)">
                <b>{{ g.name }}</b
                ><span>{{ g.items.length }} 批跟踪中 <Icon name="next" /></span>
              </button>
              <button
                class="batch"
                v-for="b in g.items.slice(0, 2)"
                :key="b.id"
                @click="emit('open', b.id)"
                :class="{ changed: moves.some((m) => m.batch.id === b.id) }"
                :title="
                  [
                    b.productName,
                    b.batchNo,
                    b.nodeName,
                    b.location,
                    b.equipment,
                    status(b),
                  ]
                    .filter(Boolean)
                    .join(' · ')
                "
              >
                <strong :class="{ long: compactNo(b).length >= 9 }">
                  <i
                    :class="
                      b.openIssues?.length
                        ? 'orange'
                        : byBatch.has(b.id)
                          ? 'red'
                          : b.stage === 'prod'
                            ? 'accent'
                            : ''
                    "
                  ></i>
                  <small v-if="b.isSample">试</small>
                  <!-- 批号过长时仍保留末四位，避免相同前缀的批次被截成同一个编号。 -->
                  <span class="number"
                    ><span>{{ compactNo(b).slice(0, -4) }}</span
                    >{{ compactNo(b).slice(-4) }}</span
                  >
                </strong>
                <span :class="{ accent: b.stage === 'prod' }">{{
                  stageName(b)
                }}</span>
                <em :class="{ red: currentEquipmentAlert(b) }">{{
                  displayEquipment(b.equipment)
                }}</em>
              </button>
              <span v-if="!g.items.length" class="quiet">暂无跟踪批次</span>
            </div>
          </article>
        </div>
      </div>
      <div class="rail lower">
        <svg
          viewBox="0 0 1000 40"
          preserveAspectRatio="none"
          aria-hidden="true"
        >
          <path d="M250 0v20 M750 0v15q0 5-5 5H95q-5 0-5 5v14m-5-8 5 7 5-7" />
        </svg>
        <span v-if="!moves.length" class="mergeNote">统一转入 B15 分装间</span>
        <button
          v-else
          class="flight"
          :key="moves[0].batch.id + moves[0].batch.nodeKey"
          @click="emit('open', moves[0].batch.id)"
        >
          {{ moves[0].batch.batchNo }} → {{ moves[0].batch.nodeName }}
          {{ moves.length > 1 ? " · 共 " + moves.length + " 批转序" : "" }}
        </button>
      </div>
      <div class="ends exit">
        <template v-for="(n, i) in downstream" :key="n.key">
          <Icon v-if="i" name="arr" :class="{ passing: movingTo(n.key) }" />
          <button
            @click="emit('pick', n.key, n.label)"
            :aria-pressed="selected === n.key"
            :class="{ chosen: selected === n.key, moving: movingTo(n.key) }"
          >
            {{ n.label }}
            <b :class="{ red: n.alarm, orange: n.issue && !n.alarm }">{{
              n.items.length
            }}</b>
          </button>
        </template>
      </div>
    </div>
    <div
      class="alt sceneShop scroll"
      v-else-if="scene === 'B33' || scene === 'B15'"
    >
      <div class="linecol" v-for="g in workshops[0].groups" :key="g.code">
        <button class="lineHead" @click="emit('route', g.code, g.name)">
          <b>{{ g.name }}</b
          ><span>跟踪中 {{ g.items.length }} 批 <Icon name="next" /></span>
        </button>
        <button
          v-for="b in g.items"
          :key="b.id"
          @click="emit('open', b.id)"
          class="rec"
        >
          <div>
            <b>{{ b.batchNo }}</b
            ><span
              :class="
                byBatch.has(b.id)
                  ? 'red'
                  : b.openIssues?.length
                    ? 'orange'
                    : 'quiet'
              "
              >{{ status(b) || timeInStep(entered.get(b.id), now) }}</span
            >
          </div>
          <div>{{ b.productName }}</div>
          <div>
            <strong>{{ b.nodeName }}</strong
            ><span>{{ b.equipment || "—" }} · {{ b.location }}</span>
          </div>
          <div class="quiet">下一节点　{{ nextStep(b) || "—" }}</div>
        </button>
        <p class="quiet" v-if="!g.items.length">当前没有跟踪中的批次</p>
      </div>
    </div>
    <div class="alt quality scroll" v-else-if="scene === 'quality'">
      <div class="linecol" v-for="n in quality" :key="n.key">
        <button class="lineHead" @click="emit('pick', n.key, n.label)">
          <b>{{ n.key === "release" ? "QA 放行登记" : n.label }}</b
          ><span>{{ n.items.length }} 批 <Icon name="next" /></span>
        </button>
        <button
          class="rec"
          v-for="b in n.items"
          :key="b.id"
          @click="emit('open', b.id)"
        >
          <b>{{ b.batchNo }}</b>
          <div class="quiet">{{ b.productName }}</div>
          <div :class="{ red: b.qcResult?.includes('不合格') }">
            {{ b.qcResult || "暂无全检结论" }}
          </div>
          <div class="quiet">停留 {{ timeInStep(entered.get(b.id), now) }}</div>
        </button>
        <p class="quiet" v-if="!n.items.length">暂无批次</p>
      </div>
    </div>
    <div class="alt analysis scroll" v-else-if="insights">
      <div class="sums">
        <button
          v-for="item in totals"
          :key="item.key"
          @click="emit('pick', item.key, item.label)"
        >
          {{ item.label }} <b>{{ item.count }} 批</b><Icon name="next" />
        </button>
      </div>
      <h3>
        当前工序停留较长的批次 <small class="quiet">含正常工艺用时</small>
      </h3>
      <button
        v-for="b in longest"
        :key="b.id"
        class="rank"
        @click="emit('open', b.id)"
      >
        <b>{{ b.batchNo }}</b
        ><span>{{ b.productName }}</span
        ><span>{{ b.nodeName }} · {{ b.location }}</span
        ><b>{{ timeInStep(entered.get(b.id), now) }}</b>
      </button>
      <p class="quiet" v-if="!longest.length">暂无在途批次的工序时间记录</p>
    </div>
    <p v-else class="quiet">生产统计暂不可用</p>
  </section>
</template>
<style scoped>
.mainflow {
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  padding: 0 var(--p) var(--p);
}
.bar {
  height: 3.5rem;
  flex: none;
}
.map {
  display: grid;
  flex: 1;
  min-height: 0;
  grid-template-rows: 2.6rem 9% minmax(0, 1fr) 8% 2.75rem;
  position: relative;
}
.ends {
  display: flex;
  gap: 0.42rem;
  align-items: center;
}
.ends > svg {
  color: var(--muted);
  width: 1.1rem;
}
.ends button {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 0.65rem;
  background: var(--raised);
  border: 1px solid var(--line);
  border-radius: 0.5rem;
  font-size: 1.02rem;
  height: 100%;
  white-space: nowrap;
  color: var(--sub);
}
.ends button :deep(svg) {
  color: var(--muted);
}
.ends b {
  font-size: 1.36rem;
  font-weight: 600;
  color: var(--text);
}
.ends button:hover,
.ends button.chosen,
article.chosen {
  border-color: var(--accent);
  background: var(--soft);
}
.rail {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
}
.rail > svg {
  height: 100%;
  width: 100%;
  position: absolute;
  top: 0;
  left: 0;
  fill: none;
  stroke: var(--wire);
  stroke-width: 1.5px;
}
.rail > svg path {
  vector-effect: non-scaling-stroke;
}
.rail span.mergeNote {
  position: relative;
  padding-inline: 0.75rem;
  font-size: 0.86rem;
  color: var(--sub);
  background: var(--panel);
}
.handover,
.flight {
  position: relative;
  display: flex;
  font-size: 0.92rem;
  gap: 0.72rem;
  align-items: center;
  background: var(--panel);
  padding: 0 0.75rem;
  color: var(--orange);
  font-weight: 500;
  white-space: nowrap;
  z-index: 1;
  line-height: 1.4;
}
.handover > i {
  display: block;
  width: 5rem;
  height: 5px;
  border-radius: 6px;
  background: var(--line);
  overflow: hidden;
}
.handover > i > i {
  display: block;
  height: 100%;
  background: var(--accent);
  transform-origin: left;
  transition: transform 0.6s;
}
.handover span:last-child,
.flight {
  color: var(--accent);
}
.branches {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: var(--p);
  min-height: 0;
}
.branch {
  display: grid;
  grid-template-rows: 1.7rem minmax(0, 1fr) minmax(0, 1fr);
  gap: 0.5rem;
  min-width: 0;
}
.branch > header {
  display: flex;
  align-items: center;
  gap: 0.8rem;
}
.branch > header b {
  font-size: 1.18rem;
  font-weight: 620;
}
.branch > header span {
  color: var(--sub);
  font-size: 0.9rem;
}
.branch > header::after {
  content: "";
  background: var(--line);
  height: 1px;
  flex: 1;
}
article {
  display: flex;
  min-height: 0;
  background: var(--route);
  border-radius: 0.65rem;
  border: 1px solid var(--line);
  align-items: stretch;
  padding: 0.35rem 0.7rem 0.35rem 0.35rem;
  gap: 0.5rem;
  position: relative;
  min-width: 0;
}
article.live {
  border-color: var(--borderOn);
  background: var(--soft);
}
.art {
  width: 21%;
  max-width: 7.5rem;
  flex-shrink: 0;
  display: grid;
  place-items: center;
  min-height: 0;
  min-width: 0;
  opacity: 0.78;
}
.live .art,
.art:hover {
  opacity: 1;
}
.art :deep(svg) {
  display: block;
  width: 100%;
  height: 100%;
  max-height: 7.6rem;
}
.info {
  flex: 1;
  display: grid;
  grid-template-rows: repeat(3, minmax(0, 1fr));
  min-width: 0;
  align-items: stretch;
}
.lineHead,
.lineHead span,
.batch,
.batch strong {
  display: flex;
  align-items: center;
}
.lineHead {
  width: 100%;
  gap: 0.3rem;
  justify-content: space-between;
}
.lineHead b {
  font-size: 1.13rem;
  font-weight: 610;
}
.lineHead span {
  font-size: 0.89rem;
  color: var(--sub);
  gap: 0.15rem;
}
.lineHead .ico {
  height: 0.87rem;
  width: 0.87rem;
}
.batch {
  gap: 0.35rem;
  text-align: left;
  border-top: 1px solid var(--line);
  font-size: 1rem;
  white-space: nowrap;
  min-width: 0;
}
.batch:hover,
.lineHead:hover,
.rank:hover,
.rec:hover,
.sums button:hover {
  background: var(--hover);
}
.batch strong {
  font-weight: 560;
  gap: 0.4rem;
  flex: 1 1 39%;
  min-width: 0;
}
.batch strong.long {
  flex: 1 0 45%;
}
.number {
  display: flex;
  min-width: 0;
}
.batch i {
  width: 0.38rem;
  height: 0.38rem;
  border-radius: 50%;
  background: currentColor;
  color: var(--muted);
  flex-shrink: 0;
}
.batch > span {
  color: var(--sub);
  flex: 0 1 30%;
  overflow: hidden;
  text-overflow: ellipsis;
}
.batch em {
  max-width: 33%;
  min-width: 25%;
  flex-shrink: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  text-align: right;
  font-style: normal;
  font-weight: 550;
}
.number span,
.handover strong,
.handover span {
  overflow: hidden;
  text-overflow: ellipsis;
}
.batch strong small {
  font-size: 0.76em;
  color: var(--muted);
}
.batch strong:has(small) {
  gap: 0.22rem;
}
.batch strong:has(small) .number {
  font-size: 0.96em;
}

.rec,
.rank {
  overflow-wrap: anywhere;
}
.art:hover,
.art[aria-pressed="true"] {
  border-radius: 0.4rem;
  background: var(--hover);
}
.handover strong {
  min-width: 0;
}
.handover,
.flight {
  min-width: 0;
  max-width: 90%;
  overflow: hidden;
}
.handover span {
  min-width: 4.5em;
  flex-shrink: 0;
  max-width: 32%;
}
.handover > i {
  min-width: 1rem;
}
.more {
  font-size: 0.88rem;
  white-space: nowrap;
  color: var(--accent);
}
.more svg {
  width: 0.82rem;
}
.flight {
  display: block;
  text-overflow: ellipsis;
}
.linecol {
  min-width: 0;
}
.linecol .lineHead {
  position: sticky;
  top: 0;
  background: var(--panel);
}
.linecol p {
  padding: 0.8rem 0;
}

.exit button {
  gap: 0.5rem;
  font-size: 0.98rem;
}
.exit b {
  font-size: 1.24rem;
}
.exit button:first-child {
  background: var(--soft);
  color: var(--accent);
}
.rail.split > svg {
  visibility: hidden;
}
.rail.split:before,
.rail.split:after {
  content: "";
  height: 1px;
  flex: 1;
  background: var(--line);
}
.flash,
.flight {
  animation: travel 1.8s var(--ease) both;
}
.passing {
  color: var(--accent) !important;
  animation: dash 1s var(--ease) 2;
}
@keyframes dash {
  from {
    opacity: 0.15;
    transform: translateX(-6px);
  }
  60% {
    opacity: 1;
  }
  to {
    opacity: 0.1;
    transform: translateX(6px);
  }
}
@media (min-width: 1101px) {
  .batch {
    font-size: 1.03rem;
  }
  .info {
    grid-template-rows: 1.15fr 1fr 1fr;
  }
  .branch > header span,
  .lineHead span {
    font-size: 0.94rem;
  }
  .art {
    max-height: 100%;
    align-self: center;
  }
  .entry button .ico {
    color: var(--sub);
  }
}

@keyframes travel {
  0% {
    transform: translateX(-22%);
    opacity: 0;
  }
  25% {
    opacity: 1;
  }
  80% {
    opacity: 1;
  }
  100% {
    transform: translateX(0);
    opacity: 1;
  }
}
.moving,
.changed {
  animation: arrival 1.8s var(--ease);
}
@keyframes arrival {
  0%,
  40% {
    background: var(--borderOn);
    border-color: var(--accent);
  }
}
.alt {
  flex: 1;
  display: grid;
  gap: var(--p);
  align-items: start;
  min-height: 0;
}
.sceneShop,
.sums {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}
.quality {
  grid-template-columns: repeat(3, minmax(0, 1fr));
}
.linecol .lineHead {
  padding: 0.6rem 0;
  color: var(--accent);
  border-bottom: 1px solid var(--line);
}
.rec {
  display: grid;
  gap: 0.36rem;
  text-align: left;
  width: 100%;
  padding: 0.8rem 0.6rem;
  border-bottom: 1px solid var(--line);
  font-size: 1rem;
}
.rec div,
.sums button,
.rank {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 0.3rem;
}
.rec div:last-child,
.rec div span {
  font-size: 0.9rem;
}
.rec strong {
  color: var(--accent);
}
.analysis {
  display: block;
}
.sums {
  display: grid;
  gap: 0.75rem;
}
.sums button {
  padding: 0.9rem 1rem;
  background: var(--raised);
  border-radius: 0.5rem;
  color: var(--sub);
}
.sums b {
  margin-left: auto;
  margin-right: 0.65rem;
  font-size: 1.35rem;
  color: var(--text);
}
.analysis h3 {
  margin: 1rem 0 0.45rem;
  font-size: 1.05rem;
}
.analysis small {
  margin-left: 1rem;
  font-weight: 400;
}
.rank {
  display: grid;
  grid-template-columns: 1.2fr 0.85fr 1.2fr 1fr;
  width: 100%;
  text-align: left;
  padding: 0.78rem 0.4rem;
  border-top: 1px solid var(--line);
}
.rank b:last-child {
  text-align: right;
  color: var(--accent);
}
@media (max-height: 820px) and (min-width: 1101px) {
  .bar {
    height: 3.2rem;
  }
  .map {
    grid-template-rows: 2.4rem 8% minmax(0, 1fr) 8% 2.55rem;
  }
  .branch {
    gap: 0.42rem;
    grid-template-rows: 1.5rem minmax(0, 1fr) minmax(0, 1fr);
  }
  .art {
    width: 19%;
  }
  .batch {
    font-size: 1.01rem;
  }
  .lineHead b {
    font-size: 1.08rem;
  }
  .rail .mergeNote {
    font-size: 0.82rem;
  }
}
@media (max-width: 680px) {
  .branches,
  .sceneShop,
  .quality {
    grid-template-columns: 1fr;
  }
  .branch {
    grid-template-rows: 1.75rem repeat(2, 7.2rem);
  }
  .map {
    grid-template-rows: 2.8rem 2.5rem auto 2rem 3.6rem;
  }
  .ends,
  .ends button {
    gap: 0.24rem;
  }
  .ends button {
    font-size: 0.92rem;
  }
  .exit button {
    flex-direction: column;
    gap: 0;
    font-size: 0.86rem;
  }
  .ends > svg {
    width: 0.62rem;
  }
  .entry button svg {
    display: none;
  }
  .bar {
    flex-wrap: wrap;
    gap: 0.5rem;
    height: auto;
    padding: 0.85rem 0;
  }
  .mainflow .segments {
    width: 100%;
  }
  .segments button {
    flex: 1;
  }
  .exit b {
    font-size: 1.1rem;
  }
  .rail > svg {
    display: none;
  }
  .handover {
    font-size: 0.84rem;
    gap: 0.45rem;
    padding: 0;
  }
  .handover > i {
    width: 2rem;
  }
  .alt {
    max-height: 60vh;
  }
  .branch > header {
    margin-top: 0.25rem;
  }
  .flight {
    font-size: 0.8rem;
    text-align: center;
    animation: none;
    line-height: 1.1;
  }
  .batch {
    font-size: 0.94rem;
  }
  .rank {
    grid-template-columns: 1fr 0.7fr 0.7fr 0.8fr;
    font-size: 0.87rem;
  }
  .art {
    width: 18%;
  }
}
@media (prefers-reduced-motion: reduce) {
  .moving,
  .flash,
  .passing,
  .flight,
  .changed {
    animation: none;
  }
}
</style>
