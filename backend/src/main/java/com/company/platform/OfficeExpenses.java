package com.company.platform;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

/** 行政和车辆共用同一笔支出，统计直接汇总流水。车辆入口的读写强制限定车辆来源。 */
@RestController
@RequestMapping("/api/v1/office")
public class OfficeExpenses {
    /** 分类由平台统一维护，车辆细项可单独筛选。 */
    private static final String[] CATEGORIES={"车辆费用","接待费用","酒店","租房","水电","广告","礼品","福利","其他"};
    static final String[] ITEMS={"加油","充电","过路费","停车费","保养","维修","保险","其他车费"};
    private final Sql db;
    private final IdentityService identity;
    private final Audit audit;

    /** 流水、版本和操作日志同事务提交。 */
    public OfficeExpenses(Sql db,IdentityService identity,Audit audit) {
        this.db=db; this.identity=identity; this.audit=audit;
    }

    /** 车辆主管和车辆管理员可办理本模块费用，不会因此获得行政费用入口。 */
    private boolean cars(Actor actor,String section,boolean write) {
        boolean cars=section.equals("car-costs");
        boolean manager=(cars?OfficeArea.VEHICLE:OfficeArea.EXPENSE).access(actor);
        if(cars && !manager) manager=VehiclePeople.supervisor(db,actor.userId());
        if ((cars || write) && !manager) throw ApiFault.denied();
        return cars;
    }

    /** 行政费用录入选车只需车牌，不开放行程和调度状态。 */
    @GetMapping("/expenses/plates")
    public Object plates(HttpServletRequest request) {
        cars(OfficeWorkController.actor(request),"expenses",true);
        return ApiController.envelope("OK","读取成功",db.rows("SELECT plate FROM portal.office_vehicle WHERE removed_at IS NULL ORDER BY plate"),ApiController.requestId(request));
    }

    /** 业务日期不使用服务器所在时区转换。 */
    static LocalDate day(Object value) {
        if (value==null || "".equals(value)) return null;
        try {
            LocalDate result=LocalDate.parse(value.toString());
            if(result.getYear()>=1900 && result.getYear()<=9999) return result;
        } catch (DateTimeException ignored) { /* 统一提示业务日期格式 */ }
        throw ApiFault.invalid("请核对日期格式");
    }

    /** 数值区间含边界；字段名与精度由服务端固定，传参只绑定数值，金额按元、里程按公里。 */
    private static String range(Map<String,String> params,List<Object> bindings,String name,String column,int scale,String label) {
        String min=params.getOrDefault("min"+name,""),max=params.getOrDefault("max"+name,"");
        BigDecimal low=min.isBlank()?null:OfficeService.decimal(min,scale,label);
        BigDecimal high=max.isBlank()?null:OfficeService.decimal(max,scale,label);
        if(low!=null && high!=null && low.compareTo(high)>0) throw ApiFault.invalid(label+"下限不能大于上限");
        String condition="";
        if(low!=null) { condition+=" AND "+column+">=?"; bindings.add(low); }
        if(high!=null) { condition+=" AND "+column+"<=?"; bindings.add(high); }
        return condition;
    }

