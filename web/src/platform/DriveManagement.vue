<script setup lang="ts">
import { computed, inject, onMounted, ref, watch } from "vue";
import {
  api,
  ApiError,
  mutate,
  COLLECTION,
  profile,
  query,
  type Page,
} from "./api";
import Icon from "../preview/PlatformIcon.vue";
interface Folder {
  id: string;
  name: string;
  zone: string;
  departmentId: string | null;
  departmentName?: string | null;
  parentId: string | null;
  rowVersion: number;
}
interface Delegation {
  id: string;
  folderId: string;
  allowedActions: string[];
  version: number;
  folderName?: string;
  departmentName?: string;
}
interface Grant {
  id: string;
  delegationId: string;
  subjectName: string;
  action: string;
  effect: string;
  version: number;
}
interface Options {
  itAdmin: boolean;
  delegations: Delegation[];
  people: { id: string; name: string; employeeNo: string }[];
  departments: { id: string; name: string }[];
  managerRoleId: string;
}
const props = defineProps<{
    folder?: Folder;
    createMode?: boolean;
    initialSpace?: string;
    initialDepartment?: string;
    documentId?: string;
    /** 文件授权时用于标明当前资源。 */
    documentName?: string;
    documentFolderId?: string;
    documentCollaboration?: boolean;
  }>(),
  emit = defineEmits<{
    close: [];
    changed: [folder?: { id: string; name: string; rowVersion: number } | null];
    rootCreated: [folder: Folder];
    openFolder: [folder: Folder];
  }>(),
  ask = inject<(title: string) => Promise<string | null>>("askPassword")!;
const pickedFolder = ref<Folder>();
const dialog = ref<HTMLDialogElement>();
const folder = computed(() => props.folder || pickedFolder.value);
const pickerTrail = ref<Folder[]>([]);
const choices = ref<Folder[]>([]);
const choicePage = ref(1);
const hasMoreChoices = ref(false);
const loading = ref(false);
const denied = ref(false);
const task = ref("");
const spaces: Record<string, string> = {
  COMPANY_SHARED: "企业共享",
  DEPARTMENT_SHARED: "部门共享",
  DEPARTMENT_INTERNAL: "部门内部",
};
const options = ref<Options>(),
  createdFolder = ref<Folder>(),
  grants = ref<Grant[]>([]),
  delegations = ref<Delegation[]>([]),
  error = ref(""),
  notice = ref(""),
  busy = ref(false),
  keyword = ref(""),
  name = ref(props.folder?.name || ""),
  newFolderName = ref(""),
  folderReason = ref(""),
  delegationReason = ref(""),
  department = ref(""),
  zone = ref(""),
  person = ref(""),
  grantAction = ref("UPLOAD"),
  effect = ref("ALLOW"),
  reason = ref(""),
  selectedActions = ref(["VIEW", "DOWNLOAD", "UPLOAD"]);
