<script setup lang="ts">
import ConfirmedDateField from "../components/ConfirmedDateField.vue";
import EmptyState from "./EmptyState.vue";
import { computed, inject, onMounted, onUnmounted, ref } from "vue";
import { ApiError, api, mutate, query, profile, dateTime, type Department, type Page } from "./api";
import { canDiagnoseDrive, systemAdministrator } from "./roleAccess";
import Icon from "../preview/PlatformIcon.vue";
import DriveActions from "./DriveActions.vue";
import DriveScope from "./DriveScope.vue";
import DriveFilePanel from "./DriveFilePanel.vue";
import DriveRecycle from "./DriveRecycle.vue";
import DriveManagement from "./DriveManagement.vue";
import DateRangePreset from "./DateRangePreset.vue";
import DocumentReader from "./DocumentReader.vue";
import DrivePendingUploads from "./DrivePendingUploads.vue";
import DriveTransferQueue from "./DriveTransferQueue.vue";
import { driveAccept, driveFileSize, folderZones } from "./driveUpload";
import { isDrivePreviewable } from "./drivePreview";

/** 只接收服务端已投影的业务目录，不保存存储键或实体路径。 */
interface Folder {
  restricted?: boolean;
  favorite?: boolean;
  subscribed?: boolean;
  departmentId: string;
  parentId: string | null;
  rowVersion: number;
  canManage: boolean;
  canRecycleFolder?: boolean;
  canGrant?: boolean;
  departmentName?: string;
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
  canDownload?: boolean;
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
/** 列表允许勾选的下载权与单份详情的动作清单分开返回。 */
interface ListedDocument extends Document {
  canDownload: boolean; canMove: boolean; canDelete: boolean; canFile: boolean;
  uploadedBy: string; dueOn?: string; filingState?: string; filingVersion?: number; returnReason?: string;
}
const statuses: Record<string,string> = { WAITING:"待接收", RECEIVED:"已接收", REVIEW:"归档审批中", FILED:"已归档", NEW_VERSION:"归档后有新版本", RETURNED:"已退回", REPLACED:"附件已替换" };
const actionSheet = ref<InstanceType<typeof DriveActions>>();
const scopeEditor = ref(false), treeVisible = ref(window.innerWidth > 1250);
const view = ref(""), sort = ref("");
const personal = ref<Folder[]>([]);
const preferenceBusy = ref(false);
const currentPreference = computed(() => personal.value.find(row => row.id === selected.value?.id));
const isIT = computed(() => profile.value?.roles.some(role => ["PLATFORM","DRIVE"].includes(role.module) && role.code === "IT_ADMIN"));
async function loadPersonal() {
  try { personal.value = await api<Folder[]>("/drive/personal-folders"); }
  catch (failure) { error.value = (failure as Error).message; }
}
async function togglePreference(kind: "favorite"|"subscribed") {
  if (!selected.value || preferenceBusy.value) return;
  preferenceBusy.value = true;
  const row = currentPreference.value;
  const body = { favorite: !!row?.favorite, subscribed: !!row?.subscribed };
  body[kind] = !body[kind];
  try {
    await api(`/drive/folders/${selected.value.id}/preference`, { method:"POST", headers:{ "X-Operation-Id":crypto.randomUUID() }, body:JSON.stringify(body) });
    await loadPersonal();
    if (view.value === "SUBSCRIBED") await load();
  } catch (failure) { error.value = (failure as Error).message; }
  finally { preferenceBusy.value = false; }
}

/** 目录树按需读取展开层，复用右侧列表及其权限过滤。 */
const branches = ref(new Map<string,Folder[]>());
const expanded = ref(new Set<string>());
const nodes = computed(() => {
  const rows: { folder: Folder; path: Folder[] }[] = [];
  function append(parent: string, path: Folder[]) {
    for (const folder of branches.value.get(parent) || []) {
      const next = [...path,folder];
      rows.push({ folder, path:next });
      if (expanded.value.has(folder.id)) append(folder.id,next);
    }
  }
  append("",[]);
  return rows;
});
async function expandNode(folder: Folder) {
  if (expanded.value.delete(folder.id)) return;
  const current = generation;
  try {
    const children: Folder[] = [];
    for (let page=1; ; page++) {
      const data = await listFolders(folder.id,page);
      if (generation !== current) return;
      children.push(...data.items);
      if (!data.hasNext) break;
    }
    branches.value.set(folder.id,children);
    expanded.value.add(folder.id);
  } catch (failure) { error.value = (failure as Error).message; }
}
function jump(path: Folder[]) {
  trail.value = path;
  void open(path.at(-1) || null);
}
function jumpFavorite(folder: Folder) {
  space.value = "ALL";
  sharedDepartment.value = "";
  branches.value.clear();
  branches.value.set("",[folder]);
  jump([folder]);
}
function resetScope() {
  scopeEditor.value = false;
  personal.value = [];
  void loadPersonal();
  jump([]);
}

/** 目录、文档和分页独立维护，当前层不加载整棵公司文件树。 */
const folders = ref<Folder[]>([]),
  selected = ref<Folder | null>(null),
  documents = ref<ListedDocument[]>([]),
  trail = ref<Folder[]>([]),
  page = ref(1),
  total = ref(0);
/** 用户主动操作与后台轮询区分，轮询不延长登录会话。 */
const error = ref(""),
  notice = ref("");
const transfers = ref<InstanceType<typeof DriveTransferQueue>>();
const processing = computed(() => transfers.value?.processing ?? new Set<string>());
const currentChecks = computed(() => transfers.value?.rows.filter(row =>
  row.folderId === selected.value?.id && row.uploadId && processing.value.has(row.uploadId)) ?? []);
const picker = ref<HTMLInputElement | null>(null);
const directoryPicker = ref<HTMLInputElement | null>(null);
const canUploadFolder = computed(() => selected.value?.zone === "DEPARTMENT_INTERNAL"
  && selected.value.departmentId === profile.value?.user.departmentId && selected.value.canUpload);
const choosingFolder = ref(false);
const writableFolders = computed(() => folders.value.filter(folder => folder.canUpload));
const publishedId = ref("");
const dragging = ref(false);
const fileList = ref<HTMLElement>();
const pendingUploads = ref<InstanceType<typeof DrivePendingUploads>>();
const detailId = ref(""),
  recycle = ref(false),
  management = ref(false);
/** 工作台全局搜索保留全公盘范围，直接进入公盘时默认查询本部门内部资料。 */
const entry = new URLSearchParams(location.hash.split("?")[1]);
const defaultSpace = profile.value?.user.departmentId
    ? "OWN_INTERNAL"
    : "COMPANY_SHARED",
  space = ref(entry.has("keyword") ? "ALL" : defaultSpace);
/** 空间入口只切换查询范围，实际可见性由后端决定。 */
const spaceGroups = [
  { value: "COMPANY_SHARED", label: "企业共享", icon: "grid", description: "查看企业范围内的共享资料" },
  { value: "OTHER_DEPARTMENT_SHARED", label: "部门共享", icon: "people", description: "查看其他部门共享的资料" },
  { value: "OWN_INTERNAL", label: "部门内部", icon: "lock", description: "查看本部门的内部资料" },
  { value: "ALL", label: "我能查看的文件", icon: "eye", description: "汇总当前账号有权查看的文件，含单独授权的文件" },
] as const;
/** 共享部门使用新增员工同源的组织目录，文件和目录仍按公盘权限筛选。 */
const sharedDepartment = ref(""),
  sharedDepartments = ref<Pick<Department, "id" | "name">[]>([]);
const spaceLabel = computed(() => spaceGroups.find((item) => item.value === space.value)?.label);
const departmentName = computed(() => sharedDepartments.value.find((item) => item.id === sharedDepartment.value)?.name);
/** 编辑中的条件与已提交条件分开。翻页、刷新和重试只使用已提交条件。 */
const emptyFilters = { keyword: "", fileType: "", uploader: "", folderName: "", uploadedFrom: "", uploadedTo: "" };
const filters = ref({ ...emptyFilters, keyword: entry.get("keyword")?.slice(0, 100) || "" });
const applied = ref({ ...filters.value });
const advanced = ref(false);
const filterSummary = computed(() => {
  const { keyword, fileType, uploader, folderName, uploadedFrom, uploadedTo } = applied.value;
  return [
    keyword && `文件名含“${keyword}”`, fileType.toUpperCase(),
    uploader && `上传人 ${uploader}`, folderName && `目录 ${folderName}`,
    uploadedFrom && `从 ${uploadedFrom}`, uploadedTo && `至 ${uploadedTo}`,
  ].filter(Boolean).join(" · ");
});
const loading = ref(true);
const listError = ref("");
const folderPage = ref(1),
  moreFolders = ref(false);
const canManage = computed(
  () => !!selected.value?.canManage || !!selected.value?.canGrant || isIT.value,
);
/** 阅读会话元数据与连续阅读器分开，正文由阅读器按可见范围加载。 */
const reading = ref<Document | null>(null),
  preview = ref<Preview | null>(null),
  readingBusy = ref(false),
  readingMessage = ref("正在准备文档…");
/** 导航序号阻止较慢的旧请求覆盖新目录或已关闭的阅读窗口。 */
let generation = 0,
  fileRequest = 0,
  readerGeneration = 0,
  alive = true,
  refreshTimer: ReturnType<typeof setInterval> | undefined;
/** 目录和文件列表使用同一空间及部门条件。 */
function listFolders(parentId?: string, page = 1) {
  return api<Page<Folder>>(
    `/drive/folders?${query({ parentId, space: space.value, departmentId: sharedDepartment.value, page })}`,
  );
}
/** 先清除原目录内容，失败也不会把旧内容显示在新目录名下。 */
async function open(folder: Folder | null) {
  clearDownloads();
  const current = ++generation;
  choosingFolder.value = false;
  dragging.value = false;
  selected.value = folder;

  loading.value = true;
  listError.value = "";
  recycle.value = false;
  documents.value = [];
  folders.value = [];
  total.value = 0;
  moreFolders.value = false;
  error.value = "";
  page.value = 1;
  folderPage.value = 1;
  try {
    const data = await listFolders(folder?.id);
    if (current !== generation || !alive) return;
    folders.value = data.items;
    if (!folder) { branches.value.clear(); expanded.value.clear(); }
    else expanded.value.add(folder.id);
    branches.value.set(folder?.id || "",folders.value);
    moreFolders.value = data.hasNext;
    if (!folder && space.value === "OTHER_DEPARTMENT_SHARED" && !sharedDepartment.value) {
      const options: typeof sharedDepartments.value = [];
      for (let number = 1; ; number++) {
        const result = await api<Page<{ selector: Pick<Department, "id" | "name"> }>>(
          `/admin/departments?${query({ projection: "SELECTOR", purpose: "DRIVE_SHARED_FILTER", page: number, pageSize: 100 })}`,
        );
        if (current !== generation || !alive) return;
        options.push(...result.items.map((item) => item.selector));
        if (!result.hasNext) break;
      }
      sharedDepartments.value = options
        .filter((department) => department.id !== profile.value?.user.departmentId)
        .sort((a, b) => a.name.localeCompare(b.name, "zh-CN"));
    }
    await load();
  } catch (failure) {
    if (current === generation) {
      listError.value = (failure as Error).message;
      loading.value = false;
    }
  }
}
async function nextFolders() {
  const current = generation;
  try {
    const result = await listFolders(selected.value?.id, folderPage.value + 1);
    if (current !== generation || !alive) return;

    folders.value.push(...result.items);
    folderPage.value++;
    moreFolders.value = result.hasNext;
  } catch (failure) {
    if (current === generation && alive)
      error.value = (failure as Error).message;
  }
}
/** 进入、返回和面包屑都只改变当前层，服务端每次重验目录。 */
function enter(folder: Folder) {
  trail.value.push(folder);
  void open(folder);
}
/** 在部门共享里，从部门根目录返回全部部门，再向上就没有可返回的层级。 */
function goUp() {
  if (trail.value.length) back(trail.value.length - 2);
  else if (sharedDepartment.value) chooseDepartment("");
}
function handleShortcut(event: KeyboardEvent) {
  if (event.key !== "ArrowUp" || !event.altKey || recycle.value || (!trail.value.length && !sharedDepartment.value)) return;
  if (document.querySelector('dialog[open], [role="dialog"][aria-modal="true"]') ||
      (event.target instanceof Element && event.target.closest('input, textarea, select, [contenteditable]'))) return;
  event.preventDefault();
  goUp();
}
function back(index: number) {
  trail.value = trail.value.slice(0, index + 1);
  void open(trail.value.at(-1) || null);
}
const askPassword = inject<(title: string) => Promise<string | null>>("askPassword")!;
const deletingFolder = ref(false);
async function recycleFolder() {
  const folder = selected.value;
  if (!folder?.canRecycleFolder || deletingFolder.value) return;
  deletingFolder.value = true;
  error.value = "";
  try {
    const password = await askPassword(`将文件夹「${folder.name}」移至回收站？请先移走在用文件和子文件夹。`);
    if (!password) return;
    await mutate(`/drive/folders/${folder.id}`, "DELETE", { reason: "部门负责人回收内部文件夹" },
      folder.id, "FOLDER", "RECYCLE_FOLDER", password, folder.rowVersion);
    back(trail.value.length - 2);
    void loadPersonal();
    notice.value = `文件夹「${folder.name}」已移至回收站。恢复时请先恢复上级目录。`;
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    deletingFolder.value = false;
  }
}
function managementChanged(
  update?: { id: string; name: string; rowVersion: number } | null,
) {
  if (update === null) {
    trail.value = [];
    void open(null);
    return;
  }
  if (update && selected.value?.id === update.id) {
    selected.value = { ...selected.value, ...update };
    trail.value = trail.value.map((folder) =>
      folder.id === update.id ? { ...folder, ...update } : folder,
    );
  }
  void open(selected.value);
}
/** 顶层目录可能建在任意部门的分区，创建后清除原空间和部门限制。 */
function revealCreatedFolder(folder: Pick<Folder, "name">) {
  changeSpace("ALL");
  publishedId.value = "";
  notice.value = `目录「${folder.name}」已创建。`;
}
/** 按新目录的部门和分区读取已授权的目录摘要，再使用常规目录入口。 */
async function openCreatedFolder(created: Pick<Folder, "id" | "name" | "departmentId" | "zone">) {
  management.value = false;
  const current = generation;
  try {
    const result = await api<Page<Folder>>(
      `/drive/folders?${query({ space: "ALL", departmentId: created.departmentId, zone: created.zone })}`,
    );
    if (current !== generation || !alive) return;
    const folder = result.items.find((item) => item.id === created.id);
    if (folder) enter(folder);
    else error.value = `已创建「${created.name}」，当前账号无法查看该目录。`;
  } catch (failure) {
    if (current === generation && alive) error.value = (failure as Error).message;
  }
}
/** 查询参数编码后提交，关键字不会拼接为路径或SQL。 */
async function load() {
  const current = generation;
  const request = ++fileRequest;
  loading.value = true;
  listError.value = "";
  try {
    const result = await api<Page<ListedDocument> & { folderCanUpload: boolean; folderCanGrant: boolean }>(
      `/drive/documents?${query({ folderId: selected.value?.id, space: space.value, departmentId: sharedDepartment.value, ...applied.value, view:view.value, sort:sort.value, page: page.value, pageSize: 20 })}`,
    );
    if (current !== generation || request !== fileRequest || !alive) return;
    documents.value = result.items;
    for (const doc of result.items) {
      const picked = selections.value.get(doc.id);
      if (picked && (!selectableRow(doc) || picked.currentVersion.id !== doc.currentVersion.id)) selections.value.delete(doc.id);
      else if (picked) selections.value.set(doc.id,doc);
    }
    total.value = result.total;
    if (selected.value) {
      selected.value.canUpload = result.folderCanUpload;
      selected.value.canGrant = result.folderCanGrant;
    }
  } catch (failure) {
    if (current === generation && request === fileRequest && alive) {
      documents.value = [];
      total.value = 0;
      if (selected.value) selected.value.canUpload = false;
      listError.value = (failure as Error).message;
    }
  } finally {
    if (current === generation && request === fileRequest) loading.value = false;
  }
}
function search() {
  clearDownloads();
  applied.value = {
    ...filters.value,
    keyword: filters.value.keyword.trim(),
    uploader: filters.value.uploader.trim(),
    folderName: filters.value.folderName.trim(),
  };
  page.value = 1;
  void load();
}
/** 翻页后第一行回到可见区域，键盘可顺着新一页继续查看文件。 */
async function turnPage(delta: number) {
  page.value += delta;
  await load();
  fileList.value?.focus({ preventScroll: true });
  fileList.value?.scrollIntoView({ block: "start" });
}
function resetSearch() {
  view.value = sort.value = "";
  filters.value = { ...emptyFilters };
  search();
}
/** 顶栏搜索覆盖当前账号能查看的文件，清空目录和局部筛选，保留当前上传任务。 */
function searchFromPortal(keyword: string) {
  filters.value = { ...emptyFilters, keyword };
  applied.value = { ...filters.value };
  advanced.value = false;
  changeSpace("ALL");
  window.scrollTo(0, 0);
}
defineExpose({ searchFromPortal });
function chooseDepartment(id: string) {
  sharedDepartment.value = id;
  back(-1);
}
function changeSpace(value: string) {
  view.value = "";
  space.value = value;
  sharedDepartments.value = [];
  chooseDepartment("");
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
    const delay = attempt < 4 ? 120 : attempt < 8 ? 300 : attempt < 20 ? 750 : 2000;
    await new Promise((resolve) => setTimeout(resolve, delay));
  }
  if (!alive || current !== readerGeneration) return null;
  throw new Error(
    "阅读预览仍在处理中，请稍后重新打开。文件已发布，无需重新上传。",
  );
}
/** 勾选跨页保留，换目录或重新搜索时清空，避免下载上一处看不到的选择。 */
const selections = ref(new Map<string, ListedDocument>());
const pickedRows = computed(() => Array.from(selections.value.values()));
function selectableRow(doc: ListedDocument) { return doc.canDownload || doc.canMove || doc.canDelete || doc.canFile; }
const selectable = computed(() => documents.value.filter(selectableRow));
const checkedOnPage = computed(() => selectable.value.filter(doc => selections.value.has(doc.id)).length);
const selectedBytes = computed(() => Array.from(selections.value.values()).reduce((sum, version) => sum + version.currentVersion.byteSize, 0));
const overPageLimit = computed(() => selections.value.size + selectable.value.length - checkedOnPage.value > 50);
const downloading = ref(false);
const downloadError = ref("");
function clearDownloads() {
  selections.value.clear();
  downloadError.value = "";
}
function selectDownloads(items: ListedDocument[], checked: boolean) {
  downloadError.value = "";
  for (const doc of items) {
    if (checked) selections.value.set(doc.id, doc);
    else selections.value.delete(doc.id);
  }
}
/** 整个目录只处理当前可见且具备对应动作的版本，下载不带上级路径。 */
async function folderAction(action: "DOWNLOAD"|"SUBMIT_FILING") {
  const folder = selected.value;
  if (!folder) return;
  error.value = "";
  try {
    const rows = await api<ListedDocument[]>(`/drive/folders/${folder.id}/selection?action=${action}`);
    if (selected.value?.id !== folder.id) return;
    if (!rows.length) {
      error.value = action === "DOWNLOAD" ? "没有可下载的文件。" : "没有可移交的文件。仅支持本人上传且有下载权的本部门普通 PDF 或 Office 原件。";
      return;
    }
    if (action === "DOWNLOAD") await downloadSelected(rows,folder.id);
    else actionSheet.value?.open(rows,action);
  } catch (failure) { error.value = (failure as Error).message; }
}
async function downloadSelected(rows: ListedDocument[] = pickedRows.value, root?: string) {
  const versions = rows.map(doc => doc.currentVersion.id).join(",") + (root ? "&root=" + root : "");
  const url = "/drive/downloads/batch";
  downloading.value = true;
  downloadError.value = "";
  try {
    await api(url + "/check?versions=" + versions);
    if (!alive) return;
    // 将流交给浏览器的下载管理器，避免把多份大文件拼进前端内存。
    const link = document.createElement("a");
    link.href = "/api/v1" + url + "?versions=" + versions;
    link.download = "公盘文件.zip";
    link.click();
  } catch (failure) {
    if (root) error.value = (failure as Error).message;
    else downloadError.value = (failure as Error).message;
  } finally {
    downloading.value = false;
  }
}

