<script setup lang="ts">
import { officeRoles } from "./office";
import Icon from "../preview/PlatformIcon.vue";
import { computed, inject, onMounted, ref } from "vue";
import RoleAssignment from "./RoleAssignment.vue";
import { availableModules, systemAdministrator } from "./roleAccess";
import {
  api,
  mutate,
  profile,
  query,
  can,
  type Page,
  type Role,
} from "./api";
const selectedModule = ref("PLATFORM"),
  roles = ref<Role[]>([]),
  error = ref(""),
  loading = ref(false);
const askPassword =
    inject<(title: string) => Promise<string | null>>("askPassword")!,
  inform = inject<(message: string) => void>("inform")!;
const saving = ref(false);
const assigning = ref(false);
/** 权限定义及允许/拒绝配置分别存放，避免把现有拒绝误读成允许。 */
interface Permission {
  id: string;
  code: string;
  name: string;
}
interface RoleDetail {
  role: Role;
  permissions: Permission[];
  assignments: { permissionId: string; effect: "ALLOW" | "DENY" }[];
}
const permissionDialog = ref<HTMLDialogElement | null>(null),
  editingRole = ref<Role | null>(null),
  permissions = ref<Permission[]>([]),
  effects = ref<Record<string, string>>({}),
  permissionError = ref("");
const inheritedActions = ref<Permission[]>([]);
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
      (["BUSINESS_ADMIN","IT_ADMIN"].includes(editingRole.value.code) || officeRoles.has(editingRole.value.code))
    ) &&
    can(`${editingRole.value.module}.ROLES_MANAGE`) &&
    (systemAdministrator.value ||
      !profile.value?.roles.some((role) => role.id === editingRole.value?.id)),
);
/** 平台 IT 的固定管理权限单独展示。 */
async function inspectRole(role: Role) {
  permissionError.value = "";
  editingRole.value = role;
  permissionQuery.value = "";
  effects.value = {};
  try {
    const detail = await api<RoleDetail>(`/admin/roles/${role.id}`);
    editingRole.value = detail.role;
    permissions.value =
      can(`${role.module}.ROLES_MANAGE`) &&
      !(role.module === "PLATFORM" && (["IT_ADMIN","BUSINESS_ADMIN"].includes(role.code) || officeRoles.has(role.code)))
        ? (
            await api<Page<Permission>>(
              `/admin/permissions?${query({ module: role.module, pageSize: 100 })}`,
            )
          ).items
        : detail.permissions;
    if (canEditRole.value) permissions.value = permissions.value.filter(item =>
      !["PLATFORM.ROLES_MANAGE","PLATFORM.SECURITY_MANAGE"].includes(item.code) && !officeRoles.has(item.code.replace(/^PLATFORM\./, "")));
    const domain = role.dutyPermissions;
    inheritedActions.value = domain ? detail.permissions.filter(item => !domain.includes(item.code)) : [];
    if (domain) permissions.value = permissions.value.filter(item => domain.includes(item.code));
    for (const assignment of detail.assignments)
      effects.value[assignment.permissionId] = assignment.effect;
    permissionDialog.value?.showModal();
  } catch (failure) {
    error.value = (failure as Error).message;
  }
}
/** 空配置表示不授予，明确拒绝保留 DENY 语义，不能通过勾选简化丢失安全含义。 */
async function savePermissions() {
  const role = editingRole.value;
  if (!role || !canEditRole.value) return;
  saving.value = true;
  permissionError.value = "";
  try {
    const password = await askPassword(
      `确认调整「${role.name}」的权限，受影响员工需要重新登录。`,
    );
    if (password === null) return;
    const body = {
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
function reloadAfterAssignment() {
  void load(availableModules.value.some(module => module.code === selectedModule.value)
    ? selectedModule.value : availableModules.value[0]?.code ?? "PLATFORM");
}
/** 从档案开通指引进入时定位档案域；参数不能打开本人无权管理的模块。 */
onMounted(() => {
  const requested = new URLSearchParams(location.hash.split("?")[1]).get(
    "module",
  );
  void load(
    availableModules.value.find((module) => module.code === requested)?.code ??
      availableModules.value[0]?.code ??
      "PLATFORM",
  );
});
</script>
<template>
  <section class="page-heading">
    <div>
      <h1>角色与权限</h1>
      <p>平台、公盘、档案分别授权。查角色可查看具体权限，给员工授权请用「分配人员角色」。</p>
    </div>
    <button class="primary" @click="assigning = true">分配人员角色</button>
  </section>
  <section class="panel management-panel">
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
  <RoleAssignment v-if="assigning" @close="assigning = false" @saved="reloadAfterAssignment" />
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
          当前角色仅供查看，本人正在使用的角色不能自行调整。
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
                :disabled="!canEditRole"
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
        <p v-if="permissionError" class="form-error" role="alert">
          {{ permissionError }}
        </p>
      </div>
      <footer class="flow-dialog-footer">
        <button
          class="secondary"
          type="button"
          @click="permissionDialog?.close()"
        >
          关闭</button
        ><button v-if="canEditRole" class="primary" :disabled="saving">
          保存权限
        </button>
      </footer>
    </form>
  </dialog>
</template>

<style scoped>
.role-directory { padding: 16px 20px; }
.role-search { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 14px; margin-bottom: 14px; }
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
  .role-directory { padding: 14px; }
  .role-card { padding: 12px; }
  .role-lookup { flex: 1 1 100%; }
}
</style>
