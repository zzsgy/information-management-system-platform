import { api, ApiError } from "./api";

/** 同一上传在首次发布和待处理列表中共用操作号，重试不会生成两份首版。 */
export function publishDriveFile(uploadId: string, folderId: string, name: string, signal: AbortSignal) {
  return api<{ id: string; name: string; folderId: string }>("/drive/documents", {
    method: "POST",
    headers: { "X-Operation-Id": uploadId },
    signal,
    body: JSON.stringify({ folderId, uploadSessionId: uploadId, name }),
  });
}

/** 待处理任务与正式文件展示相同的大小和共享范围。 */
export function driveFileSize(value: number) {
  if (value < 1024) return value + " B";
  if (value >= 1024 ** 3) return (value / 1024 ** 3).toFixed(2) + " GB";
  return value < 1048576
    ? `${(value / 1024).toFixed(1)} KB`
    : `${(value / 1048576).toFixed(1)} MB`;
}
export const folderZones: Record<string, string> = {
  COMPANY_SHARED: "公司共享", DEPARTMENT_SHARED: "部门共享", DEPARTMENT_INTERNAL: "部门内部",
};

export const driveAccept =
  ".doc,.docx,.xls,.xlsx,.ppt,.pptx,.pdf,.txt,.csv,.jpg,.jpeg,.png,.tif,.tiff,.zip,.rar,.7z,.dwg,.dxf";
/** 单个分片及小文件复用浏览器的原生 SHA-256。 */
async function pieceHash(piece: Blob) {
  const digest = await crypto.subtle.digest("SHA-256", await piece.arrayBuffer());
  return Array.from(new Uint8Array(digest), n => n.toString(16).padStart(2, "0")).join("");
}

/** 文件摘要和传输均有百分比，只有已确认的分片计入上传字节。 */
type Progress = (label: string, value: number | null, sentBytes?: number) => void;

/** 初次上传与版本上传复用分片链路，只有检测通过后才向业务层返回会话标识。 */
export async function uploadDrive(
  file: File,
  context: string,
  purpose: "DRIVE_FILE" | "DRIVE_VERSION",
  progress: Progress,
  signal: AbortSignal,
  existingId?: string,
) {
  const { uploadId, jobId } = await transferDrive(file, context, purpose, progress, signal, existingId);
  if (jobId) await waitDriveUpload(jobId, progress, signal, file.name);
  return uploadId;
}

