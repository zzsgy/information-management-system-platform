package com.company.platform;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.util.*;
import com.company.platform.workflow.EmployeeDeparture;
import com.company.platform.workflow.PendingHandover;
import static org.junit.jupiter.api.Assertions.*;

/** 通用审批使用真实员工会话和事务验证越权、回滚、办理顺序和幂等回执。 */
@EnabledIfEnvironmentVariable(named="IMS_APPROVAL_INTEGRATION",matches="yes")
@SpringBootTest(classes=PlatformApplication.class,webEnvironment=SpringBootTest.WebEnvironment.NONE,
        properties={"spring.config.name=platform","server.ssl.enabled=false","platform.messaging.schedule-enabled=false",
                "platform.notifications.schedule-enabled=false","platform.file-worker.enabled=false","platform.operations.schedule-enabled=false"})
class ApprovalCenterIntegrationTest {
    @Autowired Sql db;
    @Autowired ApprovalCenterService service;
    @Autowired IdentityService identity;
    @Autowired PendingHandover handovers;
    @Autowired EmployeeDeparture departures;

    /** 独立测试库的端口和库名双重匹配，禁止使用日常预览配置。 */
    @DynamicPropertySource static void isolated(DynamicPropertyRegistry properties) {
        if (!System.getenv("IMS_PLATFORM_DB_URL").matches("jdbc:postgresql://127\\.0\\.0\\.1:55517/ims_platform_dev_[0-9]+"))
            throw new IllegalStateException("仅允许审批隔离验收库");
        properties.add("platform.protection.enabled",()->false);
    }

    /** 验证真实平台会话；密码不进入日志和断言输出。 */
    private Actor login(String number,String password) {
        var session=identity.login(Sql.map("employeeNo",number,"password",password),UUID.randomUUID(),"approval-test-"+UUID.randomUUID());
        return identity.authenticate((String)session.get("token"));
    }

    /** 每个测试员工独立创建，避免重用已有业务资料。 */
    private Actor employee(Actor admin, String... duties) {
        UUID id=UUID.randomUUID();
        String password=UUID.randomUUID().toString();
        db.update("""
            INSERT INTO iam.user_account(id,employee_no,name,department_id,company_email,password_hash,password_setup_required)
            VALUES(?,?,?,?,?,?,false)
            """,id,id.toString(),"审批验收员工",admin.user().get("departmentId"),id+"@biolink.com",Crypto.password(password));
        for (String role : duties) {
            assertEquals(1, db.update("""
                INSERT INTO iam.user_role(id,user_id,role_id,module,role_code,valid_from,state,assigned_by)
                SELECT gen_random_uuid(),?,id,module,code,now(),'ACTIVE',? FROM iam.role WHERE module='PLATFORM' AND code=?
                """,id,admin.userId(),role));
        }
        return login(id.toString(),password);
    }

    /** 由当前管理员取得绑定测试对象的一次性凭据，不跳过管理操作验证。 */
    private Commands.Context verified(Actor actor,UUID id,String type,String action,Integer version) {
        var scope=Sql.map("objectType",type,"objectId",id.toString(),"actions",List.of(action));
        var proof=identity.reauthenticate(actor,Sql.map("password",System.getenv("IMS_PLATFORM_ADMIN_PASSWORD"),
                "purpose","MANAGE","objectIds",List.of(id.toString()),"scopeItems",List.of(scope)),UUID.randomUUID());
        return new Commands.Context(actor,UUID.randomUUID(),UUID.randomUUID(),"TEST "+action,
                (String)proof.get("verificationToken"),version);
    }

