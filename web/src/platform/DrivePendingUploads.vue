<script setup lang="ts">
import { computed, inject, nextTick, onMounted, onUnmounted, ref } from "vue";
import { api, ApiError, mutate } from "./api";
import { driveAccept, driveCheckIssue, driveFileSize, folderZones, publishDriveFile, uploadDrive, waitDriveUpload } from "./driveUpload";

/** 本人尚未发布的文件及版本；每次查询均由服务端按当前目录或文档授权过滤。 */
interface PendingUpload {
  uploadId: string;
  businessContextId: string;
  originalName: string;
  expectedSize: number;
  /** 只显示服务器按当前权限返回的目标位置。 */
  folderName?: string;
  departmentName?: string;
  zone?: string;
  documentName?: string;
  purpose: "DRIVE_FILE" | "DRIVE_VERSION";
  state: "OPEN" | "CHECK_PENDING" | "COMPLETE";
  jobId?: string;
  jobState?: string;
  errorCode?: string;
}
const props = defineProps<{ processing: ReadonlySet<string> }>();
const emit = defineEmits<{
  start: [];
  published: [result: { id: string; name: string; folderId?: string; folderName?: string; uploadId?: string; rootId?: string }];
}>();
const panel = ref<HTMLDetailsElement>();
const renaming = ref<PendingUpload>();
const stem = ref("");
// 仅修改公盘显示名，原文件格式和原上传会话保持不变。
const extension = computed(() => {
  const name = renaming.value?.originalName || "";
  return name.slice(name.lastIndexOf("."));
});

async function editName(row: PendingUpload) {
  renaming.value = row;
  stem.value = row.originalName.slice(0, -extension.value.length);
  await nextTick();
  if (panel.value) {
    panel.value.open = true;
    panel.value.querySelector<HTMLInputElement>(".rename input")?.select();
  }
}
const ask = inject<(title: string) => Promise<string | null>>("askPassword")!;
const rows = ref<PendingUpload[]>([]),
  page = ref(1),
  hasNext = ref(false);
const busy = ref(false),
  message = ref(""),
  error = ref("");
const picker = ref<HTMLInputElement>(),
  chosen = ref<PendingUpload>();
const controller = new AbortController();
const refreshError = ref("");
async function refresh(next = page.value, conflictId?: string): Promise<void> {
  refreshError.value = "";
  try {
    const data = await api<{ items: PendingUpload[]; hasNext: boolean }>(
      `/drive/uploads/pending?page=${next}`,
      { signal: controller.signal },
      false,
    );
    page.value = next;
    // 当前页面还会自动发布的任务已在上方展示，不能在这里重复办理。
    rows.value = data.items.filter(row => !props.processing.has(row.uploadId));
    hasNext.value = data.hasNext;
    if (!data.items.length && next > 1) return await refresh(next - 1);
    if (!rows.value.some(row => row.uploadId === renaming.value?.uploadId)) renaming.value = undefined;
    if (conflictId) {
      const conflict = rows.value.find(row => row.uploadId === conflictId);
      if (conflict) {
        error.value = "该目录已有同名文件。请修改下方名称，无需重新上传，也不会覆盖已有文件。";
        await editName(conflict);
      } else {
        error.value = "目录中已有同名文件。找到这份待发布文件后，点“改名发布”即可保留两份。";
      }
    }
  } catch (failure) {
    if (!controller.signal.aborted) refreshError.value = (failure as Error).message;
  }
}
defineExpose({ refresh });
onMounted(() => {
  void refresh();
});
onUnmounted(() => controller.abort());

