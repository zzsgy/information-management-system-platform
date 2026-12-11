<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from "vue";
import ProductionMetricArt from "./ProductionMetricArt.vue";
import ProductionRouteMap from "./ProductionRouteMap.vue";
import ProductionAlarmFocus from "./ProductionAlarmFocus.vue";
import Icon from "../preview/PlatformIcon.vue";
import brandWhite from "./assets/biolink-logo-white.png";
import brand from "./assets/biolink-logo.png";
import {
  getProductionOverview,
  pickLabels,
  materialStage,
  type ProductionOverview,
} from "./productionApi";

/** 离线设计预览可以传入试用快照；平台路由直接读取已登录用户的生产概览。 */
const props = defineProps<{ previewData?: ProductionOverview }>();
/** 业务阶段来自路线配置，待检、全检与 QA 放行分别按具体节点展示。 */
const stages = [
  { code: "prep", name: "指令与领料" },
  { code: "prod", name: "车间生产" },
  { code: "pack", name: "B15 分装" },
  { code: "inspect", name: "待检与全检" },
  { code: "qa", name: "QA 放行" },
  { code: "stored", name: "正式入库" },
];
/** 大屏只读取已登记数据，暂无记录和读取失败分别展示。 */
const data = ref<ProductionOverview | null>(null),
  error = ref(""),
  lastRead = ref<Date | null>(null);
const shop = ref(""),
  product = ref(""),
  lane = ref(""),
  stage = ref(""),
  alarmOnly = ref(false);
const dark = ref(true),
  sound = ref(false),
  busy = ref(false),
  screen = ref<HTMLElement>(),
  modal = ref<HTMLDialogElement>();
const selected = ref(""),
  equipmentAlarm = ref(""),
  actionMessage = ref("");
const filtered = computed(() =>
  (data.value?.batches || []).filter(
    (b) =>
      (!shop.value || b.workshop === shop.value) &&
      (!product.value || b.productName === product.value),
  ),
);
const workshops = computed(() => [
  ...new Set(data.value?.routes.map((r) => r.workshop) || []),
]);
const shownRoutes = computed(() => (data.value?.routes || []).filter(r =>
  (!shop.value || r.workshop === shop.value) && (!product.value || filtered.value.some(b => b.routeCode === r.code)),
));
const products = computed(() => [
  ...new Set(
    data.value?.batches
      .filter((b) => !shop.value || b.workshop === shop.value)
      .map((b) => b.productName) || [],
  ),
]);
const openAlarms = computed(() =>
  (data.value?.alarms || []).filter((a) => a.active),
);
/** 共用设备可以尚未关联批号，筛选原生产车间时按已关联的批次归属统计。 */
const alarms = computed(() => {
  const batchIds = new Set(filtered.value.map((b) => b.id));
  return openAlarms.value.filter((a) =>
    a.batchId
      ? batchIds.has(a.batchId)
      : !product.value && (!shop.value || a.workshop === shop.value),
  );
});
const affected = computed(
  () => new Set(alarms.value.flatMap((a) => (a.batchId ? [a.batchId] : []))),
);
/** 数量跟随车间和产品筛选，与上方经营指标采用同一统计范围。 */
const sampleBatches = computed(() => filtered.value.filter((b) => b.isSample).length);
const sampleAlarms = computed(() => alarms.value.filter((a) => a.sampleAlarm).length);
const visible = computed(() =>
  filtered.value.filter(
    (b) =>
      (!stage.value || b.stage === stage.value) &&
      (!lane.value || b.routeCode === lane.value) &&
      (!alarmOnly.value || affected.value.has(b.id)),
  ),
);
const current = computed(() =>
  data.value?.batches.find((b) => b.id === selected.value),
);
const route = computed(() =>
  [...(data.value?.versions||[]),...(data.value?.routes||[])].find(r=>r.code===(current.value?.executionRoute||current.value?.routeCode)),
);
/** 只取当前批路线中相邻的工序，同名清洗步骤按节点键定位。 */
const adjacentSteps = computed(() => {
  const nodes = route.value?.nodes || [];
  const index = nodes.findIndex(n => n.key === current.value?.nodeKey);
  if (index < 0) return [];
  return nodes.slice(Math.max(0, index - 1), index + 2).map(n => ({
    ...n, label: n.key === current.value?.nodeKey ? "当前工序" : n === nodes[index - 1] ? "上一工序" : "下一工序",
  }));
});
const records = computed(() =>
  (data.value?.alarms || []).filter((a) =>
    selected.value
      ? a.batchId === selected.value
      : a.id === equipmentAlarm.value,
  ),
);
const kpis = computed(() => [
  {
    key: "active",
    title: "跟踪中批次",
    n: filtered.value.filter((b) => b.stage !== "stored").length,
    unit: "批",
    hint: "从生产指令到正式入库",
  },
  {
    key: "stored",
    title: "已正式入库",
    n: filtered.value.filter((b) => b.stage === "stored").length,
    unit: "批",
    hint: "按当前车间和产品累计",
  },
  {
    key: "qc",
    title: "待检与全检",
    n: filtered.value.filter((b) => b.stage === "inspect").length,
    unit: "批",
    hint: "查看待检区及全检节点",
  },
  {
    key: "attention",
    title: "未恢复报警",
    n: alarms.value.length,
    unit: "条",
    hint:
      "涉及 " +
      affected.value.size +
      " 批 · " +
      alarms.value.filter((a) => !a.batchId).length +
      " 条待关联",
  },
]);
let timer: ReturnType<typeof setInterval> | undefined;
let pending: AbortController | undefined;
let audio: AudioContext | undefined;

