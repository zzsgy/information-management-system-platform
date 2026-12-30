package com.company.platform;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.util.*;

/** 行政党建表单选项。按使用场景分别鉴权，不授予人员管理和名册原文读取权限。 */
@RestController
@RequestMapping("/api/v1/office")
public class OfficeOptions {
    private final Sql db;
    /** 复用现有参数化查询。 */
    public OfficeOptions(Sql db) { this.db=db; }

    /** 管理者按姓名或工号搜索在职人员。支委候选只查正式党员，不返回联系方式和其他档案信息。 */
    @GetMapping("/candidates")
    public Object candidates(@RequestParam String scope,@RequestParam(defaultValue="") String keyword,
                             @RequestParam(defaultValue="1") int page,HttpServletRequest request) {
        Actor actor=OfficeWorkController.actor(request);
        OfficeArea area=switch(scope) {
            case "members" -> OfficeArea.PARTY_MEMBER;
            case "development" -> OfficeArea.PARTY_DEVELOPMENT;
            case "branch" -> OfficeArea.PARTY_BRANCH;
            case "driver" -> OfficeArea.VEHICLE;
            default -> throw ApiFault.hidden();
        };
        if (!area.access(actor)) throw ApiFault.denied();
        if (keyword.length()>80 || page<1 || page>100000) throw ApiFault.invalid("请检查搜索条件");
        boolean branch=area==OfficeArea.PARTY_BRANCH;
        var rows=db.rows("SELECT u.name,u.employee_no AS \"employeeNo\","+
                (branch?"m.id AS \"memberId\" FROM portal.party_member m JOIN iam.user_account u ON u.id=m.user_id AND m.stage='MEMBER' AND m.removed_at IS NULL":
                        "d.name AS department FROM iam.user_account u JOIN iam.department d ON u.department_id=d.id")+
                """
                 WHERE u.status='ACTIVE' AND NOT u.it_shared_account AND strpos(lower(u.name||' '||u.employee_no),lower(?))>0
                 ORDER BY u.employee_no LIMIT 11 OFFSET ?
                """,keyword.strip(),(page-1)*10);
        return ApiController.envelope("OK","读取成功",Sql.map("items",rows.stream().limit(10).toList(),"hasNext",rows.size()>10),
                ApiController.requestId(request));
    }

    /** 车辆使用者查看车况，行程摘要只对该单有权者可见。获权调度人员指定待派申请时核对时段和座位。 */
    @GetMapping("/fleet")
    public Object fleet(@RequestParam(required=false) UUID trip,HttpServletRequest request) {
        Actor actor=OfficeWorkController.actor(request);
        boolean manage=OfficeArea.VEHICLE.access(actor);
        // 无派车职责只可查看状态，不提供车表读数或他人的计划冲突信息。
        boolean dispatch=db.count("SELECT count(*) FROM portal.vehicle_staff WHERE user_id=? AND duty IN ('ADMIN','SUPERVISOR')",actor.userId())>0;
        if(trip!=null && db.count("SELECT count(*) FROM portal.trip_handler WHERE id=? AND stage='DISPATCH' AND user_id=?",trip,actor.userId())==0)
            throw ApiFault.denied();
        if(trip!=null) db.required("SELECT id FROM portal.office_trip WHERE id=? AND state='PENDING'",trip);
        var rows=db.rows("""
            SELECT v.plate,v.model,v.seats,CASE WHEN ? THEN m.km END AS "previousKm",
              visible.rider,visible.destination,visible.ends_at AS "endsAt",
              CASE WHEN v.state<>'ACTIVE' THEN v.state
                   WHEN busy.overdue THEN 'OVERDUE' WHEN busy.review THEN 'REVIEW' WHEN busy.driving THEN 'OUT'
                   WHEN busy.occupied THEN 'LATE_START' WHEN busy.reserved THEN 'BOOKED' ELSE 'ACTIVE' END AS status,
              CASE WHEN plan.id IS NULL THEN NULL WHEN v.state<>'ACTIVE' THEN '不可调度'
                   WHEN plan.ends_at<=now() THEN '申请已过期'
                   WHEN plan.passengers>=v.seats THEN '座位不足'
                   WHEN busy.overdue THEN '逾期未归' WHEN busy.conflict THEN '时段冲突' END AS reason
            FROM portal.office_vehicle v
            JOIN portal.vehicle_meter m ON m.id=v.id
            LEFT JOIN portal.office_trip plan ON plan.id=? AND plan.state='PENDING'
            LEFT JOIN LATERAL (
              SELECT bool_or(t.ends_at<now() AND t.departed_at IS NOT NULL AND t.arrived_at IS NULL) AS overdue,
                     bool_or(t.arrived_at IS NOT NULL) AS review,bool_or(t.departed_at IS NOT NULL) AS driving,
                     bool_or(t.starts_at<=now()) AS occupied,bool_or(t.starts_at>now()) AS reserved,
                     bool_or(t.ends_at<=now() OR (least(t.starts_at,t.departed_at)<plan.ends_at AND t.ends_at>plan.starts_at)) AS conflict
              FROM portal.office_trip t WHERE t.vehicle_id=v.id AND t.removed_at IS NULL AND t.state='DISPATCHED'
            ) busy ON true
            -- 先确定这辆车实际展示的行程，再核权。不能用可见的下一笔预约替代不可见的当前行程。
            CROSS JOIN (SELECT ?::uuid AS viewer,?::boolean AS manager) q
            LEFT JOIN LATERAL (
              SELECT coalesce(t.rider,u.name) AS rider,t.destination,t.ends_at
              FROM (SELECT * FROM portal.office_trip
                    WHERE vehicle_id=v.id AND removed_at IS NULL AND state='DISPATCHED'
                    ORDER BY (departed_at IS NOT NULL) DESC,starts_at,id LIMIT 1) t
              JOIN iam.user_account u ON u.id=t.applicant_id
            """+OfficeLists.TRIP_VISIBILITY+") visible ON true WHERE v.removed_at IS NULL ORDER BY v.plate",dispatch,trip,actor.userId(),manage);
        return ApiController.envelope("OK","读取成功",rows,ApiController.requestId(request));
    }
}
