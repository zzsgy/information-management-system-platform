package com.company.platform;

import java.time.*;
import java.util.*;
import static com.company.platform.OfficeService.*;
import static com.company.platform.VehicleFlow.note;

/** 行政经理更正业务字段，保留签批人、申请账号、部门审批路径、原始编号及每次办理的真实时间。 */
final class VehicleChanges {
    /** 调用方已锁定流程、单据并验证版本及行政经理任职。 */
    static void update(Sql db,UUID id,Map<String,Object> row,Map<String,Object> b,boolean remove) {
        var vehicle=row.get("vehicle_id");
        if(remove) {
            Inputs.only(b,"version");
            if(row.get("departed_at")!=null && row.get("arrived_at")==null && row.get("returned_at")==null)
                throw ApiFault.conflict("请先由司机登记回厂，再移除行程");
            db.update("UPDATE portal.office_trip SET removed_at=now() WHERE id=?",id);
            db.update("UPDATE portal.office_expense SET removed_at=now(),version=version+1 WHERE trip_id=? AND removed_at IS NULL",id);
            OfficeExpenses.restoreService(db,vehicle,null,id);
        } else {
            amend(db,id,row,b);
        }
        // 移除时关闭全部消息；更正时只重建当前待办，按新的司机与内容推送。
        db.update("UPDATE portal.trip_notice SET retired_at=now() WHERE trip_id=? AND retired_at IS NULL AND (? OR is_task)",id,remove);
    }

    /** 行程时刻必须显式携带时区，计划外的实际回厂不改变原定计划。 */
    private static OffsetDateTime actual(Map<String,Object> body,String key) {
        try {
            var value=OffsetDateTime.parse(Inputs.text(body,key,40));
            if(value.getYear()>=1900 && !value.isAfter(OffsetDateTime.now())) return value;
        } catch(DateTimeException ignored) { /* 统一校验错误 */ }
        throw ApiFault.invalid("请核对实际时间，不能填写将来时间");
    }

    /** 只有已经发生的节点允许补正。更换车辆仍受座位、时段和前后车次公里数约束。 */
    private static void amend(Sql db,UUID id,Map<String,Object> row,Map<String,Object> b) {
        Inputs.only(b,"version","rider","department","destination","purpose","passengers","startsAt","endsAt",
            "plate","driverId","dispatchNote","departedAt","outKm","carCheck","cleanCheck","checkNote",
            "arrivedAt","inKm","parking","returnCheck","review","differences","differenceNote","reason");
        var plan=period(b);
        int passengers=number(b,"passengers",1,99);
        db.update("""
            UPDATE portal.office_trip SET rider=?,department=?,destination=?,purpose=?,passengers=?,starts_at=?,ends_at=? WHERE id=?
            """,Inputs.text(b,"rider",60),Inputs.text(b,"department",120),Inputs.text(b,"destination",120),
            Inputs.text(b,"purpose",500),passengers,plan.start(),plan.end(),id);
        if("REJECTED".equals(row.get("state")))
            db.update("UPDATE portal.office_trip SET reason=? WHERE id=?",Inputs.text(b,"reason",500),id);
        if(row.get("vehicle_id")==null) return;
        String plate=plate(b);
        var car=db.required("""
            SELECT id,state,seats FROM portal.office_vehicle WHERE plate=? AND (id=? OR removed_at IS NULL)
            ORDER BY (id=?) DESC LIMIT 1 FOR UPDATE
            """,plate,row.get("vehicle_id"),row.get("vehicle_id"));
        Object vid=car.get("id");
        boolean open="DISPATCHED".equals(row.get("state"));
        if((int)car.get("seats")<=passengers || open && !"ACTIVE".equals(car.get("state")))
            throw ApiFault.conflict("请核对车辆状态和座位数，需预留司机座位");
        if(open && db.count("""
            SELECT count(*) FROM portal.office_trip WHERE id<>? AND removed_at IS NULL AND vehicle_id=? AND state='DISPATCHED'
              AND (ends_at<=now() OR (least(starts_at,departed_at)<? AND ends_at>?))
            """,id,vid,plan.end(),plan.start())>0) throw ApiFault.conflict("该车在计划时段内已有安排");
        if(b.get("driverId")!=null) {
            var driver=db.one("SELECT name,user_id FROM portal.vehicle_staff WHERE user_id=? AND duty='DRIVER'",Inputs.uuid(b.get("driverId")));
            if(driver==null) throw ApiFault.invalid("请选择在任司机");
            db.update("UPDATE portal.office_trip SET driver_id=?,driver=? WHERE id=?",driver.get("user_id"),driver.get("name"),id);
        }
        if(!vid.equals(row.get("vehicle_id"))) {
            db.update("UPDATE portal.office_expense SET vehicle_id=?,version=version+1 WHERE trip_id=? AND removed_at IS NULL",vid,id);
        }
        db.update("UPDATE portal.office_trip SET vehicle_id=?,dispatch_note=? WHERE id=?",vid,note(b,"dispatchNote"),id);
        if(row.get("departed_at")!=null) {
            var out=actual(b,"departedAt");
            var start=decimal(b.get("outKm"),1,"出车公里数");
            boolean returned=row.get("arrived_at")!=null || row.get("returned_at")!=null;
            var in=returned?actual(b,"arrivedAt"):null;
            var end=returned?decimal(b.get("inKm"),1,"收车公里数"):null;
            if(out.isBefore(plan.start().truncatedTo(java.time.temporal.ChronoUnit.MINUTES)) || !out.isBefore(plan.end())
                    || returned && (!in.isAfter(out) || end.compareTo(start)<0))
                throw ApiFault.invalid("请核对计划、实际出车和回厂时间及里程顺序");
            if(db.count("""
                SELECT count(*) FROM portal.office_trip WHERE vehicle_id=? AND id<>? AND removed_at IS NULL AND departed_at IS NOT NULL
                  AND (departed_at<coalesce(?::timestamptz,'infinity') AND coalesce(arrived_at,returned_at,'infinity')>?
                    OR (coalesce(arrived_at,returned_at)<=? AND in_km>?) OR (departed_at>=? AND out_km<?))
                """,vid,id,in,out,out,start,in,end)>0) throw ApiFault.conflict("与其他车次实际时间或里程冲突");
            String check=Inputs.choice(b.get("carCheck"),"正常","已检修复核");
            String clean=Inputs.choice(b.get("cleanCheck"),"合格","已清洁复核");
            String note=note(b,"checkNote");
            if((!check.equals("正常") || !clean.equals("合格")) && note.isBlank()) throw ApiFault.invalid("请填写复核说明");
            db.update("""
                UPDATE portal.office_trip SET departed_at=?,out_km=?,car_check=?,clean_check=?,check_note=?,arrived_at=?,
                    returned_at=CASE WHEN state='RETURNED' THEN ?::timestamptz END,in_km=?,parking=?,return_check=? WHERE id=?
                """,out,start,check,clean,note,in,in,end,returned?Inputs.text(b,"parking",160):null,
                returned?Inputs.text(b,"returnCheck",500):null,id);
        }
        if(row.get("checked_at")!=null) {
            Set<String> charges=new HashSet<>();
            for(var c:db.rows("SELECT id FROM portal.office_expense WHERE trip_id=? AND removed_at IS NULL",id))
                charges.add(c.get("id").toString());
            var selected=VehicleFlow.differences(b,charges);
            db.update("UPDATE portal.office_trip SET differences=?::text[],difference_note=? WHERE id=?",
                "{"+String.join(",",selected)+"}",note(b,"differenceNote"),id);
        }
    }
}
