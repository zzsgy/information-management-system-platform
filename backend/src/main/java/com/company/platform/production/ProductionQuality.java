package com.company.platform.production;

import com.company.platform.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Component;

import static com.company.platform.Inputs.*;
import static com.company.platform.production.ProductionRecords.time;
import static com.company.platform.production.ProductionRecords.version;

/** 请验点限定到本批工艺和工序。新送样增加请验序号，复检只增加该次送样的轮次。 */
@Component
class ProductionQuality {
    private final Sql db;
    private final ProductionRecords records;
    private final ProductionPapers papers;
    ProductionQuality(Sql db,ProductionRecords records,ProductionPapers papers){
        this.db=db; this.records=records; this.papers=papers;
    }

    /** 同一授权投影用于读写。全检取原生产车间的回填范围，分装代录权不扩展到全检。 */
    private List<Map<String,Object>> runs(Actor actor, UUID batch) {
        return db.rows("""
            SELECT s.id,s.node_key,s.state,s.started_at,s.ended_at,s.version,s.route_code,s.batch_id,
                (? AND (d.person_id=? OR (? AND EXISTS(
                    SELECT 1 FROM portal.production_recorder_scope sc WHERE sc.user_id=? AND sc.enabled
                    AND sc.workshop=s.execution_site AND sc.purpose='ENTRY')))) AS writer,
                (? AND EXISTS(SELECT 1 FROM portal.production_recorder_scope sc WHERE sc.user_id=? AND sc.enabled
                    AND sc.workshop=s.execution_site AND sc.purpose='CORRECT')) AS corrector
            FROM portal.production_step_run s JOIN portal.production_batch b ON b.id=s.batch_id
            JOIN portal.production_node n ON n.route_code=s.route_code AND n.key=s.node_key
            JOIN portal.production_duty d ON d.batch_id=b.id AND d.node_key=s.node_key
            WHERE b.id=? AND b.data_origin='ONLINE' AND b.entry_mode='STRUCTURED' AND NOT b.is_sample
            AND s.state<>'HISTORY' AND (n.stage='prod' OR n.key='qc')
            AND EXISTS(SELECT 1 FROM portal.production_form f JOIN portal.production_test_point p ON p.form_id=f.id
                       WHERE f.route_code=s.route_code AND f.node_key=s.node_key)
            ORDER BY n.seq
            """,actor.actions().contains(Production.SUBMIT),actor.userId(),actor.actions().contains(Production.CREATE),
            actor.userId(),actor.actions().contains(ProductionRecords.CORRECT),actor.userId(),batch);
    }

    /** 按请验单和轮次组织返回结果。原件仍通过原有单据权限下载。 */
    List<Map<String,Object>> view(Actor actor,UUID batch) {
        var allowed=runs(actor,batch).stream().filter(r->actor.systemAdministrator() || Boolean.TRUE.equals(r.get("writer")) || Boolean.TRUE.equals(r.get("corrector"))).toList();
        if(allowed.isEmpty())return List.of();
        var points=points(batch);
        return allowed.stream().map(run->{
            var group=Sql.view(run,"id,node_key,state,version,writer,corrector");
            group.put("points",points.get(run.get("node_key")));
            return group;
        }).toList();
    }

