<script setup lang="ts">
import { computed, defineAsyncComponent, nextTick, onMounted, onUnmounted, ref, watch } from "vue";
import { can } from "./api";
import { systemAdministrator } from "./roleAccess";
import {
  alarmDeviation,
  batchAlarmLabel,
  displayAlarm,
} from "./productionBoardAlarms";
import ProductionFlowMap from "./ProductionFlowMap.vue";
import ProductionBoardCharts from "./ProductionBoardCharts.vue";
import ProductionAlarmFocus from "./ProductionAlarmFocus.vue";
import Icon from "./ProductionBoardIcon.vue";
import brandWhite from "./assets/biolink-logo-white.png";
import brand from "./assets/biolink-logo.png";
import {
  getProductionOverview,
  getBoardInsights,
  pickLabels,
  materialStage,
  type ProductionAlarm,
  type ProductionOverview,
  type BoardInsights,
} from "./productionApi";
import {
  boardScenes,
  displayEquipment,
  selectBoardBatches,
  routeBatches,
  timeInStep,
  type BoardScene,
} from "./productionBoardView";

/** 仅在打开授权视图时加载，普通生产大屏不请求领导接口。 */
import type { DemoSession } from "./productionWallDemo";
const DemoLedger = defineAsyncComponent(() => import("./ProductionDemoLedger.vue"));
import type { TraceTarget } from "./productionTrace";
import type { TrendTarget } from "./productionMonitor";
const ProductionTrace = defineAsyncComponent(() => import("./ProductionTrace.vue"));
const ProductionWall = defineAsyncComponent(() => import("./ProductionWall.vue"));
const ProductionLeader = defineAsyncComponent(() => import("./ProductionLeader.vue"));
const props = defineProps<{
  /** 兼容原领导大屏收藏地址，仍需校验当前登录权限。 */
  openAlerts?: boolean;
  offline?: boolean;
  /** 原经营演示的离线快照，不访问领导数据。 */
  previewData?: ProductionOverview;
  previewInsights?: BoardInsights;
}>();
const emit = defineEmits<{ simulate: [] }>();
const data = ref<ProductionOverview | null>(null);
const insights = ref<BoardInsights | null>(null);
const error = ref(""),
  actionMessage = ref(""),
  lastRead = ref<Date | null>(null);
const dark = ref(true),
  busy = ref(false);
const screen = ref<HTMLElement>(),
  modal = ref<HTMLDialogElement>();
const selected = ref(""),
  equipmentAlarm = ref(""),
  focusId = ref("");
const range = ref<7 | 30>(7);
const full = ref(false);
const scene = ref<BoardScene>("all"), touring = ref(false);
const canMonitor = computed(() => !props.previewData && can("PLATFORM.PRODUCTION_LEADER_VIEW"));
const view = ref<"overview" | "detail" | "history" | "alerts" | "wall">(props.openAlerts && canMonitor.value ? "alerts" :
  canMonitor.value && (props.offline || !systemAdministrator.value || new URLSearchParams(location.hash.split("?")[1]).get("view")==="trend") ? "wall" : "overview");
const wall = computed(()=>canMonitor.value && view.value==="wall");
const wallPage = ref<"trend"|"flow"|"alerts">("trend");
const targetRule = ref("");
const trace = ref<TraceTarget>();
const trendTarget = ref<TrendTarget>();
const targetAlert = ref<{id:string;done:boolean;corrected?:boolean}>();
function openTrend(target: TrendTarget) {
  trace.value=undefined;
  trendTarget.value={...target,source:"ALL"};
  wallPage.value="trend";
  openWall();
}
function showAlerts(rule = "", alert?: {id:string;done:boolean;corrected?:boolean}) {
  trace.value=undefined;
  targetRule.value=rule;
  targetAlert.value=alert;
  view.value="alerts";
}
const wallLoaded = ref(wall.value);
const transferRequest=ref<import("./productionWall").WallAlert>();
function forward(alert:import("./productionWall").WallAlert){
  transferRequest.value=alert;
  wallPage.value="alerts";
  openWall();
}
let idle=0;
function activity(){
  window.clearTimeout(idle);
  if(!wallLoaded.value || wall.value)return;
  idle=window.setTimeout(()=>{
    if(document.querySelector(".production-board dialog[open],.production-board textarea:focus,.production-board input:focus") ||
       document.querySelector(".production-board .leader fieldset"))return;
    view.value="wall";
  },300000);
}
function openWall(){
  stopTour();
  wallLoaded.value=true;
  view.value="wall";
}
// 由总览进入模拟的历史和预警时沿用同一演示来源，避免转到正式办理。
const session = ref<DemoSession>();
const revision = ref(0);
const monitoringDemo = ref(false);
async function simulate(enabled:boolean) {
  stopTour();
  if(enabled) {
    const { demoSession } = await import("./productionWallDemo");
    revision.value++;
    session.value=demoSession();
    wallLoaded.value=true;
  } else {
    session.value=undefined;
    void refresh(true);
  }
  trace.value=trendTarget.value=undefined;
  transferRequest.value=undefined;
  targetRule.value="";
  targetAlert.value=undefined;
  if(!enabled)wallPage.value="trend";
  monitoringDemo.value=enabled;
}
watch(view, () => { monitoringDemo.value = !!session.value; activity(); });
const detail = computed(() => view.value === "detail");
const monitoring = computed(() => wall.value || (canMonitor.value && (view.value === "history" || view.value === "alerts")));
const shop = ref(""),
  product = ref(""),
  place = ref(""),
  query = ref("");
