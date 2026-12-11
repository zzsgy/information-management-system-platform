package com.company.platform.storage;

import com.company.platform.*;
import com.company.platform.production.Production;
import org.junit.jupiter.api.*;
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
        if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:55733/ims_platform_dev_[0-9]+"))throw new IllegalStateException("必须使用独立的生产模块验收库");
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
    private Actor user(String role){
        UUID id=key();String no="PROD-"+id,password=Crypto.token();
        db.update("INSERT INTO iam.user_account(id,employee_no,name,department_id,company_email,password_hash,password_setup_required) VALUES(?,?,?,?,?,?,false)",id,no,"隔离员工",department,no+"@biolink.com",Crypto.password(password));
        db.update("INSERT INTO iam.user_role(id,user_id,role_id,valid_from,assigned_by,module,role_code) SELECT ?,?,id,CURRENT_TIMESTAMP,?,module,code FROM iam.role WHERE module='PLATFORM' AND code=?",key(),id,admin.userId(),role);
        return login(no,password);
    }
    @BeforeEach void arrange(){
        admin=login(System.getenv("IMS_PLATFORM_ADMIN_NO"),System.getenv("IMS_PLATFORM_ADMIN_PASSWORD"));
        department=key();
        db.update("INSERT INTO iam.department(id,code,name) VALUES(?,?,?)",department,"PR-"+department.toString().substring(0,8),"生产隔离岗位");
        staff=user("PRODUCTION_STAFF");viewer=user("PRODUCTION_VIEWER");other=user("PRODUCTION_STAFF");
    }
    private UUID batch(Actor actor){return (UUID)production.createBatch(actor,key(),key(),Map.of("batchNo","测试-"+key(),"productName","白球","routeCode","B33_WHITE_V1")).get("id");}
    private UUID evidence(Actor actor,UUID id,String node,String number,String result,UUID upload){
        return (UUID)production.submit(actor,key(),key(),id,Sql.map("nodeKey",node,"documentType","现场单据","documentNo",number,"result",result,"uploadId",upload)).get("id");
    }
    private Map<String,Object> node(UUID id,String key){return Map.of("nodeKey",key,"equipment","","version",production.detail(admin,id).get("version"));}
    /** 生产中心和经营大屏读取同一套样本。重新调用导入时保留岗位后续作的登记。 */
    @Test @SuppressWarnings("unchecked")
    void trialBatchesKeepTheirHistoryAlarmsAndExistingBusinessData() {
        UUID real = batch(admin);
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
        var alarms = ((List<Map<String,Object>>)overview.get("alarms")).stream()
                .filter(row -> Boolean.TRUE.equals(row.get("sampleAlarm"))).toList();
        assertEquals(5, alarms.size());
        assertEquals(4, alarms.stream().filter(row -> Boolean.TRUE.equals(row.get("active"))).count());
        assertEquals(1, alarms.stream().filter(row -> row.get("batchId")==null).count());
        var fillingAlarm = alarms.stream().filter(row -> crossShop.get("id").equals(row.get("batchId"))).findFirst().orElseThrow();
        assertEquals("B15", fillingAlarm.get("workshop"));
        assertEquals("重量", fillingAlarm.get("instrument"));
        production.resolve(admin,key(),key(),(UUID)fillingAlarm.get("id"),Map.of());
        db.rows("SELECT portal.install_production_trial_batches(?)",admin.userId());
        assertEquals(10, db.count("SELECT count(*) FROM portal.production_batch WHERE is_sample"));
        assertEquals(3, db.count("SELECT count(*) FROM portal.production_alarm WHERE is_sample AND resolved_at IS NULL"));
        assertEquals(133, db.count("SELECT count(*) FROM portal.production_node_event e JOIN portal.production_batch b ON b.id=e.batch_id WHERE b.is_sample"));
        assertEquals(24, db.count("SELECT count(*) FROM portal.production_submission s JOIN portal.production_batch b ON b.id=s.batch_id WHERE b.is_sample"));
        assertEquals(false, production.detail(viewer,real).get("isSample"));
        assertEquals("instruction", production.detail(viewer,real).get("nodeKey"));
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
        @SuppressWarnings("unchecked") var alarms = (List<Map<String,Object>>)historical.get("alarms");
        assertEquals("Sample-01",alarms.getFirst().get("equipment"));
    }

    /** 不同车间可共用编号；同一车间的大写或小写编号归同一设备。 */
    @Test void equipmentCodeIsUniqueInsideItsWorkshop() {
        var entry = Sql.map("workshop","B15","code","TK101","name","测试设备","nodeName","公用系统","status","EXAMPLE","enabled",true);
        production.saveEquipment(admin,key(),key(),null,entry);
        entry.put("code","tk101");
        assertEquals(409,assertThrows(ApiFault.class,()->production.saveEquipment(admin,key(),key(),null,entry)).status);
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
        assertEquals(403,assertThrows(ApiFault.class,()->batch(staff)).status);
        assertEquals(403,assertThrows(ApiFault.class,()->production.recordAlarm(staff,key(),key(),Map.of())).status);
        var next=node(id,"prepare");production.updateNode(manager,key(),key(),id,next);
        assertEquals(409,assertThrows(ApiFault.class,()->production.updateNode(manager,key(),key(),id,next)).status);
        assertEquals(2,((List<?>)production.detail(viewer,id).get("history")).size());
        assertEquals(409,assertThrows(ApiFault.class,()->production.updateNode(manager,key(),key(),id,node(id,"stored"))).status);
    }
    /** 分装现场车间与批次生产车间分别存储；待归属报警不投射到任一批。 */
    @Test void manualAlarmsKeepSourceAndBatchAndRecoveryIndependent(){
        UUID id=batch(admin);
        var input=Sql.map("batchId",id,"workshop","B15","nodeName","浆料分装","equipment","分装罐 A","instrument","重量","value",52,"limitValue",50,"unit","kg","direction","HIGH");
        UUID alarm=(UUID)production.recordAlarm(admin,key(),key(),input).get("id");
        @SuppressWarnings("unchecked") var active=(List<Map<String,Object>>)production.detail(viewer,id).get("alarms");
        assertEquals(1,active.size());assertEquals("B15",active.getFirst().get("workshop"));assertEquals("B33",production.detail(viewer,id).get("workshop"));
        assertEquals(true,active.getFirst().get("active"));
        input.put("batchId",null);production.recordAlarm(admin,key(),key(),input);
        assertEquals(1,((List<?>)production.detail(viewer,id).get("alarms")).size());
        assertEquals(403,assertThrows(ApiFault.class,()->production.resolve(viewer,key(),key(),alarm,Map.of())).status);
        production.resolve(admin,key(),key(),alarm,Map.of());
        @SuppressWarnings("unchecked") var history=(List<Map<String,Object>>)production.detail(viewer,id).get("alarms");
        assertNotNull(history.getFirst().get("resolvedAt"));assertEquals(false,history.getFirst().get("active"));
        assertEquals(409,assertThrows(ApiFault.class,()->production.resolve(admin,key(),key(),alarm,Map.of())).status);
    }
    /** 报告、QA放行凭证和入库凭证互相独立；管理员明确选中的结论即时进入看板。 */
    @Test void qcReleaseAndStockReceiptAreIndependent(){
        UUID id=batch(admin),otherBatch=batch(admin);
        for(var n:db.rows("SELECT key FROM portal.production_node WHERE route_code='B33_WHITE_V1' AND key NOT IN('instruction','release','stored') ORDER BY seq"))
            production.updateNode(admin,key(),key(),id,node(id,(String)n.get("key")));
        UUID report=evidence(staff,id,"qc","QC-1","合格",null);
        evidence(staff,id,"qc","QC-2","待复核",null);
        UUID foreign=evidence(staff,otherBatch,"qc","QC-other","合格",null);
        assertNull(production.detail(viewer,id).get("qcResult"));
        assertEquals(404,assertThrows(ApiFault.class,()->production.confirmQc(admin,key(),key(),id,Map.of("submissionId",foreign,"version",node(id,"qc").get("version")))).status);
        production.confirmQc(admin,key(),key(),id,Map.of("submissionId",report,"version",node(id,"qc").get("version")));
        var observed=production.detail(viewer,id);assertEquals("QC-1",observed.get("qcDocumentNo"));assertEquals("合格",observed.get("qcResult"));assertEquals("qc",observed.get("nodeKey"));
        assertEquals(409,assertThrows(ApiFault.class,()->production.updateNode(admin,key(),key(),id,node(id,"release"))).status);
        evidence(staff,id,"release","QA-01","已放行",null);production.updateNode(admin,key(),key(),id,node(id,"release"));
        assertEquals(409,assertThrows(ApiFault.class,()->production.updateNode(admin,key(),key(),id,node(id,"stored"))).status);
        evidence(staff,id,"stored","WH-01","",null);production.updateNode(admin,key(),key(),id,node(id,"stored"));
        assertEquals("stored",production.detail(viewer,id).get("stage"));
    }
    /** 真实上传、分片、合并、扫描和下载，跨批绑定或读取他人附件均不能成功。 */
    @Test void inspectedFileStaysWithItsBatchAndAuthor() throws Exception {
        UUID a=batch(admin),b=batch(admin);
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
}