    /** 同一离职员工在两份单据分别为当前和后续节点。只处理本人未办节点，历史决定不动。 */
    @Test void departureTransfersCurrentAndUpcomingStepsWithoutEditingHistory() {
        Actor admin=login(System.getenv("IMS_PLATFORM_ADMIN_NO"),System.getenv("IMS_PLATFORM_ADMIN_PASSWORD"));
        Actor applicant=employee(admin), first=employee(admin), former=employee(admin), next=employee(admin);
        var template=service.create(admin,Sql.map("name","改派-"+UUID.randomUUID(),"instructions","填写用途",
                "approvers",List.of(first.userId(),former.userId())));
        UUID current=UUID.randomUUID(), later=UUID.randomUUID(), user=former.userId();
        var body=Sql.map("templateId",template.get("id"),"subject","单据","details","申请内容");
        service.submit(applicant,current,body);
        service.submit(applicant,later,body);
        service.decide(first,current,1,Sql.map("result","APPROVED","note","保留原意见"));
        var preview=(Map<?,?>)departures.preview(admin,user).get("impact");
        assertEquals(1L,preview.get("currentApprovals"));
        assertEquals(1L,preview.get("laterApprovals"));
        assertEquals(1L,preview.get("approvalTemplates"));
        var departure=departures.depart(verified(admin,user,"USER","EMPLOYEE_DEPARTURE",1),user,Sql.map("reason","隔离离职验收"));
        assertThrows(ApiFault.class,()->handovers.list(first,false,Map.of()));
        assertThrows(ApiFault.class,()->service.templates(first,user));
        assertEquals(1,((List<?>)service.templates(admin,user)).size());
        var filter=Map.of("userId",user.toString(),"scope","attention","pageSize","1");
        var backlog=handovers.list(admin,false,filter);
        assertEquals(2L,backlog.get("total"));
        assertEquals(1,((List<?>)backlog.get("items")).size());
        assertEquals(next.userId(),handovers.candidate(admin,false,current,next.userId().toString()).get("id"));
        var change=Sql.map("position",2,"fromUserId",user,"reason","审批职责调整","toUserId",applicant.userId());
        var ctx=verified(admin,current,"APPROVAL_REQUEST","REASSIGN_APPROVAL",null);
        assertThrows(ApiFault.class,()->handovers.transfer(ctx,false,current,change));
        change.put("toUserId",first.userId());
        assertThrows(ApiFault.class,()->handovers.transfer(ctx,false,current,change));
        assertEquals(0L,db.count("SELECT count(*) FROM iam.pending_work_handover WHERE approval_id=?",current));
        change.put("toUserId",next.userId());
        var saved=handovers.transfer(ctx,false,current,change);
        assertEquals(saved,handovers.transfer(ctx,false,current,change));
        handovers.transfer(verified(admin,later,"APPROVAL_REQUEST","REASSIGN_APPROVAL",null),false,later,change);
        assertEquals(0L,handovers.list(admin,false,filter).get("total"));
        assertEquals(2L,handovers.list(admin,false,Map.of("userId",user.toString(),"scope","history")).get("total"));
        var archive=(Map<?,?>)departures.records(admin,(UUID)departure.get("id"),Map.of()).get("archive");
        assertEquals(0L,((Map<?,?>)archive.get("remainingWork")).get("currentApprovals"));
        assertEquals(1,((Map<?,?>)archive.get("impact")).get("currentApprovals"));
        service.decide(next,current,2,Sql.map("result","APPROVED"));
        assertEquals("保留原意见",db.required("SELECT note FROM portal.approval_step WHERE request_id=? AND position=1",current).get("note"));
        assertThrows(ApiFault.class,()->service.decide(next,later,2,Sql.map("result","APPROVED")));
        service.decide(first,later,1,Sql.map("result","APPROVED"));
        service.decide(next,later,2,Sql.map("result","APPROVED"));
    }