const filterKey = ref(""),
  filterName = ref("");
const hasFilter = computed(
  () =>
    !!(
      filterKey.value ||
      query.value ||
      shop.value ||
      product.value ||
      place.value
    ),
);
const rowsPanel = ref<HTMLElement>();
const now = ref(Date.now());
const batches = computed(() => data.value?.batches || []);
const lookup = computed(() => new Map(batches.value.map((b) => [b.id, b])));
const entered = computed(
  () => new Map(insights.value?.entered.map((e) => [e.batchId, e.at])),
);
const routes = computed(() => [
  ...(data.value?.versions || []),
  ...(data.value?.routes || []),
]);
const alarms = computed(() =>
  (props.previewData?.alarms || []).filter((a) => a.active),
);
/** 公用设备未关联批号时仅列在全厂报警中。每批保留全部未恢复记录。 */
const byBatch = computed(() => {
  const index = new Map<string, ProductionAlarm[]>();
  for (const alarm of alarms.value) {
    if (!alarm.batchId) continue;
    const list = index.get(alarm.batchId);
    if (list) list.push(alarm);
    else index.set(alarm.batchId, [alarm]);
  }
  return index;
});
const affected = computed(() => new Set(byBatch.value.keys()));
const samples = computed(() => batches.value.filter((b) => b.isSample).length);
const simulated = computed(
  () => alarms.value.filter((a) => a.sampleAlarm).length,
);
const products = computed(() => [
  ...new Set(
    batches.value
      .filter((b) => !shop.value || b.workshop === shop.value)
      .map((b) => b.productName),
  ),
]);
const locations = computed(() => [
  ...new Set(batches.value.map((b) => b.location)),
]);
const workshops = computed(() => [
  ...new Set(data.value?.routes.map((r) => r.workshop)),
]);
const todayStored = computed(() =>
  selectBoardBatches(
    batches.value,
    insights.value,
    affected.value,
    "today",
    now.value,
  ),
);
/** 交接后继续按原批次归属统计，避免同一批产品在两个车间重复计数。 */
const workshopSummary = computed(() => workshops.value.map(name => {
  const rows = batches.value.filter(b => b.workshop === name && b.stage !== "stored");
  return {
    name, total: rows.length,
    preparation: rows.filter(b => b.stage === "prep").length,
    production: rows.filter(b => b.stage === "prod").length,
    packing: rows.filter(b => b.stage === "pack").length,
    quality: rows.filter(b => b.stage === "inspect" || b.stage === "qa").length,
  };
}));
/** 指标始终按全厂统计，节点和关键字仅改变下方明细。 */
const kpis = computed(() => [
  {
    key: "active",
    title: "跟踪中批次",
    unit: "批",
    n: batches.value.filter((b) => b.stage !== "stored").length,
    hint: "尚未正式入库",
    color: "accent",
  },
  {
    key: "chart-prod",
    title: "车间生产",
    unit: "批",
    n: batches.value.filter((b) => b.stage === "prod").length,
    hint: "按当前生产工序统计",
    color: "",
  },
  {
    key: "chart-inspect",
    title: "待检与全检",
    unit: "批",
    n: batches.value.filter((b) => b.stage === "inspect").length,
    hint:
      "放行环节 " +
      batches.value.filter((b) => b.stage === "qa").length +
      " 批",
    color: "",
  },
  {
    key: "today",
    title: "今日入库",
    unit: "批",
    n: insights.value ? todayStored.value.length : null,
    hint: "按首次入库统计",
    color: "",
  },
  {
    key: "issues",
    title: "异常待办",
    unit: "项",
    n: batches.value.reduce((v, b) => v + (b.openIssues?.length || 0), 0),
    hint: batches.value.some((b) => b.openIssues?.length)
      ? "待批次负责人处理"
      : "暂无待办",
    color: "orange",
  },
  props.previewData ? {
    key: "attention",
    title: "未恢复报警",
    unit: "条",
    n: alarms.value.length,
    hint:
      "涉及 " +
      affected.value.size +
      " 批 · " +
      alarms.value.filter((a) => !a.batchId).length +
      " 条待关联",
    color: "red",
  } : {
    key: "chart-pack",
    title: "分装中",
    unit: "批",
    n: batches.value.filter((b) => b.stage === "pack").length,
    hint: "按当前工序统计",
    color: "",
  },
]);
/** 先列待处理批次，同组按服务端的更新时间排序。 */
const displayRows = computed(() => {
  const text = query.value.trim().toLowerCase();
  const risk = (b: ProductionOverview["batches"][number]) =>
    b.openIssues?.length
      ? 0
      : affected.value.has(b.id)
        ? 1
        : b.stage === "stored"
          ? 3
          : 2;
  return selectBoardBatches(
    batches.value,
    insights.value,
    affected.value,
    filterKey.value,
    now.value,
  )
    .filter(
      (b) =>
        (!shop.value || b.workshop === shop.value) &&
        (!product.value || b.productName === product.value) &&
        (!place.value || b.location === place.value) &&
        (!text ||
          [
            b.productName,
            b.batchNo,
            b.equipment,
            b.nodeName,
            ...(byBatch.value.get(b.id)?.map((a) => a.equipment) ?? []),
          ]
            .join(" ")
            .toLowerCase()
            .includes(text)),
    )
    .sort((a, b) => risk(a) - risk(b))
    .map((batch) => ({ batch, warnings: byBatch.value.get(batch.id) || [] }));
});
/** 展开产品方向后继续按最新台账选批，保留执行版本而非静态批次列表。 */
const line = ref<{ code: string; name: string }>();
const lineItems = computed(() =>
  line.value
    ? routeBatches(batches.value, line.value.code, affected.value)
    : [],
);
const current = computed(() => lookup.value.get(selected.value));
const route = computed(() =>
  routes.value.find(
    (r) =>
      r.code === (current.value?.executionRoute || current.value?.routeCode),
  ),
);
const feed = computed(() => {
  const today = stamp(new Date(now.value)).slice(0, 5);
  const alarmById = new Map(props.previewData?.alarms?.map((a) => [a.id, a]));
  return insights.value?.events.map((e) => {
    const alarmId = eventAlarm(e.id);
    const record = alarmById.get(alarmId);
    const label = record
      ? displayEquipment(record.equipment) +
        " · " +
        record.instrument +
        (e.kind === "recovery" ? "恢复" : "报警")
      : e.label;
    const time = stamp(e.at);
    return {
      ...e,
      alarmId,
      shortLabel: label,
      canOpen: !!record || (!!e.batchId && lookup.value.has(e.batchId)),
      shortTime: time.slice(0, 5) === today ? time.slice(-5) : time.slice(0, 5),
    };
  });
});
/** 只取当前批路线中相邻的工序，同名清洗步骤按节点键定位。 */
const adjacentSteps = computed(() => {
  const nodes = route.value?.nodes || [];
  const index = nodes.findIndex((n) => n.key === current.value?.nodeKey);
  if (index < 0) return [];
  return ["上一工序", "当前工序", "下一工序"].map((label, i) => ({
    label,
    name: nodes[index + i - 1]?.name || "—",
  }));
});
const recent = computed(
  () => feed.value?.filter((e) => e.batchId === selected.value) || [],
);
const records = computed(() =>
  (props.previewData?.alarms || []).filter((a) =>
    selected.value
      ? a.batchId === selected.value
      : a.id === equipmentAlarm.value,
  ),
);

