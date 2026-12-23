<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import Icon from "../preview/PlatformIcon.vue";
import { api, can, dateTime } from "./api";
import { canAssignRoles } from "./roleAccess";
import type { NavigationGroup } from "./platformNavigation";
import DutyCoverage from "./DutyCoverage.vue";

/** 以下入口已由平台导航按本人的动作筛选。 */
const props = defineProps<{ groups: NavigationGroup[]; destinations: NavigationGroup[]; coverage: boolean }>();
/** 常用任务只从已授权的入口中取，避免与侧栏重复罗列所有菜单。 */
const tasks: Record<string, string> = {
  people: "新增员工、更新资料、重置密码、停用账号",
  "meeting-config": "维护会议室和会议配置",
  personnel: "预览转岗影响，办理转岗或离职",
  settings: "指定部门负责人、分管领导和总经理",
  "roles?view=assign": "给一名员工分配或收回职责",
  "roles?view=effective": "核对生效动作、来源和拒绝记录",
  roles: "查看影响人数，调整一类角色的权限",
  diagnosis: "查询公盘文件和目录的访问权限",
  "grant-history": "核对授权对象和变更明细",
  "duty-coverage": "指定主办、备份人员，核对未完成的交接",
};
const search = ref("");
const shortcuts = computed(() => {
  const text = search.value.trim().toLowerCase();
  return (text ? props.destinations : props.groups).flatMap(group => group.items)
    .filter(item => item.code !== "system-settings" && (text
      ? (item.name + (tasks[item.code] ?? "")).toLowerCase().includes(text)
      : !showSummary.value || tasks[item.code]));
});
const showSummary = computed(() => canAssignRoles.value && can("PLATFORM.USERS_MANAGE") && can("PLATFORM.DEPARTMENTS_MANAGE"));
interface Overview {
  /** 已设密且在用的账号。 */ ready: number;
  /** 等待首次设密的账号。 */ pending: number;
  /** 管理员主动停用的账号。 */ disabled: number;
  /** 有效 IT 任职人数。 */ administrators: number;
  /** 启用的组织部门。 */ departments: number;
  /** 审批人失效或与申请人相同的当前节点。 */ attention: number;
  /** 最近五条成功的任职或模板变更。 */
  changes: { action: string; occurredAt: string; module: string; operatorName: string | null; requestId: string; targetName: string | null }[];
  /** 排除 IT 后具备相应动作的人数。 */
  duties: { id: string; code: string; name: string; holders: number; principal: string | null; alternate: string | null; principalId: string | null; alternateId: string | null }[];
}
const data = ref<Overview>();
const error = ref("");
const busy = ref(false);
const modules: Record<string,string> = { PLATFORM: "平台", ARCHIVE: "档案", DRIVE: "公盘" };
const metrics = [
  ["ready", "正常账号", "people?status=READY"], ["pending", "待设密", "people?status=PENDING"], ["disabled", "已停用", "people?status=DISABLED"],
  ["departments", "在用部门", "people?tab=departments&status=ACTIVE"], ["administrators", "IT 管理员", "duty-coverage?duty=IT_ADMIN"], ["attention", "档案审批需要改派", "workflow?tab=attention"],
] as const;
async function refresh() {
  busy.value = true;
  error.value = "";
  try {
    data.value = await api<Overview>("/admin/settings-overview");
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
  }
}
onMounted(() => { if (showSummary.value) void refresh(); });
</script>
<template>
  <section class="summary">
    <header class="page-heading">
      <div>
        <h1>{{ coverage ? "职责与交接" : "设置概览" }}</h1>
      </div>
      <button v-if="showSummary" class="secondary" :disabled="busy" @click="refresh">{{ busy ? "正在刷新…" : "刷新" }}</button>
    </header>
    <p v-if="error" role="alert" class="form-error">{{ error }}</p>
    <DutyCoverage v-if="coverage && data" :duties="data.duties" :attention="data.attention" @refresh="refresh" />
    <template v-if="!coverage">
    <div v-if="data" class="panel metrics">
      <a v-for="[key, label, destination] in metrics" :key="key" :href="'#/' + destination">
        <span>{{ label }} ↗</span><strong :class="{ warn: (key === 'pending' || key === 'attention') && data[key] }">{{ data[key] }}</strong>
      </a>
    </div>
    <section class="panel">
      <header><h2>{{ search.trim() ? "搜索结果" : "常用任务" }}</h2>
        <input type="search" v-model="search" aria-label="搜索管理功能" placeholder="搜索管理功能，如转岗、重置密码" />
      </header>
      <p v-if="!shortcuts.length" class="muted">没有找到可用的入口</p>
      <div class="links">
        <a v-for="item in shortcuts" :key="item.code" :href="'#/' + item.code">
          <span><strong>{{ item.name }}</strong><small v-if="tasks[item.code]">{{ tasks[item.code] }}</small></span>
          <Icon name="chevron" :size="14" />
        </a>
      </div>
    </section>
    <template v-if="data">
      <div class="review">
        <section class="panel">
          <header><h2>近期授权变更</h2><a href="#/grant-history">查看全部</a></header>
          <p class="muted" v-if="!data.changes.length">暂无授权变更记录</p>
          <div v-for="(item, i) in data.changes" :key="i" class="event">
            <a :href="'#/grant-history?requestId=' + item.requestId">{{ item.targetName || "历史对象" }} · {{ modules[item.module] }}{{ item.action === "ASSIGN_ROLES" ? "人员授权" : "角色模板修改" }}</a>
            <span>{{ item.operatorName || "系统" }}</span>
            <time :datetime="item.occurredAt">{{ dateTime(item.occurredAt) }}</time>
          </div>
        </section>
        <section class="panel">
          <header><h2>业务职责交接</h2><a href="#/duty-coverage">查看分工与交接</a></header>
          <p><a href="#/duty-coverage?duty=vacant">{{ data.duties.filter(d => !d.holders).length }} 项暂无非 IT 办理人</a> · {{ data.duties.filter(d => d.holders === 1).length }} 项仅 1 人</p>
          <details>
            <summary>查看全部 {{ data.duties.length }} 项职责</summary>
            <div v-for="item in data.duties" :key="item.code" class="event">
              <a :href="'#/duty-coverage?duty=' + item.code">{{ item.name }}</a>
              <strong :class="{ warn: !item.holders }">{{ item.holders }} 人</strong>
            </div>
          </details>
        </section>
      </div>
    </template>
    </template>
  </section>
