<script setup lang="ts">
import { canAssignRoles, systemAdministrator } from "./roleAccess";
import { trackInteractions } from "./interaction";
import { officeNavigation, officeSections, officeTabs } from "./office";
import type { MeetingListView } from "./meeting";

import PasswordRecovery from "./PasswordRecovery.vue";
import AccountMenu from "./AccountMenu.vue";
import AccountProfileDialog from "./AccountProfileDialog.vue";
import MessageService from "./MessageService.vue";
import {
  computed,
  defineAsyncComponent,
  onMounted,
  nextTick,
  onUnmounted,
  provide,
  ref,
  watch,
} from "vue";
import Icon from "../preview/PlatformIcon.vue";
/** 公司提供的原始透明 LOGO 随平台打包，登录前也可同源加载。 */
import biolinkLogo from "./assets/biolink-logo.png";
/** 登录页固定深色品牌区使用公司提供的白色标识。 */
import biolinkLogoWhite from "./assets/biolink-logo-white.png";
import {
  api,
  can,
  login,
  profile,
  setProfile,
  type Profile,
  type PasswordPromptOptions,
} from "./api";
import Workspace from "./Workspace.vue";
import PortalSearch from "./PortalSearch.vue";
import AppearanceSettings from "./AppearanceSettings.vue";
import HomeQuoteSettings from "./HomeQuoteSettings.vue";
import { loadHomeQuotePreferences, saveHomeQuotePreferences, type HomeQuotePreferences } from "./homeQuotePreferences";
import WorkspaceSidebar from "./WorkspaceSidebar.vue";
import ServiceHealthNotice from "./ServiceHealthNotice.vue";
/** 生产岗位与经营大屏按需加载，共用当前登录会话。 */
const ProductionWorkspace = defineAsyncComponent(() => import("./ProductionWorkspace.vue"));
const ProductionDashboard = defineAsyncComponent(() => import("./ProductionDashboard.vue"));
/** 首页扩展页面仅在访问时加载，员工不下载全部内容管理表单。 */
const PortalAnnouncements = defineAsyncComponent(
  () => import("./PortalAnnouncements.vue"),
);
const PortalFeedback = defineAsyncComponent(
  () => import("./PortalFeedback.vue"),
);
const PortalAdmin = defineAsyncComponent(() => import("./PortalAdmin.vue"));
/** 社区和审核台分别按需加载，管理入口只向具有社区管理权限的人员展示。 */
const TechnicalLibrary = defineAsyncComponent(() => import("./TechnicalLibrary.vue"));
const CommunityForum = defineAsyncComponent(() => import("./CommunityHub.vue"));
const CommunityAdmin = defineAsyncComponent(() => import("./CommunityAdmin.vue"));
import PortalTasks from "./PortalTasks.vue";
/** 行政和党建分别按子项加载，导航和路由共用权限过滤结果。 */
const ExpenseDesk = defineAsyncComponent(() => import("./ExpenseDesk.vue"));
const VehicleDesk = defineAsyncComponent(() => import("./VehicleDesk.vue"));
const PartyBranch = defineAsyncComponent(() => import("./PartyBranch.vue"));
const PartyEvents = defineAsyncComponent(() => import("./PartyEvents.vue"));
const PartyDevelopment = defineAsyncComponent(() => import("./PartyDevelopment.vue"));
const PartyBriefs = defineAsyncComponent(() => import("./PartyBriefs.vue"));
/** 会议业务按需加载，统一待办保留会议与事项深链接。 */
const Meetings = defineAsyncComponent(() => import("./Meetings.vue"));
import AnnouncementPrompt from "./AnnouncementPrompt.vue";
import TodoReminderPopup from "./TodoReminderPopup.vue";
const PortalSearchResults = defineAsyncComponent(() => import("./PortalSearchResults.vue"));

