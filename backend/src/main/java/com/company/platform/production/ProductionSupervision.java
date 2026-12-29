package com.company.platform.production;

import com.company.platform.*;
import java.util.*;
import java.time.*;
import java.sql.Timestamp;
import org.springframework.stereotype.Component;
import static com.company.platform.Inputs.*;
import static com.company.platform.production.ProductionMonitoring.*;

/** 经营总览和人工转交。预警、业务事项和接收人的操作权限分别校验。 */
@Component
class ProductionSupervision {
    private final Sql db;
    private final com.company.platform.storage.StorageBoundaries protection;
    private final ProductionMonitoring monitoring;
    ProductionSupervision(Sql db,ProductionMonitoring monitoring,com.company.platform.storage.StorageBoundaries protection){
        this.db=db;this.monitoring=monitoring;this.protection=protection;
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=60000)
    public void overdue(){
        db.update("""
            WITH late AS (
                UPDATE portal.production_follow SET reminded_at=now()
                WHERE state='OPEN' AND deadline<now() AND reminded_at IS NULL RETURNING id,leader_id
            ), recipients AS (
                SELECT id,leader_id FROM late UNION
                SELECT f.id,m.user_id FROM late f JOIN portal.production_follow_member m ON m.follow_id=f.id
                WHERE m.duty<>'CC' AND NOT m.submitted
            )
            INSERT INTO portal.production_follow_notice(id,follow_id,user_id,content)
            SELECT gen_random_uuid(),id,leader_id,'生产事项跟进 · 已超过反馈期限' FROM recipients
            """);
    }

    private static final String CURRENT="""
        FROM portal.production_batch b
        JOIN portal.production_route route ON route.code=b.route_code
        JOIN portal.production_node n ON n.route_code=b.route_code AND n.key=b.node_key
        LEFT JOIN portal.production_step_run s ON s.batch_id=b.id AND s.node_key=n.key
        JOIN portal.production_leader_workshops(?) sc ON sc.workshop=coalesce(s.execution_site,
            CASE WHEN n.stage='pack' THEN 'B15' WHEN n.stage='prod' THEN n.execution_site ELSE route.workshop END)
        """;

