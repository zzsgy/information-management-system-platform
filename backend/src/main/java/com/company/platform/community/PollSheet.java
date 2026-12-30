package com.company.platform.community;

import com.company.platform.*;
import java.time.LocalDate;
import java.util.*;

/** 多题投票、问卷的共同规则。已发布题目使用稳定键，条件只能指向前面的选择题。 */
final class PollSheet {
    /** 开放补充和条件触发限于普通选择题，排序及矩阵的候选集发布后冻结。 */
    static final Set<String> CHOICE = Set.of("SINGLE","MULTI","SELECT");
    /** 只有离散结果能进入公开汇总，文本、数值和日期仅返回作答数量。 */
    static final Set<String> PUBLIC = Set.of("SINGLE","MULTI","SELECT","RATING","NPS","RANK","MATRIX");
    private PollSheet() {}

    /** 从数据库中读取经过发布校验的定义或本人答卷。 */
    @SuppressWarnings("unchecked")
    static Map<String,Object> decode(Object json) {
        return Crypto.JSON.readValue(json.toString(), Map.class);
    }

    /** 从定义取得有序题目，发布与作答的题数限制保持一致。 */
    static List<Map<String,Object>> questions(Map<String,Object> sheet) {
        return Inputs.objects(sheet.get("questions"),80);
    }

    /** 条件和选项仅接受文字，校验重复前保留展示所需的原始大小写。 */
    private static List<String> labels(Object raw,int max,int length,String field) {
        if (!(raw instanceof List<?> values) || values.size()>max) throw ApiFault.invalid(field+"最多 "+max+" 项");
        var list=values.stream().map(value->CommunityText.text(value,length,field)).toList();
        if(list.stream().map(CommunityPolls::key).distinct().count()!=list.size())
            throw ApiFault.invalid(field+"不能重复");
        return list;
    }

    /** 只允许布尔值，避免字符串 false 被当作已启用。 */
    private static boolean flag(Map<String,Object> q,String name) {
        if(!(q.getOrDefault(name,false) instanceof Boolean value)) throw ApiFault.invalid("请检查题目开关");
        return value;
    }

    /** 发布时按白名单重建定义，所有可见文字同时送现有词库审核。 */
    static Map<String,Object> prepare(Map<String,Object> body,List<String> fields) {
        String kind=Inputs.choice(body.get("formKind"),"POLL","SURVEY");
        String visibility=Inputs.choice(body.get("visibility"),"LIVE","AFTER","CLOSED","OWNER");
        String frequency=Inputs.choice(body.get("frequency"),"ONCE","DAILY");
        if(visibility.equals("CLOSED") && body.get("closesAt")==null) throw ApiFault.invalid("截止后公开须设置截止时间");
        var list=questions(body);
        if(list.isEmpty()) throw ApiFault.invalid("请添加题目");
        // 已校验的前置题供后续条件引用，禁止循环跳题或指向不存在的选项。
        var sources=new HashMap<String,List<String>>();
        var output=new ArrayList<Map<String,Object>>();
        var ids=new HashSet<String>();
        for(var input:list) {
            Inputs.only(input,"id","type","title","required","open","shuffle","min","max","options","rows","ifId","ifValue","candidate","scope","directory","privacy");
            String id=Inputs.text(input,"id",40);
            if(!id.matches("q[0-9a-zA-Z-]{1,39}") || !ids.add(id)) throw ApiFault.invalid("题目标识无效或重复");
            String type=Inputs.choice(input.get("type"),"SINGLE","MULTI","SELECT","RATING","NPS","TEXT","LONG","NUMBER","DATE","RANK","MATRIX");
            String title=CommunityText.text(input.get("title"),240,"题目");
            fields.add(title);
            boolean open=flag(input,"open"), ordinary=CHOICE.contains(type);
            boolean selectable=ordinary||type.equals("RANK")||type.equals("MATRIX");
            // 三种常规选择题才能启用名册和补项可见性；旧版请求默认普通文字和公开补充。
            String candidate=Inputs.choice(input.getOrDefault("candidate","TEXT"),"PERSON","DEPT","TEXT");
            String scope=Inputs.choice(input.getOrDefault("scope","ALL"),"ALL","SAME","OTHER");
            String privacy=Inputs.choice(input.getOrDefault("privacy","PUBLIC"),"PUBLIC","PRIVATE","CHOICE");
            boolean directory=flag(input,"directory");
            if(!ordinary && !candidate.equals("TEXT") || candidate.equals("TEXT") && directory
                    || !scope.equals("ALL") && !directory || !open && !privacy.equals("PUBLIC"))
                throw ApiFault.invalid("请核对候选类型、部门范围与补充权限，限制部门时须从系统名册选取");
            if(open&&!ordinary) throw ApiFault.invalid("仅选择题允许补充选项");
            String source=Objects.toString(input.get("ifId"),"");
            String match=Objects.toString(input.get("ifValue"),"");
            if(!source.isEmpty()&&!sources.getOrDefault(source,List.of()).contains(match))
                throw ApiFault.invalid("显示条件应引用前面选择题的有效选项");
            var options=selectable?labels(input.get("options"),type.equals("RANK")?15:50,80,"选项"):List.<String>of();
            if(selectable && !open && options.size()<2) throw ApiFault.invalid("固定题至少要有两个选项");
            var rows=type.equals("MATRIX")?labels(input.get("rows"),20,80,"矩阵行"):List.<String>of();
            if(type.equals("MATRIX") && rows.isEmpty()) throw ApiFault.invalid("请填写矩阵行");
            if(ordinary) sources.put(id,options);
            fields.addAll(options); fields.addAll(rows);
            int min=type.equals("MULTI")?Inputs.integer(input.get("min"),1,1,50):1;
            int max=type.equals("MULTI")?Inputs.integer(input.get("max"),1,min,50):1;
            if(!open&&type.equals("MULTI")&&max>options.size()) throw ApiFault.invalid("多选上限超过候选项数");
            output.add(Sql.map("id",id,"type",type,"title",title,"options",options,"rows",rows,"required",flag(input,"required"),
                    "candidate",candidate,"scope",scope,"directory",directory,"privacy",privacy,
                    "min",min,"max",max,"open",open,"shuffle",ordinary&&flag(input,"shuffle"),
                    "ifId",source,"ifValue",source.isEmpty()?"":match));
        }
        return Sql.map("formKind",kind,"visibility",visibility,"frequency",frequency,"questions",output);
    }

