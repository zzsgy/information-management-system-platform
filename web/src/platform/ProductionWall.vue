<script setup lang="ts">
import { computed,onMounted,onUnmounted,ref,watch } from "vue";
import { api,can,ApiError } from "./api";
import { productionWriter, type ProductionPerson } from "./productionApi";
import { clock,day,duration,timing,prioritize,groupedAlerts,comparison,type WallAlert,type WallRow,type WallData,type Follow } from "./productionWall";
import { useProductionVoice } from "./productionVoice";
import { demoAction, type DemoSession } from "./productionWallDemo";
import ProductionMonitor from "./ProductionMonitor.vue";
import ProductionProgress from "./ProductionProgress.vue";
import type { TraceTarget } from "./productionTrace";
import { historyRange, type BatchReference } from "./productionBatchComparison";
import type { TrendTarget } from "./productionMonitor";

const wallPage=defineModel<"trend"|"flow"|"alerts">("page",{required:true});
const props=defineProps<{ visible:boolean; session?:DemoSession; offline?:boolean; transferRequest?:WallAlert }>();
const emit=defineEmits<{trace:[target:TraceTarget];rule:[id:string];alert:[target:{id:string;done:boolean}];received:[];simulation:[boolean];analysis:[]; history:[]; alerts:[]; detail:[]}>();
const demo=ref(!!props.session), now=ref(Date.now()),last=ref(""),error=ref(""),message=ref("");
const board=ref<WallData>(props.session?.board??{alerts:[],rows:[],follows:[]});
const realWrite=productionWriter();
const handle=computed(()=>demo.value||can("PLATFORM.PRODUCTION_HANDLE"));
const manage=computed(()=>demo.value||can("PLATFORM.PRODUCTION_RULE"));
const {enabled,volume,status,mutedUntil,enable,play,mute,off}=useProductionVoice();
const shop=ref(""),person=ref("");
const history=ref<{stats:{batches:number;average:number;shortest:number;longest:number};plans:{recordedAt:string;name:string;startOn?:string;finishOn?:string;stockOn?:string}[]}>();
const people=ref<ProductionPerson[]>(props.session?.people??[]),sample=ref<{batch:string;value:number}[]>([]);
const referenceNote=ref('');
const index=ref(0),followPage=ref(0),news=ref(0);
const pinned=ref(""),pinUntil=ref(0);
const dialog=ref<HTMLDialogElement>(),mode=ref(""),chosen=ref<WallAlert>(),row=ref<WallRow>(),follow=ref<Follow>();
const busy=ref(false),owner=ref(""),advice=ref(""),helpers=ref<string[]>([]),copies=ref<string[]>([]),deadline=ref(""),append=ref("");
const selected=ref<string[]>([]),note=ref(""),failure=ref("");
const schedule=ref({startOn:"",finishOn:"",stockOn:"",workMinutes:"",waitMinutes:""});
const logs=ref<Record<string,string[]>>(props.session?.logs??{});
const active=computed(()=>board.value.rows.filter(r=>r.stage!=="stored"));
const alerts=computed(()=>prioritize(board.value.alerts));
const groups=computed(()=>groupedAlerts(board.value.alerts));
const focus=computed(()=>groups.value.find(a=>a.id===pinned.value)||groups.value[index.value%groups.value.length]);
const compare=focus;
const follows=computed(()=>board.value.follows.filter(f=>f.state!=="DONE"));
const caseItem=computed(()=>follows.value[followPage.value%follows.value.length]);
const scope=ref<"active"|"prod"|"stored"|"timing">();
const trendTarget=defineModel<TrendTarget>("trendTarget");
const reminders=computed(()=>active.value.filter(r=>timing(r,now.value).notices.length));
function progress(filter?:typeof scope.value){
  scope.value=filter;
  wallPage.value="flow";
}
function traceAlert(a:WallAlert){
  if(!a.batchId)return;
  dialog.value?.close();
  emit('trace',{batchId:a.batchId,batchNo:a.batchNo,metricId:a.metricId,readingId:a.readingId,rev:a.rev});
}
function showTrend(target:WallRow | WallAlert){
  if("metricId" in target) {
    trendTarget.value={metricId:target.metricId,batchId:target.batchId || target.batchNo,batchNo:target.batchNo};
  } else {
    const routeCode=target.routeCode || props.session?.demoBatches.find(b=>b.id===target.id)?.routeCode;
    trendTarget.value={routeCode,nodeKey:target.nodeKey,batchId:target.id,batchNo:target.batchNo};
  }
  dialog.value?.close();
  wallPage.value="trend";
}
watch(wallPage,(current,old)=>{
  if(old==="flow")scope.value=undefined;
  if(current==="alerts")index.value=0;
});
const points=computed(()=>{
  if(!compare.value)return [];
  const data=sample.value,values=data.map(r=>r.value),min=Math.min(...values),max=Math.max(...values);
  return data.map((d,i)=>({...d,x:data.length===1?50:7+i*86/(data.length-1),y:max===min?50:78-56*(d.value-min)/(max-min)}));
});
const band=computed(()=>{
  const values=points.value.slice(0,-1).map(p=>p.value);
  const {range,status}=historyRange(Number(compare.value?.triggerValue),values);
  return range && {...range,label:status==="偏高"?"↑ 偏高":status==="偏低"?"↓ 偏低":status};
});
const hover=ref("");
const warning=(a:WallAlert)=>a.direction==="HIGH"?"超上限 ↑":"低于下限 ↓";
const human=(a:WallAlert)=>a.direction==="HIGH"?"上限 "+a.highLimit:"下限 "+a.lowLimit;
const timeLabel=(r:WallRow)=>timing(r,now.value);
const roster=(id:string)=>people.value.find(p=>p.id===id)?.name;
let interval=0,generation=0,ticks=0,loaded=false,loading=false;
let known=new Set<string>();
const soundKey=(a:WallAlert)=>(a.episode||a.id)+a.direction+!!a.severe;
function spotlight(newItems:WallAlert[]){
  pinned.value=newItems[0].id;
  pinUntil.value=Date.now()+30000;
  play(newItems);
}
async function load(){
  if(loading || demo.value)return;
  loading=true;
  const token=generation;
  try{
    const data=await api<WallData>("/production/leader/overview",{},false);
    if(token!==generation)return;
    board.value=data;
    const incoming=groups.value.filter(a=>!known.has(soundKey(a)));
    if(loaded && incoming.length)spotlight(incoming);
    known=new Set(groups.value.map(soundKey));
    loaded=true;
    last.value=clock(new Date().toISOString());error.value="";
  }catch(e){
    if(token!==generation)return;
    if(e instanceof ApiError && [401,403].includes(e.status)){
      board.value={alerts:[],rows:[],follows:[]};dialog.value?.close();people.value=[];off();
    }
    error.value="数据刷新失败，请检查权限或连接";
  }finally{loading=false;}
}
watch(()=>props.visible && wallPage.value==="alerts" ? compare.value?.id : undefined,async ()=>{
  const a=compare.value;
  sample.value=[];
  if(!a || !props.visible || wallPage.value!=="alerts")return;
  referenceNote.value="";
  if(props.session){
    sample.value=comparison(props.session.trends[a.metricId],a);
    return;
  }
  try{
    const {items}=await api<{items:BatchReference[]}>("/production/leader/batches/"+a.batchId+"/references",{},false);
    if(compare.value?.id!==a.id)return;
    const match=items.find(r=>r.metricId===a.metricId);
    if(!match || match.readingId!==a.readingId){
      referenceNote.value="此预警来自单次检测，未对应大屏代表值。可追溯触发记录。";
      return;
    }
    sample.value=(match.referenceValues||[]).map((value,i)=>({batch:match.referenceNos![i],value:Number(value)}))
      .concat({batch:a.batchNo,value:Number(a.triggerValue)});
  }catch{if(compare.value?.id===a.id)referenceNote.value="历史参考暂时无法读取";}
},{immediate:true});
if(props.session)watch(()=>groups.value.map(soundKey),(keys,old)=>{
  const added=groups.value.filter(a=>!old.includes(soundKey(a)));
  if(added.length)spotlight(added);
});
function tick(){
  now.value=Date.now();
  if(document.hidden)return;
  ticks++;
  if(ticks%5===0 && !busy.value)void load();
  if(dialog.value?.open)return;
  const paused=(name:string)=>hover.value===name;
  if(pinUntil.value<=now.value)pinned.value="";
  if(ticks%10===0 && !paused("alerts") && !paused("chart") && !pinned.value)index.value++;

  if(ticks%12===0 && !paused("follow"))followPage.value++;
  if(ticks%6===0 && !paused("events"))news.value++;
}
function receive(){
  if(!props.transferRequest)return;
  const linked=props.session?.board.follows.find(f=>f.id===props.transferRequest?.followId);
  if(linked)checkFollow(linked);
  else void transfer(props.transferRequest);
  emit("received");
}
watch(()=>props.transferRequest,receive,{flush:"post"});
onMounted(async ()=>{
  window.speechSynthesis?.getVoices();
  interval=window.setInterval(tick,1000);
  await load();
  receive();
});
onUnmounted(()=>{generation++;clearInterval(interval);});
function open(name:string){
  failure.value=message.value=note.value="";
  mode.value=name;
  dialog.value?.showModal();
}
function choose(a:WallAlert){chosen.value=a;open("预警详情");}
async function siteOwner(code:string){
  shop.value=code;
  person.value=board.value.shops?.find(s=>s.workshop===code)?.personId||"";
  open("车间负责人");
  if(!demo.value)try{people.value=(await api<{items:ProductionPerson[]}>("/production/leader/recipients")).items;}
  catch(e){failure.value=(e as Error).message;}
}
async function inspect(r:WallRow){
  row.value=r;
  schedule.value={startOn:r.startOn||"",finishOn:r.finishOn||"",stockOn:r.stockOn||"",workMinutes:String(r.workMinutes??""),waitMinutes:String(r.waitMinutes??"")};
  history.value=undefined;
  open("批次时效");
  if(!demo.value)try{history.value=await api("/production/leader/schedule/"+r.id);}
  catch(e){failure.value=(e as Error).message;}
}
function checkFollow(f:Follow){
  if(!demo.value){if(f.mine)location.hash="#/production?follow="+f.id;return;}
  follow.value=f;open("生产事项跟进");
}
async function transfer(a:WallAlert){
  chosen.value=a;selected.value=alerts.value.filter(item=>!item.followId && (item.episode||item.id)===(a.episode||a.id)).map(item=>item.id);helpers.value=[];copies.value=[];deadline.value=append.value="";
  advice.value="请核实现场记录并反馈情况";
  if(!selected.value.length)selected.value=[a.id];
  open("转交跟进");
  try{
    owner.value="";
    if(!demo.value)people.value=(await api<{items:ProductionPerson[]}>("/production/leader/recipients")).items;
    owner.value=people.value.find(p=>p.id===a.ownerId)?.id||people.value.find(p=>p.id===a.siteOwner)?.id||"";
  }catch(e){failure.value=(e as Error).message;}
}
async function save(kind:string){
  busy.value=true;
  try{
    if(kind==="设置负责人"){
      if(demo.value){
        const contact=board.value.shops!.find(s=>s.workshop===shop.value)!;
        contact.personId=person.value;contact.name=roster(person.value)!;
        for(const a of alerts.value)if(a.executionSite===shop.value)a.siteOwner=person.value;
      }else await realWrite("/leader/site-owner","POST",{shop:shop.value,person:person.value});
    }else if(kind==="转交"){
      if(!append.value && (helpers.value.includes(owner.value)||copies.value.includes(owner.value)||copies.value.some(id=>helpers.value.includes(id))))throw new Error("主办人、协办人和抄送人不能重复");
      const due=deadline.value?new Date(deadline.value).toISOString():undefined;
      if(demo.value){
        let f=follows.value.find(item=>item.id===append.value);
        if(!f){
          f={id:String(Date.now()),owner:roster(owner.value)!,state:"OPEN",advice:advice.value,deadline:due,total:0,mine:true};
          board.value.follows.unshift(f);followPage.value=0;
        }
        f.total+=selected.value.length;
        for(const a of alerts.value)if(selected.value.includes(a.id))a.followId=f.id;
        const log=logs.value[f.id]??=[];
        log.push("已转交 "+f.owner+" · "+selected.value.length+" 条记录");
        if(!append.value&&helpers.value.length)log.push("协办 · "+helpers.value.map(roster).join("、"));
        if(!append.value&&copies.value.length)log.push("抄送 · "+copies.value.map(roster).join("、"));
      }else await realWrite("/leader/transfer","POST",{alerts:selected.value,owner:owner.value,helpers:helpers.value,copies:copies.value,deadline:due,advice:advice.value,append:append.value||null});
    }else if(kind==="计划" || kind==="时限"){
      const r=row.value!,s=schedule.value;
      const patch=kind==="计划"?{startOn:s.startOn||null,finishOn:s.finishOn||null,stockOn:s.stockOn||null}:
        {workMinutes:Number(s.workMinutes)||null,waitMinutes:Number(s.waitMinutes)||null};
      if(demo.value){
        const dates=[s.startOn,s.finishOn,s.stockOn].filter(Boolean);
        if(dates.some((d,i)=>i>0 && d<dates[i-1]))throw new Error("请核对计划日期顺序");
        if(kind==="时限"){
          for(const item of board.value.rows)if(item.productName===r.productName&&item.nodeKey===r.nodeKey)Object.assign(item,patch);
        }else Object.assign(r,patch);
      }
      else await realWrite("/leader/schedule/"+r.id,"POST",{nodeKey:r.nodeKey,...patch});
    }else if(kind==="电话" || kind==="确认" || kind==="备注" || kind==="结束"){
      const a=chosen.value!;
      const action=kind==="结束"?"DONE":kind==="确认"?"ACK":"NOTE";
      const content=(kind==="电话"?"已电话联系。":"")+note.value;
      if(demo.value){
        demoAction(props.session!.alerts.find(item=>item.id===a.id)!,action,content);
      }else await realWrite("/leader/alerts/"+a.id+"/actions","POST",{action,version:a.version,note:content});
    }else{
      const f=follow.value!;
      (logs.value[f.id]??=[]).push(kind+" · "+note.value);
      if(kind==="模拟反馈")f.state="REVIEW";
      if(kind==="要求补充")f.state="OPEN";
      if(kind==="确认结束"){
        f.state="DONE";
        for(const a of props.session!.alerts)if(a.followId===f.id)demoAction(a,"DONE",note.value||"领导确认结束");
      }
    }
    message.value=kind==="电话"?"电话联系已记录，未生成待办":kind==="转交"?"已转交 · 查看跟进事项":kind+"已完成";
    dialog.value?.close();
    if(!demo.value)await load();
  }catch(e){failure.value=(e as Error).message;}
  finally{busy.value=false;}
}
async function testVoice(){
  await enable();
  const item=focus.value;
  spotlight([item||{executionSite:"演示车间",productName:"测试产品",nodeName:"示例工序",metricName:"温度",direction:"HIGH"} as WallAlert]);
}
</script>

