<script setup lang="ts">
import { computed, onUnmounted, ref, shallowRef, watch } from "vue";
import { api, ApiError, profile } from "./api";
import Icon from "./ProductionBoardIcon.vue";
import { productionTime } from "./productionApi";
import { processLabel, processDeviation } from "./productionStandards";
import type { TraceTarget } from "./productionTrace";
import type { Directory, Metric } from "./productionLeader";
import type { DemoSession } from "./productionWallDemo";
import {
  batchOrigins, defaultTrendIds, demoTrend, loadTrendPreferences, methodLabel, monitorGroups, historicalBand, referenceLines, type ReferenceMode,
  trendAxis, trendBatches, trendColor, trendPath, trendSources, trendTicks, trendView, viewGroup,
  type MonitorGroup, type TrendRange, type TrendSample, type TrendTarget, type TrendView,
} from "./productionMonitor";

/** 切换到模拟数据会重建组件，演示不读写个人视图。 */
const props = defineProps<{ visible:boolean; session?:DemoSession; target?:TrendTarget }>();
const emit = defineEmits<{ trace:[item:TraceTarget]; rule:[id:string]; alert:[target:{id:string;done:boolean}]; consumed:[] }>();
const directory = shallowRef<Directory>();
const groups = computed(()=>monitorGroups(directory.value?.metrics || []));
const groupKey = ref(""), ids = ref<string[]>([]);
const group = computed(()=>groups.value.find(g=>g.key===groupKey.value));
const available = computed(()=>group.value?.metrics || []);
const defaults = computed(()=>defaultTrendIds(available.value));
const lines = computed(()=>ids.value.map(id=>available.value.find(m=>m.id===id)).filter((m):m is Metric=>!!m));
const route = computed(()=>group.value?.route);
const products = computed(()=>[...new Map(groups.value.map(g=>[g.route,g.metrics[0]])).values()]
  .sort((a,b)=>(b.lastBatchAt||"").localeCompare(a.lastBatchAt||"")));
