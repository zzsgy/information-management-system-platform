package com.company.platform.storage;

import com.company.platform.*;
import com.company.platform.production.Production;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 隔离库中走真实会话、权限、单据、双副本与扫描链路；业务事务在每个用例后回滚。 */
@EnabledIfEnvironmentVariable(named="IMS_PRODUCTION_INTEGRATION",matches="yes")
@SpringBootTest(classes={PlatformApplication.class,ProductionIntegrationTest.TestFiles.class},webEnvironment=SpringBootTest.WebEnvironment.NONE,
    properties={"spring.config.name=platform","server.ssl.enabled=false","platform.protection.enabled=false","platform.file-worker.enabled=false"})
@Transactional
class ProductionIntegrationTest {
    private static final UUID SCANNER=UUID.randomUUID();
    private static final byte[] SIGNATURE_FIXTURE="仅用于生产模块测试的样本".getBytes(StandardCharsets.UTF_8);
    @DynamicPropertySource
    static void isolated(DynamicPropertyRegistry r) throws Exception {
        String url=Objects.toString(System.getenv("IMS_PLATFORM_DB_URL"),"");
        // 两个端口均只用于本机隔离验收，库名仍须带本次运行的数字后缀。
        if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:5573[34]/ims_platform_dev_[0-9]+"))throw new IllegalStateException("必须使用独立的生产模块验收库");
        Path base=Path.of(System.getenv("IMS_PRODUCTION_FILE_ROOT"));
        Files.createDirectories(base);
        r.add("platform.storage.primary",()->base.resolve("primary").toString());
        r.add("platform.storage.secondary",()->base.resolve("secondary").toString());
        r.add("platform.scanner.platform-service-id",()->SCANNER.toString());
    }
    /** 只有测试上下文向已隔离目录签发保护许可，病毒检测使用真实 ClamAV 和专用合成签名。 */
    @TestConfiguration(proxyBeanMethods=false)
    static class TestFiles {
        @Bean StorageProtectionPolicy productionTestProtection(){return new StorageProtectionPolicy(){
            public void requireWritable(String module,String action){assertEquals("PLATFORM",module);}
            public void requireReadable(String module){assertEquals("PLATFORM",module);}
        };}
        @Primary @Bean FileScanEngine productionTestScanner() throws Exception {
            Path root=Path.of(System.getenv("IMS_PRODUCTION_FILE_ROOT")),exe=Path.of(System.getenv("IMS_CLAM_TEST_EXE"));
            Path sig=Files.createDirectory(root.resolve("sign-"+UUID.randomUUID())),tmp=Files.createDirectory(root.resolve("scan-"+UUID.randomUUID()));
            Files.writeString(sig.resolve("fixture.hdb"),digest(SIGNATURE_FIXTURE,"MD5")+":"+SIGNATURE_FIXTURE.length+":Production.Sample\n");
            return new ClamFileScanner(exe,sig,tmp,digest(Files.readAllBytes(exe),"SHA-256"),Duration.ofSeconds(30),false)::scan;
        }
    }
    @Autowired DirectoryService directory;
    @Autowired Production production;
    @Autowired Sql db;
    @Autowired IdentityService identity;
    @Autowired UploadService uploads;
    @Autowired UploadAssembly assembly;
    @Autowired FileInspectionService inspection;
    private Actor admin,staff,viewer,other;
    private UUID department;
    private static UUID key(){return UUID.randomUUID();}
    private static String digest(byte[] b,String algorithm) throws Exception {return HexFormat.of().formatHex(MessageDigest.getInstance(algorithm).digest(b));}
    private Actor login(String no,String password){
        return identity.authenticate((String)identity.login(Map.of("employeeNo",no,"password",password),key(),"production-test-"+key()).get("token"));
    }
    private final Map<UUID,String> testPasswords=new HashMap<>();
    private Actor loginAgain(Actor actor){
        return login((String)db.required("SELECT employee_no FROM iam.user_account WHERE id=?",actor.userId()).get("employee_no"),
            testPasswords.get(actor.userId()));
    }
    private Actor user(String role){
        UUID id=key();String no="PROD-"+id,password=Crypto.token();
        db.update("INSERT INTO iam.user_account(id,employee_no,name,department_id,company_email,password_hash,password_setup_required) VALUES(?,?,?,?,?,?,false)",id,no,"隔离员工",department,no+"@biolink.com",Crypto.password(password));
        db.update("INSERT INTO iam.user_role(id,user_id,role_id,valid_from,assigned_by,module,role_code) SELECT ?,?,id,CURRENT_TIMESTAMP,?,module,code FROM iam.role WHERE module='PLATFORM' AND code=?",key(),id,admin.userId(),role);
        testPasswords.put(id,password);
        return login(no,password);
    }
    @BeforeEach void arrange(){
        admin=login(System.getenv("IMS_PLATFORM_ADMIN_NO"),System.getenv("IMS_PLATFORM_ADMIN_PASSWORD"));
        department=key();
        db.update("INSERT INTO iam.department(id,code,name) VALUES(?,?,?)",department,"PR-"+department.toString().substring(0,8),"生产隔离岗位");
        staff=user("PRODUCTION_STAFF");viewer=user("PRODUCTION_VIEWER");other=user("PRODUCTION_STAFF");
    }
    @Autowired com.company.platform.portal.PortalWork portal;

    /** 登记员创建新产品草稿，只有所指派的负责人能在查看权基础上继续编辑和启用。 */
    @Test @SuppressWarnings("unchecked")
    void productDraftAssignmentAndActivation(){
        Actor registrar=user("PRODUCTION_REGISTRAR");
        var people=(List<Map<String,Object>>)production.catalog(registrar).get("people");
        assertEquals("VIEW",people.stream().filter(p->viewer.userId().equals(p.get("id"))).findFirst().orElseThrow().get("ownerAccess"));
        assertEquals("SUBMIT",people.stream().filter(p->staff.userId().equals(p.get("id"))).findFirst().orElseThrow().get("ownerAccess"));
        assertEquals("NONE",people.stream().filter(p->admin.userId().equals(p.get("id"))).findFirst().orElseThrow().get("ownerAccess"));
        var unsupported=Sql.map("name","只读账号-"+key(),"template","B33_WHITE_V1","ownerId",admin.userId());
        assertEquals(400,assertThrows(ApiFault.class,()->production.saveProductDraft(registrar,key(),key(),unsupported)).status);
        var recipe=Sql.map("name","草稿-"+key(),"specification","100 L","template","B33_WHITE_V1","ownerId",viewer.userId());
        assertEquals(403,assertThrows(ApiFault.class,()->production.saveProductDraft(viewer,key(),key(),recipe)).status);
        assertEquals(403,assertThrows(ApiFault.class,()->production.product(viewer,key(),key(),null,recipe)).status);
        assertEquals(403,assertThrows(ApiFault.class,()->production.saveProductDraft(admin,key(),key(),recipe)).status);
        recipe.put("steps",List.of(Map.of("name","缺少编辑所需字段")));
        assertEquals(400,assertThrows(ApiFault.class,()->production.saveProductDraft(registrar,key(),key(),recipe)).status);
        recipe.put("steps",List.of(instructionStep("","")));
        UUID op=key();
        var receipt=production.saveProductDraft(registrar,op,key(),recipe);
        UUID draft=(UUID)receipt.get("id");
        assertEquals(1,receipt.get("version"));
        var overview=production.overview(viewer);
        assertEquals(true,overview.get("canEditProducts"));
        assertEquals(false,overview.get("canRegister"));
        assertEquals(List.of(),production.catalog(viewer).get("products"));
        assertEquals(List.of(),production.catalog(viewer).get("people"));
        assertTrue(production.productDrafts(other).isEmpty());
        Actor manager=user("PRODUCTION_MANAGER");
        assertEquals(404,assertThrows(ApiFault.class,()->production.createBatch(manager,key(),key(),
            Map.of("productId",draft,"productVersion",1))).status);
        var assigned=production.productDrafts(viewer).getFirst();
        assertEquals(draft,assigned.get("id"));
        assertNull(assigned.get("productId"));
        var edit=(Map<String,Object>)assigned.get("body");
        assertEquals("100 L",edit.get("specification"));
        edit.put("draftId",draft);edit.put("draftVersion",1);
        assertEquals(403,assertThrows(ApiFault.class,()->production.saveProductDraft(other,key(),key(),edit)).status);
        assertEquals(400,assertThrows(ApiFault.class,()->production.product(viewer,key(),key(),null,edit)).status);
        assertEquals(1,production.productDrafts(viewer).getFirst().get("version"));
        edit.put("steps",List.of(instructionStep("溶糖","核对琼脂糖用量")));
        assertEquals(2,production.saveProductDraft(viewer,key(),key(),edit).get("version"));
        assertEquals(receipt,production.saveProductDraft(registrar,op,key(),recipe));
        assertEquals(409,assertThrows(ApiFault.class,()->production.product(registrar,key(),key(),null,edit)).status);
        assertEquals(409,assertThrows(ApiFault.class,()->production.discardProductDraft(viewer,key(),key(),draft,Map.of("draftVersion",1))).status);
        edit.put("draftVersion",2);
        assertEquals(403,assertThrows(ApiFault.class,()->production.product(other,key(),key(),null,edit)).status);
        UUID product=(UUID)production.product(viewer,key(),key(),null,edit).get("id");
        assertTrue(production.productDrafts(viewer).isEmpty());
        var published=((List<Map<String,Object>>)production.catalog(viewer).get("products")).getFirst();
        assertEquals(product,published.get("id"));
        assertEquals("100 L",published.get("specification"));
        assertEquals("VIEW",published.get("ownerAccess"));
        assertEquals(true,published.get("canEdit"));
        assertEquals(1,published.get("version"));
    }

    /** 旧产品暂存或放弃不影响已生效的工艺。非登记岗不能转交负责人或认领其他产品。 */
    @Test @SuppressWarnings("unchecked")
    void productRevisionDraftPreservesCurrentRouteAndOwnerScope(){
        Actor registrar=user("PRODUCTION_REGISTRAR");
        var recipe=Sql.map("name","在用产品-"+key(),"template","B33_WHITE_V1","ownerId",viewer.userId(),
            "steps",List.of(instructionStep("溶糖","核对温度")));
        UUID product=(UUID)production.product(registrar,key(),key(),null,recipe).get("id");
        var published=production.catalog(viewer);
        recipe.put("version",1);recipe.put("ownerId",other.userId());
        assertEquals(403,assertThrows(ApiFault.class,()->production.product(viewer,key(),key(),product,recipe)).status);
        assertEquals(403,assertThrows(ApiFault.class,()->production.product(other,key(),key(),product,recipe)).status);
        recipe.put("productId",product);
        assertEquals(403,assertThrows(ApiFault.class,()->production.saveProductDraft(viewer,key(),key(),recipe)).status);
        assertEquals(403,assertThrows(ApiFault.class,()->production.saveProductDraft(other,key(),key(),recipe)).status);
        recipe.put("ownerId",viewer.userId());recipe.put("steps",List.of(instructionStep("乳化","检查转速")));
        UUID draft=(UUID)production.saveProductDraft(viewer,key(),key(),recipe).get("id");
        assertEquals(published,production.catalog(viewer));
        assertEquals(product,production.productDrafts(viewer).getFirst().get("productId"));
        assertEquals(409,assertThrows(ApiFault.class,()->production.saveProductDraft(registrar,key(),key(),recipe)).status);
        assertEquals(403,assertThrows(ApiFault.class,()->production.discardProductDraft(other,key(),key(),draft,Map.of("draftVersion",1))).status);
        production.discardProductDraft(viewer,key(),key(),draft,Map.of("draftVersion",1));
        assertEquals(published,production.catalog(viewer));
        UUID revision=(UUID)production.saveProductDraft(viewer,key(),key(),recipe).get("id");
        recipe.remove("productId");
        assertEquals(409,assertThrows(ApiFault.class,()->production.product(viewer,key(),key(),product,recipe)).status);
        recipe.put("draftId",revision);recipe.put("draftVersion",1);
        assertEquals(400,assertThrows(ApiFault.class,()->production.product(viewer,key(),key(),null,recipe)).status);
        production.product(viewer,key(),key(),product,recipe);
        assertTrue(production.productDrafts(viewer).isEmpty());
        var changed=((List<Map<String,Object>>)production.catalog(viewer).get("products")).getFirst();
        assertEquals(2,changed.get("version"));
        assertEquals("",changed.get("specification"));
        assertEquals(2,db.count("SELECT count(*) FROM portal.production_product_route WHERE product_id=?",product));

        // 登记岗暂存转交时，新负责人须待正式启用后才能开始维护这份在用工艺。
        recipe.remove("draftId");recipe.remove("draftVersion");
        recipe.put("version",2);recipe.put("productId",product);recipe.put("ownerId",other.userId());
        UUID handover=(UUID)production.saveProductDraft(registrar,key(),key(),recipe).get("id");
        assertTrue(production.productDrafts(viewer).isEmpty());
        assertTrue(production.productDrafts(other).isEmpty());
        recipe.remove("productId");recipe.put("draftId",handover);recipe.put("draftVersion",1);
        assertEquals(403,assertThrows(ApiFault.class,()->production.product(other,key(),key(),product,recipe)).status);
        production.product(registrar,key(),key(),product,recipe);
        assertEquals(403,assertThrows(ApiFault.class,()->production.catalog(viewer)).status);
        assertEquals(true,production.overview(other).get("canEditProducts"));
    }

    /** 登记产品和建批后模拟旧台账，通过原交接入口验收代领、异常、消息和待办。 */
    @Test @SuppressWarnings("unchecked")
    void productMaterialHandoverAndNotifications(){
        Actor registrar=user("PRODUCTION_REGISTRAR");
        var recipe=Sql.map("name","试验产品-"+key(),"template","B33_WHITE_V1","ownerId",staff.userId(),"steps",List.of(instructionStep("溶糖","示例参数")));
        assertEquals(403,assertThrows(ApiFault.class,()->production.product(other,key(),key(),null,recipe)).status);
        UUID product=(UUID)production.product(registrar,key(),key(),null,recipe).get("id");
        UUID batch=(UUID)production.createBatch(user("PRODUCTION_MANAGER"),key(),key(),Sql.map("productId",product,"productVersion",1,"batchNo","验收-"+key(),"quantity","100","unit","kg",
            "procedureNo","GY","procedureVersion","A","recordNo","JL","author","制定","approver","批准","reviewer","审核",
            "materials",List.of(Map.of("name","原料","quantity","100","unit","kg")))).get("id");
        db.update("UPDATE portal.production_batch SET entry_mode='LEGACY' WHERE id=?",batch);
        recipe.put("version",1);recipe.put("steps",List.of(instructionStep("乳化","修改后")));
        production.product(registrar,key(),key(),product,recipe);
        var detail=production.detail(staff,batch);
        assertEquals("溶糖",db.required("SELECT name FROM portal.production_node WHERE route_code=? AND stage='prod'",detail.get("executionRoute")).get("name"));
        UUID material=(UUID)((List<Map<String,Object>>)detail.get("materials")).getFirst().get("id");
        var receipt=Sql.map("kind","DISPATCH","occurredAt","2026-12-01T02:00:00Z","documentNo","指令-01","receivers","岗位人员");
        assertEquals(403,assertThrows(ApiFault.class,()->production.job(other,key(),key(),batch,"MATERIAL",receipt)).status);
        production.job(staff,key(),key(),batch,"MATERIAL",receipt);
        receipt.put("kind","RECEIVE");production.job(staff,key(),key(),batch,"MATERIAL",receipt);
        receipt.put("kind","READY");receipt.put("documentNo","备料-01");production.job(staff,key(),key(),batch,"MATERIAL",receipt);
        production.job(staff,key(),key(),batch,"ASSIGN",Map.of("nodeKey","pick","personId",other.userId()));
        receipt.put("kind","HANDOVER");receipt.put("slipPicker","原定领料人");receipt.put("givers","甲、乙");receipt.put("receivers","代领一、代领二");
        receipt.put("note","负责人外出，两人代领");receipt.put("lines",List.of(Map.of("materialId",material,"lot","L01","quantity",60)));
        UUID operation=key();
        var first=production.job(other,operation,key(),batch,"MATERIAL",receipt);
        assertEquals(first,production.job(other,operation,key(),batch,"MATERIAL",receipt));
        var issue=production.job(other,key(),key(),batch,"REPORT",Map.of("nodeKey","pick","description","物料批号待复核"));
        var overview=(List<Map<String,Object>>)production.overview(viewer).get("batches");
        var row=overview.stream().filter(b->batch.equals(b.get("id"))).findFirst().orElseThrow();
        assertEquals("B33_WHITE_V1",row.get("routeCode"));assertEquals("PARTIAL",row.get("pickingState"));
        assertEquals("40",((List<Map<String,Object>>)row.get("materials")).getFirst().get("remaining").toString());
        assertEquals(1,((List<?>)row.get("openIssues")).size());
        assertTrue(portal.tasks(staff,Map.of()).toString().contains(issue.get("id").toString()));
        assertTrue(portal.inbox(staff,Map.of()).toString().contains("物料批号待复核"));
        var events=(List<Map<String,Object>>)production.boardInsights(viewer).get("events");
        assertTrue(events.stream().anyMatch(e->("issue:"+issue.get("id")).equals(e.get("id")) && batch.equals(e.get("batchId"))));
        assertFalse(events.toString().contains("物料批号待复核"));
        assertFalse(events.toString().contains("代领一"));
        assertFalse(portal.inbox(other,Map.of()).toString().contains(issue.get("id").toString()));
        assertEquals("#/production?batch="+batch,portal.readMessage(staff,(UUID)issue.get("id")).get("entry"));
        assertEquals(403,assertThrows(ApiFault.class,()->production.job(other,key(),key(),batch,"DECIDE",Map.of("issueId",issue.get("id"),"decision","继续办理","resolution","已核对"))).status);
        production.job(staff,key(),key(),batch,"DECIDE",Map.of("issueId",issue.get("id"),"decision","暂停跟进","resolution","等待核对"));
        receipt.put("lines",List.of(Map.of("materialId",material,"lot","L01","quantity",40)));
        receipt.put("occurredAt","2026-12-01T06:00:00Z");production.job(other,key(),key(),batch,"MATERIAL",receipt);
        receipt.put("kind","CHECK");receipt.put("documentNo","领料-01");receipt.put("signed",true);
        assertEquals(409,assertThrows(ApiFault.class,()->production.job(other,key(),key(),batch,"MATERIAL",receipt)).status);
        production.job(staff,key(),key(),batch,"DECIDE",Map.of("issueId",issue.get("id"),"decision","继续办理","resolution","核对完成"));
        assertFalse(portal.tasks(staff,Map.of()).toString().contains(issue.get("id").toString()));
        production.job(other,key(),key(),batch,"MATERIAL",receipt);
        var done=production.detail(staff,batch);
        assertEquals("CHECKED",done.get("pickingState"));assertTrue(((List<?>)done.get("openIssues")).isEmpty());
        assertEquals(6,((List<?>)done.get("jobEvents")).size());assertEquals(2,((List<?>)done.get("decisions")).size());
    }