<template>
  <main class="wall" :class="{simulation:demo}" aria-label="领导经营总览">
    <div class="wall-summary">
      <div class="wall-counters">
        <button @click="progress('active')">跟踪中 <b>{{active.length}}</b> 批</button>
        <button @click="progress('prod')">生产中 <b>{{active.filter(r=>r.stage==='prod').length}}</b> 批</button>
        <button @click="progress('stored')">今日入库 <b>{{board.rows.length-active.length}}</b> 批</button>
        <button @click="progress('timing')">时间提醒 <b :class="{gold:reminders.length}">{{reminders.length}}</b> 批</button>
        <button @click="wallPage='alerts'">管理预警 <b :class="{red:groups.length}">{{groups.length}}</b> 组</button>
        <button @click="wallPage='alerts'">待跟进 <b>{{follows.length}}</b> 项</button>
      </div>
      <span class="wall-grow"></span>
      <span :class="demo||error?'gold':'teal'">● {{demo?'全流程模拟演示 · 不写入正式数据':error||('实时监控 · '+(last||'读取中'))}}</span>
      <span v-if="message" class="teal" role="status">{{message}}</span>
      <span v-if="status" class="gold">{{status}}</span>
      <button @click="open('声音提醒')">{{ !enabled?'声音关闭':mutedUntil?'暂时静音':'声音开启' }}</button>
      <button v-if="demo" @click="testVoice">试听播报</button>
      <button v-if="!offline" @click="emit('simulation',!demo)">{{demo?'退出模拟':'模拟演示'}}</button>
      <button v-if="demo" @click="emit('simulation',true)">重置演示</button>
      <button v-if="!demo" @click="emit('analysis')">经营分析 ↗</button>
      <button v-else @click="emit('detail')">批次与录入 · {{session?.demoBatches.length}} 批 ↗</button>

    </div>
    <div class="pw-stage">
      <ProductionMonitor v-show="wallPage==='trend'" :visible="visible && wallPage==='trend'" :session="session"
        :target="trendTarget" @trace="emit('trace',$event)" @consumed="trendTarget=undefined" @rule="emit('rule',$event)" @alert="emit('alert',$event)" />
      <ProductionProgress v-if="wallPage==='flow'" :rows="board.rows" :now="now" :initial-scope="scope" :can-trace="!demo" @trace="emit('trace',{batchId:$event.id,batchNo:$event.batchNo,nodeKey:$event.nodeKey})" @inspect="inspect" @trend="showTrend"/>
      <div v-if="wallPage==='alerts'" class="wall-panes">
      <section class="wall-alarm" :class="{fresh:pinned && pinUntil-now>20000}" @mouseenter="hover='alerts'" @mouseleave="hover=''">
        <header><h2>重点预警</h2><small>{{alerts.length}} 条 · {{groups.length}} 组</small><span class="wall-grow"></span>
          <button v-if="focus && groups.length>1" @click="pinned='';index++">{{groups.indexOf(focus)+1}} / {{groups.length}} ›</button>
          <button class="link" @click="emit('alerts')">全部预警 ↗</button></header>
        <template v-if="focus">
          <button class="wall-hero" :class="{severe:focus.severe}" @click="choose(focus)">
            <span><b>{{focus.executionSite}} · {{focus.productName}}</b> · 批号 {{focus.batchNo}}</span>
            <span class="wall-metric">{{focus.nodeName}} · {{focus.metricName}} · <strong>{{focus.triggerValue}}</strong> {{focus.unit}}</span>
            <span><b>{{focus.severe?'严重':'普通'}} · {{warning(focus)}}</b> · {{human(focus)}} {{focus.unit}} · 实测 {{clock(focus.measuredAt)}}</span>
          </button>
          <div class="wall-bar">
            <small>{{focus.equipmentSnapshot}} {{focus.pointTag}}</small>
            <span class="wall-grow"></span>
            <button @click="choose(focus)">查看详情</button>
            <button v-if="!demo && focus.batchId" @click="traceAlert(focus)">追溯触发记录</button>
            <button class="wall-solid" v-if="handle&&!focus.followId" @click="transfer(focus)">转交跟进</button>
            <button v-else-if="focus.followId" @click="choose(focus)">已转交</button>
          </div>
          <button v-for="a in groups.filter(a=>a.id!==focus?.id).slice(0,2)" :key="a.id" class="wall-brief" @click="choose(a)">
            <span>{{a.executionSite}} · {{a.batchNo}}</span><span>{{a.metricName}} {{a.triggerValue}} {{a.unit}}</span>
            <b :class="a.severe?'red':'gold'">{{warning(a)}}</b>
          </button>
        </template>
        <p v-else class="wall-empty">暂无当前预警</p>
      </section>
      <section class="wall-chart" @mouseenter="hover='chart'" @mouseleave="hover=''">
        <header><h2>历史批次对比</h2><small>同指标 · 同位号</small><span class="wall-grow"></span>
          <button v-if="compare" class="link" @click="showTrend(compare)">查看批次趋势 ↗</button></header>
        <template v-if="compare">
          <div class="wall-bar"><b>{{compare.productName}} · {{compare.nodeName}} · {{compare.metricName}}（{{compare.unit}}）</b>
            <span class="wall-grow"></span><template v-if="band">前 {{points.length-1}} 批 {{band.low}}–{{band.high}} <b class="gold">本批 {{band.label}}</b></template></div>
          <div v-if="band" class="wall-plot">
            <svg viewBox="0 0 100 100" preserveAspectRatio="none">
              <polyline :points="points.map(p=>p.x+','+p.y).join(' ')" fill="none" stroke="var(--accent)" vector-effect="non-scaling-stroke" stroke-width="2.5"/>
            </svg>
            <template v-for="(p,i) in points" :key="p.batch">
              <span :class="{current:i===points.length-1}" :style="{left:p.x+'%',top:p.y+'%'}"><b>{{p.value}}</b></span>
              <small :style="{left:p.x+'%'}">{{i===points.length-1?'本批 · ':''}}{{p.batch.split('-').at(-1)}}</small>
            </template>
          </div>
          <p v-else class="wall-empty">{{referenceNote || '可比批次不足 3 批，暂不判断历史偏离'}}</p>
        </template>
        <p v-else class="wall-empty">当前没有待对比的预警，可在趋势总览选择监测项目</p>
      </section>
      <section class="wall-track" @mouseenter="hover='follow'" @mouseleave="hover=''">
        <header><h2>跟进事项</h2><small>待确认结束 {{follows.filter(f=>f.state==='REVIEW').length}}</small><span class="wall-grow"></span>
          <button v-if="follows.length>1" @click="followPage++">{{followPage%follows.length+1}} / {{follows.length}} ›</button></header>
        <button class="wall-case" v-if="caseItem" @click="checkFollow(caseItem)">
          <span><b>{{caseItem.owner}}</b> · 主办 · {{caseItem.total}} 条记录</span>
          <b :class="caseItem.state==='OPEN'&&caseItem.deadline&&Date.parse(caseItem.deadline)<now?'red':'teal'">
            {{caseItem.state==="REVIEW"?"待确认结束":caseItem.deadline?(Date.parse(caseItem.deadline)<now?"反馈超时":"期限 "+clock(caseItem.deadline).slice(0,5)):"跟进中"}}</b>
          <strong>{{caseItem.advice}}</strong>
        </button>
        <p v-else class="wall-empty">暂无转交的事项</p>
        <div class="wall-ticker" v-if="board.rows.length" @mouseenter="hover='events'" @mouseleave="hover='follow'">
          <b class="teal">生产动态</b><template v-for="r in [board.rows[news%board.rows.length]]" :key="r.id">
            <small>{{clock(r.updatedAt)}}</small><span>{{r.batchNo}} · {{r.nodeName}}</span></template>
        </div>
      </section>
      <section class="wall-contacts">
        <header><h2>车间负责人</h2><span class="wall-grow"></span><button class="link" @click="progress()">批次进度 ↗</button></header>
        <div class="wall-bar" v-for="s in board.shops" :key="s.workshop">
          <b>{{s.workshop}}</b><span>{{s.name || "未指定"}}</span>
          <span class="wall-grow"></span><span>跟踪中 {{active.filter(r=>r.site===s.workshop).length}} 批</span>
          <button v-if="manage" @click="siteOwner(s.workshop)">设置负责人</button>
        </div>
        <p v-if="!board.shops?.length" class="wall-empty">暂无可见车间</p>
      </section>
      </div>
    </div>
    <dialog ref="dialog" @close="mode=''" @click.self="dialog?.close()">
      <article>
        <header><h2>{{mode}}</h2><span v-if="demo" class="gold">模拟演示</span><span class="wall-grow"></span><button @click="dialog?.close()">关闭 ×</button></header>
        <fieldset :disabled="busy">
          <template v-if="mode==='声音提醒'">
            <p>仅在本机播放新增预警。首次播报两遍，间隔 3 秒。时间提醒仅在屏幕显示。</p>
            <label>音量 {{volume}}% <input type="range" min="1" max="100" v-model.number="volume"/></label>
            <div class="wall-bar">
              <button class="wall-solid" @click="enabled?off():enable()">{{enabled?'关闭声音':'启用声音'}}</button>
              <button @click="testVoice">试听播报</button>
              <button v-if="enabled" @click="mute(mutedUntil?0:15)">{{mutedUntil?'恢复声音':'静音 15 分钟'}}</button>
            </div><p>{{status}}</p>
          </template>
          <template v-if="mode==='车间负责人'">
            <label>{{shop}} 固定负责人<select v-model="person"><option value="">请选择</option><option v-for="p in people" :key="p.id" :value="p.id">{{p.name}} · {{p.employeeNo}}</option></select></label>
            <button class="wall-solid" :disabled="!person" @click="save('设置负责人')">保存负责人</button>
          </template>
          <template v-if="mode==='批次时效'&&row">
            <b>{{row.batchNo}} · {{row.nodeName}}{{row.stopped?' · 已暂停':''}}</b>
            <p>工序总历时 {{duration(timeLabel(row).total)}} · 作业 {{duration(timeLabel(row).active)}} · 暂停 {{duration(row.pausedSeconds)}} · 等待 {{duration(timeLabel(row).wait)}}</p>
            <p v-if="history?.stats.batches">同工艺版本 · 本工序历史 {{history.stats.batches}} 批 · 平均 {{duration(history.stats.average)}} · 最短 {{duration(history.stats.shortest)}} · 最长 {{duration(history.stats.longest)}}</p>
            <details v-if="history?.plans.length"><summary>计划调整记录</summary>
              <p v-for="plan in history.plans" :key="plan.recordedAt">{{day(Date.parse(plan.recordedAt))}} · {{plan.name}} · 开工 {{plan.startOn||'—'}} · 完工 {{plan.finishOn||'—'}} · 入库 {{plan.stockOn||'—'}}</p>
            </details>
            <p>批次历时 {{duration((now-Date.parse(row.createdAt))/1000)}} · {{row.owner}}</p>
            <p class="gold">{{timeLabel(row).notices.join(' · ')}} {{row.staleName}} {{row.measuredAt?'上次实测 '+clock(row.measuredAt):''}}</p>
            <fieldset :disabled="!manage">
              <div class="wall-bar">
                <label>计划开工<input v-model="schedule.startOn" type="date"/></label>
                <label>计划完工<input v-model="schedule.finishOn" type="date"/></label>
                <label>计划入库<input v-model="schedule.stockOn" type="date"/></label>
              </div>
              <button v-if="manage" @click="save('计划')">保存本批计划</button>
              <div class="wall-bar">
                <label>工序时限（分）<input type="number" min="1" v-model="schedule.workMinutes"/></label>
                <label>结束后等待（分）<input type="number" min="1" v-model="schedule.waitMinutes"/></label>
              </div>
              <button v-if="manage" @click="save('时限')">保存同版本工序时限</button>
            </fieldset>
          </template>
          <template v-if="(mode==='预警详情'||mode==='转交跟进')&&chosen">
            <b>{{chosen.executionSite}} · {{chosen.productName}} · {{chosen.batchNo}}</b>
            <p>{{chosen.nodeName}} · {{chosen.metricName}} {{chosen.triggerValue}} {{chosen.unit}} · {{warning(chosen)}} · {{human(chosen)}} {{chosen.unit}}</p>
            <p>实测 {{day(Date.parse(chosen.measuredAt))}} {{clock(chosen.measuredAt)}} · {{chosen.equipmentSnapshot}} {{chosen.pointTag}}</p>
            <template v-if="mode==='预警详情'">
              <div class="wall-bar">
                <button v-if="!demo && chosen.batchId" @click="traceAlert(chosen)">追溯触发记录</button>
                <button class="link" @click="showTrend(chosen)">查看批次趋势 ↗</button>
              </div>
              <p>车间负责人 · {{board.shops?.find(s=>s.workshop===chosen?.executionSite)?.name||'待指定'}} · 岗位负责人 · {{board.rows.find(r=>r.id===(chosen?.batchId || chosen?.batchNo))?.owner||'待核对'}} · {{chosen.status==='NEW'?'未确认':'已确认'}}</p>
              <p v-for="entry in session?.alerts.find(a=>a.id===chosen?.id)?.actions" :key="entry.seq">{{entry.operator}} · {{entry.note || '已确认'}}</p>
              <template v-if="handle">
                <textarea v-model.trim="note" placeholder="可填写核实建议或电话联系结果" rows="2"></textarea>
                <div class="wall-bar">
                  <button v-if="chosen.status==='NEW'" @click="save('确认')">确认</button>
                  <button :disabled="!note" @click="save('备注')">备注</button>
                  <button @click="save('电话')">记录电话联系</button>
                  <button v-if="!chosen.followId" @click="save('结束')">确认结束</button>
                  <button v-if="!chosen.followId" class="wall-solid" @click="transfer(chosen)">转交跟进</button>
                  <button v-else-if="follows.some(f=>f.id===chosen?.followId&&f.mine)" @click="checkFollow(follows.find(f=>f.id===chosen?.followId)!)">查看跟进</button>
                </div>
              </template>
            </template>
            <template v-else>
              <template v-if="!append">
                <label>主办人 · 优先推荐本批工序负责人<select v-model="owner"><option value="">请选择主办人</option><option v-for="p in people" :value="p.id" :key="p.id">{{p.name}} · {{p.employeeNo}} {{chosen.ownerId===p.id?'（批次岗位）':chosen.siteOwner===p.id?'（车间负责人）':''}}</option></select></label>
                <label>跟进建议<textarea v-model.trim="advice" rows="2" maxlength="1200"></textarea></label>
              </template>
              <details><summary>协办、抄送、反馈期限及合并转交</summary>
                <template v-if="!append">
                  <div class="wall-bar"><label>协办人<select multiple v-model="helpers"><option v-for="p in people.filter(x=>x.id!==owner)" :key="p.id" :value="p.id">{{p.name}}</option></select></label>
                    <label>抄送人<select multiple v-model="copies"><option v-for="p in people.filter(x=>x.id!==owner&&!helpers.includes(x.id))" :key="p.id" :value="p.id">{{p.name}}</option></select></label>
                    <label>反馈期限（可选）<input type="datetime-local" v-model="deadline"/></label>
                  </div>
                </template>
                <label>关联事项<select v-model="append"><option value="">新建跟进</option><option v-for="f in follows.filter(f=>f.mine&&f.state==='OPEN')" :value="f.id" :key="f.id">{{f.owner}} · {{f.advice}}</option></select></label>
                <label v-for="a in alerts.filter(a=>!a.followId)" :key="a.id"><input type="checkbox" :value="a.id" v-model="selected"/> {{a.batchNo}} · {{a.metricName}} {{a.triggerValue}} {{a.unit}}</label>
              </details>
              <button class="wall-solid" :disabled="!selected.length||(!append&&(!advice||!owner))" @click="save('转交')">{{append?'确认追加':'确认转交'}}</button>
            </template>
          </template>
          <template v-if="mode==='生产事项跟进'&&follow">
            <b>{{follow.owner}} · {{follow.advice}}</b>
            <p>{{board.alerts.filter(a=>a.followId===follow?.id).map(a=>a.batchNo).join('、')}}</p>
            <p v-for="(log,i) in logs[follow.id]" :key="i">{{log}}</p>
            <textarea v-model.trim="note" rows="2" placeholder="模拟反馈或填写补充说明"></textarea>
            <div class="wall-bar" v-if="follow.state==='OPEN'"><button @click="save('催办')">催办</button><button class="wall-solid" :disabled="!note" @click="save('模拟反馈')">模拟主办人反馈</button></div>
            <div class="wall-bar" v-else><button :disabled="!note" @click="save('要求补充')">要求补充</button><button class="wall-solid" @click="save('确认结束')">确认结束</button></div>
          </template>
          <p class="red" role="alert" v-if="failure">{{failure}}</p>
        </fieldset>
      </article>
    </dialog>
  </main>
