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
        InlineImages.Image decoded = decodeDataUrl(image);
        db.update("INSERT INTO portal.community_image(post_id,media_type,pixels) VALUES(?,?,?)",
                postId, decoded.mediaType(), decoded.bytes());
    }

    /** 投稿配图与个人图片收藏共用格式检查和重编码，避免两处接收的格式产生差异。 */
    static InlineImages.Image decodeDataUrl(String image) {
        int comma = image.indexOf(',');
        if (comma < 0 || comma > 24) throw ApiFault.invalid("请选择 PNG 或 JPEG 图片");
        String header = image.substring(0, comma);
        if (!header.equals("data:image/png;base64") && !header.equals("data:image/jpeg;base64"))
            throw ApiFault.invalid("请选择 PNG 或 JPEG 图片");
        InlineImages.Image decoded = InlineImages.decode(image.substring(comma + 1));
        if (!header.equals("data:" + decoded.mediaType() + ";base64"))
            throw ApiFault.invalid("图片内容与格式不一致");
        return decoded;
    }

    /** 路由在服务端指定用途，员工图片链接不能代替管理审核入口。 */
    enum View { POST, COMMENT }

    /** 读取时同时检查发言和上级主帖。管理员查看送审图使用单独权限。 */
    InlineImages.Image read(Actor actor, UUID contentId, View view) {

        Map<String,Object> row = db.required("""
            SELECT i.media_type, i.pixels FROM portal.community_image i
              JOIN portal.community_content c ON c.id=i.post_id
              LEFT JOIN portal.community_content p ON p.id=c.parent_id
             WHERE c.id=? AND (
                     (c.parent_id IS NOT NULL)=?
                 AND (c.status='PUBLISHED' OR c.author_id=?)
                 AND (c.parent_id IS NULL OR p.status='PUBLISHED' OR p.author_id=?))
            """, contentId, view == View.COMMENT, actor.userId(), actor.userId());
        return new InlineImages.Image((String)row.get("media_type"), (byte[])row.get("pixels"));
    }

    /** 审核图片须同时匹配管理员权限和主帖所属版面。 */
    InlineImages.Image review(Actor actor, UUID id, CommunityModeration.Desk desk) {
        actor.require(desk.permission);
        var row = db.required("""
            SELECT i.media_type,i.pixels FROM portal.community_image i
            JOIN portal.community_content c ON c.id=i.post_id
            LEFT JOIN portal.community_content p ON p.id=c.parent_id
            WHERE c.id=? AND
            """ + desk.condition, id);
        return new InlineImages.Image((String)row.get("media_type"), (byte[])row.get("pixels"));
    }
}
