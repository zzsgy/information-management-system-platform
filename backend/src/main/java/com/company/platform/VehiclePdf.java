package com.company.platform;

import java.awt.Color;
import java.io.*;
import java.math.BigDecimal;
import java.util.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import static com.company.platform.VehicleReport.*;

/** 一次请求生成一份 A4 派车单。只使用已裁剪的列表记录，字体随平台分发，不依赖服务器字库。 */
final class VehiclePdf implements AutoCloseable {
    private static final String TITLE="百林科（兰州）派车单";
    /** 坐标自左上角起，单位为磅。底部预留页码，长内容另起一页。 */
    private static final float PAGE=PDRectangle.A4.getHeight(), LEFT=31, WIDTH=PDRectangle.A4.getWidth()-LEFT*2, END=PAGE-48;
    private static final Color TEAL=new Color(0x006E70), INK=new Color(0x183039), DIM=new Color(0x47616B),
        PALE=new Color(0xEAF5F4), LINE=new Color(0xCBDDDD);
    private final PDDocument doc;
    private final PDType0Font font;
    private final String number;
    private PDPageContentStream canvas;
    private float y;

    /** 没有派车号的申请保持待派车标识，不展示内部 UUID。渲染异常不返回残缺文件。 */
    static byte[] build(Map<String,Object> trip) {
        try(var doc=new PDDocument();var out=new ByteArrayOutputStream();
            var resource=VehiclePdf.class.getResourceAsStream("/static/fonts/noto-sans-sc/NotoSansSC.ttf")) {
            if(resource==null) throw new IOException("未找到平台中文字体");
            doc.getDocumentInformation().setTitle(TITLE);
            try(var form=new VehiclePdf(doc,PDType0Font.load(doc,resource,true),Objects.toString(trip.get("dispatchNo"),"待派车"))) {
                form.write(trip);
            }
            doc.save(out);
            return out.toByteArray();
        } catch(IOException e) {
            throw new ApiFault(500,"VEHICLE_PDF_FAILED","派车单生成失败，请联系管理员检查平台字体及文件。",e);
        }
    }

    /** 文档和字体在当前请求内复用，各页独立关闭绘制流。 */
    private VehiclePdf(PDDocument doc,PDType0Font font,String number) {
        this.doc=doc;
        this.font=font;
        this.number=number;
    }
    @Override public void close() throws IOException {
        if(canvas!=null) canvas.close();
    }
    private void rect(float x,float top,float width,float height,Color color) throws IOException {
        canvas.setNonStrokingColor(color);
        canvas.addRect(x,PAGE-top-height,width,height);
        canvas.fill();
    }
    /** 正文采用字形描边加深，中文字库仅嵌入本单使用的子集。 */
    private void text(String value,float x,float top,float size,Color color,boolean bold) throws IOException {
        if(value.isEmpty()) return;
        canvas.setStrokingColor(color);
        canvas.setNonStrokingColor(color);
        canvas.setLineWidth(size*(bold?.047f:.018f));
        canvas.beginText();
        canvas.setRenderingMode(RenderingMode.FILL_STROKE);
        canvas.setFont(font,size);
        canvas.newLineAtOffset(x,PAGE-top-size);
        canvas.showText(value);
        canvas.endText();
    }
    /** 过滤控制字符；字库没有覆盖的字符以方框占位，单个符号不能中断整份单据。 */
    private List<String> lines(String raw,float width,float size) throws IOException {
        var result=new ArrayList<String>();
        var line=new StringBuilder();
        float used=0;
        for(int cp:raw.codePoints().toArray()) {
            if(cp=='\n') {
                result.add(line.toString());
                line.setLength(0);
                used=0;
                continue;
            }
            if(Character.isISOControl(cp)) continue;
            String ch=Character.toString(cp);
            float w;
            try { w=font.getStringWidth(ch)*size/1000; }
            catch(IllegalArgumentException missing) { ch="□"; w=size; }
            if(used+w>width && !line.isEmpty()) {
                result.add(line.toString());
                line.setLength(0);
                used=0;
            }
            line.append(ch);
            used+=w;
        }
        result.add(line.toString());
        return result;
    }

