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
import java.util.concurrent.*;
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
        if (payload == null) request.method(method,HttpRequest.BodyPublishers.noBody());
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
        return ok(request(admin,path.startsWith("/admin/") ? path : manage+path,method,payload,headers));
    }
    String readProof(String target,String type,String action) throws Exception {
        return readProof(admin,target,type,action);
    }
    String readProof(Session actor,String target,String type,String action) throws Exception {
        var scope = Sql.map("objectType",type,"objectId",target,"actions",List.of(action));
        var body = Sql.map("password",actor.password(),"purpose","MANAGE","objectIds",List.of(target),"scopeItems",List.of(scope));
        return ok(request(actor,"/auth/reauthentications","POST",body,Map.of())).path("verificationToken").asString();
    }
    /** 常规测试提交完整的分类及标签；校验失败用例单独覆盖相关字段。 */
    Map<String,Object> post(String body) { return Sql.map("channel","IDEAS","tags",List.of("园区建议"),"body",body,"anonymous",true); }
    /** 列表和管理端的匿名内容均不能带出作者姓名、账号标识或部门。 */
    void anonymousView(JsonNode row) {
        assertTrue(row.path("anonymous").asBoolean());
        assertFalse(row.path("displayName").asString().isBlank());
        assertFalse(row.toString().contains(author.name()));
        assertFalse(row.toString().contains(author.id().toString()));
        assertFalse(row.toString().contains("社区验收部门"));
    }

    /** 固定和开放投票均经过真实员工入口；同一人的多项选择仅计为一人，老入口不能重复投票。 */
    @Test void independentPollsSupportOpenNominationsAndOneWholeBallot() throws Exception {
        var rules=Sql.map("title","活动候选"+UUID.randomUUID(),"allowOptions",true,"maxChoices",2,"options",List.of());
        String id=ok(submit("/community/polls",rules)).path("id").asString();
        String base="/community/polls/"+id;
        for(String label:List.of("篮球","羽毛球","网球","篮球"))
            ok(request(reader,base+"/options","POST",Map.of("label",label),Map.of()));
        var options=read(reader,posts+"/"+id).path("options");
        assertEquals(3,options.size());
        var selected=List.of(options.get(0).path("id").asString(),options.get(1).path("id").asString());
        for(int i=0;i<2;i++) ok(request(reader,base+"/ballot","PUT",Map.of("optionIds",selected),Map.of()));
        assertEquals(1,read(reader,posts+"/"+id).path("voters").asInt());
        assertEquals(409,request(reader,posts+"/"+id+"/vote","PUT",Map.of("optionId",selected.get(0)),Map.of()).statusCode());
        assertTrue(read(reader,posts+"?section=polls&pollState=joined").toString().contains(id));
        assertFalse(read(reader,posts+"?q="+rules.get("title").toString().substring(4)).toString().contains(id));
        db.update("UPDATE portal.community_poll SET closes_at=now()-interval '1 minute' WHERE post_id=?",UUID.fromString(id));
        assertEquals(409,request(author,base+"/ballot","PUT",Map.of("optionIds",selected),Map.of()).statusCode());
        assertEquals(409,request(author,base+"/options","POST",Map.of("label","游泳"),Map.of()).statusCode());
        rules.put("allowOptions",false);rules.put("maxChoices",1);rules.put("options",List.of("甲","乙"));
        String fixed=ok(submit("/community/polls",rules)).path("id").asString();
        assertEquals(409,request(reader,"/community/polls/"+fixed+"/options","POST",Map.of("label","丙"),Map.of()).statusCode());
        assertEquals(400,request(reader,"/community/polls/"+fixed+"/ballot","PUT",Map.of("optionIds",selected),Map.of()).statusCode());
    }

    /** 首页榜单从全部公开文章取前五；点赞和重复、匿名评论仍按同一个账号统计。 */
    @Test void homeFeedsSeparateRecentCommunityFromPopularArticles() throws Exception {
        String latest="/community/headlines", popular="/technical-library/popular";
        assertEquals(401,request(null,popular,"GET",null,Map.of()).statusCode());
        var discussionIds=new ArrayList<String>();
        for (int i=0;i<5;i++) {
            var dynamic=post("首页动态 "+i);
            if (i==4) dynamic.put("options",List.of("甲","乙"));
            discussionIds.add(ok(submit(posts,dynamic)).path("id").asString());
        }
        String poll=ok(submit("/community/polls",Sql.map("title","首页投票","allowOptions",false,"maxChoices",1,
                "options",List.of("甲","乙")))).path("id").asString();
        var articles=new ArrayList<String>();
        for (int i=0;i<7;i++) {
            String id=UUID.randomUUID().toString();
            articles.add(id);
            ok(request(author,"/technical-library/articles/"+id+"/draft","PUT",
                    Sql.map("title","技术笔记 "+i,"body","### 设备维护","version",0,"publish",true),Map.of()));
            if (i<6) manage("/admin/technical-library/content/"+id+"/review","POST",
                    Map.of("status","PUBLISHED"),id,"COMMUNITY_CONTENT","REVIEW_COMMUNITY_CONTENT",1);
        }
        var community=read(reader,latest);
        assertEquals(5,community.size());
        assertEquals(poll,community.get(0).path("id").asString());
        for (int i=1;i<5;i++) assertEquals(discussionIds.get(5-i),community.get(i).path("id").asString());

        String top=articles.get(0), runnerUp=articles.get(1);
        String like=posts+"/"+top+"/reactions/LIKE";
        for (int i=0;i<2;i++) assertEquals(1,ok(request(reader,like,"PUT",Map.of("selected",true),Map.of())).path("count").asInt());
        for (boolean anonymous:List.of(true,false))
            ok(request(reader,posts+"/"+top+"/comments","POST",Map.of("anonymous",anonymous,"body","学习记录"),
                    Map.of("X-Operation-Id",UUID.randomUUID().toString())));
        ok(request(author,like,"PUT",Map.of("selected",true),Map.of()));
        ok(request(admin,posts+"/"+top+"/reactions/WATCH","PUT",Map.of("selected",true),Map.of()));
        String hiddenComment=ok(request(admin,posts+"/"+top+"/comments","POST",Map.of("anonymous",false,"body","撤回评论"),
                Map.of("X-Operation-Id",UUID.randomUUID().toString()))).path("id").asString();
        manage("/admin/technical-library/content/"+hiddenComment+"/review","POST",Map.of("status","HIDDEN"),hiddenComment,
                "COMMUNITY_CONTENT","REVIEW_COMMUNITY_CONTENT",1);
        ok(request(author,posts+"/"+runnerUp+"/reactions/LIKE","PUT",Map.of("selected",true),Map.of()));
        var ranked=read(reader,popular);
        assertEquals(5,ranked.size());
        assertEquals(top,ranked.get(0).path("id").asString());
        assertEquals(2,ranked.get(0).path("participantCount").asInt());
        assertEquals(runnerUp,ranked.get(1).path("id").asString());
        // 隔离库重复运行时可能已有其他热门文章，剩余的零互动名额按发布时间补齐。
        int newestZero=5;
        for (var item:ranked) {
            assertNotEquals(articles.get(6),item.path("id").asString());
            if (item.path("participantCount").asInt()==0)
                assertEquals(articles.get(newestZero--),item.path("id").asString());
        }
        assertFalse(ranked.get(0).has("body"));
        ok(request(author,like,"PUT",Map.of("selected",false),Map.of()));
        assertEquals(runnerUp,read(reader,popular).get(0).path("id").asString());
        manage("/admin/technical-library/content/"+top+"/review","POST",Map.of("status","HIDDEN"),top,
                "COMMUNITY_CONTENT","REVIEW_COMMUNITY_CONTENT",2);
        assertFalse(read(reader,popular).toString().contains(top));
    }

    /** 无当日活动的旧帖仍可凭月内互动入榜；去重、窗口边界与下架均由数据库验证。 */
    @Test void monthlyRankingCountsExplicitDailyViewsAndPublicInteractions() throws Exception {
        String id=ok(submit(posts,post("月榜验收"))).path("id").asString(), path=posts+"/"+id+"/view";
        UUID postId=UUID.fromString(id);
        db.update("UPDATE portal.community_content SET created_at=now()-interval '40 days' WHERE id=?",postId);
        assertEquals(401,request(null,path,"PUT",null,Map.of()).statusCode());
        ok(request(reader,path,"PUT",null,Map.of()));
        ok(request(reader,path,"PUT",null,Map.of()));
        ok(request(author,path,"PUT",null,Map.of()));
        assertEquals(2,db.count("SELECT count(*) FROM portal.community_post_view WHERE post_id=?",postId));
        // 将这些浏览移至昨天，验证同账号次日可以再次计数。
        db.update("UPDATE portal.community_post_view SET viewed_at=now()-interval '1 day' WHERE post_id=?",postId);
        ok(request(reader,path,"PUT",null,Map.of()));
        assertEquals(3,db.count("SELECT count(*) FROM portal.community_post_view WHERE post_id=?",postId));
        db.update("UPDATE portal.community_post_view SET viewed_at=now()-interval '40 days' WHERE post_id=? AND user_id=?",postId,author.id());
        int previousPeak=read(reader,"/community/overview").path("hot").path(0).path("heat").asInt(0);
        int comments=previousPeak/3+2;
        db.update("""
                INSERT INTO portal.community_content(id,parent_id,author_id,channel,display_name,anonymous,body,status,created_at,operation_id,request_digest)
                SELECT gen_random_uuid(),?,?,'IDEAS','月榜验收',false,'评论','PUBLISHED',now()-interval '15 days',gen_random_uuid(),repeat('a',64)
                FROM generate_series(1,?)
                """,postId,reader.id(),comments);
        var hot=read(reader,"/community/overview").path("hot");
        assertTrue(hot.size()<=5);
        assertEquals(id,hot.get(0).path("id").asString());
        assertEquals(comments*3+2,hot.get(0).path("heat").asInt());
        db.update("UPDATE portal.community_post_view SET viewed_at=viewed_at-interval '2 days' WHERE post_id=?",postId);
        assertEquals(id,read(reader,"/community/overview").path("hot").get(0).path("id").asString());
        db.update("UPDATE portal.community_content SET status='HIDDEN' WHERE id=?",postId);
        assertFalse(read(reader,"/community/overview").path("hot").toString().contains(id));
        assertEquals(404,request(reader,path,"PUT",null,Map.of()).statusCode());
    }

    /** 走正式任职接口分配与撤回单项职责，权限变更只影响该员工。 */
    void duties(Session employee, String... codes) throws Exception {
        var roles = new ArrayList<Map<String,Object>>();
        for (String code : codes) roles.add(Map.of("roleId", db.required(
                "SELECT id FROM iam.role WHERE module='PLATFORM' AND code=?",code).get("id")));
        var target = employee.id().toString();
        var path = "/admin/users/"+target+"/roles";
        manage(path,"PUT",Map.of("roles",roles),target,"USER","ASSIGN_ROLES",read(admin,path).path("authVersion").asInt());
    }

    /** 同一个员工分次接手审核、建议、配置。换岗后不能沿用前一岗位的管理接口。 */
    @Test void communitySpecialistsSeeOnlyTheirOwnDesk() throws Exception {
        var body=post("请增加园区座椅"); body.put("image",imageData("png"));
        String id=ok(submit(posts,body)).path("id").asString();
        duties(reader,"COMMUNITY_REVIEW"); reader=loginAgain(reader);
        assertTrue(read(reader,manage+"/content?status=PENDING").toString().contains(id));
        assertEquals(403,request(reader,manage+"/content?echo=OPEN","GET",null,Map.of()).statusCode());
        assertEquals(403,request(reader,manage+"/terms","GET",null,Map.of()).statusCode());
        ok(request(reader,manage+"/content/"+id+"/review","POST",Map.of("status","PUBLISHED"),
            Map.of("X-Reauth-Token",readProof(reader,id,"COMMUNITY_CONTENT","REVIEW_COMMUNITY_CONTENT"),
                "X-Operation-Id",UUID.randomUUID().toString(),"X-Expected-Version","1")));

        duties(reader,"COMMUNITY_SUGGESTIONS"); reader=loginAgain(reader);
        assertEquals(403,request(reader,manage+"/content","GET",null,Map.of()).statusCode());
        assertEquals(403,request(reader,manage+"/content/"+id+"/image","GET",null,Map.of()).statusCode());
        assertEquals(200,request(reader,posts+"/"+id+"/image","GET",null,Map.of()).statusCode());
        assertTrue(read(reader,manage+"/content?echo=OPEN").toString().contains(id));
        ok(request(reader,manage+"/content/"+id+"/resolve","POST",Map.of("response","已安排现场核查"),
            Map.of("X-Reauth-Token",readProof(reader,id,"COMMUNITY_CONTENT","RESOLVE_COMMUNITY_IDEA"),
                "X-Operation-Id",UUID.randomUUID().toString(),"X-Expected-Version","2")));
        assertTrue(read(reader,manage+"/content?echo=RESOLVED").toString().contains(id));

        duties(reader,"COMMUNITY_CONFIG"); reader=loginAgain(reader);
        assertEquals(403,request(reader,manage+"/content","GET",null,Map.of()).statusCode());
        assertEquals(403,request(reader,manage+"/content?echo=RESOLVED","GET",null,Map.of()).statusCode());
        assertEquals(200,request(reader,manage+"/terms","GET",null,Map.of()).statusCode());
    }
    /** 文库评论的记录类型是普通评论，审核队列、图片和写命令须跟随所属文章。 */
    @Test void delegatedDesksSeparateArticlesCommentsAndSettings() throws Exception {
        String article=UUID.randomUUID().toString(), library="/admin/technical-library";
        ok(request(author,"/community/blogs/"+article+"/draft","PUT",
                Sql.map("title","审核边界","body","正文","version",0,"publish",true),Map.of()));
        manage(library+"/content/"+article+"/review","POST",Map.of("status","PUBLISHED"),article,"COMMUNITY_CONTENT","REVIEW_COMMUNITY_CONTENT",1);
        String picture=UUID.randomUUID().toString();
        ok(request(author,"/community/emoji-favorites/images/"+picture,"PUT",Map.of("image",imageData("png")),Map.of()));
        var imageComment=Sql.map("body","插图","anonymous",false,"favoriteImageId",picture);
        String comment=ok(submit(posts+"/"+article+"/comments",imageComment)).path("id").asString();
        var ordinary=post("社区现场"); ordinary.put("image",imageData("png"));
        String post=ok(submit(posts,ordinary)).path("id").asString();
        duties(author,"BUSINESS_ADMIN","LIBRARY_MANAGER");
        duties(reader,"BUSINESS_ADMIN","COMMUNITY_MANAGER");
        author=loginAgain(author); reader=loginAgain(reader);
        var articles=read(author,library+"/content?status=PENDING");
        var community=read(reader,manage+"/content?status=PENDING");
        assertTrue(articles.toString().contains(comment)); assertFalse(articles.toString().contains(post));
        assertTrue(community.toString().contains(post)); assertFalse(community.toString().contains(comment));
        assertEquals(403,request(reader,library+"/content","GET",null,Map.of()).statusCode());
        assertEquals(403,request(author,manage+"/terms","GET",null,Map.of()).statusCode());
        assertEquals(200,request(author,library+"/content/"+comment+"/image","GET",null,Map.of()).statusCode());
        assertEquals(404,request(reader,manage+"/content/"+comment+"/image","GET",null,Map.of()).statusCode());
        assertEquals(404,request(author,library+"/content/"+post+"/image","GET",null,Map.of()).statusCode());
        var headers=Map.of("X-Reauth-Token",readProof(comment,"COMMUNITY_CONTENT","REVIEW_COMMUNITY_CONTENT"),
                "X-Operation-Id",UUID.randomUUID().toString(),"X-Expected-Version","1");
        assertEquals(404,request(admin,manage+"/content/"+comment+"/review","POST",Map.of("status","PUBLISHED"),headers).statusCode());
        assertEquals("PENDING",db.required("SELECT status FROM portal.community_content WHERE id=?",UUID.fromString(comment)).get("status"));
        duties(author,"BUSINESS_ADMIN","TRANSFER_MANAGER"); author=loginAgain(author);
        assertEquals(403,request(author,library+"/content","GET",null,Map.of()).statusCode());
        assertTrue(read(author,"/admin/users?purpose=PERSONNEL_TRANSFER&projection=SELECTOR").has("items"));
        assertEquals(200,request(author,"/admin/users/"+reader.id()+"/department-change-preview","GET",null,Map.of()).statusCode());
        assertEquals(403,request(author,"/admin/users/"+reader.id()+"/departure-preview","GET",null,Map.of()).statusCode());
        assertEquals(403,request(author,"/admin/users/"+reader.id()+"/roles","GET",null,Map.of()).statusCode());
        var candidate=account((UUID)db.required("SELECT department_id FROM iam.user_account WHERE id=?",reader.id()).get("department_id"),false);
        var root=db.required("SELECT id FROM iam.department WHERE code='ROOT'").get("id");
        var preview=read(author,"/admin/users/"+candidate.id()+"/department-change-preview").path("user");
        assertFalse(preview.has("companyEmail"));
        var approval=readProof(author,candidate.id().toString(),"USER","CHANGE_DEPARTMENT");
        ok(request(author,"/admin/users/"+candidate.id()+"/department-changes","POST",
                Map.of("targetDepartmentId",root,"approvalRef","验收转岗","handoverNote","核对交接"),
                Map.of("X-Reauth-Token",approval,"X-Operation-Id",UUID.randomUUID().toString(),"X-Expected-Version",preview.path("rowVersion").asString())));
        assertEquals(root,db.required("SELECT department_id FROM iam.user_account WHERE id=?",candidate.id()).get("department_id"));
        duties(author); author=loginAgain(author);
        assertEquals(403,request(author,"/admin/personnel-department-options","GET",null,Map.of()).statusCode());
        assertTrue(read(reader,manage+"/content").has("items"));
    }

    /** 私有草稿跨版本修改，提交的长篇 Markdown 经管理员审核后才可读取。 */
    @Test void blogDraftsStayPrivateAndRevisionsUseModeration() throws Exception {
        String id=UUID.randomUUID().toString(),path="/community/blogs/"+id+"/draft";
        String markdown="## 实验笔记\n"+"文".repeat(25000);
        String topic="专题-"+id;
        var body=Sql.map("title","实践笔记","topic",topic,"body",markdown,"version",0,"publish",false);
        ok(request(author,path,"PUT",body,Map.of()));
        assertEquals(404,request(reader,path,"GET",null,Map.of()).statusCode());
        assertEquals(404,request(reader,path,"PUT",body,Map.of()).statusCode());
        assertEquals(404,request(reader,posts+"/"+id,"GET",null,Map.of()).statusCode());
        assertFalse(read(reader,"/technical-library/topics").toString().contains(topic));
        body.put("title","另一窗口");
        assertEquals(409,request(author,path,"PUT",body,Map.of()).statusCode());
        body.put("version",1);body.put("publish",true);
        ok(request(author,path,"PUT",body,Map.of()));
        assertEquals(404,request(reader,posts+"/"+id,"GET",null,Map.of()).statusCode());
        assertTrue(read(admin,"/admin/technical-library/content?kind=BLOG&status=PENDING").toString().contains(id));
        manage("/admin/technical-library/content/"+id+"/review","POST",Map.of("status","PUBLISHED"),id,"COMMUNITY_CONTENT","REVIEW_COMMUNITY_CONTENT",1);
        assertEquals(markdown,read(reader,posts+"/"+id).path("body").asString());
        assertTrue(read(reader,"/technical-library/topics").toString().contains(topic));
        assertEquals(topic,read(reader,"/technical-library/articles/"+id).path("articleTopic").asString());
        assertEquals(topic,read(reader,posts+"/"+id).path("articleTopic").asString());
        body.put("topic","新的私人专题");body.put("version",2);body.put("publish",false);body.put("body","## 修改中的草稿");
        ok(request(author,path,"PUT",body,Map.of()));
        assertEquals(markdown,read(reader,posts+"/"+id).path("body").asString());
        body.put("version",3);body.put("publish",true);
        ok(request(author,path,"PUT",body,Map.of()));
        manage("/admin/technical-library/content/"+id+"/review","POST",Map.of("status","PUBLISHED"),id,"COMMUNITY_CONTENT","REVIEW_COMMUNITY_CONTENT",3);
        assertEquals(body.get("body"),read(reader,posts+"/"+id).path("body").asString());
    }

    /** 草稿、送审、公开三种图片读权限独立；文章修订中的新图不能由公开地址读取。 */
    @Test void blogImagesFollowDraftAndSubmittedSnapshots() throws Exception {
        String id=UUID.randomUUID().toString(), first=UUID.randomUUID().toString(), second=UUID.randomUUID().toString();
        String base="/community/blogs/"+id, draft=base+"/draft", publicImage=base+"/images/"+first;
        String review="/admin/community/blogs/"+id+"/images/"+first;
        var upload=Sql.map("id",first,"data",imageData("png").split(",")[1]);
        var body=Sql.map("title","图文笔记","body","![旧图](inline-image/"+first+")","version",0,"publish",false,
                "images",List.of(upload),"imageKeys",List.of(first));
        ok(request(author,draft,"PUT",body,Map.of()));
        ok(request(author,draft,"PUT",body,Map.of()));
        assertEquals(first,read(author,draft).path("imageKeys").get(0).asString());
        assertEquals(200,request(author,draft+"/images/"+first,"GET",null,Map.of()).statusCode());
        assertEquals(404,request(reader,draft+"/images/"+first,"GET",null,Map.of()).statusCode());
        assertEquals(404,request(admin,review,"GET",null,Map.of()).statusCode());
        assertEquals(404,request(reader,publicImage,"GET",null,Map.of()).statusCode());
        body.put("version",1);body.put("images",List.of());body.put("publish",true);
        ok(request(author,draft,"PUT",body,Map.of()));
        assertEquals(200,request(admin,review,"GET",null,Map.of()).statusCode());
        assertEquals(403,request(reader,review,"GET",null,Map.of()).statusCode());
        assertEquals(404,request(reader,publicImage,"GET",null,Map.of()).statusCode());
        manage("/admin/technical-library/content/"+id+"/review","POST",Map.of("status","PUBLISHED"),id,"COMMUNITY_CONTENT","REVIEW_COMMUNITY_CONTENT",1);
        assertEquals(200,request(reader,publicImage,"GET",null,Map.of()).statusCode());
        var reply=ok(request(reader,posts+"/"+id+"/comments","POST",Sql.map("body","学到了[灵狮·收到啦]","anonymous",true),
                Map.of("X-Operation-Id",UUID.randomUUID().toString())));
        assertTrue(read(author,posts+"/"+id+"/comments").path("items").toString().contains(reply.path("id").asString()));
        body.put("version",2);body.put("publish",false);body.put("body","![新图](inline-image/"+second+")");
        body.put("imageKeys",List.of(second));
        assertEquals(400,request(author,draft,"PUT",body,Map.of()).statusCode());
        assertEquals(first,read(author,draft).path("imageKeys").get(0).asString());
        body.put("images",List.of(Sql.map("id",second,"data",upload.get("data"))));
        ok(request(author,draft,"PUT",body,Map.of()));
        assertEquals(200,request(reader,publicImage,"GET",null,Map.of()).statusCode());
        assertEquals(404,request(reader,base+"/images/"+second,"GET",null,Map.of()).statusCode());
        assertEquals(404,request(author,draft+"/images/"+first,"GET",null,Map.of()).statusCode());
        body.put("version",3);body.put("images",List.of());body.put("publish",true);
        ok(request(author,draft,"PUT",body,Map.of()));
        assertEquals(404,request(admin,review,"GET",null,Map.of()).statusCode());
        assertEquals(404,request(reader,publicImage,"GET",null,Map.of()).statusCode());
        assertEquals(200,request(admin,"/admin/community/blogs/"+id+"/images/"+second,"GET",null,Map.of()).statusCode());
    }

    /** 新板块共用即时拒发规则，失败的送审事务不能覆盖上一次成功保存的草稿。 */
    @Test void blogAndPollModerationRejectsSensitiveTextBeforeWriting() throws Exception {
        String term="验收"+UUID.randomUUID().toString().substring(0,8);
        manage("/terms","POST",Map.of("term",term),ApiController.COLLECTION.toString(),"COMMUNITY_TERM","CREATE_COMMUNITY_TERM",null);
        var config=Sql.map("title","活动安排","allowOptions",true,"maxChoices",1,"options",List.of(term));
        assertEquals(422,submit("/community/polls",config).statusCode());
        config.put("options",List.of());String id=ok(submit("/community/polls",config)).path("id").asString();
        assertEquals(422,request(reader,"/community/polls/"+id+"/options","POST",Map.of("label",term),Map.of()).statusCode());
        assertEquals(0,read(reader,posts+"/"+id).path("options").size());
        id=UUID.randomUUID().toString();String path="/community/blogs/"+id+"/draft";
        var draft=Sql.map("title","安全标题","body","已存草稿","version",0,"publish",false);
        ok(request(author,path,"PUT",draft,Map.of()));
        draft.put("body",term);draft.put("version",1);draft.put("publish",true);
        assertEquals(422,request(author,path,"PUT",draft,Map.of()).statusCode());
        assertEquals("已存草稿",read(author,path).path("body").asString());
        assertEquals(404,request(reader,posts+"/"+id,"GET",null,Map.of()).statusCode());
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
        var badTag=post("记录"); badTag.put("tags",List.of(term));
        String replyPath=posts+"/"+parent.path("id").asString()+"/comments";
        long before=db.count("SELECT count(*) FROM portal.community_content WHERE author_id=?",author.id());
        String variant=term.replace("QA样例词","ｑａ样　例·词");
        for(var response:List.of(submit(posts,post(variant)),submit(posts,badTitle),submit(posts,badOption),submit(posts,badTag),
                submit(replyPath,Map.of("body",term,"anonymous",false)))) {
            assertEquals(422,response.statusCode(),response::body);
            assertEquals("COMMUNITY_TERM_BLOCKED",Crypto.JSON.readTree(response.body()).path("code").asString());
            assertFalse(response.body().contains(term));
        }
        assertEquals(before,db.count("SELECT count(*) FROM portal.community_content WHERE author_id=?",author.id()));
        assertEquals(0, tags(admin, "IDEAS", term).path("total").asInt());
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

    /** 从列表按业务字段找出当前记录，不依赖频道顺序或管理队列中的其他测试内容。 */
    JsonNode findRow(JsonNode rows, String field, String value) {
        return rows.valueStream().filter(row -> value.equals(row.path(field).asString())).findFirst().orElseThrow();
    }

    /** 真实员工看公开标签，管理员在管理入口另可查看未公开使用的标签。 */
    JsonNode tags(Session who, String channel, String keyword) throws Exception {
        String base = who == admin ? manage : "/community";
        String term = java.net.URLEncoder.encode(keyword,java.nio.charset.StandardCharsets.UTF_8);
        return read(who,base+"/tags?channel="+channel+"&q="+term);
    }

    /** 验证标签必须属于一次实际发布，同时覆盖草稿误发与接口直接提交。 */
    @Test void requiresCategoryAndOneToThreeDistinctLabels() throws Exception {
        var candidate = post("标签校验");
        candidate.remove("channel");
        assertEquals(400,submit(posts,candidate).statusCode());
        candidate.put("channel","DAILY");
        assertEquals(400,submit(posts,candidate).statusCode());
        candidate.put("channel","TECH"); candidate.remove("tags");
        assertEquals(400,submit(posts,candidate).statusCode());
        for (var invalid : List.of(List.of(), List.of(" "), List.of("甲","乙","丙","丁"),
                List.of("摄".repeat(25)), List.of("ＡＩ","ai"))) {
            candidate.put("tags",invalid);
            assertEquals(400,submit(posts,candidate).statusCode(), invalid.toString());
        }
        candidate.put("tags",List.of("电脑","摄影","构图"));
        String id = ok(submit(posts,candidate)).path("id").asString();
        assertEquals(Set.of("电脑","摄影","构图"),new HashSet<>(read(reader,posts+"/"+id).path("tags")
                .valueStream().map(JsonNode::asString).toList()));
    }

    /** 从图片送审到放行再下架，检查标签名称、数量与帖子过滤结果严格遵从公开状态。 */
    @Test void tagDirectoryCountsOnlyPublishedPosts() throws Exception {
        String label = "球友"+UUID.randomUUID().toString().substring(0,8);
        var body = post("周末羽毛球活动"); body.put("channel","HOBBY");
        body.put("tags",List.of(label)); body.put("image",imageData("png"));
        String id = ok(submit(posts,body)).path("id").asString();
        assertEquals(label,read(author,posts+"/"+id).path("tags").get(0).asString());
        assertEquals(0,tags(reader,"HOBBY",label).path("total").asInt());
        assertEquals(0,tags(author,"HOBBY",label).path("total").asInt());
        JsonNode tag = findRow(tags(admin,"HOBBY",label).path("items"),"name",label);
        String filter = posts+"?channel=HOBBY&tagId="+tag.path("id").asString();
        assertEquals(0,read(reader,filter).path("total").asInt());
        JsonNode queued = findRow(read(admin,manage+"/content?status=PENDING").path("items"),"id",id);
        assertEquals(label,queued.path("tags").get(0).asString());
        review(id,"PENDING","PUBLISHED");
        assertEquals(1,findRow(tags(reader,"HOBBY",label).path("items"),"name",label).path("count").asInt());
        assertEquals(0,tags(reader,"TECH",label).path("total").asInt());
        assertEquals(id,read(reader,filter).path("items").get(0).path("id").asString());
        review(id,"PUBLISHED","HIDDEN");
        assertEquals(0,tags(reader,"HOBBY",label).path("total").asInt());
        assertEquals(0,read(reader,filter).path("total").asInt());
    }

    /** 管理员合并凭据与来源标签、动作和期望版本绑定，使用独立操作号测试各个命令。 */
    HttpResponse<String> merge(JsonNode source, JsonNode target) throws Exception {
        return merge(source,target,readProof(source.path("id").asString(),"COMMUNITY_TAG","MERGE_COMMUNITY_TAG"));
    }

    /** 使用预先取得的独立凭据，允许并发用例在同一时刻提交合并和发帖。 */
    HttpResponse<String> merge(JsonNode source, JsonNode target, String proof) throws Exception {
        String id = source.path("id").asString();
        return request(admin,manage+"/tags/"+id+"/merge","POST",Map.of("targetId",target.path("id").asString()),
                Map.of("X-Reauth-Token",proof,"X-Operation-Id",UUID.randomUUID().toString(),
                        "X-Expected-Version",source.path("rowVersion").asString()));
    }

    /** 合并与旧名称发帖同时进行时，重叠关系只计一次，另一分类同名标签独立保留。 */
    @Test void mergeKeepsExistingPostsAndConcurrentContributionsUnderTheCanonicalTag() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0,8);
        String oldName = "影友"+suffix, newName = "摄影"+suffix;
        var body = post("摄影交流"); body.put("channel","TECH"); body.put("tags",List.of(oldName));
        String original = ok(submit(posts,body)).path("id").asString();
        body.put("tags",List.of(oldName,newName));
        String overlapping = ok(submit(posts,body)).path("id").asString();
        var source = findRow(tags(admin,"TECH",oldName).path("items"),"name",oldName);
        var target = findRow(tags(admin,"TECH",newName).path("items"),"name",newName);
        body.put("tags",List.of(oldName)); body.put("channel","HOBBY");
        ok(submit(posts,body));
        var other = findRow(tags(admin,"HOBBY",oldName).path("items"),"name",oldName);
        assertEquals(400,merge(source,other).statusCode());
        assertEquals(400,merge(source,source).statusCode());
        body.put("channel","TECH");
        // 两个真实 HTTP 请求同时开始，两种提交顺序都必须落到相同的标签集合。
        var gate = new CountDownLatch(1);
        String proof = readProof(source.path("id").asString(),"COMMUNITY_TAG","MERGE_COMMUNITY_TAG");
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var merging = pool.submit(() -> { gate.await(); return merge(source,target,proof); });
            var publishing = pool.submit(() -> { gate.await(); return submit(posts,body); });
            gate.countDown();
            ok(merging.get(30,TimeUnit.SECONDS));
            ok(publishing.get(30,TimeUnit.SECONDS));
        }
        String after = ok(submit(posts,body)).path("id").asString();
        for (String postId : List.of(original,overlapping,after)) {
            var labels = read(reader,posts+"/"+postId).path("tags");
            assertEquals(1,labels.size()); assertEquals(newName,labels.get(0).asString());
        }
        var merged = findRow(tags(reader,"TECH",newName).path("items"),"name",newName);
        assertEquals(4,merged.path("count").asInt());
        assertEquals(4,read(reader,posts+"?channel=TECH&tagId="+target.path("id").asString()).path("total").asInt());
        assertEquals(4,read(reader,posts+"?channel=TECH&tagId="+source.path("id").asString()).path("total").asInt());
        assertEquals(1,findRow(tags(reader,"HOBBY",oldName).path("items"),"name",oldName).path("count").asInt());
        assertEquals(409,merge(source,target).statusCode());
    }

    /** 广场六类按约定排序且均支持发帖与独立计数，观望仍按人去重。 */
    @Test void sixChannelsAndWatchReflectPublishedActivity() throws Exception {
        var channels = List.of("TEA","TECH","CAMPUS","HOBBY","MARKET","IDEAS");
        var before = read(reader,"/community/overview").path("channels");
        assertEquals(channels,before.valueStream().map(c -> c.path("code").asString()).toList());
        String keyword = "交流"+UUID.randomUUID().toString().substring(0,8);
        var ids = new HashMap<String,String>();
        for (String channel : channels) {
            var body = post(keyword); body.put("channel",channel);
            ids.put(channel,ok(submit(posts,body)).path("id").asString());
        }
        var after = read(reader,"/community/overview").path("channels");
        for (String channel : channels) {
            long baseline = findRow(before,"code",channel).path("count").asLong();
            assertEquals(baseline+1,findRow(after,"code",channel).path("count").asLong());
            var result = read(reader,posts+"?channel="+channel+"&q="+java.net.URLEncoder.encode(keyword,java.nio.charset.StandardCharsets.UTF_8));
            assertEquals(1,result.path("total").asInt());
            assertEquals(ids.get(channel),result.path("items").get(0).path("id").asString());
        }
        String url = posts+"/"+ids.get("HOBBY"), watch = url+"/reactions/WATCH";
        ok(request(author,watch,"PUT",Map.of("selected",true),Map.of()));
        for (boolean selected : List.of(true,true,false,false)) {
            ok(request(reader,watch,"PUT",Map.of("selected",selected),Map.of()));
            var reaction = findRow(read(reader,url).path("reactions"),"code","WATCH");
            assertEquals(selected,reaction.path("selected").asBoolean());
            assertEquals(selected ? 2 : 1,reaction.path("count").asInt());
        }
        assertTrue(findRow(read(author,url).path("reactions"),"code","WATCH").path("selected").asBoolean());
    }

    /** 使用同一账号的第二次登录验证收藏在服务器保存，新会话有独立的会话及 CSRF 凭据。 */
    Session loginAgain(Session employee) {
        String token = identity.login(Sql.map("employeeNo","QA-"+employee.id(),"password",employee.password()),
                UUID.randomUUID(),"community-session-"+UUID.randomUUID()).get("token").toString();
        return new Session(employee.id(),employee.name(),employee.password(),token,identity.authenticate(token).csrfToken());
    }

    /** 生成有效的微型彩色样图，由真正的图片校验与重编码流程读取。 */
    String imageData(String format) throws Exception {
        var pixels = new BufferedImage(4,4,BufferedImage.TYPE_INT_RGB);
        pixels.setRGB(0,0,0x45a382);
        var bytes = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(pixels,format,bytes));
        return "data:image/"+format+";base64,"+Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    /** 当前账号的字符及图片收藏在重新登录后可读，而同一图片标识不能读到其他人的文件。 */
    @Test void favoriteCollectionsAreAccountScopedAcrossSessions() throws Exception {
        String favorites = "/community/emoji-favorites", symbol = "👀";
        String emoji = favorites+"/"+java.net.URLEncoder.encode(symbol,java.nio.charset.StandardCharsets.UTF_8);
        String id = UUID.randomUUID().toString(), picture = favorites+"/images/"+id;
        assertEquals(401,request(null,favorites,"GET",null,Map.of()).statusCode());
        for (int i=0;i<2;i++) ok(request(author,emoji,"PUT",null,Map.of()));
        ok(request(author,picture,"PUT",Map.of("image",imageData("jpeg")),Map.of()));
        author = loginAgain(author);
        var saved = read(author,favorites);
        assertEquals(1,saved.path("items").size());
        assertEquals(symbol,saved.path("items").get(0).asString());
        assertEquals(id,saved.path("images").get(0).path("id").asString());
        var own = request(author,picture,"GET",null,Map.of());
        assertEquals(200,own.statusCode());
        assertEquals("image/jpeg",own.headers().firstValue("Content-Type").orElseThrow());
        assertTrue(own.headers().firstValue("Cache-Control").orElseThrow().contains("no-store"));
        assertEquals(0,read(reader,favorites).path("images").size());
        assertEquals(0,read(reader,favorites).path("items").size());
        assertEquals(404,request(reader,picture,"GET",null,Map.of()).statusCode());
        ok(request(reader,emoji,"PUT",null,Map.of()));
        ok(request(author,emoji,"DELETE",null,Map.of()));
        ok(request(author,picture,"DELETE",null,Map.of()));
        assertEquals(404,request(author,picture,"GET",null,Map.of()).statusCode());
        assertEquals(0,read(author,favorites).path("items").size());
        assertEquals(symbol,read(reader,favorites).path("items").get(0).asString());
        assertEquals(0,read(author,favorites).path("images").size());
    }

    /** 从管理端取得实际版本，避免帖子与评论之间误用版本号。 */
    void review(String id, String oldState, String nextState) throws Exception {
        var items = read(admin,manage+"/content?status="+oldState+"&pageSize=50").path("items");
        int version = findRow(items,"id",id).path("rowVersion").asInt();
        manage("/content/"+id+"/review","POST",Map.of("status",nextState),id,"COMMUNITY_CONTENT","REVIEW_COMMUNITY_CONTENT",version);
    }

    /** 填写人的部门决定能选谁。私密补项在他人公开补充同名选项后仍须单独计票。 */
    @Test void surveyScopeAndPrivateOptions() throws Exception {
        UUID other=UUID.randomUUID();
        db.update("INSERT INTO iam.department(id,code,name) VALUES(?,?,?)",other,"QA-"+other,"第二测试部门");
        var voter=account(other,false);
        String own=voter.name()+" · QA-"+voter.id(), outside=author.name()+" · QA-"+author.id();
        var question=Sql.map("id","q1","title","推荐同事","type","SINGLE","required",true,
            "open",true,"candidate","PERSON","directory",true,"scope","SAME","privacy","CHOICE","options",List.of());
        var draft=Sql.map("title","部门推荐"+UUID.randomUUID(),"formKind","SURVEY","frequency","ONCE",
            "visibility","LIVE","questions",List.of(question));
        String base="/community/polls/"+ok(submit("/community/polls",draft)).path("id").asString();
        var item=Map.of("question","q1","label",own,"confidential",true);
        var ballot=Map.of("answers",Map.of("q1",List.of(own)));
        assertEquals(400,request(voter,base+"/options","POST",Map.of("question","q1","label",outside,"confidential",false),Map.of()).statusCode());
        ok(request(voter,base+"/options","POST",item,Map.of()));
        ok(request(voter,base+"/ballot","PUT",ballot,Map.of()));
        var colleague=account(other,false);
        assertFalse(read(colleague,base+"/sheet").toString().contains(own));
        assertTrue(read(author,base+"/sheet").toString().contains(own));
        assertEquals(400,request(colleague,base+"/ballot","PUT",ballot,Map.of()).statusCode());
        ok(request(colleague,base+"/options","POST",Map.of("question","q1","label",own,"confidential",false),Map.of()));
        assertEquals(0,read(colleague,base+"/sheet").path("buckets").size());
        assertEquals(400,request(reader,base+"/ballot","PUT",ballot,Map.of()).statusCode());
        ok(request(colleague,base+"/ballot","PUT",ballot,Map.of()));
        assertEquals(1,read(colleague,base+"/sheet").path("buckets").size());
        assertEquals(2,read(author,base+"/sheet").path("buckets").size());
    }

    /** 实际会话验证整份去重、权限隔离、隐藏题校验、审核撤下与恢复。 */
    @Test void surveySubmissionAndVisibilityFollowPost() throws Exception {
        var questions=List.of(
                Sql.map("id","q1","type","SINGLE","title","有建议吗","options",List.of("是","否"),"required",true),
                Sql.map("id","q2","type","LONG","title","请填写建议","ifId","q1","ifValue","是","required",true));
        var draft=Sql.map("title","建议征集"+UUID.randomUUID(),"formKind","SURVEY","frequency","ONCE",
                "visibility","AFTER","questions",questions);
        String id=ok(submit("/community/polls",draft)).path("id").asString();
        String base="/community/polls/"+id;
        assertFalse(read(reader,base+"/sheet").has("counts"));
        assertEquals(403,request(reader,base+"/responses","GET",null,Map.of()).statusCode());
        var choices=Map.of("q1",List.of("是"),"q2",List.of("新增一个自习室"));
        var body=Map.of("answers",choices);
        for(var invalid:List.of(Map.of("q1",List.of("是")),Map.of("q1",List.of("否"),"q2",List.of("隐藏回答"))))
            assertEquals(400,request(reader,base+"/ballot","PUT",Map.of("answers",invalid),Map.of()).statusCode());
        assertEquals(0,read(author,base+"/sheet").path("total").asInt());
        for(int i=0;i<2;i++) ok(request(reader,base+"/ballot","PUT",body,Map.of()));
        assertEquals(1,read(reader,base+"/sheet").path("total").asInt());
        assertEquals(2,read(reader,base+"/sheet").path("counts").size());
        assertEquals(409,request(reader,base+"/ballot","PUT",Map.of("answers",Map.of("q1",List.of("否"))),Map.of()).statusCode());
        assertFalse(read(author,base+"/sheet").toString().contains("新增一个自习室"));
        var export=read(author,base+"/responses");
        assertTrue(export.toString().contains("新增一个自习室"));
        assertFalse(export.toString().contains(reader.id().toString()));
        assertTrue(read(reader,posts+"?section=polls&pollState=joined").toString().contains(id));
        review(id,"PUBLISHED","HIDDEN");
        assertEquals(404,request(reader,base+"/sheet","GET",null,Map.of()).statusCode());
        assertEquals(404,request(author,base+"/responses","GET",null,Map.of()).statusCode());
        assertEquals(404,request(author,base+"/ballot","PUT",body,Map.of()).statusCode());
        review(id,"HIDDEN","PUBLISHED");
        assertEquals("新增一个自习室",read(reader,base+"/sheet").path("mine").path("q2").get(0).asString());
    }

    /** 从私人收藏复制的图片独立送审；删除原件和隐藏父帖分别验证内容副本与读取边界。 */
    @Test void favoriteImagesFollowPostAndCommentModeration() throws Exception {
        String id = UUID.randomUUID().toString(), picture = "/community/emoji-favorites/images/"+id;
        ok(request(author,picture,"PUT",Map.of("image",imageData("png")),Map.of()));
        var body = post(""); body.put("favoriteImageId",id);
        var reply = Map.of("anonymous",true,"body","","favoriteImageId",id);
        var headers = Map.of("X-Operation-Id",UUID.randomUUID().toString());
        assertEquals(400,submit(posts,post("")).statusCode());
        assertEquals(404,request(reader,posts,"POST",body,headers).statusCode());
        var receipt = ok(submit(posts,body)); String postId = receipt.path("id").asString(), url = posts+"/"+postId;
        assertEquals("PENDING",receipt.path("status").asString());
        assertEquals(404,request(reader,url+"/image","GET",null,Map.of()).statusCode());
        review(postId,"PENDING","PUBLISHED");
        assertEquals(200,request(reader,url+"/image","GET",null,Map.of()).statusCode());
        assertEquals(400,submit(url+"/comments",Map.of("body"," ","anonymous",true)).statusCode());
        assertEquals(404,request(reader,url+"/comments","POST",reply,headers).statusCode());
        var comment = ok(submit(url+"/comments",reply)); String commentId = comment.path("id").asString();
        String image = "/community/comments/"+commentId+"/image";
        assertEquals("PENDING",comment.path("status").asString());
        assertEquals(0,read(reader,url+"/comments").path("total").asInt());
        assertEquals(404,request(reader,image,"GET",null,Map.of()).statusCode());
        assertEquals(200,request(admin,manage+"/content/"+commentId+"/image","GET",null,Map.of()).statusCode());
        ok(request(author,picture,"DELETE",null,Map.of()));
        assertEquals(404,request(author,picture,"GET",null,Map.of()).statusCode());
        review(commentId,"PENDING","PUBLISHED");
        assertTrue(findRow(read(reader,url+"/comments").path("items"),"id",commentId).path("hasImage").asBoolean());
        assertEquals(200,request(reader,url+"/image","GET",null,Map.of()).statusCode());
        var publishedImage = request(reader,image,"GET",null,Map.of());
        assertEquals(200,publishedImage.statusCode());
        assertEquals("image/png",publishedImage.headers().firstValue("Content-Type").orElseThrow());
        review(postId,"PUBLISHED","HIDDEN");
        assertEquals(404,request(reader,url+"/comments","GET",null,Map.of()).statusCode());
        assertEquals(404,request(reader,image,"GET",null,Map.of()).statusCode());
    }
}