let tourTimer: ReturnType<typeof setTimeout> | undefined;
let clock: ReturnType<typeof setInterval>;
let timer: ReturnType<typeof setInterval>;
let pending: AbortController | undefined;

function stopTour() {
  clearTimeout(tourTimer);
  touring.value = false;
}
function clearFilters() {
  filterName.value =
    filterKey.value =
    shop.value =
    product.value =
    place.value =
    query.value =
      "";
  if (rowsPanel.value) rowsPanel.value.scrollTop = 0;
}
/** 保存选择条件而非一组静态批号，轮询后批次自动进出所选集合。 */
function pick(key: string, label: string) {
  const repeat = filterKey.value === key;
  clearFilters();
  if (!repeat) {
    filterKey.value = key;
    filterName.value = label;
  }
}
function changeRange(value: 7 | 30) {
  range.value = value;
  if (/^chart-(day|started|stored)-/.test(filterKey.value)) clearFilters();
}
function switchScene(key: BoardScene) {
  scene.value = key;
  clearFilters();
  if (key === "B33" || key === "B15") pick(key, key + " 在途");
  if (key === "quality") pick("quality", "待检、全检与放行");
}
function switchDetail(value: boolean) {
  view.value = value ? "detail" : "overview";
  if (!value) switchScene("all");
}
/** 人工点选、进入详情、新报警、离开标签页后停止巡览，避免正在查看的内容切走。 */
function scheduleTour() {
  const i = boardScenes.findIndex((s) => s.key === scene.value);
  tourTimer = setTimeout(() => {
    switchScene(boardScenes[(i + 1) % boardScenes.length].key);
    scheduleTour();
  }, boardScenes[i].seconds * 1000);
}
function toggleTour() {
  if (touring.value) {
    stopTour();
    return;
  }
  switchDetail(false);
  touring.value = true;
  scheduleTour();
}
/** 离线演示也经过同一个视图刷新入口。统计失败不能将趋势和入库量误报为零。 */
async function refresh(manual = false) {
  if (session.value || props.offline || busy.value || (!manual && document.hidden)) return;
  const request = new AbortController();
  pending = request;
  busy.value = true;
  try {
    const before = data.value && new Set(alarms.value.map((a) => a.id));
    const [updated, history] = props.previewData
      ? ([props.previewData, props.previewInsights ?? null] as const)
      : await Promise.all([
          getProductionOverview(request.signal, manual),
          getBoardInsights(request.signal, manual).catch(() => null),
        ]);
    if (request.signal.aborted) return;
    data.value = updated;
    insights.value = history;
    lastRead.value = new Date();
    now.value = lastRead.value.getTime();
    error.value = "";
    const arrived = before && alarms.value.find((a) => !before.has(a.id));
    if (arrived) {
      stopTour();
      focusId.value = arrived.id;
    }
  } catch (failure) {
    if (!request.signal.aborted) {
      stopTour();
      error.value =
        failure instanceof Error ? failure.message : "读取生产记录失败";
    }
  } finally {
    busy.value = false;
  }
}
/** 配色只保存显示偏好，浏览器存储中没有业务数据。 */
function toggleTheme() {
  dark.value = !dark.value;
  try {
    localStorage.setItem(
      "ims.production.screen.theme",
      dark.value ? "dark" : "light",
    );
  } catch {
    /* 私密模式仅在本页生效。 */
  }
}
async function fullScreen() {
  actionMessage.value = "";
  try {
    if (document.fullscreenElement) await document.exitFullscreen();
    else await screen.value?.requestFullscreen();
  } catch {
    actionMessage.value = "可按 F11 切换浏览器全屏";
  }
}
/** 用系统内部标识选批，同号不同车间分别查看。 */
function showLine(code: string, name: string) {
  line.value = { code, name };
  selected.value = equipmentAlarm.value = "";
  openDialog();
}
function listLine() {
  if (!line.value) return;
  clearFilters();
  pick("route:" + line.value.code, line.value.name + " · 跟踪中");
  switchDetail(true);
  modal.value?.close();
}
/** 列表内二次打开详情时回到同一对话框的顶部。 */
function openDialog() {
  stopTour();
  if (!modal.value?.open) modal.value?.showModal();
  nextTick(() => modal.value?.scrollTo(0, 0));
}
function show(batchId: string | null, alarmId = "") {
  line.value = undefined;
  selected.value = batchId || "";
  equipmentAlarm.value = alarmId;
  openDialog();
}

