<script setup lang="ts">
import { inject, onMounted, onUnmounted, ref } from "vue";
import { api, mutate } from "./api";
import { driveAccept, uploadDrive, waitDriveUpload } from "./driveUpload";

/** 本人尚未发布的文件及版本；每次查询均由服务端按当前目录或文档授权过滤。 */
interface PendingUpload {
  uploadId: string;
  businessContextId: string;
  originalName: string;
  expectedSize: number;
  purpose: "DRIVE_FILE" | "DRIVE_VERSION";
  state: "OPEN" | "CHECK_PENDING" | "COMPLETE";
  jobId?: string;
  jobState?: string;
  errorCode?: string;
}
const emit = defineEmits<{ published: [] }>();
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
async function refresh(next = page.value) {
  try {
    const data = await api<{ items: PendingUpload[]; hasNext: boolean }>(
      `/drive/uploads/pending?page=${next}`,
      { signal: controller.signal },
      false,
    );
    page.value = next;
    rows.value = data.items;
    hasNext.value = data.hasNext;
    if (!rows.value.length && next > 1) await refresh(next - 1);
  } catch (failure) {
    if (!controller.signal.aborted) error.value = (failure as Error).message;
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
      await api("/drive/documents", {
        method: "POST",
        headers: { "X-Operation-Id": row.uploadId },
        signal: controller.signal,
        body: JSON.stringify({
          folderId: row.businessContextId,
          uploadSessionId: row.uploadId,
          name: row.originalName,
        }),
      });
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
    }
    message.value = `已发布「${row.originalName}」。`;
    emit("published");
  } catch (failure) {
    if (!controller.signal.aborted) error.value = (failure as Error).message;
  } finally {
    busy.value = false;
    if (!controller.signal.aborted) await refresh();
  }
}
async function discard(row: PendingUpload) {
  busy.value = true;
  error.value = "";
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
  <details v-if="rows.length || message || error" class="panel">
    <summary>我的待处理上传</summary>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <p v-if="message" role="status">{{ message }}</p>
    <ul>
      <li v-for="row in rows" :key="row.uploadId">
        {{ row.originalName }} ·
        {{ row.purpose === "DRIVE_VERSION" ? "新版本" : "新文件" }} ·
        {{
          row.state === "OPEN"
            ? "分片未传完"
            : row.state === "COMPLETE"
              ? "待发布"
              : row.jobState === "FAILED"
                ? "处理失败"
                : "处理中"
        }}
        <button
          v-if="row.state === 'OPEN'"
          :disabled="busy"
          @click="choose(row)"
        >
          选择原件续传
        </button>
        <button v-else :disabled="busy" @click="resume(row)">
          {{
            row.state === "COMPLETE"
              ? "发布"
              : row.jobState === "FAILED"
                ? "重试"
                : "继续办理"
          }}
        </button>
        <button
          v-if="row.state === 'OPEN' || row.jobState === 'FAILED'"
          :disabled="busy"
          @click="discard(row)"
        >
          取消上传
        </button>
      </li>
    </ul>
    <input
      ref="picker"
      type="file"
      :accept="driveAccept"
      hidden
      @change="fileChosen"
    />
    <button :disabled="busy" @click="refresh()">刷新</button>
    <button v-if="page > 1" :disabled="busy" @click="refresh(page - 1)">
      上一页
    </button>
    <button v-if="hasNext" :disabled="busy" @click="refresh(page + 1)">
      下一页
    </button>
  </details>
</template>