    /** 领导按实际执行车间跟踪总批号。跨车间分装时，只向有原车间权限的人返回备料和交接时点。 */
    Map<String,Object> board(Actor actor) {
        monitoring.requireLeader(actor);
        var rows=db.rows("""
            SELECT b.id,b.product_id,b.product_name,b.batch_no,b.route_code,b.recipe_version,b.batch_quantity::text,b.batch_unit,
                route.workshop,b.node_key,sc.workshop AS site,n.name AS node_name,
                CASE WHEN jobs.handover_count IS NOT NULL THEN b.picking_state END AS picking_state,
                jobs.dispatched AS dispatched_at,jobs.received_at,jobs.ready_at,
                jobs.last_handover_at,jobs.handover_count,jobs.checked AS checked_at,
                n.stage,n.seq,(SELECT count(*) FROM portal.production_node x WHERE x.route_code=n.route_code AND x.seq<=n.seq) AS position,
                (SELECT count(*) FROM portal.production_node x WHERE x.route_code=n.route_code) AS steps,
                coalesce(s.equipment_snapshot,b.equipment) AS equipment,u.name AS owner,
                coalesce(s.started_at,case n.key when 'prepare' then jobs.dispatched when 'pick' then jobs.handover end,e.entered,b.created_at) AS started_at,
                coalesce(jobs.dispatched,b.created_at) AS created_at,b.updated_at,coalesce(s.ended_at,case when n.key='pick' then jobs.checked end) AS ended_at,
                t.work_minutes,t.wait_minutes,pp.start_on,pp.finish_on,pp.stock_on,
                (SELECT min(started_at) FROM portal.production_step_run r JOIN portal.production_node x
                 ON x.route_code=r.route_code AND x.key=r.node_key WHERE r.batch_id=b.id AND x.stage='prod') AS first_start,
                coalesce(p.paused,0) AS paused_seconds,p.stopped,
                stale.name AS stale_name,stale.measured_at,stale.stale_minutes
            """+CURRENT+"""
            LEFT JOIN LATERAL (
                SELECT min(occurred_at) FILTER(WHERE kind='DISPATCH') AS dispatched,
                    min(occurred_at) FILTER(WHERE kind='RECEIVE') AS received_at,
                    min(occurred_at) FILTER(WHERE kind='READY') AS ready_at,
                    min(occurred_at) FILTER(WHERE kind='HANDOVER') AS handover,
                    max(occurred_at) FILTER(WHERE kind='HANDOVER') AS last_handover_at,
                    count(*) FILTER(WHERE kind='HANDOVER') AS handover_count,
                    max(occurred_at) FILTER(WHERE kind='CHECK') AS checked
                FROM portal.production_job_event WHERE batch_id=b.id
            ) jobs ON route.workshop IN (SELECT workshop FROM portal.production_leader_workshops(?))
            LEFT JOIN portal.production_duty d ON d.batch_id=b.id AND d.node_key=b.node_key
            LEFT JOIN iam.user_account u ON u.id=d.person_id
            LEFT JOIN portal.production_time_limit t ON t.route_code=n.route_code AND t.node_key=n.key
            LEFT JOIN LATERAL (SELECT * FROM portal.production_plan_revision WHERE batch_id=b.id ORDER BY recorded_at DESC LIMIT 1) pp ON true
            LEFT JOIN LATERAL (SELECT max(changed_at) AS entered FROM portal.production_node_event WHERE batch_id=b.id AND node_key=b.node_key) e ON true
            LEFT JOIN LATERAL (SELECT sum(extract(epoch FROM coalesce(resumed_at,now())-paused_at))::bigint AS paused,
                                bool_or(resumed_at IS NULL) AS stopped FROM portal.production_pause WHERE run_id=s.id) p ON true
            LEFT JOIN LATERAL (
                SELECT m.name,max(v.measured_at) AS measured_at,l.stale_minutes
                FROM portal.production_metric m JOIN portal.production_form f ON f.id=m.form_id
                JOIN portal.production_rule l ON l.metric_id=m.id AND l.enabled AND l.valid_until IS NULL AND l.point_id IS NULL
                LEFT JOIN portal.production_current_reading v ON v.metric_id=m.id AND v.run_id=s.id AND v.round_id IS NULL
                WHERE s.state='OPEN' AND NOT coalesce(p.stopped,false) AND m.mode='MULTI' AND l.stale_minutes IS NOT NULL
                    AND f.route_code=n.route_code AND f.node_key=n.key
                GROUP BY m.id,l.stale_minutes
                HAVING coalesce(max(v.measured_at),s.started_at)+make_interval(mins=>l.stale_minutes)<now()
                ORDER BY max(v.measured_at) NULLS FIRST LIMIT 1
            ) stale ON true
            WHERE NOT b.is_sample AND b.data_origin='ONLINE' AND (n.stage<>'stored' OR
                (coalesce(s.started_at,e.entered,b.updated_at) AT TIME ZONE 'Asia/Shanghai')::date=(now() AT TIME ZONE 'Asia/Shanghai')::date)
            ORDER BY b.updated_at DESC
            """,actor.userId(),actor.userId()).stream().map(row->Sql.view(row,
                "id,product_id,product_name,batch_no,route_code,recipe_version,batch_quantity,batch_unit,node_key,workshop,site,node_name,"+
                "picking_state,dispatched_at,received_at,ready_at,last_handover_at,handover_count,checked_at,"+
                "stage,position,steps,equipment,owner,started_at,created_at,updated_at,ended_at,work_minutes,wait_minutes,"+
                "start_on,finish_on,stock_on,first_start,paused_seconds,stopped,stale_name,measured_at,stale_minutes")).toList();
        var follows=db.rows("""
            SELECT f.id,f.state,f.advice,f.deadline,u.name AS owner,f.leader_id=? AS mine,count(*) AS total
            FROM portal.production_follow f JOIN portal.production_follow_member m ON m.follow_id=f.id AND m.duty='OWNER'
            JOIN iam.user_account u ON u.id=m.user_id JOIN portal.production_follow_alert fa ON fa.follow_id=f.id
            JOIN portal.production_alert a ON a.id=fa.alert_id JOIN portal.production_reading r ON r.id=a.reading_id
            JOIN portal.production_step_run s ON s.id=r.run_id WHERE f.state<>'DONE'
            GROUP BY f.id,u.name HAVING bool_and(s.execution_site IN (SELECT workshop FROM portal.production_leader_workshops(?)))
            ORDER BY f.deadline NULLS LAST,f.created_at DESC
            """,actor.userId(),actor.userId()).stream().map(r->Sql.view(r,"id,state,advice,deadline,owner,mine,total")).toList();
        var shops=db.rows("""
            SELECT s.workshop,u.name,o.person_id FROM portal.production_leader_workshops(?) s
            LEFT JOIN portal.production_site_owner o USING(workshop) LEFT JOIN iam.user_account u ON u.id=o.person_id ORDER BY s.workshop
            """,actor.userId()).stream().map(r->Sql.view(r,"workshop,name,person_id")).toList();
        return Sql.map("rows",rows,"alerts",monitoring.alerts(actor,false),"follows",follows,"shops",shops);
    }

