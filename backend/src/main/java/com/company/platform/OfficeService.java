package com.company.platform;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.*;

/** 行政与党建写事务。所有经办身份来自有效会话；业务、版本和成功审计共同提交或回滚。 */
@Service
public class OfficeService {
    /** 允许建档时如实选择已有阶段，之后在当前阶段记录或逐级推进。 */
    static final List<String> STAGES = List.of("APPLICANT","ACTIVIST","CANDIDATE","PROBATION","MEMBER");
    /** 台账、会话代次锁和平台审计。 */
    private final Sql db;
    private final IdentityService identity;
    private final Audit audit;
    /** 用车单由节点服务核验实际经办人。 */
    private final VehicleFlow trips;

    /** 注入与平台共用的数据访问、身份和审计组件。 */
    public OfficeService(Sql db, IdentityService identity, Audit audit, VehicleFlow trips) {
        this.db = db;
        this.identity = identity;
        this.audit = audit;
        this.trips = trips;
    }

    /** 行程由节点服务单独授权，车辆主管可单独维护档案，其他写入除本人签到外要求管理权。请求编号只用于审计追踪。 */
    @Transactional
    public void write(Actor actor, String section, UUID id, String action, Map<String,Object> body, UUID request) {
        boolean manage = OfficeArea.of(section).access(actor);
        boolean personal = section.equals("trips") || section.equals("vehicles")
                || section.equals("events") && action.equals("attend");
        if (!personal && !manage) throw ApiFault.denied();
        identity.lockActor(actor);
        UUID user = actor.userId();
        switch (section) {
            case "vehicles" -> vehicle(id,action,body,user,manage);
            case "trips" -> trips.handle(id,action,body,user);
            case "events" -> event(id,action,body,user);
            case "development" -> development(id,action,body,user,"{}");
            case "briefs" -> brief(id,action,body,user);
            default -> throw ApiFault.hidden();
        }
        // 不把用车事由、签到名单或培养记录正文写入审计。
        String operation = action.isEmpty() ? (body.containsKey("version") ? "EDIT" : "CREATE") : action;
        String type = "OFFICE_" + section.toUpperCase(Locale.ROOT);
        audit.event(user,"PLATFORM",type,id,type+"_"+operation.toUpperCase(Locale.ROOT),"SUCCEEDED",request);
    }

    /** 必填整数拒绝缺省值及超出业务上限的值。 */
    static int number(Map<String,Object> body, String key, int min, int max) {
        if (body.get(key)==null) throw ApiFault.invalid("请填写完整的数字或版本信息");
        return Inputs.integer(body.get(key),0,min,max);
    }

    /** 更新必须对应用户上次看到的版本，冲突后需重新加载。 */
    static void checkVersion(Map<String,Object> row, Map<String,Object> body) {
        if (!row.get("version").equals(number(body,"version",1,Integer.MAX_VALUE)))
            throw ApiFault.conflict("记录已更新，请刷新后再操作");
    }

    /** 时段含时区，结束时间不占用，允许首尾相接的两次安排。 */
    record Period(OffsetDateTime start, OffsetDateTime end) {}

    /** 按绝对时间比较，拒绝无时区、反向或超出正常日历范围的时间。 */
    static Period period(Map<String,Object> body) {
        try {
            var start = OffsetDateTime.parse(Inputs.text(body,"startsAt",40));
            var end = OffsetDateTime.parse(Inputs.text(body,"endsAt",40));
            if (!end.isAfter(start) || start.getYear()<1 || end.getYear()>9999)
                throw ApiFault.invalid("请检查开始和结束时间，结束时间须晚于开始时间");
            return new Period(start,end);
        } catch (DateTimeParseException invalid) {
            throw ApiFault.invalid("请填写完整的开始和结束时间");
        }
    }

    /** 创建采用唯一业务编号，避免网络重试产生第二条业务数据。 */
    static void inserted(int affected) {
        if (affected!=1) throw ApiFault.conflict("记录已存在，请刷新后核对");
    }

    /** 统一大小写，拒绝内嵌空格以免同一车辆重复登记。 */
    static String plate(Map<String,Object> body) {
        String value = Inputs.text(body,"plate",16).toUpperCase(Locale.ROOT);
        if (value.length()>16 || value.chars().anyMatch(Character::isWhitespace))
            throw ApiFault.invalid("车牌不能包含空格或超出 16 位");
        return value;
    }

