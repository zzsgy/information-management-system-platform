package com.company.platform.community;

import com.company.platform.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** 已登录员工的同事圈入口。会话与 CSRF 使用统一 HTTP 边界，主体只取请求鉴权结果。 */
@RestController
@RequestMapping("/api/v1/community")
public class CommunityController {
    private final CommunityFeed feed;
    private final CommunityPublishing publishing;
    /** 员工端只提供已公开使用的标签目录。 */
    private final CommunityTags tags;

    public CommunityController(CommunityFeed feed, CommunityPublishing publishing, CommunityTags tags) {
        this.feed = feed;
        this.publishing = publishing;
        this.tags = tags;
    }

    /** 员工按分类和可选关键词分页取标签，未知分类或无效页码返回 400。 */
    @GetMapping("/tags")
    public Map<String,Object> tags(@RequestParam Map<String,String> query, HttpServletRequest request) {
        return ok(tags.published(query), request);
    }

    /** 读取公开内容的频道计数、24 小时热议与已办结建议。 */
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
        return ok(publishing.vote(actor(request), Inputs.uuid(id), body), request);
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
