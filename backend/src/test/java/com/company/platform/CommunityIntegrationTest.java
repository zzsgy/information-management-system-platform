package com.company.platform;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 在独立 PostgreSQL 上使用员工、另一位员工和管理员的真实会话，验证同事圈的公开边界。 */
@EnabledIfEnvironmentVariable(named="IMS_COMMUNITY_INTEGRATION", matches="yes")
@SpringBootTest(classes=PlatformApplication.class, webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties={"spring.config.name=platform","server.address=127.0.0.1","server.ssl.enabled=false",
        "platform.messaging.schedule-enabled=false","platform.notifications.schedule-enabled=false",
        "platform.file-worker.enabled=false","platform.scan-intake.worker-enabled=false","platform.borrow-lifecycle.enabled=false"})
class CommunityIntegrationTest {
    @DynamicPropertySource static void isolated(DynamicPropertyRegistry ignored) {
        if (!Objects.toString(System.getenv("IMS_PLATFORM_DB_URL"), "").matches("jdbc:postgresql://127\\.0\\.0\\.1:55517/ims_platform_dev_[0-9]+"))
            throw new IllegalStateException("只允许同事圈专用隔离测试库");
    }
    /** 三个会话使用不同主体；操作号用于验证网络重试。 */
    record Session(UUID id, String name, String password, String cookie, String csrf) {}
    @Autowired Sql db;
    @Autowired IdentityService identity;
    @LocalServerPort int port;
    final HttpClient client = HttpClient.newHttpClient();
    Session author, reader, admin;
    final String posts = "/community/posts";
    final String manage = "/admin/community";

    @BeforeEach void accounts() {
        UUID department = UUID.randomUUID();
        db.update("INSERT INTO iam.department(id,code,name) VALUES(?,?,?)", department, "QA-"+department, "社区验收部门");
        author = account(department, false); reader = account(department, false); admin = account(department, true);
    }

    /** 仅在已校验的隔离库生成测试身份，不使用日常预览账号。 */
    Session account(UUID department, boolean moderator) {
        UUID id = UUID.randomUUID();
        String no = "QA-"+id, name = "社区测试"+id.toString().substring(0,8), password = Crypto.token();
        db.update("INSERT INTO iam.user_account(id,employee_no,name,department_id,company_email,password_hash,password_setup_required) VALUES(?,?,?,?,?,?,false)",
            id, no, name, department, no+"@biolink.com", Crypto.password(password));
        if (moderator) db.update("""
            INSERT INTO iam.user_role(id,user_id,role_id,valid_from,assigned_by,module,role_code)
            SELECT ?,?,id,CURRENT_TIMESTAMP,?,module,code FROM iam.role WHERE module='PLATFORM' AND code='IT_ADMIN'
            """,UUID.randomUUID(),id,id);
        String token = identity.login(Sql.map("employeeNo",no,"password",password),UUID.randomUUID(),"forum-test-"+id).get("token").toString();
        return new Session(id,name,password,token,identity.authenticate(token).csrfToken());
    }

