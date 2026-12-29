<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from "vue";
import { api, ApiError } from "./api";
import { productionTime } from "./productionApi";
import type { TraceTarget } from "./productionTrace";
import { referenceComparisons, type BatchReference, batchWindow, compareBatches, isActive, type BatchRecord, type LeaderBatch } from "./productionBatchComparison";
import ProductionBatchChart from "./ProductionBatchChart.vue";

import type { DemoSession } from "./productionWallDemo";
const props = defineProps<{ session?: DemoSession; demo: boolean; refreshKey?: number }>();
const emit = defineEmits<{ trace: [target:TraceTarget]; denied: [] }>();
const references = shallowRef<BatchReference[]>([]);
const catalog = shallowRef<LeaderBatch[]>([]), records = shallowRef<BatchRecord[]>([]);
const route = ref(""), anchorId = ref(""), selectedId = ref(""), metricId = ref("");
const loading = ref(true), error = ref(""), search = ref("");
const expanded = ref(new Set<string>());
const overview = ref<HTMLElement>();
const products = computed(() => new Map(catalog.value.map(b => [b.routeCode,
  b.executionSite + " · " + b.productName + (b.productVersion ? " · V" + b.productVersion : " · 旧版 " + b.routeCode.slice(-8))])));
const batches = computed(() => batchWindow(catalog.value, route.value, anchorId.value));
const current = computed(() => batches.value.current);
const selected = computed(() => batches.value.history.find(b => b.id === selectedId.value) ?? current.value ?? batches.value.history[0]);
const historical = computed(() => batches.value.history.filter(b => b.batchNo.toLowerCase().includes(search.value.trim().toLowerCase())));
const comparisons = computed(() => props.demo ? compareBatches(records.value, current.value, batches.value.prior)
  : referenceComparisons(records.value,current.value,catalog.value,references.value));
const deviations = computed(() => comparisons.value.filter(c => c.status === "偏高" || c.status === "偏低"));
const orderedMetrics = computed(() => [...deviations.value, ...comparisons.value.filter(c => c.status === "范围内" || c.status === "样本不足")]);
const currentReadings = computed(() => new Map(comparisons.value.map(c => [c.row.metricId, c])));
const focus = computed(() => comparisons.value.find(c => c.row.metricId === metricId.value) ?? deviations.value[0] ?? comparisons.value[0]);
const steps = computed(() => {
  const groups = new Map<string, BatchRecord[]>();
  for (const row of records.value) {
    if (row.batchId !== selected.value?.id) continue;
    const group = groups.get(row.nodeKey);
    if (group) group.push(row);
    else groups.set(row.nodeKey, [row]);
  }
  return [...groups.values()];
});

// 切换产品或批次后，只接收最后一次选择对应的响应。
let request = 0;
async function load(refreshCatalog: boolean) {
  const version = ++request;
  try {
    const demo = props.session ?? (props.demo ? await import("./productionBatchDemo") : null);
    if (refreshCatalog) {
      const items = demo?.demoBatches ?? (await api<{ items: LeaderBatch[] }>("/production/leader/batches", {}, false)).items;
      if (version !== request) return;
      catalog.value = items;
      if (!products.value.has(route.value)) route.value = items.find(isActive)?.routeCode ?? items[0]?.routeCode ?? "";
    }
    const ids = new Set(demo ? batches.value.prior.map(b => b.id) : []);
    if (current.value) ids.add(current.value.id);
    if (selected.value) ids.add(selected.value.id);
    const [items, comparison] = await Promise.all([
      demo ? demo.demoRecords.filter(r => ids.has(r.batchId)) : !ids.size ? [] :
        api<{ items: BatchRecord[] }>("/production/leader/batches/records?ids=" + [...ids].join(","), {}, false).then(r=>r.items),
      demo || !current.value ? [] : api<{ items: BatchReference[] }>("/production/leader/batches/" + current.value.id + "/references", {}, false).then(r=>r.items),
    ]);
    if (version !== request) return;
    references.value = comparison;
    records.value = items;
    error.value = "";
    if (loading.value && steps.value.length) expandFocus();
  } catch (e) {
    if (version !== request) return;
    if (e instanceof ApiError && [401, 403].includes(e.status)) emit("denied");
    records.value = [];
    error.value = (e as Error).message;
  } finally {
    if (version === request) loading.value = false;
  }
}
onMounted(() => load(true));
watch(() => props.refreshKey, () => { if (!props.demo && !loading.value) void load(true); });