const resourceFolder = computed(
  () => folder.value?.id || props.documentFolderId,
);
const labels: Record<string, string> = {
  VIEW: "查看文件",
  DOWNLOAD: "下载文件",
  UPLOAD: "上传文件",
  EDIT: "协作编辑文件",
  DELETE: "删除本人文件",
  MOVE: "移动本人文件",
  RESTORE: "恢复本人文件",
  PURGE: "永久清理回收站文件",
  FOLDER_MANAGE: "管理子文件夹",
  COLLABORATE: "管理文件协作",
};
const delegateLabels: Record<string, string> = {
  ...labels,
  DELETE: "删除文件",
  MOVE: "移动文件",
  RESTORE: "恢复文件",
};
const basicActions = ["VIEW", "DOWNLOAD", "UPLOAD"];
const otherActions = [
  "EDIT",
  "DELETE",
  "MOVE",
  "RESTORE",
  "FOLDER_MANAGE",
  "COLLABORATE",
  "PURGE",
];
const effective = computed(() => options.value?.delegations || []);
const allowed = computed(() => {
  const actions = props.documentId
    ? ["VIEW", "DOWNLOAD", "EDIT", "DELETE", "MOVE", "RESTORE"]
    : ["VIEW", "DOWNLOAD", "UPLOAD", "DELETE", "MOVE", "RESTORE"];
  return actions.filter(
    (action) =>
      effective.value.some((d) => d.allowedActions.includes(action)) &&
      (action !== "EDIT" ||
        (props.documentCollaboration !== false &&
          effective.value.some((d) =>
            d.allowedActions.includes("COLLABORATE"),
          ))),
  );
});
const canGrant = computed(
  () => !!resourceFolder.value && allowed.value.length > 0,
);
const canCreate = computed(
  () =>
    !props.documentId &&
    (folder.value
      ? effective.value.some((d) => d.allowedActions.includes("FOLDER_MANAGE"))
      : options.value?.itAdmin),
);
const canRename = computed(
  () =>
    !!folder.value &&
    !props.documentId &&
    (folder.value.parentId ? canCreate.value : options.value?.itAdmin),
);
const scopedDelegations = computed(() =>
  folder.value
    ? delegations.value.filter((item) => item.folderId === folder.value!.id)
    : delegations.value,
);
const tasks = computed(() => {
  const items: { id: string; title: string }[] = [];
  if (!resourceFolder.value) items.push({ id: "choose", title: "选择文件夹" });
  if (canGrant.value || grants.value.length)
    items.push({ id: "people", title: "员工权限" });
  if (
    options.value?.itAdmin &&
    !props.documentId &&
    (!folder.value || (!folder.value.parentId && folder.value.departmentId))
  )
    items.push({ id: "managers", title: "部门负责人权限" });
  if (canCreate.value || canRename.value)
    items.push({
      id: "folders",
      title: folder.value ? "管理文件夹" : "新建顶层文件夹",
    });
  return items;
});
const activeTask = computed(
  () =>
    tasks.value.find((item) => item.id === task.value)?.id ||
    tasks.value[0]?.id,
);
const currentName = computed(
  () => props.documentName || folder.value?.name || "公盘",
);
async function listChoices(trail: Folder[], page = 1) {
  loading.value = true;
  error.value = "";
  if (page === 1) {
    pickerTrail.value = trail;
    choices.value = [];
    hasMoreChoices.value = false;
  }
  try {
    const result = await api<Page<Folder>>(
      `/drive/folders?${query({ space: "ALL", parentId: trail.at(-1)?.id, page })}`,
    );
    choices.value.push(...result.items);
    choicePage.value = page;
    hasMoreChoices.value = result.hasNext;
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    loading.value = false;
  }
}
async function load() {
  loading.value = true;
  error.value = "";
  denied.value = false;
  try {
    options.value = await api<Options>(
      `/drive/access-options?${query({ folderId: resourceFolder.value, keyword: keyword.value })}`,
    );
    if (!allowed.value.includes(grantAction.value))
      grantAction.value = allowed.value[0] || "";
    if (resourceFolder.value)
      grants.value = (
        await api<{ items: Grant[] }>(
          `/drive/resource-grants?${query({ resourceId: props.documentId || resourceFolder.value, resourceType: props.documentId ? "DOCUMENT" : "FOLDER" })}`,
        )
      ).items;
    if (options.value.itAdmin && !props.documentId && !folder.value?.parentId)
      delegations.value = (
        await api<{ items: Delegation[] }>("/admin/drive/delegations")
      ).items;
  } catch (failure) {
    if (failure instanceof ApiError && failure.status === 403)
      denied.value = true;
    else error.value = (failure as Error).message;
  } finally {
    loading.value = false;
  }
}
async function searchPeople() {
  if (!options.value || loading.value || busy.value) return;
  loading.value = true;
  error.value = "";
  try {
    const result = await api<Options>(
      `/drive/access-options?${query({ folderId: resourceFolder.value, keyword: keyword.value })}`,
    );
    options.value.people = result.people;
    if (!result.people.some((item) => item.id === person.value))
      person.value = "";
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    loading.value = false;
  }
}
const confirmations: Record<string, string> = {
  CREATE_FOLDER: "新建文件夹",
  RENAME_FOLDER: "重命名文件夹",
  RECYCLE_FOLDER: "将空文件夹移到回收站",
  CREATE_DELEGATION: "保存部门负责人的权限",
  REVOKE_DELEGATION: "撤销部门负责人的权限及其依赖授权",
  CREATE_GRANT: "保存员工权限",
  REVOKE_GRANT: "撤销员工权限规则",
};
async function run(
  path: string,
  method: string,
  body: unknown,
  id: string,
  type: string,
  action: string,
  version?: number,
  targetLabel = currentName.value,
) {
  busy.value = true;
  error.value = "";
  try {
    const password = await ask(
      `${confirmations[action]} · ${targetLabel}`,
    );
    if (!password) return;
    const result = await mutate<Folder>(
      path,
      method,
      body,
      id,
      type,
      action,
      password,
      version,
    );
    if (action === "CREATE_FOLDER" && !folder.value) {
      createdFolder.value = result;
      newFolderName.value = "";
      notice.value = "";
      emit("rootCreated", result);
      await listChoices([]);
      return;
    }
    notice.value = `${confirmations[action]}已完成。`;
    if (action === "CREATE_FOLDER") newFolderName.value = "";
    if (action === "CREATE_GRANT") person.value = reason.value = "";
    if (action === "RENAME_FOLDER" && pickedFolder.value)
      pickedFolder.value = { ...pickedFolder.value, ...result };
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
  }
}
function createFolder() {
  const parent = folder.value;
  return run(
    "/drive/folders",
    "POST",
    {
      parentId: parent?.id,
      zone: parent?.zone || zone.value,
      departmentId: parent ? parent.departmentId : department.value || null,
      name: newFolderName.value,
    },
    COLLECTION,
    "DRIVE_COLLECTION",
    "CREATE_FOLDER",
    undefined,
    `${currentName.value} / ${newFolderName.value}`,
  );
}
function grant() {
  if (!resourceFolder.value) return;
  return run(
    "/drive/resource-grants",
    "POST",
    {
      subjectId: person.value,
      resourceType: props.documentId ? "DOCUMENT" : "FOLDER",
      resourceId: props.documentId || resourceFolder.value,
      action: grantAction.value,
      effect: effect.value,
      delegationId: effective.value.find((item) =>
        item.allowedActions.includes(grantAction.value),
      )?.id,
      reason: reason.value,
    },
    resourceFolder.value,
    "FOLDER",
    "CREATE_GRANT",
    undefined,
    `${currentName.value} · ${options.value?.people.find((item) => item.id === person.value)?.name} · ${effect.value === "ALLOW" ? "允许" : "禁止"}${labels[grantAction.value]}`,
  );
}
watch(
  [resourceFolder, () => props.documentId],
  async () => {
    options.value = undefined;
    grants.value = [];
    delegations.value = [];
    createdFolder.value = undefined;
    name.value = folder.value?.name || "";
    newFolderName.value =
      folderReason.value =
      delegationReason.value =
      reason.value =
        "";
    keyword.value = person.value = department.value = notice.value = "";
    task.value = props.createMode && !pickedFolder.value ? "folders" : "";
    selectedActions.value = [...basicActions];
    effect.value = "ALLOW";
    grantAction.value = "UPLOAD";
    const spaceZones: Record<string, string> = {
      COMPANY_SHARED: "COMPANY_SHARED",
      OTHER_DEPARTMENT_SHARED: "DEPARTMENT_SHARED",
      OWN_INTERNAL: "DEPARTMENT_INTERNAL",
    };
    zone.value = spaceZones[props.initialSpace || ""] || "";
    department.value =
      props.initialSpace === "OWN_INTERNAL"
        ? profile.value?.user.departmentId || ""
        : props.initialSpace === "OTHER_DEPARTMENT_SHARED"
          ? props.initialDepartment || ""
          : "";
    await load();
    if (!resourceFolder.value && !error.value)
      await listChoices(pickerTrail.value);
  },
  { immediate: true },
);
onMounted(() => dialog.value?.showModal());
</script>
<template>
  <dialog
    ref="dialog"
    class="manage-shade"
    aria-labelledby="drive-manage-title"
    @click.self="!busy && emit('close')"
    @cancel.prevent="!busy && emit('close')"
  >
    <section
      class="manage-sheet panel flow-dialog-shell"
    >
      <header class="flow-dialog-header">
        <span class="flow-dialog-icon"
          ><Icon :name="documentId ? 'people' : 'folder'" :size="22"
        /></span>
        <div class="flow-dialog-title manage-title">
          <h2 id="drive-manage-title">
            {{ documentId ? "文件权限" : folder ? "文件夹设置" : "公盘设置" }}
          </h2>
          <p v-if="folder || documentId" class="target-name">
            {{ currentName }}
            <span v-if="folder">{{
              [folder.departmentName, spaces[folder.zone]]
                .filter(Boolean)
                .join(" · ")
            }}</span>
          </p>
        </div>
        <button
          type="button"
          class="icon-button"
          aria-label="关闭公盘设置"
          :disabled="busy"
          autofocus
          @click="emit('close')"
        >
          ×
        </button>
      </header>
      <div class="flow-dialog-body manage-body" :aria-busy="loading || busy">
        <button
          v-if="pickedFolder && !props.folder"
          type="button"
          class="text-button return-picker"
          :disabled="busy || loading"
          @click="pickedFolder = undefined"
        >
          ‹ 返回选择文件夹
        </button>
        <nav v-if="tasks.length > 1" class="task-tabs" aria-label="设置项目">
          <button
            v-for="item in tasks"
            :key="item.id"
            type="button"
            :class="{ active: activeTask === item.id }"
            :aria-pressed="activeTask === item.id"
            :disabled="busy || loading"
            @click="task = item.id"
          >
            {{ item.title }}
          </button>
        </nav>
        <p v-if="error" class="form-error" role="alert">{{ error }}</p>
        <p v-if="notice" class="save-notice" role="status">{{ notice }}</p>
        <p v-if="loading" class="muted" role="status">正在读取设置…</p>

        <section v-if="activeTask === 'choose'" class="manage-card">
          <h3>选择要设置的文件夹</h3>
          <nav class="picker-path" aria-label="选择文件夹的位置">
            <button
              type="button"
              class="text-button"
              :disabled="busy || loading || !pickerTrail.length"
              @click="listChoices([])"
            >
              公盘
            </button>
            <template
              v-for="(ancestor, index) in pickerTrail"
              :key="ancestor.id"
            >
              <span>›</span>
              <button
                type="button"
                class="text-button"
                :disabled="busy || loading || index === pickerTrail.length - 1"
                @click="listChoices(pickerTrail.slice(0, index + 1))"
              >
                {{ ancestor.name }}
              </button>
            </template>
          </nav>
          <ul v-if="choices.length" class="folder-list">
            <li v-for="item in choices" :key="item.id">
              <Icon name="folder" :size="20" />
              <div class="folder-label">
                <strong>{{ item.name }}</strong
                ><small>{{
                  [item.departmentName, spaces[item.zone]]
                    .filter(Boolean)
                    .join(" · ")
                }}</small>
              </div>
              <button
                type="button"
                class="text-button"
                :aria-label="'查看' + item.name + '的子文件夹'"
                :disabled="loading || busy"
                @click="listChoices([...pickerTrail, item])"
              >
                查看下一级
              </button>
              <button
                type="button"
                class="secondary"
                :aria-label="'设置' + item.name"
                :disabled="loading || busy"
                @click="pickedFolder = item"
              >
                设置
              </button>
            </li>
          </ul>
          <p v-else-if="!loading && !error" class="muted">
            {{
              pickerTrail.length
                ? "此处没有可见的子文件夹。"
                : "当前没有可见的顶层文件夹。"
            }}
          </p>
          <button
            v-if="hasMoreChoices"
            type="button"
            class="secondary"
            :disabled="loading || busy"
            @click="listChoices(pickerTrail, choicePage + 1)"
          >
            加载更多文件夹
          </button>
        </section>

        <template v-if="activeTask === 'folders' && options">
          <form v-if="canCreate" @submit.prevent="createFolder">
            <h3>
              <Icon name="folder" :size="18" />{{
                folder ? "新建子文件夹" : "新建顶层文件夹"
              }}
            </h3>
            <p v-if="folder" class="muted card-description">
              新文件夹将建在「{{
                folder.name
              }}」中，沿用它的所属部门和资料空间。
            </p>
            <div class="field-row" :class="{ 'create-fields': !folder }">
              <label
                >文件夹名称<input
                  v-model="newFolderName"
                  placeholder="例如：项目资料"
                  maxlength="128"
                  required
              /></label>
              <template v-if="!folder">
                <label
                  >所属部门<select v-model="department" :required="zone !== 'COMPANY_SHARED'">
                    <option value="">{{ zone === 'COMPANY_SHARED' ? '公司公用（不指定部门）' : '选择部门' }}</option>
                    <option
                      v-for="item in options.departments"
                      :key="item.id"
                      :value="item.id"
                    >
                      {{ item.name }}
                    </option>
                  </select></label
                >
                <label
                  >资料空间<select v-model="zone" required>
                    <option value="">选择资料空间</option>
                    <option
                      v-for="(label, code) in spaces"
                      :key="code"
                      :value="code"
                    >
                      {{ label }}
                    </option>
                  </select></label
                >
              </template>
            </div>
            <p v-if="!folder && zone" class="muted">
              {{
                zone === "DEPARTMENT_INTERNAL"
                  ? "部门内部用于存放本部门资料，按系统权限开放给有权人员。"
                  : "这个空间用于共享资料。员工默认可按系统权限查看和下载，上传权限单独设置。"
              }}
            </p>
            <div class="form-actions">
              <template v-if="createdFolder">
                <span class="created-folder" role="status"
                  >已创建「{{ createdFolder.name }}」</span
                >
                <button
                  type="button"
                  class="secondary"
                  :disabled="busy || loading"
                  @click="pickedFolder = createdFolder"
                >
                  设置权限
                </button>
                <button
                  type="button"
                  class="secondary"
                  :disabled="busy || loading"
                  @click="emit('openFolder', createdFolder)"
                >
                  查看文件夹
                </button>
              </template>
              <button class="primary" :disabled="busy || loading">
                <Icon name="plus" :size="16" />创建文件夹
              </button>
            </div>
          </form>
          <form
            v-if="canRename && folder"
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
            <h3>重命名或回收文件夹</h3>
            <div class="field-row">
              <label
                >文件夹新名称<input v-model="name" required maxlength="128"
              /></label>
              <label
                >操作原因<input
                  v-model="folderReason"
                  required
                  maxlength="1000"
              /></label>
            </div>
            <p class="muted">
              只能回收空文件夹。有子文件夹、文件、历史版本或正在上传的文件时，需要先处理这些内容。
            </p>
            <div class="form-actions">
              <button
                class="secondary"
                type="button"
                :disabled="busy || loading || !folderReason.trim()"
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
                移到回收站
              </button>
              <button
                class="primary"
                :disabled="busy || loading || name.trim() === folder.name"
              >
                保存新名称
              </button>
            </div>
          </form>
        </template>

        <template v-if="activeTask === 'managers' && options?.itAdmin">
          <form
            v-if="folder && !scopedDelegations.length"
            @submit.prevent="
              run(
                '/admin/drive/delegations',
                'POST',
                {
                  departmentId: folder.departmentId,
                  folderId: folder.id,
                  roleId: options.managerRoleId,
                  allowedActions: selectedActions,
                  reason: delegationReason,
                },
                COLLECTION,
                'DRIVE_COLLECTION',
                'CREATE_DELEGATION',
              )
            "
          >
            <h3>给本部门公盘负责人设置权限</h3>
            <p class="muted">
              所选权限适用于「{{
                folder.name
              }}」及其下级文件夹。负责人可在获准的范围内为员工设置个人权限。
            </p>
            <div class="choices">
              <label v-for="action in basicActions" :key="action"
                ><input
                  v-model="selectedActions"
                  type="checkbox"
                  :value="action"
                />{{ labels[action] }}</label
              >
            </div>
            <details class="other-actions">
              <summary>
                更多权限{{
                  selectedActions.some((value) => otherActions.includes(value))
                    ? "（已勾选）"
                    : ""
                }}
              </summary>
              <div class="choices">
                <label v-for="action in otherActions" :key="action"
                  ><input
                    v-model="selectedActions"
                    type="checkbox"
                    :value="action"
                  />{{ delegateLabels[action] }}</label
                >
              </div>
            </details>
            <label
              >设置原因<input
                v-model="delegationReason"
                required
                maxlength="1000"
            /></label>
            <div class="form-actions">
              <button
                class="primary"
                :disabled="busy || loading || !selectedActions.length"
              >
                保存负责人权限
              </button>
            </div>
          </form>
          <section class="manage-card">
            <h3>
              {{ folder ? "本文件夹的负责人权限" : "已设置的部门负责人权限" }}
            </h3>
            <p v-if="!scopedDelegations.length" class="muted">
              {{
                folder
                  ? "尚未给此文件夹设置负责人权限。"
                  : "还没有负责人权限记录。选择一个部门的顶层文件夹即可设置。"
              }}
            </p>
            <template v-else>
              <p class="muted">撤销后，依赖这项委托的操作也会失效。</p>
              <table>
                <thead>
                  <tr>
                    <th>部门 / 文件夹</th>
                    <th>负责人权限</th>
                    <th>操作</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="item in scopedDelegations" :key="item.id">
                    <td>{{ item.departmentName }} / {{ item.folderName }}</td>
                    <td>
                      {{
                        item.allowedActions
                          .map((a) => delegateLabels[a])
                          .join("、")
                      }}
                    </td>
                    <td>
                      <button
                        type="button"
                        class="text-button"
                        :disabled="busy || loading"
                        @click="
                          run(
                            `/admin/drive/delegations/${item.id}`,
                            'DELETE',
                            {},
                            item.id,
                            'DRIVE_DELEGATION',
                            'REVOKE_DELEGATION',
                            item.version,
                            `${item.departmentName} / ${item.folderName}`,
                          )
                        "
                      >
                        撤销委托
                      </button>
                    </td>
                  </tr>
                </tbody>
              </table>
            </template>
          </section>
        </template>

        <template v-if="activeTask === 'people' && options">
          <form
            v-if="canGrant"
            id="drive-person-grant"
            class="manage-grant"
            @submit.prevent="grant"
          >
            <h3>给员工设置权限</h3>
            <p class="muted card-description">
              {{
                documentId
                  ? "权限只针对当前文件。"
                  : "权限针对当前文件夹及其下级内容。"
              }}删除、移动和恢复只适用于员工自己上传的文件。
            </p>
            <div class="field-row">
              <label
                >查找员工<input
                  v-model="keyword"
                  placeholder="输入姓名或工号"
                  maxlength="100"
                  @keydown.enter.prevent="searchPeople"
              /></label>
              <button
                type="button"
                class="secondary"
                :disabled="loading || busy"
                @click="searchPeople"
              >
                查找
              </button>
              <label
                >选择员工<select v-model="person" required>
                  <option value="">请选择</option>
                  <option
                    v-for="item in options.people"
                    :key="item.id"
                    :value="item.id"
                  >
                    {{ item.name }} · {{ item.employeeNo }}
                  </option>
                </select></label
              >
            </div>
            <p v-if="!options.people.length" class="muted">
              没有找到匹配的员工，请试试姓名或工号。
            </p>
            <div class="field-row">
              <label
                >文件操作<select v-model="grantAction" required>
                  <option v-for="item in allowed" :key="item" :value="item">
                    {{ labels[item] }}
                  </option>
                </select></label
              >
              <label
                >权限设置<select v-model="effect">
                  <option value="ALLOW">允许</option>
                  <option value="DENY">明确禁止</option>
                </select></label
              >
            </div>
            <label
              >设置原因<input v-model="reason" maxlength="1000" required
            /></label>
            <div class="form-actions">
              <button class="primary" :disabled="busy || loading">
                保存员工权限
              </button>
            </div>
          </form>
          <section class="manage-card">
            <h3>
              当前账号可见的直接授权
            </h3>
            <p class="muted">这里只列出直接设置在此{{ documentId ? "文件" : "文件夹" }}上的可见规则。实际访问还取决于资料空间默认权限及上级文件夹的授权。</p>
            <p v-if="!grants.length" class="muted">当前账号没有可见的直接授权记录。</p>
            <table v-else>
              <thead>
                <tr>
                  <th>员工</th>
                  <th>权限</th>
                  <th>允许或禁止</th>
                  <th>操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="item in grants" :key="item.id">
                  <td>{{ item.subjectName }}</td>
                  <td>{{ labels[item.action] }}</td>
                  <td>{{ item.effect === "ALLOW" ? "允许" : "明确禁止" }}</td>
                  <td>
                    <button
                      v-if="
                        effective.some(
                          (d) =>
                            d.id === item.delegationId &&
                            d.allowedActions.includes(item.action),
                        )
                      "
                      type="button"
                      class="text-button"
                      :disabled="busy || loading"
                      @click="
                        run(
                          `/drive/resource-grants/${item.id}`,
                          'DELETE',
                          {},
                          item.id,
                          'DRIVE_GRANT',
                          'REVOKE_GRANT',
                          item.version,
                          `${currentName} · ${item.subjectName} · ${labels[item.action]}`,
                        )
                      "
                    >
                      撤销规则</button
                    ><span v-else>只读</span>
                  </td>
                </tr>
              </tbody>
            </table>
          </section>
        </template>
        <p
          v-if="
            resourceFolder && !loading && !error && (denied || !tasks.length)
          "
          class="scope-hint"
          role="status"
        >
          当前账号在此处没有可配置的权限。个人授权由获得相应委托的部门公盘负责人办理。
        </p>
      </div>
      <footer class="flow-dialog-footer">
        <button
          type="button"
          class="secondary"
          :disabled="busy"
          @click="emit('close')"
        >
          关闭
        </button>
      </footer>
    </section>
  </dialog>