/** 新文件队列在服务端接收后即可传下一份。续办及新版本沿用上面的单件等待方式。 */
export async function transferDrive(
  file: File,
  context: string,
  purpose: "DRIVE_FILE" | "DRIVE_VERSION",
  progress: Progress,
  signal: AbortSignal,
  existingId?: string,
  relativeFolder?: string,
): Promise<{ uploadId: string; jobId?: string }> {
  const extension = file.name.split(".").at(-1)?.toLowerCase();
  if (file.size < 1) throw Error("空文件无法上传。");
  if (file.size > 5 * 1024 ** 3) throw Error("单份文件不能超过 5 GB。");
  if (!driveAccept.split(",").includes("." + extension)) throw Error("公盘不支持此文件格式。");
  signal.throwIfAborted();
  progress("正在计算文件摘要", 0);
  // 只有单片大小以内的文件一次读入，较大的文件继续在 Worker 中分段计算。
  const hash = file.size <= 8 * 1024 * 1024 ? await pieceHash(file) : await new Promise<string>((resolve, reject) => {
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
  signal.throwIfAborted();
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
          relativeFolder,
          originalName: file.name,
          expectedSize: file.size,
          expectedSha256: hash,
          expectedMediaType: "application/octet-stream",
        }),
      });
  if (existingId && session.expectedSha256 !== hash)
    throw Error("所选文件与原上传的摘要不同，请选择同一份原件。");
  if (session.state === "COMPLETE") return { uploadId: session.uploadId };
  if (session.state === "CHECK_PENDING" && session.jobId)
    return { uploadId: session.uploadId, jobId: session.jobId };
  if (session.state !== "OPEN")
    throw Error("该上传已结束，请刷新我的待处理上传。");
  const accepted = new Set(session.receivedParts);
  const count = Math.ceil(file.size / session.partSize);
  const partSize = (part: number) => Math.min(session.partSize, file.size - (part - 1) * session.partSize);
  let sent = session.receivedParts.reduce((sum, part) => sum + partSize(part), 0);
  const remaining = Array.from({ length: count }, (_, i) => i + 1).filter(part => !accepted.has(part));
  progress("正在上传", Math.floor(sent / file.size * 100), sent);
  async function send(part: number) {
    const offset = (part - 1) * session.partSize;
    const blob = file.slice(offset, offset + partSize(part));
    const digest = count === 1 ? hash : await pieceHash(blob);
    await api(`/storage/upload-sessions/${session.uploadId}/parts/${part}`, {
      method: "PUT",
      signal,
      headers: {
        "Content-Type": "application/octet-stream",
        "Content-Range": `bytes ${offset}-${offset + blob.size - 1}/${file.size}`,
        "X-Content-SHA256": digest,
      },
      body: blob,
    });
    sent += blob.size;
    progress("正在上传", Math.floor(sent / file.size * 100), sent);
  }
  // 最多两片在途。两片都结束后才提示续传，避免上一批回执影响下一次进度。
  for (let i = 0; i < remaining.length; i += 2) {
    signal.throwIfAborted();
    const results = await Promise.allSettled(remaining.slice(i, i + 2).map(send));
    for (const result of results) if (result.status === "rejected") throw result.reason;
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
  return { uploadId: session.uploadId, jobId: task.jobId };
}
/** 当前员工已通过上传鉴权。这里显示的仅是后台服务需要 IT 处理的原因。 */
export function driveCheckIssue(code?: string) {
  switch (code) {
    case "SERVICE_IDENTITY_SCOPE_MISMATCH":
      return "请 IT 在「运维与审计 → 部署与服务 → 服务授权 → 公盘文件检测」核对待检部门。";
    case "SERVICE_IDENTITY_EXPIRED":
      return "请 IT 在「运维与审计 → 部署与服务 → 服务授权」为公盘文件检测续期。";
    case "SERVICE_IDENTITY_UNAVAILABLE":
      return "请 IT 在「运维与审计 → 部署与服务 → 服务授权」配置并启用公盘文件检测。";
    case "FILE_WORKER_DISABLED":
      return "请 IT 在「运维与审计 → 部署与服务 → 部署运行配置 → 文件检测」启用后台文件处理。";
    default:
      return "";
  }
}

/** 单件和批量检测失败均提供同一任务号，便于 IT 复核。 */
export function driveJobError(jobId: string, extension: string | undefined,
  job: { errorCode?: string; errorMessage?: string; requestId?: string }) {
  const message = job.errorCode === "MEDIA_TYPE_NOT_ALLOWED" && extension === "docx"
    ? "无法读取为标准 Word 文档。请用 Word 或 WPS 打开原件，另存为未加密的 .docx 后重试。"
    : job.errorMessage || "文件检测未完成，请联系 IT 管理员核查任务";
  return new ApiError(job.errorCode || "FILE_PROCESSING_FAILED", message + " 任务编号：" + jobId, job.requestId);
}

/** 页面离开或等待到期后，仍可在本人的待处理列表继续同一后台任务。 */
export async function waitDriveUpload(
  jobId: string,
  progress: Progress,
  signal: AbortSignal,
  name: string,
) {
  const extension = name.split(".").at(-1)?.toLowerCase();
  // 100%只代表分片传输完成；合并和检测没有可用的百分比。
  progress("文件已上传，等待处理", null);
  const deadline = Date.now() + 12 * 60_000;
  for (let attempt = 0; Date.now() < deadline; attempt++) {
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
      const issue = driveCheckIssue(job.errorCode);
      const message = `文件已接收，无需重传。${issue || job.errorMessage || "文件处理服务尚未就绪"} 任务编号：${jobId}`;
      if (issue) throw new ApiError(job.errorCode, message, job.requestId);
      progress(message, null);
      await new Promise(resolve => setTimeout(resolve, 5000));
      continue;
    }
    if (["FAILED", "CANCELLED", "UNKNOWN"].includes(job.state))
      throw driveJobError(jobId, extension, job);

    const action = job.jobType === "FILE_ASSEMBLY_CHECK" ? "合并校验" : "文件检测";
    progress(`文件已接收，${job.state === "RUNNING" ? "正在进行" : "等待"}${action}`, null);
    // 小文件优先尽快显示结果，排队或长时间检测时降低轮询频率。
    const delay = attempt < 2 ? 350 : 2000;
    await new Promise(resolve => setTimeout(resolve, delay));
  }
  throw Error(`文件仍在处理中，可从“我的待处理上传”继续。任务编号：${jobId}`);
}
