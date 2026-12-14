<script setup lang="ts">
import { computed, inject, onMounted, ref } from "vue";
import { useDriveDialog } from "./useDriveDialog";
import { api, mutate, COLLECTION, query } from "./api";
import { ElOption, ElSelect } from "element-plus";
import "element-plus/es/components/select/style/css";
import Icon from "../preview/PlatformIcon.vue";
interface Folder {
  id: string;
  name: string;
  zone: string;
  departmentId: string;
  departmentName?: string;
  parentId: string | null;
  rowVersion: number;
}
interface Delegation {
  folderId: string;
  id: string;
  allowedActions: string[];
  version: number;
  folderName?: string;
  departmentName?: string;
}
interface Grant {
  id: string;
  subjectName: string;
  subjectNo: string;
  subjectId: string;
  delegationId: string;
  action: string;
  effect: string;
  version: number;
}
interface Options {
  itAdmin: boolean;
  currentDelegation: Delegation | null;
  managers: { name: string; employeeNo: string; hasRole: boolean }[];
  delegations: Delegation[];
  people: { id: string; name: string; employeeNo: string }[];
  departments: { id: string; name: string }[];
  managerRoleId: string;
}
const props = defineProps<{
    folder?: Folder;
    documentId?: string;
    /** 文件授权时用于标明当前资源。 */
    documentName?: string;
    collaborationEnabled?: boolean;
    documentFolderId?: string;
  }>(),
  emit = defineEmits<{
    close: [];
    changed: [folder?: { id: string; name: string; rowVersion: number } | null];
    rootCreated: [folder: Folder];
    openFolder: [folder: Folder];
  }>(),
  ask = inject<(title: string) => Promise<string | null>>("askPassword")!;
const { closeButton, keepFocus } = useDriveDialog();
// 填过内容后只能显式关闭，避免按 Esc 时丢失授权或建目录的输入。
const edited = ref(false);
const options = ref<Options>(),
  createdFolder = ref<Folder>(),
  grants = ref<Grant[]>([]),
  delegations = ref<Delegation[]>([]),
  error = ref(""),
  notice = ref(""),
  busy = ref(false),
  name = ref(props.folder?.name || ""),
  newFolderName = ref(""),
  folderReason = ref(""),
  delegationReason = ref(""),
  department = ref(""),
  zone = ref("DEPARTMENT_SHARED"),
  person = ref<Options["people"][number]>(),
  people = ref<Options["people"]>([]),
  searching = ref(false),
  grantAction = ref(""),
  effect = ref("ALLOW"),
  reason = ref(""),
  selectedActions = ref<string[]>([]);
