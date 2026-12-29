import type { Metric } from "./productionLeader";
import { historyRange, type References, type LeaderBatch } from "./productionBatchComparison";
import type { ProcessStandard } from "./productionStandards";
import type { DemoSession } from "./productionWallDemo";
import { day } from "./productionWall";

/** 一批一个子项占一个位置。批次日期与导入时间分开，平均值不对应单次实测和预警。 */
export interface TrendSample extends References, ProcessStandard {
  readingId?: string | null;
  batchId: string;
  batchNo: string;
  createdAt: string;
  dataOrigin: LeaderBatch["dataOrigin"];
  batchAt: string | null;
  dateFromReading?: boolean;
  method: NonNullable<Metric["trendMethod"]>;
  occurrence?: number | null;
  metricId: string;
  value: string | null;
  measuredAt: string | null;
  count: number;
  pointTag?: string | null;
  rev?: number | null;
  outcome?: "NO_RULE" | "IN_RANGE" | "LOW" | "HIGH" | null;
  severe?: boolean;
  standardValue?: string | null;
  highLimit?: string | null;
  lowLimit?: string | null;
  ruleVersion?: number | null;
  alertId?: string | null;
  alertStatus?: string | null;
  startTime?: string | null;
  endTime?: string | null;
}
export interface TrendTarget {
  source?: TrendRange["source"];
  routeCode?: string;
  nodeKey?: string;
  metricId?: string;
  batchId: string;
  batchNo: string;
}
export const trendSources = { ALL:"全部批次", ONLINE:"在线批次", HISTORY:"历史批次" };
export const batchOrigins = { ONLINE:"在线生产", EXCEL:"Excel 导入", MANUAL:"手工补录" };
export interface TrendRange { source: keyof typeof trendSources; limit: number; from: string; to: string; batchId: string }
/** 常用视图仅保存查询条件，产品、工序与项目从当前授权目录中的子项重新定位。 */
export interface TrendView extends Omit<TrendRange, "batchId"> { ids: string[] }
export interface FavoriteView extends TrendView { name: string }
export interface TrendPreferences { favorites: FavoriteView[]; defaultName: string }
export interface MonitorGroup {
  key: string; route: string; node: string; project: string; unit: string; metrics: Metric[];
}

/** 使用版本和工序键隔离同名工序。同一项目按单位拆开，未分项目的旧数据仅按原指标展示。 */
export function monitorGroups(metrics: Metric[]) {
  const groups = new Map<string, MonitorGroup>();
  for (const m of metrics) {
    if (m.trendEnabled === false) continue;
    const project = m.project || m.name, unit = m.unit || "";
    const key = JSON.stringify([m.routeCode, m.nodeKey, project, unit]);
    if (!groups.has(key)) groups.set(key, { key, route:m.routeCode, node:m.nodeKey, project, unit, metrics:[] });
    groups.get(key)!.metrics.push(m);
  }
  return [...groups.values()];
}

/** 未指定默认子项的旧版工艺保留原来的前三项，最多叠加 20 条。 */
export function defaultTrendIds(metrics: Metric[]) {
  const configured = metrics.filter(m => m.trendDefault);
  return (configured.length ? configured.slice(0,20) : metrics.slice(0,3)).map(m => m.id);
}

/** 配色保持工艺目录顺序。移除某条曲线，不会改变剩余曲线的颜色。 */
const palette = [
  "var(--accent)","var(--amber-line)","var(--azure-line)","var(--lilac-line)","var(--rose-line)","var(--lime-line)",
  "var(--sky-line)","var(--coral-line)","var(--violet-line)","var(--gold-line)","var(--mint-line)",
];
export function trendColor(metric: Metric, available: Metric[]) {
  const index = available.findIndex(m => m.id === metric.id);
  return metric.trendColor || palette[index % palette.length];
}

/** 取值方式来自对应工艺版本。指定的测量缺失时不回退到最后一次。 */
export function methodLabel(metric: Metric) {
  if (metric.inputType === "DURATION") return "时长";
  if (metric.trendMethod === "OCCURRENCE") return "第 " + metric.trendOccurrence + " 次";
  if (metric.trendMethod === "AVG") return "平均值";
  if (metric.trendMethod === "MIN") return "最小值";
  if (metric.trendMethod === "MAX") return "最大值";
  return metric.mode === "MULTI" ? "最后一次" : "单次实测";
}