    /** 构造升级前已存在的台账，确认迁移后原单、进度、设备和访问权限仍按原规则处理。 */
    private UUID batch(Actor actor){
        UUID id=key();
        db.update("INSERT INTO portal.production_batch(id,route_code,product_name,batch_no,node_key,created_by) VALUES(?,'B33_WHITE_V1','白球',?,'instruction',?)",id,"测试-"+id,actor.userId());
        db.update("INSERT INTO portal.production_node_event(id,batch_id,node_key,batch_version,equipment,recorded_by) VALUES(?,?,'instruction',1,'',?)",key(),id,actor.userId());
        return id;
    }
    private UUID evidence(Actor actor,UUID id,String node,String number,String result,UUID upload){
        return (UUID)production.submit(actor,key(),key(),id,Sql.map("nodeKey",node,"documentType","现场单据","documentNo",number,"result",result,"uploadId",upload)).get("id");
    }
    private Map<String,Object> node(UUID id,String key){return Map.of("nodeKey",key,"equipment","","version",production.detail(admin,id).get("version"));}
    /** 生产中心和经营大屏读取同一套样本。重新调用导入时保留岗位后续作的登记。 */
    @Test @SuppressWarnings("unchecked")
    void trialBatchesKeepTheirHistoryAlarmsAndExistingBusinessData() {
        var manager=user("PRODUCTION_MANAGER");
        UUID real = batch(manager);
        var overview = production.overview(viewer);
        var batches = ((List<Map<String,Object>>)overview.get("batches")).stream()
                .filter(row -> Boolean.TRUE.equals(row.get("isSample"))).toList();
        assertEquals(10, batches.size());
        assertEquals(5, batches.stream().filter(row -> "B33".equals(row.get("workshop"))).count());
        assertEquals(1, batches.stream().filter(row -> "stored".equals(row.get("stage"))).count());
        assertEquals(133, batches.stream().mapToInt(row -> ((List<?>)production.detail(viewer,(UUID)row.get("id")).get("history")).size()).sum());
        assertEquals(24, batches.stream().mapToInt(row -> ((List<?>)production.detail(admin,(UUID)row.get("id")).get("submissions")).size()).sum());
        var crossShop = batches.stream().filter(row -> "试用-成品-007".equals(row.get("batchNo"))).findFirst().orElseThrow();
        assertEquals("B33", crossShop.get("workshop"));
        assertEquals("B15 分装间", crossShop.get("location"));
        var alarms = production.equipmentAlarms(admin,null).stream()
                .filter(row -> Boolean.TRUE.equals(row.get("sampleAlarm"))).toList();
        assertEquals(5, alarms.size());
        assertEquals(4, alarms.stream().filter(row -> Boolean.TRUE.equals(row.get("active"))).count());
        assertEquals(1, alarms.stream().filter(row -> row.get("batchId")==null).count());
        var fillingAlarm = alarms.stream().filter(row -> crossShop.get("id").equals(row.get("batchId"))).findFirst().orElseThrow();
        assertEquals("B15", fillingAlarm.get("workshop"));
        assertEquals("重量", fillingAlarm.get("instrument"));
        production.resolve(manager,key(),key(),(UUID)fillingAlarm.get("id"),Map.of());
        db.rows("SELECT portal.install_production_trial_batches(?)",admin.userId());
        assertEquals(10, db.count("SELECT count(*) FROM portal.production_batch WHERE is_sample"));
        assertEquals(3, db.count("SELECT count(*) FROM portal.production_alarm WHERE is_sample AND resolved_at IS NULL"));
        assertEquals(133, db.count("SELECT count(*) FROM portal.production_node_event e JOIN portal.production_batch b ON b.id=e.batch_id WHERE b.is_sample"));
        assertEquals(24, db.count("SELECT count(*) FROM portal.production_submission s JOIN portal.production_batch b ON b.id=s.batch_id WHERE b.is_sample"));
        assertEquals(false, production.detail(viewer,real).get("isSample"));
        assertEquals("instruction", production.detail(viewer,real).get("nodeKey"));
    }
    private record RunFixture(UUID batch,UUID machine,UUID point,UUID form,UUID repeat,UUID once,UUID qc) {}
    /** 走产品登记和建批接口。两道同名工序使用不同编码，检验表不能充当普通生产表。 */
    private RunFixture createRunFixture(){return createRunFixture("B33_WHITE_V1");}
    private RunFixture createRunFixture(String template){
        var manager=user("PRODUCTION_MANAGER");
        UUID machine=(UUID)production.saveEquipment(manager,key(),key(),null,Sql.map("workshop",template.substring(0,3),"code","SIM-"+key(),"name","模拟设备",
            "nodeName","模拟工序","enabled",true,"status","EXAMPLE","points",List.of(Map.of("tag","SIM-01","confirmed",true),Map.of("tag","SIM-02","confirmed",false)))).get("id");
        var metrics=List.of(Map.of("code","N","name","示例读数","valueType","NUMBER","unit","kg","mode","MULTI","operationCode","DO"),
            Map.of("code","T","name","备注","valueType","TEXT","mode","ONCE","operationCode","DO"));
        var forms=List.of(Sql.map("code","F","name","记录表","metrics",metrics),
            Sql.map("code","Q","name","检验表","metrics",metrics,"testPoints",List.of(Map.of("code","Q1","name","送检"))));
        var operations=List.of(Map.of("code","DO","name","采集"));
        var steps=List.of(Sql.map("name","模拟工序","displayNo","05","stepCode","A","equipmentIds",List.of(machine),"forms",forms,"operations",operations),
            Sql.map("name","模拟工序","displayNo","11","stepCode","B","equipmentIds",List.of(),"forms",forms,"operations",operations));
        var product=production.product(user("PRODUCTION_REGISTRAR"),key(),key(),null,Sql.map(
            "name","阶段三-"+key(),"template",template,"ownerId",staff.userId(),"steps",steps)).get("id");
        UUID batch=(UUID)production.createBatch(manager,key(),key(),Sql.map("productId",product,"productVersion",1,"batchNo","批-"+key(),
            "quantity","1","unit","kg","procedureNo","GY","procedureVersion","01","recordNo","JL","author","制定","approver","批准","reviewer","审核",
            "materials",List.of(Map.of("name","物料","quantity","1","unit","kg")))).get("id");
        var detail=production.detail(staff,batch);
        assertEquals("STRUCTURED",detail.get("entryMode"));
        var fields=db.rows("""
            SELECT f.id AS form,m.id FROM portal.production_form f JOIN portal.production_metric m ON m.form_id=f.id
            WHERE f.route_code=? AND f.node_key='step_4' ORDER BY f.code,m.sort_order
            """,detail.get("executionRoute"));
        UUID point=(UUID)db.required("SELECT id FROM portal.production_equipment_point WHERE equipment_id=? AND confirmed",machine).get("id");
        return new RunFixture(batch,machine,point,(UUID)fields.getFirst().get("form"),(UUID)fields.getFirst().get("id"),
            (UUID)fields.get(1).get("id"),(UUID)fields.get(2).get("form"));
    }
    private void pickMaterials(UUID batch){
        var material=db.required("SELECT id FROM portal.production_material WHERE batch_id=?",batch).get("id");
        for(var kind:List.of("DISPATCH","RECEIVE","READY","HANDOVER","CHECK"))
            production.job(staff,key(),key(),batch,"MATERIAL",Sql.map("kind",kind,"occurredAt","2026-12-01T01:00:00Z","receivers","隔离员工",
                "givers","甲","documentNo","凭据01","slipPicker","隔离员工","signed",true,"lines",List.of(Map.of("materialId",material,"lot","L1","quantity",1))));
    }
    private UUID execute(Actor actor,UUID target,String action,Map<String,Object> input){
        return (UUID)production.execution(actor,key(),key(),target,action,input).get("id");
    }
    private Map<String,Object> starting(RunFixture f){
        return Sql.map("nodeKey","step_4","batchVersion",production.detail(staff,f.batch()).get("version"),
            "startedAt","2026-12-01T02:00:00Z","equipmentId",f.machine());
    }
    /** 送检人来自纸单。已送检的第二张单可在生产锁定后回填，复检独立编号。 */
    @Test void qualityRequestsKeepEachRoundAndCorrection(){
        var f=createRunFixture();
        pickMaterials(f.batch());
        var run=execute(staff,f.batch(),"START",starting(f));
        UUID point=(UUID)db.required("SELECT id FROM portal.production_test_point WHERE form_id=?",f.qc()).get("id");
        UUID metric=(UUID)db.required("SELECT id FROM portal.production_metric WHERE form_id=? AND code='N'",f.qc()).get("id");
        var input=Sql.map("pointId",point,"runVersion",1,"senderName","员工A","sentAt","2026-12-01T02:03:00Z");
        assertEquals(403,assertThrows(ApiFault.class,()->execute(other,run,"REQUEST",input)).status);
        UUID op=key();
        var first=production.execution(staff,op,key(),run,"REQUEST",input);
        assertEquals(first,production.execution(staff,op,key(),run,"REQUEST",input));
        UUID q=(UUID)first.get("id");
        input.put("runVersion",2);
        var sender=db.required("SELECT sender_name,recorded_by FROM portal.production_test_request WHERE id=?",q);
        assertEquals("员工A",sender.get("sender_name"));
        assertEquals(staff.userId(),sender.get("recorded_by"));
        var second=execute(staff,run,"REQUEST",input);
        var report=Sql.map("runVersion",3,"reportNo","质检01","conclusion","待复核","finishedAt","2026-12-01T02:10:00Z",
            "values",List.of(Map.of("metricId",metric,"value","0")));
        var round=execute(staff,q,"ROUND",report);
        assertEquals(409,assertThrows(ApiFault.class,()->execute(staff,q,"ROUND",report)).status);
        report.put("runVersion",4);report.put("reportNo","复检02");report.put("conclusion","复检完成");
        execute(staff,q,"ROUND",report);
        assertEquals(2,db.count("SELECT count(*) FROM portal.production_test_round WHERE request_id=?",q));
        assertEquals(0,db.count("SELECT count(*) FROM portal.production_test_round WHERE request_id=?",second));
        execute(staff,run,"FINISH",Map.of("runVersion",5,"endedAt","2026-12-01T02:05:00Z"));
        report.put("runVersion",6);report.put("reportNo","第二次送样报告");
        execute(staff,second,"ROUND",report);
        report.put("runVersion",7);report.put("reason","更正纸单抄录");report.put("reportNo","更正01");
        report.put("values",List.of(Map.of("metricId",metric,"value","1.75")));
        assertEquals(403,assertThrows(ApiFault.class,()->execute(staff,round,"CORRECT_ROUND",report)).status);
        var special=user("PRODUCTION_CORRECT");
        setScope(special,"PRODUCTION_CORRECT",List.of("CORRECT:B33"));
        var editor=loginAgain(special);
        execute(editor,round,"CORRECT_ROUND",report);
        execute(editor,q,"CORRECT_REQUEST",Sql.map("senderName","员工B","sentAt",input.get("sentAt"),"runVersion",8,"reason","核实送样人"));
        var book=production.recordBook(staff,f.batch()).get("quality").toString();
        for(String value:List.of("员工A","员工B","更正01","复检02","第二次送样报告","1.75","更正纸单抄录"))assertTrue(book.contains(value),value);
        assertEquals(List.of(),production.recordBook(other,f.batch()).get("quality"));
        assertNull(production.detail(viewer,f.batch()).get("qcResult"));
        assertEquals(0,db.count("SELECT count(*) FROM portal.production_evaluation e JOIN portal.production_reading r ON r.id=e.reading_id WHERE r.run_id=?",run));
        assertEquals(2,db.count("SELECT count(*) FROM portal.production_reading_revision v JOIN portal.production_reading r ON r.id=v.reading_id WHERE r.round_id=?",round));
        input.put("runVersion",9);
        assertEquals(409,assertThrows(ApiFault.class,()->execute(staff,run,"REQUEST",input)).status);
    }

    private Map<String,Object> nextForm(UUID batch,String key){
        return Sql.map("nodeKey",key,"batchVersion",production.detail(staff,batch).get("version"),"occurredAt","2026-12-01T04:00:00Z","personName","员工C");
    }
    private UUID finishedBatch(String template){
        var f=createRunFixture(template);
        pickMaterials(f.batch());
        var run=execute(staff,f.batch(),"START",starting(f));
        execute(staff,run,"FINISH",Map.of("runVersion",1,"endedAt","2026-12-01T02:05:00Z"));
        var start=starting(f);
        start.put("equipmentId",null);start.put("nodeKey","step_5");start.put("startedAt","2026-12-01T02:06:00Z");
        var second=execute(staff,f.batch(),"START",start);
        execute(staff,second,"FINISH",Map.of("runVersion",1,"endedAt","2026-12-01T03:00:00Z"));
        return f.batch();
    }
    /** B33 两种来源均由 B15 接收，同一份批次记录贯穿全检、放行和入库。 */
    @ParameterizedTest
    @ValueSource(strings={"B33_WHITE_V1","B33_FINISHED_V1"})
    void b33HandoffPreservesBatchAndFinalReportMustBeConfirmed(String template){
        var batch=finishedBatch(template);
        var batchNo=production.detail(staff,batch).get("batchNo");
        var receiver=user("PRODUCTION_CREATE");
        setScope(receiver,"PRODUCTION_CREATE",List.of("ENTRY:B15"));
        db.update("""
            INSERT INTO iam.user_role(id,user_id,role_id,valid_from,assigned_by,module,role_code)
            SELECT ?,?,id,CURRENT_TIMESTAMP,?,module,code FROM iam.role WHERE module='PLATFORM' AND code='PRODUCTION_STAFF'
            """,key(),receiver.userId(),admin.userId());
        var b15=loginAgain(receiver);
        assertEquals(409,assertThrows(ApiFault.class,()->execute(b15,batch,"RECEIVE",nextForm(batch,"transfer"))).status);
        execute(staff,batch,"SEND",nextForm(batch,"transfer"));
        assertEquals(403,assertThrows(ApiFault.class,()->execute(staff,batch,"RECEIVE",nextForm(batch,"transfer"))).status);
        assertEquals(409,assertThrows(ApiFault.class,()->execute(b15,batch,"ADVANCE",nextForm(batch,"settle"))).status);
        var receipt=nextForm(batch,"transfer");
        assertEquals(batch,execute(b15,batch,"RECEIVE",receipt));
        assertEquals(409,assertThrows(ApiFault.class,()->execute(b15,batch,"RECEIVE",receipt)).status);
        for(var key:List.of("settle","blend","fill"))execute(b15,batch,"ADVANCE",nextForm(batch,key));
        assertEquals(403,assertThrows(ApiFault.class,()->execute(b15,batch,"ADVANCE",nextForm(batch,"quarantine"))).status);
        assertTrue(production.recordBook(b15,batch).get("delivery").toString().contains("receivedAt"));
        assertEquals(1,db.count("SELECT count(*) FROM portal.production_handoff WHERE batch_id=? AND received_by=?",batch,b15.userId()));
        confirmAndStore(batch,batchNo,"B33");
    }

    /** B15 自产无跨车间移交，干粉路线与浆料路线的分装环节不同。 */
    @ParameterizedTest
    @ValueSource(strings={"B15_AFFINITY_V1","B15_HAP_V1"})
    void b15LocalReceiptFollowsItsOwnRoute(String template){
        var batch=finishedBatch(template);
        var batchNo=production.detail(staff,batch).get("batchNo");
        assertEquals(409,assertThrows(ApiFault.class,()->execute(staff,batch,"SEND",nextForm(batch,"transfer"))).status);
        execute(staff,batch,"RECEIVE",nextForm(batch,"transfer"));
        assertEquals(0,db.count("SELECT count(*) FROM portal.production_handoff WHERE batch_id=?",batch));
        if(template.equals("B15_AFFINITY_V1")){
            assertEquals(409,assertThrows(ApiFault.class,()->execute(staff,batch,"ADVANCE",nextForm(batch,"fill"))).status);
            for(var key:List.of("settle","blend"))execute(staff,batch,"ADVANCE",nextForm(batch,key));
        }else{
            assertEquals(409,assertThrows(ApiFault.class,()->execute(staff,batch,"ADVANCE",nextForm(batch,"settle"))).status);
        }
        execute(staff,batch,"ADVANCE",nextForm(batch,"fill"));
        confirmAndStore(batch,batchNo,"B15");
    }

    private void confirmAndStore(UUID batch,Object batchNo,String workshop){
        for(var key:List.of("quarantine","qc"))execute(staff,batch,"ADVANCE",nextForm(batch,key));
        var receipt=nextForm(batch,"qc");
        var qc=db.required("""
            SELECT s.id,p.id AS point FROM portal.production_step_run s JOIN portal.production_form f ON f.route_code=s.route_code AND f.node_key=s.node_key
            JOIN portal.production_test_point p ON p.form_id=f.id WHERE s.batch_id=? AND s.node_key='qc'
            """,batch);
        UUID request=execute(staff,(UUID)qc.get("id"),"REQUEST",Sql.map("pointId",qc.get("point"),"runVersion",1,"senderName","员工D","sentAt",receipt.get("occurredAt")));
        var round=execute(staff,request,"ROUND",Sql.map("reportNo","QC-01","conclusion","合格","finishedAt",receipt.get("occurredAt"),"runVersion",2));
        var submission=db.required("SELECT submission_id FROM portal.production_test_round WHERE id=?",round).get("submission_id");
        var version=production.detail(staff,batch).get("version");
        assertEquals(409,assertThrows(ApiFault.class,()->execute(staff,batch,"ADVANCE",nextForm(batch,"release"))).status);
        var otherDoc=db.required("SELECT id FROM portal.production_submission WHERE batch_id=? AND node_key='qc' AND document_no=''",batch).get("id");
        assertEquals(404,assertThrows(ApiFault.class,()->production.confirmQc(staff,key(),key(),batch,Map.of("submissionId",otherDoc,"version",version))).status);
        production.confirmQc(staff,key(),key(),batch,Map.of("submissionId",submission,"version",version));
        for(String key:List.of("release","stored")){
            var form=nextForm(batch,key);
            assertEquals(400,assertThrows(ApiFault.class,()->execute(staff,batch,"ADVANCE",form)).status);
            form.put("documentNo",key+"01");
            execute(staff,batch,"ADVANCE",form);
        }
        var result=production.detail(staff,batch);
        assertEquals("stored",result.get("nodeKey"));assertEquals("QC-01",result.get("qcDocumentNo"));
        assertEquals(workshop,result.get("workshop"));assertEquals(batchNo,result.get("batchNo"));
        var batches=(List<?>)production.overview(viewer).get("batches");
        assertEquals(1,batches.stream().filter(b->batch.equals(((Map<?,?>)b).get("id"))).count());
        assertEquals(0,db.count("SELECT count(*) FROM portal.production_step_run WHERE batch_id=? AND state='OPEN'",batch));
    }

    private Actor leader(String role,String site){
        var actor=user(role);
        setScope(actor,role,List.of("LEADER:"+site));
        return loginAgain(actor);
    }

    /** 不同工序、单位、项目和工艺版本的同名测量不能混画。跨上海午夜的建批日期包含首尾两天。 */
    @Test @SuppressWarnings("unchecked")
    void leaderTrendsCompareOnlyCompatibleMetricsAndKeepMissingBatches(){
        var registrar=user("PRODUCTION_REGISTRAR");
        var manager=user("PRODUCTION_MANAGER");
        var leader=leader("PRODUCTION_RULE","B33");
        var remote=leader("PRODUCTION_LEADER_VIEW","B15");
        var sugar=instructionStep("溶糖","");
        var emulsion=instructionStep("乳化","");
        emulsion.put("stepCode","EM");emulsion.put("displayNo","02");
        var fields=List.of(
            Map.of("code","T1","name","开始温度","operationCode","DO","inputType","NUMBER","unit","℃","project","温度","mode","MULTI"),
            Map.of("code","T2","name","结束温度","operationCode","DO","inputType","NUMBER","unit","℃","project","温度","mode","ONCE"),
            Map.of("code","T3","name","其他单位","operationCode","DO","inputType","NUMBER","unit","K","project","温度","mode","ONCE"),
            Map.of("code","T4","name","环境温度","operationCode","DO","inputType","NUMBER","unit","℃","project","环境","mode","ONCE"));
        for(var step:List.of(sugar,emulsion))step.put("forms",List.of(Sql.map("code","F","name","过程记录","metrics",fields)));
        var recipe=Sql.map("name","多项对比-"+key(),"template","B33_WHITE_V1","ownerId",staff.userId(),"steps",List.of(sugar,emulsion));
        UUID product=(UUID)production.product(registrar,key(),key(),null,recipe).get("id");
        var batches=new ArrayList<UUID>();
        for(int i=0;i<3;i++){
            UUID batch=(UUID)production.createBatch(manager,key(),key(),Sql.map("productId",product,"productVersion",1,
                "batchNo","测试-"+i,"quantity","1","unit","kg","procedureNo","GY","procedureVersion","01","recordNo","JL",
                "author","制定","approver","批准","reviewer","审核","materials",List.of(Map.of("name","物料","quantity","1","unit","kg")))).get("id");
            db.update("UPDATE portal.production_batch SET created_at=timestamptz '2026-11-30 15:59:00Z'+?*interval '1 minute' WHERE id=?",i,batch);
            batches.add(batch);
        }
        recipe.put("version",1);
        production.product(registrar,key(),key(),product,recipe);
        var catalog=((List<Map<String,Object>>)production.leaderRules(leader).get("metrics")).stream()
            .filter(m->product.equals(m.get("productId"))).toList();
        var original=catalog.stream().filter(m->Integer.valueOf(1).equals(m.get("productVersion"))).toList();
        assertEquals(8,original.size());
        assertEquals("2026-11-30T16:01:00Z",original.getFirst().get("lastBatchAt"));
        assertEquals("温度",original.getFirst().get("project"));
        assertEquals("溶糖",original.getFirst().get("operationName"));
        var first=(UUID)original.getFirst().get("id");
        var second=(UUID)original.get(1).get("id");
        var ids=List.of(first,second);
        var changed=catalog.stream().filter(m->Integer.valueOf(2).equals(m.get("productVersion"))).findFirst().orElseThrow();
        for(var mix:List.of(original.get(2),original.get(3),original.get(4),changed)){
            var mixed=List.of(first,(UUID)mix.get("id"));
            assertEquals(400,assertThrows(ApiFault.class,()->production.leaderTrends(leader,mixed,3,null,null,null,"ALL")).status);
        }
        assertEquals(403,assertThrows(ApiFault.class,()->production.leaderTrends(staff,ids,3,null,null,null,"ALL")).status);
        assertEquals(404,assertThrows(ApiFault.class,()->production.leaderTrends(remote,ids,3,null,null,null,"ALL")).status);
        assertEquals(400,assertThrows(ApiFault.class,()->production.leaderTrends(leader,ids,31,null,null,null,"ALL")).status);
        var day=LocalDate.of(2026,12,1);
        assertEquals(400,assertThrows(ApiFault.class,()->production.leaderTrends(leader,ids,3,day,day.minusDays(1),null,"ALL")).status);
        assertEquals(4,production.leaderTrends(leader,ids,3,day,day,null,"ALL").size());
        assertTrue(production.leaderTrends(leader,ids,3,day,day,batches.getFirst(),"ALL").isEmpty());
        assertEquals(batches.subList(0,2),production.leaderTrends(leader,List.of(first),2,null,null,batches.get(1),"ALL")
            .stream().map(r->r.get("batchId")).toList());
        assertEquals(batches.getLast(),production.leaderTrends(leader,ids,1,null,null,null,"ALL").getFirst().get("batchId"));

        var rule=Sql.map("metricId",first,"version",0,"enabled",true,"standardValue","101","highLimit","100","severeHigh","120");
        assertEquals(400,assertThrows(ApiFault.class,()->production.saveRule(leader,key(),key(),rule)).status);
        rule.put("standardValue","95");
        production.saveRule(leader,key(),key(),rule);
        UUID batch=batches.getFirst();
        pickMaterials(batch);
        var run=execute(staff,batch,"START",Sql.map("nodeKey","step_4","batchVersion",production.detail(staff,batch).get("version"),
            "startedAt","2026-12-01T02:00:00Z"));
        var reading=execute(staff,run,"RECORD",Sql.map("operationCode","DO","runVersion",1,"measuredAt","2026-12-01T02:05:00Z",
            "values",List.of(Map.of("metricId",first,"value","99"))));
        execute(staff,run,"RECORD",Sql.map("operationCode","DO","runVersion",2,"measuredAt","2026-12-01T02:02:00Z",
            "values",List.of(Map.of("metricId",first,"value","92"),Map.of("metricId",second,"value","0"))));
        // 调整规则后修订较晚的实测，仍按 V1 判定，较早的补录也不会覆盖较晚的读数。
        rule.put("version",1);rule.put("standardValue","125");rule.put("highLimit","150");rule.remove("severeHigh");
        production.saveRule(leader,key(),key(),rule);
        execute(staff,reading,"REVISE",Sql.map("rev",1,"reason","核对原始记录","measuredAt","2026-12-01T02:05:00Z","value","130"));
        var trends=production.leaderTrends(leader,ids,3,null,null,null,"ALL");
        assertEquals(6,trends.size());
        var latest=trends.stream().filter(r->first.equals(r.get("metricId"))).findFirst().orElseThrow();
        assertEquals("130",latest.get("value"));
        assertEquals(2,latest.get("count"));
        assertEquals(2,latest.get("rev"));
        assertEquals("95",latest.get("standardValue"));
        assertEquals("100",latest.get("highLimit"));
        assertEquals(1,latest.get("ruleVersion"));
        assertEquals("HIGH",latest.get("outcome"));
        assertEquals(true,latest.get("severe"));
        assertEquals("NEW",latest.get("alertStatus"));
        assertEquals("95",production.leaderAlert(leader,(UUID)latest.get("alertId")).get("standardValue"));
        var zero=trends.stream().filter(r->second.equals(r.get("metricId"))).findFirst().orElseThrow();
        assertEquals("0",zero.get("value"));
        assertEquals("NO_RULE",zero.get("outcome"));
        assertNull(trends.getLast().get("value"));
        assertNull(trends.getLast().get("outcome"));
        assertEquals(0,trends.getLast().get("count"));
        assertFalse(production.trends(staff,first,batch).toString().contains("standardValue"));
    }