const tab = ref("");
const roots = ref<Folder[]>([]);
const existingRoot = computed(() => roots.value.find((item) => item.zone === zone.value));
const saving = ref(false);
const chosen = ref<Folder>();
const target = computed(() => props.folder || chosen.value);
const resourceFolder = computed(() => props.folder?.id || props.documentFolderId);
const currentDelegation = computed(() =>
  options.value?.currentDelegation?.folderId === target.value?.id ? options.value?.currentDelegation : null,
);
const departmentName = computed(
  () => options.value?.departments.find((d) => d.id === target.value?.departmentId)?.name,
);
const zones: Record<string, string> = {
  COMPANY_SHARED: "公司共享",
  DEPARTMENT_SHARED: "部门共享",
  DEPARTMENT_INTERNAL: "部门内部",
};
const labels: Record<string, string> = {
  VIEW: "查看文件",
  DOWNLOAD: "下载文件",
  UPLOAD: "上传文件",
  EDIT: "编辑文件",
  FOLDER_MANAGE: "管理子目录",
  COLLABORATE: "管理在线协作",
  DELETE: "删除文件",
  MOVE: "移动文件",
  RESTORE: "恢复文件",
  PURGE: "永久清理",
};
const examples = [
  { title: "查看和下载", actions: ["VIEW", "DOWNLOAD"] },
  { title: "收集部门资料", actions: ["VIEW", "DOWNLOAD", "UPLOAD"] },
  { title: "组织在线协作", actions: ["VIEW", "DOWNLOAD", "EDIT", "COLLABORATE"] },
];
const hints: Record<string, string> = {
  UPLOAD: "可以提交新文件。修改已有文件要单独开通编辑权限。",
  VIEW: "只设置查看权限，下载权限需要单独设置。",
  DOWNLOAD: "下载和查看分开设置。如果员工找不到文件，请先检查查看权限。",
  EDIT: "仅限这份已开启协作的文件。请先确认员工能查看它。",
  DELETE: "仅适用于本人上传的文件。删除后进入回收站。",
  MOVE: "仅适用于本人上传的文件，目标目录还需要上传权限。",
  RESTORE: "仅适用于本人上传且已回收的文件。",
};
const access = computed(() => options.value?.delegations || []);
const canDelegate = computed(() => options.value?.itAdmin && !props.documentId && !props.folder?.parentId);
const canMaintain = computed(
  () =>
    !props.documentId &&
    ((!props.folder?.parentId && options.value?.itAdmin) ||
      access.value.some((d) => d.allowedActions.includes("FOLDER_MANAGE"))),
);
// 只能提交所选动作对应的有效委托。目录和文件分别提供上传与协作编辑。
const allowed = computed(() =>
  Object.keys(hints).filter((action) => {
    if (
      action === "EDIT" &&
      (!props.documentId ||
        !props.collaborationEnabled ||
        !access.value.some((d) => d.allowedActions.includes("COLLABORATE")))
    )
      return false;
    if (action === "UPLOAD" && props.documentId) return false;
    return access.value.some((d) => d.allowedActions.includes(action));
  }),
);
const canGrant = computed(() => !!resourceFolder.value && allowed.value.length > 0);
const existing = computed(() =>
  grants.value.filter((g) => g.subjectId === person.value?.id && g.action === grantAction.value),
);
const duplicate = computed(() => existing.value.some((g) => g.effect === effect.value));
const grantReady = computed(
  () =>
    !!person.value &&
    allowed.value.includes(grantAction.value) &&
    !duplicate.value &&
    !(effect.value === "ALLOW" && existing.value.length) &&
    !!reason.value.trim(),
);
const grantSummary = computed(() => {
  const who =
    (effect.value === "ALLOW" ? "允许" : "禁止") +
    "「" +
    person.value?.name +
    " · " +
    person.value?.employeeNo +
    "」";
  const action = labels[grantAction.value] || "";
  if (props.documentId) return who + action.replace("文件", "") + "「" + props.documentName + "」";
  const own = ["MOVE", "DELETE", "RESTORE"].includes(grantAction.value);
  return (
    who +
    "在「" +
    props.folder?.name +
    "」及其子目录中" +
    (own ? action.replace("文件", "本人上传的文件") : action)
  );
});
let searchRequest = 0;
async function searchPeople(keyword: string) {
  const request = ++searchRequest;
  searching.value = true;
  try {
    const result = await api<Options>(
      "/drive/access-options?" + query({ folderId: resourceFolder.value, keyword: keyword.trim() }),
    );
    if (request === searchRequest) people.value = result.people;
  } catch (failure) {
    if (request === searchRequest) {
      people.value = [];
      error.value = (failure as Error).message;
    }
  } finally {
    if (request === searchRequest) searching.value = false;
  }
}
async function selectDepartment() {
  chosen.value = undefined;
  roots.value = [];
  error.value = "";
  createdFolder.value = undefined;
  if (!department.value) return;
  busy.value = true;
  try {
    for (let page = 1; ; page++) {
      const result = await api<{ items: Folder[]; hasNext: boolean }>(
        "/drive/folders?" + query({ space: "ALL", departmentId: department.value, page, pageSize: 200 }),
      );
      roots.value.push(...result.items);
      if (!result.hasNext) break;
    }
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
  }
}
async function load() {
  busy.value = true;
  try {
    options.value = await api<Options>(
      "/drive/access-options?" + query({ folderId: resourceFolder.value || chosen.value?.id }),
    );
    if (!tab.value || (tab.value === "employee" && !canGrant.value)) {
      tab.value = props.documentId || canGrant.value ? "employee" : canDelegate.value ? "manager" : "folders";
    }
    people.value = options.value.people;
    if (resourceFolder.value && (canGrant.value || props.documentId))
      grants.value = (
        await api<{ items: Grant[] }>(
          `/drive/resource-grants?${query({ resourceId: props.documentId || resourceFolder.value, resourceType: props.documentId ? "DOCUMENT" : "FOLDER" })}`,
        )
      ).items;
    if (options.value.itAdmin && !props.folder && !props.documentId)
      delegations.value = (await api<{ items: Delegation[] }>("/admin/drive/delegations")).items;
  } catch (failure) {
    if (chosen.value) chosen.value = undefined;
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
  }
}
async function run(
  path: string,
  method: string,
  body: unknown,
  id: string,
  type: string,
  action: string,
  version?: number,
  confirmation = "确认公盘管理配置",
) {
  saving.value = true;
  busy.value = true;
  error.value = "";
  try {
    notice.value = "";
    const password = await ask(confirmation);
    if (!password) return;
    const result = await mutate<Folder>(path, method, body, id, type, action, password, version);
    if (action === "CREATE_FOLDER" && !props.folder) {
      createdFolder.value = result;
      roots.value.push(result);
      newFolderName.value = "";
      notice.value = "";
      emit("rootCreated", result);
      return;
    }
    notice.value =
      action === "CREATE_GRANT"
        ? "已保存权限，员工需重新登录。"
        : action === "CREATE_DELEGATION"
          ? "已保存负责人权限。"
          : "配置已保存。";
    if (action === "CREATE_GRANT") {
      reason.value = "";
      effect.value = "ALLOW";
      grantAction.value = "";
    }
    if (action === "CREATE_DELEGATION") {
      selectedActions.value = [];
      delegationReason.value = "";
    }
    if (action === "RECYCLE_FOLDER") {
      emit("close");
      emit("changed", null);
      return;
    }
    emit("changed", action === "RENAME_FOLDER" ? result : undefined);
    await load();
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
    saving.value = false;
  }
}
function createFolder() {
  const folder = props.folder;
  return run(
    "/drive/folders",
    "POST",
    {
      parentId: folder?.id,
      zone: folder?.zone || zone.value,
      departmentId: folder?.departmentId || department.value,
      name: newFolderName.value,
    },
    COLLECTION,
    "DRIVE_COLLECTION",
    "CREATE_FOLDER",
  );
}
function grant() {
  if (!resourceFolder.value || !grantReady.value || busy.value) return;
  return run(
    "/drive/resource-grants",
    "POST",
    {
      subjectId: person.value!.id,
      resourceType: props.documentId ? "DOCUMENT" : "FOLDER",
      resourceId: props.documentId || resourceFolder.value,
      action: grantAction.value,
      effect: effect.value,
      delegationId: access.value.find((d) => d.allowedActions.includes(grantAction.value))!.id,
      reason: reason.value,
    },
    resourceFolder.value,
    "FOLDER",
    "CREATE_GRANT",
    undefined,
    grantSummary.value,
  );
}
function changeTab(next: string) {
  tab.value = next;
  error.value = "";
  notice.value = "";
}
function chooseRoot() {
  selectedActions.value = [];
  delegationReason.value = "";
  changeTab("manager");
  void load();
}
onMounted(load);
</script>
<template>
  <div class="manage-shade" @click.self="!saving && !edited && emit('close')">
    <section
      class="manage-sheet panel flow-dialog-shell"
      :class="{ 'file-grant-dialog': documentId }"
      role="dialog"
      @input="edited = true"
      @keydown.tab="keepFocus"
      @keydown.esc.stop="!saving && !edited && emit('close')"
      aria-modal="true"
      :aria-label="documentId ? '人员授权' : '公盘管理配置'"
    >
      <header class="flow-dialog-header">
        <span class="flow-dialog-icon"><Icon :name="documentId ? 'people' : 'folder'" :size="22" /></span>
        <div class="flow-dialog-title manage-title">
          <h2>{{ documentId ? "文件权限" : folder?.name || "目录与权限" }}</h2>
          <p class="muted">
            {{
              documentName ||
              (folder
                ? zones[folder.zone] + " · " + (departmentName || folder.departmentName || "当前目录")
                : "选择目录，设置部门负责人可以办理的事项")
            }}
          </p>
        </div>
        <button
          type="button"
          class="icon-button"
          ref="closeButton"
          aria-label="关闭公盘管理配置"
          :disabled="saving"
          @click="emit('close')"
        >
          ×
        </button>
      </header>
      <nav v-if="options && !documentId" aria-label="配置内容" class="manage-tabs">
        <button
          v-if="canGrant"
          :disabled="busy"
          :aria-pressed="tab === 'employee'"
          @click="changeTab('employee')"
        >
          员工权限
        </button>
        <button
          v-if="canDelegate"
          :disabled="busy"
          :aria-pressed="tab === 'manager'"
          @click="changeTab('manager')"
        >
          负责人权限
        </button>
        <button
          v-if="canMaintain"
          :disabled="busy"
          :aria-pressed="tab === 'folders'"
          @click="changeTab('folders')"
        >
          {{ folder ? "目录维护" : "新建目录" }}
        </button>
        <button
          v-if="options.itAdmin && !folder"
          :disabled="busy"
          :aria-pressed="tab === 'list'"
          @click="changeTab('list')"
        >
          已分配目录
        </button>
      </nav>
      <div class="flow-dialog-body manage-body">
        <p v-if="!options && busy" role="status">正在读取目录权限…</p>
        <p v-if="error" class="form-error" role="alert">{{ error }}</p>
        <p v-if="notice" class="grant-success" role="status">{{ notice }}</p>
        <template v-if="options">
          <template v-if="tab === 'folders'">
            <p v-if="folder?.parentId && options.itAdmin" class="muted">
              负责人权限在本部门的顶层目录设置。请返回上级目录，或在公盘首页打开「目录与权限」。
            </p>
            <form
              v-if="
                !documentId &&
                (folder
                  ? options.delegations.some((d) => d.allowedActions.includes('FOLDER_MANAGE'))
                  : options.itAdmin)
              "
              @submit.prevent="createFolder"
            >
              <h3><Icon name="folder" :size="18" />{{ folder ? "新建子目录" : "新建部门顶层目录" }}</h3>
              <p class="muted card-description">
                {{
                  folder
                    ? "子目录沿用当前目录的分区与所属部门。"
                    : "创建后可直接查看目录，也可以从公盘「全部可见」进入。"
                }}
              </p>
              <div class="field-row create-fields">
                <label
                  >目录名称<input
                    v-model="newFolderName"
                    placeholder="例如：项目资料"
                    maxlength="128"
                    required /></label
                ><template v-if="!folder"
                  ><label
                    >所属部门<select
                      v-model="department"
                      :disabled="busy"
                      @change="selectDepartment"
                      required
                    >
                      <option value="">选择部门</option>
                      <option v-for="item in options.departments" :key="item.id" :value="item.id">
                        {{ item.name }}
                      </option>
                    </select></label
                  ><label
                    >分区<select v-model="zone">
                      <option value="COMPANY_SHARED">公司共享</option>
                      <option value="DEPARTMENT_SHARED">部门共享</option>
                      <option value="DEPARTMENT_INTERNAL">部门内部</option>
                    </select></label
                  ></template
                >
              </div>
              <p v-if="!folder" class="guide">
                {{
                  zone === "DEPARTMENT_INTERNAL"
                    ? "默认本部门员工可以查看、下载和上传。"
                    : "默认全公司可以查看和下载。普通员工上传需另行授权。"
                }}
              </p>
              <div class="form-actions">
                <template v-if="!folder && existingRoot">
                  <span v-if="createdFolder?.id === existingRoot.id" class="created-folder" role="status"
                    >已创建「{{ existingRoot.name }}」</span
                  >
                  <span v-else class="created-folder" role="status"
                    >该部门在此分区已有「{{ existingRoot.name }}」，可直接使用</span
                  >
                  <button
                    type="button"
                    class="secondary"
                    :disabled="busy"
                    @click="emit('openFolder', existingRoot)"
                  >
                    查看目录
                  </button>
                  <button
                    type="button"
                    class="primary"
                    :disabled="busy"
                    @click="
                      chosen = existingRoot;
                      chooseRoot();
                    "
                  >
                    设置权限
                  </button>
                </template>
                <button v-else class="primary" :disabled="busy">
                  <Icon name="plus" :size="16" />创建目录
                </button>
              </div>
            </form>
            <form
              v-if="
                folder &&
                !documentId &&
                (folder.parentId
                  ? options.delegations.some((d) => d.allowedActions.includes('FOLDER_MANAGE'))
                  : options.itAdmin)
              "
              @submit.prevent="
                run(
                  `/drive/folders/${folder.id}`,
                  'PATCH',
                  { name, reason: folderReason },
                  folder.id,
                  'FOLDER',
                  'RENAME_FOLDER',
                  folder.rowVersion,
                )
              "
            >
              <h3>目录维护</h3>
              <div class="field-row">
                <label>新名称<input v-model="name" required maxlength="128" /></label
                ><label>操作原因<input v-model="folderReason" required maxlength="1000" /></label>
              </div>
              <div class="form-actions">
                <button class="secondary" :disabled="busy">重命名目录</button
                ><button
                  type="button"
                  class="secondary"
                  :disabled="busy || !folderReason"
                  @click="
                    run(
                      `/drive/folders/${folder.id}`,
                      'DELETE',
                      { reason: folderReason },
                      folder.id,
                      'FOLDER',
                      'RECYCLE_FOLDER',
                      folder.rowVersion,
                    )
                  "
                >
                  回收空目录
                </button>
              </div>
              <p class="muted">包含文件、历史版本或在途上传的目录不能直接回收。</p>
            </form>
          </template>
          <template v-if="tab === 'manager' && canDelegate">
            <div v-if="!folder" class="field-row root-picker">
              <label
                >所属部门
                <select v-model="department" :disabled="busy" @change="selectDepartment">
                  <option value="">选择部门</option>
                  <option v-for="item in options.departments" :key="item.id" :value="item.id">
                    {{ item.name }}
                  </option>
                </select>
              </label>
              <label
                >顶层目录
                <select v-model="chosen" :disabled="busy || !roots.length" @change="chooseRoot">
                  <option :value="undefined">选择要管理的目录</option>
                  <option v-for="item in roots" :key="item.id" :value="item">
                    {{ item.name }} · {{ zones[item.zone] }}
                  </option>
                </select>
              </label>
            </div>
            <div v-if="!target" class="guide">
              <p v-if="department && !busy && !roots.length">
                这个部门还没有可选目录。<button class="text-button" @click="changeTab('folders')">
                  为该部门新建目录
                </button>
              </p>
              <strong>要给某位员工开权限？</strong>
              <p>
                IT
                先把目录交给部门负责人管理。负责人登录公盘，打开目录，点「员工权限」选择具体员工。只共享一份文件时，在「文件与版本」里点「人员授权」。
              </p>
            </div>
            <template v-if="target && (!busy || saving)">
              <section class="guide owner-info">
                <strong>{{ departmentName }} · 「{{ target.name }}」及其子目录</strong>
                <p v-for="manager in options.managers" :key="manager.employeeNo">
                  部门负责人　{{ manager.name }}（{{ manager.employeeNo }}）{{
                    manager.hasRole ? "" : " · 尚未分配公盘部门负责人角色"
                  }}
                </p>
                <p v-if="!options.managers.length">
                  还没有在任负责人。请在「系统设置 →
                  管理配置」指定负责人，在「角色与权限」分配公盘部门负责人角色。
                </p>
                <p v-else>权限随在任负责人变更。负责人可在委托范围内为员工授权。</p>
                <p>
                  {{
                    target.zone === "DEPARTMENT_INTERNAL"
                      ? "本部门普通员工默认可查看、下载和上传。"
                      : "共享目录默认全公司可查看和下载。"
                  }}负责人默认可向本部门目录上传，明确限制另算。
                </p>
              </section>
            </template>
            <form
              v-if="target && !currentDelegation && (!busy || saving)"
              class="delegate-form"
              id="drive-delegate"
              @submit.prevent="
                run(
                  '/admin/drive/delegations',
                  'POST',
                  {
                    departmentId: target.departmentId,
                    folderId: target.id,
                    roleId: options.managerRoleId,
                    allowedActions: selectedActions,
                    reason: delegationReason,
                  },
                  COLLECTION,
                  'DRIVE_COLLECTION',
                  'CREATE_DELEGATION',
                  undefined,
                  '确认委托「' + target.name + '」给所属部门负责人',
                )
              "
            >
              <div class="presets">
                <strong>常用权限</strong>
                <button
                  v-for="example in examples"
                  :key="example.title"
                  type="button"
                  class="secondary"
                  :aria-pressed="
                    selectedActions.length === example.actions.length &&
                    example.actions.every((a) => selectedActions.includes(a))
                  "
                  @click="selectedActions = [...example.actions]"
                >
                  {{ example.title }}
                </button>
              </div>
              <details>
                <summary>逐项调整权限</summary>
                <div class="choices">
                  <label
                    v-for="key in ['VIEW', 'DOWNLOAD', 'UPLOAD', 'FOLDER_MANAGE', 'EDIT', 'COLLABORATE']"
                    :key="key"
                  >
                    <input v-model="selectedActions" type="checkbox" :value="key" />{{ labels[key] }}
                  </label>
                </div>
                <strong>文件移动、删除、恢复与永久清理</strong>
                <p class="muted">负责人可处理目录内他人上传的文件。永久清理后无法在回收站恢复。</p>
                <div class="choices">
                  <label v-for="key in ['MOVE', 'DELETE', 'RESTORE', 'PURGE']" :key="key">
                    <input v-model="selectedActions" type="checkbox" :value="key" />{{ labels[key] }}
                  </label>
                </div>
              </details>
              <p class="summary" aria-live="polite">
                {{
                  selectedActions.length
                    ? "本次委托给负责人　" + selectedActions.map((a) => labels[a]).join("、")
                    : "请先选择一项或多项权限"
                }}
              </p>
              <p
                v-if="selectedActions.includes('EDIT') && !selectedActions.includes('COLLABORATE')"
                class="muted"
              >
                如需给员工分配编辑权限，还需勾选「管理在线协作」并启用文件协作。
              </p>
              <label
                >委托原因<input
                  v-model="delegationReason"
                  placeholder="例如，负责收集本部门的项目资料"
                  required
                  maxlength="1000"
              /></label>
            </form>
          </template>
          <template v-if="tab === 'employee'">
            <p v-if="!canGrant" class="guide">
              当前没有可新增的个人权限。分配编辑权限需要开启文件协作，并由 IT 同时勾选编辑文件和管理在线协作。
            </p>
            <form v-else id="drive-person-grant" class="manage-grant" @submit.prevent="grant">
              <div class="staff-picker">
                查找员工
                <ElSelect
                  v-model="person"
                  value-key="id"
                  filterable
                  remote
                  clearable
                  aria-label="查找员工"
                  placeholder="输入姓名或工号，选择一位员工"
                  :disabled="busy"
                  :remote-method="searchPeople"
                  :loading="searching"
                  loading-text="正在查找…"
                  no-data-text="没有找到在职员工"
                  :teleported="false"
                  @change="
                    effect = 'ALLOW';
                    grantAction = '';
                    reason = '';
                    notice = '';
                    error = '';
                  "
                >
                  <ElOption
                    v-for="user in people"
                    :key="user.id"
                    :value="user"
                    :label="user.name + ' · ' + user.employeeNo"
                  />
                </ElSelect>
              </div>
              <fieldset>
                <legend>要设置哪项权限</legend>
                <div class="choices">
                  <label v-for="action in allowed" :key="action" :class="{ picked: grantAction === action }">
                    <input
                      type="radio"
                      name="grant-action"
                      v-model="grantAction"
                      :value="action"
                      @change="
                        effect = 'ALLOW';
                        notice = '';
                      "
                    />
                    {{
                      ["MOVE", "DELETE", "RESTORE"].includes(action)
                        ? labels[action].replace("文件", "本人文件")
                        : labels[action]
                    }}
                  </label>
                </div>
                <p v-if="grantAction" class="muted">{{ hints[grantAction] }}</p>
                <p v-else class="muted">
                  {{
                    documentId
                      ? "只影响这份文件。"
                      : "适用于当前目录和子目录。单份文件请在「文件与版本」中授权。"
                  }}每次保存一项权限。
                </p>
                <p v-if="documentId && !allowed.includes('EDIT')" class="muted">
                  {{
                    !collaborationEnabled
                      ? "文件尚未开启在线协作，暂不能分配编辑权限。"
                      : "分配编辑权限需同时具备编辑和协作管理权限。"
                  }}
                </p>
              </fieldset>
              <div class="field-row">
                <label
                  >设置方式<select v-model="effect">
                    <option value="ALLOW">允许这项操作</option>
                    <option value="DENY">禁止这项操作</option>
                  </select></label
                >
                <label
                  >设置原因<input v-model="reason" maxlength="1000" required placeholder="例如，提交项目周报"
                /></label>
              </div>
              <div class="summary" :class="{ restrict: effect === 'DENY' }" aria-live="polite">
                <strong v-if="person && grantAction">{{ grantSummary }}</strong>
                <span v-else>{{ person ? "请选择一项权限" : "请先选择员工" }}</span>
                <p v-if="duplicate">已有相同记录，无需重复保存。</p>
                <p v-else-if="effect === 'DENY'">
                  这会限制员工原本可用的操作。只想取消曾经的授权，请在下方撤销对应记录。
                </p>
                <p v-else-if="existing.length">已有禁止记录，请先在下方核对并撤销禁止，再按需允许。</p>
                <p v-else-if="person && grantAction">保存后该员工需重新登录。已有的禁止规则仍然生效。</p>
              </div>
            </form>
            <section v-if="grants.length" class="manage-card flow-dialog-section">
              <h3>{{ documentId ? "这份文件" : "当前目录" }}的个人设置</h3>
              <p class="muted">撤销只移除这一条设置。默认共享和上级目录的权限仍适用。</p>
              <table>
                <thead>
                  <tr>
                    <th>人员</th>
                    <th>权限</th>
                    <th>设置</th>
                    <th>操作</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="item in grants" :key="item.id">
                    <td>
                      {{ item.subjectName }}<br /><span class="muted">{{ item.subjectNo }}</span>
                    </td>
                    <td>{{ labels[item.action] }}</td>
                    <td>{{ item.effect === "ALLOW" ? "允许" : "明确拒绝" }}</td>
                    <td>
                      <button
                        class="text-button"
                        v-if="access.some((d) => d.id === item.delegationId)"
                        :disabled="busy"
                        @click="
                          run(
                            `/drive/resource-grants/${item.id}`,
                            'DELETE',
                            {},
                            item.id,
                            'DRIVE_GRANT',
                            'REVOKE_GRANT',
                            item.version,
                            '撤销「' +
                              item.subjectName +
                              ' · ' +
                              item.subjectNo +
                              '」的' +
                              (item.effect === 'ALLOW' ? '允许' : '禁止') +
                              labels[item.action] +
                              '设置',
                          )
                        "
                      >
                        撤销
                      </button>
                    </td>
                  </tr>
                </tbody>
              </table>
            </section>
          </template>
          <div v-if="tab === 'list' || (tab === 'manager' && currentDelegation)" class="manage-card">
            <div class="card-heading">
              <h3><Icon name="shield" :size="18" />已分配的负责人权限</h3>
            </div>
            <p class="muted">撤销后，依赖这项委托的个人允许权限会一并失效。请先核对部门和目录。</p>
            <table>
              <thead>
                <tr>
                  <th>部门 / 目录</th>
                  <th>负责人权限</th>
                  <th>操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-if="!delegations.length">
                  <td colspan="3" class="manage-empty">
                    <Icon name="people" :size="24" /><span>暂无有效委托</span
                    ><small>进入具体目录后，可配置部门负责人的管理范围。</small>
                  </td>
                </tr>
                <tr
                  v-for="item in tab === 'manager' && currentDelegation ? [currentDelegation] : delegations"
                  :key="item.id"
                >
                  <td>{{ item.departmentName }} / {{ item.folderName }}</td>
                  <td>
                    {{ item.allowedActions.map((a) => labels[a]).join("、") }}
                  </td>
                  <td>
                    <button
                      class="text-button"
                      :disabled="busy"
                      @click="
                        run(
                          `/admin/drive/delegations/${item.id}`,
                          'DELETE',
                          {},
                          item.id,
                          'DRIVE_DELEGATION',
                          'REVOKE_DELEGATION',
                          item.version,
                          '撤销「' +
                            item.departmentName +
                            ' / ' +
                            item.folderName +
                            '」的委托及其依赖的个人允许权限',
                        )
                      "
                    >
                      撤销委托
                    </button>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </template>
      </div>
      <footer class="flow-dialog-footer">
        <button type="button" class="secondary" :disabled="saving" @click="emit('close')">
          {{ tab === "employee" ? "取消" : "关闭" }}
        </button>
        <button
          v-if="tab === 'manager' && target && !currentDelegation && canDelegate"
          form="drive-delegate"
          class="primary"
          :disabled="busy || !selectedActions.length || !delegationReason.trim()"
        >
          保存负责人权限
        </button>
        <button
          v-if="tab === 'employee' && canGrant"
          form="drive-person-grant"
          type="submit"
          class="primary"
          :disabled="busy || !grantReady"
        >
          保存授权
        </button>
      </footer>
    </section>
  </div>
