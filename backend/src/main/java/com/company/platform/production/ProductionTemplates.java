package com.company.platform.production;

import com.company.platform.*;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.company.platform.Inputs.*;
import static com.company.platform.production.ProductionWork.optional;

/** 产品登记时写入不可变版本。模板读取独立于高频大屏轮询，不查询领导阈值或事件。 */
@Service
public class ProductionTemplates {
    private final Sql db;
    public ProductionTemplates(Sql db) { this.db=db; }

    /** 按生产查看权读取指定路线的生产段。不存在的版本返回 404，旧节点仍保留原参数说明。 */
    @Transactional(readOnly=true)
    public List<Map<String,Object>> steps(Actor actor,String route) {
        actor.require(Production.VIEW);
        db.required("SELECT code FROM portal.production_route WHERE code=?",route);
        var operations=grouped(route,"node_key","code,name,note","""
            SELECT node_key,code,name,note FROM portal.production_operation WHERE route_code=? ORDER BY sort_order
            """);
        var metrics=metricsByForm(route);
        var tests=grouped(route,"form_id","code,name","""
            SELECT d.form_id,d.code,d.name FROM portal.production_test_point d
            JOIN portal.production_form f ON f.id=d.form_id WHERE f.route_code=? ORDER BY d.code
            """);
        var forms=new HashMap<Object,List<Map<String,Object>>>();
        for(var row:db.rows("SELECT id,node_key,code,name FROM portal.production_form WHERE route_code=? ORDER BY sort_order",route)){
            var form=Sql.view(row,"code,name");
            form.put("metrics",metrics.getOrDefault(row.get("id"),List.of()));
            form.put("testPoints",tests.getOrDefault(row.get("id"),List.of()));
            forms.computeIfAbsent(row.get("node_key"),k->new ArrayList<>()).add(form);
        }
        var nodes=db.rows("""
            SELECT n.key,n.name,n.parameters,n.display_no,n.step_code,
                   ARRAY(SELECT e.equipment_id FROM portal.production_node_equipment e
                         WHERE e.route_code=n.route_code AND e.node_key=n.key ORDER BY e.equipment_id) AS equipment_ids
            FROM portal.production_node n WHERE n.route_code=? AND n.stage='prod' ORDER BY n.seq
            """,route);
        return nodes.stream().map(node->{
            var step=Sql.view(node,"name,parameters,display_no,step_code,equipment_ids");
            step.put("operations",operations.getOrDefault(node.get("key"),List.of()));
            step.put("forms",forms.getOrDefault(node.get("key"),List.of()));
            return step;
        }).toList();
    }

    /** 在同一版本内按工序键或表单标识分组，保留各自配置的顺序。 */
    private Map<Object,List<Map<String,Object>>> grouped(String route,String parent,String fields,String sql) {
        var result=new HashMap<Object,List<Map<String,Object>>>();
        for(var row:db.rows(sql,route))
            result.computeIfAbsent(row.get(parent),k->new ArrayList<>()).add(Sql.view(row,fields));
        return result;
    }

