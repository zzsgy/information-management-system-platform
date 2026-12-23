<script setup lang="ts">
import ConfirmedTimeChoice from "../components/ConfirmedTimeChoice.vue";
import { computed, inject, nextTick, onMounted, onUnmounted, ref } from "vue";
import { api, can, COLLECTION, dateTime, mutate, query } from "./api";
import { portalParams } from "./portal";
import { systemAdministrator } from "./roleAccess";
import ListFilters, { type ListFilterField } from "./ListFilters.vue";
import { recentWeekFilters } from "./listDates";
import ServiceHealthNotice from "./ServiceHealthNotice.vue";
import ServiceConfigurations from "./ServiceConfigurations.vue";
import DeploymentSettings from "./DeploymentSettings.vue";
// 运维权限可查备份记录，申请、恢复演练和调整计划分别核对动作权限。
const view = portalParams().get("view");
const servicesView = view === "services" && systemAdministrator.value;
const backupView = view === "backup";
const canBackup = can("PLATFORM.BACKUP_MANAGE");
const canVerify = can("PLATFORM.RESTORE_VERIFY");
const showRequest = !servicesView && (!backupView || canBackup || canVerify);
const requestTitle = backupView ? "备份与恢复申请" : "检查与维护申请";
const tasksTitle = backupView ? "任务与备份记录" : "运行记录";
const taskTabs = backupView
  ? { backups: "独立备份", runs: "维护任务" }
  : { runs: "维护任务", replicas: "副本状态", jobs: "业务处理任务" };
// 平台已用地址栏的 # 做路由。页内定位仅移动焦点，避免切出运维页、丢掉未提交的配置。
function goToSection(id: string) {
  const region = document.getElementById(id);
  region?.focus({ preventScroll: true });
  region?.scrollIntoView({ block: "start" });
}
const windowHours = Array.from({ length: 24 }, (_, hour) => ({
  value: String(hour),
  label: String(hour).padStart(2, "0") + ":00",
}));
/** 页面只接收技术状态与受控编号，不接收目录路径、存储键和档案名称。 */
interface Run {
  id: string;
  kind: string;
  state: string;
  reason: string;
  createdAt: string;
  finishedAt: string | null;
  checkedCount: number;
  failedCount: number;
  totalCount: number;
  errorCode: string | null;
  errorMessage?: string;
  requestId?: string;
  rowVersion: number;
  sourceBackupId: string | null;
  summary?: Record<string, unknown> & { timingsMs?: Record<string, number> };
}
interface Backup {
  id: string;
  verifiedAt: string;
  retainUntil: string;
  tableCount: number;
  objectCount: number;
  fileCount: number;
}
interface Plan {
  enabled: boolean;
  hourShanghai: number;
  retentionDays: number;
  rowVersion: number;
}
interface Overview {
  enabled: boolean;
  protection: { ready: boolean; mode: string; message?: string; errorCode?: string };
  maintenanceAgent?: {seen_at: string; state: string; error_code: string | null} | null;
  office: { enabled: boolean; state: string };
  storage: { objects: number; bytes: number; drive_staging_replica_bytes: number; oldest_file_wait_seconds: number | null };
  latestCheck: { summary: string; finished_at: string } | null;
  latestBackup: { verified_at: string } | null;
  backupPlan: Plan;
}
const summary = ref<Overview | null>(null),
  section = ref(backupView ? "backups" : "runs"),
  rows = ref<Record<string, unknown>[]>([]),
  page = ref(1),
  total = ref(0),
  listFilters = ref(recentWeekFilters(backupView ? "verified" : "created")),
  busy = ref(false),
  listError = ref(""),
  error = ref(""),
  planEdited = ref(false),
  kind = ref(backupView ? (canBackup ? "BACKUP" : "RESTORE_VERIFY") : "PROTECTION_CHECK"),
  reason = ref(""),
  controlReason = ref(""),
  sourceBackupId = ref(""),
  backups = ref<Backup[]>([]),
  detail = ref<Run | null>(null),
  plan = ref<Plan>({
    enabled: false,
    hourShanghai: 2,
    retentionDays: 30,
    rowVersion: 1,
  }),
  planReason = ref("");
