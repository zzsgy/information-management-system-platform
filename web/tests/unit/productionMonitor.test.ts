import {describe, expect, it, vi} from "vitest";
import type {Metric} from "../../src/platform/productionLeader";
import {minutesBetween} from "../../src/platform/productionExecution";
import {changeDemoRule, demoSession} from "../../src/platform/productionWallDemo";
import {
  defaultTrendIds, demoTrend, isTrendView, loadTrendPreferences, methodLabel, monitorGroups, historicalBand, referenceLines, trendAxis,
  trendBatches, trendColor, trendPath, trendTicks, trendView, viewGroup, type TrendSample,
} from "../../src/platform/productionMonitor";

const metric:Metric={id:"online",productId:"hpr",productName:"HPR",productVersion:1,routeCode:"r1",
  nodeKey:"s1",displayNo:"01",nodeName:"溶糖",formName:"记录",project:"温度",name:"在线",unit:"℃",executionSite:"B33"};
const sample:TrendSample={batchId:"a",batchNo:"0001",createdAt:"2026-09-01T00:00:00Z",metricId:metric.id,
  dataOrigin:"ONLINE",batchAt:"2026-09-01T00:00:00Z",method:"LAST",
  measuredAt:null,value:"0",count:1,standardValue:"75",highLimit:"80",lowLimit:"70"};

