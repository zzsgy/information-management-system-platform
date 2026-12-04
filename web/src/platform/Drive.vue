<script setup lang="ts">
import ConfirmedDateField from "../components/ConfirmedDateField.vue";
import EmptyState from "./EmptyState.vue";
import { computed, onMounted, onUnmounted, ref } from "vue";
import { ApiError, api, query, profile, dateTime, type Department, type Page } from "./api";
import Icon from "../preview/PlatformIcon.vue";
import DriveFilePanel from "./DriveFilePanel.vue";
import DriveRecycle from "./DriveRecycle.vue";
import DriveManagement from "./DriveManagement.vue";
import DateRangePreset from "./DateRangePreset.vue";
import DocumentReader from "./DocumentReader.vue";
import DrivePendingUploads from "./DrivePendingUploads.vue";
import { driveAccept, uploadDrive } from "./driveUpload";
import { isDrivePreviewable } from "./drivePreview";

/** 只接收服务端已投影的业务目录，不保存存储键或实体路径。 */
interface Folder {
  departmentId: string | null;
  departmentName?: string | null;
  parentId: string | null;
  rowVersion: number;
  canManage: boolean;
  /** 目录标识。 */ id: string;
  /** 显示名称。 */ name: string;
  /** 区域。 */ zone: string;
  /** 当前上传允许。 */ canUpload: boolean;
}
/** 正式文档摘要；待检测对象不会进入此列表。 */
interface Document {
  /** 文档标识。 */ id: string;
  /** 显示名称。 */ name: string;
  /** 创建时刻。 */ createdAt: string;
  rowVersion: number;
  folderId: string;
  folderName?: string | null;
  uploadedByName: string;
  collaborationEnabled: boolean;
  actions: string[];
  /** 当前版本。 */ currentVersion: {
    /** 版本标识。 */ id: string;
    versionNo: number;
    /** 文件字节数。 */ byteSize: number;
    /** 已核验类型。 */ mediaType: string;
  };
}
/** 本人预览状态，页数与失效时刻来自服务端。 */
interface Preview {
  /** 会话标识。 */ previewId: string;
  /** 处理状态。 */ state: string;
  /** 实际页数。 */ pageCount: number;
}
/** 目录、文档和分页独立维护，当前层不加载整棵公司文件树。 */
const folders = ref<Folder[]>([]),
  selected = ref<Folder | null>(null),
  documents = ref<Document[]>([]),
  trail = ref<Folder[]>([]),
  page = ref(1),
  total = ref(0);
const error = ref(""),
  notice = ref(""),
  busy = ref(false),
  progress = ref<number | null>(0),
  uploadLabel = ref("");
/** 同一组件最多一个上传，文件选择器限制浏览器摘要内存规模。 */
const picker = ref<HTMLInputElement | null>(null);
const pendingUploads = ref<InstanceType<typeof DrivePendingUploads>>();
const detailId = ref(""),
  recycle = ref(false),
  management = ref(false),
  createMode = ref(false);
const entry = new URLSearchParams(location.hash.split("?")[1]);
const defaultSpace = profile.value?.user.departmentId ? "OWN_INTERNAL" : "COMPANY_SHARED";
const space = ref(entry.has("keyword") ? "ALL" : defaultSpace);
const spaceGroups = [
  { value: "OWN_INTERNAL", label: "本部门内部", icon: "lock" },
  { value: "COMPANY_SHARED", label: "企业共享", icon: "grid" },
  { value: "OTHER_DEPARTMENT_SHARED", label: "其他部门共享", icon: "people" },
  { value: "ALL", label: "全部可见", icon: "eye" },
];
const spaceLabel = computed(() => spaceGroups.find(group => group.value === space.value)?.label);
const sharedDepartment = ref(""),
  sharedDepartments = ref<Pick<Department, "id" | "name">[]>([]);