/** 本机偏好属于外部输入。失效条件只影响该视图，旧数据不会阻断大屏。 */
export function isTrendView(value: unknown): value is TrendView {
  if (!value || typeof value !== "object") return false;
  const v = value as TrendView;
  return Array.isArray(v.ids) && v.ids.length > 0 && v.ids.length <= 20 &&
    v.ids.every(id => typeof id === "string" && id.length > 0) && new Set(v.ids).size === v.ids.length &&
    Object.hasOwn(trendSources, v.source) && Number.isInteger(v.limit) && v.limit > 0 && v.limit <= 30 &&
    [v.from,v.to].every(d => typeof d === "string" && (!d || /^\d{4}-\d{2}-\d{2}$/.test(d) && Number.isFinite(Date.parse(d)))) &&
    (!v.from || !v.to || v.from <= v.to);
}

/** 只允许完整恢复同一组可见子项，避免撤权或换工艺后悄悄换成别的曲线。 */
export function viewGroup(groups: MonitorGroup[], view: TrendView) {
  return groups.find(g => view.ids.every(id => g.metrics.some(m => m.id === id)));
}

/** 新标签页优先默认视图；刷新时保留刚才的筛选。预警定位属于临时状态，不写入偏好。 */
export function loadTrendPreferences(key: string) {
  const preferences: TrendPreferences = { favorites:[], defaultName:"" };
  if (!key) return { preferences };
  try {
    const stored = JSON.parse(localStorage.getItem(key) || "null");
    if (Array.isArray(stored?.favorites)) {
      preferences.favorites = stored.favorites.filter((v: FavoriteView) =>
        isTrendView(v) && typeof v.name === "string" && v.name.trim());
      if (preferences.favorites.some(v => v.name === stored.defaultName)) preferences.defaultName = stored.defaultName;
    }
    const recent = JSON.parse(sessionStorage.getItem(key) || "null");
    if (isTrendView(recent)) return {preferences, recent};
  } catch { /* 禁用存储时仍可使用当前页面。 */ }
  return {preferences, recent:preferences.favorites.find(v => v.name === preferences.defaultName)};
}

/** 本机只持久化子项标识和筛选参数，不保存批号、读数和预警信息。 */
export function trendView(ids: string[], {source, limit, from, to}: TrendRange): TrendView {
  return {ids:[...ids], source, limit, from, to};
}

/** 横轴沿用服务端批次顺序。历史批次没有生产日期时不得用导入日代替。 */
export function trendBatches(samples: TrendSample[]) {
  const batches = new Map<string, {id:string; no:string; createdAt:string; batchAt:string|null; dateFromReading?:boolean; dataOrigin:LeaderBatch["dataOrigin"]; values:Map<string,TrendSample>}>();
  for (const s of samples) {
    if (!batches.has(s.batchId)) batches.set(s.batchId, {
      id:s.batchId, no:s.batchNo, createdAt:s.createdAt, batchAt:s.batchAt, dateFromReading:s.dateFromReading,
      dataOrigin:s.dataOrigin, values:new Map(),
    });
    batches.get(s.batchId)!.values.set(s.metricId, s);
  }
  return [...batches.values()];
}

export function historicalBand(sample?: TrendSample) {
  if (sample?.value == null) return;
  const values = (sample.referenceValues || []).map(Number);
  const {range,status} = historyRange(Number(sample.value), values);
  const entries = values.map((v,i)=>sample.referenceNos![i]+" · "+v);
  return {range, status, entries, count:values.length};
}

/** 单条曲线一次只显示一类基准。管理界限来自实测快照，历史范围跟随所选批次。 */
export type ReferenceMode = "process" | "management" | "history" | "hidden";
export function referenceLines(samples: TrendSample[], mode: ReferenceMode, selected?: TrendSample) {
  const recorded = samples.filter(s => s.value != null);
  if (!recorded.length || mode==="hidden" || new Set(samples.map(s=>s.metricId)).size !== 1) return [];
  if (mode==="history") {
    const range = historicalBand(selected)?.range;
    if (!range) return [];
    if (range.low===range.high) return [{key:"history",name:"历史参考",value:range.low}];
    return [{key:"min",name:"历史最低",value:range.low},{key:"max",name:"历史最高",value:range.high}];
  }
  const keys = mode==="process" ? ["processTarget","processLow","processHigh"] as const : ["lowLimit","highLimit"] as const;
  const names = {processTarget:"工艺目标",processLow:"工艺下限",processHigh:"工艺上限",highLimit:"管理上限",lowLimit:"管理下限"};
  const lines = new Map<number,{key:string;name:string;value:number}>();
  for (const key of keys) {
    const v = recorded[0][key];
    if (v==null || recorded.some(s=>s[key]==null || Number(s[key])!==Number(v))) continue;
    const value = Number(v);
    const existing=lines.get(value);
    if (existing) existing.name+=" / "+names[key];
    else lines.set(value,{key,name:names[key],value});
  }
  return [...lines.values()];
}