function choose(row: PendingUpload) {
  chosen.value = row;
  picker.value?.click();
}
async function fileChosen(event: Event) {
  const input = event.target as HTMLInputElement,
    file = input.files?.[0],
    row = chosen.value;
  input.value = "";
  if (row && file) await resume(row, file);
}
async function resume(row: PendingUpload, file?: File) {
  busy.value = true;
  emit("start");
  error.value = "";
  message.value = "";
  const progress = (label: string, percent: number | null) => {
    message.value = percent === null ? label : `${label} ${percent}%`;
  };
  try {
    if (file) {
      if (file.name !== row.originalName || file.size !== row.expectedSize)
        throw Error("请选择与原上传同名、同大小的文件。");
      await uploadDrive(
        file,
        row.businessContextId,
        row.purpose,
        progress,
        controller.signal,
        row.uploadId,
      );
    } else if (row.state === "CHECK_PENDING" && row.jobId) {
      if (row.jobState === "FAILED")
        await api(`/jobs/${row.jobId}/retry`, {
          method: "POST",
          headers: { "X-Operation-Id": row.uploadId },
          signal: controller.signal,
        });
      await waitDriveUpload(
        row.jobId,
        progress,
        controller.signal,
        row.originalName,
      );
    }
    controller.signal.throwIfAborted();
    if (row.purpose === "DRIVE_FILE") {
      const name = renaming.value?.uploadId === row.uploadId
        ? stem.value.trim() + extension.value : row.originalName;
      const published = await publishDriveFile(row.uploadId, row.businessContextId, name, controller.signal);
      emit("published", { ...published, rootId: row.businessContextId, folderName: row.folderName, uploadId: row.uploadId });
    } else {
      const doc = await api<{
        name: string;
        rowVersion: number;
        currentVersion: { versionNo: number };
      }>(`/drive/documents/${row.businessContextId}`, {
        signal: controller.signal,
      });
      const password = await ask(
        `将已检测文件作为「${doc.name}」第 ${doc.currentVersion.versionNo} 版之后的新版本发布`,
      );
      if (!password) {
        message.value = "文件已检测，可稍后发布。";
        return;
      }
      controller.signal.throwIfAborted();
      await mutate(
        `/drive/documents/${row.businessContextId}/versions`,
        "POST",
        { uploadSessionId: row.uploadId, reason: "本地文件更新" },
        row.businessContextId,
        "DRIVE_DOCUMENT",
        "EDIT",
        password,
        doc.rowVersion,
      );
      emit("published", { id: row.businessContextId, name: doc.name, folderName: row.folderName });
    }
    message.value = "";
  } catch (failure) {
    message.value = "";
    if (controller.signal.aborted) return;
    if (row.purpose === "DRIVE_FILE" && failure instanceof ApiError && failure.code === "DUPLICATE_RECORD") {
      error.value = "这个名称已被使用。换个名称即可发布，不会覆盖已有文件。";
      await editName(row);
    } else error.value = (failure as Error).message;
  } finally {
    busy.value = false;
    if (!controller.signal.aborted) await refresh();
  }
}
async function discard(row: PendingUpload) {
  busy.value = true;
  error.value = "";
  message.value = "";
  try {
    await api(`/storage/upload-sessions/${row.uploadId}`, {
      method: "DELETE",
      headers: { "X-Operation-Id": row.uploadId },
      signal: controller.signal,
    });
    message.value = "已取消上传。";
  } catch (failure) {
    if (!controller.signal.aborted) error.value = (failure as Error).message;
  } finally {
    busy.value = false;
    if (!controller.signal.aborted) await refresh();
  }
}
</script>
<template>
  <p v-if="refreshError" role="alert" class="form-error">{{ refreshError }}</p>
  <details ref="panel" v-if="rows.length || page > 1 || hasNext || message || error || refreshError" class="pending">
    <summary>我的待处理上传<span v-if="rows.some(row => row.jobState === 'PENDING' && driveCheckIssue(row.errorCode))"> · 待 IT 处理</span><span v-if="page > 1"> · 第 {{ page }} 页</span><span v-else-if="rows.length">（{{ rows.length }}{{ hasNext ? "+" : "" }}）</span></summary>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <p v-if="message" role="status">{{ message }}</p>
    <p v-if="!rows.length && (hasNext || page > 1)" class="muted">本页文件正在上方处理，可翻页查看其他上传。</p>
    <ul>
      <li v-for="row in rows" :key="row.uploadId">
        <div class="destination">
          <strong>{{ row.originalName }}</strong>
          <span class="muted">{{ driveFileSize(row.expectedSize) }} · {{ row.purpose === "DRIVE_VERSION" ? "新版本" : "新文件" }}</span>
          <span v-if="row.folderName">上传到 {{ [row.departmentName, folderZones[row.zone || ""], row.folderName].filter(Boolean).join(" / ") }}</span>
          <span v-else-if="row.purpose === 'DRIVE_FILE'" class="muted">发布到原上传目录</span>
          <span v-if="row.documentName">更新「{{ row.documentName }}」</span>
          <span v-if="row.jobState === 'PENDING' && driveCheckIssue(row.errorCode)" class="form-error">
            已接收，无需重传。{{ driveCheckIssue(row.errorCode) }} 任务编号：{{ row.jobId }}
          </span>
        </div>
        <div class="actions">
          <span class="state" :class="{ failed: row.jobState === 'FAILED' }">{{
            row.state === 'OPEN' ? '未传完' : row.state === 'COMPLETE' ? '待发布' :
            row.jobState === 'FAILED' ? '处理失败' : driveCheckIssue(row.errorCode) ? '待 IT 处理' : '处理中'
          }}</span>
          <template v-if="renaming?.uploadId !== row.uploadId">
            <button v-if="row.state === 'OPEN'" class="secondary" :disabled="busy" @click="choose(row)">选择原件续传</button>
            <button v-else class="primary" :disabled="busy" @click="resume(row)">
              {{ row.state === 'COMPLETE' ? '发布' : row.jobState === 'FAILED' ? '重试' : '继续办理' }}
            </button>
            <button v-if="row.purpose === 'DRIVE_FILE' && row.state === 'COMPLETE'" class="text-button"
              :disabled="busy" @click="editName(row)">改名发布</button>
          </template>
          <button v-if="row.state === 'OPEN' || row.jobState === 'FAILED'" class="text-button"
            :disabled="busy" @click="discard(row)">取消上传</button>
        </div>
        <form v-if="renaming?.uploadId === row.uploadId" class="rename" @submit.prevent="resume(row)">
          <label>保存为
            <span class="name-field">
              <input v-model="stem" aria-label="新的文件名" :maxlength="512 - extension.length" required :disabled="busy" />
              <span class="extension">{{ extension }}</span>
            </span>
          </label>
          <button class="primary" :disabled="busy || !stem.trim()">确认发布</button>
          <button type="button" class="text-button" :disabled="busy" @click="renaming = undefined; error = ''">取消改名</button>
        </form>
      </li>
    </ul>
    <input ref="picker" type="file" :accept="driveAccept" hidden @change="fileChosen" />
    <footer>
      <button class="text-button" :disabled="busy" @click="refresh()">刷新待处理上传</button>
      <button v-if="page > 1" class="text-button" :disabled="busy" @click="refresh(page - 1)">上一页</button>
      <button v-if="hasNext" class="text-button" :disabled="busy" @click="refresh(page + 1)">下一页</button>
    </footer>
  </details>
