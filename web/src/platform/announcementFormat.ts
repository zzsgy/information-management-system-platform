import { appearanceFonts } from "./appearance";

/** 公文编辑器中的字形标识只映射到平台或终端已有字体。 */
export const documentFonts = [
  ...appearanceFonts.slice(1),
  { id: "fz-title", name: "方正小标宋简体" },
  { id: "fangsong-gb", name: "仿宋 GB2312" },
  { id: "simhei", name: "黑体" },
  { id: "kaiti-gb", name: "楷体 GB2312" },
  { id: "times-new", name: "Times New Roman" },
  { id: "simsun", name: "宋体（阿拉伯数字）" },
  { id: "puhui", name: "阿里巴巴普惠体" },
];
/** 保留党务公文的原有字号，在公告中额外提供常用中文字号。 */
export const documentSizes = [
  "12px",
  "14px",
  "16px",
  "18px",
  "20px",
  "22px",
  "24px",
  "28px",
  "32px",
  "36px",
  "42px",
  "48px",
];
export const chineseSizes = [
  ["初号", 42],
  ["小初", 36],
  ["一号", 26],
  ["小一", 24],
  ["二号", 22],
  ["小二", 18],
  ["三号", 16],
  ["小三", 15],
  ["四号", 14],
  ["小四", 12],
  ["五号", 10.5],
  ["小五", 9],
  ["六号", 7.5],
] as const;
export const noticeSizes = [
  ...documentSizes,
  ...chineseSizes.map(([, n]) => n + "pt"),
];

/** 行距为倍数，首行按汉字宽度，段距按磅。空值清除当前单项设置。 */
const spacing = [0, 3, 6, 9, 12, 15, 18, 24, 30, 36, 48].map((n) => n + "pt");
export const paragraphTools = [
  {
    key: "firstLine",
    label: "首行缩进",
    css: "text-indent",
    values: ["0em", "1em", "2em", "3em", "4em"],
  },
  {
    key: "leading",
    label: "行距",
    css: "line-height",
    values: [
      "1",
      "1.15",
      "1.25",
      "1.5",
      "1.75",
      "2",
      "2.5",
      "3",
      "18pt",
      "20pt",
      "22pt",
      "24pt",
      "26pt",
      "28pt",
      "30pt",
      "32pt",
      "36pt",
    ],
  },
  { key: "beforeSpace", label: "段前", css: "margin-top", values: spacing },
  { key: "afterSpace", label: "段后", css: "margin-bottom", values: spacing },
];

/** 区间坐标使用编辑器的 UTF-16 单位，图片、段落换行各占一位。 */
export interface FormatRun {
  from: number;
  to: number;
  styles: Record<string, unknown>;
}
/** 图片只引用当前版本中已经过授权或本次新选中的编号。 */
export interface NoticeDocument {
  content: string;
  offsets: number[];
  keys: string[];
  formats: FormatRun[];
}

/** 格式提示以 Markdown 引用定义附在末尾。没有格式时继续保存原 Markdown。
 * 正文及图片保留可读、可检索的源文，未识别扩展的 Markdown 阅读器也能显示正文。
 */
const marker = "\n\n[ims-notice-v1]: # '";
const picture = (key: string) => "![图片](inline-image/" + key + ")";
const validId = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;

/** 只重建白名单格式，拒绝 CSS 片段、外链图片、任意嵌入对象及跨界区间。 */
function supported(key: string, value: unknown) {
  if (["bold", "italic", "underline", "strike", "blockquote"].includes(key))
    return value === true;
  if (key === "header")
    return (
      [1, 2, 3, 4, 5, 6].includes(Number(value)) && typeof value === "number"
    );
  if (key === "indent")
    return (
      typeof value === "number" &&
      Number.isInteger(value) &&
      value >= 1 &&
      value <= 8
    );
  if (typeof value !== "string") return false;
  switch (key) {
    case "font":
      return documentFonts.some((f) => f.id === value);
    case "size":
      return noticeSizes.includes(value);
    case "color":
    case "background":
      return /^#[0-9a-f]{6}$/i.test(value);
    case "align":
      return ["center", "right", "justify"].includes(value);
    case "list":
      return ["ordered", "bullet", "checked", "unchecked"].includes(value);
    case "script":
      return value === "sub" || value === "super";
    case "link":
      return /^(https?:\/\/|mailto:|tel:)/i.test(value);
    default:
      return paragraphTools.some(
        (t) => t.key === key && t.values.includes(value),
      );
  }
}

