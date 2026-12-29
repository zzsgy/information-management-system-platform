export interface WallAlert {
  /** 线上按批次主键定位，演示场景的批号就是其批次键。 */
  batchId?: string;
  readingId?: string;
  rev?: number;
  id:string; batchNo:string; executionSite:string; productName:string; nodeName:string; metricId:string;
  metricName:string; triggerValue:string; measuredAt:string; triggeredAt:string; unit:string|null; pointTag:string|null;
  highLimit:string|null; lowLimit:string|null; severeHigh?:string|null; severeLow?:string|null;
  status:string; version:number; severe?:boolean; corrected:boolean; direction:"HIGH"|"LOW";
  equipmentSnapshot:string|null; ownerId?:string; siteOwner?:string; followId?:string; episode?:string;
}
export interface WallRow {
  id:string; batchNo:string; site:string; workshop:string; productName:string; nodeName:string; nodeKey:string;
  /** 批次创建时确定的产品、路线、版本与批量。旧台账可能没有产品或版本号。 */
  productId?:string|null; routeCode?:string; recipeVersion?:number|null; batchQuantity?:string|null; batchUnit?:string|null;
  /** 原车间的岗位流水。分次交接只展示最后一次实际时间和累计交接次数。 */
  pickingState?:"DRAFT"|"SENT"|"RECEIVED"|"READY"|"PARTIAL"|"DELIVERED"|"CHECKED"|null;
  dispatchedAt?:string|null; receivedAt?:string|null; readyAt?:string|null;
  lastHandoverAt?:string|null; handoverCount?:number|null; checkedAt?:string|null;
  stage:string; position:number; steps:number; startedAt:string; createdAt:string; updatedAt:string; endedAt?:string;
  stopped?:boolean; pausedSeconds:number; workMinutes?:number; waitMinutes?:number; owner?:string; equipment?:string;
  startOn?:string; finishOn?:string; stockOn?:string; firstStart?:string; staleName?:string; measuredAt?:string;
}
export interface Follow {
  id:string; owner:string; advice:string; state:string; deadline?:string; mine:boolean; total:number;
}
export interface WallData { shops?:{workshop:string;name:string;personId:string}[]; rows:WallRow[]; alerts:WallAlert[]; follows:Follow[] }
export interface Sample { batchNo:string; measuredAt:string|null; value:string|null; pointTag:string|null }

export const day = (ms:number) => new Date(ms+28800000).toISOString().slice(0,10);
export const clock = (at:string) => new Date(at).toLocaleTimeString("zh-CN",{timeZone:"Asia/Shanghai",hour12:false});
export function duration(seconds:number) {
  const n=Math.floor(seconds/60);
  return (n>=1440 ? Math.floor(n/1440)+"天" : "")+(n>=60 ? Math.floor(n%1440/60)+"时" : "")+n%60+"分";
}
export function timing(row:WallRow,now:number) {
  const end=row.endedAt ? Date.parse(row.endedAt) : now;
  const total=Math.max(0,Math.floor((end-Date.parse(row.startedAt))/1000));
  const wait=Math.max(0,Math.floor((now-end)/1000));
  const active=Math.max(0,total-row.pausedSeconds);
  const notices:string[]=[];
  if(row.stage!=="stored"){
    if(row.workMinutes && total>row.workMinutes*60) notices.push("工序超时");
    if(row.waitMinutes && wait>row.waitMinutes*60) notices.push("等待超时");
    if(row.staleName && !row.stopped && !row.endedAt) notices.push("未更新");
    const today=day(now);
    const plans=[[!row.firstStart && row.startOn,"开工"],[(["prep","prod"].includes(row.stage)) && row.finishOn,"完工"],[row.stockOn,"入库"]];
    for(const [date,label] of plans) if(typeof date==="string" && date<=today) notices.push(date<today ? label+"逾期" : "今日"+label);
  }
  return {total,wait,active,notices};
}

/** 进度筛选与总览统计使用同一批数据。跨车间分装仅在实际执行车间中出现一次。 */
export function progressRows(rows: WallRow[], site: string, scope: string, keyword: string, now: number) {
  const term = keyword.trim().toLowerCase();
  return rows.filter(r => {
    if (site && r.site !== site) return false;
    if (term && ![r.batchNo, r.productName, r.nodeName].some(v => v.toLowerCase().includes(term))) return false;
    if (scope === "active") return r.stage !== "stored";
    if (scope === "timing") return timing(r, now).notices.length > 0;
    return !scope || r.stage === scope;
  });
}

/** 分次交接已产生时间仍可能未交齐。待办状态取自岗位办理流程，缺失的时点不拿建批时间补足。 */
export function materialMilestones(row: WallRow) {
  if (!row.pickingState) return [];
  const partial = row.pickingState === "PARTIAL";
  return [
    { name: "生产指令单", at: row.dispatchedAt, waiting: row.pickingState === "DRAFT", status: "待送达" },
    { name: "仓库签收", at: row.receivedAt, waiting: row.pickingState === "SENT", status: "待签收" },
    { name: "仓库备料", at: row.readyAt, waiting: row.pickingState === "RECEIVED", status: "备料中" },
    { name: "领料交接", at: row.lastHandoverAt, waiting: row.pickingState === "READY" || partial,
      status: partial ? "部分交接" : "待交接", count: row.handoverCount },
    { name: "核对签字", at: row.checkedAt, waiting: row.pickingState === "DELIVERED", status: "待核对" },
  ];
}
/** 只对比同指标、同位号、早于本次实测的批次，每批取最后一条。 */
export function comparison(rows:Sample[],a:WallAlert) {
  const batches=new Map<string,number>();
  for(const r of rows.filter(r=>r.measuredAt && r.value!=null && r.pointTag===a.pointTag && r.batchNo!==a.batchNo &&
      Date.parse(r.measuredAt)<Date.parse(a.measuredAt)).sort((x,y)=>Date.parse(x.measuredAt!)-Date.parse(y.measuredAt!))){
    batches.delete(r.batchNo);
    batches.set(r.batchNo,Number(r.value));
  }
  return [...batches].slice(-5).map(([batch,value])=>({batch,value})).concat({batch:a.batchNo,value:Number(a.triggerValue)});
}

export function prioritize(alerts:WallAlert[]){
  return alerts.filter(a=>!a.corrected && a.status!=="DONE")
    .sort((a,b)=>Number(!!b.severe)-Number(!!a.severe)||Date.parse(b.triggeredAt)-Date.parse(a.triggeredAt));
}
/** 按优先级保留每组第一条，连续读数不重复触发声音。 */
export function groupedAlerts(alerts:WallAlert[]){
  const seen=new Set<string>();
  return prioritize(alerts).filter(a=>{
    const key=a.episode||a.id;
    if(seen.has(key))return false;
    seen.add(key);
    return true;
  });
}
export function announcement(alerts:WallAlert[]) {
  const a=alerts[0];
  return (alerts.length>1 ? "新增"+alerts.length+"组预警，重点关注，" : "")+
    [a.executionSite,a.productName,a.nodeName,a.metricName,(a.severe?"严重":"")+(a.direction==="HIGH"?"超上限":"低于下限")].join("，");
}