function eventAlarm(id: string) {
  return /^(alarm|recovery):/.test(id) ? id.split(":")[1] : "";
}
function stamp(value: string | Date) {
  return new Date(value).toLocaleString("zh-CN", {
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    hour12: false,
    timeZone: "Asia/Shanghai",
  });
}

watch(shop, () => {
  product.value = "";
});
watch([query, place, product, shop], () => {
  if (rowsPanel.value) rowsPanel.value.scrollTop = 0;
});
watch(
  () => props.previewData,
  () => {
    if (props.previewData) void refresh(true);
  },
);
function resume() {
  if (document.hidden) stopTour();
  else void refresh();
}
function updateFull() {
  full.value = document.fullscreenElement === screen.value;
}
onMounted(() => {
  document.addEventListener("fullscreenchange", updateFull);
  try {
    dark.value =
      localStorage.getItem("ims.production.screen.theme") !== "light";
  } catch {
    /* 禁用本地存储时使用深色 */
  }
  if(props.offline)void simulate(true);
  else void refresh(true);
  clock = setInterval(() => {
    now.value = Date.now();
  }, 30000);
  if (!props.previewData) timer = setInterval(() => void refresh(), 30000);
  document.addEventListener("visibilitychange", resume);
});
onUnmounted(() => {
  document.removeEventListener("fullscreenchange", updateFull);
  stopTour();
  window.clearTimeout(idle);
  clearInterval(clock);
  clearInterval(timer);
  pending?.abort();
  document.removeEventListener("visibilitychange", resume);
});
</script>

