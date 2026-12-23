package com.company.platform;

import com.company.platform.intake.ImportWorkbook;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 验证旧授权、日期、名册模板及默认脱敏。使用合成字段，不连接员工库。 */
class PartyWorkspaceTest {
    /** 党务公开和组织生活保持旧路由，两项新增业务分别授权。 */
    @Test void roles() {
        assertEquals(OfficeArea.PARTY_EVENT,OfficeArea.of("events"));
        assertEquals(OfficeArea.PARTY_BRIEF,OfficeArea.of("briefs"));
        assertEquals(OfficeArea.PARTY_BRANCH,OfficeArea.of("branch"));
        assertEquals(OfficeArea.PARTY_MEMBER,OfficeArea.of("members"));
    }

    /** 兼容带分隔符的文本日期与 Excel 日期序号。 */
    @Test void dates() {
        assertEquals("2024-02",PartyRoster.date("2024年2月",true));
        assertEquals("2024-02-29",PartyRoster.date("2024/2/29",false));
        assertEquals("2024-01-01",PartyRoster.date("45292",false));
        assertThrows(ApiFault.class,()->PartyRoster.date("2025-02-29",false));
    }

    /** 检测原表跨越 Z 列的字段、证件号精度以及工作簿类型隔离。 */
    @Test void registerSheet() {
        assertEquals(31,PartyRoster.COLUMNS.size());
        var columns=new ArrayList<>(PartyRoster.COLUMNS);
        columns.addFirst("工号");
        var row=Sql.map("工号","0001","身份证号码","000000000000000001","备注","跨列备注");
        var sheet=ImportWorkbook.meetingWorkbook("支部党员","PARTY-1-members",columns,List.of(row));
        var result=ImportWorkbook.readMeeting(sheet,"PARTY-1-members",columns);
        assertEquals(row,result.getFirst().values());
        assertThrows(ApiFault.class,()->ImportWorkbook.readMeeting(sheet,"PARTY-1-development",columns));
    }

    /** 列表只下发掩码，真实内容只在有权的编辑请求中返回。 */
    @Test void redaction() {
        var fields=Sql.map("身份证号码","000000000000000001","联系电话","12345678901","家庭具体地址","测试住址");
        var row=Sql.map("fields",Crypto.json(fields),"name","示例","stage","ACTIVIST");
        var masked=PartyRoster.fields(row,true);
        assertEquals("****0001",masked.get("身份证号码"));
        assertEquals("****8901",masked.get("联系电话"));
        assertEquals("****",masked.get("家庭具体地址"));
        assertEquals("入党积极分子",masked.get("身份"));
        assertEquals("测试住址",PartyRoster.fields(row,false).get("家庭具体地址"));
    }

    /** 新模板明确姓名、工号要求，按列名返回导入内容。 */
    @Test void importWithNameOnly(){
        var columns=PartyRoster.headers("members");
        var person=Sql.map("姓名","合成样例","身份","预备党员","职务","手填职务");
        var bytes=ImportWorkbook.meetingWorkbook("支部党员","PARTY-2-members",columns,List.of(person));
        var input=ImportWorkbook.readMeeting(bytes,"PARTY-2-members",columns).getFirst().values();
        assertEquals(person,input);
        PartyRoster.fillMissing(input,Sql.map("job_title","名片职务","mobile_phone","00012345"));
        assertEquals("手填职务",input.get("职务"));
        assertEquals("00012345",input.get("联系电话"));
        assertEquals("PROBATION",PartyRoster.memberStage("预备党员"));
        assertThrows(ApiFault.class,()->PartyRoster.memberStage("发展对象"));
    }

    /** 拒绝外链、未知样式和越界排版，不在正文中拼接 HTML。 */
    @Test void styleLimits(){
        var run=Sql.map("from",0,"to",3,"styles",Sql.map("size","18px","bold",true));
        var body=Sql.map("content","示例","formats",List.of(run));
        assertTrue(PartyDocuments.formats(body).contains("18px"));
        run.put("to",4);
        assertThrows(ApiFault.class,()->PartyDocuments.formats(body));
        run.put("to",3);
        for(var invalid:List.of(Sql.map("size","1000px"),Sql.map("href","url"),Sql.map("color","红色"))){
            run.put("styles",invalid);
            assertThrows(ApiFault.class,()->PartyDocuments.formats(body));
        }
    }

    /** 只允许工具栏约定的公文字体标识，正文不得借字体名注入任意样式。 */
    @Test void documentFonts() {
        var styles=Sql.map("font","");
        var body=Sql.map("content","正文", "formats",List.of(Sql.map("from",0,"to",2,"styles",styles)));
        for(String font:List.of("fz-title","fangsong-gb","simhei","kaiti-gb","times-new","simsun","puhui")){
            styles.put("font",font);
            assertTrue(PartyDocuments.formats(body).contains(font));
        }
        styles.put("font","arbitrary-style");
        assertThrows(ApiFault.class,()->PartyDocuments.formats(body));
    }

    /** 气象服务只提供天气类型，日夜时段由首页本地判断。 */
    @Test void forecast() {
        assertEquals("rain",HomeWeatherController.condition("rainshowers_day"));
        assertEquals("storm",HomeWeatherController.condition("rainandthunder"));
        assertEquals("cloud",HomeWeatherController.condition("partlycloudy_night"));
        assertEquals("snow",HomeWeatherController.condition("lightsnow"));
    }
}
