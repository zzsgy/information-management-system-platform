<script setup lang="ts">
import { computed, inject, onUnmounted, ref } from "vue";
import { api, ApiError, mutate } from "./api";
import { driveCheckIssue, driveFileSize, driveJobError, publishDriveFile, transferDrive, uploadDrive } from "./driveUpload";

/** 每份文件绑定选择时的公盘目录。发送完成即释放本地文件引用，检测与下一份传输并行。 */
interface Target { id: string; name: string; departmentName?: string }
interface Match { idx: number; id: string; folderId: string; versionNo: number; rowVersion: number; canEdit: boolean }
interface Entry {
  match?: Match;
  choice?: "skip" | "rename" | "version";
  key: number;
  file?: File;
  name: string;
  relativeFolder?: string;
  folderId: string;
  destination: string;
  size: number;
  sent: number;
  stage: "queued" | "sending" | "checking" | "blocked" | "publishing" | "done" | "failed" | "pending";
  label: string;
  uploadId?: string;
  documentId?: string;
}
interface Job { uploadId: string; jobId: string; jobType: string; state: string; errorCode?: string }
interface Published { id: string; name: string; folderId: string; folderName: string; rootId: string }
const emit = defineEmits<{
  published: [file: Published];
  pending: [conflict?: string];
  open: [id: string];
}>();
const rows = ref<Entry[]>([]);
const expanded = ref(true);
const processing = computed(() => new Set(rows.value.filter(r =>
  r.stage === "checking" || r.stage === "publishing" || r.stage === "blocked").map(r => r.uploadId!)));
const active = computed(() => rows.value.some(r => r.stage === "queued" || r.stage === "sending") || processing.value.size > 0);
const summary = computed(() => {
  let total = 0, sent = 0, done = 0, failed = 0, pending = 0, blocked = 0, waiting = 0, received = 0;
  for (const row of rows.value) {
    total += row.size;
    sent += row.sent;
    if (row.uploadId) received++;
    if (row.stage === "done") done++;
    if (row.stage === "failed") failed++;
    if (row.stage === "pending") pending++;
    if (row.stage === "blocked") blocked++;
    if (row.stage === "queued") waiting++;
  }
  return { total, sent, done, failed, blocked, pending, waiting, received };
});
const visible = computed(() => rows.value.length > 1 || (rows.value.length === 1 && !summary.value.done));
const controller = new AbortController();
const { signal } = controller;
let sequence = 0;
let sending = false;
let monitoring = false;
let timer: ReturnType<typeof setTimeout> | undefined;

const ask = inject<(title: string) => Promise<string | null>>("askPassword")!;
const pending = ref<Entry[]>([]), checkingNames = ref(false), checkError = ref("");
const conflicts = computed(() => pending.value.filter(row => row.match));

/** 按一百份一批核对同名文件，用户决策前不传输原件。 */
async function add(files: File[], folder: Target, relativePaths?: Map<File,string>) {
  if (checkingNames.value || pending.value.length) { checkError.value = "请先完成当前文件名核对，再添加下一批文件。"; return; }
  const batch: Entry[] = [];
  checkError.value = "";
  const root = folder.departmentName && folder.departmentName !== folder.name
    ? folder.departmentName + " / " + folder.name : folder.name;
  for (const file of files) {
    const relativeFolder = relativePaths?.get(file) || file.webkitRelativePath?.split("/").slice(0, -1).join("/") || undefined;
    batch.push({
      key: ++sequence, file, name: file.name, relativeFolder, folderId: folder.id,
      destination: relativeFolder ? root + " / " + relativeFolder : root,
      size: file.size, sent: 0, stage: "queued", label: "等待上传",
    });
  }
  checkingNames.value = true;
  try {
    for (let offset=0;offset<batch.length;offset+=100) {
      const group=batch.slice(offset,offset+100);
      const matches=await api<Match[]>(`/drive/folders/${folder.id}/conflicts`, {
        method:"POST", signal, body:JSON.stringify({ files:group.map(({ name, relativeFolder }) => ({name,relativeFolder})) })
      });
      for (const match of matches) {
        const row=group[match.idx];
        row.match=match;
        row.choice="skip";
        row.name=row.name.replace(/(\.[^.]+)$/, " (副本)$1");
      }
    }
    pending.value=batch;
    if (!conflicts.value.length) enqueue();
  } catch (failure) { if (!signal.aborted) checkError.value=(failure as Error).message; }
  finally { checkingNames.value = false; }
}