    UUID setOwner(Actor actor,Map<String,Object> body){
        only(body,"shop","person");
        monitoring.requireLeader(actor);
        var shop=text(body,"shop",10);
        var person=uuid(body.get("person"));
        db.required("SELECT workshop FROM portal.production_leader_workshops(?) WHERE workshop=?",actor.userId(),shop);
        db.required(PEOPLE+" AND id=?",person);
        db.update("""
            INSERT INTO portal.production_site_owner(workshop,person_id,changed_by) VALUES(?,?,?)
            ON CONFLICT(workshop) DO UPDATE SET person_id=excluded.person_id,changed_by=excluded.changed_by,changed_at=now()
            """,shop,person,actor.userId());
        return person;
    }

    Map<String,Object> timing(Actor actor,UUID id){
        monitoring.requireLeader(actor);
        var row=db.required("SELECT n.route_code,n.key,sc.workshop "+CURRENT+" WHERE b.id=? AND NOT b.is_sample AND b.data_origin='ONLINE'",actor.userId(),id);
        var stats=db.required("""
            SELECT count(*) AS batches,min(seconds) AS shortest,max(seconds) AS longest,round(avg(seconds)) AS average FROM (
                SELECT extract(epoch FROM s.ended_at-s.started_at)::bigint AS seconds
                FROM portal.production_step_run s JOIN portal.production_batch b ON b.id=s.batch_id
                WHERE s.route_code=? AND s.node_key=? AND s.execution_site=? AND s.state='CLOSED'
                    AND s.batch_id<>? AND NOT b.is_sample AND b.data_origin='ONLINE' AND s.ended_at>s.started_at
            ) past
            """,row.get("route_code"),row.get("key"),row.get("workshop"),id);
        var plans=db.rows("""
            SELECT start_on,finish_on,stock_on,recorded_at,u.name FROM portal.production_plan_revision p
            JOIN iam.user_account u ON u.id=p.author WHERE batch_id=? ORDER BY recorded_at DESC
            """,id).stream().map(r->Sql.view(r,"start_on,finish_on,stock_on,recorded_at,name")).toList();
        return Sql.map("stats",stats,"plans",plans);
    }

