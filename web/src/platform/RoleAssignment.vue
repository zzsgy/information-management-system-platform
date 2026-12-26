<script setup lang="ts">
import { productionRoleScopes } from "./productionApi";
import { computed, inject, onMounted, ref } from "vue";
import { ElOption, ElSelect } from "element-plus";
import "element-plus/es/components/select/style/css";
import Icon from "../preview/PlatformIcon.vue";
import { api, mutate, query, can, profile, setProfile, type Page, type Role, type User, type Profile } from "./api";
import { officeRoles, officeSections } from "./office";
import { archiveSuperAdministrator, availableModules, systemAdministrator } from "./roleAccess";

type Recipient = Pick<User, "id" | "name" | "employeeNo" | "departmentId">;
const props = defineProps<{ employee?: Recipient }>();
const emit = defineEmits<{ close: []; saved: [employeeId: string] }>();
const askPassword = inject<(title: string) => Promise<string | null>>("askPassword")!;
const inform = inject<(message: string) => void>("inform")!;
const loading = ref(true);
/** 分配表单只显示已授权人员视图，列表不加载无关邮箱信息。 */
const dialog = ref<HTMLDialogElement | null>(null),
  selectedUserId = ref(""),
  users = ref<Recipient[]>([]),
  target = ref<Recipient | null>(null),
  selectedRoles = ref<string[]>([]),
  allRoles = ref<Role[]>([]),
  saving = ref(false),
  formError = ref("");
/** 分项职责单独排列，不在普通平台角色中重复勾选。 */
const standardRoles = computed(() => allRoles.value.filter(item =>
  !item.dutyPermissions && item.code !== 'BUSINESS_ADMIN' && !(item.module === 'PLATFORM' && officeRoles.has(item.code))));
/** 每个子项仅展示平台返回的有效任职。撤销一项时不清除其他模块角色。 */
const officeGrants = computed(() => officeSections.map(section => {
  const find = (level: string) => allRoles.value.find(role =>
    role.module === "PLATFORM" && role.code === section.permission + "_" + level);
  return { ...section, use: find("USE"), manage: find("MANAGE") };
}).filter(item => item.use && item.manage));
/** 使用和管理二选一，管理包含使用。 */
function changeOfficeRole(options: string[], selected: string) {
  selectedRoles.value = selectedRoles.value.filter(id => !options.includes(id));
  if (selected) selectedRoles.value.push(selected);
}
const businessRole = computed(() => allRoles.value.find(role => role.module === "PLATFORM" && role.code === "BUSINESS_ADMIN"));
const duties = computed(() => allRoles.value.filter(role => role.dutyPermissions));
/** 综合任职放在同一业务的末尾，方便在收窄权限时一起核对。 */
const dutyGroups = computed(() => {
  const groups = new Map<string, Role[]>([["百林社区", []], ["生产中心", []], ["审批中心", []], ["文库与人员", []]]);
  for (const role of duties.value) {
    const name = role.code.startsWith("COMMUNITY_") ? "百林社区" :
      role.code.startsWith("PRODUCTION_") ? "生产中心" :
      role.code.startsWith("APPROVAL_") ? "审批中心" : "文库与人员";
    groups.get(name)!.push(role);
  }
  return [...groups].filter(([, roles]) => roles.length).map(([name, roles]) => ({
    name, roles: roles.sort((a, b) => Number(isCombined(a)) - Number(isCombined(b)) || a.code.localeCompare(b.code)),
  }));
});
function isCombined(role: Role) {
  return role.code === "COMMUNITY_MANAGER" || role.code === "PRODUCTION_MANAGER";
}
const businessSelected = computed({
  get: () => !!businessRole.value && selectedRoles.value.includes(businessRole.value.id),
  set(checked: boolean) {
    if (!businessRole.value) return;
    if (checked) selectedRoles.value.push(businessRole.value.id);
    else selectedRoles.value = selectedRoles.value.filter(id => id !== businessRole.value?.id && !duties.value.some(role => role.id === id));
  },
});
const missingDuty = computed(() => businessSelected.value && !duties.value.some(role => selectedRoles.value.includes(role.id)));
const usersLoading = ref(false),
  usersPage = ref(1),
  moreUsers = ref(false);
