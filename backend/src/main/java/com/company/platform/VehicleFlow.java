package com.company.platform;

import java.math.BigDecimal;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.stereotype.Service;
import static com.company.platform.OfficeService.*;

/** 用车办理。由 OfficeService 在会话锁和审计事务内调用，禁止从前端传入经办人或目标状态。 */
@Service
public class VehicleFlow {
    /** 用车、费用与站内消息在同一数据库提交。 */
    private final Sql db;
    private final VehicleNotices notices;

    /** 注入平台数据访问及行程通知服务。 */
    public VehicleFlow(Sql db,VehicleNotices notices) {
        this.db=db;
        this.notices=notices;
    }

    /** 账号已具备车辆入口权限。先固定岗位，再锁申请和车辆；任一人办结后其他同岗待办同步结束。 */
    void handle(UUID id,String action,Map<String,Object> body,UUID user) {
        // 行政更正可能同时影响两台车、费用与待办，独占岗位版本锁与办理、费用写入互斥。
        db.required("SELECT singleton FROM portal.vehicle_policy FOR "+(Set.of("remove","amend").contains(action)?"UPDATE":"SHARE"));
        if(action.isEmpty() || action.equals("direct")) {
            create(id,user,body,action.equals("direct"));
        } else {
            // 以单据版本阻止重复提交。用户无权办理时不接受指定下一节点。
            var row=db.required("SELECT * FROM portal.office_trip WHERE id=? AND removed_at IS NULL AND (? OR applicant_id=?) FOR UPDATE",
                    id,!action.equals("cancel"),user);
            checkVersion(row,body);
            String stage=(String)db.required("SELECT stage FROM portal.trip_stage WHERE id=?",id).get("stage");
            if(action.equals("amend") || action.equals("remove")) {
                requireDuty(user,"ADMIN");
                VehicleChanges.update(db,id,row,body,action.equals("remove"));
            } else if(action.equals("cancel")) {
                Inputs.only(body,"version");
                if(!"PENDING".equals(row.get("state"))) throw ApiFault.conflict("仅可取消尚未派出的申请");
                db.update("UPDATE portal.office_trip SET state='CANCELLED' WHERE id=?",id);
            } else if(action.equals("void")) {
                // 作废未出发的派单，避免错过计划时间后占车不放。在撤销原因内保留原车牌和司机。
                requireDuty(user,"SUPERVISOR");
                Inputs.only(body,"version","reason");
                if(!"DISPATCHED".equals(row.get("state")) || row.get("departed_at")!=null)
                    throw ApiFault.conflict("仅可撤销尚未出发的派单");
                notices.copy(id,"VOID","派车已撤销",false);
                db.update("""
                    UPDATE portal.office_trip t SET state='CANCELLED',vehicle_id=NULL,driver=NULL,
                      dispatch_note=left(v.plate||' · '||t.driver||' · 撤销原因 '||?,500)
                    FROM portal.office_vehicle v WHERE v.id=t.vehicle_id AND t.id=?
                    """,Inputs.text(body,"reason",420),id);
                inform(id,"VOID","车辆调度已撤销");
            } else {
                if(db.count("SELECT count(*) FROM portal.trip_handler WHERE id=? AND user_id=?",id,user)==0)
                    throw ApiFault.denied();
                if(action.equals("reject") && Set.of("DEPT","ADMIN","DISPATCH").contains(stage)) {
                    Inputs.only(body,"version","reason");
                    db.update("UPDATE portal.office_trip SET state='REJECTED',reason=? WHERE id=?",Inputs.text(body,"reason",500),id);
                    inform(id,"REJECTED","用车申请已驳回");
                } else switch(stage+":"+action) {
                    case "DEPT:approve","ADMIN:approve" -> {
                        Inputs.only(body,"version");
                        if(!instant(row,"ends_at").isAfter(OffsetDateTime.now())) throw ApiFault.conflict("申请已过期，请驳回后重新申请");
                        db.update(stage.equals("DEPT")?"UPDATE portal.office_trip SET dept_by=? WHERE id=?":
                            "UPDATE portal.office_trip SET admin_by=? WHERE id=?",user,id);
                    }
                    case "DISPATCH:dispatch" -> {
                        Inputs.only(body,"version","plate","driverId","destination","purpose","dispatchNote","initialKm");
                        dispatch(id,row,body,user);
                    }
                    case "ASSIGN:assign" -> {
                        Inputs.only(body,"version","driverId");
                        var driver=driver(body);
                        db.update("UPDATE portal.office_trip SET driver_id=?,driver=? WHERE id=?",driver.get("user_id"),driver.get("name"),id);
                    }
                    case "METER:meter" -> {
                        Inputs.only(body,"version","initialKm");
                        lockCar(row);
                        init(row.get("vehicle_id"),body,user);
                    }
                    case "DEPART:depart" -> depart(id,row,body);
                    case "RETURN:return" -> arrive(id,row,body,user);
                    case "CHECK:check" -> check(id,row,body,user);
                    default -> throw ApiFault.conflict("当前节点不支持此操作，请刷新用车单");
                }
            }
            db.update("UPDATE portal.office_trip SET version=version+1,changed_at=now() WHERE id=?",id);
        }
        // 节点改变后重新计算收件人，避免因岗位缺失出现无人办理的申请。
        if(db.count("""
            SELECT count(*) FROM portal.office_trip t WHERE id=? AND removed_at IS NULL AND state IN ('PENDING','DISPATCHED')
              AND NOT EXISTS(SELECT 1 FROM portal.trip_handler h WHERE h.id=t.id)
            """,id)>0) throw ApiFault.conflict("下一节点无人办理，请检查部门负责人、车辆访问权限及流程人员，申请人不能自审");
        db.update("INSERT INTO portal.trip_event(trip_id,version,actor_id,action) SELECT id,version,?,? FROM portal.office_trip WHERE id=?",
                user,action.isEmpty()?"apply":action,id);
        // 首次录表还会改变同车其他预约的下一步骤，一并推送对应司机。
        notices.refresh(body.containsKey("initialKm") || action.equals("remove") || action.equals("amend") ? null : id);
    }

