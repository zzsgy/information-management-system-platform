package com.company.platform.community;

import com.company.platform.Actor;
import com.company.platform.ApiFault;
import com.company.platform.InlineImages;
import com.company.platform.Sql;
import org.springframework.stereotype.Service;
import java.util.Map;
import java.util.UUID;

/** 附图随帖子一起提交和审核。只保存重编码后的像素，不保留原文件名或拍摄信息。 */
@Service
public class CommunityImages {
    private final Sql db;

    public CommunityImages(Sql db) { this.db = db; }

    /** 在新帖事务内校验单张图片的声明、实际格式、字节与尺寸；失败时帖子一并回滚。 */
    public void save(UUID postId, String image) {
        int comma = image.indexOf(',');
        if (comma < 0 || comma > 24) throw ApiFault.invalid("请选择 PNG 或 JPEG 图片");
        String header = image.substring(0, comma);
        if (!header.equals("data:image/png;base64") && !header.equals("data:image/jpeg;base64"))
            throw ApiFault.invalid("请选择 PNG 或 JPEG 图片");
        InlineImages.Image decoded = InlineImages.decode(image.substring(comma + 1));
        if (!header.equals("data:" + decoded.mediaType() + ";base64"))
            throw ApiFault.invalid("图片内容与格式不一致");
        db.update("INSERT INTO portal.community_image(post_id,media_type,pixels) VALUES(?,?,?)",
                postId, decoded.mediaType(), decoded.bytes());
    }

    /** 在同一条查询内检查帖子可见性，避免在下架或驳回后仍从旧链接取得附图。 */
    public InlineImages.Image read(Actor actor, UUID postId, boolean moderation) {
        if (moderation) actor.require("PLATFORM.COMMUNITY_MANAGE");
        Map<String,Object> row = db.required("""
            SELECT i.media_type, i.pixels FROM portal.community_image i
              JOIN portal.community_content c ON c.id=i.post_id
             WHERE c.id=? AND (? OR c.status='PUBLISHED' OR c.author_id=?)
            """, postId, moderation, actor.userId());
        return new InlineImages.Image((String)row.get("media_type"), (byte[])row.get("pixels"));
    }
}
