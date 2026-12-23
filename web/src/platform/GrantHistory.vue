<script setup lang="ts">
import { onMounted, ref } from "vue";
import ConfirmedDateField from "../components/ConfirmedDateField.vue";
import { api, can, dateTime, query, type Page } from "./api";
import { portalParams } from "./portal";
import { recentDateRange } from "./listDates";

interface GrantEvent {
  module: string;
  requestId: string;
  resourceId: string;
  targetName: string | null;
  operatorName: string | null;
  operatorNumber: string | null;
  action: string;
  occurredAt: string;
  reason: string | null;
  changes?: { name: string; code: string; before: string | null; after: string | null }[];
}
const modules: Record<string,string> = { PLATFORM: "平台", DRIVE: "公盘", ARCHIVE: "档案" };
const params = portalParams();
const keyword = ref("");
const operator = ref("");
const action = ref("");
const domain = ref("");
const userId = params.get("userId") || undefined;
const requestId = params.get("requestId") || undefined;
const dateFrom = ref("");
const dateTo = ref("");
const result = ref<Page<GrantEvent>>();
const busy = ref(false);
const error = ref("");
let applied = {};

function label(value: string | null) {
  return value === "DENY" ? "拒绝" : value === "ALLOW" ? "允许" : value || "未分配";
}
function auditLink(item: GrantEvent) {
  const day = recentDateRange(7, new Date(item.occurredAt)).to;
  return "#/audit?" + query({ module: item.module, requestId: item.requestId, day });
}
async function load(page?: number) {
  if (page === undefined) applied = { userId, requestId, keyword: keyword.value.trim(), operator: operator.value.trim(),
    action: action.value, module: domain.value, dateFrom: dateFrom.value, dateTo: dateTo.value };
  busy.value = true;
  error.value = "";
  try {
    result.value = await api<Page<GrantEvent>>("/admin/grant-history?" + query({ ...applied, page }));
  } catch (failure) {
    result.value = undefined;
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
  }
}
onMounted(() => load());
</script>

<template>
  <section class="grant-history">
    <header class="page-heading">
      <div><h1>授权变更记录</h1><p>按模块查看人员任职和角色模板的变更。相同请求编号属于同一次操作。</p></div>
      <a v-if="userId || requestId" href="#/grant-history">查看全部记录</a>
    </header>
    <div class="panel">
      <form class="filters" @submit.prevent="load()">
        <label v-if="!userId">变更对象<input v-model="keyword" type="search" placeholder="员工、工号或角色" maxlength="200" /></label>
        <label>操作人<input v-model="operator" type="search" placeholder="姓名或工号" maxlength="200" /></label>
        <label>模块<select v-model="domain"><option value="">全部模块</option>
          <option v-for="(name, code) in modules" :key="code" :value="code">{{ name }}</option></select></label>
        <label v-if="!userId">变更类型<select v-model="action"><option value="">全部类型</option>
          <option value="ASSIGN_ROLES">人员授权</option><option value="ROLE_PERMISSIONS">角色模板</option></select></label>
        <label>开始日期<ConfirmedDateField type="date" v-model="dateFrom" /></label>
        <label>结束日期<ConfirmedDateField type="date" v-model="dateTo" /></label>
        <button class="primary" :disabled="busy">查询</button>
      </form>
      <p v-if="error" role="alert" class="form-error">{{ error }}</p>
      <p v-else-if="busy" role="status">正在查询…</p>
      <template v-else-if="result">
        <p v-if="!result.total" class="empty-state">没有匹配的授权变更</p>
        <details v-for="row in result.items" :key="row.requestId + row.module" :open="!!requestId">
          <summary>
            <span>{{ dateTime(row.occurredAt) }}</span>
            <strong>{{ row.targetName || "历史对象" }}</strong>
            <span>{{ modules[row.module] }} · {{ row.action === 'ASSIGN_ROLES' ? '人员授权' : '角色模板' }}</span>
            <span>操作人　{{ row.operatorName || row.operatorNumber || "系统" }}</span>
          </summary>
          <div class="change-detail">
            <p v-if="!row.changes">历史记录未保存调整前后的明细。</p>
            <p class="change" v-for="item in row.changes" :key="item.code + item.before">
              <span>{{ item.name }} <small>{{ item.code }}</small></span>
              <span>{{ label(item.before) }} → <b>{{ label(item.after) }}</b></span>
            </p>
            <p v-if="row.changes?.length === 0">配置内容没有变化</p>
            <p v-if="row.reason">变更原因　{{ row.reason }}</p>
            <p class="muted">请求编号　{{ row.requestId }}</p>
            <a v-if="can(row.module + '.AUDIT_READ')" :href="auditLink(row)">查看关联审计</a>
            <a v-if="row.action === 'ASSIGN_ROLES'" :href="'#/roles?view=effective&userId=' + row.resourceId">查看当前权限</a>
          </div>
        </details>
        <footer v-if="result.total">
          共 {{ result.total }} 条 · 第 {{ result.page }} 页
          <button class="secondary" :disabled="result.page === 1" @click="load(result.page - 1)">上一页</button>
          <button class="secondary" :disabled="!result.hasNext" @click="load(result.page + 1)">下一页</button>
        </footer>
      </template>
    </div>
  </section>
</template>
<style scoped>
.grant-history { width: min(100%,1400px); margin: 0 auto; min-width: 0; }
.panel { padding: 20px; }
.filters, footer { display: flex; flex-wrap: wrap; gap: 12px; align-items: end; margin-bottom: 18px; }
.filters label { display: grid; gap: 6px; min-width: 0; flex: 1 1 145px; margin: 0; }
.filters label:has(.confirmed-date-field) { flex-basis: 165px; }
.filters :is(input,select) { min-width: 0; width: 100%; }
details { border-top: 1px solid var(--line); overflow-wrap: anywhere; }
summary { padding: 16px 0; cursor: pointer; line-height: 1.8; }
summary span, summary strong { display: inline-block; min-width: min(205px,100%); margin-right: 8px; }
summary strong { min-width: min(300px,100%); }
.change-detail { background: var(--surface-muted); padding: 12px 18px; line-height: 1.7; }
.change-detail p { margin: 5px 0; }
.change { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 20px; }
.change > span:first-child { flex: 0 1 390px; }
.change b { color: var(--brand); }
small { color: var(--text-secondary); }
a { color: var(--brand); margin-right: 16px; }
footer { margin: 18px 0 0; justify-content: end; align-items: center; }
</style>