    /** 请求进入正式 HTTP 过滤器；传 null 会话用于验证未登录访问。 */
    HttpResponse<String> request(Session who, String path, String method, Object payload, Map<String,String> headers) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1"+path));
        if (who != null) request.header("Cookie","IMS_SESSION="+who.cookie()).header("X-CSRF-Token",who.csrf());
        headers.forEach(request::header);
        if (payload == null) request.GET();
        else request.header("Content-Type","application/json").method(method,HttpRequest.BodyPublishers.ofString(Crypto.json(payload)));
        return client.send(request.build(),HttpResponse.BodyHandlers.ofString());
    }
    JsonNode ok(HttpResponse<String> response) {
        assertTrue(response.statusCode() >= 200 && response.statusCode() < 300, response::body);
        return Crypto.JSON.readTree(response.body()).path("data");
    }
    JsonNode read(Session who,String path) throws Exception { return ok(request(who,path,"GET",null,Map.of())); }
    HttpResponse<String> submit(String path,Object body) throws Exception {
        return request(author,path,"POST",body,Map.of("X-Operation-Id",UUID.randomUUID().toString()));
    }
    /** 用真实再验证签发一次性凭据；目标、动作与版本随管理命令提交。 */
    JsonNode manage(String path,String method,Object payload,String target,String type,String action,Integer version) throws Exception {
        var proof = readProof(target,type,action);
        var headers = new HashMap<>(Map.of("X-Reauth-Token",proof,"X-Operation-Id",UUID.randomUUID().toString()));
        if (version != null) headers.put("X-Expected-Version",version.toString());
        return ok(request(admin,manage+path,method,payload,headers));
    }
    String readProof(String target,String type,String action) throws Exception {
        var scope = Sql.map("objectType",type,"objectId",target,"actions",List.of(action));
        var body = Sql.map("password",admin.password(),"purpose","MANAGE","objectIds",List.of(target),"scopeItems",List.of(scope));
        return ok(request(admin,"/auth/reauthentications","POST",body,Map.of())).path("verificationToken").asString();
    }
    Map<String,Object> post(String body) { return Sql.map("channel","IDEAS","body",body,"anonymous",true); }
    /** 列表和管理端的匿名内容均不能带出作者姓名、账号标识或部门。 */
    void anonymousView(JsonNode row) {
        assertTrue(row.path("anonymous").asBoolean());
        assertFalse(row.path("displayName").asString().isBlank());
        assertFalse(row.toString().contains(author.name()));
        assertFalse(row.toString().contains(author.id().toString()));
        assertFalse(row.toString().contains("社区验收部门"));
    }

    @Test void aliasesArePerContributionAndRetriesAreStable() throws Exception {
        assertEquals(401,request(null,posts,"GET",null,Map.of()).statusCode());
        assertEquals(403,request(reader,manage+"/content","GET",null,Map.of()).statusCode());
        var headers = Map.of("X-Operation-Id",UUID.randomUUID().toString());
        var body = post("周三午间读书交流"); body.put("options",List.of("上午","下午"));
        var first = ok(request(author,posts,"POST",body,headers));
        assertEquals(first,ok(request(author,posts,"POST",body,headers)));
        assertEquals(409,request(author,posts,"POST",post("与上次不同"),headers).statusCode());
        String url=posts+"/"+first.path("id").asString(), comments=url+"/comments";
        var second=ok(submit(posts,post("下一场交流")));
        var reply=ok(submit(comments,Map.of("body","报名参加","anonymous",true)));
        var next=ok(submit(comments,Map.of("body","下周见","anonymous",true)));
        assertEquals(4, Set.of(first.path("displayName").asString(),second.path("displayName").asString(),
            reply.path("displayName").asString(),next.path("displayName").asString()).size());
        JsonNode published=read(reader,url);
        anonymousView(published);
        for(var item:read(reader,comments).path("items")) anonymousView(item);
        String option=published.path("options").get(0).path("id").asString();
        for(int i=0;i<2;i++) {
            ok(request(reader,url+"/vote","PUT",Map.of("optionId",option),Map.of()));
            ok(request(reader,url+"/reactions/LIKE","PUT",Map.of("selected",true),Map.of()));
        }
        String alternative=published.path("options").get(1).path("id").asString();
        assertEquals(409,request(reader,url+"/vote","PUT",Map.of("optionId",alternative),Map.of()).statusCode());
        var after=read(reader,url);
        assertEquals(1,after.path("options").get(0).path("votes").asInt());
        assertEquals(2,after.path("commentCount").asInt());
        assertTrue(after.path("reactions").valueStream().anyMatch(r->r.path("code").asString().equals("LIKE") && r.path("count").asInt()==1));
    }

    @Test void sensitiveSubmissionsAreRefusedBeforeStorage() throws Exception {
        String term="QA样例词"+UUID.randomUUID().toString().substring(0,8);
        manage("/terms","POST",Map.of("term",term),ApiController.COLLECTION.toString(),"COMMUNITY_TERM","CREATE_COMMUNITY_TERM",null);
        var parent=ok(submit(posts,post("会议时间征集")));
        var badOption=post("投票"); badOption.put("options",List.of("时间待定",term));
        var badTitle=post("记录"); badTitle.put("title",term);
        String replyPath=posts+"/"+parent.path("id").asString()+"/comments";
        long before=db.count("SELECT count(*) FROM portal.community_content WHERE author_id=?",author.id());
        String variant=term.replace("QA样例词","ｑａ样　例·词");
        for(var response:List.of(submit(posts,post(variant)),submit(posts,badTitle),submit(posts,badOption),
                submit(replyPath,Map.of("body",term,"anonymous",false)))) {
            assertEquals(422,response.statusCode(),response::body);
            assertEquals("COMMUNITY_TERM_BLOCKED",Crypto.JSON.readTree(response.body()).path("code").asString());
            assertFalse(response.body().contains(term));
        }
        assertEquals(before,db.count("SELECT count(*) FROM portal.community_content WHERE author_id=?",author.id()));
        ok(submit(replyPath,Map.of("body","已更新，欢迎报名","anonymous",false)));
    }

    @Test void imageApprovalAndTakedownChangeAllPublicReadPaths() throws Exception {
        var bytes=new ByteArrayOutputStream(); ImageIO.write(new BufferedImage(4,4,BufferedImage.TYPE_INT_RGB),"png",bytes);
        var body=post("园区座椅位置建议"); body.put("image","data:image/png;base64,"+Base64.getEncoder().encodeToString(bytes.toByteArray()));
        var receipt=ok(submit(posts,body));
        assertEquals("PENDING",receipt.path("status").asString());
        String id=receipt.path("id").asString(), url=posts+"/"+id, review="/content/"+id+"/review";
        assertEquals(404,request(reader,url,"GET",null,Map.of()).statusCode());
        assertEquals(404,request(reader,url+"/image","GET",null,Map.of()).statusCode());
        assertEquals(403,request(reader,manage+"/content/"+id+"/image","GET",null,Map.of()).statusCode());
        assertEquals(200,request(admin,manage+"/content/"+id+"/image","GET",null,Map.of()).statusCode());
        JsonNode queued=read(admin,manage+"/content?status=PENDING").path("items").valueStream()
            .filter(row->row.path("id").asString().equals(id)).findFirst().orElseThrow();
        anonymousView(queued);
        int version=queued.path("rowVersion").asInt();
        manage(review,"POST",Map.of("status","PUBLISHED"),id,"COMMUNITY_CONTENT","REVIEW_COMMUNITY_CONTENT",version);
        assertEquals("PUBLISHED",read(reader,url).path("status").asString());
        var image=request(reader,url+"/image","GET",null,Map.of());
        assertEquals("image/png",image.headers().firstValue("Content-Type").orElseThrow());
        assertTrue(image.headers().firstValue("Cache-Control").orElseThrow().contains("no-store"));
        manage("/content/"+id+"/resolve","POST",Map.of("response","园区座椅位置已调整"),id,"COMMUNITY_CONTENT","RESOLVE_COMMUNITY_IDEA",version+1);
        assertTrue(read(reader,"/community/overview").path("echo").toString().contains(id));
        manage(review,"POST",Map.of("status","HIDDEN"),id,"COMMUNITY_CONTENT","REVIEW_COMMUNITY_CONTENT",version+2);
        assertEquals(404,request(reader,url+"/image","GET",null,Map.of()).statusCode());
        assertFalse(read(reader,"/community/overview").toString().contains(id));
    }
}