function enqueue() {
  checkError.value = "";
  const accepted = pending.value.filter(row => row.choice !== "skip");
  pending.value = [];
  if (!accepted.length) return;
  if (!active.value) rows.value = [];
  for (const row of accepted) rows.value.push(row);
  expanded.value = true;
  if (!sending) void sendQueue();
}

/** 同一时间只对一份文件做摘要和分片传输，不随文件总数增加内存占用。 */
async function sendQueue() {
  sending = true;
  for (const row of rows.value) {
    if (signal.aborted) return;
    if (row.stage !== "queued") continue;
    row.stage = "sending";
    try {
      if (row.choice === "version" && row.match) {
        // 新版本必须在原文档的 EDIT 上下文独立上传，不能挪用目录上传凭据。
        const target=row.match;
        row.name=row.file!.name;
        row.uploadId=await uploadDrive(row.file!,target.id,"DRIVE_VERSION",(label,value) => {
          row.label=label + (value == null ? "" : " " + value + "%");
        },signal);
        row.sent=row.size;
        const password=await ask(`将「${row.name}」发布为 V${target.versionNo+1}`);
        if (!password) {
          row.stage="pending";
          row.label="已检测，请在待处理上传中继续发布版本";
          emit("pending");
          continue;
        }
        await mutate(`/drive/documents/${target.id}/versions`,"POST",{uploadSessionId:row.uploadId,reason:"同名文件更新"},
          target.id,"DRIVE_DOCUMENT","EDIT",password,target.rowVersion);
        row.stage="done";
        row.label="已发布新版本";
        row.documentId=target.id;
        emit("published",{id:target.id,name:row.name,folderId:target.folderId,folderName:row.destination,rootId:row.folderId});
        continue;
      }
      const receipt = await transferDrive(row.file!, row.folderId, "DRIVE_FILE", (label, value, sentBytes) => {
        row.label = label + (value == null ? "" : " " + value + "%");
        if (sentBytes !== undefined) row.sent = sentBytes;
      }, signal, undefined, row.relativeFolder);
      row.uploadId = receipt.uploadId;
      row.sent = row.size;
      row.stage = "checking";
      row.label = "已接收，等待合并校验";
      if (!monitoring && !signal.aborted) {
        monitoring = true;
        timer = setTimeout(checkQueue, 300);
      }
    } catch (error) {
      if (signal.aborted) return;
      row.stage = "failed";
      row.label = (error as Error).message;
    } finally {
      row.file = undefined;
    }
  }
  sending = false;
  if (summary.value.failed) emit("pending");
}

function updateCheck(row: Entry, job: Job) {
  if (["FAILED", "CANCELLED", "UNKNOWN"].includes(job.state)) {
    row.stage = "failed";
    row.label = driveJobError(job.jobId, row.name.split(".").at(-1)?.toLowerCase(), job).message;
  } else if (job.errorCode) {
    row.stage = "blocked";
    row.label = "文件已接收，无需重传。" + (driveCheckIssue(job.errorCode) || "请联系 IT 核查文件处理服务。") + " 任务编号：" + job.jobId;
  } else {
    row.stage = "checking";
    const action = job.jobType === "FILE_ASSEMBLY_CHECK" ? "合并校验" : "文件检测";
    row.label = (job.state === "RUNNING" ? "正在进行" : "等待") + action;
  }
}

