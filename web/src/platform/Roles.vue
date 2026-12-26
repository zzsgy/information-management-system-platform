<script setup lang="ts">
import { productionRoleScopes } from "./productionApi";
import { officeRoles } from "./office";
import Icon from "../preview/PlatformIcon.vue";
import { computed, inject, onMounted, ref } from "vue";
import RoleAssignment from "./RoleAssignment.vue";
import HolderList from "./HolderList.vue";
import { canDiagnoseDrive } from "./roleAccess";
import { availableModules, systemAdministrator } from "./roleAccess";
import {
  api,
  mutate,
  profile,
  query,
  can,
  type Page,
  type Role,
  type User,
} from "./api";
/** 入口由系统设置导航决定。人员授权与权限查询共用人员选择器，角色模板只读打开。 */
const routeParams = new URLSearchParams(location.hash.split("?")[1]);
const view = routeParams.get("view");
const personal = view === "assign" || view === "effective";
const selectedModule = ref("PLATFORM"),
  roles = ref<Role[]>([]),
  error = ref(""),
  loading = ref(false);
const askPassword =
    inject<(title: string) => Promise<string | null>>("askPassword")!,
  inform = inject<(message: string) => void>("inform")!;
const saving = ref(false);
const targetId = routeParams.get("userId");
const assigning = ref(view === "assign" && !targetId);
/** 仅按姓名、工号检索在用账号，详情使用后台即时结算的动作及其来源。 */
type Recipient = Pick<User, "id" | "name" | "employeeNo" | "departmentId">;
interface EffectivePermissions {
  user: Recipient & Pick<User, "passwordSetupRequired" | "itSharedAccount" | "status">;
  roles: Role[];
  actions: { code: string; name: string; sources: string[]; allowed: boolean; restriction: string | null }[];
  driveDelegations: { action: string; total: number }[];
}
/** 各项委托的目录数量只描述管理范围，不代表逐文件的实际权限。 */
const driveActions: Record<string, string> = {
  VIEW: "查看", DOWNLOAD: "下载", UPLOAD: "上传", EDIT: "编辑", DELETE: "删除", MOVE: "移动",
  RESTORE: "恢复", PURGE: "永久清理", FOLDER_MANAGE: "管理子目录", COLLABORATE: "管理在线协作",
};
const employeeQuery = ref("");
const employees = ref<Page<{ selector: Recipient }> | null>(null);
const effective = ref<EffectivePermissions | null>(null);
const actionQuery = ref("");
const resultFilter = ref("configured");
const moduleFilter = ref("");
/** 结果筛选项中的数量以当前模块和关键词匹配到的动作为准。 */
const matchedActions = computed(() => effective.value?.actions.filter(action =>
  (!moduleFilter.value || action.code.startsWith(moduleFilter.value + ".")) &&
  matches(action, actionQuery.value)) ?? []);
function outcome(action: EffectivePermissions["actions"][number]) {
  if (action.restriction) return "restricted";
  if (action.allowed) return "allowed";
  return action.sources.length ? "denied" : "missing";
}
const labels = { allowed: "已生效", restricted: "缺少前置权限", denied: "未生效", missing: "未分配" };
const effectiveActions = computed(() => matchedActions.value.filter(action =>
  resultFilter.value === "all" || (resultFilter.value === "configured" && action.sources.length > 0) || outcome(action) === resultFilter.value));

/** 同名员工由操作人按工号选择。仅一个匹配项时直接加载该员工。 */
async function searchEmployees(page = 1) {
  loading.value = true;
  error.value = "";
  employees.value = null;
  effective.value = null;
  try {
    employees.value = await api<Page<{ selector: Recipient }>>(`/admin/users?${query({
      purpose: "ACCOUNT_ADMIN", projection: "SELECTOR", keyword: employeeQuery.value.trim() || undefined,
      page, pageSize: 10,
    })}`);
    if (employees.value.total === 1) await inspectEmployee(employees.value.items[0].selector.id);
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    loading.value = false;
  }
}
/** 切换员工立即清除上一人的结果，避免把原人员的权限显示给新选择。 */
async function inspectEmployee(id: string) {
  loading.value = true;
  effective.value = null;
  error.value = "";
  actionQuery.value = "";
  moduleFilter.value = "";
  resultFilter.value = "configured";
  try {
    effective.value = await api<EffectivePermissions>(`/admin/users/${id}/effective-permissions`);
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    loading.value = false;
  }
}
/** 权限定义及允许/拒绝配置分别存放，避免把现有拒绝误读成允许。 */
interface Permission {
  id: string;
  code: string;
  name: string;
}
interface RoleDetail {
  role: Role;
  /** 保存时会失效原会话的在任账号数。 */
  holderCount: number;
  permissions: Permission[];
  assignments: { permissionId: string; effect: "ALLOW" | "DENY" }[];
}
const permissionDialog = ref<HTMLDialogElement | null>(null),
  editingRole = ref<Role | null>(null),
  permissions = ref<Permission[]>([]),
  effects = ref<Record<string, string>>({}),
  permissionError = ref("");
