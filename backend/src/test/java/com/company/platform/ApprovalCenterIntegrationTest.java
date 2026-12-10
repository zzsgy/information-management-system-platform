package com.company.platform;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.util.*;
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
    private Actor employee(Actor admin) {
        UUID id=UUID.randomUUID();
        String password=UUID.randomUUID().toString();
        db.update("""
            INSERT INTO iam.user_account(id,employee_no,name,department_id,company_email,password_hash,password_setup_required)
            VALUES(?,?,?,?,?,?,false)
            """,id,id.toString(),"审批验收员工",admin.user().get("departmentId"),id+"@biolink.com",Crypto.password(password));
        return login(id.toString(),password);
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