    UUID schedule(Actor actor,UUID batch,Map<String,Object> body) {
        monitoring.requireLeader(actor);
        var node=db.required("SELECT n.key,n.route_code,n.stage "+CURRENT+" WHERE b.id=? AND NOT b.is_sample AND b.data_origin='ONLINE' FOR UPDATE OF b",actor.userId(),batch);
        if("stored".equals(node.get("stage")))throw ApiFault.conflict("已入库批次不能调整计划");
        if(!Objects.equals(node.get("key"),body.get("nodeKey")))throw ApiFault.conflict("工序已更新，请重新选择");
        if(body.containsKey("workMinutes")){
            only(body,"nodeKey","workMinutes","waitMinutes");
            db.update("""
                INSERT INTO portal.production_time_limit(route_code,node_key,work_minutes,wait_minutes,author)
                VALUES(?,?,?,?,?) ON CONFLICT(route_code,node_key) DO UPDATE SET work_minutes=excluded.work_minutes,
                wait_minutes=excluded.wait_minutes,author=excluded.author,changed_at=now()
                """,node.get("route_code"),node.get("key"),minutes(body,"workMinutes"),minutes(body,"waitMinutes"),actor.userId());
        }else{
            only(body,"nodeKey","startOn","finishOn","stockOn");
            LocalDate[] dates=new LocalDate[3];
            LocalDate previous=null;
            int index=0;
            for(String key:List.of("startOn","finishOn","stockOn")){
                if(body.get(key)!=null){
                    try{dates[index]=LocalDate.parse(text(body,key,10));}
                    catch(DateTimeException e){throw ApiFault.invalid("计划日期无效");}
                    if(previous!=null && dates[index].isBefore(previous))throw ApiFault.invalid("请核对计划日期顺序");
                    previous=dates[index];
                }
                index++;
            }
            db.update("INSERT INTO portal.production_plan_revision(id,batch_id,start_on,finish_on,stock_on,author) VALUES(gen_random_uuid(),?,?,?,?,?)",
                batch,dates[0],dates[1],dates[2],actor.userId());
        }
        return batch;
    }
    private Integer minutes(Map<String,Object> body,String key){
        return body.get(key)==null?null:integer(body.get(key),0,1,Integer.MAX_VALUE);
    }

    private static final String PEOPLE="""
        SELECT id,name,employee_no FROM iam.user_account WHERE status='ACTIVE'
          AND iam.action_enabled(id,'PLATFORM.PRODUCTION_VIEW') AND NOT iam.system_administrator(id)
        """;
    List<Map<String,Object>> people(Actor actor) {
        monitoring.requireLeader(actor);
        if(!actor.actions().contains(RULE))actor.require(HANDLE);
        return db.rows(PEOPLE+" AND id<>? ORDER BY name,employee_no",actor.userId()).stream().map(r->Sql.view(r,"id,name,employee_no")).toList();
    }
    private List<UUID> ids(Object raw) {
        if(!(raw instanceof List<?> list))throw ApiFault.invalid("请选择有效的名单或事项");
        return list.stream().map(Inputs::uuid).distinct().toList();
    }
    private UUID event(UUID id,Actor actor,String action,String content) {
        UUID eventId=UUID.randomUUID();
        db.update("INSERT INTO portal.production_follow_event VALUES(?,?,?,?,?,clock_timestamp())",eventId,id,actor.userId(),action,content);
        return eventId;
    }
    private void notify(UUID id,UUID user,String content) {
        db.update("INSERT INTO portal.production_follow_notice(id,follow_id,user_id,content) VALUES(gen_random_uuid(),?,?,?)",id,user,content);
    }
    private void member(UUID id,UUID user,String duty) {
        if(db.one(PEOPLE+" AND id=?",user)==null)throw ApiFault.invalid("请选择有生产查看权限的在岗人员");
        if(db.update("INSERT INTO portal.production_follow_member(follow_id,user_id,duty) VALUES(?,?,?) ON CONFLICT DO NOTHING",id,user,duty)==0)
            throw ApiFault.invalid("主办、协办和抄送人员不能重复");
        notify(id,user,"生产事项跟进 · "+switch(duty){case "OWNER"->"请主办";case "HELP"->"请协办";default->"抄送查阅";});
    }

