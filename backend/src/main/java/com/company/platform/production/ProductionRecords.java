package com.company.platform.production;

import com.company.platform.*;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.*;
import org.springframework.stereotype.Component;

import static com.company.platform.Inputs.*;

/** 只办理在线产品的生产段。上游沿用原领料签字，后续分装及检验不在这里推进。 */
@Component
class ProductionRecords {
    static final String CORRECT="PLATFORM.PRODUCTION_CORRECT";
    private final Sql db;
    private final ProductionWork work;

    private final ProductionMonitoring monitoring;
    ProductionRecords(Sql db,ProductionWork work,ProductionMonitoring monitoring){
        this.db=db; this.work=work; this.monitoring=monitoring;
    }

    /** 责任岗位按批次分工，中控代录按实际车间。更正权仅在锁定后生效。 */
    private List<Map<String,Object>> steps(Actor actor,UUID batch){
        return db.rows("""
            SELECT n.key,n.name,n.step_code,n.display_no,n.parameters,n.execution_site,b.route_code,b.version AS batch_version,
                r.id AS run_id,r.state,r.version AS run_version,r.started_at,r.ended_at,
                (SELECT paused_at FROM portal.production_pause WHERE run_id=r.id AND resumed_at IS NULL) AS paused_at,r.equipment_id,r.equipment_snapshot,
                (b.picking_state='CHECKED' AND n.seq=cur.seq+1 AND (cur.key='pick' OR prior.state='CLOSED')) IS TRUE AS ready,
                (? AND (d.person_id=? OR (? AND scope.entry))) IS TRUE AS writer,
                (? AND scope.correct AND r.state='CLOSED') IS TRUE AS corrector
            FROM portal.production_batch b
            JOIN portal.production_node cur ON cur.route_code=b.route_code AND cur.key=b.node_key
            JOIN portal.production_node n ON n.route_code=b.route_code AND n.stage='prod'
            LEFT JOIN portal.production_duty d ON d.batch_id=b.id AND d.node_key=n.key
            LEFT JOIN portal.production_step_run prior ON prior.batch_id=b.id AND prior.node_key=cur.key
            LEFT JOIN portal.production_step_run r ON r.batch_id=b.id AND r.node_key=n.key
            LEFT JOIN LATERAL (
                SELECT bool_or(purpose='ENTRY') AS entry,bool_or(purpose='CORRECT') AS correct
                FROM portal.production_recorder_scope WHERE user_id=? AND enabled AND workshop=n.execution_site
            ) scope ON true
            WHERE b.id=? AND b.entry_mode='STRUCTURED' AND b.data_origin='ONLINE' ORDER BY n.seq
            """,actor.actions().contains(Production.SUBMIT),actor.userId(),actor.actions().contains(Production.CREATE),
                actor.actions().contains(CORRECT),actor.userId(),batch);
    }

    /** 平台 IT 可查阅全部表和修订，其他账号按工序办理范围显示。 */
    Map<String,Object> book(Actor actor,UUID batch) {
        actor.require(Production.VIEW);
        boolean readOnly=actor.systemAdministrator();
        if(!readOnly && !actor.actions().contains(Production.SUBMIT))actor.require(CORRECT);
        var steps=steps(actor,batch);
        if(steps.isEmpty())throw ApiFault.hidden();
        var forms=recordForms(batch);
        var items=new ArrayList<Map<String,Object>>();
        for(var step:steps){
            boolean writer=Boolean.TRUE.equals(step.get("writer")), corrector=Boolean.TRUE.equals(step.get("corrector"));
            var item=Sql.view(step,"key,name,step_code,display_no,execution_site,state,ready,writer,corrector");
            if(readOnly || writer || corrector){
                item.putAll(Sql.view(step,"run_id,run_version,started_at,ended_at,paused_at,equipment_snapshot,parameters"));
                item.put("forms",forms.getOrDefault(step.get("key"),List.of()));
                if(writer && Boolean.TRUE.equals(step.get("ready"))){
                    item.put("equipment",db.rows("""
                        SELECT e.id,e.code,e.name,e.enabled FROM portal.production_node_equipment ne
                        JOIN portal.production_equipment e ON e.id=ne.equipment_id
                        WHERE ne.route_code=? AND ne.node_key=? AND e.workshop=? ORDER BY e.code
                        """,step.get("route_code"),step.get("key"),step.get("execution_site")));
                }
                if(writer && "OPEN".equals(step.get("state")))
                    item.put("points",db.rows("SELECT id,tag FROM portal.production_equipment_point WHERE equipment_id=? AND confirmed ORDER BY tag",step.get("equipment_id")));
            }
            items.add(item);
        }
        return Sql.map("batchVersion",steps.getFirst().get("batch_version"),"items",items);
    }