const inheritedActions = ref<Permission[]>([]);
/** 打开时保存原值，只有明确进入编辑模式且有差异时才提交。 */
const holderCount = ref(0);
const showHolders = ref(false);
const changeReason = ref("");
const editingTemplate = ref(false);
const originalEffects = ref<Record<string, string>>({});
const changedPermissions = computed(() => permissions.value.filter(item =>
  originalEffects.value[item.id] !== effects.value[item.id]));
const roleQuery = ref("");
const permissionQuery = ref("");
/** 列表只过滤显示内容，保存时仍使用本次打开的完整权限清单。 */
function matches(item: { name: string; code: string }, text: string) {
  return `${item.name} ${item.code}`.toLowerCase().includes(text.trim().toLowerCase());
}
const visibleRoles = computed(() => roles.value.filter(role => matches(role, roleQuery.value)));
const visiblePermissions = computed(() => permissions.value.filter(item => matches(item, permissionQuery.value)));
const canEditRole = computed(
  () =>
    editingRole.value &&
    !(
      editingRole.value.module === "PLATFORM" &&
      (["BUSINESS_ADMIN","IT_ADMIN"].includes(editingRole.value.code) || officeRoles.has(editingRole.value.code) || productionRoleScopes[editingRole.value.code])
    ) &&
    can(`${editingRole.value.module}.ROLES_MANAGE`) &&
    (systemAdministrator.value ||
      !profile.value?.roles.some((role) => role.id === editingRole.value?.id)),
);
/** 平台 IT 的固定管理权限单独展示。 */
async function inspectRole(role: Role) {
  showHolders.value = false;
  changeReason.value = "";
  editingTemplate.value = false;
  permissionError.value = "";
  editingRole.value = role;
  permissionQuery.value = "";
  effects.value = {};
  try {
    const detail = await api<RoleDetail>(`/admin/roles/${role.id}`);
    editingRole.value = detail.role;
    holderCount.value = detail.holderCount;
    permissions.value =
      can(`${role.module}.ROLES_MANAGE`) &&
      !(role.module === "PLATFORM" && (["IT_ADMIN","BUSINESS_ADMIN"].includes(role.code) || officeRoles.has(role.code) || productionRoleScopes[role.code]))
        ? (
            await api<Page<Permission>>(
              `/admin/permissions?${query({ module: role.module, pageSize: 100 })}`,
            )
          ).items
        : detail.permissions;
    if (canEditRole.value) permissions.value = permissions.value.filter(item =>
      !["PLATFORM.ROLES_MANAGE","PLATFORM.SECURITY_MANAGE"].includes(item.code) && !productionRoleScopes[item.code.replace(/^PLATFORM\./, "")] && !officeRoles.has(item.code.replace(/^PLATFORM\./, "")));
    const domain = role.dutyPermissions;
    inheritedActions.value = domain ? detail.permissions.filter(item => !domain.includes(item.code)) : [];
    if (domain) permissions.value = permissions.value.filter(item => domain.includes(item.code));
    for (const assignment of detail.assignments)
      effects.value[assignment.permissionId] = assignment.effect;
    originalEffects.value = { ...effects.value };
    permissionDialog.value?.showModal();
  } catch (failure) {
    error.value = (failure as Error).message;
  }
}
/** 空配置表示不授予，明确拒绝保留 DENY 语义，不能通过勾选简化丢失安全含义。 */
async function savePermissions() {
  const role = editingRole.value;
  if (!role || !canEditRole.value || !editingTemplate.value || !changedPermissions.value.length) return;
  saving.value = true;
  permissionError.value = "";
  try {
    const password = await askPassword(
      `确认调整「${role.name}」模板的 ${changedPermissions.value.length} 项权限。涉及 ${holderCount.value} 个在任账号，保存后需重新登录。`,
    );
    if (password === null) return;
    const body = {
      changeReason: changeReason.value.trim(),
      permissions: permissions.value
        .filter((permission) => effects.value[permission.id])
        .map((permission) => ({
          permissionId: permission.id,
          scopePolicy: { code: "COMPANY" },
          effect: effects.value[permission.id],
        })),
    };
    await mutate(
      `/admin/roles/${role.id}/permissions`,
      "PUT",
      body,
      role.id,
      "ROLE",
      "ROLE_PERMISSIONS",
      password,
      role.rowVersion,
    );
    permissionDialog.value?.close();
    inform("角色权限已更新");
    await load(selectedModule.value);
  } catch (failure) {
    permissionError.value = (failure as Error).message;
  } finally {
    saving.value = false;
  }
}
/** 分模块读取固定角色，不把三个业务域合成一个超级角色列表。 */
async function load(module: string) {
  if (selectedModule.value !== module) roleQuery.value = "";
  selectedModule.value = module;
  loading.value = true;
  error.value = "";
  try {
    roles.value = (
      await api<Page<Role>>(`/admin/roles?${query({ module, pageSize: 100 })}`)
    ).items;
  } catch (failure) {
    roles.value = [];
    error.value = (failure as Error).message;
  } finally {
    loading.value = false;
  }
}
/** 个人授权完成后重新读取该员工的实际结果，模板入口则保留原来的模块。 */
function reloadAfterAssignment(employeeId: string) {
  if (personal) {
    void inspectEmployee(employeeId);
    return;
  }
  void load(availableModules.value.some(module => module.code === selectedModule.value)
    ? selectedModule.value : availableModules.value[0]?.code ?? "PLATFORM");
}
/** 从档案开通指引进入时定位档案域；参数不能打开本人无权管理的模块。 */
onMounted(async () => {
  if (personal) {
    if (targetId) {
      await inspectEmployee(targetId);
      assigning.value = view === "assign" && effective.value?.user.status === "ACTIVE";
    }
    return;
  }
  const requested = routeParams.get("module");
  void load(
    availableModules.value.find((module) => module.code === requested)?.code ??
      availableModules.value[0]?.code ??
      "PLATFORM",
  );
});
</script>
<template>
  <section v-if="personal" class="page-heading">
    <div>
      <h1>{{ view === "assign" ? "人员授权" : "有效权限查询" }}</h1>
      <p>按姓名或工号查找在用账号，核对当前任职、动作来源与限制。分配角色只影响所选员工。</p>
    </div>
    <button class="primary" :disabled="loading || (!!effective && effective.user.status !== 'ACTIVE')" @click="assigning = true">{{ effective ? "调整此人角色" : "分配人员角色" }}</button>
  </section>
  <section v-if="personal" class="panel management-panel">
    <div class="role-directory">
      <form class="role-search" @submit.prevent="searchEmployees()">
        <label class="role-lookup">
          <Icon name="search" :size="16" />
          <input v-model="employeeQuery" type="search" aria-label="员工姓名或工号" placeholder="输入员工姓名或工号" :disabled="loading" />
        </label>
        <button class="secondary" :disabled="loading">查询员工</button>
        <span v-if="employees" class="muted">共 {{ employees.total }} 人</span>
        <button v-if="effective" type="button" class="text-button" @click="inspectEmployee(effective.user.id)">刷新权限</button>
      </form>
      <div v-if="employees && employees.total > 1" class="employee-results">
        <button v-for="{selector} in employees.items" :key="selector.id" type="button" class="secondary"
          :disabled="loading" :aria-pressed="selector.id === effective?.user.id" @click="inspectEmployee(selector.id)">
          {{ selector.name }} · {{ selector.employeeNo }}
        </button>
        <template v-if="employees.page > 1 || employees.hasNext">
          <button type="button" class="text-button" :disabled="loading || employees.page === 1" @click="searchEmployees(employees.page - 1)">上一页</button>
          <span>第 {{ employees.page }} 页</span>
          <button type="button" class="text-button" :disabled="loading || !employees.hasNext" @click="searchEmployees(employees.page + 1)">下一页</button>
        </template>
      </div>
      <p v-if="error" class="form-error" role="alert">{{ error }}</p>
      <p v-else-if="loading" class="muted" role="status">正在查询…</p>
      <div v-else-if="effective" class="effective-permissions">
        <h2>{{ effective.user.name }} · {{ effective.user.employeeNo }}{{ effective.user.itSharedAccount ? "（IT 通用账号）" : "" }}</h2>
        <div class="employee-results">
          <a class="text-button" :href="'#/grant-history?userId=' + effective.user.id">此人授权变更</a>
          <a v-if="canDiagnoseDrive && effective.user.status === 'ACTIVE'" class="text-button" :href="'#/diagnosis?userId=' + effective.user.id">诊断公盘权限</a>
        </div>
        <p v-if="effective.user.status !== 'ACTIVE'" class="info-note">账号已停用，当前无可用动作。</p>
        <p v-else-if="effective.user.passwordSetupRequired" class="info-note">该员工尚未完成首次设密。完成设密后，已分配的角色才可用于业务操作。</p>
        <template v-else>
          <div v-if="effective.roles.length" class="employee-results">
            <span v-for="role in effective.roles" :key="role.id" class="role-chip">{{ availableModules.find(item => item.code === role.module)?.name ?? role.module }} · {{ role.name }}</span>
          </div>
          <p v-else class="muted">该员工当前没有有效任职。</p>
          <p class="info-note">下表按当前登录规则计算。明确拒绝优先于普通角色允许，平台 IT 固定管理动作单独授予。文件、档案和审批流程还需核对部门、目录、个人授权及具体对象范围。</p>
          <div v-if="effective.driveDelegations.length" class="employee-results">
            <strong>公盘负责人委托</strong>
            <span v-for="scope in effective.driveDelegations" :key="scope.action">{{ driveActions[scope.action] ?? scope.action }} · {{ scope.total }} 个目录</span>
            <small class="muted">目录范围内的个人拒绝仍可能限制实际操作。</small>
          </div>
          <div v-if="effective.actions.length" class="role-search">
            <label class="role-lookup">
              <Icon name="search" :size="16" />
              <input v-model="actionQuery" type="search" aria-label="搜索有效权限" placeholder="按权限名称或编码查找" />
            </label>
            <select v-model="moduleFilter" aria-label="按权限模块筛选">
              <option value="">全部模块</option>
              <option value="PLATFORM">平台</option>
              <option value="DRIVE">公盘</option>
              <option value="ARCHIVE">档案</option>
            </select>
            <select v-model="resultFilter" aria-label="按权限结果筛选">
              <option value="configured">已配置（{{ matchedActions.filter(item => item.sources.length).length }}）</option>
              <option value="all">全部动作（{{ matchedActions.length }}）</option>
              <option v-for="(label, key) in labels" :key="key" :value="key">{{ label }}（{{ matchedActions.filter(item => outcome(item) === key).length }}）</option>
            </select>
          </div>
          <div v-if="effectiveActions.length" class="action-list">
            <div class="action-row action-header"><span>动作名称与编码</span><span>结果</span><span>权限来源</span></div>
            <div v-for="action in effectiveActions" :key="action.code" class="action-row">
              <span>{{ action.name }}<small class="muted">{{ action.code }}</small></span>
              <strong :class="{ denied: !action.allowed || action.restriction }">{{ labels[outcome(action)] }}</strong>
              <span>{{ action.sources.join("、") || "无授权来源" }}<small v-if="action.restriction">{{ action.restriction }}</small></span>
            </div>
          </div>
          <p v-else class="muted" role="status">{{ effective.actions.length ? "没有匹配的权限" : "当前没有已配置的身份动作。" }}</p>
        </template>
      </div>
      <p v-else-if="!employees?.total" class="empty-state" role="status">{{ employees ? "没有匹配的在用账号" : "查询员工后，可查看每项权限的来源及生效情况。" }}</p>
    </div>
  </section>
  <section v-if="!personal" class="page-heading">
    <div>
      <h1>角色权限模板</h1>
      <p>修改模板会影响所有持有该角色的员工。给单个员工授权，请使用「分配人员角色」。</p>
    </div>
    <button class="primary" @click="assigning = true">分配人员角色</button>
  </section>
  <section v-if="!personal" class="panel management-panel">
    <div class="section-tabs">
      <button
        v-for="module in availableModules"
        :key="module.code"
        :class="{ active: selectedModule === module.code }"
        :aria-pressed="selectedModule === module.code"
        @click="load(module.code)"
      >
        {{ module.name }}角色
      </button>
    </div>
    <div class="role-directory">
      <div class="role-search">
        <label class="role-lookup">
          <Icon name="search" :size="16" />
          <input v-model="roleQuery" type="search" aria-label="搜索角色" placeholder="搜索当前模块下的角色名称或编码" />
        </label>
        <button v-if="roleQuery" type="button" class="text-button" @click="roleQuery = ''">清除</button>
        <span v-if="!loading && !error" class="muted" role="status">显示 {{ visibleRoles.length }} / {{ roles.length }} 个角色</span>
      </div>
      <p v-if="error" class="form-error" role="alert">{{ error }}</p>
      <p v-else-if="loading" class="muted" role="status">正在读取角色…</p>
      <div v-else-if="visibleRoles.length" class="roles-grid">
        <article v-for="role in visibleRoles" :key="role.id" class="role-card">
          <h2>{{ role.name }}</h2>
          <small class="muted">{{ role.code }}</small>
          <span class="muted">权限版本 {{ role.permissionVersion }}</span>
          <button class="text-button role-inspect" type="button" :aria-label="'查看权限 · ' + role.name"
            @click="inspectRole(role)">查看权限 <Icon name="chevron" :size="14" /></button>
        </article>
      </div>
      <p v-else class="empty-state" role="status">
        {{ roleQuery ? "当前模块没有匹配的角色" : "当前模块暂无角色" }}
        <button v-if="roleQuery" type="button" class="text-button" @click="roleQuery = ''">查看全部角色</button>
      </p>
    </div>
    <footer class="list-footer">
      <button
        type="button"
        class="secondary list-refresh"
        :disabled="loading"
        @click="load(selectedModule)"
      >
        刷新列表
      </button>
      <div class="list-pagination">
        <span class="list-total">共 {{ roles.length }} 个角色</span>
      </div>
    </footer>
  </section>
  <RoleAssignment v-if="assigning" :employee="effective?.user" @close="assigning = false" @saved="reloadAfterAssignment" />
  <dialog
    ref="permissionDialog"
    aria-labelledby="role-permission-title"
    class="form-dialog flow-dialog"
  >
    <form class="flow-dialog-shell" @submit.prevent="savePermissions">
      <header class="flow-dialog-header">
        <span class="flow-dialog-icon"><Icon name="shield" :size="22" /></span>
        <h2 id="role-permission-title">{{ editingRole?.name }} · 权限配置</h2>
        <button
          class="icon-button"
          type="button"
          aria-label="关闭权限配置"
          @click="permissionDialog?.close()"
        >
          ×
        </button>
      </header>
      <div class="flow-dialog-body">
        <p class="template-impact">当前有 <strong>{{ holderCount }}</strong> 个在任账号使用此模板。<template v-if="canEditRole">修改后，这些账号需要重新登录。</template></p>
        <button v-if="holderCount" type="button" class="text-button" :aria-expanded="showHolders" @click="showHolders = !showHolders">{{ showHolders ? "收起人员名单" : "查看受影响人员" }}</button>
        <HolderList v-if="showHolders && editingRole" :role-id="editingRole.id" />
        <p
          v-if="
            editingRole?.module === 'PLATFORM' &&
            editingRole?.code === 'IT_ADMIN'
          "
          class="info-note"
        >
          IT
          管理员固定拥有以下系统管理权限。授予或撤销此资格，请在“分配人员角色”中调整。
        </p>
        <p v-else-if="editingRole?.code === 'BUSINESS_ADMIN'" class="info-note">在「分配人员角色」中为每位业务管理员选择负责的业务，各项职责分别配置权限。</p>
        <p v-else-if="editingRole && officeRoles.has(editingRole.code)" class="info-note">请在「分配人员角色」的「行政与党建」中按子项授权。</p>
        <p v-else-if="!canEditRole" class="info-note">
          当前角色仅供查看，您没有该模块的模板编辑权限。
        </p>
        <section class="flow-dialog-section">
          <h3>权限清单</h3>
          <div v-if="permissions.length" class="role-search">
            <label class="role-lookup">
              <Icon name="search" :size="16" />
              <input v-model="permissionQuery" type="search" aria-label="搜索权限"
                placeholder="按权限名称或编码查找" @keydown.enter.prevent />
            </label>
            <button v-if="permissionQuery" type="button" class="text-button" @click="permissionQuery = ''">清除</button>
            <span class="muted" role="status">显示 {{ visiblePermissions.length }} / {{ permissions.length }} 项</span>
          </div>
          <p v-if="!visiblePermissions.length" class="muted">{{ permissionQuery ? "没有匹配的权限" : "此角色没有单列的权限项" }}</p>
          <div class="permission-list">
            <label v-for="permission in visiblePermissions" :key="permission.id"
              ><span
                >{{ permission.name }}<small>{{ permission.code }}</small></span
              ><select
                v-model="effects[permission.id]"
                :disabled="!editingTemplate || saving"
                :aria-label="permission.name"
              >
                <option :value="undefined">未授予</option>
                <option value="ALLOW">允许</option>
                <option value="DENY">明确拒绝</option>
              </select></label
            >
          </div>
        </section>
        <p v-if="inheritedActions.length" class="info-note">
          此角色另有历史配置，本次仅编辑上方专项职责。历史配置：
          {{ inheritedActions.map(item => item.name + (effects[item.id] === 'DENY' ? '（拒绝）' : '（允许）')).join('、') }}
        </p>
        <label v-if="editingTemplate">变更原因（选填）<input v-model="changeReason" maxlength="1000" :disabled="saving" /></label>
        <p v-if="permissionError" class="form-error" role="alert">
          {{ permissionError }}
        </p>
      </div>
      <footer class="flow-dialog-footer">
        <span v-if="editingTemplate" class="muted" role="status">已调整 {{ changedPermissions.length }} 项，涉及 {{ holderCount }} 个账号</span>
        <button
          class="secondary"
          type="button"
          @click="permissionDialog?.close()"
        >
          关闭</button>
        <button v-if="canEditRole && !editingTemplate" class="primary" type="button" @click="editingTemplate = true">编辑角色模板</button>
        <button v-if="editingTemplate" class="primary" :disabled="saving || !changedPermissions.length">
          保存权限
        </button>
      </footer>
    </form>
  </dialog>