const nodes = computed(()=>new Map(groups.value.filter(g=>g.route===route.value).map(g=>[g.node,g.metrics[0]])));
const projects = computed(()=>groups.value.filter(g=>g.route===route.value && g.node===group.value?.node));
// 仅模拟会话提供完整 40 批样本。正式趋势接口仍限制在 30 批以内。
const limits = props.session ? [3,5,10,20,30,40] : [3,5,10,20,30];
const maxLimit = limits.at(-1)!;
const range = ref<TrendRange>({source:"ALL", limit:10, from:"", to:"", batchId:""});
const customLimit=ref(10), limitDialog=ref<HTMLDialogElement>();
const anchor = ref(""), selected = ref(""), hovered = ref(""), marked = ref(false);
const rows = shallowRef<TrendSample[]>([]);
const batches = computed(()=>trendBatches(rows.value));
const histories = computed(()=>batches.value.filter(b=>b.dataOrigin!=="ONLINE").length);
const grid = ref<HTMLDivElement>();
const widthEm = ref(0), heightEm = ref(0);
watch(grid,(el,_,cleanup)=>{
  if (!el) return;
  const observer = new ResizeObserver(([entry])=>{
    const em = parseFloat(getComputedStyle(el).fontSize);
    widthEm.value=entry.contentRect.width/em;
    heightEm.value=entry.contentRect.height/em;
  });
  observer.observe(el);
  cleanup(()=>observer.disconnect());
});
// 仅控制批号的可见性，折线、数据点和可点选的批次列始终使用完整数据。
const ticks = computed(()=>trendTicks(batches.value.length,widthEm.value,7.4));
const dense = computed(()=>ticks.value.size < batches.value.length);
const index = computed(()=>{
  const found=batches.value.findIndex(b=>b.id===(hovered.value||selected.value));
  return found===-1 ? batches.value.length-1 : found;
});
const current = computed(()=>batches.value[index.value]);
const previous = computed(()=>batches.value[index.value-1]);
const referenceMode = ref<ReferenceMode>("process");
const single = computed(()=>lines.value.length===1 ? current.value?.values.get(lines.value[0].id) : undefined);
const references = computed(()=>referenceLines(rows.value,referenceMode.value,single.value));
watch(ids,()=>{
  referenceMode.value=lines.value.length===1 && !processLabel(lines.value[0]) ? "management" : "process";
});
const axis = computed(()=>trendAxis([...rows.value.flatMap(r=>r.value==null?[]:[Number(r.value)]), ...references.value.map(l=>l.value)]));
const bottom = computed(()=>axis.value[0]), top = computed(()=>axis.value.at(-1)!);
const percent = (value:number) => (top.value-value)/(top.value-bottom.value)*100+"%";
const abnormal = (s?:TrendSample)=>s?.outcome==="HIGH" || s?.outcome==="LOW";
const count = computed(()=>rows.value.filter(abnormal).length);
const pending = ref(false), problem = ref(""), hint=ref("");
const picker = ref<HTMLDialogElement>(), details = ref<HTMLDialogElement>(), dates = ref<HTMLDialogElement>();
const start = ref(""), end = ref(""), choices=ref<string[]>([]);
const saved = new Map<string,string[]>();
const storageKey=!props.session && profile.value ? "ims.production.trends."+profile.value.user.id : "";
const {preferences,recent}=loadTrendPreferences(storageKey);
const views=ref(preferences), viewDialog=ref<HTMLDialogElement>();
const viewName=ref(""), removeName=ref(""), storageWarning=ref("");
const namedViews=computed(()=>views.value.favorites.map(v=>({view:v,group:viewGroup(groups.value,v)})));
const replacing=computed(()=>views.value.favorites.findIndex(v=>v.name===viewName.value.trim()));
let request: AbortController | undefined, catalogRequest: AbortController | undefined;
const back = ref<{key:string;ids:string[];range:TrendRange;anchor:string;selected:string}>();
const series = computed(()=>lines.value.map(m=>{
  const values = batches.value.map(b=>b.values.get(m.id));
  const raw = values.map(s=>s?.value==null?null:Number(s.value));
  const sample = current.value?.values.get(m.id), prior = previous.value?.values.get(m.id);
  const delta = sample?.value!=null && prior?.value!=null ? Number((Number(sample.value)-Number(prior.value)).toFixed(8)) : null;
  const history = historicalBand(sample);
  const deviation = sample?.method==="AVG" ? "" : processDeviation(m,sample?.value);
  return {m, values, raw, sample, prior, delta, history, deviation, color:trendColor(m,available.value),
    path:axis.value.length?trendPath(raw,bottom.value,top.value):""};
}));
const valueTicks = computed(()=>{
  const chars = Math.max(0,...rows.value.map(s=>(s.value?.length ?? 0)+(abnormal(s)?2:0)));
  return trendTicks(batches.value.length,widthEm.value,chars*.5+.4);
});
const plotHeight = computed(()=>Math.max(11.3,Math.ceil(lines.value.length/2)*1.4));
const annotations = computed(()=>batches.value.map((_,i)=>{
  const placed = new Map<string,{left?:boolean;offset?:string}>();
  const markColumn = marked.value ? !dense.value || valueTicks.value.has(i) : lines.value.length===1 && index.value===i;
  const height = dense.value ? heightEm.value : plotHeight.value;
  const points = series.value.flatMap(l=>{
    const value=l.raw[i];
    return value==null ? [] :
      [{id:l.m.id,y:(top.value-value)/(top.value-bottom.value)*height,risk:abnormal(l.values[i])}];
  }).sort((a,b)=>a.y-b.y);
  const labels = points.filter(p=>markColumn || p.risk);
  if (dense.value) {
    // 窄列只能在点的上方或下方排字。优先标超限值，过密的普通值在下方批次详情查看。
    const occupied:number[]=[];
    for (const {id,y,risk} of labels.sort((a,b)=>Number(b.risk)-Number(a.risk))) {
      const shift = [-1.2,1.2,-2.5,2.5].find(d=>
        y+d>=-.7 && y+d<=height+.7 && points.every(p=>Math.abs(y+d-p.y)>1.05)
        && occupied.every(at=>Math.abs(y+d-at)>1.2));
      if (shift==null && !risk) continue;
      const at = shift ?? -1.2;
      placed.set(id,{offset:at/.85+"em"});
      occupied.push(y+at);
    }
    return placed;
  }
  if(labels.length===1)return placed.set(labels[0].id,{});
  const next = [0,0];
  labels.forEach(({id,y},j)=>{
    const side=j%2;
    const remaining=Math.ceil((labels.length-j)/2);
    const at=Math.min(Math.max(y,next[side]),height-(remaining-1)*1.4);
    placed.set(id,{left:side===1,offset:(at-y)/.85+"em"});
    next[side]=at+1.4;
  });
  return placed;
}));
const partialLabels = computed(()=>marked.value && dense.value &&
  annotations.value.some((labels,i)=>labels.size<series.value.filter(l=>l.raw[i]!=null).length));
