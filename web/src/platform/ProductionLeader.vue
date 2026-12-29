<script setup lang="ts">
import type { TraceTarget } from "./productionTrace";
import type { TrendTarget } from "./productionMonitor";
import { processLabel } from "./productionStandards";
import { computed, onMounted, onUnmounted, ref, shallowRef, watch } from "vue";
import { api, ApiError } from "./api";
import { productionWriter, productionTime } from "./productionApi";
import ProductionTrend from "./ProductionTrend.vue";
import ProductionBatches from "./ProductionBatches.vue";

/** 大屏顶部负责切换视图，此处只展示授权内容。 */
const props = defineProps<{ history: boolean; session?:DemoSession; targetRule?:string; targetAlert?:{id:string;done:boolean;corrected?:boolean} }>();
const emit=defineEmits<{trace:[target:TraceTarget];trend:[target:TrendTarget];forward:[alert:Alert];simulate:[]}>();

import { actions, type Action, type Directory, type Limits, type Detail, type Alert } from "./productionLeader";
import type { DemoSession } from "./productionWallDemo";
const tabs = ["待处理", "来源已更正", "已处理", "阈值规则", "历史趋势"] as const;
type Tab = typeof tabs[number];
const tab = ref<Tab>(props.targetRule ? "阈值规则" : props.targetAlert?.done ? "已处理" : props.targetAlert?.corrected ? "来源已更正" : "待处理");
const directory = ref<Directory>(), pending = ref<Alert[]>([]), handled = ref<Alert[]>([]);
const detail = ref<Detail>(), note = ref(""), selected = ref(props.targetAlert?.id || "");
const demo = defineModel<boolean>("demo", { required: true });
/** 只改本次演示的副本。页签内切换保留操作，离开演示时随组件销毁。 */
const demoAlerts = ref<Detail[]>(props.session?.alerts ?? []);
const openAlerts = computed(() => demo.value ? demoAlerts.value.filter(a => a.status !== "DONE") : pending.value);
const doneAlerts = computed(() => demo.value ? demoAlerts.value.filter(a => a.status === "DONE") : handled.value);
const live = computed(() => openAlerts.value.filter(item => !item.corrected));
const corrected = computed(() => openAlerts.value.filter(item => item.corrected));
const list = computed(() => tab.value === "待处理" ? live.value : tab.value === "来源已更正" ? corrected.value : doneAlerts.value);
const monitor = computed(() => ["待处理", "来源已更正", "已处理"].includes(tab.value));
/** 样例详情、规则和趋势始终来自同一组离线数据。 */
const preview = shallowRef<Pick<DemoSession,"directory"|"trends"> | typeof import("./productionAlertDemo") | undefined>(props.session);
const historyRefresh = ref(0);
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
  if (preview.value) {
    success.value = "";
    detail.value = demoAlerts.value.find(a => a.id === id);
    return;
  }
  try {
    const data = await api<Detail>("/production/leader/alerts/" + id, {}, false);
    if (selected.value === id && !denied.value) detail.value = data;
  } catch (e) {
    if (selected.value === id) { detail.value = undefined; failure(e); }
  }
}
async function loadDirectory() {
  const data: Directory = preview.value?.directory ?? await api<Directory>("/production/leader/rules", {}, false);
  if (denied.value) return;
  if (!directory.value && props.targetRule) {
    const wanted = data.metrics.find(m=>m.id===props.targetRule);
    if(wanted) { route.value=wanted.routeCode; metricId.value=wanted.id; }
    else error.value="此记录项已不在可见范围，请重新选择。";
  }
  directory.value = data;
  if (!products.value.has(route.value)) route.value = data.metrics[0]?.routeCode || "";
  if (!metrics.value.some(m => m.id === metricId.value)) metricId.value = metrics.value[0]?.id || "";
  resetLimits();
}
// 只刷新当前视图，查历史不读取预警和规则，后台轮询不延长登录时间。
async function refresh() {
  if (loading || denied.value || busy.value) return;
  if (props.history) {
    historyRefresh.value++;
    return;
  }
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
onMounted(async () => {
  if (demo.value) {
    if (props.history) return;
    try {
      if(!props.session)preview.value = await import("./productionAlertDemo");
      await loadDirectory();
      if(props.session) {
        if(monitor.value)await selectAlert(list.value.find(a=>a.id===selected.value)?.id || list.value[0]?.id || "");
      }
      else await resetDemo();
    } catch {
      error.value = "模拟数据加载失败，请退出演示后重试。";
    }
    return;
  }
  if (!props.history) void refresh();
  poll = window.setInterval(refresh, 5000);
});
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
const severeLow = ref(""), severeHigh = ref(""), stale = ref<number | string>("");
function resetLimits() {
  severeLow.value = current.value?.severeLow ?? "";
  severeHigh.value = current.value?.severeHigh ?? "";
  stale.value = current.value?.staleMinutes ?? "";
  low.value = current.value?.lowLimit ?? "";
  high.value = current.value?.highLimit ?? "";
}
watch(metricId, () => { point.value = ""; resetLimits(); success.value = error.value = ""; });
watch(point, () => { resetLimits(); success.value = error.value = ""; });
// 同一指标可能有多个批次或多次记录，演示趋势先选中触发预警的那次实测。
const previewReading = ref("");
async function changeTab(t: Tab, target?: Alert) {
  previewReading.value = demo.value && target ? target.readingId : "";
  tab.value = t;
  await selectAlert("");
  success.value = error.value = "";
  try {
    if (monitor.value) {
      if (preview.value) await selectAlert(list.value[0]?.id || "");
      else await refresh();
      return;
    }
    await loadDirectory();
    if (target) {
      const found = directory.value?.metrics.find(m => m.id === target.metricId);
      if (found) { route.value = found.routeCode; metricId.value = found.id; }
    }
  } catch (e) { failure(e); }
}
async function resetDemo() {
  // 动态导入的模块会被缓存，不能直接修改其中的处理流水。
  demoAlerts.value = structuredClone((await import("./productionAlertDemo")).alerts);
  await changeTab("待处理");
}
async function saveRule(enabled: boolean) {
  busy.value = true;
  success.value = error.value = "";
  try {
    const input = {
      metricId: metricId.value, pointId: point.value || null, version: current.value?.version || 0, enabled,
      standardValue: enabled ? null : current.value!.standardValue,
      severeLow: enabled ? severeLow.value : current.value?.severeLow, severeHigh: enabled ? severeHigh.value : current.value?.severeHigh,
      staleMinutes: enabled ? (stale.value === "" ? null : Number(stale.value)) : current.value?.staleMinutes,
      lowLimit: enabled ? low.value : current.value!.lowLimit, highLimit: enabled ? high.value : current.value!.highLimit,
    };
    if(props.session){
      const { changeDemoRule }=await import("./productionWallDemo");
      changeDemoRule(props.session.directory,input);
    }else if(!demo.value)await write("/leader/rules","POST",input);
    await loadDirectory();
    success.value = enabled ? "规则已生效" : "规则已停用";
  } catch (e) { failure(e); }
  finally { busy.value = false; }
}
async function handle(action: Action) {
  const item = detail.value!;
  if (demo.value) {
    const {demoAction}=await import("./productionWallDemo");
    demoAction(item,action,note.value);
    note.value = "";
    if (action === "DONE") await selectAlert(list.value[0]?.id || "");
    success.value = item.batchNo + " · " + item.metricName + " · " +
      (action === "DONE" ? "已移至「已处理」" : actions[action] + "成功");
    return;
  }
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
  <section class="leader" :aria-label="history ? '历史批次对比' : '异常预警'">
    <div v-if="!denied && !history" class="leader-bar">
      <nav aria-label="预警视图">
        <button v-for="t in tabs" :key="t" :aria-pressed="t === tab" :disabled="busy || !directory" @click="changeTab(t)">
          {{ t }} <b v-if="t === '待处理'">{{ live.length }}</b><b v-if="t === '来源已更正'">{{ corrected.length }}</b>
          <b v-if="demo && t === '已处理'">{{ doneAlerts.length }}</b>
        </button>
      </nav>
      <div class="sync">
        <template v-if="demo">
          <span class="sample">模拟数据 · 退出后清空操作</span>
          <button type="button" v-if="directory && !session" @click="resetDemo">重置模拟数据</button>
        </template>
        <template v-else>
          <span :class="{lost: offline}">{{ offline ? '刷新中断 · 正在重试' : last ? '每 5 秒刷新' : '正在连接' }}</span>
          {{ last ? '最近更新 ' + last : '' }}
          <button type="button" :disabled="busy" @click="refresh">立即刷新</button>
        </template>
        <button v-if="!session && !demo" class="demo-toggle" @click="emit('simulate')">查看模拟数据</button>
        <button v-if="!session && (directory || demo)" type="button" class="demo-toggle" :aria-pressed="demo" :disabled="busy" @click="demo = !demo">
          {{ demo ? "退出模拟演示" : "专项示例" }}
        </button>
      </div>
    </div>
    <p v-if="denied" role="alert">请核对登录状态、领导查看权限和负责的车间范围。</p>
    <ProductionBatches v-else-if="history" @trace="emit('trace',$event)" :key="String(demo)" :demo="demo" :session="session" :refresh-key="historyRefresh" @denied="expire">
      <button v-if="!session && !demo" class="demo-toggle" @click="emit('simulate')">查看模拟数据</button>
      <button v-if="!session" class="demo-toggle" :aria-pressed="demo" @click="demo = !demo">
        {{ demo ? "退出模拟演示" : "专项示例" }}
      </button>
      <button v-if="!demo" @click="refresh">立即刷新</button>
    </ProductionBatches>
    <p v-else-if="demo && error" role="alert">{{ error }}</p>
    <p v-else-if="demo && !directory">正在加载模拟数据…</p>
    <p v-else-if="!directory">{{ offline ? '暂时无法加载，正在重新连接…' : '正在读取授权范围…' }}</p>
    <template v-else>
      <p v-if="error" role="alert">{{ error }}</p>
      <p v-if="success" role="status">{{ success }}</p>
      <div v-if="monitor" :key="demo ? tab : undefined" class="inbox">
        <section class="panel queue" :class="{ 'demo-queue': demo }">
          <div class="section-title">
            <h2>{{ tab }} <strong>{{ list.length }}</strong></h2>
            <span v-if="tab !== '已处理'">未确认 {{ list.filter(a => a.status === 'NEW').length }} · 已确认 {{ list.filter(a => a.status === 'ACK').length }}</span>
            <span v-else>按触发时间倒序</span>
          </div>
          <p v-if="!list.length" class="empty">{{ !demo && !last ? '加载中…' : offline ? '尚无可展示的缓存记录' : '暂无' + tab + '的预警' }}</p>
          <button v-for="a in list" :key="a.id" class="alert-row" :aria-pressed="a.id === selected" :disabled="busy" @click="selectAlert(a.id)">
            <div class="alert-text">
              <small>{{ a.executionSite }} · {{ a.productName }} · {{ a.batchNo }}</small>
              <strong>{{ a.metricName }} <em :class="{down: a.direction === 'LOW'}">{{ a.direction === 'HIGH' ? '超上限 ↑' : '低于下限 ↓' }}</em></strong>
              <small>{{ a.severe ? "严重 · " : "" }}{{ a.displayNo }} {{ a.nodeName }} · {{ a.pointTag || a.formName }}</small>
            </div>
            <div class="alert-value"><strong>{{ a.triggerValue }} <small>{{ a.unit }}</small></strong><small>范围 {{ range(a) }}</small></div>
            <div class="stamp"><span>{{ a.status === 'ACK' ? '已确认' : a.status === 'NEW' ? '未确认' : '已处理' }}</span>
              <small>{{ productionTime(a.triggeredAt) }}</small><small v-if="a.corrected">来源已更正</small></div>
          </button>
        </section>
        <aside :key="demo ? selected : undefined" class="panel">
          <div class="section-title"><h2>预警详情</h2><button :disabled="busy" v-if="detail" @click="changeTab('历史趋势', detail)">查看趋势 ↗</button></div>
          <template v-if="detail">
            <h3>{{ detail.metricName }} · {{ detail.batchNo }}</h3>
            <div class="values">
              <div><small>触发值 · V{{ detail.rev }}</small><strong>{{ detail.triggerValue }} {{ detail.unit }}</strong></div>
              <div><small>触发范围 · 规则 V{{ detail.ruleVersion }}</small><strong>{{ range(detail) }}</strong></div>
            </div>
            <div v-if="!demo && detail.batchId" class="trace-links">
              <button @click="emit('trace',{batchId:detail.batchId,batchNo:detail.batchNo,metricId:detail.metricId,readingId:detail.readingId,rev:detail.rev})">追溯触发记录</button>
              <button @click="emit('trend',{batchId:detail.batchId,batchNo:detail.batchNo,metricId:detail.metricId})">查看批次趋势 ↗</button>
            </div>
            <p v-if="detail.corrected" class="revision">来源已更正 · 当前 V{{ detail.currentRev }} · {{ detail.currentValue }} {{ detail.unit }}</p>
            <div :class="{ 'demo-actions': demo }">
              <dl>
                <dt>工艺标准</dt><dd>{{processLabel(detail) || '本版未配置'}}</dd>
                <dt v-if="detail.standardValue != null">旧管理参考值</dt><dd v-if="detail.standardValue != null">{{ detail.standardValue }} {{detail.unit}}</dd>
                <dt>生产工序</dt><dd>{{ detail.executionSite }} · {{ detail.displayNo }} {{ detail.nodeName }}</dd>
                <dt>来源表单</dt><dd>{{ detail.formName }}</dd>
                <dt>设备位号</dt><dd>{{ detail.equipmentSnapshot || '无设备' }} {{ detail.pointTag }}</dd>
                <dt>实测时间</dt><dd>{{ productionTime(detail.measuredAt) }}</dd>
                <dt>触发时间</dt><dd>{{ productionTime(detail.triggeredAt) }}</dd>
              </dl>
              <fieldset v-if="directory.canHandle && detail.status !== 'DONE'" :disabled="busy">
                <label>处理备注<textarea v-model.trim="note" rows="2" maxlength="1200" placeholder="填写核实情况或处理说明"></textarea></label>
                <div class="controls">
                  <button v-if="(!demo||session)&&!detail.corrected&&!detail.followId" @click="emit('forward',detail)">转交跟进</button>
                  <button v-if="detail.status === 'NEW'" @click="handle('ACK')">确认报警</button>
                  <button :disabled="!note" @click="handle('NOTE')">添加备注</button>
                  <button v-if="session && detail.followId" @click="emit('forward',detail)">查看跟进</button>
                  <a v-else-if="detail.followId" :href="'#/production?follow='+detail.followId">查看跟进</a><button v-else class="primary-action" @click="handle('DONE')">标记已处理</button>
                </div>
              </fieldset>
            </div>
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
      <section v-else class="panel settings">
        <div class="section-title"><h2>{{ tab }}</h2><span>同一产品的各工艺版本分别展示</span></div>
        <p v-if="!products.size" class="empty">当前可见范围没有可用的数值指标。</p>
        <template v-else>
          <fieldset class="filters" :disabled="busy">
            <label>产品与版本<select v-model="route" @change="metricId = metrics[0].id">
              <option v-for="[code, name] in products" :key="code" :value="code">{{ name }}</option>
            </select></label>
            <label>工序 / 表单 / 指标<select v-model="metricId">
              <option v-for="m in metrics" :key="m.id" :value="m.id">{{ m.displayNo }} {{ m.nodeName }} / {{ m.operationName ? m.operationName + ' / ' : '' }}{{ m.formName }} / {{ m.name }} {{ m.unit }}</option>
            </select></label>
            <label v-if="tab === '阈值规则'">适用位号<select v-model="point">
              <option value="">通用规则</option><option v-for="[id, name] in points" :key="id" :value="id">{{ name }}</option>
            </select></label>
          </fieldset>
          <ProductionTrend v-if="tab === '历史趋势' && metricId" :metric-id="metricId" :key="metricId"
            :preview-samples="demo ? preview?.trends[metricId] ?? [] : undefined" :preview-reading="previewReading" @denied="expire" />
          <template v-else-if="metric">
            <h3>{{ metric.name }} · {{ current ? (current.enabled ? '生效中' : '已停用') + ' · V' + current.version : '未配置' }}</h3>
            <p class="rule-process"><b>工艺标准</b> · {{ processLabel(metric) || '本版未配置' }} <small>由产品负责人或授权人员在工艺步骤中维护</small></p>
            <p v-if="metric.historyOnly" class="hint">该工艺版本仅有历史批次，可查阅原有规则。历史记录不触发实时预警。</p>
            <p v-else class="hint">管理预警独立设置。超出上限或下限触发预警，等于界限视为正常。位号规则优先，更改只影响后续新记录。</p>
            <form v-if="directory.canManage && !metric.historyOnly" @submit.prevent="saveRule(true)">
              <fieldset class="controls" :disabled="busy">
                <label>下限 {{ metric.unit }}<input v-model.trim="low" inputmode="decimal" placeholder="可留空" /></label>
                <label>上限 {{ metric.unit }}<input v-model.trim="high" inputmode="decimal" placeholder="可留空" /></label>
                <label>严重下限<input v-model.trim="severeLow" inputmode="decimal" placeholder="不设置" /></label>
                <label>严重上限<input v-model.trim="severeHigh" inputmode="decimal" placeholder="不设置" /></label>
                <label v-if="!point">多次记录未更新（分钟）<input type="number" min="1" v-model="stale" placeholder="不设置" /></label>
                <button type="submit" :disabled="!low && !high" class="primary-action">{{ current && !current.enabled ? '启用规则' : '保存规则' }}</button>
                <button v-if="current?.enabled" type="button" @click="saveRule(false)">停用规则</button>
              </fieldset>
            </form>
            <h3>规则版本</h3>
            <p v-if="!versions.length" class="hint">尚无规则版本</p>
            <article v-for="v in versions" :key="v.id" class="version">
              <strong>V{{ v.version }} · {{ v.enabled ? '启用' : '停用' }}</strong><span>{{ range(v) }}</span>
              <span v-if="v.standardValue != null">旧管理参考值 {{ v.standardValue }} {{ v.unit }}</span>
              <span v-if="v.severeLow || v.severeHigh">严重 {{ v.severeLow ?? '—' }} / {{ v.severeHigh ?? '—' }}</span>
              <span v-if="v.staleMinutes">未更新 {{ v.staleMinutes }} 分钟</span>
              <span>{{ v.author }}</span><small>{{ productionTime(v.validFrom) }} 至 {{ v.validUntil ? productionTime(v.validUntil) : '今' }}</small>
            </article>
          </template>
        </template>
      </section>
    </template>
  </section>
</template>

<style scoped src="./productionLeader.css"></style>