    /** 只组织本批记录，由办理端和领导追溯端各自按获授权工序取用。 */
    Map<Object,List<Map<String,Object>>> points(UUID batch) {
        var items=new HashMap<Object,List<Map<String,Object>>>();
        for(var m:db.rows("""
            SELECT m.id,m.form_id,m.name,m.unit,m.value_type FROM portal.production_metric m
            JOIN portal.production_form f ON f.id=m.form_id JOIN portal.production_batch b ON b.route_code=f.route_code
            WHERE b.id=? AND EXISTS(SELECT 1 FROM portal.production_test_point WHERE form_id=f.id) ORDER BY m.sort_order
            """,batch))items.computeIfAbsent(m.get("form_id"),k->new ArrayList<>()).add(Sql.view(m,"id,name,unit,value_type"));
        var values=new HashMap<Object,List<Map<String,Object>>>();
        for(var v:db.rows("""
            SELECT r.round_id,r.metric_id,r.rev,coalesce(r.numeric_value::text,r.text_value) AS value
            FROM portal.production_current_reading r JOIN portal.production_test_round t ON t.id=r.round_id WHERE t.batch_id=?
            """,batch))values.computeIfAbsent(v.get("round_id"),k->new ArrayList<>()).add(Sql.view(v,"metric_id,rev,value"));
        var changes=new HashMap<Object,List<Map<String,Object>>>();
        for(var c:db.rows("""
            SELECT coalesce(c.request_id,c.round_id) AS target,c.reason,c.changed_at,u.name AS operator,
                   c.old_fields::text AS previous,c.new_fields::text AS revised
            FROM portal.production_quality_change c JOIN iam.user_account u ON u.id=c.actor_id
            LEFT JOIN portal.production_test_request q ON q.id=c.request_id
            LEFT JOIN portal.production_test_round t ON t.id=c.round_id
            WHERE coalesce(q.batch_id,t.batch_id)=? ORDER BY c.changed_at DESC
            """,batch))changes.computeIfAbsent(c.get("target"),k->new ArrayList<>()).add(Sql.view(c,"reason,changed_at,operator,previous,revised"));
        var rounds=new HashMap<Object,List<Map<String,Object>>>();
        for(var r:db.rows("""
            SELECT t.*,u.name AS recorder FROM portal.production_test_round t JOIN iam.user_account u ON u.id=t.recorded_by
            WHERE t.batch_id=? ORDER BY t.round_no
            """,batch)){
            var item=Sql.view(r,"id,round_no,finished_at,report_no,conclusion,recorder,recorded_at,submission_id");
            item.put("values",values.getOrDefault(r.get("id"),List.of()));
            item.put("changes",changes.getOrDefault(r.get("id"),List.of()));
            rounds.computeIfAbsent(r.get("request_id"),k->new ArrayList<>()).add(item);
        }
        var requests=new HashMap<Object,List<Map<String,Object>>>();
        for(var q:db.rows("""
            SELECT q.*,u.name AS recorder FROM portal.production_test_request q JOIN iam.user_account u ON u.id=q.recorded_by
            WHERE q.batch_id=? ORDER BY q.seq
            """,batch)){
            var item=Sql.view(q,"id,seq,sent_at,sender_name,recorder,recorded_at");
            item.put("rounds",rounds.getOrDefault(q.get("id"),List.of()));
            item.put("changes",changes.getOrDefault(q.get("id"),List.of()));
            requests.computeIfAbsent(q.get("point_id"),k->new ArrayList<>()).add(item);
        }
        var points=new HashMap<Object,List<Map<String,Object>>>();
        for(var p:db.rows("""
            SELECT p.id,p.form_id,p.code,p.name,f.name AS form_name,f.node_key FROM portal.production_test_point p
            JOIN portal.production_form f ON f.id=p.form_id JOIN portal.production_batch b ON b.route_code=f.route_code
            WHERE b.id=? ORDER BY f.sort_order,p.code
            """,batch)){
            var point=Sql.view(p,"id,code,name,form_name");
            point.put("metrics",items.getOrDefault(p.get("form_id"),List.of()));
            point.put("requests",requests.getOrDefault(p.get("id"),List.of()));
            points.computeIfAbsent(p.get("node_key"),k->new ArrayList<>()).add(point);
        }
        return points;
    }

    /** 锁顺序与生产录入保持一致。已结束的生产工序可回填先前的送检，不得新增送样。 */
    private Map<String,Object> lock(Actor actor,UUID run,Map<String,Object> body,boolean correct) {
        UUID batch=(UUID)db.required("""
            SELECT b.id FROM portal.production_batch b JOIN portal.production_step_run s ON s.batch_id=b.id
            WHERE s.id=? FOR UPDATE OF b,s
            """,run).get("id");
        var context=runs(actor,batch).stream().filter(r->run.equals(r.get("id"))).findFirst().orElseThrow(ApiFault::hidden);
        if(!Boolean.TRUE.equals(context.get(correct?"corrector":"writer")))throw ApiFault.denied();
        version(body,"runVersion",context.get("version"));
        if("qc".equals(context.get("node_key")) && !"OPEN".equals(context.get("state")))
            throw ApiFault.conflict("已登记放行，成品全检记录已锁定");
        db.update("UPDATE portal.production_step_run SET version=version+1 WHERE id=?",run);
        return context;
    }