// 任务列表可以跨类型查看，重试和取消与原任务申请使用相同权限。
const controlAction = computed(() => {
  const row = detail.value;
  if (!row || (row.kind === "BACKUP" && !canBackup) || (row.kind === "RESTORE_VERIFY" && !canVerify)) return;
  if (["FAILED", "MANUAL", "CANCELLED"].includes(row.state)) return "retry";
  if (["QUEUED", "WAITING_WINDOW"].includes(row.state)) return "cancel";
});
const askPassword =
  inject<(title: string) => Promise<string | null>>("askPassword")!;
const labels: Record<string, string> = {
  PROTECTION_CHECK: "保护检查",
  REPLICA_CHECK: "双副本核验",
  BACKUP: "独立备份",
  RESTORE_VERIFY: "隔离恢复",
  QUEUED: "已排队",
  WAITING_WINDOW: "等待停机窗口",
  RUNNING: "正在执行",
  SUCCEEDED: "任务完成",
  FAILED: "执行失败",
  MANUAL: "待人工核对",
  CANCELLED: "已取消",
  PASSED: "核验一致",
  PENDING: "待处理",
  UNKNOWN: "结果待核对",
};
const filterFields: Record<string, ListFilterField[]> = {
  runs: [
    { key: "number", label: "任务编号" },
    {
      key: "kind",
      label: "任务类型",
      options: {
        PROTECTION_CHECK: labels.PROTECTION_CHECK!,
        REPLICA_CHECK: labels.REPLICA_CHECK!,
        BACKUP: labels.BACKUP!,
        RESTORE_VERIFY: labels.RESTORE_VERIFY!,
      },
    },
    {
      key: "state",
      label: "任务状态",
      options: {
        QUEUED: labels.QUEUED!,
        WAITING_WINDOW: labels.WAITING_WINDOW!,
        RUNNING: labels.RUNNING!,
        SUCCEEDED: labels.SUCCEEDED!,
        FAILED: labels.FAILED!,
        MANUAL: labels.MANUAL!,
        CANCELLED: labels.CANCELLED!,
      },
    },
    { key: "created", label: "申请日期", type: "date" },
  ],
  backups: [
    { key: "number", label: "备份编号" },
    { key: "verified", label: "验证日期", type: "date" },
    { key: "retained", label: "保留截止日期", type: "date" },
  ],
  replicas: [
    { key: "number", label: "原件编号" },
    {
      key: "state",
      label: "副本核验",
      options: { PASSED: labels.PASSED!, FAILED: labels.FAILED! },
    },
    { key: "error", label: "异常码" },
    { key: "checked", label: "检查日期", type: "date" },
  ],
  jobs: [
    { key: "number", label: "任务编号" },
    {
      key: "module",
      label: "所属模块",
      options: { ARCHIVE: "档案", DRIVE: "公盘" },
    },
    {
      key: "kind",
      label: "处理类型",
      options: {
        ARCHIVE_EXPORT: "档案交付",
        ARCHIVE_PREVIEW: "档案预览",
        SCAN_FILE_CHECK: "扫描文件检测",
        PREVIEW_METADATA: "公盘预览",
        FILE_ASSEMBLY_CHECK: "文件组装与检测",
      },
    },
    {
      key: "state",
      label: "任务状态",
      options: {
        PENDING: labels.PENDING!,
        RUNNING: labels.RUNNING!,
        SUCCEEDED: labels.SUCCEEDED!,
        FAILED: labels.FAILED!,
        UNKNOWN: labels.UNKNOWN!,
        CANCELLED: labels.CANCELLED!,
      },
    },
    { key: "error", label: "异常码" },
  ],
};
const report = computed(() =>
  summary.value?.latestCheck
    ? (JSON.parse(summary.value.latestCheck.summary) as Record<string, unknown>)
    : null,
);
const modes: Record<string, string> = {
  NOT_CONFIGURED: "尚未选择保护方式",
  SINGLE: "单机双副本与独立备份",
  EXTERNAL: "外部主备保护",
  PROTECTION_NOT_READY: "保护未就绪",
  NORMAL: "正常保护",
  ARCHIVE_READ_ONLY: "档案只读",
  ALL_READ_ONLY: "全局只读",
  RECOVERY_LOCKED: "恢复锁定",
};
/** 完整备份的各阶段由执行器以毫秒计量；旧任务没有分段数据。 */
const timingLabels: Record<string,string> = {
  preparation: "准备与锁定", databaseDump: "数据库导出及摘要", objectVerification: "双份原件核验",
  recordVerification: "逐表核验", fileCopy: "复制文件", fileVerification: "文件清单核验",
  configuration: "配置与清单整理", total: "备份总耗时",
};
let generation = 0,
  alive = true,
  timer: ReturnType<typeof setInterval> | undefined;
