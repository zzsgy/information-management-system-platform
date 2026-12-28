package com.company.platform;

import java.io.*;
import java.math.BigDecimal;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

/** 用车单和出行明细共用列表已裁剪的数据，不额外查人、查账。每次下载独立生成工作簿。 */
final class VehicleWorkbook {
    /** Excel 日期无时区，写入前统一转换为北京时间。 */
    private static final ZoneId BEIJING=ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter CLOCK=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /** 流程代码只用于系统内传递，纸质用车单使用节点中文名称。 */
    private static final Map<String,String> STAGES=Map.ofEntries(
        Map.entry("DEPT","待部门审批"),Map.entry("ADMIN","待行政审批"),Map.entry("DISPATCH","待派车"),
        Map.entry("ASSIGN","待关联司机"),Map.entry("METER","待录入初始里程"),Map.entry("DEPART","待出车"),
        Map.entry("RETURN","已出车"),Map.entry("CHECK","待主管收车"),Map.entry("RETURNED","已收车"),
        Map.entry("REJECTED","已驳回"),Map.entry("CANCELLED","已取消"));
    private static final Map<String,String> ACTIONS=Map.ofEntries(
        Map.entry("apply","申请用车"),Map.entry("direct","直接派车"),Map.entry("approve","审批通过"),
        Map.entry("reject","驳回申请"),Map.entry("cancel","取消申请"),Map.entry("dispatch","安排派车"),
        Map.entry("assign","关联司机"),Map.entry("meter","登记初始里程"),Map.entry("depart","登记出车"),
        Map.entry("return","登记回厂"),Map.entry("check","确认收车"),Map.entry("void","撤销派车"));
    /** 偏差字段由固定项目及该单费用编号组成。 */
    private static final Map<String,String> ISSUES=Map.of("parking","停放位置","vehicle","回厂车况",
        "time","出车及收车时间","meter","里程读数","fees","费用漏报");
    /** 当前导出页、版式及复用的标题、标签、正文、金额和时间样式。 */
    private final Sheet sheet;
    private final boolean single;
    private final CellStyle heading,label,text,money,clock;
    /** 已输出行数包含表头，用于冻结和筛选范围。 */
    private int rows;
    /** 合计行高用于决定用车单能否在一张 A4 纸上清晰打印。 */
    private int heightPoints;

