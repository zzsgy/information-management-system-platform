package com.company.platform.community;

import com.company.platform.*;
import java.util.*;

/** 普通选择题的候选范围、私密补项和统计投影。题目原文只保存发起人预设项和公开补项。 */
final class SheetOptions {
    /** 只允许相对于当前登录员工的有效部门进行比较。 */
    private static final String DIRECTORY="""
        FROM portal.survey_directory d JOIN iam.user_account u ON u.id=?
        WHERE d.kind=? AND CASE ? WHEN 'ALL' THEN true WHEN 'SAME' THEN u.department_id=d.department_id
          WHEN 'OTHER' THEN u.department_id<>d.department_id ELSE false END
        """;

    /** 工号或部门编码区分同名，搜索采用字面包含匹配。 */
    static Map<String,Object> search(Sql db,Actor actor,String candidate,String scope,String keyword,int page) {
        Inputs.choice(candidate,"PERSON","DEPT");
        Inputs.choice(scope,"ALL","SAME","OTHER");
        if(keyword.length()>80 || page<1 || page>10000) throw ApiFault.invalid("请缩短关键词或核对页码");
        var rows=db.rows("SELECT d.label,d.department "+DIRECTORY+"""
            AND strpos(lower(d.label||' '||d.department),lower(?))>0 AND length(d.label)<=80
            ORDER BY d.label LIMIT 21 OFFSET ?
            """,actor.userId(),candidate,scope,keyword.strip(),(page-1)*20);
        return Sql.map("items",rows.stream().limit(20).toList(),"hasNext",rows.size()>20);
    }

    /** 设计时可从全公司指定候选，发布端重新验证所有名称，不能用任意字符串冒充名册项。 */
    static void validateInitial(Sql db,Map<String,Object> sheet) {
        for(var q:PollSheet.questions(sheet)) if(Boolean.TRUE.equals(q.get("directory"))) {
            var options=labels(q,"options");
            if(!options.isEmpty() && db.count("""
                SELECT count(DISTINCT label) FROM portal.survey_directory WHERE kind=?
                AND label IN (SELECT jsonb_array_elements_text(?::jsonb))
                """,q.get("candidate"),Crypto.json(options))!=options.size())
                throw ApiFault.invalid("题目「"+q.get("title")+"」含无效名册项，请重新选取");
        }
    }

    /** 只对后台校验过的题目或生成的投影读取文本数组。 */
    @SuppressWarnings("unchecked")
    static List<String> labels(Map<String,Object> q,String key) {
        return (List<String>)q.getOrDefault(key,List.of());
    }

    /** 按本人当前部门同时筛选已发布项和本人补项，防止通过直接提交或旧页面越过部门限制。 */
    static Set<String> allowed(Sql db,Actor actor,Map<String,Object> q,Collection<String> labels) {
        if(!Boolean.TRUE.equals(q.get("directory"))) return new HashSet<>(labels);
        var result=new HashSet<String>();
        if(!labels.isEmpty()) for(var item:db.rows("SELECT d.label "+DIRECTORY+
                " AND d.label IN (SELECT jsonb_array_elements_text(?::jsonb))",actor.userId(),q.get("candidate"),
                q.get("scope"),Crypto.json(labels))) result.add((String)item.get("label"));
        return result;
    }

