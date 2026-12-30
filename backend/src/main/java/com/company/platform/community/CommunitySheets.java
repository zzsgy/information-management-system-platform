package com.company.platform.community;

import com.company.platform.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.time.*;
import java.util.*;

/** 仅处理新多题投票和问卷，主帖下架同时阻止读取、补项、答题和导出。 */
@Service
public class CommunitySheets {
    /** 参与账号只能来自登录会话。 */
    private final IdentityService identity;
    /** 按帖子加锁的读写共用连接与事务。 */
    private final Sql db;
    /** 复用同事圈启用的词库。 */
    private final CommunityText moderation;
    public CommunitySheets(IdentityService identity,Sql db,CommunityText moderation) {
        this.identity=identity;this.db=db;this.moderation=moderation;
    }

    /** 读取公开定义。写入与旧版审核共同锁主帖，等待锁释放后再判断当前时刻。 */
    private Map<String,Object> poll(UUID id,boolean lock) {
        // 先取得主帖写锁，再读最新题目，避免并发补项覆盖之前已提交的选项。
        if(lock) db.required("SELECT id FROM portal.community_content WHERE id=? AND status='PUBLISHED' FOR UPDATE",id);
        return db.required("""
            SELECT p.author_id,r.sheet::text AS definition,r.starts_at,r.closes_at
            FROM portal.community_content p JOIN portal.community_poll r ON p.id=r.post_id
            WHERE p.id=? AND p.status='PUBLISHED' AND r.sheet IS NOT NULL
            """,id);
    }
    /** 每日一次使用北京时间自然日，整期一次使用固定去重键。 */
    private static LocalDate round(Map<String,Object> sheet,Instant now) {
        return "DAILY".equals(sheet.get("frequency"))?now.atZone(ZoneId.of("Asia/Shanghai")).toLocalDate():LocalDate.EPOCH;
    }
    /** 判断投票截止时刻，等于截止时间即停止接收。 */
    private static boolean closed(Map<String,Object> row,Instant now) {
        return row.get("closes_at") instanceof String end&&!Instant.parse(end).isAfter(now);
    }
    /** 允许提前分享，未到开始时间只能预览。 */
    private static boolean pending(Map<String,Object> row,Instant now) {
        return row.get("starts_at") instanceof String start&&Instant.parse(start).isAfter(now);
    }
    /** 在同一锁内检查开放窗口。 */
    private static void checkOpen(Map<String,Object> row,Instant now) {
        if(closed(row,now)) throw ApiFault.conflict("已经截止");
        if(pending(row,now)) throw ApiFault.conflict("尚未开始");
    }
    /** 查询本人在当前轮次的答卷，其他人不能通过传入账号读取。 */
    private Map<String,Object> mine(UUID id,Actor actor,LocalDate round) {
        var row=db.one("SELECT answers::text AS data FROM portal.community_response WHERE post_id=? AND user_id=? AND round_key=?",
                id,actor.userId(),round);
        return row==null?null:PollSheet.decode(row.get("data"));
    }

    /** 员工名册候选只允许查询本人的相对部门范围。 */
    public Map<String,Object> directory(Actor actor,String candidate,String scope,String keyword,int page) {
        return SheetOptions.search(db,actor,candidate,scope,keyword,page);
    }

    /** 员工查看整张表，结果可见范围在服务端判断。汇总和本人回显使用相同数据快照。 */
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> read(Actor actor,UUID id) {
        var row=poll(id,false);
        var sheet=PollSheet.decode(row.get("definition"));
        Instant now=Instant.now();
        boolean owner=actor.userId().equals(row.get("author_id")), ended=closed(row,now);
        var answers=mine(id,actor,round(sheet,now));
        SheetOptions.project(db,actor,id,sheet,owner);
        // 已交答卷仅供本人回看。人员调动后仍能看到已选内容，不将旧人选加入可投或公开统计范围。
        if(answers!=null) for(var q:PollSheet.questions(sheet)) {
            if(!Boolean.TRUE.equals(q.get("directory")) || !(answers.get(q.get("id")) instanceof List<?> selected)) continue;
            var options=new LinkedHashSet<>(SheetOptions.labels(q,"options"));
            for(var value:selected) options.add((String)value);
            q.put("options",List.copyOf(options));
            q.remove("unavailable");
        }
        boolean visible=owner||switch((String)sheet.get("visibility")) {
            case "LIVE" -> true;
            case "AFTER" -> answers!=null || ("DAILY".equals(sheet.get("frequency")) &&
                    db.one("SELECT 1 FROM portal.community_response WHERE post_id=? AND user_id=? LIMIT 1",id,actor.userId())!=null);
            case "CLOSED" -> ended;
            default -> false;
        };
        // 每天一次的问卷同一员工能交多份，参与人数和答卷总数分别计算。
        var totals=db.required("SELECT count(*) AS total,count(DISTINCT user_id) AS voters FROM portal.community_response WHERE post_id=?",id);
        var result=Sql.map("sheet",sheet,"mine",answers,"owner",owner,"pending",pending(row,now),"closed",ended,
                "total",totals.get("total"),"voters",totals.get("voters"));
        if(visible) {
            // 一道多选题的分母为回答该题的有效份数。未填、跳过、选择项个数不影响分母。
            result.put("counts",db.rows("""
                SELECT k AS question,count(*) AS total FROM portal.community_response r,
                    LATERAL jsonb_object_keys(r.answers) k WHERE r.post_id=? GROUP BY k
                """,id));
            // 只汇总离散题。排序保留名次，矩阵保留行序，普通选项合并所有位置。
            var buckets=db.rows("""
                WITH questions AS (
                    SELECT q->>'id' AS key,q->>'type' AS kind
                    FROM portal.community_poll p,LATERAL jsonb_array_elements(p.sheet->'questions') q WHERE p.post_id=?
                )
                SELECT a.key AS question,v.label,
                  coalesce(jsonb_exists(r.private_choices->a.key,v.label),false) AS confidential,CASE WHEN q.kind IN ('MATRIX','RANK') THEN v.pos ELSE 0 END AS slot,count(*) AS votes
                FROM portal.community_response r CROSS JOIN LATERAL jsonb_each(r.answers) a
                JOIN questions q ON q.key=a.key AND q.kind=ANY(?::text[])
                CROSS JOIN LATERAL jsonb_array_elements_text(a.value) WITH ORDINALITY v(label,pos)
                WHERE r.post_id=? AND (? OR r.user_id=? OR NOT coalesce(jsonb_exists(r.private_choices->a.key,v.label),false))
                GROUP BY 1,2,3,4
                """,id,"{"+String.join(",",PollSheet.PUBLIC)+"}",id,owner,actor.userId());
            // 发起人的投票墙也只展示公开桶。其他人只取得自己范围内的候选与自己的私密票。
            var scopes=new HashMap<Object,Set<String>>();
            if(!owner) for(var q:PollSheet.questions(sheet)) if(Boolean.TRUE.equals(q.get("directory")))
                scopes.put(q.get("id"),new HashSet<>(SheetOptions.labels(q,"publicOptions")));
            result.put("buckets",buckets.stream().filter(v->!scopes.containsKey(v.get("question"))
                || Boolean.TRUE.equals(v.get("confidential")) || scopes.get(v.get("question")).contains(v.get("label"))).toList());
        }
        return result;
    }

