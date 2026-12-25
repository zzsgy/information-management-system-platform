package com.company.platform;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 金额、里程和正文边界的离线回归，不依赖真实人员资料。 */
class OfficeTravelTest {
    /** 接受有效的小数和零，不将超精度金额隐式舍入到分。 */
    @Test void moneyAndOdometer() {
        assertEquals(new BigDecimal("99.90"),OfficeService.decimal("99.90",2,"费用"));
        assertEquals(BigDecimal.ZERO,OfficeService.decimal("0",1,"公里数"));
        for(String invalid:List.of("-0.1","1.005","2e4","NaN","10000000000"))
            assertThrows(ApiFault.class,()->OfficeService.decimal(invalid,2,"费用"));
        assertThrows(ApiFault.class,()->OfficeService.decimal("0.22",1,"公里数"));
    }

    /** 偏差可多选停车位置和本次费用；禁止引用他单流水，未填原因不得结单。 */
    @Test void verifyTripDifferences() {
        String charge=UUID.randomUUID().toString();
        var fields=List.of("parking","time",charge);
        var body=Sql.map("review","DIFFERENT","differences",fields,"differenceNote","车位不符");
        assertEquals(fields,VehicleFlow.differences(body,Set.of(charge)));
        assertThrows(ApiFault.class,()->VehicleFlow.differences(body,Set.of()));
        body.put("differenceNote"," ");
        assertThrows(ApiFault.class,()->VehicleFlow.differences(body,Set.of(charge)));
        body.put("review","OK");
        assertThrows(ApiFault.class,()->VehicleFlow.differences(body,Set.of(charge)));
        body.put("differences",List.of());
        assertTrue(VehicleFlow.differences(body,Set.of()).isEmpty());
    }

    /** 保留首尾空白和表情，否则图片会错位。纯盖章文件允许空文本。 */
    @Test void bodyOffsets() {
        String content="  第一段\n🌱第二段  ";
        assertEquals(content, PartyDocuments.content(Sql.map("content",content)));
        assertEquals("", PartyDocuments.content(Sql.map("content","")));
        assertThrows(ApiFault.class,()->PartyDocuments.content(Sql.map("content","文".repeat(20001))));
    }

    /** 费用任职不能移入通用角色，也不能同时分配使用及管理。 */
    @Test void expenseRoles() {
        assertTrue(OfficeArea.fixedRole("EXPENSE_USE"));
        assertTrue(OfficeArea.fixedRole("EXPENSE_MANAGE"));
        assertThrows(ApiFault.class,()->OfficeArea.checkAssignments(List.of(
            Sql.map("code","EXPENSE_USE"),Sql.map("code","EXPENSE_MANAGE"))));
    }
}
