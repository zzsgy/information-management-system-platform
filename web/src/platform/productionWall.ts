export interface WallAlert {
  id:string; batchNo:string; executionSite:string; productName:string; nodeName:string; metricId:string;
  metricName:string; triggerValue:string; measuredAt:string; triggeredAt:string; unit:string|null; pointTag:string|null;
  highLimit:string|null; lowLimit:string|null; severeHigh?:string|null; severeLow?:string|null;
  status:string; version:number; severe?:boolean; corrected:boolean; direction:"HIGH"|"LOW";
  equipmentSnapshot:string|null; ownerId?:string; siteOwner?:string; followId?:string; episode?:string;
}
export interface WallRow {
  id:string; batchNo:string; site:string; workshop:string; productName:string; nodeName:string; nodeKey:string;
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
