package com.company.platform.community;

import com.company.platform.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.*;

/** 员工投稿、表态及投票事务。每次写入重验会话，对主帖的操作受即时公开状态约束。 */
@Service
public class CommunityPublishing {
    /** 话题与快捷表态代码同时用于投稿校验、前端展示顺序及统计。 */
    static final String[] CHANNELS = {"TEA", "TECH", "CAMPUS", "HOBBY", "MARKET", "IDEAS"};
    static final List<String> REACTIONS = List.of("MELON", "LIKE", "LAUGH", "WATCH");
    /** 两个词库随机组合，好读的短花名优先使用；已用过的名字须换名后才能入库。 */
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final List<String> PLACES = List.of("茶水间", "山谷里", "窗台边", "星河里", "午后", "月光下",
            "竹林里", "晨雾里", "书架旁", "云端", "海岸边", "湖畔", "晴空下", "花园里", "小径旁", "晚风中");
    private static final List<String> NAMES = List.of("松鼠", "海獭", "纸飞机", "薄荷", "小鹿", "风铃",
            "蒲公英", "小熊猫", "萤火虫", "云雀", "向日葵", "橘猫", "青竹", "信鸽", "小狐狸", "水杉");
    private final Sql db;
    private final IdentityService identity;
    private final CommunityText moderation;
    private final CommunityImages images;
    private final CommunityFavorites favorites;
    /** 主帖标签按所属分类归一和去重，评论继承主帖分类。 */
    private final CommunityTags tags;

    public CommunityPublishing(Sql db, IdentityService identity, CommunityText moderation, CommunityImages images,
                               CommunityFavorites favorites, CommunityTags tags) {
        this.db = db;
        this.identity = identity;
        this.moderation = moderation;
        this.images = images;
        this.favorites = favorites;
        this.tags = tags;
    }

    /** 登录员工新建主帖或评论；同一账号同一操作号重试返回原回执，异载荷返回 409。 */
    @Transactional
    public Map<String,Object> publish(Actor actor, UUID operation, UUID parent, Map<String,Object> request) {
        boolean post = parent == null;
        if (post) Inputs.only(request, "channel", "tags", "title", "body", "anonymous", "options", "image", "favoriteImageId");
        else Inputs.only(request, "body", "anonymous", "favoriteImageId");
        UUID favoriteId = request.containsKey("favoriteImageId") ? Inputs.uuid(request.get("favoriteImageId")) : null;
        if (favoriteId != null && request.containsKey("image")) throw ApiFault.invalid("每条发言只能使用一张图片");
        boolean hasImage = favoriteId != null || request.containsKey("image");
        Object rawBody = request.get("body");
        String body = hasImage && "".equals(rawBody) ? "" : CommunityText.text(rawBody, post ? 3000 : 1000, post ? "帖子" : "评论");
        boolean anonymous = flag(request.get("anonymous"));
        String title = post ? title(request, body) : null;
        List<String> options = options(request.getOrDefault("options", List.of()));
        String image = null;
        if (request.containsKey("image")) {
            if (!(request.get("image") instanceof String source) || source.isBlank()) throw ApiFault.invalid("图片内容格式不正确");
            image = source;
        }

        // 每位提交者的账号锁同时保护本人幂等回执。独立马甲只在新的审核通过的提交中产生。
        identity.lockActor(actor);
        String digest = Crypto.hash(Crypto.json(Sql.map("parent", parent, "request", request)));
        var prior = db.one("""
                SELECT id,status,display_name,request_digest FROM portal.community_content
                 WHERE author_id=? AND operation_id=?
                """, actor.userId(), operation);
        if (prior != null) {
            if (!Crypto.equal(digest, (String) prior.get("request_digest"))) throw ApiFault.conflict("同一操作号不能用于不同社区内容");
            return Sql.view(prior, "id,status,display_name");
        }
        String channel = post ? Inputs.choice(request.get("channel"), CHANNELS) : publicPost(parent);
        // 幂等回执先于新校验读取，升级前已成功的请求仍能重放。
        List<String> tagNames = post ? CommunityTags.names(request.get("tags")) : List.of();
        List<String> fields = new ArrayList<>(options);
        fields.addAll(tagNames);
        fields.add(body);
        if (post) fields.add(title);
        moderation.requireAllowed(fields);

        UUID id = UUID.randomUUID();
        String status = hasImage ? "PENDING" : "PUBLISHED";
        // 实名仅冻结姓名和部门。匿名分支不读取工号、姓名或部门。
        var persona = anonymous ? Map.<String,Object>of() : db.required("""
                SELECT u.name,d.name AS department FROM iam.user_account u JOIN iam.department d ON u.department_id=d.id
                WHERE u.id=?
                """, actor.userId());
        String name;
        int inserted;
        boolean nameTaken = false;
        do {
            if (anonymous) {
                name = PLACES.get(RANDOM.nextInt(PLACES.size())) + "的" + NAMES.get(RANDOM.nextInt(NAMES.size()));
                if (nameTaken) name += "·" + UUID.randomUUID().toString().substring(0, 6);
            } else name = (String) persona.get("name");
            inserted = db.update("""
                    INSERT INTO portal.community_content(id,parent_id,channel,author_id,anonymous,display_name,department_name,
                            title,body,has_image,status,operation_id,request_digest)
                    VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)
                    ON CONFLICT(display_name) WHERE anonymous DO NOTHING
                    """, id, parent, channel, actor.userId(), anonymous, name, persona.get("department"),
                    title, body, hasImage, status, operation, digest);
            nameTaken = inserted == 0;
        } while (inserted == 0);
        for (int i = 0; i < options.size(); i++)
            db.update("INSERT INTO portal.community_option(id,post_id,label,position) VALUES(?,?,?,?)",
                    UUID.randomUUID(), id, options.get(i), i + 1);
        if (image != null) images.save(id, image);
        if (favoriteId != null) favorites.attach(actor, id, favoriteId);
        if (post) tags.attach(id, channel, tagNames);
        return Sql.map("id", id, "status", status, "displayName", name);
    }