/** 含表格、代码等的旧公告保留 Markdown 源文，但仍把已授权的配图还原为编辑器中的图片。 */
export function sourceWithPictures(
  source: string,
  permitted: readonly string[],
): NoticeDocument {
  const offsets: number[] = [],
    keys: string[] = [];
  let content = "",
    last = 0;
  for (const match of source.matchAll(
    /!\[(?:\\.|[^\]\\\n])*\]\((?:inline|feedback)-image\/([0-9a-f-]{36})(?: "size:\d+x\d+")?\)/g,
  )) {
    if (!permitted.includes(match[1])) continue;
    content += source.slice(last, match.index);
    offsets.push(content.length);
    keys.push(match[1]);
    last = match.index + match[0].length;
  }
  return { content: content + source.slice(last), offsets, keys, formats: [] };
}

/** 旧文仅编辑 Markdown 原文和配图时，继续由 Markdown 阅读器还原表格和代码。 */
export function encodeNotice(doc: NoticeDocument, markdownSource = false) {
  if (!doc.keys.length && !doc.formats.length) return doc.content;
  let source = "",
    last = 0;
  doc.offsets.forEach((offset, i) => {
    source += doc.content.slice(last, offset) + picture(doc.keys[i]);
    last = offset;
  });
  source += doc.content.slice(last);
  if (markdownSource && !doc.formats.length) return source;
  const ranges = doc.formats.map(({ from, to, styles }) => [from, to, styles]);
  // 文库会清理首尾空白。行首有空格或空行时加零宽保护，解码时再移除，避免排版偏移。
  const protect = /^\s/u.test(source);
  const meta = JSON.stringify([doc.offsets, ranges, protect]).replaceAll(
    "'",
    "\\u0027",
  );
  return (protect ? "\u200b" : "") + source + marker + meta + "'";
}

/** 仅解读本平台生成且范围完整的排版信息。旧文及不完整标记沿用原 Markdown 安全渲染。 */
export function decodeNotice(
  body: string,
  permitted: readonly string[] = [],
  imageLimit = 3,
): NoticeDocument | undefined {
  const pos = body.lastIndexOf(marker);
  if (pos < 0 || !body.endsWith("'")) return;
  try {
    const [offsets, ranges, protect] = JSON.parse(
      body.slice(pos + marker.length, -1),
    );
    if (
      !Array.isArray(offsets) ||
      offsets.length > imageLimit ||
      !Array.isArray(ranges)
    )
      return;
    const keys: string[] = [],
      formats: FormatRun[] = [];
    if (protect && !body.startsWith("\u200b")) return;
    const source = body.slice(protect ? 1 : 0, pos);
    let content = "",
      last = 0;
    for (const offset of offsets) {
      if (
        !Number.isSafeInteger(offset) ||
        offset < content.length ||
        offset > source.length
      )
        return;
      const at = last + offset - content.length;
      const ref = source.slice(at, at + picture("").length + 36);
      const key = ref.slice(picture("").length - 1, -1);
      if (
        !validId.test(key) ||
        ref !== picture(key) ||
        !permitted.includes(key)
      )
        return;
      content += source.slice(last, at);
      keys.push(key);
      last = at + ref.length;
    }
    content += source.slice(last);
    let end = 0;
    for (const [from, to, styles] of ranges) {
      if (
        !Number.isSafeInteger(from) ||
        from < end ||
        !Number.isSafeInteger(to) ||
        to <= from ||
        to > content.length + keys.length + 1 ||
        !styles ||
        typeof styles !== "object" ||
        Array.isArray(styles) ||
        !Object.entries(styles).every(([name, val]) => supported(name, val))
      )
        return;
      formats.push({ from, to, styles });
      end = to;
    }
    return { content, offsets, keys, formats };
  } catch {
    return;
  }
}
