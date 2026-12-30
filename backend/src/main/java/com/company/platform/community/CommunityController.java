package com.company.platform.community;

import com.company.platform.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/** 已登录员工的同事圈入口。会话与 CSRF 使用统一 HTTP 边界，主体只取请求鉴权结果。 */
@RestController
@RequestMapping("/api/v1/community")
public class CommunityController {
    private final CommunityFeed feed;
    private final CommunityPublishing publishing;
    /** 员工端只提供已公开使用的标签目录。 */
    private final CommunityTags tags;

    private final CommunityPolls polls;
    /** 多题问卷独立校验，沿用社区投票的员工会话。 */
    private final CommunitySheets sheets;
    public CommunityController(CommunityFeed feed, CommunityPublishing publishing, CommunityTags tags, CommunityPolls polls, CommunitySheets sheets) {
        this.feed = feed;
        this.publishing = publishing;
        this.tags = tags;
        this.polls = polls;
        this.sheets = sheets;
    }

    /** 员工按分类和可选关键词分页取标签，未知分类或无效页码返回 400。 */
    @GetMapping("/tags")
    public Map<String,Object> tags(@RequestParam Map<String,String> query, HttpServletRequest request) {
        return ok(tags.published(query), request);
    }

    /** 读取公开内容的频道计数、最近 30 天热议与已办结建议。 */
    @GetMapping("/overview")
    public Map<String,Object> overview(HttpServletRequest request) {
        return ok(feed.overview(), request);
    }

    /** 已登录员工首页的最近五条公开社区内容，仅返回标题行所需资料。 */
    @GetMapping("/headlines")
    public Map<String,Object> headlines(HttpServletRequest request) {
        return ok(feed.latestHeadlines(),request);
    }

    /** 分页按频道、模式及关键词检索帖子；无效筛选条件返回 400。 */
    @GetMapping("/posts")
    public Map<String,Object> posts(@RequestParam Map<String,String> query, HttpServletRequest request) {
        return ok(feed.posts(actor(request), query), request);
    }

    /** 直接打开热议、回音壁等链接时再次检查可见性，未公开的他人内容返回 404。 */
    @GetMapping("/posts/{id}")
    public Map<String,Object> post(@PathVariable String id, HttpServletRequest request) {
        return ok(feed.post(actor(request), Inputs.uuid(id)), request);
    }

    /** 员工显式打开已公开同事圈主帖时记一次浏览，同日重复调用幂等；不可见时返回 404。 */
    @PutMapping("/posts/{id}/view")
    public Map<String,Object> recordView(@PathVariable UUID id, HttpServletRequest request) {
        publishing.recordView(actor(request), id);
        return ok(Map.of(), request);
    }

    /** 创建主帖须选择分类和一至三个标签；受限词返回 422，图片先待审，同一操作号可重试。 */
    @PostMapping("/posts")
    public Map<String,Object> publish(@RequestBody Map<String,Object> body, HttpServletRequest request) {
        return ok(publishing.publish(actor(request), operation(request), null, body), request);
    }

    /** 对公开主帖发表评论，匿名开关独立于主帖；与主帖相同的审核和重试规则。 */
    @PostMapping("/posts/{id}/comments")
    public Map<String,Object> comment(@PathVariable String id, @RequestBody Map<String,Object> body, HttpServletRequest request) {
        return ok(publishing.publish(actor(request), operation(request), Inputs.uuid(id), body), request);
    }

    /** 读取公开评论和本人的评论，只可在本人能访问的主帖下分页。 */
    @GetMapping("/posts/{id}/comments")
    public Map<String,Object> comments(@PathVariable String id, @RequestParam Map<String,String> query, HttpServletRequest request) {
        return ok(feed.comments(actor(request), Inputs.uuid(id), query), request);
    }