    /** 引用仅在版本内按主键关联，返回编辑器时转换为可复制到下一版本的表单和指标编码。 */
    private Map<Object,List<Map<String,Object>>> metricsByForm(String route) {
        var result=new HashMap<Object,List<Map<String,Object>>>();
        for(var row:db.rows("""
            SELECT d.form_id,d.code,d.name,d.value_type,d.unit,d.mode,d.required,d.project,
                   d.process_target::text,d.process_low::text,d.process_high::text,
                   d.trend_enabled,d.trend_default,d.trend_color,d.trend_method,d.trend_occurrence,
                   coalesce(o.code,'') AS operation_code,coalesce(d.input_type,d.value_type) AS input_type,
                   sf.code AS start_form,s.code AS start_metric,ef.code AS end_form,e.code AS end_metric
            FROM portal.production_metric d JOIN portal.production_form f ON f.id=d.form_id
            LEFT JOIN portal.production_operation o ON o.id=d.operation_id
            LEFT JOIN portal.production_metric s ON s.id=d.duration_start_id
            LEFT JOIN portal.production_form sf ON sf.id=s.form_id
            LEFT JOIN portal.production_metric e ON e.id=d.duration_end_id
            LEFT JOIN portal.production_form ef ON ef.id=e.form_id
            WHERE f.route_code=? ORDER BY d.sort_order
            """,route)){
            var item=Sql.view(row,"code,name,value_type,unit,mode,operation_code,input_type,required,project");
            readProcessStandard(row,item);
            // 旧版模板和未自定义曲线的记录保持原有结构，复制工艺时由编辑器采用相同缺省值。
            if ("NUMBER".equals(row.get("value_type")) && (Boolean.FALSE.equals(row.get("trend_enabled"))
                || Boolean.TRUE.equals(row.get("trend_default")) || row.get("trend_color")!=null || !"LAST".equals(row.get("trend_method"))))
                item.putAll(Sql.view(row,"trend_enabled,trend_default,trend_color,trend_method,trend_occurrence"));
            if("DURATION".equals(item.get("inputType"))){
                item.put("startRef",Sql.map("formCode",row.get("start_form"),"metricCode",row.get("start_metric")));
                item.put("endRef",Sql.map("formCode",row.get("end_form"),"metricCode",row.get("end_metric")));
            }
            result.computeIfAbsent(row.get("form_id"),k->new ArrayList<>()).add(item);
        }
        return result;
    }

    /** 所有新版本均须明确工序和操作步骤，拦截旧版登记页覆盖已配置的模板。 */
    int addSteps(UUID product,List<Map<String,Object>> steps,String route,int seq,Object location,Object workshop) {
        boolean structured=steps.stream().anyMatch(s->s.containsKey("stepCode")||s.containsKey("displayNo")||s.containsKey("forms")||s.containsKey("equipmentIds"));
        if(!structured && product!=null && db.one("""
                SELECT 1 FROM portal.production_product p JOIN portal.production_node n ON n.route_code=p.route_code
                WHERE p.id=? AND n.step_code IS NOT NULL
                """,product)!=null) throw ApiFault.conflict("该产品已有工序模板，请刷新后使用新版产品登记页");
        var codes=new HashSet<String>();
        var numbers=new HashSet<String>();
        for(var step:steps){
            String code=unique(codes,text(step,"stepCode",64),"工序编码");
            String number=unique(numbers,text(step,"displayNo",20),"步骤号");
            only(step,"name","parameters","displayNo","stepCode","equipmentIds","operations","forms");
            String key="step_"+(++seq);
            db.update("""
                INSERT INTO portal.production_node(route_code,key,seq,name,location,stage,parameters,display_no,step_code,execution_site)
                VALUES(?,?,?,?,?,'prod',?,?,?,?)
                """,route,key,seq,text(step,"name",120),location,optional(step,"parameters",1500),number,code,workshop);
            try {
                addConfiguration(route,key,workshop,step);
            } catch (ApiFault problem) {
                throw new ApiFault(problem.status,problem.code,"工序 "+number+" · "+step.get("name")+"，"+problem.getMessage(),problem);
            }
        }
        return seq;
    }