/** 管理页面按访问需求加载，员工首页不下载全部管理代码。 */
/** 凭据核验和人员交接独立按需加载，入口权限分别判断。 */
const EvidenceDesk = defineAsyncComponent(() => import("./EvidenceDesk.vue"));
const Personnel = defineAsyncComponent(() => import("./Personnel.vue"));
/** 批量台账与扫描作业按权限独立加载，仅电脑端工作区。 */
const Imports = defineAsyncComponent(() => import("./Imports.vue"));
const Scanning = defineAsyncComponent(() => import("./Scanning.vue"));
const People = defineAsyncComponent(() => import("./People.vue"));
const Roles = defineAsyncComponent(() => import("./Roles.vue"));
const OperationsConsole = defineAsyncComponent(
  () => import("./OperationsConsole.vue"),
);
const Security = defineAsyncComponent(() => import("./Security.vue"));
const Audit = defineAsyncComponent(() => import("./Audit.vue"));
/** 公盘按需加载，仅电脑端布局，权限仍以每次API结果为准。 */
const Drive = defineAsyncComponent(() => import("./Drive.vue"));
/** 档案与流程按当前模块入口授权按需加载，公盘权限不开放这两个页面。 */
/** 目录维护按独立档案维护权加载，仅电脑端。 */
const Catalog = defineAsyncComponent(() => import("./Catalog.vue"));
const Archive = defineAsyncComponent(() => import("./Archive.vue"));
const ApprovalCenter = defineAsyncComponent(() => import("./ApprovalCenter.vue"));
const Workflow = defineAsyncComponent(() => import("./Workflow.vue"));
/** 管理配置按实际组织或档案配置能力加载，两类内容分别鉴权。 */
/** 投递运维只按档案配置权限开放，不能由平台或公盘角色推导。 */
const Operations = defineAsyncComponent(() => import("./Operations.vue"));
const Settings = defineAsyncComponent(() => import("./Settings.vue"));
/** 当前导航来自 hash，不携带认证凭据。 */
const route = ref(location.hash.slice(2) || "home");
const meetingListView = ref<MeetingListView>();
// 详情页会随路由重新挂载；离开会议模块后，下次从默认分类进入。
watch([() => profile.value?.user.id, () => route.value.split("?")[0]], ([user, section], [previousUser]) => {
  if (section !== "meetings" || user !== previousUser) meetingListView.value = undefined;
});
/** 窄屏使用原生侧栏抽屉，关闭后焦点返回导航按钮。 */
const navDialog = ref<HTMLDialogElement>();
const drive = ref<InstanceType<typeof Drive>>();
/** 批量导入入口可预选类型，导入页面再按实际权限过滤。 */
const initialImportType = computed(
  () => new URLSearchParams(route.value.split("?")[1]).get("type") ?? undefined,
);
/** 登录、首次设密与页面恢复状态分别管理。 */
const recoveryMode = ref(false);
const loading = ref(true),
  busy = ref(false),
  error = ref(""),
  notice = ref("");
const loginName = ref(""),
  password = ref(""),
  nextPassword = ref(""),
  confirmPassword = ref("");
/** 本人再验证对话框；关闭时清空密码并结束挂起调用。 */
const verificationDialog = ref<HTMLDialogElement | null>(null),
  verifyPassword = ref(""),
  verifyTitle = ref("");
const verifyOptions = ref<PasswordPromptOptions>({});
let verifyResolve: ((value: string | null) => void) | null = null;
/** 个人信息弹窗集中处理本人资料、手机号和改密。 */
const accountDialog = ref<InstanceType<typeof AccountProfileDialog> | null>(null);
/** 姓名菜单的主题和字体入口分别打开外观弹窗的对应页签。 */
const appearanceDialog = ref<InstanceType<typeof AppearanceSettings> | null>(null);
/** 设置弹窗和首页展示共用当前登录账号的服务端结果。 */
const quoteDialog = ref<InstanceType<typeof HomeQuoteSettings>>();
const quotePreferences = ref<HomeQuotePreferences | null>(null);
/** 每次读写均标记顺序，较早的请求不能覆盖刚保存的内容或下一位员工的设置。 */
let quoteRevision = 0;

/** 首次进入首页及每次打开设置都读取账号偏好。读取失败时不能用空清单覆盖已有数据。 */
async function readQuotePreferences(openDialog = false) {
  const revision = ++quoteRevision;
  try {
    const latest = await loadHomeQuotePreferences();
    if (revision !== quoteRevision) return;
    if (JSON.stringify(latest) !== JSON.stringify(quotePreferences.value)) quotePreferences.value = latest;
    if (openDialog) {
      await nextTick();
      await quoteDialog.value?.open();
    }
  } catch (failure) {
    if (openDialog && revision === quoteRevision) inform((failure as Error).message);
  }
}