    UUID transfer(Actor actor,Map<String,Object> body) {
        monitoring.requireLeader(actor);
        only(body,"alerts","owner","helpers","copies","advice","deadline","append");
        var alerts=ids(body.get("alerts"));
        if(alerts.isEmpty())throw ApiFault.invalid("请选择预警");
        UUID id=nullableUuid(body.get("append"));
        if(id==null){
            id=UUID.randomUUID();
            Timestamp due=body.get("deadline")==null?null:ProductionRecords.time(body,"deadline");
            db.update("INSERT INTO portal.production_follow(id,leader_id,advice,deadline) VALUES(?,?,?,?)",id,actor.userId(),text(body,"advice",1200),due);
            if(actor.userId().equals(uuid(body.get("owner"))) || ids(body.get("helpers")).contains(actor.userId()) || ids(body.get("copies")).contains(actor.userId()))
                throw ApiFault.invalid("请将事项转交给其他人员");
            member(id,uuid(body.get("owner")),"OWNER");
            for(UUID user:ids(body.get("helpers")))member(id,user,"HELP");
            for(UUID user:ids(body.get("copies")))member(id,user,"CC");
            event(id,actor,"转交","已发起跟进");
        }else{
            var row=access(actor,id,true);
            if(!"LEADER".equals(row.get("duty")) || !"OPEN".equals(row.get("state")))throw ApiFault.denied();
            event(id,actor,"追加","新增关联记录 "+alerts.size()+" 条");
            for(var m:members(id))notify(id,(UUID)m.get("userId"),"生产事项新增记录");
        }
        for(UUID alert:alerts){
            db.required("SELECT id FROM portal.production_alert WHERE id=? AND status<>'DONE' FOR UPDATE",alert);
            var detail=monitoring.alert(actor,alert);
            if(Boolean.TRUE.equals(detail.get("corrected")) || db.update("INSERT INTO portal.production_follow_alert VALUES(?,?) ON CONFLICT DO NOTHING",alert,id)!=1)
                throw ApiFault.conflict("所选记录已更正或已有跟进事项");
        }
        return id;
    }

    private List<Map<String,Object>> members(UUID id) {
        return db.rows("""
            SELECT m.user_id,u.name,m.duty,m.submitted FROM portal.production_follow_member m JOIN iam.user_account u ON u.id=m.user_id
            WHERE m.follow_id=? ORDER BY u.name
            """,id).stream().map(r->Sql.view(r,"user_id,name,duty,submitted")).toList();
    }

    Map<String,Object> access(Actor actor,UUID id,boolean lock) {
        actor.require(Production.VIEW);
        var row=db.required("""
            SELECT f.*,CASE WHEN f.leader_id=? THEN 'LEADER' ELSE m.duty END AS duty,m.submitted,m.draft
            FROM portal.production_follow f LEFT JOIN portal.production_follow_member m ON m.follow_id=f.id AND m.user_id=?
            WHERE f.id=? AND (f.leader_id=? OR m.user_id IS NOT NULL)
            """+(lock?" FOR UPDATE OF f":""),actor.userId(),actor.userId(),id,actor.userId());
        if("LEADER".equals(row.get("duty"))){
            actor.require(HANDLE);
            monitoring.requireLeader(actor);
            if(db.one("""
                SELECT 1 FROM portal.production_follow_alert fa JOIN portal.production_alert a ON a.id=fa.alert_id
                JOIN portal.production_reading r ON r.id=a.reading_id JOIN portal.production_step_run s ON s.id=r.run_id
                WHERE fa.follow_id=? AND s.execution_site NOT IN (SELECT workshop FROM portal.production_leader_workshops(?))
                """,id,actor.userId())!=null)throw ApiFault.denied();
        }
        return row;
    }

