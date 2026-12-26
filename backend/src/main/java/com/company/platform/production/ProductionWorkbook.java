package com.company.platform.production;

import com.company.platform.ApiFault;
import java.io.*;
import java.math.BigDecimal;
import java.nio.file.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/** 批号、设备和编码列一律按文本往返。纸质原表的时间按工厂本地时间解释。 */
public final class ProductionWorkbook {
    public static final List<String> SHEETS=List.of("批次","工序记录","质量结果","编码对照");
    static final List<List<String>> HEADERS=List.of(
        List.of("总批号","批记录号","成品报告号","成品结论"),
        List.of("总批号","工序编码","设备编号","中控位号","表单编码","指标编码","原始序号","实测值","单位","测量时间"),
        List.of("总批号","工序编码","表单编码","请验点","请验序号","检验轮次","报告号","检验结论","完成时间","指标编码","原始序号","实测值","单位","测量时间"));
    record Line(int sheet,int number,List<String> cells,String invalidField) {
        String value(String column){return cells.get(HEADERS.get(sheet).indexOf(column));}
        Map<String,Object> issue(String column,String reason){
            return Map.of("sheet",SHEETS.get(sheet),"row",number,"column",column,"reason",reason,"original",value(column));
        }
    }
    private static List<String> version(UUID product,String route){
        return List.of("IMS-PRODUCTION-1",product.toString(),route);
    }
    static byte[] template(UUID product,String route,String name,List<List<String>> reference) {
        try(var book=new XSSFWorkbook();var out=new ByteArrayOutputStream()){
            var text=book.createCellStyle();
            text.setDataFormat(book.createDataFormat().getFormat("@"));
            var head=book.createCellStyle();
            var font=book.createFont();
            font.setBold(true);
            font.setColor(IndexedColors.WHITE.getIndex());
            head.setFont(font);
            head.setFillForegroundColor(IndexedColors.TEAL.getIndex());
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            for(int index=0;index<HEADERS.size();index++){
                Sheet sheet=book.createSheet(SHEETS.get(index));
                var fields=HEADERS.get(index);
                for(int col=0;col<fields.size();col++){
                    sheet.setColumnWidth(col,256*(col==1||col==2?42:24));
                    sheet.setDefaultColumnStyle(col,text);
                }
                row(sheet,version(product,route),text);
                row(sheet,fields,head);
                sheet.createFreezePane(1,2);
            }
            Sheet ref=book.createSheet(SHEETS.getLast());
            for(int i=0;i<12;i++)ref.setColumnWidth(i,256*(i==0?38:24));
            row(ref,List.of("产品 · "+name,route),head);
            row(ref,List.of("请保留各表前两行。每个总批号在批次表只登记一次。标识列用文本，不用公式。"),text);
            row(ref,List.of("按工序填设备，未知可空。时间按北京时间 yyyy-MM-dd HH:mm:ss 填写，未知留空。"),text);
            row(ref,List.of("多次测量按原始序号分行。单次可省略序号。同次请验复检沿用请验序号，递增轮次。"),text);
            row(ref,List.of("质量结果记录过程检验，同一轮各指标分行并重复填写相同表头。成品报告与结论填批次表。"),text);
            row(ref,List.of("工序编码","工序","表单编码","表单","指标编码","指标","类型","单位","频次","请验点","请验点名称"),head);
            for(var values:reference)row(ref,values,values.getFirst().equals("设备所属工序")?head:text);
            book.write(out);
            return out.toByteArray();
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private static void row(Sheet sheet,List<String> cells,CellStyle style){
        Row row=sheet.createRow(sheet.getPhysicalNumberOfRows());
        for(int i=0;i<cells.size();i++){
            Cell cell=row.createCell(i);
            cell.setCellValue(cells.get(i));cell.setCellStyle(style);
        }
    }
    static List<Line> read(Path file,UUID product,String route){
        try(var stream=Files.newInputStream(file);var book=new XSSFWorkbook(stream)){
            var result=new ArrayList<Line>();
            for(int index=0;index<HEADERS.size();index++){
                var sheet=book.getSheetAt(index);
                var header=HEADERS.get(index);
                if(!matches(sheet.getRow(0),version(product,route))||!matches(sheet.getRow(1),header))
                    throw ApiFault.invalid(sheet.getSheetName()+" 的产品、工艺版本或表头不匹配，请重新下载模板");
                var display=new DataFormatter(Locale.CHINA);
                for(Row row:sheet){
                    if(row.getRowNum()<2)continue;
                    var cells=new ArrayList<String>();
                    String invalid=null;
                    for(int i=0;i<header.size();i++){
                        Cell cell=row.getCell(i);
                        String raw=value(cell,header.get(i));
                        if(raw==null){
                            if(invalid==null)invalid=header.get(i);
                            raw=display.formatCellValue(cell);
                        }
                        cells.add(raw);
                    }
                    for(Cell cell:row)if(cell.getColumnIndex()>=header.size()&&!cell.toString().isBlank())
                        throw ApiFault.invalid(sheet.getSheetName()+" 第 "+(row.getRowNum()+1)+" 行存在模板外的数据");
                    if(cells.stream().allMatch(String::isBlank))continue;
                    result.add(new Line(index,row.getRowNum()+1,cells,invalid));
                    if(result.size()>5000)throw ApiFault.invalid("每次最多导入 5000 行，请按批次拆分");
                }
            }
            if(result.isEmpty())throw ApiFault.invalid("工作簿没有可预检的记录");
            return result;
        }catch(ApiFault fault){throw fault;}
        catch(Exception failure){throw ApiFault.invalid("工作簿读取失败，请使用对应版本的原始模板");}
    }
    private static boolean matches(Row row,List<String> expected){
        if(row==null)return false;
        for(int i=0;i<expected.size();i++)if(!expected.get(i).equals(Objects.toString(row.getCell(i),"")))return false;
        return true;
    }
    private static String value(Cell cell,String field){
        if(cell==null||cell.getCellType()==CellType.BLANK)return "";
        if(cell.getCellType()==CellType.STRING)return cell.getStringCellValue().strip();
        if(cell.getCellType()==CellType.NUMERIC){
            if(field.endsWith("时间")&&DateUtil.isCellDateFormatted(cell))
                return cell.getLocalDateTimeCellValue().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            if(Set.of("原始序号","请验序号","检验轮次","实测值").contains(field))
                return BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
        }
        return null;
    }
}
