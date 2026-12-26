<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from "vue";
import { api, ApiError } from "./api";
import { productionWriter, productionTime } from "./productionApi";
import ProductionTrend from "./ProductionTrend.vue";
import ProductionBatches from "./ProductionBatches.vue";

/** 指标归属确定的路线版本，同名工序按显示序号和表单区分。 */
interface Metric {
  id: string; name: string; unit: string | null; nodeKey: string; executionSite: string;
  displayNo: string; nodeName: string; formName: string; routeCode: string; productName: string; productVersion: number | null;
}
interface Point { id: string; routeCode: string; nodeKey: string; tag: string; deviceCode: string }
interface Limits { lowLimit: string | null; highLimit: string | null; unit: string | null }
interface Rule extends Limits {
  id: string; metricId: string; pointId: string | null; version: number; enabled: boolean; validFrom: string;
  validUntil: string | null; author: string; tag: string | null; deviceCode: string | null;
}
interface Directory { metrics: Metric[]; points: Point[]; rules: Rule[]; canManage: boolean; canHandle: boolean }
const actions = { ACK: "确认报警", NOTE: "添加备注", DONE: "标记已处理" };
type Action = keyof typeof actions;
/** 保留触发时的值和界限，当前值仅用于对照，不覆盖原始证据。 */
interface Alert extends Limits {
  id: string; direction: "HIGH" | "LOW"; triggerValue: string; triggeredAt: string; status: "NEW" | "ACK" | "DONE";
  version: number; batchNo: string; productName: string; executionSite: string; nodeName: string; displayNo: string;
  metricId: string; metricName: string; formName: string; equipmentSnapshot: string | null; pointTag: string | null;
  corrected: boolean; rev: number; ruleVersion: number; measuredAt: string; currentValue: string; currentRev: number;
}
interface Detail extends Alert {
  actions: { seq: number; action: Action; note: string; actedAt: string; operator: string }[];
}
const tabs = ["待处理", "来源已更正", "已处理", "阈值规则", "历史趋势", "历史批次"] as const;
type Tab = typeof tabs[number];
const tab = ref<Tab>("待处理");
const directory = ref<Directory>(), pending = ref<Alert[]>([]), handled = ref<Alert[]>([]);
const detail = ref<Detail>(), note = ref(""), selected = ref("");
const live = computed(() => pending.value.filter(item => !item.corrected));
const corrected = computed(() => pending.value.filter(item => item.corrected));
const list = computed(() => tab.value === "待处理" ? live.value : tab.value === "来源已更正" ? corrected.value : handled.value);
const monitor = computed(() => ["待处理", "来源已更正", "已处理"].includes(tab.value));
const demo = ref(false);
const error = ref(""), success = ref(""), denied = ref(false), busy = ref(false);
const last = ref(""), offline = ref(false);
const write = productionWriter();
let poll = 0, loading = false;
function expire() {
  denied.value = true;
  window.clearInterval(poll);
  directory.value = detail.value = undefined;
  pending.value = handled.value = [];
  low.value = high.value = note.value = "";
}
function failure(e: unknown) {
  if (e instanceof ApiError && [401, 403].includes(e.status)) expire();
  else error.value = (e as Error).message;
}
function range(s: Limits) {
  return (s.lowLimit === null ? "≤ " + s.highLimit : s.highLimit === null ? "≥ " + s.lowLimit : s.lowLimit + " – " + s.highLimit)
    + " " + (s.unit || "");
}
async function selectAlert(id: string) {
  if (id !== selected.value) {
    selected.value = id;
    detail.value = undefined;
    note.value = "";
    error.value = "";
  }
  if (!id) return;
  try {
    const data = await api<Detail>("/production/leader/alerts/" + id, {}, false);
    if (selected.value === id && !denied.value) detail.value = data;
  } catch (e) {
    if (selected.value === id) { detail.value = undefined; failure(e); }
  }
}
async function loadDirectory() {
  const data = await api<Directory>("/production/leader/rules", {}, false);
  if (denied.value) return;
  directory.value = data;
  if (!products.value.has(route.value)) route.value = data.metrics[0]?.routeCode || "";
  if (!metrics.value.some(m => m.id === metricId.value)) metricId.value = metrics.value[0]?.id || "";
  resetLimits();
}
// 预警更新成功后，批次页按同一节奏刷新。不覆盖正在输入的规则和处理备注，也不延长登录时间。
async function refresh() {
  if (loading || denied.value || busy.value) return;
  loading = true;
  try {
    if (!directory.value) await loadDirectory();
    const data = await api<{items: Alert[]}>("/production/leader/alerts", {}, false);
    if (denied.value) return;
    pending.value = data.items;
    if (tab.value === "已处理") {
      const past = await api<{items: Alert[]}>("/production/leader/alerts?done=true", {}, false);
      if (!denied.value) handled.value = past.items;
    }
    last.value = new Date().toLocaleTimeString("zh-CN", { hour12: false, timeZone: "Asia/Shanghai" });
    offline.value = false;
    if (monitor.value && !denied.value) {
      const item = list.value.find(a => a.id === selected.value) || list.value[0];
      if (!item || item.id !== detail.value?.id || item.version !== detail.value.version || item.currentRev !== detail.value.currentRev)
        await selectAlert(item?.id || "");
    }
  } catch (e) {
    offline.value = true;
    if (e instanceof ApiError && [401, 403].includes(e.status)) expire();
  } finally { loading = false; }
}
onMounted(() => { void refresh(); poll = window.setInterval(refresh, 5000); });
onUnmounted(() => window.clearInterval(poll));