    /** 布尔值区分显式实名和匿名，不接受缺省或字符串形式以免误发实名。 */
    private static boolean flag(Object raw) {
        if (raw instanceof Boolean value) return value;
        throw ApiFault.invalid("请选择有效的选项");
    }

    /** 未填写标题时提取第一行；避免截断非 BMP 字符造成损坏的代理项。 */
    private static String title(Map<String,Object> request, String body) {
        if (request.containsKey("title") && !"".equals(request.get("title")))
            return CommunityText.text(request.get("title"), 120, "标题");
        if (body.isEmpty()) return "图片动态";
        String line = body.lines().findFirst().orElse(body);
        int end = Math.min(56, line.length());
        if (Character.isHighSurrogate(line.charAt(end - 1))) end--;
        return line.substring(0, end);
    }

    /** 无投票时为空；有投票时 2 至 6 项，不能重复。 */
    private static List<String> options(Object raw) {
        if (!(raw instanceof List<?> list) || list.size() == 1 || list.size() > 6)
            throw ApiFault.invalid("投票需要 2 至 6 个选项");
        var unique = new LinkedHashSet<String>();
        for (Object option : list)
            if (!unique.add(CommunityText.text(option, 80, "投票选项"))) throw ApiFault.invalid("投票选项不能重复");
        return List.copyOf(unique);
    }

    /** 对公开主帖取得共享锁，避免在管理端下架已生效后接受评论、投票或表态。 */
    private String publicPost(UUID id) {
        return (String) db.required("""
                SELECT channel FROM portal.community_content
                 WHERE id=? AND parent_id IS NULL AND status='PUBLISHED' FOR SHARE
                """, id).get("channel");
    }

    /** 登录员工设置特定表态的目标状态，网络重试不会导致重复计数。 */
    @Transactional
    public Map<String,Object> react(Actor actor, UUID post, String code, Map<String,Object> request) {
        Inputs.only(request, "selected");
        if (!REACTIONS.contains(code)) throw ApiFault.invalid("不支持的表态");
        boolean selected = flag(request.get("selected"));
        identity.lockActor(actor);
        publicPost(post);
        if (selected) db.update("INSERT INTO portal.community_reaction(post_id,user_id,code) VALUES(?,?,?) ON CONFLICT DO NOTHING",
                post, actor.userId(), code);
        else db.update("DELETE FROM portal.community_reaction WHERE post_id=? AND user_id=? AND code=?", post, actor.userId(), code);
        return Sql.map("selected", selected);
    }

    /** 投票限制在本帖的合法选项，每人一票；相同选项的重复请求安全重放，改投返回 409。 */
    @Transactional
    public Map<String,Object> vote(Actor actor, UUID post, Map<String,Object> request) {
        Inputs.only(request, "optionId");
        UUID option = Inputs.uuid(request.get("optionId"));
        identity.lockActor(actor);
        publicPost(post);
        if (db.count("SELECT count(*) FROM portal.community_option WHERE post_id=? AND id=?", post, option) != 1)
            throw ApiFault.invalid("选项不属于该帖");
        int inserted = db.update("INSERT INTO portal.community_vote(post_id,user_id,option_id) VALUES(?,?,?) ON CONFLICT DO NOTHING",
                post, actor.userId(), option);
        if (inserted == 0 && db.count("SELECT count(*) FROM portal.community_vote WHERE post_id=? AND user_id=? AND option_id=?",
                post, actor.userId(), option) == 0) throw ApiFault.conflict("你已经投过票了");
        return Sql.map("optionId", option);
    }
}