    /** 仅在发起人读报表时取其他人的私密候选，不把这些选项放进发起人自己的可投列表。 */
    static void project(Sql db,Actor actor,UUID post,Map<String,Object> sheet,boolean owner) {
        var personal=new HashMap<String,List<String>>();
        var all=new HashMap<String,Set<String>>();
        if(PollSheet.questions(sheet).stream().anyMatch(q->Set.of("PRIVATE","CHOICE").contains(q.getOrDefault("privacy","PUBLIC")))) {
            for(var row:db.rows("""
                SELECT question,label,user_id=? AS mine FROM portal.survey_private_option
                WHERE post_id=? AND (user_id=? OR ?) ORDER BY created_at,label
                """,actor.userId(),post,actor.userId(),owner)) {
                String id=(String)row.get("question"), label=(String)row.get("label");
                if(owner) all.computeIfAbsent(id,k->new LinkedHashSet<>()).add(label);
                if(Boolean.TRUE.equals(row.get("mine"))) personal.computeIfAbsent(id,k->new ArrayList<>()).add(label);
            }
        }
        for(var q:PollSheet.questions(sheet)) {
            if(!PollSheet.CHOICE.contains(q.get("type"))) continue;
            String id=(String)q.get("id");
            var published=labels(q,"options");
            var own=personal.getOrDefault(id,List.of());
            var choices=new LinkedHashSet<>(published);
            choices.addAll(own);
            var valid=allowed(db,actor,q,choices);
            choices.retainAll(valid);
            q.put("options",List.copyOf(choices));
            q.put("privateOptions",own.stream().filter(valid::contains).toList());
            q.put("publicOptions",owner?published:published.stream().filter(valid::contains).toList());
            if(owner) q.put("privateReport",all.getOrDefault(id,Set.of()));
            // 固定候选不足时免答；开放征集时允许员工自己从符合条件的名册补充。
            if(Boolean.TRUE.equals(q.get("directory")) && choices.size()<(int)q.get("min")) {
                boolean full=published.size()>=50 && "PUBLIC".equals(q.get("privacy"));
                if(!Boolean.TRUE.equals(q.get("open")) || full || db.count("SELECT count(*) "+DIRECTORY+" AND length(d.label)<=80",
                        actor.userId(),q.get("candidate"),q.get("scope"))<(int)q.get("min")) q.put("unavailable",true);
            }
        }
    }

    /** 提交时固定答案可见性；即使日后有同名公开候选，也不会公开原私密票数。 */
    static Map<String,List<String>> confidential(Map<String,Object> sheet,Map<String,List<String>> answers) {
        var selected=new HashMap<String,List<String>>();
        for(var q:PollSheet.questions(sheet)) {
            String id=(String)q.get("id");
            var choices=labels(q,"privateOptions");
            var items=answers.getOrDefault(id,List.of()).stream().filter(choices::contains).toList();
            if(!items.isEmpty()) selected.put(id,items);
        }
        return selected;
    }

    /** 私密补项只核对本人名下重复项，不提供探测其他人候选的返回值。 */
    static boolean privateSuggestion(Sql db,Actor actor,UUID post,Map<String,Object> q,String label,Object requested) {
        String policy=(String)q.getOrDefault("privacy","PUBLIC");
        if(requested!=null && !(requested instanceof Boolean) || policy.equals("CHOICE") && requested==null)
            throw ApiFault.invalid("请选择补充选项可见范围");
        boolean secret=policy.equals("PRIVATE") || policy.equals("CHOICE") && Boolean.TRUE.equals(requested);
        if(requested!=null && !requested.equals(secret)) throw ApiFault.invalid("可见范围与本题设置不符");
        if(!allowed(db,actor,q,List.of(label)).contains(label)) throw ApiFault.invalid("请选择本题范围内的在职人员或部门");
        if(policy.equals("PUBLIC")) return false;
        var mine=db.rows("SELECT label FROM portal.survey_private_option WHERE post_id=? AND user_id=? AND question=?",
                post,actor.userId(),q.get("id"));
        if(mine.stream().anyMatch(r->CommunityPolls.key((String)r.get("label")).equals(CommunityPolls.key(label)))) {
            if(!secret) throw ApiFault.conflict("你已私密添加此项");
            return true;
        }
        if(!secret) return false;
        if(labels(q,"options").stream().anyMatch(v->CommunityPolls.key(v).equals(CommunityPolls.key(label))))
            throw ApiFault.conflict("此选项已公开，请直接选择");
        if(mine.size()>=50) throw ApiFault.conflict("每人每题最多私密添加五十项");
        db.update("INSERT INTO portal.survey_private_option(post_id,user_id,question,label) VALUES(?,?,?,?)",
                post,actor.userId(),q.get("id"),label);
        return true;
    }
}
