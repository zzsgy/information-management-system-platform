package com.company.platform;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import java.time.*;
import java.util.function.Consumer;

/** 行政与党建台账按账号先限制可见行，再统计、分页和读取关联记录。 */
@Service
public class OfficeLists {
    /** 固定页长限制单次读取的正文和签到名单数量。 */
    private static final int SIZE = 12;
    /** 参数化查询，不拼接客户端提供的列名、排序或筛选表达式。 */
    private final Sql db;

    /** 注入平台数据访问。 */
    public OfficeLists(Sql db) { this.db = db; }

    /** 车队卡片、用车列表及导出共用行权限。费用和回厂详情还需通过 detail 判定。 */
    static final String TRIP_VISIBILITY = """
                    CROSS JOIN LATERAL (
                        SELECT h.id IS NOT NULL AS handler, q.manager OR t.driver_id=q.viewer OR
                           EXISTS(SELECT 1 FROM portal.vehicle_staff a WHERE a.user_id=q.viewer
                                  AND a.duty IN ('ADMIN','SUPERVISOR')) AS detail
                        FROM (SELECT 1) x LEFT JOIN portal.trip_handler h ON h.id=t.id AND h.user_id=q.viewer
                    ) access
                    WHERE t.removed_at IS NULL AND (access.detail OR access.handler OR t.applicant_id=q.viewer OR t.dept_by=q.viewer
                       OR t.admin_by=q.viewer OR t.dispatched_by=q.viewer)
                    """;

    /** 每项固定对外字段、数据范围、排序和筛选值。范围与总数使用同一快照。 */
    private record Listing(String columns, String source, String order, Set<String> filters) {}

    /** 当前状态由数据库时间决定，取消和归档优先。签到名单只查询给本项管理者。 */
    private static final String EVENTS = """
            e.id,e.version,e.title,e.kind,e.location,e.starts_at,e.ends_at,e.agenda,e.minutes,
            CASE WHEN e.cancelled THEN 'CANCELLED' WHEN e.minutes IS NOT NULL THEN 'FILED'
                 WHEN now()<e.starts_at THEN 'UPCOMING' WHEN now()<e.ends_at THEN 'OPEN' ELSE 'ENDED' END AS state,
            EXISTS (SELECT 1 FROM portal.party_attendance a WHERE a.event_id=e.id AND a.user_id=q.viewer) AS signed
            """;