    /** 生产段执行车间随基础路线确定，配置多台候选设备不表示生产时并行使用。 */
    private void addConfiguration(String route,String key,Object workshop,Map<String,Object> step) {
        if(!(step.get("equipmentIds") instanceof List<?> ids))throw ApiFault.invalid("请选择候选设备或提交空列表");
        var seen=new HashSet<UUID>();
        for(Object value:ids){
            UUID equipment=uuid(value);
            if(!seen.add(equipment))throw ApiFault.invalid("同一工序的候选设备重复");
            if(db.update("""
                INSERT INTO portal.production_node_equipment(route_code,node_key,equipment_id)
                SELECT ?,?,id FROM portal.production_equipment WHERE id=? AND workshop=? AND enabled
                """,route,key,equipment,workshop)!=1)throw ApiFault.invalid("候选设备必须已启用且属于本生产车间");
        }
        // 编码只在本工序内解析，跨工序的同名操作和同类项目保持独立。
        var operations=new LinkedHashMap<String,UUID>();
        // 没有说明的操作可能使用任一张记录表，待所有表写完后再核对遗漏项。
        var needsMetric=new LinkedHashMap<UUID,String>();
        for(var operation:objects(step.getOrDefault("operations",List.of()),500)){
            only(operation,"code","name","note");
            String code=text(operation,"code",64),name=text(operation,"name",120),note=optional(operation,"note",1500);
            UUID id=UUID.randomUUID();
            if(operations.putIfAbsent(code,id)!=null)throw ApiFault.invalid("操作步骤编码重复，请核对「"+code+"」");
            if(note.isEmpty())needsMetric.put(id,name);
            db.update("""
                INSERT INTO portal.production_operation(id,route_code,node_key,code,name,note,sort_order)
                VALUES(?,?,?,?,?,?,?)
                """,id,route,key,code,name,note,operations.size());
        }
        if(operations.isEmpty())throw ApiFault.invalid("请至少添加一个操作步骤");
        // 同一工序可跨表引用，时长项允许排在其起止时间之前。
        var times=new HashMap<TimeRef,UUID>();
        var durations=new ArrayList<DurationField>();
        // 同一工序可跨表选择默认项，监测项目和单位共同确定一组曲线。
        var defaults=new HashMap<List<String>,Integer>();
        int order=0;
        var codes=new HashSet<String>();
        for(var form:objects(step.get("forms"),50)){
            only(form,"code","name","metrics","testPoints");
            UUID id=UUID.randomUUID();
            String formCode=unique(codes,text(form,"code",64),"表单编码");
            db.update("INSERT INTO portal.production_form(id,route_code,node_key,code,name,sort_order) VALUES(?,?,?,?,?,?)",
                id,route,key,formCode,text(form,"name",120),++order);
            addFields(id,formCode,form,operations,needsMetric,times,durations,defaults);
        }
        for(var duration:durations)addDuration(duration,times);
        if(!needsMetric.isEmpty())throw ApiFault.invalid("请为操作步骤「"+needsMetric.firstEntry().getValue()+"」填写操作说明或添加记录项");
    }

    /** 当前工序内的日期时间定位，跨表允许指标重名。 */
    record TimeRef(String formCode,String metricCode) {}

    /** 草稿允许未选起止时间，已选择的引用与启用时使用相同的编码结构。 */
    static TimeRef timeRef(Object value) {
        if(!(value instanceof Map<?,?> pair) || pair.size()!=2
            || !(pair.get("formCode") instanceof String form) || form.isBlank() || form.length()>64
            || !(pair.get("metricCode") instanceof String metric) || metric.isBlank() || metric.length()>64)
            throw ApiFault.invalid("请为自动时长选择有效的开始和结束时间");
        return new TimeRef(form.trim(),metric.trim());
    }

    /** 跨批取值只控制大屏曲线，不改变原始记录的频次、单位和预警判定。 */
    record Trend(boolean enabled,boolean selected,String color,String method,Integer occurrence) {}

    /** 草稿可暂缺指定序号，启用时再核对频次和使用范围。旧版普通数值未配置时沿用末次值。 */
    static Trend trend(Map<String,Object> item,boolean eligible,boolean draft) {
        if(!(item.getOrDefault("trendEnabled",eligible) instanceof Boolean enabled)
            || !(item.getOrDefault("trendDefault",false) instanceof Boolean selected))
            throw ApiFault.invalid("请明确是否参与大屏和默认展示");
        String color=optional(item,"trendColor",7);
        if(!color.isEmpty() && !color.matches("#[0-9a-fA-F]{6}"))throw ApiFault.invalid("曲线颜色须为六位十六进制颜色");
        String method=choice(item.getOrDefault("trendMethod","LAST"),"LAST","MAX","MIN","AVG","OCCURRENCE");
        Object sequence=item.get("trendOccurrence");
        if(sequence!=null && !(sequence instanceof Number))throw ApiFault.invalid("检测序号须填写正整数");
        Integer occurrence=sequence==null ? null : integer(sequence,0,1,Integer.MAX_VALUE);
        if(!draft){
            if(!eligible && (enabled || !color.isEmpty() || !"LAST".equals(method)))
                throw ApiFault.invalid("仅普通数值和自动时长可配置大屏曲线");
            if(!enabled && selected)throw ApiFault.invalid("未参与大屏的记录项不能设为默认曲线");
            if(!"MULTI".equals(item.get("mode")) && !"LAST".equals(method))
                throw ApiFault.invalid("仅多次测量的数值项可选择批次取值方式");
            if("OCCURRENCE".equals(method)!=(occurrence!=null))
                throw ApiFault.invalid("仅按指定次数取值时需填写正整数检测序号");
        }
        return new Trend(enabled,selected,color.isEmpty()?null:color,method,occurrence);
    }

