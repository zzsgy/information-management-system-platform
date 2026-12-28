import { alerts } from "./productionAlertDemo";
import { day, prioritize, type WallData, type WallRow } from "./productionWall";

export const demoPeople=["员工 A","员工 B","员工 C","员工 D"].map((name,i)=>({id:String(i+1),name,employeeNo:"00"+(i+1)}));
export function demoWall(now:number):WallData {
  const ago=(min:number)=>new Date(Math.floor(now/1000)*1000-min*60000).toISOString();
  const active=prioritize(structuredClone(alerts));
  const incidents=active.map((a,i)=>({
    ...a,
    siteOwner:a.executionSite==="B33"?"3":"4",ownerId:a.executionSite==="B33"?"1":"2",followId:i===1?"case1":i===2?"case2":undefined,
  }));
  const samples:[string,string,string,string,string,number,number,string][]=[
    ["HR-2612-006","MaXtar 55 HR","B33","溶糖","prod",4,96,"模拟罐 B"],
    ["MMA-2612-006","MMA","B33","混合","prod",5,64,"模拟罐 A"],
    ["AFF-2612-006","模拟亲和产品","B15","浆料分装及贴签","pack",8,48,"模拟分装秤 A"],
    ["HAP-2612-006","模拟羟基磷灰石","B15","干粉分装","pack",8,123,"模拟分装秤 B"],
    ["HR-2612-007","MaXtar 55 HR","B33","生产领料","prep",3,58,""],
    ["MMA-2612-007","MMA","B33","仓库备料","prep",2,101,""],
    ["AFF-2612-007","模拟亲和产品","B15","生产指令单","prep",1,45,""],
    ["HR-2612-008","MaXtar 55 HR","B33","浆料分装及贴签","pack",8,26,"模拟分装秤 C"],
    ["MMA-2612-008","MMA","B33","QC 成品全检","inspect",10,154,""],
    ["AFF-2612-008","模拟亲和产品","B15","QA 放行登记","qa",11,38,""],
    ["HAP-2612-007","模拟羟基磷灰石","B15","仓库待检区接收","inspect",9,60,""],
    ["HR-2612-009","MaXtar 55 HR","B33","正式入库","stored",12,0,""],
    ["AFF-2612-009","模拟亲和产品","B15","正式入库","stored",12,0,""],
  ];
  const rows:WallRow[]=samples.map(([batchNo,productName,workshop,nodeName,stage,position,minutes,equipment],i)=>{
    const site=stage==="pack"?"B15":workshop;
    return {id:batchNo,batchNo,productName,workshop,site,nodeName,nodeKey:String(position),stage,position,steps:12,
      startedAt:ago(minutes),createdAt:ago(minutes+position*60),updatedAt:ago(i+1),firstStart:position>3?ago(minutes+30):undefined,
      equipment,owner:site==="B33"?"员工 A":"员工 B",pausedSeconds:i===0?720:i===3?1200:0,
      stopped:i===3,endedAt:i===4?ago(43):undefined,waitMinutes:30,workMinutes:i===0?90:180,
      staleName:i===1?"温度":undefined,measuredAt:i===1?ago(46):undefined,stockOn:i===8?day(now):undefined};
  });
  return {shops:[{workshop:"B33",personId:"3",name:"员工 C"},{workshop:"B15",personId:"4",name:"员工 D"}],alerts:incidents,rows,follows:[
    {id:"case1",owner:"员工 A",advice:"核对现场记录并反馈情况",deadline:ago(-60),state:"OPEN",mine:true,total:1},
    {id:"case2",owner:"员工 B",advice:"复核本批次称量记录",state:"REVIEW",mine:true,total:1}
  ]};
}