    /** 车辆管理员、主管或费用使用者按所授权的范围查账。列表、分类金额和总计共用筛选，隐藏列不影响查询。 */
    @GetMapping("/{section:expenses|car-costs}")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object list(@PathVariable String section,@RequestParam Map<String,String> params,HttpServletRequest request) {
        boolean car=cars(OfficeWorkController.actor(request),section,false);
        Inputs.only(params,"from","to","category","page","keyword","item","plate","department","editor","note",
                "source","minAmount","maxAmount","minKm","maxKm","serviceFrom","serviceTo");
        var from=day(params.get("from"));
        var to=day(params.get("to"));
        if(from!=null && to!=null && from.isAfter(to)) throw ApiFault.invalid("开始日期不能晚于结束日期");
        String filter=params.getOrDefault("category","");
        if(!filter.isEmpty()) Inputs.choice(filter,car?ITEMS:CATEGORIES);
        String keyword=params.getOrDefault("keyword","").strip();
        if(keyword.length()>80) throw ApiFault.invalid("关键词最多 80 字");
        int page=Inputs.integer(params.get("page"),1,1,100000);
        String group=car?"e.item":"e.category";
        // 固定业务列与查询参数的映射。车辆费用入口始终保留车辆限定。
        var start=day(params.get("serviceFrom"));
        var end=day(params.get("serviceTo"));
        if(start!=null && end!=null && start.isAfter(end)) throw ApiFault.invalid("请核对下次保养日期范围");
        List<Object> args=new ArrayList<>(Arrays.asList(from,to,keyword));
        String source="""
                FROM portal.office_expense e
                LEFT JOIN portal.office_vehicle v ON v.id=e.vehicle_id
                JOIN iam.user_account u ON u.id=e.editor_id
                WHERE e.removed_at IS NULL AND e.occurred_on BETWEEN coalesce(?::date,'-infinity'::date) AND coalesce(?::date,'infinity'::date)
                  AND strpos(lower(concat_ws(' ',e.occurred_on,e.category,e.item,e.department,v.plate,e.note,
                    u.name,e.amount,e.odometer,e.next_service,
                    CASE WHEN e.trip_id IS NULL THEN '单独登记' ELSE '随车费用' END)),lower(?))>0
                """+(car?" AND e.vehicle_id IS NOT NULL":"");
        if(!filter.isEmpty()) { source+=" AND "+group+"=?"; args.add(filter); }
        for(var entry:Map.of("item","e.item","plate","v.plate","department","e.department","editor","u.name","note","e.note").entrySet()){
            String text=params.getOrDefault(entry.getKey(),"").strip();
            if(text.isEmpty()) continue;
            if(text.length()>500) throw ApiFault.invalid("筛选内容最多 500 字");
            source+=" AND strpos(lower("+entry.getValue()+"),lower(?))>0";
            args.add(text);
        }
        String origin=params.getOrDefault("source","");
        if(!origin.isEmpty()) source+=Inputs.choice(origin,"trip","manual").equals("trip")?" AND e.trip_id IS NOT NULL":" AND e.trip_id IS NULL";
        if(start!=null){ source+=" AND e.next_service>=?"; args.add(start); }
        if(end!=null){ source+=" AND e.next_service<=?"; args.add(end); }
        source+=range(params,args,"Amount","e.amount",2,"金额");
        source+=range(params,args,"Km","e.odometer",1,"保养公里数");
        var totals=db.rows("SELECT "+group+" AS label,count(*) AS count,sum(e.amount) AS amount "+source+
                " GROUP BY 1 ORDER BY amount DESC, label",args.toArray());
        long total=totals.stream().mapToLong(row->(long)row.get("count")).sum();
        var sum=totals.stream().map(row->(BigDecimal)row.get("amount")).reduce(BigDecimal.ZERO,BigDecimal::add);
        args.add((page-1)*12);
        var rows=db.rows("""
                SELECT e.id,e.version,e.occurred_on,e.category,e.item,e.amount,e.department,e.note,v.plate,e.trip_id,
                       e.odometer,e.next_service,u.name AS editor
                """+source+" ORDER BY "+(car?"v.plate,":"")+"e.occurred_on DESC,e.updated_at DESC,e.id LIMIT 12 OFFSET ?",args.toArray());
        var items=rows.stream().map(row->Sql.view(row,String.join(",",row.keySet()))).toList();
        return ApiController.envelope("OK","查询成功",Sql.map("items",items,"total",total,"amount",sum,"groups",totals,
                "page",page,"hasNext",page*12<total),ApiController.requestId(request));
    }

    /** 版本冲突返回 409。车辆费用须核对已登记车牌和关联行程，不允许跨来源改写或重复创建。 */
    @PutMapping("/{section:expenses|car-costs}/{id}")
    @Transactional
    public Object save(@PathVariable String section,@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest request) {
        Actor actor=OfficeWorkController.actor(request);
        identity.lockActor(actor);
        if(section.equals("car-costs")) db.required("SELECT singleton FROM portal.vehicle_policy FOR SHARE");
        boolean car=cars(actor,section,true);
        // 主管岗位只新增登记能力，车辆管理员和行政经理可以更正原流水。
        if(car && body.containsKey("version") && !OfficeArea.VEHICLE.access(actor) && !VehiclePeople.admin(db,actor.userId())) throw ApiFault.denied();
        UUID trace=ApiController.requestId(request);
        recordExpense(actor,car,id,body,trace);
        return ApiController.envelope("OK","登记成功",Sql.map("id",id),trace);
    }

