import { describe, expect, it } from "vitest";
import { markdownImageKeys, renderMarkdownWithImages } from "../../src/platform/markdownImages";

describe("技术文章的 HTML 展示", () => {
  const id="f101c8ef-82bb-4eee-9e66-e6fc6a5b88b0";
  const image='![流程图](inline-image/'+id+' "size:800x180")';
  const rows=[[{text:image,cols:2,rows:1},{text:"<script>示例</script>",cols:1,rows:1}]];
  const table="```article-table\n"+JSON.stringify(rows)+"\n```";

  it("合并单元格内的受权图片参与保存并预留尺寸，普通文字里的 HTML 被转义", () => {
    const html=renderMarkdownWithImages(table,key=>"/article/images/"+key,false,undefined,true);
    expect(html).toContain('colspan="2"');
    expect(html).toContain('src="/article/images/'+id+'"');
    expect(html).toContain('width="800"');
    expect(html).toContain('height="180"');
    expect(html).toContain("&lt;script&gt;");
    expect([...markdownImageKeys(table,false,true)]).toEqual([id]);
  });

  it("普通公告继续显示原始围栏代码，文章中的示例代码也不会被当作待上传插图", () => {
    expect(renderMarkdownWithImages(table,()=>undefined)).not.toContain("<table>");
    expect(markdownImageKeys("```md\n"+image+"\n```",false,true).size).toBe(0);
  });

  it("原页文字可展开，缺图引用在正文中给出提示", () => {
    const html=renderMarkdownWithImages("```page-text\nPDF 原文\n```\n\n![截图](missing.png)",()=>undefined,false,undefined,true);
    expect(html).toContain("<details>");
    expect(html).toContain("PDF 原文");
    expect(html).toContain("未导入的配图");
    expect(html).not.toContain('src="missing.png"');
  });
});