let usersKeyword = "", usersRequest = 0;
/** 任职版本来自 UserRoles，选择视图不需要暴露完整账号管理字段。 */
const authVersion = ref(0);
/** 公盘只允许一个有效角色，选择新角色时替换旧值，不生成后端必然拒绝的组合。 */
const selectedDriveRole = computed({
  get: () =>
    selectedRoles.value.find((id) =>
      allRoles.value.some((role) => role.id === id && role.module === "DRIVE"),
    ) ?? "",
  set: (id: string) => {
    selectedRoles.value = selectedRoles.value.filter(
      (value) =>
        !allRoles.value.some(
          (role) => role.id === value && role.module === "DRIVE",
        ),
    );
    if (id) selectedRoles.value.push(id);
  },
});

const originalRoles = ref<string[]>([]);
const sharedAccount = ref(false);
/** 已在任档案员必须先移交未完事项，不能直接在授权页取消。 */
const archivistRole = computed(() => standardRoles.value.find(role =>
  role.module === "ARCHIVE" && role.code === "DEPARTMENT_ARCHIVIST" && originalRoles.value.includes(role.id)));
/** 未变的历史单项删除职责只做提示，新授或取消最后一项管理范围时阻止提交。 */
const approvalScope = computed(() => {
  const assigned = (ids: string[], code: string) => duties.value.some(role => role.code === code && ids.includes(role.id));
  const hasScope = (ids: string[]) => assigned(ids, "APPROVAL_OWN_MANAGER") || assigned(ids, "APPROVAL_ALL_MANAGER");
  if (!assigned(selectedRoles.value, "APPROVAL_DELETER") || hasScope(selectedRoles.value)) return "valid";
  return assigned(originalRoles.value, "APPROVAL_DELETER") && !hasScope(originalRoles.value) ? "legacy" : "missing";
});
const initialScopes = ref<string[]>([]);
const selectedScopes = ref<string[]>([]);
const scopeNames: Record<string,string> = {
  ENTRY: "中控建批", CORRECT: "锁定更正", IMPORT: "历史导入", LEADER: "领导预警",
};
const scopeOptions = computed(() => {
  const purposes = new Set(allRoles.value.filter(role => role.module === "PLATFORM" && selectedRoles.value.includes(role.id))
    .map(role => productionRoleScopes[role.code]));
  return Object.keys(scopeNames).filter(purpose => purposes.has(purpose));
});
const scopesToSave = computed(() => selectedScopes.value.filter(item => scopeOptions.value.includes(item.split(":")[0]!)));
const changes = computed(() => {
  const added: string[] = [], removed: string[] = [];
  for (const role of allRoles.value) {
    const before = originalRoles.value.includes(role.id);
    const after = selectedRoles.value.includes(role.id);
    if (before === after) continue;
    const domain = availableModules.value.find(item => item.code === role.module)!.name;
    (after ? added : removed).push(domain + " · " + role.name);
  }
  for (const item of new Set([...initialScopes.value, ...scopesToSave.value])) {
    const active = scopesToSave.value.includes(item);
    if (active === initialScopes.value.includes(item)) continue;
    const [purpose, workshop] = item.split(":");
    (active ? added : removed).push(scopeNames[purpose!] + " · " + workshop);
  }
  return { added, removed, changed: !!(added.length || removed.length) };
});