function pickFile(event: Event) {
  const input = event.target as HTMLInputElement;
  const files = Array.from(input.files ?? []);
  input.value = "";
  if (files.length) queueFiles(files);
}
/** 浏览器分批给出目录内容，读到空批次才算结束。 */
async function dropFile(event: DragEvent) {
  dragging.value = false;
  const data = event.dataTransfer, folder = selected.value;
  if (!data || !folder?.canUpload) return;
  const entries = Array.from(data.items).map(item => item.webkitGetAsEntry?.()).filter((x): x is FileSystemEntry => !!x);
  if (!entries.some(item => item.isDirectory)) { queueFiles(Array.from(data.files)); return; }
  if (!canUploadFolder.value) { error.value = "仅本部门内部目录支持上传整个文件夹。"; return; }
  const paths = new Map<File,string>();
  async function collect(entry: FileSystemEntry, parent: string) {
    if (entry.isFile) {
      const file = await new Promise<File>((resolve,reject) => (entry as FileSystemFileEntry).file(resolve,reject));
      paths.set(file,parent);
    } else {
      const reader = (entry as FileSystemDirectoryEntry).createReader();
      for (;;) {
        const batch = await new Promise<FileSystemEntry[]>((resolve,reject) => reader.readEntries(resolve,reject));
        if (!batch.length) break;
        for (const child of batch) await collect(child,parent ? parent + "/" + entry.name : entry.name);
      }
    }
  }
  try {
    for (const entry of entries) await collect(entry,"");
    if (!paths.size) { error.value = "所选目录中没有文件。"; return; }
    if (folder.id === selected.value?.id) transfers.value?.add([...paths.keys()],folder,paths);
  } catch { error.value = "无法读取拖入的文件夹，请使用「上传文件夹」重新选择。"; }
}
function queueFiles(files: File[]) {
  const folder = selected.value;
  if (!folder?.canUpload || listError.value) return;
  error.value = "";
  notice.value = "";
  transfers.value?.add(files, folder);
}
/** 发布到子目录时补刷目录条，不能把员工从正在浏览的其他位置带走。 */
async function showPublished(result: { id: string; name: string; folderId?: string; folderName?: string; rootId?: string; uploadId?: string }) {
  if (result.uploadId) transfers.value?.resolved(result.uploadId, result);
  publishedId.value = result.id;
  notice.value = "已发布「" + result.name + "」" + (result.folderName ? "到「" + result.folderName + "」" : "") + "。";
  if (result.folderId && result.folderId === selected.value?.id) {
    if (filterSummary.value) notice.value += "当前列表有筛选条件。";
    else if (!selections.value.size) page.value = 1;
  } else if (!recycle.value && selected.value && result.rootId === selected.value.id) {
    const current = generation;
    try {
      const data = await listFolders(result.rootId);
      if (alive && current === generation) {
        folders.value = data.items;
        moreFolders.value = data.hasNext;
        folderPage.value = 1;

      }
    } catch {
      error.value = "文件已发布，目录更新失败，请刷新目录。";
    }
  }
  await load();
}
function closeReader() {
  readerGeneration++;
  reading.value = null;
  preview.value = null;
}
/** 默认只请求受控预览，原件阅读需要另行选择并经下载接口授权。 */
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
    const task = await api<{ jobId: string; previewId?: string; preparingPreviewId?: string }>(
      `/drive/documents/${document.id}/previews`,
      {
        method: "POST",
        headers: { "X-Operation-Id": crypto.randomUUID() },
        body: JSON.stringify({ versionId: document.currentVersion.id }),
      },
    );
    if (!alive || current !== readerGeneration) return;
    if (task.preparingPreviewId)
      preview.value = { previewId: task.preparingPreviewId, pageCount: 0, state: "PENDING" };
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
/** 状态轮询只用于及时清屏，服务端每次交付的实时授权才是权限边界。 */
onMounted(() => {
  document.addEventListener("keydown", handleShortcut);
  void open(null);
  void loadPersonal();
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
  document.removeEventListener("keydown", handleShortcut);
  alive = false;
  generation++;
  closeReader();
  if (refreshTimer) clearInterval(refreshTimer);
});
</script>

