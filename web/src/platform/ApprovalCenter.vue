<script setup lang="ts">
import { computed, inject, onMounted, ref } from "vue";
import { api, can, COLLECTION, dateTime, mutate } from "./api";
import Icon from "../preview/PlatformIcon.vue";

/** 已发布模板包含公开的办理顺序，工号仅在管理员选人时显示。 */
interface Template { id: string; name: string; instructions: string; approvers: string[] }
interface Person { id: string; name: string; employeeNo: string }
type State = "PENDING" | "APPROVED" | "REJECTED";
interface Entry { id: string; subject: string; template: string; applicant: string; createdAt: string; state: State }
interface Step { position: number; name: string; result: State | null; note: string; decidedAt: string | null }
interface Detail extends Entry { details: string; currentStep: number; canDecide: boolean; steps: Step[] }
interface RequestPage { items: Entry[]; hasNext: boolean }
defineProps<{ administrator: boolean }>();
const askPassword = inject<(message: string) => Promise<string | null>>("askPassword")!;
const tabs = [
  { key: "flows", label: "已上线流程" }, { key: "mine", label: "我发起的" },
  { key: "pending", label: "待我审批" }, { key: "handled", label: "我已办理" },
] as const;
type Tab = typeof tabs[number]["key"];
const statuses: Record<State,string> = { PENDING: "审批中", APPROVED: "已通过", REJECTED: "已驳回" };
const tab = ref<Tab>("flows");
const templates = ref<Template[]>([]);
const records = ref<RequestPage>({ items: [], hasNext: false });
const page = ref(1);
const loading = ref(false);
const busy = ref(false);
const error = ref("");
const notice = ref("");
const editing = ref(false);
const flowName = ref(""), instructions = ref(""), employeeNo = ref("");
const approvers = ref<Person[]>([]);
const selected = ref<Template>();
const subject = ref(""), details = ref(""), applicationId = ref("");
const detail = ref<Detail>(), note = ref("");
const archiveEntry = computed(() => can("ARCHIVE.ACCESS") || can("PLATFORM.DEPARTMENTS_MANAGE"));
/** 防止旧页请求覆盖新页；同一申请重试沿用原编号。 */
let generation = 0;
async function load(target: Tab, nextPage = 1) {
  const sequence = ++generation;
  tab.value = target; page.value = nextPage; loading.value = true; error.value = "";
  detail.value = undefined; selected.value = undefined; editing.value = false;
  try {
    if (target === "flows") {
      const result = await api<Template[]>("/approvals/templates");
      if (generation === sequence) templates.value = result;
    } else {
      const result = await api<RequestPage>("/approvals/requests?scope=" + target + "&page=" + nextPage);
      if (generation === sequence) records.value = result;
    }
  } catch (e) { if (generation === sequence) error.value = (e as Error).message; }
  finally { if (generation === sequence) loading.value = false; }
}
/** 单次操作占用提交按钮；失败保留当前表单并显示平台错误信息。 */
async function perform(action: () => Promise<void>) {
  if (busy.value) return;
  busy.value = true; error.value = ""; notice.value = "";
  try { await action(); }
  catch (e) { error.value = (e as Error).message; }
  finally { busy.value = false; }
}
function choose(flow: Template) {
  editing.value = false; selected.value = flow; subject.value = ""; details.value = "";
  applicationId.value = crypto.randomUUID(); error.value = ""; notice.value = "";
}
function configure() {
  selected.value = undefined; editing.value = true; employeeNo.value = "";
  flowName.value = ""; instructions.value = ""; approvers.value = []; notice.value = ""; error.value = "";
}
/** 按工号从服务端确认有效身份，添加顺序就是办理顺序。 */
function addPerson() {
  return perform(async () => {
    const person = await api<Person>("/admin/approvals/person?employeeNo=" + encodeURIComponent(employeeNo.value.trim()));
    if (approvers.value.some(p => p.id === person.id)) throw new Error("此审批人已在流程中");
    approvers.value.push(person); employeeNo.value = "";
  });
}
function publish() {
  return perform(async () => {
    const password = await askPassword("发布后，员工即可按此顺序发起审批。请输入本人密码确认。");
    if (!password) return;
    await mutate("/admin/approvals/templates","POST",{
      name: flowName.value, instructions: instructions.value, approvers: approvers.value.map(p => p.id),
    }, COLLECTION,"COLLECTION","CREATE_APPROVAL_TEMPLATE",password);
    await load("flows"); notice.value = "流程已上线。";
  });
}
function submit() {
  return perform(async () => {
    await api("/approvals/requests/" + applicationId.value, { method: "PUT", body: JSON.stringify({
      templateId: selected.value!.id, subject: subject.value, details: details.value,
    }) });
    await load("mine"); notice.value = "申请已提交。";
  });
}
function openRequest(id: string) {
  return perform(async () => { detail.value = await api<Detail>("/approvals/requests/" + id); note.value = ""; });
}
function decide(result: "APPROVED" | "REJECTED") {
  return perform(async () => {
    const item = detail.value!;
    await api("/approvals/requests/" + item.id + "/steps/" + item.currentStep, {
      method: "PUT", body: JSON.stringify({ result, note: note.value }),
    });
    await load("handled"); notice.value = "办理结果已保存。";
  });
}
onMounted(() => load("flows"));
</script>