    /** 行政经理可维护与移除车辆。主管可独立维护保险和保养日期，不能通过档案入口变更基础信息。 */
    private void vehicle(UUID id,String action,Map<String,Object> body,UUID user,boolean manage) {
        db.required("SELECT singleton FROM portal.vehicle_policy FOR SHARE");
        boolean admin=VehiclePeople.admin(db,user);
        if(action.equals("remove")) {
            if(!admin) throw ApiFault.denied();
            Inputs.only(body,"version");
            checkVersion(db.required("SELECT version FROM portal.office_vehicle WHERE id=? AND removed_at IS NULL FOR UPDATE",id),body);
            if(db.count("SELECT count(*) FROM portal.office_trip WHERE vehicle_id=? AND removed_at IS NULL AND state='DISPATCHED'",id)>0)
                throw ApiFault.conflict("请先处理该车未完成的行程");
            db.update("UPDATE portal.office_vehicle SET removed_at=now(),version=version+1 WHERE id=?",id);
            return;
        }
        boolean careOnly=action.equals("care");
        if(!careOnly && !manage && !admin) throw ApiFault.denied();
        if(!careOnly && !action.isEmpty()) throw ApiFault.hidden();
        if(careOnly) Inputs.only(body,"version","insuranceFrom","insuranceTo","nextService");
        else Inputs.only(body,"plate","model","seats","state","version","insuranceFrom","insuranceTo","nextService");
        boolean dates=careOnly || body.containsKey("insuranceFrom") || body.containsKey("insuranceTo") || body.containsKey("nextService");
        if(dates) {
            if(!VehiclePeople.supervisor(db,user)) throw ApiFault.denied();
        }
        if(!careOnly) saveVehicle(id,body,admin);
        else checkVersion(db.required("SELECT version FROM portal.office_vehicle WHERE id=? AND removed_at IS NULL FOR UPDATE",id),body);
        if(!dates) return;
        // 车型修改和档案维护共用一个版本，单独维护才需要再递增。日期组显式提交，空值表示清除。
        if(!body.keySet().containsAll(Set.of("insuranceFrom","insuranceTo","nextService")))
            throw ApiFault.invalid("请一并提交车辆保险和下次保养日期");
        var start=OfficeExpenses.day(body.get("insuranceFrom"));
        var end=OfficeExpenses.day(body.get("insuranceTo"));
        var next=OfficeExpenses.day(body.get("nextService"));
        if((start==null)!=(end==null) || start!=null && start.isAfter(end))
            throw ApiFault.invalid("保险起止日期须成对填写，结束日期不能早于开始日期");
        db.update("UPDATE portal.office_vehicle SET insurance_from=?,insurance_to=?,next_service=?,version=version+? WHERE id=?",
            start,end,next,careOnly?1:0,id);
    }

    /** 锁车后检查未归还用车单，避免与派车并发破坏座位和可用状态。 */
    private void saveVehicle(UUID id, Map<String,Object> body,boolean admin) {
        String plate = plate(body), model = Inputs.text(body,"model",60);
        String state = Inputs.choice(body.get("state"),"ACTIVE","SERVICE","INACTIVE");
        int seats = number(body,"seats",2,100);
        if (!body.containsKey("version")) {
            if (db.update("""
                    INSERT INTO portal.office_vehicle(id,plate,model,seats,state)
                    VALUES(?,?,?,?,?) ON CONFLICT DO NOTHING
                    """,id,plate,model,seats,state)==0) throw ApiFault.conflict("车辆已登记，请核对车牌");
            return;
        }
        var car = db.required("SELECT version,plate FROM portal.office_vehicle WHERE id=? AND removed_at IS NULL FOR UPDATE",id);
        checkVersion(car,body);
        if (!admin && !plate.equals(car.get("plate"))) throw ApiFault.invalid("已登记车辆不可修改车牌");
        if (db.count("""
                SELECT count(*) FROM portal.office_trip
                WHERE vehicle_id=? AND removed_at IS NULL AND state='DISPATCHED' AND (?<>'ACTIVE' OR passengers>=?)
                """,id,state,seats)>0) throw ApiFault.conflict("已有派车安排，不能停用或调减至不足的座位数");
        if(!plate.equals(car.get("plate"))){
            if(db.count("SELECT count(*) FROM portal.office_vehicle WHERE plate=? AND removed_at IS NULL",plate)>0)
                throw ApiFault.conflict("车牌已登记");
            db.update("UPDATE portal.trip_notice SET retired_at=now() WHERE is_task AND retired_at IS NULL AND trip_id IN (SELECT id FROM portal.office_trip WHERE vehicle_id=?)",id);
        }
        db.update("UPDATE portal.office_vehicle SET plate=?,model=?,seats=?,state=?,version=version+1 WHERE id=?",
                plate,model,seats,state,id);
        if(!plate.equals(car.get("plate"))) trips.refreshTasks();
    }