    /** 表、指标、读数和修订按各自主键归组。请验表由检验流程单独办理。 */
    private Map<Object,List<Map<String,Object>>> recordForms(UUID batch) {
        var revisions=new HashMap<Object,List<Map<String,Object>>>();
        for(var row:db.rows("""
            SELECT v.reading_id,v.rev,coalesce(v.numeric_value::text,v.text_value) AS value,v.unit,v.point_tag,
                   v.measured_at,v.recorded_at,u.name AS recorder,v.reason
            FROM portal.production_step_run s JOIN portal.production_reading r ON r.run_id=s.id
            JOIN portal.production_reading_revision v ON v.reading_id=r.id
            JOIN iam.user_account u ON u.id=v.recorded_by
            WHERE s.batch_id=? AND r.round_id IS NULL ORDER BY v.rev DESC
            """,batch))
            revisions.computeIfAbsent(row.get("reading_id"),k->new ArrayList<>())
                .add(Sql.view(row,"rev,value,unit,point_tag,measured_at,recorded_at,recorder,reason"));
        var readings=new HashMap<Object,List<Map<String,Object>>>();
        for(var row:db.rows("""
            SELECT r.id,r.occurrence,r.metric_id FROM portal.production_reading r
            JOIN portal.production_step_run s ON s.id=r.run_id
            WHERE s.batch_id=? AND r.round_id IS NULL ORDER BY r.occurrence
            """,batch)){
            var reading=Sql.view(row,"id,occurrence");
            reading.put("revisions",revisions.get(row.get("id")));
            readings.computeIfAbsent(row.get("metric_id"),k->new ArrayList<>()).add(reading);
        }
        var metrics=new HashMap<Object,List<Map<String,Object>>>();
        for(var row:db.rows("""
            SELECT m.id,m.form_id,m.name,m.value_type,m.unit,m.mode FROM portal.production_metric m
            JOIN portal.production_form f ON f.id=m.form_id JOIN portal.production_batch b ON b.route_code=f.route_code
            WHERE b.id=? ORDER BY m.sort_order
            """,batch)){
            var metric=Sql.view(row,"id,name,value_type,unit,mode");
            metric.put("readings",readings.getOrDefault(row.get("id"),List.of()));
            metrics.computeIfAbsent(row.get("form_id"),k->new ArrayList<>()).add(metric);
        }
        var forms=new HashMap<Object,List<Map<String,Object>>>();
        for(var row:db.rows("""
            SELECT f.id,f.name,f.node_key FROM portal.production_form f JOIN portal.production_batch b ON b.route_code=f.route_code
            WHERE b.id=? AND NOT EXISTS (SELECT 1 FROM portal.production_test_point WHERE form_id=f.id) ORDER BY f.sort_order
            """,batch)){
            var form=Sql.view(row,"id,name");
            form.put("metrics",metrics.getOrDefault(row.get("id"),List.of()));
            forms.computeIfAbsent(row.get("node_key"),k->new ArrayList<>()).add(form);
        }
        return forms;
    }