</template>

<style scoped>
.wall{display:grid;grid-template-rows:auto minmax(0,1fr);padding-bottom:var(--gap);gap:.8em;font-size:clamp(13px,min(1.08vw,1.82vh),30px);min-width:0;min-height:0;font-variant-numeric:tabular-nums}
.wall .wall-bar,.wall header,.wall-ticker{display:flex;align-items:center;gap:.85em}
.wall .wall-bar,.wall small,.wall-ticker{font-size:.9em;color:var(--sub)}
.wall .wall-grow{flex:1}
.wall b,.wall strong{color:var(--text);font-weight:600}
.wall .gold{color:var(--orange)}
.wall .teal,.wall .link{color:var(--accent)}
.wall .red{color:var(--red)}
.wall .blue{color:var(--blue)}
.wall button{color:var(--sub);background:var(--raised);border:1px solid var(--line);border-radius:.45em;padding:.4em .8em;cursor:pointer;font:inherit}
.wall button:hover{background:var(--soft);border-color:var(--accent)}
.wall button:disabled{opacity:.45}
.wall .wall-solid{background:var(--accent);color:var(--bg);font-weight:600}
.wall header button{font-size:.85em;padding:.32em .65em}
.wall header{min-height:2.1em}
.wall h2{margin:0;color:var(--text);font-size:1.14em}
.wall-panes section,.wall dialog{background:var(--panel);border:1px solid var(--line);border-radius:.86em;color:var(--text)}
.wall-summary,.wall-counters{display:flex;align-items:center;gap:.6em;flex-wrap:wrap;color:var(--sub);font-size:.86em}
.wall-counters{gap:0;font-size:1.05em}
.wall .wall-counters button{background:transparent;border:none;border-right:1px solid var(--line);padding:.15em .92em;border-radius:0}
.wall .wall-counters button:first-child{padding-left:0}
.wall .wall-counters button:hover{color:var(--accent)}
.wall .wall-counters b{font-size:1.28em;margin:0 .12em}
.pw-stage{overflow:auto;min-height:0;min-width:0;scrollbar-width:thin}
.wall-panes{display:grid;min-height:100%;grid-template-columns:minmax(0,1.42fr) minmax(0,1fr);grid-template-rows:minmax(18em,1fr) minmax(16em,.87fr);gap:.9em}
.wall-panes section{min-height:0;min-width:0;overflow:auto;padding:1.15em 1.25em;display:flex;flex-direction:column;gap:.8em}
.wall-chart{grid-row:2}
.wall-contacts .wall-bar{border-top:1px solid var(--line);padding:.8em 0}
.wall .wall-hero{--flag:var(--orange);display:grid;align-content:space-evenly;gap:.32em;flex:1;text-align:left;color:var(--sub);padding:.9em 1.1em;border:1px solid color-mix(in srgb,var(--flag) 30%,transparent);border-left:.28em solid var(--flag);background:color-mix(in srgb,var(--flag) 8%,var(--panel))}
.wall-hero.severe{--flag:var(--red)}
.wall .wall-hero strong,.wall .wall-hero span:last-child b{color:var(--flag)}
.wall-hero .wall-metric{font-size:1.15em;color:var(--text)}
.wall-hero strong{font-size:2em;line-height:1.15}
.wall .wall-brief{display:flex;justify-content:space-between;align-items:center;border:none;border-top:1px solid var(--line);border-radius:0;background:transparent;font-size:.91em;padding:.55em .3em}
.wall-alarm.fresh{box-shadow:inset 0 0 0 2px var(--orange)}
.wall .wall-case{display:grid;grid-template-columns:1fr auto;gap:.55em;align-content:center;text-align:left;flex:1;padding:1em;overflow-wrap:anywhere}
.wall-case strong{grid-column:span 2;font-size:1.06em}
.wall-ticker{border-top:1px solid var(--line);padding-top:.75em;margin-top:.3em}
.wall-plot{flex:1;position:relative;margin:.48em 0 1.6em;background:repeating-linear-gradient(transparent 0 calc(33.33% - 1px),var(--line) calc(33.33% - 1px) 33.33%);min-height:4em}
.wall-plot svg{width:100%;height:100%;position:absolute}
.wall-plot span{position:absolute;transform:translate(-50%,-50%);width:.68em;height:.68em;border-radius:50%;background:var(--accent);box-shadow:0 0 0 .3em var(--soft)}
.wall-plot span.current{background:var(--orange)}
.wall-plot b,.wall-plot small{position:absolute;transform:translateX(-50%);white-space:nowrap}
.wall-plot b{bottom:100%;left:50%;font-size:.9em}
.wall-plot small{top:106%;font-size:.82em}
.wall-plot .current b{color:var(--orange)}
.wall .wall-empty{margin:auto;color:var(--muted);padding:1em}
.wall dialog{width:min(43em,96vw);padding:0;margin:auto;max-height:88vh;font-size:1em}
.wall dialog::backdrop{background:#03080db8}
.wall article{padding:1.4em}
.wall fieldset{padding:0;border:0;margin:1.2em 0 0;min-width:0}
.wall dialog .wall-bar{flex-wrap:wrap;margin:1em 0}
.wall label,.wall summary{display:block;margin:.65em 0;color:var(--sub)}
.wall summary{cursor:pointer}
.wall > dialog :is(input:not([type=checkbox]),select,textarea){display:block;color:var(--text);background:var(--bg);border:1px solid var(--line);width:100%;padding:.6em;border-radius:.4em;font:inherit;margin-top:.3em}
.wall .wall-bar label{flex:1;min-width:9em}
@media(max-width:1100px),(max-height:685px){.wall{grid-template-rows:auto auto;overflow:auto}.wall-bar{flex-wrap:wrap}.pw-stage{overflow:visible}}
@media(max-width:960px){.wall-panes{display:flex;flex-direction:column}.wall-panes section{flex-shrink:0}.wall-plot{min-height:9em}.wall .wall-counters button{padding-inline:.55em}}
</style>