</template>
<style scoped>
.pending {
  margin: 12px 0;
  border: 1px solid var(--line);
  background: var(--surface);
  border-radius: 10px;
  font-size: 14px;
  overflow-wrap: anywhere;
}
.pending summary { cursor: pointer; color: var(--brand-hover); font-weight: 600; padding: 12px 16px; }
.pending p { margin: 4px 16px 12px; }
.pending ul { list-style: none; padding: 0; margin: 0; }
.pending li, .actions, .pending footer, .rename, .rename label {
  display: flex; flex-wrap: wrap; align-items: center; gap: 10px;
}
.pending li, .pending footer { margin: 0 16px; padding: 12px 0; border-top: 1px solid var(--line); }
.destination { display: grid; gap: 4px; flex: 1 1 285px; min-width: 0; }
.destination span { font-size: 13px; color: var(--text-secondary); }
.state { color: var(--brand-hover); background: var(--brand-soft); padding: 4px 8px; border-radius: 5px; }
.state.failed { color: var(--danger); background: var(--danger-soft); }
.pending .rename { flex-basis: 100%; margin: 0; background: var(--surface-muted); padding: 10px; border-radius: 8px; }
.rename label { flex: 1 1 240px; min-width: 0; flex-flow: row nowrap; margin: 0; }
.name-field { display: flex; align-items: center; gap: 6px; flex: 1; min-width: 0; }
.name-field input { min-width: 0; flex: 1; }
.extension { flex: none; color: var(--text-secondary); }
@media (max-width: 580px) {
  .pending li, .pending footer { margin: 0 10px; }
  .pending .rename label { flex-basis: 100%; }
}
</style>