    /** 批次锁与领料、岗位分配共用。只有紧接当前节点的一道生产工序可以启动。 */
    UUID start(Actor actor,UUID batch,Map<String,Object> body) {
        only(body,"nodeKey","batchVersion","startedAt","equipmentId");
        String node=text(body,"nodeKey",40);
        db.required("SELECT id FROM portal.production_batch WHERE id=? FOR UPDATE",batch);
        var step=steps(actor,batch).stream().filter(s->node.equals(s.get("key"))).findFirst().orElseThrow(ApiFault::hidden);
        if(!Boolean.TRUE.equals(step.get("writer")))throw ApiFault.denied();
        version(body,"batchVersion",step.get("batch_version"));
        if(!Boolean.TRUE.equals(step.get("ready")) || step.get("run_id")!=null)
            throw ApiFault.conflict("请先完成领料签字或上一道工序，按顺序开始生产");
        work.requireProgress(batch);
        var start=time(body,"startedAt");
        if(db.one("""
            SELECT 1 FROM portal.production_step_run WHERE batch_id=? AND ended_at>?
            UNION ALL SELECT 1 FROM portal.production_job_event WHERE batch_id=? AND kind='CHECK' AND occurred_at>?
            """,batch,start,batch,start)!=null)throw ApiFault.invalid("开始时间不能早于领料签字或上一道工序结束时间");
        UUID equipment=nullableUuid(body.get("equipmentId"));
        var candidates=db.rows("""
            SELECT e.id,e.code,e.name,e.enabled,e.workshop FROM portal.production_node_equipment ne
            JOIN portal.production_equipment e ON e.id=ne.equipment_id WHERE ne.route_code=? AND ne.node_key=?
            """,step.get("route_code"),node);
        String snapshot=null;
        if(!candidates.isEmpty() || equipment!=null){
            var selected=candidates.stream().filter(e->e.get("id").equals(equipment) && Boolean.TRUE.equals(e.get("enabled"))
                && e.get("workshop").equals(step.get("execution_site"))).findFirst()
                .orElseThrow(()->ApiFault.invalid("请选择本工序已启用的一台候选设备"));
            snapshot=selected.get("code")+" · "+selected.get("name");
        }
        UUID run=UUID.randomUUID();
        db.update("""
            INSERT INTO portal.production_step_run(id,batch_id,route_code,node_key,execution_site,equipment_id,equipment_snapshot,state,started_at)
            VALUES(?,?,?,?,?,?,?,'OPEN',?)
            """,run,batch,step.get("route_code"),node,step.get("execution_site"),equipment,snapshot,start);
        db.update("UPDATE portal.production_batch SET node_key=?,equipment=?,version=version+1,updated_at=clock_timestamp() WHERE id=?",
            node,Objects.toString(snapshot,""),batch);
        Production.recordNodeEvent(db,actor,batch);
        return run;
    }

    /** 先锁批次再锁执行记录，录入、结束及更正都使用同一顺序。 */
    private Map<String,Object> lockRun(Actor actor,UUID run,boolean revision) {
        var link=db.required("""
            SELECT b.id FROM portal.production_batch b JOIN portal.production_step_run r ON r.batch_id=b.id
            WHERE r.id=? AND b.entry_mode='STRUCTURED' AND b.data_origin='ONLINE' FOR UPDATE OF b
            """,run);
        db.required("SELECT id FROM portal.production_step_run WHERE id=? FOR UPDATE",run);
        var step=steps(actor,(UUID)link.get("id")).stream().filter(s->run.equals(s.get("run_id"))).findFirst().orElseThrow(ApiFault::hidden);
        if("OPEN".equals(step.get("state"))){
            if(!Boolean.TRUE.equals(step.get("writer")))throw ApiFault.denied();
        }else if(revision && "CLOSED".equals(step.get("state"))){
            if(!Boolean.TRUE.equals(step.get("corrector")))throw ApiFault.denied();
        }else throw ApiFault.conflict("工序已锁定，不能继续录入或重复结束");
        return step;
    }