/** 后台刷新不触发用户活跃续期，新报警只在主动开启声音后提醒一次。 */
async function refresh(manual = false) {
  if (busy.value || (!manual && document.hidden)) return;
  const request = new AbortController();
  pending = request;
  busy.value = true;
  try {
    const before = data.value && new Set(openAlarms.value.map((a) => a.id));
    const updated = props.previewData ?? await getProductionOverview(request.signal, manual);
    if (request.signal.aborted) return;
    data.value = updated;
    lastRead.value = new Date();
    error.value = "";
    if (
      before &&
      sound.value &&
      audio &&
      alarms.value.some((a) => !before.has(a.id))
    ) {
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
    if (!request.signal.aborted)
      error.value =
        failure instanceof Error ? failure.message : "读取生产记录失败";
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
  selected.value = batchId || "";
  equipmentAlarm.value = alarmId;
  modal.value?.showModal();
}
function stageFilter(code: string) {
  const repeat = !lane.value && stage.value === code;
  lane.value = "";
  alarmOnly.value = false;
  inProcess.value = false;
  stage.value = repeat ? "" : code;
}
function metricFilter(code: string) {
  if (code === "attention") {
    lane.value = "";
    stage.value = "";
    alarmOnly.value = !alarmOnly.value;
  } else if (code === "active") {
    lane.value = "";
    stage.value = "";
    alarmOnly.value = false;
    inProcess.value = !inProcess.value;
    return;
  } else {
    stageFilter(code === "qc" ? "inspect" : "stored");
  }
  inProcess.value = false;
}
const inProcess = ref(false);
const displayRows = computed(() =>
  inProcess.value
    ? visible.value.filter((b) => b.stage !== "stored")
    : visible.value,
);
function clearFilters() {
  lane.value = "";
  stage.value = "";
  alarmOnly.value = false;
  inProcess.value = false;
}
/** 点路线节点时联动下方台账；再点同一节点恢复全部环节。 */
function pickStation(routeCode: string, stageCode: string) {
  const repeat = lane.value === routeCode && stage.value === stageCode;
  clearFilters();
  if (!repeat) {
    lane.value = routeCode;
    stage.value = stageCode;
  }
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
  clearFilters();
});
watch(product, clearFilters);
function resume() {
  if (!document.hidden) void refresh();
}
onMounted(() => {
  try {
    dark.value =
      localStorage.getItem("ims.production.screen.theme") !== "light";
  } catch {
    /* 默认采用深海蓝。 */
  }
  void refresh(true);
  if (!props.previewData) {
    timer = setInterval(() => void refresh(), 30000);
    document.addEventListener("visibilitychange", resume);
  }
});
onUnmounted(() => {
  clearInterval(timer);
  pending?.abort();
  document.removeEventListener("visibilitychange", resume);
  if (audio) void audio.close();
});
</script>

<template>
  <section ref="screen" class="production-board" :class="{ day: !dark }">
    <header class="board-heading">
      <div class="board-brand"><img :src="dark ? brandWhite : brand" alt="BIO-LINK 百林科" /><h1>生产经营总览</h1></div>
      <nav aria-label="大屏操作">
        <a v-if="!previewData" href="#/home"><Icon name="home" :size="15"/> 工作台</a>
        <a v-if="!previewData && data?.canSubmit" href="#/production">岗位填报</a
        ><a v-if="!previewData && data?.canManage" href="#/production/admin">批次管理</a>
        <button @click="toggleTheme"><Icon name="sun" :size="15"/>
          {{ dark ? "切换浅色" : "切换深海蓝" }}</button
        ><button v-if="!previewData" :aria-pressed="sound" @click="toggleSound">
          提示音{{ sound ? "开" : "关" }}
        </button>
        <button @click="fullScreen">全屏</button
        ><button v-if="!previewData" :disabled="busy" @click="refresh(true)">刷新</button>
      </nav>
    </header>
    <p v-if="error" class="board-error" role="alert">
      {{ error }}{{ data ? "。当前保留上次成功读取的记录。" : "" }}
    </p>
    <p v-if="actionMessage" role="status">{{ actionMessage }}</p>
    <template v-if="data">
      <div class="controls">
        <div class="read-status" :class="{ stale: error }"><i aria-hidden="true"></i>{{ previewData ? '本地试用预览' : error ? '刷新失败' : '数据已更新' }}
          <time v-if="!previewData && lastRead">{{ stamp(lastRead) }}</time><small v-if="!previewData">每 30 秒刷新</small></div>
        <label
          >生产车间
          <select v-model="shop">
            <option value="">全部车间</option>
            <option v-for="w in workshops" :key="w">{{ w }}</option>
          </select></label
        >
        <label
          >产品
          <select v-model="product">
            <option value="">全部产品</option>
            <option v-for="p in products" :key="p">{{ p }}</option>
          </select></label
        >
      <p v-if="sampleBatches || sampleAlarms" class="board-note sample-note">
        当前统计含试用数据：{{ sampleBatches }} 批，{{ sampleAlarms }} 条未恢复报警。
      </p>
      </div>
      <div class="metrics">
        <button
          v-for="m in kpis"
          :key="m.key"
          :data-metric="m.key"
          :aria-pressed="m.key === 'active' ? inProcess : m.key === 'attention' ? alarmOnly : !lane && stage === (m.key === 'qc' ? 'inspect' : 'stored')"
          @click="metricFilter(m.key)"
        >
          <span>{{ m.title }}</span
          ><strong :key="m.n"
            >{{ m.n }}<small>{{ m.unit }}</small></strong
          ><small>{{ m.hint }}</small
          ><ProductionMetricArt :kind="m.key" />
        </button>
      </div>
      <div class="command-panels">
        <ProductionRouteMap :routes="shownRoutes" :batches="filtered" :stages="stages" :affected="affected"
          :selected-route="lane" :selected-stage="stage" @pick="pickStation" @stage="stageFilter" @open="show"/>
        <ProductionAlarmFocus :alarms="alarms" @open="show"/>
      </div>
      <div class="board-panels">
        <section class="board-pane">
          <div class="pane-title">
            <h2>现场批次进度</h2>
            <button
              v-if="stage || alarmOnly || inProcess"
              @click="clearFilters"
            >
              清除环节筛选
            </button>
          </div>
          <p class="board-note">
            {{
              alarmOnly
                ? "有未恢复报警的批次"
                : inProcess
                  ? "跟踪中批次"
                  : stages.find((s) => s.code === stage)?.name || "全部环节"
            }}
            · {{ displayRows.length }} 批
            <span v-if="lane"> · {{ shownRoutes.find(r => r.code === lane)?.name }}</span>
          </p>
          <div class="board-scroll">
            <table>
              <thead>
                <tr>
                  <th>产品 / 批号</th>
                  <th>当前工序 / 位置</th>
                  <th>设备或罐号</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="b in displayRows" :key="b.id">
                  <td>
                    <button class="batch-link" @click="show(b.id)">
                      {{ b.productName
                      }}<small>{{ b.workshop }} · {{ b.batchNo }}</small>
                    </button>
                  </td>
                  <td>
                    <b class="board-step">{{ b.nodeName }}</b
                    ><small>{{ b.location }}</small><small v-if="materialStage(b)">{{materialStage(b)}}</small>
                    <small v-if="b.pickingState==='PARTIAL'" v-for="m in b.materials">{{m.name}} · 已收 {{m.received}} / 待交 {{m.remaining}} {{m.unit}}</small>
                    <button v-if="b.openIssues?.length" class="batch-link alarm-text" @click="show(b.id)">异常待办 {{b.openIssues.length}} 项</button>
                  </td>
                  <td>
                    {{ b.equipment || "—"
                    }}<small v-if="affected.has(b.id)" class="alarm-text"
                      >设备报警</small
                    >
                  </td>
                </tr>
              </tbody>
            </table>
            <p v-if="!displayRows.length" class="board-empty">
              {{
                data.batches.length
                  ? "当前筛选下暂无批次。"
                  : "尚未建立生产批次。"
              }}
            </p>
          </div>
        </section>
        <section class="board-pane">
          <div class="pane-title">
            <h2>设备仪表报警</h2>
            <b class="alarm-text">{{ alarms.length }} 条</b>
          </div>
          <p class="board-note">当前未恢复 · 读数为报警触发时的记录</p>
          <div class="board-scroll alarm-list">
            <button
              v-for="a in alarms"
              :key="a.id"
              @click="show(a.batchId, a.id)"
            >
              <strong>{{ a.sampleAlarm ? "模拟报警 · " : "" }}{{ a.equipment }} · {{ a.instrument }}</strong
              ><span
                >{{ a.workshop }} · {{ a.batchNo || "批号待核对" }} ·
                {{ a.nodeName || "工序待核对" }}</span
              >
              <span
                ><b class="alarm-text">触发 {{ a.value }} {{ a.unit }}</b> /
                {{ a.direction === "HIGH" ? "上限" : "下限" }}
                {{ a.limitValue }} {{ a.unit }}</span
              ><small>{{ stamp(a.occurredAt) }}</small>
            </button>
            <p v-if="!alarms.length" class="board-empty">
              当前范围内没有已登记的未恢复报警。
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
          <ol v-if="adjacentSteps.length" class="batch-track" aria-label="本批工序位置">
            <li v-for="n in adjacentSteps" :key="n.key" :aria-current="n.key === current.nodeKey ? 'step' : undefined">
              <small>{{ n.label }}</small><b>{{ n.name }}</b>
            </li>
          </ol>
          <dl>
            <dt>原生产车间</dt>
            <dd>{{ current.workshop }}</dd>
            <dt>当前工序</dt>
            <dd>{{ current.nodeName }}</dd>
            <dt>当前所在位置</dt>
            <dd>{{ current.location }}</dd>
            <dt>设备或罐号</dt>
            <dd>{{ current.equipment || "尚未登记" }}</dd>
            <dt>全检结论</dt>
            <dd>
              {{ current.qcResult || "尚未确认"
              }}{{ current.qcDocumentNo ? " · " + current.qcDocumentNo : "" }}
            </dd>
          </dl>
          <section v-if="current.pickingState"><h3>物料交接</h3><p>{{pickLabels[current.pickingState]}}</p>
            <p v-for="m in current.materials">{{m.name}} · 计划 {{m.planned}} {{m.unit}} · 已收 {{m.received}} {{m.unit}} · {{current.pickingState==='CHECKED'?'未领':'待交'}} {{m.remaining}} {{m.unit}}</p>
            <h3>异常待办（{{current.openIssues?.length||0}}）</h3><p v-for="i in current.openIssues">{{i.description}} · {{i.assignee}} · {{i.decision||"待处理"}}</p>
          </section>
          <details v-if="route">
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
        <div v-for="a in records" :key="a.id" class="alarm-card">
          <b
            >{{ a.sampleAlarm ? "模拟报警 · " : "" }}{{ a.equipment }} · {{ a.instrument }} ·
            {{ a.active ? "未恢复" : "已恢复" }}</b
          >
          <p>
            {{ a.nodeName || "工序待核对" }} · {{ a.batchNo || "批号待核对" }}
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