</template>
<style scoped>
.summary { display: grid; gap: 18px; width: min(100%, 1360px); margin: 0 auto; }
.summary :is(h1, h2, .page-heading) { margin: 0; }
.summary h2 { font-size: 17px; line-height: 1.6; }
.summary .panel { min-width: 0; margin: 0; padding: 20px 24px; }
.summary .panel header, .links a, .event { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.summary .panel header { flex-wrap: wrap; }
.summary a { color: var(--brand); text-decoration: none; }
.summary a:hover { text-decoration: underline; }
.links, .metrics, .review { display: grid; gap: 18px; }
.links { grid-template-columns: repeat(3,minmax(0,1fr)); gap: 10px; margin-top: 14px; }
.links a { padding: 14px 16px; border-radius: 9px; background: var(--surface-muted); color: var(--ink); }
.links a:hover { color: var(--brand); text-decoration: none; box-shadow: inset 0 0 0 1px var(--brand); }
.links small { display: block; margin-top: 4px; font-size: 13px; color: var(--text-secondary); }
.metrics { grid-template-columns: repeat(6,minmax(0,1fr)); }
.metrics > a { display: grid; gap: 6px; color: var(--text-secondary); }
.summary input { width: min(100%,340px); }
.event a { overflow-wrap: anywhere; }
.metrics strong { font-size: 26px; font-variant-numeric: tabular-nums; color: var(--ink); }
.summary .warn { color: var(--brand); }
.review { grid-template-columns: repeat(2,minmax(0,1fr)); align-items: start; }
.summary .muted { line-height: 1.8; }
.event { padding: 11px 0; border-bottom: 1px solid var(--line); flex-wrap: wrap; font-size: 14px; }
.event:last-child { border-bottom: 0; }
.event time { font-size: 13px; color: var(--text-secondary); }
summary { color: var(--brand); cursor: pointer; line-height: 1.8; }
@media (max-width: 1100px) {
  .links { grid-template-columns: repeat(2,minmax(0,1fr)); }
  .metrics { grid-template-columns: repeat(3,minmax(0,1fr)); }
  .review { grid-template-columns: 1fr; }
}
@media (max-width: 580px) {
  .links { grid-template-columns: 1fr; }
  .metrics { grid-template-columns: repeat(2,minmax(0,1fr)); }
  .summary .panel { padding: 16px; }
}
</style>
