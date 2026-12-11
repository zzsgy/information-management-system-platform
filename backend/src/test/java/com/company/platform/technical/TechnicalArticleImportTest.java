package com.company.platform.technical;

import com.company.platform.ApiFault;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.pdfbox.pdmodel.*;
import org.junit.jupiter.api.Test;
import java.io.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/** 用实际文档验证转换后的正文，覆盖老工作簿、合并单元格和没有文本层的 PDF。 */
class TechnicalArticleImportTest {
    @Test void excelKeepsMergeDisplayedValueAndVisibleSheets() throws Exception {
        for (var format:List.of("xls","xlsx")) {
            try (Workbook book=format.equals("xls")?new HSSFWorkbook():new XSSFWorkbook()) {
                var sheet=book.createSheet("检查汇总");
                sheet.createRow(0).createCell(0).setCellValue("检查结果");
                sheet.addMergedRegion(new CellRangeAddress(0,1,0,1));
                var cell=sheet.createRow(2).createCell(2);
                cell.setCellValue(.25);
                var style=book.createCellStyle();
                style.setDataFormat(book.createDataFormat().getFormat("0%"));
                cell.setCellStyle(style);
                book.createSheet("内部计算").createRow(0).createCell(0).setCellValue("不公开计算表");
                book.setSheetHidden(1,true);
                var out=new ByteArrayOutputStream();book.write(out);
                String body=(String)TechnicalArticleImport.read(format,out.toByteArray()).get("body");
                assertTrue(body.startsWith("## 检查汇总"));
                assertTrue(body.contains("\"cols\":2,\"rows\":2"));
                assertTrue(body.contains("25%"));
                assertFalse(body.contains("不公开计算表"));
            }
        }
    }

    @Test void docxKeepsHeadingAndTextOrder() throws Exception {
        try (var doc=new XWPFDocument()) {
            var p=doc.createParagraph();p.setStyle("Heading2");p.createRun().setText("资料说明");
            doc.createTable(1,1).getRow(0).getCell(0).setText("数据项");
            doc.createParagraph().createRun().setText("下一段");
            var out=new ByteArrayOutputStream();doc.write(out);
            String body=(String)TechnicalArticleImport.read("docx",out.toByteArray()).get("body");
            assertTrue(body.startsWith("## 资料说明"));
            assertTrue(body.indexOf("数据项")<body.indexOf("下一段"));
        }
    }

    @Test void pdfWithoutTextKeepsItsPageImage() throws Exception {
        try(var doc=new PDDocument()) {
            doc.addPage(new PDPage());
            var out=new ByteArrayOutputStream();doc.save(out);
            var result=TechnicalArticleImport.read("pdf",out.toByteArray());
            assertEquals(1,((List<?>)result.get("images")).size());
            var body=(String)result.get("body");
            assertTrue(body.contains("## 第 1 页"));
            assertTrue(body.contains("inline-image/"));
            assertFalse(body.contains("page-text"));
        }
        assertThrows(ApiFault.class,()->TechnicalArticleImport.read("pdf",new byte[]{0,1,2}));
    }
}
