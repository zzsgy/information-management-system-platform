package com.company.platform.community;

import com.company.platform.*;
import org.springframework.stereotype.Service;
import java.util.*;

/** 社区管理员审核配图、下架内容、办理建议和维护拦截词。管理写操作由 Commands 包裹。 */
@Service
public class CommunityModeration {
    /** 专项权限独立于普通员工的社区浏览权限。 */
    static final String CONFIG = "PLATFORM.COMMUNITY_CONFIG";
    static final String SUGGESTIONS = "PLATFORM.COMMUNITY_SUGGESTIONS";
    /** 评论沿用主帖所属版面。列表、审核回执和配图使用同一范围条件。 */
    enum Desk {
        COMMUNITY("PLATFORM.COMMUNITY_REVIEW", "coalesce(p.kind,c.kind)<>'BLOG'"),
        LIBRARY("PLATFORM.LIBRARY_MANAGE", "coalesce(p.kind,c.kind)='BLOG'");
        final String permission;
        final String condition;
        Desk(String permission, String condition) { this.permission = permission; this.condition = condition; }
        static Desk fromRoute(String area) { return "technical-library".equals(area) ? LIBRARY : COMMUNITY; }
    }
    /** 启用词数量上限，避免每次发言进行无界匹配。 */
    private static final int MAX_ACTIVE_TERMS = 1000;
    /** 管理投影明确排除作者账号、部门和原始图片，只暴露发布时的展示名。 */
    private static final String CONTENT_SELECT = """
        SELECT c.id,c.parent_id,c.kind,c.channel,c.title,c.body,c.status,c.display_name,c.anonymous,
               c.has_image,c.created_at,c.resolved_at,c.resolved_response,c.row_version,r.max_choices,r.allow_options,r.closes_at,r.sheet::text AS sheet,
               coalesce(nullif(p.title,''),left(p.body,80)) AS parent_title, ARRAY(SELECT o.label FROM portal.community_option o
                   WHERE o.post_id=c.id ORDER BY o.position) AS options,
               ARRAY(SELECT t.name FROM portal.community_post_tag pt JOIN portal.community_tag t ON t.id=pt.tag_id
                   WHERE pt.post_id=c.id ORDER BY pt.position) AS tags
        FROM portal.community_content c LEFT JOIN portal.community_content p ON p.id=c.parent_id
        LEFT JOIN portal.community_poll r ON r.post_id=c.id
        """;
    private static final String CONTENT_FIELDS = "id,parent_id,kind,channel,tags,title,body,status,display_name,anonymous,has_image,created_at,resolved_at,resolved_response,row_version,parent_title,options,max_choices,allow_options,closes_at,sheet";
    private static final String TERM_FIELDS = "id,term,enabled,row_version";
    /** 共享事务数据库及员工端使用的敏感词检测器。 */
    private final Sql db;
    private final CommunityText text;
    public CommunityModeration(Sql db, CommunityText text) { this.db = db; this.text = text; }

    /** 按审核状态或建议办理状态查询，服务端先验权，再计数与分页。 */
    public Map<String,Object> contents(Actor actor, Map<String,String> query, Desk desk) {
        actor.require(desk == Desk.COMMUNITY && query.containsKey("echo") ? SUGGESTIONS : desk.permission);
        Inputs.only(query, "status", "echo", "page", "pageSize","kind");
        String where;
        List<Object> args = new ArrayList<>();
        if (query.containsKey("echo")) {
            if (desk != Desk.COMMUNITY || query.containsKey("status")) throw ApiFault.invalid("请分别使用内容审核或回音壁筛选");
            String state = Inputs.choice(query.get("echo"), "OPEN", "RESOLVED");
            where = " WHERE c.parent_id IS NULL AND c.channel='IDEAS' AND c.status='PUBLISHED' AND c.resolved_at "
                    + ("OPEN".equals(state) ? "IS NULL" : "IS NOT NULL");
        } else {
            where = " WHERE c.status=?";
            args.add(Inputs.choice(query.getOrDefault("status", "PENDING"), "PENDING", "PUBLISHED", "REJECTED", "HIDDEN"));
            if (query.containsKey("kind")) {
                String kind = desk == Desk.LIBRARY ? Inputs.choice(query.get("kind"), "BLOG", "COMMENT")
                        : Inputs.choice(query.get("kind"), "POST", "POLL");
                if (kind.equals("COMMENT")) where += " AND c.parent_id IS NOT NULL";
                else if (kind.equals("POLL")) where += " AND EXISTS (SELECT 1 FROM portal.community_poll r WHERE r.post_id=c.id)";
                else { where += " AND c.kind=?"; args.add(kind); }
            }
        }
        return page(query, " FROM portal.community_content c LEFT JOIN portal.community_content p ON p.id=c.parent_id", CONTENT_SELECT, where + " AND " + desk.condition,
                " ORDER BY c.created_at DESC,c.id", args, CONTENT_FIELDS);
    }