/** 仅用本次账号会话中服务端已确认的偏好更新欢迎栏。 */
async function updateQuotePreferences(next: HomeQuotePreferences) {
  const revision = ++quoteRevision;
  const saved = await saveHomeQuotePreferences(next);
  if (revision === quoteRevision) quotePreferences.value = saved;
}
/** 当前有效导航，隐藏无权入口但不作为服务端授权依据。 */
const tabs = computed(() =>
  [
    { code: "home", name: "工作台", visible: true },
    { code: "announcements", name: "通知公告", visible: true },
    { code: "todos", name: "我的待办", visible: true },
    { code: "inbox", name: "我的消息", visible: true },
    { code: "feedback", name: "意见反馈", visible: true },
    { code: "technical-library", name: "技术文库", visible: true },
    { code: "community", name: "百林社区", visible: true },
    { code: "approvals", name: "审批中心", visible: true },
    { code: "approval-admin", name: "审批流程管理", visible: can("PLATFORM.APPROVAL_MANAGE_OWN") || can("PLATFORM.APPROVAL_MANAGE_ALL") },
    { code: "library-admin", name: "技术文库管理", visible: can("PLATFORM.LIBRARY_MANAGE") },
    { code: "community-admin", name: "社区管理", visible: can("PLATFORM.COMMUNITY_MANAGE") },
    {
      code: "portal-admin",
      name: "首页管理",
      visible:
        can("PLATFORM.ANNOUNCEMENTS_MANAGE") ||
        can("PLATFORM.SITES_MANAGE") ||
        can("PLATFORM.FEEDBACK_MANAGE"),
    },
    {
      code: "message-service",
      name: "消息服务",
      visible: can("PLATFORM.USERS_MANAGE"),
    },
    {
      code: "imports",
      name: "批量导入",
      visible:
        can("ARCHIVE.CATALOG_MANAGE") ||
        can("PLATFORM.USERS_MANAGE") ||
        can("PLATFORM.DEPARTMENTS_MANAGE"),
    },
    {
      code: "scanning",
      name: "扫描作业",
      visible:
        can("ARCHIVE.CATALOG_MANAGE") || can("PLATFORM.SCAN_DEVICES_MANAGE"),
    },
    { code: "drive", name: "企业公盘", visible: can("DRIVE.ACCESS") },
    { code: "archive", name: "档案管理", visible: true },
    { code: "production", name: "生产中心", visible: can("PLATFORM.PRODUCTION_VIEW") },
    { code: "production/dashboard", name: "生产经营大屏", visible: can("PLATFORM.PRODUCTION_VIEW") },
    { code: "production/admin", name: "生产批次管理", visible: can("PLATFORM.PRODUCTION_MANAGE") },
    ...officeTabs(can, systemAdministrator.value),
    {
      code: "catalog",
      name: "目录与保管",
      visible: can("ARCHIVE.CATALOG_MANAGE"),
    },
    {
      code: "evidence",
      name: "凭据补录",
      visible: can("PLATFORM.EVIDENCE_RECORD"),
    },
    {
      code: "personnel",
      name: "员工异动",
      visible: can("PLATFORM.USERS_MANAGE") || can("PLATFORM.PERSONNEL_TRANSFER") || can("ARCHIVE.CONFIG_MANAGE"),
    },
    {
      code: "workflow",
      name: "流程中心",
      visible: can("ARCHIVE.ACCESS") || can("PLATFORM.DEPARTMENTS_MANAGE"),
    },
    {
      code: "operations",
      name: "通知投递",
      visible:
        can("PLATFORM.OPERATIONS_MANAGE") || can("ARCHIVE.CONFIG_MANAGE"),
    },
    {
      code: "settings",
      name: "管理配置",
      visible: systemAdministrator.value && can("PLATFORM.DEPARTMENTS_MANAGE"),
    },
    {
      code: "people",
      name: "组织与人员",
      visible: can("PLATFORM.USERS_MANAGE"),
    },
    {
      code: "roles",
      name: "角色与权限",
      visible: canAssignRoles.value,
    },
    {
      code: "operations-console",
      name: "运维与保护",
      visible: can("PLATFORM.OPERATIONS_MANAGE"),
    },
    {
      code: "security",
      name: "安全管理",
      visible: can("PLATFORM.SECURITY_MANAGE"),
    },
    {
      code: "audit",
      name: "操作记录",
      visible: systemAdministrator.value,
    },
  ].filter((tab) => tab.visible),
);
/** 左侧管理导航排除员工业务与个人入口，模块权限仍由服务端执行。 */
const workspaceCodes = new Set([
  "home",
  "approvals",
  "community",
  "technical-library",
  "drive",
  "archive",
  "production",
  "production/dashboard",
  "meetings",
  "meeting-config",
  ...officeSections.map(item => item.code),
  "workflow",
  "announcements",
  "todos",
  "feedback",
  "inbox",
]);
const managementTabs = computed(() =>
  tabs.value.filter((t) => !workspaceCodes.has(t.code)),
);
/** 管理功能固定分组，只保留本人有权使用的页面，空分组不占导航空间。 */
const managementGroups = computed(() =>
  [
    { name: "组织与配置", codes: ["people", "roles", "settings", "personnel"] },
    {
      name: "业务管理",
      codes: [
        "portal-admin",
        "approval-admin",
        "community-admin",
        "library-admin",
        "production/admin",
        "catalog",
        "imports",
        "scanning",
        "evidence",
      ],
    },
    {
      name: "运行与审计",
      codes: [
        "operations-console",
        "security",
        "message-service",
        "operations",
        "audit",
      ],
    },
  ]
    .map((group) => ({
      name: group.name,
      items: group.codes.flatMap((code) =>
        managementTabs.value.filter((tab) => tab.code === code),
      ),
    }))
    .filter((group) => group.items.length),
);
const allowedRoute = computed(() => {
  const target = route.value.split("?")[0];
  const requested = target === "production-monitor" ? "production" : target;
  if (requested === "production" && can("PLATFORM.PRODUCTION_VIEW") && !can("PLATFORM.PRODUCTION_SUBMIT"))
    return "production/dashboard";
  if (requested === "search") {
    if (can("DRIVE.ACCESS") && can("ARCHIVE.ACCESS")) return "search";
    if (can("DRIVE.ACCESS")) return "drive";
    if (can("ARCHIVE.ACCESS")) return "archive";
    return "home";
  }
  // 管理员的会议模块入口仍进配置，带具体会议或事项的链接交由业务接口鉴权。
  if (requested === "meetings" && systemAdministrator.value) {
    const meetingParams = new URLSearchParams(route.value.split("?")[1]);
    return meetingParams.get("id") || meetingParams.get("item") ? "meetings" : "meeting-config";
  }
  if (
    requested === "physical" &&
    can("ARCHIVE.ACCESS") &&
    (can("ARCHIVE.PHYSICAL_BORROW") || can("ARCHIVE.PHYSICAL_MANAGE"))
  )
    return "workflow";
  if (requested === "employee-departure") return systemAdministrator.value && can("PLATFORM.USERS_MANAGE") ? "personnel" : "home";
  if (requested === "management" || requested === "system-settings")
    return managementGroups.value[0]?.items[0]?.code ?? "home";
  return tabs.value.some((tab) => tab.code === requested) ? requested : "home";
});
const inManagement = computed(() =>
  managementTabs.value.some((tab) => tab.code === allowedRoute.value),
);
/** 档案业务共用左侧导航；保留原路由以兼容待办、消息和历史收藏链接。 */
const archiveTabs = computed(() =>
  ["archive", "workflow"].flatMap((code) =>
    tabs.value
      .filter((tab) => tab.code === code)
      .map((tab) => ({
        ...tab,
        name: code === "archive" ? "档案查询" : tab.name,
      })),
  ),
);
const inArchive = computed(() =>
  archiveTabs.value.some((tab) => tab.code === allowedRoute.value),
);
watch(
  () => [profile.value?.user.passwordSetupRequired ? undefined : profile.value?.user.id, allowedRoute.value] as const,
  ([account, page], previous) => {
    if (account !== previous?.[0]) {
      quoteRevision++;
      quotePreferences.value = null;
    }
    if (account && page === "home" && !quotePreferences.value) {
      void readQuotePreferences();
    }
  },
  { immediate: true },
);
/** 行政沿用会议原链接。只有可见子项加入侧栏，无权的整组自动隐藏。 */
const officeGroups = computed(() => officeNavigation(tabs.value));
/** 会议详情可由待办直达，仍在行政导航内展示。 */
const currentOffice = computed(() => officeGroups.value.find(group =>
  group.items.some(item => item.code === allowedRoute.value) || (group.code === "administration" && allowedRoute.value === "meetings")));
