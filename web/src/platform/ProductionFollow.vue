<script setup lang="ts">
import { ref,onMounted,onUnmounted } from "vue";
import { api,dateTime } from "./api";
import { uploadArchivePdf } from "./archiveFiles";
import { downloadProductionFile, productionWriter, type ProductionPerson } from "./productionApi";

const props=defineProps<{ id:string }>();
interface Case {
  duty:string; advice:string; state:string; draft?:string; deadline?:string; submitted:boolean;
  members:{name:string;duty:string;submitted:boolean}[];
  items:{batchNo:string;productName:string;nodeName:string;equipmentSnapshot:string;pointTag:string;metricName:string;value:string;original:string;unit:string;measuredAt:string}[];
  files:{eventId:string;id:string;name:string}[];people?:ProductionPerson[];
  events:{id:string;name:string;content:string;createdAt:string;action:string}[];
}
const entry=ref<Case>(),people=ref<ProductionPerson[]>([]);
const note=ref(""),category=ref(""),reason=ref(""),person=ref(""),deadline=ref("");
const message=ref(""),busy=ref(false);
const write=productionWriter();
const files=ref<HTMLInputElement>();
let mounted=true;
onUnmounted(()=>{mounted=false;});
async function download(id:string,name:string){
  try{await downloadProductionFile("/api/v1/production/follow/"+props.id+"/files/"+id,name);}
  catch(e){message.value=(e as Error).message;}
}
const duties:Record<string,string>={OWNER:"主办",HELP:"协办",CC:"抄送",LEADER:"发起人"};
async function load(){
  const data=await api<Case>("/production/follow/"+props.id);
  entry.value=data;
  note.value=data.draft||"";
  people.value=data.people||[];
  if(data.duty==="LEADER")people.value=(await api<{items:ProductionPerson[]}>("/production/leader/recipients")).items;
}
onMounted(()=>load().catch(e=>message.value=e.message));
async function send(action:string){
  busy.value=true;
  try{
    const uploads:string[]=[];
    if(action==="提交反馈" || action==="进展"){
      for(const file of Array.from(files.value?.files||[])){
        uploads.push(await uploadArchivePdf(props.id,file,()=>mounted,text=>message.value=text,"PRODUCTION_RECORD","PLATFORM"));
      }
      if(!mounted)return;
    }
    await write("/follow/"+props.id,"POST",{action,note:note.value,category:category.value,reason:reason.value,uploads,
      person:person.value,deadline:deadline.value?new Date(deadline.value).toISOString():null});
    if(files.value && uploads.length)files.value.value="";
    message.value=action+"成功";
    await load();
  }catch(e){message.value=(e as Error).message;}
  finally{busy.value=false;}
}
</script>

<template>
  <section class="pr-card case-work">
    <h2>生产事项跟进</h2>
    <p v-if="message" role="status">{{ message }}</p>
    <template v-if="entry">
      <h3>{{ entry.advice }}</h3>
      <p>我的职责 · {{ duties[entry.duty] }}　{{ entry.state==='DONE'?'已结束':entry.state==='REVIEW'?'待发起人确认':'跟进中' }}
        <span v-if="entry.deadline">　反馈期限 {{ dateTime(entry.deadline) }}</span></p>
      <p v-for="item in entry.items" :key="item.batchNo+item.measuredAt+item.metricName">
        {{ item.productName }} · {{ item.batchNo }} · {{ item.nodeName }} · {{ item.equipmentSnapshot }} {{ item.pointTag }}　
        {{ item.metricName }} {{ item.original }} {{ item.unit }} · {{ dateTime(item.measuredAt) }}
        <strong v-if="item.original!==item.value">已更正为 {{ item.value }} {{ item.unit }}</strong>
      </p>
      <span v-for="m in entry.members" :key="m.name+m.duty">{{ duties[m.duty] }} · {{ m.name }} {{ m.submitted?'已反馈':'' }}　</span>
      <fieldset v-if="entry.state!=='DONE' && !entry.submitted && entry.duty!=='CC'" :disabled="busy">
        <textarea v-model.trim="note" rows="3" maxlength="3000" placeholder="填写进展、处理结果或补充说明"></textarea>
        <div v-if="entry.duty==='LEADER'">
          <template v-if="entry.state==='REVIEW'">
            <button class="primary" @click="send('确认结束')">确认结束</button>
            <button class="secondary" :disabled="!note" @click="send('补充反馈')">要求补充反馈</button>
          </template>
          <template v-else>
            <button class="primary" @click="send('催办')">催办</button>
            <input type="datetime-local" v-model="deadline" aria-label="反馈期限"/>
            <button class="secondary" @click="send('调整期限')">{{ deadline?'调整期限':'清除期限' }}</button>
            <details><summary>调整跟进人员</summary>
              <select v-model="person"><option value="">请选择</option><option v-for="p in people" :key="p.id" :value="p.id">{{p.name}} · {{p.employeeNo}}</option></select>
              <button v-for="a in ['改派主办','增加协办','增加抄送']" :key="a" :disabled="!person" class="secondary" @click="send(a)">{{a}}</button>
            </details>
          </template>
        </div>
        <div v-else>
          <template v-if="entry.duty==='OWNER'">
            <select v-model="category"><option value="">请选择处理分类</option><option>经核实正常</option><option>已纠正</option><option>待调查</option><option>其他</option></select>
            <input v-if="entry.members.some(m=>m.duty==='HELP'&&!m.submitted)" v-model.trim="reason" placeholder="提前提交原因"/>
          </template>
          <label>进展或反馈附件（草稿只保存文字）<input ref="files" type="file" multiple accept=".pdf,.xlsx,.xls,.doc,.docx,.jpg,.jpeg,.png"/></label>
          <details v-if="entry.duty==='OWNER'"><summary>增加协办或抄送</summary>
            <select v-model="person"><option value="">请选择</option><option v-for="p in people" :key="p.id" :value="p.id">{{p.name}} · {{p.employeeNo}}</option></select>
            <button v-for="a in ['增加协办','增加抄送']" :key="a" :disabled="!person" class="secondary" @click="send(a)">{{a}}</button>
          </details>
          <button class="primary" @click="send('提交反馈')">提交反馈</button>
          <button v-for="a in ['保存草稿','进展','申请改派']" :key="a" class="secondary" @click="send(a)">{{a==='进展'?'记录进展':a}}</button>
        </div>
      </fieldset>
      <h3>跟进记录</h3>
      <p v-for="e in entry.events" :key="e.id">{{ dateTime(e.createdAt) }}　{{ e.name }} · {{ e.action }}　{{ e.content }}
        <button class="text-button" v-for="file in entry.files.filter(f=>f.eventId===e.id)" :key="file.id" @click="download(file.id,file.name)">{{file.name}}</button>
      </p>
    </template>
  </section>
</template>
<style scoped>
.case-work{max-width:980px;margin:auto;overflow-wrap:anywhere}
fieldset{margin:18px 0;border:0;padding:0}
fieldset div,details{display:flex;flex-wrap:wrap;gap:10px;align-items:center}
textarea{display:block;width:100%;margin-bottom:12px}
input,select{width:auto}
summary{cursor:pointer}
</style>