    /** 从真实任职读取动作，验证删除能力、管理范围以及旧申请的快照。 */
    @Test void managementDutiesPreserveHistoryAndOwnership() {
        Actor admin=login(System.getenv("IMS_PLATFORM_ADMIN_NO"),System.getenv("IMS_PLATFORM_ADMIN_PASSWORD"));
        Actor owner=employee(admin,"APPROVAL_OWN_MANAGER"), peer=employee(admin,"APPROVAL_OWN_MANAGER","APPROVAL_DELETER");
        Actor manager=employee(admin,"APPROVAL_ALL_MANAGER"), deleter=employee(admin,"APPROVAL_DELETER");
        Actor reviewer=employee(admin), applicant=employee(admin);
        String original="原流程-"+UUID.randomUUID(), renamed="新流程-"+UUID.randomUUID();
        var template=Sql.map("name",original,"instructions","说明","approvers",List.of(reviewer.userId()));
        UUID id=(UUID)service.create(owner,template).get("id"), request=UUID.randomUUID();
        var payload=Sql.map("templateId",id,"subject","旧单","details","按原节点办理","version",1);
        service.submit(applicant,request,payload);
        assertThrows(ApiFault.class,()->service.editor(peer,id));
        assertThrows(ApiFault.class,()->service.receipt(peer,id,true));
        assertThrows(ApiFault.class,()->service.receipt(deleter,id,true));
        assertThrows(ApiFault.class,()->service.receipt(manager,id,true));
        var changes=Sql.map("name",renamed,"instructions","新说明","approvers",List.of(peer.userId()));
        var edit=new Commands.Context(manager,UUID.randomUUID(),UUID.randomUUID(),"PUT",null,1);
        service.change(edit,id,changes,false);
        assertEquals(409,assertThrows(ApiFault.class,()->service.change(edit,id,changes,false)).status);
        assertEquals(409,assertThrows(ApiFault.class,()->service.submit(applicant,UUID.randomUUID(),payload)).status);
        var remove=new Commands.Context(admin,UUID.randomUUID(),UUID.randomUUID(),"DELETE",null,2);
        service.change(remove,id,Map.of(),true);
        assertThrows(ApiFault.class,()->service.submit(applicant,UUID.randomUUID(),payload));
        assertEquals(Sql.map("id",request),service.submit(applicant,request,payload));
        service.decide(reviewer,request,1,Sql.map("result","APPROVED"));
        assertEquals(original,((Map<?,?>)service.detail(applicant,request)).get("template"));
        assertThrows(ApiFault.class,()->service.editor(owner,id));
    }

    @Test void orderedDecisionsStayPrivateAndAreSafeToRetry() {
        Actor admin=login(System.getenv("IMS_PLATFORM_ADMIN_NO"),System.getenv("IMS_PLATFORM_ADMIN_PASSWORD"));
        Actor applicant=employee(admin), first=employee(admin), second=employee(admin), outsider=employee(admin);
        assertThrows(ApiFault.class,()->service.requireAdmin(applicant));
        var template=service.create(admin,Sql.map("name","验收-"+UUID.randomUUID(),"instructions","填写用途",
                "approvers",List.of(first.userId(),second.userId())));
        UUID id=UUID.randomUUID();
        var body=Sql.map("templateId",template.get("id"),"subject","采购申请","details","项目采购");
        // 申请人碰巧也是审批人时，已插入的申请头必须回滚。
        assertThrows(ApiFault.class,()->service.submit(first,id,body));
        assertEquals(0,db.count("SELECT count(*) FROM portal.approval_request WHERE id=?",id));
        assertEquals(service.submit(applicant,id,body),service.submit(applicant,id,body));
        var pass=Sql.map("result","APPROVED","note","同意");
        var reject=Sql.map("result","REJECTED","note","退回补充");
        assertEquals(404,assertThrows(ApiFault.class,()->service.detail(outsider,id)).status);
        assertEquals(404,assertThrows(ApiFault.class,()->service.decide(outsider,id,1,pass)).status);
        assertEquals(409,assertThrows(ApiFault.class,()->service.decide(second,id,2,pass)).status);
        assertEquals(service.decide(first,id,1,pass),service.decide(first,id,1,pass));
        assertEquals(409,assertThrows(ApiFault.class,()->service.decide(first,id,1,reject)).status);
        service.decide(second,id,2,reject);
        assertEquals("REJECTED",db.required("SELECT state FROM portal.approval_request WHERE id=?",id).get("state"));
    }
}