/** 自动刷新只读状态，页面离开后停止；旧请求不能覆盖新的筛选结果。 */
async function load(background = false) {
  const current = ++generation;
  if (!background) busy.value = true;
  try {
    const detailId = detail.value?.id;
    const [overview, list, points, currentDetail] = await Promise.all([
      api<Overview>("/admin/operations", {}, !background),
      api<{ items: Record<string, unknown>[]; total: number }>(
        `/admin/operations/lists/${section.value}?${query({ page: page.value, ...listFilters.value })}`,
        {},
        !background,
      ),
      backupView && canVerify
        ? api<{ items: Backup[] }>("/admin/operations/lists/backups", {}, false)
        : null,
      detailId
        ? api<Run>(`/admin/operations/runs/${detailId}`, {}, false)
        : Promise.resolve(null),
    ]);
    if (!alive || current !== generation) return;
    summary.value = overview;
    rows.value = list.items;
    total.value = list.total;
    backups.value = points?.items ?? [];
    if (detail.value?.id === detailId && currentDetail)
      detail.value = currentDetail;
    if (!planEdited.value) plan.value = { ...overview.backupPlan };
    listError.value = "";
  } catch (e) {
    if (alive && current === generation) listError.value = (e as Error).message;
  } finally {
    if (current === generation) busy.value = false;
  }
}
function tab(value: string, currentDetail: Run | null = null) {
  // 各分类返回的字段不同，等待新数据时不能把旧记录套入另一张表。
  section.value = value;
  rows.value = [];
  total.value = 0;
  listFilters.value = recentWeekFilters(filterFields[value]?.find((field) => field.type === "date")?.key);
  page.value = 1;
  detail.value = currentDetail;
  controlReason.value = "";
  error.value = "";
  return load();
}
/** 维护请求须再验证，提交后显示真实排队状态，不将后台未执行的请求标成成功。 */
async function create() {
  const password = await askPassword(
    "确认申请" + (labels[kind.value] || kind.value),
  );
  if (!password) return;
  busy.value = true;
  error.value = "";
  try {
    const body: Record<string, unknown> = {
      kind: kind.value,
      reason: reason.value,
    };
    if (kind.value === "RESTORE_VERIFY")
      body.sourceBackupId = sourceBackupId.value;
    const created = await mutate<Run>(
      "/admin/operations/runs",
      "POST",
      body,
      COLLECTION,
      "MAINTENANCE_RUN",
      "CREATE_MAINTENANCE",
      password,
    );
    reason.value = "";
    await tab("runs", created);
    await nextTick();
    goToSection("ops-detail");
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
async function inspect(id: string) {
  try {
    error.value = "";
    detail.value = await api<Run>(`/admin/operations/runs/${id}`);
    controlReason.value = "";
    await nextTick();
    goToSection("ops-detail");
  } catch (e) {
    error.value = (e as Error).message;
  }
}
async function control(action: "retry" | "cancel") {
  if (!detail.value || !controlReason.value) return;
  const password = await askPassword(
    action === "retry" ? "重新申请维护任务" : "取消未执行任务",
  );
  if (!password) return;
  busy.value = true;
  error.value = "";
  try {
    const row = detail.value;
    detail.value = await mutate<Run>(
      `/admin/operations/runs/${row.id}/${action}`,
      "POST",
      { reason: controlReason.value },
      row.id,
      "MAINTENANCE_RUN",
      action === "retry" ? "RETRY_MAINTENANCE" : "CANCEL_MAINTENANCE",
      password,
      row.rowVersion,
    );
    controlReason.value = "";
    await load();
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
async function savePlan() {
  const password = await askPassword("保存独立备份计划");
  if (!password) return;
  busy.value = true;
  error.value = "";
  try {
    await mutate(
      "/admin/operations/backup-plan",
      "PUT",
      {
        enabled: plan.value.enabled,
        hourShanghai: plan.value.hourShanghai,
        retentionDays: plan.value.retentionDays,
        reason: planReason.value,
      },
      COLLECTION,
      "BACKUP_PLAN",
      "SAVE_BACKUP_PLAN",
      password,
      plan.value.rowVersion,
    );
    planEdited.value = false;
    planReason.value = "";
    await load();
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
function stateText(value: unknown) {
  return labels[String(value)] || String(value ?? "—");
}
onMounted(() => {
  if (servicesView) return;
  void load();
  timer = setInterval(() => {
    if (!busy.value) void load(true);
  }, 15000);
});
onUnmounted(() => {
  alive = false;
  clearInterval(timer);
});
</script>
<template>
  <header class="page-heading ops-heading">
    <div>
      <h1>{{ servicesView ? "部署与服务" : backupView ? "备份与恢复" : "运行监控" }}</h1>
      <p v-if="servicesView">维护部署参数与文件处理服务授权，保存后核对服务检查结果。</p>
      <p v-else-if="backupView">查看已验证的备份和维护任务。隔离恢复演练不会切换生产入口。</p>
      <p v-else>检查关键服务和原件保护状态，跟踪维护任务与业务处理进度。</p>
    </div>
  </header>
  <nav aria-label="运维快速定位" class="ops-locations">
    <template v-if="servicesView">
      <button type="button" @click="goToSection('ops-deployment')">部署配置</button>
      <button type="button" @click="goToSection('ops-services')">服务授权</button>
    </template>
    <template v-else>
      <button v-if="!backupView && summary" type="button" @click="goToSection('ops-status')">保护状态</button>
      <button v-if="showRequest" type="button" @click="goToSection('ops-request')">{{ requestTitle }}</button>
      <button type="button" @click="goToSection('ops-tasks')">{{ tasksTitle }}</button>
      <button v-if="backupView && canBackup && summary" type="button" @click="goToSection('ops-plan')">备份计划</button>
    </template>
  </nav>
  <ServiceHealthNotice v-if="!backupView" class="ops-health" show-healthy />
  <template v-if="servicesView">
    <DeploymentSettings id="ops-deployment" class="ops-destination" tabindex="-1" />
    <div id="ops-services" class="ops-destination" tabindex="-1" role="region" aria-label="服务授权">
      <ServiceConfigurations />
    </div>
  </template>
  <p v-if="error || listError" class="form-error" role="alert">{{ error || listError }}</p>
  <div v-if="!backupView && summary" id="ops-status" class="management-summary ops-cards ops-destination" tabindex="-1" role="region" aria-label="保护状态">
    <article class="panel">
      <span>当前保护</span
      ><strong>{{
        modes[summary.protection.mode] || summary.protection.mode
      }}</strong
      ><small>{{ summary.protection.ready ? "保护检查通过" : "保护尚未就绪" }} · {{ summary.protection.message || "写入权限以实时检查为准" }}</small>
    </article>
    <article class="panel">
      <span>原件与历史源</span><strong>{{ summary.storage.objects }} 份</strong
      ><small
        >{{ (summary.storage.bytes / 1048576).toFixed(1) }} MiB ·
        两份独立摘要核验 · 公盘待回收及在传分片（双份登记）{{ (summary.storage.drive_staging_replica_bytes / 1048576).toFixed(1) }} MiB</small
      ><small>文件任务最久等待 · {{ summary.storage.oldest_file_wait_seconds == null ? "无等待" :
        summary.storage.oldest_file_wait_seconds < 60 ? summary.storage.oldest_file_wait_seconds + " 秒" :
        Math.floor(summary.storage.oldest_file_wait_seconds / 60) + " 分钟" }}</small>
    </article>
    <article class="panel">
      <span>最近独立备份</span
      ><strong>{{
        summary.latestBackup
          ? dateTime(summary.latestBackup.verified_at)
          : "尚无验证记录"
      }}</strong
      ><small>副本同步不能代替独立备份</small>
    </article>
  </div>
  <section v-if="showRequest" id="ops-request" class="panel management-settings-panel ops-panel ops-destination" tabindex="-1" :aria-label="requestTitle">
    <div class="ops-section-heading">
      <h2>{{ requestTitle }}</h2>
      <span v-if="!summary?.enabled" class="chip">维护任务尚未启用</span>
      <span v-else class="chip">独立执行器：{{ summary.maintenanceAgent && Date.now() - new Date(summary.maintenanceAgent.seen_at).getTime() < 180000 && summary.maintenanceAgent.state === 'READY' ? '在线' : '离线或未就绪' }}</span>
    </div>
    <form class="toolbar" @submit.prevent="create">
      <label
        >任务类型<select v-model="kind">
          <option v-if="!backupView" value="PROTECTION_CHECK">保护检查</option>
          <option v-if="!backupView" value="REPLICA_CHECK">双副本核验</option>
          <option v-if="backupView && canBackup" value="BACKUP">
            独立备份
          </option>
          <option v-if="backupView && canVerify" value="RESTORE_VERIFY">
            隔离恢复演练
          </option>
        </select></label
      ><label v-if="kind === 'RESTORE_VERIFY'"
        >已验证备份<select v-model="sourceBackupId" required>
          <option value="">请选择</option>
          <option v-for="backup in backups" :key="backup.id" :value="backup.id">
            {{ dateTime(backup.verifiedAt) }} · {{ backup.id.slice(0, 8) }}
          </option>
        </select></label
      ><label class="ops-reason"
        >申请依据<input
          v-model.trim="reason"
          maxlength="1000"
          required
          :placeholder="backupView ? '填写备份或恢复授权依据' : '填写检查事由'" /></label
      ><button class="primary" :disabled="busy || !summary?.enabled">
        提交申请
      </button>
    </form>
    <p v-if="backupView && summary" class="ops-note">
      手工备份和恢复会排入维护窗口。执行器只在上海时间 {{ summary.backupPlan.hourShanghai }} 点起的一小时内停站，已开始的任务会执行到完成。错过窗口的每日备份不在工作时段补跑。
    </p>
    <div v-if="!backupView && report" class="ops-checks">
      <span
        >最近检查：{{
          report.health === "READY" ? "检查通过" : "发现未就绪项"
        }}</span
      ><span
        >存储：{{
          report.storage === "ROOTS_VERIFIED" ? "目录配对正常" : "未就绪"
        }}</span
      ><span
        >Office：{{
          report.office === "VERIFIED" ? "版本核对通过" : "未就绪 / 未配置"
        }}</span
      ><span
        >扫描：{{
          report.scanner === "CLEAN" ? "探针通过" : "未就绪 / 未配置"
        }}</span
      ><span
        >PDF：{{
          report.pdf === "VERIFIED" ? "探针通过" : "未就绪 / 未配置"
        }}</span
      >
    </div>
  </section>
  <section v-if="!servicesView" id="ops-tasks" class="panel management-panel ops-destination" tabindex="-1" :aria-label="tasksTitle">
    <nav class="module-tabs panel-tabs" aria-label="运维分类">
      <button
        v-for="(name, key) in taskTabs"
        :key="key"
        :class="{ selected: section === key }"
        :aria-pressed="section === key"
        @click="tab(key)"
      >
        {{ name }}
      </button>
    </nav>
    <ListFilters
      :key="section"
      :fields="filterFields[section]!"
      :values="listFilters"
      :busy="busy"
      @apply="
        listFilters = $event;
        page = 1;
        load();
      "
    />
    <p v-if="listError && rows.length" class="form-error">刷新失败，下方保留上次读取的记录。</p>
    <div class="table-scroll ops-table" :aria-busy="busy">
      <table v-if="section === 'runs'">
        <thead>
          <tr>
            <th>任务编号</th>
            <th>类型</th>
            <th>状态</th>
            <th>已核验 / 总数</th>
            <th>异常数</th>
            <th>申请时间</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in rows" :key="String(row.id)">
            <td data-label="任务编号" :title="String(row.id)">{{ String(row.id).slice(0, 8) }}</td>
            <td data-label="类型">{{ stateText(row.kind) }}</td>
            <td data-label="状态">
              <span
                class="status-badge"
                :class="{
                  rejected: row.state === 'FAILED' || row.state === 'MANUAL',
                }"
                >{{ stateText(row.state) }}</span
              >
            </td>
            <td data-label="已核验 / 总数">{{ row.checkedCount }} / {{ row.totalCount }}</td>
            <td data-label="异常数">{{ row.failedCount }}</td>
            <td data-label="申请时间">{{ dateTime(String(row.createdAt)) }}</td>
            <td data-label="操作">
              <button class="secondary" @click="inspect(String(row.id))">
                查看详情
              </button>
            </td>
          </tr>
        </tbody>
      </table>
      <table v-else-if="section === 'backups'">
        <thead>
          <tr>
            <th>备份编号</th>
            <th>验证时间</th>
            <th>表数量</th>
            <th>原件数</th>
            <th>文件数</th>
            <th>至少保留至</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in rows" :key="String(row.id)">
            <td data-label="备份编号" :title="String(row.id)">{{ String(row.id).slice(0, 8) }}</td>
            <td data-label="验证时间">{{ dateTime(String(row.verifiedAt)) }}</td>
            <td data-label="表数量">{{ row.tableCount }}</td>
            <td data-label="原件数">{{ row.objectCount }}</td>
            <td data-label="文件数">{{ row.fileCount }}</td>
            <td data-label="至少保留至">{{ dateTime(String(row.retainUntil)) }}</td>
          </tr>
        </tbody>
      </table>
      <table v-else-if="section === 'replicas'">
        <thead>
          <tr>
            <th>原件编号</th>
            <th>副本核验</th>
            <th>最近检查</th>
            <th>字节数</th>
            <th>异常码</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in rows" :key="String(row.objectId)">
            <td data-label="原件编号" :title="String(row.objectId)">
              {{ String(row.objectId).slice(0, 8) }}
            </td>
            <td data-label="副本核验">{{ stateText(row.state) }}</td>
            <td data-label="最近检查">{{ dateTime(String(row.checkedAt)) }}</td>
            <td data-label="字节数">{{ row.byteSize }}</td>
            <td data-label="异常码">{{ row.errorMessage || row.errorCode || "—" }}<small v-if="row.errorMessage" class="muted">{{ row.errorCode }}</small></td>
          </tr>
        </tbody>
      </table>
      <table v-else>
        <thead>
          <tr>
            <th>任务编号</th>
            <th>所属模块</th>
            <th>处理类型</th>
            <th>状态</th>
            <th>尝试次数</th>
            <th>异常码</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in rows" :key="String(row.id)">
            <td data-label="任务编号" :title="String(row.id)">{{ String(row.id).slice(0, 8) }}</td>
            <td data-label="所属模块">{{ row.module }}</td>
            <td data-label="处理类型">{{ row.jobType }}</td>
            <td data-label="状态">{{ stateText(row.state) }}</td>
            <td data-label="尝试次数">{{ row.attemptCount }}</td>
            <td data-label="异常码">{{ row.errorMessage || row.errorCode || "—" }}<small v-if="row.errorMessage" class="muted">{{ row.errorCode }}</small></td>
          </tr>
        </tbody>
      </table>
    </div>
    <div v-if="!rows.length" class="empty-state">
      <p v-if="busy" role="status">正在读取记录…</p>
      <p v-else-if="listError" class="form-error">记录读取失败，请刷新列表。</p>
      <template v-else>
        <h3>当前没有匹配记录</h3>
        <p v-if="section === 'replicas'">检查执行后显示真实结果，未检测的副本不会显示为通过。</p>
        <p v-else>可调整上方的筛选条件后再查询。</p>
      </template>
    </div>
    <footer class="list-footer">
      <button
        type="button"
        class="secondary list-refresh"
        :disabled="busy"
        @click="load()"
      >
        刷新列表
      </button>
      <div class="list-pagination">
        <span>第 {{ page }} 页</span>
        <div>
          <button
            class="secondary"
            :disabled="busy || page <= 1"
            @click="
              page--;
              load();
            "
          >
            上一页</button
          ><button
            class="secondary"
            :disabled="busy || page * 20 >= total"
            @click="
              page++;
              load();
            "
          >
            下一页
          </button>
        </div>
        <span class="list-total">共 {{ total }} 条</span>
      </div>
    </footer>
    <p v-if="section === 'jobs'" class="ops-note inset">
      文件检测、预览和导出任务继续由原业务入口核对权限后重试，运维页面不能代替业务授权。
    </p>
  </section>
  <section v-if="detail" id="ops-detail" tabindex="-1" aria-label="维护任务详情"
    class="panel management-settings-panel ops-panel ops-destination">
    <div class="ops-section-heading">
      <h2>{{ labels[detail.kind] }} · {{ labels[detail.state] }}</h2>
      <button type="button" class="text-button" @click="goToSection('ops-tasks')">返回任务列表</button>
    </div>
    <p>任务编号：{{ detail.id }}</p>
    <p>申请依据：{{ detail.reason }}</p>
    <p v-if="detail.errorCode" class="form-error">{{ detail.errorMessage || "处理未完成，请核查任务日志" }}（错误码：{{ detail.errorCode }}）<br v-if="detail.requestId" />{{ detail.requestId ? "请求编号：" + detail.requestId : "" }}</p>
    <p v-if="detail.kind === 'RESTORE_VERIFY' && detail.state === 'SUCCEEDED'">
      技术恢复核验通过，原入口未切换；请继续核对业务内容、附件对应和权限。
    </p>
    <p v-if="detail.summary?.timingsMs">
      <span v-for="(time,phase) in detail.summary.timingsMs" :key="phase">
        {{ timingLabels[phase] || phase }} {{ (time / 1000).toFixed(2) }} 秒　
      </span>
    </p>
    <p v-if="detail.summary">
      {{ detail.summary.recordDigestsMatched ? "逐表摘要一致。" : ""
      }}{{ detail.summary.fileDigestsMatched ? "文件摘要一致。" : ""
      }}{{
        detail.summary.health === "DEGRADED"
          ? "检查发现未就绪项，请按状态面板排查。"
          : ""
      }}
    </p>
    <div class="toolbar">
      <label v-if="controlAction" class="ops-reason"
        >后续处理依据<input
          v-model.trim="controlReason"
          maxlength="1000"
          placeholder="重试或取消时必填" /></label
      ><button
        v-if="controlAction === 'retry'"
        class="primary"
        :disabled="busy || !controlReason"
        @click="control('retry')"
      >
        新建重试任务</button
      ><button
        v-if="controlAction === 'cancel'"
        class="secondary"
        :disabled="busy || !controlReason"
        @click="control('cancel')"
      >
        取消排队</button
      ><button class="secondary" @click="detail = null">收起详情</button>
    </div>
  </section>
  <section v-if="backupView && canBackup && summary" id="ops-plan" class="panel management-settings-panel ops-panel ops-destination" tabindex="-1" aria-label="备份计划">
    <h2>每日独立备份计划</h2>
    <form class="toolbar" @input="planEdited = true" @submit.prevent="savePlan">
      <label
        >计划状态<select v-model="plan.enabled">
          <option :value="false">暂停</option>
          <option :value="true">每天排队</option>
        </select></label
      ><label
        >停机窗口开始小时（上海时间）<ConfirmedTimeChoice
          label="停机窗口开始小时（上海时间）" :model-value="String(plan.hourShanghai)" :options="windowHours"
          @update:model-value="plan.hourShanghai = Number($event); planEdited = true" /></label
      ><label
        >保留天数<input
          v-model.number="plan.retentionDays"
          type="number"
          min="1"
          max="3650"
          required /></label
      ><label class="ops-reason"
        >变更依据<input
          v-model.trim="planReason"
          required
          maxlength="1000" /></label
      ><button class="primary" :disabled="busy">保存计划</button>
    </form>
    <p class="ops-note">
      默认保留30天。调整只作用于新备份，已有备份不缩短期限；当前阶段不自动删除到期备份。
    </p>
  </section>
</template>
<style scoped>
.ops-heading.page-heading { margin-bottom: 10px; }
.ops-locations {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 8px;
  margin: 0 0 16px;
}
.ops-locations button {
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius-control);
  color: var(--ink);
  padding: 8px 12px;
  cursor: pointer;
  font: inherit;
  font-size: 13px;
}
.ops-locations button:hover, .ops-locations button:focus-visible {
  color: var(--brand);
  border-color: var(--brand);
}
.ops-health.service-health { margin: 0 0 18px; }
.ops-destination { scroll-margin-top: calc(var(--platform-header-height, 64px) + 14px); }
.ops-destination:focus-visible { outline: 2px solid var(--brand); outline-offset: 3px; }
.ops-table { container-type: inline-size; }
.ops-table table { white-space: normal; overflow-wrap: anywhere; font-variant-numeric: tabular-nums; }
.ops-table :is(th, td) { padding: 12px; }
.ops-table th, .ops-table td button { white-space: nowrap; }
.ops-destination { overflow-wrap: anywhere; }
@container (max-width: 760px) {
  .ops-table table, .ops-table tbody { display: block; min-width: 0; }
  .ops-table thead { display: none; }
  .ops-table tr {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(min(200px, 100%), 1fr));
    gap: 8px 16px;
    padding: 16px;
    border-top: 1px solid var(--line);
  }
  .ops-table td {
    display: flex;
    align-items: baseline;
    flex-wrap: wrap;
    min-width: 0;
    padding: 0;
    gap: 4px 12px;
    border: 0;
  }
  .ops-table td[data-label]::before {
    content: attr(data-label);
    color: var(--text-secondary);
    font-size: 12px;
    min-width: 76px;
  }
  .ops-table td[data-label="操作"]::before { display: none; }
  .ops-table td[data-label="操作"], .ops-table td[data-label="异常码"] { grid-column: 1 / -1; }
}
@media (max-width: 760px) {
  #ops-tasks :deep(.field-filters) {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(min(136px, 100%), 1fr));
    gap: 12px;
    padding: 16px;
  }
  #ops-tasks :deep(.field-filters > .list-filter-field) {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    gap: 4px;
    min-width: 0;
  }
  #ops-tasks :deep(.list-filter-field > :is(input,select,button)) { width: 100%; min-width: 0; height: 40px; }
  #ops-tasks :deep(.filter-buttons) { grid-column: 1 / -1; }
}
.ops-cards article {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.ops-cards strong {
  font-size: 22px;
  color: var(--ink);
}
.ops-cards span,
.ops-cards small,
.ops-note {
  color: var(--text-secondary);
}
.ops-section-heading {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.ops-panel h2 {
  margin: 0 0 22px;
}
.ops-panel .toolbar {
  padding: 0;
  flex-wrap: wrap;
}
/* 有字段标题的表单按输入框底边对齐，避免按钮对齐到整组标签的中线。 */
.ops-panel form.toolbar,
.management-panel > form.toolbar {
  align-items: flex-end;
}
.management-panel > form.toolbar > span {
  display: flex;
  align-items: center;
  min-height: 38px;
}
.ops-reason {
  flex: 1;
  min-width: 200px;
}
.ops-note {
  font-size: 13px;
  line-height: 1.8;
  margin-top: 16px;
}
.ops-checks {
  display: flex;
  gap: 20px;
  flex-wrap: wrap;
  padding-top: 16px;
  color: var(--ink);
  font-size: 13px;
}
.ops-panel input[type="number"] {
  width: 110px;
}
.ops-panel label {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
</style>