    /** 真实送检人取自纸单，录入人始终取当前会话。 */
    UUID request(Actor actor,UUID target,Map<String,Object> body,boolean correct) {
        if(correct)only(body,"runVersion","sentAt","senderName","reason");
        else only(body,"pointId","runVersion","sentAt","senderName");
        var prior=correct?db.required("SELECT run_id FROM portal.production_test_request WHERE id=?",target):null;
        UUID run=correct?(UUID)prior.get("run_id"):target;
        var ctx=lock(actor,run,body,correct);
        Timestamp at=time(body,"sentAt");
        String name=text(body,"senderName",100);
        if(at.toInstant().isBefore(Instant.parse((String)ctx.get("started_at"))) ||
            ctx.get("ended_at") instanceof String end && at.toInstant().isAfter(Instant.parse(end)))
            throw ApiFault.invalid("送样时间须在工序起止时间内");
        if(correct){
            var before=db.required("SELECT sender_name,sent_at FROM portal.production_test_request WHERE id=?",target);
            if(db.one("SELECT 1 FROM portal.production_test_round WHERE request_id=? AND finished_at<?",target,at)!=null)
                throw ApiFault.invalid("送样不能晚于已反馈的检验");
            change(actor,target,null,body,before,Sql.map("sender_name",name,"sent_at",at.toInstant().toString()));
            db.update("UPDATE portal.production_test_request SET sender_name=?,sent_at=? WHERE id=?",name,at,target);
            return target;
        }
        if(!"OPEN".equals(ctx.get("state")))throw ApiFault.conflict("工序已结束，不能增加请验");
        UUID point=uuid(body.get("pointId")), id=UUID.randomUUID();
        db.required("""
            SELECT p.id FROM portal.production_test_point p JOIN portal.production_form f ON f.id=p.form_id
            WHERE p.id=? AND f.node_key=? AND f.route_code=?
            """,point,ctx.get("node_key"),ctx.get("route_code"));
        db.update("""
            INSERT INTO portal.production_test_request(id,run_id,batch_id,point_id,seq,sent_at,sender_name,recorded_by)
            SELECT ?,?,?,?,count(*)+1,?,?,? FROM portal.production_test_request WHERE run_id=? AND point_id=?
            """,id,run,ctx.get("batch_id"),point,at,name,actor.userId(),run,point);
        return id;
    }