<template>
  <header class="page-heading drive-heading">
    <h1>企业公盘</h1>
    <div class="drive-heading-actions">
      <nav class="drive-views" aria-label="企业公盘视图">
        <button type="button" aria-label="企业公盘" :aria-pressed="!recycle"
          @click="recycle ? open(selected) : back(-1)">
          <Icon name="folder" :size="16" />文件
        </button>
        <button type="button" :aria-pressed="recycle" @click="recycle = true; detailId = ''">
          <Icon name="trash" :size="16" />回收站
        </button>
      </nav>
      <button v-if="!recycle && isIT" type="button" class="secondary" @click="scopeEditor = true">访问范围</button>
      <a v-if="!recycle && selected && canDiagnoseDrive" class="secondary" :href="'#/diagnosis?type=FOLDER&resourceId=' + selected.id">权限诊断</a>
      <button v-if="!recycle && selected?.canRecycleFolder" type="button" class="secondary"
        :disabled="deletingFolder || loading" @click="recycleFolder"><Icon name="trash" :size="16" />删除文件夹</button>
      <button v-if="!recycle && canManage" type="button" class="secondary drive-manage-button"
        @click="management = true"><Icon name="settings" :size="16" />{{ selected?.canGrant ? "员工权限" : "目录与权限" }}</button>
    </div>
  </header>
  <p v-if="error" class="form-error" role="alert">{{ error }}</p>
  <div v-if="notice" class="drive-notice" role="status">
    <span>{{ notice }}</span>
    <button v-if="publishedId" type="button" class="text-button" @click="detailId = publishedId">查看已发布文件</button>
  </div>
  <DriveScope v-if="scopeEditor" :current="selected?.id" @close="scopeEditor = false" @saved="resetScope" />
  <DriveActions ref="actionSheet" @detail="detailId = $event" @refresh="clearDownloads(); load()" @notice="notice = $event" />
  <DriveTransferQueue ref="transfers" @published="showPublished" @open="detailId = $event"
    @pending="pendingUploads?.refresh(1, $event)" />
  <div>
    <section class="panel drive-files" @dragover.prevent
      @drop.prevent="!recycle && (error = selected?.canUpload ? '请将文件拖到「上传文件」区域。' : '请先进入有上传权限的目录。')">
      <DriveRecycle v-if="recycle" @changed="load" />
      <template v-else>
        <section class="drive-spaces" aria-label="资料空间">
          <div class="drive-space-grid" role="group" aria-label="资料空间分组">
            <button v-for="group in spaceGroups" :key="group.value" type="button"
              class="drive-space-card" :aria-label="group.label" :title="group.description"
              :aria-pressed="space === group.value" @click="changeSpace(group.value)">
              <Icon :name="group.icon" :size="17" />
              {{ group.label }}
            </button>
          </div>
          <p v-if="space === 'ALL' && isIT" class="drive-access-note">
            <Icon name="shield" :size="16" />
            <span v-if="systemAdministrator">当前为平台管理员视图，可查看和下载各部门的普通文件。受限目录仍按人员名单限制访问。</span>
            <span v-else>当前为公盘管理员视图，可跨部门查看和下载文件，仍受访问名单及个人禁止设置限制。</span>
          </p>
          <div v-if="space === 'OTHER_DEPARTMENT_SHARED'" class="drive-departments">
            <span class="drive-departments-label">共享部门</span>
            <select class="drive-department-select" aria-label="选择共享部门" :value="sharedDepartment"
              @change="chooseDepartment(($event.target as HTMLSelectElement).value)">
              <option value="">全部部门</option>
              <option v-for="item in sharedDepartments" :key="item.id" :value="item.id">{{ item.name }}</option>
            </select>
            <div class="drive-department-options" role="group" aria-label="共享部门">
              <button type="button" class="drive-department-option" :aria-pressed="!sharedDepartment"
                @click="chooseDepartment('')">全部部门</button>
              <button v-for="item in sharedDepartments" :key="item.id" type="button"
                class="drive-department-option" :aria-pressed="sharedDepartment === item.id"
                @click="chooseDepartment(item.id)">{{ item.name }}</button>
            </div>
          </div>
        </section>
        <div class="work-tools">
          <button type="button" class="secondary" :aria-expanded="treeVisible" @click="treeVisible = !treeVisible"><Icon name="folder" :size="16" />{{ treeVisible ? "收起目录" : "展开目录" }}</button>
          <select v-model="view" aria-label="快捷筛选" @change="search">
            <option value="">全部文件</option><option value="RECENT">最近阅读</option><option value="SUBSCRIBED">订阅更新</option>
            <option value="DUE">到期提醒 · 30 天内及已过期</option><option value="WAITING">归档待接收</option><option value="DUPLICATE">重复文件</option>
          </select>
          <select v-model="sort" aria-label="排序" @change="search">
            <option value="">默认排序</option><option value="NAME">按文件名</option><option value="SIZE">大文件优先</option>
          </select>
          <template v-if="selected">
            <button class="text-button" :disabled="downloading" title="仅打包当前可下载的文件，保留子目录，最多 50 份" @click="folderAction('DOWNLOAD')">下载文件夹</button>
            <button v-if="!selected.restricted" class="text-button" title="选择本目录及子目录下可提交的版本" @click="folderAction('SUBMIT_FILING')">文件夹归档</button>
            <span v-if="selected.restricted" class="restricted">受限目录</span>
            <button class="text-button" :disabled="preferenceBusy" @click="togglePreference('favorite')">{{ currentPreference?.favorite ? "取消收藏" : "收藏目录" }}</button>
            <button class="text-button" :disabled="preferenceBusy" @click="togglePreference('subscribed')">{{ currentPreference?.subscribed ? "取消订阅" : "订阅更新" }}</button>
          </template>
        </div>
        <div class="work-columns">
          <nav v-if="treeVisible" class="work-tree" aria-label="公盘目录树">
            <template v-if="personal.length">
              <strong>收藏与订阅</strong>
              <button v-for="folder in personal" :key="folder.id" class="tree-name" :title="folder.name" @click="jumpFavorite(folder)">{{ folder.favorite ? '★' : '◇' }} {{ folder.name }}</button>
            </template>
            <strong>{{ spaceLabel }}</strong>
            <div v-for="node in nodes" :key="node.folder.id" class="tree-node" :class="{ active: selected?.id === node.folder.id }"
              :style="{paddingLeft: Math.min(node.path.length - 1, 8) * 12 + 'px'}">
              <button :aria-expanded="expanded.has(node.folder.id)" :aria-label="'展开或收起' + node.folder.name" @click="expandNode(node.folder)">{{ expanded.has(node.folder.id) ? '⌄' : '›' }}</button>
              <button class="tree-name" :title="node.folder.name" @click="jump(node.path)"><Icon :name="node.folder.restricted ? 'lock' : 'folder'" :size="15" /> {{ node.folder.name }}</button>
            </div>
            <button v-if="!nodes.length" class="text-button" @click="back(-1)">返回根目录</button>
          </nav>
          <div class="work-list">
        <div class="drive-toolbar">
          <nav class="drive-crumb" aria-label="当前公盘目录">
            <button type="button" class="drive-up" title="返回上一级 (Alt + ↑)"
              aria-label="返回上一级" aria-keyshortcuts="Alt+ArrowUp"
              :disabled="!selected && !sharedDepartment" @click="goUp">
              <Icon name="arrow" :size="17" />
            </button>
            <button :aria-current="!selected && !sharedDepartment ? 'location' : undefined"
              @click="chooseDepartment('')">{{ spaceLabel }}</button>
            <template v-if="departmentName">
              <Icon name="chevron" :size="14" />
              <button :aria-current="!selected ? 'location' : undefined" @click="back(-1)">{{ departmentName }}</button>
            </template>
            <template v-for="(folder, index) in trail" :key="folder.id">
              <Icon name="chevron" :size="14" />
              <button :aria-current="index === trail.length - 1 ? 'location' : undefined"
                @click="back(index)">{{ folder.name }}</button>
            </template>
          </nav>
          <div class="drive-toolbar-actions">
            <span v-if="selected && !selected.canUpload && !loading && !listError" class="muted">无上传权限，请联系所属部门负责人</span>
            <button type="button" class="secondary" :disabled="loading" @click="open(selected)">
              <Icon name="history" :size="16" />刷新目录
            </button>
            <button v-if="!selected && writableFolders.length" type="button" class="primary"
              :disabled="loading" :aria-expanded="choosingFolder" @click="choosingFolder = !choosingFolder">
              <Icon name="upload" :size="16" />上传文件
            </button>
          </div>
        </div>
        <div v-if="choosingFolder" class="drive-upload-folders">
          <strong>选一个上传位置，随后选择文件</strong>
          <button v-for="folder in writableFolders" :key="folder.id" type="button" class="secondary"
            @click="enter(folder); picker?.click()">
            <Icon name="folder" :size="16" />{{ folder.name }} · {{ folder.departmentName }} · {{ folderZones[folder.zone] }}
          </button>
          <button v-if="moreFolders" type="button" class="text-button" @click="nextFolders">加载更多目录</button>
          <button type="button" class="text-button" @click="choosingFolder = false">取消</button>
        </div>
        <div v-if="selected?.canUpload && !listError" class="drive-upload-strip"
          :class="{ dragging }" @dragover.prevent="dragging = true" @dragleave="dragging = false" @drop.prevent.stop="dropFile">
          <button type="button" class="primary" :disabled="loading || transfers?.checkingNames" @click="picker?.click()">
            <Icon name="upload" :size="16" />上传文件
          </button>
          <button v-if="canUploadFolder" type="button" class="secondary" :disabled="loading || transfers?.checkingNames" @click="directoryPicker?.click()">
            <Icon name="folder" :size="16" />上传文件夹
          </button>
          <div>
            <strong>{{ dragging ? '松开上传到' : '上传到' }}「{{ selected.name }}」</strong>
            <span>{{ selected.restricted ? '仅限授权名单访问' : selected.zone === 'DEPARTMENT_INTERNAL' ? (selected.departmentName || '本部门') + '成员默认可上传、查看和下载' : '共享目录，默认全公司可查看' }}</span>
          </div>
          <span class="drop-tip">可多选或拖入文件 · 单份最大 5 GB</span>
        </div>
        <div v-if="folders.length && !choosingFolder" class="drive-folder-strip" role="group" aria-label="浏览目录">
          <button v-for="folder in folders" :key="folder.id" type="button" class="drive-folder"
            :title="folder.name" @click="enter(folder)">
            <Icon :name="folder.restricted ? 'lock' : 'folder'" :size="18" /><span>{{ folder.name }}</span><Icon name="chevron" :size="14" />
          </button>
          <button v-if="moreFolders" class="text-button"
            type="button" @click="nextFolders">加载更多目录</button>
        </div>
        <form id="drive-file-filters" class="drive-search" @submit.prevent="search" aria-label="公盘文件筛选">
          <div class="drive-quick">
            <label class="drive-keyword">
              <Icon name="search" :size="16" />
              <input v-model="filters.keyword" type="search" maxlength="200" aria-label="按文件名称搜索"
                :placeholder="selected ? '搜索当前目录下的文件' : space === 'ALL' ? '搜索我能查看的文件' : '搜索当前范围内的文件（含子目录）'" />
            </label>
            <select v-model="filters.fileType" aria-label="文件类型">
              <option value="">全部格式</option>
              <option v-for="ext in driveAccept.split(',')" :key="ext" :value="ext.slice(1)">
                {{ ext.slice(1).toUpperCase() }}
              </option>
            </select>
            <button class="secondary" type="button" :aria-expanded="advanced"
              aria-controls="drive-extra-filters" @click="advanced = !advanced">
              更多筛选 <Icon name="down" :size="14" />
            </button>
            <button type="submit" class="primary">搜索</button>
            <button type="button" class="text-button" @click="resetSearch">重置</button>
          </div>
          <div v-show="advanced" id="drive-extra-filters" class="drive-advanced">
            <label class="list-filter-field">上传人
              <input v-model="filters.uploader" maxlength="100" placeholder="姓名或工号" />
            </label>
            <label class="list-filter-field">所在目录
              <input v-model="filters.folderName" maxlength="128" placeholder="输入目录名称" />
            </label>
            <DateRangePreset label="上传日期范围" :from="filters.uploadedFrom" :to="filters.uploadedTo"
              @apply="filters.uploadedFrom = $event.from; filters.uploadedTo = $event.to; search()" />
            <label class="list-filter-field">上传开始日期
              <ConfirmedDateField v-model="filters.uploadedFrom" aria-label="上传开始日期"
                type="date" :max="filters.uploadedTo || undefined" />
            </label>
            <label class="list-filter-field">上传结束日期
              <ConfirmedDateField v-model="filters.uploadedTo" aria-label="上传结束日期"
                type="date" :min="filters.uploadedFrom || undefined" />
            </label>
          </div>
          <div v-if="filterSummary" class="drive-applied" role="status">
            <span>{{ selected ? '当前目录' : departmentName || spaceLabel }} · {{ filterSummary }}</span>
            <strong v-if="!loading && !listError">共 {{ total }} 份文件</strong>
            <button v-if="space !== 'ALL' || selected" type="button" class="text-button"
              @click="changeSpace('ALL')">在「我能查看的文件」中查找</button>
          </div>
        </form>
        <input
          ref="picker"
          type="file"
          multiple
          :accept="driveAccept"
          hidden
          @change="pickFile"
        />
        <input ref="directoryPicker" type="file" webkitdirectory multiple hidden @change="pickFile" />
        <DrivePendingUploads ref="pendingUploads" :processing="processing" @published="showPublished" @start="error = ''; notice = ''" />
        <div v-if="!listError && (documents.length || selections.size)" class="download-bar">
          <label>
            <input type="checkbox" :checked="!!checkedOnPage && checkedOnPage === selectable.length"
              :indeterminate="checkedOnPage > 0 && checkedOnPage < selectable.length"
              :disabled="!selectable.length || downloading || loading || overPageLimit"
              @change="selectDownloads(selectable, ($event.target as HTMLInputElement).checked)" />
            全选本页
          </label>
          <span v-if="selections.size">已选 {{ selections.size }} 份 · {{ driveFileSize(selectedBytes) }}</span>
          <span v-else class="muted">{{ selectable.length ? "批量操作 · 最多 50 份" : "本页文件只可查看" }}</span>
          <span v-if="overPageLimit" class="muted">最多选 50 份，请单独勾选或取消部分选择。</span>
          <button v-if="selections.size" type="button" class="text-button" @click="clearDownloads" :disabled="downloading">取消选择</button>
          <template v-if="selections.size">
            <button v-if="pickedRows.every(row => row.canFile)" class="secondary" @click="actionSheet?.open(pickedRows,'SUBMIT_FILING')">批量归档</button>
            <button v-if="pickedRows.every(row => row.canMove)" class="secondary" @click="actionSheet?.open(pickedRows,'MOVE')">批量移动</button>
            <button v-if="pickedRows.every(row => row.canDelete)" class="secondary danger" @click="actionSheet?.open(pickedRows,'DELETE')">批量删除</button>
          </template>
          <button type="button" class="secondary" :disabled="!selections.size || pickedRows.some(row => !row.canDownload) || downloading || loading" @click="downloadSelected()">
            <Icon name="download" :size="16" />{{ downloading ? "正在核对权限" : "批量下载" }}
          </button>
          <span v-if="downloadError" class="form-error" role="alert">{{ downloadError }}</span>
        </div>
        <div v-if="listError" class="drive-list-error" role="alert">
          <span>{{ listError }}</span>
          <button type="button" class="secondary" @click="open(selected)">重试</button>
        </div>
        <div v-else ref="fileList" class="drive-table-wrap" tabindex="-1" role="region"
          :aria-label="'文件列表，第 ' + page + ' 页'" :aria-busy="loading">
          <table class="drive-table">
            <thead>
              <tr>
                <th>文件名称</th>
                <th>文件大小</th>
                <th>上传人</th>
                <th>上传时间</th>
                <th>所在目录</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="document in documents" :key="document.id" @contextmenu.prevent="actionSheet?.open([document])"
                @dblclick="!($event.target as HTMLElement).closest('button,input') && (isDrivePreviewable(document.currentVersion.mediaType) ? read(document) : detailId = document.id)" :class="{ picked: selections.has(document.id) }">
                <td class="drive-name-cell">
                  <div class="drive-file-title">
                    <input type="checkbox" :aria-label="'选择文件 ' + document.name" :checked="selections.has(document.id)"
                      :title="selectableRow(document) ? '选择文件' : '仅可查看'"
                      :disabled="!selectableRow(document) || downloading || loading || (!selections.has(document.id) && selections.size >= 50)"
                      @change="selectDownloads([document], ($event.target as HTMLInputElement).checked)" />
                    <span class="drive-ext" :data-format="document.name.split('.').at(-1)?.toLowerCase()">{{
                      document.name.split(".").at(-1)?.toUpperCase()
                    }}</span
                    ><button class="file-name" @click="detailId = document.id">
                      {{ document.name }}
                    </button>
                  </div>
                  <div class="file-state">
                    <span>V{{ document.currentVersion.versionNo }}</span>
                    <small class="compact-info">{{ driveFileSize(document.currentVersion.byteSize) }} · {{ dateTime(document.createdAt) }}</small>
                    <span>{{ statuses[document.filingState || ""] || "未归档" }}{{ document.filingVersion && document.filingVersion !== document.currentVersion.versionNo ? " · V" + document.filingVersion : "" }}</span>
                    <span v-if="document.returnReason">退回原因 · {{ document.returnReason }}</span>
                    <span v-if="document.dueOn">{{ document.dueOn }} 到期</span>
                  </div>
                </td>
                <td class="muted">
                  {{ driveFileSize(document.currentVersion.byteSize) }}
                </td>
                <td class="drive-uploader">{{ document.uploadedByName }}</td>
                <td class="drive-uploaded-at muted">
                  {{ dateTime(document.createdAt) }}
                </td>
                <td>
                  <span
                    class="drive-location"
                    :title="document.folderName || '目录未授权'"
                    ><Icon name="folder" :size="16" /><span>{{
                      document.folderName || "目录未授权"
                    }}</span></span
                  >
                </td>
                <td class="drive-row-actions">
                  <button
                    v-if="isDrivePreviewable(document.currentVersion.mediaType)"
                    class="text-button"
                    @click="read(document)"
                  >阅读</button>
                  <button v-if="document.canFile" class="text-button" @click="actionSheet?.open([document],'SUBMIT_FILING')">归档</button>
                  <button v-if="document.canDelete" class="text-button danger" @click="actionSheet?.open([document],'DELETE')">删除</button>
                  <button class="text-button" title="文件与版本、移动及更多操作" @click="actionSheet?.open([document])">更多</button>
                </td>
              </tr>
              <tr v-if="!documents.length">
                <td colspan="6" class="drive-empty">
                  <span v-if="loading" role="status">正在读取文件…</span>
                  <EmptyState v-else-if="currentChecks.length" icon="upload"
                    :title="currentChecks.some(task => task.stage === 'blocked') ? '文件已接收，等待服务恢复' : '正在处理已接收的文件'"
                    hint="文件发布后会显示在这里，无需重复上传。" />
                  <template v-else-if="filterSummary">
                    <EmptyState icon="search" title="没有匹配的文件" hint="可以调整文件名、日期或搜索范围。" />
                    <button type="button" class="text-button" @click="resetSearch">清除筛选</button>
                  </template>
                  <EmptyState v-else icon="folder" title="暂无已发布文件"
                    :hint="selected?.canUpload ? '可通过上方的「上传文件」添加资料。' : folders.length ? '进入上方目录查看资料。' : '试试切换资料空间。'" />
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <footer v-if="!listError" class="list-footer">
          <button
            type="button"
            class="secondary list-refresh"
            :disabled="loading"
            @click="load()"
          >
            刷新列表
          </button>
          <div class="list-pagination">
            <span class="list-total">共 {{ total }} 份文件</span
            ><template v-if="total > 20">
              <button
                class="secondary"
                :disabled="loading || page <= 1"
                @click="turnPage(-1)"
              >
                上一页</button
              ><span>{{ page }} / {{ Math.ceil(total / 20) }}</span
              ><button
                class="secondary"
                :disabled="loading || page * 20 >= total"
                @click="turnPage(1)"
              >
                下一页
              </button>
            </template>
          </div>
        </footer>
          </div>
        </div>
      </template>
    </section>
  </div>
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
    :page-path="preview ? `/drive/documents/${reading.id}/previews/${preview.previewId}/pages` : ''"
    :loading="readingBusy"
    :loading-message="readingMessage"
    :prefetch-pages="reading.currentVersion.mediaType === 'application/pdf' ? 2 : 0"
    :original-source="reading.currentVersion.mediaType === 'application/pdf' && (reading.canDownload ?? reading.actions?.includes('DOWNLOAD'))
      ? { url: `/api/v1/drive/documents/${reading.id}/download?versionId=${reading.currentVersion.id}`, size: reading.currentVersion.byteSize } : undefined"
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
.work-tools,.file-state,.tree-node,.work-columns { display:flex; gap:8px; align-items:center; min-width:0; }
.work-tools {flex-wrap:wrap; margin:14px 0}
.work-tools select {width:auto; max-width:100%}
.work-columns {align-items:flex-start;gap:18px}
.work-list {flex:1;min-width:0;container-type:inline-size}
.work-tree {position:sticky;top:84px;width:228px; min-width:166px; max-width:38%; height:min(68vh,750px); padding-right:10px; overflow:auto; resize:horizontal; border-right:1px solid var(--line)}
.work-tree strong {display:block; margin:10px 6px; color:var(--text-secondary); font-size:13px}
.work-tree button {background:none; border:0; color:inherit; min-height:34px; text-align:left; font:inherit; font-size:14px}
.work-tree .tree-name {white-space:nowrap; overflow:hidden; text-overflow:ellipsis; width:100%}
.tree-node {gap:0; border-radius:7px}
.tree-node:hover,.tree-node.active {background:var(--brand-soft);color:var(--brand)}
.tree-name svg {vertical-align:middle}
.file-state {margin:6px 0 0 25px; flex-wrap:wrap; color:var(--text-secondary);font-size:12px}
.file-state span:not(:first-child),.restricted {color:var(--brand);background:var(--brand-soft);border-radius:5px;padding:2px 6px}
@media(max-width:1250px){.work-columns {display:block}.work-tree{position:static;width:100%;max-width:100%;height:auto;max-height:240px;resize:vertical;border:1px solid var(--line);margin-bottom:12px}}
.file-name {
  border: 0;
  background: none;
  text-align: left;
  font: inherit;
  cursor: pointer;
  color: var(--ink);
  word-break: break-all;
}
.drive-heading, .drive-heading-actions, .drive-views, .drive-views button, .drive-space-card,
.drive-toolbar, .drive-toolbar-actions, .drive-crumb, .drive-folder, .drive-folder-strip,
.drive-departments, .drive-department-options, .drive-applied, .drive-list-error {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.drive-heading, .drive-toolbar { justify-content: space-between; flex-wrap: wrap; }
.drive-heading { margin-bottom: 14px; gap: 12px; }
.drive-heading h1 { margin: 0; }
.drive-heading-actions { gap: 12px; flex-wrap:wrap; }
.drive-heading-actions button { white-space:nowrap; }
.drive-views {
  padding: 3px;
  gap: 2px;
  border: 1px solid var(--line);
  border-radius: 9px;
  background: var(--surface);
}
.drive-views button, .drive-crumb button, .drive-department-option, .drive-space-card {
  background: none;
  border: 0;
  color: var(--text-secondary);
  border-radius: 6px;
  font: inherit;
  font-size: 13px;
  padding: 6px 10px;
}
.drive-views button:hover, .drive-department-option:hover { color: var(--ink); background: var(--surface-muted); }
.drive-views [aria-pressed=true], .drive-department-option[aria-pressed=true] {
  background: var(--brand-soft);
  color: var(--brand-hover);
  font-weight: 650;
}
.drive-files {
  --drive-accent: var(--paper-gold, var(--brand));
  --drive-accent-text: var(--paper-gold-text, var(--brand-hover));
  padding: 16px clamp(14px, 1.4vw, 22px) 10px;
  min-width: 0;
}
.drive-files:has(.drive-spaces) { padding-top: 0; }
.drive-space-grid {
  display: flex;
  gap: clamp(12px, 2vw, 32px);
  border-bottom: 1px solid var(--line);
}
.drive-space-card {
  padding: 13px 5px;
  margin-bottom: -1px;
  font-size: 14px;
  font-weight: 550;
  border-radius: 0;
  border-bottom: 2px solid transparent;
}
.drive-space-card:hover, .drive-space-card[aria-pressed=true] { color: var(--drive-accent-text); }
.drive-space-card[aria-pressed=true] { border-color: var(--drive-accent); font-weight: 700; }
.drive-access-note {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 12px 0 0;
  color: var(--text-secondary);
  font-size: 13px;
  line-height: 1.6;
}
.drive-access-note svg { flex: none; color: var(--drive-accent-text); }
.drive-departments {
  padding: 10px 0;
  border-bottom: 1px solid var(--line);
}
.drive-departments-label { flex: none; font-size: 12px; color: var(--text-secondary); }
.drive-department-select { display: none; }
.drive-department-options {
  gap: 4px;
  flex-wrap: wrap;
  padding: 2px;
}
.drive-department-option { flex-shrink: 0; min-height: 32px; }
.drive-toolbar { margin: 12px 0; min-height: 36px; }
.drive-toolbar-actions { margin-left: auto; flex-wrap: wrap; }
.drive-toolbar-actions > .muted { font-size: 12px; }
.drive-crumb { gap: 4px; flex-wrap: wrap; color: var(--text-secondary); }
.drive-crumb button { padding: 6px; overflow-wrap: anywhere; }
.drive-crumb button:hover:not(:disabled) { color: var(--brand-hover); background: var(--brand-soft); }
.drive-crumb button[aria-current] { color: var(--ink); font-size: 15px; font-weight: 650; }
.drive-crumb .drive-up {
  display: grid;
  place-items: center;
  border: 1px solid var(--line);
  width: 34px;
  height: 34px;
}
.drive-up svg { transform: rotate(-90deg); }
.drive-folder-strip { gap: 8px; flex-wrap: wrap; margin: 0 0 14px; max-height:146px; overflow:auto; align-content:flex-start; }
@media(min-width:1251px){ .work-tree + .work-list .drive-folder-strip {max-height:96px} }
.drive-folder {
  justify-content: flex-start;
  padding: 9px 10px;
  width: min(calc(25% - 8px), 248px);
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: 7px;
  color: var(--ink);
  font-weight: 550;
  font-size: 13px;
}
.drive-folder span { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.drive-folder svg { color: var(--drive-accent-text); flex-shrink: 0; }
.drive-folder svg:last-child { margin-left: auto; color: var(--text-secondary); }
.drive-folder:hover, .drive-folder:focus-visible {
  color: var(--drive-accent-text);
  border-color: var(--drive-accent);
  background: var(--brand-soft);
}
.drive-search { margin: 0 0 14px; }
.drive-quick {
  display: grid;
  grid-template-columns: minmax(180px, 480px) minmax(110px, 140px) auto auto auto;
  justify-content: start;
  align-items: center;
  gap: 8px;
}
.drive-quick > button { white-space: nowrap; }
.drive-quick > button[aria-expanded=true] { background: var(--brand-soft); color: var(--brand-hover); }
.drive-quick > button[aria-expanded=true] svg { transform: rotate(180deg); }
.drive-keyword { position: relative; display: block; min-width: 0; margin: 0; }
.drive-keyword svg {
  position: absolute;
  left: 11px;
  top: calc(50% - 8px);
  color: var(--text-secondary);
  pointer-events: none;
}
.drive-keyword input { padding-left: 34px; }
#drive-file-filters :deep(input), #drive-file-filters :deep(select) {
  width: 100%;
  min-width: 0;
  min-height: 36px;
  height: 36px;
  font-size: 13px;
}
.drive-advanced {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(155px, 100%), 1fr));
  gap: 12px;
  background: var(--surface-muted);
  margin-top: 10px;
  padding: 12px;
  border-radius: 8px;
}
.drive-advanced :deep(.list-filter-field) {
  display: grid;
  min-width: 0;
  margin: 0;
  gap: 5px;
  font-size: 12px;
  color: var(--text-secondary);
}
.drive-applied, .drive-list-error {
  flex-wrap: wrap;
  margin-top: 10px;
  font-size: 13px;
  color: var(--text-secondary);
  overflow-wrap: anywhere;
}
.drive-applied strong { color: var(--ink); }
.drive-list-error { color: var(--danger); padding-block: 10px; }
.drive-table-wrap {
  overflow-x: auto;
  scroll-margin-top: calc(var(--platform-header-height, 0px) + 12px);
}
.drive-table-wrap:focus-visible { outline: 2px solid var(--brand); outline-offset: 2px; }
.drive-table {
  width: 100%;
  min-width: 820px;
  table-layout: fixed;
  border-collapse: collapse;
  font-size: 13px;
}
.drive-table td { white-space: normal; overflow-wrap: anywhere; }
.drive-table th:nth-child(2) { width: 86px; }
.drive-table th:nth-child(3) { width: max(92px, 10%); }
.drive-table th:nth-child(4) { width: 148px; }
.drive-table th:nth-child(5) { width: 15%; }
.drive-table th:last-child { width: 172px; text-align: right; }
.drive-table th, .drive-table td { padding: 10px; border-bottom: 1px solid var(--line); }
.drive-table th {
  background: var(--surface-muted);
  text-align: left;
  color: var(--text-secondary);
  font-weight: 600;
}
.drive-table tbody tr:hover { background: var(--surface-muted); }
.drive-file-title, .drive-location { display: flex; align-items: center; gap: 9px; }
.drive-file-title .file-name { min-width: 0; padding: 0; line-height: 1.55; font-size: 14px; font-weight: 550; }
.drive-file-title .file-name:hover { color: var(--brand-hover); text-decoration: underline; }
.drive-uploader { overflow-wrap: anywhere; }
.drive-uploaded-at { white-space: nowrap; font-size: 12px; font-variant-numeric: tabular-nums; }
.drive-location { gap: 6px; color: var(--text-secondary); font-size: 12px; }
.drive-location > span { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.drive-location .p-icon { flex-shrink: 0; }
.drive-row-actions { text-align: right; white-space: nowrap; }
.drive-row-actions .text-button { min-width:0; padding-inline: 4px; font-size: 13px; }
.drive-ext {
  flex-shrink: 0;
  width: 41px;
  padding: 5px 0;
  text-align: center;
  font: 650 11px/1.5 ui-monospace, monospace;
  color: var(--brand-hover);
  background: var(--brand-soft);
  border-radius: 5px;
}
.drive-ext:is([data-format=xls], [data-format=xlsx], [data-format=csv]) { color: var(--success); background: var(--success-soft); }
.drive-ext[data-format=pdf] { color: var(--danger); background: var(--danger-soft); }
.drive-ext:is([data-format=ppt],[data-format=pptx]) { color: var(--warning); background: var(--warning-soft); }
.drive-table .drive-empty { text-align: center; padding: 14px; color: var(--text-secondary); }
.compact-info {display:none;font:inherit}
@container (min-width: 730px) and (max-width: 960px) {
  .drive-table { min-width:0; }
  .drive-table :is(th,td):is(:nth-child(2),:nth-child(4)) {display:none}
  .compact-info {display:inline}
  .drive-table th:nth-child(5) {width:18%}
}
/* 小屏把文件元数据和操作放在文件名下，避免横向寻找操作列。 */
@media (max-width: 1070px) {
  .drive-department-options { display: none; }
  .drive-department-select { display: block; flex: 1; width: 0; min-width: 0; max-width: 360px; }
}
@container (max-width: 729.99px) {
  .drive-table { display: block; min-width: 0; }
  .drive-table thead { display: none; }
  .drive-table tbody { display: block; }
  .drive-table tr { display: flex; flex-wrap: wrap; gap: 6px 14px; padding: 14px 2px; border-top: 1px solid var(--line); }
  .drive-table td { border: 0; padding: 0; min-width: 0; max-width: 100%; font-size: 12px; color: var(--text-secondary); }
  .drive-table .drive-name-cell, .drive-table .drive-empty { width: 100%; }
  .drive-table .drive-row-actions { margin-left: auto; }
  .drive-location > span { white-space: normal; overflow-wrap: anywhere; }
  .drive-file-title .file-name { color: var(--ink); }
}
@media (max-width: 880px) {
  .drive-folder { width: calc(50% - 4px); }
  .drive-quick { grid-template-columns: minmax(80px, 1fr) auto auto auto; }
  .drive-keyword { grid-column: 1/-1; }
}
@media (max-width: 580px) {
  .drive-space-grid { display: grid; grid-template-columns: repeat(3, 1fr) 1.75fr; gap: 4px; }
  .drive-space-card { justify-content: center; padding: 12px 0; font-size: 13px; }
  .drive-space-card svg { display: none; }
  .drive-heading-actions { width: 100%; gap:6px; }
  .drive-heading-actions button { padding-inline:7px; font-size:13px; }
  .drive-heading-actions svg { display:none; }
  .work-tools {display:grid;grid-template-columns:auto minmax(0,1fr); align-items:stretch}
  .work-tools select {min-width:0}
  .work-tools select:nth-child(3){grid-column:1/-1}
  .drive-toolbar-actions:has(.muted, .primary) { width: 100%; justify-content: space-between; }
  .drive-toolbar-actions { gap: 6px; }
  .drive-quick { gap: 6px; }
  .drive-quick > button, .drive-toolbar-actions > button { padding-inline: 8px; font-size: 13px; }
  .drive-quick > select { padding-inline: 6px; }
  .drive-table .drive-row-actions { width: 100%; text-align: left; }
  .drive-file-title .file-name { white-space: normal; overflow-wrap: anywhere; }
  .drive-row-actions .text-button { min-height: 34px; padding: 4px 10px 4px 0; }
}
@media (max-width: 380px) {
  .drive-quick { grid-template-columns: 1fr 1fr; }
  .drive-folder { width: 100%; }
}
.drive-notice {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 16px;
  overflow-wrap: anywhere;
  color: var(--success);
  padding: 12px 16px;
  background: var(--success-soft);
  border-radius: 10px;
}
.drive-upload-strip, .drive-upload-folders {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 16px;
  padding: 12px;
  margin-bottom: 12px;
  background: var(--surface-muted);
  border: 1px dashed var(--line);
  border-radius: 8px;
  font-size: 13px;
  overflow-wrap: anywhere;
}
.drive-upload-folders {max-height: min(320px,45vh);overflow-y:auto;}
.drive-upload-strip.dragging { border-color: var(--brand); background: var(--brand-soft); }
.drive-upload-strip.dragging > * { pointer-events: none; }
.drive-upload-strip div { flex: 1 1 172px; min-width: 0; }
.drive-upload-strip span { display: block; font-size: 12px; color: var(--text-secondary); }
.drive-upload-folders strong { width: 100%; }
.drive-upload-folders button { white-space: normal; text-align: left; height: auto; max-width: 100%; }
@media (pointer: coarse) { .drive-upload-strip .drop-tip { display: none; } }
.drive-notice { overflow-wrap: anywhere; }
.download-bar { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 14px; margin: 12px 0 8px; font-size: 13px; }
.drive-files .download-bar label { display: inline-flex; flex-direction: row; align-items: center; gap: 8px; margin: 0 0 0 10px; cursor: pointer; }
.download-bar .secondary { margin-left: auto; }
.download-bar .form-error { width: 100%; }
.drive-table tbody tr.picked { background: var(--brand-soft); }
.download-bar input[type="checkbox"], .drive-file-title input[type="checkbox"] {
  flex: 0 0 16px; width: 16px; height: 16px; min-height: 0; padding: 0; margin: 0; accent-color: var(--brand); cursor: pointer;
}
.drive-file-title input:disabled { cursor: not-allowed; }
@media (max-width: 600px) {
  .download-bar { gap: 6px 10px; }
  .download-bar .muted:first-of-type { display: none; }
  .drive-files .download-bar label { margin-left: 2px; }
}
</style>