    /** 台账信息变更后重建任务摘要。 */
    void refreshTasks() { notices.refresh(null); }

    /** 用车人只收本人申请的派车、驳回和收车结果。 */
    private void inform(UUID id,String kind,String title) {
        db.update("""
            INSERT INTO portal.trip_notice(trip_id,user_id,kind,content)
            SELECT id,applicant_id,?,?||' · '||destination FROM portal.office_trip WHERE id=? AND NOT direct
            ON CONFLICT DO NOTHING
            """,kind,title,id);
    }

    /** 车辆使用或管理可提交部门审批；只有行政经理和车辆主管可在新建时跳过审批。 */
    private void create(UUID id,UUID user,Map<String,Object> body,boolean direct) {
        if(direct) {
            requireDuty(user,"ADMIN","SUPERVISOR");
            Inputs.only(body,"destination","purpose","passengers","startsAt","endsAt","plate","driverId","dispatchNote","initialKm");
        } else Inputs.only(body,"destination","purpose","passengers","startsAt","endsAt");
        var period=period(body);
        if(!period.end().isAfter(OffsetDateTime.now())) throw ApiFault.invalid("预计归还时间须晚于当前时间");
        if(db.count("SELECT count(DISTINCT duty) FROM portal.vehicle_staff WHERE duty IN ('ADMIN','DRIVER') AND (? OR duty<>'ADMIN' OR user_id<>?)",direct,user)!=2)
            throw ApiFault.conflict("请先配置行政经理和司机，行政审批人不能是申请人");
        inserted(db.update("""
            INSERT INTO portal.office_trip(id,applicant_id,destination,purpose,passengers,starts_at,ends_at,rider,department,department_id,direct)
            SELECT ?,id,?,?,?,?,?,name,department,department_id,? FROM portal.vehicle_person WHERE id=? ON CONFLICT DO NOTHING
            """,id,Inputs.text(body,"destination",120),Inputs.text(body,"purpose",500),number(body,"passengers",1,99),
            period.start(),period.end(),direct,user));
        if(direct) dispatch(id,db.required("SELECT * FROM portal.office_trip WHERE id=?",id),body,user);
        else if(db.count("SELECT count(*) FROM portal.trip_handler WHERE id=?",id)==0)
            throw ApiFault.conflict("请先为申请部门设置有车辆使用或管理权限的在任负责人，申请人不能自审");
    }