const sharedDepartmentName = computed(() => sharedDepartments.value.find(item => item.id === sharedDepartment.value)?.name);
const emptyFilters = { keyword: "", fileType: "", uploader: "", folderName: "", uploadedFrom: "", uploadedTo: "" };
const filters = ref({ ...emptyFilters, keyword: entry.get("keyword")?.slice(0, 100) || "" });
const applied = ref({ ...filters.value });
const advanced = ref(false);
const filtering = computed(() => Object.values(applied.value).some(Boolean));
const appliedLabels = computed(() => {
  const { keyword, fileType, uploader, folderName, uploadedFrom, uploadedTo } = applied.value;
  return [
    keyword && `文件名“${keyword}”`, fileType && fileType.toUpperCase(),
    uploader && `上传人“${uploader}”`, folderName && `所在文件夹“${folderName}”`,
    uploadedFrom && `自 ${uploadedFrom}`, uploadedTo && `至 ${uploadedTo}`,
  ].filter(Boolean).join(" · ");
});
const locationLabel = computed(() => selected.value?.name || sharedDepartmentName.value || spaceLabel.value);
const searchScope = computed(() => selected.value ? "当前文件夹（仅本层）" : space.value === "ALL" ? "全部可见文件" : "当前空间（含子文件夹）");
/** 直接获得文件权限的人，可能看不到它的上级目录。全部可见始终提供跨目录文件列表。 */
const allFolders = ref(false);
const showFolders = computed(() => !filtering.value && (space.value !== "ALL" || !!selected.value || allFolders.value));
const listFiles = computed(() => !!selected.value || (space.value === "ALL" && !allFolders.value) || filtering.value);
const folderPage = ref(1),
  folderTotal = ref(0),
  moreFolders = ref(false),
  loadingFolders = ref(false),
  loadingFiles = ref(false);
const canCreateRoot = computed(() => profile.value?.actions.includes("DRIVE.ROLES_MANAGE") &&
  profile.value.roles.some(role => ["PLATFORM", "DRIVE"].includes(role.module) && role.code === "IT_ADMIN"));
const canManage = computed(() => canCreateRoot.value || selected.value?.canManage ||
  profile.value?.roles.some(role => role.module === "DRIVE" && role.code === "DEPARTMENT_MANAGER"));
const emptyHint = computed(() => {
  if (filtering.value) return "可以更换文件名或清除筛选。";
  if (selected.value?.canUpload) return "点击上方「上传文件」添加第一份资料。";
  if (!selected.value && showFolders.value && canCreateRoot.value) return "点击上方「新建文件夹」开始整理资料。";
  if (!selected.value && space.value !== "ALL") return "也可以到「全部可见」查看单独授权给你的文件。";
});
function showSettings(create = false) {
  createMode.value = create;
  management.value = true;
}
const uploadAbort = new AbortController();
/** 阅读会话元数据与连续阅读器分开，正文由阅读器按可见范围加载。 */
const reading = ref<Document | null>(null),
  preview = ref<Preview | null>(null),
  readingBusy = ref(false),
  readingMessage = ref("正在准备文档…");
/** 导航序号阻止较慢的旧请求覆盖新目录或已关闭的阅读窗口。 */
let generation = 0,
  documentRequest = 0,
  readerGeneration = 0,
  alive = true,
  refreshTimer: ReturnType<typeof setInterval> | undefined;