function changeProduct() {
  selectedId.value = anchorId.value = search.value = metricId.value = "";
  records.value = [];
  loading.value = true;
  void load(false);
}
function chooseBatch(batch: LeaderBatch) {
  const differentCurrent = isActive(batch) && batch.id !== current.value?.id;
  if (differentCurrent) {
    anchorId.value = batch.id;
    metricId.value = "";
  }
  selectedId.value = batch.id;
  if (differentCurrent || !records.value.some(row => row.batchId === batch.id)) {
    loading.value = true;
    void load(false);
  } else expandFocus();
}
function expandFocus() {
  const step = focus.value?.row.nodeKey ?? steps.value[0]?.[0].nodeKey;
  expanded.value = new Set(step ? [step] : []);
}
function toggleStep(key: string) {
  if (expanded.value.has(key)) expanded.value.delete(key);
  else expanded.value.add(key);
}
function stepStatus(row: BatchRecord) {
  if (row.state === "OPEN") return "进行中";
  if (row.state === "CLOSED") return "已完成";
  if (row.state === "HISTORY") return "历史记录";
  return selected.value && isActive(selected.value) ? "未开始" : "无记录";
}
// 只标记参与对比的那次实测，平均值不归到任意一条原始记录。
function deviation(row: BatchRecord) {
  return deviations.value.find(c => c.row === row)?.status;
}
function showComparison(row: BatchRecord) {
  metricId.value = row.metricId!;
  overview.value?.scrollIntoView({ block: "nearest" });
}
</script>

