package com.company.platform.technical;

import com.company.platform.ApiFault;
import com.company.platform.Crypto;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xwpf.usermodel.*;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import java.util.regex.Pattern;

/** 导入仅返回可预览的正文和插图；作者确认后，沿用版本化草稿和审核的同一笔事务。 */
public final class TechnicalArticleImport {
    public static final int MAX_TEXT = 500000;
    public static final int MAX_IMAGES = 100;
    public static final int IMAGE_BUDGET = 12 * 1024 * 1024;
    private final StringBuilder body = new StringBuilder();
    private final List<Map<String,String>> images = new ArrayList<>();
    private final Map<String,String> pictures = new HashMap<>();
    private int imageBytes;

    /** 来源格式由界面选择，解析器核对实际文件内容，转换失败不会返回半篇文章。 */
    public static Map<String,Object> read(String format, byte[] bytes) {
        var article = new TechnicalArticleImport();
        try (var input = new ByteArrayInputStream(bytes)) {
            switch (format) {
                case "docx" -> { try (var doc = new XWPFDocument(input)) { article.word(doc); } }
                case "xls", "xlsx" -> { try (var book = WorkbookFactory.create(input)) { article.workbook(book); } }
                case "pdf" -> { try (var pdf = Loader.loadPDF(bytes)) { article.pages(pdf); } }
                default -> throw ApiFault.invalid("请选择 DOCX、Excel 或 PDF 文档");
            }
        } catch (ApiFault fault) { throw fault; }
        catch (IOException | RuntimeException failure) {
            throw ApiFault.invalid("无法读取文件，请检查格式、移除密码保护后重试");
        }
        if (article.body.toString().isBlank()) throw ApiFault.invalid("文件没有可导入的正文");
        return Map.of("body",article.body.toString().strip(),"images",article.images);
    }

    private void append(String value) {
        if (body.length() + value.length() + 2 > MAX_TEXT) throw ApiFault.invalid("文章正文超过 50 万字，请按章节拆分导入");
        body.append(value).append("\n\n");
    }

    /** 原文中的 Markdown 标记属于普通文字，避免导入后误变成标题、链接或代码。 */
    private static String literal(String value) {
        if (value == null) return "";
        return value.replace("\\","\\\\").replaceAll("([*_\\[\\]~|#>!\u0060])","\\\\$1");
    }