</template>

<style scoped>
.role-directory { padding: 16px 20px; }
.employee-results { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-bottom: 16px; font-size: 13px; }
.role-chip, .employee-results button[aria-pressed="true"] { background: var(--brand-soft); color: var(--brand); }
.role-chip { border-radius: var(--radius-control); padding: 5px 10px; }
.effective-permissions { border-top: 1px solid var(--line); padding-top: 16px; overflow-wrap: anywhere; }
.effective-permissions h2 { margin: 0 0 12px; font-size: 17px; }
.effective-permissions .info-note { margin: 0 0 16px; }
.template-impact { margin: 0; font-size: 14px; }
.template-impact strong, .action-row strong { color: var(--brand); }
.action-row { display: grid; grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr); align-items: center; gap: 8px 24px; padding: 12px; font-size: 14px; border-bottom: 1px solid var(--line); }
.action-header { background: var(--surface-muted); color: var(--text-secondary); }
.action-row > :nth-child(2) { min-width: 4em; }
.action-row small { display: block; margin-top: 3px; }
.action-row .denied { color: var(--danger); }
.role-search { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 14px; margin-bottom: 14px; }
.role-search select { width: auto; min-width: 130px; max-width: 100%; }
.role-search .muted { font-size: 12px; }
.role-lookup { position: relative; display: block; margin: 0; flex: 0 1 345px; min-width: 0; }
.role-lookup svg { position: absolute; left: 10px; top: calc(50% - 8px); color: var(--text-secondary); pointer-events: none; }
.role-lookup input { padding-left: 34px; width: 100%; min-width: 0; font-size: 13px; }
.roles-grid { grid-template-columns: repeat(auto-fit, minmax(min(100%, 360px), 1fr)); gap: 10px 14px; }
.role-card {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  grid-template-areas: "name version" "code action";
  gap: 4px 12px;
  padding: 13px 16px;
  align-items: center;
  border-radius: 8px;
  overflow-wrap: anywhere;
}
.role-card:hover, .role-card:focus-within {
  border-color: color-mix(in srgb, var(--brand) 40%, var(--line));
  background: var(--surface-muted);
}
.role-card h2 { grid-area: name; font-size: 15px; line-height: 1.5; font-weight: 650; margin: 0; }
.role-card small { grid-area: code; font-size: 12px; }
.role-card span { grid-area: version; justify-self: end; font-size: 12px; }
.role-card .role-inspect {
  grid-area: action;
  justify-self: end;
  display: inline-flex;
  gap: 2px;
  align-items: center;
  font-size: 13px;
  padding: 6px 0 6px 8px;
  margin: 0;
}
.permission-list > label > span { min-width: 0; overflow-wrap: anywhere; }
.permission-list select { flex: none; }
@media (max-width: 560px) {
  .action-header { display: none; }
  .action-row { grid-template-columns: minmax(0, 1fr) auto; padding-inline: 0; }
  .action-row > :last-child { grid-column: 1 / -1; font-size: 13px; }
  .role-directory { padding: 14px; }
  .role-card { padding: 12px; }
  .role-lookup { flex: 1 1 100%; }
}
</style>
