package com.company.platform;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/** 车辆单据和明细表复用同一组状态、时区与核对说明。 */
final class VehicleReport {
    /** 导出时间统一转换为北京时间。 */
    static final ZoneId BEIJING=ZoneId.of("Asia/Shanghai");
    static final DateTimeFormatter CLOCK=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /** 流程代码只用于系统内传递，纸质用车单使用节点中文名称。 */
    static final Map<String,String> STAGES=Map.ofEntries(
        Map.entry("DEPT","待部门审批"),Map.entry("ADMIN","待行政审批"),Map.entry("DISPATCH","待派车"),
        Map.entry("ASSIGN","待关联司机"),Map.entry("METER","待录入初始里程"),Map.entry("DEPART","待出车"),
        Map.entry("RETURN","已出车"),Map.entry("CHECK","待主管收车"),Map.entry("RETURNED","已收车"),
        Map.entry("REJECTED","已驳回"),Map.entry("CANCELLED","已取消"));
    static final Map<String,String> ACTIONS=Map.ofEntries(
        Map.entry("amend","更正行程"),Map.entry("apply","申请用车"),Map.entry("direct","直接派车"),Map.entry("approve","审批通过"),
        Map.entry("reject","驳回申请"),Map.entry("cancel","取消申请"),Map.entry("dispatch","安排派车"),
        Map.entry("assign","关联司机"),Map.entry("meter","登记初始里程"),Map.entry("depart","登记出车"),
        Map.entry("return","登记回厂"),Map.entry("check","确认收车"),Map.entry("void","撤销派车"));
    /** 偏差字段由固定项目及该单费用编号组成。 */
    static final Map<String,String> ISSUES=Map.of("parking","停放位置","vehicle","回厂车况",
        "time","出车及收车时间","meter","里程读数","fees","费用漏报");
    /** 业务时间转换，未办理的节点保持空白。 */
    static LocalDateTime time(Object value) {
        return value==null?null:LocalDateTime.ofInstant(Instant.parse(value.toString()),BEIJING);
    }

    /** 只接收 OfficeLists.tripDetails 构造的已授权明细。 */
    @SuppressWarnings("unchecked")
    static List<Map<String,Object>> details(Map<String,Object> row,String key) {
        return (List<Map<String,Object>>)row.getOrDefault(key,List.of());
    }

    /** 主管核对结果还原成可读名称，保留同类费用的具体金额。 */
    static String review(Map<String,Object> trip,List<Map<String,Object>> costs) {
        if(!(trip.get("differences") instanceof List<?> keys) || trip.get("checkedAt")==null) return "";
        if(keys.isEmpty()) return "相关信息核对无误";
        var items=new HashMap<>(ISSUES);
        for(var cost:costs) items.put(cost.get("id").toString(),cost.get("item")+" "+cost.get("amount")+" 元");
        return "信息偏差 · "+keys.stream().map(k->items.getOrDefault(k.toString(),"费用明细")).collect(Collectors.joining("、"));
    }

}