    /** 整份校验后才落库。仅根据本次已校验答案决定分支，不接受隐藏题或其他题的选项。 */
    static Map<String,List<String>> validate(Map<String,Object> sheet, Object raw) {
        if(!(raw instanceof Map<?,?> incoming)) throw ApiFault.invalid("请提交整份答卷");
        var answers=new LinkedHashMap<String,List<String>>();
        for(var q:questions(sheet)) {
            String id=(String)q.get("id"), type=(String)q.get("type"), source=(String)q.get("ifId");
            boolean visible=source.isEmpty()||answers.getOrDefault(source,List.of()).contains(q.get("ifValue"));
            if(!visible || Boolean.TRUE.equals(q.get("unavailable"))) continue;
            String message="请检查题目「"+q.get("title")+"」";
            if(!incoming.containsKey(id)) {
                if(Boolean.TRUE.equals(q.get("required"))) throw ApiFault.invalid(message+"，此题为必答");
                continue;
            }
            if(!(incoming.get(id) instanceof List<?> values)||values.isEmpty()||values.size()>50) throw ApiFault.invalid(message);
            int length=type.equals("LONG")?2000:type.equals("TEXT")?300:80;
            var list=values.stream().map(v->CommunityText.text(v,length,"回答")).toList();
            var options=(List<?>)q.get("options");
            if(CHOICE.contains(type)||type.equals("RANK")||type.equals("MATRIX")) {
                if(!options.containsAll(list)) throw ApiFault.invalid(message+"，所选内容无效");
                if(type.equals("MATRIX")) {
                    if(list.size()!=((List<?>)q.get("rows")).size()) throw ApiFault.invalid(message+"，请逐行选择");
                } else {
                    if(new HashSet<>(list).size()!=list.size()) throw ApiFault.invalid(message+"，选项重复");
                    if(type.equals("RANK") ? list.size()!=options.size() :
                            list.size()<(int)q.get("min") || list.size()>(int)q.get("max")) throw ApiFault.invalid(message+"，选项数量不符");
                    // 多选顺序不影响同一份答卷的重试判定，排名和矩阵必须原序保存。
                    if(type.equals("MULTI")) list=list.stream().sorted().toList();
                }
            } else {
                if(list.size()!=1) throw ApiFault.invalid(message);
                String value=list.getFirst();
                boolean valid=switch(type) {
                    case "RATING" -> value.matches("[1-5]");
                    case "NPS" -> value.matches("[0-9]|10");
                    case "NUMBER" -> value.matches("-?[0-9]{1,16}(\\.[0-9]{1,8})?");
                    case "DATE" -> validDate(value);
                    case "TEXT","LONG" -> true;
                    default -> false;
                };
                if(!valid) throw ApiFault.invalid(message+"，格式有误");
            }
            answers.put(id,list);
        }
        if(answers.size()!=incoming.size()) throw ApiFault.invalid("答卷包含未知或应跳过的题目");
        if(answers.isEmpty()) throw ApiFault.invalid("请至少完成一道题");
        return answers;
    }

    /** 日期严格按日历校验，不允许将二月三十日自动顺延。 */
    private static boolean validDate(String value) {
        if(!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) return false;
        try { LocalDate.parse(value);return true; }
        catch(java.time.DateTimeException e){return false;}
    }
}