    /** 取值只影响曲线。最大值指向触发预警的那次实测，平均值没有单条实测的时间、判定或位号。 */
    @Test @SuppressWarnings("unchecked")
    void trendChoicesAreVersionedAndNeverReplaceProductionReadings(){
        var registrar=user("PRODUCTION_REGISTRAR");
        var leader=leader("PRODUCTION_RULE","B33");
        var step=instructionStep("溶糖","");
        var metrics=new ArrayList<Map<String,Object>>();
        for(String method:List.of("MAX","MIN","AVG","OCCURRENCE","LAST")){
            var field=Sql.map("code","T"+metrics.size(),"name",method,"operationCode","DO","inputType","NUMBER",
                "unit","℃","project","温度","mode","MULTI","trendMethod",method);
            metrics.add(field);
        }
        var peak=metrics.getFirst();
        peak.put("trendColor","#1A80C0");peak.put("trendDefault",true);
        metrics.getLast().put("trendEnabled",false);
        step.put("forms",List.of(Sql.map("code","F","name","过程记录","metrics",metrics)));
        var recipe=Sql.map("name","批次取值-"+key(),"template","B33_WHITE_V1","ownerId",staff.userId(),"steps",List.of(step));
        metrics.get(3).put("trendOccurrence",2);
        UUID product=(UUID)production.product(registrar,key(),key(),null,recipe).get("id");
        var catalog=((List<Map<String,Object>>)production.leaderRules(leader).get("metrics")).stream()
            .filter(m->product.equals(m.get("productId"))).toList();
        assertEquals(5,catalog.size());
        assertEquals(true,catalog.getFirst().get("trendDefault"));
        assertEquals("#1A80C0",catalog.getFirst().get("trendColor"));
        assertEquals(2,catalog.get(3).get("trendOccurrence"));
        var all=catalog.stream().map(m->(UUID)m.get("id")).toList();
        var ids=all.subList(0,4);
        String route=(String)catalog.getFirst().get("routeCode");
        var forms=(List<Map<String,Object>>)templates.steps(staff,route).getFirst().get("forms");
        var saved=(List<Map<String,Object>>)forms.getFirst().get("metrics");
        assertEquals("MAX",saved.getFirst().get("trendMethod"));
        assertEquals(false,saved.getLast().get("trendEnabled"));
        for(UUID id:all)production.saveRule(leader,key(),key(),Sql.map("metricId",id,"version",0,"enabled",true,"highLimit","95"));
        UUID batch=(UUID)production.createBatch(user("PRODUCTION_MANAGER"),key(),key(),Sql.map("productId",product,"productVersion",1,
            "batchNo","新批","quantity","1","unit","kg","procedureNo","GY","procedureVersion","01","recordNo","JL",
            "author","制定","approver","批准","reviewer","审核","materials",List.of(Map.of("name","物料","quantity","1","unit","kg")))).get("id");
        pickMaterials(batch);
        var run=execute(staff,batch,"START",Sql.map("nodeKey","step_4","batchVersion",production.detail(staff,batch).get("version"),
            "startedAt","2026-12-01T02:00:00Z"));
        for(int i=0;i<3;i++){
            String reading=List.of("98","92","90").get(i);
            execute(staff,run,"RECORD",Sql.map("operationCode","DO","runVersion",i+1,"measuredAt","2026-12-01T02:0"+(i+1)+":00Z",
                "values",all.stream().map(id->Map.of("metricId",id,"value",reading)).toList()));
            if(i==0){
                var missing=production.leaderTrends(leader,List.of(ids.get(3)),1,null,null,null,"ONLINE").getFirst();
                assertNull(missing.get("value"));assertNull(missing.get("alertId"));assertEquals(1,missing.get("count"));
            }
        }
        var online=production.leaderTrends(leader,ids,30,null,null,null,"ONLINE");
        assertEquals(4,online.size());
        var byMethod=new HashMap<String,Map<String,Object>>();
        for(var item:online)byMethod.put((String)item.get("method"),item);
        assertEquals("98",byMethod.get("MAX").get("value"));
        assertEquals(1,byMethod.get("MAX").get("occurrence"));
        assertNotNull(byMethod.get("MAX").get("alertId"));
        assertEquals("90",byMethod.get("MIN").get("value"));
        assertEquals("92",byMethod.get("OCCURRENCE").get("value"));
        var mean=byMethod.get("AVG");
        assertEquals("93.333333",mean.get("value"));
        assertEquals(3,mean.get("count"));
        for(String key:List.of("measuredAt","occurrence","rev","outcome","alertId","ruleVersion"))assertNull(mean.get(key));
        assertEquals(3,production.trends(staff,all.getLast(),batch).size());
        assertEquals(5,production.leaderAlerts(leader).stream().filter(a->batch.equals(a.get("batchId"))).count());

        var rows=List.of(Map.of("sheet",0,"cells",List.of("旧批","原件","","","2021-03-04")),
            Map.of("sheet",1,"cells",List.of("旧批","OP","","","F","T0","1","108","℃","2021-03-05 12:00","DO")));
        var result=production.importHistory(importer("B33"),key(),key(),"MANUAL",null,Sql.map("productId",product,"routeCode",route,"rows",rows));
        assertEquals("FINISHED",result.get("state"));
        var day=LocalDate.of(2021,3,4);
        var paper=production.leaderTrends(leader,ids,10,day,day,null,"HISTORY");
        assertEquals(ids.size(),paper.size());
        var old=paper.stream().filter(r->"MAX".equals(r.get("method"))).findFirst().orElseThrow();
        assertEquals("MANUAL",old.get("dataOrigin"));
        assertEquals("2021-03-03T16:00:00Z",old.get("batchAt"));
        assertEquals(false,old.get("dateFromReading"));
        assertEquals("108",old.get("value"));
        assertNull(old.get("alertId"));assertNull(old.get("outcome"));
        assertTrue(production.leaderTrends(leader,ids,10,day,day,null,"ONLINE").isEmpty());
        var mixed=production.leaderTrends(leader,List.of(ids.getFirst()),10,null,null,null,"ALL");
        assertEquals(List.of("旧批","新批"),mixed.stream().map(m->m.get("batchNo")).toList());
        assertNull(old.get("referenceValues"));
        assertNotNull(mixed.getLast().get("readingId"));
        assertNull(mean.get("readingId"));
        var historian=importer("B33");
        for(int i=1;i<=6;i++){
            String no="参照"+i;
            var history=List.of(Sql.map("sheet",0,"cells",List.of(no,"原件","","","2021-04-0"+i)),
                Sql.map("sheet",1,"cells",List.of(no,"OP","","","F","T0","1",String.valueOf(80+i),"℃","2021-04-0"+i+" 12:00","DO")));
            assertEquals("FINISHED",production.importHistory(historian,key(),key(),"MANUAL",null,
                Sql.map("productId",product,"routeCode",route,"rows",history)).get("state"));
        }
        var single=production.leaderTrends(leader,List.of(ids.getFirst()),1,null,null,null,"ONLINE").getFirst();
        assertEquals(List.of("82","83","84","85","86"),single.get("referenceValues"));
        var references=production.leaderReferences(leader,batch);
        assertEquals(4,references.size());
        var reference=references.stream().filter(r->"MAX".equals(r.get("method"))).findFirst().orElseThrow();
        for(String field:List.of("readingId","value","referenceIds","referenceNos","referenceValues"))
            assertEquals(single.get(field),reference.get(field));
        assertNull(references.stream().filter(r->"MIN".equals(r.get("method"))).findFirst().orElseThrow().get("referenceValues"));
        assertTrue(production.leaderReferences(leader("PRODUCTION_RULE","B15"),batch).isEmpty());
        assertEquals(403,assertThrows(ApiFault.class,()->production.leaderReferences(staff,batch)).status);
        assertEquals(1,production.leaderTrends(leader,ids,10,null,null,(UUID)old.get("batchId"),"ALL").stream()
            .map(m->m.get("batchId")).distinct().count());
        // 异常会标记当前测试事务回滚，先完成需要保存点的历史导入。
        assertEquals(404,assertThrows(ApiFault.class,()->production.leaderTrends(leader,all,10,null,null,null,"ALL")).status);
        assertEquals(400,assertThrows(ApiFault.class,()->production.leaderTrends(leader,ids,10,null,null,null,"OTHER")).status);
        recipe.put("name","序号缺失-"+key());
        metrics.get(3).remove("trendOccurrence");
        assertEquals(400,assertThrows(ApiFault.class,()->production.product(registrar,key(),key(),null,recipe)).status);
    }

    @Test void matchingUsesConfirmedPointAndOriginalRuleOnCorrection(){
        var f=createRunFixture();
        var owner=leader("PRODUCTION_RULE","B33");
        var reader=leader("PRODUCTION_LEADER_VIEW","B33");
        var remote=leader("PRODUCTION_RULE","B15");
        var rule=Sql.map("metricId",f.repeat(),"version",0,"enabled",true,"lowLimit","0","highLimit","10");
        assertEquals(403,assertThrows(ApiFault.class,()->production.leaderRules(staff)).status);
        assertEquals(403,assertThrows(ApiFault.class,()->production.saveRule(reader,key(),key(),rule)).status);
        assertEquals(404,assertThrows(ApiFault.class,()->production.saveRule(remote,key(),key(),rule)).status);
        assertEquals(false,production.leaderRules(reader).get("canManage"));
        assertFalse(production.leaderRules(remote).toString().contains(f.repeat().toString()));
        assertTrue(production.leaderRules(owner).toString().contains(f.repeat().toString()));
        pickMaterials(f.batch());
        UUID run=execute(staff,f.batch(),"START",starting(f));
        var input=Sql.map("formId",f.form(),"runVersion",1,"measuredAt","2026-12-01T02:01:00Z","values",List.of(
            Map.of("metricId",f.repeat(),"value","50")));
        execute(staff,run,"RECORD",input);
        var op=key();
        var saved=production.saveRule(owner,op,key(),rule);
        assertEquals(saved,production.saveRule(owner,op,key(),rule));
        assertEquals(409,assertThrows(ApiFault.class,()->production.saveRule(owner,key(),key(),rule)).status);
        rule.put("pointId",db.required("SELECT id FROM portal.production_equipment_point WHERE equipment_id=? AND NOT confirmed",f.machine()).get("id"));
        assertEquals(400,assertThrows(ApiFault.class,()->production.saveRule(owner,key(),key(),rule)).status);
        rule.put("pointId",f.point());rule.put("lowLimit","11");
        assertEquals(400,assertThrows(ApiFault.class,()->production.saveRule(owner,key(),key(),rule)).status);
        rule.put("highLimit","15");
        production.saveRule(owner,key(),key(),rule);
        input.put("runVersion",2);
        input.put("values",List.of(Map.of("metricId",f.repeat(),"value","10","pointId",f.point())));
        UUID reading=execute(staff,run,"RECORD",input);
        var alert=production.leaderAlerts(reader).getFirst();
        assertTrue(production.leaderAlerts(admin).contains(alert));
        UUID alertId=(UUID)alert.get("id");
        assertEquals(production.leaderAlert(reader,alertId),production.leaderAlert(admin,alertId));
        assertEquals(403,assertThrows(ApiFault.class,()->production.handleAlert(admin,key(),key(),alertId,
            Sql.map("action","ACK","version",alert.get("version")))).status);
        assertEquals("LOW",alert.get("direction"));
        assertEquals(1,alert.get("ruleVersion"));
        var sample=production.leaderTrends(reader,List.of(f.repeat()),10,null,null,null,"ALL").getFirst();
        assertEquals("SIM-01",sample.get("pointTag"));
        assertEquals("11",sample.get("lowLimit"));
        assertEquals("LOW",sample.get("outcome"));
        assertEquals(alertId,sample.get("alertId"));
        assertTrue(production.leaderAlerts(remote).isEmpty());
        assertEquals(404,assertThrows(ApiFault.class,()->production.leaderAlert(remote,(UUID)alert.get("id"))).status);
        rule.put("enabled",false);rule.put("version",1);
        production.saveRule(owner,key(),key(),rule);
        execute(staff,reading,"REVISE",Sql.map("rev",1,"reason","复核","measuredAt","2026-12-01T02:01:00Z","value","15"));
        input.put("runVersion",4);
        execute(staff,run,"RECORD",input);
        assertEquals(1,production.leaderAlerts(reader).size());
        assertEquals(true,production.leaderAlerts(reader).getFirst().get("corrected"));
        assertEquals(List.of("NO_RULE","LOW","IN_RANGE","IN_RANGE"),db.rows("""
            SELECT e.outcome FROM portal.production_evaluation e JOIN portal.production_reading r ON r.id=e.reading_id
            WHERE r.run_id=? ORDER BY r.occurrence,e.rev
            """,run).stream().map(r->r.get("outcome")).toList());
        assertEquals(3,production.trends(staff,f.repeat(),null).size());
        assertTrue(production.trends(remote,f.repeat(),null).isEmpty());
        assertFalse(production.trends(staff,f.repeat(),null).toString().contains("lowLimit"));
        assertTrue(production.trends(other,f.repeat(),null).isEmpty());
    }

    /** 一组离散模拟数据验证边界、重试和可见性，不向现场系统下发任何配置。 */
    @Test void onlyOutOfRangeValuesReachTheLeaderAcrossIrregularSubmissions(){
        var f=createRunFixture();
        var owner=leader("PRODUCTION_RULE","B33");
        var rule=Sql.map("metricId",f.repeat(),"version",0,"enabled",true,"lowLimit","60","highLimit","80");
        production.saveRule(owner,key(),key(),rule);
        pickMaterials(f.batch());
        var run=execute(staff,f.batch(),"START",starting(f));
        var values=List.of("55","60","79","80","82");
        var times=List.of("02:01","02:06","02:19","02:21","02:58");
        for(int i=0;i<values.size();i++){
            var input=Sql.map("formId",f.form(),"runVersion",1+i,"measuredAt","2026-12-01T"+times.get(i)+":00Z",
                "values",List.of(Map.of("metricId",f.repeat(),"value",values.get(i))));
            var operation=key();
            var receipt=production.execution(staff,operation,key(),run,"RECORD",input);
            var saved=db.required("SELECT id FROM portal.production_current_reading WHERE run_id=? AND metric_id=? AND occurrence=?",run,f.repeat(),i+1);
            assertEquals(saved,receipt);
            assertEquals(receipt,production.execution(staff,operation,key(),run,"RECORD",input));
        }
        assertEquals(values,production.trends(staff,f.repeat(),f.batch()).stream().map(r->r.get("value")).toList());
        var rows=production.leaderRecords(owner,List.of(f.batch()));
        assertEquals(rows,production.leaderRecords(admin,List.of(f.batch())));
        assertTrue(production.leaderBatches(admin).stream().anyMatch(row->f.batch().equals(row.get("id"))));
        assertFalse(production.trends(admin,f.repeat(),f.batch()).isEmpty());
        var book=production.recordBook(admin,f.batch());
        assertTrue(book.toString().contains(f.repeat().toString()));
        assertFalse(book.toString().contains("writer=true") || book.toString().contains("corrector=true"));
        assertEquals(values,rows.stream().filter(r->f.repeat().equals(r.get("metricId"))).map(r->r.get("value")).toList());
        assertTrue(rows.stream().anyMatch(r->"11".equals(r.get("displayNo"))&&r.get("state")==null));
        assertEquals(403,assertThrows(ApiFault.class,()->production.leaderBatches(staff)).status);
        assertEquals(403,assertThrows(ApiFault.class,()->production.leaderRecords(staff,List.of(f.batch()))).status);
        assertEquals(400,assertThrows(ApiFault.class,()->production.leaderRecords(owner,Collections.nCopies(8,f.batch()))).status);
        var remote=leader("PRODUCTION_LEADER_VIEW","B15");
        assertTrue(production.leaderBatches(remote).isEmpty());
        assertTrue(production.leaderRecords(remote,List.of(f.batch())).isEmpty());
        var alerts=production.leaderAlerts(owner);
        assertEquals(2,alerts.size());
        assertEquals(Set.of("55","82"),alerts.stream().map(a->a.get("triggerValue").toString()).collect(java.util.stream.Collectors.toSet()));
        var ordinary=Crypto.json(List.of(production.recordBook(staff,f.batch()),production.detail(staff,f.batch()),
            production.overview(viewer),production.boardInsights(viewer),production.trends(staff,f.repeat(),f.batch())));
        for(String name:List.of("lowLimit","highLimit","ruleVersion","triggerValue","alertCount","alarmCount","alerts","alarms"))
            assertFalse(ordinary.contains("\""+name+"\""),name);
        assertEquals(403,assertThrows(ApiFault.class,()->production.leaderAlerts(staff)).status);
        assertEquals(403,assertThrows(ApiFault.class,()->production.leaderAlert(staff,(UUID)alerts.getFirst().get("id"))).status);
        rule.put("version",1);rule.put("enabled",false);
        production.saveRule(owner,key(),key(),rule);
        execute(staff,run,"RECORD",Sql.map("formId",f.form(),"runVersion",6,"measuredAt","2026-12-01T03:03:00Z",
            "values",List.of(Map.of("metricId",f.repeat(),"value","85"))));
        assertEquals(2,production.leaderAlerts(owner).size());
        assertEquals(6,production.trends(staff,f.repeat(),f.batch()).size());
    }