const route = ref(""), metricId = ref(""), point = ref(""), low = ref(""), high = ref("");
const products = computed(() => new Map(directory.value?.metrics.map(m => [m.routeCode,
  m.executionSite + " · " + m.productName + (m.productVersion ? " · V" + m.productVersion : " · " + m.routeCode)])));
const metrics = computed(() => directory.value?.metrics.filter(m => m.routeCode === route.value) || []);
const metric = computed(() => metrics.value.find(m => m.id === metricId.value));
const points = computed(() => {
  const found = new Map<string, string>();
  for (const p of directory.value?.points || []) {
    if (p.routeCode === route.value && p.nodeKey === metric.value?.nodeKey) found.set(p.id, p.deviceCode + " · " + p.tag);
  }
  for (const r of directory.value?.rules || []) {
    if (r.metricId === metricId.value && r.pointId && !found.has(r.pointId))
      found.set(r.pointId, r.deviceCode + " · " + r.tag + "（仅查阅和停用）");
  }
  return found;
});
const versions = computed(() => directory.value?.rules.filter(r => r.metricId === metricId.value && (r.pointId || "") === point.value) || []);
const current = computed(() => versions.value.find(r => !r.validUntil));
function resetLimits() {
  low.value = current.value?.lowLimit ?? "";
  high.value = current.value?.highLimit ?? "";
}
watch(metricId, () => { point.value = ""; resetLimits(); success.value = error.value = ""; });
watch(point, () => { resetLimits(); success.value = error.value = ""; });
async function changeTab(t: Tab, target?: string) {
  tab.value = t;
  demo.value = false;
  await selectAlert("");
  success.value = error.value = "";
  try {
    if (monitor.value) { await refresh(); return; }
    if (t === "历史批次") return;
    await loadDirectory();
    if (target) {
      const found = directory.value?.metrics.find(m => m.id === target);
      if (found) { route.value = found.routeCode; metricId.value = found.id; }
    }
  } catch (e) { failure(e); }
}
async function saveRule(enabled: boolean) {
  busy.value = true;
  success.value = error.value = "";
  try {
    await write("/leader/rules", "POST", {
      metricId: metricId.value, pointId: point.value || null, version: current.value?.version || 0, enabled,
      lowLimit: enabled ? low.value : current.value?.lowLimit, highLimit: enabled ? high.value : current.value?.highLimit,
    });
    await loadDirectory();
    success.value = enabled ? "规则已生效" : "规则已停用";
  } catch (e) { failure(e); }
  finally { busy.value = false; }
}
async function handle(action: Action) {
  const item = detail.value!;
  busy.value = true;
  success.value = error.value = "";
  try {
    await write("/leader/alerts/" + item.id + "/actions", "POST", { action, version: item.version, note: note.value });
    note.value = "";
    success.value = item.batchNo + " · " + actions[action] + "成功";
  } catch (e) { failure(e); }
  finally { busy.value = false; }
  await refresh();
}
</script>

