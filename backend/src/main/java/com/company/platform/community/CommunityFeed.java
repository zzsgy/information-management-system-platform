package com.company.platform.community;

import com.company.platform.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.util.*;
import java.util.stream.Collectors;

/** 员工端查询白名单：匿名展示直接取投稿快照，所有统计只计公开内容，个人选择只按当前账号返回。 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class CommunityFeed {
    private final Sql db;
    /** 多次查询同页主帖、评论数与投票时使用同一数据库快照。 */
    public CommunityFeed(Sql db) {
        this.db = db;
    }

    /** 主帖字段清单中不含工号、账号、幂等标识或请求摘要。 */
    private static final String POST_FIELDS = "id,kind,channel,article_topic,tags,title,body,has_image,anonymous,display_name,department_name,created_at,status,max_choices,allow_options,closes_at,closed,voters,starts_at,form_kind,question_count";
    private static final String POST_SELECT = "SELECT p.id,p.kind,p.channel,p.article_topic,p.title,p.body,p.has_image,p.anonymous,p.display_name,p.department_name,p.created_at,p.status,"
            + "r.max_choices,r.allow_options,r.closes_at,coalesce(r.closes_at<=now(),false) AS closed,"
            + "r.starts_at,r.sheet->>'formKind' AS form_kind,jsonb_array_length(r.sheet->'questions') AS question_count,"
            + "CASE WHEN r.sheet IS NOT NULL THEN (SELECT count(DISTINCT a.user_id) FROM portal.community_response a WHERE a.post_id=p.id) "
            + "WHEN r.post_id IS NOT NULL THEN (SELECT count(DISTINCT v.user_id) FROM portal.community_vote v WHERE v.post_id=p.id) ELSE 0 END AS voters,"
            + "ARRAY(SELECT t.name FROM portal.community_post_tag pt JOIN portal.community_tag t ON t.id=pt.tag_id "
            + "WHERE pt.post_id=p.id ORDER BY pt.position) AS tags,"
            + "(SELECT count(*) FROM portal.community_content c WHERE c.parent_id=p.id AND c.status='PUBLISHED') AS comment_count";
    private static final String FROM_POSTS = " FROM portal.community_content p LEFT JOIN portal.community_poll r ON r.post_id=p.id WHERE p.parent_id IS NULL";

    /** 员工按实名/匿名、频道及文本查已发布主帖；个人页也包含本人主帖和本人参与过的公开主帖。 */
    public Map<String,Object> posts(Actor actor, Map<String,String> query) {
        Inputs.only(query, "page", "pageSize", "channel", "tagId", "q", "scope", "identity","section","pollState","topic");
        String scope = Inputs.choice(query.getOrDefault("scope", "all"), "all", "mine");
        String mode = Inputs.choice(query.getOrDefault("identity", "all"), "all", "anon", "real");
        String from = FROM_POSTS;
        List<Object> args = new ArrayList<>();
        String section=Inputs.choice(query.getOrDefault("section","forum"),"forum","polls","blogs");
        from += switch(section) {
            case "polls" -> " AND r.post_id IS NOT NULL";
            case "blogs" -> " AND p.kind='BLOG'";
            default -> " AND p.kind='POST'";
        };
        if (section.equals("blogs") && query.containsKey("topic")) {
            from += " AND p.article_topic=?";
            args.add(query.get("topic"));
        }
        if (query.containsKey("pollState")) {
            if (!section.equals("polls")) throw ApiFault.invalid("投票筛选仅适用于投票区");
            switch(Inputs.choice(query.get("pollState"),"open","upcoming","closed","joined","created","all")) {
                case "upcoming" -> from += " AND r.starts_at>now()";
                case "open" -> from += " AND (r.starts_at IS NULL OR r.starts_at<=now()) AND (r.closes_at IS NULL OR r.closes_at>now())";
                case "closed" -> from += " AND r.closes_at<=now()";
                case "joined" -> {
                    from += " AND (EXISTS(SELECT 1 FROM portal.community_vote v WHERE v.post_id=p.id AND v.user_id=?)"
                            +" OR EXISTS(SELECT 1 FROM portal.community_response a WHERE a.post_id=p.id AND a.user_id=?))";
                    args.add(actor.userId());args.add(actor.userId());
                }
                case "created" -> { from += " AND p.author_id=?"; args.add(actor.userId()); }
            }
        }
        if (scope.equals("mine")) {
            from += " AND (p.author_id=? OR (p.status='PUBLISHED' AND EXISTS (SELECT 1 FROM portal.community_content c WHERE c.parent_id=p.id AND c.author_id=?)))";
            args.add(actor.userId());
            args.add(actor.userId());
        } else if (!"created".equals(query.get("pollState"))) from += " AND p.status='PUBLISHED'";
        if (!mode.equals("all")) {
            from += " AND p.anonymous=?";
            args.add(mode.equals("anon"));
        }
        from += new ListConditions(query, args).choice("channel", "p.channel", CommunityPublishing.CHANNELS)
                .contains("q", "concat_ws(' ',p.title,p.body)").sql();
        if (query.containsKey("tagId")) {
            // 老页面中已选择的标签在管理员合并后仍指向正式标签；原有可见性条件仍限制结果。
            from += " AND EXISTS (SELECT 1 FROM portal.community_post_tag pt JOIN portal.community_tag t "
                    + "ON pt.tag_id=coalesce(t.merged_into,t.id) WHERE pt.post_id=p.id AND t.id=?)";
            args.add(Inputs.uuid(query.get("tagId")));
        }
        long total = db.count("SELECT count(*)" + from, args.toArray());
        // 长文列表只加载摘要，读者打开时再取完整 Markdown。
        var projection=section.equals("blogs") ? POST_SELECT.replace("p.body,p.has_image","left(p.body,180) AS body,p.has_image") : POST_SELECT;
        var page = page(projection + from, args, query, 12);
        return Sql.map("items", postViews(page, actor), "total", total);
    }

    /** 首页只投影最近五条公开动态和独立投票，历史附投票的动态仍只占一行。 */
    public List<Map<String,Object>> latestHeadlines() {
        return db.rows("""
                SELECT id,kind,channel,coalesce(nullif(title,''),nullif(left(body,120),''),'图片动态') AS title,created_at
                FROM portal.community_content
                WHERE parent_id IS NULL AND kind IN ('POST','POLL') AND status='PUBLISHED'
                ORDER BY created_at DESC,id DESC LIMIT 5
                """).stream().map(row -> Sql.view(row,"id,kind,channel,title,created_at")).toList();
    }

    /** 首页文库按点赞或公开评论的员工去重；人数相同则按文章发布时间、编号倒序。 */
    public List<Map<String,Object>> popularArticles() {
        return db.rows("""
                WITH articles AS (
                    SELECT id,title,article_topic,created_at FROM portal.community_content
                    WHERE parent_id IS NULL AND kind='BLOG' AND status='PUBLISHED'
                ), participants(article_id,user_id) AS (
                    SELECT r.post_id,r.user_id FROM portal.community_reaction r
                    JOIN articles a ON a.id=r.post_id WHERE r.code='LIKE'
                    UNION
                    SELECT c.parent_id,c.author_id FROM portal.community_content c
                    JOIN articles a ON a.id=c.parent_id WHERE c.status='PUBLISHED'
                )
                SELECT a.*,coalesce(t.participant_count,0) AS participant_count FROM articles a
                LEFT JOIN (SELECT article_id,count(*) AS participant_count FROM participants GROUP BY article_id) t
                    ON t.article_id=a.id
                ORDER BY participant_count DESC,a.created_at DESC,a.id DESC LIMIT 5
                """).stream().map(row -> Sql.view(row,"id,title,article_topic,created_at,participant_count")).toList();
    }

    /** 读取一个公开或本人帖子。其他账号的未公开内容和不存在的标识统一返回 404。 */
    public Map<String,Object> post(Actor actor, UUID id) {
        var row = db.required(POST_SELECT + FROM_POSTS + " AND p.id=? AND (p.status='PUBLISHED' OR p.author_id=?)", id, actor.userId());
        return postViews(List.of(row), actor).getFirst();
    }

    /** 文库阅读页按公开快照取文章，草稿和其他类型的内容均不可见。 */
    public Map<String,Object> publicArticle(Actor actor,UUID id) {
        var row=db.required(POST_SELECT+FROM_POSTS+" AND p.id=? AND p.kind='BLOG' AND p.status='PUBLISHED'",id);
        return postViews(List.of(row),actor).getFirst();
    }

    /** 批量读取当前页的表态和投票统计。每页只发两次关联查询，不返回投票人及表态人。 */
    private List<Map<String,Object>> postViews(List<Map<String,Object>> rows, Actor actor) {
        if (rows.isEmpty()) return List.of();
        String ids = rows.stream().map(row -> row.get("id").toString()).collect(Collectors.joining(",", "{", "}"));
        var reactions = db.rows("""
                SELECT post_id,code,count(*) AS count,bool_or(user_id=?) AS selected
                FROM portal.community_reaction WHERE post_id=ANY(?::uuid[]) GROUP BY post_id,code
                """, actor.userId(), ids).stream().collect(Collectors.groupingBy(r -> r.get("post_id"),
                Collectors.toMap(r -> r.get("code"), r -> Sql.view(r, "code,count,selected"))));
        var options = db.rows("""
                SELECT o.post_id,o.id,o.label,count(v.user_id) AS votes,coalesce(bool_or(v.user_id=?),false) AS selected
                FROM portal.community_option o LEFT JOIN portal.community_vote v ON v.option_id=o.id AND v.post_id=o.post_id
                WHERE o.post_id=ANY(?::uuid[]) GROUP BY o.id ORDER BY o.post_id,o.position
                """, actor.userId(), ids).stream().collect(Collectors.groupingBy(r -> r.get("post_id"),
                Collectors.mapping(r -> Sql.view(r, "id,label,votes,selected"), Collectors.toList())));
        return rows.stream().map(row -> {
            var view = Sql.view(row, POST_FIELDS + ",comment_count");
            Object id = row.get("id");
            var counts = reactions.getOrDefault(id, Map.of());
            view.put("reactions", CommunityPublishing.REACTIONS.stream().map(code -> counts.getOrDefault(code,
                    Sql.map("code", code, "count", 0, "selected", false))).toList());
            view.put("options", options.getOrDefault(id, List.of()));
            return view;
        }).toList();
    }

    /** 员工只看可见主帖下的公开评论与本人评论；隐藏主帖不能借评论详情或统计绕过。 */
    public Map<String,Object> comments(Actor actor, UUID post, Map<String,String> query) {
        Inputs.only(query, "page", "pageSize");
        db.required("""
                SELECT id FROM portal.community_content WHERE id=? AND parent_id IS NULL AND (status='PUBLISHED' OR author_id=?)
                """, post, actor.userId());
        String from = " FROM portal.community_content WHERE parent_id=? AND (status='PUBLISHED' OR author_id=?)";
        List<Object> args = new ArrayList<>(List.of(post, actor.userId()));
        long total = db.count("SELECT count(*)" + from, args.toArray());
        String fields = "id,body,has_image,anonymous,display_name,department_name,created_at,status";
        var rows = page("SELECT " + fields + from, args, query, 20);
        return Sql.map("items", rows.stream().map(row -> Sql.view(row, fields)).toList(), "total", total);
    }

    /** 先限制页码与每页大小，统一按倒序稳定排序，配合前端提交后刷新第一页。 */
    private List<Map<String,Object>> page(String statement, List<Object> args, Map<String,String> query, int defaultSize) {
        int number = Inputs.integer(query.get("page"), 1, 1, 100000);
        int size = Inputs.integer(query.get("pageSize"), defaultSize, 1, 50);
        args.add(size);
        args.add((number - 1) * size);
        return db.rows(statement + " ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?", args.toArray());
    }

    /** 广场侧栏：所有频道的真实计数，最近 30 天按评论、表态、选票和浏览综合排序的热议及最近办结的公开建议。 */
    public Map<String,Object> overview() {
        var counts = db.rows("""
                SELECT channel,count(*) AS count FROM portal.community_content
                WHERE parent_id IS NULL AND kind='POST' AND status='PUBLISHED' GROUP BY channel
                """).stream().collect(Collectors.toMap(row -> row.get("channel"), row -> row.get("count")));
        var channels = Arrays.stream(CommunityPublishing.CHANNELS)
                .map(code -> Sql.map("code", code, "count", counts.getOrDefault(code, 0))).toList();
        var hot = db.rows("""
                WITH period AS (SELECT CURRENT_TIMESTAMP - INTERVAL '720 hours' AS since), activity(post_id,points) AS (
                    SELECT coalesce(parent_id,id), CASE WHEN parent_id IS NULL THEN 0 ELSE 3 END
                    FROM portal.community_content, period WHERE status='PUBLISHED' AND created_at>=since
                    UNION ALL SELECT post_id,2 FROM portal.community_reaction, period WHERE created_at>=since
                    UNION ALL SELECT post_id,2 FROM portal.community_vote, period WHERE created_at>=since GROUP BY post_id,user_id
                    UNION ALL SELECT post_id,1 FROM portal.community_post_view, period WHERE viewed_at>=since
                )
                SELECT p.id,p.channel,p.title,sum(a.points) AS heat FROM activity a JOIN portal.community_content p ON p.id=a.post_id
                WHERE p.parent_id IS NULL AND p.kind='POST' AND p.status='PUBLISHED'
                GROUP BY p.id ORDER BY heat DESC,p.created_at DESC,p.id DESC LIMIT 5
                """);
        var echo = db.rows("""
                SELECT id,channel,title,resolved_response AS resolution FROM portal.community_content
                WHERE parent_id IS NULL AND channel='IDEAS' AND status='PUBLISHED' AND resolved_at IS NOT NULL
                ORDER BY resolved_at DESC,id DESC LIMIT 5
                """);
        return Sql.map("channels", channels, "hot", hot, "echo", echo);
    }
}