    @Test void productionWallAndManualFollow() throws Exception {
        var f=createRunFixture();
        var owner=leader("PRODUCTION_RULE","B33");
        var handler=leader("PRODUCTION_HANDLE","B33");
        var assistant=user("PRODUCTION_MANAGER");
        production.saveRule(owner,key(),key(),Sql.map("metricId",f.repeat(),"version",0,"enabled",true,"highLimit","1","severeHigh","1.5","staleMinutes",10));
        pickMaterials(f.batch());
        var run=execute(staff,f.batch(),"START",starting(f));
        production.schedule(owner,key(),key(),f.batch(),Sql.map("nodeKey","step_4","workMinutes",60,"waitMinutes",15));
        production.schedule(owner,key(),key(),f.batch(),Sql.map("nodeKey","step_4","stockOn","2027-03-20"));
        assertTrue(production.timing(owner,f.batch()).toString().contains("2027-03-20"));
        production.setOwner(owner,key(),key(),Map.of("shop","B33","person",staff.userId()));
        execute(staff,run,"INTERRUPTION",Sql.map("runVersion",1,"reason","临时暂停","at","2026-12-01T02:01:00Z","resume",false));
        assertTrue(production.board(handler).toString().contains("stopped=true"));
        execute(staff,run,"INTERRUPTION",Sql.map("runVersion",2,"at","2026-12-01T02:03:00Z","resume",true));
        execute(staff,run,"RECORD",Sql.map("formId",f.form(),"runVersion",3,"measuredAt","2026-12-01T02:04:00Z",
            "values",List.of(Map.of("metricId",f.repeat(),"value","2"))));
        var alert=production.leaderAlerts(handler).getFirst();
        assertEquals(true,alert.get("severe"));
        assertFalse(production.recipients(handler).isEmpty());
        assertTrue(production.board(handler).toString().contains("pausedSeconds=120"));
        assertEquals(403,assertThrows(ApiFault.class,()->production.board(staff)).status);
        assertEquals(0,db.count("SELECT count(*) FROM portal.production_follow"));
        var body=Sql.map("alerts",List.of(alert.get("id")),"owner",staff.userId(),"helpers",List.of(assistant.userId()),"copies",List.of(viewer.userId()),"advice","请核实");
        var op=key();
        UUID id=(UUID)production.transfer(handler,op,key(),body).get("id");
        assertEquals(id,production.transfer(handler,op,key(),body).get("id"));
        assertEquals(3,db.count("SELECT count(*) FROM portal.production_follow_notice WHERE follow_id=?",id));
        assertTrue(portal.tasks(staff,Map.of()).toString().contains("follow="+id));
        assertTrue(portal.tasks(assistant,Map.of()).toString().contains("follow="+id));
        assertFalse(portal.tasks(viewer,Map.of()).toString().contains("follow="+id));
        assertEquals(403,assertThrows(ApiFault.class,()->production.respond(viewer,key(),key(),id,Map.of("action","进展","note","越权"))).status);
        execute(staff,run,"RECORD",Sql.map("formId",f.form(),"runVersion",4,"measuredAt","2026-12-01T02:05:00Z",
            "values",List.of(Map.of("metricId",f.repeat(),"value","3"))));
        var repeated=production.leaderAlerts(handler).getFirst();
        assertEquals(alert.get("episode"),repeated.get("episode"));
        assertEquals(id,repeated.get("followId"));
        assertEquals(2,((List<?>)production.follow(staff,id).get("items")).size());
        assertFalse(production.follow(staff,id).toString().contains("highLimit"));
        production.respond(staff,key(),key(),id,Sql.map("action","保存草稿","note","内部草稿"));
        assertFalse(production.follow(handler,id).toString().contains("内部草稿"));
        var upload=checkedUpload(staff,id,"%PDF-1.4\nFollow up".getBytes(StandardCharsets.UTF_8),false);
        production.respond(staff,key(),key(),id,Sql.map("action","进展","note","核查中","uploads",List.of(upload)));
        UUID object=(UUID)db.required("SELECT object_id FROM storage.upload_session WHERE id=?",upload).get("object_id");
        assertNotNull(production.followFile(handler,id,object,key()));
        assertThrows(ApiFault.class,()->production.followFile(other,id,object,key()));
        production.respond(assistant,key(),key(),id,Sql.map("action","提交反馈","note","协办完成"));
        production.respond(staff,key(),key(),id,Sql.map("action","提交反馈","category","经核实正常","note","现场已核实"));
        assertEquals("REVIEW",production.follow(handler,id).get("state"));
        assertTrue(portal.tasks(handler,Map.of()).toString().contains("follow="+id));
        assertFalse(portal.tasks(staff,Map.of()).toString().contains("follow="+id));
        production.respond(handler,key(),key(),id,Map.of("action","补充反馈","note","补充时间"));
        production.respond(staff,key(),key(),id,Sql.map("action","提交反馈","category","经核实正常","note","上午核实"));
        production.respond(handler,key(),key(),id,Map.of("action","确认结束"));
        assertTrue(production.leaderAlerts(handler).isEmpty());
        assertEquals("DONE",production.follow(handler,id).get("state"));
    }

    @Test void leaderActionsAreIndependentAndTrendsCompareOnlyCurrentReadings(){
        var f=createRunFixture();
        var owner=leader("PRODUCTION_RULE","B33");
        var handler=leader("PRODUCTION_HANDLE","B33");
        production.saveRule(owner,key(),key(),Sql.map("metricId",f.repeat(),"version",0,"enabled",true,"highLimit","1"));
        var product=db.required("SELECT product_id FROM portal.production_batch WHERE id=?",f.batch()).get("product_id");
        UUID next=(UUID)production.createBatch(user("PRODUCTION_MANAGER"),key(),key(),Sql.map("productId",product,"productVersion",1,
            "batchNo","批-"+key(),"quantity","1","unit","kg","procedureNo","GY","procedureVersion","01","recordNo","JL",
            "author","制定","approver","批准","reviewer","审核","materials",List.of(Map.of("name","物料","quantity","1","unit","kg")))).get("id");
        pickMaterials(f.batch());pickMaterials(next);
        var run=execute(staff,f.batch(),"START",starting(f));
        var start=starting(f);
        start.put("batchVersion",production.detail(staff,next).get("version"));
        execute(staff,next,"START",start);
        execute(staff,run,"RECORD",Sql.map("formId",f.form(),"runVersion",1,"measuredAt","2026-12-01T02:01:00Z",
            "values",List.of(Map.of("metricId",f.repeat(),"value","2"))));
        assertEquals(2,production.trends(handler,f.repeat(),null).size());
        assertNull(production.trends(handler,f.repeat(),next).getFirst().get("value"));
        var alert=production.leaderAlerts(handler).getFirst();
        UUID id=(UUID)alert.get("id");
        assertEquals("HIGH",alert.get("direction"));
        var ack=Sql.map("action","ACK","version",1);
        assertEquals(403,assertThrows(ApiFault.class,()->production.handleAlert(owner,key(),key(),id,ack)).status);
        var op=key();
        var saved=production.handleAlert(handler,op,key(),id,ack);
        assertEquals(saved,production.handleAlert(handler,op,key(),id,ack));
        assertEquals(409,assertThrows(ApiFault.class,()->production.handleAlert(handler,key(),key(),id,ack)).status);
        assertEquals(400,assertThrows(ApiFault.class,()->production.handleAlert(handler,key(),key(),id,Map.of("action","NOTE","version",2))).status);
        production.handleAlert(handler,key(),key(),id,Sql.map("action","NOTE","note","已核实","version",2));
        assertEquals("ACK",production.leaderAlert(handler,id).get("status"));
        production.handleAlert(handler,key(),key(),id,Sql.map("action","DONE","version",3));
        assertTrue(production.leaderAlerts(owner).isEmpty());
        assertEquals(id,production.handledAlerts(owner).getFirst().get("id"));
        assertEquals(3,((List<?>)production.leaderAlert(owner,id).get("actions")).size());
        assertFalse(production.detail(staff,f.batch()).toString().contains("已核实"));
    }

    /** 同版两批各选一台设备。重复启动时不可借更新后的批次版本替换正在使用的设备。 */
    @Test void eachBatchSelectsOneCandidateWithoutChangingOtherBatches(){
        var devices=db.rows("""
            SELECT id FROM portal.production_equipment WHERE workshop='B33' AND code IN ('TK101','TK102') ORDER BY code
            """).stream().map(row->row.get("id")).toList();
        assertEquals(2,devices.size());
        var form=Sql.map("code","F","name","模拟记录","metrics",List.of(
            Map.of("code","T","name","说明","valueType","TEXT","mode","ONCE","operationCode","DO")));
        var step=instructionStep("模拟工序","按现场设备记录");
        step.put("equipmentIds",devices);
        step.put("forms",List.of(form));
        var product=production.product(user("PRODUCTION_REGISTRAR"),key(),key(),null,Sql.map(
            "name","双设备验收-"+key(),"template","B33_WHITE_V1","ownerId",staff.userId(),"steps",List.of(step))).get("id");
        var manager=user("PRODUCTION_MANAGER");
        var runs=new ArrayList<UUID>();
        for(int i=0;i<2;i++){
            UUID batch=(UUID)production.createBatch(manager,key(),key(),Sql.map("productId",product,"productVersion",1,
                "batchNo","00"+(i+1),"quantity","1","unit","kg","procedureNo","GY","procedureVersion","01","recordNo","JL",
                "author","制定","approver","批准","reviewer","审核","materials",List.of(Map.of("name","物料","quantity","1","unit","kg")))).get("id");
            pickMaterials(batch);
            var start=Sql.map("nodeKey","step_4","batchVersion",production.detail(staff,batch).get("version"),
                "startedAt","2026-12-01T02:00:00Z","equipmentId",devices.get(i));
            runs.add(execute(staff,batch,"START",start));
            start.put("batchVersion",production.detail(staff,batch).get("version"));
            start.put("equipmentId",devices.get(1-i));
            assertEquals(409,assertThrows(ApiFault.class,()->execute(staff,batch,"START",start)).status);
        }
        var recorded=db.rows("""
            SELECT s.id,s.equipment_id FROM portal.production_step_run s JOIN portal.production_batch b ON b.id=s.batch_id
            WHERE b.product_id=? ORDER BY b.batch_no
            """,product);
        assertEquals(runs,recorded.stream().map(r->r.get("id")).toList());
        assertEquals(devices,recorded.stream().map(r->r.get("equipment_id")).toList());
    }

    @Test void executionFollowsPickingAndFixedRoute(){
        var f=createRunFixture();
        assertEquals(409,assertThrows(ApiFault.class,()->execute(staff,f.batch(),"START",starting(f))).status);
        pickMaterials(f.batch());
        var start=starting(f);
        assertEquals(403,assertThrows(ApiFault.class,()->execute(other,f.batch(),"START",start)).status);
        start.put("nodeKey","step_5");
        assertEquals(409,assertThrows(ApiFault.class,()->execute(staff,f.batch(),"START",start)).status);
        start.put("nodeKey","step_4");start.put("equipmentId",key());
        assertEquals(400,assertThrows(ApiFault.class,()->execute(staff,f.batch(),"START",start)).status);
        var run=execute(staff,f.batch(),"START",starting(f));
        assertEquals("step_4",production.detail(staff,f.batch()).get("nodeKey"));
        assertEquals(409,assertThrows(ApiFault.class,()->production.updateNode(staff,key(),key(),f.batch(),node(f.batch(),"step_5"))).status);
        var next=starting(f);next.put("nodeKey","step_5");next.remove("equipmentId");
        assertEquals(409,assertThrows(ApiFault.class,()->execute(staff,f.batch(),"START",next)).status);
        execute(staff,run,"FINISH",Map.of("runVersion",1,"endedAt","2026-12-01T03:00:00Z"));
        var detail=production.detail(staff,f.batch());
        assertEquals("step_4",detail.get("nodeKey"));
        next.put("batchVersion",detail.get("version"));
        assertEquals(400,assertThrows(ApiFault.class,()->execute(staff,f.batch(),"START",next)).status);
        next.put("startedAt","2026-12-01T03:00:00Z");
        execute(staff,f.batch(),"START",next);
        assertEquals("step_5",production.detail(staff,f.batch()).get("nodeKey"));
        assertEquals(1,db.count("SELECT count(*) FROM portal.production_step_run WHERE batch_id=? AND state='OPEN'",f.batch()));
    }
    /** 同一道工序跨表、跨操作并跨午夜。请验表即使标注必填也不参与普通生产记录的结束检查。 */
    @Test @SuppressWarnings("unchecked")
    void operationSubmissionCalculatesAndRevisesDuration(){
        var operations=List.of(Map.of("code","A","name","开始溶糖","note","核对原料"),
            Map.of("code","B","name","结束溶糖","note",""),Map.of("code","C","name","复核","note","只需核对记录"));
        var start=Sql.map("code","T","name","起始","operationCode","A","inputType","DATETIME","mode","ONCE");
        var end=Sql.map("code","T","name","终止","operationCode","B","inputType","DATETIME","mode","ONCE");
        var duration=Sql.map("code","MIN","name","溶糖时长","operationCode","B","inputType","DURATION","mode","ONCE",
            "unit","min","project","时长","startRef",Map.of("formCode","F1","metricCode","T"),
            "endRef",Map.of("formCode","F2","metricCode","T"));
        var note=Sql.map("code","LOT","name","批号","operationCode","A","inputType","TEXT","mode","ONCE");
        var temperature=Sql.map("code","N","name","温度","operationCode","B","inputType","NUMBER","mode","MULTI","required",true);
        var inspection=Sql.map("code","R","name","结论","operationCode","A","inputType","TEXT","mode","ONCE","required",true);
        var forms=List.of(Sql.map("code","F1","name","溶糖表一","metrics",List.of(start,duration)),
            Sql.map("code","F2","name","溶糖表二","metrics",List.of(note,end,temperature)),
            Sql.map("code","Q","name","请验表","metrics",List.of(inspection),"testPoints",List.of(Map.of("code","Q1","name","送检"))));
        var step=instructionStep("溶糖","");
        step.put("forms",forms);step.put("operations",operations);
        var product=production.product(user("PRODUCTION_REGISTRAR"),key(),key(),null,Sql.map("name","跨表时长-"+key(),
            "template","B33_WHITE_V1","ownerId",staff.userId(),"steps",List.of(step))).get("id");
        Actor manager=user("PRODUCTION_MANAGER");
        var batchInput=Sql.map("productId",product,
            "productVersion",1,"batchNo","时长-"+key(),"quantity","1","unit","kg","procedureNo","GY","procedureVersion","01",
            "recordNo","JL","author","制定","approver","批准","reviewer","审核",
            "materials",List.of(Map.of("name","物料","quantity","1","unit","kg")));
        UUID batch=(UUID)production.createBatch(manager,key(),key(),batchInput).get("id");
        String route=(String)production.detail(staff,batch).get("executionRoute");
        var savedForms=(List<Map<String,Object>>)templates.steps(staff,route).getFirst().get("forms");
        var savedTimer=((List<Map<String,Object>>)savedForms.getFirst().get("metrics")).getLast();
        assertEquals(duration.get("startRef"),savedTimer.get("startRef"));
        assertEquals(duration.get("endRef"),savedTimer.get("endRef"));
        pickMaterials(batch);
        UUID run=execute(staff,batch,"START",Map.of("nodeKey","step_4","batchVersion",production.detail(staff,batch).get("version"),
            "startedAt","2026-12-01T15:50:00Z"));
        var item=((List<Map<String,Object>>)production.recordBook(staff,batch).get("items")).getFirst();
        var hidden=((List<Map<String,Object>>)production.recordBook(other,batch).get("items")).getFirst();
        assertFalse(hidden.containsKey("operations") || hidden.containsKey("forms") || hidden.containsKey("elapsedMinutes"));
        assertNull(item.get("elapsedMinutes"));
        assertEquals(operations,item.get("operations"));
        var tables=(List<Map<String,Object>>)item.get("forms");
        assertEquals(2,tables.size());
        var first=(List<Map<String,Object>>)tables.getFirst().get("metrics");
        var second=(List<Map<String,Object>>)tables.getLast().get("metrics");
        var from=first.getFirst().get("id");
        var to=second.get(1).get("id");
        var timer=first.getLast();
        assertEquals("DURATION",timer.get("inputType"));
        assertEquals("时长",timer.get("project"));
        assertEquals("B",timer.get("operationCode"));
        assertEquals(from,timer.get("durationStartId"));
        assertEquals(to,timer.get("durationEndId"));
        assertEquals(true,second.getLast().get("required"));
        var qc=db.required("""
            SELECT m.id FROM portal.production_metric m JOIN portal.production_form f ON f.id=m.form_id
            JOIN portal.production_batch b ON b.route_code=f.route_code WHERE b.id=? AND f.code='Q'
            """,batch).get("id");

        // 一次提交不能夹带其他步骤、请验表或手填时长。日期按上海时区严格核对。
        var input=Sql.map("runVersion",1,"operationCode","A","measuredAt","2026-12-01T15:58:01Z");
        var beginning=Map.of("metricId",from,"value","2026-12-01T23:58:01");
        for(var foreign:List.of(qc,to)){
            input.put("values",List.of(beginning,Map.of("metricId",foreign,"value","2026-12-01T23:59")));
            assertEquals(400,assertThrows(ApiFault.class,()->execute(staff,run,"RECORD",input)).status);
        }
        for(String invalid:List.of("2026-11-31T23:59","2026-12-01T24:00","2026-12-01T23:55:00Z","2026-12-01T23:49")){
            input.put("values",List.of(Map.of("metricId",from,"value",invalid)));
            assertEquals(400,assertThrows(ApiFault.class,()->execute(staff,run,"RECORD",input)).status);
        }
        input.put("values",List.of(beginning,Map.of("metricId",second.getFirst().get("id"),"value","LOT-01")));
        input.put("formId",tables.getFirst().get("id"));
        assertEquals(400,assertThrows(ApiFault.class,()->execute(staff,run,"RECORD",input)).status);
        input.remove("formId");
        assertEquals(0,db.count("SELECT count(*) FROM portal.production_reading WHERE run_id=?",run));
        execute(staff,run,"RECORD",input);
        assertEquals(2,db.count("SELECT count(*) FROM portal.production_reading WHERE run_id=?",run));
        var closing=Sql.map("runVersion",2,"endedAt","2026-12-01T16:10:00Z");
        assertTrue(assertThrows(ApiFault.class,()->execute(staff,run,"FINISH",closing)).getMessage().contains("温度"));
        input.put("runVersion",2);input.put("operationCode","B");
        input.put("values",List.of(Map.of("metricId",timer.get("id"),"value","1")));
        assertEquals(400,assertThrows(ApiFault.class,()->execute(staff,run,"RECORD",input)).status);
        input.put("values",List.of(Map.of("metricId",second.getLast().get("id"),"value","0")));
        execute(staff,run,"RECORD",input);
        closing.put("runVersion",3);
        assertTrue(assertThrows(ApiFault.class,()->execute(staff,run,"FINISH",closing)).getMessage().contains("起止时间"));

        // 旧表单入口也参与自动计算。拒绝负数，终止值补全后只产生一条时长读数。
        input.remove("operationCode");input.put("formId",tables.getLast().get("id"));input.put("runVersion",3);
        input.put("measuredAt","2026-12-01T16:01:03Z");
        input.put("values",List.of(Map.of("metricId",to,"value","2026-12-01T23:56")));
        assertEquals(400,assertThrows(ApiFault.class,()->execute(staff,run,"RECORD",input)).status);
        input.put("values",List.of(Map.of("metricId",to,"value","2026-12-02T00:01:03")));
        UUID endReading=execute(staff,run,"RECORD",input);
        var automatic=db.required("SELECT id,numeric_value::text AS minutes,unit,measured_at FROM portal.production_current_reading WHERE run_id=? AND metric_id=?",run,timer.get("id"));
        UUID automaticId=(UUID)automatic.get("id");
        assertEquals("3.03",automatic.get("minutes"));
        assertEquals("min",automatic.get("unit"));
        assertEquals("2026-12-01T16:01:03Z",automatic.get("measured_at"));
        var change=Sql.map("rev",1,"reason","核对起止记录","measuredAt","2026-12-01T16:01:06Z","value","7");
        assertEquals(400,assertThrows(ApiFault.class,()->execute(staff,automaticId,"REVISE",change)).status);
        change.put("value","2026-12-01T23:58");
        assertEquals(400,assertThrows(ApiFault.class,()->execute(staff,endReading,"REVISE",change)).status);
        change.put("value","2026-12-02T00:01:06");
        execute(staff,endReading,"REVISE",change);
        closing.put("runVersion",5);
        execute(staff,run,"FINISH",closing);
        var finished=((List<Map<String,Object>>)production.recordBook(staff,batch).get("items")).getFirst();
        assertEquals(20.0,((Number)finished.get("elapsedMinutes")).doubleValue());

        // 已锁定的时间仅由获准车间的更正岗修订，原时长版本保持可追溯。
        var special=user("PRODUCTION_CORRECT");
        setScope(special,"PRODUCTION_CORRECT",List.of("CORRECT:B33"));
        var corrector=loginAgain(special);
        change.put("rev",2);change.put("value","2026-12-02T00:11");
        assertEquals(400,assertThrows(ApiFault.class,()->execute(corrector,endReading,"REVISE",change)).status);
        change.put("value","2026-12-02T00:02");
        execute(corrector,endReading,"REVISE",change);
        assertEquals(List.of("3.03","3.08","3.98"),db.rows("""
            SELECT numeric_value::text AS minutes FROM portal.production_reading_revision WHERE reading_id=? ORDER BY rev
            """,automaticId).stream().map(r->r.get("minutes")).toList());
        assertEquals(3,db.required("SELECT rev FROM portal.production_current_reading WHERE id=?",automaticId).get("rev"));
        assertEquals("CLOSED",db.required("SELECT state FROM portal.production_step_run WHERE id=?",run).get("state"));
        var timing=production.leaderTrends(admin,List.of((UUID)timer.get("id")),10,null,null,null,"ALL").getFirst();
        assertEquals("3.98",timing.get("value"));
        assertEquals("2026-12-01T23:58:01",timing.get("startTime"));
        assertEquals("2026-12-02T00:02",timing.get("endTime"));

        // 同产品下一批可先录终止时间。另一端不能取到上一批的值。
        batchInput.put("batchNo","时长-"+key());
        UUID next=(UUID)production.createBatch(manager,key(),key(),batchInput).get("id");
        pickMaterials(next);
        UUID nextRun=execute(staff,next,"START",Map.of("nodeKey","step_4","batchVersion",production.detail(staff,next).get("version"),
            "startedAt","2026-12-01T15:50:00Z"));
        input.put("runVersion",1);
        execute(staff,nextRun,"RECORD",input);
        assertEquals(0,db.count("SELECT count(*) FROM portal.production_reading WHERE run_id=? AND metric_id=?",nextRun,timer.get("id")));
        input.put("runVersion",2);input.put("formId",tables.getFirst().get("id"));
        input.put("values",List.of(Map.of("metricId",from,"value","2026-12-02T00:01:03")));
        execute(staff,nextRun,"RECORD",input);
        assertEquals("0",db.required("SELECT numeric_value::text AS minutes FROM portal.production_current_reading WHERE run_id=? AND metric_id=?",
            nextRun,timer.get("id")).get("minutes"));
    }

