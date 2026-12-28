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
    /** 在北京时间跨年时出发，目的地模拟可能被表格软件误识别的文本。 */
    private static Map<String,Object> trip() {
        return Sql.map("id",UUID.randomUUID(),"stage","RETURNED","destination","=1+1",
            "startsAt","2026-12-31T16:00:00Z","events",List.of());
    }

    /** 批量行数超过流式写入窗口，未授权的费用留空，与实际零元分开。 */
    @Test void batchRetainsRowsTypesAndBlankAmounts() throws IOException {
        byte[] data=VehicleWorkbook.build(false,write->{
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

    /** 短表单单页打印，费用行较多时不强制缩小至一页。 */
    @Test void formRespectsAccessAndPaperSize() throws IOException {
        for(boolean detailed:List.of(false,true)) {
            var t=new HashMap<>(trip());
            if(detailed) t.put("costs",Collections.nCopies(50,Sql.map("item","加油","amount",BigDecimal.TEN)));
            byte[] data=VehicleWorkbook.build(true,write->write.accept(t));
            try(var book=new XSSFWorkbook(new ByteArrayInputStream(data))) {
                var sheet=book.getSheetAt(0);
                assertEquals("车辆使用单",sheet.getRow(0).getCell(0).getStringCellValue());
                assertEquals(PrintSetup.A4_PAPERSIZE,sheet.getPrintSetup().getPaperSize());
                assertEquals(1,sheet.getPrintSetup().getFitWidth());
                assertEquals(detailed?0:1,sheet.getPrintSetup().getFitHeight());
                var labels=new HashSet<String>();
                sheet.forEach(row->labels.add(Objects.toString(row.getCell(0),"")));
                assertEquals(detailed,labels.contains("费用明细"));
                assertEquals(detailed,labels.contains("停放位置"));
            }
        }
    }

    /** 空时间范围返回可读错误，避免生成无效文件。 */
    @Test void noTrips() {
        assertThrows(ApiFault.class,()->VehicleWorkbook.build(false,write->{}));
    }
}