    /** 同一张表的值整体提交。单次指标后续走修订，多次指标保留每次实测。 */
    UUID record(Actor actor,UUID run,UUID operation,Map<String,Object> body) {
        only(body,"runVersion","formId","measuredAt","values");
        var step=lockRun(actor,run,false);
        version(body,"runVersion",step.get("run_version"));
        var at=measured(body,step);
        var values=objects(body.get("values"),200);
        if(values.isEmpty())throw ApiFault.invalid("请至少填写一项实测值");
        var metrics=new HashMap<Object,Map<String,Object>>();
        for(var row:db.rows("""
            SELECT m.id,m.mode,m.unit,m.value_type FROM portal.production_metric m JOIN portal.production_form f ON f.id=m.form_id
            WHERE f.id=? AND f.node_key=? AND f.route_code=? AND NOT EXISTS (SELECT 1 FROM portal.production_test_point WHERE form_id=f.id)
            """,uuid(body.get("formId")),step.get("key"),step.get("route_code")))metrics.put(row.get("id"),row);
        UUID reading=null;
        for(var input:values){
            only(input,"metricId","value","pointId");
            UUID metricId=uuid(input.get("metricId"));
            var metric=metrics.remove(metricId);
            if(metric==null)throw ApiFault.invalid("指标重复或不属于本工序记录表");
            UUID point=nullableUuid(input.get("pointId"));
            String tag=null;
            if(point!=null){
                var mapping=db.one("SELECT tag FROM portal.production_equipment_point WHERE id=? AND equipment_id=? AND confirmed",
                    point,step.get("equipment_id"));
                if(mapping==null)throw ApiFault.invalid("请选用本批设备已核对的位号");
                tag=(String)mapping.get("tag");
            }
            long next=db.count("SELECT coalesce(max(occurrence),0)+1 FROM portal.production_reading WHERE run_id=? AND metric_id=? AND round_id IS NULL",run,metricId);
            if(next>1 && "ONCE".equals(metric.get("mode")))throw ApiFault.conflict("该指标已记录，请通过修改入口修订");
            reading=UUID.randomUUID();
            db.update("INSERT INTO portal.production_reading(id,run_id,metric_id,mode,occurrence) VALUES(?,?,?,?,?)",reading,run,metricId,metric.get("mode"),next);
            append(actor,reading,1,metric,input,at,point,tag,null);
        }
        db.update("UPDATE portal.production_step_run SET version=version+1 WHERE id=?",run);
        return values.size()==1 ? reading : operation;
    }

    /** 单次修订必须说明原因，保留原单位和位号快照。关闭后的工序不会因此重新开放。 */
    UUID revise(Actor actor,UUID reading,Map<String,Object> body) {
        only(body,"rev","reason","value","measuredAt");
        UUID run=(UUID)db.required("SELECT run_id FROM portal.production_reading WHERE id=? AND round_id IS NULL",reading).get("run_id");
        var step=lockRun(actor,run,true);
        var current=db.required("""
            SELECT r.current_rev,m.value_type,v.unit,v.point_id,v.point_tag
            FROM portal.production_reading r JOIN portal.production_metric m ON m.id=r.metric_id
            JOIN portal.production_reading_revision v ON v.reading_id=r.id AND v.rev=r.current_rev WHERE r.id=?
            """,reading);
        version(body,"rev",current.get("current_rev"));
        int next=(int)current.get("current_rev")+1;
        append(actor,reading,next,current,body,measured(body,step),(UUID)current.get("point_id"),(String)current.get("point_tag"),text(body,"reason",600));
        db.update("UPDATE portal.production_reading SET current_rev=? WHERE id=?",next,reading);
        db.update("UPDATE portal.production_step_run SET version=version+1 WHERE id=?",run);
        return reading;
    }

    static BigDecimal number(String raw){
        if(!raw.matches("-?[0-9]{1,16}(\\.[0-9]{1,8})?"))throw ApiFault.invalid("请填写数值，最多 16 位整数和 8 位小数");
        return new BigDecimal(raw);
    }

    void append(Actor actor,UUID reading,int revision,Map<String,Object> metric,Map<String,Object> input,
                        Timestamp at,UUID point,String tag,String reason){
        BigDecimal number=null;
        String value=null;
        if("NUMBER".equals(metric.get("value_type"))){
            String raw=Objects.toString(input.get("value"),"").trim();
            number=number(raw);
        }else value=text(input,"value",1500);
        db.update("""
            INSERT INTO portal.production_reading_revision(reading_id,rev,numeric_value,text_value,unit,point_id,point_tag,measured_at,recorded_by,reason)
            VALUES(?,?,?,?,?,?,?,?,?,?)
            """,reading,revision,number,value,metric.get("unit"),point,tag,at,actor.userId(),reason);
        if(number!=null)monitoring.evaluate(reading,revision);
    }

