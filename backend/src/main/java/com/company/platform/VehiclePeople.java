package com.company.platform;

import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;

/** 车辆模块内部岗位。管理中心仍只授予车辆使用或管理，内部岗位不能扩大模块访问。 */
@RestController
@RequestMapping("/api/v1/office/vehicle-team")
public class VehiclePeople {
    /** 业务数据、会话代次、成功审计和在途消息转交。 */
    private final Sql db;
    private final IdentityService identity;
    private final Audit audit;
    private final VehicleNotices notices;

    /** 使用与派车相同的岗位版本锁。 */
    public VehiclePeople(Sql db,IdentityService identity,Audit audit,VehicleNotices notices) {
        this.db=db;
        this.identity=identity;
        this.audit=audit;
        this.notices=notices;
    }

    /** 行政经理可更正业务记录，但不会因此取得流程人员设置权限。 */
    static boolean admin(Sql db,UUID user) {
        return db.count("SELECT count(*) FROM portal.vehicle_staff WHERE user_id=? AND duty='ADMIN'",user)>0;
    }

    /** 费用、保险、保养允许主管及行政经理维护。待办资格仍按实际节点判断。 */
    static boolean supervisor(Sql db,UUID user) {
        return db.count("SELECT count(*) FROM portal.vehicle_staff WHERE user_id=? AND duty IN ('SUPERVISOR','ADMIN')",user)>0;
    }

    /** 车辆账号只读本人职责；派车岗额外获得驾驶员名单，管理者可查看三项完整配置。 */
    @GetMapping
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Object team(HttpServletRequest request) {
        Actor actor=OfficeWorkController.actor(request);
        boolean manager=OfficeArea.VEHICLE.access(actor);
        var duties=db.rows("SELECT duty FROM portal.vehicle_staff WHERE user_id=?",actor.userId())
                .stream().map(r->r.get("duty")).toList();
        var data=Sql.map("duties",duties,"version",db.count("SELECT version FROM portal.vehicle_policy"));
        if(manager || duties.stream().anyMatch(d->!d.equals("DRIVER"))) {
            data.put("people",db.rows("""
                SELECT u.id,u.name,u.employee_no AS "employeeNo",d.duty,p.id IS NOT NULL AS active
                FROM portal.vehicle_duty d JOIN iam.user_account u ON u.id=d.user_id
                LEFT JOIN portal.vehicle_person p ON p.id=u.id
                WHERE ? OR (d.duty='DRIVER' AND p.id IS NOT NULL) ORDER BY u.employee_no,d.duty
                """,manager));
        }
        return ApiController.envelope("OK","读取成功",data,ApiController.requestId(request));
    }

    /** 仅车辆管理员按姓名工号查询有效车辆账号，每次返回前 30 个精简结果。 */
    @GetMapping("/candidates")
    public Object candidates(@RequestParam(defaultValue="") String keyword,HttpServletRequest request) {
        if(!OfficeArea.VEHICLE.access(OfficeWorkController.actor(request))) throw ApiFault.denied();
        if(keyword.length()>80) throw ApiFault.invalid("请缩短搜索条件");
        var people=db.rows("""
            SELECT id,name,employee_no AS "employeeNo",department FROM portal.vehicle_person
            WHERE strpos(lower(name||' '||employee_no),lower(?))>0 ORDER BY employee_no LIMIT 30
            """,keyword.strip());
        return ApiController.envelope("OK","读取成功",people,ApiController.requestId(request));
    }

    /** 只允许车辆管理员提交版本和三类人员。并发变更拒绝覆盖；需先补任再撤掉未完节点最后一人。 */
    @PutMapping
    @Transactional
    public Object save(@RequestBody Map<String,Object> body,HttpServletRequest request) {
        Actor actor=OfficeWorkController.actor(request);
        if(!OfficeArea.VEHICLE.access(actor)) throw ApiFault.denied();
        identity.lockActor(actor);
        Inputs.only(body,"version","people");
        // 替换整组设置前先锁住唯一配置，并核实客户端看到的版本。
        if(db.count("SELECT version FROM portal.vehicle_policy FOR UPDATE")!=Inputs.integer(body.get("version"),0,1,Integer.MAX_VALUE))
            throw ApiFault.conflict("人员已变更，请重新打开设置");
        var people=Inputs.objects(body.get("people"),1000);
        db.update("DELETE FROM portal.vehicle_duty");
        for(var p:people){
            Inputs.only(p,"id","duty");
            String duty=Inputs.choice(p.get("duty"),"ADMIN","SUPERVISOR","DRIVER");
            if(db.update("""
                INSERT INTO portal.vehicle_duty(user_id,duty) SELECT id,? FROM portal.vehicle_person
                WHERE id=? ON CONFLICT DO NOTHING
                """,duty,Inputs.uuid(p.get("id")))!=1) throw ApiFault.invalid("请移除重复或无车辆权限的人员");
        }
        if(db.count("""
            SELECT count(*) FROM portal.office_trip t WHERE t.removed_at IS NULL AND t.state IN ('PENDING','DISPATCHED')
            AND (NOT EXISTS (SELECT 1 FROM portal.vehicle_staff WHERE duty='ADMIN' AND
                (t.state<>'PENDING' OR t.admin_by IS NOT NULL OR user_id<>t.applicant_id))
              OR NOT EXISTS (SELECT 1 FROM portal.vehicle_staff WHERE duty='DRIVER'))
            """)>0) throw ApiFault.conflict("仍有未完成行程，请保留司机及能办理审批的行政经理");
        // 司机撤任时退回关联驾驶员节点，绝不按姓名或随机账号交接驾驶任务。
        db.update("UPDATE portal.vehicle_policy SET version=version+1");
        notices.refresh(null);
        UUID trace=ApiController.requestId(request);
        audit.event(actor.userId(),"PLATFORM","OFFICE_VEHICLE_TEAM",actor.userId(),"UPDATE_VEHICLE_TEAM","SUCCEEDED",trace);
        return ApiController.envelope("OK","保存成功",Map.of(),trace);
    }
}