    /** 里程表最多一位小数，费用最多两位。拒绝负数及隐式舍入。 */
    static BigDecimal decimal(Object input,int scale,String label) {
        String value=Objects.toString(input,"");
        if (!value.matches("[0-9]{1,"+(scale==1?9:10)+"}(\\.[0-9]{1,"+scale+"})?"))
            throw ApiFault.invalid("请核对"+label+"，最多保留"+scale+"位小数");
        return new BigDecimal(value);
    }

    /** 活动由管理者安排、取消和归档。签到只取当前账号和数据库实时时钟。 */
    private void event(UUID id, String action, Map<String,Object> body, UUID user) {
        if (action.isEmpty()) {
            Inputs.only(body,"title","kind","location","agenda","startsAt","endsAt");
            var time = period(body);
            inserted(db.update("""
                    INSERT INTO portal.party_event(id,title,kind,location,agenda,starts_at,ends_at)
                    VALUES(?,?,?,?,?,?,?) ON CONFLICT DO NOTHING
                    """,id,Inputs.text(body,"title",120),Inputs.choice(body.get("kind"),"ASSEMBLY","COMMITTEE","GROUP","CLASS","THEME","REVIEW"),
                    Inputs.text(body,"location",120),Inputs.text(body,"agenda",3000),time.start,time.end));
            return;
        }
        // 活动行锁让签到与取消、纪要互斥；签到不更新活动版本，不导致其他人的签到失效。
        var row = db.required("SELECT version FROM portal.party_event WHERE id=? FOR UPDATE",id);
        if (action.equals("attend")) {
            Inputs.only(body);
            if (db.count("""
                    SELECT count(*) FROM portal.party_event WHERE id=? AND NOT cancelled AND minutes IS NULL
                    AND starts_at<=clock_timestamp() AND ends_at>clock_timestamp()
                    """,id)==0) throw ApiFault.conflict("活动当前不在签到时段");
            db.update("INSERT INTO portal.party_attendance(event_id,user_id) VALUES(?,?) ON CONFLICT DO NOTHING",id,user);
            return;
        }
        checkVersion(row,body);
        if (action.equals("cancel")) {
            Inputs.only(body,"version");
            if (db.update("""
                    UPDATE portal.party_event SET cancelled=true,version=version+1
                    WHERE id=? AND NOT cancelled AND starts_at>clock_timestamp()
                    """,id)==0) throw ApiFault.conflict("仅未开始的活动可取消");
        } else if (action.equals("minutes")) {
            Inputs.only(body,"version","minutes");
            if (db.update("""
                    UPDATE portal.party_event SET minutes=?,version=version+1
                    WHERE id=? AND NOT cancelled AND minutes IS NULL AND ends_at<=clock_timestamp()
                    """,Inputs.text(body,"minutes",10000),id)==0) throw ApiFault.conflict("仅已结束且未归档的活动可登记纪要");
        } else throw ApiFault.hidden();
    }

