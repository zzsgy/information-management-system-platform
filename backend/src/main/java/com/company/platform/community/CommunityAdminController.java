package com.company.platform.community;

import com.company.platform.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.util.*;

/** 社区专项管理员接口。查询根据当前会话鉴权，管理命令在事务内重验本人、权限和记录版本。 */
@RestController
@RequestMapping("/api/v1/admin")
public class CommunityAdminController {
    /** 业务数据与平台统一管理命令边界。 */
    private final CommunityModeration moderation;
    private final Commands commands;
    /** 标签管理沿用社区管理权限及一次性本人再验证。 */
    private final CommunityTags tags;
    public CommunityAdminController(CommunityModeration moderation, Commands commands, CommunityTags tags) {
        this.moderation = moderation;
        this.commands = commands;
        this.tags = tags;
    }

    /** 管理员按分类分页读取全部已用标签；包括仅见于待审或下架主帖的标签。 */
    @GetMapping("/community/tags")
    public Object tags(@RequestParam Map<String,String> query, HttpServletRequest r) {
        return ok(tags.managed(actor(r), query), r);
    }

    /** 合并本分类同义标签，绑定源标签再验证、版本和操作号；版本过期返回 409。 */
    @PostMapping("/community/tags/{id}/merge")
    public Object merge(@PathVariable UUID id, @RequestBody Map<String,Object> body, HttpServletRequest r) {
        var ctx = context(r);
        return ok(commands.run(ctx, body, "COMMUNITY_TAG", id, "MERGE_COMMUNITY_TAG",
                () -> ctx.actor().require(CommunityModeration.CONFIG), () -> tags.merge(ctx, id, body),
                key -> tags.receipt(ctx.actor(), key)), r);
    }

    /** 有权限的管理员按状态读取有界内容列表，匿名帖始终仅返回马甲。 */
    @GetMapping("/{area:community|technical-library}/content")
    public Object contents(@PathVariable String area, @RequestParam Map<String,String> query, HttpServletRequest r) {
        return ok(moderation.contents(actor(r), query, CommunityModeration.Desk.fromRoute(area)), r);
    }
    /** 有权限的管理员按字面搜索词库，未授权返回 403。 */
    @GetMapping("/community/terms")
    public Object terms(@RequestParam Map<String,String> query, HttpServletRequest r) {
        return ok(moderation.terms(actor(r), query), r);
    }
    /** 审核通过、驳回或下架须提供一次性再验证、当前版本及稳定操作号。 */
    @PostMapping("/{area:community|technical-library}/content/{id}/review")
    public Object review(@PathVariable String area, @PathVariable UUID id, @RequestBody Map<String,Object> body, HttpServletRequest r) {
        var ctx = context(r);
        var desk = CommunityModeration.Desk.fromRoute(area);
        return ok(commands.run(ctx, body, "COMMUNITY_CONTENT", id, "REVIEW_COMMUNITY_CONTENT",
                () -> ctx.actor().require(desk.permission), () -> moderation.review(ctx, id, body, desk),
                key -> moderation.content(key, desk)), r);
    }
    /** 管理员发布办理说明，非建议主帖和已办结记录拒绝重复办理。 */
    @PostMapping("/community/content/{id}/resolve")
    public Object resolve(@PathVariable UUID id, @RequestBody Map<String,Object> body, HttpServletRequest r) {
        var ctx = context(r);
        return ok(commands.run(ctx, body, "COMMUNITY_CONTENT", id, "RESOLVE_COMMUNITY_IDEA",
                () -> ctx.actor().require(CommunityModeration.SUGGESTIONS), () -> moderation.resolve(ctx, id, body),
                key -> moderation.content(key, CommunityModeration.Desk.COMMUNITY)), r);
    }
    /** 管理员新增并启用一个敏感词；重复词返回冲突，首次添加绑定集合对象再验证。 */
    @PostMapping("/community/terms")
    public Object addTerm(@RequestBody Map<String,Object> body, HttpServletRequest r) {
        var ctx = context(r);
        return ok(commands.run(ctx, body, "COMMUNITY_TERM", ApiController.COLLECTION, "CREATE_COMMUNITY_TERM",
                () -> ctx.actor().require(CommunityModeration.CONFIG), () -> moderation.addTerm(ctx, body),
                key -> moderation.term(ctx.actor(), key)), r);
    }
    /** 管理员启停词条，省略或使用旧版本无法覆盖当前值。 */
    @PutMapping("/community/terms/{id}")
    public Object setTerm(@PathVariable UUID id, @RequestBody Map<String,Object> body, HttpServletRequest r) {
        var ctx = context(r);
        return ok(commands.run(ctx, body, "COMMUNITY_TERM", id, "SET_COMMUNITY_TERM",
                () -> ctx.actor().require(CommunityModeration.CONFIG), () -> moderation.setTerm(ctx, id, body),
                key -> moderation.term(ctx.actor(), key)), r);
    }
    /** 只使用平台认证过滤器写入的身份。 */
    private static Actor actor(HttpServletRequest r) {
        if (!(r.getAttribute(HttpBoundary.ACTOR) instanceof Actor current)) throw ApiFault.session();
        return current;
    }
    /** 控制器只采集标准命令元信息，主体与管理权限不能由提交表单指定。 */
    private static Commands.Context context(HttpServletRequest r) {
        String version = r.getHeader("X-Expected-Version");
        return new Commands.Context(actor(r), ApiController.requestId(r), Inputs.uuid(r.getHeader("X-Operation-Id")),
                r.getMethod() + " " + r.getRequestURI(), r.getHeader("X-Reauth-Token"),
                version == null ? null : Inputs.integer(version, 0, 1, Integer.MAX_VALUE));
    }
    /** 管理端与其他平台接口使用同样的请求追踪号和回执信封。 */
    private static Object ok(Object data, HttpServletRequest r) {
        return ApiController.envelope("OK", "操作成功", data, ApiController.requestId(r));
    }
}
