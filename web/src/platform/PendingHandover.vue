<script setup lang="ts">
import { inject, onMounted, ref } from "vue";
import { api, can, dateTime, mutate, query } from "./api";
import EmptyState from "./EmptyState.vue";
import { portalParams } from "./portal";

/** 同一交接清单分别用于通用审批和档案草稿，后端分开校验业务资格。 */
const props = defineProps<{ archive: boolean }>();
type Scope = "attention" | "pending" | "history";
interface Item {
  id: string; title: string; createdAt: string; fromName: string; fromNo: string; fromUserId: string;
  stepPosition?: number; currentStep?: number; applicant?: string; rowVersion?: number; accountState?: string;
  eventId?: string; reason?: string; toName?: string; toNo?: string; operatorName?: string;
}
interface Candidate { id: string; employeeNo: string; name: string }
interface List { items: Item[]; total: number; page: number; pageSize: number }
const params = portalParams();
const userId = ref(params.get("userId") || "");
const scope = ref<Scope>(params.get("scope") === "history" ? "history" : userId.value && !props.archive ? "pending" : "attention");
const endpoint = props.archive ? "/admin/archive/draft-handovers" : "/admin/approvals/handovers";
const actionName = props.archive ? "接管" : "改派";
const accountLabels: Record<string,string> = { ACTIVE: "在职", DISABLED: "已停用", DEPARTED: "已离职", SETUP: "待设密" };
const askPassword = inject<(message: string) => Promise<string | null>>("askPassword")!;
const inform = inject<(message: string) => void>("inform")!;
const list = ref<List>();
const busy = ref(false);
const error = ref("");
const keyword = ref("");
const applied = ref("");
const selected = ref<Item>();
const employeeNo = ref("");
const person = ref<Candidate>();
const reason = ref("");

/** 翻页只使用已提交的筛选。接管后若移走末页最后一项则退回上一页。 */
async function load(next = scope.value, page = 1) {
  selected.value = undefined;
  scope.value = next;
  busy.value = true;
  error.value = "";
  try {
    list.value = await api<List>(endpoint + "?" + query({ scope: next, keyword: applied.value, page, userId: userId.value }));
    if (page > 1 && !list.value.items.length && list.value.total > 0)
      await load(next, Math.ceil(list.value.total / list.value.pageSize));
  } catch (failure) {
    list.value = undefined;
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
  }
}

function search() {
  applied.value = keyword.value.trim();
  userId.value = "";
  void load();
}

function choose(item: Item) {
  selected.value = item;
  employeeNo.value = "";
  person.value = undefined;
  reason.value = "";
  error.value = "";
}

/** 接手人核对绑定单据，不把公司全员信息加载到改派台账。 */
async function identify() {
  if (!selected.value) return;
  busy.value = true;
  person.value = undefined;
  error.value = "";
  try {
    person.value = await api<Candidate>(endpoint + "/" + selected.value.id + "/candidate?" + query({ employeeNo: employeeNo.value }));
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
  }
}

async function transfer() {
  const item = selected.value, target = person.value;
  if (!item || !target) return;
  busy.value = true;
  error.value = "";
  try {
    const password = await askPassword(`将「${item.title}」${item.stepPosition ? '第 ' + item.stepPosition + ' 步' : '更正草稿'}从 ${item.fromName}（${item.fromNo}）移交给 ${target.name}（${target.employeeNo}）`);
    if (!password) return;
    await mutate(endpoint + "/" + item.id, "POST", {
      fromUserId: item.fromUserId, toUserId: target.id, reason: reason.value, position: item.stepPosition || undefined,
    }, item.id, props.archive ? "ARCHIVE_REVISION" : "APPROVAL_REQUEST",
    props.archive ? "TAKE_OVER_CATALOG_DRAFT" : "REASSIGN_APPROVAL", password, item.rowVersion ?? undefined);
    inform(`${actionName}已完成，可在交接记录中核对。`);
    await load(scope.value, list.value?.page);
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
  }
}
onMounted(() => void load());
</script>

