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
    private final CommunityBlogs blogs;
    public CommunityController(CommunityFeed feed, CommunityPublishing publishing, CommunityTags tags, CommunityPolls polls, CommunityBlogs blogs) {
        this.feed = feed;
        this.publishing = publishing;
        this.tags = tags;
        this.polls = polls;
        this.blogs = blogs;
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

    /** 员工发起独立投票，沿用操作号重试及敏感词拒发。 */
    @PostMapping("/polls")
    public Object createPoll(@RequestBody Map<String,Object> body,HttpServletRequest r) {
        return ok(polls.create(actor(r),operation(r),body),r);
    }
    /** 开放征集的公开投票才接受补充选项，封闭或已截止时返回冲突。 */
    @PostMapping("/polls/{id}/options")
    public Object suggest(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r) {
        return ok(polls.suggest(actor(r),id,body),r);
    }
    /** 单选、多选均一次提交完整选票，服务端按账号校验及去重。 */
    @PutMapping("/polls/{id}/ballot")
    public Object ballot(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r) {
        Inputs.only(body,"optionIds");
        if(!(body.get("optionIds") instanceof java.util.List<?> ids)) throw ApiFault.invalid("请选择投票选项");
        return ok(polls.ballot(actor(r),id,ids),r);
    }
    /** 私有博客目录及正文只允许作者读取。 */
    @GetMapping("/blogs/mine")
    public Object myBlogs(@RequestParam(defaultValue="1") String page,HttpServletRequest r) {
        return ok(blogs.mine(actor(r),Inputs.integer(page,1,1,100000)),r);
    }
    @GetMapping("/blogs/{id}/draft")
    public Object draft(@PathVariable UUID id,HttpServletRequest r) { return ok(blogs.draft(actor(r),id),r); }
    /** 本人保存或提交 Markdown；过期版本、敏感词及越权操作均不改写文章。 */
    @PutMapping("/blogs/{id}/draft")
    public Object saveBlog(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r) {
        return ok(blogs.save(actor(r),id,body),r);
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