<template>
  <main class="leader" aria-label="领导预警大屏">
    <header>
      <div class="brand"><svg width="42" height="42" viewBox="0 0 42 42" aria-hidden="true">
        <rect width="42" height="42" rx="12" fill="#173f4b"/>
        <path d="M6 22H14L18 11L24 31L28 19L31 22H36" stroke="#75e6cc" stroke-width="2.5" stroke-linejoin="round" fill="none"/>
      </svg><div><h1>生产预警中心</h1><small>领导办公室 · 独立监测</small></div></div>
      <div class="sync" v-if="!denied">
        <span :class="{lost: offline}">{{ offline ? '刷新中断 · 正在重试' : last ? '预警每 5 秒刷新' : '正在连接' }}</span>
        {{ last ? '最近更新 ' + last : '' }}
        <button type="button" :disabled="busy" @click="refresh">立即刷新</button>
      </div>
      <a href="#/home">返回工作台 ↗</a>
    </header>
    <p v-if="denied" role="alert">登录已失效或查看权限已变更，请返回工作台重新登录。</p>
    <p v-else-if="!directory">{{ offline ? '暂时无法加载预警，正在重新连接…' : '正在读取授权范围…' }}</p>
    <template v-else>
      <nav aria-label="监测视图">
        <button v-for="t in tabs" :key="t" :aria-pressed="t === tab" :disabled="busy" @click="changeTab(t)">
          {{ t }} <b v-if="t === '待处理'">{{ live.length }}</b><b v-if="t === '来源已更正'">{{ corrected.length }}</b>
        </button>
        <button v-if="tab === '历史批次'" class="demo-toggle" @click="demo = !demo">
          {{ demo ? "退出模拟演示" : "查看模拟数据" }}
        </button>
      </nav>
      <p v-if="error" role="alert">{{ error }}</p>
      <p v-if="success" role="status">{{ success }}</p>
      <div v-if="monitor" class="inbox">
        <section class="panel queue">
          <div class="section-title">
            <h2>{{ tab }} <strong>{{ list.length }}</strong></h2>
            <span v-if="tab !== '已处理'">未确认 {{ list.filter(a => a.status === 'NEW').length }} · 已确认 {{ list.filter(a => a.status === 'ACK').length }}</span>
            <span v-else>按触发时间倒序</span>
          </div>
          <p v-if="!list.length" class="empty">{{ !last ? '加载中…' : offline ? '尚无可展示的缓存记录' : '暂无' + tab + '的预警' }}</p>
          <button v-for="a in list" :key="a.id" class="alert-row" :aria-pressed="a.id === selected" :disabled="busy" @click="selectAlert(a.id)">
            <div class="alert-text">
              <small>{{ a.executionSite }} · {{ a.productName }} · {{ a.batchNo }}</small>
              <strong>{{ a.metricName }} <em :class="{down: a.direction === 'LOW'}">{{ a.direction === 'HIGH' ? '超上限 ↑' : '低于下限 ↓' }}</em></strong>
              <small>{{ a.displayNo }} {{ a.nodeName }} · {{ a.pointTag || a.formName }}</small>
            </div>
            <div class="reading"><strong>{{ a.triggerValue }} <small>{{ a.unit }}</small></strong><small>范围 {{ range(a) }}</small></div>
            <div class="stamp"><span>{{ a.status === 'ACK' ? '已确认' : a.status === 'NEW' ? '未确认' : '已处理' }}</span>
              <small>{{ productionTime(a.triggeredAt) }}</small><small v-if="a.corrected">来源已更正</small></div>
          </button>
        </section>
        <aside class="panel">
          <div class="section-title"><h2>预警详情</h2><button :disabled="busy" v-if="detail" @click="changeTab('历史趋势', detail.metricId)">查看趋势 ↗</button></div>
          <template v-if="detail">
            <h3>{{ detail.metricName }} · {{ detail.batchNo }}</h3>
            <div class="values">
              <div><small>触发值 · V{{ detail.rev }}</small><strong>{{ detail.triggerValue }} {{ detail.unit }}</strong></div>
              <div><small>触发范围 · 规则 V{{ detail.ruleVersion }}</small><strong>{{ range(detail) }}</strong></div>
            </div>
            <p v-if="detail.corrected" class="revision">来源已更正 · 当前 V{{ detail.currentRev }} · {{ detail.currentValue }} {{ detail.unit }}</p>
            <dl>
              <dt>生产工序</dt><dd>{{ detail.executionSite }} · {{ detail.displayNo }} {{ detail.nodeName }}</dd>
              <dt>来源表单</dt><dd>{{ detail.formName }}</dd>
              <dt>设备位号</dt><dd>{{ detail.equipmentSnapshot || '无设备' }} {{ detail.pointTag }}</dd>
              <dt>实测时间</dt><dd>{{ productionTime(detail.measuredAt) }}</dd>
              <dt>触发时间</dt><dd>{{ productionTime(detail.triggeredAt) }}</dd>
            </dl>
            <fieldset v-if="directory.canHandle && detail.status !== 'DONE'" :disabled="busy">
              <label>处理备注<textarea v-model.trim="note" rows="2" maxlength="1200" placeholder="填写核实情况或处理说明"></textarea></label>
              <div class="controls">
                <button v-if="detail.status === 'NEW'" @click="handle('ACK')">确认报警</button>
                <button :disabled="!note" @click="handle('NOTE')">添加备注</button>
                <button class="accent" @click="handle('DONE')">标记已处理</button>
              </div>
            </fieldset>
            <h3>处理记录</h3>
            <p v-if="!detail.actions.length" class="hint">尚无处理记录</p>
            <article v-for="a in detail.actions" :key="a.seq">
              {{ actions[a.action] }} · {{ a.operator }} · <small>{{ productionTime(a.actedAt) }}</small>
              <p v-if="a.note">{{ a.note }}</p>
            </article>
          </template>
          <p v-else class="empty">{{ selected ? '正在读取详情…' : '选择一条预警查看详情' }}</p>
        </aside>
      </div>
      <ProductionBatches v-else-if="tab === '历史批次'" :key="String(demo)" :demo="demo" :refresh-key="last" @denied="expire" />
      <section v-else class="panel settings">
        <div class="section-title"><h2>{{ tab }}</h2><span>同一产品的各工艺版本分别展示</span></div>
        <p v-if="!products.size" class="empty">当前可见范围没有可用的数值指标。</p>
        <template v-else>
          <fieldset class="filters" :disabled="busy">
            <label>产品与版本<select v-model="route" @change="metricId = metrics[0].id">
              <option v-for="[code, name] in products" :key="code" :value="code">{{ name }}</option>
            </select></label>
            <label>工序 / 表单 / 指标<select v-model="metricId">
              <option v-for="m in metrics" :key="m.id" :value="m.id">{{ m.displayNo }} {{ m.nodeName }} / {{ m.formName }} / {{ m.name }} {{ m.unit }}</option>
            </select></label>
            <label v-if="tab === '阈值规则'">适用位号<select v-model="point">
              <option value="">通用规则</option><option v-for="[id, name] in points" :key="id" :value="id">{{ name }}</option>
            </select></label>
          </fieldset>
          <ProductionTrend v-if="tab === '历史趋势' && metricId" :metric-id="metricId" :key="metricId" @denied="expire" />
          <template v-else-if="metric">
            <h3>{{ metric.name }} · {{ current ? (current.enabled ? '生效中' : '已停用') + ' · V' + current.version : '未配置' }}</h3>
            <p class="hint">优先使用已启用的位号规则，其余按通用规则判定。等于界限视为正常。更改只影响后续新记录。</p>
            <form v-if="directory.canManage" @submit.prevent="saveRule(true)">
              <fieldset class="controls" :disabled="busy">
                <label>下限 {{ metric.unit }}<input v-model.trim="low" inputmode="decimal" placeholder="可留空" /></label>
                <label>上限 {{ metric.unit }}<input v-model.trim="high" inputmode="decimal" placeholder="可留空" /></label>
                <button type="submit" :disabled="!low && !high" class="accent">{{ current && !current.enabled ? '启用规则' : '保存规则' }}</button>
                <button v-if="current?.enabled" type="button" @click="saveRule(false)">停用规则</button>
              </fieldset>
            </form>
            <h3>规则版本</h3>
            <p v-if="!versions.length" class="hint">尚无规则版本</p>
            <article v-for="v in versions" :key="v.id" class="version">
              <strong>V{{ v.version }} · {{ v.enabled ? '启用' : '停用' }}</strong><span>{{ range(v) }}</span>
              <span>{{ v.author }}</span><small>{{ productionTime(v.validFrom) }} 至 {{ v.validUntil ? productionTime(v.validUntil) : '今' }}</small>
            </article>
          </template>
        </template>
      </section>
    </template>
  </main>
</template>

<style scoped src="./productionLeader.css"></style>