/** 文件大小统一按二进制单位显示。 */
function size(value: number) {
  if (value < 1024) return `${value} B`;
  if (value < 1048576) return `${(value / 1024).toFixed(1)} KB`;
  return `${(value / 1048576).toFixed(1)} MB`;
}
/** 目录和文件列表使用同一空间及部门条件。 */
function listFolders(parentId?: string, page = 1) {
  return api<Page<Folder>>(
    `/drive/folders?${query({ parentId, space: space.value, departmentId: sharedDepartment.value, page })}`,
  );
}
/** 组织选择器和浏览目录分别取数；组织条目不授予文件权限。 */
async function loadDepartments(current: number) {
  const options: typeof sharedDepartments.value = [];
  for (let number = 1; ; number++) {
    const result = await api<Page<{ selector: Pick<Department, "id" | "name"> }>>(
      `/admin/departments?${query({ projection: "SELECTOR", purpose: "DRIVE_SHARED_FILTER", page: number, pageSize: 100 })}`,
    );
    if (current !== generation || !alive) return;
    options.push(...result.items.map(item => item.selector));
    if (!result.hasNext) break;
  }
  sharedDepartments.value = options.filter(item => item.id !== profile.value?.user.departmentId)
    .sort((a, b) => a.name.localeCompare(b.name, "zh-CN"));
}
async function listFolderPage(number: number, current: number) {
  loadingFolders.value = true;
  try {
    const result = await listFolders(selected.value?.id, number);
    if (current !== generation || !alive) return;
    folders.value = number === 1 ? result.items : [...folders.value, ...result.items];
    folderTotal.value = result.total;
    moreFolders.value = result.hasNext;
    folderPage.value = number;
  } finally {
    if (current === generation && alive) loadingFolders.value = false;
  }
}
async function nextFolders() {
  const current = generation;
  if (loadingFolders.value) return;
  try {
    await listFolderPage(folderPage.value + 1, current);
  } catch (failure) {
    if (current === generation && alive) error.value = (failure as Error).message;
  }
}
/** 切换位置就清空旧行；导航和搜索各自标记请求，避免慢响应覆盖当前位置。 */
async function open(folder: Folder | null) {
  const current = ++generation;
  selected.value = folder;
  recycle.value = false;
  documents.value = [];
  folders.value = [];
  total.value = folderTotal.value = 0;
  moreFolders.value = false;
  error.value = "";
  page.value = folderPage.value = 1;
  loadingFolders.value = false;
  try {
    await Promise.all([
      (folder || space.value !== "ALL" || allFolders.value) ? listFolderPage(1, current) : undefined,
      load(),
      !folder && space.value === "OTHER_DEPARTMENT_SHARED" && !sharedDepartments.value.length
        ? loadDepartments(current) : undefined,
    ]);
  } catch (failure) {
    if (current === generation && alive) error.value = (failure as Error).message;
  }
}
function clearFields() {
  filters.value = { ...emptyFilters };
  applied.value = { ...emptyFilters };
  advanced.value = false;
}
function enter(folder: Folder) {
  clearFields();
  trail.value.push(folder);
  void open(folder);
}
function back(index: number) {
  clearFields();
  trail.value = trail.value.slice(0, index + 1);
  void open(trail.value.at(-1) || null);
}
function spaceRoot() {
  sharedDepartment.value = "";
  back(-1);
}
const canGoUp = computed(() => !!trail.value.length || !!sharedDepartment.value);
function goUp() {
  if (trail.value.length) back(trail.value.length - 2);
  else spaceRoot();
}
function changeSpace(value: string, browseFolders = false) {
  space.value = value;
  allFolders.value = browseFolders;
  sharedDepartments.value = [];
  spaceRoot();
}
function managementChanged(update?: { id: string; name: string; rowVersion: number } | null) {
  if (update === null) {
    back(-1);
    return;
  }
  if (update && selected.value?.id === update.id) {
    selected.value = { ...selected.value, ...update };
    trail.value = trail.value.map(folder => folder.id === update.id ? { ...folder, ...update } : folder);
  }
  void open(selected.value);
}
function revealCreatedFolder(folder: Pick<Folder, "name">) {
  changeSpace("ALL", true);
  notice.value = `已创建文件夹「${folder.name}」。`;
}
/** 顶层目录按名称分页，新建项未必在第一页；进入时使用服务端返回的当前权限。 */
async function openCreatedFolder(created: Pick<Folder, "id" | "name" | "departmentId" | "zone">) {
  management.value = false;
  const current = generation;
  try {
    for (let number = 1; ; number++) {
      const result = await api<Page<Folder>>(
        `/drive/folders?${query({ space: "ALL", departmentId: created.departmentId ?? undefined, zone: created.zone, page: number })}`,
      );
      if (current !== generation || !alive) return;
      const folder = result.items.find(item => item.id === created.id);
      if (folder) { enter(folder); return; }
      if (!result.hasNext) break;
    }
    error.value = `已创建「${created.name}」，当前账号无法查看该文件夹。`;
  } catch (failure) {
    if (current === generation && alive) error.value = (failure as Error).message;
  }
}
async function load() {
  const current = generation;
  const request = ++documentRequest;
  if (!listFiles.value) {
    documents.value = [];
    total.value = 0;
    loadingFiles.value = false;
    return;
  }
  loadingFiles.value = true;
  try {
    const result = await api<Page<Document> & { folderCanUpload: boolean }>(
      `/drive/documents?${query({ folderId: selected.value?.id, space: space.value, departmentId: sharedDepartment.value, ...applied.value, page: page.value, pageSize: 20 })}`,
    );
    if (current !== generation || request !== documentRequest || !alive) return;
    documents.value = result.items;
    total.value = result.total;
    if (selected.value) selected.value.canUpload = result.folderCanUpload;
  } catch (failure) {
    if (current === generation && request === documentRequest && alive) {
      documents.value = [];
      total.value = 0;
      if (selected.value) selected.value.canUpload = false;
      error.value = (failure as Error).message;
    }
  } finally {
    if (current === generation && request === documentRequest && alive) loadingFiles.value = false;
  }
}
function search() {
  applied.value = { ...filters.value, keyword: filters.value.keyword.trim(),
    uploader: filters.value.uploader.trim(), folderName: filters.value.folderName.trim() };
  error.value = "";
  documents.value = [];
  total.value = 0;
  page.value = 1;
  void load();
}
function resetSearch() {
  clearFields();
  search();
}
/** 阅读任务只报告预览结果，不把服务故障当作上传或发布失败。 */
async function waitJob(id: string, current: number) {
  for (
    let attempt = 0;
    attempt < 180 && alive && current === readerGeneration;
    attempt++
  ) {
    const task = await api<{
      state: string;
      errorCode: string;
      errorMessage?: string;
      requestId?: string;
      result: { previewId: string } | null;
    }>(`/jobs/${id}`, {}, false);
    if (!alive || current !== readerGeneration) return null;
    if (task.state === "SUCCEEDED") return task.result;
    if (task.errorCode === "FILE_WORKER_DISABLED" || ["FAILED", "CANCELLED", "UNKNOWN"].includes(task.state))
      throw new ApiError(task.errorCode || "PREVIEW_FAILED",
        `${task.errorMessage || "文档预览生成失败，请联系 IT 管理员"}。文件已发布，无需重新上传。\n任务编号：${id}`,
        task.requestId);

    readingMessage.value = task.state === "RUNNING" ? "正在生成文档预览…" : "正在排队准备预览…";
    // 首次排队时间较短，快速确认就绪。长任务逐步降低查询频率。
    const delay = attempt < 6 ? 300 : attempt < 20 ? 750 : 2000;
    await new Promise((resolve) => setTimeout(resolve, delay));
  }
  if (!alive || current !== readerGeneration) return null;
  throw new Error(
    "阅读预览仍在处理中，请稍后重新打开。文件已发布，无需重新上传。",
  );
}
/** 当前选择的目录固定为上传上下文，检测通过后再正式发布。 */
async function upload(event: Event) {
  const input = event.target as HTMLInputElement,
    file = input.files?.[0],
    folder = selected.value;
  input.value = "";
  if (!file || !folder) return;
  busy.value = true;
  error.value = "";
  notice.value = "";
  progress.value = 0;
  try {
    const uploadId = await uploadDrive(
      file,
      folder.id,
      "DRIVE_FILE",
      (label, value) => {
        uploadLabel.value = label;
        progress.value = value;
      },
      uploadAbort.signal,
    );
    if (!alive) return;
    await api("/drive/documents", {
      method: "POST",
      headers: { "X-Operation-Id": uploadId },
      body: JSON.stringify({
        folderId: folder.id,
        uploadSessionId: uploadId,
        name: file.name,
      }),
    });
    notice.value = "文件校验完成并已发布。";
    await load();
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
    uploadLabel.value = "";
    if (alive) void pendingUploads.value?.refresh();
  }
}
function closeReader() {
  readerGeneration++;
  reading.value = null;
  preview.value = null;
}
/** 阅读创建和元数据准备均来自真实接口，不在浏览器解析原件。 */
async function read(document: Document) {
  closeReader();
  // 旧预览准备失败也不能关闭用户随后打开的新文档。
  const current = readerGeneration;
  reading.value = document;
  readingBusy.value = true;
  readingMessage.value = "正在准备文档…";
  error.value = "";
  notice.value = "";
  try {
    const task = await api<{ jobId: string; previewId?: string }>(
      `/drive/documents/${document.id}/previews`,
      {
        method: "POST",
        headers: { "X-Operation-Id": crypto.randomUUID() },
        body: JSON.stringify({ versionId: document.currentVersion.id }),
      },
    );
    const result = task.previewId ? { previewId: task.previewId } : await waitJob(task.jobId, current);
    if (
      current !== readerGeneration ||
      reading.value?.id !== document.id ||
      !result
    )
      return;
    const manifest = await api<Preview>(
      `/drive/documents/${document.id}/previews/${result.previewId}`,
      {},
      false,
    );
    if (current !== readerGeneration || !alive) return;
    preview.value = manifest;
  } catch (failure) {
    if (current === readerGeneration) {
      closeReader();
      error.value = (failure as Error).message;
    }
  } finally {
    if (current === readerGeneration) readingBusy.value = false;
  }
}
/** Windows 的 Alt+↑ 返回当前文件夹的上一级，输入控件和弹窗保留自己的快捷键。 */
function onExplorerKey(event: KeyboardEvent) {
  if (!event.altKey || event.key !== "ArrowUp" || !canGoUp.value ||
      recycle.value || management.value || detailId.value || reading.value) return;
  if (event.target instanceof Element && event.target.closest("input, select, textarea, [contenteditable=true], [role=dialog]")) return;
  event.preventDefault();
  goUp();
}
/** 状态轮询只用于及时清屏，服务端每次交付的实时授权才是权限边界。 */
onMounted(() => {
  window.addEventListener("keydown", onExplorerKey);
  void open(null);
  refreshTimer = setInterval(async () => {
    if (!preview.value) return;
    const watched = preview.value.previewId;
    try {
      await api(
        `/drive/documents/${reading.value?.id}/previews/${preview.value.previewId}`,
        {},
        false,
      );
    } catch (failure) {
      if (preview.value?.previewId === watched) {
        closeReader();
        error.value = (failure as Error).message;
      }
    }
  }, 5000);
});
onUnmounted(() => {
  window.removeEventListener("keydown", onExplorerKey);
  alive = false;
  uploadAbort.abort();
  generation++;
  closeReader();
  if (refreshTimer) clearInterval(refreshTimer);
});
</script>