    @Test void readingsAreVersionedAndClosedChangesRequireWorkshop(){
        var f=createRunFixture();
        pickMaterials(f.batch());
        var run=execute(staff,f.batch(),"START",starting(f));
        var input=Sql.map("formId",f.form(),"runVersion",1,"measuredAt","2026-12-01T02:01:00Z","values",List.of(
            Map.of("metricId",f.repeat(),"value","0","pointId",f.point()),Map.of("metricId",f.once(),"value","首次记录")));
        var op=key();
        var receipt=production.execution(staff,op,key(),run,"RECORD",input);
        assertEquals(Map.of("id",op),receipt);
        assertEquals(receipt,production.execution(staff,op,key(),run,"RECORD",input));
        assertEquals(409,assertThrows(ApiFault.class,()->execute(staff,run,"RECORD",input)).status);
        input.put("runVersion",2);input.put("values",List.of(Map.of("metricId",f.once(),"value","重复")));
        assertEquals(409,assertThrows(ApiFault.class,()->execute(staff,run,"RECORD",input)).status);
        input.put("values",List.of(Map.of("metricId",f.repeat(),"value","1.20")));input.put("measuredAt","2026-12-01T02:27:00Z");
        execute(staff,run,"RECORD",input);
        assertEquals(2,db.count("SELECT count(*) FROM portal.production_current_reading WHERE run_id=? AND metric_id=?",run,f.repeat()));
        UUID reading=(UUID)db.required("SELECT id FROM portal.production_current_reading WHERE run_id=? AND numeric_value=0",run).get("id");
        var edit=Sql.map("rev",1,"reason","核对纸单","measuredAt","2026-12-01T02:01:00Z","value","2.45");
        execute(staff,reading,"REVISE",edit);
        assertEquals(409,assertThrows(ApiFault.class,()->execute(staff,reading,"REVISE",edit)).status);
        assertEquals(400,assertThrows(ApiFault.class,()->execute(staff,run,"FINISH",Map.of("runVersion",4,"endedAt","2026-12-01T02:12:00Z"))).status);
        execute(staff,run,"FINISH",Map.of("runVersion",4,"endedAt","2026-12-01T03:00:00Z"));
        assertEquals(409,assertThrows(ApiFault.class,()->execute(staff,run,"RECORD",input)).status);
        edit.put("rev",2);edit.put("value","3.45");
        assertEquals(403,assertThrows(ApiFault.class,()->execute(staff,reading,"REVISE",edit)).status);
        var special=user("PRODUCTION_CORRECT");
        setScope(special,"PRODUCTION_CORRECT",List.of("CORRECT:B15"));
        var wrong=loginAgain(special);
        assertEquals(403,assertThrows(ApiFault.class,()->execute(wrong,reading,"REVISE",edit)).status);
        assertFalse(production.recordBook(wrong,f.batch()).toString().contains("首次记录"));
        setScope(wrong,"PRODUCTION_CORRECT",List.of("CORRECT:B33"));
        var right=loginAgain(special);
        edit.put("reason"," ");
        assertEquals(400,assertThrows(ApiFault.class,()->execute(right,reading,"REVISE",edit)).status);
        edit.put("reason","授权核实");
        execute(right,reading,"REVISE",edit);
        assertEquals(3,db.count("SELECT count(*) FROM portal.production_reading_revision WHERE reading_id=? AND point_tag='SIM-01'",reading));
        assertEquals("3.45",db.required("SELECT numeric_value::text AS v FROM portal.production_current_reading WHERE id=?",reading).get("v"));
        assertEquals("CLOSED",db.required("SELECT state FROM portal.production_step_run WHERE id=?",run).get("state"));
        String book=production.recordBook(staff,f.batch()).toString();
        assertTrue(book.contains("授权核实") && book.contains("核对纸单") && book.contains("首次记录"));
        assertFalse(book.contains("highLimit") || book.contains("alert"));
        var sections=production.recordBook(staff,f.batch());
        assertFalse(sections.get("items").toString().contains("检验表"));
        assertTrue(sections.get("quality").toString().contains("检验表"));
        assertFalse(production.recordBook(other,f.batch()).toString().contains("首次记录"));
        assertEquals(403,assertThrows(ApiFault.class,()->production.recordBook(viewer,f.batch())).status);
    }
    @Test void scopeAndFormBoundariesAreEnforced(){
        var f=createRunFixture();
        pickMaterials(f.batch());
        var recorder=user("PRODUCTION_CREATE");
        var start=starting(f);
        setScope(recorder,"PRODUCTION_CREATE",List.of("ENTRY:B33"));
        var maker=loginAgain(recorder);
        assertEquals(403,assertThrows(ApiFault.class,()->execute(maker,f.batch(),"START",start)).status);
        db.update("""
            INSERT INTO iam.user_role(id,user_id,role_id,valid_from,assigned_by,module,role_code)
            SELECT ?,?,id,CURRENT_TIMESTAMP,?,module,code FROM iam.role WHERE module='PLATFORM' AND code='PRODUCTION_STAFF'
            """,key(),maker.userId(),admin.userId());
        var proxy=loginAgain(recorder);
        db.update("UPDATE portal.production_recorder_scope SET workshop='B15' WHERE user_id=?",proxy.userId());
        assertEquals(403,assertThrows(ApiFault.class,()->execute(proxy,f.batch(),"START",start)).status);
        db.update("UPDATE portal.production_recorder_scope SET workshop='B33' WHERE user_id=?",proxy.userId());
        UUID run=execute(proxy,f.batch(),"START",start);
        var input=Sql.map("formId",f.form(),"runVersion",1,"measuredAt","2026-12-01T02:04:00Z");
        var hidden=db.required("SELECT id FROM portal.production_equipment_point WHERE equipment_id=? AND NOT confirmed",f.machine()).get("id");
        assertFalse(production.recordBook(proxy,f.batch()).toString().contains("SIM-02"));
        input.put("values",List.of(Map.of("metricId",f.repeat(),"pointId",hidden,"value",1)));
        assertEquals(400,assertThrows(ApiFault.class,()->execute(proxy,run,"RECORD",input)).status);
        input.put("formId",f.qc());
        input.put("values",List.of(Map.of("metricId",db.required("SELECT id FROM portal.production_metric WHERE form_id=?",f.qc()).get("id"),"value",1)));
        assertEquals(400,assertThrows(ApiFault.class,()->execute(proxy,run,"RECORD",input)).status);
        input.put("formId",f.form());
        input.put("values",List.of(Map.of("metricId",f.repeat(),"value","7.5")));
        UUID reading=execute(proxy,run,"RECORD",input);
        assertEquals(proxy.userId(),db.required("SELECT recorded_by FROM portal.production_current_reading WHERE id=?",reading).get("recorded_by"));
        assertEquals(staff.userId(),db.required("SELECT person_id FROM portal.production_duty WHERE batch_id=? AND node_key='step_4'",f.batch()).get("person_id"));
    }

    @Autowired com.company.platform.production.ProductionTemplates templates;

    /** 两张表可以复用指标编码，同名步骤使用现场编号；调整新版本不能影响旧批次。 */
    @Test
    void templateVersionKeepsFormsEquipmentAndTestPoints() {
        var registrar=user("PRODUCTION_REGISTRAR");
        var manager=user("PRODUCTION_MANAGER");
        var ids=db.rows("SELECT id FROM portal.production_equipment WHERE workshop='B33' AND code IN ('TK101','TK102') ORDER BY id")
            .stream().map(row->row.get("id")).toList();
        assertEquals(2,ids.size());
        var measure=Sql.map("code","X","name","示例读数","valueType","NUMBER","unit","kg","mode","MULTI",
            "operationCode","A","inputType","NUMBER","required",true,"project","重量");
        var start=Sql.map("code","T","name","开始时间","valueType","TEXT","unit","","mode","ONCE",
            "operationCode","B","inputType","DATETIME","required",true,"project","");
        var result=Sql.map("code","X","name","结论","valueType","TEXT","unit","","mode","ONCE",
            "operationCode","","inputType","TEXT","required",false,"project","");
        var forms=List.of(Sql.map("code","A","name","记录一","metrics",List.of(start,measure),"testPoints",List.of()),
            Sql.map("code","B","name","记录二","metrics",List.of(result),"testPoints",List.of(
                Map.of("code","Q1","name","清洗中"),Map.of("code","Q2","name","清洗完成"))));
        // 操作顺序故意与编码顺序相反，验证读回时保留配置顺序。
        var operations=List.of(Map.of("code","B","name","开始清洗","note",""),Map.of("code","A","name","清洗后称重","note",""));
        var step=Sql.map("name","清洗 B","parameters","备注","stepCode","W1","displayNo","05","equipmentIds",ids,"forms",forms,"operations",operations);
        var later=instructionStep("清洗 B","核对清洗状态");
        later.put("stepCode","W2");
        later.put("displayNo","11");
        var body=Sql.map("name","模板-"+key(),"template","B33_FINISHED_V1","ownerId",staff.userId(),"steps",List.of(step,later));
        UUID product=(UUID)production.product(registrar,key(),key(),null,body).get("id");
        UUID batch=(UUID)production.createBatch(manager,key(),key(),Sql.map("productId",product,"productVersion",1,"batchNo","验收-"+key(),"quantity","1","unit","kg",
            "procedureNo","GY","procedureVersion","A","recordNo","JL","author","制定","approver","批准","reviewer","审核",
            "materials",List.of(Map.of("name","原料","quantity","1","unit","kg")))).get("id");
        String original=(String)production.detail(staff,batch).get("executionRoute");
        var first=templates.steps(staff,original);
        assertEquals(List.of(step,later),first);
        assertEquals("B15",db.required("SELECT execution_site FROM portal.production_node WHERE route_code=? AND key='fill'",original).get("execution_site"));
        assertEquals("B33",db.required("SELECT execution_site FROM portal.production_node WHERE route_code=? AND step_code='W1'",original).get("execution_site"));
        body.put("version",1);
        step.put("operations",operations.reversed());
        body.put("steps",List.of(later,step));
        production.product(registrar,key(),key(),product,body);
        var current=(String)db.required("SELECT route_code FROM portal.production_product WHERE id=?",product).get("route_code");
        assertNotEquals(original,current);
        // 只移动操作步骤时，岗位记录表的先后次序也要跟随新版。
        forms.getFirst().put("metrics",List.of(measure,start));
        assertEquals(List.of(later,step),templates.steps(staff,current));
        assertEquals(original,production.detail(staff,batch).get("executionRoute"));
        assertEquals(1,production.detail(staff,batch).get("recipeVersion"));
        assertEquals(first,templates.steps(staff,original));
        body.put("version",2);
        body.put("steps",List.of(Map.of("name","旧版覆盖")));
        assertEquals(409,assertThrows(ApiFault.class,()->production.product(registrar,key(),key(),product,body)).status);
    }

    /** 使用真实台账检查车间、启停和字段白名单。 */
    @Test void invalidTemplatesAreRejected() {
        var registrar=user("PRODUCTION_REGISTRAR");
        var manager=user("PRODUCTION_MANAGER");
        var step=instructionStep("生产","按工艺要求操作");
        var body=Sql.map("name","无效-"+key(),"template","B33_WHITE_V1","ownerId",staff.userId(),"steps",List.of(step));
        var entry=Sql.map("workshop","B15","code","TEST-15","name","模拟设备","nodeName","工序","status","EXAMPLE","enabled",true);
        UUID foreign=(UUID)production.saveEquipment(manager,key(),key(),null,entry).get("id");
        entry.put("enabled",false);entry.put("workshop","B33");
        UUID disabled=(UUID)production.saveEquipment(manager,key(),key(),null,entry).get("id");
        for(UUID id:List.of(foreign,disabled)){
            step.put("equipmentIds",List.of(id));
            assertEquals(400,assertThrows(ApiFault.class,()->production.product(registrar,key(),key(),null,body)).status);
        }
        step.put("equipmentIds",List.of());
        var metric=Sql.map("code","M","name","读数","mode","ONCE","valueType","NUMBER","operationCode","DO","highLimit",99);
        var form=Sql.map("code","F","name","表单","metrics",List.of(metric));
        step.put("forms",List.of(form));
        assertEquals(400,assertThrows(ApiFault.class,()->production.product(registrar,key(),key(),null,body)).status);
        metric.remove("highLimit");metric.put("mode","TIMED");
        assertEquals(400,assertThrows(ApiFault.class,()->production.product(registrar,key(),key(),null,body)).status);
        metric.put("mode","MULTI");form.put("metrics",List.of(metric,metric));
        assertEquals(400,assertThrows(ApiFault.class,()->production.product(registrar,key(),key(),null,body)).status);
        step.put("forms",List.of());body.put("steps",List.of(step,step));
        assertEquals(400,assertThrows(ApiFault.class,()->production.product(registrar,key(),key(),null,body)).status);
    }

    /** 设备确认状态和位号核对状态相互独立，旧客户端修改设备不删除位号。 */
    @Test void pointChangesPreserveIdentityAndStayInEquipmentDesk(){
        var manager=user("PRODUCTION_MANAGER");
        var entry=Sql.map("workshop","B33","code","TEST-33","name","模拟设备","nodeName","工序","status","EXAMPLE","enabled",true,
            "points",List.of(Map.of("tag","SIM-01","confirmed",false),Map.of("tag","SIM-02","confirmed",true)));
        UUID id=(UUID)production.saveEquipment(manager,key(),key(),null,entry).get("id");
        var original=db.required("SELECT id,confirmed FROM portal.production_equipment_point WHERE equipment_id=? AND tag='SIM-01'",id);
        assertEquals(false,original.get("confirmed"));
        assertFalse(production.equipment(staff).toString().contains("SIM-01"));
        assertTrue(production.equipment(manager).toString().contains("SIM-02"));
        entry.put("version",1);entry.remove("points");
        production.saveEquipment(manager,key(),key(),id,entry);
        assertEquals(2,db.count("SELECT count(*) FROM portal.production_equipment_point WHERE equipment_id=?",id));
        entry.put("version",2);entry.put("points",List.of(Map.of("tag","SIM-01","confirmed",true)));
        production.saveEquipment(manager,key(),key(),id,entry);
        assertEquals(true,db.required("SELECT confirmed FROM portal.production_equipment_point WHERE id=?",original.get("id")).get("confirmed"));
        assertEquals(1,db.count("SELECT count(*) FROM portal.production_equipment_point WHERE equipment_id=?",id));
        entry.put("version",3);entry.put("points",List.of(Map.of("tag","X","confirmed",false),Map.of("tag","X","confirmed",true)));
        assertEquals(400,assertThrows(ApiFault.class,()->production.saveEquipment(manager,key(),key(),id,entry)).status);
    }

    /** 设备台账变更只影响后续选择，旧批次和报警继续展示原始编号。 */
    @Test void equipmentCanBeConfiguredWithoutChangingHistory() {
        var manager = user("PRODUCTION_MANAGER");
        @SuppressWarnings("unchecked") var initial = (List<Map<String,Object>>)production.equipment(manager).get("items");
        assertEquals(Map.of("TK101","溶糖罐","TK102","溶糖罐","TK201","乳化管","TK202","乳化管"), initial.stream()
                .filter(row -> "B33".equals(row.get("workshop")) && "CONFIRMED".equals(row.get("status")))
                .collect(java.util.stream.Collectors.toMap(row -> (String)row.get("code"), row -> (String)row.get("name"))));
        var entry = Sql.map("workshop","B15","code","Sample-01","name","干粉分装秤","nodeName","干粉分装","status","EXAMPLE","enabled",true);
        assertEquals(403,assertThrows(ApiFault.class,()->production.saveEquipment(staff,key(),key(),null,entry)).status);
        UUID op = key();
        var created = production.saveEquipment(manager,op,key(),null,entry);
        assertEquals(created,production.saveEquipment(manager,op,key(),null,entry));
        UUID id = (UUID)created.get("id");
        UUID batchId = batch(manager);
        production.updateNode(manager,key(),key(),batchId,Sql.map("nodeKey","instruction","equipment","Sample-01","version",1));
        production.recordAlarm(manager,key(),key(),Sql.map("batchId",batchId,"workshop","B15","equipment","Sample-01","nodeName","干粉分装",
                "instrument","重量","value",40,"limitValue",45,"unit","g","direction","LOW"));
        entry.put("version",1);entry.put("code","B15-DF-02");entry.put("status","CONFIRMED");entry.put("enabled",false);
        UUID update = key();
        production.saveEquipment(manager,update,key(),id,entry);
        assertEquals(created,production.saveEquipment(manager,update,key(),id,entry));
        assertEquals(409,assertThrows(ApiFault.class,()->production.saveEquipment(manager,key(),key(),id,entry)).status);
        @SuppressWarnings("unchecked") var hidden = (List<Map<String,Object>>)production.equipment(viewer).get("items");
        assertTrue(hidden.stream().noneMatch(row -> id.equals(row.get("id"))));
        @SuppressWarnings("unchecked") var all = (List<Map<String,Object>>)production.equipment(manager).get("items");
        var saved = all.stream().filter(row -> id.equals(row.get("id"))).findFirst().orElseThrow();
        assertEquals("B15-DF-02", saved.get("code")); assertEquals(2,saved.get("version")); assertEquals(false,saved.get("enabled"));
        var historical = production.detail(viewer,batchId);
        assertEquals("Sample-01",historical.get("equipment"));
        var alarms = production.equipmentAlarms(manager,batchId);
        assertEquals("Sample-01",alarms.getFirst().get("equipment"));
    }