    /** 每位员工可设置或取消各类表态；主帖不可公开访问时返回 404。 */
    @PutMapping("/posts/{id}/reactions/{code}")
    public Map<String,Object> react(@PathVariable String id, @PathVariable String code,
                                    @RequestBody Map<String,Object> body, HttpServletRequest request) {
        return ok(publishing.react(actor(request), Inputs.uuid(id), code, body), request);
    }

    /** 每帖只接受本人对其中一个选项的投票；首次投票后选择其他选项返回 409。 */
    @PutMapping("/posts/{id}/vote")
    public Map<String,Object> vote(@PathVariable String id, @RequestBody Map<String,Object> body, HttpServletRequest request) {
        Inputs.only(body,"optionId");
        var option = Inputs.uuid(body.get("optionId"));
        polls.ballot(actor(request),Inputs.uuid(id),java.util.List.of(option.toString()));
        return ok(Sql.map("optionId",option),request);
    }

    /** 已登录员工按姓名、工号或部门查候选，每页二十项。范围仅相对本人计算，不接受代查身份。非法参数返回 400。 */
    @GetMapping("/polls/directory")
    public Object directory(@RequestParam String candidate,@RequestParam String scope,
                            @RequestParam(defaultValue="") String keyword,@RequestParam(defaultValue="1") int page,HttpServletRequest r) {
        return ok(sheets.directory(actor(r),candidate,scope,keyword,page),r);
    }

    /** 员工发起独立投票，沿用操作号重试及敏感词拒发。 */
    @PostMapping("/polls")
    public Object createPoll(@RequestBody Map<String,Object> body,HttpServletRequest r) {
        return ok(polls.create(actor(r),operation(r),body),r);
    }
    /** 开放征集逐题校验部门及补项公开范围，封闭或已截止时返回冲突。 */
    @PostMapping("/polls/{id}/options")
    public Object suggest(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r) {
        if(body.containsKey("question")) return ok(sheets.suggest(actor(r),id,body),r);
        return ok(polls.suggest(actor(r),id,body),r);
    }
    /** 单选、多选均一次提交完整选票，服务端按账号校验及去重。 */
    @PutMapping("/polls/{id}/ballot")
    public Object ballot(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r) {
        if(body.containsKey("answers")) return ok(sheets.submit(actor(r),id,body),r);
        Inputs.only(body,"optionIds");
        if(!(body.get("optionIds") instanceof java.util.List<?> ids)) throw ApiFault.invalid("请选择投票选项");
        return ok(polls.ballot(actor(r),id,ids),r);
    }
    /** 员工查看公开问卷、本人当轮答卷和获准公开的逐题结果。不可见或旧投票返回 404。 */
    @GetMapping("/polls/{id}/sheet")
    public Object sheet(@PathVariable UUID id,HttpServletRequest r) {
        return ok(sheets.read(actor(r),id),r);
    }
    /** 仅发起人可按非负游标分批读取无账号的答卷，每次至多 25 份，其他人返回 403。 */
    @GetMapping("/polls/{id}/responses")
    public Object responses(@PathVariable UUID id,@RequestParam(defaultValue="0") long after,
                            @RequestParam(defaultValue="0") long until,HttpServletRequest r) {
        return ok(sheets.responses(actor(r),id,after,until),r);
    }
    /** 登录及设密状态由统一过滤器验证，不接受调用方传入账号。 */
    private static Actor actor(HttpServletRequest request) {
        return (Actor) request.getAttribute(HttpBoundary.ACTOR);
    }

    /** 同一次发帖或评论的重试沿用客户端首次生成的操作号。 */
    private static java.util.UUID operation(HttpServletRequest request) {
        return Inputs.uuid(request.getHeader("X-Operation-Id"));
    }

    /** 统一响应信封只包含领域查询允许的展示字段。 */
    private static Map<String,Object> ok(Object data, HttpServletRequest request) {
        return ApiController.envelope("OK", "操作成功", data, ApiController.requestId(request));
    }
}
