package com.company.platform;

import java.io.*;
import java.math.BigDecimal;
import java.time.*;
import static com.company.platform.VehicleReport.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

/** 出行明细使用列表已裁剪的数据，不额外查人、查账。每次下载独立生成工作簿。 */
final class VehicleWorkbook {
    /** 当前导出页、版式及复用的标题、标签、正文、金额和时间样式。 */
    private final Sheet sheet;
    private final CellStyle heading,text,money,clock;
    /** 已输出行数包含表头，用于冻结和筛选范围。 */
    private int rows;

    /** 只把本批行保留在内存。工作表临时数据随工作簿一起关闭，失败不会返回部分文件。 */
    static byte[] build(Consumer<Consumer<Map<String,Object>>> read) {
        try(var book=new SXSSFWorkbook(100);var out=new ByteArrayOutputStream()) {
            book.setCompressTempFiles(true);
            var target=new VehicleWorkbook(book);
            read.accept(target::append);
            if(target.rows==0) throw ApiFault.invalid("所选日期范围内没有可导出的用车记录");
            target.sheet.setAutoFilter(new CellRangeAddress(0,target.rows-1,0,HEADERS.length-1));
            book.write(out);
            return out.toByteArray();
        } catch(IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /** 批量按 A4 横向打印。台账固定前两列和标题行。 */
    private VehicleWorkbook(Workbook book) {
        sheet=book.createSheet("用车记录");
        heading=style(book,IndexedColors.TEAL,IndexedColors.WHITE,true);
        text=style(book,IndexedColors.WHITE,IndexedColors.BLACK,false);
        money=book.createCellStyle();
        money.cloneStyleFrom(text);
        money.setDataFormat(book.createDataFormat().getFormat("#,##0.00"));
        clock=book.createCellStyle();
        clock.cloneStyleFrom(text);
        clock.setDataFormat(book.createDataFormat().getFormat("yyyy-mm-dd hh:mm:ss"));
        sheet.setDisplayGridlines(false);
        sheet.setFitToPage(true);
        sheet.getPrintSetup().setPaperSize(PrintSetup.A4_PAPERSIZE);
        sheet.getPrintSetup().setLandscape(true);
        sheet.getPrintSetup().setFitWidth((short)1);
        sheet.getPrintSetup().setFitHeight((short)0);
        sheet.setHorizontallyCenter(true);
        sheet.createFreezePane(2,1);
        for(int i=0;i<HEADERS.length;i++) sheet.setColumnWidth(i,WIDTHS[i]*256);
    }

    /** 统一列边框、文字对齐和换行，避免按行重复创建 Excel 样式。 */
    private static CellStyle style(Workbook book,IndexedColors background,IndexedColors color,boolean bold) {
        var style=book.createCellStyle();
        var font=book.createFont();
        font.setFontName("微软雅黑");
        font.setBold(bold);
        font.setColor(color.getIndex());
        style.setFont(font);
        style.setFillForegroundColor(background.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        style.setVerticalAlignment(VerticalAlignment.CENTER);
        if(bold) style.setAlignment(HorizontalAlignment.CENTER);
        style.setWrapText(true);
        style.setBorderBottom(BorderStyle.THIN);
        style.setBottomBorderColor(IndexedColors.GREY_25_PERCENT.getIndex());
        return style;
    }

    /** 文本通过字符串单元格写入，任何用户输入均不会解释为公式。金额、时间保留原生数值。 */
    private void cell(Row row,int col,Object value,CellStyle style) {
        var cell=row.createCell(col);
        cell.setCellStyle(style);
        if(value instanceof LocalDateTime time) {
            cell.setCellValue(time);
            cell.setCellStyle(clock);
        } else if(value instanceof Number number) cell.setCellValue(number.doubleValue());
        else if(value!=null) {
            var content=value.toString();
            if(content.length()>32767) throw ApiFault.invalid("单元格内容超过 Excel 上限，请单独导出该用车单");
            cell.setCellValue(content);
        }
    }

    /** 新建一行，达到 Excel 工作表上限时要求缩小日期范围。 */
    private Row row(int height) {
        if(rows>=1048576) throw ApiFault.invalid("记录过多，请缩小导出日期范围");
        var row=sheet.createRow(rows++);
        row.setHeightInPoints(height);
        return row;
    }

    /** 批量文件的列顺序与宽度，派车单号与 PDF 一致，未派车的记录保留申请编号。 */
    private static final String[] HEADERS={"计划出发时间","车牌号","预计收车时间","状态","派车方式","用车人","用车部门","乘车人数","司机",
        "目的地","出车事宜","调度备注","实际出车时间","实际回厂时间","出车公里数","收车公里数","行驶里程（公里）",
        "出车前车况","卫生检查","检查说明","停放位置","回厂车况","费用合计（元）","费用明细（元）","主管核对","偏差说明",
        "确认收车时间","申请人","驳回原因","办理记录","单号"};
    private static final int[] WIDTHS={24,17,24,18,15,16,22,13,16,28,38,32,24,24,16,16,21,16,16,28,25,28,18,44,32,35,24,16,28,48,40};

    /** 批量每单一行，费用明细和办理轨迹在对应单元格中换行。 */
    private void append(Map<String,Object> t) {
        var costs=details(t,"costs");
        var events=details(t,"events");
        var total=t.containsKey("costs")?costs.stream().map(c->(BigDecimal)c.get("amount")).reduce(BigDecimal.ZERO,BigDecimal::add):null;
        String status=STAGES.getOrDefault(t.get("stage"),"");
        String mode=Boolean.TRUE.equals(t.get("direct"))?"直接派车":"申请用车";
        String result=review(t,costs);
        var rider=t.get("rider")==null?t.get("applicant"):t.get("rider");
        var back=time(t.get("arrivedAt")==null?t.get("returnedAt"):t.get("arrivedAt"));
        if(rows==0) {
            var header=row(30);
            for(int i=0;i<HEADERS.length;i++) cell(header,i,HEADERS[i],heading);
        }
        var charges=costs.stream().map(c->c.get("occurredOn")+" "+c.get("item")+" "+c.get("amount")+" "+
            Objects.toString(c.get("note"),"")).collect(Collectors.joining("\n"));
        var trail=events.stream().map(e->CLOCK.format(time(e.get("createdAt")))+" "+e.get("name")+" "+
            ACTIONS.getOrDefault(e.get("action"),"办理")).collect(Collectors.joining("\n"));
        Object[] values={time(t.get("startsAt")),t.get("plate"),time(t.get("endsAt")),status,mode,rider,t.get("department"),
            t.get("passengers"),t.get("driver"),t.get("destination"),t.get("purpose"),t.get("dispatchNote"),
            time(t.get("departedAt")),back,t.get("outKm"),t.get("inKm"),t.get("distance"),t.get("carCheck"),t.get("cleanCheck"),
            t.get("checkNote"),t.get("parking"),t.get("returnCheck"),total,charges,result,t.get("differenceNote"),time(t.get("checkedAt")),
            t.get("applicant"),t.get("reason"),trail,t.get("dispatchNo")==null?t.get("id"):t.get("dispatchNo")};
        var record=row(40);
        for(int i=0;i<values.length;i++) cell(record,i,values[i],i==22?money:text);
    }
}
