package com.company.platform.community;

import com.company.platform.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 同事圈个人表情包。标识只在本人收藏夹内有效，员工账号来自会话。 */
@Service
public class CommunityFavorites {
    /** 内置表情和平台原创贴纸的固定目录，收藏标识与正文中的可读标记一致。 */
    private static final Set<String> SYMBOLS = Set.of(
            "🍉", "😂", "👀", "🔥", "👍", "🤫", "🍋", "🎉",
            "😊", "🤔", "🥳", "🙌", "😍", "😎", "🤩", "😅",
            "🤣", "🥹", "😮", "🤝", "👏", "💪", "🙏", "👌",
            "💡", "🎯", "🏆", "⭐", "🌱", "☕", "🍰", "🚀",
            "[贴纸·吃瓜]", "[贴纸·蹲一个]", "[贴纸·捂脸]", "[贴纸·比心]",
            "[贴纸·收到]", "[贴纸·抱抱]", "[贴纸·好耶]", "[贴纸·暗中观察]",
            "[灵狮·早上好]", "[灵狮·收到啦]", "[灵狮·谢谢你]", "[灵狮·辛苦啦]", "[灵狮·赞一个]", "[灵狮·晚安啦]",
            "[灵狮·前排吃瓜]", "[灵狮·让我康康]", "[灵狮·笑出腹肌]", "[灵狮·开饭啦]", "[灵狮·下班冲鸭]", "[灵狮·当场石化]",
            "[灵狮·灵狮加载中]", "[灵狮·灵魂出窍]", "[灵狮·反复横跳]", "[灵狮·脑洞大开]", "[灵狮·原地起飞]", "[灵狮·我先躺平]");
    /** 单个员工可保留的自定义图片数量。 */
    private static final int MAX_IMAGES = 40;
    private final Sql db;
    private final IdentityService identity;

    public CommunityFavorites(Sql db, IdentityService identity) {
        this.db = db;
        this.identity = identity;
    }

    /** 一次读取本人内置表情和图片目录；图片正文由单独的鉴权接口加载。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String,Object> list(Actor actor) {
        var symbols = db.rows("""
                SELECT symbol FROM portal.community_emoji_favorite
                WHERE user_id=? ORDER BY created_at DESC,symbol
                """, actor.userId()).stream().map(row -> (String) row.get("symbol")).toList();
        var images = db.rows("""
                SELECT id FROM portal.community_favorite_image
                WHERE user_id=? ORDER BY created_at DESC,id
                """, actor.userId());
        return Sql.map("items", symbols, "images", images);
    }

    /** 逐条指定收藏状态，同一个请求重试或多设备同时收藏不会插入重复记录。 */
    @Transactional
    public Map<String,Object> select(Actor actor, String symbol, boolean selected) {
        if (!SYMBOLS.contains(symbol)) throw ApiFault.invalid("请选择内置表情");
        identity.lockActor(actor);
        if (selected) db.update("""
                INSERT INTO portal.community_emoji_favorite(user_id,symbol) VALUES(?,?)
                ON CONFLICT(user_id,symbol) DO NOTHING
                """, actor.userId(), symbol);
        else db.update("DELETE FROM portal.community_emoji_favorite WHERE user_id=? AND symbol=?", actor.userId(), symbol);
        return Sql.map("symbol", symbol, "selected", selected);
    }

    /** 在账号锁内校验图片及容量。原操作号重试返回相同回执；冲突和超限都不覆盖旧图。 */
    @Transactional
    public Map<String,Object> saveImage(Actor actor, UUID id, Map<String,Object> body) {
        Inputs.only(body, "image");
        if (!(body.get("image") instanceof String source)) throw ApiFault.invalid("请选择 PNG 或 JPEG 图片");
        identity.lockActor(actor);
        InlineImages.Image image = CommunityImages.decodeDataUrl(source);
        // 通过相同上传标识或相同规范化图像查找，仅比较当前账号范围内的行。
        var existing = db.rows("""
                WITH incoming AS (SELECT sha256(?::bytea) AS digest)
                SELECT f.id, f.content_hash=i.digest AS identical
                FROM portal.community_favorite_image f CROSS JOIN incoming i
                WHERE f.user_id=? AND (f.id=? OR f.content_hash=i.digest)
                """, image.bytes(), actor.userId(), id);
        for (var row : existing) {
            if (id.equals(row.get("id")) && Boolean.TRUE.equals(row.get("identical"))) return Sql.map("id", id);
        }
        if (!existing.isEmpty()) throw ApiFault.conflict("图片已收藏或上传标识已使用，请刷新收藏夹");
        if (db.count("SELECT count(*) FROM portal.community_favorite_image WHERE user_id=?", actor.userId()) >= MAX_IMAGES)
            throw ApiFault.conflict("图片收藏已满 40 张，请先移除一张后再添加");
        db.update("INSERT INTO portal.community_favorite_image(user_id,id,media_type,pixels) VALUES(?,?,?,?)",
                actor.userId(), id, image.mediaType(), image.bytes());
        return Sql.map("id", id);
    }

    /** 图片内容只允许本人读取；不存在或在其他账号下均返回同一个不可见错误。 */
    public InlineImages.Image image(Actor actor, UUID id) {
        var row = db.required("SELECT media_type,pixels FROM portal.community_favorite_image WHERE user_id=? AND id=?",
                actor.userId(), id);
        return new InlineImages.Image((String) row.get("media_type"), (byte[]) row.get("pixels"));
    }

    /** 从本人收藏夹移除图片，重复删除成功；已发布内容使用独立图片快照。 */
    @Transactional
    public Map<String,Object> removeImage(Actor actor, UUID id) {
        identity.lockActor(actor);
        db.update("DELETE FROM portal.community_favorite_image WHERE user_id=? AND id=?", actor.userId(), id);
        return Sql.map("id", id);
    }

    /** 在主帖或评论创建事务中复制本人收藏图片，不在公开内容中保留收藏标识或账号。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void attach(Actor actor, UUID contentId, UUID favoriteId) {
        int copied = db.update("""
                INSERT INTO portal.community_image(post_id,media_type,pixels)
                SELECT ?,media_type,pixels FROM portal.community_favorite_image WHERE user_id=? AND id=?
                """, contentId, actor.userId(), favoriteId);
        if (copied == 0) throw ApiFault.hidden();
    }
}
