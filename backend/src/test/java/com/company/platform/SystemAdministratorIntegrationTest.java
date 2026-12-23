package com.company.platform;

import com.company.platform.archive.*;
import com.company.platform.storage.DriveAccessService;
import com.company.platform.storage.DriveDocumentService;
import com.company.platform.storage.DriveFolders;
import com.company.platform.workflow.OrganizationDuties;
import com.company.platform.workflow.PersonnelContinuity;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 仅在本批新建库验证真实 IAM、组织与对象权限；不连接日常预览，不使用权限替身。 */
@EnabledIfEnvironmentVariable(named="IMS_SYSTEM_ADMIN_INTEGRATION",matches="yes")
@SpringBootTest(classes=PlatformApplication.class,webEnvironment=SpringBootTest.WebEnvironment.NONE,properties={"spring.config.name=platform","server.ssl.enabled=false","platform.messaging.schedule-enabled=false","platform.notifications.schedule-enabled=false","platform.file-worker.enabled=false","platform.scan-intake.worker-enabled=false","platform.operations.schedule-enabled=false"})
class SystemAdministratorIntegrationTest {
    @DynamicPropertySource static void isolated(DynamicPropertyRegistry properties) {
        if(!System.getenv("IMS_PLATFORM_DB_URL").matches("jdbc:postgresql://127\\.0\\.0\\.1:(55473|55448)/ims_platform_dev_[0-9]+")) throw new IllegalStateException("仅允许角色或导入模块的独立验收库");
        properties.add("platform.protection.enabled",()->false);
    }
    @Autowired Sql db;
    @Autowired IdentityService identity;
    @Autowired DirectoryService directory;
    @Autowired Commands commands;
    @Autowired ArchiveAuthority archive;
    @Autowired ArchiveCatalogService catalog;
    @Autowired DriveAccessService driveAccess;
    @Autowired DriveDocumentService driveDocuments;
    @Autowired DriveFolders driveFolders;
    @Autowired OrganizationDuties organizationDuties;
    @Autowired PersonnelContinuity continuity;
    @Autowired com.company.platform.production.Production production;
    private Actor admin;
    @BeforeEach void login() {admin=login(System.getenv("IMS_PLATFORM_ADMIN_NO"),System.getenv("IMS_PLATFORM_ADMIN_PASSWORD"));}
    private Actor login(String number,String password) {return identity.authenticate((String)identity.login(Sql.map("employeeNo",number,"password",password),UUID.randomUUID(),"isolated-"+UUID.randomUUID()).get("token"));}
    private UUID person() {
        UUID id=UUID.randomUUID();
        db.update("INSERT INTO iam.user_account(id,employee_no,name,department_id,company_email,password_hash,password_setup_required) VALUES(?,?,?,?,?,?,false)",id,id.toString(),"隔离验证员工",admin.user().get("departmentId"),id+"@biolink.com",Crypto.password("test-password"));
        return id;
    }
    private UUID role(String module,String code) {return (UUID)db.required("SELECT id FROM iam.role WHERE module=? AND code=?",module,code).get("id");}
    private Commands.Context context(UUID target,int version) {
        return context("USER",target,"ASSIGN_ROLES",version);
    }
    private Commands.Context context(String type,UUID target,String action,int version) {
        return context(admin,System.getenv("IMS_PLATFORM_ADMIN_PASSWORD"),type,target,action,version);
    }
    private Commands.Context context(Actor actor,String password,String type,UUID target,String action,int version) {
        String token=(String)identity.reauthenticate(actor,Sql.map("password",password,"purpose","MANAGE","objectIds",List.of(target),"scopeItems",List.of(Sql.map("objectType",type,"objectId",target,"actions",List.of(action)))),UUID.randomUUID()).get("verificationToken");
        return new Commands.Context(actor,UUID.randomUUID(),UUID.randomUUID(),"PUT isolated "+action,token,version);
    }
    private Map<String,Object> assign(Commands.Context context,UUID target,List<Map<String,Object>> roles) {
        var body=Sql.map("roles",roles,"reason","隔离验收","approvalRef","IT-20261030");
        return assign(context,target,body);
    }
    private Map<String,Object> assign(Commands.Context context,UUID target,Map<String,Object> body) {
        return commands.run(context,body,"USER",target,"ASSIGN_ROLES",()->context.actor().require("PLATFORM.ROLES_MANAGE"),()->directory.assignRoles(context,target,body),id->directory.userRoles(context.actor(),id));
    }
    /** 操作人通过真实角色权限取得管理能力，不依赖正在撤销的 IT 或超级管理员身份。 */
    private Actor scopedManager() {
        UUID employee=person();
        for(String module:List.of("PLATFORM","ARCHIVE")) {
            UUID role=UUID.randomUUID();String code="LAST_ADMIN_TEST_"+role;
            db.update("INSERT INTO iam.role(id,module,code,name) VALUES(?,?,?,?)",role,module,code,"管理员撤权验收操作人");
            db.update("INSERT INTO iam.role_permission(role_id,permission_id,scope_policy,effect,changed_by) SELECT ?,id,'COMPANY','ALLOW',? FROM iam.permission WHERE module=? AND code IN (?,?)",role,admin.userId(),module,module+".ROLES_MANAGE","PLATFORM.USERS_MANAGE");
            db.update("INSERT INTO iam.user_role(id,user_id,role_id,valid_from,assigned_by,module,role_code) VALUES(?,?,?,CURRENT_TIMESTAMP,?,?,?)",UUID.randomUUID(),employee,role,admin.userId(),module,code);
        }
        return login(employee.toString(),"test-password");
    }
    /** 调整仅在标注了回滚事务的测试中可见，不改变隔离库既有管理员任职。 */
    private UUID soleAdministrator(String module) {
        String code=module.equals("PLATFORM")?"IT_ADMIN":"SUPER_ADMIN";UUID employee=person();
        db.update("UPDATE iam.user_role SET state='ENDED' WHERE module=? AND role_code=? AND state='ACTIVE'",module,code);
        db.update("INSERT INTO iam.user_role(id,user_id,role_id,valid_from,assigned_by,module,role_code) VALUES(?,?,?,CURRENT_TIMESTAMP,?,?,?)",UUID.randomUUID(),employee,role(module,code),admin.userId(),module,code);
        assertEquals(1,db.count("SELECT count(*) FROM iam.user_role WHERE module=? AND role_code=? AND state='ACTIVE'",module,code));
        return employee;
    }
    /** 待首次设密的员工可先任职，审批入口和明确拒绝仍按现行规则处理。 */
    @Test @Transactional void departmentManagerCanBeConfiguredBeforeFirstLogin() {
        UUID department=UUID.randomUUID();
        db.update("INSERT INTO iam.department(id,code,name) VALUES (?,?,?)",department,department.toString(),"部门负责人验收");
        UUID pending=person(), noAccess=person(), denied=person(), outsider=person();
        var staffRoles=List.of(Sql.map("roleId",role("ARCHIVE","STAFF")));
        for(UUID person:List.of(pending,denied,outsider)) assign(context(person,1),person,staffRoles);
        db.update("UPDATE iam.user_account SET department_id=?,password_setup_required=true WHERE id IN (?,?,?)",department,pending,noAccess,denied);
        db.update("UPDATE iam.user_account SET password_setup_required=true WHERE id=?",outsider);
        db.update("""
            INSERT INTO iam.permission_assignment(id,user_id,permission_id,scope_type,effect,valid_from,granted_by)
            SELECT ?,?,id,'COMPANY','DENY',CURRENT_TIMESTAMP,? FROM iam.permission WHERE code='ARCHIVE.ACCESS'
            """,UUID.randomUUID(),denied,admin.userId());

        var candidates=organizationDuties.candidates(admin,Map.of("dutyType","DEPARTMENT_MANAGER","departmentId",department.toString()));
        var items=(List<?>)candidates.get("items");
        assertEquals(1,items.size());
        assertEquals(pending,((Map<?,?>)items.getFirst()).get("id"));

        var duty=Sql.map("dutyType","DEPARTMENT_MANAGER","userId",pending.toString(),"validFrom",Instant.now().toString());
        var body=Sql.map("duties",List.of(duty),"changeReason","会前配置部门负责人","approvalRef","TEST-PENDING");
        organizationDuties.department(context("DEPARTMENT",department,"MANAGEMENT_DUTIES",1),department,body);
        UUID assignment=(UUID)db.required("SELECT id FROM iam.department_manager WHERE department_id=? AND user_id=? AND duty_type='DEPARTMENT_MANAGER' AND valid_until IS NULL",department,pending).get("id");
        assertEquals(0,db.count("SELECT count(*) FROM iam.session WHERE user_id=?",pending));
        assertEquals(false,db.required("SELECT workflow.assignment_valid('DEPARTMENT',?,?) AS allowed",assignment,pending).get("allowed"));

        db.update("UPDATE iam.user_account SET password_setup_required=false WHERE id=?",pending);
        assertEquals(true,db.required("SELECT workflow.assignment_valid('DEPARTMENT',?,?) AS allowed",assignment,pending).get("allowed"));

        duty.put("userId",denied.toString());
        var rejected=context("DEPARTMENT",department,"MANAGEMENT_DUTIES",2);
        assertEquals(400,assertThrows(ApiFault.class,()->organizationDuties.department(rejected,department,body)).status);
        assertEquals(1,db.count("SELECT count(*) FROM iam.department_manager WHERE id=? AND valid_until IS NULL",assignment));
    }

