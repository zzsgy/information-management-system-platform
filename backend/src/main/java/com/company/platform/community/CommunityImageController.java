package com.company.platform.community;

import com.company.platform.Actor;
import com.company.platform.HttpBoundary;
import com.company.platform.InlineImages;
import com.company.platform.Inputs;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** 社区附图按已登录会话读取，响应禁止缓存，查询不会泄露投稿账号。 */
@RestController
@RequestMapping("/api/v1")
public class CommunityImageController {
    private final CommunityImages images;

    private final CommunityBlogImages blogs;
    public CommunityImageController(CommunityImages images, CommunityBlogImages blogs) {
        this.images = images;
        this.blogs = blogs;
    }

    /** 本人工作稿插图；编号必须同时属于这篇草稿和这一版正文。 */
    @GetMapping({"/community/blogs/{id}/draft/images/{key}","/technical-library/articles/{id}/draft/images/{key}"})
    public ResponseEntity<byte[]> draftImage(@RequestAttribute(HttpBoundary.ACTOR) Actor actor, @PathVariable String id, @PathVariable String key) {
        return response(blogs.read(actor, Inputs.uuid(id), Inputs.uuid(key), CommunityBlogImages.View.DRAFT));
    }

    /** 已登录员工只能读取已通过审核的当前文章插图。 */
    @GetMapping({"/community/blogs/{id}/images/{key}","/technical-library/articles/{id}/images/{key}"})
    public ResponseEntity<byte[]> articleImage(@RequestAttribute(HttpBoundary.ACTOR) Actor actor, @PathVariable String id, @PathVariable String key) {
        return response(blogs.read(actor, Inputs.uuid(id), Inputs.uuid(key), CommunityBlogImages.View.ARTICLE));
    }

    /** 有文库审核权限的管理员可读取已送审快照中的插图。 */
    @GetMapping({"/admin/community/blogs/{id}/images/{key}", "/admin/technical-library/articles/{id}/images/{key}"})
    public ResponseEntity<byte[]> reviewBlogImage(@RequestAttribute(HttpBoundary.ACTOR) Actor actor, @PathVariable String id, @PathVariable String key) {
        return response(blogs.read(actor, Inputs.uuid(id), Inputs.uuid(key), CommunityBlogImages.View.REVIEW));
    }

    /** 员工只能查看已公开帖子或本人帖子的图片。无权和缺失均返回 404。 */
    @GetMapping("/community/posts/{id}/image")
    public ResponseEntity<byte[]> image(@RequestAttribute(HttpBoundary.ACTOR) Actor actor, @PathVariable String id) {
        return response(images.read(actor, Inputs.uuid(id), CommunityImages.View.POST));
    }

    /** 评论图片继承主帖的访问边界；待审时只有本人和获授权的审核员可见。 */
    @GetMapping("/community/comments/{id}/image")
    public ResponseEntity<byte[]> commentImage(@RequestAttribute(HttpBoundary.ACTOR) Actor actor, @PathVariable String id) {
        return response(images.read(actor, Inputs.uuid(id), CommunityImages.View.COMMENT));
    }

    /** 审核人员可查看待审原帖的处理后图片，权限不符返回 403。 */
    @GetMapping("/admin/{area:community|technical-library}/content/{id}/image")
    public ResponseEntity<byte[]> reviewImage(@PathVariable String area, @RequestAttribute(HttpBoundary.ACTOR) Actor actor, @PathVariable String id) {
        return response(images.review(actor, Inputs.uuid(id), CommunityModeration.Desk.fromRoute(area)));
    }

    /** 只使用实际解码所得媒体类型。 */
    private ResponseEntity<byte[]> response(InlineImages.Image image) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(image.mediaType()))
                .cacheControl(CacheControl.noStore()).body(image.bytes());
    }
}