<template>
  <section class="batches" aria-label="历史批次">
    <div class="batch-toolbar">
      <label>产品与版本
        <select v-model="route" :disabled="!products.size" @change="changeProduct">
          <option v-if="!products.size" value="">暂无批次</option>
          <option v-for="[code, name] in products" :key="code" :value="code">{{ name }}</option>
        </select>
      </label>
      <slot />
      <span v-if="demo" class="sample">模拟数据 · 不产生正式报警</span>
      <span class="explain">同版同子项前 5 个有效批次 · 按工艺配置取值 · 至少 3 批才判断偏离</span>
    </div>
    <p v-if="error" role="alert">{{ error }} <button @click="load(true)">重新加载</button></p>
    <p v-else-if="!selected" class="blank">{{ loading ? '正在读取批次…' : '授权范围内暂无结构化批次，可选择「查看模拟数据」体验对比。' }}</p>
    <div v-else class="batch-grid">
      <aside class="block directory">
        <h2>当前批次 <span>{{ batches.active.length }}</span></h2>
        <p v-if="!current" class="muted">暂无在产批次</p>
        <button v-for="b in batches.active" :key="b.id" class="batch-link" :aria-pressed="selected.id === b.id" @click="chooseBatch(b)">
          <strong>{{ b.batchNo }}</strong>
          <span v-if="b.id === current?.id && deviations.length" class="high">{{ deviations.length }} 项偏离</span>
          <span v-else class="live">在产</span>
          <small>{{ productionTime(b.firstAt || b.createdAt).slice(0,10) }} · {{ b.id === current?.id ? "对比批次" : "切换对比" }}</small>
        </button>
        <h2>历史批次 <span>{{ batches.history.length }}</span></h2>
        <input v-model="search" type="search" aria-label="搜索历史批号" placeholder="搜索历史批号" />
        <div class="batch-scroll">
          <p v-if="!historical.length" class="muted">{{ search ? "没有匹配的批号" : "暂无历史批次" }}</p>
          <button v-for="b in historical" :key="b.id" class="batch-link" :aria-pressed="selected.id === b.id" @click="chooseBatch(b)">
            <strong>{{ b.batchNo }}</strong>
            <span v-if="demo && !session" class="normal">正常</span>
            <span v-else>{{ b.dataOrigin === 'ONLINE' ? '已入库' : b.dataOrigin === 'EXCEL' ? '导入' : '补录' }}</span>
            <small>{{ b.lastAt ? productionTime(b.lastAt).slice(0,10) : "实测时间未知" }}
              {{ focus?.points.some(p=>p.batch.id===b.id) ? ' · 纳入对比' : '' }}</small>
          </button>
        </div>
      </aside>
      <div class="batch-body" :aria-busy="loading">
        <p v-if="loading" class="blank">正在读取工序记录…</p>
        <template v-else>
          <section v-if="current" ref="overview" class="block overview">
            <div class="headline">
              <h2>跨批对比 <span>{{ current.batchNo }}</span></h2>
              <strong v-if="deviations.length" class="high">历史偏离 · {{ deviations.length }} 项 <small v-if="!demo">仅作提示，不计入待处理</small></strong>
              <span v-else class="muted">{{ comparisons.some(c => c.range) ? '可比指标均在历史范围内' : '可比数据不足，暂不判断' }}</span>
            </div>
            <div v-if="focus" class="comparison">
              <div class="metric-list">
                <button v-for="c in orderedMetrics" :key="c.row.metricId!" :aria-pressed="c === focus"
                  :class="['metric', {'high': c.status === '偏高', 'low': c.status === '偏低', 'unknown': !c.range}]"
                  :title="c.row.displayNo + ' ' + c.row.nodeName + ' / ' + c.row.formName + ' / ' + c.row.metricName"
                  @click="metricId = c.row.metricId!; expandFocus()">
                  <span>{{ c.row.nodeName }} · {{ c.row.metricName }}</span>
                  <b>{{ c.status === '偏高' ? '↑ 偏高' : c.status === '偏低' ? '↓ 偏低' : c.status }}</b>
                  <strong>{{ c.row.value }} <small>{{ c.row.unit }}</small></strong>
                  <small>{{ c.range ? '历史 ' + c.range.low + ' – ' + c.range.high : c.points.length + ' 批可比' }}</small>
                </button>
              </div>
              <ProductionBatchChart :comparison="focus" :current="current" :selected-id="selected.id" @select="chooseBatch" />
            </div>
            <p v-else class="muted">当前批次暂无可对比的监测值。<template v-if="steps.length">可在下方查看各工序原始记录。</template></p>
          </section>
          <section class="block details">
            <div class="headline">
              <h2>工序明细 <span>{{ selected.batchNo }}</span></h2>
              <div class="controls">
                <button v-if="!demo" @click="emit('trace',{batchId:selected.id,batchNo:selected.batchNo})">批次追溯</button>
                <button v-if="current && selected !== current" @click="chooseBatch(current)">返回当前批次</button>
                <button v-if="steps.length" @click="expanded = expanded.size === steps.length ? new Set() : new Set(steps.map(s => s[0].nodeKey))">
                  {{ expanded.size === steps.length ? '全部收起' : '全部展开' }}
                </button>
              </div>
            </div>
            <p v-if="!steps.length" class="muted">该批次暂无可见的生产工序。<template v-if="!demo">点击「批次追溯」查看授权范围内的交接与分装记录。</template></p>
            <div v-for="rows in steps" :key="rows[0].nodeKey" class="step">
              <button class="step-title" :aria-expanded="expanded.has(rows[0].nodeKey)" @click="toggleStep(rows[0].nodeKey)">
                <span class="arrow">{{ expanded.has(rows[0].nodeKey) ? '▾' : '▸' }}</span>
                <b>{{ rows[0].displayNo }} · {{ rows[0].nodeName }}</b>
                <small>{{ rows[0].equipmentSnapshot }}</small>
                <span class="high" v-if="rows.some(deviation)">历史偏离</span>
                <span :class="{live: rows[0].state === 'OPEN'}">{{ stepStatus(rows[0]) }}</span>
              </button>
              <div v-if="expanded.has(rows[0].nodeKey)" class="table-scroll">
                <table>
                  <thead><tr><th>表单 / 指标</th><th>实测值</th>
                    <th v-if="current && current !== selected">当前批次代表值</th>
                    <th>位号 / 轮次</th><th>实测时间</th><th>对比 / 检验结论</th></tr></thead>
                  <tbody><tr v-for="(r, i) in rows" :key="i" :class="{'flagged': deviation(r)}">
                    <td><small>{{ r.formName }}</small>{{ r.metricName || '暂无指标' }}{{ r.mode === 'MULTI' && r.occurrence ? ' · 第' + r.occurrence + '次' : '' }}</td>
                    <td><strong>{{ r.value ?? '—' }}</strong> {{ r.value !== null ? r.unit : '' }}</td>
                    <td v-if="current && current !== selected">
                      <strong v-if="currentReadings.has(r.metricId)" :class="{
                        high: currentReadings.get(r.metricId)?.status === '偏高', low: currentReadings.get(r.metricId)?.status === '偏低'
                      }">{{ currentReadings.get(r.metricId)?.row.value }} {{ r.unit }}</strong>
                      <span v-else>—</span>
                    </td>
                    <td>{{ r.requestNo ? '请验 ' + r.requestNo + ' · ' + (r.roundNo ? '第' + r.roundNo + '轮' : '待反馈') : r.pointTag || '—' }}</td>
                    <td>{{ r.measuredAt ? productionTime(r.measuredAt) : '—' }}</td>
                    <td>
                      <span v-if="r.testName">{{ r.conclusion || '—' }}<small>{{ r.reportNo }}</small></span>
                      <button v-else-if="r.value !== null && currentReadings.has(r.metricId)"
                        :class="{high: deviation(r) === '偏高', low: deviation(r) === '偏低'}" @click="showComparison(r)">
                        {{ deviation(r) || '查看对比' }} ↗
                      </button>
                      <span v-else>—</span>
                    </td>
                  </tr></tbody>
                </table>
              </div>
            </div>
          </section>
        </template>
      </div>
    </div>
  </section>
</template>

<style scoped src="./productionBatches.css"></style>
