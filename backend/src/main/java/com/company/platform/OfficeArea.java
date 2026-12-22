package com.company.platform;

import java.util.*;

/** 行政党建独立授权域，车辆台账与用车申请共用车辆管理授权。会议沿用原域。 */
enum OfficeArea {
    VEHICLE, EXPENSE, PARTY_BRANCH, PARTY_MEMBER, PARTY_EVENT, PARTY_DEVELOPMENT, PARTY_BRIEF;

    /** 路由仅接收已实现的台账，未知名称不回显。 */
    static OfficeArea of(String section) {
        return switch (section) {
            case "vehicles", "trips" -> VEHICLE;
            case "branch" -> PARTY_BRANCH;
            case "members" -> PARTY_MEMBER;
            case "events" -> PARTY_EVENT;
            case "development" -> PARTY_DEVELOPMENT;
            case "briefs" -> PARTY_BRIEF;
            default -> throw ApiFault.hidden();
        };
    }

    /** 返回本项是否可管理；未设密或无任职时不能读取数据。 */
    boolean access(Actor actor) {
        if (!actor.setupRequired() && actor.actions().contains("PLATFORM." + name() + "_MANAGE")) return true;
        actor.require("PLATFORM." + name() + "_USE");
        return false;
    }

    /** 固定职责只允许在人员任职页分配，不可挪至通用角色。 */
    static boolean fixedRole(String code) {
        for (var area : values())
            if ((area + "_USE").equals(code) || (area + "_MANAGE").equals(code)) return true;
        return false;
    }

    /** 同一子项管理包含使用，拒绝提交两档造成撤权歧义。 */
    static void checkAssignments(List<Map<String,Object>> roles) {
        for (var area : values()) {
            boolean use = roles.stream().anyMatch(r -> (area + "_USE").equals(r.get("code")));
            boolean manage = roles.stream().anyMatch(r -> (area + "_MANAGE").equals(r.get("code")));
            if (use && manage) throw ApiFault.invalid("同一子项只能选择使用或管理其中一档");
        }
    }
}
