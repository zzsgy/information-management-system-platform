<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from "vue";
import Icon from "../preview/PlatformIcon.vue";
import { api, dateTime } from "./api";
import { systemAdministrator } from "./roleAccess";
defineProps<{ showHealthy?: boolean }>();
interface Health {
  warning: boolean;
  identities: { name: string; state: string; validUntil: string | null }[];
  office: { state: string; checkedAt: string | null };
  workCalendar?: { throughYear: number; needsUpdate: boolean };
  runtimeChecks?: {name: string; ready: boolean; message: string; errorCode?: string; requestId?: string}[];
}
const health = ref<Health | null>(null),
  error = ref("");
let timer: ReturnType<typeof setInterval> | undefined,
  alive = true;
const labels: Record<string, string> = {
  READY: "正常",
  EXPIRING: "30天内到期，请安排续期",
  EXPIRED: "授权已到期，功能已阻断",
  DISABLED: "已停用",
  NOT_CONFIGURED: "尚未配置",
  SCOPE_MISMATCH: "授权范围配置不完整",
  CHECKING: "正在检查",
  OFFICE_VERSION_MISMATCH: "服务版本不匹配",
};
/** 收起明细后仍显示异常服务和原因，正常项只在展开时列出。 */
const warningSummary = computed(() => {
  const state = health.value;
  if (!state?.warning) return "";
  const issues = state.identities
    .filter((item) => item.state !== "READY")
    .map((item) => `${item.name}${labels[item.state] || "未就绪"}`);
  if (state.workCalendar?.needsUpdate) issues.push("借阅工作日历待更新");
  if (!["READY", "DISABLED"].includes(state.office.state))
    issues.push(`Office ${labels[state.office.state] || "连接失败"}`);
  for (const check of state.runtimeChecks ?? [])
    if (!check.ready) issues.push(`${check.name}未就绪`);
  return issues.join(" · ");
});
async function load() {
  try {
    const result = await api<Health>(
      "/admin/operations/service-health",
      {},
      false,
    );
    if (alive) {
      health.value = result;
      error.value = "";
    }
  } catch (failure) {
    if (alive) error.value = "服务状态检查失败：" + (failure as Error).message;
  }
}
onMounted(() => {
  void load();
  timer = setInterval(load, 60000);
  window.addEventListener("ims-service-config-changed", load);
});
onUnmounted(() => {
  alive = false;
  clearInterval(timer);
  window.removeEventListener("ims-service-config-changed", load);
});
</script>
<template>
  <section
    v-if="error || health?.warning || showHealthy"
    class="service-health"
    :class="{ warning: error || health?.warning }"
    aria-label="关键服务状态"
  >
    <strong v-if="error" role="alert">{{ error }}</strong>
    <strong v-else-if="!health">正在检查关键服务</strong>
    <details v-if="health && !error" :open="showHealthy">
      <summary>
        <Icon :name="health.warning ? 'bell' : 'check'" :size="16" />
        <strong>{{ health.warning ? '关键服务需要维护' : '关键服务状态正常' }}</strong>
        <span v-if="!showHealthy" class="health-summary">{{ warningSummary }}</span>
        <span class="health-toggle">检查详情 <Icon name="down" :size="14" /></span>
      </summary>
      <p>服务可用性及授权有效期（到期前30天提醒）</p>
      <ul>
        <li v-if="health.workCalendar">借阅工作日历已覆盖至 {{ health.workCalendar.throughYear }} 年。<strong v-if="health.workCalendar.needsUpdate">请更新下一年度官方安排，避免跨年借期无法计算。</strong></li>
        <li v-for="item in health.identities" :key="item.name">
          {{ item.name }}：{{ labels[item.state] || "服务未就绪" }}；有效期至
          {{ item.validUntil ? dateTime(item.validUntil) : "未配置" }}
        </li>
        <li>
          Office连接：{{
            labels[health.office.state] || "连接失败，请检查后台服务"
          }}；最近检查
          {{
            health.office.checkedAt
              ? dateTime(health.office.checkedAt)
              : "尚未完成"
          }}
        </li>
        <li v-for="check in health.runtimeChecks" :key="check.name">{{ check.name }}：{{ check.message }}<span v-if="check.errorCode">（{{ check.errorCode }}）</span><span v-if="!check.ready && check.requestId">；检查请求编号：{{ check.requestId }}</span></li>
      </ul>
    </details>
    <a v-if="!showHealthy" :href="systemAdministrator ? '#/operations-console?view=services' : '#/operations-console'">
      {{ systemAdministrator ? "进入部署与服务" : "进入运行监控" }} <Icon name="arrow" :size="15" />
    </a>
  </section>
</template>
<style scoped>
.service-health {
  display: flex;
  align-items: baseline;
  gap: 8px 20px;
  margin: 14px var(--page-gutter) 0;
  padding: 9px 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-panel);
  background: var(--surface);
  color: var(--ink);
  font-size: 13px;
  line-height: 1.6;
  overflow-wrap: anywhere;
}
.service-health.warning {
  color: var(--warning);
  background: var(--warning-soft);
  border-color: color-mix(in srgb, var(--warning) 30%, var(--line));
}
.service-health a, .health-toggle {
  display: inline-flex;
  align-items: center;
  flex: none;
  gap: 4px;
  color: inherit;
  font-weight: 600;
}
.service-health a { margin-left: auto; text-underline-offset: 3px; }
.service-health a:hover, summary:hover .health-toggle { text-decoration: underline; }
details { flex: 1; min-width: 0; }
summary {
  list-style: none;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 3px 8px;
  cursor: pointer;
}
summary::-webkit-details-marker { display: none; }
summary:focus-visible { outline: 2px solid var(--brand); outline-offset: 3px; }
details[open] .health-toggle svg { transform: rotate(180deg); }
.health-summary { flex: 1 1 280px; color: var(--ink); }
.health-toggle { margin-left: auto; }
details > p { margin: 10px 0 4px; font-weight: 600; }
ul {
  margin: 4px 0 2px;
  padding-left: 20px;
  color: var(--ink);
  line-height: 1.8;
}
@media (max-width: 760px) {
  .service-health { flex-wrap: wrap; gap: 4px; padding: 8px 12px; }
  details { flex-basis: 100%; }
  .health-summary { order: 1; flex-basis: 100%; font-size: 12px; }
}
</style>