/** 首页和业务页使用同一份具备访问权限的模块清单。 */
const workspaceApplications = computed(() => {
  const icons = {
    drive: "file",
    archive: "archive",
    production: "chart",
    administration: "briefcase",
    party: "flag",
    community: "message",
    "technical-library": "file",
    approvals: "check",
  };
  return Object.entries(icons).flatMap(([code, icon]) => {
    const group = officeGroups.value.find(item => item.code === code);
    if (group) return [{code, icon, name: group.name, entry: group.entry}];
    return tabs.value.filter(tab => tab.code === code).map(({name}) => ({code, name, icon}));
  });
});

const currentWorkspaceModule = computed(() => {
  if (allowedRoute.value === "production/dashboard") return "production";
  if (inManagement.value) return "management";
  if (inArchive.value) return "archive";
  return currentOffice.value?.code ?? allowedRoute.value;
});
const workspaceSubnav = computed(() =>
  currentWorkspaceModule.value === "management"
    ? managementGroups.value
    : currentWorkspaceModule.value === "archive"
      ? [{ name: "档案业务", items: archiveTabs.value }]
      : currentOffice.value ? [{ name: "", items: currentOffice.value.items }] : [],
);

/** 全局提示只使用已清洗的消息，不显示原始请求。 */
function inform(message: string) {
  notice.value = message;
  setTimeout(() => {
    notice.value = "";
  }, 5000);
}
/** 所有管理表单共用一次性再验证；取消不得继续写入。 */
async function askPassword(
  title: string,
  options: PasswordPromptOptions = {},
): Promise<string | null> {
  verifyTitle.value = title;
  verifyOptions.value = options;
  verifyPassword.value = "";
  verificationDialog.value?.showModal();
  return new Promise((resolve) => {
    verifyResolve = resolve;
  });
}
/** 关闭清除秘密及回调，避免后续弹窗误用上一次口令。 */
function finishVerification(accepted: boolean) {
  const value = accepted ? verifyPassword.value : null;
  verifyPassword.value = "";
  verificationDialog.value?.close();
  verifyResolve?.(value);
  verifyResolve = null;
}
provide("askPassword", askPassword);
provide("inform", inform);
/** 登录成功后回到本人工作台；不会显示静态模拟身份。 */
async function signIn() {
  busy.value = true;
  error.value = "";
  try {
    await login(loginName.value, password.value);
    if (!profile.value?.user.passwordSetupRequired) password.value = "";
    location.hash = "/home";
  } catch (failure) {
    error.value = (failure as Error).message;
    password.value = "";
  } finally {
    busy.value = false;
  }
}
/** 首次设密使用临时密码，完成后必须用新密码重新登录。 */
async function setupPassword() {
  if (nextPassword.value !== confirmPassword.value) {
    error.value = "两次输入的密码不一致";
    return;
  }
  busy.value = true;
  error.value = "";
  try {
    await api("/auth/initial-password", {
      method: "PUT",
      body: JSON.stringify({
        temporaryPassword: password.value,
        newPassword: nextPassword.value,
      }),
    });
    setProfile(null);
    password.value = "";
    nextPassword.value = "";
    confirmPassword.value = "";
    inform("密码已设置，请重新登录");
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
  }
}
/** 服务端退出成功后清空界面，失败时明确展示并保留重试入口。 */
async function signOut() {
  try {
    await api("/auth/logout", { method: "POST" });
    setProfile(null);
    password.value = "";
  } catch (failure) {
    inform((failure as Error).message);
  }
}
/** 路由变更只影响呈现，不修改会话或权限。 */
function onHash() {
  navDialog.value?.close();
  const legacy = new URLSearchParams(location.hash.split("?")[1]);
  if (location.hash.split("?")[0] === "#/community" && legacy.get("section") === "blogs") {
    legacy.delete("section");
    history.replaceState(history.state, "", "#/technical-library" + (legacy.size ? "?" + legacy : ""));
  }
  route.value = location.hash.slice(2) || "home";
  // 模块切换后从页首开始，避免长列表的滚动位置遮住下一页标题。
  void nextTick(() => window.scrollTo(0, 0));
}
/** 服务端撤权导致的失效会关闭所有敏感对话框。 */
function onExpired() {
  finishVerification(false);
  accountDialog.value?.close();
  inform("登录已失效，请重新登录");
}
let stopInteractions: (() => void) | undefined;
onMounted(async () => {
  // 首次设密会话只允许认证接口，上报业务操作会被误计为连续越权。
  stopInteractions = trackInteractions(() =>
    profile.value?.user.passwordSetupRequired
      ? ""
      : (profile.value?.csrfToken ?? ""),
  );
  onHash();
  window.addEventListener("hashchange", onHash);
  window.addEventListener("ims-session-expired", onExpired);
  try {
    setProfile(await api<Profile>("/auth/me", {}, false));
  } catch {
    setProfile(null);
  } finally {
    loading.value = false;
  }
});
onUnmounted(() => {
  stopInteractions?.();
  window.removeEventListener("hashchange", onHash);
  window.removeEventListener("ims-session-expired", onExpired);
});
</script>