/** 同名检测值用所属详细步骤与表名消歧。 */
function name(m:Metric) {
  if (available.value.filter(a=>a.name===m.name).length===1) return m.name;
  return [m.operationName,m.formName,m.name].filter(Boolean).join(" · ");
}
function traceBatch(sample?:TrendSample) {
  details.value?.close();
  emit("trace",{batchId:current.value.id,batchNo:current.value.no,nodeKey:group.value?.node,
    metricId:sample?.metricId,readingId:sample?.readingId ?? undefined,rev:sample?.rev ?? undefined});
}
function caption(s?:TrendSample) {
  if (s?.value==null) return "未记录";
  if (s.method==="AVG") return "批次平均值";
  if (s.dataOrigin!=="ONLINE") return "历史记录";
  if (abnormal(s)) return (s.severe?"严重 · ":"")+(s.outcome==="HIGH"?"超上限 ↑":"低于下限 ↓");
  return s.outcome==="IN_RANGE"?"管理范围内":"未设管理规则";
}
function choose(g?:MonitorGroup, wanted?:string[]) {
  groupKey.value=g?.key || "";
  const keep=(wanted || saved.get(groupKey.value) || []).filter(id=>g?.metrics.some(m=>m.id===id));
  ids.value=keep.length ? keep : defaultTrendIds(g?.metrics || []);
  selected.value=hovered.value=hint.value="";
}
function change(routeCode:string,node?:string,key?:string) {
  back.value=undefined;
  range.value.batchId=anchor.value="";
  choose(groups.value.find(g=>g.route===routeCode && (!node || g.node===node) && (!key || g.key===key)));
}
function apply(idsNow:string[]) {
  ids.value=idsNow;
  saved.set(groupKey.value,idsNow);
  picker.value?.close();
}
/** 常用视图不固定截止批号，从提醒进入时仍可随时返回原有选择。 */
function openView(v:TrendView, g:MonitorGroup) {
  back.value=undefined;
  anchor.value="";
  range.value={source:v.source,limit:v.limit,from:v.from,to:v.to,batchId:""};
  choose(g,v.ids);
  saved.set(g.key,ids.value);
  viewDialog.value?.close();
}
function writePreferences() {
  if(!storageKey)return;
  try {
    localStorage.setItem(storageKey, JSON.stringify(views.value));
    storageWarning.value="";
  } catch { storageWarning.value="本机存储不可用，本次调整仅在当前页面有效。"; }
}
function saveView(){
  const item={name:viewName.value.trim(),...trendView(ids.value,range.value)};
  if(replacing.value>=0)views.value.favorites[replacing.value]=item;
  else views.value.favorites.unshift(item);
  writePreferences();
  viewName.value=removeName.value="";
}
function removeView(name:string){
  views.value.favorites=views.value.favorites.filter(v=>v.name!==name);
  if(views.value.defaultName===name)views.value.defaultName="";
  removeName.value="";
  writePreferences();
}
function setDefault(name:string){
  views.value.defaultName=views.value.defaultName===name ? "" : name;
  writePreferences();
}
function setLimit(select:HTMLSelectElement){
  if(select.value==="custom"){
    select.value=String(range.value.limit);
    customLimit.value=range.value.limit;
    limitDialog.value?.showModal();
  } else {
    range.value.limit=Number(select.value);
    selected.value="";
  }
}
function applyDates() {
  range.value.from=start.value;
  range.value.to=end.value;
  range.value.batchId=anchor.value=selected.value="";
  dates.value?.close();
}
function restore() {
  if(!back.value)return;
  const b=back.value;
  choose(groups.value.find(g=>g.key===b.key),b.ids);
  range.value=b.range;
  selected.value=b.selected;
  anchor.value=b.anchor;
  back.value=undefined;
}
/** 从预警或进度定位本批。来源工序不可用时明确提示，不跳到无关产品。 */
function locate(target: TrendTarget) {
  const g=groups.value.find(item=>target.metricId ? item.metrics.some(m=>m.id===target.metricId)
    : item.route===target.routeCode && item.node===target.nodeKey);
  if (!g) {
    hint.value=target.batchNo+" 对应的监测项目未开启趋势展示或不可查看。";
    return;
  }
  if(group.value && !back.value)back.value={key:groupKey.value, ids:ids.value, range:{...range.value}, anchor:anchor.value, selected:selected.value};
  choose(g,target.metricId?[target.metricId]:undefined);
  range.value={source:target.source??"ONLINE",limit:range.value.limit,from:"",to:"",batchId:target.batchId};
  anchor.value=target.batchNo;
  selected.value=target.batchId;
}
function failed(e:unknown) {
  if(e instanceof ApiError && [401,403].includes(e.status)){
    directory.value=undefined;
    rows.value=[];
    choose();
    details.value?.close();
    picker.value?.close();
    viewDialog.value?.close();
  }
  problem.value=(e as Error).message;
}
/** 更新目录时保留当前工序和勾选项。后台刷新不延长登录会话。 */
async function catalog() {
  catalogRequest?.abort();
  const controller = catalogRequest = new AbortController();
  try {
    const data=props.session?.directory ?? await api<Directory>("/production/leader/rules",{signal:controller.signal},false);
    if (controller.signal.aborted) return;
    const initial=!directory.value;
    directory.value=data;
    const restoreGroup=initial && recent && viewGroup(groups.value,recent);
    if (restoreGroup && recent) {
      openView(recent,restoreGroup);
    } else if(!group.value) {
      const first=products.value[0];
      choose(groups.value.find(g=>g.route===first?.routeCode));
      if(initial && recent)hint.value="原视图的工艺或子项已不可用，已切换至当前可见工艺。";
    } else if(lines.value.length!==ids.value.length) {
      choose(group.value);
      hint.value="部分曲线已停用，已按当前工艺更新。";
    }
    if(props.target) { locate(props.target); emit("consumed"); }
    if(!group.value)problem.value="";
  } catch(e) { if(!controller.signal.aborted)failed(e); }
}
const query = computed(()=>{
  if(!lines.value.length)return "";
  const q=new URLSearchParams({ids:ids.value.join(","),source:range.value.source,limit:String(range.value.limit)});
  if(range.value.from)q.set("from",range.value.from);
  if(range.value.to)q.set("to",range.value.to);
  if(range.value.batchId)q.set("batchId",range.value.batchId);
  return q.toString();
});
async function load() {
  request?.abort();
  if(!query.value || !props.visible)return;
  const controller=request=new AbortController();
  pending.value=true;
  try {
    const result=props.session ? demoTrend(props.session,lines.value,range.value) :
      (await api<{items:TrendSample[]}>("/production/leader/trends?"+query.value,{signal:controller.signal},false)).items;
    if(controller.signal.aborted)return;
    rows.value=result;
    problem.value="";
  } catch(e) { if(!controller.signal.aborted)failed(e); }
  finally { if(!controller.signal.aborted)pending.value=false; }
}
async function refresh() {
  const before=query.value;
  await catalog();
  if(before && before===query.value)await load();
}
watch(query,value=>{
  rows.value=[];
  if(storageKey && value && !back.value) {
    try { sessionStorage.setItem(storageKey, JSON.stringify(trendView(ids.value,range.value))); }
    catch { storageWarning.value="本机存储不可用，刷新后将恢复默认选择。"; }
  }
  void load();
});
watch([()=>props.visible,()=>props.target],([visible,target],old)=>{
  if(visible && old[0] && !target)return;
  if(visible) {
    if(props.target)rows.value=[];
    void refresh();
  } else {
    request?.abort();
    catalogRequest?.abort();
    details.value?.close();
    picker.value?.close();
    dates.value?.close();
    viewDialog.value?.close();
    limitDialog.value?.close();
    hovered.value="";
  }
},{immediate:true});
// 新批次与填报记录按周期更新，查阅批次详情时保持用户当前读取的记录。
let cycles=0;
const timer=window.setInterval(()=>{
  if(!props.visible || document.hidden || props.session || pending.value || details.value?.open || picker.value?.open ||
    dates.value?.open || limitDialog.value?.open || viewDialog.value?.open)return;
  if(!directory.value || ++cycles%6===0)void refresh();
  else void load();
},10000);
onUnmounted(()=>{request?.abort();catalogRequest?.abort();window.clearInterval(timer);});
</script>
<template>
  <section class="pm-monitor" aria-label="跨批次趋势">
    <div v-if="problem" class="pm-notice" role="alert">
      {{problem}} {{rows.length ? ' · 暂时保留上次成功读取的趋势' : ''}} <button @click="refresh">重试</button>
    </div>
    <div v-if="hint" class="pm-notice" role="status">{{hint}} <button @click="hint=''">关闭</button></div>
    <div v-if="!group" class="pm-empty">
      <h2>{{directory ? '暂无可查看的生产指标' : problem ? '趋势暂不可用' : '正在读取生产工艺…'}}</h2>
      <p v-if="directory">可在产品工艺中设置数值或自动时长，启用后在这里查看授权车间的批次趋势。</p>
    </div>
    <template v-else>
      <div class="pm-selectors">
        <label>产品与工艺版本
          <select aria-label="产品与工艺版本" :value="route" @change="change(($event.target as HTMLSelectElement).value)">
            <option v-for="m in products" :key="m.routeCode" :value="m.routeCode">{{m.productName}} · {{m.productVersion ? 'V'+m.productVersion : '历史版 '+m.routeCode.slice(-6)}}</option>
          </select>
        </label>
        <label>生产工序
          <select aria-label="生产工序" :value="group.node" @change="change(group.route,($event.target as HTMLSelectElement).value)">
            <option v-for="[key,m] in nodes" :key="key" :value="key">{{m.displayNo}} {{m.nodeName}} · {{m.executionSite}}</option>
          </select>
        </label>
        <label>监测项目
          <select aria-label="监测项目" :value="group.key" @change="change(group.route,group.node,($event.target as HTMLSelectElement).value)">
            <option v-for="g in projects" :value="g.key" :key="g.key">{{g.project}}{{g.unit ? '（'+g.unit+'）':''}}</option>
          </select>
        </label>
        <label>数据来源
          <select v-model="range.source" aria-label="数据来源" @change="back=undefined;selected=anchor=range.batchId=''">
            <option v-for="(label,key) in trendSources" :key="key" :value="key">{{label}}</option>
          </select>
        </label>
        <label>批次范围
          <select :value="range.limit" aria-label="批次范围" @change="setLimit($event.target as HTMLSelectElement)">
            <option v-for="n in limits" :key="n" :value="n">近 {{n}} 批</option>
            <option v-if="!limits.includes(range.limit)" :value="range.limit">近 {{range.limit}} 批</option>
            <option value="custom">自定义…</option>
          </select>
        </label>
        <button class="pm-btn" aria-label="建批日期" title="按在线建批日期或历史生产日期筛选" :class="{active:range.from || range.to}" @click="start=range.from;end=range.to;dates?.showModal()">{{range.source==="ONLINE"?"建批日期":"批次日期"}}</button>
        <button class="pm-btn" @click="viewName=removeName='';viewDialog?.showModal()">常用视图</button>
        <button class="pm-btn" :disabled="pending" @click="refresh">刷新趋势</button>
      </div>
      <div v-if="anchor || back || range.from || range.to" class="pm-tools">
        <button v-if="back" class="pm-link" @click="restore">← 返回原趋势</button>
        <button v-if="anchor" class="pm-btn" @click="anchor=range.batchId=selected=''">截至 {{anchor}} ×</button>
        <button v-if="range.from || range.to" class="pm-btn" @click="range.from=range.to=selected=''">{{range.from||'不限'}} 至 {{range.to||'不限'}} ×</button>
      </div>
      <div class="pm-title">
        <h2>{{lines[0]?.nodeName}} · {{group.project}}趋势 <small v-if="group.unit">（{{group.unit}}）</small></h2>
        <span class="pm-info" v-if="!pending || batches.length">近 {{range.limit}} 批 · 实际 {{batches.length}} 批
          <template v-if="histories && range.source==='ALL'">（含历史 {{histories}} 批）</template>
          <span v-if="count" class="pm-risk"> · {{count}} 个超限点</span>
          <template v-if="dense"> · 批号间隔显示</template>
          <template v-if="partialLabels"> · 密集处省略数值标注</template>
        </span>
      </div>
      <div class="pm-legend">
        <button v-for="l in series" :key="l.m.id" class="pm-tag" :style="{'--ink-line':l.color}" :disabled="lines.length===1"
          :title="lines.length>1?'移除 '+name(l.m):name(l.m)" @click="apply(ids.filter(id=>id!==l.m.id))">
          <i></i>{{name(l.m)}}<small v-if="l.m.mode==='MULTI'"> · {{methodLabel(l.m)}}</small><span v-if="lines.length>1" aria-hidden="true">×</span>
        </button>
        <button class="pm-link" @click="choices=[...ids];picker?.showModal()">选择子项 ＋</button>
        <span v-if="lines.length>4" class="pm-info">曲线较多，可减少子项以便区分。</span>
        <span class="pm-grow"></span>
        <template v-if="lines.length===1">
          <span v-if="referenceMode!=='hidden' && !references.length && single?.value!=null" class="pm-info">
            {{referenceMode==='history'?'不足 3 批':referenceMode==='process'?'本版未设工艺标准':'无统一管理界限'}}
          </span>
          <select class="pm-reference" v-model="referenceMode" aria-label="对照线">
            <option value="process">工艺标准</option>
            <option value="management">管理界限</option>
            <option value="history" v-if="!session">本批历史参考</option>
            <option value="hidden">隐藏对照线</option>
          </select>
          <button v-if="!lines[0].historyOnly" class="pm-link" @click="emit('rule',ids[0])">管理预警规则</button>
        </template>
        <button class="pm-btn" :aria-pressed="marked" @click="marked=!marked">{{marked?'隐藏数值':'标注数值'}}</button>
      </div>
      <div v-if="!batches.length" class="pm-empty">
        <h2>{{pending ? '正在读取趋势…' : problem ? '未取得趋势记录' : '当前范围内没有生产批次'}}</h2>
        <p v-if="!pending && !problem">可更换工艺版本、数据来源或批次日期。历史记录须与所选工艺版本对应。</p>
      </div>
      <template v-else>
        <div class="pm-plot-window">
          <div class="pm-plot" :style="{'--batches':batches.length}">
            <div ref="grid" class="pm-grid" :class="{'pm-dense':dense}" :style="{minHeight:plotHeight+'em'}">
              <div class="pm-band" :style="{left:(index/batches.length*100)+'%'}"></div>
              <span v-for="value in axis" :key="value" class="pm-tick" :style="{top:percent(value)}"><b>{{value}}</b></span>
              <span v-if="referenceMode==='history' && references.length" class="pm-limit pm-range"
                :style="{top:percent(references.at(-1)!.value),height:(references.at(-1)!.value-references[0].value)/(top-bottom)*100+'%'}">
                <b>历史参考 {{references[0].value}}<template v-if="references.length>1">–{{references[1].value}}</template></b>
              </span>
              <template v-else>
                <span v-for="r in references" :key="r.key" class="pm-limit" :class="{'pm-process':referenceMode==='process'}" :style="{top:percent(r.value)}">
                  <b>{{r.name}} {{r.value}}</b>
                </span>
              </template>
              <svg v-if="axis.length" viewBox="0 0 100 100" preserveAspectRatio="none" role="img" :aria-label="group.project+'随批次的变化趋势'">
                <path v-for="(l,i) in series" :key="l.m.id" :d="l.path" vector-effect="non-scaling-stroke"
                  :stroke="l.color" :stroke-dasharray="i>=6 ? (i>=12 ? '3 5':'10 5') : undefined"/>
              </svg>
              <div class="pm-columns" @mouseleave="hovered=''">
                <button v-for="(b,i) in batches" :key="b.id" :aria-label="'查看批次 '+b.no" :aria-pressed="index===i" :title="b.no+' · '+batchOrigins[b.dataOrigin]+' · '+(b.batchAt ? productionTime(b.batchAt) : '日期未记')"
                  @mousemove="!selected && (hovered=b.id)" @focus="hovered='';selected=b.id" @click="hovered='';selected=b.id">
                  <template v-for="l in series" :key="l.m.id">
                    <span v-if="l.raw[i]!=null" class="pm-dot" :class="{risk:abnormal(l.values[i]),ordinary:abnormal(l.values[i]) && !l.values[i]?.severe}"
                      :style="{'--ink-line':l.color, top:percent(l.raw[i]!)}">
                      <b v-if="annotations[i].has(l.m.id)"
                        :class="{'pm-side':annotations[i].get(l.m.id)?.left!=null,'pm-left':annotations[i].get(l.m.id)?.left}"
                        :style="{marginTop:annotations[i].get(l.m.id)?.offset}">{{l.values[i]?.value}}{{l.values[i]?.outcome==='HIGH'?' ↑':l.values[i]?.outcome==='LOW'?' ↓':''}}</b>
                    </span>
                  </template>
                  <span v-if="ticks.has(i)" class="pm-x"><small v-if="b.dataOrigin!=='ONLINE'">史</small>{{b.no}}</span>
                </button>
              </div>
              <p v-if="!axis.length" class="pm-no-data">所选批次尚未填报这些子项</p>
            </div>
          </div>
        </div>
        <div class="pm-foot">
          <div class="pm-number">
            <small>产品批号 · {{batchOrigins[current.dataOrigin]}}</small><b>{{current.no}}</b>
            <small v-if="current.dataOrigin!=='ONLINE'">{{current.dateFromReading?'首次实测':'生产日期'}} {{current.batchAt?productionTime(current.batchAt).slice(0,10):'未记录'}}</small>
          </div>
          <div class="pm-values">
            <button v-for="l in series" :key="l.m.id" :style="{'--ink-line':l.color}" :class="{over:abnormal(l.sample)}" @click="details?.showModal()">
              <small><i></i>{{name(l.m)}}<template v-if="l.m.mode==='MULTI'"> · {{methodLabel(l.m)}}</template></small>
              <span><b>{{l.sample?.value??'未记录'}}</b> {{l.sample?.value!=null?group.unit:''}}
                <strong v-if="abnormal(l.sample)">{{caption(l.sample)}}</strong>
              </span>
              <small v-if="l.deviation" class="pm-check">{{l.deviation}}</small>
              <small>{{l.delta==null ? (previous ? '暂无可比值':'首个批次') : '较上批 '+(l.delta>0?'+':'')+l.delta+' '+group.unit}}</small>
              <small v-if="!session && l.history?.range" :class="{'pm-check':l.history.status!=='范围内'}">
                前 {{l.history.count}} 批 {{l.history.range.low}}–{{l.history.range.high}} · {{l.history.status}}
              </small>
            </button>
          </div>
          <div class="pm-buttons">
            <button class="pm-btn emphasis" @click="details?.showModal()">本批记录</button>
            <button v-if="!session" class="pm-link" @click="traceBatch(lines.length===1?single:undefined)">批次追溯</button>
            <button v-if="selected" class="pm-link" @click="selected=hovered=''">跟随最新</button>
          </div>
        </div>
      </template>
    </template>
    <dialog ref="picker" class="pm-dialog pm-picker" aria-label="选择监测子项" @click.self="picker?.close()">
      <form @submit.prevent="apply(choices)">
        <div class="pm-picker-head">
          <h2>选择监测子项</h2>
          <span class="pm-context">{{group?.metrics[0].nodeName}} · {{group?.project}}<template v-if="group?.unit">（{{group.unit}}）</template></span>
          <button type="button" aria-label="关闭选择窗口" @click="picker?.close()"><Icon name="close"/></button>
        </div>
        <div class="pm-picker-list">
          <table aria-label="可选监测子项">
            <thead>
              <tr>
                <th scope="col">
                  <label>
                    <input v-if="available.length<=20" type="checkbox" aria-label="全选子项"
                      :checked="choices.length===available.length" :indeterminate="choices.length>0 && choices.length<available.length"
                      @change="choices=choices.length===available.length ? [] : available.map(m=>m.id)"/>
                    <span>监测子项</span>
                  </label>
                </th>
                <th scope="col">曲线颜色</th>
                <th scope="col">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="m in available" :key="m.id" :class="{chosen:choices.includes(m.id)}">
                <td>
                  <label :title="[m.operationName,m.formName,methodLabel(m)].filter(Boolean).join(' · ')">
                    <input type="checkbox" v-model="choices" :value="m.id" :aria-label="name(m)" :disabled="!choices.includes(m.id)&&choices.length>=20"/>
                    <span>{{name(m)}}<span v-if="m.mode==='MULTI'" class="pm-method"> · {{methodLabel(m)}}</span></span>
                    <span v-if="defaults.includes(m.id)" class="pm-default">默认</span>
                  </label>
                </td>
                <td><span class="pm-swatch" :style="{'--ink-line':trendColor(m,available)}"></span></td>
                <td><button type="button" class="pm-link" @click="apply([m.id])">只看此项</button></td>
              </tr>
            </tbody>
          </table>
        </div>
        <div class="pm-tools">
          <span role="status" class="pm-count">已选 <b>{{choices.length}}</b> / {{available.length}} 项<template v-if="available.length>20">（最多 20 项）</template></span>
          <button type="button" class="pm-link" @click="choices=[...defaults]"><Icon name="reset"/>恢复默认</button>
          <span class="pm-grow"></span>
          <button type="button" class="pm-btn" @click="picker?.close()">取消</button>
          <button class="pm-btn emphasis" :disabled="!choices.length">应用选择</button>
        </div>
      </form>
    </dialog>
    <dialog ref="limitDialog" class="pm-dialog" aria-label="自定义批次范围" @click.self="limitDialog?.close()">
      <form @submit.prevent="range.limit=customLimit;selected='';limitDialog?.close()">
        <h2>自定义批次范围</h2>
        <label>自定义批次数量<input type="number" min="1" :max="maxLimit" required v-model.number="customLimit"/></label>
        <small>选择 1 至 {{maxLimit}} 批。符合条件的批次不足时，显示全部匹配结果。</small>
        <div class="pm-tools">
          <span class="pm-grow"></span>
          <button type="button" class="pm-link" @click="limitDialog?.close()">取消</button>
          <button class="pm-btn emphasis">应用范围</button>
        </div>
      </form>
    </dialog>
    <dialog ref="dates" class="pm-dialog" aria-label="选择建批日期" @click.self="dates?.close()">
      <form @submit.prevent="applyDates">
        <h2>批次日期</h2>
        <span class="pm-info">按上海时间筛选，含起止当天。在线批次按建批日，历史批次按生产日或首次实测日。限定日期后不含日期未知的批次。</span>
        <label>开始日期<input type="date" v-model="start" :max="end"/></label>
        <label>结束日期<input type="date" v-model="end" :min="start"/></label>
        <div class="pm-tools">
          <button type="button" class="pm-link" @click="start=end=''">清空日期</button>
          <span class="pm-grow"></span>
          <button type="button" class="pm-btn" @click="dates?.close()">取消</button>
          <button class="pm-btn emphasis">应用日期</button>
        </div>
      </form>
    </dialog>
    <dialog ref="viewDialog" class="pm-dialog wide" aria-label="常用视图" @click.self="viewDialog?.close()">
      <form @submit.prevent="saveView">
        <div class="pm-title">
          <h2>常用视图</h2>
          <button type="button" class="pm-btn" @click="viewDialog?.close()">关闭 ×</button>
        </div>
        <small>{{session?'演示视图仅在本次模拟中保留。':'仅在本机为当前账号保存。新开页面时使用默认视图，刷新页面保留当前选择。'}}</small>
        <div class="pm-save">
          <label>视图名称<input type="text" required maxlength="40" placeholder="例如 溶糖升温与降温" v-model="viewName"/></label>
          <button class="pm-btn emphasis" :disabled="!viewName.trim()">{{replacing<0?'保存当前视图':'更新同名视图'}}</button>
        </div>
        <small>当前选择 · {{lines[0]?.productName}} · {{lines[0]?.nodeName}} · {{group?.project}} · {{lines.length}} 条曲线 · {{trendSources[range.source]}} · 近 {{range.limit}} 批
          <template v-if="range.from || range.to"> · {{range.from||'不限'}} 至 {{range.to||'不限'}}</template>
          <template v-if="anchor"> · 不固定截止批号</template>
        </small>
        <p v-if="storageWarning" role="status" class="pm-notice">{{storageWarning}}</p>
        <div v-if="namedViews.length" class="pm-list">
          <div v-for="{view,group:g} in namedViews" :key="view.name" class="pm-favorite">
            <button type="button" :disabled="!g" class="pm-open" :aria-label="'打开视图 '+view.name" @click="g && openView(view,g)">
              <b>{{view.name}}<span v-if="views.defaultName===view.name">默认</span></b>
              <small v-if="g">{{g.metrics[0].productName}} {{g.metrics[0].productVersion?'V'+g.metrics[0].productVersion:''}} · {{g.metrics[0].nodeName}} · {{g.project}} · {{view.ids.length}} 条曲线 · {{trendSources[view.source]}} · 近 {{view.limit}} 批
                <template v-if="view.from || view.to"> · {{view.from||'不限'}} 至 {{view.to||'不限'}}</template>
              </small>
              <small v-else>对应工艺或部分子项不可用</small>
            </button>
            <div class="pm-tools" v-if="removeName===view.name">
              <button type="button" class="pm-link" @click="removeName=''">取消</button>
              <button type="button" class="pm-btn pm-delete" @click="removeView(view.name)">确认删除</button>
            </div>
            <div class="pm-tools" v-else>
              <button type="button" class="pm-link" v-if="!session && (g || views.defaultName===view.name)" @click="setDefault(view.name)">{{views.defaultName===view.name?'取消默认':'设为默认'}}</button>
              <button type="button" class="pm-btn" @click="removeName=view.name">删除</button>
            </div>
          </div>
        </div>
      </form>
    </dialog>
    <dialog ref="details" class="pm-dialog wide" aria-label="本批记录" @click.self="details?.close()">
      <div v-if="current" class="pm-detail">
        <div class="pm-title"><h2>{{current.no}} · {{group?.project}}记录</h2><button class="pm-btn" @click="details?.close()">关闭 ×</button></div>
        <p class="pm-info">{{lines[0]?.productName}} · {{lines[0]?.nodeName}} · {{batchOrigins[current.dataOrigin]}}
          <template v-if="current.dataOrigin==='ONLINE'"> · 建批 {{productionTime(current.createdAt)}}</template>
          <template v-else>
            <template v-if="current.dateFromReading && current.batchAt"> · 日期取自首次实测 {{productionTime(current.batchAt)}}</template>
            <template v-else> · 生产日期 {{current.batchAt?productionTime(current.batchAt).slice(0,10):'未记录'}}</template>
            · 录入 {{productionTime(current.createdAt)}}
          </template>
          <template v-if="previous"> · 上批 {{previous.no}}</template></p>
        <article v-for="l in series" :key="l.m.id" :style="{'--ink-line':l.color}">
          <div class="pm-title"><b><i></i>{{name(l.m)}}</b>
            <span :class="{'pm-risk':abnormal(l.sample)}"><template v-if="l.sample?.value!=null">{{l.sample.value}} {{group?.unit}} · </template>{{caption(l.sample)}}</span>
          </div>
          <p v-if="l.sample?.method==='AVG' && l.sample.value!=null">按 {{l.sample.count}} 次有效值计算平均值。{{current.dataOrigin==='ONLINE'?'预警按单次实测值判定。':'历史批次不触发实时预警。'}}</p>
          <p v-else-if="l.sample?.value!=null">
            <template v-if="l.m.inputType==='DURATION'">{{l.sample.startTime && l.sample.endTime?'按起止时间计算':'历史直接记录时长'}}</template>
            <template v-else>{{methodLabel(l.m)}}</template>
            <template v-if="l.m.mode==='MULTI' && l.sample.occurrence && l.sample.method!=='OCCURRENCE'"> · 第 {{l.sample.occurrence}} 次</template>
            <template v-if="l.sample.measuredAt"> · 实测 {{productionTime(l.sample.measuredAt)}}</template>
            <template v-else> · 实测时间未记录</template>
            · 共 {{l.sample.count}} 次<template v-if="l.sample.rev"> · 当前 V{{l.sample.rev}}</template>
            <template v-if="l.sample.pointTag"> · 位号 {{l.sample.pointTag}}</template>
            <template v-if="l.prior?.value!=null"> · 上批 {{l.prior.value}} {{group?.unit}}</template>
          </p>
          <p v-else-if="l.m.trendMethod==='OCCURRENCE'">{{methodLabel(l.m)}}检测未记录 · 本批有 {{l.sample?.count||0}} 次有效值</p>
          <p v-if="l.sample?.startTime || l.sample?.endTime">起止 {{l.sample.startTime?.replace("T"," ")||'未记录'}} → {{l.sample.endTime?.replace("T"," ")||'未记录'}}</p>
          <p>工艺标准　{{processLabel(l.m)||'本版未配置'}} <strong class="pm-check">{{l.deviation}}</strong></p>
          <p v-if="l.sample?.ruleVersion">管理预警　规则 V{{l.sample.ruleVersion}} · 下限 {{l.sample.lowLimit??'—'}} · 上限 {{l.sample.highLimit??'—'}}</p>
          <details v-if="!session && l.history" class="pm-history">
            <summary>历史参考　<template v-if="l.history.range">前 {{l.history.count}} 批 {{l.history.range.low}}–{{l.history.range.high}} {{group?.unit}} · {{l.history.status}}</template>
              <template v-else>可比 {{l.history.count}} 批 · 不足 3 批，暂不判断</template>
            </summary>
            <p>同版同工序、子项和位号，按批次先后取最多 5 个有效值，包含历史补录。仅供分析，不触发管理预警。</p>
            <p v-for="entry in l.history.entries" :key="entry">{{entry}} {{group?.unit}}</p>
          </details>
          <div class="pm-tools">
            <button v-if="!session" class="pm-link" @click="traceBatch(l.sample)">追溯原始记录 ↗</button>
            <span class="pm-grow"></span>
            <button v-if="l.sample?.alertId" class="pm-link" @click="emit('alert',{id:l.sample.alertId,done:l.sample.alertStatus==='DONE'})">预警详情 ↗</button>
            <button v-if="!l.m.historyOnly" class="pm-link" @click="emit('rule',l.m.id)">管理预警规则 ↗</button>
          </div>
        </article>
      </div>
    </dialog>
  </section>
</template>
<style scoped src="./productionMonitor.css"></style>