<template>
  <header class="page-heading"><h1>企业公盘</h1></header>
  <p v-if="error" class="form-error" role="alert">{{ error }}</p>
  <p v-if="notice" class="drive-notice" role="status">{{ notice }}</p>
  <section class="panel explorer" aria-label="公盘文件浏览器">
    <nav class="explorer-sidebar" aria-label="公盘位置">
      <h2>资料空间</h2>
      <button v-for="group in spaceGroups" :key="group.value" type="button"
        :class="{ current: !recycle && space === group.value }"
        :aria-current="!recycle && space === group.value ? 'location' : undefined"
        @click="changeSpace(group.value)">
        <Icon :name="group.icon" :size="18" />{{ group.label }}
      </button>
      <button class="recycle-entry" :class="{ current: recycle }"
        :aria-current="recycle ? 'location' : undefined" @click="recycle = true; detailId = ''">
        <Icon name="trash" :size="18" />回收站
      </button>
    </nav>
    <div class="explorer-main">
      <template v-if="recycle">
        <DriveRecycle @changed="load" />
      </template>
      <template v-else>
        <header class="explorer-header">
          <div class="address-row">
            <button class="secondary up-button" type="button" title="返回上一级 (Alt+↑)" aria-label="返回上一级" aria-keyshortcuts="Alt+ArrowUp"
              :disabled="!canGoUp" @click="goUp"><Icon name="arrow" :size="17" /></button>
            <nav aria-label="当前公盘目录" class="address-bar">
              <Icon name="folder" :size="17" />
              <button @click="spaceRoot" :aria-current="!canGoUp ? 'location' : undefined">{{ spaceLabel }}</button>
              <template v-if="sharedDepartmentName">
                <Icon name="chevron" :size="13" /><button @click="back(-1)" :aria-current="!trail.length ? 'location' : undefined">{{ sharedDepartmentName }}</button>
              </template>
              <template v-for="(folder, index) in trail" :key="folder.id">
                <Icon name="chevron" :size="13" />
                <button @click="back(index)" :aria-current="index === trail.length - 1 ? 'location' : undefined">{{ folder.name }}</button>
              </template>
            </nav>
            <form class="name-search" aria-label="公盘文件搜索" @submit.prevent="search">
              <input v-model="filters.keyword" type="search" maxlength="200" aria-label="按文件名称搜索"
                :placeholder="selected ? '在当前文件夹中搜索文件名' : '在此空间中搜索文件名'" />
              <button type="submit" title="搜索" aria-label="搜索"><Icon name="search" :size="17" /></button>
            </form>
          </div>
          <div class="command-bar">
            <button v-if="selected?.canUpload" type="button" class="primary" :disabled="busy" @click="picker?.click()">
              <Icon name="upload" :size="16" />{{ busy ? uploadLabel : "上传文件" }}
            </button>
            <button v-if="selected ? selected.canManage : canCreateRoot" type="button" class="secondary" @click="showSettings(true)">
              <Icon name="plus" :size="16" />新建文件夹
            </button>
            <button v-if="canManage" type="button" class="secondary" @click="showSettings()">
              <Icon name="people" :size="16" />{{ selected ? "文件夹设置" : "公盘设置" }}
            </button>
            <label v-if="space === 'OTHER_DEPARTMENT_SHARED' && !selected" class="department-field">
              共享部门<select v-model="sharedDepartment" @change="back(-1)">
                <option value="">全部其他部门</option>
                <option v-for="item in sharedDepartments" :key="item.id" :value="item.id">{{ item.name }}</option>
              </select>
            </label>
            <div v-if="space === 'ALL' && !selected" class="view-mode" role="group" aria-label="全部可见的显示方式">
              <button :aria-pressed="!allFolders" @click="changeSpace('ALL')">按文件列出</button>
              <button :aria-pressed="allFolders" @click="changeSpace('ALL', true)">按文件夹浏览</button>
            </div>
            <button class="secondary filter-toggle" type="button" :aria-expanded="advanced" aria-controls="drive-advanced"
              @click="advanced = !advanced">更多筛选<Icon name="down" :size="14" /></button>
          </div>
          <form v-if="advanced" id="drive-advanced" class="advanced-filters" @submit.prevent="search">
            <label>文件格式<select v-model="filters.fileType" aria-label="文件类型">
              <option value="">全部格式</option>
              <option v-for="ext in driveAccept.split(',').map(value => value.slice(1))" :key="ext" :value="ext">{{ ext.toUpperCase() }}</option>
            </select></label>
            <label>上传人<input v-model="filters.uploader" maxlength="100" placeholder="姓名或工号" /></label>
            <label>所在文件夹<input v-model="filters.folderName" maxlength="128" placeholder="文件夹名称" /></label>
            <DateRangePreset label="上传日期范围" :from="filters.uploadedFrom" :to="filters.uploadedTo"
              @apply="filters.uploadedFrom = $event.from; filters.uploadedTo = $event.to" />
            <label>开始日期<ConfirmedDateField v-model="filters.uploadedFrom" aria-label="上传开始日期" type="date" :max="filters.uploadedTo || undefined" /></label>
            <label>结束日期<ConfirmedDateField v-model="filters.uploadedTo" aria-label="上传结束日期" type="date" :min="filters.uploadedFrom || undefined" /></label>
            <div class="filter-actions"><button class="primary" type="submit">应用筛选</button>
              <button type="button" class="secondary" @click="resetSearch">清除筛选</button></div>
          </form>
          <div v-if="filtering" class="search-summary" role="status">
            <span>{{ searchScope }} · {{ appliedLabels }}</span>
            <button v-if="!advanced" class="text-button" @click="resetSearch">清除筛选</button>
          </div>
        </header>
        <input ref="picker" type="file" :accept="driveAccept" hidden @change="upload" />
        <div v-if="busy" class="drive-progress" role="status">
          {{ uploadLabel }} <template v-if="progress !== null">{{ progress }}%</template>
          <progress :value="progress ?? undefined" max="100" />
        </div>
        <DrivePendingUploads ref="pendingUploads" @published="load()" />
        <div class="drive-table-wrap" :aria-busy="loadingFiles || loadingFolders">
          <table class="drive-table" :aria-label="locationLabel">
            <thead><tr><th scope="col">名称</th><th scope="col" class="size-col">大小</th>
              <th scope="col" class="owner-col">上传人</th><th scope="col" class="time-col">上传时间</th>
              <th scope="col" class="action-col">操作</th></tr></thead>
            <tbody>
              <template v-if="showFolders">
                <tr v-for="folder in folders" :key="folder.id" @dblclick="enter(folder)">
                  <td><div class="file-entry"><button type="button" class="item-name" @click.stop="enter(folder)" @dblclick.stop>
                    <Icon class="folder-icon" name="folder" :size="21" /><span>{{ folder.name }}</span>
                  </button><small v-if="!selected && folder.departmentName">{{ folder.departmentName }}</small></div></td>
                  <td class="size-col muted">—</td><td class="owner-col muted">—</td>
                  <td class="time-col muted">—</td><td class="action-col"></td>
                </tr>
                <tr v-if="moreFolders"><td colspan="5"><button class="text-button" type="button" :disabled="loadingFolders" @click="nextFolders">加载更多文件夹</button></td></tr>
              </template>
              <tr v-for="document in documents" :key="document.id">
                <td><div class="file-entry"><button class="item-name" type="button"
                    @click="isDrivePreviewable(document.currentVersion.mediaType) ? read(document) : detailId = document.id">
                    <Icon name="file" :size="21" /><span>{{ document.name }}</span></button>
                  <small v-if="!selected && document.folderName">{{ document.folderName }}</small></div></td>
                <td class="size-col">{{ size(document.currentVersion.byteSize) }}</td>
                <td class="owner-col">{{ document.uploadedByName }}</td>
                <td class="time-col">{{ dateTime(document.createdAt) }}</td>
                <td class="action-col"><button type="button" class="text-button" @click="detailId = document.id">详情</button></td>
              </tr>
              <tr v-if="(!showFolders || !folders.length) && !documents.length">
                <td colspan="5" class="drive-empty">
                  <p v-if="loadingFolders || loadingFiles" role="status">正在加载…</p>
                  <p v-else-if="error">列表加载失败，可点击下方刷新。</p>
                  <EmptyState v-else icon="folder" :title="filtering ? '没有找到匹配的文件' : selected ? '此文件夹中没有可见项目' : '此空间中没有可见项目'"
                    :hint="emptyHint" />
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <footer class="list-footer">
          <button type="button" class="secondary list-refresh" :disabled="loadingFolders || loadingFiles" @click="open(selected)">刷新</button>
          <span v-if="selected && !selected.canUpload && !error && !loadingFiles" class="muted">你在此文件夹没有上传权限</span>
          <div class="list-pagination"><span>
            <template v-if="showFolders">{{ folderTotal }} 个文件夹</template><template v-if="showFolders && listFiles"> · </template>
            <template v-if="listFiles">{{ total }} 个文件</template>
          </span><template v-if="total > 20">
            <button class="secondary" :disabled="loadingFiles || page <= 1" @click="page--; load()">上一页</button>
            <span>{{ page }} / {{ Math.ceil(total / 20) }}</span>
            <button class="secondary" :disabled="loadingFiles || page * 20 >= total" @click="page++; load()">下一页</button>
          </template></div>
        </footer>
      </template>
    </div>
  </section>
  <DriveFilePanel
    v-if="detailId"
    :key="detailId"
    :id="detailId"
    @close="detailId = ''; pendingUploads?.refresh()"
    @changed="load"
    @read="
      (document) => {
        detailId = '';
        read(document);
      }
    "
  />
  <DriveManagement
    v-if="management"
    :folder="selected || undefined"
    :create-mode="createMode"
    :initial-space="space"
    :initial-department="sharedDepartment || undefined"
    @close="management = false"
    @changed="managementChanged"
    @root-created="revealCreatedFolder"
    @open-folder="openCreatedFolder"
  />
  <DocumentReader
    v-if="reading"
    :key="readerGeneration"
    :title="reading.name"
    :version="reading.currentVersion.versionNo"
    :page-count="preview?.pageCount || 0"
    :page-path="`/drive/documents/${reading.id}/previews/${preview?.previewId}/pages`"
    :loading="readingBusy"
    :loading-message="readingMessage"
    retry-page-errors
    @close="closeReader"
    @error="
      (message) => {
        closeReader();
        error = message;
      }
    "
  />