onMounted(async () => {
  dialog.value?.showModal();
  try {
    for (const module of availableModules.value) {
      const result = await api<Page<Role>>(`/admin/roles?${query({ module: module.code, pageSize: 100 })}`);
      allRoles.value.push(...result.items);
    }
    loading.value = false;
    if (props.employee) {
      selectedUserId.value = props.employee.id;
      await chooseUser();
    } else {
      await loadUsers();
    }
  } catch (failure) {
    formError.value = (failure as Error).message;
  }
});
/** 打开即加载人员下拉选项；继续使用最小选择视图和服务端分页。 */
async function loadUsers(keyword = "", append = false) {
  const request = ++usersRequest;
  usersKeyword = keyword.trim();
  usersLoading.value = true;
  formError.value = "";
  try {
    const full = can("PLATFORM.USERS_MANAGE");
    const purpose = full
      ? "ACCOUNT_ADMIN"
      : can("DRIVE.ROLES_MANAGE")
        ? "DRIVE_GRANT"
        : "ARCHIVE_GRANT";
    const result = await api<Page<{ selector: Recipient }>>(
      `/admin/users?${query({ keyword: usersKeyword || undefined, page: append ? usersPage.value + 1 : 1, pageSize: 100, status: "ACTIVE", purpose, projection: "SELECTOR" })}`,
    );
    if (request !== usersRequest) return;
    const options = result.items
      .map((item) => item.selector)
      .filter(
        (user) =>
          systemAdministrator.value || user.id !== profile.value?.user.id,
      );
    users.value = [...(append ? users.value : []), ...options].sort(
      (a, b) =>
        a.name.localeCompare(b.name, "zh-CN") ||
        a.employeeNo.localeCompare(b.employeeNo),
    );
    usersPage.value = result.page;
    moreUsers.value = result.hasNext;
  } catch (failure) {
    if (request === usersRequest) formError.value = (failure as Error).message;
  } finally {
    if (request === usersRequest) usersLoading.value = false;
  }
}
/** 选择员工后读取真实任职和授权版本，不沿用上一次表单内容。 */
async function chooseUser() {
  const user = props.employee ?? users.value.find((item) => item.id === selectedUserId.value);
  reason.value = "";
  target.value = null;
  selectedRoles.value = [];
  originalRoles.value = [];
  selectedScopes.value = [];
  initialScopes.value = [];
  sharedAccount.value = false;
  formError.value = "";
  if (!user) return;
  try {
    const result = await api<{ roles: Role[]; authVersion: number; itSharedAccount: boolean; productionScopes?: string[] }>(
      `/admin/users/${user.id}/roles`,
    );
    if (selectedUserId.value !== user.id) return;
    target.value = user;
    sharedAccount.value = result.itSharedAccount;
    initialScopes.value = result.productionScopes ?? [];
    selectedScopes.value = [...initialScopes.value];
    originalRoles.value = result.roles.map((role) => role.id);
    selectedRoles.value = [...originalRoles.value];
    authVersion.value = result.authVersion;
  } catch (failure) {
    if (selectedUserId.value !== user.id) return;
    formError.value = (failure as Error).message;
    target.value = null;
  }
}
const reason = ref("");
/** 直接提交角色选择；任职差异及交接要求由后端核对。 */
async function save() {
  const user = target.value;
  if (!user || missingDuty.value || approvalScope.value === "missing") return;
  saving.value = true;
  formError.value = "";
  try {
    const password = await askPassword(
      `确认调整 ${user.name} 的模块角色，原登录将立即失效。`,
    );
    if (password === null) return;
    const body = {
      reason: reason.value.trim(),
      ...(can("PLATFORM.ROLES_MANAGE") ? { productionScopes: scopesToSave.value } : {}),
      roles: selectedRoles.value.map((id) => {
        const role = allRoles.value.find((item) => item.id === id)!;
        return {
          roleId: id,
          ...(["DEPARTMENT_ARCHIVIST", "DEPARTMENT_MANAGER"].includes(role.code)
            ? { departmentId: user.departmentId }
            : {}),
        };
      }),
    };
    await mutate(
      `/admin/users/${user.id}/roles`,
      "PUT",
      body,
      user.id,
      "USER",
      "ASSIGN_ROLES",
      password,
      authVersion.value,
    );
    inform("角色配置已保存");
    try {
      setProfile(await api<Profile>("/auth/me", {}, false));
    } finally {
      emit("saved", user.id);
      dialog.value?.close();
    }
  } catch (failure) {
    formError.value = (failure as Error).message;
  } finally {
    saving.value = false;
  }
}
</script>