    /** 只把本批行保留在内存。工作表临时数据随工作簿一起关闭，失败不会返回部分文件。 */
    static byte[] build(boolean single,Consumer<Consumer<Map<String,Object>>> read) {
        try(var book=new SXSSFWorkbook(100);var out=new ByteArrayOutputStream()) {
            book.setCompressTempFiles(true);
            var target=new VehicleWorkbook(book,single);
            read.accept(target::append);
            if(target.rows==0) throw ApiFault.invalid("所选日期范围内没有可导出的用车记录");
            if(single && target.heightPoints<=1100) target.sheet.getPrintSetup().setFitHeight((short)1);
            if(!single) target.sheet.setAutoFilter(new CellRangeAddress(0,target.rows-1,0,HEADERS.length-1));
            book.write(out);
            return out.toByteArray();
        } catch(IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /** 单张按 A4 纵向打印，长备注允许自然分页。台账固定前两列和标题行。 */
    private VehicleWorkbook(Workbook book,boolean single) {
        this.single=single;
        sheet=book.createSheet(single?"车辆使用单":"用车记录");
        heading=style(book,IndexedColors.TEAL,IndexedColors.WHITE,true);
        label=style(book,IndexedColors.LIGHT_TURQUOISE,IndexedColors.DARK_TEAL,true);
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
        sheet.getPrintSetup().setLandscape(!single);
        sheet.getPrintSetup().setFitWidth((short)1);
        sheet.getPrintSetup().setFitHeight((short)0);
        sheet.setHorizontallyCenter(true);
        if(single) {
            for(int i=0;i<4;i++) sheet.setColumnWidth(i,(i%2==0?17:32)*256);
        } else {
            sheet.createFreezePane(2,1);
            for(int i=0;i<HEADERS.length;i++) sheet.setColumnWidth(i,WIDTHS[i]*256);
        }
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
        heightPoints+=height;
        row.setHeightInPoints(height);
        return row;
    }

    /** 单据分区标题合并整行。 */
    private void title(String value) {
        var row=row(29);
        cell(row,0,value,heading);
        sheet.addMergedRegion(new CellRangeAddress(rows-1,rows-1,0,3));
    }

    /** 短字段每行两组，长字段占满其余三列并按内容增高。 */
    private void field(String name,Object value) {
        String content=Objects.toString(value,"");
        int lines=Arrays.stream(content.split("\\R",-1)).mapToInt(s->1+s.length()/35).sum();
        var row=row(Math.min(400,12+16*lines));
        cell(row,0,name,label);
        cell(row,1,value,text);
        sheet.addMergedRegion(new CellRangeAddress(rows-1,rows-1,1,3));
    }

    /** 每行两组标签和值，用于打印常用行程信息。 */
    private void pair(String left,Object a,String right,Object b) {
        var row=row(30);
        cell(row,0,left,label);
        cell(row,1,a,text);
        cell(row,2,right,label);
        cell(row,3,b,text);
    }

    /** 业务时间转换，未办理的节点保持空白。 */
    private static LocalDateTime time(Object value) {
        return value==null?null:LocalDateTime.ofInstant(Instant.parse(value.toString()),BEIJING);
    }

    /** 只接收 OfficeLists.tripDetails 构造的已授权明细。 */
    @SuppressWarnings("unchecked")
    private static List<Map<String,Object>> details(Map<String,Object> row,String key) {
        return (List<Map<String,Object>>)row.getOrDefault(key,List.of());
    }

    /** 主管核对结果还原成可读名称，保留同类费用的具体金额。 */
    private static String review(Map<String,Object> trip,List<Map<String,Object>> costs) {
        if(!(trip.get("differences") instanceof List<?> keys) || trip.get("checkedAt")==null) return "";
        if(keys.isEmpty()) return "相关信息核对无误";
        var items=new HashMap<>(ISSUES);
        for(var cost:costs) items.put(cost.get("id").toString(),cost.get("item")+" "+cost.get("amount")+" 元");
        return "信息偏差 · "+keys.stream().map(k->items.getOrDefault(k.toString(),"费用明细")).collect(Collectors.joining("、"));
    }

    /** 批量文件的列顺序与宽度，原始单号用于跨表核对。 */
    private static final String[] HEADERS={"计划出发时间","车牌号","预计收车时间","状态","派车方式","用车人","用车部门","乘车人数","司机",
        "目的地","出车事宜","调度备注","实际出车时间","实际回厂时间","出车公里数","收车公里数","行驶里程（公里）",
        "出车前车况","卫生检查","检查说明","停放位置","回厂车况","费用合计（元）","费用明细（元）","主管核对","偏差说明",
        "确认收车时间","申请人","驳回原因","办理记录","单号"};
    private static final int[] WIDTHS={24,17,24,18,15,16,22,13,16,28,38,32,24,24,16,16,21,16,16,28,25,28,18,44,32,35,24,16,28,48,40};

    /** 单张打印为分区表单。批量每单一行，费用明细和办理轨迹在对应单元格中换行。 */
    private void append(Map<String,Object> t) {
        var costs=details(t,"costs");
        var events=details(t,"events");
        var total=t.containsKey("costs")?costs.stream().map(c->(BigDecimal)c.get("amount")).reduce(BigDecimal.ZERO,BigDecimal::add):null;
        String status=STAGES.getOrDefault(t.get("stage"),"");
        String mode=Boolean.TRUE.equals(t.get("direct"))?"直接派车":"申请用车";
        String result=review(t,costs);
        var rider=t.get("rider")==null?t.get("applicant"):t.get("rider");
        var back=time(t.get("arrivedAt")==null?t.get("returnedAt"):t.get("arrivedAt"));
        if(single) {
            title("车辆使用单");
            field("单号",t.get("id"));
            pair("办理状态",status,"派车方式",mode);
            pair("申请人",t.get("applicant"),"用车人",rider);
            pair("用车部门",t.get("department"),"乘车人数",t.get("passengers"));
            pair("车牌号",t.get("plate"),"司机",t.get("driver"));
            field("目的地",t.get("destination"));
            field("出车事宜",t.get("purpose"));
            if(!Objects.toString(t.get("dispatchNote"),"").isBlank()) field("调度备注",t.get("dispatchNote"));
            if(!Objects.toString(t.get("reason"),"").isBlank()) field("驳回原因",t.get("reason"));
            title("行驶与收车记录");
            pair("计划出发",time(t.get("startsAt")),"预计收车",time(t.get("endsAt")));
            pair("实际出车",time(t.get("departedAt")),"实际回厂",back);
            pair("出车公里数",t.get("outKm"),"收车公里数",t.get("inKm"));
            pair("行驶里程 (km)",t.get("distance"),"确认收车",time(t.get("checkedAt")));
            pair("出车前车况",t.get("carCheck"),"卫生检查",t.get("cleanCheck"));
            if(!Objects.toString(t.get("checkNote"),"").isBlank()) field("检查说明",t.get("checkNote"));
            if(total!=null) {
                field("停放位置",t.get("parking"));
                field("回厂车况",t.get("returnCheck"));
                field("主管核对",result);
                if(!Objects.toString(t.get("differenceNote"),"").isBlank()) field("偏差说明",t.get("differenceNote"));
                title("费用明细");
                var head=row(24);
                String[] names={"发生日期","费用部门","费用项目","金额（元）"};
                for(int i=0;i<names.length;i++) cell(head,i,names[i],label);
                for(var cost:costs) {
                    var line=row(26);
                    cell(line,0,cost.get("occurredOn"),text);
                    cell(line,1,cost.get("department"),text);
                    cell(line,2,cost.get("item"),text);
                    cell(line,3,cost.get("amount"),money);
                    if(!Objects.toString(cost.get("note"),"").isBlank()) field("费用备注",cost.get("note"));
                }
                var sum=row(26);
                cell(sum,2,"合计（元）",label);
                cell(sum,3,total,money);
            }
            title("办理记录");
            for(var e:events) pair("办理时间",time(e.get("createdAt")),ACTIONS.getOrDefault(e.get("action"),"办理"),e.get("name"));
            return;
        }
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
            t.get("applicant"),t.get("reason"),trail,t.get("id")};
        var record=row(40);
        for(int i=0;i<values.length;i++) cell(record,i,values[i],i==22?money:text);
    }
}