    /** 续页重印标题、单号及页码，确保打印后能按编号归档。 */
    private void page() throws IOException {
        close();
        var sheet=new PDPage(PDRectangle.A4);
        doc.addPage(sheet);
        canvas=new PDPageContentStream(doc,sheet);
        rect(LEFT,28,WIDTH,3,TEAL);
        float size=19;
        text(TITLE,LEFT+(WIDTH-font.getStringWidth(TITLE)*size/1000)/2,44,size,INK,true);
        String id=lines(number,WIDTH-40,10).getFirst();
        text(id,LEFT+WIDTH-font.getStringWidth(id)*10/1000,74,10,DIM,false);
        rect(LEFT,END+9,WIDTH,.6f,LINE);
        text("行政管理   /   车辆管理",LEFT,END+17,9,DIM,false);
        text("第 "+doc.getNumberOfPages()+" 页",LEFT+WIDTH-36,END+17,9,DIM,false);
        y=101;
    }

    /** 分区标题下至少容纳一行。 */
    private void section(String label) throws IOException {
        if(y+75>END) page();
        rect(LEFT,y,WIDTH,26,TEAL);
        text(label,LEFT+10,y+6,11,Color.WHITE,true);
        y+=26;
    }
    /** 每行传入一至三组名称及内容，长文本用真实字宽折行，整行一起分页。 */
    private void row(Object... pairs) throws IOException {
        int count=pairs.length/2;
        float width=WIDTH/count, label=64;
        var values=new ArrayList<List<String>>();
        int max=1;
        for(int i=0;i<count;i++) {
            var lines=lines(Objects.toString(pairs[i*2+1],""),width-label-15,10);
            max=Math.max(max,lines.size());
            values.add(lines);
        }
        int offset=0;
        while(offset<max) {
            if(y+30>END || (offset==0 && y+max*15+15>END && max*15+15<END-101)) page();
            int n=Math.min(max-offset,(int)((END-y-15)/15));
            float height=15*n+15;
            for(int i=0;i<count;i++) {
                float x=LEFT+width*i;
                rect(x,y,label,height,PALE);
                text(pairs[i*2].toString(),x+7,y+(height-11)/2,9.5f,TEAL,true);
                var group=values.get(i);
                for(int j=offset;j<Math.min(offset+n,group.size());j++)
                    text(group.get(j),x+label+7,y+8+15*(j-offset),10,INK,false);
                rect(x+width-.5f,y,.5f,height,LINE);
            }
            y+=height;
            rect(LEFT,y-.5f,WIDTH,.5f,LINE);
            offset+=n;
        }
    }
    /** 时间一律采用北京时间，未进行的操作保留空白。 */
    private static String clock(Object instant) {
        return instant==null?"":CLOCK.format(time(instant));
    }
    /** 预计和实际分别按完整分钟分解为天、小时、分钟，未完成的行程留空。 */
    static String duration(Object start,Object end) {
        if(start==null || end==null) return "";
        long minutes=java.time.Duration.between(time(start),time(end)).toMinutes();
        return minutes/1440+"天"+minutes/60%24+"时"+minutes%60+"分";
    }
    private void optional(String label,Object value) throws IOException {
        if(!Objects.toString(value,"").isBlank()) row(label,value);
    }
    /** 两个信息区及费用、轨迹完全使用单据快照，未授权时不生成费用和主管检查栏。 */
    private void write(Map<String,Object> t) throws IOException {
        page();
        section("01    用车信息");
        row("办理状态",STAGES.get(t.get("stage")),"派车方式",Boolean.TRUE.equals(t.get("direct"))?"直接派车":"申请用车","申请人",t.get("applicant"));
        row("用车人",Objects.requireNonNullElse(t.get("rider"),Objects.toString(t.get("applicant"),"")),
            "用车部门",t.get("department"),"乘车人数",t.get("passengers"));
        row("车牌号",t.get("plate"),"司机",t.get("driver"),"目的地",t.get("destination"));
        row("出车事宜",t.get("purpose"));
        optional("调度备注",t.get("dispatchNote"));
        optional("驳回原因",t.get("reason"));
        y+=15;
        section("02    行驶与收车记录");
        row("出车公里数",t.get("outKm"),"出车前车况",t.get("carCheck"),"卫生检查",t.get("cleanCheck"));
        optional("检查说明",t.get("checkNote"));
        var arrival=t.get("arrivedAt")==null?t.get("returnedAt"):t.get("arrivedAt");
        row("预计出发",clock(t.get("startsAt")),"预计收车",clock(t.get("endsAt")),"预计用时",duration(t.get("startsAt"),t.get("endsAt")));
        row("实际出发",clock(t.get("departedAt")),"实际收车",clock(arrival),"实际用时",duration(t.get("departedAt"),arrival));
        row("收车公里数",t.get("inKm"),"行驶里程",t.get("distance")==null?"":t.get("distance")+" 公里","确认收车",clock(t.get("checkedAt")));
        var fees=new ArrayList<Fee>();
        if(t.containsKey("costs")) {
            var costs=details(t,"costs");
            row("停放位置",t.get("parking"),"收车车况",t.get("returnCheck"),"主管核对",review(t,costs));
            optional("偏差说明",t.get("differenceNote"));
            BigDecimal total=BigDecimal.ZERO;
            for(var cost:costs) {
                var amount=(BigDecimal)cost.get("amount");
                total=total.add(amount);
                var notes=lines(Objects.toString(cost.get("note"),""),104,9);
                for(int i=0;i<notes.size();i++) fees.add(new Fee(i==0?cost.get("item").toString():"",notes.get(i),i==0?money(amount):""));
            }
            fees.add(new Fee("合计",costs.isEmpty()?"暂无随车费用":"",money(total)));
        }
        var events=new ArrayList<String>();
        for(var e:details(t,"events"))
            events.add(clock(e.get("createdAt"))+"   "+e.get("name")+"   "+ACTIONS.getOrDefault(e.get("action"),"办理"));
        if(events.isEmpty()) events.add("暂无办理记录");
        y+=15;
        columns(fees,events);
    }
    private static String money(BigDecimal amount) {
        return String.format(Locale.ROOT,"%,.2f",amount);
    }
    /** 扁平化后的每行，长备注延续行不重复金额。 */
    private record Fee(String item,String note,String amount) {}
    /** 左侧费用表与右侧时间线独立续页。每页重印费用列名，金额统一靠右对齐。 */
    private void columns(List<Fee> fees,List<String> events) throws IOException {
        float left=fees.isEmpty()?0:WIDTH*.50f,right=WIDTH-left;
        var log=new ArrayList<String>();
        for(String event:events) log.addAll(lines(event,right-18,9.5f));
        int i=0,j=0;
        while(i<fees.size() || j<log.size()) {
            if(y+90>END) page();
            int capacity=(int)((END-y-27)/22);
            int n=Math.min(capacity,Math.max(i<fees.size()?fees.size()-i+1:0,log.size()-j));
            float height=n*22;
            if(i<fees.size()) {
                float w=left-10;
                box(LEFT,w,height,"03    费用明细");
                for(int k=0;k<n && i<fees.size();k++) {
                    float top=y+26+k*22;
                    boolean strong=k==0 || i==fees.size()-1;
                    if(strong) rect(LEFT+.5f,top,w-1,21.5f,PALE);
                    var line=k==0 ? new Fee("项目","备注","金额（元）"):fees.get(i++);
                    Color color=strong?TEAL:INK;
                    text(line.item(),LEFT+6,top+5,9,color,strong);
                    text(line.note(),LEFT+54,top+5,9,color,strong);
                    String price=line.amount();
                    float size=Math.min(9,82000/Math.max(1,font.getStringWidth(price)));
                    text(price,LEFT+w-6-font.getStringWidth(price)*size/1000,top+5,size,color,strong);
                    rect(LEFT+48,top,.5f,22,LINE);
                    rect(LEFT+164,top,.5f,22,LINE);
                    rect(LEFT,top+21.5f,w,.5f,LINE);
                }
            }
            if(j<log.size()) {
                float x=LEFT+left;
                box(x,right,height,(fees.isEmpty()?"03":"04")+"    办理记录");
                for(int k=0;k<n && j<log.size();k++,j++) text(log.get(j),x+8,y+31+k*22,9.5f,INK,false);
            }
            y+=height+26;
        }
    }
    private void box(float x,float width,float height,String name) throws IOException {
        rect(x,y,width,26,TEAL);
        text(name,x+10,y+6,11,Color.WHITE,true);
        rect(x,y+26,width,height,LINE);
        rect(x+.7f,y+26,width-1.4f,height-.7f,Color.WHITE);
    }
}