    /** 路径命中固定台账，用户输入只作为绑定参数。关键字按字面包含匹配，百分号不会扩大范围。 */
    private static Listing listing(String section, boolean manage) {
        return switch (section) {
            case "vehicles" -> new Listing("v.id,v.plate,v.model,v.seats,v.state,v.version,v.insurance_from,v.insurance_to,v.next_service", """
                    portal.office_vehicle v
                    WHERE v.removed_at IS NULL AND (q.category='' OR q.category=v.state)
                      AND strpos(lower(concat_ws(' ',v.plate,v.model)),q.kw)>0
                    """, "v.created_at DESC,v.id", Set.of("ACTIVE","SERVICE","INACTIVE"));
            case "trips" -> new Listing("""
                    t.id,u.name AS applicant,t.applicant_id=q.viewer AS mine,t.destination,t.purpose,t.passengers,
                    t.starts_at,t.ends_at,t.state,v.plate,t.driver,t.reason,t.returned_at,t.version,
                    t.rider,t.department,t.departed_at,t.out_km,t.in_km,t.distance,t.car_check,t.clean_check,t.check_note,
                    t.dispatch_prefix || '-' || lpad(t.dispatch_serial::text,greatest(2,length(t.dispatch_serial::text)),'0') AS dispatch_no,
                    s.stage,t.direct,t.dispatch_note,t.arrived_at,t.checked_at,access.handler,
                    t.departed_at IS NOT NULL AND t.arrived_at IS NULL AND t.state='DISPATCHED' AND t.ends_at<now() AS overdue,
                    CASE WHEN s.stage='DEPART' THEN meter.km END AS previous_km,
                    CASE WHEN access.detail THEN t.parking END AS parking,
                    CASE WHEN access.detail THEN t.return_check END AS return_check,
                    CASE WHEN access.detail THEN t.differences END AS differences,
                    CASE WHEN access.detail THEN t.difference_note END AS difference_note,
                    access.detail
                    """, """
                    portal.office_trip t JOIN iam.user_account u ON u.id=t.applicant_id
                    JOIN portal.trip_stage s ON s.id=t.id
                    LEFT JOIN portal.office_vehicle v ON v.id=t.vehicle_id
                    LEFT JOIN portal.vehicle_meter meter ON meter.id=v.id
                    """+TRIP_VISIBILITY+"""
                      AND (q.category='' OR q.category=s.stage OR q.category=t.state OR
                        (q.category='TODO' AND access.handler) OR (q.category='TRAVEL' AND t.vehicle_id IS NOT NULL))
                      AND (t.id::text=q.kw OR strpos(lower(concat_ws(' ',t.destination,t.purpose,v.plate,t.rider,t.department,t.driver)),q.kw)>0)
                    """, "t.changed_at DESC,t.id", Set.of("TODO","DEPT","ADMIN","DISPATCH","ASSIGN","METER","DEPART","RETURN","CHECK",
                    "PENDING","DISPATCHED","RETURNED","REJECTED","CANCELLED","TRAVEL"));
            case "events" -> new Listing(EVENTS + (manage ? """
                    ,ARRAY(SELECT u.name FROM portal.party_attendance a JOIN iam.user_account u ON u.id=a.user_id
                            WHERE a.event_id=e.id ORDER BY a.signed_at,u.id) AS attendees
                    """ : ""), """
                    portal.party_event e
                    WHERE (q.category='' OR q.category=e.kind)
                      AND strpos(lower(concat_ws(' ',e.title,e.location)),q.kw)>0
                    """, "e.created_at DESC,e.id", Set.of("ASSEMBLY","COMMITTEE","GROUP","CLASS","THEME","REVIEW"));
            case "members" -> new Listing("p.id,u.employee_no,u.name,p.stage,p.fields::text AS fields,p.details_version", """
                    portal.party_member p JOIN iam.user_account u ON u.id=p.user_id
                    WHERE p.removed_at IS NULL AND (q.manager OR p.user_id=q.viewer) AND (q.category='' OR q.category=p.stage)
                      AND strpos(lower(concat_ws(' ',u.employee_no,u.name,p.fields->>'所在支部')),q.kw)>0
                    """, "p.updated_at DESC,p.id", Set.of("PROBATION","MEMBER"));
            case "development" -> new Listing("p.id,u.employee_no,u.name,r.stage,r.recorded_on,p.version,p.fields::text AS fields,p.details_version", """
                    portal.party_profile p JOIN iam.user_account u ON u.id=p.user_id
                    JOIN portal.party_record r ON r.profile_id=p.id AND r.version=p.version
                    WHERE (q.manager OR p.user_id=q.viewer) AND (q.category='' OR q.category=r.stage)
                      AND p.removed_at IS NULL AND p.member_id IS NULL
                      AND strpos(lower(concat_ws(' ',u.employee_no,u.name,p.fields->>'所在支部')),q.kw)>0
                    """, "p.updated_at DESC,p.id", Set.of("APPLICANT","ACTIVIST","CANDIDATE"));
            case "briefs" -> new Listing("""
                    b.id,b.title,b.kind,b.content,u.name AS editor,b.state,b.updated_at,b.version,
                    (SELECT count(*) FROM portal.party_page pg WHERE pg.brief_id=b.id AND slot='attachment') AS pages,
                    (SELECT count(*) FROM portal.party_page pg WHERE pg.brief_id=b.id AND slot='stamp') AS stamps,
                    ARRAY(SELECT text_offset FROM portal.party_page pg WHERE pg.brief_id=b.id AND slot='inline' ORDER BY page_no) AS offsets
                    """, """
                    portal.party_brief b JOIN iam.user_account u ON u.id=b.editor_id
                    WHERE (q.manager OR b.state='PUBLISHED') AND (q.category='' OR q.category=b.state OR q.category=b.kind)
                      AND strpos(lower(concat_ws(' ',b.title,b.content)),q.kw)>0
                    """, "b.updated_at DESC,b.id", Set.of("DRAFT","PUBLISHED","WITHDRAWN","BRIEF","NOTICE","SUPERIOR","BRANCH"));
            default -> throw ApiFault.hidden();
        };
    }