<template>
  <section
    ref="screen"
    class="production-board"
    :class="{ day: !dark, details: detail && !session, monitoring: monitoring || !!session }"
    @click="stopTour();activity()" @keydown="activity" @pointermove="activity"
  >
    <header class="heading">
      <div class="brand">
        <img :src="dark ? brandWhite : brand" alt="BIO-LINK 百林科" />
        <h1>{{wall ? "生产监控" : "生产经营总览"}}</h1>
        <span class="demo" v-if="!session && !monitoring && (samples || simulated || previewData)"
          >{{ previewData ? "离线演示" : "含试用" }} {{ samples }} 批<template v-if="previewData"> · {{ simulated }} 条模拟报警</template></span
        >
      </div>
      <nav v-if="wall" class="views segments" aria-label="生产大屏视图">
        <button @click="wallPage='trend'" :aria-pressed="wallPage==='trend'">趋势总览</button>
        <button @click="wallPage='flow'" :aria-pressed="wallPage==='flow'">批次进度</button>
        <button @click="wallPage='alerts'" :aria-pressed="wallPage==='alerts'">预警跟进</button>
      </nav>
      <nav v-else class="views segments" aria-label="生产大屏视图">
        <button @click="canMonitor?openWall():switchDetail(false)" :aria-pressed="!detail && !monitoring">{{wallLoaded ? "返回监控" : "经营总览"}}</button>
        <button @click="switchDetail(true)" :aria-pressed="detail">生产明细</button>
        <template v-if="canMonitor">
          <button @click="view = 'history'" :aria-pressed="view === 'history'">历史批次</button>
          <button @click="showAlerts()" :aria-pressed="view === 'alerts'">异常预警</button>
        </template>
      </nav>
      <div class="tools">
        <template v-if="wall">
          <button class="tour" @click="view='history'">历史批次</button>
          <button class="tour" @click="showAlerts()">异常预警</button>
        </template>
        <template v-if="session && !wall">
          <span class="demo">全流程演示</span>
          <button class="tour" @click="simulate(true)">重置演示</button>
          <button v-if="!offline" class="tour" @click="simulate(false)">退出模拟</button>
        </template>
        <button v-else-if="canMonitor && !monitoring" class="tour" @click="simulate(true)">全流程演示</button>
        <button v-if="canMonitor && !monitoring && !detail" class="tour" @click="openWall">领导总览</button>
        <button
          v-if="previewData"
          class="tour"
          @click="
            switchDetail(false);
            emit('simulate');
          "
        >
          <Icon name="step" />模拟流转
        </button>
        <button
          v-else-if="!monitoring && !session"
          :title="
            lastRead
              ? '上次成功读取 ' + stamp(lastRead) + '，点击立即刷新'
              : '读取最新台账'
          "
          class="refresh"
          :class="{ stale: error }"
          :disabled="busy"
          @click="refresh(true)"
        >
          <Icon name="reset" />{{
            error
              ? "刷新失败"
              : busy
                ? "正在读取"
                : lastRead
                  ? stamp(lastRead).slice(-5) + " 更新"
                  : "刷新"
          }}
        </button>
        <button v-if="!monitoring && !session" class="tour" :aria-pressed="touring" @click.stop="toggleTour">
          <Icon :name="touring ? 'pause' : 'flow'" />{{
            touring ? "暂停巡览" : "自动巡览"
          }}
        </button>
        <button
          class="single"
          :aria-label="dark ? '浅色' : '深色'"
          :title="dark ? '浅色模式' : '深色模式'"
          @click="toggleTheme"
        >
          <Icon :name="dark ? 'sun' : 'moon'" />
        </button>
        <button
          class="single"
          :aria-label="full ? '退出全屏' : '全屏'"
          :title="full ? '退出全屏' : '全屏'"
          @click="fullScreen"
        >
          <Icon :name="full ? 'min' : 'max'" />
        </button>
        <a
          v-if="!previewData"
          class="single"
          href="#/home"
          title="返回工作台"
          aria-label="工作台"
          ><Icon name="home"
        /></a>
      </div>
    </header>
    <div
      v-if="!session && (actionMessage || (!monitoring && (error || (data && !insights))))"
      class="board-error"
      role="alert"
    >
      <span v-if="error"
        >{{ error
        }}{{
          data && lastRead ? " · 保留 " + stamp(lastRead) + " 的记录" : ""
        }}</span
      >
      <span v-else-if="data && !insights">统计暂不可用，已保留生产概览。</span>
      <span v-if="actionMessage"
        >{{ actionMessage }}
        <button @click="actionMessage = ''">关闭</button></span
      >
    </div>
    <ProductionTrace v-if="trace && canMonitor && !session && !monitoringDemo" :target="trace"
      @close="trace=undefined" @alert="showAlerts('', $event)" @trend="openTrend" />
    <ProductionWall v-if="wallLoaded && canMonitor && (!offline || session)" :key="session ? revision : 0" :session="session" v-show="wall" :offline="offline" :transfer-request="transferRequest" @received="transferRequest=undefined"
      v-model:page="wallPage" v-model:trend-target="trendTarget" @trace="trace=$event" :visible="wall" @simulation="simulate" @analysis="switchDetail(!!session)" @detail="switchDetail(true)"
      @alerts="showAlerts()" @rule="showAlerts($event)" @alert="showAlerts('', $event)" @history="view='history'" />
    <ProductionLeader v-if="monitoring && !wall" :key="view + monitoringDemo + (session ? revision : 0) + (targetAlert?.id || '')" @trace="trace=$event" @trend="openTrend" v-model:demo="monitoringDemo" :session="session"
      :target-rule="targetRule" :target-alert="targetAlert" @simulate="simulate(true)" @forward="forward" :history="view === 'history'" />
    <DemoLedger v-else-if="session && !wall" :key="revision" :session="session" @alerts="showAlerts()" @wall="openWall" />
    <template v-else-if="data && !wall">
      <div class="metrics panel">
        <button
          v-for="m in kpis"
          :key="m.key"
          :data-metric="m.key"
          :disabled="m.n === null"
          :aria-pressed="filterKey === m.key"
          @click="pick(m.key, m.title)"
        >
          <span>{{ m.title }}</span>
          <div>
            <b :class="m.n || m.key === 'active' ? m.color : ''">{{
              m.n ?? "—"
            }}</b
            ><span>{{ m.unit }}</span
            ><small>{{ m.n === null ? "统计暂不可用" : m.hint }}</small>
          </div>
        </button>
      </div>
      <div class="grid">
        <ProductionBoardCharts
          v-if="!detail"
          :batches="batches"
          :insights="insights"
          :selected="filterKey"
          :now="now"
          :range="range"
          :analysis="scene === 'analysis'"
          @range="changeRange"
          @pick="pick"
        />
        <ProductionFlowMap
          v-if="!detail"
          :batches="batches"
          :routes="routes"
          :scene="scene"
          :selected="filterKey"
          :by-batch="byBatch"
          :insights="insights"
          :now="now"
          :range="range"
          @scene="switchScene"
          @pick="pick"
          @open="show"
          @route="showLine"
        />
        <ProductionAlarmFocus v-if="previewData"
          :alarms="alarms"
          :focus-id="focusId"
          :stamp="stamp"
          @open="show"
        />
        <section v-else class="alarms panel" aria-label="车间跟踪">
          <header class="bar"><h2>车间跟踪</h2><span class="quiet">按生产归属</span></header>
          <div class="workshop-summary scroll">
            <button v-for="row in workshopSummary" :key="row.name" :aria-pressed="filterKey === row.name"
              @click="pick(row.name, row.name + ' 跟踪中')">
              <span class="shop-title"><strong>{{ row.name }}</strong>跟踪中 <b>{{ row.total }}</b> 批</span>
              <span class="shop-counts">
                <span>投产前<strong>{{ row.preparation }}</strong></span>
                <span>生产<strong>{{ row.production }}</strong></span>
                <span>分装<strong>{{ row.packing }}</strong></span>
                <span>待检至放行<strong>{{ row.quality }}</strong></span>
              </span>
            </button>
            <p class="quiet" v-if="!workshopSummary.length">暂无生产车间</p>
          </div>
        </section>
        <section class="progress panel">
          <header class="bar">
            <h2>现场批次进度</h2>
            <span class="quiet"
              >{{ filterName || "全部环节" }} ·
              {{ displayRows.length }} 批</span
            >
            <button v-if="hasFilter" class="link clear" @click="clearFilters">
              清除筛选
            </button>
            <div class="search">
              <Icon name="search" /><input
                v-model="query"
                type="search"
                placeholder="产品、批号、设备"
                aria-label="产品、批号、设备"
                @focus="stopTour"
              />
            </div>
            <button class="link" @click="switchDetail(!detail)">
              {{ detail ? "返回总览" : "展开明细" }}
              <Icon :name="detail ? 'min' : 'expand'" />
            </button>
          </header>
          <div v-if="detail" class="filters">
            <select aria-label="生产车间" v-model="shop">
              <option value="">全部生产车间</option>
              <option v-for="w in workshops" :key="w">{{ w }}</option>
            </select>
            <select aria-label="当前位置" v-model="place">
              <option value="">全部位置</option>
              <option v-for="l in locations" :key="l">{{ l }}</option>
            </select>
            <select aria-label="产品" v-model="product">
              <option value="">全部产品</option>
              <option v-for="p in products" :key="p">{{ p }}</option>
            </select>
            <button
              :aria-pressed="filterKey === 'stored'"
              @click="pick('stored', '已正式入库')"
            >
              已正式入库
            </button>
            <template v-if="!previewData">
              <a v-if="systemAdministrator" class="link" href="#/production">批次查询 <Icon name="expand" /></a>
              <a v-if="data.canSubmit" class="link" href="#/production"
                >岗位填报 <Icon name="expand"
              /></a>
              <a v-if="data.canManage" class="link" href="#/production/admin"
                >批次管理 <Icon name="expand"
              /></a>
            </template>
          </div>
          <div ref="rowsPanel" class="scroll table">
            <table>
              <thead>
                <tr>
                  <th>产品</th>
                  <th>生产批号</th>
                  <th>原车间 → 当前位置</th>
                  <th>当前工序</th>
                  <th>设备或罐号</th>
                  <th>工序停留</th>
                  <th>状态</th>
                </tr>
              </thead>
              <tbody>
                <tr
                  v-for="{ batch: b, warnings } in displayRows"
                  :key="b.id"
                  @click="show(b.id)"
                >
                  <td :title="b.productName">{{ b.productName }}</td>
                  <td>
                    <button
                      class="batch-link"
                      @click.stop="show(b.id)"
                      :title="b.batchNo"
                    >
                      {{ b.batchNo }}
                    </button>
                  </td>
                  <td :title="b.location">
                    {{
                      b.workshop + " 车间" === b.location
                        ? b.location
                        : b.workshop + " → " + b.location
                    }}
                  </td>
                  <td :title="b.nodeName">
                    {{ b.nodeName }}
                    <template
                      v-if="b.pickingState === 'PARTIAL' && b.materials?.length"
                    >
                      <small
                        v-for="m in b.materials"
                        :key="m.id"
                        class="orange"
                        :title="
                          m.name +
                          ' · 已收 ' +
                          m.received +
                          ' ' +
                          m.unit +
                          ' · 待交 ' +
                          m.remaining +
                          ' ' +
                          m.unit
                        "
                        >{{ b.materials.length > 1 ? m.name + " · " : "" }}已收
                        {{ m.received }} {{ m.unit }} · 待交 {{ m.remaining }}
                        {{ m.unit }}</small
                      >
                    </template>
                    <small v-else-if="materialStage(b)">{{
                      materialStage(b)
                    }}</small>
                    <small v-if="detail && b.qcResult"
                      >全检 · {{ b.qcResult }}</small
                    >
                  </td>
                  <td :title="b.equipment || ''">
                    {{
                      detail
                        ? b.equipment || "—"
                        : displayEquipment(b.equipment)
                    }}
                  </td>
                  <td>
                    {{
                      b.stage === "stored"
                        ? "已入库"
                        : timeInStep(entered.get(b.id), now)
                    }}
                  </td>
                  <td>
                    <button
                      v-if="b.openIssues?.length"
                      class="flag orange"
                      @click.stop="show(b.id)"
                    >
                      异常待办 {{ b.openIssues.length }} 项
                    </button>
                    <button
                      v-if="warnings.length"
                      class="flag red"
                      @click.stop="show(b.id, warnings[0].id)"
                      :title="
                        warnings
                          .map((a) => a.equipment + ' · ' + displayAlarm(a))
                          .join('、')
                      "
                    >
                      {{
                        warnings.length > 1
                          ? "设备报警 " + warnings.length + " 条"
                          : batchAlarmLabel(b, warnings[0])
                      }}
                    </button>
                    <span
                      v-if="b.qcResult?.includes('不合格')"
                      class="flag orange"
                      >全检不合格</span
                    >
                    <span
                      v-else-if="!b.openIssues?.length && !warnings.length"
                      class="flag"
                      :class="b.stage === 'stored' ? 'green' : 'quiet'"
                      >{{
                        b.stage === "stored"
                          ? "已入库"
                          : b.pickingState === "PARTIAL"
                            ? "部分交接"
                            : b.nodeKey === "pick" &&
                                b.pickingState === "CHECKED"
                              ? "待投产"
                              : b.stage === "qa"
                                ? "放行登记"
                                : "跟踪中"
                      }}</span
                    >
                  </td>
                </tr>
              </tbody>
            </table>
            <p class="empty" v-if="!displayRows.length">
              {{ batches.length ? "当前筛选下暂无批次" : "尚未建立生产批次" }}
              <button v-if="hasFilter" @click="clearFilters" class="link">
                查看全部
              </button>
            </p>
          </div>
        </section>
        <section class="timeline panel">
          <header class="bar">
            <h2>生产动态</h2>
            <span class="quiet">{{
              previewData ? "模拟事件" : "全厂 · 每 30 秒刷新"
            }}</span>
          </header>
          <div class="scroll">
            <button
              v-for="e in feed"
              :key="e.id"
              class="event"
              :data-kind="e.kind"
              :title="stamp(e.at) + ' ' + e.label"
              :disabled="!e.canOpen"
              @click="show(e.batchId, e.alarmId)"
            >
              <time>{{ e.shortTime }}</time>
              <i></i>
              <span
                ><b>{{
                  lookup.get(e.batchId || "")?.batchNo || "待关联批号"
                }}</b>
                <span>{{ e.shortLabel }}</span></span
              >
            </button>
            <p v-if="!feed?.length" class="empty">
              {{ insights ? "暂无生产事件" : "生产动态暂不可用" }}
            </p>
          </div>
        </section>
      </div>
    </template>
    <p v-else-if="!wall && !error" role="status">正在读取生产批次…</p>
    <dialog v-if="!session"
      ref="modal"
      aria-labelledby="record-title"
      @click="$event.target === modal && modal?.close()"
    >
      <div class="drawer">
        <header class="bar">
          <h2 id="record-title">
            {{
              line
                ? line.name
                : current
                  ? current.productName + " · " + current.batchNo
                  : previewData && equipmentAlarm ? "设备报警详情" : "批次详情"
            }}
          </h2>
          <button @click="modal?.close()" aria-label="关闭">
            <Icon name="close" />
          </button>
        </header>
        <template v-if="line">
          <div class="space summary">
            <strong>跟踪中 {{ lineItems.length }} 批</strong
            ><span
              >车间在产
              {{ lineItems.filter((b) => b.stage === "prod").length }} 批</span
            >
          </div>
          <button
            class="listitem"
            v-for="b in lineItems"
            @click="show(b.id)"
            :key="b.id"
          >
            <div>
              <b>{{ b.batchNo }}</b
              ><small class="quiet">{{ b.productName }}</small>
            </div>
            <span>{{ b.location }}</span
            ><span>{{ b.nodeName }}</span
            ><span
              >{{ displayEquipment(b.equipment)
              }}<small v-if="b.openIssues?.length" class="orange"
                >异常待办 {{ b.openIssues.length }} 项</small
              ><small v-if="affected.has(b.id)" class="red"
                >关联报警</small
              ></span
            ><Icon name="next" />
          </button>
          <p class="quiet" v-if="!lineItems.length">暂无跟踪批次</p>
          <button class="link showall" @click="listLine">
            在明细中筛选 <Icon name="expand" />
          </button>
        </template>
        <template v-if="current">
          <div class="summary">
            <div class="space">
              <b>{{ current.location }} · {{ current.nodeName }}</b
              ><strong class="accent">{{
                current.equipment || "设备未登记"
              }}</strong>
            </div>
            <div class="space quiet">
              <span>原生产车间 {{ current.workshop }}</span
              ><span>{{
                current.stage === "stored"
                  ? "已入库"
                  : "当前工序停留 " + timeInStep(entered.get(current.id), now)
              }}</span>
            </div>
            <div v-if="current.currentOwner">
              当前负责人 · {{ current.currentOwner }}
            </div>
          </div>
          <div
            class="steps"
            v-if="adjacentSteps.length"
            aria-label="本批工序位置"
          >
            <template v-for="(n, i) in adjacentSteps" :key="n.label"
              ><Icon v-if="i" name="arr" />
              <div
                :class="{ accent: i === 1 }"
                :aria-current="i === 1 ? 'step' : undefined"
              >
                <small>{{ n.label }}</small
                ><b>{{ n.name }}</b>
              </div></template
            >
          </div>
          <div class="space qc">
            <span>成品全检</span
            ><b :class="{ orange: current.qcResult?.includes('不合格') }"
              >{{ current.qcResult || "暂无全检结论"
              }}{{
                current.qcDocumentNo ? " · " + current.qcDocumentNo : ""
              }}</b
            >
          </div>
          <section v-if="current.pickingState">
            <h3>物料交接</h3>
            <p>{{ pickLabels[current.pickingState] }}</p>
            <div v-for="m in current.materials" :key="m.id" class="material">
              <div class="space">
                <b>{{ m.name }} · 计划 {{ m.planned }} {{ m.unit }}</b>
              </div>
              <progress
                v-if="m.planned > 0"
                :value="m.received"
                :max="m.planned"
                :aria-label="m.name + '领料进度'"
              ></progress>
              <div class="space">
                <span
                  >{{
                    current.pickingState === "CHECKED" ? "未领" : "仓库待交"
                  }}
                  {{ m.remaining }} {{ m.unit }}</span
                ><span class="accent"
                  >生产已收 {{ m.received }} {{ m.unit }}</span
                >
              </div>
            </div>
          </section>
          <section v-if="current.openIssues?.length">
            <h3 class="orange">异常待办 {{ current.openIssues.length }} 项</h3>
            <p v-for="issue in current.openIssues" :key="issue.id">
              {{ issue.description }} · {{ issue.assignee }} ·
              {{ issue.decision || "待处理" }}
            </p>
          </section>
          <details v-if="route" :key="current.id">
            <summary>{{ route.name }} · 查看本批全部工序</summary>
            <ol class="stepsAll">
              <li
                v-for="s in route.nodes"
                :key="s.key"
                :class="{ accent: s.key === current.nodeKey }"
              >
                {{ s.name }}{{ s.key === current.nodeKey ? "（当前）" : "" }}
              </li>
            </ol>
          </details>
        </template>
        <section v-if="previewData && !line">
          <h3>{{ current ? "关联报警" : "报警记录" }}</h3>
          <div
            class="log"
            v-for="a in records"
            :key="a.id"
            :class="{ outlined: a.id === equipmentAlarm }"
          >
            <div class="space">
              <b
                >{{ a.sampleAlarm ? "模拟报警 · " : "" }}{{ a.equipment }} ·
                {{ displayAlarm(a) }}</b
              ><strong :class="a.active ? 'red' : 'green'">{{
                a.active ? "未恢复" : "已恢复"
              }}</strong>
            </div>
            <p>
              {{ a.workshop }} · 触发工序 {{ a.nodeName || "工序待核对" }} ·
              {{ a.batchNo || "待关联批号" }}
            </p>
            <p>
              触发值 {{ a.value }} {{ a.unit }}　{{
                a.direction === "HIGH" ? "上限" : "下限"
              }}
              {{ a.limitValue }} {{ a.unit }}　偏差 {{ alarmDeviation(a) }}
              {{ a.unit }}
            </p>
            <small class="quiet"
              >{{ stamp(a.occurredAt) }} 触发　{{
                a.resolvedAt
                  ? stamp(a.resolvedAt) + " 恢复"
                  : "持续 " + timeInStep(a.occurredAt, now)
              }}</small
            >
          </div>
          <p v-if="!records.length" class="quiet">暂无关联报警记录</p>
        </section>
        <section v-if="current">
          <h3>本批近期动态</h3>
          <div v-for="e in recent" :key="e.id" class="history">
            <time>{{ stamp(e.at) }}</time
            >{{ e.label }}
          </div>
          <p v-if="!recent.length" class="quiet">
            {{ insights ? "全厂最近动态中暂无本批记录" : "生产动态暂不可用" }}
          </p>
        </section>
      </div>
    </dialog>
  </section>
</template>
<style src="./productionBoard.css"></style>