</template>

<style scoped>
.explorer {
  display: grid;
  grid-template-columns: 184px minmax(0, 1fr);
  align-items: stretch;
  padding: 0;
  overflow: hidden;
  min-height: 420px;
}
.explorer-sidebar {
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding: 17px 10px;
  border-right: 1px solid var(--line);
  background: var(--surface-muted);
}
.explorer-sidebar h2 {
  margin: 2px 12px 8px;
  font-size: 13px;
  color: var(--text-secondary);
}
.explorer-sidebar button, .address-bar button, .name-search button, .item-name, .view-mode button {
  border: 0;
  background: transparent;
  color: var(--ink);
  cursor: pointer;
  font: inherit;
}
.explorer-sidebar button {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 6px;
  text-align: left;
  font-size: 14px;
}
.explorer-sidebar button:hover, .view-mode button:hover, .address-bar button:hover { background: var(--brand-soft); }
.explorer-sidebar button.current, .view-mode button[aria-pressed="true"] {
  background: var(--brand-soft);
  color: var(--brand-hover);
  font-weight: 600;
}
.explorer-sidebar button.current { box-shadow: inset 3px 0 var(--brand); }
.explorer-sidebar .recycle-entry { margin-top: 14px; }
.explorer-main { min-width: 0; }
.explorer-header { padding: 16px 18px 12px; border-bottom: 1px solid var(--line); }
.address-row { display: flex; align-items: stretch; gap: 8px; }
.up-button { width: 36px; min-height: 36px; padding: 0; display: grid; place-items: center; flex: none; }
.up-button .p-icon { transform: rotate(-90deg); }
.address-bar, .name-search {
  display: flex;
  align-items: center;
  min-width: 0;
  border: 1px solid var(--line);
  border-radius: 6px;
  background: var(--surface);
}
.address-bar { gap: 4px; padding: 3px 8px; flex: 1 1 auto; flex-wrap: wrap; }
.address-bar > .p-icon:first-child { margin-right: 4px; color: var(--text-secondary); }
.address-bar button { max-width: 100%; padding: 4px; overflow-wrap: anywhere; border-radius: 4px; font-size: 13px; }
.address-bar [aria-current] { font-weight: 600; }
.name-search { flex: 0 1 255px; }
.name-search input { width: 100%; min-width: 0; min-height: 32px; border: 0; background: transparent; }
.name-search button { display: grid; place-items: center; align-self: stretch; width: 36px; flex: none; color: var(--brand); }
.name-search:focus-within { outline: 2px solid var(--brand); outline-offset: 1px; }
.command-bar, .filter-actions, .search-summary, .department-field, .view-mode { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.command-bar { margin-top: 12px; min-height: 34px; }
.command-bar > button, .filter-actions button { display: inline-flex; align-items: center; gap: 7px; min-height: 32px; font-size: 13px; }
.command-bar .filter-toggle { margin-left: auto; }
.filter-toggle[aria-expanded="true"] .p-icon { transform: rotate(180deg); }
.department-field { font-size: 13px; margin: 0; }
.department-field select { width: auto; min-height: 32px; max-width: 100%; }
.view-mode { gap: 0; border: 1px solid var(--line); border-radius: 6px; padding: 2px; }
.view-mode button { padding: 5px 9px; font-size: 12px; border-radius: 4px; }
.advanced-filters {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(165px, 100%), 1fr));
  gap: 12px; margin-top: 12px; padding: 12px; background: var(--surface-muted); border-radius: 7px;
}
.advanced-filters label, .advanced-filters :deep(.list-filter-field) { display: grid; gap: 4px; min-width: 0; margin: 0; font-size: 12px; }
.advanced-filters :is(input, select), .advanced-filters :deep(.list-filter-field > *) { min-width: 0; width: 100%; }
.filter-actions { align-self: end; }
.search-summary { margin-top: 10px; color: var(--text-secondary); font-size: 13px; }
.drive-table-wrap { overflow-x: auto; }
.drive-table { width: 100%; table-layout: fixed; border-collapse: collapse; }
.drive-table th, .drive-table td { text-align: left; padding: 9px 12px; overflow-wrap: anywhere; }
.drive-table th { color: var(--text-secondary); background: var(--surface-muted); font-size: 12px; font-weight: 600; }
.drive-table td { border-bottom: 1px solid var(--line); font-size: 13px; }
.drive-table .size-col { width: 82px; }
.drive-table .owner-col { width: 100px; }
.drive-table .time-col { width: 156px; }
.drive-table .action-col { width: 68px; text-align: right; }
.item-name { display: inline-flex; gap: 9px; align-items: center; max-width: 100%; text-align: left; padding: 3px 0; }
.item-name span { overflow-wrap: anywhere; min-width: 0; }
.item-name:hover span, .item-name:focus-visible span { text-decoration: underline; color: var(--brand-hover); }
.item-name .p-icon { color: var(--text-secondary); flex: none; }
.item-name .folder-icon { color: var(--paper-gold-text, var(--brand)); fill: var(--brand-soft); }
.file-entry small { display: block; margin: 1px 0 0 30px; color: var(--text-secondary); }
.drive-table .drive-empty { text-align: center; height: 190px; }
.drive-progress, .drive-notice { padding: 10px 16px; }
.drive-progress progress { width: 100%; height: 6px; accent-color: var(--brand); }
.drive-notice { color: var(--success); background: var(--success-soft); border-radius: 8px; }
@media (max-width: 1050px) {
  .explorer { grid-template-columns: 155px minmax(0, 1fr); }
  .drive-table .owner-col { display: none; }
  .drive-table .time-col { width: 135px; }
}
@media (max-width: 760px) {
  .explorer { display: block; }
  .explorer-sidebar { flex-direction: row; flex-wrap: wrap; gap: 4px; padding: 8px; border-right: 0; border-bottom: 1px solid var(--line); }
  .explorer-sidebar h2 { display: none; }
  .explorer-sidebar button { padding: 6px 8px; font-size: 12px; gap: 5px; }
  .explorer-sidebar button.current { box-shadow: inset 0 -2px var(--brand); }
  .explorer-sidebar .recycle-entry { margin-top: 0; }
  .explorer-header { padding: 10px; }
}
@media (max-width: 600px) {
  .address-row { flex-wrap: wrap; }
  .name-search { flex: 1 1 100%; }
  .drive-table .time-col { display: none; }
  .drive-table .size-col { width: 68px; }
  .drive-table .action-col { width: 50px; }
  .drive-table th, .drive-table td { padding: 8px; }
}
</style>