</template>
<style scoped>
.manage-shade {
  position: fixed;
  inset: 0;
  box-sizing: border-box;
  width: 100%;
  height: 100%;
  max-width: none;
  max-height: none;
  margin: 0;
  border: 0;
  color: inherit;
  z-index: 80;
  display: grid;
  place-items: center;
  padding: 16px;
  background: transparent;
}
.manage-shade::backdrop { background: #172b3b60; }
.manage-sheet {
  width: min(800px, 100%);
  max-height: calc(100dvh - 32px);
  padding: 0;
  overflow: hidden;
  border-radius: 12px;
  box-shadow: 0 20px 80px #152d4533;
}
.manage-title p {
  margin: 5px 0 0;
  overflow-wrap: anywhere;
}
.target-name {
  font-size: 14px;
}
.target-name span,
.folder-label small {
  font-size: 12px;
  color: var(--text-secondary);
}
.target-name span {
  margin-inline-start: 8px;
}
.manage-body {
  grid-auto-rows: max-content;
  gap: 14px;
}
.manage-body > p,
.manage-card > p {
  margin: 0;
}
.return-picker {
  justify-self: start;
}
.task-tabs,
.picker-path,
.form-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.task-tabs {
  border-bottom: 1px solid var(--line);
}
.task-tabs button {
  padding: 8px 12px;
  border: 0;
  border-bottom: 2px solid transparent;
  background: transparent;
  color: var(--text-secondary);
}
.task-tabs .active {
  color: var(--brand);
  border-bottom-color: var(--brand);
  font-weight: 650;
}
.manage-body > form,
.manage-card {
  min-width: 0;
  padding: 16px;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: var(--surface);
}
.manage-body h3 {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0 0 12px;
  font-size: 15px;
}
.manage-body h3 .p-icon,
.folder-list .p-icon {
  color: var(--brand);
}
.manage-body .muted,
.scope-hint {
  font-size: 13px;
}
.save-notice {
  color: var(--brand);
}
.manage-card p + table {
  margin-top: 10px;
}
.card-description {
  margin: 0 0 12px;
}
.manage-sheet label {
  display: grid;
  min-width: 0;
  gap: 6px;
  margin: 0;
  font-size: 13px;
}
.manage-sheet form > label {
  margin-top: 12px;
}
.field-row {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  align-items: end;
  gap: 14px;
  margin: 14px 0;
}
.create-fields {
  grid-template-columns: 1.2fr 1fr 1fr;
}
.field-row:has(> button) {
  grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr);
}
.form-actions {
  justify-content: flex-end;
  margin-top: 16px;
}
.created-folder {
  margin-inline-end: auto;
  overflow-wrap: anywhere;
}
.choices {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(155px, 1fr));
  gap: 12px;
  padding: 10px 0;
}
.choices label {
  display: flex;
  align-items: center;
  gap: 6px;
}
.choices input {
  flex: none;
}
.other-actions {
  margin: 6px 0;
}
.other-actions summary {
  cursor: pointer;
  color: var(--brand);
}
.picker-path {
  margin-bottom: 10px;
  color: var(--text-secondary);
}
.picker-path button {
  height: auto;
  padding: 2px 0;
}
.picker-path button:disabled {
  opacity: 1;
  color: var(--text-secondary);
}
.folder-list {
  margin: 0;
  padding: 0;
  list-style: none;
}
.folder-list li {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto auto;
  align-items: center;
  gap: 12px;
  border-top: 1px solid var(--line);
  padding: 8px 0;
}
.folder-label {
  display: grid;
  gap: 3px;
  overflow-wrap: anywhere;
}
.folder-label strong {
  font-weight: 550;
}
.manage-sheet table {
  width: 100%;
  table-layout: fixed;
  border-collapse: collapse;
}
.manage-sheet th,
.manage-sheet td {
  padding: 10px 8px;
  border-bottom: 1px solid var(--line);
  text-align: start;
  overflow-wrap: anywhere;
  font-size: 13px;
  white-space: normal;
}
.manage-sheet th {
  background: var(--surface-muted);
  font-weight: 550;
}
.manage-sheet th:last-child {
  width: 83px;
}
@media (max-width: 640px) {
  .manage-shade {
    padding: 8px;
  }
  .manage-sheet {
    max-height: calc(100dvh - 16px);
  }
  .manage-body {
    padding: 12px;
  }
  .field-row,
  .create-fields,
  .field-row:has(> button) {
    grid-template-columns: minmax(0, 1fr);
  }
  .field-row > button {
    justify-self: start;
  }
  .folder-list li {
    grid-template-columns: minmax(0, 1fr) auto;
    gap: 6px;
  }
  .folder-list .p-icon {
    display: none;
  }
  .folder-label {
    grid-column: 1 / -1;
  }
  .folder-list button {
    justify-self: start;
  }
  .manage-sheet th,
  .manage-sheet td {
    padding: 8px 3px;
    font-size: 12px;
  }
  .manage-sheet th:last-child {
    width: 65px;
  }
}
</style>
