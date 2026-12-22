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
    private static final String[] ITEMS={"加油","充电","过路费","停车费","保养","维修","保险","其他车费"};
    private final Sql db;
    private final IdentityService identity;
    private final Audit audit;

    /** 流水、版本和操作日志同事务提交。 */
    public OfficeExpenses(Sql db,IdentityService identity,Audit audit) {
        this.db=db; this.identity=identity; this.audit=audit;
    }

    /** 车辆管理员仅可办理车辆费用，费用统计使用者只允许查询。 */
    private static boolean cars(Actor actor,String section,boolean write) {
        boolean cars=section.equals("car-costs");
        boolean manager=(cars?OfficeArea.VEHICLE:OfficeArea.EXPENSE).access(actor);
        if ((cars || write) && !manager) throw ApiFault.denied();
        return cars;
    }

    /** 行政费用录入选车只需车牌，不开放行程和调度状态。 */
    @GetMapping("/expenses/plates")
    public Object plates(HttpServletRequest request) {
        cars(OfficeWorkController.actor(request),"expenses",true);
        return ApiController.envelope("OK","读取成功",db.rows("SELECT plate FROM portal.office_vehicle ORDER BY plate"),ApiController.requestId(request));
    }

    /** 业务日期不使用服务器所在时区转换。 */
    private static LocalDate day(Object value) {
        if (value==null || "".equals(value)) return null;
        try {
            LocalDate result=LocalDate.parse(value.toString());
            if(result.getYear()>=1900 && result.getYear()<=9999) return result;
        } catch (DateTimeException ignored) { /* 统一提示业务日期格式 */ }
        throw ApiFault.invalid("请核对日期格式");
    }

    /** 列表、分类合计和金额总计共用同一组过滤条件，不受当前页影响。 */
    @GetMapping("/{section:expenses|car-costs}")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object list(@PathVariable String section,@RequestParam Map<String,String> params,HttpServletRequest request) {
        boolean car=cars(OfficeWorkController.actor(request),section,false);
        Inputs.only(params,"from","to","category","page","keyword");
        var from=day(params.get("from"));
        var to=day(params.get("to"));
        if(from!=null && to!=null && from.isAfter(to)) throw ApiFault.invalid("开始日期不能晚于结束日期");
        String filter=params.getOrDefault("category","");
        if(!filter.isEmpty()) Inputs.choice(filter,car?ITEMS:CATEGORIES);
        String keyword=params.getOrDefault("keyword","").strip();
        if(keyword.length()>80) throw ApiFault.invalid("关键词最多 80 字");
        int page=Inputs.integer(params.get("page"),1,1,100000);
        String group=car?"e.item":"e.category";
        String source="""
                FROM portal.office_expense e
                LEFT JOIN portal.office_vehicle v ON v.id=e.vehicle_id
                JOIN iam.user_account u ON u.id=e.editor_id
                WHERE e.occurred_on BETWEEN coalesce(?::date,'-infinity'::date) AND coalesce(?::date,'infinity'::date)
                  AND strpos(lower(concat_ws(' ',e.item,e.department,v.plate,e.note)),lower(?))>0
                """+(car?" AND e.vehicle_id IS NOT NULL ":"")+" AND (?='' OR "+group+"=?) ";
        var totals=db.rows("SELECT "+group+" AS label,count(*) AS count,sum(e.amount) AS amount "+source+
                " GROUP BY 1 ORDER BY amount DESC, label",from,to,keyword,filter,filter);
        long total=totals.stream().mapToLong(row->(long)row.get("count")).sum();
        var sum=totals.stream().map(row->(BigDecimal)row.get("amount")).reduce(BigDecimal.ZERO,BigDecimal::add);
        var rows=db.rows("""
                SELECT e.id,e.version,e.occurred_on,e.category,e.item,e.amount,e.department,e.note,v.plate,e.trip_id,
                       e.odometer,e.next_service,u.name AS editor
                """+source+"ORDER BY e.occurred_on DESC,e.updated_at DESC,e.id LIMIT 12 OFFSET ?",
                from,to,keyword,filter,filter,(page-1)*12);
        var items=rows.stream().map(row->Sql.view(row,String.join(",",row.keySet()))).toList();
        return ApiController.envelope("OK","查询成功",Sql.map("items",items,"total",total,"amount",sum,"groups",totals,
                "page",page,"hasNext",page*12<total),ApiController.requestId(request));
    }

    /** 版本冲突返回 409。车辆费用须核对已登记车牌和关联行程，不允许跨来源改写或重复创建。 */
    @PutMapping("/{section:expenses|car-costs}/{id}")
    @Transactional
    public Object save(@PathVariable String section,@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest request) {
        Actor actor=OfficeWorkController.actor(request);
        boolean car=cars(actor,section,true);
        identity.lockActor(actor);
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
        Object vid=vehicle?db.required("SELECT id FROM portal.office_vehicle WHERE plate=?",Inputs.text(body,"plate",16)).get("id"):null;
        boolean edit=body.containsKey("version");
        if(edit) {
            var old=db.required("SELECT vehicle_id,trip_id,version FROM portal.office_expense WHERE id=? AND (? OR vehicle_id IS NOT NULL) FOR UPDATE",id,!car);
            if (!old.get("version").equals(Inputs.integer(body.get("version"),0,1,Integer.MAX_VALUE)))
                throw ApiFault.conflict("流水已变化，请刷新重试");
            if (!Objects.equals(old.get("trip_id"),trip) || (old.get("vehicle_id")!=null)!=vehicle)
                throw ApiFault.invalid("不可变更流水来源或关联行程");
        }
        if(trip!=null){
            if(!edit && !car) throw ApiFault.denied();
            db.required("SELECT id FROM portal.office_trip WHERE id=? AND vehicle_id=? AND departed_at IS NOT NULL",trip,vid);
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
        UUID trace=ApiController.requestId(request);
        audit.event(actor.userId(),"PLATFORM","OFFICE_EXPENSE",id,edit?"OFFICE_EXPENSE_EDIT":"OFFICE_EXPENSE_CREATE","SUCCEEDED",trace);
        return ApiController.envelope("OK","登记成功",Sql.map("id",id),trace);
    }
}