describe("领导大屏跨批次趋势",()=>{
  it("同版本、同工序、同一项目和单位才能叠图，同名的另一次工序单独成组",()=>{
    const result=monitorGroups([metric,{...metric,id:"manual",name:"手动",formName:"手工记录"},
      {...metric,id:"emulsion",nodeKey:"s2",nodeName:"乳化"},
      {...metric,id:"repeat",nodeKey:"s3"},
      {...metric,id:"revision",routeCode:"r2",productVersion:2},
      {...metric,id:"other",unit:"K"}]);
    expect(result).toHaveLength(5);
    expect(result[0].metrics.map(m=>m.id)).toEqual(["online","manual"]);
    expect(result[1].metrics[0].nodeName).toBe("乳化");
  });
  it("批次少时标出每批，密集时保留首末批且批号间距足够",()=>{
    expect([...trendTicks(0,84,7.4)]).toEqual([]);
    expect([...trendTicks(1,84,7.4)]).toEqual([0]);
    expect(trendTicks(10,84,7.4).size).toBe(10);
    for (const count of [30,40]) {
      const ticks=[...trendTicks(count,84,7.4)];
      expect(ticks[0]).toBe(0);
      expect(ticks.at(-1)).toBe(count-1);
      expect(ticks.length).toBeGreaterThan(2);
      expect(ticks.slice(1).every((t,i)=>(t-ticks[i])*84/count>=7.4)).toBe(true);
      expect(trendTicks(count,45,7.4).size).toBeLessThan(ticks.length);
    }
  });
  it("按接口返回的批次顺序保留批号和缺测，零值可绘制，缺口不连线",()=>{
    const batches=trendBatches([sample,{...sample,metricId:"manual",value:"1"},
      {...sample,batchId:"b",batchNo:"0002",value:null,count:0}]);
    expect(batches.map(b=>b.no)).toEqual(["0001","0002"]);
    expect(batches[0].values.get("online")?.value).toBe("0");
    expect(batches[1].values.get("online")?.value).toBeNull();
    expect(trendPath([0,null,5,10],0,10)).toBe("M12.5 100  M62.5 50 L87.5 0");
  });
  it("仅显示已启用子项，遵循工艺的默认选择、指定颜色和检测序号",()=>{
    const group=monitorGroups([metric,{...metric,id:"unused",trendEnabled:false,trendDefault:true},
      {...metric,id:"second",trendDefault:true,trendColor:"#405699",trendMethod:"OCCURRENCE",trendOccurrence:2},
      {...metric,id:"mean",trendMethod:"AVG",trendDefault:true}])[0];
    expect(group.metrics.map(m=>m.id)).toEqual(["online","second","mean"]);
    expect(defaultTrendIds(group.metrics)).toEqual(["second","mean"]);
    expect(trendColor(group.metrics[1],group.metrics)).toBe("#405699");
    expect(trendColor(group.metrics[2],group.metrics)).toBe("var(--azure-line)");
    expect(group.metrics.map(methodLabel)).toEqual(["单次实测","第 2 次","平均值"]);
    expect(defaultTrendIds(["1","2","3","4"].map(id=>({...metric,id})))).toEqual(["1","2","3"]);
  });
  it("个人视图保留筛选并去除临时定位，检验批数与权限，跨工序视图不打开",()=>{
    const groups=monitorGroups([metric,{...metric,id:"cooling"},{...metric,id:"milk",nodeKey:"s2"}]);
    const view=trendView(["online","cooling"],{source:"HISTORY",limit:30,from:"2026-12-01",to:"",batchId:"temporary"});
    expect(view).not.toHaveProperty("batchId");
    expect(view).toMatchObject({source:"HISTORY",limit:30,from:"2026-12-01"});
    expect(isTrendView(view)).toBe(true);
    for(const entry of [{ids:[]},{ids:["online","online"]},{limit:31},{limit:0},{source:"OTHER"},{to:"2026-01-01"}]){
      expect(isTrendView({...view,...entry})).toBe(false);
    }
    expect(viewGroup(groups,view)).toBe(groups[0]);
    expect(viewGroup(groups,{...view,ids:["online","milk"]})).toBeUndefined();
    expect(viewGroup(monitorGroups([metric]),view)).toBeUndefined();
  });
  it("历史数据保留来源和日期缺失状态，不把录入日期当作生产日期",()=>{
    const batch=trendBatches([{...sample,dataOrigin:"MANUAL",batchAt:null}])[0];
    expect(batch).toMatchObject({dataOrigin:"MANUAL",batchAt:null,createdAt:sample.createdAt});
  });
  it("新页打开默认视图，刷新恢复本页选择，其他账号和模拟演示不读取个人视图",()=>{
    const favorite={name:"溶糖时长",ids:["a"],source:"ALL",limit:5,from:"",to:""};
    const saved=JSON.stringify({defaultName:favorite.name,favorites:[favorite]});
    const tab=new Map<string,string>();
    vi.stubGlobal("localStorage",{getItem:(k:string)=>k==="leader-a"?saved:null});
    vi.stubGlobal("sessionStorage",{getItem:(k:string)=>tab.get(k)??null});
    try {
      expect(loadTrendPreferences("leader-a").recent).toEqual(favorite);
      tab.set("leader-a",JSON.stringify({...favorite,limit:8}));
      expect(loadTrendPreferences("leader-a").recent?.limit).toBe(8);
      expect(loadTrendPreferences("leader-b").recent).toBeUndefined();
      expect(loadTrendPreferences("").preferences.favorites).toHaveLength(0);
      tab.set("leader-a","invalid");
      expect(loadTrendPreferences("leader-a").recent).toEqual(favorite);
    } finally { vi.unstubAllGlobals(); }
  });
  it("MaXtar 40 批按原生产日取数，跨日时长和各工序的测量来自同一份历史记录",()=>{
    const session=demoSession();
    const metrics=session.directory.metrics.filter(m=>m.productName==="MaXtar 35 HPR");
    const batches=session.demoBatches.filter(b=>b.productName==="MaXtar 35 HPR");
    const ids=new Set(batches.map(b=>b.id));
    expect(ids.size).toBe(40);
    expect(session.demoRecords.filter(r=>ids.has(r.batchId))).toHaveLength(1960);
    expect(session.board.rows.some(b=>ids.has(b.id))).toBe(false);
    expect(session.alerts.some(a=>ids.has(a.batchNo))).toBe(false);
    expect(metrics.every(m=>m.historyOnly)).toBe(true);

    const range={source:"HISTORY" as const,limit:40,from:"2026-11-24",to:"2026-11-24",batchId:""};
    const rows=demoTrend(session,metrics,range);
    expect(new Set(rows.map(r=>r.batchNo))).toEqual(new Set(["SIM-261124"]));
    expect(rows[0]).toMatchObject({value:"626",startTime:"2026-11-24T19:34",endTime:"2026-11-25T06:00",
      dateFromReading:false,outcome:null});
    const groups=monitorGroups(metrics);
    expect(groups.filter(g=>g.project==="温度").map(g=>demoTrend(session,g.metrics,range)[0]))
      .toMatchObject([{value:"92.9",count:3},{value:"69",count:1}]);
    expect(groups.filter(g=>g.project==="重量").map(g=>g.unit)).toEqual(["kg","g"]);
    expect(demoTrend(session,metrics,{...range,source:"ONLINE",from:"",to:""})).toEqual([]);
  });
  it("溶糖各批可选 11 个时长和 8 个粘度，默认仍只展示原来的前三项",()=>{
    const session=demoSession();
    const groups=monitorGroups(session.directory.metrics.filter(m=>m.routeCode==="HPR35" && m.nodeName==="溶糖"));
    const timers=groups.find(g=>g.project==="时长")!.metrics;
    const viscosity=groups.find(g=>g.project==="粘度")!.metrics;
    expect(timers).toHaveLength(11);
    expect(viscosity).toHaveLength(8);
    expect(defaultTrendIds(timers)).toEqual(["HPR35T0","HPR35T1","HPR35T2"]);
    expect(defaultTrendIds(viscosity)).toEqual(["HPR35V0","HPR35V1","HPR35V2"]);
    const range={source:"HISTORY" as const,limit:40,from:"",to:"",batchId:""};
    for(const group of [timers,viscosity]){
      const rows=demoTrend(session,group,range);
      expect(trendBatches(rows)).toHaveLength(40);
      expect(rows.every(row=>row.value!==null && row.count===1)).toBe(true);
      if(group===timers)expect(rows.every(r=>Number(r.value)>0 && Number(r.value)===minutesBetween(r.startTime!,r.endTime!))).toBe(true);
    }
  });
  it("演示可选择历史、在线及全部来源，历史导入不生成预警",()=>{
    const s=demoSession(), metrics=[s.directory.metrics[0]], range={limit:30,from:"",to:"",batchId:""};
    const history=demoTrend(s,metrics,{...range,source:"HISTORY"});
    expect(history.map(b=>b.dataOrigin)).toEqual(["EXCEL","MANUAL"]);
    expect(history.every(b=>b.outcome===null && !b.alertId && !b.ruleVersion)).toBe(true);
    expect(demoTrend(s,metrics,{...range,source:"ONLINE"})).toHaveLength(14);
    expect(demoTrend(s,metrics,{...range,source:"ALL"})).toHaveLength(16);
    expect(demoTrend(s,metrics,{...range,source:"HISTORY",to:"2000-01-01"})).toHaveLength(0);
  });
  it("单项才叠加规则线，有版本差异的界限不横跨整张图",()=>{
    expect(referenceLines([sample,{...sample,batchId:"b",highLimit:"85"}],"management").map(r=>r.key)).toEqual(["lowLimit"]);
    expect(referenceLines([sample,{...sample,metricId:"other"}],"management")).toEqual([]);
    expect(referenceLines([{...sample,value:null}],"management")).toEqual([]);
    const point = {...sample,processTarget:"0",processLow:"-2",processHigh:"2",referenceValues:["0","1","2"],referenceNos:["a","b","c"]};
    expect(referenceLines([point],"process").map(r=>r.value)).toEqual([0,-2,2]);
    expect(referenceLines([point],"management").map(r=>r.value)).toEqual([70,80]);
    expect(referenceLines([point],"history",point).map(r=>r.value)).toEqual([0,2]);
    expect(referenceLines([point],"hidden")).toEqual([]);
    expect(historicalBand(point)?.status).toBe("范围内");
    expect(historicalBand({...point,value:"3"})?.status).toBe("偏高");
    expect(historicalBand({...point,value:"-1"})?.status).toBe("偏低");
    expect(historicalBand({...point,referenceValues:["1","2"]})?.status).toBe("样本不足");
    expect(historicalBand({...point,value:null})).toBeUndefined();
  });
  it("小数、负数、常数和零都有有效刻度",()=>{
    for(const values of [[0],[.00000001,.00000002],[-.02,0,.03],[661],[470,474,661]]){
      const ticks=trendAxis(values);
      expect(ticks.length).toBeGreaterThan(1);
      expect(ticks[0]).toBeLessThanOrEqual(Math.min(...values));
      expect(ticks.at(-1)).toBeGreaterThanOrEqual(Math.max(...values));
      expect(ticks.every((t,i)=>!i||t>ticks[i-1])).toBe(true);
    }
    expect(trendAxis([])).toEqual([]);
  });
  it("演示使用现有模拟批次和测量，定位预警批号时保持截止批次",()=>{
    const s=demoSession();
    const rows=demoTrend(s,[s.directory.metrics[0]],{source:"ONLINE",limit:3,from:"",to:"",batchId:"SIM-HR-006"});
    expect(rows).toHaveLength(3);
    expect(rows.at(-1)).toMatchObject({batchNo:"SIM-HR-006",value:"79",outcome:"HIGH"});
    expect(()=>changeDemoRule(s.directory,{metricId:"HRN",pointId:null,enabled:true,lowLimit:"60",highLimit:"70",standardValue:"71"})).toThrow("标准值");
  });
});
