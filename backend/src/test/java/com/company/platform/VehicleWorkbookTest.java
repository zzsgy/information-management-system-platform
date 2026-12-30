package com.company.platform;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 从实际下载的字节重新打开工作簿，校验 Excel 最终接收的数据类型和版式。 */
class VehicleWorkbookTest {
    /** 用时按完整分钟计算，尚未回厂时不填零。 */
    @Test void durations() {
        assertEquals("1天2时3分",VehiclePdf.duration("2026-12-28T00:00:00Z","2026-12-29T02:03:35Z"));
        assertEquals("",VehiclePdf.duration("2026-12-28T00:00:00Z",null));
    }
    /** 在北京时间跨年时出发，目的地模拟可能被表格软件误识别的文本。 */
    private static Map<String,Object> trip() {
        return Sql.map("id",UUID.randomUUID(),"stage","RETURNED","destination","=1+1",
            "startsAt","2026-12-31T16:00:00Z","events",List.of());
    }

    /** 批量行数超过流式写入窗口，未授权的费用留空，与实际零元分开。 */
    @Test void batchRetainsRowsTypesAndBlankAmounts() throws IOException {
        byte[] data=VehicleWorkbook.build(write->{
            for(int i=0;i<315;i++) {
                var t=new HashMap<>(trip());
                if(i==1) t.put("costs",List.of());
                if(i==2) t.put("costs",List.of(Sql.map("amount",new BigDecimal("4.10")),
                    Sql.map("amount",new BigDecimal("12.25"))));
                write.accept(t);
            }
        });
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(data))) {
            var sheet=book.getSheetAt(0);
            assertEquals(315,sheet.getLastRowNum());
            assertTrue(sheet.getPaneInformation().isFreezePane());
            assertEquals("A1:AE316",sheet.getCTWorksheet().getAutoFilter().getRef());
            assertEquals(LocalDateTime.of(2027,1,1,0,0),sheet.getRow(1).getCell(0).getLocalDateTimeCellValue());
            assertEquals(CellType.STRING,sheet.getRow(315).getCell(9).getCellType());
            assertEquals("=1+1",sheet.getRow(315).getCell(9).getStringCellValue());
            assertEquals(CellType.BLANK,sheet.getRow(1).getCell(22).getCellType());
            assertEquals(CellType.NUMERIC,sheet.getRow(2).getCell(22).getCellType());
            assertEquals(0.0,sheet.getRow(2).getCell(22).getNumericCellValue());
            assertEquals(16.35,sheet.getRow(3).getCell(22).getNumericCellValue(),0.001);
        }
    }

    /** 重新解析 PDF，确认中文字形、纸张、时区、权限与跨页费用合计。 */
    @Test void formRespectsAccessAndPaperSize() throws IOException {
        for(boolean detailed:List.of(false,true)) {
            var t=new HashMap<>(trip());
            t.put("dispatchNo","BLK27-甘A12345-20270101-01");
            t.put("parking", "测试停车位");
            t.put("events",List.of(Sql.map("action","dispatch","name","经办人","createdAt","2026-12-31T15:30:00Z")));
            if(detailed) {
                t.put("purpose","设备验收\n".repeat(75));
                t.put("costs",Collections.nCopies(50,Sql.map("item","加油","amount",BigDecimal.TEN,"department","不应出现的费用部门")));
            }
            try(var doc=org.apache.pdfbox.Loader.loadPDF(VehiclePdf.build(t))) {
                var text=new org.apache.pdfbox.text.PDFTextStripper().getText(doc);
                assertEquals(595,Math.round(doc.getPage(0).getMediaBox().getWidth()));
                assertEquals(detailed,doc.getNumberOfPages()>1);
                assertTrue(text.contains("百林科（兰州）派车单"));
                assertTrue(text.contains(t.get("dispatchNo").toString()));
                assertTrue(text.contains("2027-01-01 00:00:00"));
                assertTrue(text.contains("安排派车"));
                assertFalse(text.contains("不应出现的费用部门"));
                assertEquals(detailed,text.contains("费用明细"));
                assertEquals(detailed,text.contains("500.00"));
                assertEquals(detailed,text.contains("测试停车位"));
            }
        }
        try(var doc=org.apache.pdfbox.Loader.loadPDF(VehiclePdf.build(trip()))) {
            assertTrue(new org.apache.pdfbox.text.PDFTextStripper().getText(doc).contains("待派车"));
        }
    }

    /** 空时间范围返回可读错误，避免生成无效文件。 */
    @Test void noTrips() {
        assertThrows(ApiFault.class,()->VehicleWorkbook.build(write->{}));
    }
}