<template>
  <dialog
    ref="dialog"
    @close="emit('close')"
    aria-labelledby="role-assignment-title"
    class="form-dialog flow-dialog"
  >
    <form class="flow-dialog-shell" @submit.prevent="save">
      <header class="flow-dialog-header">
        <span class="flow-dialog-icon"><Icon name="people" :size="22" /></span>
        <h2 id="role-assignment-title">分配人员角色</h2>
        <button
          class="icon-button"
          type="button"
          aria-label="关闭角色分配"
          @click="dialog?.close()"
        >
          ×
        </button>
      </header>
      <div v-if="loading" class="flow-dialog-body">
        <p v-if="formError" class="form-error" role="alert">{{ formError }}</p>
        <p v-else role="status">正在读取可分配的角色…</p>
      </div>
      <div v-else class="flow-dialog-body">
        <section class="flow-dialog-section">
          <h3 v-if="!employee">选择员工</h3>
          <template v-if="!employee">
            <!-- 下拉面板在对话框内挂载，标签只关联输入框，避免选项点击再次唤起面板。 -->
            <div class="flow-inline-field">
              <label for="assignment-recipient">选择人员</label>
              <ElSelect
                id="assignment-recipient"
                v-model="selectedUserId"
                aria-label="选择人员"
                filterable
                remote
                :teleported="false"
                :remote-method="loadUsers"
                :loading="usersLoading"
                :disabled="saving"
                placeholder="输入姓名或工号搜索"
                loading-text="正在查找员工…"
                no-data-text="没有匹配的在职人员"
                @change="chooseUser"
              >
                <ElOption
                  v-for="user in users"
                  :key="user.id"
                  :value="user.id"
                  :label="`${user.name}（${user.employeeNo}）`"
                />
              </ElSelect>
            </div>
            <button
              v-if="moreUsers"
              type="button"
              class="text-button"
              :disabled="usersLoading"
              @click="loadUsers(usersKeyword, true)"
            >
              加载更多人员
            </button>
          </template>
          <p
            v-if="selectedUserId && !target && !formError"
            class="muted"
            role="status"
          >
            正在读取该员工的角色…
          </p>
          <div v-if="target" class="selected-person">
            <span>{{ sharedAccount ? "IT 通用账号" : "当前员工" }}</span>
            <strong>{{ target.name }}</strong>
            <span>{{ target.employeeNo }}</span>
          </div>
          <p v-if="sharedAccount" class="muted">IT 通用账号仅可分配平台成员、平台 IT 和公盘 IT 角色。其他业务请选用具名员工账号。</p>
          <p v-if="archivistRole" class="muted">
            该员工正在担任部门档案员，需先由档案超级管理员在「档案管理 → 档案交接」移交职责。
            <a v-if="archiveSuperAdministrator && can('ARCHIVE.CONFIG_MANAGE')" class="text-button" href="#/personnel?tab=handover">前往档案交接</a>
          </p>
        </section>
        <section class="flow-dialog-section">
          <h3>个人任职</h3>
          <p class="muted">仅调整当前员工的角色。保存后该员工需要重新登录，角色模板和其他员工的任职保持不变。</p>
          <fieldset
            v-for="module in availableModules.filter((item) =>
              allRoles.some((role) => role.module === item.code),
            )"
            :key="module.code"
            class="role-options"
            :disabled="!target || saving"
          >
            <legend>
              {{ module.name }}角色{{
                module.code === "DRIVE" ? "（单选）" : ""
              }}
            </legend>
            <label v-if="module.code === 'DRIVE'" class="checkbox-label"
              ><input
                v-model="selectedDriveRole"
                type="radio"
                name="drive-role"
                value=""
              />未分配公盘角色</label
            >
            <label
              v-for="role in standardRoles.filter(item => item.module === module.code)"
              :key="role.id"
              class="checkbox-label"
              ><input
                v-if="module.code === 'DRIVE'"
                v-model="selectedDriveRole"
                type="radio"
                name="drive-role"
                :disabled="sharedAccount && !role.sharedAccountAllowed"
                :value="role.id"
              /><input
                v-else
                v-model="selectedRoles"
                type="checkbox"
                :disabled="role.id === archivistRole?.id || (sharedAccount && !role.sharedAccountAllowed)"
                :value="role.id"
              />{{ role.name }}</label
            >
            <fieldset v-if="module.code === 'PLATFORM' && scopeOptions.length" class="role-options duty-options">
              <legend>生产车间范围</legend>
              <p class="muted">各项单独授权。未选择车间时，该项职责没有可办理的车间。</p>
              <template v-for="purpose in scopeOptions" :key="purpose">
                <strong>{{ scopeNames[purpose] }}</strong>
                <label v-for="shop in ['B33', 'B15']" :key="shop" class="checkbox-label">
                  <input type="checkbox" v-model="selectedScopes" :value="purpose + ':' + shop"
                    :aria-label="scopeNames[purpose] + ' ' + shop" />{{ shop }}
                </label>
              </template>
            </fieldset>
            <template v-if="module.code === 'PLATFORM' && businessRole">
              <label class="checkbox-label"><input type="checkbox" v-model="businessSelected" :disabled="sharedAccount" />业务管理员</label>
              <fieldset v-if="businessSelected" class="role-options duty-options" :disabled="sharedAccount">
                <legend>负责的业务（可多选）</legend>
                <p class="muted">只授予部分职责时，请取消对应的综合管理。保存后可在「有效权限查询」核对结果。</p>
                <template v-for="group in dutyGroups" :key="group.name">
                  <strong>{{ group.name }}</strong>
                  <label v-for="role in group.roles" :key="role.id" class="checkbox-label" :class="{ combined: isCombined(role) }">
                    <input v-model="selectedRoles" type="checkbox" :value="role.id" />
                    {{ role.name }}
                  </label>
                </template>
                <small v-if="missingDuty">请选择至少一项管理职责。</small>
                <small v-else-if="approvalScope === 'missing'" role="alert">授予审批流程删除职责时，请同时选择「管理本人」或「管理全部」。</small>
                <small v-else-if="approvalScope === 'legacy'" role="status">原有删除职责未配套管理范围，仍可保存其他变更。建议补选「管理本人」或「管理全部」。</small>
              </fieldset>
            </template>
            <fieldset v-if="module.code === 'PLATFORM' && officeGrants.length" class="office-grants" :disabled="sharedAccount">
              <legend>行政与党建 · 分项授权</legend>
              <small>管理包含该项的使用权限，各项互不影响。</small>
              <label v-for="item in officeGrants" :key="item.code">
                {{ item.name }}
                <select :value="selectedRoles.includes(item.manage!.id) ? item.manage!.id : selectedRoles.includes(item.use!.id) ? item.use!.id : ''"
                  @change="changeOfficeRole([item.use!.id, item.manage!.id], ($event.target as HTMLSelectElement).value)">
                  <option value="">未授权</option>
                  <option :value="item.use!.id">使用</option>
                  <option :value="item.manage!.id">管理</option>
                </select>
              </label>
            </fieldset>
          </fieldset>
        </section>
        <label v-if="target && changes.changed">变更原因（选填）<input v-model="reason" maxlength="1000" :disabled="saving" placeholder="填写岗位调整、授权依据等信息" /></label>
        <p v-if="formError" class="form-error" role="alert">{{ formError }}</p>
      </div>
      <footer class="flow-dialog-footer">
        <div v-if="target" class="assignment-summary" role="status">
          <span v-if="!changes.changed" class="muted">角色未变更</span>
          <span v-if="changes.added.length">将新增 {{ changes.added.join("、") }}</span>
          <span v-if="changes.removed.length" class="removing">将移除 {{ changes.removed.join("、") }}</span>
        </div>
        <button type="button" class="secondary" @click="dialog?.close()">
          取消</button
        ><button class="primary" :disabled="saving || !target || missingDuty || approvalScope === 'missing' || !changes.changed">保存角色</button>
      </footer>
    </form>
  </dialog>