    /** 仅允许管理者为有效具名员工建档，或在锁定档案后追加一条记录。 */
    void development(UUID id, String action, Map<String,Object> body, UUID user,String initialFields) {
        boolean create = action.isEmpty();
        if (!create && !action.equals("records")) throw ApiFault.hidden();
        Inputs.only(body,create ? "employeeNo" : "version","stage","recordedOn","note");
        String stage = Inputs.text(body,"stage",20);
        String note = Inputs.text(body,"note",3000);
        if ("MEMBER".equals(stage)) throw ApiFault.conflict("正式党员请在支部党员名册中维护");
        if (!STAGES.contains(stage)) throw ApiFault.invalid("请选择有效的发展阶段");
        LocalDate date;
        try {
            date = LocalDate.parse(Inputs.text(body,"recordedOn",10));
            if (date.getYear()<1) throw ApiFault.invalid("记录日期无效");
        } catch (DateTimeParseException invalid) {
            throw ApiFault.invalid("请填写正确的记录日期");
        }
        int version = 1;
        if (create) {
            var person = db.one("""
                    SELECT id FROM iam.user_account WHERE employee_no=? AND status='ACTIVE' AND NOT it_shared_account FOR UPDATE
                    """,Inputs.text(body,"employeeNo",64));
            if (person==null) throw ApiFault.invalid("请核对在职员工的完整工号");
            if(db.count("SELECT count(*) FROM portal.party_member WHERE user_id=? AND removed_at IS NULL",person.get("id"))>0)
                throw ApiFault.conflict("该员工已在支部名册中");
            if (db.update("INSERT INTO portal.party_profile(id,user_id,fields) VALUES(?,?,?::jsonb) ON CONFLICT DO NOTHING",
                    id,person.get("id"),initialFields)==0) throw ApiFault.conflict("该员工已有发展档案，请在原档案中追加记录");
        } else {
            var profile = db.required("SELECT version,member_id FROM portal.party_profile WHERE id=? AND removed_at IS NULL FOR UPDATE",id);
            if(profile.get("member_id")!=null)
                throw ApiFault.conflict("已转入支部党员名册，请刷新列表");
            checkVersion(profile,body);
            version = (int)profile.get("version") + 1;
            var last = db.required("SELECT stage,recorded_on FROM portal.party_record WHERE profile_id=? AND version=?",
                    id,version-1);
            int step = STAGES.indexOf(stage) - STAGES.indexOf(last.get("stage"));
            if (step<0 || step>1) throw ApiFault.conflict("只能在当前阶段记录或推进至下一阶段");
            if (date.isBefore(LocalDate.parse((String)last.get("recorded_on"))))
                throw ApiFault.conflict("记录日期不能早于上一次记录");
            db.update("UPDATE portal.party_profile SET version=?,updated_at=now() WHERE id=?",version,id);
        }
        // 历程不可覆盖，主表版本与明细同时提交。
        db.update("""
                INSERT INTO portal.party_record(profile_id,version,stage,recorded_on,note,recorder_id)
                VALUES(?,?,?,?,?,?)
                """,id,version,stage,date,note,user);
        // 建档、Excel 导入和培养推进共用同一事务，转入时保留原历程和人工维护的字段。
        if ("PROBATION".equals(stage)) {
            // 将本次转入和培养档案永久关联，移除不会使培养档案重新生效。
            UUID member=UUID.randomUUID();
            int moved=db.update("""
                INSERT INTO portal.party_member(id,user_id,stage,fields)
                SELECT ?,p.user_id,'PROBATION',
                       jsonb_strip_nulls(jsonb_build_object('职务',nullif(u.job_title,''),'联系电话',nullif(u.mobile_phone,''))) || p.fields
                FROM portal.party_profile p JOIN iam.user_account u ON u.id=p.user_id WHERE p.id=?
                ON CONFLICT DO NOTHING
                """,member,id);
            if(moved!=1) throw ApiFault.conflict("支部名册已有该人员，转入未完成");
            db.update("UPDATE portal.party_profile SET member_id=? WHERE id=?",member,id);
        }
    }

    /** 党务公开管理者先保存草稿再发布。撤回后可改稿，不能直接覆盖已发布的内容。 */
    private void brief(UUID id, String action, Map<String,Object> body, UUID user) {
        if (action.isEmpty() && !body.containsKey("version")) {
            Inputs.only(body,"title","content","kind","file","stamp","images","formats");
            String kind=PartyDocuments.kind(body,"BRIEF");
            inserted(db.update("""
                    INSERT INTO portal.party_brief(id,title,content,editor_id,kind,formats) VALUES(?,?,?,?,?,?::jsonb) ON CONFLICT DO NOTHING
                    """,id,Inputs.text(body,"title",120),PartyDocuments.content(body),user,kind,PartyDocuments.formats(body)));
            PartyDocuments.replacePages(db,id,body);
            return;
        }
        var row = db.required("SELECT version,state,kind FROM portal.party_brief WHERE id=? FOR UPDATE",id);
        checkVersion(row,body);
        boolean published = "PUBLISHED".equals(row.get("state"));
        if (action.isEmpty()) {
            Inputs.only(body,"title","content","version","kind","file","stamp","images","formats");
            if (published) throw ApiFault.conflict("请先撤回文件再编辑");
            db.update("""
                    UPDATE portal.party_brief SET title=?,content=?,editor_id=?,kind=?,formats=?::jsonb,state='DRAFT',version=version+1,updated_at=now()
                    WHERE id=?
                    """,Inputs.text(body,"title",120),PartyDocuments.content(body),user,PartyDocuments.kind(body,(String)row.get("kind")),PartyDocuments.formats(body),id);
            PartyDocuments.replacePages(db,id,body);
            return;
        }
        Inputs.only(body,"version");
        if (!Set.of("publish","withdraw").contains(action)) throw ApiFault.hidden();
        if (published != action.equals("withdraw")) throw ApiFault.conflict("文件状态已变化，请刷新后核对");
        db.update("UPDATE portal.party_brief SET state=?,version=version+1,updated_at=now() WHERE id=?",
                published ? "WITHDRAWN" : "PUBLISHED",id);
    }
}