    /** 接收人仅能看到转交内容及对应读数，不返回规则、偏差、分级和领导的预警备注。 */
    Map<String,Object> follow(Actor actor,UUID id) {
        var row=access(actor,id,false);
        var result=Sql.view(row,"id,state,duty,submitted,draft,advice,deadline,created_at");
        result.put("members",members(id));
        if("OWNER".equals(row.get("duty")) && "OPEN".equals(row.get("state")))
            result.put("people",db.rows(PEOPLE+" AND id<>? ORDER BY name,employee_no",row.get("leader_id")).stream()
                .map(r->Sql.view(r,"id,name,employee_no")).toList());
        result.put("items",db.rows("""
            SELECT b.product_name,b.batch_no,n.name AS node_name,s.equipment_snapshot,v.point_tag,m.name AS metric_name,
                a.trigger_value::text AS original,a.unit,v.measured_at,c.numeric_value::text AS value
            FROM portal.production_follow_alert fa JOIN portal.production_alert a ON a.id=fa.alert_id
            JOIN portal.production_reading r ON r.id=a.reading_id JOIN portal.production_current_reading c ON c.id=r.id
            JOIN portal.production_reading_revision v ON v.reading_id=r.id AND v.rev=a.rev
            JOIN portal.production_metric m ON m.id=r.metric_id JOIN portal.production_step_run s ON s.id=r.run_id
            JOIN portal.production_node n ON n.route_code=s.route_code AND n.key=s.node_key
            JOIN portal.production_batch b ON b.id=s.batch_id WHERE fa.follow_id=? ORDER BY v.measured_at
            """,id).stream().map(r->Sql.view(r,"product_name,batch_no,node_name,equipment_snapshot,point_tag,metric_name,original,unit,measured_at,value")).toList());
        result.put("files",db.rows("""
            SELECT a.event_id,o.id,o.original_name AS name FROM portal.production_follow_file a
            JOIN portal.production_follow_event e ON e.id=a.event_id JOIN storage.object o ON o.id=a.object_id
            WHERE e.follow_id=? AND o.state='READY'
            """,id).stream().map(r->Sql.view(r,"event_id,id,name")).toList());
        result.put("events",db.rows("""
            SELECT e.id,u.name,e.action,e.content,e.created_at FROM portal.production_follow_event e JOIN iam.user_account u ON u.id=e.actor_id
            WHERE e.follow_id=? ORDER BY e.created_at DESC
            """,id).stream().map(r->Sql.view(r,"id,name,action,content,created_at")).toList());
        return result;
    }