</template>

<style scoped>
.flow-dialog { --flow-dialog-width: 796px; }
.flow-dialog-body { gap: 14px; padding-block: 16px; }
.flow-dialog-section { gap: 8px; }
.flow-dialog-section + .flow-dialog-section { padding-top: 12px; }
.selected-person {
  display: flex;
  align-items: baseline;
  gap: 4px 12px;
  flex-wrap: wrap;
  margin: 0;
  padding: 10px 12px;
  font-size: 13px;
  overflow-wrap: anywhere;
}
.selected-person span { margin: 0; }
.selected-person strong { font-size: 15px; }
.role-options {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(min(100%, 166px), 1fr));
  gap: 3px 6px;
  min-width: 0;
  padding: 6px 10px 10px;
  margin: 0;
}
.role-options legend { font-size: 13px; font-weight: 600; color: var(--ink); }
.role-options .checkbox-label {
  border-radius: var(--radius-control);
  padding: 5px 6px;
  min-height: 32px;
  font-size: 13px;
  text-wrap: balance;
  cursor: pointer;
}
.role-options .checkbox-label:hover { background: var(--surface-muted); }
.role-options .checkbox-label:has(:checked) { background: var(--brand-soft); color: var(--brand); }
.role-options .checkbox-label input { flex-shrink: 0; margin: 0; accent-color: var(--brand); }
.office-grants {
  grid-column: 1 / -1;
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 230px), 1fr));
  gap: 10px 22px;
  padding: 8px 14px 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-control);
  min-width: 0;
}
.office-grants small { grid-column: 1/-1; color: var(--text-secondary); }
.office-grants label { display: grid; grid-template-columns: 7em 1fr; align-items: center; }
.office-grants select { min-width: 0; width: 100%; }
.duty-options { grid-column: 1 / -1; margin-block: 6px 0; }
.duty-options :is(p, strong, .combined) { grid-column: 1 / -1; font-size: 13px; }
.duty-options p { margin: 4px 6px; }
.duty-options strong { padding: 8px 6px 2px; border-top: 1px solid var(--line); }
.duty-options small { grid-column: 1 / -1; color: var(--danger); }
.assignment-summary {
  flex: 1 1 180px;
  overflow-y: auto;
  max-height: 14dvh;
  font-size: 13px;
  overflow-wrap: anywhere;
}
.assignment-summary span { display: block; }
.removing { color: var(--danger); }
@media (max-width: 560px) {
  .assignment-summary { flex-basis: 100%; }
  .role-options { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .role-options .checkbox-label { min-height: 40px; padding-inline: 2px; }
}
</style>
