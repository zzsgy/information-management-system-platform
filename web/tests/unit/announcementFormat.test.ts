import { describe, expect, it } from "vitest";
import {
  decodeNotice,
  encodeNotice,
  sourceWithPictures,
  type NoticeDocument,
} from "../../src/platform/announcementFormat";
import {
  markdownImageKeys,
  renderMarkdownWithImages,
} from "../../src/platform/markdownImages";

/** 以真实 Markdown 渲染器检查旧阅读器及图片引用的兼容性。 */
const picture = "f101c8ef-82bb-4eee-9e66-e6fc6a5b88b0";
const source: NoticeDocument = {
  content: "通知📅\n工作安排",
  offsets: [4],
  keys: [picture],
  formats: [
    { from: 0, to: 4, styles: { font: "fz-title", size: "22pt", bold: true } },
    { from: 5, to: 6, styles: { header: 2, align: "center" } },
    {
      from: 10,
      to: 11,
      styles: {
        firstLine: "2em",
        leading: "28pt",
        beforeSpace: "6pt",
        afterSpace: "12pt",
      },
    },
  ],
};
describe("公告正文与段落排版", () => {
  it("保留图片、中文字号、段落及最后一个换行的格式，普通 Markdown 阅读器不展示排版标识", () => {
    const body = encodeNotice(source);
    expect(decodeNotice(body, [picture])).toEqual(source);
    expect([...markdownImageKeys(body, true)]).toEqual([picture]);
    const html = renderMarkdownWithImages(body, () => "/image", true);
    expect(html).toContain("工作安排");
    expect(html).not.toContain("ims-notice");
    expect(html).not.toContain("firstLine");
  });
  it("无排版时原样保留 Markdown 文本，不改变历史代码、列表及标点", () => {
    const content = "## 会议\n\n1. **项目**\n\n`<b>示例</b>`";
    const raw = encodeNotice({ content, formats: [], keys: [], offsets: [] });
    expect(raw).toBe(content);
    expect(decodeNotice(raw)).toBeUndefined();
    expect(decodeNotice("IMS-RICH-1\n通知\n<b>通知</b>")).toBeUndefined();
  });
  it("首尾和相邻插图均按原位重放，只认当前公告允许的编号", () => {
    const doc = {
      ...source,
      offsets: [0, 0, source.content.length],
      keys: [picture, picture, picture],
      formats: [],
    };
    const body = encodeNotice(doc);
    expect(decodeNotice(body, [picture])).toEqual(doc);
    expect(decodeNotice(body, [])).toBeUndefined();
    expect(
      decodeNotice(body.replace("inline-image/", "https://invalid/"), [
        picture,
      ]),
    ).toBeUndefined();
  });
  it("带表格的旧文保留 Markdown 及授权插图，增加段落样式后仍能就地读回原图", () => {
    const raw =
      "| 时间 |\n| --- |\n| 明天 |\n\n![示意 1](inline-image/" + picture + ")";
    expect(sourceWithPictures(raw, []).keys).toEqual([]);
    const doc = sourceWithPictures(raw, [picture]);
    expect(doc.offsets).toEqual([doc.content.length]);
    expect(
      renderMarkdownWithImages(encodeNotice(doc, true), () => "/image"),
    ).toContain("<table>");
    doc.formats = [{ from: 0, to: 1, styles: { bold: true } }];
    expect(decodeNotice(encodeNotice(doc, true), [picture])).toEqual(doc);
  });
  it("文库前导空白不受保存去空格影响，配图数与公告独立", () => {
    const doc = {
      ...source,
      content: "  标题\n正文",
      offsets: [0, 2, 3, 4],
      keys: Array(4).fill(picture),
      formats: [{ from: 3, to: 4, styles: { bold: true } }],
    };
    const body = encodeNotice(doc).trim();
    expect(decodeNotice(body, [picture])).toBeUndefined();
    expect(decodeNotice(body, [picture], 100)).toEqual(doc);
    const plain = { ...doc, offsets: [], keys: [] };
    expect(decodeNotice(encodeNotice(plain).trim(), [], 100)).toEqual(plain);
  });
  it("拒绝非法区间、无效段落值、任意 CSS 或脚本链接", () => {
    const body = encodeNotice(source);
    for (const v of [
      body.replace("10,11", "3,11"),
      body.replace("10,11", "10,12"),
      body.replace("28pt", "28pt;background:red"),
      body.replace("2em", "10em"),
      body.replace('"font":"fz-title"', '"link":"javascript:alert(1)"'),
      body.replace("beforeSpace", "onclick"),
      body.slice(0, -3) + "'",
    ])
      expect(decodeNotice(v, [picture])).toBeUndefined();
  });
});
