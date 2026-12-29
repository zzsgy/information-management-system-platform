<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from "vue";
import { api } from "./api";
import { uploadArchivePdf } from "./archiveFiles";
import { downloadProductionFile, productionTime, productionWriter } from "./productionApi";
import { minutesBetween } from "./productionExecution";

interface Version { productId: string; name: string; workshop: string; routeCode: string; version: number | null }
interface Metric {
  stepCode: string; stepName: string; formCode: string; formName: string;
  metricCode: string; name: string; mode: string; valueType: string; unit: string | null;
  pointCode: string | null; pointName: string | null;
  operationCode: string | null; operationName: string | null; project: string;
  metricId: string; inputType: string; durationStartId: string | null; durationEndId: string | null;
  startRef: string | null; endRef: string | null;
}
interface Fields {
  headers: string[][]; metrics: Metric[];
  devices: { stepCode: string; code: string; name: string; tag: string | null }[];
}
interface Report {
  id: string; state: string;
  items: { batchNo: string; state: "READY" | "DONE" | "FAILED"; rowCount: number }[];
  errors: { batchNo: string; sheet: string; rowNumber: string; field: string; original: string; reason: string }[];
}
interface Batch {
  id: string; batchNo: string; recordNo: string; dataOrigin: string; recorder: string; createdAt: string;
  historyDate: string | null; qcDocumentNo: string | null; qcResult: string | null;
}
interface Detail {
  readings: { step: string; equipmentSnapshot: string; operation: string | null; form: string; metric: string;
    inputType: string; project: string; occurrence: number;
    pointTag: string; value: string; unit: string; measuredAt: string; roundId: string | null }[];
  rounds: { id: string; step: string; name: string; seq: number; roundNo: number; reportNo: string;
    conclusion: string; finishedAt: string }[];
}
interface Entry { sheet: 1 | 2; metric?: Metric; data: Record<string,string> }
const write = productionWriter();
const tabs = ["Excel 导入", "手工补录", "历史台账"] as const;
const tab = ref<typeof tabs[number]>(tabs[0]);
const versions = ref<Version[]>([]), selected = ref<Version>();
const fields = ref<Fields>(), busy = ref(false), message = ref(""), error = ref("");
const file = ref<File>(), preview = ref<Report>(), manual = ref<Report>();
const header = ref<Record<string,string>>({}), rows = ref<Entry[]>([]);
/** 预览只读取同一工艺版本下已选记录项的起止值，不额外提交时长行。 */
const durations = computed(() => {
  const times = new Map(rows.value.filter(row => row.metric?.inputType === "DATETIME")
    .map(row => [row.metric!.metricId, row.data.实测值]));
  return fields.value?.metrics.flatMap(m => {
    if (!m.durationStartId || !m.durationEndId) return [];
    const minutes = minutesBetween(times.get(m.durationStartId), times.get(m.durationEndId));
    return minutes == null ? [] : [{ metric: m, minutes }];
  }) ?? [];
});
const search = ref(""), ledger = ref<Batch[]>([]), detail = ref<Detail>(), expanded = ref<Batch>();
const result = computed(() => tab.value === tabs[0] ? preview.value : manual.value);
const ready = computed(() => preview.value?.items.filter(i => i.state === "READY").length ?? 0);
const query = computed(() => selected.value ? new URLSearchParams({
  productId: selected.value.productId, routeCode: selected.value.routeCode,
}).toString() : "");
const roundLabels = computed(() => new Map(detail.value?.rounds.map(q => [q.id, q.name + ' ' + q.seq + ' / ' + q.roundNo])));
const state = { READY: "待确认", DONE: "已写入", FAILED: "未写入" };
let active = true;
onUnmounted(() => { active = false; });
async function run(action: () => Promise<void>) {
  busy.value = true;
  error.value = message.value = "";
  try { await action(); }
  catch (e) { error.value = (e as Error).message; }
  finally { busy.value = false; }
}
onMounted(() => run(async () => {
  versions.value = (await api<{items: Version[]}>("/production/history")).items;
  selected.value = versions.value[0];
}));
function resetForm() {
  manual.value = undefined;
  header.value = {};
  rows.value = [];
}
function loadTab() {
  return run(async () => {
    if (tab.value === tabs[1] && !fields.value)
      fields.value = await api<Fields>("/production/history/fields?" + query.value);
    if (tab.value === tabs[2]) {
      expanded.value = undefined;
      detail.value = undefined;
      ledger.value = (await api<{items: Batch[]}>("/production/history/batches?" + query.value +
        "&search=" + encodeURIComponent(search.value))).items;
    }
  });
}
function changeVersion() {
  fields.value = file.value = preview.value = undefined;
  search.value = "";
  ledger.value = [];
  resetForm();
  loadTab();
}
function chooseFile(event: Event) {
  file.value = (event.target as HTMLInputElement).files?.[0];
  preview.value = undefined;
  message.value = error.value = "";
}
function download() {
  return run(() => downloadProductionFile("/api/v1/production/history/template?" + query.value, "历史批次-" + selected.value?.name + ".xlsx"));
}
function inspect() {
  const v = selected.value, upload = file.value;
  if (!v || !upload) return;
  return run(async () => {
    preview.value = undefined;
    const uploadId = await uploadArchivePdf(v.productId, upload, () => active, m => message.value = m, "PRODUCTION_HISTORY", "PLATFORM");
    message.value = "正在核对版本和批次";
    preview.value = await write<Report>("/history/preview", "POST", { productId: v.productId, routeCode: v.routeCode, uploadId });
  });
}
function commit() {
  return run(async () => {
    preview.value = await write<Report>("/history/" + preview.value!.id + "/commit", "POST", {});
  });
}
function exportErrors() {
  const text = result.value!.errors.map(e =>
    [e.batchNo || "缺总批号", e.sheet, "第 " + e.rowNumber + " 行", e.field, "原值「" + (e.original || "空") + "」", e.reason].join(" · ")).join("\r\n");
  const link = document.createElement("a");
  link.href = URL.createObjectURL(new Blob(["\ufeff", text], { type: "text/plain;charset=utf-8" }));
  link.download = "历史批次核对清单.txt";
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 1000);
}
function selectMetric(row: Entry) {
  const m = row.metric!;
  row.data = { 工序编码: m.stepCode, 步骤编码: m.operationCode ?? "", 表单编码: m.formCode, 指标编码: m.metricCode,
    设备编号: "", 中控位号: "", 单位: m.unit ?? "", 请验点: m.pointCode ?? "", 原始序号: m.mode === "ONCE" ? "1" : "" };
}
function devices(row: Entry) {
  return fields.value!.devices.filter(d => d.stepCode === row.metric?.stepCode);
}
function submit() {
  const v = selected.value!;
  return run(async () => {
    const values = [{ sheet: 0, data: header.value }, ...rows.value].map(({sheet, data}) => ({
      sheet, cells: fields.value!.headers[sheet].map(key => (key === "总批号" ? header.value.总批号 : data[key])?.trim() ?? ""),
    }));
    manual.value = await write<Report>("/history/manual", "POST", { productId: v.productId, routeCode: v.routeCode, rows: values });
  });
}
function show(batch: Batch) {
  return run(async () => {
    detail.value = await api<Detail>("/production/history/batches/" + batch.id);
    expanded.value = batch;
  });
}
</script>