    @Test @Transactional void lastArchiveAdministratorRoleCanOnlyBeRevokedByPlatformIt() {
        Actor operator=scopedManager();
        UUID target=soleAdministrator("ARCHIVE");Actor subject=login(target.toString(),"test-password");
        var body=Sql.map("roles",List.of());
        var unauthorized=context(operator,"test-password","USER",target,"ASSIGN_ROLES",subject.authVersion());
        assertEquals(403,assertThrows(ApiFault.class,()->assign(unauthorized,target,body)).status);
        assertNotNull(identity.background(subject.sessionId()));
        var ctx=context(target,subject.authVersion());
        assign(ctx,target,body);assign(ctx,target,body);
        assertEquals(0,db.count("SELECT count(*) FROM iam.user_role WHERE user_id=? AND state='ACTIVE'",target));
        assertEquals(1,db.count("SELECT count(*) FROM iam.user_role WHERE user_id=? AND state='ENDED'",target));
        assertThrows(ApiFault.class,()->identity.background(subject.sessionId()));
        assertEquals(1,db.count("SELECT count(*) FROM ops.audit_event WHERE request_id=? AND record_kind='BUSINESS_EVENT' AND action='ASSIGN_ROLES' AND module='ARCHIVE'",ctx.request()));
    }
    /** 顶层目录的行政维护不依赖存储保护；子目录与永久清理仍执行保护检查。 */
    @Test @Transactional void driveItCanMaintainTopLevelDirectoryWithoutStorageProtection() {
        UUID employee=person();
        assign(context(employee,1),employee,List.of(Sql.map("roleId",role("PLATFORM","MEMBER")),
                Sql.map("roleId",role("DRIVE","IT_ADMIN"))));
        Actor driveIt=login(employee.toString(),"test-password");
        assertFalse(driveIt.systemAdministrator());
        UUID department=UUID.randomUUID();
        db.update("INSERT INTO iam.department(id,code,name) VALUES(?,?,?)",department,"DRIVE-"+department,"公盘隔离验收");
        var body=Sql.map("zone","DEPARTMENT_SHARED","departmentId",department.toString(),"name","公盘隔离验收");
        var adminContext=context(driveIt,"test-password","DRIVE_COLLECTION",ApiController.COLLECTION,"CREATE_FOLDER",1);
        UUID folder=(UUID)driveAccess.folder(adminContext,body).get("id");
        assertEquals(1,db.count("SELECT count(*) FROM drive.folder WHERE id=? AND parent_id IS NULL",folder));
        assertEquals(1,db.count("SELECT count(*) FROM ops.audit_event WHERE request_id=? AND record_kind='BUSINESS_EVENT' AND action='CREATE_FOLDER'",adminContext.request()));

        var reason=Sql.map("reason","隔离验收");
        var renamed=driveFolders.change(context(driveIt,"test-password","FOLDER",folder,"RENAME_FOLDER",1),folder,
                Sql.map("name","更名后的公盘目录","reason","隔离验收"),"RENAME_FOLDER");
        assertEquals("更名后的公盘目录",renamed.get("name"));
        var recycled=driveFolders.change(context(driveIt,"test-password","FOLDER",folder,"RECYCLE_FOLDER",2),folder,reason,"RECYCLE_FOLDER");
        assertEquals("RECYCLED",recycled.get("state"));
        var purge=context(driveIt,"test-password","FOLDER",folder,"PURGE_FOLDER",3);
        assertEquals("PROTECTION_PROVIDER_UNAVAILABLE",assertThrows(ApiFault.class,()->driveFolders.change(purge,folder,reason,"PURGE_FOLDER")).code);
        var restored=driveFolders.change(context(driveIt,"test-password","FOLDER",folder,"RESTORE_FOLDER",3),folder,reason,"RESTORE_FOLDER");
        assertEquals("ACTIVE",restored.get("state"));

        var child=Sql.map("parentId",folder.toString(),"zone","DEPARTMENT_SHARED","departmentId",department.toString(),"name","子目录");
        var childContext=context("DRIVE_COLLECTION",ApiController.COLLECTION,"CREATE_FOLDER",1);
        assertEquals("PROTECTION_PROVIDER_UNAVAILABLE",assertThrows(ApiFault.class,()->driveAccess.folder(childContext,child)).code);
        UUID staffId=person();
        assign(context(staffId,1),staffId,List.of(Sql.map("roleId",role("DRIVE","STAFF"))));
        Actor staff=login(staffId.toString(),"test-password");
        var staffContext=context(staff,"test-password","DRIVE_COLLECTION",ApiController.COLLECTION,"CREATE_FOLDER",1);
        assertEquals(403,assertThrows(ApiFault.class,()->driveAccess.folder(staffContext,body)).status);
        var staffRecycle=context(staff,"test-password","FOLDER",folder,"RECYCLE_FOLDER",4);
        assertEquals(403,assertThrows(ApiFault.class,()->driveFolders.change(staffRecycle,folder,reason,"RECYCLE_FOLDER")).status);
    }
    /** 委托建立与撤销保留管理校验，在任负责人按所属部门取得默认上传权。 */
    @Test @Transactional void driveItCanConfigureDelegationWithoutStorageProtection() {
        UUID operator=person(),staffId=person(),managerId=person(),department=UUID.randomUUID(),otherDepartment=UUID.randomUUID();
        assign(context(operator,1),operator,List.of(Sql.map("roleId",role("DRIVE","IT_ADMIN"))));
        assign(context(staffId,1),staffId,List.of(Sql.map("roleId",role("DRIVE","STAFF"))));
        Actor driveIt=login(operator.toString(),"test-password"),staff=login(staffId.toString(),"test-password");
        db.update("INSERT INTO iam.department(id,code,name) VALUES(?,?,?),(?,?,?)",
                department,"DRIVE-"+department,"委托验收部门",otherDepartment,"DRIVE-"+otherDepartment,"其他验收部门");
        db.update("UPDATE iam.user_account SET department_id=? WHERE id=?",department,managerId);
        UUID managerRole=role("DRIVE","DEPARTMENT_MANAGER");
        assign(context(managerId,1),managerId,List.of(Sql.map("roleId",managerRole,"departmentId",department)));
        Actor manager=login(managerId.toString(),"test-password");
        var folderBody=Sql.map("zone","DEPARTMENT_SHARED","departmentId",department,"name","委托验收目录");
        UUID folder=(UUID)driveAccess.folder(context("DRIVE_COLLECTION",ApiController.COLLECTION,"CREATE_FOLDER",1),folderBody).get("id");
        var query=Map.of("folderId",folder.toString());
        assertEquals(false,driveDocuments.documents(manager,query).get("folderCanUpload"));
        UUID duty=UUID.randomUUID();
        db.update("INSERT INTO iam.department_manager(id,department_id,user_id,duty_type,valid_from,change_reason,changed_by) VALUES(?,?,?,'DEPARTMENT_MANAGER',CURRENT_TIMESTAMP,'委托验收',?)",
                duty,department,managerId,admin.userId());
        assertEquals(true,driveDocuments.documents(manager,query).get("folderCanUpload"));
        assertEquals(false,driveDocuments.documents(staff,query).get("folderCanUpload"));
        UUID child=UUID.randomUUID(),otherFolder=UUID.randomUUID();
        db.update("""
                INSERT INTO drive.folder(id,parent_id,zone,department_id,folder_level,name,name_key) VALUES
                (?,?,'DEPARTMENT_INTERNAL',?,'CHILD','本部门资料','本部门资料'),
                (?,NULL,'DEPARTMENT_SHARED',?,'TOP','其他部门资料','其他部门资料')
                """,child,folder,department,otherFolder,otherDepartment);
        assertEquals(true,driveDocuments.documents(manager,Map.of("folderId",child.toString())).get("folderCanUpload"));
        assertEquals(false,driveDocuments.documents(manager,Map.of("folderId",otherFolder.toString())).get("folderCanUpload"));
        var body=Sql.map("departmentId",department,"folderId",folder,"roleId",managerRole,
                "allowedActions",List.of("UPLOAD","FOLDER_MANAGE"),"reason","委托验收");
        var create=context(driveIt,"test-password","DRIVE_COLLECTION",ApiController.COLLECTION,"CREATE_DELEGATION",1);
        UUID delegation=(UUID)driveAccess.delegate(create,body).get("id");
        assertEquals("ACTIVE",db.required("SELECT state FROM drive.delegation WHERE id=?",delegation).get("state"));
        assertEquals(2,((List<?>)directory.effectivePermissions(admin,managerId).get("driveDelegations")).size());
        assertEquals(true,driveDocuments.documents(manager,query).get("folderCanUpload"));
        assertEquals(false,driveDocuments.documents(driveIt,query).get("folderCanUpload"));
        UUID deny=UUID.randomUUID();
        db.update("INSERT INTO drive.resource_grant(id,subject_id,resource_type,resource_id,action,effect,delegation_id,granted_by) VALUES(?,?,'FOLDER',?,'UPLOAD','DENY',?,?)",
                deny,managerId,folder,delegation,admin.userId());
        assertEquals(false,driveDocuments.documents(manager,query).get("folderCanUpload"));
        db.update("UPDATE drive.resource_grant SET state='REVOKED',revoked_by=?,revoked_at=CURRENT_TIMESTAMP,version=version+1 WHERE id=?",admin.userId(),deny);
        var staffRevoke=context(staff,"test-password","DRIVE_DELEGATION",delegation,"REVOKE_DELEGATION",1);
        assertEquals(403,assertThrows(ApiFault.class,()->driveAccess.revokeDelegation(staffRevoke,delegation)).status);
        var stale=context(driveIt,"test-password","DRIVE_DELEGATION",delegation,"REVOKE_DELEGATION",2);
        assertEquals(409,assertThrows(ApiFault.class,()->driveAccess.revokeDelegation(stale,delegation)).status);
        assertEquals("ACTIVE",db.required("SELECT state FROM drive.delegation WHERE id=?",delegation).get("state"));
        var revoke=context(driveIt,"test-password","DRIVE_DELEGATION",delegation,"REVOKE_DELEGATION",1);
        assertEquals("REVOKED",driveAccess.revokeDelegation(revoke,delegation).get("state"));
        assertEquals(List.of(),directory.effectivePermissions(admin,managerId).get("driveDelegations"));
        Actor currentManager=login(managerId.toString(),"test-password");
        assertEquals(true,driveDocuments.documents(currentManager,query).get("folderCanUpload"));
        db.update("UPDATE iam.department_manager SET valid_until=CURRENT_TIMESTAMP WHERE id=?",duty);
        assertEquals(false,driveDocuments.documents(currentManager,query).get("folderCanUpload"));
        assertEquals(2,db.count("SELECT count(*) FROM ops.audit_event WHERE request_id IN (?,?) AND record_kind='BUSINESS_EVENT' AND result='SUCCEEDED'",create.request(),revoke.request()));
    }
    /** 公盘员工能选择尚未建立共享目录的有效部门，人员名册仍受管理权限限制。 */
    @Test @Transactional void driveSharedFilterUsesActiveOrganizationDepartments() {
        UUID employee=person(),active=UUID.randomUUID(),disabled=UUID.randomUUID();
        String prefix="公盘筛选验收"+active;
        db.update("INSERT INTO iam.department(id,code,name,status) VALUES(?,?,?,'ACTIVE'),(?,?,?,'DISABLED')",
                active,"FILTER-"+active,prefix,disabled,"FILTER-"+disabled,prefix+"停用");
        assign(context(employee,1),employee,List.of(Sql.map("roleId",role("PLATFORM","MEMBER")),Sql.map("roleId",role("DRIVE","STAFF"))));
        Actor staff=login(employee.toString(),"test-password"),outsider=login(person().toString(),"test-password");
        var options=Map.of("projection","SELECTOR","purpose","DRIVE_SHARED_FILTER","keyword",prefix);

        var rows=(List<?>)directory.departments(staff,options).get("items");
        assertEquals(1,rows.size());
        var selected=(Map<?,?>)((Map<?,?>)rows.getFirst()).get("selector");
        assertEquals(active,selected.get("id"));
        assertEquals(prefix,selected.get("name"));
        assertEquals(403,assertThrows(ApiFault.class,()->directory.departments(outsider,options)).status);
        assertEquals(403,assertThrows(ApiFault.class,()->directory.departments(staff,Map.of())).status);
        assertEquals(403,assertThrows(ApiFault.class,()->directory.users(staff,options)).status);
    }
    /** 模块管理员可继续办理公盘及档案业务，管理中心角色及组织配置需平台 IT 任职。 */
    @Test @Transactional void moduleAdministratorsKeepBusinessActionsWithoutCentralConfiguration() {
        UUID employee=person();
        assign(context(employee,1),employee,List.of(Sql.map("roleId",role("PLATFORM","MEMBER")),
                Sql.map("roleId",role("DRIVE","IT_ADMIN")),Sql.map("roleId",role("ARCHIVE","SUPER_ADMIN"))));
        Actor operator=login(employee.toString(),"test-password");
        assertFalse(operator.systemAdministrator());
        assertTrue(operator.actions().containsAll(Set.of("DRIVE.ACCESS","DRIVE.ROLES_MANAGE","ARCHIVE.ACCESS","ARCHIVE.PHYSICAL_REVIEW")));
        assertTrue(directory.managedModules(operator).isEmpty());
        for(String module:List.of("PLATFORM","DRIVE","ARCHIVE")) {
            var query=Map.of("module",module);
            assertEquals(403,assertThrows(ApiFault.class,()->directory.roles(operator,query)).status);
            assertEquals(403,assertThrows(ApiFault.class,()->directory.permissions(operator,query)).status);
            assertFalse(directory.roles(admin,query).isEmpty());
        }
        assertEquals(403,assertThrows(ApiFault.class,()->directory.role(operator,role("DRIVE","IT_ADMIN"))).status);
        assertEquals(403,assertThrows(ApiFault.class,()->directory.userRoles(operator,employee)).status);
        assertEquals(403,assertThrows(ApiFault.class,()->organizationDuties.read(operator)).status);
        assertTrue(organizationDuties.read(admin).containsKey("duties"));
    }
    /** 综合角色按原任职生效。历史综合拒绝继续约束新单项，单项拒绝也优先于综合允许。 */
    @Test @Transactional void specialistDutiesRespectExistingAssignmentsAndDenials() {
        UUID employee=person();
        assign(context(employee,1),employee,List.of(
            Sql.map("roleId",role("PLATFORM","COMMUNITY_MANAGER")),
            Sql.map("roleId",role("PLATFORM","COMMUNITY_REVIEW")),
            Sql.map("roleId",role("PLATFORM","PRODUCTION_MANAGER"))));
        var legacy=login(employee.toString(),"test-password");
        assertTrue(legacy.actions().containsAll(Set.of("PLATFORM.COMMUNITY_REVIEW","PLATFORM.COMMUNITY_SUGGESTIONS",
            "PLATFORM.COMMUNITY_CONFIG","PLATFORM.PRODUCTION_BATCH","PLATFORM.PRODUCTION_EQUIPMENT")));
        assertFalse(legacy.actions().contains("PLATFORM.APPROVAL_REASSIGN"));
        assertTrue(admin.actions().contains("PLATFORM.APPROVAL_REASSIGN"));
        db.update("""
            INSERT INTO iam.permission_assignment(id,user_id,permission_id,scope_type,effect,valid_from,granted_by)
            SELECT gen_random_uuid(),?,id,'COMPANY','DENY',CURRENT_TIMESTAMP,? FROM iam.permission
            WHERE code IN ('PLATFORM.COMMUNITY_MANAGE','PLATFORM.PRODUCTION_EQUIPMENT')
            """,employee,admin.userId());
        var restricted=login(employee.toString(),"test-password");
        for (String code : List.of("PLATFORM.COMMUNITY_REVIEW","PLATFORM.COMMUNITY_SUGGESTIONS","PLATFORM.COMMUNITY_CONFIG","PLATFORM.PRODUCTION_EQUIPMENT")) {
            assertFalse(restricted.actions().contains(code));
            assertEquals(false,db.required("SELECT iam.action_enabled(?,?) AS allowed",employee,code).get("allowed"));
        }
        assertTrue(restricted.actions().contains("PLATFORM.PRODUCTION_BATCH"));
        assertEquals(true,db.required("SELECT iam.action_enabled(?,'PLATFORM.PRODUCTION_BATCH') AS allowed",employee).get("allowed"));
    }
    /** 单项岗位走正式人员授权、登录和生产服务。设备维护不附带批次原单或岗位提交资格。 */
    @Test @Transactional void equipmentAndBatchDutiesDoNotGrantEachOther() {
        UUID operator=person(), maintainer=person();
        assign(context(operator,1),operator,List.of(Sql.map("roleId",role("PLATFORM","PRODUCTION_BATCH"))));
        assign(context(maintainer,1),maintainer,List.of(Sql.map("roleId",role("PLATFORM","PRODUCTION_EQUIPMENT"))));
        var equipment=login(maintainer.toString(),"test-password");
        var batches=login(operator.toString(),"test-password");
        assertFalse(batches.actions().contains("PLATFORM.PRODUCTION_SUBMIT"));
        assertEquals(true,production.overview(batches).get("canManage"));
        assertEquals(false,production.overview(equipment).get("canManage"));
        var item=Sql.map("workshop","B33","code","EQ-"+operator,"name","验收设备","nodeName","设备维护","status","EXAMPLE","enabled",false);
        var saved=production.saveEquipment(equipment,UUID.randomUUID(),UUID.randomUUID(),null,item);
        assertTrue(production.equipment(equipment).toString().contains(saved.get("id").toString()));
        assertFalse(production.equipment(batches).toString().contains(saved.get("id").toString()));
        assertEquals(403,assertThrows(ApiFault.class,()->production.saveEquipment(batches,UUID.randomUUID(),UUID.randomUUID(),null,item)).status);
        assertEquals(403,assertThrows(ApiFault.class,()->production.createBatch(equipment,UUID.randomUUID(),UUID.randomUUID(),Map.of())).status);
    }
    /** 查询的允许清单与真实会话一致，能区分个人拒绝、角色授予和平台固定动作。 */
    @Test @Transactional @SuppressWarnings("unchecked")
    void effectivePermissionsFollowTheAuthenticatedAccount() {
        UUID employee=person(), staff=role("ARCHIVE","STAFF");
        long before=((Number)directory.role(admin,staff).get("holderCount")).longValue();
        assign(context(employee,1),employee,List.of(Sql.map("roleId",staff)));
        assertEquals(before+1,((Number)directory.role(admin,staff).get("holderCount")).longValue());
        db.update("""
            INSERT INTO iam.permission_assignment(id,user_id,permission_id,scope_type,effect,valid_from,granted_by)
            SELECT ?,?,id,'COMPANY','DENY',CURRENT_TIMESTAMP,? FROM iam.permission WHERE code='ARCHIVE.ACCESS'
            """,UUID.randomUUID(),employee,admin.userId());
        Actor person=login(employee.toString(),"test-password");
        assertEquals(403,assertThrows(ApiFault.class,()->directory.effectivePermissions(person,admin.userId())).status);
        assertEquals(403,assertThrows(ApiFault.class,()->directory.settingsOverview(person)).status);
        var summary=directory.settingsOverview(admin);
        assertTrue(((Number)summary.get("administrators")).longValue()>=1);
        assertFalse(((List<?>)summary.get("duties")).isEmpty());
        assertFalse(((List<?>)summary.get("changes")).isEmpty());
        for (Actor account:List.of(person,admin)) {
            var result=directory.effectivePermissions(admin,account.userId());
            var actions=(List<Map<String,Object>>)result.get("actions");
            assertEquals(account.actions().stream().sorted().toList(),actions.stream()
                    .filter(a->Boolean.TRUE.equals(a.get("allowed"))).map(a->a.get("code")).toList());
            if (account==person) {
                var access=actions.stream().filter(a->"ARCHIVE.ACCESS".equals(a.get("code"))).findFirst().orElseThrow();
                assertEquals(false,access.get("allowed"));
                assertTrue(((List<String>)access.get("sources")).contains("个人拒绝"));
            } else {
                var management=actions.stream().filter(a->"PLATFORM.ROLES_MANAGE".equals(a.get("code"))).findFirst().orElseThrow();
                assertTrue(((List<String>)management.get("sources")).contains("平台 IT 固定动作"));
            }
        }
        db.update("UPDATE iam.user_account SET password_setup_required=true WHERE id=?",employee);
        assertEquals(List.of(),directory.effectivePermissions(admin,employee).get("actions"));
    }
    /** 用真实任职验证名单、分工、历史差异、撤权后的接手资格和普通员工访问限制。 */
    @Test @Transactional @SuppressWarnings("unchecked")
    void responsibilityUsesCurrentPermissionsAndPreservesAuthorizationHistory() {
        UUID employee=person(), outsider=person(), roleId=role("PLATFORM","COMMUNITY_MANAGER");
        var ctx=context(employee,1);
        assign(ctx,employee,List.of(Sql.map("roleId",roleId)));
        var assigned=login(employee.toString(),"test-password");
        var duty=directory.duties().stream().filter(row->row.get("code").equals("PLATFORM.COMMUNITY_REVIEW")).findFirst().orElseThrow();
        var id=(UUID)duty.get("id");
        var query=Map.of("duty","PLATFORM.COMMUNITY_REVIEW","keyword",employee.toString());
        assertEquals(1L, AccessReview.holders(directory,admin,query).get("total"));
        assertEquals(1L, AccessReview.holders(directory,admin,Map.of("roleId",roleId.toString(),"keyword",employee.toString())).get("total"));
        assertEquals(403,assertThrows(ApiFault.class,()->AccessReview.holders(directory,assigned,query)).status);
        assertEquals(403,assertThrows(ApiFault.class,()->AccessReview.history(directory,assigned,Map.of())).status);
        assertEquals(409,assertThrows(ApiFault.class,()->AccessReview.setContacts(db,directory,id,admin.userId(),Sql.map("principal",outsider))).status);
        assertEquals(400,assertThrows(ApiFault.class,()->AccessReview.setContacts(db,directory,id,admin.userId(),Sql.map("principal",employee,"alternate",employee))).status);
        var contacts=context("COLLECTION",id,"SET_DUTY_CONTACTS",1);
        var body=Sql.map("principal",employee);
        commands.run(contacts,body,"COLLECTION",id,"SET_DUTY_CONTACTS",()->directory.checkModule(admin,"PLATFORM",false),
                ()->AccessReview.setContacts(db,directory,id,admin.userId(),body),key->Sql.map("objectId",key));
        assertTrue(directory.duties().stream().anyMatch(row->id.equals(row.get("id")) && employee.toString().equals(row.get("principalId"))));
        assign(context(employee,2),employee,List.of(Sql.map("roleId",role("PLATFORM","MEMBER"))));
        assertEquals(0L,AccessReview.holders(directory,admin,query).get("total"));
        assertTrue(directory.duties().stream().anyMatch(row->id.equals(row.get("id")) && row.get("principalId")==null));
        var log=AccessReview.history(directory,admin,Map.of("userId",employee.toString(),"requestId",ctx.request().toString()));
        assertEquals(1L,log.get("total"));
        var event=((List<Map<String,Object>>)log.get("items")).getFirst();
        assertEquals("隔离验收",event.get("reason"));
        assertTrue(event.get("targetName").toString().contains(employee.toString()));
        assertTrue(((List<Map<String,Object>>)event.get("changes")).stream().anyMatch(change->
                "COMMUNITY_MANAGER".equals(change.get("code")) && "在任".equals(change.get("after"))));
    }
    /** 历史独立删除任职可以保留，新授或撤去最后一项管理范围时需配套调整。 */
    @Test @Transactional void approvalDeletionRequiresScopeOnChange() {
        UUID employee=person();
        var delete=Sql.map("roleId",role("PLATFORM","APPROVAL_DELETER"));
        var own=Sql.map("roleId",role("PLATFORM","APPROVAL_OWN_MANAGER"));
        assertEquals(400,assertThrows(ApiFault.class,()->assign(context(employee,1),employee,List.of(delete))).status);
        db.update("INSERT INTO iam.user_role(id,user_id,role_id,valid_from,assigned_by,module,role_code) VALUES(?,?,?,CURRENT_TIMESTAMP,?,'PLATFORM','APPROVAL_DELETER')",
                UUID.randomUUID(),employee,delete.get("roleId"),admin.userId());
        assign(context(employee,1),employee,List.of(delete,Sql.map("roleId",role("PLATFORM","MEMBER"))));
        assertTrue(directory.effectivePermissions(admin,employee).get("actions").toString().contains("缺少本人或全部流程管理范围"));
        assign(context(employee,2),employee,List.of(delete,own));
        assertFalse(directory.effectivePermissions(admin,employee).get("actions").toString().contains("缺少本人或全部流程管理范围"));
        assertEquals(400,assertThrows(ApiFault.class,()->assign(context(employee,3),employee,List.of(delete))).status);
        var person=login(employee.toString(),"test-password");
        assertTrue(person.actions().containsAll(Set.of("PLATFORM.APPROVAL_DELETE","PLATFORM.APPROVAL_MANAGE_OWN")));
    }
    @Test @Transactional void lastAdministratorAccountCanBeDisabledWithExistingAuthority() {
        Actor operator=scopedManager();
        for(String module:List.of("PLATFORM","ARCHIVE")) {
            UUID target=soleAdministrator(module);Actor subject=login(target.toString(),"test-password");int version=(int)db.count("SELECT row_version FROM iam.user_account WHERE id=?",target);
            var ctx=context(operator,"test-password","USER",target,"USER_STATUS",version);var body=Sql.map("status","DISABLED","reason","已确认取消最后管理员保护的隔离验收");
            commands.run(ctx,body,"USER",target,"USER_STATUS",()->operator.require("PLATFORM.USERS_MANAGE"),()->directory.status(ctx,target,body),id->Sql.map("objectId",id));
            assertEquals("DISABLED",db.required("SELECT status FROM iam.user_account WHERE id=?",target).get("status"));
            assertEquals(0,db.count("SELECT count(*) FROM iam.user_role WHERE user_id=? AND state='ACTIVE'",target));
            assertThrows(ApiFault.class,()->identity.background(subject.sessionId()));
        }
    }
    @Test @Transactional void lastAdministratorCanTransferWithoutAdministratorCountGate() {
        Actor operator=scopedManager();UUID department=(UUID)db.required("SELECT id FROM iam.department WHERE code='QA'").get("id");
        for(String module:List.of("PLATFORM","ARCHIVE")) {
            UUID target=soleAdministrator(module);Actor subject=login(target.toString(),"test-password");int version=(int)db.count("SELECT row_version FROM iam.user_account WHERE id=?",target);
            var ctx=context(operator,"test-password","USER",target,"CHANGE_DEPARTMENT",version);
            continuity.transfer(ctx,target,Sql.map("targetDepartmentId",department,"approvalRef","ISOLATED-TRANSFER","handoverNote","验证转岗按既有权限回收任职"));
            assertEquals(department,db.required("SELECT department_id FROM iam.user_account WHERE id=?",target).get("department_id"));
            assertEquals(0,db.count("SELECT count(*) FROM iam.user_role WHERE user_id=? AND state='ACTIVE'",target));
            assertEquals(1,db.count("SELECT count(*) FROM iam.department_change WHERE user_id=?",target));
            assertThrows(ApiFault.class,()->identity.background(subject.sessionId()));
        }
    }
    @Test @Transactional void ordinaryEmployeeStillCannotRevokeOrDisableAdministrator() {
        UUID target=soleAdministrator("PLATFORM"),employee=person();Actor operator=login(employee.toString(),"test-password");
        var roles=context(operator,"test-password","USER",target,"ASSIGN_ROLES",1);
        assertEquals(403,assertThrows(ApiFault.class,()->assign(roles,target,Sql.map("roles",List.of()))).status);
        var status=context(operator,"test-password","USER",target,"USER_STATUS",1);var body=Sql.map("status","DISABLED","reason","无权限请求");
        assertEquals(403,assertThrows(ApiFault.class,()->commands.run(status,body,"USER",target,"USER_STATUS",()->operator.require("PLATFORM.USERS_MANAGE"),()->directory.status(status,target,body),id->Sql.map("objectId",id))).status);
        assertEquals("ACTIVE",db.required("SELECT status FROM iam.user_account WHERE id=?",target).get("status"));
        assertEquals(1,db.count("SELECT count(*) FROM iam.user_role WHERE user_id=? AND state='ACTIVE'",target));
    }
    @Test @Transactional void itCanSaveOwnUnchangedRolesWithoutLosingSession() {
        UUID target=soleAdministrator("PLATFORM");Actor subject=login(target.toString(),"test-password");
        var before=db.required("SELECT row_version,auth_version FROM iam.user_account WHERE id=?",target);
        assign(context(subject,"test-password","USER",target,"ASSIGN_ROLES",subject.authVersion()),target,Sql.map("roles",assignedRoles(target)));
        assertEquals(before,db.required("SELECT row_version,auth_version FROM iam.user_account WHERE id=?",target));
        assertTrue(identity.background(subject.sessionId()).systemAdministrator());
    }
    @Test @Transactional void namedItCanUseExplicitBusinessRoles() {
        UUID target=soleAdministrator("PLATFORM");Actor subject=login(target.toString(),"test-password");
        var roles=new ArrayList<>(assignedRoles(target));roles.add(Sql.map("roleId",role("ARCHIVE","STAFF")));roles.add(Sql.map("roleId",role("DRIVE","STAFF")));
        assign(context(subject,"test-password","USER",target,"ASSIGN_ROLES",subject.authVersion()),target,Sql.map("roles",roles));
        assertThrows(ApiFault.class,()->identity.background(subject.sessionId()));
        Actor updated=login(target.toString(),"test-password");assertTrue(updated.systemAdministrator());assertTrue(updated.actions().contains("ARCHIVE.ACCESS"));assertFalse(updated.sharedItBorrower());
        assertEquals(3,db.count("SELECT count(*) FROM iam.user_role WHERE user_id=? AND state='ACTIVE'",target));
    }
    @Test @Transactional void itCanRevokeOwnItIdentityAndOldSessionStops() {
        UUID target=soleAdministrator("PLATFORM");Actor subject=login(target.toString(),"test-password");
        assign(context(subject,"test-password","USER",target,"ASSIGN_ROLES",subject.authVersion()),target,Sql.map("roles",List.of(Sql.map("roleId",role("PLATFORM","MEMBER")))));
        assertThrows(ApiFault.class,()->identity.background(subject.sessionId()));
        Actor updated=login(target.toString(),"test-password");assertFalse(updated.systemAdministrator());assertFalse(updated.actions().contains("PLATFORM.ROLES_MANAGE"));
        assertEquals(0,db.count("SELECT CASE WHEN iam.system_administrator(?) THEN 1 ELSE 0 END",target));
    }
    @Test @Transactional void itCanConfigureAnOrdinaryRoleTheyCurrentlyUse() {
        UUID target=soleAdministrator("PLATFORM"),custom=UUID.randomUUID();String code="IT_USED_"+custom;
        db.update("INSERT INTO iam.role(id,module,code,name) VALUES(?,'PLATFORM',?,?)",custom,code,"IT 同时使用的普通角色");
        db.update("INSERT INTO iam.user_role(id,user_id,role_id,valid_from,assigned_by,module,role_code) VALUES(?,?,?,CURRENT_TIMESTAMP,?,'PLATFORM',?)",UUID.randomUUID(),target,custom,admin.userId(),code);
        Actor subject=login(target.toString(),"test-password");var ctx=context(subject,"test-password","ROLE",custom,"ROLE_PERMISSIONS",1);var body=Sql.map("permissions",List.of());
        commands.run(ctx,body,"ROLE",custom,"ROLE_PERMISSIONS",()->directory.checkModule(subject,"PLATFORM",false),()->directory.rolePermissions(ctx,custom,body),id->Sql.map("objectId",id));
        assertEquals(2,db.count("SELECT row_version FROM iam.role WHERE id=?",custom));assertThrows(ApiFault.class,()->identity.background(subject.sessionId()));
        assertEquals(subject.actions(),login(target.toString(),"test-password").actions());
    }
    @Test @Transactional void nonItManagerStillCannotAssignOrConfigureTheirOwnRoles() {
        Actor operator=scopedManager();var roles=context(operator,"test-password","USER",operator.userId(),"ASSIGN_ROLES",operator.authVersion());
        assertEquals(403,assertThrows(ApiFault.class,()->assign(roles,operator.userId(),Sql.map("roles",List.of(Sql.map("roleId",role("PLATFORM","IT_ADMIN")))))).status);
        UUID used=(UUID)operator.roles().stream().filter(item->item.get("module").equals("PLATFORM")).findFirst().orElseThrow().get("id");
        var ctx=context(operator,"test-password","ROLE",used,"ROLE_PERMISSIONS",1);var body=Sql.map("permissions",List.of());
        assertEquals(403,assertThrows(ApiFault.class,()->commands.run(ctx,body,"ROLE",used,"ROLE_PERMISSIONS",()->directory.checkModule(operator,"PLATFORM",false),()->directory.rolePermissions(ctx,used,body),id->Sql.map("objectId",id))).status);
        assertEquals(1,db.count("SELECT row_version FROM iam.role WHERE id=?",used));assertFalse(identity.background(operator.sessionId()).systemAdministrator());
    }
    /** 每个用例独立部门，使用正式角色分配建立已有档案员身份。 */
    private UUID clerk() {
        UUID employee=person(),department=UUID.randomUUID();
        db.update("INSERT INTO iam.department(id,code,name,parent_id) VALUES(?,?,?,?)",department,"R"+department.toString().substring(0,8),"角色差异验收部门",admin.user().get("departmentId"));db.update("UPDATE iam.user_account SET department_id=? WHERE id=?",department,employee);
        assign(context(employee,1),employee,List.of(Sql.map("roleId",role("PLATFORM","MEMBER")),Sql.map("roleId",role("DRIVE","STAFF")),Sql.map("roleId",role("ARCHIVE","DEPARTMENT_ARCHIVIST"),"departmentId",department)));
        return employee;
    }
    private List<Map<String,Object>> assignedRoles(UUID user) {
        return db.rows("SELECT role_id,department_id FROM iam.user_role WHERE user_id=? AND state='ACTIVE' ORDER BY id",user).stream().map(row->Sql.map("roleId",row.get("role_id"),"departmentId",row.get("department_id"))).toList();
    }
    /** 重现完整表单仅修改公盘：不要求交接，空白依据可提交，其他任职及审计模块保持准确。 */
    @Test void driveOnlyChangePreservesExistingArchivistAndPlatformAssignments() {
        UUID employee=clerk();var before=db.rows("SELECT * FROM iam.user_role WHERE user_id=? AND module<>'DRIVE' ORDER BY id",employee);Actor subject=login(employee.toString(),"test-password");
        var roles=new ArrayList<>(assignedRoles(employee));roles.removeIf(item->item.get("roleId").equals(role("DRIVE","STAFF")));roles.add(Sql.map("roleId",role("DRIVE","DEPARTMENT_MANAGER"),"departmentId",subject.user().get("departmentId")));
        var ctx=context(employee,subject.authVersion());var body=Sql.map("roles",roles);assign(ctx,employee,body);assign(ctx,employee,body);
        assertEquals(before,db.rows("SELECT * FROM iam.user_role WHERE user_id=? AND module<>'DRIVE' ORDER BY id",employee));assertEquals(1,db.count("SELECT count(*) FROM iam.user_role WHERE user_id=? AND module='DRIVE' AND state='ACTIVE' AND role_code='DEPARTMENT_MANAGER' AND approval_ref IS NULL",employee));assertEquals(1,db.count("SELECT count(*) FROM iam.user_role WHERE user_id=? AND module='DRIVE' AND state='ENDED'",employee));assertThrows(ApiFault.class,()->identity.background(subject.sessionId()));
        assertEquals(1,db.count("SELECT count(*) FROM ops.audit_event WHERE request_id=? AND record_kind='BUSINESS_EVENT' AND action='ASSIGN_ROLES' AND module='DRIVE'",ctx.request()));assertEquals(0,db.count("SELECT count(*) FROM ops.audit_event WHERE request_id=? AND record_kind='BUSINESS_EVENT' AND action='ASSIGN_ROLES' AND module<>'DRIVE'",ctx.request()));
    }
    @Test void unchangedRoleSetKeepsSessionsVersionsAndAssignmentHistory() {
        UUID employee=clerk();Actor subject=login(employee.toString(),"test-password");var assignments=db.rows("SELECT * FROM iam.user_role WHERE user_id=? ORDER BY id",employee);var user=db.required("SELECT row_version,auth_version FROM iam.user_account WHERE id=?",employee);var ctx=context(employee,subject.authVersion());
        assign(ctx,employee,Sql.map("roles",assignedRoles(employee).reversed()));
        assertEquals(assignments,db.rows("SELECT * FROM iam.user_role WHERE user_id=? ORDER BY id",employee));assertEquals(user,db.required("SELECT row_version,auth_version FROM iam.user_account WHERE id=?",employee));assertNotNull(identity.background(subject.sessionId()));assertEquals(0,db.count("SELECT count(*) FROM ops.audit_event WHERE request_id=? AND record_kind='BUSINESS_EVENT' AND action='ASSIGN_ROLES'",ctx.request()));
    }
    @Test void addingArchiveStaffRetainsTheUnchangedArchivistAssignment() {
        UUID employee=clerk();var original=db.required("SELECT * FROM iam.user_role WHERE user_id=? AND role_code='DEPARTMENT_ARCHIVIST' AND state='ACTIVE'",employee);var roles=new ArrayList<>(assignedRoles(employee));roles.add(Sql.map("roleId",role("ARCHIVE","STAFF")));
        assign(context(employee,(int)db.count("SELECT auth_version FROM iam.user_account WHERE id=?",employee)),employee,roles);
        assertEquals(original,db.required("SELECT * FROM iam.user_role WHERE id=?",original.get("id")));assertEquals(2,db.count("SELECT count(*) FROM iam.user_role WHERE user_id=? AND module='ARCHIVE' AND state='ACTIVE'",employee));
    }
    @Test void removingArchivistStillRequiresTheDedicatedHandover() {
        UUID employee=clerk();var before=db.rows("SELECT * FROM iam.user_role WHERE user_id=? ORDER BY id",employee);var roles=new ArrayList<>(assignedRoles(employee));roles.removeIf(item->item.get("roleId").equals(role("ARCHIVE","DEPARTMENT_ARCHIVIST")));
        var error=assertThrows(ApiFault.class,()->assign(context(employee,(int)db.count("SELECT auth_version FROM iam.user_account WHERE id=?",employee)),employee,roles));assertEquals(409,error.status);assertTrue(error.getMessage().contains("专用交接流程"));assertEquals(before,db.rows("SELECT * FROM iam.user_role WHERE user_id=? ORDER BY id",employee));
    }
    @Test void ordinaryRoleChangesNeedNoManualEvidenceAndStillValidateLegacyInput() {
        UUID employee=person();assign(context(employee,1),employee,Sql.map("roles",List.of(Sql.map("roleId",role("DRIVE","STAFF"))),"reason","  ","approvalRef",""));
        var roles=List.of(Sql.map("roleId",role("DRIVE","IT_ADMIN")));int version=(int)db.count("SELECT auth_version FROM iam.user_account WHERE id=?",employee);
        assertThrows(ApiFault.class,()->assign(context(employee,version),employee,Sql.map("roles",roles,"reason","长".repeat(1001))));assertThrows(ApiFault.class,()->assign(context(employee,version),employee,Sql.map("roles",roles,"approvalRef",123)));assertEquals(1,db.count("SELECT count(*) FROM iam.user_role WHERE user_id=? AND state='ACTIVE' AND role_code='STAFF'",employee));
        assign(context(employee,version),employee,Sql.map("roles",List.of(Sql.map("roleId",role("PLATFORM","MEMBER")))));
        int nextVersion=(int)db.count("SELECT auth_version FROM iam.user_account WHERE id=?",employee);
        assign(context(employee,nextVersion),employee,Sql.map("roles",List.of(Sql.map("roleId",role("ARCHIVE","STAFF")))));
        assertEquals(1,db.count("SELECT count(*) FROM iam.user_role WHERE user_id=? AND state='ACTIVE' AND module='ARCHIVE' AND role_code='STAFF'",employee));
    }
    @Test void rolePermissionEditingNeedsNoManualEvidence() {
        UUID id=UUID.randomUUID();db.update("INSERT INTO iam.role(id,module,code,name) VALUES(?,'PLATFORM',?,?)",id,"VERIFY_"+id,"隔离角色权限验收");
        UUID permission=(UUID)db.required("SELECT id FROM iam.permission WHERE code='PLATFORM.COMMUNITY_REVIEW'").get("id");
        var body=Sql.map("permissions",List.of(Sql.map("permissionId",permission,"scopePolicy",Sql.map("code","COMPANY"),"effect","ALLOW")));
        var ctx=context("ROLE",id,"ROLE_PERMISSIONS",1);
        commands.run(ctx,body,"ROLE",id,"ROLE_PERMISSIONS",()->admin.require("PLATFORM.ROLES_MANAGE"),()->directory.rolePermissions(ctx,id,body),target->Sql.map("objectId",target));
        assertEquals(1,db.count("SELECT count(*) FROM iam.role_permission WHERE role_id=? AND permission_id=? AND effect='ALLOW'",id,permission));
        assertTrue(AccessReview.history(directory,admin,Map.of("requestId",ctx.request().toString())).get("items").toString().contains("PLATFORM.COMMUNITY_REVIEW"));
    }
    @Test void fixedCompanyAndNineDepartments() {
        assertEquals("BLK27",directory.departments(admin,Map.of()).get("companyCode"));
        String[][] expected={{"AD","行政部"},{"DHS/MEP","安全环保部"},{"YF","研发部"},{"SC","生产运营部"},{"SD","仓储部"},{"QC","质量检定部"},{"QA","质量保证部"},{"PD","采购部"},{"ED","设备项目部"}};
        for(var item:expected) assertEquals(1,db.count("SELECT count(*) FROM iam.department d JOIN iam.department p ON p.id=d.parent_id WHERE d.code=? AND d.name=? AND d.status='ACTIVE' AND p.code='ROOT'",item[0],item[1]));
    }
    @Test void sharedItManagesPlatformAndCannotPerformArchiveBusiness() {
        assertTrue(admin.systemAdministrator());
        assertTrue(admin.sharedItBorrower());
        assertEquals(true,directory.userRoles(admin,admin.userId()).get("itSharedAccount"));
        var roleViews = (List<?>)directory.roles(admin,Map.of("module","PLATFORM","pageSize","100")).get("items");
        assertEquals(Set.of("IT_ADMIN","MEMBER"),roleViews.stream().map(Map.class::cast)
                .filter(role->Boolean.TRUE.equals(role.get("sharedAccountAllowed")))
                .map(role->role.get("code")).collect(java.util.stream.Collectors.toSet()));
        assertTrue(admin.actions().containsAll(Set.of("PLATFORM.USERS_MANAGE","PLATFORM.EVIDENCE_RECORD","ARCHIVE.ROLES_MANAGE","ARCHIVE.PHYSICAL_BORROW","DRIVE.ACCESS")));
        assertTrue(admin.actions().contains("PLATFORM.ANNOUNCEMENTS_MANAGE"));
        assertFalse(archive.role(admin,"SUPER_ADMIN",null));
        assertThrows(ApiFault.class, () -> catalog.options(admin));
        assertEquals(0,db.count("SELECT CASE WHEN archive.catalog_manager(?,?) THEN 1 ELSE 0 END",admin.userId(),admin.user().get("departmentId")));
        var roles=new ArrayList<>(assignedRoles(admin.userId()));
        roles.add(Sql.map("roleId",role("ARCHIVE","SUPER_ADMIN")));
        assertEquals(400,assertThrows(ApiFault.class,()->assign(context(admin.userId(),admin.authVersion()),admin.userId(),roles)).status);
    }
    @Test void canAssignFirstArchiveClerkAndReplayWithoutDuplicates() {
        UUID employee=person(),department=UUID.randomUUID();var ctx=context(employee,1);
        // 每轮独立任职范围，重复运行不会占用上一轮唯一部门档案员名额。
        db.update("INSERT INTO iam.department(id,code,name,parent_id) VALUES(?,?,?,?)",department,"T"+department.toString().substring(0,8),"隔离任职部门",admin.user().get("departmentId"));
        db.update("UPDATE iam.user_account SET department_id=? WHERE id=?",department,employee);
        var roles=List.of(Sql.map("roleId",role("PLATFORM","MEMBER")),Sql.map("roleId",role("DRIVE","STAFF")),Sql.map("roleId",role("ARCHIVE","DEPARTMENT_ARCHIVIST"),"departmentId",department));
        assign(ctx,employee,roles);assign(ctx,employee,roles);
        assertEquals(3,db.count("SELECT count(*) FROM iam.user_role WHERE user_id=? AND state='ACTIVE'",employee));
    }
    @Test void conflictingDriveRolesFailClearlyAndRollback() {
        UUID employee=person();var ctx=context(employee,1);
        ApiFault failure=assertThrows(ApiFault.class,()->assign(ctx,employee,List.of(Sql.map("roleId",role("DRIVE","STAFF")),Sql.map("roleId",role("DRIVE","IT_ADMIN")))));
        assertEquals(409,failure.status);assertTrue(failure.getMessage().contains("一个有效公盘角色"));
        assertEquals(0,db.count("SELECT count(*) FROM iam.user_role WHERE user_id=?",employee));
    }
    @Test void normalEmployeeDoesNotBecomeSystemAdministrator() {
        UUID employee=person();Actor staff=login(employee.toString(),"test-password");
        assertFalse(staff.systemAdministrator());assertFalse(archive.canManage(staff,(UUID)admin.user().get("departmentId")));
        assertThrows(ApiFault.class,()->directory.roles(staff,Map.of("module","ARCHIVE")));
        assertEquals(0,db.count("SELECT CASE WHEN iam.system_administrator(?) THEN 1 ELSE 0 END",employee));
    }
    @Test void endingItRoleRevokesOldSessionAndSqlAuthority() {
        UUID employee=person();assign(context(employee,1),employee,List.of(Sql.map("roleId",role("PLATFORM","IT_ADMIN"))));
        Actor second=login(employee.toString(),"test-password");assertTrue(second.systemAdministrator());
        assign(context(employee,second.authVersion()),employee,List.of(Sql.map("roleId",role("PLATFORM","MEMBER"))));
        assertThrows(ApiFault.class,()->identity.background(second.sessionId()));
        assertEquals(0,db.count("SELECT CASE WHEN iam.system_administrator(?) THEN 1 ELSE 0 END",employee));
        assertFalse(login(employee.toString(),"test-password").systemAdministrator());
    }
    @Autowired com.company.platform.storage.DriveFilePolicy drive;
    /** 在真实目录、委托和个人拒绝下，诊断与公盘的读取结果一致，受限目录不向未列入名单的 IT 泄露名称。 */
    @Test @Transactional void driveDiagnosisChecksBothSidesAndHonorsViewRestrictions() {
        UUID employee=person(),department=UUID.randomUUID(),folder=UUID.randomUUID(),delegation=UUID.randomUUID();
        db.update("INSERT INTO iam.department(id,code,name) VALUES(?,?,?)",department,"D-"+department,"诊断验收部门");
        db.update("UPDATE iam.user_account SET department_id=? WHERE id=?",department,employee);
        assign(context(employee,1),employee,List.of(Sql.map("roleId",role("DRIVE","STAFF"))));
        Actor staff=login(employee.toString(),"test-password");
        db.update("INSERT INTO drive.folder(id,zone,department_id,folder_level,name,name_key) VALUES(?,'DEPARTMENT_SHARED',?,'TOP',?,?)",
                folder,department,folder.toString(),folder.toString());
        db.update("INSERT INTO drive.delegation(id,department_id,folder_id,role_id,allowed_actions,created_by) VALUES(?,?,?,?,'{VIEW,UPLOAD}',?)",
                delegation,department,folder,role("DRIVE","DEPARTMENT_MANAGER"),admin.userId());
        db.update("INSERT INTO drive.resource_grant(id,subject_id,resource_type,resource_id,action,effect,delegation_id,granted_by) VALUES(?,?,'FOLDER',?,'UPLOAD','ALLOW',?,?)",
                UUID.randomUUID(),employee,folder,delegation,admin.userId());
        var search=Map.of("type","FOLDER","keyword",folder.toString());
        assertEquals(403,assertThrows(ApiFault.class,()->DriveDiagnosis.query(db,directory,staff,search)).status);
        assertEquals(1,((List<?>)DriveDiagnosis.query(db,directory,admin,search).get("items")).size());
        var viewers=Map.of("type","FOLDER","resourceId",folder.toString(),"keyword",employee.toString());
        var member=(Map<?,?>)((List<?>)DriveDiagnosis.query(db,directory,admin,viewers).get("items")).getFirst();
        assertEquals(employee,member.get("id"));
        assertEquals(folder,drive.requireFolder(staff,folder,"UPLOAD").get("id"));
        assertEquals(Map.of("allowed",true,"reason","目录个人授权"),member.get("UPLOAD"));

        UUID document=UUID.randomUUID(),object=UUID.randomUUID(),version=UUID.randomUUID();
        db.update("INSERT INTO drive.document(id,folder_id,publishing_department_id,uploaded_by,name,name_key) VALUES(?,?,?,?,?,?)",
                document,folder,department,employee,document.toString(),document.toString());
        var files=Map.of("type","DOCUMENT","keyword",document.toString());
        assertEquals(List.of(),DriveDiagnosis.query(db,directory,admin,files).get("items"));
        db.update("INSERT INTO storage.object(id,module,storage_key,sha256,byte_size,media_type,original_name,object_kind,state,created_by,check_result_ref) VALUES(?,'DRIVE',?,?,1,'text/plain','验收文档','ORIGINAL','READY',?,'TEST')",
                object,object.toString(),"0".repeat(64),employee);
        db.update("INSERT INTO drive.document_version(id,document_id,version_no,object_id,source_type,created_by) VALUES(?,?,1,?,'LOCAL_UPLOAD',?)",
                version,document,object,employee);
        db.update("UPDATE drive.document SET current_version_id=? WHERE id=?",version,document);
        assertEquals(1,((List<?>)DriveDiagnosis.query(db,directory,admin,files).get("items")).size());
        db.update("INSERT INTO drive.resource_grant(id,subject_id,resource_type,resource_id,action,effect,delegation_id,granted_by) VALUES(?,?,'DOCUMENT',?,'VIEW','DENY',?,?)",
                UUID.randomUUID(),employee,document,delegation,admin.userId());
        var direct=Map.of("type","DOCUMENT","resourceId",document.toString(),"userId",employee.toString());
        var blocked=(Map<?,?>)((List<?>)DriveDiagnosis.query(db,directory,admin,direct).get("items")).getFirst();
        for (String action : List.of("VIEW","DOWNLOAD","EDIT")) {
            assertEquals(403,assertThrows(ApiFault.class,()->drive.requireDocument(staff,document,action)).status);
            assertEquals(Map.of("allowed",false,"reason","文件明确禁止查看"),blocked.get(action));
        }
        assertEquals(List.of(),DriveDiagnosis.query(db,directory,admin,
                Map.of("type","DOCUMENT","resourceId",document.toString(),"keyword",employee.toString())).get("items"));
        db.update("INSERT INTO drive.folder_scope(folder_id,mode,members,changed_by) VALUES(?,'NAMED',ARRAY[?]::uuid[],?)",folder,employee,admin.userId());
        assertEquals(List.of(),DriveDiagnosis.query(db,directory,admin,search).get("items"));
        assertEquals(List.of(),DriveDiagnosis.query(db,directory,admin,files).get("items"));
        assertEquals(404,assertThrows(ApiFault.class,()->DriveDiagnosis.query(db,directory,admin,direct)).status);
    }
    @Test @Transactional void itCanReadAndDownloadOtherDepartmentDriveWithoutWriting() {
        UUID folder=UUID.randomUUID(),department=(UUID)db.required("SELECT id FROM iam.department WHERE code='DHS/MEP'").get("id");
        db.update("INSERT INTO drive.folder(id,zone,department_id,folder_level,name,name_key) VALUES(?,'DEPARTMENT_INTERNAL',?,'TOP',?,?)",folder,department,folder.toString(),folder.toString());
        for(String action:List.of("VIEW","DOWNLOAD","UPLOAD","DELETE","MOVE","RESTORE","PURGE","FOLDER_MANAGE","COLLABORATE")) assertEquals(Set.of("VIEW","DOWNLOAD").contains(action)?1:0,db.count("SELECT CASE WHEN drive.can_folder(?,?,?) THEN 1 ELSE 0 END",admin.userId(),folder,action),action);
        // 其他部门的文件由其他员工上传，避免把上传人撤回本人误传的权限算作 IT 管理权限。
        UUID employee=person(),document=UUID.randomUUID();
        db.update("INSERT INTO drive.document(id,folder_id,publishing_department_id,uploaded_by,name,name_key,collaboration_enabled) VALUES(?,?,?,?,?,?,true)",
            document,folder,department,employee,document.toString(),document.toString());
        assertEquals(document,drive.requireDocument(admin,document,"VIEW").get("id"));
        assertEquals(document,drive.requireDocument(admin,document,"DOWNLOAD").get("id"));
        for(String action:List.of("EDIT","DELETE","MOVE","COLLABORATE"))
            assertEquals(403,assertThrows(ApiFault.class,()->drive.requireDocument(admin,document,action)).status,action);
        assertEquals(0,db.count("SELECT CASE WHEN drive.can_folder(?,?,'UPLOAD') THEN 1 ELSE 0 END",employee,folder));
        db.update("UPDATE drive.folder SET state='RECYCLED' WHERE id=?",folder);
        assertEquals(0,db.count("SELECT CASE WHEN drive.can_folder(?,?,'VIEW') THEN 1 ELSE 0 END",admin.userId(),folder));
    }
}
