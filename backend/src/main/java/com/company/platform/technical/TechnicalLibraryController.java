package com.company.platform.technical;

import com.company.platform.*;
import com.company.platform.community.CommunityBlogs;
import com.company.platform.community.CommunityFeed;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** 技术文库的公开阅读、导入和本人写作入口。原博客地址沿用同一份草稿、图片与审核快照。 */
@RestController
@RequestMapping("/api/v1")
public class TechnicalLibraryController {
    private final CommunityBlogs articles;
    private final CommunityFeed feed;

    public TechnicalLibraryController(CommunityBlogs articles, CommunityFeed feed) {
        this.articles=articles;
        this.feed=feed;
    }

    /** 登录员工按专题和关键字浏览已审核文章；分页上限由公共内容查询统一处理。 */
    @GetMapping("/technical-library/articles")
    public Object catalog(@RequestAttribute(HttpBoundary.ACTOR) Actor actor, @RequestParam Map<String,String> query,HttpServletRequest request) {
        Inputs.only(query,"topic","q","page","pageSize");
        var filter=new HashMap<>(query);
        filter.put("section","blogs");
        return ok(feed.posts(actor,filter),request);
    }

    /** 未公开、已下架或不是文章的编号统一返回不可见。 */
    @GetMapping("/technical-library/articles/{id}")
    public Object article(@RequestAttribute(HttpBoundary.ACTOR) Actor actor,@PathVariable UUID id,HttpServletRequest request) {
        return ok(feed.publicArticle(actor,id),request);
    }

    /** 登录员工首页的热门文章，按公开互动人数排序，不公开参与人的身份。 */
    @GetMapping("/technical-library/popular")
    public Object popular(HttpServletRequest request) { return ok(feed.popularArticles(),request); }

    /** 专题目录只统计公开快照。 */
    @GetMapping("/technical-library/topics")
    public Object topics(HttpServletRequest request) { return ok(articles.topics(),request); }

    /** 预览本地文档的转换结果，保存工作稿时才写入本人的账号。 */
    @PostMapping(value="/technical-library/import",consumes="application/octet-stream")
    public Object importArticle(@RequestParam String format,@RequestBody byte[] file,HttpServletRequest request) {
        return ok(TechnicalArticleImport.read(format,file),request);
    }

    /** 私稿目录和版本仅对作者可见。 */
    @GetMapping({"/technical-library/mine","/community/blogs/mine"})
    public Object mine(@RequestAttribute(HttpBoundary.ACTOR) Actor actor,@RequestParam(defaultValue="1") String page,HttpServletRequest request) {
        return ok(articles.mine(actor,Inputs.integer(page,1,1,100000)),request);
    }

    @GetMapping({"/technical-library/articles/{id}/draft","/community/blogs/{id}/draft"})
    public Object draft(@RequestAttribute(HttpBoundary.ACTOR) Actor actor,@PathVariable UUID id,HttpServletRequest request) {
        return ok(articles.draft(actor,id),request);
    }

    /** 本人保存或送审。写入冲突、敏感词拒绝和无权访问均保留原有版本。 */
    @PutMapping({"/technical-library/articles/{id}/draft","/community/blogs/{id}/draft"})
    public Object save(@RequestAttribute(HttpBoundary.ACTOR) Actor actor,@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest request) {
        return ok(articles.save(actor,id,body),request);
    }

    private static Object ok(Object data,HttpServletRequest request) {
        return ApiController.envelope("OK","操作成功",data,ApiController.requestId(request));
    }
}
