import MarkdownIt from "markdown-it";
import { normalizeMarkdownNumbering } from "./markdownNumbering";

/** 图片标识在编辑期间引用本地文件，提交后按对应正文查询。 */
export interface MarkdownImageDraft {
  id: string;
  dataUrl: string;
}

const imageReference =
  /^(?:inline|feedback)-image\/([0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})$/;
const markdown = new MarkdownIt({ html: false, breaks: true });
const renderImage = markdown.renderer.rules.image!;

/** 只渲染当前消息的内联截图，外部图片降级为替代文本。 */
markdown.renderer.rules.image = (tokens, index, options, context, renderer) => {
  const token = tokens[index]!;
  const source = String(token.attrGet("src") ?? "");
  const id = imageReference.exec(source)?.[1];
  const imageUrl = context?.imageUrl as
    | ((id: string) => string | undefined)
    | undefined;
  const references = context?.imageReferences as ReadonlyMap<string, string> | undefined;
  const url = (id && imageUrl?.(id)) || references?.get(source);
  if (!url) return markdown.utils.escapeHtml(context?.article ? "〔未导入的配图："+(token.content || source)+"〕" : token.content);
  const dimensions = context?.article ? /^size:(\d{1,5})x(\d{1,5})$/.exec(String(token.attrGet("title") ?? "")) : null;
  if (dimensions) {
    token.attrSet("width",dimensions[1]!);
    token.attrSet("height",dimensions[2]!);
    token.attrSet("title",token.content);
  }
  token.attrSet("src", url);
  token.attrSet("loading", "lazy");
  return renderImage(tokens, index, options, context, renderer);
};

interface ArticleCell { text: string; cols: number; rows: number }
/** 只有技术文章的导入表格使用结构化块；在编辑器里改坏的块仍可按代码原文修正。 */
function articleCells(source: string): ArticleCell[][] | undefined {
  try {
    const rows = JSON.parse(source);
    if (Array.isArray(rows) && rows.every(row => Array.isArray(row) && row.every(cell =>
      cell && typeof cell.text === "string" && Number.isSafeInteger(cell.cols) && cell.cols > 0 &&
      Number.isSafeInteger(cell.rows) && cell.rows > 0))) return rows;
  } catch { /* 用户正在编辑不完整的表格块。 */ }
}
const renderFence = markdown.renderer.rules.fence!;
markdown.renderer.rules.fence = (tokens,index,options,context,renderer) => {
  const token = tokens[index]!;
  if (context?.article && token.info === "page-text")
    return "<details><summary>查看本页文字</summary><div class='article-page-text'>" + markdown.utils.escapeHtml(token.content) + "</div></details>";
  if (context?.article && token.info === "article-table") {
    const rows = articleCells(token.content);
    if (rows) return "<div class='article-table-scroll' tabindex='0' role='region' aria-label='文章表格'><table><tbody>" +
      rows.map(row => "<tr>" + row.map(cell => '<td colspan="'+cell.cols+'" rowspan="'+cell.rows+'">' +
        markdown.renderInline(cell.text,context) + "</td>").join("") + "</tr>").join("") + "</tbody></table></div>";
  }
  return renderFence(tokens,index,options,context,renderer);
};

/** 预览与已提交正文共用解析，由调用页面确定图片所在范围。 */
export function renderMarkdownWithImages(
  value: string,
  imageUrl: (id: string) => string | undefined,
  numbered = false,
  imageReferences?: ReadonlyMap<string, string>,
  article = false,
) {
  return markdown.render(numbered ? normalizeMarkdownNumbering(value) : value, {
    imageUrl,
    imageReferences, article,
  });
}

/** 只取能被 Markdown 解析的内联图片，代码中的示例链接不参与提交。 */
export function markdownImageKeys(value: string, numbered = false, article = false) {
  return new Set(
    markdown
      .parse(numbered ? normalizeMarkdownNumbering(value) : value, {})
      .flatMap((token) => article && token.type==="fence" && token.info==="article-table"
        ? (articleCells(token.content) ?? []).flatMap(row => row.flatMap(cell =>
            markdown.parseInline(cell.text,{}).flatMap(t => t.children ?? [])))
        : token.children ?? [])
      .filter((token) => token.type === "image")
      .map(
        (token) => imageReference.exec(String(token.attrGet("src") ?? ""))?.[1],
      ),
  );
}

/** 从正文移除图片引用时，该图片随即不参与提交。 */
export function referencedImages(
  value: string,
  images: MarkdownImageDraft[],
  numbered = false,
) {
  const references = markdownImageKeys(value, numbered);
  return images.filter((image) => references.has(image.id));
}

/** 正文只保存 Markdown 引用，上传时单独提交其关联图片字节。 */
export function markdownImageUploads(
  value: string,
  images: MarkdownImageDraft[],
  numbered = false,
) {
  return referencedImages(value, images, numbered).map(({ id, dataUrl }) => ({
    id,
    data: dataUrl.slice(dataUrl.indexOf(",") + 1),
  }));
}
