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
        assertEquals("入党积极分子",masked.get("类别"));
        assertEquals("测试住址",PartyRoster.fields(row,false).get("家庭具体地址"));
    }

    /** 气象服务只提供天气类型，日夜时段由首页本地判断。 */
    @Test void forecast() {
        assertEquals("rain",HomeWeatherController.condition("rainshowers_day"));
        assertEquals("storm",HomeWeatherController.condition("rainandthunder"));
        assertEquals("cloud",HomeWeatherController.condition("partlycloudy_night"));
        assertEquals("snow",HomeWeatherController.condition("lightsnow"));
    }
}