    /** 不同车间可共用编号；同一车间的大写或小写编号归同一设备。 */
    @Test void equipmentCodeIsUniqueInsideItsWorkshop() {
        var maintainer=user("PRODUCTION_EQUIPMENT");
        var entry = Sql.map("workshop","B15","code","TK101","name","测试设备","nodeName","公用系统","status","EXAMPLE","enabled",true);
        production.saveEquipment(maintainer,key(),key(),null,entry);
        entry.put("code","tk101");
        assertEquals(409,assertThrows(ApiFault.class,()->production.saveEquipment(maintainer,key(),key(),null,entry)).status);
    }
    /** 业务管理员只凭模块角色即可建批。单据与原件仅本人或管理员可查看；原单提交不会推进批次。 */
    @Test void permissionsProgressAndEvidence(){
        var manager=user("PRODUCTION_MANAGER");
        assertFalse(manager.systemAdministrator());
        UUID id=batch(manager),op=key();
        var body=Map.<String,Object>of("nodeKey","instruction","documentNo","指令-001","documentType","生产指令单");
        var first=production.submit(staff,op,key(),id,body);assertEquals(first,production.submit(staff,op,key(),id,body));
        assertEquals(409,assertThrows(ApiFault.class,()->production.submit(staff,op,key(),id,Map.of())).status);
        assertEquals("instruction",production.detail(manager,id).get("nodeKey"));
        assertEquals(1,((List<?>)production.detail(staff,id).get("submissions")).size());
        assertEquals(0,((List<?>)production.detail(other,id).get("submissions")).size());
        assertEquals(403,assertThrows(ApiFault.class,()->production.submit(viewer,key(),key(),id,body)).status);
        assertEquals(403,assertThrows(ApiFault.class,()->production.createBatch(staff,key(),key(),Map.of())).status);
        assertEquals(403,assertThrows(ApiFault.class,()->production.recordAlarm(staff,key(),key(),Map.of())).status);
        var next=node(id,"prepare");production.updateNode(manager,key(),key(),id,next);
        assertEquals(409,assertThrows(ApiFault.class,()->production.updateNode(manager,key(),key(),id,next)).status);
        assertEquals(2,((List<?>)production.detail(viewer,id).get("history")).size());
        assertEquals(409,assertThrows(ApiFault.class,()->production.updateNode(manager,key(),key(),id,node(id,"stored"))).status);
    }
    /** 先后两次登记同一道工序，跨上海日界线也只投产一次。较早投产的批次不能因换罐重新计入当月。 */
    @Test @SuppressWarnings("unchecked")
    void boardCountsFirstEntryEvenWhenEquipmentChanges(){
        Actor employee=user("EMPLOYEE");
        assertEquals(403,assertThrows(ApiFault.class,()->production.boardInsights(employee)).status);
        var manager=user("PRODUCTION_MANAGER");
        UUID id=batch(manager);
        for(String step:List.of("prepare","pick","work_01"))production.updateNode(manager,key(),key(),id,node(id,step));
        // 取窗口第一天上海零点，对应 UTC 前一日 16 时。第二条登记仍在今天。
        db.update("""
            UPDATE portal.production_node_event SET changed_at=
                ((now() AT TIME ZONE 'Asia/Shanghai')::date-29)::timestamp AT TIME ZONE 'Asia/Shanghai'
            WHERE batch_id=? AND node_key='work_01'
            """,id);
        var first=db.required("""
            SELECT changed_at,(now() AT TIME ZONE 'Asia/Shanghai')::date-29 AS start_day
            FROM portal.production_node_event WHERE batch_id=? AND node_key='work_01'
            """,id);
        var change=new HashMap<>(node(id,"work_01"));
        change.put("equipment","TK102");
        production.updateNode(manager,key(),key(),id,change);
        var board=production.boardInsights(viewer);
        var days=(List<Map<String,Object>>)board.get("days");
        assertEquals(List.of(Map.of("day",first.get("start_day"),"batchId",id,"started",true,"stored",false)),
                days.stream().filter(d->id.equals(d.get("batchId"))).toList());
        var entered=(List<Map<String,Object>>)board.get("entered");
        assertTrue(entered.contains(Map.of("batchId",id,"at",first.get("changed_at"))));
        var events=(List<Map<String,Object>>)board.get("events");
        assertEquals(30,events.size());
        assertTrue(events.stream().anyMatch(e->id.equals(e.get("batchId")) && "更新设备记录 · 溶糖".equals(e.get("label"))));
        assertEquals(events,production.boardInsights(viewer).get("events"));
        db.update("""
            UPDATE portal.production_node_event SET changed_at=changed_at-interval '1 second'
            WHERE batch_id=? AND batch_version=4
            """,id);
        var outside=(List<Map<String,Object>>)production.boardInsights(viewer).get("days");
        assertFalse(outside.stream().anyMatch(d->id.equals(d.get("batchId"))));
    }
    /** 分装现场车间与批次生产车间分别存储；待归属报警不投射到任一批。 */
    @Test void manualAlarmsKeepSourceAndBatchAndRecoveryIndependent(){
        var manager=user("PRODUCTION_MANAGER");
        UUID id=batch(manager);
        var input=Sql.map("batchId",id,"workshop","B15","nodeName","浆料分装","equipment","分装罐 A","instrument","重量","value",52,"limitValue",50,"unit","kg","direction","HIGH");
        UUID alarm=(UUID)production.recordAlarm(manager,key(),key(),input).get("id");
        var active=production.equipmentAlarms(admin,id);
        assertEquals(1,active.size());assertEquals("B15",active.getFirst().get("workshop"));assertEquals("B33",production.detail(viewer,id).get("workshop"));
        assertEquals(true,active.getFirst().get("active"));
        input.put("batchId",null);
        UUID shared=(UUID)production.recordAlarm(manager,key(),key(),input).get("id");
        assertEquals(1,production.equipmentAlarms(admin,id).size());
        assertEquals(403,assertThrows(ApiFault.class,()->production.resolve(viewer,key(),key(),alarm,Map.of())).status);
        production.resolve(manager,key(),key(),alarm,Map.of());
        var history=production.equipmentAlarms(admin,id);
        assertNotNull(history.getFirst().get("resolvedAt"));assertEquals(false,history.getFirst().get("active"));
        assertTrue(production.equipmentAlarms(admin,null).stream().anyMatch(a -> shared.equals(a.get("id")) && a.get("batchId")==null));
        for(var actor:List.of(viewer,staff,manager)){
            assertFalse(production.overview(actor).containsKey("alarms"));
            assertFalse(production.detail(actor,id).containsKey("alarms"));
            var events=production.boardInsights(actor).get("events").toString();
            assertFalse(events.contains("alarm:") || events.contains("recovery:") || events.contains("limitValue"));
            assertEquals(403,assertThrows(ApiFault.class,()->production.leaderAlerts(actor)).status);
        }
        for(var actor:List.of(viewer,staff)){
            assertEquals(403,assertThrows(ApiFault.class,()->production.equipmentAlarms(actor,id)).status);
            assertEquals(403,assertThrows(ApiFault.class,()->production.equipmentAlarms(actor,null)).status);
        }
        assertEquals(409,assertThrows(ApiFault.class,()->production.resolve(manager,key(),key(),alarm,Map.of())).status);
    }
    /** 平台 IT 查两车间；兼任生产管理也不能叠加写权限。 */
    @Test void itReadsProductionWithoutBusinessWrites(){
        var named=user("IT_ADMIN");
        db.update("""
            INSERT INTO iam.user_role(id,user_id,role_id,valid_from,assigned_by,module,role_code)
            SELECT ?,?,id,CURRENT_TIMESTAMP,?,module,code FROM iam.role WHERE module='PLATFORM' AND code='PRODUCTION_MANAGER'
            """,key(),named.userId(),admin.userId());
        var id=batch(user("PRODUCTION_MANAGER"));
        for(var it:List.of(admin,loginAgain(named))){
            assertTrue(it.systemAdministrator());
            assertEquals(Set.of("PLATFORM.PRODUCTION_VIEW","PLATFORM.PRODUCTION_LEADER_VIEW"),
                it.actions().stream().filter(c->c.startsWith("PLATFORM.PRODUCTION_")).collect(java.util.stream.Collectors.toSet()));
            assertEquals(2,db.count("SELECT count(*) FROM portal.production_leader_workshops(?)",it.userId()));
            assertEquals(0,db.count("""
                SELECT count(*) FROM iam.permission WHERE starts_with(code,'PLATFORM.PRODUCTION_')
                  AND iam.action_enabled(?,code) <> (code IN ('PLATFORM.PRODUCTION_VIEW','PLATFORM.PRODUCTION_LEADER_VIEW'))
                """,it.userId()));
            assertEquals(false,production.overview(it).get("canManage"));
            var directory=production.leaderRules(it);
            assertEquals(false,directory.get("canManage"));
            assertEquals(false,directory.get("canHandle"));
            assertNotNull(production.catalog(it).get("products"));
            assertNotNull(production.equipment(it).get("items"));
            assertEquals(403,assertThrows(ApiFault.class,()->production.createBatch(it,key(),key(),Map.of())).status);
            assertEquals(403,assertThrows(ApiFault.class,()->production.updateNode(it,key(),key(),id,node(id,"prepare"))).status);
            assertEquals(403,assertThrows(ApiFault.class,()->production.submit(it,key(),key(),id,Map.of())).status);
            assertEquals(403,assertThrows(ApiFault.class,()->production.product(it,key(),key(),null,Map.of())).status);
            assertEquals(403,assertThrows(ApiFault.class,()->production.saveEquipment(it,key(),key(),null,Map.of())).status);
            assertEquals(403,assertThrows(ApiFault.class,()->production.importHistory(it,key(),key(),"MANUAL",null,Map.of())).status);
            assertEquals(403,assertThrows(ApiFault.class,()->production.saveRule(it,key(),key(),Map.of())).status);
            assertEquals(403,assertThrows(ApiFault.class,()->production.handleAlert(it,key(),key(),key(),Map.of())).status);
            assertEquals(403,assertThrows(ApiFault.class,()->production.recordAlarm(it,key(),key(),Map.of())).status);
            assertEquals("instruction",production.detail(it,id).get("nodeKey"));
        }
    }

    /** 原岗位不自动继承领导查看或新增业务职责。 */
    @Test void reviewNewActionsAreOptIn() {
        var names = List.of("CREATE","CORRECT","IMPORT","LEADER_VIEW","RULE","HANDLE")
            .stream().map(s -> "PLATFORM.PRODUCTION_" + s).toList();
        assertTrue(admin.actions().contains("PLATFORM.ROLES_MANAGE"));
        for (var actor : List.of(staff,user("PRODUCTION_VIEWER"),user("PRODUCTION_MANAGER"))) {
            assertFalse(actor.actions().isEmpty());
            for (var action : names) assertFalse(actor.actions().contains(action), action);
        }
    }
    private void setScope(Actor person,String role,List<String> scopes){
        var roleId=db.required("SELECT id FROM iam.role WHERE module='PLATFORM' AND code=?",role).get("id");
        int version=((Number)directory.userRoles(admin,person.userId()).get("authVersion")).intValue();
        directory.assignRoles(new Commands.Context(admin,key(),key(),"PUT /admin/users/roles",null,version),person.userId(),
            Sql.map("roles",List.of(Map.of("roleId",roleId)),"productionScopes",scopes,"reason","隔离验证"));
    }

    /** 真实角色与车间范围取交集。独立建批不授予查看台账、管理附件或办理其他车间的权限。 */
    @Test void createOnlyIsScopedAndLegacyCommandsCannotWriteNewBatches(){
        Actor maker=user("PRODUCTION_CREATE");
        var product=production.product(user("PRODUCTION_REGISTRAR"),key(),key(),null,Sql.map(
            "name","模拟产品-"+key(),"template","B33_WHITE_V1","ownerId",staff.userId(),
            "steps",List.of(instructionStep("模拟步骤","测试")))).get("id");
        var input=Sql.map("productId",product,"productVersion",1,"batchNo","隔离-"+key(),"quantity","1","unit","kg",
            "procedureNo","GY","procedureVersion","A","recordNo","JL","author","制定","approver","批准","reviewer","审核",
            "materials",List.of(Map.of("name","原料","quantity","1","unit","kg")));
        assertEquals(403,assertThrows(ApiFault.class,()->production.createBatch(maker,key(),key(),input)).status);
        assertEquals(403,assertThrows(ApiFault.class,()->production.recordAlarm(maker,key(),key(),Map.of())).status);
        assertEquals(403,assertThrows(ApiFault.class,()->production.equipmentAlarms(maker,null)).status);
        assertEquals(400,assertThrows(ApiFault.class,()->setScope(maker,"PRODUCTION_CREATE",List.of("LEADER:B33"))).status);
        assertEquals(403,assertThrows(ApiFault.class,()->directory.assignRoles(
            new Commands.Context(staff,key(),key(),"PUT /admin/users/roles",null,1),maker.userId(),Map.of())).status);
        setScope(maker,"PRODUCTION_CREATE",List.of("ENTRY:B15"));
        assertEquals(Set.of("ENTRY:B15"),directory.userRoles(admin,maker.userId()).get("productionScopes"));
        assertEquals(401,assertThrows(ApiFault.class,()->production.createBatch(maker,key(),key(),input)).status);
        var refreshed=loginAgain(maker);
        assertEquals(403,assertThrows(ApiFault.class,()->production.createBatch(refreshed,key(),key(),input)).status);
        assertEquals(List.of(),production.catalog(refreshed).get("products"));
        setScope(refreshed,"PRODUCTION_CREATE",List.of("ENTRY:B33"));
        var allowed=loginAgain(maker);
        assertEquals(List.of("B33"),production.overview(allowed).get("createWorkshops"));
        UUID op=key();
        var result=production.createBatch(allowed,op,key(),input);
        assertEquals(result,production.createBatch(allowed,op,key(),input));
        UUID id=(UUID)result.get("id");
        assertEquals("STRUCTURED",production.detail(allowed,id).get("entryMode"));
        assertEquals(409,assertThrows(ApiFault.class,()->production.updateNode(staff,key(),key(),id,node(id,"instruction"))).status);
        assertEquals(409,assertThrows(ApiFault.class,()->evidence(staff,id,"instruction","01","模拟",null)).status);
        assertEquals(409,assertThrows(ApiFault.class,()->production.confirmQc(staff,key(),key(),id,Map.of())).status);
        assertEquals(0,db.count("SELECT count(*) FROM portal.production_submission WHERE batch_id=?",id));
        assertEquals("DRAFT",production.detail(staff,id).get("pickingState"));
        // 没有记录表的纯说明工艺也必须能正常领料、执行并交给后续节点。
        pickMaterials(id);
        var picked=production.detail(staff,id);
        assertEquals("CHECKED",picked.get("pickingState"));
        UUID run=execute(staff,id,"START",Map.of("nodeKey","step_4","batchVersion",picked.get("version"),"startedAt","2026-12-01T02:00:00Z"));
        execute(staff,run,"FINISH",Map.of("runVersion",1,"endedAt","2026-12-01T03:00:00Z"));
        execute(staff,id,"SEND",nextForm(id,"transfer"));
        assertEquals("transfer",production.detail(staff,id).get("nodeKey"));
        db.update("UPDATE portal.production_batch SET data_origin='MANUAL' WHERE id=?",id);
        assertEquals(409,assertThrows(ApiFault.class,()->production.job(staff,key(),key(),id,"ASSIGN",Map.of("nodeKey","pick","personId",other.userId()))).status);
        assertFalse(production.overview(staff).get("batches").toString().contains(id.toString()));
        assertFalse(production.boardInsights(staff).toString().contains(id.toString()));
        setScope(allowed,"PRODUCTION_VIEWER",List.of());
        assertEquals(Set.of(),directory.userRoles(admin,maker.userId()).get("productionScopes"));
        assertFalse(loginAgain(maker).actions().contains("PLATFORM.PRODUCTION_CREATE"));
    }

    /** 只构造一条已判定事件，用真实登录账号核验按分装地点查看、处理完成移出和撤权。 */
    @Test void leaderAlertsFollowExecutionSiteAndWithdrawnAccess(){
        var reader=user("PRODUCTION_LEADER_VIEW");
        assertFalse(reader.actions().contains("PLATFORM.PRODUCTION_RULE"));
        assertFalse(reader.actions().contains("PLATFORM.PRODUCTION_HANDLE"));
        assertEquals(403,assertThrows(ApiFault.class,()->production.leaderAlerts(reader)).status);
        var manager=user("PRODUCTION_MANAGER");
        UUID id=batch(manager),run=key(),form=key(),metric=key(),reading=key(),rule=key(),alert=key();
        db.update("UPDATE portal.production_batch SET entry_mode='STRUCTURED',node_key='work_01' WHERE id=?",id);
        db.update("INSERT INTO portal.production_step_run(id,batch_id,route_code,node_key,execution_site,state,started_at) VALUES(?,?,'B33_WHITE_V1','work_01','B15','OPEN',now())",run,id);
        db.update("INSERT INTO portal.production_form(id,route_code,node_key,code,name,sort_order) VALUES(?,'B33_WHITE_V1','work_01','Q','测试表',1)",form);
        db.update("INSERT INTO portal.production_metric(id,form_id,code,name,value_type,mode,sort_order) VALUES(?,?,'M','测试指标','NUMBER','ONCE',1)",metric,form);
        db.update("INSERT INTO portal.production_reading(id,run_id,metric_id,mode,occurrence) VALUES(?,?,?,'ONCE',1)",reading,run,metric);
        db.update("INSERT INTO portal.production_reading_revision(reading_id,rev,numeric_value,recorded_by) VALUES(?,1,82,?)",reading,staff.userId());
        db.update("INSERT INTO portal.production_rule(id,metric_id,version,high_limit,enabled,created_by,valid_from) VALUES(?,?,1,80,true,?,now())",rule,metric,reader.userId());
        db.update("INSERT INTO portal.production_evaluation(reading_id,rev,rule_id,outcome) VALUES(?,1,?,'HIGH')",reading,rule);
        db.update("INSERT INTO portal.production_alert(id,reading_id,rev,direction,trigger_value,high_limit) VALUES(?,?,1,'HIGH',82,80)",alert,reading);
        setScope(reader,"PRODUCTION_LEADER_VIEW",List.of("LEADER:B33"));
        assertTrue(production.leaderAlerts(loginAgain(reader)).isEmpty());
        setScope(reader,"PRODUCTION_LEADER_VIEW",List.of("LEADER:B15"));
        var active=loginAgain(reader);
        assertEquals(alert,production.leaderAlerts(active).getFirst().get("id"));
        assertFalse(production.overview(viewer).toString().contains("highLimit"));
        assertFalse(production.detail(staff,id).toString().contains("triggerValue"));
        assertEquals(403,assertThrows(ApiFault.class,()->production.equipmentAlarms(active,null)).status);
        db.update("UPDATE portal.production_batch SET is_sample=true WHERE id=?",id);
        assertTrue(production.leaderAlerts(active).isEmpty());
        db.update("UPDATE portal.production_batch SET is_sample=false WHERE id=?",id);
        db.update("UPDATE portal.production_alert SET status='DONE' WHERE id=?",alert);
        assertTrue(production.leaderAlerts(active).isEmpty());
        setScope(active,"PRODUCTION_LEADER_VIEW",List.of());
        assertEquals(403,assertThrows(ApiFault.class,()->production.leaderAlerts(loginAgain(reader))).status);
    }

    /** 报告、QA放行凭证和入库凭证互相独立；管理员明确选中的结论即时进入看板。 */
    @Test void qcReleaseAndStockReceiptAreIndependent(){
        var manager=user("PRODUCTION_MANAGER");
        UUID id=batch(manager),otherBatch=batch(manager);
        for(var n:db.rows("SELECT key FROM portal.production_node WHERE route_code='B33_WHITE_V1' AND key NOT IN('instruction','release','stored') ORDER BY seq"))
            production.updateNode(manager,key(),key(),id,node(id,(String)n.get("key")));
        UUID report=evidence(staff,id,"qc","QC-1","合格",null);
        evidence(staff,id,"qc","QC-2","待复核",null);
        UUID foreign=evidence(staff,otherBatch,"qc","QC-other","合格",null);
        assertNull(production.detail(viewer,id).get("qcResult"));
        assertEquals(404,assertThrows(ApiFault.class,()->production.confirmQc(manager,key(),key(),id,Map.of("submissionId",foreign,"version",node(id,"qc").get("version")))).status);
        production.confirmQc(manager,key(),key(),id,Map.of("submissionId",report,"version",node(id,"qc").get("version")));
        var observed=production.detail(viewer,id);assertEquals("QC-1",observed.get("qcDocumentNo"));assertEquals("合格",observed.get("qcResult"));assertEquals("qc",observed.get("nodeKey"));
        assertEquals(409,assertThrows(ApiFault.class,()->production.updateNode(manager,key(),key(),id,node(id,"release"))).status);
        evidence(staff,id,"release","QA-01","已放行",null);production.updateNode(manager,key(),key(),id,node(id,"release"));
        assertEquals(409,assertThrows(ApiFault.class,()->production.updateNode(manager,key(),key(),id,node(id,"stored"))).status);
        evidence(staff,id,"stored","WH-01","",null);production.updateNode(manager,key(),key(),id,node(id,"stored"));
        assertEquals("stored",production.detail(viewer,id).get("stage"));
        var board=production.boardInsights(viewer);
        @SuppressWarnings("unchecked") var days=(List<Map<String,Object>>)board.get("days");
        assertEquals(1,days.stream().filter(d->id.equals(d.get("batchId")) && Boolean.TRUE.equals(d.get("started"))).count());
        assertEquals(1,days.stream().filter(d->id.equals(d.get("batchId")) && Boolean.TRUE.equals(d.get("stored"))).count());
        @SuppressWarnings("unchecked") var entered=(List<Map<String,Object>>)board.get("entered");
        assertFalse(entered.stream().anyMatch(e->id.equals(e.get("batchId"))));
    }
    /** 真实上传、分片、合并、扫描和下载，跨批绑定或读取他人附件均不能成功。 */
    @Test void inspectedFileStaysWithItsBatchAndAuthor() throws Exception {
        var manager=user("PRODUCTION_MANAGER");
        UUID a=batch(manager),b=batch(manager);
        db.update("INSERT INTO iam.service_identity(id,service_type,name,allowed_module,department_scope,allowed_actions,credential_ref,valid_until) VALUES(?,'FILE_CHECK','生产测试扫描','PLATFORM',?::uuid[],'{FILE_CHECK}','isolated',CURRENT_TIMESTAMP+interval '1 day')",SCANNER,"{"+department+"}");
        byte[] pdf="%PDF-1.4\nProduction sample".getBytes(StandardCharsets.UTF_8);String sha=digest(pdf,"SHA-256");
        var body=Sql.map("module","PLATFORM","businessContextId",a,"originalName","备料单.pdf","expectedSize",pdf.length,"expectedSha256",sha,"expectedMediaType","application/pdf","purpose","PRODUCTION_RECORD");
        UUID up=(UUID)uploads.create(staff,body,key(),key()).get("uploadId");
        uploads.part(staff,up,1,"bytes 0-"+(pdf.length-1)+"/"+pdf.length,pdf.length,sha,new ByteArrayInputStream(pdf),key());
        var task=uploads.complete(staff,up,Map.of("partCount",1,"finalSha256",sha),key(),key());
        UUID job=(UUID)task.get("jobId"),object=assembly.assemble(staff,job,key());
        assertEquals(404,assertThrows(ApiFault.class,()->evidence(staff,a,"prepare","WH","",up)).status);
        inspection.inspect(staff,job,key());
        assertEquals(404,assertThrows(ApiFault.class,()->evidence(staff,b,"prepare","WH","",up)).status);
        assertEquals(404,assertThrows(ApiFault.class,()->evidence(other,a,"prepare","WH","",up)).status);
        evidence(staff,a,"prepare","WH","",up);
        assertEquals(404,assertThrows(ApiFault.class,()->production.download(staff,b,object,key())).status);
        assertEquals(404,assertThrows(ApiFault.class,()->production.download(other,a,object,key())).status);
        assertEquals(404,assertThrows(ApiFault.class,()->production.download(viewer,a,object,key())).status);
        assertArrayEquals(pdf,Files.readAllBytes(production.download(staff,a,object,key()).path()));
        assertArrayEquals(pdf,Files.readAllBytes(production.download(admin,a,object,key()).path()));
    }
    @Autowired com.company.platform.production.ProductionHistory history;

    private Actor importer(String site){
        var u=user("PRODUCTION_IMPORT");
        setScope(u,"PRODUCTION_IMPORT",List.of("IMPORT:"+site));
        return loginAgain(u);
    }

    private UUID checkedUpload(Actor actor,UUID context,byte[] bytes,boolean workbook) throws Exception {
        db.update("INSERT INTO iam.service_identity(id,service_type,name,allowed_module,department_scope,allowed_actions,credential_ref,valid_until) VALUES(?,'FILE_CHECK','生产测试扫描','PLATFORM',?::uuid[],'{FILE_CHECK}','isolated',CURRENT_TIMESTAMP+interval '1 day')",SCANNER,"{"+department+"}");
        String sha=digest(bytes,"SHA-256");
        var body=Sql.map("module","PLATFORM","businessContextId",context,"originalName",workbook?"纸单.xlsx":"检验单.pdf",
            "expectedSize",bytes.length,"expectedSha256",sha,"expectedMediaType",workbook?com.company.platform.intake.ImportWorkbook.MEDIA:"application/pdf",
            "purpose",workbook?"PRODUCTION_HISTORY":"PRODUCTION_RECORD");
        UUID upload=(UUID)uploads.create(actor,body,key(),key()).get("uploadId");
        uploads.part(actor,upload,1,"bytes 0-"+(bytes.length-1)+"/"+bytes.length,bytes.length,sha,new ByteArrayInputStream(bytes),key());
        var task=uploads.complete(actor,upload,Map.of("partCount",1,"finalSha256",sha),key(),key());
        UUID job=(UUID)task.get("jobId");
        assembly.assemble(actor,job,key());
        inspection.inspect(actor,job,key());
        return upload;
    }

