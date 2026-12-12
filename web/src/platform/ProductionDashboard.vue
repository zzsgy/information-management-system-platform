<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from "vue";
import ProductionMetricArt from "./ProductionMetricArt.vue";
import ProductionFlowMap from "./ProductionFlowMap.vue";
import ProductionBoardCharts from "./ProductionBoardCharts.vue";
import ProductionAlarmFocus from "./ProductionAlarmFocus.vue";
import ProductionSceneSummary from "./ProductionSceneSummary.vue";
import Icon from "../preview/PlatformIcon.vue";
import brandWhite from "./assets/biolink-logo-white.png";
import brand from "./assets/biolink-logo.png";
import {
  getProductionOverview,
  getBoardInsights,
  pickLabels,
  materialStage,
  type ProductionOverview,
  type BoardInsights,
} from "./productionApi";
import {
  boardScenes,
  displayEquipment,
  selectBoardBatches,
  timeInStep,
  type BoardScene,
} from "./productionBoardView";

/** 仅离线演示注入快照。平台路由使用真实的只读接口，不创建或修改生产记录。 */
const props = defineProps<{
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
  sound = ref(false),
  busy = ref(false);
const screen = ref<HTMLElement>(),
  modal = ref<HTMLDialogElement>();
const selected = ref(""),
  equipmentAlarm = ref(""),
  focusId = ref("");
const scene = ref<BoardScene>("all"),
  touring = ref(false),
  detail = ref(false);
const shop = ref(""),
  product = ref(""),
  place = ref(""),
  query = ref("");
const filterKey = ref(""),
  filterName = ref("");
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
  (data.value?.alarms || []).filter((a) => a.active),
);
const affected = computed(
  () => new Set(alarms.value.flatMap((a) => (a.batchId ? [a.batchId] : []))),
);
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
/** 指标和报警始终按全厂统计，节点和关键字仅改变下方明细。 */
const kpis = computed(() => [
  {
    key: "active",
    title: "跟踪中批次",
    unit: "批",
    n: batches.value.filter((b) => b.stage !== "stored").length,
    hint: "未正式入库",
    color: "cyan",
  },
  {
    key: "chart-prod",
    title: "车间生产",
    unit: "批",
    n: batches.value.filter((b) => b.stage === "prod").length,
    hint:
      "另有 " +
      batches.value.filter((b) => b.stage === "pack").length +
      " 批分装中",
    color: "blue",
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
    color: "violet",
  },
  {
    key: "today",
    title: "今日入库",
    unit: "批",
    n: insights.value ? todayStored.value.length : null,
    hint: "按首次入库记录",
    color: "cyan",
  },
  {
    key: "issues",
    title: "异常待办",
    unit: "项",
    n: batches.value.reduce((v, b) => v + (b.openIssues?.length || 0), 0),
    hint: "含暂停跟进",
    color: "gold",
  },
  {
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
          [b.productName, b.batchNo, b.equipment, b.nodeName]
            .join(" ")
            .toLowerCase()
            .includes(text)),
    )
    .sort((a, b) => risk(a) - risk(b));
});
const current = computed(() => lookup.value.get(selected.value));
const route = computed(() =>
  routes.value.find(
    (r) =>
      r.code === (current.value?.executionRoute || current.value?.routeCode),
  ),
);
const feed = computed(() => {
  const today = stamp(new Date(now.value)).slice(0, 5);
  const alarmById = new Map(data.value?.alarms.map((a) => [a.id, a]));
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
  return nodes.slice(Math.max(0, index - 1), index + 2).map((n) => ({
    ...n,
    label:
      n.key === current.value?.nodeKey
        ? "当前工序"
        : n === nodes[index - 1]
          ? "上一工序"
          : "下一工序",
  }));
});
const records = computed(() =>
  (data.value?.alarms || []).filter((a) =>
    selected.value
      ? a.batchId === selected.value
      : a.id === equipmentAlarm.value,
  ),
);

