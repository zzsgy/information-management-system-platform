import { api, ApiError } from "./api";

/** 同一上传在首次发布和待处理列表中共用操作号，重试不会生成两份首版。 */
export function publishDriveFile(uploadId: string, folderId: string, name: string, signal: AbortSignal) {
  return api<{ id: string; name: string }>("/drive/documents", {
    method: "POST",
    headers: { "X-Operation-Id": uploadId },
    signal,
    body: JSON.stringify({ folderId, uploadSessionId: uploadId, name }),
  });
}

/** 待处理任务与正式文件展示相同的大小和共享范围。 */
export function driveFileSize(value: number) {
  if (value < 1024) return value + " B";
  return value < 1048576
    ? `${(value / 1024).toFixed(1)} KB`
    : `${(value / 1048576).toFixed(1)} MB`;
}
export const folderZones: Record<string, string> = {
  COMPANY_SHARED: "公司共享", DEPARTMENT_SHARED: "部门共享", DEPARTMENT_INTERNAL: "部门内部",
};

export const driveAccept =
  ".doc,.docx,.xls,.xlsx,.ppt,.pptx,.pdf,.txt,.csv,.jpg,.jpeg,.png,.tif,.tiff,.zip,.rar,.7z,.dwg,.dxf";
/** 初次上传与版本上传复用分片链路，只有检测通过后才向业务层返回会话标识。 */
export async function uploadDrive(
  file: File,
  context: string,
  purpose: "DRIVE_FILE" | "DRIVE_VERSION",
  progress: (label: string, value: number | null) => void,
  signal: AbortSignal,
  existingId?: string,
) {
  const extension = file.name.split(".").at(-1)?.toLowerCase();
  if (
    file.size < 1 ||
    file.size > 5 * 1024 ** 3 ||
    !driveAccept.split(",").includes("." + extension)
  )
    throw Error("请选择允许格式的文件，单件上限为5 GB。");
  const hash = await new Promise<string>((resolve, reject) => {
    const worker = new Worker(
      new URL("./driveHash.worker.ts", import.meta.url),
      { type: "module" },
    );
    const stop = () => {
      worker.terminate();
      reject(Error("上传已取消，文件尚未发布。"));
    };
    const cleanup = () => {
      worker.terminate();
      signal.removeEventListener("abort", stop);
    };
    if (signal.aborted) {
      stop();
      return;
    }
    signal.addEventListener("abort", stop, { once: true });
    worker.onmessage = (event) => {
      if (event.data.hash) {
        cleanup();
        resolve(event.data.hash);
      } else if (event.data.error) {
        cleanup();
        reject(Error(event.data.error));
      } else progress("正在计算文件摘要", event.data.progress);
    };
    worker.onerror = () => {
      cleanup();
      reject(Error("文件摘要计算失败。"));
    };
    worker.postMessage(file);
  });
  type Upload = {
    uploadId: string;
    partSize: number;
    receivedParts: number[];
    expectedSha256: string;
    state: string;
    jobId?: string;
  };
  const session = existingId
    ? await api<Upload>(`/storage/upload-sessions/${existingId}`, { signal })
    : await api<Upload>("/storage/upload-sessions", {
        method: "POST",
        signal,
        headers: { "X-Operation-Id": crypto.randomUUID() },
        body: JSON.stringify({
          module: "DRIVE",
          purpose,
          businessContextId: context,
          originalName: file.name,
          expectedSize: file.size,
          expectedSha256: hash,
          expectedMediaType: "application/octet-stream",
        }),
      });
  if (existingId && session.expectedSha256 !== hash)
    throw Error("所选文件与原上传的摘要不同，请选择同一份原件。");
  if (session.state === "COMPLETE") return session.uploadId;
  if (session.state === "CHECK_PENDING" && session.jobId) {
    await waitDriveUpload(session.jobId, progress, signal, file.name);
    return session.uploadId;
  }
  if (session.state !== "OPEN")
    throw Error("该上传已结束，请刷新我的待处理上传。");
  const accepted = new Set(session.receivedParts);
  const count = Math.ceil(file.size / session.partSize);
  for (let part = 1; part <= count; part++) {
    if (accepted.has(part)) continue;
    const offset = (part - 1) * session.partSize,
      blob = file.slice(offset, offset + session.partSize),
      digest = await crypto.subtle.digest("SHA-256", await blob.arrayBuffer());
    await api(`/storage/upload-sessions/${session.uploadId}/parts/${part}`, {
      method: "PUT",
      signal,
      headers: {
        "Content-Type": "application/octet-stream",
        "Content-Range": `bytes ${offset}-${offset + blob.size - 1}/${file.size}`,
        "X-Content-SHA256": Array.from(new Uint8Array(digest), (n) =>
          n.toString(16).padStart(2, "0"),
        ).join(""),
      },
      body: blob,
    });
    progress("正在上传", Math.round((part / count) * 100));
  }
  const task = await api<{ jobId: string }>(
    `/storage/upload-sessions/${session.uploadId}/complete`,
    {
      method: "POST",
      signal,
      headers: { "X-Operation-Id": session.uploadId },
      body: JSON.stringify({ partCount: count, finalSha256: hash }),
    },
  );
  await waitDriveUpload(task.jobId, progress, signal, file.name);
  return session.uploadId;
}
/** 页面离开或等待到期后，仍可在本人的待处理列表继续同一后台任务。 */
export async function waitDriveUpload(
  jobId: string,
  progress: (label: string, value: number | null) => void,
  signal: AbortSignal,
  name: string,
) {
  const extension = name.split(".").at(-1)?.toLowerCase();
  // 100%只代表分片传输完成；合并和检测没有可用的百分比。
  progress("文件已上传，等待处理", null);
  for (let attempt = 0; attempt < 360; attempt++) {
    signal.throwIfAborted();
    const job = await api<{
      state: string;
      jobType: string;
      errorCode: string;
      errorMessage?: string;
      requestId?: string;
    }>(`/jobs/${jobId}`, { signal }, false);
    if (job.state === "SUCCEEDED") return;
    if (
      job.errorCode &&
      !["FAILED", "CANCELLED", "UNKNOWN"].includes(job.state)
    ) {
      progress(
        new ApiError(
          job.errorCode,
          `${job.errorMessage || "文件处理服务尚未就绪"}；文件已接收，恢复后继续处理。任务编号：${jobId}`,
          job.requestId,
        ).message,
        null,
      );
      await new Promise((resolve) => setTimeout(resolve, 2000));
      continue;
    }
    if (["FAILED", "CANCELLED", "UNKNOWN"].includes(job.state)) {
      const message =
        job.errorCode === "MEDIA_TYPE_NOT_ALLOWED" && extension === "docx"
          ? `无法将「${name}」读取为标准 Word 文档。请用 Word 或 WPS 打开原件，另存为未加密的 .docx 后重试。`
          : job.errorMessage || "文件检测未完成，请联系 IT 管理员核查任务";
      throw new ApiError(
        job.errorCode || "FILE_PROCESSING_FAILED",
        `${message}\n任务编号：${jobId}`,
        job.requestId,
      );
    }

    progress(
      job.jobType === "FILE_ASSEMBLY_CHECK"
        ? job.state === "RUNNING"
          ? "文件已上传，正在合并校验"
          : "文件已上传，等待合并校验"
        : job.state === "RUNNING"
          ? "文件已上传，正在校验文件"
          : "文件已上传，等待文件校验",
      null,
    );
    await new Promise((resolve) => setTimeout(resolve, 2000));
  }
  throw Error(`文件仍在处理中，可从“我的待处理上传”继续。任务编号：${jobId}`);
}