    UUID act(Actor actor,UUID id,Map<String,Object> body) {
        only(body,"action","note","category","reason","deadline","person","uploads");
        var f=access(actor,id,true);
        String duty=(String)f.get("duty"),action=text(body,"action",24),note=ProductionWork.optional(body,"note",3000);
        boolean leader="LEADER".equals(duty),owner="OWNER".equals(duty),review="REVIEW".equals(f.get("state"));
        if("DONE".equals(f.get("state")) || duty.equals("CC"))throw ApiFault.denied();
        if(leader){
            switch(action){
                case "确认结束" -> {
                    if(!review)throw ApiFault.conflict("请等待主办反馈");
                    db.update("UPDATE portal.production_follow SET state='DONE' WHERE id=?",id);
                    for(var alert:db.rows("""
                        SELECT a.id,a.version FROM portal.production_alert a JOIN portal.production_follow_alert fa ON fa.alert_id=a.id
                        WHERE fa.follow_id=? AND a.status<>'DONE' FOR UPDATE OF a
                        """,id))
                        monitoring.handle(actor,(UUID)alert.get("id"),Sql.map("action","DONE","note",note,"version",alert.get("version")));
                }
                case "补充反馈" -> {
                    if(!review || note.isBlank())throw ApiFault.invalid("请填写需要补充的内容");
                    db.update("UPDATE portal.production_follow SET state='OPEN',reminded_at=null WHERE id=?",id);
                    db.update("UPDATE portal.production_follow_member SET submitted=false WHERE follow_id=? AND duty='OWNER'",id);
                }
                case "催办" -> {if(review)throw ApiFault.conflict("已收到反馈");}
                case "调整期限" -> {
                    var at=body.get("deadline")==null?null:ProductionRecords.time(body,"deadline");
                    note=Objects.toString(f.get("deadline"),"未设置")+" → "+(at==null?"未设置":at.toInstant());
                    db.update("UPDATE portal.production_follow SET deadline=?,reminded_at=null WHERE id=?",at,id);
                }
                case "改派主办","增加协办","增加抄送" -> {
                    var person=uuid(body.get("person"));
                    if(review || person.equals(actor.userId()))throw ApiFault.invalid("请检查跟进状态和接收人");
                    if(action.equals("改派主办"))db.update("DELETE FROM portal.production_follow_member WHERE follow_id=? AND duty='OWNER'",id);
                    member(id,person,action.equals("改派主办")?"OWNER":action.equals("增加协办")?"HELP":"CC");
                    note=db.required("SELECT name FROM iam.user_account WHERE id=?",person).get("name")+" "+note;
                    event(id,actor,action,note);
                    return id;
                }
                default -> throw ApiFault.denied();
            }
            for(var m:members(id)){
                if(action.equals("催办") && ("CC".equals(m.get("duty")) || Boolean.TRUE.equals(m.get("submitted"))))continue;
                notify(id,(UUID)m.get("userId"),"生产事项跟进 · "+action);
            }
        }else{
            if(Boolean.TRUE.equals(f.get("submitted")))throw ApiFault.conflict("已提交反馈");
            if(owner && (action.equals("增加协办") || action.equals("增加抄送"))){
                var person=uuid(body.get("person"));
                if(person.equals(f.get("leader_id")))throw ApiFault.invalid("请选择其他人员");
                member(id,person,action.equals("增加协办")?"HELP":"CC");
                event(id,actor,action,(String)db.required("SELECT name FROM iam.user_account WHERE id=?",person).get("name"));
                notify(id,(UUID)f.get("leader_id"),"生产事项跟进 · "+action);
                return id;
            }
            if(action.equals("保存草稿")){
                db.update("UPDATE portal.production_follow_member SET draft=? WHERE follow_id=? AND user_id=?",note,id,actor.userId());
                return id;
            }
            if(note.isBlank())throw ApiFault.invalid("请填写内容");
            if(action.equals("提交反馈")){
                if(owner){
                    String category=text(body,"category",60);
                    String reason=ProductionWork.optional(body,"reason",500);
                    if(reason.isBlank() && db.one("SELECT 1 FROM portal.production_follow_member WHERE follow_id=? AND duty='HELP' AND NOT submitted",id)!=null)
                        throw ApiFault.invalid("仍有协办未反馈，请填写提前提交原因");
                    note=category+" · "+note+(reason.isBlank()?"":" · 提前提交原因："+reason);
                    db.update("UPDATE portal.production_follow SET state='REVIEW' WHERE id=?",id);
                }
                db.update("UPDATE portal.production_follow_member SET submitted=true,draft=null WHERE follow_id=? AND user_id=?",id,actor.userId());
            }else if(!action.equals("进展") && !action.equals("申请改派"))throw ApiFault.denied();
            notify(id,(UUID)f.get("leader_id"),"生产事项跟进 · "+action);
        }
        var eventId=event(id,actor,action,note);
        if(!leader && body.containsKey("uploads")){
            for(var upload:ids(body.get("uploads"))){
                protection.requireWritable("PLATFORM","PRODUCTION_RECORD");
                var file=db.required("""
                    SELECT o.id FROM storage.upload_session s JOIN storage.object o ON o.id=s.object_id
                    WHERE s.id=? AND s.uploader_id=? AND s.business_context_id=? AND s.module='PLATFORM'
                      AND s.purpose='PRODUCTION_RECORD' AND s.state='COMPLETE' AND o.state='READY' AND o.check_result_ref IS NOT NULL
                    """,upload,actor.userId(),id);
                if(db.update("INSERT INTO portal.production_follow_file VALUES(?,?) ON CONFLICT DO NOTHING",eventId,file.get("id"))==0)
                    throw ApiFault.conflict("附件已绑定，请刷新后查看");
                db.update("INSERT INTO storage.object_reference(id,object_id,owner_type,owner_id,reference_kind) VALUES(gen_random_uuid(),?,'PRODUCTION_RECORD',?,'BUSINESS')",file.get("id"),eventId);
            }
        }
        return id;
    }
}