    /** 仅持有本项权限的账号可读取。页码从 1 起，超长关键字和跨业务筛选值不接受。 */
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> read(Actor actor, String section, Map<String,String> params) {
        boolean manage = OfficeArea.of(section).access(actor);
        Listing list = listing(section, manage);
        Inputs.only(params,"page","keyword","filter","category");
        int page = Inputs.integer(params.get("page"),1,1,1_000_000);
        String word = params.getOrDefault("keyword","").strip();
        String filter = params.getOrDefault("filter","");
        String category=params.getOrDefault("category","");
        if (!category.isEmpty()) {
            if (section.equals("events")) filter=category;
            else if (!section.equals("briefs") || !Set.of("SUPERIOR","BRANCH","NOTICE","BRIEF").contains(category))
                throw ApiFault.invalid("分类无效");
        }
        if (word.length()>80 || !filter.isEmpty() && !list.filters.contains(filter))
            throw ApiFault.invalid("请检查关键字长度或筛选值");
        // 统计与明细共享完整的数据范围和筛选条件，越权数据不参与计数。
        String from = " FROM (SELECT ?::uuid viewer, ?::boolean manager, lower(?::text) kw, ?::text category, ?::text kind) q CROSS JOIN " + list.source
                + (section.equals("briefs") ? " AND (q.kind='' OR b.kind=q.kind)" : "");
        long total = db.count("SELECT count(*)"+from, actor.userId(),manage,word,filter,category);
        var rows = db.rows("SELECT "+list.columns+from+" ORDER BY "+list.order+" LIMIT ? OFFSET ?",
                actor.userId(),manage,word,filter,category,SIZE,(page-1)*SIZE);
        // 每个 SELECT 显式列出允许对外提供的字段，再转换为网页驼峰命名。
        var items = rows.stream().map(row -> Sql.view(row,String.join(",",row.keySet()))).toList();
        if (!items.isEmpty() && (section.equals("development") || section.equals("members")))
            history(items,actor,section.equals("members"));
        if (section.equals("trips") && !items.isEmpty()) tripDetails(items);
        if (section.equals("vehicles") && !items.isEmpty()) maintenance(items,manage || VehiclePeople.supervisor(db,actor.userId()));
        var result = Sql.map("items",items,"page",page,"pageSize",SIZE,"total",total,"hasNext",page*SIZE<total);
        if (section.equals("development") || section.equals("members")) {
            // 名册始终先脱敏，完整字段仅由管理编辑接口按单人返回。
            for (var item : items) item.put("fields",PartyRoster.fields(item,true));
            result.put("columns",PartyRoster.COLUMNS);
        }
        return result;
    }

    /** 用车人员可查看保养日期和里程，费用备注仅向车辆管理者、主管展示，不下发金额或经办人。 */
    private void maintenance(List<Map<String,Object>> items,boolean detail) {
        Map<Object,List<Map<String,Object>>> history=new LinkedHashMap<>();
        for(var item:items) {
            var records=new ArrayList<Map<String,Object>>();
            history.put(item.get("id"),records);
            item.put("services",records);
        }
        String slots=String.join(",",Collections.nCopies(history.size(),"?"));
        var args=new ArrayList<Object>();
        args.add(detail);
        args.addAll(history.keySet());
        for(var row:db.rows("""
                SELECT vehicle_id,id,occurred_on,odometer,next_service,CASE WHEN ? THEN note END AS note
                FROM portal.office_expense WHERE removed_at IS NULL AND item='保养' AND vehicle_id IN (
                """+slots+") ORDER BY occurred_on DESC,updated_at DESC,id DESC",args.toArray()))
            history.get(row.get("vehicle_id")).add(Sql.view(row,"id,occurred_on,odometer,next_service,note"));
    }

