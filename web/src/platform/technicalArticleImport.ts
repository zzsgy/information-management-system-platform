import { api } from "./api";
import type { MarkdownImageDraft } from "./markdownImages";
import type { RootContent, Definition } from "mdast";

/** 文件解析只生成待预览内容；保存工作稿仍使用原有的版本和图片事务。 */
export interface ImportedArticle {
  title: string;
  body: string;
  images: MarkdownImageDraft[];
}

export function articleFiles(files: File[]) {
  return files.filter((file) =>
    /\.(md|markdown|docx|xlsx?|pdf)$/i.test(file.name),
  );
}
export async function importTechnicalArticle(
  file: File,
  files: File[],
): Promise<ImportedArticle> {
  if (file.size > 16 * 1024 * 1024)
    throw new Error("单份导入文档最大为 16 MB。");
  const title = file.name.replace(/\.[^.]+$/, "").slice(0, 120);
  const format = file.name.split(".").pop()!.toLowerCase();
  const content = /^(md|markdown)$/.test(format)
    ? await readMarkdown(file, files)
    : await api<Omit<ImportedArticle, "title">>(
        "/technical-library/import?format=" + format,
        {
          method: "POST",
          headers: { "Content-Type": "application/octet-stream" },
          body: file,
        },
      );
  return { title, ...content };
}

/** 利用语法树的位置替换真正的图片引用，保留代码示例、参考式链接及其余 Markdown 原文。 */
async function readMarkdown(file: File, files: File[]) {
  const { fromMarkdown } = await import("mdast-util-from-markdown");
  let body = new TextDecoder("utf-8", { fatal: true }).decode(
    await file.arrayBuffer(),
  );
  if (body.length > 500000)
    throw new Error("Markdown 超过 50 万字，请按章节拆分。");
  const nodes: RootContent[] = [];
  function walk(node: RootContent) {
    nodes.push(node);
    if ("children" in node) node.children.forEach(walk);
  }
  fromMarkdown(body).children.forEach(walk);
  const definitions = new Map(
    nodes
      .filter((n): n is Definition => n.type === "definition")
      .map((n) => [n.identifier, n.url]),
  );
  const images: MarkdownImageDraft[] = [];
  const cache = new Map<File | string, { id: string; size: string }>();
  const changes: { start: number; end: number; text: string }[] = [];
  const base = new URL(
    (file.webkitRelativePath || file.name)
      .split("/")
      .map(encodeURIComponent)
      .join("/"),
    "https://local.invalid/",
  );
  let byteCount = 0;
  for (const node of nodes) {
    let src: string | undefined,
      alt = "";
    if (node.type === "image") {
      src = node.url;
      alt = node.alt ?? "";
    } else if (node.type === "imageReference") {
      src = definitions.get(node.identifier);
      alt = node.alt ?? "";
    } else if (node.type === "html" && /<img[\s>]/i.test(node.value)) {
      const template = document.createElement("template");
      template.innerHTML = node.value;
      const img = template.content.firstElementChild;
      if (img?.localName !== "img" || template.content.childElementCount !== 1)
        throw new Error(
          "请把内嵌 HTML 中的图片改成独立的 Markdown 图片引用后导入。",
        );
      src = img.getAttribute("src") ?? "";
      alt = img.getAttribute("alt") ?? "";
    } else continue;
    if (!src || !node.position)
      throw new Error("有图片引用缺少来源，请修正后导入。");
    let source: File | string;
    if (/^data:image\/(?:png|jpeg|webp|gif);base64,/i.test(src)) source = src;
    else {
      const path = decodeURIComponent(new URL(src, base).pathname).replace(
        /^\//,
        "",
      );
      const supplied = files.filter((f) => f !== file);
      const exact = supplied.find((f) => f.webkitRelativePath === path);
      const candidates = supplied.filter(
        (f) => f.name === path.split("/").pop(),
      );
      if (!exact && candidates.length !== 1)
        throw new Error(
          "未能匹配配图「" +
            src +
            "」。请同时选择原文和配图；遇到同名图片时请选择文章所在文件夹。",
        );
      source = exact ?? candidates[0]!;
    }
    let picture = cache.get(source);
    if (!picture) {
      const blob = typeof source === "string" ? dataImage(source) : source;
      const bitmap = await createImageBitmap(blob).catch(() => {
        throw new Error(
          "无法读取配图「" + alt + "」，请选择 PNG、JPEG、GIF 或 WebP。",
        );
      });
      const canvas = document.createElement("canvas");
      const ratio = Math.min(1, 2048 / Math.max(bitmap.width, bitmap.height));
      canvas.width = Math.max(1, Math.round(bitmap.width * ratio));
      canvas.height = Math.max(1, Math.round(bitmap.height * ratio));
      canvas
        .getContext("2d")!
        .drawImage(bitmap, 0, 0, canvas.width, canvas.height);
      bitmap.close();
      const dataUrl = canvas.toDataURL(
        blob.type === "image/jpeg" ? "image/jpeg" : "image/png",
      );
      const size = (dataUrl.length - dataUrl.indexOf(",") - 1) * 0.75;
      byteCount += size;
      if (
        size > 2 * 1024 * 1024 ||
        byteCount > 12 * 1024 * 1024 ||
        images.length >= 100
      )
        throw new Error(
          "单张配图上限为 2 MB，每篇最多 100 张、合计 12 MB。请缩小图片后导入。",
        );
      picture = {
        id: crypto.randomUUID(),
        size: canvas.width + "x" + canvas.height,
      };
      cache.set(source, picture);
      images.push({ id: picture.id, dataUrl });
    }
    changes.push({
      start: node.position.start.offset!,
      end: node.position.end.offset!,
      text:
        "![" +
        alt.replace(/[\\[\]]/g, "\\$&") +
        "](inline-image/" +
        picture.id +
        ' "size:' +
        picture.size +
        '")',
    });
  }
  for (const change of changes.reverse())
    body = body.slice(0, change.start) + change.text + body.slice(change.end);
  return { body, images };
}
function dataImage(url: string) {
  const [type, encoded] = url.split(",", 2);
  return new Blob([Uint8Array.from(atob(encoded!), (ch) => ch.charCodeAt(0))], {
    type: type!.slice(5).split(";")[0],
  });
}
