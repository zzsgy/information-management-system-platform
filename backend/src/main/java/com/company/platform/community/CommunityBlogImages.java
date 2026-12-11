package com.company.platform.community;

import com.company.platform.*;
import com.company.platform.technical.TechnicalArticleImport;
import org.springframework.stereotype.Service;
import java.util.*;

/** 每张图只能由其所属文章引用；作者工作稿和管理员审核快照采用独立的可见性标记。 */
@Service
public class CommunityBlogImages {
    private final Sql db;

    public CommunityBlogImages(Sql db) { this.db = db; }

    /** 返回当前工作稿的图片编号，不在草稿响应内传输二进制内容。 */
    List<UUID> draftKeys(UUID blog) {
        return db.rows("SELECT image_id FROM portal.community_blog_image WHERE blog_id=? AND in_draft ORDER BY image_id", blog)
                .stream().map(row -> (UUID)row.get("image_id")).toList();
    }

    /** 由已锁定作者和草稿版本的事务调用；验证新增像素或已有编号，正文与图片一同保存或回滚。 */
    void save(UUID blog, String markdown, Map<String,Object> payload, boolean publish, boolean retry) {
        var previous = new HashSet<>(draftKeys(blog));
        Set<UUID> keys = new LinkedHashSet<>();
        if (payload.containsKey("imageKeys")) {
            if (!(payload.get("imageKeys") instanceof List<?> input) || input.size() > TechnicalArticleImport.MAX_IMAGES)
                throw ApiFault.invalid("每篇文章最多支持 100 张正文图片");
            for (Object value : input) {
                UUID key = Inputs.uuid(value);
                if (!keys.add(key) || !markdown.contains("inline-image/" + key))
                    throw ApiFault.invalid("正文图片引用无效");
            }
        } else {
            // 旧编辑器只提交文本，继续保留正文中已有的图片。
            previous.stream().filter(key -> markdown.contains("inline-image/" + key)).forEach(keys::add);
        }
        if (retry && !keys.equals(previous)) throw ApiFault.conflict("重试的图片与已保存版本不同");
        Set<UUID> uploaded = new HashSet<>();
        if (payload.get("images") != null) for (var attachment : Inputs.objects(payload.get("images"), TechnicalArticleImport.MAX_IMAGES)) {
            Inputs.only(attachment, "id", "data");
            UUID key = Inputs.uuid(attachment.get("id"));
            if (!keys.contains(key) || !uploaded.add(key) || !(attachment.get("data") instanceof String data))
                throw ApiFault.invalid("上传图片与正文不匹配");
            var image = InlineImages.decode(data);
            // 同一编号只能重试完全相同的图片；变更正文插图应使用新的编号。
            if (!retry) db.update("""
                    INSERT INTO portal.community_blog_image(blog_id,image_id,media_type,pixels)
                    VALUES(?,?,?,?) ON CONFLICT(blog_id,image_id) DO NOTHING
                    """, blog,key,image.mediaType(),image.bytes());
            if (db.count("SELECT count(*) FROM portal.community_blog_image WHERE blog_id=? AND image_id=? AND pixels=?",
                    blog,key,image.bytes()) != 1) throw ApiFault.conflict("图片编号与已保存的内容不一致");
        }
        if (retry) return;
        db.update("UPDATE portal.community_blog_image SET in_draft=false WHERE blog_id=? AND in_draft", blog);
        for (UUID key : keys) {
            if (db.update("UPDATE portal.community_blog_image SET in_draft=true WHERE blog_id=? AND image_id=?",blog,key) != 1)
                throw ApiFault.invalid("文章引用了未保存的图片，请重新选择");
        }
        if (db.count("SELECT coalesce(sum(octet_length(pixels)),0) FROM portal.community_blog_image WHERE blog_id=? AND in_draft",blog)>TechnicalArticleImport.IMAGE_BUDGET)
            throw ApiFault.invalid("文章正文图片合计不能超过 12 MB");
        if (publish) db.update("UPDATE portal.community_blog_image SET in_submission=in_draft WHERE blog_id=?",blog);
        db.update("DELETE FROM portal.community_blog_image WHERE blog_id=? AND NOT in_draft AND NOT in_submission",blog);
    }

    enum View { DRAFT, ARTICLE, REVIEW }

    /** 三种读取用途由路由固定。未获授权、未公开或不属于该版本的图片均不可取。 */
    InlineImages.Image read(Actor actor, UUID blog, UUID key, View view) {
        if (view == View.REVIEW) actor.require(CommunityModeration.Desk.LIBRARY.permission);
        String condition = switch(view) {
            case DRAFT -> "i.in_draft AND d.author_id=?";
            case ARTICLE -> "i.in_submission AND c.status='PUBLISHED'";
            case REVIEW -> "i.in_submission AND c.kind='BLOG'";
        };
        String query = """
                SELECT i.media_type,i.pixels FROM portal.community_blog_image i
                JOIN portal.community_blog_draft d ON d.id=i.blog_id
                LEFT JOIN portal.community_content c ON c.id=i.blog_id
                WHERE i.blog_id=? AND i.image_id=? AND
                """ + condition;
        var row = view == View.DRAFT ? db.required(query,blog,key,actor.userId()) : db.required(query,blog,key);
        return new InlineImages.Image((String)row.get("media_type"),(byte[])row.get("pixels"));
    }
}