<template>
  <section class="history">
    <div class="page-heading">
      <div><h1>历史批次</h1><p>整理纸质批生产记录。历史数据不计入在产统计，不触发实时预警。</p></div>
      <label v-if="versions.length" class="version">产品与工艺版本
        <select v-model="selected" :disabled="busy" @change="changeVersion">
          <option v-for="v in versions" :key="v.routeCode" :value="v">
            {{ v.workshop }} · {{ v.name }} · {{ v.version ? '当前 V' + v.version : '历史版 ' + v.routeCode.slice(-8) }}
          </option>
        </select>
      </label>
    </div>
    <p v-if="error" class="pr-error" role="alert">{{ error }}</p>
    <p v-if="busy" role="status">{{ message || '正在处理…' }}</p>
    <div v-if="!selected && !busy && !error" class="box">暂无可用版本。请核对历史导入车间范围及产品工艺登记。</div>
    <div v-if="selected" class="box">
      <div class="tabs">
        <button v-for="t in tabs" :key="t" type="button" :disabled="busy" :aria-pressed="t === tab"
          @click="tab = t; loadTab()">{{ t }}</button>
      </div>

      <div v-show="tab === tabs[0]" class="pane flow">
        <div class="line">
          <div><h2><span class="num">1</span>按纸单整理数据</h2>
            <p>按「编码对照」核对工序、详细步骤和记录项。生产日期按原件填写，每个总批号只登记一次。每份文件最多 5000 行。</p>
            <p>起止时间填在对应记录项的「实测值」列。两端齐全会自动计算时长，只有耗时的纸单可直接填分钟数。</p></div>
          <button class="secondary" :disabled="busy" @click="download">下载 Excel 模板</button>
        </div>
        <div>
          <h2><span class="num">2</span>上传工作簿并预检</h2>
          <p>请保留各表前两行。批号和设备编号使用文本格式，未知时间、位号留空。</p>
          <div class="upload line">
            <input :key="selected.routeCode" type="file" aria-label="历史工作簿" accept=".xlsx" :disabled="busy" @change="chooseFile" />
            <button class="primary" :disabled="busy || !file" @click="inspect">上传并预检</button>
          </div>
        </div>
        <div class="line">
          <div><h2><span class="num">3</span>确认写入</h2>
            <p>同批任一行出错，整批跳过。已有批次不会被覆盖。修正后仅重传未写入的批次。</p></div>
          <button class="primary" :disabled="busy || !ready" @click="commit">{{ ready ? '确认写入 ' + ready + ' 批' : '确认写入' }}</button>
        </div>
      </div>

      <form v-if="tab === tabs[1] && fields" class="pane" @submit.prevent="submit">
        <div><h2>批次信息</h2><p>一次补录一个历史批次。时间按北京时间填写，未知的生产日期和测量时间请留空。核对后一次提交。</p></div>
        <fieldset :disabled="busy || manual?.state === 'FINISHED'">
          <div class="grid batch-fields">
            <label v-for="key in fields.headers[0]" :key="key">{{ key }}
              <input v-if="key === '生产日期'" type="date" v-model="header[key]" />
              <input v-else v-model="header[key]" :required="key === '总批号'" :placeholder="key === '总批号' ? '必填，保留前导零' : '选填'" />
            </label>
          </div>
          <div v-for="(row, i) in rows" :key="i" class="entry">
            <div class="line"><strong>第 {{ i + 1 }} 行 · {{ row.sheet === 1 ? '工序记录' : '质量结果' }}</strong>
              <button type="button" class="text-button" @click="rows.splice(i, 1)">移除本行</button></div>
            <div class="grid">
              <label class="wide">工序与指标
                <select v-model="row.metric" required @change="selectMetric(row)">
                  <option disabled :value="undefined">请选择</option>
                  <option v-for="m in fields.metrics.filter(m => !!m.pointCode === (row.sheet === 2))"
                    :key="JSON.stringify([m.stepCode,m.formCode,m.pointCode,m.metricCode])" :value="m">
                    {{ m.stepCode }} {{ m.stepName }} / {{ m.operationName ? m.operationName + ' / ' : '' }}{{ m.formName }} / {{ m.pointName ? m.pointName + ' / ' : '' }}{{ m.name }}（{{ m.metricCode }}）
                  </option>
                </select>
              </label>
              <template v-if="row.metric">
                <template v-if="row.sheet === 1">
                  <label>设备编号<select v-model="row.data.设备编号" @change="row.data.中控位号 = ''">
                    <option value="">未知</option>
                    <option v-for="code in new Set(devices(row).map(d => d.code))" :key="code">{{ code }}</option>
                  </select></label>
                  <label>中控位号<select v-model="row.data.中控位号">
                    <option value="">未知</option>
                    <option v-for="d in devices(row).filter(d => d.code === row.data.设备编号 && d.tag)" :key="d.tag!">{{ d.tag }}</option>
                  </select></label>
                </template>
                <template v-else>
                  <label>请验序号<input v-model="row.data.请验序号" type="text" inputmode="numeric" pattern="[0-9]+" required /></label>
                  <label>检验轮次<input v-model="row.data.检验轮次" type="text" inputmode="numeric" pattern="[0-9]+" required /></label>
                  <label>报告号<input v-model="row.data.报告号" /></label>
                  <label>检验结论<input v-model="row.data.检验结论" required /></label>
                  <label>完成时间<input v-model="row.data.完成时间" type="datetime-local" step="1" /></label>
                </template>
                <label v-if="row.metric.mode === 'MULTI'">原始序号<input v-model="row.data.原始序号" type="text" inputmode="numeric" pattern="[0-9]+" required /></label>
                <label>实测值{{ row.metric.unit ? '（' + row.metric.unit + '）' : '' }}
                  <input v-if="row.metric.inputType === 'DATETIME'" v-model="row.data.实测值" type="datetime-local" step="1" required />
                  <input v-else v-model="row.data.实测值" required :placeholder="row.metric.inputType === 'DURATION' ? '原件上的分钟数' : row.metric.valueType === 'NUMBER' ? '填写数值' : '填写文本'" />
                </label>
                <label>测量时间<input v-model="row.data.测量时间" type="datetime-local" step="1" /></label>
              </template>
            </div>
            <p v-if="row.metric" class="mapping">
              <span v-if="row.metric.operationCode">步骤 {{ row.metric.operationCode }} · {{ row.metric.operationName }}</span>
              <span v-if="row.metric.project">监测项目 {{ row.metric.project }}</span>
              <span v-if="row.metric.inputType === 'DATETIME'">在实测值中填写事件发生时间，测量时间可另填。</span>
              <span v-if="row.metric.inputType === 'DURATION'">已录入起止记录（{{ row.metric.startRef }} → {{ row.metric.endRef }}）时，无需再填本行。</span>
            </p>
          </div>
          <div v-if="durations.length" class="calculated">
            <h2>自动计算时长</h2>
            <div v-for="d in durations" :key="d.metric.metricId" class="line">
              <span>{{ d.metric.stepName }} · {{ d.metric.name }}</span>
              <strong v-if="d.minutes < 0" class="FAILED">结束时间早于开始时间</strong>
              <strong v-else>{{ d.minutes }} min</strong>
            </div>
          </div>
          <div class="actions">
            <button type="button" class="secondary" :disabled="!fields.metrics.some(m => !m.pointCode)" @click="rows.push({ sheet: 1, data: {} })">添加工序记录</button>
            <button type="button" class="secondary" :disabled="!fields.metrics.some(m => m.pointCode)" @click="rows.push({ sheet: 2, data: {} })">添加质量结果</button>
            <button class="primary" type="submit">提交补录</button>
          </div>
        </fieldset>
        <button v-if="manual?.state === 'FINISHED'" type="button" class="secondary" @click="resetForm">继续补录下一批</button>
      </form>

      <div v-if="tab !== tabs[2] && result" class="pane report" aria-live="polite">
        <div class="line">
          <h2>{{ result.state === "PREVIEW" ? "预检结果 · 尚未写入" : "写入结果" }}</h2>
          <span class="summary">共 {{ result.items.length }} 批 · {{ result.items.filter(i => i.state === "FAILED").length }} 批未通过</span>
          <button v-if="result.errors.length" class="secondary" :disabled="busy" @click="exportErrors">下载错误清单</button>
        </div>
        <div v-if="result.errors.length" class="scroll">
          <table><thead><tr><th>总批号</th><th>工作表 / 行</th><th>问题字段</th><th>原值</th><th>原因</th></tr></thead>
            <tbody><tr v-for="(e, i) in result.errors" :key="i"><td>{{ e.batchNo || '缺失' }}</td>
              <td>{{ e.sheet }} / {{ e.rowNumber }}</td><td>{{ e.field }}</td><td>{{ e.original || "空" }}</td><td>{{ e.reason }}</td></tr></tbody>
          </table>
        </div>
        <div class="scroll">
          <table><thead><tr><th>总批号</th><th>原始行数</th><th>状态</th></tr></thead>
            <tbody><tr v-for="item in result.items" :key="item.batchNo"><td>{{ item.batchNo || '缺失' }}</td>
              <td>{{ item.rowCount }}</td><td><strong :class="item.state">{{ state[item.state] }}</strong></td></tr></tbody>
          </table>
        </div>
      </div>

      <div v-if="tab === tabs[2]" class="pane">
        <form class="actions" @submit.prevent="loadTab">
          <input v-model="search" aria-label="查询总批号" placeholder="输入总批号" />
          <button type="submit" class="secondary" :disabled="busy">查询</button>
          <span>显示最近录入的 100 批</span>
        </form>
        <div v-if="ledger.length" class="scroll">
          <table><thead><tr><th>总批号</th><th>生产日期</th><th>批记录号</th><th>来源</th><th>录入人</th><th>录入时间</th><th>成品报告号</th><th>成品结论</th></tr></thead>
            <tbody><tr v-for="b in ledger" :key="b.id" :class="{ chosen: expanded?.id === b.id }">
              <td><button class="text-button" :disabled="busy" @click="show(b)">{{ b.batchNo }}</button></td>
              <td>{{ b.historyDate || '未知' }}</td>
              <td>{{ b.recordNo || '—' }}</td><td>{{ b.dataOrigin === 'EXCEL' ? 'Excel 导入' : '手工补录' }}</td>
              <td>{{ b.recorder }}</td><td>{{ productionTime(b.createdAt) }}</td>
              <td>{{ b.qcDocumentNo || '—' }}</td><td>{{ b.qcResult || '—' }}</td>
            </tr></tbody>
          </table>
        </div>
        <p v-else-if="!busy && !error">暂无符合条件的历史批次。</p>
        <template v-if="detail && expanded">
          <h2>批次 {{ expanded.batchNo }} · 工序记录与检验结果</h2>
          <div v-if="detail.readings.length" class="scroll">
            <table><thead><tr><th>工序 / 步骤 / 表单</th><th>设备 / 位号</th><th>监测项目</th><th>指标</th><th>序号</th><th>实测值</th><th>测量时间</th><th>请验 / 轮次</th></tr></thead>
              <tbody><tr v-for="(r, i) in detail.readings" :key="i">
                <td>{{ r.step }} / {{ r.operation ? r.operation + ' / ' : '' }}{{ r.form }}</td><td>{{ r.equipmentSnapshot || '未知' }} / {{ r.pointTag || '未知' }}</td>
                <td>{{ r.project || '—' }}</td><td>{{ r.metric }}</td><td>{{ r.occurrence }}</td>
                <td>{{ r.inputType === 'DATETIME' ? r.value.replace('T', ' ') : r.value }} {{ r.unit }}</td>
                <td>{{ r.measuredAt ? productionTime(r.measuredAt) : '未知' }}</td>
                <td>{{ r.roundId ? roundLabels.get(r.roundId) : '—' }}</td>
              </tr></tbody>
            </table>
          </div>
          <div v-if="detail.rounds.length" class="scroll">
            <table><thead><tr><th>工序 / 请验点</th><th>请验序号</th><th>检验轮次</th><th>报告号</th><th>检验结论</th><th>完成时间</th></tr></thead>
              <tbody><tr v-for="q in detail.rounds" :key="q.id"><td>{{ q.step }} / {{ q.name }}</td>
                <td>{{ q.seq }}</td><td>{{ q.roundNo }}</td><td>{{ q.reportNo || '—' }}</td>
                <td>{{ q.conclusion }}</td><td>{{ q.finishedAt ? productionTime(q.finishedAt) : '未知' }}</td></tr></tbody>
            </table>
          </div>
          <p v-if="!detail.rounds.length && !detail.readings.length">此批次仅登记了批次信息。</p>
        </template>
      </div>
    </div>
  </section>
