<script setup lang="ts">
import { archiveSuperAdministrator, systemAdministrator } from "./roleAccess";
import { trackInteractions } from "./interaction";
import { platformNavigation } from "./platformNavigation";
import { sharedPollHash } from "./pollLink";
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
const ProductionHistory = defineAsyncComponent(() => import("./ProductionHistory.vue"));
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
const SettingsOverview = defineAsyncComponent(() => import("./SettingsOverview.vue"));
const GrantHistory = defineAsyncComponent(() => import("./GrantHistory.vue"));
const DriveDiagnosis = defineAsyncComponent(() => import("./DriveDiagnosis.vue"));
const PendingHandover = defineAsyncComponent(() => import("./PendingHandover.vue"));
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
/** 先询问在编的工艺，再按新地址卸载生产中心。 */
const productionWorkspace = ref<InstanceType<typeof ProductionWorkspace>>();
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
/** 菜单与受保护的页面共用同一授权清单，变更账号时一起刷新。 */
const navigation = computed(() => platformNavigation(
  route.value, can, systemAdministrator.value, !!profile.value?.user.itSharedAccount,
  archiveSuperAdministrator.value,
));
const allowedRoute = computed(() => navigation.value.page);
const currentWorkspaceModule = computed(() => navigation.value.module);
const sectionName = computed(() => currentWorkspaceModule.value === "management" ? "系统设置"
  : currentWorkspaceModule.value === "maintenance" ? "运维与审计" : "");
const maintenanceEntry = computed(() => navigation.value.maintenance[0]?.items[0]?.code);
const inManagement = computed(() => !!sectionName.value);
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
/** 员工通过投票直达链接登录时保留目标，首次设密后的再次登录也适用。其他登录仍回工作台。 */
async function signIn() {
  busy.value = true;
  error.value = "";
  try {
    await login(loginName.value, password.value);
    if (!profile.value?.user.passwordSetupRequired) password.value = "";
    location.hash = sharedPollHash(location.hash) ?? "/home";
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
    // 主动退出后不把当前投票留作下一位使用者的登录目标。
    if (sharedPollHash(location.hash)) location.hash = "/home";
    setProfile(null);
    password.value = "";
  } catch (failure) {
    inform((failure as Error).message);
  }
}
/** 路由变更只影响呈现，不修改会话或权限。 */
function onHash(event?: HashChangeEvent) {
  if (event && productionWorkspace.value?.canLeave() === false) {
    history.replaceState(history.state, "", event.oldURL);
    return;
  }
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
const productionDisplay = computed(() => allowedRoute.value === "production/dashboard");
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
    :class="{ 'workspace-home': allowedRoute === 'home', 'with-workspace-sidebar': !productionDisplay, 'production-display': productionDisplay }"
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
          <strong>信息管理系统</strong><small>{{ sectionName || "企业工作平台" }}</small>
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
          <a v-if="navigation.settings.length && currentWorkspaceModule !== 'management'" class="portal-account-link" href="#/system-settings">
            <Icon name="settings" :size="16" /><span>系统设置</span>
          </a>
          <a v-if="maintenanceEntry && currentWorkspaceModule !== 'maintenance'" class="portal-account-link" :href="'#/' + maintenanceEntry">
            <Icon name="shield" :size="16" /><span>运维与审计</span>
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
      :applications="navigation.applications"
      :active-module="currentWorkspaceModule"
      :active-route="navigation.active"
      :groups="navigation.groups" :section-name="sectionName"
    />
    <dialog ref="navDialog" class="mobile-navigation" aria-label="系统导航" @click="($event.target as Element).closest('a') && navDialog?.close()">
      <button type="button" class="text-button mobile-nav-close" @click="navDialog?.close()">关闭导航</button>
      <WorkspaceSidebar :applications="navigation.applications" :active-module="currentWorkspaceModule" :active-route="navigation.active" :groups="navigation.groups" :section-name="sectionName"/>
    </dialog>
    <ServiceHealthNotice
      v-if="
        can('PLATFORM.OPERATIONS_MANAGE') &&
        allowedRoute === 'home'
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
        <SettingsOverview v-if="allowedRoute === 'system-settings' || allowedRoute === 'duty-coverage'"
          :coverage="allowedRoute === 'duty-coverage'" :groups="navigation.settings"
          :destinations="[...navigation.settings, ...navigation.maintenance, ...navigation.applications.flatMap(item => item.groups)]" />
        <GrantHistory v-else-if="allowedRoute === 'grant-history'" />
        <DriveDiagnosis v-else-if="allowedRoute === 'diagnosis'" />
        <PendingHandover v-else-if="allowedRoute === 'approval-handover' || allowedRoute === 'draft-handover'"
          :archive="allowedRoute === 'draft-handover'" />
        <ProductionHistory v-else-if="allowedRoute === 'production/history'" />
        <ProductionDashboard v-else-if="productionDisplay" :open-alerts="route.split('?')[0] === 'production/leader'" />
        <ProductionWorkspace v-else-if="allowedRoute === 'production' || allowedRoute === 'production/admin'" ref="productionWorkspace"
          :mode="allowedRoute === 'production/admin' ? 'admin' : 'employee'" />
        <PortalSearchResults v-else-if="allowedRoute === 'search'" />
        <ExpenseDesk v-else-if="allowedRoute === 'expenses'" />
        <VehicleDesk v-else-if="allowedRoute === 'vehicles'" :key="route" />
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
          v-else-if="allowedRoute === 'portal-admin'" :tab="navigation.active.split('=')[1]!"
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
          :initial-type="initialImportType" :scope="currentWorkspaceModule === 'management' ? 'organization' : 'archive'"
        /><Scanning
          v-else-if="allowedRoute === 'scanning'" :device-settings="currentWorkspaceModule === 'management'"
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
              当前还未配置档案管理员。请先建立档案负责人账号，再在人员授权中指定首位档案超级管理员。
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
                >员工账号</a
              >
              <a class="primary" href="#/roles?view=assign&module=ARCHIVE"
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
