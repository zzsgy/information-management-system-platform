package com.company.platform.production;

import com.company.platform.*;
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
        var metrics=byForm(route,"production_metric","code,name,value_type,unit,mode","sort_order");
        var tests=byForm(route,"production_test_point","code,name","code");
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
            step.put("forms",forms.getOrDefault(node.get("key"),List.of()));
            return step;
        }).toList();
    }

    /** 表名、排序和投影仅取自上面的固定目录。按表单标识分组，避免同名指标串表。 */
    private Map<Object,List<Map<String,Object>>> byForm(String route,String table,String fields,String order) {
        var result=new HashMap<Object,List<Map<String,Object>>>();
        for(var row:db.rows("SELECT d.* FROM portal."+table+" d JOIN portal.production_form f ON f.id=d.form_id WHERE f.route_code=? ORDER BY d."+order,route))
            result.computeIfAbsent(row.get("form_id"),k->new ArrayList<>()).add(Sql.view(row,fields));
        return result;
    }

    /** 兼容只含名称和参数的历史产品。已有结构化模板不能被旧版登记页静默清空。 */
    int addSteps(UUID product,List<Map<String,Object>> steps,String route,int seq,Object location,Object workshop) {
        boolean structured=steps.stream().anyMatch(s->s.containsKey("stepCode")||s.containsKey("displayNo")||s.containsKey("forms")||s.containsKey("equipmentIds"));
        if(!structured && product!=null && db.one("""
                SELECT 1 FROM portal.production_product p JOIN portal.production_node n ON n.route_code=p.route_code
                WHERE p.id=? AND n.step_code IS NOT NULL
                """,product)!=null) throw ApiFault.conflict("该产品已有工序模板，请刷新后使用新版产品登记页");
        var codes=new HashSet<String>();
        var numbers=new HashSet<String>();
        for(var step:steps){
            String code=structured ? unique(codes,text(step,"stepCode",64),"工序编码") : null;
            String number=structured ? unique(numbers,text(step,"displayNo",20),"步骤号") : null;
            only(step,"name","parameters","displayNo","stepCode","equipmentIds","forms");
            String key="step_"+(++seq);
            db.update("""
                INSERT INTO portal.production_node(route_code,key,seq,name,location,stage,parameters,display_no,step_code,execution_site)
                VALUES(?,?,?,?,?,'prod',?,?,?,?)
                """,route,key,seq,text(step,"name",120),location,optional(step,"parameters",1500),number,code,workshop);
            if(structured){
                try {
                    addConfiguration(route,key,workshop,step);
                } catch (ApiFault problem) {
                    throw new ApiFault(problem.status,problem.code,"步骤 "+number+" · "+step.get("name")+"，"+problem.getMessage(),problem);
                }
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
        int order=0;
        var codes=new HashSet<String>();
        for(var form:objects(step.get("forms"),50)){
            only(form,"code","name","metrics","testPoints");
            UUID id=UUID.randomUUID();
            db.update("INSERT INTO portal.production_form(id,route_code,node_key,code,name,sort_order) VALUES(?,?,?,?,?,?)",
                id,route,key,unique(codes,text(form,"code",64),"表单编码"),text(form,"name",120),++order);
            addFields(id,form);
        }
    }

    /** 请验点复用本表的检验项目，重复记录仅表示不定时多次。 */
    private void addFields(UUID id,Map<String,Object> form) {
        var metrics=objects(form.get("metrics"),200);
        if(metrics.isEmpty())throw ApiFault.invalid("每张记录表至少需要一个指标");
        int order=0;
        var codes=new HashSet<String>();
        for(var metric:metrics){
            only(metric,"code","name","valueType","unit","mode");
            db.update("""
                INSERT INTO portal.production_metric(id,form_id,code,name,value_type,unit,mode,sort_order)
                VALUES(?,?,?,?,?,?,?,?)
                """,UUID.randomUUID(),id,unique(codes,text(metric,"code",64),"指标编码"),text(metric,"name",120),
                choice(metric.get("valueType"),"NUMBER","TEXT"),optional(metric,"unit",40),choice(metric.get("mode"),"ONCE","MULTI"),++order);
        }
        var points=new HashSet<String>();
        for(var point:objects(form.getOrDefault("testPoints",List.of()),50)){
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