/** 同一轮内只刷新一次文件列表。某份文件重名时交由待办改名，后续文件照常发布。 */
async function checkQueue() {
  const outstanding = rows.value.filter(r => r.stage === "checking" || r.stage === "blocked");
  let published: Published | undefined;
  let conflict: string | undefined;
  let refresh = false;
  for (let start = 0; start < outstanding.length && !signal.aborted; start += 100) {
    const group = outstanding.slice(start, start + 100);
    let jobs: Map<string, Job>;
    try {
      const ids = group.map(r => r.uploadId).join(",");
      const result = await api<Job[]>("/drive/uploads/progress?uploads=" + ids, { signal }, false);
      jobs = new Map(result.map(job => [job.uploadId, job]));
    } catch (failure) {
      if (signal.aborted) return;
      for (const row of group) {
        row.stage = "pending";
        row.label = "文件已接收，可在「我的待处理上传」继续。" + (failure as Error).message;
      }
      refresh = true;
      continue;
    }
    for (const row of group) {
      if (signal.aborted) return;
      const job = jobs.get(row.uploadId!);
      if (!job) {
        row.stage = "failed";
        row.label = "当前无法查看此任务，请核对目录权限。";
        continue;
      }
      if (job.state !== "SUCCEEDED") {
        updateCheck(row, job);
        if (row.stage === "failed") refresh = true;
        continue;
      }
      row.stage = "publishing";
      row.label = "正在发布";
      try {
        const doc = await publishDriveFile(job.uploadId, row.folderId, row.name, signal);
        row.documentId = doc.id;
        row.stage = "done";
        row.label = "已发布";
        published = { ...doc, folderName: row.destination, rootId: row.folderId };
      } catch (failure) {
        if (signal.aborted) return;
        row.stage = "pending";
        if (failure instanceof ApiError && failure.code === "DUPLICATE_RECORD") {
          conflict ??= job.uploadId;
          row.label = "同名文件未覆盖，可在「我的待处理上传」改名发布。";
        } else row.label = (failure as Error).message + " 请到「我的待处理上传」核对。";
        refresh = true;
      }
    }
  }
  if (signal.aborted) return;
  if (refresh) emit("pending", conflict);
  if (published) emit("published", published);
  monitoring = processing.value.size > 0;
  if (monitoring) timer = setTimeout(checkQueue, summary.value.blocked === processing.value.size ? 5000 : 1800);
}

/** 重名文件在待办区改名发布后，原批次也要同步显示已发布。 */
function resolved(uploadId: string, document: { id: string; name: string }) {
  const row = rows.value.find(item => item.uploadId === uploadId);
  if (!row) return;
  row.stage = "done";
  row.documentId = document.id;
  row.name = document.name;
  row.label = "已发布";
}
defineExpose({ add, processing, rows, resolved, checkingNames });
onUnmounted(() => {
  controller.abort();
  clearTimeout(timer);
});
</script>