</template>
<style scoped>
.manage-shade {
  position: fixed;
  inset: 0;
  z-index: 80;
  background: #172b3b60;
  backdrop-filter: blur(3px);
  display: flex;
  justify-content: center;
  align-items: center;
  padding: 16px;
}
.manage-sheet {
  width: min(800px, 100%);
  max-height: calc(100dvh - 32px);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  padding: 0;
  box-sizing: border-box;
  border-radius: 16px;
  box-shadow: 0 20px 80px #152d4533;
}
.manage-title .eyebrow {
  margin-bottom: 8px;
}
.manage-title p {
  margin: 7px 0 0;
  font-size: 12px;
}
.manage-body {
  grid-auto-rows: max-content;
}
.manage-body > form,
.manage-card {
  border: 1px solid var(--line);
  border-radius: 12px;
  padding: 20px 22px;
  margin: 0;
  background: var(--surface);
  overflow: hidden;
}
.file-grant-dialog {
  width: min(720px, 100%);
  border-radius: 12px;
}
.manage-body > .manage-grant,
.manage-card {
  border: 0;
  padding: 0;
}
.manage-grant {
  display: grid;
  gap: 16px;
}
.manage-grant .field-row {
  margin: 0;
}
.manage-body h3 {
  display: flex;
  align-items: center;
  gap: 9px;
  font-size: 15px;
  margin: 0 0 16px;
}
.file-grant-dialog .flow-dialog-section h3 {
  margin: 0;
}
.file-grant-dialog .flow-dialog-overview p {
  overflow-wrap: anywhere;
}
.manage-body h3 .p-icon {
  color: var(--brand);
}
.manage-body .muted {
  font-size: 12px;
}
.card-description {
  margin: -7px 0 16px;
}
.card-heading {
  display: flex;
  justify-content: space-between;
  gap: 14px;
  align-items: baseline;
}
.manage-sheet label {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  min-width: 0;
  font-size: 13px;
}
.manage-sheet form > label {
  margin: 16px 0;
}
.field-row {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 20px 24px;
  align-items: end;
  margin: 16px 0;
}
.create-fields {
  grid-template-columns: 1.2fr 1fr 0.9fr;
}
.field-row:has(> button) {
  grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr);
}
.form-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  padding: 14px 22px;
  margin: 18px -22px -20px;
  border-top: 1px solid var(--line);
  background: var(--surface-muted);
}
.created-folder {
  align-self: center;
  margin-right: auto;
  min-width: 0;
  overflow-wrap: anywhere;
}
.choices {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px 20px;
  padding: 8px 0;
}
.choices label {
  display: flex;
  flex-direction: row;
  align-items: center;
  font-size: 13px;
}
.manage-sheet table {
  width: 100%;
  border-collapse: collapse;
  table-layout: fixed;
}
.manage-sheet th {
  background: var(--surface-muted);
  color: var(--text-secondary);
  font-weight: 500;
}
.manage-sheet td:last-child {
  white-space: nowrap;
}
.manage-sheet th:last-child {
  width: 88px;
}
.manage-sheet .manage-empty {
  text-align: center;
  padding: 28px 12px;
  color: var(--muted);
}
.manage-empty > * {
  display: block;
  margin: 7px auto;
}
@media (max-width: 940px) {
  .create-fields {
    grid-template-columns: 1fr 1fr;
  }
  .choices {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
@media (max-width: 640px) {
  .field-row,
  .create-fields,
  .field-row:has(> button) {
    grid-template-columns: minmax(0, 1fr);
  }
  .choices {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .manage-sheet th,
  .manage-sheet td {
    padding: 12px 5px;
    font-size: 12px;
  }
}
.manage-sheet th,
.manage-sheet td {
  padding: 14px 8px;
  border-bottom: 1px solid var(--line);
  text-align: left;
  font-size: 13px;
  overflow-wrap: anywhere;
  white-space: normal;
}
.staff-picker {
  display: grid;
  min-width: 0;
  gap: 8px;
  font-size: 13px;
}
.manage-sheet .manage-grant > label {
  margin: 0;
}
.manage-sheet .delegate-form > label {
  margin: 12px 0 0;
}
.manage-sheet .owner-info p {
  margin: 0;
  font-size: 13px;
}
.manage-sheet .delegate-form {
  font-size: 14px;
  overflow: visible;
}
.manage-sheet .presets .secondary[aria-pressed="true"] {
  background: var(--brand-soft);
  border-color: var(--brand);
  color: var(--brand-hover);
}
.manage-sheet .flow-dialog-body {
  gap: 12px;
  padding-block: 16px;
}
.manage-sheet .presets {
  align-items: center;
}
.manage-tabs,
.presets {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.manage-tabs {
  flex: none;
  padding: 8px 24px;
  border-bottom: 1px solid var(--line);
}
.manage-tabs button {
  border: 0;
  background: none;
  padding: 8px 12px;
  color: var(--text-secondary);
  border-radius: 6px;
  cursor: pointer;
  font: inherit;
  font-size: 14px;
}
.manage-tabs button:hover {
  background: var(--surface-muted);
}
.manage-tabs [aria-pressed="true"],
.presets [aria-pressed="true"],
.choices .picked {
  color: var(--brand-hover);
  background: var(--brand-soft);
  border-color: var(--brand);
}
.manage-body {
  gap: 16px;
}
.manage-body > *,
.manage-body form,
.manage-body fieldset {
  min-width: 0;
}
.manage-body p,
.manage-title p {
  overflow-wrap: anywhere;
  line-height: 1.6;
}
.manage-body p {
  margin: 4px 0;
}
.manage-body > .form-error,
.manage-body > .grant-success {
  position: sticky;
  top: 0;
  z-index: 1;
  background: var(--surface);
  padding: 8px;
  overflow-wrap: anywhere;
}
.manage-body .muted {
  color: var(--text-secondary);
  font-size: 13px;
}
.manage-body .manage-grant {
  overflow: visible;
}
.staff-picker :deep(.el-select__selected-item) {
  min-width: 0;
}
.manage-sheet .summary strong {
  font-weight: 600;
}
.manage-grant :deep(.el-select__wrapper) {
  min-height: 40px;
}
.manage-grant :deep(.el-select__input) {
  min-height: 0;
  padding: 0;
  height: auto;
  border: 0;
}
.manage-grant :deep(.el-select__popper) {
  max-width: 100%;
}
.manage-grant fieldset {
  margin: 0;
  border: 0;
  padding: 0;
}
.manage-grant legend {
  font-weight: 600;
  padding: 0;
  font-size: 14px;
}
.manage-grant .field-row {
  grid-template-columns: minmax(156px, 1fr) minmax(0, 2fr);
  gap: 12px;
}
.manage-body .choices {
  gap: 8px;
}
.choices label {
  border: 1px solid var(--line);
  border-radius: 6px;
  min-height: 40px;
  padding: 8px;
  cursor: pointer;
}
.choices input {
  padding: 0;
  margin: 0;
  width: 16px;
  height: 16px;
  min-height: 0;
  flex: none;
  accent-color: var(--brand);
}
.choices label:hover {
  border-color: var(--brand);
}
.manage-sheet .form-actions {
  flex-wrap: wrap;
}
.manage-sheet .created-folder {
  flex: 1 1 200px;
}
.manage-sheet .guide,
.manage-sheet .summary,
.grant-success {
  background: var(--surface-muted);
  padding: 12px 16px;
  font-size: 14px;
  border-radius: 8px;
  overflow-wrap: anywhere;
}
.manage-sheet .summary {
  color: var(--brand-hover);
  background: var(--brand-soft);
}
.manage-sheet .summary p {
  font-size: 13px;
}
.manage-sheet .restrict {
  color: var(--danger);
  background: var(--danger-soft);
}
.grant-success {
  color: var(--success);
  background: var(--success-soft);
}
.manage-sheet summary {
  padding: 8px 0;
  cursor: pointer;
  font-size: 13px;
}
.manage-sheet .root-picker {
  margin: 0;
}
.manage-body select {
  min-width: 0;
  width: 100%;
}
.manage-sheet .delegate-form {
  border: 0;
  padding: 0;
}

@media (max-width: 640px) {
  .manage-tabs {
    padding: 8px 12px;
    gap: 4px;
  }
  .manage-tabs button {
    padding: 8px;
    font-size: 13px;
  }
  .manage-grant .field-row {
    grid-template-columns: minmax(0, 1fr);
  }
  .manage-body .choices {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .manage-body > form:not(.manage-grant, .delegate-form) {
    padding: 12px;
  }
  .form-actions {
    flex-wrap: wrap;
    margin: 12px -12px -12px;
    padding: 12px;
  }
  .manage-sheet .manage-body td,
  .manage-sheet .manage-body th {
    padding: 8px 4px;
    font-size: 12px;
  }
  .manage-sheet .manage-body th:last-child {
    width: 64px;
  }
}
</style>