    /** 结束只锁定本次执行，下一工序仍需显式开始。 */
    UUID interruption(Actor actor,UUID run,Map<String,Object> body){
        only(body,"runVersion","at","reason","resume");
        var step=lockRun(actor,run,false);
        version(body,"runVersion",step.get("run_version"));
        var at=time(body,"at");
        boolean resume=Boolean.TRUE.equals(body.get("resume"));
        if(resume!=(step.get("paused_at")!=null))throw ApiFault.conflict("暂停状态已变化");
        if(at.toInstant().isAfter(Instant.now()) || at.toInstant().isBefore(Instant.parse((String)step.get("started_at"))) ||
                db.one("SELECT 1 FROM portal.production_pause WHERE run_id=? AND coalesce(resumed_at,paused_at)>?",run,at)!=null)
            throw ApiFault.invalid("请核对暂停和恢复时间顺序");
        if(resume)db.update("UPDATE portal.production_pause SET resumed_at=?,resumed_by=?,resume_recorded_at=now() WHERE run_id=? AND resumed_at IS NULL",at,actor.userId(),run);
        else db.update("INSERT INTO portal.production_pause(id,run_id,reason,paused_at,paused_by) VALUES(gen_random_uuid(),?,?,?,?)",run,text(body,"reason",500),at,actor.userId());
        db.update("UPDATE portal.production_step_run SET version=version+1 WHERE id=?",run);
        return run;
    }

    UUID finish(Actor actor,UUID run,Map<String,Object> body){
        only(body,"runVersion","endedAt");
        var step=lockRun(actor,run,false);
        version(body,"runVersion",step.get("run_version"));
        var end=time(body,"endedAt");
        if(step.get("paused_at")!=null || db.one("SELECT 1 FROM portal.production_pause WHERE run_id=? AND resumed_at>?",run,end)!=null)
            throw ApiFault.conflict("请先恢复工序，结束时间不能早于恢复时间");
        if(end.toInstant().isBefore(Instant.parse((String)step.get("started_at"))) ||
            db.one("""
                SELECT 1 FROM portal.production_current_reading WHERE run_id=? AND round_id IS NULL AND measured_at>?
                UNION ALL SELECT 1 FROM portal.production_test_request WHERE run_id=? AND sent_at>?
                """,run,end,run,end)!=null)
            throw ApiFault.invalid("结束时间不能早于开始、生产测量或送样时间");
        db.update("UPDATE portal.production_step_run SET state='CLOSED',ended_at=?,version=version+1 WHERE id=?",end,run);
        db.update("""
            UPDATE portal.production_batch SET version=version+1,updated_at=clock_timestamp()
            WHERE id=(SELECT batch_id FROM portal.production_step_run WHERE id=?)
            """,run);
        return run;
    }

    static void version(Map<String,Object> body,String field,Object expected){
        if(!Objects.equals(integer(body.get(field),0,1,Integer.MAX_VALUE),expected))
            throw ApiFault.conflict("记录已变化，请刷新并核对最新内容");
    }
    static Timestamp time(Map<String,Object> body,String field){
        try{return Timestamp.from(Instant.parse(text(body,field,40)));}
        catch(DateTimeParseException e){throw ApiFault.invalid("请填写有效的实际时间");}
    }
    private static Timestamp measured(Map<String,Object> body,Map<String,Object> step){
        var result=time(body,"measuredAt");
        if(result.toInstant().isBefore(Instant.parse((String)step.get("started_at"))) ||
            step.get("ended_at") instanceof String end && result.toInstant().isAfter(Instant.parse(end)))
            throw ApiFault.invalid("测量时间须在本工序开始和结束之间");
        return result;
    }
}