    /** 行政经理按版本移除车辆费用和保养，不接受其他行政支出。行程复核和统计同步更新。 */
    @PutMapping("/car-costs/{id}/remove")
    @Transactional
    public Object remove(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest request) {
        Actor actor=OfficeWorkController.actor(request);
        identity.lockActor(actor);
        OfficeArea.VEHICLE.access(actor);
        db.required("SELECT singleton FROM portal.vehicle_policy FOR UPDATE");
        if(!VehiclePeople.admin(db,actor.userId())) throw ApiFault.denied();
        Inputs.only(body,"version");
        var row=db.required("SELECT vehicle_id,trip_id,version FROM portal.office_expense WHERE id=? AND removed_at IS NULL AND vehicle_id IS NOT NULL FOR UPDATE",id);
        OfficeService.checkVersion(row,body);
        db.update("UPDATE portal.office_expense SET removed_at=now(),version=version+1 WHERE id=?",id);
        db.update("UPDATE portal.office_trip SET version=version+1 WHERE id=?",row.get("trip_id"));
        restoreService(db,row.get("vehicle_id"),id,null);
        UUID trace=ApiController.requestId(request);
        audit.event(actor.userId(),"PLATFORM","OFFICE_EXPENSE",id,"OFFICE_EXPENSE_REMOVE","SUCCEEDED",trace);
        return ApiController.envelope("OK","移除成功",Sql.map("id",id),trace);
    }

    /** 仅回退由已移除保养单写入的下次日期，保留台账另行指定的日期。 */
    static void restoreService(Sql db,Object vehicle,Object expense,Object trip) {
        db.update("""
            UPDATE portal.office_vehicle v SET version=version+1,next_service=(
              SELECT next_service FROM portal.office_expense WHERE vehicle_id=v.id AND item='保养'
              AND removed_at IS NULL AND next_service IS NOT NULL ORDER BY occurred_on DESC,updated_at DESC,id DESC LIMIT 1)
            WHERE id=? AND EXISTS(SELECT 1 FROM portal.office_expense e WHERE e.vehicle_id=v.id AND e.item='保养'
              AND e.next_service=v.next_service AND (e.id=? OR e.trip_id=?))
            """,vehicle,expense,trip);
    }

    /** 车辆管理员、行政经理和主管按同车、同日、同部门提交 1 至 50 笔。单据及流水任一校验失败，整批回滚。
     * 批次号用作首笔主键，网络重试冲突时不再落账。每笔流水仍可沿用原入口更正。 */
    @PutMapping("/car-costs/batch/{id}")
    @Transactional
    public Object batch(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest request) {
        Actor actor=OfficeWorkController.actor(request);
        identity.lockActor(actor);
        db.required("SELECT singleton FROM portal.vehicle_policy FOR SHARE");
        cars(actor,"car-costs",true);
        Inputs.only(body,"plate","department","occurredOn","tripId","lines");
        var lines=Inputs.objects(body.get("lines"),50);
        if(lines.isEmpty()) throw ApiFault.invalid("请至少登记一笔费用");
        UUID trace=ApiController.requestId(request);
        for(int i=0;i<lines.size();i++) {
            var line=lines.get(i);
            Inputs.only(line,"item","amount","note","odometer","nextService");
            var data=new HashMap<>(body);
            data.remove("lines");
            data.put("category","车辆费用");
            data.putAll(line);
            recordExpense(actor,true,i==0?id:UUID.randomUUID(),data,trace);
        }
        return ApiController.envelope("OK","登记成功",Sql.map("id",id,"count",lines.size()),trace);
    }