/** 根据可用宽度分配刻度，首尾批次始终保留，取整误差均摊到各段。 */
export function trendTicks(count: number, widthEm: number, spacingEm: number) {
  if (count < 2) return new Set(count ? [0] : []);
  const step = Math.ceil(count * spacingEm / widthEm);
  const segments = Math.max(1, Math.floor((count - 1) / step));
  return new Set(Array.from({length:segments + 1}, (_,i)=>Math.round(i * (count - 1) / segments)));
}

/** 等距刻度保留有效小数，常值和零值也能单独成图。 */
export function trendAxis(values: number[]) {
  if (!values.length) return [];
  const lo = Math.min(...values), hi = Math.max(...values);
  const span = hi - lo || Math.abs(hi) * .2 || 2;
  const raw = span / 5, base = 10 ** Math.floor(Math.log10(raw));
  const gap = [1, 2, 2.5, 5, 10].find(n => n * base >= raw)! * base;
  const padding = (hi === lo ? .5 : .06) * span;
  const first = Math.floor((lo - padding) / gap);
  const last = Math.ceil((hi + padding) / gap);
  return Array.from({length:last-first+1}, (_,i)=>Number(((first+i)*gap).toPrecision(14)));
}

/** 缺测处断线，真实 0 保留；同一横坐标上的不同曲线分别绘制。 */
export function trendPath(points: (number | null)[], bottom:number, top:number) {
  return points.map((v,i) => v == null ? "" :
    (i === 0 || points[i-1] == null ? "M" : "L") + ((i+.5)/points.length*100) + " " + ((top-v)/(top-bottom)*100)
  ).join(" ");
}

/** 仅用于全流程模拟，读取当次会话的记录与规则快照，切换时不访问在线数据。 */
export function demoTrend(session: DemoSession, metrics: Metric[], range: TrendRange): TrendSample[] {
  const rows = session.demoBatches.filter(b=>b.routeCode===metrics[0].routeCode &&
    (range.source==="ALL" || (b.dataOrigin==="ONLINE" ? "ONLINE" : "HISTORY")===range.source))
    .map(b=>({ ...b, batchAt:b.dataOrigin==="ONLINE" ? b.createdAt : b.historyDate ? b.historyDate+"T00:00:00+08:00" : b.firstAt }))
    .filter(b=>(!range.from || b.batchAt && day(Date.parse(b.batchAt))>=range.from)
      && (!range.to || b.batchAt && day(Date.parse(b.batchAt))<=range.to))
    .sort((a,b)=>(a.batchAt||"").localeCompare(b.batchAt||"") || a.id.localeCompare(b.id));
  const end = range.batchId ? rows.findIndex(b=>b.id===range.batchId)+1 : rows.length;
  return rows.slice(0,end).slice(-range.limit).flatMap(b => metrics.map(m => {
    const readings = session.trends[m.id].filter(r=>r.batchId===b.id && r.value!=null)
      .sort((a,b)=>String(a.measuredAt).localeCompare(String(b.measuredAt)) || (a.occurrence??0)-(b.occurrence??0));
    const last = readings.at(-1);
    const alert = last && session.alerts.find(a => a.readingId===last.readingId && !a.corrected);
    const rules = session.directory.rules.filter(r=>b.dataOrigin==="ONLINE" && r.metricId===m.id && r.enabled && last?.recordedAt &&
      r.validFrom<=last.recordedAt && (!r.validUntil || r.validUntil>last.recordedAt));
    const rule = (last?.pointTag && rules.find(r=>r.tag===last.pointTag)) || rules.find(r=>r.pointId==null);
    return {
      batchId:b.id, batchNo:b.batchNo, createdAt:b.row.createdAt, metricId:m.id,
      dataOrigin:b.dataOrigin, batchAt:b.batchAt, dateFromReading:b.dataOrigin!=="ONLINE" && !b.historyDate, method:"LAST", occurrence:last?.occurrence,
      startTime:last?.startTime, endTime:last?.endTime,
      value:last?.value??null, measuredAt:last?.measuredAt??null, pointTag:last?.pointTag,
      count:readings.length, rev:last?.rev, outcome:b.dataOrigin==="ONLINE" ? alert?.direction || (rule ? "IN_RANGE" : "NO_RULE") : null,
      alertId:alert?.id, alertStatus:alert?.status, severe:alert?.severe,
      ruleVersion:alert?.ruleVersion ?? rule?.version, standardValue:rule?.standardValue,
      lowLimit:rule?.lowLimit, highLimit:rule?.highLimit,
    };
  }));
}