let tourTimer: ReturnType<typeof setTimeout> | undefined;
let clock: ReturnType<typeof setInterval>;
let timer: ReturnType<typeof setInterval>;
let pending: AbortController | undefined;
let audio: AudioContext | undefined;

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
function switchScene(key: BoardScene) {
  scene.value = key;
  clearFilters();
  if (key === "B33" || key === "B15") pick(key, key + " 在途");
  if (key === "quality") pick("quality", "待检、全检与放行");
}
function switchDetail(value: boolean) {
  detail.value = value;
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
  if (busy.value || (!manual && document.hidden)) return;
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
    if (arrived && sound.value && audio) {
      const oscillator = audio.createOscillator(),
        gain = audio.createGain(),
        start = audio.currentTime;
      oscillator.frequency.value = 740;
      gain.gain.setValueAtTime(0.06, start);
      gain.gain.exponentialRampToValueAtTime(0.001, start + 0.25);
      oscillator.connect(gain);
      gain.connect(audio.destination);
      oscillator.start(start);
      oscillator.stop(start + 0.25);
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
async function toggleSound() {
  actionMessage.value = "";
  if (sound.value) {
    sound.value = false;
    return;
  }
  try {
    audio ??= new AudioContext();
    await audio.resume();
    sound.value = true;
  } catch {
    actionMessage.value = "浏览器未允许播放提示音";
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
function show(batchId: string | null, alarmId = "") {
  stopTour();
  selected.value = batchId || "";
  equipmentAlarm.value = alarmId;
  modal.value?.showModal();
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
onMounted(() => {
  try {
    dark.value =
      localStorage.getItem("ims.production.screen.theme") !== "light";
  } catch {
    /* 禁用本地存储时使用深色 */
  }
  void refresh(true);
  clock = setInterval(() => {
    now.value = Date.now();
  }, 30000);
  if (!props.previewData) timer = setInterval(() => void refresh(), 30000);
  document.addEventListener("visibilitychange", resume);
});
onUnmounted(() => {
  stopTour();
  clearInterval(clock);
  clearInterval(timer);
  pending?.abort();
  document.removeEventListener("visibilitychange", resume);
  if (audio) void audio.close();
});
</script>

<template>
  <section
    ref="screen"
    class="production-board"
    :class="{ day: !dark, expanded: detail }"
    @click="stopTour"
  >
    <header class="board-heading">
      <div class="board-brand">
        <img :src="dark ? brandWhite : brand" alt="BIO-LINK 百林科" />
        <h1>生产经营总览</h1>
        <span v-if="samples || simulated || previewData" class="sample-note"
          >{{ previewData ? "离线演示" : "含试用" }} {{ samples }} 批 ·
          {{ simulated }} 警</span
        >
      </div>
      <div class="views">
        <button :aria-pressed="!detail" @click="switchDetail(false)">
          经营总览
        </button>
        <button :aria-pressed="detail" @click="switchDetail(true)">
          生产明细
        </button>
      </div>
      <nav aria-label="大屏操作">
        <button
          v-if="previewData"
          @click="
            switchDetail(false);
            emit('simulate');
          "
        >
          模拟流转
        </button>
        <button
          v-else
          title="读取最新台账"
          class="refresh"
          :class="{ stale: error }"
          :disabled="busy"
          @click="refresh(true)"
        >
          <i></i
          >{{
            error
              ? "刷新失败"
              : busy
                ? "正在读取"
                : lastRead
                  ? stamp(lastRead) + " 更新"
                  : "刷新"
          }}
        </button>
        <button :aria-pressed="touring" @click.stop="toggleTour">
          {{ touring ? "暂停巡览" : "自动巡览" }}
        </button>
        <button @click="toggleTheme">
          <Icon name="sun" :size="15" /> {{ dark ? "浅色" : "深色" }}
        </button>
        <button v-if="!previewData" :aria-pressed="sound" @click="toggleSound">
          提示音{{ sound ? "开" : "关" }}
        </button>
        <button @click="fullScreen">全屏</button>
        <a
          v-if="!previewData"
          href="#/home"
          title="返回工作台"
          aria-label="工作台"
          ><Icon name="home" :size="16"
        /></a>
      </nav>
    </header>
    <div
      v-if="error || actionMessage || (data && !insights)"
      class="board-error"
      role="alert"
    >
      {{ error || actionMessage || "统计暂不可用，已保留生产概览。"
      }}{{ error && data ? " · 当前保留上次成功读取的记录" : "" }}
      <button v-if="actionMessage" @click="actionMessage = ''">关闭</button>
    </div>
    <template v-if="data">
      <div class="metrics">
        <button
          v-for="m in kpis"
          :key="m.key"
          :data-metric="m.key"
          :style="{ '--tone': 'var(--f-' + m.color + ')' }"
          :aria-pressed="filterKey === m.key"
          :disabled="m.n === null"
          @click="pick(m.key, m.title)"
        >
          <span>{{ m.title }}</span>
          <strong :key="m.n ?? 'missing'"
            >{{ m.n ?? "—" }}<small>{{ m.unit }}</small></strong
          >
          <small>{{ m.n === null ? "统计暂不可用" : m.hint }}</small>
          <ProductionMetricArt
            v-if="m.key !== 'issues' && m.key !== 'chart-prod'"
            :kind="
              m.key === 'today'
                ? 'stored'
                : m.key === 'chart-inspect'
                  ? 'qc'
                  : m.key
            "
          />
          <svg
            v-else
            class="metric-art"
            viewBox="0 0 100 76"
            fill="none"
            stroke="currentColor"
            stroke-linejoin="round"
            stroke-width="1.45"
            aria-hidden="true"
          >
            <path
              d="M6 56l47-19 40 17-47 19zM21 61l46-19M66 64 23 48m14 19 42-18M81 60 39 43"
              opacity=".3"
            />
            <g v-if="m.key === 'issues'">
              <path
                d="M29 18h42v41H29zM41 14h18v9H41zM36 32l3 3 6-6m-9 14 3 3 6-6m3-7h16m-16 11h7"
                fill="var(--f-panel)"
              />
              <circle cx="68" cy="51" r="13" fill="var(--f-panel)" />
              <path d="M68 43v10m0 3v2" stroke-width="3" />
            </g>
            <path
              v-else
              d="M15 48V29l19 8v-9l19 7v23zM53 58l29-12V32L53 44M82 32l-10-4V12l-9-3v15l-13-4-16 8M34 37l-3-2m34-10 7 3M15 29l24-10 8 3M21 38l6 3v5l-6-3zm12 5 6 3v5l-6-3zm26 3 17-7"
              fill="var(--f-soft)"
            />
          </svg>
        </button>
      </div>

      <div class="board-grid">
        <ProductionBoardCharts
          v-if="!detail"
          :batches="batches"
          :insights="insights"
          :selected="filterKey"
          :now="now"
          :analysis="scene === 'analysis'"
          @pick="pick"
        />
        <section v-if="!detail" class="pane main-flow">
          <header class="pane-title">
            <h2>
              {{
                scene === "quality"
                  ? "质量与放行"
                  : scene === "analysis"
                    ? "生产分析"
                    : "生产动态流转"
              }}
            </h2>
            <div class="scenes">
              <button
                v-for="s in boardScenes"
                :key="s.key"
                :aria-pressed="scene === s.key"
                @click="switchScene(s.key)"
              >
                {{ s.label }}
              </button>
            </div>
          </header>
          <ProductionSceneSummary
            v-if="scene === 'quality' || scene === 'analysis'"
            :scene="scene"
            :batches="batches"
            :insights="insights"
            :now="now"
            @open="show"
            @pick="pick"
          />
          <ProductionFlowMap
            v-else
            :batches="batches"
            :routes="routes"
            :mode="scene"
            :selected="filterKey"
            :affected="affected"
            @pick="pick"
            @open="show"
          />
        </section>
        <ProductionAlarmFocus
          :alarms="alarms"
          :focus-id="focusId"
          @open="show"
        />
        <section class="pane progress">
          <header class="pane-title">
            <h2>
              现场批次进度
              <small
                >{{ filterName || "全部环节" }} ·
                {{ displayRows.length }} 批</small
              >
            </h2>
            <div class="filters">
              <button
                v-if="filterKey || query || shop || product || place"
                @click="clearFilters"
              >
                清除筛选
              </button>
              <input
                v-model="query"
                type="search"
                placeholder="产品、批号、设备"
                aria-label="产品、批号、设备"
                @focus="stopTour"
              />
              <button v-if="!detail" @click="switchDetail(true)">
                展开明细 ↗
              </button>
              <template v-else-if="!previewData">
                <a v-if="data.canSubmit" href="#/production">岗位填报</a>
                <a v-if="data.canManage" href="#/production/admin">批次管理</a>
              </template>
            </div>
          </header>
          <div v-if="detail" class="filters secondary-filters">
            <select v-model="shop" aria-label="生产车间">
              <option value="">全部生产车间</option>
              <option v-for="w in workshops" :key="w">{{ w }}</option>
            </select>
            <select v-model="place" aria-label="当前位置">
              <option value="">全部位置</option>
              <option v-for="w in locations" :key="w">{{ w }}</option>
            </select>
            <select v-model="product" aria-label="产品">
              <option value="">全部产品</option>
              <option v-for="w in products" :key="w">{{ w }}</option>
            </select>
            <button
              :aria-pressed="filterKey === 'stored'"
              @click="pick('stored', '已正式入库')"
            >
              已正式入库
            </button>
          </div>
          <div class="board-scroll" ref="rowsPanel">
            <table>
              <thead>
                <tr>
                  <th>产品 / 批号</th>
                  <th>原车间 → 当前位置</th>
                  <th>当前工序</th>
                  <th>设备或罐号</th>
                  <th>工序停留</th>
                  <th>状态</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="b in displayRows" :key="b.id" @click="show(b.id)">
                  <td>
                    <button
                      class="batch-link"
                      @click.stop="
                        stopTour();
                        show(b.id);
                      "
                    >
                      <b>{{ b.productName }}</b> <small>{{ b.batchNo }}</small>
                    </button>
                  </td>
                  <td>
                    <small>{{ b.workshop }} → </small>{{ b.location }}
                  </td>
                  <td>
                    <b>{{ b.nodeName }}</b>
                    <small v-if="materialStage(b)">{{
                      materialStage(b)
                    }}</small>
                    <template v-if="b.pickingState === 'PARTIAL'">
                      <small class="warn" v-for="m in b.materials" :key="m.id"
                        >{{ m.name }} · 已收 {{ m.received }} / 待交
                        {{ m.remaining }} {{ m.unit }}</small
                      >
                    </template>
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
                      class="badge warn"
                      @click.stop="show(b.id)"
                    >
                      异常待办 {{ b.openIssues.length }} 项
                    </button>
                    <span v-if="affected.has(b.id)" class="badge red"
                      >设备报警</span
                    >
                    <span
                      v-if="!b.openIssues?.length && !affected.has(b.id)"
                      class="badge"
                      >{{
                        b.stage === "stored"
                          ? "已入库"
                          : b.pickingState === "PARTIAL"
                            ? "部分交接"
                            : b.stage === "qa"
                              ? "放行登记"
                              : "跟踪中"
                      }}</span
                    >
                  </td>
                </tr>
              </tbody>
            </table>
            <p v-if="!displayRows.length" class="empty">
              {{
                batches.length ? "当前筛选下暂无批次。" : "尚未建立生产批次。"
              }}
            </p>
          </div>
        </section>
        <section class="pane timeline">
          <header class="pane-title">
            <h2>生产动态</h2>
            <small>{{
              previewData ? "模拟事件" : "全厂 · 每 30 秒刷新"
            }}</small>
          </header>
          <div class="board-scroll">
            <button
              v-for="e in feed"
              :key="e.id"
              class="event"
              :data-kind="e.kind"
              :disabled="!e.canOpen"
              @click="show(e.batchId, e.alarmId)"
              :title="stamp(e.at) + ' ' + e.label"
            >
              <time>{{ e.shortTime }}</time>
              <span
                >{{ lookup.get(e.batchId || "")?.batchNo || "批号待核对" }} ·
                {{ e.shortLabel }}</span
              >
            </button>
            <p v-if="!insights?.events.length" class="empty">
              {{ insights ? "暂无生产事件" : "生产动态暂不可用" }}
            </p>
          </div>
        </section>
      </div>
    </template>
    <p v-else-if="!error" role="status">正在读取生产批次…</p>
    <dialog
      ref="modal"
      aria-label="生产记录详情"
      @click="$event.target === modal && modal?.close()"
    >
      <article>
        <header>
          <h2>
            {{
              current
                ? current.productName + " · " + current.batchNo
                : "设备报警详情"
            }}
          </h2>
          <button @click="modal?.close()">关闭</button>
        </header>
        <template v-if="current">
          <ol
            v-if="adjacentSteps.length"
            class="batch-track"
            aria-label="本批工序位置"
          >
            <li
              v-for="n in adjacentSteps"
              :key="n.key"
              :aria-current="n.key === current.nodeKey ? 'step' : undefined"
            >
              <small>{{ n.label }}</small
              ><b>{{ n.name }}</b>
            </li>
          </ol>
          <dl>
            <dt>原生产车间</dt>
            <dd>{{ current.workshop }}</dd>
            <dt>当前工序</dt>
            <dd>{{ current.nodeName }}</dd>
            <dt>当前所在位置</dt>
            <dd>{{ current.location }}</dd>
            <dt>当前工序已停留</dt>
            <dd>
              {{
                current.stage === "stored"
                  ? "已入库"
                  : timeInStep(entered.get(current.id), now)
              }}
            </dd>
            <dt>设备或罐号</dt>
            <dd>{{ current.equipment || "尚未登记" }}</dd>
            <dt>全检结论</dt>
            <dd>
              {{ current.qcResult || "尚未确认"
              }}{{ current.qcDocumentNo ? " · " + current.qcDocumentNo : "" }}
            </dd>
          </dl>
          <section v-if="current.pickingState">
            <h3>物料交接</h3>
            <p>{{ pickLabels[current.pickingState] }}</p>
            <p v-for="m in current.materials">
              {{ m.name }} · 计划 {{ m.planned }} {{ m.unit }} · 已收
              {{ m.received }} {{ m.unit }} ·
              {{ current.pickingState === "CHECKED" ? "未领" : "待交" }}
              {{ m.remaining }} {{ m.unit }}
            </p>
            <h3>异常待办（{{ current.openIssues?.length || 0 }}）</h3>
            <p v-for="i in current.openIssues">
              {{ i.description }} · {{ i.assignee }} ·
              {{ i.decision || "待处理" }}
            </p>
          </section>
          <details v-if="route" class="journey">
            <summary>{{ route.name }} · 查看适用节点</summary>
            <ol>
              <li
                v-for="n in route.nodes"
                :key="n.key"
                :class="{ 'board-step': n.key === current.nodeKey }"
              >
                {{ n.name }}{{ n.key === current.nodeKey ? "（当前）" : "" }}
              </li>
            </ol>
          </details></template
        >
        <h3>{{ current ? "关联报警" : "报警记录" }}</h3>
        <div
          v-for="a in records"
          :key="a.id"
          class="alarm-card"
          :class="{ highlight: a.id === equipmentAlarm }"
        >
          <b
            >{{ a.sampleAlarm ? "模拟报警 · " : "" }}{{ a.equipment }} ·
            {{ a.instrument }} · {{ a.active ? "未恢复" : "已恢复" }}</b
          >
          <p>
            {{ a.workshop }} · {{ a.nodeName || "工序待核对" }} ·
            {{ a.batchNo || "批号待核对" }}
          </p>
          <p>
            触发 {{ a.value }} {{ a.unit }} /
            {{ a.direction === "HIGH" ? "上限" : "下限" }} {{ a.limitValue }}
            {{ a.unit }}
          </p>
          <small
            >{{ stamp(a.occurredAt)
            }}{{ a.resolvedAt ? " · 恢复 " + stamp(a.resolvedAt) : "" }}</small
          >
        </div>
        <p v-if="!records.length">尚无关联报警记录。</p>
      </article>
    </dialog>
  </section>
</template>

<style scoped src="./productionBoard.css"></style>
