package com.company.platform.intake;

import com.company.platform.InlineImages;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.*;
import java.util.List;
import java.util.zip.*;

/** 把会议材料的原图打包进 XLSX，按填报行和材料列定位。 */
public final class MeetingPictures {
    /** 图片按正文中的图号排列。 */
    public record Cell(String text, List<InlineImages.Image> images) {}

    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String PACKAGE = "http://schemas.openxmlformats.org/package/2006/relationships";
    static final String CONTENT_TYPES = """
            <Default Extension="png" ContentType="image/png"/><Default Extension="jpeg" ContentType="image/jpeg"/>
            <Override PartName="/xl/drawings/drawing1.xml" ContentType="application/vnd.openxmlformats-officedocument.drawing+xml"/>
            """;
    private final StringBuilder anchors = new StringBuilder();
    private final StringBuilder relationships = new StringBuilder();
    private int count;

    /** 使用零基行列定位。按比例缩放显示，原图字节完整保留。 */
    int add(ZipOutputStream zip, int row, int column, Cell cell) throws IOException {
        int top = 5;
        // Excel 每行最多 409 点，约 545 像素。
        // 图文同格时给下方正文保留空间，多图共用上半格。
        int maxHeight = 230 / cell.images().size() - 6;
        for (var image : cell.images()) {
            int width, height;
            try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(image.bytes()))) {
                var reader = ImageIO.getImageReaders(input).next();
                try {
                    reader.setInput(input);
                    width = reader.getWidth(0);
                    height = reader.getHeight(0);
                } finally { reader.dispose(); }
            }
            double scale = Math.min(1, Math.min(310.0 / width, (double) maxHeight / height));
            int pixels = Math.max(1, (int) Math.round(height * scale));
            int cx = 9525 * Math.max(1, (int) Math.round(width * scale));
            int cy = 9525 * pixels;
            int id = ++count;
            String file = "image" + id + (image.mediaType().equals("image/png") ? ".png" : ".jpeg");
            zip.putNextEntry(new ZipEntry("xl/media/" + file));
            zip.write(image.bytes());
            zip.closeEntry();
            relationships.append("<Relationship Id=\"rId").append(id).append("\" Type=\"").append(REL)
                    .append("/image\" Target=\"../media/").append(file).append("\"/>");
            anchors.append("""
                    <xdr:oneCellAnchor><xdr:from><xdr:col>%d</xdr:col><xdr:colOff>47625</xdr:colOff>
                    <xdr:row>%d</xdr:row><xdr:rowOff>%d</xdr:rowOff></xdr:from><xdr:ext cx="%d" cy="%d"/>
                    <xdr:pic><xdr:nvPicPr><xdr:cNvPr id="%d" name="图片 %d"/><xdr:cNvPicPr/></xdr:nvPicPr>
                    <xdr:blipFill><a:blip r:embed="rId%d"/><a:stretch><a:fillRect/></a:stretch></xdr:blipFill>
                    <xdr:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="%d" cy="%d"/></a:xfrm>
                    <a:prstGeom prst="rect"><a:avLst/></a:prstGeom></xdr:spPr></xdr:pic><xdr:clientData/></xdr:oneCellAnchor>
                    """.formatted(column, row, top * 9525, cx, cy, id, id, id, cx, cy));
            top += pixels + 5;
        }
        return (int) Math.ceil(top * 0.75);
    }

    /** 工作表、绘图和媒体之间使用内部关系，离线打开也可显示。 */
    void finish(ZipOutputStream zip, StringBuilder sheet) throws IOException {
        sheet.append("<drawing xmlns:r=\"").append(REL).append("\" r:id=\"rId1\"/>");
        ImportWorkbook.put(zip, "xl/worksheets/_rels/sheet1.xml.rels", "<Relationships xmlns=\"" + PACKAGE
                + "\"><Relationship Id=\"rId1\" Type=\"" + REL + "/drawing\" Target=\"../drawings/drawing1.xml\"/></Relationships>");
        ImportWorkbook.put(zip, "xl/drawings/drawing1.xml", """
                <xdr:wsDr xmlns:xdr="http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing"
                xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="%s">
                """.formatted(REL) + anchors + "</xdr:wsDr>");
        ImportWorkbook.put(zip, "xl/drawings/_rels/drawing1.xml.rels",
                "<Relationships xmlns=\"" + PACKAGE + "\">" + relationships + "</Relationships>");
    }
}