    /** 工艺核对标准仅随版本保存，与领导设置的管理预警相互独立。 */
    private record ProcessStandard(BigDecimal target,BigDecimal low,BigDecimal high) {}

    /** 复制工艺和批次填报沿用十进制文本，未设置时保留原接口的字段结构。 */
    static void readProcessStandard(Map<String,Object> row,Map<String,Object> item){
        if(row.get("process_target")!=null || row.get("process_low")!=null || row.get("process_high")!=null)
            item.putAll(Sql.view(row,"process_target,process_low,process_high"));
    }

    private static BigDecimal processNumber(Map<String,Object> item,String field){
        String raw=optional(item,field,26);
        return raw.isEmpty()?null:ProductionRecords.number(raw);
    }

    /** 目标可以独立存在。只有录入的上下界才用于偏离提示，等于边界视为范围内。 */
    private static ProcessStandard processStandard(Map<String,Object> item,boolean eligible,String name){
        var target=processNumber(item,"processTarget");
        var low=processNumber(item,"processLow");
        var high=processNumber(item,"processHigh");
        if(!eligible && (target!=null || low!=null || high!=null))
            throw ApiFault.invalid("仅普通数值和自动时长可设置工艺标准，请核对「"+name+"」");
        if(low!=null && high!=null && low.compareTo(high)>0)
            throw ApiFault.invalid("「"+name+"」的工艺下限不能大于工艺上限");
        if(target!=null && (low!=null && target.compareTo(low)<0 || high!=null && target.compareTo(high)>0))
            throw ApiFault.invalid("「"+name+"」的工艺目标应在已设置的工艺界限内");
        return new ProcessStandard(target,low,high);
    }

    /** 暂存时长项的表内位置和填写要求，在本工序收集完所有日期时间后写入。 */
    private record DurationField(UUID form,String code,String name,int order,UUID operation,boolean required,TimeRef start,TimeRef end,Trend trend,ProcessStandard standard) {}

    /** 仅已登记的单次日期时间可作为来源，排除跨工序、请验表和时长互相引用。 */
    private void addDuration(DurationField item,Map<TimeRef,UUID> times) {
        UUID start=times.get(item.start()),end=times.get(item.end());
        if(start==null||end==null||start.equals(end))
            throw ApiFault.invalid("时长「"+item.name()+"」需选择本工序普通记录表中两个不同的单次日期时间");
        db.update("""
            INSERT INTO portal.production_metric(id,form_id,code,name,value_type,unit,mode,sort_order,operation_id,
                input_type,required,project,duration_start_id,duration_end_id,trend_enabled,trend_default,trend_color,
                process_target,process_low,process_high)
            VALUES(?,?,?,?,'NUMBER','min','ONCE',?,?,'DURATION',?,'时长',?,?,?,?,?,?,?,?)
            """,UUID.randomUUID(),item.form(),item.code(),item.name(),item.order(),item.operation(),item.required(),start,end,
            item.trend().enabled(),item.trend().selected(),item.trend().color(),
            item.standard().target(),item.standard().low(),item.standard().high());
    }