    /** 有界读取管理员词库，按字面搜索，初始展示启用的词。 */
    public Map<String,Object> terms(Actor actor, Map<String,String> query) {
        actor.require(CONFIG);
        Inputs.only(query, "page", "pageSize", "search");
        List<Object> args = new ArrayList<>();
        String where = " WHERE true" + new ListConditions(query, args).contains("search", "term").sql();
        String from = " FROM portal.community_term";
        return page(query, from, "SELECT id,term,enabled,row_version" + from, where,
                " ORDER BY enabled DESC,term,id", args, TERM_FIELDS);
    }

    /** 共用固定表名和过滤条件完成计数与有限翻页，仅投影调用方给出的白名单字段。 */
    private Map<String,Object> page(Map<String,String> query, String from, String projection, String where,
                                   String order, List<Object> args, String fields) {
        int page = Inputs.integer(query.get("page"), 1, 1, 100000);
        int size = Inputs.integer(query.get("pageSize"), 12, 1, 80);
        long total = db.count("SELECT count(*)" + from + where, args.toArray());
        args.add(size);
        args.add((page - 1) * size);
        var items = db.rows(projection + where + order + " LIMIT ? OFFSET ?", args.toArray())
                .stream().map(row -> Sql.view(row, fields)).toList();
        return Sql.map("items", items, "page", page, "pageSize", size, "total", total, "hasNext", (long) page * size < total);
    }

    /** 写入与幂等重放均返回最新受控投影，不会把账号或持久库内部列带入响应。 */
    Map<String,Object> content(UUID id, Desk desk) {
        return Sql.view(db.required(CONTENT_SELECT + " WHERE c.id=? AND " + desk.condition, id), CONTENT_FIELDS);
    }
    /** 读取单条词条，用于操作回执。 */
    Map<String,Object> term(Actor actor, UUID id) {
        actor.require(CONFIG);
        return Sql.view(db.required("SELECT id,term,enabled,row_version FROM portal.community_term WHERE id=?", id), TERM_FIELDS);
    }

    /** 仅允许待审通过或驳回、下架已发布内容、恢复误下架内容；版本过期返回冲突。 */
    Map<String,Object> review(Commands.Context ctx, UUID id, Map<String,Object> body, Desk desk) {
        Inputs.only(body, "status");
        String next = Inputs.choice(body.get("status"), "PUBLISHED", "REJECTED", "HIDDEN");
        var item = db.required(CONTENT_SELECT + " WHERE c.id=? AND " + desk.condition + " FOR UPDATE OF c", id);
        Commands.version(ctx, item);
        String old = (String) item.get("status");
        boolean allowed = switch (next) {
            case "PUBLISHED" -> "PENDING".equals(old) || "HIDDEN".equals(old);
            case "REJECTED" -> "PENDING".equals(old);
            default -> "PUBLISHED".equals(old);
        };
        if (!allowed) throw ApiFault.conflict("该内容的当前状态不允许此操作");
        if ("PUBLISHED".equals(next)) {
            if (item.get("parent_id") != null && db.one("SELECT id FROM portal.community_content WHERE id=? AND status='PUBLISHED' FOR SHARE", item.get("parent_id")) == null)
                throw ApiFault.conflict("主帖当前未公开，无法发布该评论");
            // 送审与批准之间词库可能变化，公开前复核标签、标题、正文、选项及既有办理说明。
            List<String> parts = new ArrayList<>();
            for (String key : List.of("title", "body", "resolved_response")) if (item.get(key) instanceof String value) parts.add(value);
            for (String key : List.of("options", "tags"))
                if (item.get(key) instanceof List<?> values) for (Object label : values) parts.add((String) label);
            // 下架后词库可能发生变化，恢复前同时复核题干、矩阵行和员工追加的选项。
            if(item.get("sheet")!=null) for(var q:PollSheet.questions(PollSheet.decode(item.get("sheet")))) {
                parts.add((String)q.get("title"));
                for(String field:List.of("options","rows")) for(Object value:(List<?>)q.get(field)) parts.add((String)value);
            }
            text.requireAllowed(parts);
        }
        db.update("UPDATE portal.community_content SET status=?,row_version=row_version+1 WHERE id=?", next, id);
        return content(id, desk);
    }