    @Test void structuredQualityAcceptsInspectedOriginal() throws Exception {
        var f=createRunFixture();
        pickMaterials(f.batch());
        var run=execute(staff,f.batch(),"START",starting(f));
        var point=db.required("SELECT id FROM portal.production_test_point WHERE form_id=?",f.qc()).get("id");
        var request=execute(staff,run,"REQUEST",Sql.map("pointId",point,"runVersion",1,"senderName","员工A","sentAt","2026-12-01T02:03:00Z"));
        var upload=checkedUpload(staff,f.batch(),"%PDF-1.4\nQC original".getBytes(StandardCharsets.UTF_8),false);
        var round=execute(staff,request,"ROUND",Sql.map("runVersion",2,"reportNo","质检01","conclusion","完成","finishedAt","2026-12-01T02:10:00Z",
            "values",List.of(),"uploadId",upload));
        assertEquals(1,db.count("""
            SELECT count(*) FROM portal.production_test_round r JOIN portal.production_submission s ON s.id=r.submission_id
            WHERE r.id=? AND s.object_id IS NOT NULL
            """,round));
    }

    private void fill(org.apache.poi.ss.usermodel.Sheet sheet,String... values){
        var row=sheet.createRow(sheet.getLastRowNum()+1);
        for(int i=0;i<values.length;i++)row.createCell(i).setCellValue(values[i]);
    }

    /** 隔离库可同时有多个已启用产品，按本用例建批时固定的工艺版本取导入模板。 */
    private Map<String,Object> historyRoute(Actor author, RunFixture fixture) {
        var code=production.detail(staff,fixture.batch()).get("executionRoute");
        return history.versions(author).stream().filter(r->code.equals(r.get("routeCode"))).findFirst().orElseThrow();
    }

    /** 新模板可按步骤读取原件日期和跨日时间。仅耗时可补录，冲突与错误归属按整批拒收。 */
    @Test @SuppressWarnings("unchecked")
    void historyImportsOperationTimesAndChecksDirectMinutes() throws Exception {
        var step=instructionStep("溶糖","");
        step.put("forms",List.of(Sql.map("code","F","name","升温记录","metrics",List.of(
            Sql.map("code","FROM","name","开始","inputType","DATETIME","operationCode","DO","mode","ONCE"),
            Sql.map("code","TO","name","结束","inputType","DATETIME","operationCode","DO","mode","ONCE"),
            Sql.map("code","MIN","name","升温时长","inputType","DURATION","operationCode","DO","mode","ONCE","unit","min","project","时长",
                "startRef",Map.of("formCode","F","metricCode","FROM"),"endRef",Map.of("formCode","F","metricCode","TO"))))));
        UUID product=(UUID)production.product(user("PRODUCTION_REGISTRAR"),key(),key(),null,Sql.map("name","历史计时-"+key(),
            "template","B33_WHITE_V1","ownerId",staff.userId(),"steps",List.of(step))).get("id");
        var author=importer("B33");
        var version=history.versions(author).stream().filter(v->product.equals(v.get("productId"))).findFirst().orElseThrow();
        String route=(String)version.get("routeCode");
        var fields=(List<Map<String,Object>>)history.fields(author,product,route).get("metrics");
        var timer=fields.stream().filter(m->"DURATION".equals(m.get("inputType"))).findFirst().orElseThrow();
        assertEquals("DO",timer.get("operationCode"));
        assertEquals("时长",timer.get("project"));
        assertEquals("F / FROM",timer.get("startRef"));
        var out=new java.io.ByteArrayOutputStream();
        try(var book=new org.apache.poi.xssf.usermodel.XSSFWorkbook(new ByteArrayInputStream(history.template(author,product,route)))){
            var batches=book.getSheetAt(0);
            var log=book.getSheetAt(1);
            assertEquals("生产日期",batches.getRow(1).getCell(4).toString());
            assertEquals("步骤编码",log.getRow(1).getCell(10).toString());
            fill(batches,"H1");
            var day=batches.getRow(2).createCell(4);
            var style=book.createCellStyle();
            style.setDataFormat(book.createDataFormat().getFormat("yyyy-mm-dd hh:mm:ss"));
            day.setCellValue(LocalDate.of(2025,1,2));day.setCellStyle(style);
            fill(log,"H1","OP","","","F","TO","","2025-01-03 00:01:03","","","DO");
            fill(log,"H1","OP","","","F","FROM","","","","","DO");
            var from=log.getRow(3).getCell(7);
            from.setCellValue(java.time.LocalDateTime.of(2025,1,2,23,58,1));from.setCellStyle(style);
            fill(batches,"H2");
            fill(log,"H2","OP","","","F","FROM","","2025-01-02 12:10");
            fill(log,"H2","OP","","","F","TO","","2025-01-02 12:40");
            fill(log,"H2","OP","","","F","MIN","","31","min");
            book.write(out);
        }
        var upload=checkedUpload(author,product,out.toByteArray(),true);
        var preview=production.importHistory(author,key(),key(),"PREVIEW",null,Sql.map("productId",product,"routeCode",route,"uploadId",upload));
        assertTrue(preview.get("errors").toString().contains("30 分钟不一致"),preview.toString());
        production.importHistory(author,key(),key(),"COMMIT",(UUID)preview.get("id"),Map.of());
        var ledger=history.ledger(author,product,route,"H");
        assertEquals(1,ledger.size());
        assertEquals("2025-01-02",ledger.getFirst().get("historyDate"));
        assertEquals(1,db.required("SELECT recipe_version FROM portal.production_batch WHERE id=?",ledger.getFirst().get("id")).get("recipe_version"));
        var direct=Sql.map("productId",product,"routeCode",route,"rows",List.of(
            Map.of("sheet",0,"cells",List.of("H3","","","","2025-01-04")),
            Map.of("sheet",1,"cells",List.of("H3","OP","","","F","MIN","","0","min","","DO"))));
        assertEquals("FINISHED",production.importHistory(author,key(),key(),"MANUAL",null,direct).get("state"));
        var trend=production.leaderTrends(leader("PRODUCTION_RULE","B33"),List.of((UUID)timer.get("metricId")),10,null,null,null,"HISTORY");
        assertEquals(List.of("3.03","0"),trend.stream().map(r->r.get("value")).toList());
        assertEquals("2025-01-02T23:58:01",trend.getFirst().get("startTime"));
        assertEquals("2025-01-03T00:01:03",trend.getFirst().get("endTime"));
        assertNull(trend.getLast().get("startTime"));
        assertNull(trend.getLast().get("measuredAt"));
        var bad=Sql.map("productId",product,"routeCode",route,"rows",List.of(
            Map.of("sheet",0,"cells",List.of("H4","","","","2025-02-29")),
            Map.of("sheet",1,"cells",List.of("H4","OP","","","F","MIN","","-1","min","","DO")),
            Map.of("sheet",1,"cells",List.of("H4","OP","","","F","FROM","","2025-01-02 12:10","","","WRONG")),
            Map.of("sheet",1,"cells",List.of("H4","OP","","","F","TO","","2025-02-29 12:10","","","DO"))));
        var failed=production.importHistory(author,key(),key(),"MANUAL",null,bad);
        assertEquals(4,((List<?>)failed.get("errors")).size());
        assertTrue(history.ledger(author,product,route,"H4").isEmpty());
    }

    @Test void historyRoundTripIsScopedAndCommitsOnlyEligibleBatches() throws Exception {
        var f=createRunFixture();
        var author=importer("B33");
        var route=historyRoute(author,f);
        var product=(UUID)route.get("productId");
        var code=(String)route.get("routeCode");
        assertTrue(history.versions(importer("B15")).isEmpty());
        assertEquals(403,assertThrows(ApiFault.class,()->history.template(staff,product,code)).status);
        String equipment=(String)db.required("SELECT code FROM portal.production_equipment WHERE id=?",f.machine()).get("code");
        var owner=leader("PRODUCTION_RULE","B33");
        production.saveRule(owner,key(),key(),Sql.map("metricId",f.repeat(),"version",0,"enabled",true,"lowLimit","0","highLimit","10"));
        var out=new java.io.ByteArrayOutputStream();
        try(var book=new org.apache.poi.xssf.usermodel.XSSFWorkbook(new ByteArrayInputStream(history.template(author,product,code)))){
            assertEquals("@",book.getSheetAt(0).getColumnStyle(0).getDataFormatString());
            // 已经下载的首版工作簿没有生产日期和步骤编码。
            for(int i=0;i<3;i++){
                var sheet=book.getSheetAt(i);
                sheet.getRow(0).getCell(0).setCellValue("IMS-PRODUCTION-1");
                if(i<2)sheet.getRow(1).removeCell(sheet.getRow(1).getCell(i==0?4:10));
            }
            fill(book.getSheetAt(0),"0001","JL01","QC01","合格");
            fill(book.getSheetAt(0),"0002");
            fill(book.getSheetAt(0),"0003");
            fill(book.getSheetAt(0),"0004");
            fill(book.getSheetAt(1),"0004","A","","","F","N","1","3","kg");
            book.getSheetAt(1).getRow(2).getCell(2).setCellValue(101d);
            fill(book.getSheetAt(1),"0001","A",equipment,"SIM-01","F","N","1","29.5","kg","2021-03-04 14:10:06");
            fill(book.getSheetAt(1),"0001","A","","","F","N","2","0","kg");
            fill(book.getSheetAt(1),"0002","A","","","F","T","","完整");
            fill(book.getSheetAt(1),"0002","A","","","F","N","1","1","g");
            fill(book.getSheetAt(2),"0001","A","Q","Q1","1","1","R1","待复核","","N","1","4","kg");
            fill(book.getSheetAt(2),"0001","A","Q","Q1","1","2","R2","复检完成");
            book.write(out);
        }
        UUID upload=checkedUpload(author,product,out.toByteArray(),true);
        var preview=production.importHistory(author,key(),key(),"PREVIEW",null,Sql.map("productId",product,"routeCode",code,"uploadId",upload));
        assertEquals("PREVIEW",preview.get("state"));
        assertTrue(preview.get("errors").toString().contains("单位"));
        assertTrue(history.ledger(author,product,code,"").isEmpty());
        var id=(UUID)preview.get("id");
        var another=importer("B33");
        assertEquals(404,assertThrows(ApiFault.class,()->history.report(another,id)).status);
        var source=Sql.map("productId",product,"routeCode",code,"rows",List.of(Map.of("sheet",0,"cells",List.of("0003","JL","",""))));
        assertEquals("FINISHED",production.importHistory(author,key(),key(),"MANUAL",null,source).get("state"));
        var result=production.importHistory(author,key(),key(),"COMMIT",id,Map.of());
        assertEquals(result,production.importHistory(author,key(),key(),"COMMIT",id,Map.of()));
        assertEquals(3,((List<?>)result.get("errors")).size());
        assertTrue(result.get("errors").toString().contains("original=101"));
        var ledger=history.ledger(another,product,code,"000");
        assertEquals(2,ledger.size());
        assertTrue(history.ledger(author,product,code,"0002").isEmpty());
        var row=history.ledger(author,product,code,"0001").getFirst();
        assertEquals("EXCEL",row.get("dataOrigin"));
        assertEquals("QC01",row.get("qcDocumentNo"));
        UUID batch=(UUID)row.get("id");
        var detail=history.detail(author,batch);
        assertEquals(3,((List<?>)detail.get("readings")).size());
        assertEquals(2,((List<?>)detail.get("rounds")).size());
        assertEquals(404,assertThrows(ApiFault.class,()->production.detail(admin,batch)).status);
        assertEquals(0,db.count("SELECT count(*) FROM portal.production_alert"));
        var trend=production.trends(owner,f.repeat(),batch);
        assertEquals("2021-03-04T06:10:06Z",trend.getFirst().get("measuredAt"));
        assertNull(trend.getLast().get("measuredAt"));
        assertEquals("0",trend.getLast().get("value"));
        var archived=production.leaderTrends(owner,List.of(f.repeat()),10,null,null,null,"HISTORY");
        assertEquals(List.of("0003","0001"),archived.stream().map(m->m.get("batchNo")).toList());
        assertNull(archived.getFirst().get("batchAt"));
        assertNull(archived.getFirst().get("value"));
        assertEquals("EXCEL",archived.getLast().get("dataOrigin"));
        assertEquals("2021-03-04T06:10:06Z",archived.getLast().get("batchAt"));
        assertEquals(true,archived.getLast().get("dateFromReading"));
        assertEquals(2,archived.getLast().get("count"));
        assertNull(archived.getLast().get("alertId"));
        var batches=production.leaderBatches(owner);
        assertEquals(List.of("EXCEL","MANUAL","ONLINE"),batches.stream().map(b->b.get("dataOrigin").toString()).sorted().toList());
        assertNull(batches.stream().filter(b->"0003".equals(b.get("batchNo"))).findFirst().orElseThrow().get("lastAt"));
        var paper=batches.stream().filter(b->batch.equals(b.get("id"))).findFirst().orElseThrow();
        assertEquals("EXCEL",paper.get("dataOrigin"));
        assertEquals("2021-03-04T06:10:06Z",paper.get("lastAt"));
        var records=production.leaderRecords(owner,List.of(f.batch(),batch));
        assertTrue(records.stream().anyMatch(r->"0".equals(r.get("value"))&&r.get("measuredAt")==null));
        assertTrue(records.stream().anyMatch(r->"复检完成".equals(r.get("conclusion"))&&Integer.valueOf(2).equals(r.get("roundNo"))));
        assertEquals("FAILED",production.importHistory(author,key(),key(),"MANUAL",null,source).get("state"));
    }

    @Test void invalidManualRecordsCannotWritePartialBatch(){
        var f=createRunFixture();
        var author=importer("B33");
        var route=historyRoute(author,f);
        var body=Sql.map("productId",route.get("productId"),"routeCode",route.get("routeCode"),"rows",List.of(
            Map.of("sheet",0,"cells",List.of("0004","","","")),
            Map.of("sheet",1,"cells",List.of("0004","A","","","F","T","","已记录","","")),
            Map.of("sheet",1,"cells",List.of("0004","A","","","F","T","","重复","","")),
            Map.of("sheet",1,"cells",List.of("0004","B","无效设备","","F","T","","备注","","")),
            Map.of("sheet",1,"cells",List.of("0004","A","","","F","N","3","2","kg","2022-02-30 11:30:00"))));
        var failed=production.importHistory(author,key(),key(),"MANUAL",null,body);
        assertEquals(3,((List<?>)failed.get("errors")).size());
        assertEquals(0,db.count("SELECT count(*) FROM portal.production_batch WHERE batch_no='0004'"));
    }

    /** 仅需操作说明的生产工序，独立于记录表和设备配置。 */
    private static Map<String,Object> instructionStep(String name,String note) {
        return Sql.map("name",name,"parameters","","displayNo","01","stepCode","OP","equipmentIds",List.of(),"forms",List.of(),
            "operations",List.of(Map.of("code","DO","name",name,"note",note)));
    }

    /** 未参与趋势的实测值和自动时长均按建批工艺核对。超出工艺范围照实保存，不生成管理预警。 */
    @Test @SuppressWarnings("unchecked")
    void processStandardsFollowRecipeVersionIndependentlyOfManagementRules(){
        var registrar=user("PRODUCTION_REGISTRAR");
        var step=instructionStep("溶糖","");
        var temperature=Sql.map("code","TEMP","name","温度","operationCode","DO","inputType","NUMBER","mode","MULTI",
            "unit","℃","project","温度","trendEnabled",false,"processTarget","0","processLow","-2.5","processHigh","2");
        var timer=Sql.map("code","MIN","name","升温时长","operationCode","DO","inputType","DURATION","mode","ONCE",
            "unit","min","project","时长","startRef",Map.of("formCode","F","metricCode","FROM"),
            "endRef",Map.of("formCode","F","metricCode","TO"),"processHigh","35");
        var metrics=List.of(Sql.map("code","FROM","name","起始","operationCode","DO","inputType","DATETIME","mode","ONCE"),
            Sql.map("code","TO","name","终止","operationCode","DO","inputType","DATETIME","mode","ONCE"),timer,temperature);
        step.put("forms",List.of(Sql.map("code","F","name","工艺记录","metrics",metrics)));
        var recipe=Sql.map("name","工艺标准-"+key(),"template","B33_WHITE_V1","ownerId",staff.userId(),"steps",List.of(step));
        UUID product=(UUID)production.product(registrar,key(),key(),null,recipe).get("id");
        UUID batch=(UUID)production.createBatch(user("PRODUCTION_MANAGER"),key(),key(),Sql.map("productId",product,"productVersion",1,
            "batchNo","标准-"+key(),"quantity","1","unit","kg","procedureNo","GY","procedureVersion","01","recordNo","JL",
            "author","制定","approver","批准","reviewer","审核","materials",List.of(Map.of("name","物料","quantity","1","unit","kg")))).get("id");
        String route=(String)production.detail(staff,batch).get("executionRoute");
        var copy=templates.steps(staff,route);
        var forms=(List<Map<String,Object>>)copy.getFirst().get("forms");
        var fields=(List<Map<String,Object>>)forms.getFirst().get("metrics");
        assertFalse(fields.getFirst().containsKey("processTarget"));
        assertEquals("35",fields.get(2).get("processHigh"));
        assertNull(fields.get(2).get("processLow"));
        assertEquals(false,fields.getLast().get("trendEnabled"));
        assertEquals("-2.5",fields.getLast().get("processLow"));
        fields.getLast().put("processHigh","8");
        recipe.put("steps",copy);recipe.put("version",1);recipe.put("productId",product);
        var draft=production.saveProductDraft(registrar,key(),key(),recipe);
        var edit=(Map<String,Object>)production.productDrafts(staff).getFirst().get("body");
        assertEquals(copy,edit.get("steps"));
        edit.put("draftId",draft.get("id"));edit.put("draftVersion",draft.get("version"));
        production.product(staff,key(),key(),product,edit);

        pickMaterials(batch);
        UUID run=execute(staff,batch,"START",Map.of("nodeKey","step_4","batchVersion",production.detail(staff,batch).get("version"),
            "startedAt","2026-12-01T02:00:00Z"));
        var item=((List<Map<String,Object>>)production.recordBook(staff,batch).get("items")).getFirst();
        var tables=(List<Map<String,Object>>)item.get("forms");
        var values=(List<Map<String,Object>>)tables.getFirst().get("metrics");
        assertEquals("35",values.get(2).get("processHigh"));
        assertEquals("0",values.getLast().get("processTarget"));
        assertEquals("2",values.getLast().get("processHigh"));
        assertFalse(values.getLast().containsKey("highLimit"));
        execute(staff,run,"RECORD",Sql.map("operationCode","DO","runVersion",1,"measuredAt","2026-12-01T02:45:00Z",
            "values",List.of(Map.of("metricId",values.get(0).get("id"),"value","2026-12-01T10:02"),
                Map.of("metricId",values.get(1).get("id"),"value","2026-12-01T10:44"),Map.of("metricId",values.getLast().get("id"),"value","5"))));
        assertEquals(2,db.count("SELECT count(*) FROM portal.production_current_reading WHERE run_id=? AND numeric_value IN (42,5)",run));
        assertEquals(0,db.count("SELECT count(*) FROM portal.production_alert a JOIN portal.production_reading r ON a.reading_id=r.id WHERE r.run_id=?",run));
    }

    @Test void invalidProcessStandardsCannotBePublished(){
        var registrar=user("PRODUCTION_REGISTRAR");
        var step=instructionStep("溶糖","");
        var field=Sql.map("code","N","name","温度","operationCode","DO","inputType","NUMBER","mode","ONCE");
        step.put("forms",List.of(Sql.map("code","F","name","工艺记录","metrics",List.of(field))));
        var recipe=Sql.map("template","B33_WHITE_V1","ownerId",staff.userId(),"steps",List.of(step));
        for(var standard:List.of(Map.of("processTarget","1e2"),Map.of("processLow","0","processHigh","-1"),
            Map.of("processTarget","-0.1","processLow","0"),Map.of("processHigh","0","inputType","TEXT"))){
            recipe.put("name","无效标准-"+key());
            field.putAll(standard);
            assertEquals(400,assertThrows(ApiFault.class,()->production.product(registrar,key(),key(),null,recipe)).status);
            field.keySet().removeAll(standard.keySet());
        }
    }

    /** 用旧列构造迁移前已有的指标，读取时不得虚构操作或更改原类型。 */
    @Test void legacyTemplateRemainsReadableWithoutOperations() {
        UUID form=key();
        db.update("""
            INSERT INTO portal.production_form(id,route_code,node_key,code,name,sort_order)
            VALUES(?,'B33_WHITE_V1','work_01','F','旧表',1)
            """,form);
        db.update("""
            INSERT INTO portal.production_metric(id,form_id,code,name,value_type,unit,mode,sort_order)
            VALUES(?,?,'T','温度','NUMBER','℃','ONCE',1)
            """,key(),form);
        var step=templates.steps(staff,"B33_WHITE_V1").getFirst();
        assertEquals(List.of(),step.get("operations"));
        var expected=Sql.map("code","T","name","温度","valueType","NUMBER","unit","℃","mode","ONCE",
            "operationCode","","inputType","NUMBER","required",false,"project","");
        assertEquals(List.of(Sql.map("code","F","name","旧表","metrics",List.of(expected),"testPoints",List.of())),step.get("forms"));
    }