    private String image(byte[] bytes,String format) {
        String digest = org.apache.commons.codec.digest.DigestUtils.sha256Hex(bytes);
        if (pictures.containsKey(digest)) return pictures.get(digest);
        if (!Set.of("png","jpeg","jpg").contains(format.toLowerCase(Locale.ROOT)) || bytes.length>2*1024*1024) {
            try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers = ImageIO.getImageReaders(stream);
                if (!readers.hasNext()) throw ApiFault.invalid("文档含此格式无法展开的插图，请另存为 PDF 导入以保留原图");
                var reader = readers.next();
                try {
                    reader.setInput(stream,true,true);
                    int width=reader.getWidth(0),height=reader.getHeight(0);
                    if ((long)width*height>40_000_000) throw ApiFault.invalid("文档插图过大，请缩小后重试");
                    var param=reader.getDefaultReadParam();
                    int sample=Math.max(1,(Math.max(width,height)+2047)/2048);
                    param.setSourceSubsampling(sample,sample,0,0);
                    bytes=encode(reader.read(0,param),"png");
                    format="png";
                } finally { reader.dispose(); }
            } catch(IOException ex) { throw ApiFault.invalid("无法解码文档插图，请另存为 PDF 导入"); }
        }
        if (bytes.length>2*1024*1024) throw ApiFault.invalid("单张插图超过 2 MB，请缩小插图或拆分文档");
        imageBytes+=bytes.length;
        if (images.size()>=MAX_IMAGES || imageBytes>IMAGE_BUDGET) throw ApiFault.invalid("正文插图超过 100 张或合计 12 MB，请分章节导入");
        String id=UUID.randomUUID().toString();
        images.add(Map.of("id",id,"dataUrl","data:image/"+(format.equalsIgnoreCase("png")?"png":"jpeg")+";base64,"+Base64.getEncoder().encodeToString(bytes)));
        String dimensions;
        try(var stream=new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers=ImageIO.getImageReaders(stream);
            if(!readers.hasNext()) throw ApiFault.invalid("无法解码嵌入图片，请检查原文档");
            var reader=readers.next();
            try {
                reader.setInput(stream,true,true);
                int width=reader.getWidth(0),height=reader.getHeight(0);
                if((long)width*height>12_000_000) throw ApiFault.invalid("单张插图超过 1200 万像素，请缩小后导入");
                dimensions=width+"x"+height;
            } finally {reader.dispose();}
        } catch(IOException ex) {throw ApiFault.invalid("无法确定文档插图的尺寸");}
        String reference="![图 "+images.size()+"](inline-image/"+id+" \"size:"+dimensions+"\")";
        pictures.put(digest,reference);
        return reference;
    }

    private static byte[] encode(BufferedImage pixels,String format) throws IOException {
        var out=new ByteArrayOutputStream();
        if (!ImageIO.write(pixels,format,out)) throw new IOException("图像编码不可用");
        return out.toByteArray();
    }

    /** Word 按段落与表格在正文中的原始顺序展开，段落样式和插图保持在对应位置。 */
    private void word(XWPFDocument doc) {
        var xml=doc.getDocument().getDomNode();
        if (xml instanceof org.w3c.dom.Document document) xml=document.getDocumentElement();
        if (xml instanceof org.w3c.dom.Element element &&
            (element.getElementsByTagNameNS("*","chart").getLength()>0 || element.getElementsByTagNameNS("*","pict").getLength()>0
            || element.getElementsByTagNameNS("*","oMath").getLength()>0 || element.getElementsByTagNameNS("*","relIds").getLength()>0))
            throw ApiFault.invalid("Word 含图表、公式或矢量对象，请另存为 PDF 导入以保留版面");
        for (var part:doc.getBodyElements()) {
            if (part instanceof XWPFParagraph p) {
                String text=paragraph(p);
                if (text.isBlank()) continue;
                String style=Objects.toString(p.getStyle(),"");
                if (!style.isEmpty() && doc.getStyles()!=null && doc.getStyles().getStyle(style)!=null)
                    style+=" "+doc.getStyles().getStyle(style).getName();
                var heading=Pattern.compile("(?i)(?:heading|标题)\\s*([1-6])").matcher(style);
                String prefix="";
                if (heading.find()) prefix="#".repeat(Integer.parseInt(heading.group(1)))+" ";
                else if(p.getNumID()!=null) prefix="  ".repeat(Math.min(8,p.getNumIlvl()==null?0:p.getNumIlvl().intValue()))+
                    ("bullet".equals(p.getNumFmt())?"- ":"1. ");
                append(prefix+text);
            } else if (part instanceof XWPFTable table) {
                List<List<TableCell>> rows=new ArrayList<>();
                Map<Integer,int[]> verticalStarts=new HashMap<>();
                for(var row:table.getRows()) {
                    int column=0;
                    List<TableCell> cells=new ArrayList<>();
                    for(var cell:row.getTableCells()) {
                        var properties=cell.getCTTc().getTcPr();
                        int width=properties!=null && properties.isSetGridSpan()?properties.getGridSpan().getVal().intValue():1;
                        String text=String.join("\n",cell.getParagraphs().stream().map(this::paragraph).toList());
                        if(!cell.getTables().isEmpty()) throw ApiFault.invalid("Word 含嵌套表格，请另存为 PDF 导入以保留版面");
                        var merge=properties==null?null:properties.getVMerge();
                        if(merge!=null && !"restart".equals(String.valueOf(merge.getVal())) && verticalStarts.containsKey(column)) {
                            int[] start=verticalStarts.get(column);
                            var firstRow=rows.get(start[0]);
                            var firstCell=firstRow.get(start[1]);
                            firstRow.set(start[1],new TableCell(firstCell.text(),firstCell.cols(),firstCell.rows()+1));
                        } else {
                            if(merge!=null) verticalStarts.put(column,new int[]{rows.size(),cells.size()});
                            else verticalStarts.remove(column);
                            cells.add(new TableCell(text,width,1));
                        }
                        column+=width;
                    }
                    rows.add(cells);
                }
                table(rows);
            }
        }
    }

    private String paragraph(XWPFParagraph p) {
        var text=new StringBuilder();
        for (var run:p.getRuns()) {
            String part=literal(run.text());
            if(!part.isBlank()) {
                if(run.isBold()) part="**"+part+"**";
                if(run.isItalic()) part="*"+part+"*";
                if(run instanceof XWPFHyperlinkRun link && link.getHyperlink(p.getDocument())!=null) {
                    String url=link.getHyperlink(p.getDocument()).getURL();
                    if(url!=null && url.matches("(?i)https?://[^\\s<>]+")) part="["+part+"](<"+url+">)";
                }
            }
            text.append(part);
            for (var picture:run.getEmbeddedPictures()) {
                var data=picture.getPictureData();
                if(data==null) throw ApiFault.invalid("Word 引用了未嵌入的图片，请先将图片嵌入原文");
                text.append(image(data.getData(),data.suggestFileExtension()));
            }
        }
        return text.toString();
    }

    /** 表格块的文字与跨度分开保存，阅读器使用固定 HTML 元素绘制，单元格不能注入页面样式。 */
    public record TableCell(String text,int cols,int rows) {}
    private void table(List<List<TableCell>> rows) {
        if(!rows.isEmpty()) append("```article-table\n"+Crypto.JSON.writeValueAsString(rows)+"\n```");
    }

    /** 工作表以章节呈现；使用已保存的公式结果和显示格式，不执行外部链接或公式。 */
    private void workbook(Workbook book) {
        var fmt=new DataFormatter(Locale.CHINA);
        fmt.setUseCachedValuesForFormulaCells(true);
        int totalCells=0;
        for (Sheet sheet:book) {
            if(book.isSheetHidden(book.getSheetIndex(sheet)) || book.isSheetVeryHidden(book.getSheetIndex(sheet))) continue;
            append("## "+literal(sheet.getSheetName()));
            var values=new TreeMap<Integer,Map<Integer,String>>();
            for(Row row:sheet) {
                if(row.getZeroHeight()) continue;
                for(Cell cell:row) {
                    if(sheet.isColumnHidden(cell.getColumnIndex())) continue;
                    String value=fmt.formatCellValue(cell);
                    if(cell.getCellType()==CellType.FORMULA && cell instanceof org.apache.poi.xssf.usermodel.XSSFCell xcell && xcell.getRawValue()==null)
                        value="="+cell.getCellFormula();
                    if(!value.isEmpty()) values.computeIfAbsent(row.getRowNum(),n->new TreeMap<>()).put(cell.getColumnIndex(),literal(value));
                }
            }
            var drawing=sheet.getDrawingPatriarch();
            if(drawing!=null) for(Shape shape:drawing) {
                if (!(shape instanceof Picture pic)) throw ApiFault.invalid("工作表含图表或绘图对象，请另存为 PDF 导入以保留版面");
                var data=pic.getPictureData();
                var anchor=pic.getClientAnchor();
                values.computeIfAbsent(anchor.getRow1(),n->new TreeMap<>()).merge((int)anchor.getCol1(),image(data.getData(),data.suggestFileExtension()),(a,b)->a+"\n"+b);
            }
            if(values.isEmpty()) continue;
            int first=values.keySet().iterator().next(),last=values.lastKey(),right=0,left=Integer.MAX_VALUE;
            for(var row:values.values()) {
                left=Math.min(left,Collections.min(row.keySet()));
                right=Math.max(right,Collections.max(row.keySet()));
            }
            var merges=sheet.getMergedRegions().stream().filter(m->values.getOrDefault(m.getFirstRow(),Map.of()).containsKey(m.getFirstColumn())).toList();
            for(var m:merges) {right=Math.max(right,m.getLastColumn());last=Math.max(last,m.getLastRow());}
            long area=(long)(last-first+1)*(right-left+1);
            if(area>20000-totalCells) throw ApiFault.invalid("工作簿有效区域超过两万个单元格，请按工作表或数据区域拆分");
            totalCells+=(int)area;
            var spans=new HashMap<Long,CellRangeAddress>();
            for(var merge:merges) for(var cell:merge) spans.put(((long)cell.getRow()<<16)+cell.getColumn(),merge);
            List<List<TableCell>> rows=new ArrayList<>();
            for(int r=first;r<=last;r++) {
                var row=new ArrayList<TableCell>();
                for(int c=left;c<=right;c++) {
                    var merge=spans.get(((long)r<<16)+c);
                    if(merge!=null && (merge.getFirstRow()!=r || merge.getFirstColumn()!=c)) continue;
                    row.add(new TableCell(values.getOrDefault(r,Map.of()).getOrDefault(c,""),merge==null?1:merge.getLastColumn()-c+1,merge==null?1:merge.getLastRow()-r+1));
                }
                rows.add(row);
            }
            table(rows);
        }
    }

    /** 逐页保留图形、字体布局和扫描件；已有的文字层另存供检索及复制。 */
    private void pages(PDDocument doc) throws IOException {
        if(doc.getNumberOfPages()>MAX_IMAGES) throw ApiFault.invalid("PDF 超过 100 页，请分章节导入");
        var renderer=new PDFRenderer(doc);
        renderer.setSubsamplingAllowed(true);
        var stripper=new PDFTextStripper();
        stripper.setSortByPosition(true);
        for(int i=0;i<doc.getNumberOfPages();i++) {
            var size=doc.getPage(i).getCropBox();
            float scale=Math.min(2.2f,2048f/Math.max(size.getWidth(),size.getHeight()));
            var pixels=renderer.renderImage(i,scale);
            append("## 第 "+(i+1)+" 页");
            append(image(encode(pixels,"jpeg"),"jpeg"));
            pixels.flush();
            stripper.setStartPage(i+1);stripper.setEndPage(i+1);
            String text=stripper.getText(doc).strip();
            if(!text.isEmpty()) append("```page-text\n"+text.replace("```","ˋˋˋ")+"\n```");
        }
    }
}
