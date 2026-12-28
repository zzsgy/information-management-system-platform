import { describe,it,expect } from "vitest";
import { announcement,comparison,groupedAlerts,timing } from "../../src/platform/productionWall";
import { demoWall } from "../../src/platform/productionWallDemo";
import { trends } from "../../src/platform/productionAlertDemo";

describe("领导经营总览",()=>{
  const now=Date.parse("2026-12-25T11:00:00+08:00"), data=demoWall(now);
  it("暂停计入总历时，作业和等待不重复累计",()=>{
    const r=timing(data.rows[0],now);
    expect([r.total,r.active,r.wait]).toEqual([5760,5040,0]);
    expect(r.notices).toEqual(["工序超时"]);
    expect(timing(data.rows[4],now)).toMatchObject({total:900,wait:2580,notices:["等待超时"]});
    expect(timing({...data.rows[1],stopped:true},now).notices).toEqual([]);
  });
  it("同组优先显示严重，只读出描述",()=>{
    const first=data.alerts[0];
    const list=groupedAlerts([{...first,severe:false,episode:first.id,id:"repeat"},first,{...first,corrected:true,id:"old"}]);
    expect(list).toEqual([first]);
    expect(announcement(list)).toBe("B33，MaXtar 55 HR，溶糖，温度，严重超上限");
  });
  it("展示同位号五批历史和本次实测，不混入其他位号",()=>{
    const a=data.alerts[0],b=data.alerts[1];
    const samples=trends[a.metricId];
    expect(comparison([...samples,{...samples[0],pointTag:"other",value:"988"}],a).map(r=>r.value)).toEqual([65,67,66,68,66,79]);
    expect(comparison(trends[b.metricId],b).map(r=>r.value)).toEqual([47,46,48,47,46,41]);
  });
});
