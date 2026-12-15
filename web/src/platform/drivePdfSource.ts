import { getDocument, GlobalWorkerOptions, PDFDataRangeTransport } from "pdfjs-dist";
import workerUrl from "pdfjs-dist/build/pdf.worker.min.mjs?url";

// 始终从本平台装载工作器和中文字体资源，内网客户端不需要连接外部 CDN。
GlobalWorkerOptions.workerSrc = workerUrl;

/** 仅用户主动选择原件阅读时使用，分段请求沿用现有下载权限、原件校验和审计。 */
export function openOriginal({ url, size }: { url: string; size: number }) {
  // 文件列表已经提供长度，直接请求区间，省去 PDF.js 探测长度时启动又取消的整份下载。
  const requests = new AbortController();
  const chunkSize = 4 * 1024 * 1024;
  async function readRange(begin: number, end: number) {
    const response = await fetch(url, {
      signal: requests.signal, headers: { Range: `bytes=${begin}-${end - 1}` },
    });
    if (response.status !== 206) throw new Error("无法分段读取原件");
    return new Uint8Array(await response.arrayBuffer());
  }
  // PDF.js 的分段接口不接收异常，单独通知等待中的打开和读页操作，交回受控预览。
  let fail: (error: unknown) => void;
  const failed = new Promise<never>((_, reject) => { fail = reject; });
  let task: ReturnType<typeof getDocument> | undefined;
  // 首段请求经过下载授权再启动浏览器工作器，首段直接交给解析器复用。
  let loaded: ReturnType<typeof load> | undefined;
  async function load() {
    const initial = await readRange(0, Math.min(size, chunkSize));
    requests.signal.throwIfAborted();
    const range = new PDFDataRangeTransport(size, initial, true);
    range.abort = () => requests.abort();
    range.requestDataRange = (begin, end) => {
      void readRange(begin, end).then(data => range.onDataRange(begin, data)).catch(fail);
    };
    const base = new URL(import.meta.env.DEV ? "/node_modules/pdfjs-dist/" : "/assets/pdfjs/", location.origin).href;
    task = getDocument({
      range, disableStream: true, disableAutoFetch: true,
      rangeChunkSize: chunkSize, useWasm: false,
      cMapUrl: base + "cmaps/", standardFontDataUrl: base + "standard_fonts/",
      wasmUrl: base + "wasm/", iccUrl: base + "iccs/",
    });
    return task.promise;
  }
  return {
    close() {
      requests.abort();
      return task?.destroy();
    },
    async render(number: number, width: number, signal: AbortSignal) {
      loaded ??= load();
      const pdf = await Promise.race([loaded, failed]);
      signal.throwIfAborted();
      const page = await Promise.race([pdf.getPage(number), failed]);
      signal.throwIfAborted();
      const unit = page.getViewport({ scale: 1 });
      const scale = Math.min(width / unit.width, Math.sqrt(16_000_000 / (unit.width * unit.height)));
      const viewport = page.getViewport({ scale });
      const canvas = document.createElement("canvas");
      canvas.width = Math.ceil(viewport.width);
      canvas.height = Math.ceil(viewport.height);
      const render = page.render({ canvas, viewport });
      const cancel = () => render.cancel();
      signal.addEventListener("abort", cancel);
      try {
        await Promise.race([render.promise, failed]);
        return await new Promise<Blob>((resolve, reject) => canvas.toBlob(
          blob => blob ? resolve(blob) : reject(new Error("生成页图失败")), "image/png",
        ));
      } finally {
        signal.removeEventListener("abort", cancel);
        page.cleanup();
        canvas.width = canvas.height = 0;
      }
    },
  };
}
