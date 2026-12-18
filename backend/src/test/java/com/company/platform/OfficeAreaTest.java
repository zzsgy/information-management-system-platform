package com.company.platform;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 权限域矩阵不依赖数据库。人员分配、业务流转与会话撤销另由隔离环境 HTTP 验收。 */
class OfficeAreaTest {
    /** 只构造动作快照，不借用测试或生产凭据。 */
    private Actor actor(boolean setup, String action) {
        return new Actor(UUID.randomUUID(),UUID.randomUUID(),1,setup,Map.of(),List.of(),Set.of(action),"");
    }

    /** 每个子项独立，管理含本项使用。系统授权资格本身、首次设密会话不能读取资料。 */
    @Test void separatePermissions() {
        for (var area : OfficeArea.values()) {
            assertFalse(area.access(actor(false,"PLATFORM."+area+"_USE")));
            assertTrue(area.access(actor(false,"PLATFORM."+area+"_MANAGE")));
            assertThrows(ApiFault.class,()->area.access(actor(true,"PLATFORM."+area+"_MANAGE")));
            assertThrows(ApiFault.class,()->area.access(actor(false,"PLATFORM.ROLES_MANAGE")));
            for (var other : OfficeArea.values()) {
                if (other!=area) assertThrows(ApiFault.class,()->area.access(actor(false,"PLATFORM."+other+"_MANAGE")));
            }
        }
    }

    /** 固定角色拒绝重叠，允许不同子项分别授权并保留非行政角色。 */
    @Test void independentAssignments() {
        for (var area : OfficeArea.values()) {
            var use = Sql.map("code",area+"_USE");
            var manage = Sql.map("code",area+"_MANAGE");
            assertTrue(OfficeArea.fixedRole((String) use.get("code")));
            assertTrue(OfficeArea.fixedRole((String) manage.get("code")));
            assertThrows(ApiFault.class,()->OfficeArea.checkAssignments(List.of(use,manage)));
        }
        assertFalse(OfficeArea.fixedRole("MEMBER"));
        assertDoesNotThrow(()->OfficeArea.checkAssignments(List.of(Sql.map("code","MEMBER"),
                Sql.map("code","VEHICLE_MANAGE"),Sql.map("code","PARTY_BRIEF_USE"))));
    }

    /** 两种行政台账共用车辆授权，会议等既有路径不能误入该域。 */
    @Test void routes() {
        assertSame(OfficeArea.VEHICLE,OfficeArea.of("vehicles"));
        assertSame(OfficeArea.VEHICLE,OfficeArea.of("trips"));
        assertSame(OfficeArea.PARTY_EVENT,OfficeArea.of("events"));
        assertSame(OfficeArea.PARTY_DEVELOPMENT,OfficeArea.of("development"));
        assertSame(OfficeArea.PARTY_BRIEF,OfficeArea.of("briefs"));
        assertEquals(404,assertThrows(ApiFault.class,()->OfficeArea.of("meetings")).status);
    }
}