    /** 初检和复检分别留存，修订按原轮次追加读数版本。跨单据、跨表指标一律拒绝。 */
    UUID round(Actor actor,UUID target,Map<String,Object> body,boolean correct) {
        if(correct)only(body,"runVersion","reportNo","finishedAt","conclusion","values","reason");
        else only(body,"runVersion","reportNo","finishedAt","conclusion","values","uploadId");
        UUID request=correct?(UUID)db.required("SELECT request_id FROM portal.production_test_round WHERE id=?",target).get("request_id"):target;
        UUID run=(UUID)db.required("SELECT run_id FROM portal.production_test_request WHERE id=?",request).get("run_id");
        var ctx=lock(actor,run,body,correct);
        var q=db.required("""
            SELECT q.sent_at,p.form_id FROM portal.production_test_request q JOIN portal.production_test_point p ON p.id=q.point_id
            WHERE q.id=? AND q.run_id=?
            """,request,run);
        var at=time(body,"finishedAt");
        String report=text(body,"reportNo",120),result=text(body,"conclusion",500);
        UUID batch=(UUID)ctx.get("batch_id"),id=correct?target:UUID.randomUUID();
        var before=correct?db.required("SELECT round_no,report_no,finished_at,conclusion,submission_id FROM portal.production_test_round WHERE id=?",id):null;
        int number=correct?(int)before.get("round_no"):(int)db.count("SELECT count(*)+1 FROM portal.production_test_round WHERE request_id=?",request);
        if(at.toInstant().isBefore(Instant.parse((String)q.get("sent_at"))) || db.one("""
            SELECT 1 FROM portal.production_test_round WHERE request_id=?
            AND ((round_no<? AND finished_at>?) OR (round_no>? AND finished_at<?))
            """,request,number,at,number,at)!=null)throw ApiFault.invalid("完成时间须符合送检及复检顺序");
        boolean qc="qc".equals(ctx.get("node_key"));
        if(!correct){
            UUID submission=papers.save(actor,batch,(String)ctx.get("node_key"),qc?"成品全检报告":"中间请验反馈",
                report,result,"第"+number+"轮",nullableUuid(body.get("uploadId")));
            db.update("""
                INSERT INTO portal.production_test_round(id,request_id,batch_id,run_id,round_no,report_no,finished_at,conclusion,recorded_by,submission_id)
                VALUES(?,?,?,?,?,?,?,?,?,?)
                """,id,request,batch,run,number,report,at,result,actor.userId(),submission);
        }
        var metrics=new LinkedHashMap<UUID,Map<String,Object>>();
        for(var m:db.rows("""
            SELECT m.id,m.name,m.unit,m.mode,m.value_type,r.id AS reading,r.rev,coalesce(r.numeric_value::text,r.text_value) AS old_value
            FROM portal.production_metric m LEFT JOIN portal.production_current_reading r ON r.metric_id=m.id AND r.round_id=?
            WHERE m.form_id=? ORDER BY m.sort_order
            """,id,q.get("form_id")))metrics.put((UUID)m.get("id"),m);
        var values=new HashMap<UUID,Map<String,Object>>();
        for(var input:objects(body.getOrDefault("values",List.of()),100)){
            only(input,"metricId","value");
            var metric=uuid(input.get("metricId"));
            if(!metrics.containsKey(metric) || values.put(metric,input)!=null)throw ApiFault.invalid("检验项目重复或不属于本请验点");
        }
        String reason=correct?text(body,"reason",600):null;
        var oldValues=new LinkedHashMap<String,Object>();
        var newValues=new LinkedHashMap<String,Object>();
        for(var entry:metrics.entrySet()){
            var metric=entry.getValue();
            var input=values.get(entry.getKey());
            var reading=(UUID)metric.get("reading");
            String label=(String)metric.get("name");
            if(reading!=null)oldValues.put(label,metric.get("old_value"));
            if(input==null && reading==null)continue;
            if(input==null)input=Sql.map("value",metric.get("old_value"));
            String value=Objects.toString(input.get("value"),"").trim();
            newValues.put(label,value);
            if(reading!=null && value.equals(metric.get("old_value")) && at.toInstant().equals(Instant.parse((String)before.get("finished_at"))))continue;
            if(reading==null){
                reading=UUID.randomUUID();
                db.update("INSERT INTO portal.production_reading(id,run_id,metric_id,mode,round_id,occurrence) VALUES(?,?,?,?,?,1)",
                    reading,run,entry.getKey(),metric.get("mode"),id);
            }
            int rev=metric.get("rev")==null?1:(int)metric.get("rev")+1;
            records.append(actor,reading,rev,metric,input,at,null,null,reason);
            if(rev>1)db.update("UPDATE portal.production_reading SET current_rev=? WHERE id=?",rev,reading);
        }
        if(correct){
            var original=Sql.view(before,"report_no,finished_at,conclusion");
            original.put("values",oldValues);
            change(actor,null,id,body,original,Sql.map("reportNo",report,"finishedAt",at.toInstant().toString(),"conclusion",result,"values",newValues));
            db.update("UPDATE portal.production_test_round SET report_no=?,finished_at=?,conclusion=? WHERE id=?",report,at,result,id);
            db.update("UPDATE portal.production_submission SET document_no=?,result=? WHERE id=? AND batch_id=?",report,result,before.get("submission_id"),batch);
        }
        // 新全检报告或更正需由全检岗位重新确认，不能沿用上一次的放行依据。
        if(qc)db.update("""
            UPDATE portal.production_batch SET qc_result=NULL,qc_document_no=NULL,qc_submission_id=NULL,version=version+1,
              updated_at=clock_timestamp() WHERE id=? AND qc_submission_id IS NOT NULL
            """,batch);
        return id;
    }

    private void change(Actor actor,UUID request,UUID round,Map<String,Object> body,Map<String,Object> oldFields,Map<String,Object> newFields) {
        db.update("""
            INSERT INTO portal.production_quality_change(id,request_id,round_id,old_fields,new_fields,reason,actor_id)
            VALUES(?,?,?,?::jsonb,?::jsonb,?,?)
            """,UUID.randomUUID(),request,round,Crypto.json(oldFields),Crypto.json(newFields),text(body,"reason",600),actor.userId());
    }
}