    /** 指定岗位任一匹配即可；后台管理权限本身不产生直接派车权。 */
    private void requireDuty(UUID user,String... duties) {
        if(db.count("SELECT count(*) FROM portal.vehicle_staff WHERE user_id=? AND duty=ANY(?::text[])",user,"{"+String.join(",",duties)+"}")==0)
            throw ApiFault.denied();
    }

    /** 只接收有效司机账号，姓名由服务器生成历史快照。 */
    private Map<String,Object> driver(Map<String,Object> body) {
        var driver=db.one("SELECT name,user_id FROM portal.vehicle_staff WHERE user_id=? AND duty='DRIVER'",Inputs.uuid(body.get("driverId")));
        if(driver==null) throw ApiFault.invalid("请选择当前在任的司机");
        return driver;
    }

    /** 同车锁内检查计划时段、座位和逾期占用，相邻行程可首尾相接。 */
    private void dispatch(UUID id,Map<String,Object> row,Map<String,Object> body,UUID user) {
        var driver=driver(body);
        var car=db.one("SELECT id,state,seats,plate FROM portal.office_vehicle WHERE plate=? AND removed_at IS NULL FOR UPDATE",plate(body));
        if(car==null || !"ACTIVE".equals(car.get("state"))) throw ApiFault.conflict("请选择可调度的台账车辆");
        if((int)car.get("seats")<=(int)row.get("passengers")) throw ApiFault.conflict("车辆座位不足，请预留驾驶员座位");
        var start=instant(row,"starts_at");
        var end=instant(row,"ends_at");
        if(!end.isAfter(OffsetDateTime.now())) throw ApiFault.conflict("申请时段已结束，请驳回后重新申请");
        if(db.count("""
            SELECT count(*) FROM portal.office_trip WHERE removed_at IS NULL AND vehicle_id=? AND state='DISPATCHED'
            AND (ends_at<=now() OR (least(starts_at,departed_at)<? AND ends_at>?))
            """,car.get("id"),end,start)>0) throw ApiFault.conflict("该车在申请时段已有安排，请更换车辆");
        if(body.containsKey("initialKm")) init(car.get("id"),body,user);
        // 已锁住本车记录，按计划出发的北京时间取当天的下一号。撤销保留编号，事务回滚则不占号。
        String prefix="BLK27-"+car.get("plate").toString().replaceAll("[·.．•・]","")+"-"+start.atZoneSameInstant(ZoneId.of("Asia/Shanghai"))
            .toLocalDate().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE);
        // 不同台账可能仅有分隔点差异，按去点前缀再串行取号。
        db.required("SELECT 1 AS locked FROM pg_advisory_xact_lock(hashtextextended(?,27))",prefix);
        long serial=db.count("SELECT coalesce(max(dispatch_serial),0)+1 FROM portal.office_trip WHERE dispatch_prefix=?",prefix);
        db.update("""
            UPDATE portal.office_trip SET dispatch_prefix=?,dispatch_serial=?,state='DISPATCHED',vehicle_id=?,driver_id=?,driver=?,dispatched_by=?,
                destination=?,purpose=?,dispatch_note=? WHERE id=?
            """,prefix,serial,car.get("id"),driver.get("user_id"),driver.get("name"),user,Inputs.text(body,"destination",120),
            Inputs.text(body,"purpose",500),note(body,"dispatchNote"),id);
        notices.copy(id,"SENT","车辆已派出",false);
        inform(id,"PLANNED","用车已安排");
    }

    /** 首次读数仅允许主管在无收车历史时写一次。 */
    private void init(Object car,Map<String,Object> body,UUID user) {
        requireDuty(user,"SUPERVISOR");
        if(db.update("""
            UPDATE portal.office_vehicle v SET first_km=? WHERE v.id=? AND first_km IS NULL
            AND NOT EXISTS(SELECT 1 FROM portal.office_trip t WHERE t.removed_at IS NULL AND t.vehicle_id=v.id AND t.in_km IS NOT NULL)
            """,decimal(body.get("initialKm"),1,"首次公里数"),car)!=1)
            throw ApiFault.conflict("已有里程记录，请刷新车辆信息");
    }

    /** 所有实际里程变更先锁车再读取历史收车读数。 */
    private void lockCar(Map<String,Object> row) {
        db.required("SELECT id FROM portal.office_vehicle WHERE id=? FOR UPDATE",row.get("vehicle_id"));
    }

    /** 数据库时刻已标准化成带时区字符串。 */
    private static OffsetDateTime instant(Map<String,Object> row,String key) {
        return OffsetDateTime.parse((String)row.get(key));
    }

    /** 北京时间表单转换后的实际时间不得是将来值。 */
    private static OffsetDateTime actual(Map<String,Object> body) {
        try {
            var time=OffsetDateTime.parse(Inputs.text(body,"time",40));
            if(time.isAfter(OffsetDateTime.now()) || time.getYear()<1900) throw ApiFault.invalid("实际时间不能晚于当前时间");
            return time;
        } catch(java.time.format.DateTimeParseException e) { throw ApiFault.invalid("请填写实际时间"); }
    }

    /** 可选说明为空时不保存占位符，非空限制五百字。 */
    static String note(Map<String,Object> body,String key) {
        if(body.get(key)==null) return "";
        if(!(body.get(key) instanceof String value) || value.length()>500) throw ApiFault.invalid("说明最多 500 字");
        return value.strip();
    }

    /** 出车仅接收检查情况与时间，禁止司机提交公里数。前一趟须经主管确认。 */
    private void depart(UUID id,Map<String,Object> row,Map<String,Object> body) {
        Inputs.only(body,"version","time","carCheck","cleanCheck","checkNote");
        lockCar(row);
        var time=actual(body);
        var vehicle=row.get("vehicle_id");
        if(time.isBefore(instant(row,"starts_at").truncatedTo(ChronoUnit.MINUTES)) || !time.isBefore(instant(row,"ends_at")))
            throw ApiFault.invalid("出车时间应在计划用车时段内");
        if(db.count("""
            SELECT count(*) FROM portal.office_trip WHERE removed_at IS NULL AND vehicle_id=? AND id<>?
              AND ((state='DISPATCHED' AND (departed_at IS NOT NULL OR starts_at<=?))
                OR (state='RETURNED' AND returned_at>?))
            """,vehicle,id,time,time)>0) throw ApiFault.conflict("请核对前一趟的收车时间及未完成行程");
        var km=db.required("SELECT km FROM portal.vehicle_meter WHERE id=? AND km IS NOT NULL",vehicle).get("km");
        String car=Inputs.choice(body.get("carCheck"),"正常","已检修复核");
        String clean=Inputs.choice(body.get("cleanCheck"),"合格","已清洁复核");
        String note=note(body,"checkNote");
        if((!car.equals("正常") || !clean.equals("合格")) && note.isEmpty()) throw ApiFault.invalid("复核时请填写处理说明");
        db.update("UPDATE portal.office_trip SET departed_at=?,out_km=?,car_check=?,clean_check=?,check_note=? WHERE id=?",
                time,km,car,clean,note,id);
        notices.copy(id,"OUT","车辆已出车",false);
    }

    /** 同一批次写入停车位置、车况和单位为元的费用。任一行错误会回滚整次收车。 */
    private void arrive(UUID id,Map<String,Object> row,Map<String,Object> body,UUID user) {
        Inputs.only(body,"version","time","km","parking","returnCheck","costs");
        lockCar(row);
        var time=actual(body);
        var km=decimal(body.get("km"),1,"公里数");
        if(!time.isAfter(instant(row,"departed_at")) || km.compareTo((BigDecimal)row.get("out_km"))<0)
            throw ApiFault.invalid("收车时间须晚于出车时间，收车公里数不能小于出车公里数");
        // 在两次扫描之间发生的逾期也通知，使用相同去重键。
        if(time.isAfter(instant(row,"ends_at"))) notices.copy(id,"LATE","车辆逾期回厂",true);
        db.update("UPDATE portal.office_trip SET arrived_at=?,in_km=?,parking=?,return_check=? WHERE id=?",
                time,km,Inputs.text(body,"parking",160),Inputs.text(body,"returnCheck",500),id);
        var date=time.atZoneSameInstant(ZoneId.of("Asia/Shanghai")).toLocalDate();
        for(var cost:Inputs.objects(body.get("costs"),50)) {
            Inputs.only(cost,"item","amount","note");
            var item=Inputs.choice(cost.get("item"),OfficeExpenses.ITEMS);
            var amount=decimal(cost.get("amount"),2,"费用金额");
            if(amount.signum()==0 && !item.equals("保养")) throw ApiFault.invalid("费用须大于 0 元");
            db.update("""
                INSERT INTO portal.office_expense(id,occurred_on,category,item,amount,department,note,vehicle_id,trip_id,editor_id)
                VALUES(gen_random_uuid(),?,'车辆费用',?,?,?,?,?,?,?)
                """,date,item,amount,row.get("department"),note(cost,"note"),row.get("vehicle_id"),id,user);
        }
    }

    /** 只允许选择当前行程的车库字段与费用行，不能提交其他单据的费用编号。 */
    static List<String> differences(Map<String,Object> body,Set<String> chargeIds) {
        String review=Inputs.choice(body.get("review"),"OK","DIFFERENT");
        if(!(body.get("differences") instanceof List<?> fields)) throw ApiFault.invalid("请核对偏差项目");
        var selected=new LinkedHashSet<String>();
        for(Object item:fields) {
            if(!(item instanceof String key) || (!Set.of("parking","vehicle","time","meter","fees").contains(key) && !chargeIds.contains(key)))
                throw ApiFault.invalid("偏差项目不属于本次行程");
            selected.add(key);
        }
        if(review.equals("OK") && (!selected.isEmpty() || !note(body,"differenceNote").isEmpty()))
            throw ApiFault.invalid("无偏差时不能填写偏差记录");
        if(review.equals("DIFFERENT") && (selected.isEmpty() || note(body,"differenceNote").isEmpty()))
            throw ApiFault.invalid("请选择偏差项目并填写偏差说明");
        return List.copyOf(selected);
    }

    /** 主管复核后才释放车辆。回厂时间取司机实录，单独记录主管及复核时间。 */
    private void check(UUID id,Map<String,Object> row,Map<String,Object> body,UUID user) {
        Inputs.only(body,"version","review","differences","differenceNote");
        lockCar(row);
        Set<String> charges=new HashSet<>();
        for(var cost:db.rows("SELECT id FROM portal.office_expense WHERE trip_id=? AND removed_at IS NULL",id)) charges.add(cost.get("id").toString());
        var selected=differences(body,charges);
        db.update("""
            UPDATE portal.office_trip SET state='RETURNED',returned_at=arrived_at,checked_by=?,checked_at=now(),
                differences=?::text[],difference_note=? WHERE id=?
            """,user,"{"+String.join(",",selected)+"}",note(body,"differenceNote"),id);
        notices.copy(id,"BACK",selected.isEmpty()?"车辆已回厂 · 核对无误":"车辆已回厂 · 有信息偏差",false);
        inform(id,"FINISHED","用车已完成");
    }
}