<template>
  <section class="handover">
    <header class="page-heading">
      <div>
        <h1>{{ archive ? "遗留草稿接管" : "通用审批改派" }}</h1>
        <p class="muted">{{ archive ? "仅接管已离职或停用人员的目录更正草稿，保留原创建人和更正内容。" : "可改派当前及后续未办节点，不改变流程模板、审批顺序和已办意见。" }}</p>
      </div>
      <a v-if="archive" href="#/personnel?tab=handover">在任档案员交接</a>
    </header>
    <nav class="module-tabs" aria-label="交接范围">
      <button :class="{active: scope === 'attention'}" :aria-pressed="scope === 'attention'" :disabled="busy" @click="load('attention')">{{ archive ? "遗留草稿" : "异常审批人" }}</button>
      <button v-if="!archive" :class="{active: scope === 'pending'}" :aria-pressed="scope === 'pending'" :disabled="busy" @click="load('pending')">全部未办节点</button>
      <button :class="{active: scope === 'history'}" :aria-pressed="scope === 'history'" :disabled="busy" @click="load('history')">交接记录</button>
    </nav>
    <p v-if="error" role="alert" class="form-error">{{ error }}</p>
    <section v-if="selected" class="panel editor">
      <header class="page-heading">
        <h2>{{ selected.title }} · {{ archive ? "更正草稿" : "第 " + selected.stepPosition + " 步" }}</h2>
        <button class="secondary" :disabled="busy" @click="load(scope, list?.page)">返回列表</button>
      </header>
      <p>原办理人　{{ selected.fromName }}（{{ selected.fromNo }}）</p>
      <p class="muted">单据编号　{{ selected.id }}</p>
      <a v-if="archive && can('ARCHIVE.CATALOG_MANAGE')" :href="'#/catalog?changeId=' + selected.id" target="_blank" rel="noopener">核对更正草稿</a>
      <p class="muted">{{ archive ? "接手人须具有该部门的目录管理权，不继承原办理人角色。" : "申请人为 " + selected.applicant + "。接手人不能是申请人或本单已有审批人。" }}</p>
      <form class="tools" @submit.prevent="identify">
        <label>接手人工号<input v-model.trim="employeeNo" placeholder="请输入完整工号" maxlength="64" required :disabled="busy" @input="person = undefined" /></label>
        <button class="secondary" :disabled="busy || !employeeNo">核对人员</button>
      </form>
      <form @submit.prevent="transfer">
        <p v-if="person" role="status">接手人　<strong>{{ person.name }}（{{ person.employeeNo }}）</strong></p>
        <label>{{ actionName }}原因<textarea v-model.trim="reason" rows="3" maxlength="1000" :disabled="busy" required /></label>
        <button class="primary" :disabled="busy || !person || !reason">确认{{ actionName }}</button>
      </form>
    </section>
    <section v-else class="panel">
      <form class="tools" @submit.prevent="search">
        <label>原办理人<input v-model="keyword" placeholder="姓名或工号" type="search" maxlength="128" :disabled="busy" /></label>
        <button class="secondary" :disabled="busy">查询</button>
        <button v-if="userId" type="button" class="text-button" :disabled="busy" @click="search">已限定离职办理人员 · 解除筛选</button>
      </form>
      <p v-if="scope === 'attention' && !archive" class="muted">仅显示审批人已离职、已停用或待设密的未办节点。</p>
      <div v-if="list?.items.length" class="table-scroll">
        <table class="directory-table">
          <thead><tr><th>{{ archive ? "所属部门 / 草稿" : "流程 / 节点" }}</th><th>原办理人</th>
            <th>{{ scope === "history" ? "接手人" : "状态" }}</th><th>{{ scope === "history" ? "交接时间" : "创建时间" }}</th>
            <th>{{ scope === "history" ? "经办人 / 原因" : "操作" }}</th></tr></thead>
          <tbody><tr v-for="row in list.items" :key="row.eventId || row.id + '-' + row.stepPosition">
            <td><strong>{{ row.title }}</strong><span v-if="!archive"> · 第 {{ row.stepPosition }} 步</span>
              <small v-if="row.applicant">申请人　{{ row.applicant }}</small>
              <small :title="row.id">编号　{{ row.id.slice(0,8) }}</small>
              <a v-if="archive && can('ARCHIVE.CATALOG_MANAGE')" :href="'#/catalog?changeId=' + row.id" target="_blank" rel="noopener">查看更正记录</a></td>
            <td>{{ row.fromName }}<small>{{ row.fromNo }}</small></td>
            <td v-if="scope === 'history'">{{ row.toName }}<small>{{ row.toNo }}</small></td>
            <td v-else>{{ accountLabels[row.accountState || ""] }}<small v-if="!archive">{{ row.currentStep === row.stepPosition ? "当前节点" : "后续节点" }}</small></td>
            <td>{{ dateTime(row.createdAt) }}</td>
            <td v-if="scope === 'history'">{{ row.operatorName }}<small>{{ row.reason }}</small></td>
            <td v-else><button class="secondary" :disabled="busy" @click="choose(row)">{{ actionName }}</button></td>
          </tr></tbody>
        </table>
      </div>
      <EmptyState v-else-if="!busy && !error" icon="history" :title="scope === 'history' ? '暂无交接记录' : '暂无符合条件的待交接事项'" />
      <footer class="list-footer">
        <button class="secondary" :disabled="busy" @click="load(scope, list?.page)">{{ busy ? "正在读取…" : "刷新" }}</button>
        <div v-if="list" class="list-pagination">
          <span>共 {{ list.total }} 项 · 第 {{ list.page }} 页</span>
          <button class="secondary" :disabled="busy || list.page <= 1" @click="load(scope, list.page-1)">上一页</button>
          <button class="secondary" :disabled="busy || list.page * list.pageSize >= list.total" @click="load(scope, list.page+1)">下一页</button>
        </div>
      </footer>
    </section>
  </section>
</template>

<style scoped>
.handover { width: min(100%, 1280px); min-width: 0; margin: 0 auto; }
.handover .panel { padding: 20px; margin-top: 14px; min-width: 0; }
.handover h1, .handover h2 { margin: 0; }
.handover p { margin: 8px 0; line-height: 1.7; overflow-wrap: anywhere; }
.handover a { color: var(--brand); }
.handover .editor { max-width: 780px; }
.tools { display: flex; flex-wrap: wrap; align-items: end; gap: 10px; margin: 0 0 16px; }
.tools label { margin: 0; }
.handover label { display: grid; gap: 6px; min-width: 0; }
.handover input, .handover textarea { min-width: 0; width: 100%; }
.handover textarea { margin-bottom: 14px; }
.handover small { display: block; color: var(--text-secondary); margin: 4px 0; overflow-wrap: anywhere; max-width: 360px; white-space: normal; }
.handover table { min-width: 680px; }
.handover td { overflow-wrap: anywhere; max-width: 360px; }
@media (max-width: 580px) { .handover .panel { padding: 14px; } .tools label { flex: 1 1 180px; } }
</style>