<template>
  <p v-if="checkingNames" role="status">正在核对上传目录和文件名…</p>
  <p v-if="checkError" class="form-error" role="alert">{{ checkError }}</p>
  <div v-if="conflicts.length" class="conflict-shade">
    <form role="dialog" aria-modal="true" aria-label="同名文件处理" class="panel conflict-list" @submit.prevent="enqueue">
      <h2>发现 {{ conflicts.length }} 份同名文件</h2>
      <p>共选择 {{ pending.length }} 份。同名文件默认跳过，其余文件照常上传。</p>
      <div v-for="row in conflicts" :key="row.key" class="conflict-choice">
        <strong>{{ row.file?.name }} · 当前 V{{ row.match?.versionNo }}</strong>
        <small>{{ row.destination }}</small>
        <select v-model="row.choice" aria-label="同名处理方式">
          <option value="skip">跳过</option><option value="rename">改名保留两份</option>
          <option v-if="row.match?.canEdit" value="version">上传为新版本</option>
        </select>
        <input v-if="row.choice === 'rename'" v-model.trim="row.name" required maxlength="512" aria-label="另存为" />
      </div>
      <footer>
        <button class="secondary" type="button" @click="pending = []">取消整批</button>
        <button class="primary">确认处理</button>
      </footer>
    </form>
  </div>
  <section v-if="visible" class="drive-processing" aria-label="上传进度">
    <header>
      <div class="totals" role="status">
        <strong>上传进度 · {{ rows.length }} 份</strong>
        <span>已接收 {{ summary.received }} / {{ rows.length }} 份</span>
        <span v-if="summary.waiting">排队 {{ summary.waiting }}</span>
        <span v-if="processing.size > summary.blocked">处理中 {{ processing.size - summary.blocked }}</span>
        <span>已发布 {{ summary.done }}</span>
        <span v-if="summary.blocked" class="warn">等待服务 {{ summary.blocked }}</span>
        <span v-if="summary.pending" class="warn">待办理 {{ summary.pending }}</span>
        <span v-if="summary.failed" class="warn">失败 {{ summary.failed }}</span>
      </div>
      <div class="actions">
        <button type="button" class="text-button" :aria-expanded="expanded" @click="expanded = !expanded">{{ expanded ? "收起明细" : "展开明细" }}</button>
        <button v-if="!active" type="button" class="text-button" @click="rows = []">清除记录</button>
      </div>
    </header>
    <div class="overall">
      <progress aria-label="本次已上传字节" :max="summary.total || 1" :value="summary.sent" />
      <span>已传 {{ driveFileSize(summary.sent) }} / {{ driveFileSize(summary.total) }}</span>
    </div>
    <p v-if="active">可继续上传。留在公盘可自动发布，离开后请到「我的待处理上传」续办已接收的文件。</p>
    <p v-else-if="summary.failed || summary.pending">本次处理结束。请查看下方原因，已发布的文件无需重传。</p>
    <ul v-if="expanded">
      <li v-for="row in rows" :key="row.key" :class="row.stage">
        <div><strong>{{ row.name }}</strong><small>→ {{ row.destination }}</small></div>
        <div class="state">
          <span>{{ row.label }}</span>
          <button v-if="row.documentId" class="text-button" type="button" @click="emit('open', row.documentId)">查看</button>
        </div>
      </li>
    </ul>
  </section>
</template>

<style scoped>
.conflict-shade {position:fixed;inset:0;background:#0e253855;display:grid;place-items:center;z-index:80}
.conflict-list {padding:22px;width:min(94vw,520px);max-height:88vh;overflow:auto}
.conflict-choice {display:grid;gap:8px;border-top:1px solid var(--line);padding:14px 0;overflow-wrap:anywhere}
.conflict-list footer {display:flex;gap:10px;justify-content:flex-end}
.drive-processing { background: var(--surface); border: 1px solid var(--line); border-radius: 10px; font-size: 13px; margin-bottom: 12px; overflow-wrap: anywhere; }
header, .totals, .overall, li, .state, li > div { display: flex; align-items: center; gap: 6px 14px; flex-wrap: wrap; }
header { justify-content: space-between; padding: 8px 16px; background: var(--brand-soft); border-radius: 10px 10px 0 0; }
.totals strong, .state { color: var(--brand); }
.overall { padding: 10px 16px 6px; color: var(--text-secondary); font-size: 12px; }
progress { flex: 1 1 130px; min-width: 0; height: 9px; accent-color: var(--brand); }
p { margin: 0; padding: 0 16px 8px; color: var(--text-secondary); }
ul { list-style: none; margin: 0; padding: 0; max-height: 190px; overflow-y: auto; }
li { padding: 8px 16px; border-top: 1px solid var(--line); justify-content: space-between; }
li > div { gap: 4px 9px; min-width: 0; max-width: 100%; }
small { font-size: 12px; color: var(--text-secondary); }
.queued .state { color: var(--text-secondary); }
.blocked .state, .failed .state, .pending .state, .warn { color: var(--danger, #b32430); }
@media (max-width: 600px) { header, .overall, li { padding-inline: 12px; } p { padding-inline: 12px; } }
</style>
