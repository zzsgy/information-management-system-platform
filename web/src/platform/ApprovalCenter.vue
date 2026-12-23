<script setup lang="ts">
import { computed, inject, onMounted, ref } from "vue";
import { api, can, COLLECTION, dateTime, mutate } from "./api";
import { portalParams } from "./portal";
import Icon from "../preview/PlatformIcon.vue";

/** 已发布模板包含公开的办理顺序，工号仅在管理员选人时显示。 */
interface Template { id: string; name: string; instructions: string; approvers: string[]; version: number; manageable: boolean; unavailable: boolean }
interface Person { id: string; name: string; employeeNo: string }
type State = "PENDING" | "APPROVED" | "REJECTED";
interface Entry { id: string; subject: string; template: string; applicant: string; createdAt: string; state: State }
interface Step { position: number; name: string; result: State | null; note: string; decidedAt: string | null }
interface Detail extends Entry { details: string; currentStep: number; canDecide: boolean; steps: Step[] }
interface RequestPage { items: Entry[]; hasNext: boolean }
const props = defineProps<{ management: boolean }>();
/** 离职交接入口只列该员工参与且本人可维护的流程。 */
const approverId = props.management ? portalParams().get("approverId") : null;
const canManage = computed(() => can("PLATFORM.APPROVAL_MANAGE_OWN") || can("PLATFORM.APPROVAL_MANAGE_ALL"));
/** 编辑时绑定打开表单的版本，其他管理员的修改须重新读取。 */
const editTarget = ref<{id:string; version:number}>();
const askPassword = inject<(message: string) => Promise<string | null>>("askPassword")!;
const tabs = [
  { key: "flows", label: "已上线流程" }, { key: "mine", label: "我发起的" },
  { key: "pending", label: "待我审批" }, { key: "handled", label: "我已办理" },
] as const;
type Tab = typeof tabs[number]["key"];
const statuses: Record<State,string> = { PENDING: "审批中", APPROVED: "已通过", REJECTED: "已驳回" };
const tab = ref<Tab>("flows");
const templates = ref<Template[]>([]);
const visibleFlows = computed(() => props.management ? templates.value.filter(flow=>flow.manageable) : templates.value);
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
      const result = await api<Template[]>("/approvals/templates" + (approverId ? "?approverId=" + encodeURIComponent(approverId) : ""));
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
  editTarget.value = undefined;
  selected.value = undefined; editing.value = true; employeeNo.value = "";
  flowName.value = ""; instructions.value = ""; approvers.value = []; notice.value = ""; error.value = "";
}
function editFlow(flow: Template) {
  return perform(async () => {
    const data = await api<{ name:string; instructions:string; version:number; people:Person[] }>("/admin/approvals/templates/"+flow.id);
    configure(); editTarget.value = { id:flow.id, version:data.version };
    flowName.value = data.name; instructions.value = data.instructions; approvers.value = data.people;
  });
}
/** 复用平台的一次性身份确认，并明确说明在途申请的处理方式。 */
function removeFlow(flow: Template) {
  return perform(async () => {
    const password = await askPassword("删除「"+flow.name+"」后将停止新申请。在途申请继续办理，历史记录保留。");
    if (!password) return;
    await mutate("/admin/approvals/templates/"+flow.id,"DELETE",{},flow.id,"APPROVAL_TEMPLATE","DELETE_APPROVAL_TEMPLATE",password,flow.version);
    await load("flows"); notice.value = "流程已删除。";
  });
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
    const target = editTarget.value;
    const password = await askPassword(target ? "修改仅应用于之后发起的申请。请输入本人密码确认。" : "发布后，员工即可按此顺序发起审批。请输入本人密码确认。");
    if (!password) return;
    const body = { name:flowName.value, instructions:instructions.value, approvers:approvers.value.map(p => p.id) };
    if (target) await mutate("/admin/approvals/templates/"+target.id,"PUT",body,target.id,"APPROVAL_TEMPLATE","EDIT_APPROVAL_TEMPLATE",password,target.version);
    else await mutate("/admin/approvals/templates","POST",body,COLLECTION,"COLLECTION","CREATE_APPROVAL_TEMPLATE",password);
    await load("flows"); notice.value = target ? "流程已更新。" : "流程已上线。";
  });
}
function submit() {
  return perform(async () => {
    await api("/approvals/requests/" + applicationId.value, { method: "PUT", body: JSON.stringify({
      templateId: selected.value!.id, version: selected.value!.version, subject: subject.value, details: details.value,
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
    <header class="approval-heading">
      <div class="heading-icon"><Icon name="check" :size="24"/></div>
      <h1 id="approval-heading">{{ management ? '审批流程管理' : '审批中心' }}</h1>
      <div class="heading-actions">
        <a v-if="management" href="#/approvals">返回审批中心</a>
        <a v-else-if="canManage" href="#/approval-admin">流程管理</a>
        <button v-if="management && canManage" class="primary" :disabled="busy || loading" @click="configure">新增流程</button>
      </div>
    </header>
    <nav v-if="!management" class="approval-tabs" aria-label="审批范围">
      <button v-for="item in tabs" :key="item.key" :aria-current="tab === item.key && !editing ? 'page' : undefined"
        :disabled="busy" @click="notice = ''; load(item.key)">{{ item.label }}</button>
    </nav>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <p v-if="notice" role="status">{{ notice }}</p>
    <section v-if="editing" class="panel approval-form">
      <h2>{{ editTarget ? '编辑审批流程' : '新增审批流程' }}</h2>
      <form @submit.prevent="publish">
        <label>流程名称<input v-model.trim="flowName" required maxlength="80" /></label>
        <label>填写说明<textarea v-model.trim="instructions" required maxlength="2000" rows="3" /></label>
        <label>添加审批人<span class="inline-controls"><input v-model.trim="employeeNo" placeholder="输入完整工号" maxlength="64" @keydown.enter.prevent="employeeNo && addPerson()" />
          <button type="button" class="secondary" :disabled="busy || !employeeNo || approvers.length >= 12" @click="addPerson">添加</button></span></label>
        <small>按办理顺序添加 1–12 人，申请人不能同时担任该流程的审批人。</small>
        <ol v-if="approvers.length" class="steps"><li v-for="(p,index) in approvers" :key="p.id">{{ p.name }} · {{ p.employeeNo }}
          <button type="button" class="text-button" :aria-label="'移除 '+p.name" @click="approvers.splice(index,1)">移除</button></li></ol>
        <footer><button type="button" class="secondary" :disabled="busy" @click="editing=false">取消</button>
          <button class="primary" :disabled="busy || !approvers.length">{{ editTarget ? '保存修改' : '发布流程' }}</button></footer>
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
    <div v-else-if="tab === 'flows'" class="flow-directory">
      <section v-if="!management && (archiveEntry || can('PLATFORM.LIBRARY_MANAGE') || can('PLATFORM.COMMUNITY_REVIEW'))" class="panel directory-section">
        <h2>业务审批</h2>
        <div class="flow-grid">
          <a v-if="archiveEntry" class="flow" href="#/workflow"><Icon name="archive" :size="21"/><strong>档案业务审批</strong><Icon name="chevron" :size="16"/></a>
          <a v-if="can('PLATFORM.LIBRARY_MANAGE')" class="flow" href="#/library-admin"><Icon name="file" :size="21"/><strong>技术文库审核</strong><Icon name="chevron" :size="16"/></a>
          <a v-if="can('PLATFORM.COMMUNITY_REVIEW')" class="flow" href="#/community-admin"><Icon name="message" :size="21"/><strong>社区内容审核</strong><Icon name="chevron" :size="16"/></a>
        </div>
      </section>
      <section class="panel directory-section">
        <h2>{{ management ? '可管理的流程' : '自定义流程' }}</h2>
        <p v-if="approverId" class="muted">仅显示该员工参与的可管理流程。编辑模板只影响后续申请，已提交的申请请单独改派。<a href="#/approval-admin">查看全部</a></p>
        <ul v-if="visibleFlows.length" class="template-list">
          <li v-for="flow in visibleFlows" :key="flow.id">
            <div><strong>{{ flow.name }}</strong><small>{{ flow.approvers.join(' → ') }}</small>
              <small v-if="flow.unavailable" class="form-error">{{ management ? '有审批人已停用或离职，请更换审批人' : '暂不可用，请联系流程管理员' }}</small></div>
            <div class="row-actions" v-if="management">
              <button class="secondary" :disabled="busy" @click="editFlow(flow)">编辑</button>
              <button v-if="can('PLATFORM.APPROVAL_DELETE')" class="text-button" :disabled="busy" @click="removeFlow(flow)">删除</button>
            </div>
            <button v-else class="secondary" :disabled="flow.unavailable" :aria-label="'发起申请 · '+flow.name" @click="choose(flow)">发起申请</button>
          </li>
        </ul>
        <p v-else class="directory-empty"><Icon name="file" :size="22"/>{{ management ? '暂无可管理的流程' : '暂无已上线的自定义审批流程' }}</p>
      </section>
    </div>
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
.approval-center { width:100%; max-width:72rem; margin-inline:auto; color:var(--ink); }
.approval-heading { display:flex; align-items:center; gap:14px; padding:clamp(16px,2.5vw,28px); border:1px solid var(--line); border-radius:14px; background:linear-gradient(110deg,var(--surface),color-mix(in srgb,var(--brand-soft) 55%,var(--surface))); }
.heading-icon { display:grid; place-items:center; width:44px; height:44px; border-radius:12px; background:var(--brand); color:var(--on-brand,#fff); }
.approval-heading h1 { margin:0; font-size:clamp(1.25rem,2vw,1.6rem); }
.heading-actions,.row-actions { display:flex; align-items:center; gap:12px; flex-wrap:wrap; }
.heading-actions { margin-inline-start:auto; }
.heading-actions a { color:var(--brand-hover); }
.approval-center h2 { font-size:1.06rem; margin:0; }
.approval-center h3 { font-size:1rem; margin:4px 0 0; }
.approval-center small { color:var(--text-secondary); }
.approval-tabs { display:flex; width:fit-content; max-width:100%; margin:16px 0; padding:4px; gap:2px; border:1px solid var(--line); border-radius:10px; background:var(--surface); }
.approval-tabs button { border:0; background:transparent; color:var(--text-secondary); padding:8px clamp(7px,1.4vw,18px); border-radius:7px; }
.approval-tabs button[aria-current] { color:var(--brand-hover); background:var(--brand-soft); font-weight:700; }
.flow-directory { display:grid; gap:16px; }
.approval-heading + .flow-directory,.approval-heading + .approval-form { margin-top:16px; }
.directory-section { padding:clamp(16px,2vw,24px); }
.directory-section h2 { margin:0 0 16px; }
.flow-grid { display:grid; grid-template-columns:repeat(auto-fit,minmax(min(100%,220px),1fr)); gap:10px; }
.flow { display:flex; gap:12px; align-items:center; padding:14px; background:var(--surface-muted); border:1px solid var(--line); border-radius:9px; color:var(--ink); text-decoration:none; }
.flow svg { color:var(--brand-hover); flex:none; }
.flow svg:last-child { margin-left:auto; }
.flow:is(:hover,:focus-visible),.request-row:hover { background:var(--brand-soft); }
.template-list { list-style:none; margin:0; padding:0; }
.template-list li { display:flex; gap:12px; justify-content:space-between; align-items:center; padding:12px 0; border-top:1px solid var(--line); }
.template-list small { display:block; margin-top:5px; }
.template-list li > div:first-child { min-width:0; overflow-wrap:anywhere; }
.template-list button { flex:none; }
.directory-empty { display:flex; align-items:center; gap:12px; margin:0; padding:16px; color:var(--text-secondary); background:var(--surface-muted); border-radius:8px; }
@media(max-width:600px){ .approval-heading { flex-wrap:wrap; gap:8px; } .template-list li { flex-wrap:wrap; } }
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