<template>
  <div v-if="loading" class="p-loading" role="status">正在打开工作台…</div>
  <main
    v-else-if="!profile || profile.user.passwordSetupRequired"
    class="login-layout"
  >
    <section class="login-story">
      <a class="brand" href="#/home"
        ><img
          class="company-logo"
          :src="biolinkLogoWhite"
          alt="BIO-LINK 百林科"
          width="1229"
          height="375"
      /></a>
      <div class="login-statement">
        <h1>信息管理系统</h1>
        <p class="login-tagline"><span>赋能生物技术</span> <span>通达无限可能</span></p>
      </div>
      <small>企业工作平台</small>
    </section>
    <section class="login-form-panel">
      <div class="login-form-inner">
        <h2>
          {{
            profile?.user.passwordSetupRequired
              ? "设置你的密码"
              : recoveryMode
                ? "找回密码"
                : "欢迎回来"
          }}
        </h2>
        <p class="muted">
          {{
            profile?.user.passwordSetupRequired
              ? "初始密码与工号一致。新密码至少8位，同时包含英文字母和数字，且须与工号不同。"
              : recoveryMode
                ? "通过绑定的公司邮箱验证身份并设置新密码。"
                : "正常账号可用工号或中文全名登录。首次设密请使用工号。"
          }}
        </p>
        <PasswordRecovery
          v-if="!profile && recoveryMode"
          @back="recoveryMode = false"
          @completed="
            recoveryMode = false;
            inform('密码已设置，请使用新密码登录');
          "
        />
        <form v-else-if="!profile" @submit.prevent="signIn">
          <label
            >工号或姓名<input
              v-model="loginName"
              autocomplete="username"
              maxlength="128"
              placeholder="请输入工号或中文全名"
              required /></label
          ><label
            >登录密码<input
              v-model="password"
              type="password"
              autocomplete="current-password"
              maxlength="4096"
              placeholder="请输入密码"
              required
          /></label>
          <p v-if="error" class="form-error" role="alert">{{ error }}</p>
          <button class="primary full" :disabled="busy">
            {{ busy ? "正在登录…" : "登录工作台"
            }}<Icon name="arrow" :size="18" />
          </button>
          <button
            class="text-button"
            type="button"
            @click="
              recoveryMode = true;
              error = '';
              password = '';
            "
          >
            忘记密码？通过公司邮箱找回
          </button>
          <p class="login-help">首次使用请联系管理员开通账号。</p>
        </form>
        <form v-else @submit.prevent="setupPassword">
          <label
            >初始密码<input
              v-model="password"
              type="password"
              autocomplete="current-password"
              required /></label
          ><label
            >设置新密码<input
              v-model="nextPassword"
              type="password"
              autocomplete="new-password"
              minlength="8"
              pattern="(?=.*[A-Za-z])(?=.*[0-9]).{8,}"
              title="至少8位，同时包含英文字母和数字"
              maxlength="4096"
              required /></label
          ><label
            >再次输入新密码<input
              v-model="confirmPassword"
              type="password"
              autocomplete="new-password"
              minlength="8"
              pattern="(?=.*[A-Za-z])(?=.*[0-9]).{8,}"
              title="至少8位，同时包含英文字母和数字"
              required
          /></label>
          <p v-if="error" class="form-error" role="alert">{{ error }}</p>
          <button class="primary full" :disabled="busy">设置密码</button
          ><button class="text-button" type="button" @click="signOut">
            返回登录
          </button>
        </form>
      </div>
      <footer>公司内部使用 · 保护账号与资料安全</footer>
    </section>
  </main>
  <div
    v-else
    class="platform-shell"
    :class="{ 'workspace-home': allowedRoute === 'home', 'with-workspace-sidebar': allowedRoute !== 'production/dashboard', 'production-display': allowedRoute === 'production/dashboard' }"
  >
    <AnnouncementPrompt :key="profile.user.id" />
    <TodoReminderPopup :key="profile.user.id" />
    <header class="topbar">
      <div class="platform-brand-area">
        <button class="mobile-nav-trigger" type="button" aria-label="打开左侧导航" aria-haspopup="dialog" @click="navDialog?.showModal()"><Icon name="menu" :size="20" /></button>
      <a class="brand" href="#/home" aria-label="返回工作台首页"
        ><img
          class="company-logo"
          :src="biolinkLogo"
          alt="BIO-LINK 百林科"
          width="706"
          height="215"
        />
        <div class="brand-title">
          <strong>信息管理系统</strong><small>{{ inManagement ? "系统设置" : "企业工作平台" }}</small>
        </div></a
      >
      </div>
      <PortalSearch
        v-if="!inManagement && (can('DRIVE.ACCESS') || can('ARCHIVE.ACCESS'))"
        :key="profile.user.id"
        :route="route"
        @repeat-drive-search="drive?.searchFromPortal($event)"
      />
      <div class="account-actions">
        <div class="account-shortcuts">
          <a v-if="allowedRoute !== 'home'" class="workspace-back" href="#/home">
            <Icon name="home" :size="16" aria-hidden="true" />
            返回工作台
          </a>
          <a
            v-if="!inManagement" class="portal-account-link"
            href="#/inbox"
            :class="{ active: allowedRoute === 'inbox' }"
            :aria-current="allowedRoute === 'inbox' ? 'page' : undefined"
          ><Icon name="bell" :size="15" /><span>我的消息</span></a>
          <a
            v-if="!inManagement" class="portal-account-link"
            href="#/feedback"
            target="_blank"
            rel="noopener"
            :class="{ active: allowedRoute === 'feedback' }"
            :aria-current="allowedRoute === 'feedback' ? 'page' : undefined"
          ><Icon name="message" :size="15" /><span>意见反馈</span></a>
          <a v-if="managementGroups.length && !inManagement" class="portal-account-link" href="#/system-settings">
            <Icon name="settings" :size="16" /><span>系统设置</span>
          </a>
        </div>
        <div class="account-session">
          <AccountMenu
            :key="profile.user.id"
            :name="profile.user.name"
            :employee-no="profile.user.employeeNo"
            :email="profile.user.companyEmail"
            @profile="accountDialog?.open()"
            @appearance="appearanceDialog?.open($event)"
            @quote-settings="readQuotePreferences(true)"
            @sign-out="signOut"
          />
        </div>
      </div>
    </header>
    <AppearanceSettings ref="appearanceDialog" />
    <HomeQuoteSettings v-if="quotePreferences" :key="profile.user.id" ref="quoteDialog"
      :preferences="quotePreferences" :save-preferences="updateQuotePreferences" />
    <WorkspaceSidebar
      :applications="workspaceApplications"
      :active-module="currentWorkspaceModule"
      :active-route="allowedRoute"
      :groups="workspaceSubnav"
    />
    <dialog ref="navDialog" class="mobile-navigation" aria-label="系统导航" @click="($event.target as Element).closest('a') && navDialog?.close()">
      <button type="button" class="text-button mobile-nav-close" @click="navDialog?.close()">关闭导航</button>
      <WorkspaceSidebar :applications="workspaceApplications" :active-module="currentWorkspaceModule" :active-route="allowedRoute" :groups="workspaceSubnav"/>
    </dialog>
    <ServiceHealthNotice
      v-if="
        can('PLATFORM.OPERATIONS_MANAGE') &&
        allowedRoute !== 'operations-console' && allowedRoute !== 'production/dashboard'
      "
    />
    <main class="page-container">
      <!-- 工作台仅在当前登录会话内保留，其他模块仍按完整路由重新挂载。 -->
      <KeepAlive :key="profile.csrfToken">
        <Workspace
          v-if="allowedRoute === 'home'"
          :quote-preferences="quotePreferences"
        />
      </KeepAlive>
      <div
        v-if="allowedRoute !== 'home'"
        class="platform-page-content"
        :class="{ 'management-content': inManagement }"
        :key="route"
      >
        <ProductionDashboard v-if="allowedRoute === 'production/dashboard'" />
        <ProductionWorkspace v-else-if="allowedRoute === 'production' || allowedRoute === 'production/admin'"
          :mode="allowedRoute === 'production/admin' ? 'admin' : 'employee'" />
        <PortalSearchResults v-else-if="allowedRoute === 'search'" />
        <ExpenseDesk v-else-if="allowedRoute === 'expenses'" />
        <VehicleDesk v-else-if="allowedRoute === 'vehicles'" />
        <PartyEvents v-else-if="allowedRoute === 'party-events'" />
        <PartyBranch v-else-if="allowedRoute === 'party-branch'" />
        <PartyDevelopment v-else-if="allowedRoute === 'party-development' || allowedRoute === 'party-members'"
          :key="allowedRoute" :members="allowedRoute === 'party-members'" />
        <PartyBriefs :route="route" v-else-if="allowedRoute === 'party-briefs'" />
        <ApprovalCenter v-else-if="allowedRoute === 'approvals' || allowedRoute === 'approval-admin'" :management="allowedRoute === 'approval-admin'" />
        <TechnicalLibrary v-else-if="allowedRoute === 'technical-library'" :route="route" />
        <CommunityForum :route="route" v-else-if="allowedRoute === 'community'" />
        <CommunityAdmin v-else-if="allowedRoute === 'community-admin' || allowedRoute === 'library-admin'" :library="allowedRoute === 'library-admin'" />
        <PortalAnnouncements
          v-else-if="allowedRoute === 'announcements'"
        /><PortalFeedback v-else-if="allowedRoute === 'feedback'" /><PortalAdmin
          v-else-if="allowedRoute === 'portal-admin'"
        /><PortalTasks v-else-if="allowedRoute === 'todos'" /><PortalTasks
          v-else-if="allowedRoute === 'inbox'"
          inbox
        /><MessageService
          v-else-if="allowedRoute === 'message-service'"
        /><People v-else-if="allowedRoute === 'people'" /><Roles
          v-else-if="allowedRoute === 'roles'"
        /><Drive v-else-if="allowedRoute === 'drive'" ref="drive" /><Meetings
          v-else-if="
            allowedRoute === 'meetings' || allowedRoute === 'meeting-config'
          "
          :route="allowedRoute === 'meeting-config' ? 'meeting-config' : route"
          v-model:list-view="meetingListView"
        /><Catalog v-else-if="allowedRoute === 'catalog'" /><Imports
          v-else-if="allowedRoute === 'imports'"
          :initial-type="initialImportType"
        /><Scanning
          v-else-if="allowedRoute === 'scanning'"
        />
        <template v-else-if="allowedRoute === 'archive'">
          <Archive v-if="can('ARCHIVE.ACCESS')" />
          <section
            v-else
            class="panel archive-access-panel"
            aria-labelledby="archive-entry-title"
          >
            <div class="archive-entry-icon">
              <Icon name="archive" :size="30" />
            </div>
            <div class="page-heading">
              <div>
                <h1 id="archive-entry-title">档案管理</h1>
                <p>档案查询、受控阅读、借阅审批与纸质借还。</p>
              </div>
            </div>
            <h2>当前账号尚未配置档案角色</h2>
            <p v-if="can('ARCHIVE.INITIAL_ADMIN_ASSIGN')">
              当前还未配置档案管理员。请先建立档案负责人账号，再在角色与权限中指定首位档案超级管理员。
            </p>
            <p v-else>
              请联系档案管理员配置相应角色和使用范围，完成后重新登录即可进入。
            </p>
            <p class="muted">
              平台管理与档案权限分别配置；档案正文的查看、下载、打印按获批范围开放。
            </p>
            <div
              v-if="can('ARCHIVE.INITIAL_ADMIN_ASSIGN')"
              class="archive-entry-actions"
            >
              <a
                v-if="can('PLATFORM.USERS_MANAGE')"
                class="secondary"
                href="#/people"
                >组织与人员</a
              >
              <a class="primary" href="#/roles?module=ARCHIVE"
                >配置档案管理员</a
              >
            </div>
          </section> </template
        ><Workflow
          v-else-if="allowedRoute === 'workflow'"
          :key="route"
        /><Operations v-else-if="allowedRoute === 'operations'" /><EvidenceDesk
          v-else-if="allowedRoute === 'evidence'"
        /><Personnel v-else-if="allowedRoute === 'personnel'" :departure-allowed="systemAdministrator && can('PLATFORM.USERS_MANAGE')" :open-departure="route.split('?')[0] === 'employee-departure'" />
        <Settings
          v-else-if="allowedRoute === 'settings'"
        /><OperationsConsole
          v-else-if="allowedRoute === 'operations-console'"
        /><Security
          v-else-if="allowedRoute === 'security'"
          :show-audit-link="systemAdministrator"
        /><Audit v-else-if="allowedRoute === 'audit'" />
      </div>
    </main>
    <footer class="page-footer">
      <span>BIO-LINK · 百林科</span><span>企业工作平台</span>
    </footer>
  </div>
  <div v-if="notice" class="toast" role="status">{{ notice }}</div>
  <dialog
    ref="verificationDialog"
    aria-labelledby="identity-verification-title"
    class="form-dialog flow-dialog flow-dialog-compact"
    @cancel.prevent="finishVerification(false)"
  >
    <form class="flow-dialog-shell" @submit.prevent="finishVerification(true)">
      <header class="flow-dialog-header">
        <span class="flow-dialog-icon"><Icon name="lock" :size="22" /></span>
        <h2 id="identity-verification-title">
          {{ verifyOptions.heading || "验证本人身份" }}
        </h2>
        <button
          type="button"
          class="icon-button"
          aria-label="关闭身份验证"
          @click="finishVerification(false)"
        >
          ×
        </button>
      </header>
      <div class="flow-dialog-body">
        <p :class="verifyOptions.danger ? 'form-error' : 'muted'">
          {{ verifyTitle }}
        </p>
        <section class="flow-dialog-section">
          <h3>验证凭据</h3>
          <label
            >本人登录密码<input
              v-model="verifyPassword"
              type="password"
              autocomplete="current-password"
              required
              autofocus
          /></label>
        </section>
      </div>
      <footer class="flow-dialog-footer">
        <button
          type="button"
          class="secondary"
          @click="finishVerification(false)"
        >
          取消</button
        ><button :class="verifyOptions.danger ? 'secondary danger' : 'primary'">
          {{ verifyOptions.confirmLabel || "确认并继续" }}
        </button>
      </footer>
    </form>
  </dialog>
  <AccountProfileDialog v-if="profile && !profile.user.passwordSetupRequired" ref="accountDialog" />
</template>