<template>
  <section class="approval-center" aria-labelledby="approval-heading">
    <header class="page-heading"><div><h1 id="approval-heading">审批中心</h1></div>
      <button v-if="administrator" class="primary" :disabled="busy || loading" @click="configure">新增流程</button>
    </header>
    <nav class="approval-tabs" aria-label="审批范围">
      <button v-for="item in tabs" :key="item.key" :aria-current="tab === item.key && !editing ? 'page' : undefined"
        :disabled="busy" @click="notice = ''; load(item.key)">{{ item.label }}</button>
    </nav>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <p v-if="notice" role="status">{{ notice }}</p>
    <section v-if="editing" class="panel approval-form">
      <h2>新增审批流程</h2>
      <form @submit.prevent="publish">
        <label>流程名称<input v-model.trim="flowName" required maxlength="80" /></label>
        <label>填写说明<textarea v-model.trim="instructions" required maxlength="2000" rows="3" /></label>
        <label>添加审批人<span class="inline-controls"><input v-model.trim="employeeNo" placeholder="输入完整工号" maxlength="64" @keydown.enter.prevent="employeeNo && addPerson()" />
          <button type="button" class="secondary" :disabled="busy || !employeeNo || approvers.length >= 12" @click="addPerson">添加</button></span></label>
        <small>按办理顺序添加 1–12 人，申请人不能同时担任该流程的审批人。</small>
        <ol v-if="approvers.length" class="steps"><li v-for="(p,index) in approvers" :key="p.id">{{ p.name }} · {{ p.employeeNo }}
          <button type="button" class="text-button" :aria-label="'移除 '+p.name" @click="approvers.splice(index,1)">移除</button></li></ol>
        <footer><button type="button" class="secondary" :disabled="busy" @click="editing=false">取消</button>
          <button class="primary" :disabled="busy || !approvers.length">发布流程</button></footer>
      </form>
    </section>
    <section v-else-if="selected" class="panel approval-form">
      <h2>发起申请 · {{ selected.name }}</h2><p class="prose">{{ selected.instructions }}</p>
      <small>办理顺序　{{ selected.approvers.join(' → ') }}</small>
      <form @submit.prevent="submit">
        <label>申请标题<input v-model.trim="subject" required maxlength="120" /></label>
        <label>申请内容<textarea v-model.trim="details" required maxlength="3000" rows="6" /></label>
        <footer><button type="button" class="secondary" :disabled="busy" @click="selected=undefined">取消</button>
          <button class="primary" :disabled="busy">提交申请</button></footer>
      </form>
    </section>
    <section v-else-if="detail" class="panel approval-form">
      <header class="item-head"><h2>{{ detail.subject }}</h2><span class="badge">{{ statuses[detail.state] }}</span></header>
      <small>{{ detail.template }} · {{ detail.applicant }} · {{ dateTime(detail.createdAt) }}</small>
      <p class="prose">{{ detail.details }}</p><h3>审批进度</h3>
      <ol class="steps"><li v-for="s in detail.steps" :key="s.position"><strong>{{ s.name }}</strong>
        <span>{{ s.result ? statuses[s.result] : detail.state === 'REJECTED' ? '流程已结束' : s.position === detail.currentStep ? '待办理' : '等待前序审批' }}</span>
        <small v-if="s.decidedAt">{{ dateTime(s.decidedAt) }}</small><p v-if="s.note" class="prose">{{ s.note }}</p></li></ol>
      <label v-if="detail.canDecide">审批意见<textarea v-model="note" rows="3" maxlength="1000" /></label>
      <footer><button class="secondary" :disabled="busy" @click="load(tab,page)">返回列表</button>
        <template v-if="detail.canDecide"><button class="secondary" :disabled="busy" @click="decide('REJECTED')">驳回申请</button>
          <button class="primary" :disabled="busy" @click="decide('APPROVED')">通过申请</button></template></footer>
    </section>
    <p v-else-if="loading" role="status">正在读取审批信息…</p>
    <button v-else-if="error" class="secondary" @click="load(tab,page)">重新加载</button>
    <template v-else-if="tab === 'flows'">
      <div class="flow-grid">
        <a v-if="archiveEntry" class="panel flow" href="#/workflow"><Icon name="archive" :size="22" /><strong>档案业务审批</strong><span>进入档案办理台</span></a>
        <a v-if="can('PLATFORM.LIBRARY_MANAGE')" class="panel flow" href="#/library-admin"><Icon name="file" :size="22" /><strong>技术文库审核</strong><span>进入技术文库管理</span></a>
        <a v-if="can('PLATFORM.COMMUNITY_MANAGE')" class="panel flow" href="#/community-admin"><Icon name="message" :size="22" /><strong>社区内容审核</strong><span>进入社区管理</span></a>
        <button v-for="flow in templates" :key="flow.id" class="panel flow" @click="choose(flow)"><Icon name="check" :size="22" />
          <strong>{{ flow.name }}</strong><span>{{ flow.approvers.join(' → ') }}</span></button>
      </div>
      <p v-if="!templates.length" class="empty panel">暂无已上线的自定义审批流程</p>
    </template>
    <section v-else class="panel request-list">
      <p v-if="!records.items.length" class="empty">此列表暂无申请</p>
      <button v-for="r in records.items" :key="r.id" class="request-row" :disabled="busy" @click="openRequest(r.id)">
        <span><strong>{{ r.subject }}</strong><small>{{ r.template }} · {{ r.applicant }} · {{ dateTime(r.createdAt) }}</small></span>
        <span class="badge">{{ statuses[r.state] }}</span></button>
      <footer v-if="page > 1 || records.hasNext"><button class="secondary" :disabled="page === 1 || busy" @click="load(tab,page-1)">上一页</button>
        <small>第 {{ page }} 页</small><button class="secondary" :disabled="!records.hasNext || busy" @click="load(tab,page+1)">下一页</button></footer>
    </section>
  </section>