    /** 同一产品第二道工序不能借用第一道工序的操作编码，也不能以旧式请求跳过启用检查。 */
    @Test void activationRequiresCompleteOperationsWithinEachStep() {
        var registrar=user("PRODUCTION_REGISTRAR");
        var step=instructionStep("乳化","");
        step.put("stepCode","EM");
        step.put("displayNo","02");
        var body=Sql.map("name","操作检查-"+key(),"template","B33_WHITE_V1","ownerId",staff.userId(),
            "steps",List.of(instructionStep("溶糖","核对物料"),step));
        step.remove("operations");
        rejectOperation(registrar,body,"至少添加一个操作步骤");
        step.put("operations",List.of());
        rejectOperation(registrar,body,"至少添加一个操作步骤");
        var operation=Map.of("code","MIX","name","混合");
        step.put("operations",List.of(operation,operation));
        rejectOperation(registrar,body,"操作步骤编码重复");
        step.put("operations",List.of(operation));
        rejectOperation(registrar,body,"操作说明或添加记录项");
        var metric=Sql.map("code","T","name","开始时间","mode","ONCE","valueType","TEXT","inputType","DATETIME");
        step.put("forms",List.of(Sql.map("code","F","name","记录表","metrics",List.of(metric))));
        rejectOperation(registrar,body,"选择本工序的操作步骤");
        metric.put("operationCode","DO");
        rejectOperation(registrar,body,"选择本工序的操作步骤");
        metric.put("operationCode","MIX");
        metric.put("project","时长");
        rejectOperation(registrar,body,"仅数值记录项");
        metric.remove("project");
        metric.put("required","true");
        rejectOperation(registrar,body,"是否必填");
        metric.put("required",true);
        metric.put("valueType","NUMBER");
        rejectOperation(registrar,body,"存储类型不一致");
        metric.put("valueType","TEXT");
        var timer=Sql.map("code","D","name","乳化时长","valueType","NUMBER","inputType","DURATION","operationCode","MIX","mode","ONCE",
            "project","时长","unit","min","startRef",Map.of("formCode","F","metricCode","T"));
        var form=Sql.map("code","F","name","记录表","metrics",List.of(metric,timer));
        step.put("forms",List.of(form));
        rejectOperation(registrar,body,"有效的开始和结束时间");
        timer.put("endRef",timer.get("startRef"));
        rejectOperation(registrar,body,"两个不同的单次日期时间");
        var end=new LinkedHashMap<>(metric);
        end.put("code","E");end.put("mode","MULTI");
        timer.put("endRef",Map.of("formCode","F","metricCode","E"));
        form.put("metrics",List.of(metric,end,timer));
        rejectOperation(registrar,body,"两个不同的单次日期时间");
        end.put("mode","ONCE");
        form.put("testPoints",List.of(Map.of("code","Q","name","送检")));
        rejectOperation(registrar,body,"请验表不支持自动时长");
        assertEquals(0,db.count("SELECT count(*) FROM portal.production_product WHERE name=?",body.get("name")));
    }

    /** 校验产品登记接口的错误位置，防止其他字段不合法导致误通过。 */
    private void rejectOperation(Actor registrar,Map<String,Object> body,String reason) {
        var failure=assertThrows(ApiFault.class,()->production.product(registrar,key(),key(),null,body));
        assertEquals(400,failure.status);
        assertTrue(failure.getMessage().contains("乳化")&&failure.getMessage().contains(reason),failure.getMessage());
    }

    @SuppressWarnings("unchecked")
    private List<Map<String,Object>> traceRows(Map<String,Object> parent,String field){
        return (List<Map<String,Object>>)parent.get(field);
    }

    private Map<String,Object> traceNode(Map<String,Object> trace,String key){
        return traceRows(trace,"nodes").stream().filter(n->key.equals(n.get("key"))).findFirst().orElseThrow();
    }

    /** 以同名工序、位号、重复实测、修改和跟进结案检验追溯，原始触发值仍定位到首次记录。 */
    @Test void leaderTraceRetainsRevisionsAndCompletedFollow(){
        var f=createRunFixture();
        var reader=leader("PRODUCTION_LEADER_VIEW","B33");
        var handler=leader("PRODUCTION_HANDLE","B33");
        var remote=leader("PRODUCTION_LEADER_VIEW","B15");
        production.saveRule(leader("PRODUCTION_RULE","B33"),key(),key(),
            Sql.map("metricId",f.repeat(),"version",0,"enabled",true,"highLimit","10"));
        pickMaterials(f.batch());
        var issue=production.job(staff,key(),key(),f.batch(),"REPORT",Map.of("nodeKey","pick","description","复核领料单"));
        production.job(staff,key(),key(),f.batch(),"DECIDE",Map.of("issueId",issue.get("id"),"decision","继续办理","resolution","批号已核对"));
        var run=execute(staff,f.batch(),"START",starting(f));
        execute(staff,run,"INTERRUPTION",Sql.map("runVersion",1,"reason","核实设备","at","2026-12-01T02:01:00Z","resume",false));
        execute(staff,run,"INTERRUPTION",Sql.map("runVersion",2,"at","2026-12-01T02:03:00Z","resume",true));
        var reading=execute(staff,run,"RECORD",Sql.map("formId",f.form(),"runVersion",3,"measuredAt","2026-12-01T02:04:00Z",
            "values",List.of(Map.of("metricId",f.repeat(),"value","12","pointId",f.point()))));
        var alertId=production.leaderAlerts(reader).getFirst().get("id");
        UUID follow=(UUID)production.transfer(handler,key(),key(),Sql.map("alerts",List.of(alertId),"owner",staff.userId(),
            "helpers",List.of(),"copies",List.of(),"advice","核实原始单据")).get("id");
        execute(staff,reading,"REVISE",Sql.map("rev",1,"reason","核对纸单","measuredAt","2026-12-01T02:04:00Z","value","8"));
        execute(staff,run,"RECORD",Sql.map("formId",f.form(),"runVersion",5,"measuredAt","2026-12-01T02:05:00Z",
            "values",List.of(Map.of("metricId",f.repeat(),"value","9"))));
        production.respond(staff,key(),key(),follow,Sql.map("action","提交反馈","category","经核实正常","note","已更正"));
        production.respond(handler,key(),key(),follow,Map.of("action","确认结束","note","已复核原始单据"));
        execute(staff,run,"FINISH",Map.of("runVersion",6,"endedAt","2026-12-01T02:06:00Z"));

        var trace=production.leaderTrace(reader,f.batch());
        assertEquals(5,traceRows(trace,"jobEvents").size());
        assertEquals("物料",traceRows(trace,"materials").getFirst().get("name"));
        assertEquals("批号已核对",traceRows(traceNode(trace,"pick"),"decisions").getFirst().get("resolution"));
        var step=traceNode(trace,"step_4");
        assertEquals("CLOSED",step.get("state"));
        assertEquals(run,step.get("runId"));
        assertEquals("2026-12-01T02:06:00Z",step.get("endedAt"));
        assertTrue(step.get("equipmentSnapshot").toString().contains("模拟设备"));
        assertEquals("采集",traceRows(step,"operations").getFirst().get("name"));
        assertEquals("2026-12-01T02:03:00Z",traceRows(step,"pauses").getFirst().get("resumedAt"));
        assertNull(traceNode(trace,"step_5").get("runId"));
        var metric=traceRows(traceRows(step,"forms").getFirst(),"metrics").getFirst();
        assertEquals(f.repeat(),metric.get("id"));
        var readings=traceRows(metric,"readings");
        assertEquals(2,readings.size());
        assertEquals(reading,readings.getFirst().get("id"));
        var revisions=traceRows(readings.getFirst(),"revisions");
        assertEquals(List.of("8","12"),revisions.stream().map(v->v.get("value")).toList());
        assertEquals("核对纸单",revisions.getFirst().get("reason"));
        assertEquals("SIM-01",revisions.getLast().get("pointTag"));
        var alert=traceRows(trace,"alerts").getFirst();
        assertEquals(alertId,alert.get("id"));
        assertEquals(reading,alert.get("readingId"));
        assertEquals(1,alert.get("rev"));
        assertEquals(true,alert.get("corrected"));
        assertEquals("12",alert.get("triggerValue"));
        assertEquals(follow,alert.get("followId"));
        assertEquals("DONE",alert.get("status"));
        assertEquals("已复核原始单据",alert.get("lastNote"));
        assertFalse(production.recordBook(staff,f.batch()).toString().contains(alertId.toString()));
        assertEquals(403,assertThrows(ApiFault.class,()->production.leaderTrace(staff,f.batch())).status);
        assertEquals(404,assertThrows(ApiFault.class,()->production.leaderTrace(reader,key())).status);
        assertEquals(404,assertThrows(ApiFault.class,()->production.leaderTrace(remote,f.batch())).status);
    }

    /** 以 B15 代录权限接收同一个总批，按既定路线完成沉降、匀浆和分装。 */
    private void transferAndPack(UUID batch){
        var receiver=user("PRODUCTION_CREATE");
        setScope(receiver,"PRODUCTION_CREATE",List.of("ENTRY:B15"));
        db.update("""
            INSERT INTO iam.user_role(id,user_id,role_id,valid_from,assigned_by,module,role_code)
            SELECT ?,?,id,CURRENT_TIMESTAMP,?,module,code FROM iam.role WHERE module='PLATFORM' AND code='PRODUCTION_STAFF'
            """,key(),receiver.userId(),admin.userId());
        var operator=loginAgain(receiver);
        execute(staff,batch,"SEND",nextForm(batch,"transfer"));
        var receipt=nextForm(batch,"transfer");
        receipt.put("personName","分装接收人");
        execute(operator,batch,"RECEIVE",receipt);
        for(String key:List.of("settle","blend","fill")){
            var form=nextForm(batch,key);
            form.put("documentNo","分装交接凭据");
            execute(operator,batch,"ADVANCE",form);
        }
    }

    /** 同一总批从 B33 交到 B15，再回原车间全检放行，各自只能查看本车间办理记录。 */
    @Test void leaderTraceSeparatesHandoffWorkshops(){
        var batch=finishedBatch("B33_WHITE_V1");
        var no=production.detail(staff,batch).get("batchNo");
        var source=leader("PRODUCTION_LEADER_VIEW","B33");
        var packing=leader("PRODUCTION_LEADER_VIEW","B15");
        assertTrue(production.leaderBatches(source).stream().anyMatch(b->batch.equals(b.get("id"))));
        assertTrue(production.leaderBatches(packing).stream().noneMatch(b->batch.equals(b.get("id"))));
        transferAndPack(batch);
        assertTrue(production.leaderBatches(packing).stream().anyMatch(b->batch.equals(b.get("id"))));
        confirmAndStore(batch,no,"B33");
        var packed=production.leaderBatches(packing).stream().filter(b->batch.equals(b.get("id"))).toList();
        assertEquals(1,packed.size());
        assertEquals("B15",packed.getFirst().get("executionSite"));
        assertEquals(true,packed.getFirst().get("stored"));
        assertNull(packed.getFirst().get("firstAt"));
        assertTrue(production.leaderRecords(packing,List.of(batch)).isEmpty());
        var both=production.leaderBatches(admin).stream().filter(b->batch.equals(b.get("id"))).toList();
        assertEquals(1,both.size());
        assertEquals("B33",both.getFirst().get("executionSite"));
        var b33=production.leaderTrace(source,batch);
        var b15=production.leaderTrace(packing,batch);
        assertEquals(no,b33.get("batchNo"));
        assertEquals(no,b15.get("batchNo"));
        assertEquals(false,traceNode(b33,"fill").get("visible"));
        assertFalse(b33.toString().contains("分装接收人"));
        assertFalse(b33.toString().contains("分装交接凭据"));
        assertEquals("QC-01",b33.get("qcDocumentNo"));
        assertEquals("release01",traceRows(traceNode(b33,"release"),"documents").getFirst().get("documentNo"));
        assertEquals("stored01",traceRows(traceNode(b33,"stored"),"documents").getFirst().get("documentNo"));
        assertEquals(false,b15.get("sourceVisible"));
        assertTrue(traceRows(b15,"materials").isEmpty());
        assertTrue(traceRows(b15,"jobEvents").isEmpty());
        assertTrue(traceRows(traceNode(b15,"step_4"),"forms").isEmpty());
        assertFalse(traceNode(b15,"step_4").containsKey("equipmentSnapshot"));
        assertFalse(b15.toString().contains("QC-01"));
        assertFalse(b15.toString().contains("stored01"));
        assertTrue(b15.get("handoff").toString().contains("分装接收人"));
        assertEquals("分装交接凭据",traceRows(traceNode(b15,"fill"),"documents").getFirst().get("documentNo"));
        assertEquals(traceRows(b33,"nodes").size(),traceRows(b15,"nodes").size());
    }

    /** 新工艺按同一总批贯穿发料、两道生产工序、中间复检、跨车间分装、成品全检、放行和入库。 */
    @Test void configuredBatchKeepsItsRecordsFromInstructionToStorage(){
        var sugar=instructionStep("溶糖","");
        var duration=Sql.map("code","MIN","name","升温时长","operationCode","DO","inputType","DURATION","mode","ONCE",
            "unit","min","project","时长","required",true,"processTarget","20","processLow","15","processHigh","25",
            "startRef",Map.of("formCode","F","metricCode","FROM"),"endRef",Map.of("formCode","F","metricCode","TO"));
        sugar.put("forms",List.of(Sql.map("code","F","name","溶糖记录","metrics",List.of(
            Sql.map("code","FROM","name","升温开始","operationCode","DO","inputType","DATETIME","mode","ONCE"),
            Sql.map("code","TO","name","升温结束","operationCode","DO","inputType","DATETIME","mode","ONCE"),duration))));
        var emulsion=instructionStep("乳化","");
        emulsion.put("stepCode","EM");emulsion.put("displayNo","02");
        emulsion.put("forms",List.of(
            Sql.map("code","F","name","乳化记录","metrics",List.of(Sql.map("code","RPM","name","转速","operationCode","DO",
                "inputType","NUMBER","mode","ONCE","project","转速","unit","Hz","required",true))),
            Sql.map("code","Q","name","乳化中检","testPoints",List.of(Map.of("code","Q1","name","乳化后送样")),
                "metrics",List.of(Sql.map("code","SIZE","name","粒径","inputType","NUMBER","mode","ONCE","unit","μm")))));

        // 登记员指派负责人，负责人启用工艺。建批和岗位录入只使用服务返回的工艺及记录项标识。
        var recipe=Sql.map("name","全流程验收-"+key(),"template","B33_WHITE_V1","ownerId",staff.userId());
        var draft=production.saveProductDraft(user("PRODUCTION_REGISTRAR"),key(),key(),recipe);
        recipe.put("draftId",draft.get("id"));recipe.put("draftVersion",draft.get("version"));
        recipe.put("steps",List.of(sugar,emulsion));
        var product=production.product(staff,key(),key(),null,recipe).get("id");
        var no="验收-"+key();
        var batch=(UUID)production.createBatch(user("PRODUCTION_MANAGER"),key(),key(),Sql.map("productId",product,"productVersion",1,
            "batchNo",no,"quantity","100","unit","L","procedureNo","GY","procedureVersion","01","recordNo","JL",
            "author","制定","approver","批准","reviewer","审核","materials",List.of(Map.of("name","琼脂糖","quantity","1","unit","kg")))).get("id");
        pickMaterials(batch);
        var book=production.recordBook(staff,batch);
        var steps=traceRows(book,"items");
        assertEquals(List.of("溶糖","乳化"),steps.stream().map(s->s.get("name")).toList());
        var heat=execute(staff,batch,"START",Map.of("nodeKey",steps.getFirst().get("key"),"batchVersion",book.get("batchVersion"),
            "startedAt","2026-12-01T02:00:00Z"));
        var times=traceRows(traceRows(steps.getFirst(),"forms").getFirst(),"metrics");
        var timer=times.getLast();
        assertEquals("25",timer.get("processHigh"));
        // 上海本地时间 10:00 至 10:30，工艺超限但未设置管理预警。
        execute(staff,heat,"RECORD",Sql.map("operationCode","DO","runVersion",1,"measuredAt","2026-12-01T02:30:00Z",
            "values",List.of(Map.of("metricId",timer.get("durationStartId"),"value","2026-12-01T10:00"),
                Map.of("metricId",timer.get("durationEndId"),"value","2026-12-01T10:30"))));
        execute(staff,heat,"FINISH",Map.of("runVersion",2,"endedAt","2026-12-01T02:31:00Z"));

        var mix=execute(staff,batch,"START",Map.of("nodeKey",steps.getLast().get("key"),
            "batchVersion",production.detail(staff,batch).get("version"),"startedAt","2026-12-01T02:32:00Z"));
        var speed=traceRows(traceRows(steps.getLast(),"forms").getFirst(),"metrics").getFirst();
        execute(staff,mix,"RECORD",Sql.map("operationCode","DO","runVersion",1,"measuredAt","2026-12-01T02:33:00Z",
            "values",List.of(Map.of("metricId",speed.get("id"),"value","14.5"))));
        var inspection=traceRows(production.recordBook(staff,batch),"quality").getFirst();
        assertEquals(mix,inspection.get("id"));
        var point=traceRows(inspection,"points").getFirst();
        var size=traceRows(point,"metrics").getFirst().get("id");
        var request=execute(staff,mix,"REQUEST",Sql.map("pointId",point.get("id"),"runVersion",2,
            "senderName","送样人","sentAt","2026-12-01T02:34:00Z"));
        execute(staff,request,"ROUND",Sql.map("runVersion",3,"reportNo","中检01","conclusion","待复核",
            "finishedAt","2026-12-01T02:40:00Z","values",List.of(Map.of("metricId",size,"value","101"))));
        execute(staff,request,"ROUND",Sql.map("runVersion",4,"reportNo","复检02","conclusion","合格",
            "finishedAt","2026-12-01T02:50:00Z","values",List.of(Map.of("metricId",size,"value","98"))));
        execute(staff,mix,"FINISH",Map.of("runVersion",5,"endedAt","2026-12-01T03:00:00Z"));
        transferAndPack(batch);
        confirmAndStore(batch,no,"B33");

        // 入库后从跨车间只读大屏重新取数，核对工艺标准、趋势读数和两类检验报告的来源。
        var archived=production.leaderBatches(admin).stream().filter(b->batch.equals(b.get("id"))).findFirst().orElseThrow();
        assertEquals(true,archived.get("stored"));
        var trace=production.leaderTrace(admin,batch);
        assertEquals(no,trace.get("batchNo"));assertEquals(1,trace.get("recipeVersion"));
        assertEquals("stored",trace.get("nodeKey"));assertEquals(5,traceRows(trace,"jobEvents").size());
        assertTrue(traceRows(trace,"alerts").isEmpty());
        var sugarTrace=traceNode(trace,"step_4");
        assertEquals(heat,sugarTrace.get("runId"));
        var elapsed=traceRows(traceRows(sugarTrace,"forms").getFirst(),"metrics").getLast();
        var reading=traceRows(elapsed,"readings").getFirst();
        var trend=production.leaderTrends(admin,List.of((UUID)timer.get("id")),1,null,null,batch,"ONLINE").getFirst();
        assertEquals(reading.get("id"),trend.get("readingId"));
        assertEquals("30",trend.get("value"));assertEquals("25",trend.get("processHigh"));assertNull(trend.get("alertId"));
        var sample=traceRows(traceRows(traceNode(trace,"step_5"),"quality").getFirst(),"requests").getFirst();
        assertEquals(request,sample.get("id"));
        assertEquals(List.of("101","98"),traceRows(sample,"rounds").stream().map(r->traceRows(r,"values").getFirst().get("value")).toList());
        assertEquals("B15",traceNode(trace,"fill").get("executionSite"));
        assertEquals("分装交接凭据",traceRows(traceNode(trace,"fill"),"documents").getFirst().get("documentNo"));
        assertEquals("QC-01",trace.get("qcDocumentNo"));
        assertEquals("release01",traceRows(traceNode(trace,"release"),"documents").getFirst().get("documentNo"));
        assertEquals("stored01",traceRows(traceNode(trace,"stored"),"documents").getFirst().get("documentNo"));
    }

    /** 历史补录保留纸单日期、缺失的实测时间和分轮复检，不虚构在线开工、领料或管理预警。 */
    @Test void leaderTraceReadsHistoricalQualityRounds(){
        var f=createRunFixture();
        var author=importer("B33");
        var route=historyRoute(author,f);
        var product=(UUID)route.get("productId");
        var code=(String)route.get("routeCode");
        var rows=List.of(Map.of("sheet",0,"cells",List.of("0003","JL","","","2021-03-04")),
            Map.of("sheet",1,"cells",List.of("0003","A","","","F","N","1","5","kg","","DO")),
            Map.of("sheet",2,"cells",List.of("0003","A","Q","Q1","1","1","R1","待复核","","N","1","4","kg","")),
            Map.of("sheet",2,"cells",List.of("0003","A","Q","Q1","1","2","R2","复检完成","","","","","","")));
        var result=production.importHistory(author,key(),key(),"MANUAL",null,Sql.map("productId",product,"routeCode",code,"rows",rows));
        assertEquals("FINISHED",result.get("state"),result.toString());
        var id=(UUID)history.ledger(author,product,code,"0003").getFirst().get("id");
        var reader=leader("PRODUCTION_LEADER_VIEW","B33");
        var trace=production.leaderTrace(reader,id);
        assertEquals("MANUAL",trace.get("dataOrigin"));
        assertEquals("2021-03-04",trace.get("historyDate"));
        assertTrue(traceRows(trace,"jobEvents").isEmpty());
        assertTrue(traceRows(trace,"alerts").isEmpty());
        var step=traceNode(trace,"step_4");
        assertEquals("HISTORY",step.get("state"));
        assertNull(step.get("startedAt"));
        var metric=traceRows(traceRows(step,"forms").getFirst(),"metrics").getFirst();
        var value=traceRows(traceRows(metric,"readings").getFirst(),"revisions").getFirst();
        assertEquals("5",value.get("value"));
        assertNull(value.get("measuredAt"));
        var request=traceRows(traceRows(step,"quality").getFirst(),"requests").getFirst();
        assertEquals(List.of("R1","R2"),traceRows(request,"rounds").stream().map(r->r.get("reportNo")).toList());
        assertEquals(403,assertThrows(ApiFault.class,()->production.leaderTrace(author,id)).status);
    }
}