    /** 办结限已发布且未办结的回音壁主帖，公开说明最多五百字并执行词库检查。 */
    Map<String,Object> resolve(Commands.Context ctx, UUID id, Map<String,Object> body) {
        Inputs.only(body, "response");
        String response = CommunityText.text(body.get("response"), 500, "办理说明");
        var item = db.required("SELECT parent_id,channel,status,resolved_at,row_version FROM portal.community_content WHERE id=? FOR UPDATE", id);
        Commands.version(ctx, item);
        if (item.get("parent_id") != null || !"IDEAS".equals(item.get("channel")) || !"PUBLISHED".equals(item.get("status")) || item.get("resolved_at") != null)
            throw ApiFault.conflict("仅可办理未办结且已发布的建议主帖");
        text.requireAllowed(List.of(response));
        db.update("UPDATE portal.community_content SET resolved_at=now(),resolved_response=?,row_version=row_version+1 WHERE id=?", response, id);
        return content(id, Desk.COMMUNITY);
    }

    /** 新词保留原文，使用与员工发言一致的归一化算法检测重复或无有效文字。 */
    Map<String,Object> addTerm(Commands.Context ctx, Map<String,Object> body) {
        Inputs.only(body, "term");
        String term = CommunityText.text(body.get("term"), 64, "敏感词");
        String normalized = CommunityText.normalize(term);
        if (normalized.isEmpty()) throw ApiFault.invalid("敏感词须包含可匹配的文字或数字");
        requireTermCapacity();
        UUID id = UUID.randomUUID();
        int inserted = db.update("INSERT INTO portal.community_term(id,term,normalized_term,enabled) VALUES(?,?,?,true) ON CONFLICT (normalized_term) DO NOTHING", id, term, normalized);
        if (inserted != 1) throw ApiFault.conflict("该敏感词已存在，请在词库中查看或启用");
        return term(ctx.actor(), id);
    }

    /** 启停词条只影响新的发布或审核，版本检查避免管理员覆盖彼此修改。 */
    Map<String,Object> setTerm(Commands.Context ctx, UUID id, Map<String,Object> body) {
        Inputs.only(body, "enabled");
        if (!(body.get("enabled") instanceof Boolean enabled)) throw ApiFault.invalid("请指定词条启停状态");
        var row = db.required("SELECT enabled,row_version FROM portal.community_term WHERE id=? FOR UPDATE", id);
        Commands.version(ctx, row);
        if (!enabled.equals(row.get("enabled"))) {
            if (enabled) requireTermCapacity();
            db.update("UPDATE portal.community_term SET enabled=?,row_version=row_version+1 WHERE id=?", enabled, id);
        }
        return term(ctx.actor(), id);
    }

    /** 管理命令串行写词库，新建与重新启用遵守同一个容量约束。 */
    private void requireTermCapacity() {
        if (db.count("SELECT count(*) FROM portal.community_term WHERE enabled") >= MAX_ACTIVE_TERMS)
            throw ApiFault.conflict("启用的敏感词已达上限，请先停用不再使用的词");
    }
}