    /** 单笔与按行登记共用来源、关联车次、金额、版本校验及逐笔审计。 */
    private void recordExpense(Actor actor,boolean car,UUID id,Map<String,Object> body,UUID trace) {
        Inputs.only(body,"category","item","department","amount","occurredOn","plate","tripId","odometer","nextService","note","version");
        String category=Inputs.choice(body.get("category"),CATEGORIES);
        boolean vehicle=category.equals("车辆费用");
        if(car && !vehicle) throw ApiFault.denied();
        String item=vehicle?Inputs.choice(body.get("item"),ITEMS):Inputs.text(body,"item",100);
        String dept=Inputs.text(body,"department",120);
        String note=Objects.toString(body.get("note"),"").strip();
        if(note.length()>500) throw ApiFault.invalid("说明最多 500 字");
        var date=day(body.get("occurredOn"));
        if(date==null) throw ApiFault.invalid("请填写发生日期");
        var amount=OfficeService.decimal(body.get("amount"),2,"费用金额");
        boolean maintenance=vehicle && item.equals("保养");
        if(amount.signum()==0 && !maintenance) throw ApiFault.invalid("费用须大于 0 元");
        var next=day(body.get("nextService"));
        if(next!=null && next.isBefore(date)) throw ApiFault.invalid("下次保养日期不能早于本次保养");
        var meter=body.get("odometer")==null?null:OfficeService.decimal(body.get("odometer"),1,"保养公里数");
        UUID trip=Inputs.nullableUuid(body.get("tripId"));
        if(!maintenance && (next!=null || meter!=null)) throw ApiFault.invalid("该项目不含保养资料");
        Object vid=null;
        boolean edit=body.containsKey("version");
        // 历史台账已移除时，允许按原车更正；不把旧费用挂到后来登记的同牌车辆。
        var old=edit?db.required("""
            SELECT e.vehicle_id,e.trip_id,e.version,e.next_service,v.plate FROM portal.office_expense e LEFT JOIN portal.office_vehicle v ON v.id=e.vehicle_id
            WHERE e.id=? AND e.removed_at IS NULL AND (? OR e.vehicle_id IS NOT NULL) FOR UPDATE OF e
            """,id,!car):null;
        if(vehicle) {
            String plate=Inputs.text(body,"plate",16);
            vid=edit && plate.equals(old.get("plate")) ? old.get("vehicle_id") :
                db.required("SELECT id FROM portal.office_vehicle WHERE plate=? AND removed_at IS NULL FOR SHARE",plate).get("id");
        }
        if(edit) {
            if (!old.get("version").equals(Inputs.integer(body.get("version"),0,1,Integer.MAX_VALUE)))
                throw ApiFault.conflict("流水已变化，请刷新重试");
            if (!Objects.equals(old.get("trip_id"),trip) || (old.get("vehicle_id")!=null)!=vehicle)
                throw ApiFault.invalid("不可变更流水来源或关联行程");
        }
        if(trip!=null){
            if(!edit && !car) throw ApiFault.denied();
            // 复核期间更正费用会使旧的核对表失效，防止主管按过期明细收车。
            db.required("SELECT id FROM portal.office_trip WHERE id=? AND removed_at IS NULL AND vehicle_id=? AND departed_at IS NOT NULL FOR UPDATE",trip,vid);
            db.update("UPDATE portal.office_trip SET version=version+1 WHERE id=? AND arrived_at IS NOT NULL AND state='DISPATCHED'",trip);
        }
        if(!edit) {
            if(db.update("""
                INSERT INTO portal.office_expense(id,occurred_on,category,item,amount,department,note,vehicle_id,trip_id,odometer,next_service,editor_id)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING
                """,id,date,category,item,amount,dept,note,vid,trip,meter,next,actor.userId())!=1)
                throw ApiFault.conflict("该笔流水已登记");
        } else db.update("""
                UPDATE portal.office_expense SET occurred_on=?,category=?,item=?,amount=?,department=?,note=?,vehicle_id=?,
                    odometer=?,next_service=?,editor_id=?,updated_at=now(),version=version+1 WHERE id=?
                """,date,category,item,amount,dept,note,vid,meter,next,actor.userId(),id);
        // 更正原保养计划或车辆时回退旧日期，避免改成普通费用后仍显示旧提醒。
        if(edit && old.get("next_service")!=null && (!Objects.equals(vid,old.get("vehicle_id")) || next==null
                || !old.get("next_service").toString().equals(next.toString()))) {
            db.update("""
                UPDATE portal.office_vehicle v SET version=version+1,next_service=(
                  SELECT next_service FROM portal.office_expense WHERE vehicle_id=v.id AND item='保养'
                  AND removed_at IS NULL AND next_service IS NOT NULL ORDER BY occurred_on DESC,updated_at DESC,id DESC LIMIT 1)
                WHERE id=? AND next_service=?::date
                """,old.get("vehicle_id"),old.get("next_service").toString());
        }
        // 只有最新一次保养的计划才写入台账。补录历史费用不会覆盖新计划，未填日期保留原设定。
        if(maintenance && next!=null && VehiclePeople.supervisor(db,actor.userId())) {
            db.required("SELECT id FROM portal.office_vehicle WHERE id=? FOR UPDATE",vid);
            db.update("""
                UPDATE portal.office_vehicle SET next_service=?,version=version+1
                WHERE id=? AND next_service IS DISTINCT FROM ? AND NOT EXISTS (
                    SELECT 1 FROM portal.office_expense WHERE removed_at IS NULL AND vehicle_id=? AND item='保养' AND occurred_on>?)
                """,next,vid,next,vid,date);
        }
        audit.event(actor.userId(),"PLATFORM","OFFICE_EXPENSE",id,edit?"OFFICE_EXPENSE_EDIT":"OFFICE_EXPENSE_CREATE","SUCCEEDED",trace);
    }
}