    /** 导出沿用列表行权限及明细裁剪。调用方持有只读一致快照，按单号或北京自然日范围分段读取，不限于网页当前页。 */
    void exportTrips(Actor actor,UUID id,LocalDate from,LocalDate to,Consumer<Map<String,Object>> output) {
        boolean manage=OfficeArea.VEHICLE.access(actor);
        Listing list=listing("trips",manage);
        // 按单号导出不可见的记录时统一返回 404。范围含结束当天，避免遗漏最后一秒的小数部分。
        var args=new ArrayList<Object>(List.of(actor.userId(),manage));
        String sql="SELECT "+list.columns+" FROM (SELECT ?::uuid viewer, ?::boolean manager,''::text kw,''::text category) q CROSS JOIN "+list.source;
        if(id!=null) {
            sql+=" AND t.id=?";
            args.add(id);
        } else {
            var zone=ZoneId.of("Asia/Shanghai");
            sql+=" AND t.starts_at>=? AND t.starts_at<?";
            args.add(from.atStartOfDay(zone).toOffsetDateTime());
            args.add(to.plusDays(1).atStartOfDay(zone).toOffsetDateTime());
        }
        // 起始时刻可重复，游标必须同时包含单号。每组一起读取办理轨迹和费用，避免逐单往返。
        final int batchSize=256;
        Map<String,Object> last=null;
        while(true) {
            var values=new ArrayList<>(args);
            String cursor="";
            if(last!=null) {
                cursor=" AND (t.starts_at,t.id)>(?,?)";
                values.add(OffsetDateTime.parse(last.get("startsAt").toString()));
                values.add(last.get("id"));
            }
            var rows=db.rows(sql+cursor+" ORDER BY t.starts_at,t.id LIMIT "+batchSize,values.toArray());
            if(rows.isEmpty()) {
                if(id!=null) throw ApiFault.hidden();
                return;
            }
            var items=rows.stream().map(row->Sql.view(row,String.join(",",row.keySet()))).toList();
            tripDetails(items);
            items.forEach(output);
            if(items.size()<batchSize) return;
            last=items.getLast();
        }
    }

    /** 仅授权过的本页申请查询办理轨迹。司机、主管、行政经理及台账管理者可看逐笔随车费用。 */
    private void tripDetails(List<Map<String,Object>> items) {
        Map<Object,List<Map<String,Object>>> costs=new HashMap<>(),history=new HashMap<>();
        for(var item:items) {
            Object id=item.get("id");
            if(Boolean.TRUE.equals(item.remove("detail"))) {
                costs.put(id,new ArrayList<>());
                item.put("costs",costs.get(id));
            }
            history.put(id,new ArrayList<>());
            item.put("events",history.get(id));
        }
        String events=String.join(",",Collections.nCopies(history.size(),"?"));
        for(var row:db.rows("SELECT e.trip_id,e.action,u.name,e.created_at FROM portal.trip_event e JOIN iam.user_account u ON u.id=e.actor_id "+
                "WHERE trip_id IN ("+events+") ORDER BY e.version",history.keySet().toArray()))
            history.get(row.get("trip_id")).add(Sql.view(row,"action,name,created_at"));
        if(costs.isEmpty()) return;
        String slots=String.join(",",Collections.nCopies(costs.size(),"?"));
        for(var row:db.rows("SELECT trip_id,id,item,amount,note,occurred_on,department FROM portal.office_expense "+
                "WHERE removed_at IS NULL AND trip_id IN ("+slots+") ORDER BY updated_at,id",costs.keySet().toArray()))
            costs.get(row.get("trip_id")).add(Sql.view(row,"id,item,amount,note,occurred_on,department"));
    }

    /** 仅按本页已授权档案编号批量读取历程，不接受外部传入任意人员编号。 */
    private void history(List<Map<String,Object>> items,Actor actor,boolean transferred) {
        // 转入后不能因拥有支部名册权限而扩大培养记录可见范围。
        boolean all=actor.actions().contains("PLATFORM.PARTY_DEVELOPMENT_MANAGE");
        if(transferred && !all && !actor.actions().contains("PLATFORM.PARTY_DEVELOPMENT_USE")) return;
        Map<Object,List<Map<String,Object>>> records = new HashMap<>();
        for (var item : items) {
            var history = new ArrayList<Map<String,Object>>();
            records.put(item.get("id"),history);
            item.put("history",history);
        }
        String slots = String.join(",",Collections.nCopies(records.size(),"?"));
        var arguments=new ArrayList<>(records.keySet());
        String key=transferred?"m.id":"r.profile_id";
        String join=transferred?" JOIN portal.party_profile p ON p.id=r.profile_id JOIN portal.party_member m ON m.id=p.member_id ":" ";
        String restriction="";
        if(transferred && !all){
            restriction=" AND m.user_id=?";
            arguments.add(actor.userId());
        }
        var rows=db.rows("SELECT "+key+" AS profile_id,r.recorded_on,r.stage,r.note,u.name AS recorder "+
                "FROM portal.party_record r JOIN iam.user_account u ON u.id=r.recorder_id"+join+
                "WHERE "+key+" IN ("+slots+")"+restriction+" ORDER BY r.profile_id,r.version",arguments.toArray());
        for (var row : rows)
            records.get(row.get("profile_id")).add(Sql.view(row,"stage,recorded_on,note,recorder"));
    }
}