    /** 请验记录可由请验点归类。普通记录必须指向本工序中的操作，允许同一操作使用多张表。 */
    private void addFields(UUID id,String formCode,Map<String,Object> form,Map<String,UUID> operations,Map<UUID,String> needsMetric,
                           Map<TimeRef,UUID> times,List<DurationField> durations,Map<List<String>,Integer> defaults) {
        var metrics=new ArrayList<>(objects(form.get("metrics"),200));
        if(metrics.isEmpty())throw ApiFault.invalid("每张记录表至少需要一个指标");
        var testPoints=objects(form.getOrDefault("testPoints",List.of()),50);
        // 岗位办理页按表内顺序读取。调换操作步骤时同步调整记录项，步骤内部仍按用户编排顺序。
        if(testPoints.isEmpty()){
            var positions=new HashMap<String,Integer>();
            for(String code:operations.keySet())positions.put(code,positions.size());
            metrics.sort(Comparator.comparingInt(m->positions.getOrDefault(m.get("operationCode"),-1)));
        }
        int order=0;
        var codes=new HashSet<String>();
        for(var metric:metrics){
            only(metric,"code","name","valueType","unit","mode","operationCode","inputType","required","project","startRef","endRef",
                "trendEnabled","trendDefault","trendColor","trendMethod","trendOccurrence","processTarget","processLow","processHigh");
            String name=text(metric,"name",120),operationCode=optional(metric,"operationCode",64);
            String code=unique(codes,text(metric,"code",64),"指标编码");
            UUID operation=operations.get(operationCode);
            if(operation==null && (testPoints.isEmpty()||!operationCode.isEmpty()))
                throw ApiFault.invalid("请为记录项「"+name+"」选择本工序的操作步骤");
            needsMetric.remove(operation);
            String inputType=choice(metric.getOrDefault("inputType",metric.get("valueType")),"NUMBER","TEXT","DATETIME","DURATION");
            boolean duration="DURATION".equals(inputType);
            // 现有生产记录接口仅支持数值和文字，日期时间保留独立的录入类型。
            String valueType=duration||"NUMBER".equals(inputType)?"NUMBER":"TEXT";
            if(!valueType.equals(metric.getOrDefault("valueType",valueType)))
                throw ApiFault.invalid("记录项「"+name+"」的录入类型与存储类型不一致");
            String project=optional(metric,"project",120),unit=optional(metric,"unit",40),mode=choice(metric.get("mode"),"ONCE","MULTI");
            if(!project.isEmpty()&&!"NUMBER".equals(valueType))throw ApiFault.invalid("仅数值记录项可设置监测项目");
            if(!(metric.getOrDefault("required",false) instanceof Boolean required))throw ApiFault.invalid("请明确记录项是否必填");
            boolean ordinaryNumber=testPoints.isEmpty() && "NUMBER".equals(valueType);
            var trend=trend(metric,ordinaryNumber,false);
            var standard=processStandard(metric,ordinaryNumber,name);
            if(trend.selected() && defaults.merge(List.of(project.isEmpty()?name:project,unit),1,Integer::sum)>20)
                throw ApiFault.invalid("同一监测项目和单位最多设置 20 条默认曲线，请核对「"+name+"」");
            if(duration){
                if(!testPoints.isEmpty())throw ApiFault.invalid("请验表不支持自动时长");
                if(!"ONCE".equals(mode)||!"min".equals(unit)||!"时长".equals(project))
                    throw ApiFault.invalid("自动时长须设为单次、单位 min、监测项目时长");
                durations.add(new DurationField(id,code,name,++order,operation,required,
                    timeRef(metric.get("startRef")),timeRef(metric.get("endRef")),trend,standard));
                continue;
            }
            if(metric.containsKey("startRef")||metric.containsKey("endRef"))throw ApiFault.invalid("仅自动时长可配置起止时间");
            UUID metricId=UUID.randomUUID();
            if(testPoints.isEmpty()&&"DATETIME".equals(inputType)&&"ONCE".equals(mode))
                times.put(new TimeRef(formCode,code),metricId);
            db.update("""
                INSERT INTO portal.production_metric(id,form_id,code,name,value_type,unit,mode,sort_order,operation_id,input_type,required,project,
                    trend_enabled,trend_default,trend_color,trend_method,trend_occurrence,process_target,process_low,process_high)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """,metricId,id,code,name,valueType,unit,mode,++order,operation,inputType,required,project,
                trend.enabled(),trend.selected(),trend.color(),trend.method(),trend.occurrence(),
                standard.target(),standard.low(),standard.high());
        }
        var points=new HashSet<String>();
        for(var point:testPoints){
            only(point,"code","name");
            db.update("INSERT INTO portal.production_test_point(id,form_id,code,name) VALUES(?,?,?,?)",
                UUID.randomUUID(),id,unique(points,text(point,"code",64),"请验点编码"),text(point,"name",120));
        }
    }

    private static String unique(Set<String> seen,String value,String label){
        if(!seen.add(value))throw ApiFault.invalid(label+"重复，请核对「"+value+"」");
        return value;
    }
}