    /** 发起人按顺序分页查不带账号的原始答卷。固定上界避免导出时不断混入新答卷。 */
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> responses(Actor actor,UUID id,long after,long until) {
        var row=poll(id,false);
        if(!actor.userId().equals(row.get("author_id"))) throw ApiFault.denied();
        if(after<0||until<0) throw ApiFault.invalid("答卷范围有误");
        long last=until==0?db.count("SELECT coalesce(max(id),0) FROM portal.community_response WHERE post_id=?",id):until;
        var records=db.rows("""
            SELECT id,answers::text AS data FROM portal.community_response
            WHERE post_id=? AND id>? AND id<=? ORDER BY id LIMIT 25
            """,id,after,last);
        return Sql.map("items",records.stream().map(v->PollSheet.decode(v.get("data"))).toList(),
                "next",records.isEmpty()?0:records.getLast().get("id"),"until",last);
    }

    /** 本人提交一次完整答卷。相同内容重试幂等，不同内容或过期提交返回冲突。 */
    @Transactional
    public Map<String,Object> submit(Actor actor,UUID id,Map<String,Object> body) {
        Inputs.only(body,"answers");
        identity.lockActor(actor);
        var row=poll(id,true);
        var sheet=PollSheet.decode(row.get("definition"));
        Instant now=Instant.now();
        LocalDate key=round(sheet,now);
        var prior=mine(id,actor,key);
        if(prior!=null && prior.equals(body.get("answers"))) return Sql.map("id",id);
        SheetOptions.project(db,actor,id,sheet,false);
        var answers=PollSheet.validate(sheet,body.get("answers"));
        if(prior!=null) {
            if(!prior.equals(answers)) throw ApiFault.conflict("本轮已经提交过答卷");
        } else {
            checkOpen(row,now);
            // 文字回答沿用平台敏感词拒发。公开选项在发布、补项和恢复时统一审核。
            var texts=new ArrayList<String>();
            for(var q:PollSheet.questions(sheet)) if(Set.of("TEXT","LONG").contains(q.get("type")))
                texts.addAll(answers.getOrDefault(q.get("id"),List.of()));
            if(!texts.isEmpty()) moderation.requireAllowed(texts);
            db.update("INSERT INTO portal.community_response(post_id,user_id,round_key,answers,private_choices) VALUES(?,?,?,?::jsonb,?::jsonb)",
                    id,actor.userId(),key,Crypto.json(answers),Crypto.json(SheetOptions.confidential(sheet,answers)));
        }
        return Sql.map("id",id);
    }

    /** 仅允许在开放征集的选择题追加一项。题序不变，已有答卷和显示条件仍按原文匹配。 */
    @Transactional
    public Map<String,Object> suggest(Actor actor,UUID id,Map<String,Object> body) {
        Inputs.only(body,"question","label","confidential");
        identity.lockActor(actor);
        var row=poll(id,true);
        checkOpen(row,Instant.now());
        var sheet=PollSheet.decode(row.get("definition"));
        var question=PollSheet.questions(sheet).stream().filter(q->q.get("id").equals(body.get("question")))
                .findFirst().orElseThrow(()->ApiFault.invalid("题目不存在"));
        if(!Boolean.TRUE.equals(question.get("open"))) throw ApiFault.conflict("这道题不允许补充选项");
        String label=CommunityText.text(body.get("label"),80,"选项");
        moderation.requireAllowed(List.of(label));
        if(SheetOptions.privateSuggestion(db,actor,id,question,label,body.get("confidential")))
            return Sql.map("id",id);
        var options=new ArrayList<>(((List<?>)question.get("options")).stream().map(Object::toString).toList());
        if(options.stream().noneMatch(v->CommunityPolls.key(v).equals(CommunityPolls.key(label)))) {
            if(options.size()>=50) throw ApiFault.conflict("该题选项已满");
            options.add(label);question.put("options",options);
            db.update("UPDATE portal.community_poll SET sheet=?::jsonb WHERE post_id=?",Crypto.json(sheet),id);
            db.update("UPDATE portal.community_content SET row_version=row_version+1 WHERE id=?",id);
        }
        return Sql.map("id",id);
    }
}
