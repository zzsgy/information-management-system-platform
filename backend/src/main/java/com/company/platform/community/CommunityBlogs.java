package com.company.platform.community;

import com.company.platform.*;
import com.company.platform.technical.TechnicalArticleImport;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.util.*;

/** 博客工作稿只对作者开放；提交时把 Markdown 快照交给已有的社区审核流程。 */
@Service
public class CommunityBlogs {
    private final Sql db;
    private final CommunityText moderation;
    private final IdentityService identity;
    private final CommunityBlogImages images;
    public CommunityBlogs(Sql db, CommunityText moderation, IdentityService identity, CommunityBlogImages images) {
        this.db=db; this.moderation=moderation; this.identity=identity; this.images=images;
    }
    /** 阅读目录只统计通过审核的技术文章。 */
    public List<Map<String,Object>> topics() {
        return db.rows("SELECT article_topic AS name,count(*) AS total FROM portal.community_content WHERE kind='BLOG' AND status='PUBLISHED' GROUP BY article_topic ORDER BY article_topic");
    }
    /** 作者可以跨设备读取自己的文章目录及最近送审状态，列表不加载长篇正文。 */
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> mine(Actor actor, int page) {
        int size=12;
        long total=db.count("SELECT count(*) FROM portal.community_blog_draft WHERE author_id=?",actor.userId());
        var items=db.rows("""
                SELECT d.id,d.title,d.topic,d.version,d.submitted_version,d.updated_at,c.status FROM portal.community_blog_draft d
                LEFT JOIN portal.community_content c ON c.id=d.id WHERE d.author_id=?
                ORDER BY d.updated_at DESC,d.id LIMIT ? OFFSET ?
                """,actor.userId(),size,(page-1)*size);
        return Sql.map("items",items.stream().map(row->Sql.view(row,"id,title,topic,version,submitted_version,updated_at,status")).toList(),"total",total);
    }
    /** 编辑器按本人账号读取 Markdown 原文，其他账号和不存在的草稿统一返回不可见。 */
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> draft(Actor actor, UUID id) {
        var result = Sql.view(db.required("""
                SELECT id,title,body,topic,version,submitted_version FROM portal.community_blog_draft WHERE id=? AND author_id=?
                """,id,actor.userId()),"id,title,body,topic,version,submitted_version");
        result.put("imageKeys", images.draftKeys(id));
        return result;
    }
    /** 使用客户端生成的稳定文章标识与草稿版本；重试同一内容成功，过期编辑返回冲突。 */
    @Transactional
    public Map<String,Object> save(Actor actor,UUID id,Map<String,Object> body) {
        Inputs.only(body,"title","body","topic","version","publish","imageKeys","images");
        identity.lockActor(actor);
        if(!(body.get("publish") instanceof Boolean publish)) throw ApiFault.invalid("请选择保存或提交");
        int version=Inputs.integer(body.get("version"),0,0,Integer.MAX_VALUE);
        String title=CommunityText.text(body.get("title"),120,"标题");
        String markdown=Objects.equals(body.get("body"),"") && !publish ? "" : CommunityText.text(body.get("body"),TechnicalArticleImport.MAX_TEXT,"文章正文");
        var current=db.one("SELECT * FROM portal.community_blog_draft WHERE id=? AND author_id=? FOR UPDATE",id,actor.userId());
        String topic=CommunityText.text(body.getOrDefault("topic",current==null ? "综合技术" : current.get("topic")),60,"文章专题");
        if(current==null) {
            if(version!=0) throw ApiFault.hidden();
            int created=db.update("""
                    INSERT INTO portal.community_blog_draft(id,author_id,title,body,topic,version) VALUES(?,?,?,?,?,1)
                    ON CONFLICT(id) DO NOTHING
                    """,id,actor.userId(),title,markdown,topic);
            if(created!=1) throw ApiFault.hidden();
        } else {
            int saved=(int)current.get("version");
            if(version!=saved) {
                if(saved==version+1 && title.equals(current.get("title")) && markdown.equals(current.get("body")) && topic.equals(current.get("topic"))
                        && publish==(saved==(int)current.get("submitted_version"))) {
                    images.save(id, markdown, body, publish, true);
                    return draft(actor,id);
                }
                throw ApiFault.conflict("草稿已在其他窗口更新，请重新读取后编辑");
            }
            db.update("UPDATE portal.community_blog_draft SET title=?,body=?,topic=?,version=version+1,updated_at=now() WHERE id=?",title,markdown,topic,id);
        }
        images.save(id, markdown, body, publish, false);
        if(publish) {
            moderation.requireAllowed(List.of(title,topic,markdown));
            // 只覆盖本人的博客快照，重新送审需再次通过审核。仅保存工作稿不会改变公开版本。
            int written=db.update("""
                    INSERT INTO portal.community_content(id,kind,channel,author_id,anonymous,display_name,title,body,article_topic,status,operation_id,request_digest)
                    SELECT ?,'BLOG','TECH',id,false,name,?,?,?,'PENDING',?,? FROM iam.user_account WHERE id=?
                    ON CONFLICT(id) DO UPDATE SET title=excluded.title,body=excluded.body,article_topic=excluded.article_topic,status='PENDING',
                    row_version=portal.community_content.row_version+1
                    WHERE portal.community_content.kind='BLOG' AND portal.community_content.author_id=excluded.author_id
                    """,id,title,markdown,topic,id,Crypto.hash(markdown),actor.userId());
            if(written!=1) throw ApiFault.conflict("文章标识无效，请重建草稿");
            db.update("UPDATE portal.community_blog_draft SET submitted_version=version WHERE id=?",id);
        }
        return draft(actor,id);
    }
}