</template>

<style scoped>
.approval-center { width:100%; max-width:76rem; margin-inline:auto; }
.approval-center h2 { margin:0; font-size:1.13rem; }
.approval-center h3 { margin:4px 0 0; font-size:1rem; }
.approval-center small, .flow span { color:var(--text-secondary); }
.approval-tabs { display:flex; flex-wrap:wrap; gap:4px; margin-block:12px 20px; border-bottom:1px solid var(--line); }
.approval-tabs button { background:transparent; color:var(--text-secondary); border:0; border-bottom:3px solid transparent; border-radius:0; padding:10px 14px; }
.approval-tabs button[aria-current] { color:var(--brand-hover); border-color:var(--brand); font-weight:700; }
.flow-grid { display:grid; grid-template-columns:repeat(auto-fill,minmax(min(100%,245px),1fr)); gap:14px; }
.flow { display:grid; grid-template-columns:30px 1fr; gap:6px 10px; align-content:start; text-align:start; text-decoration:none; padding:20px; color:var(--ink); white-space:normal; overflow-wrap:anywhere; }
.flow svg { grid-row:span 2; color:var(--brand); }
.flow span { grid-column:2; font-size:.86rem; }
.flow:is(:hover,:focus-visible), .request-row:hover { background:var(--brand-soft); }
.approval-form, .approval-form form { display:grid; gap:16px; }
.approval-form, .request-list { padding:clamp(16px,2vw,28px); }
.approval-form { max-width:50rem; }
.approval-form label { display:grid; gap:6px; font-weight:600; }
.approval-form :is(textarea,input) { width:100%; }
.inline-controls, .item-head, footer { display:flex; align-items:center; gap:10px; }
footer { flex-wrap:wrap; justify-content:flex-end; }
.prose { white-space:pre-wrap; overflow-wrap:anywhere; margin:0; }
.steps { margin:0; padding-inline-start:24px; }
.steps li { padding:8px 4px; border-bottom:1px solid var(--line); }
.steps li :is(span,small,button) { margin-inline-start:12px; }
.badge { flex:none; padding:3px 9px; border-radius:6px; color:var(--brand-hover); background:var(--brand-soft); }
.request-row { display:flex; width:100%; justify-content:space-between; gap:12px; align-items:center; border:0; border-bottom:1px solid var(--line); background:var(--surface); color:var(--ink); padding:14px 8px; text-align:start; }
.request-row strong, .request-row small { display:block; overflow-wrap:anywhere; white-space:normal; }
.empty { text-align:center; color:var(--text-secondary); padding:24px; }
</style>