</template>

<style scoped>
.history { display:grid; gap:18px; grid-template-columns:minmax(0,1fr); }
.box { background:var(--surface); border:1px solid var(--line); border-radius:14px; padding:0 24px; min-width:0; }
.box:only-child, .box:not(:has(.tabs)) { padding:24px; }
.tabs, .actions, .line { display:flex; align-items:center; gap:12px; flex-wrap:wrap; }
.line { justify-content:space-between; }
.tabs { gap:24px; border-bottom:1px solid var(--line); }
.tabs button { min-height:52px; padding:0 2px; font-weight:600; color:var(--text-secondary); border:0; border-radius:0; background:none; border-bottom:3px solid transparent; }
.tabs button[aria-pressed=true] { color:var(--brand); border-color:currentColor; }
.pane, fieldset { display:grid; gap:20px; min-width:0; grid-template-columns:minmax(0,1fr); }
.pane { padding:24px 0; }
.flow > div + div, .report { padding-top:20px; border-top:1px solid var(--line); }
h2 { margin:0; font-size:16px; }
.pane p, .actions span { font-size:13px; line-height:1.75; color:var(--text-secondary); }
.pane p { margin:6px 0 0; }
.upload,.entry { padding:16px; background:var(--surface-muted); border-radius:10px; margin-top:12px; }
.upload { border:1px dashed var(--line); }
.upload input { width:auto; max-width:100%; padding:0; border:none; background:transparent; }
.upload input::file-selector-button { background:var(--surface); border:1px solid var(--line); color:var(--brand); padding:8px 14px; border-radius:7px; margin-right:12px; cursor:pointer; }
.num { display:inline-grid; place-items:center; border-radius:50%; width:25px; height:25px; font-size:14px; color:var(--brand); background:var(--brand-soft); margin-right:9px; }
.summary { color:var(--text-secondary); font-size:13px; margin-right:auto; }
.entry .line { margin-bottom:12px; }
.mapping { display:flex; gap:4px 18px; flex-wrap:wrap; overflow-wrap:anywhere; }
.mapping:empty { display:none; }
.calculated { display:grid; gap:10px; border-radius:10px; padding:16px; background:var(--brand-soft); }
.calculated .line { font-size:14px; }
fieldset { margin:0; padding:0; border:0; }
label { display:grid; gap:6px; font-size:13px; min-width:0; }
.version { width:min(390px,100%); }
.grid { display:grid; grid-template-columns:repeat(4,minmax(0,1fr)); gap:14px; align-items:end; }
.wide { grid-column:span 2; }
input:not([type=file]),select { min-width:0; width:100%; height:38px; padding:0 10px; border:1px solid var(--line); background:var(--surface); color:inherit; border-radius:7px; }
.actions input { max-width:260px; }
.scroll { overflow:auto; max-height:380px; }
table { width:100%; border-collapse:collapse; text-align:left; font-size:13px; }
th,td { padding:12px; border-bottom:1px solid var(--line); white-space:nowrap; }
th,.chosen { background:var(--surface-muted); }
th { position:sticky; top:0; }
.FAILED { color:var(--danger); }
.DONE { color:var(--brand); }
@media(min-width:1001px) { .batch-fields { grid-template-columns:repeat(5,minmax(0,1fr)); } }
@media(max-width:1000px) { .grid { grid-template-columns:repeat(2,minmax(0,1fr)); } }
@media(max-width:640px) {
  .box { padding:0 12px; }
  .tabs { gap:12px; }
  .grid { grid-template-columns:1fr; }
  .wide { grid-column:auto; }
  .page-heading { flex-wrap:wrap; }
}
</style>
