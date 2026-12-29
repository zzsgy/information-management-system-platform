package com.company.platform.production;

import com.company.platform.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.*;
import org.springframework.stereotype.Component;

import static com.company.platform.Inputs.*;

/** 只办理在线产品的生产段。上游沿用原领料签字，后续分装及检验不在这里推进。 */
@Component
class ProductionRecords {
    static final String CORRECT="PLATFORM.PRODUCTION_CORRECT";
    /** 现场日期时间按上海当地时钟解释，允许精确到分钟或秒，拒绝自动归整不存在的日期。 */
    private static final DateTimeFormatter LOCAL_TIME=DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm[:ss]").withResolverStyle(ResolverStyle.STRICT);
    private static final ZoneId SITE_ZONE=ZoneId.of("Asia/Shanghai");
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
                round(extract(epoch FROM (r.ended_at-r.started_at))/60,2) AS elapsed_minutes,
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
        var forms=recordForms(batch,false);
        var operations=operations((String)steps.getFirst().get("route_code"));
        var items=new ArrayList<Map<String,Object>>();
        for(var step:steps){
            boolean writer=Boolean.TRUE.equals(step.get("writer")), corrector=Boolean.TRUE.equals(step.get("corrector"));
            var item=Sql.view(step,"key,name,step_code,display_no,execution_site,state,ready,writer,corrector");
            if(readOnly || writer || corrector){
                item.putAll(Sql.view(step,"run_id,run_version,started_at,ended_at,elapsed_minutes,paused_at,equipment_snapshot,parameters"));
                item.put("operations",operations.getOrDefault(step.get("key"),List.of()));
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

    /** 纯说明步骤也要显示，不能从已有记录项反推步骤清单。 */
    Map<Object,List<Map<String,Object>>> operations(String route) {
        var operations=new HashMap<Object,List<Map<String,Object>>>();
        for(var row:db.rows("""
            SELECT node_key,code,name,note FROM portal.production_operation WHERE route_code=? ORDER BY sort_order
            """,route))
            operations.computeIfAbsent(row.get("node_key"),k->new ArrayList<>()).add(Sql.view(row,"code,name,note"));
        return operations;
    }

    /** 表、指标、读数和修订按各自主键归组。请验单独办理，趋势入口仅供领导追溯。 */
    Map<Object,List<Map<String,Object>>> recordForms(UUID batch,boolean forTrace) {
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
            SELECT m.id,m.form_id,m.name,m.value_type,m.unit,m.mode,coalesce(o.code,'') AS operation_code,
                   m.process_target::text,m.process_low::text,m.process_high::text,
                   m.required,coalesce(m.input_type,m.value_type) AS input_type,m.project,m.duration_start_id,m.duration_end_id,m.trend_enabled
            FROM portal.production_metric m
            JOIN portal.production_form f ON f.id=m.form_id JOIN portal.production_batch b ON b.route_code=f.route_code
            LEFT JOIN portal.production_operation o ON o.id=m.operation_id
            WHERE b.id=? ORDER BY m.sort_order
            """,batch)){
            var metric=Sql.view(row,"id,name,value_type,unit,mode,operation_code,required,input_type,project,duration_start_id,duration_end_id");
            ProductionTemplates.readProcessStandard(row,metric);
            if(forTrace)metric.put("trendEnabled",row.get("trend_enabled"));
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

    /** 已核对归属、次数、类型和设备位号的本次实测数据。 */
    private record Measurement(Map<String,Object> metric,Object value,UUID point,String tag) {}

    /** 按表单或按详细步骤分次填报，两种范围互斥。整次提交和自动时长共用一个工序版本。 */
    UUID record(Actor actor,UUID run,UUID operation,Map<String,Object> body) {
        only(body,"runVersion","formId","operationCode","measuredAt","values");
        var step=lockRun(actor,run,false);
        version(body,"runVersion",step.get("run_version"));
        var at=measured(body,step);
        boolean byOperation=body.containsKey("operationCode");
        if(byOperation==body.containsKey("formId"))throw ApiFault.invalid("请选择一张记录表或一个操作步骤");
        String code=byOperation?text(body,"operationCode",64):null;
        UUID form=byOperation?null:uuid(body.get("formId"));
        // 每道工序最多 50 张表，每表最多 200 项。一个操作可以同时跨越多张普通表。
        var values=objects(body.get("values"),byOperation?50*200:200);
        if(values.isEmpty())throw ApiFault.invalid("请至少填写一项实测值");
        var metrics=new HashMap<Object,Map<String,Object>>();
        for(var row:db.rows("""
            SELECT m.id,m.mode,m.unit,m.value_type,m.input_type,
                   (SELECT coalesce(max(r.occurrence),0)+1 FROM portal.production_reading r
                    WHERE r.run_id=? AND r.metric_id=m.id AND r.round_id IS NULL) AS next_occurrence
            FROM portal.production_metric m JOIN portal.production_form f ON f.id=m.form_id
            LEFT JOIN portal.production_operation o ON o.id=m.operation_id
            WHERE f.node_key=? AND f.route_code=? AND (f.id=? OR o.code=?)
              AND NOT EXISTS (SELECT 1 FROM portal.production_test_point WHERE form_id=f.id)
            """,run,step.get("key"),step.get("route_code"),form,code))metrics.put(row.get("id"),row);
        var pending=new ArrayList<Measurement>();
        var times=new HashMap<UUID,Instant>();
        for(var input:values){
            only(input,"metricId","value","pointId");
            UUID metricId=uuid(input.get("metricId"));
            var metric=metrics.remove(metricId);
            if(metric==null)throw ApiFault.invalid("指标重复或不属于本次填报的记录表或步骤");
            var value=enteredValue(metric,input,step,times);
            if((int)metric.get("next_occurrence")>1 && "ONCE".equals(metric.get("mode")))throw ApiFault.conflict("该指标已记录，请通过修改入口修订");
            UUID point=nullableUuid(input.get("pointId"));
            String tag=null;
            if(point!=null){
                var mapping=db.one("SELECT tag FROM portal.production_equipment_point WHERE id=? AND equipment_id=? AND confirmed",
                    point,step.get("equipment_id"));
                if(mapping==null)throw ApiFault.invalid("请选用本批设备已核对的位号");
                tag=(String)mapping.get("tag");
            }
            pending.add(new Measurement(metric,value,point,tag));
        }
        var durations=durations(step,times);
        UUID reading=null;
        for(var item:pending){
            var metric=item.metric();
            reading=UUID.randomUUID();
            db.update("INSERT INTO portal.production_reading(id,run_id,metric_id,mode,occurrence) VALUES(?,?,?,?,?)",
                reading,run,metric.get("id"),metric.get("mode"),metric.get("next_occurrence"));
            writeRevision(actor,reading,1,metric,item.value(),at,item.point(),item.tag(),null);
        }
        saveDurations(actor,run,durations);
        db.update("UPDATE portal.production_step_run SET version=version+1 WHERE id=?",run);
        return values.size()==1 ? reading : operation;
    }

    /** 单次修订必须说明原因，保留原单位和位号快照。关闭后的工序不会因此重新开放。 */
    UUID revise(Actor actor,UUID reading,Map<String,Object> body) {
        only(body,"rev","reason","value","measuredAt");
        UUID run=(UUID)db.required("SELECT run_id FROM portal.production_reading WHERE id=? AND round_id IS NULL",reading).get("run_id");
        var step=lockRun(actor,run,true);
        var current=db.required("""
            SELECT r.current_rev,m.id,m.value_type,m.input_type,v.unit,v.point_id,v.point_tag
            FROM portal.production_reading r JOIN portal.production_metric m ON m.id=r.metric_id
            JOIN portal.production_reading_revision v ON v.reading_id=r.id AND v.rev=r.current_rev WHERE r.id=?
            """,reading);
        version(body,"rev",current.get("current_rev"));
        int next=(int)current.get("current_rev")+1;
        var times=new HashMap<UUID,Instant>();
        var value=enteredValue(current,body,step,times);
        var durations=durations(step,times);
        writeRevision(actor,reading,next,current,value,measured(body,step),(UUID)current.get("point_id"),(String)current.get("point_tag"),text(body,"reason",600));
        db.update("UPDATE portal.production_reading SET current_rev=? WHERE id=?",next,reading);
        saveDurations(actor,run,durations);
        db.update("UPDATE portal.production_step_run SET version=version+1 WHERE id=?",run);
        return reading;
    }

    static BigDecimal number(String raw){
        if(!raw.matches("-?[0-9]{1,16}(\\.[0-9]{1,8})?"))throw ApiFault.invalid("请填写数值，最多 16 位整数和 8 位小数");
        return new BigDecimal(raw);
    }

    /** 生产和请验沿用相同的数字精度与文本长度。 */
    private static Object inputValue(Map<String,Object> metric,Map<String,Object> input){
        return "NUMBER".equals(metric.get("value_type"))?number(Objects.toString(input.get("value"),"").trim()):text(input,"value",1500);
    }

    /** 请验流程继续按原检验表录入，不参与生产操作时长计算。 */
    void append(Actor actor,UUID reading,int revision,Map<String,Object> metric,Map<String,Object> input,
                Timestamp at,UUID point,String tag,String reason){
        writeRevision(actor,reading,revision,metric,inputValue(metric,input),at,point,tag,reason);
    }

    /** 计算值与实测值共用读数版本、实测时间和监控规则。 */
    private void writeRevision(Actor actor,UUID reading,int revision,Map<String,Object> metric,Object value,
                               Timestamp at,UUID point,String tag,String reason){
        BigDecimal number=value instanceof BigDecimal n?n:null;
        db.update("""
            INSERT INTO portal.production_reading_revision(reading_id,rev,numeric_value,text_value,unit,point_id,point_tag,measured_at,recorded_by,reason)
            VALUES(?,?,?,?,?,?,?,?,?,?)
            """,reading,revision,number,number==null?value:null,metric.get("unit"),point,tag,at,actor.userId(),reason);
        if(number!=null)monitoring.evaluate(reading,revision);
    }

    /** 生产表的时间文本是操作实际发生时间，区别于记录表头的测量时间。 */
    private static Object enteredValue(Map<String,Object> metric,Map<String,Object> input,Map<String,Object> step,Map<UUID,Instant> times){
        if("DURATION".equals(metric.get("input_type")))throw ApiFault.invalid("时长由系统计算，请填写或修订对应的起止时间");
        var value=inputValue(metric,input);
        if("DATETIME".equals(metric.get("input_type"))){
            Instant at=operationTime((String)value);
            if(at.isBefore(Instant.parse((String)step.get("started_at"))) ||
                step.get("ended_at") instanceof String end && at.isAfter(Instant.parse(end)))
                throw ApiFault.invalid("操作时间须在本工序开始和结束之间");
            times.put((UUID)metric.get("id"),at);
        }
        return value;
    }

    /** 线上填报与纸单补录都用工厂当地时钟，计算时换算到同一时间轴。 */
    static Instant operationTime(String value){
        try{
            return LocalDateTime.parse(value,LOCAL_TIME).atZone(SITE_ZONE).toInstant();
        }catch(DateTimeParseException e){
            throw ApiFault.invalid("请按年-月-日T时:分或年-月-日T时:分:秒填写有效的本地日期时间");
        }
    }

    /** 操作时长按秒换算为分钟，跨天计算与纸单预检共用同一精度。 */
    static BigDecimal durationMinutes(Instant start,Instant end,String name){
        if(end.isBefore(start))throw ApiFault.invalid("「"+name+"」的终止时间不能早于起始时间");
        long seconds=Duration.between(start,end).getSeconds();
        return BigDecimal.valueOf(seconds).divide(BigDecimal.valueOf(60),2,RoundingMode.HALF_UP).stripTrailingZeros();
    }

    /** 本次涉及的时长指标及计算结果。读数的测量时刻取对应操作的终止时刻。 */
    private record CalculatedDuration(Map<String,Object> metric,BigDecimal minutes,Timestamp endedAt) {}

    /** 用本次提交覆盖本次执行内的已存起止值。分次提交时可先填任一端，两端齐全才产生数值。 */
    private List<CalculatedDuration> durations(Map<String,Object> step,Map<UUID,Instant> times){
        if(times.isEmpty())return List.of();
        var results=new ArrayList<CalculatedDuration>();
        for(var metric:db.rows("""
            SELECT m.id,m.name,m.unit,m.duration_start_id,m.duration_end_id,a.text_value AS start_value,b.text_value AS end_value,
                   d.id AS reading_id,d.rev
            FROM portal.production_step_run s
            JOIN portal.production_form f ON f.route_code=s.route_code AND f.node_key=s.node_key
            JOIN portal.production_metric m ON m.form_id=f.id
            LEFT JOIN portal.production_current_reading a ON a.run_id=s.id AND a.metric_id=m.duration_start_id AND a.round_id IS NULL
            LEFT JOIN portal.production_current_reading b ON b.run_id=s.id AND b.metric_id=m.duration_end_id AND b.round_id IS NULL
            LEFT JOIN portal.production_current_reading d ON d.run_id=s.id AND d.metric_id=m.id AND d.round_id IS NULL
            WHERE s.id=? AND m.input_type='DURATION' AND NOT EXISTS (SELECT 1 FROM portal.production_test_point WHERE form_id=f.id)
            """,step.get("run_id"))){
            Instant start=times.get(metric.get("duration_start_id")),end=times.get(metric.get("duration_end_id"));
            if(start==null && end==null)continue;
            if(start==null && metric.get("start_value") instanceof String value)start=operationTime(value);
            if(end==null && metric.get("end_value") instanceof String value)end=operationTime(value);
            if(start==null || end==null)continue;
            var minutes=durationMinutes(start,end,(String)metric.get("name"));
            results.add(new CalculatedDuration(metric,minutes,Timestamp.from(end)));
        }
        return results;
    }

    /** 同一时长始终只占一条单次读数，起止值修订后追加新版本，不改变原始版本及经办人。 */
    private void saveDurations(Actor actor,UUID run,List<CalculatedDuration> durations){
        for(var duration:durations){
            var metric=duration.metric();
            UUID reading=(UUID)metric.get("reading_id");
            int rev=1;
            if(reading==null){
                reading=UUID.randomUUID();
                db.update("INSERT INTO portal.production_reading(id,run_id,metric_id,mode,occurrence) VALUES(?,?,?,'ONCE',1)",
                    reading,run,metric.get("id"));
            }else rev=(int)metric.get("rev")+1;
            writeRevision(actor,reading,rev,metric,duration.minutes(),duration.endedAt(),null,null,rev==1?null:"根据起止时间修订自动重算");
            if(rev>1)db.update("UPDATE portal.production_reading SET current_rev=? WHERE id=?",rev,reading);
        }
    }

    /** 按本次执行核对普通表，多次记录至少有一次即满足必填。可选时长若只填一端也不能结束。 */
    private void requireCompletedReadings(UUID run,Instant end){
        var fields=db.rows("""
            SELECT m.name,m.input_type,m.required,m.duration_start_id,m.duration_end_id,v.metric_id,v.text_value
            FROM portal.production_step_run s
            JOIN portal.production_form f ON f.route_code=s.route_code AND f.node_key=s.node_key
            JOIN portal.production_metric m ON m.form_id=f.id
            LEFT JOIN portal.production_current_reading v ON v.run_id=s.id AND v.metric_id=m.id AND v.round_id IS NULL
            WHERE s.id=? AND (m.required OR m.input_type IN ('DATETIME','DURATION'))
              AND NOT EXISTS (SELECT 1 FROM portal.production_test_point WHERE form_id=f.id)
            ORDER BY f.sort_order,m.sort_order
            """,run);
        var present=new HashSet<Object>();
        for(var field:fields){
            if(field.get("metric_id")==null){
                if(Boolean.TRUE.equals(field.get("required")))throw ApiFault.invalid("请先完成必填记录项「"+field.get("name")+"」");
                continue;
            }
            present.add(field.get("metric_id"));
            if("DATETIME".equals(field.get("input_type")) && operationTime((String)field.get("text_value")).isAfter(end))
                throw ApiFault.invalid("工序结束时间不能早于「"+field.get("name")+"」");
        }
        for(var field:fields){
            if("DURATION".equals(field.get("input_type")) &&
                present.contains(field.get("duration_start_id"))!=present.contains(field.get("duration_end_id")))
                throw ApiFault.invalid("请补齐「"+field.get("name")+"」的起止时间");
        }
    }

    /** 暂停和恢复沿用工序原有计时，不改变操作起止值。 */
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

    /** 结束只锁定本次执行，下一工序仍需显式开始。 */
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
        requireCompletedReadings(run,end.toInstant());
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
