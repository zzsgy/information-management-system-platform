package com.company.platform.community;

import com.company.platform.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.text.Normalizer;
import java.util.*;

/** 分类内的标签目录。员工只看公开主帖使用的标签，管理员可合并同类近义词。 */
@Service
public class CommunityTags {
    /** 标签和帖子共用同一事务数据源及内容审核词库。 */
    private final Sql db;
    private final CommunityText moderation;

    public CommunityTags(Sql db, CommunityText moderation) {
        this.db = db;
        this.moderation = moderation;
    }

    /** 投稿保留首次录入的大小写，比较时忽略宽窄字形、大小写及多余的空格。 */
    private static String displayName(Object value) {
        String raw = CommunityText.text(value, 128, "标签");
        String name = standardSpacing(raw);
        if (name.length() > 24 || name.codePoints().noneMatch(Character::isLetterOrDigit)
                || raw.codePoints().anyMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT))
            throw ApiFault.invalid("标签须含文字或数字，最多 24 个字符，不能含控制字符");
        return name;
    }

    /** 录入和检索共用宽窄字形、空格规则，输入全角关键字也能找到已有标签。 */
    private static String standardSpacing(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).replaceAll("\\p{Z}+", " ").strip();
    }

    /** 锁的生命周期与写事务一致；同类内创建及合并互斥，不会锁住另一分类的投稿。 */
    private void lockChannel(String channel) {
        db.rows("SELECT pg_advisory_xact_lock(61427098, hashtext(?))", channel);
    }

    /** 在处理图片前先校验新主帖的标签数量与原文，交给投稿方与标题、正文一起审核。 */
    static List<String> names(Object raw) {
        if (!(raw instanceof List<?> inputs) || inputs.isEmpty() || inputs.size() > 3)
            throw ApiFault.invalid("请选择或填写 1 至 3 个标签");
        return inputs.stream().map(CommunityTags::displayName).toList();
    }

    /** 新主帖的标签在提交事务结束前建档并绑定，避免在图片处理期间阻塞同分类投稿。 */
    void attach(UUID post, String channel, List<String> names) {
        lockChannel(channel);
        // 已合并的旧名称保留在目录中；用它发帖只会引用正式标签，不能重新创建旧标签。
        List<String> redirected = new ArrayList<>();
        Set<UUID> tags = new LinkedHashSet<>();
        for (String name : names) {
            String normalized = name.toLowerCase(Locale.ROOT);
            db.update("""
                    INSERT INTO portal.community_tag(channel,name,normalized_name) VALUES(?,?,?)
                    ON CONFLICT(channel,normalized_name) DO NOTHING
                    """, channel, name, normalized);
            var canonical = db.required("""
                    SELECT t.id,t.name FROM portal.community_tag n
                    JOIN portal.community_tag t ON t.id=coalesce(n.merged_into,n.id)
                    WHERE n.channel=? AND n.normalized_name=?
                    """, channel, normalized);
            String canonicalName = (String) canonical.get("name");
            if (!name.equals(canonicalName)) redirected.add(canonicalName);
            if (!tags.add((UUID) canonical.get("id"))) throw ApiFault.invalid("同一帖子不能重复选择同一标签");
        }
        if (!redirected.isEmpty()) moderation.requireAllowed(redirected);
        int position = 1;
        for (UUID id : tags) db.update("INSERT INTO portal.community_post_tag(post_id,tag_id,position) VALUES(?,?,?)",
                post, id, position++);
    }

    /** 员工可在指定分类搜索有公开主帖的标签。计数和分页在同一快照内完成。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String,Object> published(Map<String,String> query) {
        return list(query, false);
    }

    /** 管理员目录还包括仅用于未公开帖的标签，使其可以在放行前整理。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String,Object> managed(Actor actor, Map<String,String> query) {
        actor.require(CommunityModeration.MANAGE);
        return list(query, true);
    }

    /** 所有标签只在本分类内比较热度，当前没有公开使用的标签不进入员工结果和总数。 */
    private Map<String,Object> list(Map<String,String> query, boolean managed) {
        Inputs.only(query, "channel", "q", "page", "pageSize");
        String channel = Inputs.choice(query.get("channel"), CommunityPublishing.CHANNELS);
        int page = Inputs.integer(query.get("page"), 1, 1, 100000);
        int size = Inputs.integer(query.get("pageSize"), 20, 1, 80);
        List<Object> args = new ArrayList<>(List.of(channel));
        String from = """
                FROM portal.community_tag t JOIN portal.community_post_tag pt ON pt.tag_id=t.id
                JOIN portal.community_content p ON p.id=pt.post_id
                WHERE t.channel=? AND t.merged_into IS NULL AND p.parent_id IS NULL
                """ + (managed ? "" : " AND p.status='PUBLISHED'");
        if (query.containsKey("q") && !query.get("q").isBlank()) {
            String keyword = standardSpacing(Inputs.text(query, "q", 200)).toLowerCase(Locale.ROOT);
            from += new ListConditions(Map.of("q", keyword), args).contains("q", "t.normalized_name").sql();
        }
        // 公共筛选在输入时频繁刷新；正常页只聚合一次，用窗口计数顺便取得分类下的总标签数。
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add((page - 1) * size);
        var rows = db.rows("SELECT t.id,t.name,t.row_version,count(*) AS count,count(*) OVER () AS total " + from
                + " GROUP BY t.id ORDER BY count DESC,t.name,t.id LIMIT ? OFFSET ?", pageArgs.toArray());
        long total = 0;
        if (!rows.isEmpty()) total = ((Number) rows.getFirst().get("total")).longValue();
        else if (page > 1) total = db.count("SELECT count(DISTINCT t.id) " + from, args.toArray());
        var items = rows.stream().map(row -> Sql.view(row, "id,name,count,row_version")).toList();
        return Sql.map("items", items, "total", total, "page", page, "pageSize", size,
                "hasNext", (long) page * size < total);
    }

    /** 权限及命令回执均绑定源标签；重放时返回它现时的最终去向。 */
    Map<String,Object> receipt(Actor actor, UUID id) {
        actor.require(CommunityModeration.MANAGE);
        return Sql.view(db.required("SELECT id,name,merged_into,row_version FROM portal.community_tag WHERE id=?", id),
                "id,name,merged_into,row_version");
    }

    /** 同分类正式标签之间合并，保留较早的既有别名。删除重复关联后再改写，确保每帖只计一次。 */
    Map<String,Object> merge(Commands.Context ctx, UUID id, Map<String,Object> body) {
        Inputs.only(body, "targetId");
        UUID target = Inputs.uuid(body.get("targetId"));
        if (target.equals(id)) throw ApiFault.invalid("请选择另一个标签作为合并目标");
        String channel = (String) db.required("SELECT channel FROM portal.community_tag WHERE id=?", id).get("channel");
        lockChannel(channel);
        var source = db.required("SELECT row_version,merged_into FROM portal.community_tag WHERE id=?", id);
        Commands.version(ctx, source);
        var dest = db.required("SELECT channel,name,merged_into FROM portal.community_tag WHERE id=?", target);
        if (!channel.equals(dest.get("channel"))) throw ApiFault.invalid("只能合并同一分类下的标签");
        if (source.get("merged_into") != null || dest.get("merged_into") != null)
            throw ApiFault.conflict("标签已经合并，请刷新后重试");
        moderation.requireAllowed(List.of((String) dest.get("name")));
        db.update("""
                DELETE FROM portal.community_post_tag s USING portal.community_post_tag t
                WHERE s.tag_id=? AND t.tag_id=? AND s.post_id=t.post_id
                """, id, target);
        db.update("UPDATE portal.community_post_tag SET tag_id=? WHERE tag_id=?", target, id);
        db.update("UPDATE portal.community_tag SET merged_into=?,row_version=row_version+1 WHERE id=? OR merged_into=?",
                target, id, id);
        db.update("UPDATE portal.community_tag SET row_version=row_version+1 WHERE id=?", target);
        return receipt(ctx.actor(), id);
    }
}
