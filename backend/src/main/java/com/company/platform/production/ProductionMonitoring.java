package com.company.platform.production;

import com.company.platform.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.springframework.stereotype.Component;
import static com.company.platform.Inputs.*;

/** 领导办公室的独立预警。普通录入仅在事务内触发判定，从不接收规则或判定结果。 */
@Component
class ProductionMonitoring {
    static final String LEADER="PLATFORM.PRODUCTION_LEADER_VIEW", RULE="PLATFORM.PRODUCTION_RULE", HANDLE="PLATFORM.PRODUCTION_HANDLE";
    private final Sql db;
    ProductionMonitoring(Sql db){this.db=db;}

    /** 首次测量选择已启用的位号专用规则，其次选通用规则。更正严格沿用上一版判定依据，含未配置情形。 */
    void evaluate(UUID reading,int rev){
        db.update("""
            WITH measured AS (
                SELECT v.*,r.metric_id FROM portal.production_reading_revision v
                JOIN portal.production_reading r ON r.id=v.reading_id
                JOIN portal.production_step_run s ON s.id=r.run_id
                JOIN portal.production_batch b ON b.id=s.batch_id
                WHERE v.reading_id=? AND v.rev=? AND v.numeric_value IS NOT NULL AND r.round_id IS NULL
                  AND b.entry_mode='STRUCTURED' AND b.data_origin='ONLINE' AND NOT b.is_sample AND s.state<>'HISTORY'
            ), decision AS (
                SELECT m.*,t.id AS rule_id,t.low_limit,t.high_limit,
                    CASE WHEN t.id IS NULL THEN 'NO_RULE'
                         WHEN m.numeric_value<t.low_limit THEN 'LOW'
                         WHEN m.numeric_value>t.high_limit THEN 'HIGH' ELSE 'IN_RANGE' END AS outcome
                FROM measured m LEFT JOIN portal.production_rule t ON t.id=CASE WHEN m.rev=1 THEN (
                    SELECT id FROM portal.production_rule
                    WHERE metric_id=m.metric_id AND enabled AND valid_until IS NULL AND unit IS NOT DISTINCT FROM m.unit
                      AND (point_id=m.point_id OR point_id IS NULL)
                    ORDER BY point_id NULLS LAST LIMIT 1
                ) ELSE (
                    SELECT rule_id FROM portal.production_evaluation WHERE reading_id=m.reading_id AND rev=m.rev-1
                ) END
            ), stored AS (
                INSERT INTO portal.production_evaluation(reading_id,rev,rule_id,outcome)
                SELECT reading_id,rev,rule_id,outcome FROM decision RETURNING reading_id,rev,outcome
            )
            INSERT INTO portal.production_alert(id,reading_id,rev,direction,trigger_value,low_limit,high_limit,unit)
            SELECT gen_random_uuid(),d.reading_id,d.rev,d.outcome,d.numeric_value,d.low_limit,d.high_limit,d.unit
            FROM decision d JOIN stored USING(reading_id,rev,outcome) WHERE d.outcome IN ('LOW','HIGH')
            """,reading,rev);
        linkEpisode(reading,rev);
    }

    /** 先找紧邻的同位号读数，再判断是否同向越限。中间恢复正常时不能越过该读数继续合组。 */
    private void linkEpisode(UUID reading,int rev){
        var prior=db.one("""
            SELECT a.id,a.status,coalesce(a.episode,a.id) AS episode,fa.follow_id,f.state,
                   a.direction=ev.outcome AND t.rule_id=ev.rule_id AS continuing,cur.id AS current_id
            FROM portal.production_reading r
            JOIN portal.production_evaluation ev ON ev.reading_id=r.id AND ev.rev=?
            JOIN portal.production_reading_revision v ON v.reading_id=r.id AND v.rev=ev.rev
            LEFT JOIN portal.production_alert cur ON cur.reading_id=r.id AND cur.rev=ev.rev
            JOIN LATERAL (
                SELECT x.id,w.rev FROM portal.production_reading x
                JOIN portal.production_reading_revision w ON w.reading_id=x.id AND w.rev=CASE WHEN ev.rev>1 THEN ev.rev-1 ELSE x.current_rev END
                WHERE x.run_id=r.run_id AND x.metric_id=r.metric_id AND x.round_id IS NULL
                  AND ((ev.rev>1 AND x.id=r.id) OR (ev.rev=1 AND x.occurrence<r.occurrence AND w.point_id IS NOT DISTINCT FROM v.point_id))
                ORDER BY x.occurrence DESC LIMIT 1
            ) prev ON true
            JOIN portal.production_alert a ON a.reading_id=prev.id AND a.rev=prev.rev
            JOIN portal.production_evaluation t ON t.reading_id=a.reading_id AND t.rev=a.rev
            LEFT JOIN portal.production_follow_alert fa ON fa.alert_id=a.id
            LEFT JOIN portal.production_follow f ON f.id=fa.follow_id WHERE r.id=?
            """,rev,reading);
        if(prior==null || "DONE".equals(prior.get("status")))return;
        boolean continuing=Boolean.TRUE.equals(prior.get("continuing"));
        if(continuing)db.update("UPDATE portal.production_alert SET episode=? WHERE id=?",prior.get("episode"),prior.get("current_id"));
        if(prior.get("follow_id")==null || "DONE".equals(prior.get("state")))return;
        if(continuing || rev>1 && prior.get("current_id")!=null)
            db.update("INSERT INTO portal.production_follow_alert(alert_id,follow_id) VALUES(?,?)",prior.get("current_id"),prior.get("follow_id"));
        if(rev>1)db.update("""
            INSERT INTO portal.production_follow_notice(id,follow_id,user_id,content)
            SELECT gen_random_uuid(),?,user_id,'生产事项 · 原始记录已更正，请核对' FROM (
              SELECT user_id FROM portal.production_follow_member WHERE follow_id=?
              UNION SELECT leader_id FROM portal.production_follow WHERE id=?
            ) recipients
            """,prior.get("follow_id"),prior.get("follow_id"),prior.get("follow_id"));
    }

    void requireLeader(Actor actor){
        actor.require(Production.VIEW);
        actor.require(LEADER);
        if(db.one("SELECT 1 FROM portal.production_leader_workshops(?)",actor.userId())==null)
            throw ApiFault.denied();
    }

    /** 已改版且只有历史记录的工艺也能查阅。优先用在线批次确认原版号，不能按产品名称推断。 */
    private static final String METRIC_SCOPE="""
         FROM portal.production_metric m JOIN portal.production_form f ON f.id=m.form_id
         JOIN portal.production_node n ON n.route_code=f.route_code AND n.key=f.node_key
         JOIN portal.production_route r ON r.code=n.route_code
         JOIN portal.production_leader_workshops(?) sc ON sc.workshop=n.execution_site
         LEFT JOIN portal.production_product p ON p.route_code=r.code
         LEFT JOIN portal.production_operation o ON o.id=m.operation_id
         LEFT JOIN LATERAL (
              SELECT b.product_id,b.recipe_version,b.data_origin,
                     CASE WHEN b.data_origin='ONLINE' THEN b.created_at
                          ELSE b.history_date::timestamp AT TIME ZONE 'Asia/Shanghai' END AS batch_at
              FROM portal.production_batch b
              WHERE b.route_code=r.code AND b.entry_mode='STRUCTURED' AND NOT b.is_sample
              ORDER BY (b.data_origin='ONLINE') DESC,batch_at DESC NULLS LAST,b.id DESC LIMIT 1
         ) last_batch ON true
         WHERE m.value_type='NUMBER' AND n.stage='prod'
           AND NOT EXISTS (SELECT 1 FROM portal.production_test_point WHERE form_id=f.id)
           AND (p.id IS NOT NULL OR last_batch.product_id IS NOT NULL)
        """;

    /** 目录按不可变路线定位工艺版本。旧版本只取该路线实际批次的版本号，未配置项目的指标按名称展示。 */
    Map<String,Object> rules(Actor actor){
        requireLeader(actor);
        var metrics=db.rows("""
            SELECT m.id,m.name,m.unit,n.key AS node_key,n.execution_site,n.display_no,n.name AS node_name,f.name AS form_name,
                   r.code AS route_code,r.name AS product_name,coalesce(p.id,last_batch.product_id) AS product_id,
                   coalesce(p.version,last_batch.recipe_version) AS product_version,last_batch.batch_at AS last_batch_at,
                   p.id IS NULL AND last_batch.data_origin<>'ONLINE' AS history_only,
                   m.process_target::text,m.process_low::text,m.process_high::text,
                   m.trend_enabled,m.trend_default,m.trend_color,m.trend_method,m.trend_occurrence,
                   coalesce(nullif(m.project,''),m.name) AS project,o.name AS operation_name,m.mode,coalesce(m.input_type,m.value_type) AS input_type
            """+METRIC_SCOPE+" ORDER BY n.execution_site,r.name,product_version DESC NULLS LAST,r.code,n.seq,f.sort_order,m.sort_order",actor.userId())
            .stream().map(m->Sql.view(m,"id,name,unit,node_key,execution_site,display_no,node_name,form_name,route_code,product_name,product_id,"
                +"product_version,last_batch_at,project,operation_name,mode,input_type,history_only,process_target,process_low,process_high,trend_enabled,trend_default,trend_color,trend_method,trend_occurrence")).toList();
        var points=db.rows("""
            SELECT DISTINCT n.route_code,n.key AS node_key,ep.id,ep.tag,e.code AS device_code
            FROM portal.production_node_equipment ne JOIN portal.production_node n ON n.route_code=ne.route_code AND n.key=ne.node_key
            JOIN portal.production_equipment e ON e.id=ne.equipment_id AND e.workshop=n.execution_site AND e.enabled
            JOIN portal.production_equipment_point ep ON ep.equipment_id=e.id AND ep.confirmed
            JOIN portal.production_leader_workshops(?) sc ON sc.workshop=n.execution_site
            ORDER BY device_code,ep.tag
            """,actor.userId()).stream().map(p->Sql.view(p,"route_code,node_key,id,tag,device_code")).toList();
        var versions=db.rows("""
            SELECT t.id,t.metric_id,t.point_id,t.version,t.standard_value::text,t.low_limit::text,t.high_limit::text,t.severe_low::text,t.severe_high::text,t.stale_minutes,t.unit,t.enabled,
                   t.valid_from,t.valid_until,u.name AS author,ep.tag,e.code AS device_code
            FROM portal.production_rule t JOIN portal.production_metric m ON m.id=t.metric_id
            JOIN portal.production_form f ON f.id=m.form_id
            JOIN portal.production_node n ON n.route_code=f.route_code AND n.key=f.node_key
            JOIN portal.production_leader_workshops(?) sc ON sc.workshop=n.execution_site
            JOIN iam.user_account u ON u.id=t.created_by
            LEFT JOIN portal.production_equipment_point ep ON ep.id=t.point_id
            LEFT JOIN portal.production_equipment e ON e.id=ep.equipment_id
            ORDER BY t.valid_from DESC,t.version DESC
            """,actor.userId()).stream().map(r->Sql.view(r,"id,metric_id,point_id,version,standard_value,low_limit,high_limit,severe_low,severe_high,stale_minutes,unit,enabled,valid_from,valid_until,author,tag,device_code")).toList();
        return Sql.map("metrics",metrics,"points",points,"rules",versions,"canManage",actor.actions().contains(RULE),"canHandle",actor.actions().contains(HANDLE));
    }

    /** 编辑和启停都创建新版本。锁住指定指标后核验页面打开时的版本，旧版保留用于历史复判。 */
    UUID saveRule(Actor actor,Map<String,Object> body){
        requireLeader(actor);
        only(body,"metricId","pointId","standardValue","lowLimit","highLimit","enabled","version","severeLow","severeHigh","staleMinutes");
        UUID metric=uuid(body.get("metricId")),point=nullableUuid(body.get("pointId"));
        var target=db.one("SELECT m.unit,n.route_code,n.key,n.execution_site "+METRIC_SCOPE+
            " AND (p.id IS NOT NULL OR last_batch.data_origin='ONLINE') AND m.id=? FOR UPDATE OF m",actor.userId(),metric);
        if(target==null)throw ApiFault.hidden();
        if(!(body.get("enabled") instanceof Boolean enabled))throw ApiFault.invalid("请选择规则状态");
        BigDecimal standard=limit(body,"standardValue"),low=limit(body,"lowLimit"),high=limit(body,"highLimit");
        BigDecimal criticalLow=limit(body,"severeLow"),criticalHigh=limit(body,"severeHigh");
        Integer stale=body.get("staleMinutes")==null?null:integer(body.get("staleMinutes"),0,1,Integer.MAX_VALUE);
        if(criticalLow!=null && (low==null || criticalLow.compareTo(low)>=0))throw ApiFault.invalid("严重下限应低于普通下限");
        if(criticalHigh!=null && (high==null || criticalHigh.compareTo(high)<=0))throw ApiFault.invalid("严重上限应高于普通上限");
        if(low==null && high==null)throw ApiFault.invalid("至少填写一个界限");
        if(low!=null && high!=null && low.compareTo(high)>0)throw ApiFault.invalid("下限不能大于上限");
        if(standard!=null && (low!=null && standard.compareTo(low)<0 || high!=null && standard.compareTo(high)>0))
            throw ApiFault.invalid("标准值不得低于下限或高于上限");
        var previous=db.one("SELECT id,version FROM portal.production_rule WHERE metric_id=? AND point_id IS NOT DISTINCT FROM ? AND valid_until IS NULL",metric,point);
        int version=integer(body.get("version"),-1,0,Integer.MAX_VALUE);
        if(version!=(previous==null?0:(int)previous.get("version")))throw ApiFault.conflict("规则已变更，请刷新并核对最新版本");
        if(!enabled && previous==null)throw ApiFault.invalid("请先建立启用的规则");
        if(point!=null && enabled && db.one("""
            SELECT 1 FROM portal.production_equipment_point ep JOIN portal.production_equipment e ON e.id=ep.equipment_id
            JOIN portal.production_node_equipment ne ON ne.equipment_id=e.id
            WHERE ep.id=? AND ep.confirmed AND e.enabled AND ne.route_code=? AND ne.node_key=? AND e.workshop=?
            """,point,target.get("route_code"),target.get("key"),target.get("execution_site"))==null)
            throw ApiFault.invalid("请选择本工序启用设备已核对的位号");
        if(previous!=null)db.update("UPDATE portal.production_rule SET valid_until=clock_timestamp() WHERE id=?",previous.get("id"));
        UUID id=UUID.randomUUID();
        db.update("""
            INSERT INTO portal.production_rule(id,metric_id,point_id,version,standard_value,low_limit,high_limit,severe_low,severe_high,stale_minutes,unit,enabled,valid_from,created_by)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,clock_timestamp(),?)
            """,id,metric,point,version+1,standard,low,high,criticalLow,criticalHigh,stale,target.get("unit"),enabled,actor.userId());
        return id;
    }

    private static BigDecimal limit(Map<String,Object> input,String key){
        String raw=Objects.toString(input.get(key),"").trim();
        if(raw.isEmpty())return null;
        if(!raw.matches("-?[0-9]{1,16}(\\.[0-9]{1,8})?"))throw ApiFault.invalid("标准值与界限需为数字，最多 16 位整数和 8 位小数");
        return new BigDecimal(raw);
    }

    /** 预警跟随发生工序的执行车间。触发值与界限来自历史快照，当前值单独显示。 */
    private static final String ALERT_SCOPE="""
         FROM portal.production_alert a JOIN portal.production_reading r ON r.id=a.reading_id
         JOIN portal.production_reading_revision v ON v.reading_id=a.reading_id AND v.rev=a.rev
         JOIN portal.production_metric m ON m.id=r.metric_id JOIN portal.production_form f ON f.id=m.form_id
         JOIN portal.production_step_run s ON s.id=r.run_id
         JOIN portal.production_node n ON n.route_code=s.route_code AND n.key=s.node_key
         JOIN portal.production_batch b ON b.id=s.batch_id
         JOIN portal.production_leader_workshops(?) sc ON sc.workshop=s.execution_site
         JOIN portal.production_evaluation ev ON ev.reading_id=a.reading_id AND ev.rev=a.rev
         JOIN portal.production_rule t ON t.id=ev.rule_id
         JOIN portal.production_reading_revision cur ON cur.reading_id=r.id AND cur.rev=r.current_rev
         WHERE b.data_origin='ONLINE' AND b.entry_mode='STRUCTURED' AND NOT b.is_sample AND s.state<>'HISTORY'
        """;
    private static final String ALERT_FIELDS="""
        SELECT a.id,coalesce(a.episode,a.id) AS episode,a.direction,a.trigger_value::text,a.low_limit::text,a.high_limit::text,a.unit,a.triggered_at,a.status,a.version,
               coalesce(a.trigger_value<t.severe_low OR a.trigger_value>t.severe_high,false) AS severe,
               m.process_target::text,m.process_low::text,m.process_high::text,
               t.standard_value::text,t.severe_low::text,t.severe_high::text,s.id AS run_id,
               (SELECT follow_id FROM portal.production_follow_alert WHERE alert_id=a.id) AS follow_id,
               (SELECT person_id FROM portal.production_site_owner WHERE workshop=s.execution_site) AS site_owner,
               (SELECT person_id FROM portal.production_duty WHERE batch_id=b.id AND node_key=s.node_key) AS owner_id,
               b.id AS batch_id,b.batch_no,b.product_name,s.execution_site,n.name AS node_name,n.display_no,
               m.id AS metric_id,m.name AS metric_name,f.name AS form_name,s.equipment_snapshot,
               v.point_tag,r.current_rev<>a.rev AS corrected,a.rev,r.id AS reading_id,t.version AS rule_version,
               v.measured_at,cur.numeric_value::text AS current_value,r.current_rev
        """;
    private static final String ALERT_VIEW="episode,site_owner,severe,severe_low,severe_high,run_id,follow_id,owner_id,id,direction,trigger_value,process_target,process_low,process_high,standard_value,low_limit,high_limit,unit,triggered_at,status,version,batch_id,batch_no,product_name,execution_site,node_name,display_no,metric_id,metric_name,form_name,equipment_snapshot,point_tag,corrected,rev,reading_id,rule_version,measured_at,current_value,current_rev";

    List<Map<String,Object>> alerts(Actor actor,boolean done){
        requireLeader(actor);
        return db.rows(ALERT_FIELDS+ALERT_SCOPE+(done?" AND a.status='DONE'":" AND a.status<>'DONE'")+" ORDER BY a.triggered_at DESC,a.id",actor.userId())
            .stream().map(row->Sql.view(row,ALERT_VIEW)).toList();
    }

    Map<String,Object> alert(Actor actor,UUID id){
        requireLeader(actor);
        var result=Sql.view(db.required(ALERT_FIELDS+ALERT_SCOPE+" AND a.id=?",actor.userId(),id),ALERT_VIEW);
        result.put("actions",db.rows("""
            SELECT x.seq,x.action,x.before_status,x.after_status,x.note,x.acted_at,u.name AS operator
            FROM portal.production_alert_action x JOIN iam.user_account u ON u.id=x.actor_id
            WHERE x.alert_id=? ORDER BY x.seq DESC
            """,id).stream().map(row->Sql.view(row,"seq,action,before_status,after_status,note,acted_at,operator")).toList());
        return result;
    }

    /** 备注不推进状态，允许直接处理。所有动作只写领导预警及操作流水。 */
    UUID handle(Actor actor,UUID id,Map<String,Object> body){
        requireLeader(actor);
        only(body,"action","note","version");
        String action=choice(body.get("action"),"ACK","NOTE","DONE");
        String note=ProductionWork.optional(body,"note",1200);
        if(action.equals("NOTE") && note.isBlank())throw ApiFault.invalid("请填写备注");
        var row=db.required("SELECT a.status,a.version "+ALERT_SCOPE+" AND a.id=? FOR UPDATE OF a",actor.userId(),id);
        if(action.equals("DONE") && db.one("""
            SELECT 1 FROM portal.production_follow_alert a JOIN portal.production_follow f ON f.id=a.follow_id
            WHERE a.alert_id=? AND f.state<>'DONE'
            """,id)!=null)throw ApiFault.conflict("请由发起人从跟进事项确认结束");
        String before=(String)row.get("status");
        int version=integer(body.get("version"),0,1,Integer.MAX_VALUE);
        if(version!=(int)row.get("version") || before.equals("DONE") || action.equals("ACK") && !before.equals("NEW"))
            throw ApiFault.conflict("预警状态已变化，请刷新后核对");
        String after=action.equals("NOTE")?before:action;
        db.update("UPDATE portal.production_alert SET status=?,version=version+1 WHERE id=?",after,id);
        db.update("""
            INSERT INTO portal.production_alert_action(alert_id,seq,action,before_status,after_status,note,actor_id)
            VALUES(?,?,?,?,?,?,?)
            """,id,version,action,before,after,note,actor.userId());
        return id;
    }

    /** 领导查询独立于员工填报权限。保留未开工的工序，以及只有纸单记录的旧版本。 */
    private static final String BATCH_SCOPE="""
         FROM portal.production_batch b
         JOIN portal.production_node n ON n.route_code=b.route_code AND n.stage='prod'
         LEFT JOIN portal.production_step_run s ON s.batch_id=b.id AND s.node_key=n.key
         JOIN portal.production_leader_workshops(?) sc ON sc.workshop=coalesce(s.execution_site,n.execution_site)
        """;

    /** 分装车间实际接手后可回查。双车间权限按生产车间只列一次，实测时间仅取生产段。 */
    List<Map<String,Object>> batches(Actor actor){
        requireLeader(actor);
        return db.rows("""
            SELECT b.id,b.batch_no,b.product_name,b.route_code,coalesce(b.recipe_version,p.version) AS product_version,
                   coalesce(max(sc.workshop) FILTER(WHERE n.stage='prod'),max(sc.workshop)) AS execution_site,
                   b.data_origin,b.node_key='stored' AS stored,b.created_at,
                   min(r.measured_at) AS first_at,max(r.measured_at) AS last_at
            FROM portal.production_batch b
            JOIN portal.production_node n ON n.route_code=b.route_code AND n.stage IN ('prod','pack')
            LEFT JOIN portal.production_step_run s ON s.batch_id=b.id AND s.node_key=n.key
            JOIN portal.production_leader_workshops(?) sc ON sc.workshop=coalesce(s.execution_site,n.execution_site)
            LEFT JOIN portal.production_product p ON p.id=b.product_id AND p.route_code=b.route_code
            LEFT JOIN portal.production_current_reading r ON n.stage='prod' AND r.run_id=s.id AND r.round_id IS NULL
            WHERE b.entry_mode='STRUCTURED' AND NOT b.is_sample AND (n.stage='prod' OR s.id IS NOT NULL)
            GROUP BY b.id,p.version
            ORDER BY b.created_at DESC,b.id
            """,actor.userId()).stream().map(row->Sql.view(row,
            "id,batch_no,product_name,route_code,product_version,execution_site,data_origin,stored,created_at,first_at,last_at")).toList();
    }

    /** 按实际执行车间再限定所选批号。单次、多次及请验分轮展开，只取每条读数的有效版本。 */
    List<Map<String,Object>> records(Actor actor,List<UUID> ids){
        requireLeader(actor);
        if(ids.isEmpty()||ids.size()>7)throw ApiFault.invalid("每次可查看 1 至 7 个批次");
        return db.rows("""
            SELECT b.id AS batch_id,n.key AS node_key,n.display_no,n.name AS node_name,
                   s.state,s.equipment_snapshot,f.name AS form_name,m.id AS metric_id,m.name AS metric_name,
                   m.value_type,m.unit,m.mode,r.id AS reading_id,r.occurrence,r.measured_at,r.point_tag,r.rev,
                   coalesce(r.numeric_value::text,r.text_value) AS value,
                   t.name AS test_name,q.seq AS request_no,a.round_no,a.conclusion,a.report_no
            """+BATCH_SCOPE+"""
            LEFT JOIN portal.production_form f ON f.route_code=n.route_code AND f.node_key=n.key
            LEFT JOIN portal.production_metric m ON m.form_id=f.id
            LEFT JOIN portal.production_test_point t ON t.form_id=f.id
            LEFT JOIN portal.production_test_request q ON q.run_id=s.id AND q.point_id=t.id
            LEFT JOIN portal.production_test_round a ON a.request_id=q.id
            LEFT JOIN portal.production_current_reading r ON r.run_id=s.id AND r.metric_id=m.id
                AND r.round_id IS NOT DISTINCT FROM a.id
            WHERE b.entry_mode='STRUCTURED' AND NOT b.is_sample AND b.id=ANY(?)
            ORDER BY b.id,n.seq,f.sort_order,q.seq,a.round_no,m.sort_order,r.measured_at,r.occurrence
            """,actor.userId(),ids.toArray(UUID[]::new)).stream().map(row->Sql.view(row,
            "batch_id,node_key,display_no,node_name,state,equipment_snapshot,form_name,metric_id,metric_name,value_type,unit,mode,"
            +"reading_id,occurrence,measured_at,point_tag,rev,value,test_name,request_no,round_no,conclusion,report_no")).toList();
    }

    /** 趋势、历史对比和预警使用同一批次代表值。仅取当前有效修订，平均值不绑定单次记录。 */
    private static final String TREND_POINTS="""
            WITH wanted AS (
                SELECT m.*,n.route_code,n.key AS node_key,n.execution_site,coalesce(p.id,last_batch.product_id) AS product_id
            """+METRIC_SCOPE;
    private static final String REFERENCE_WINDOW="""
            ), scoped AS (
                SELECT b.id,b.batch_no,b.created_at,b.data_origin,s.id AS run_id,c.node_key,
                       b.data_origin<>'ONLINE' AND b.history_date IS NULL AS undated,
                       CASE WHEN b.data_origin='ONLINE' THEN b.created_at
                            ELSE coalesce(b.history_date::timestamp AT TIME ZONE 'Asia/Shanghai',
                                (SELECT min(t.measured_at) FROM portal.production_current_reading t
                                 WHERE t.run_id=s.id AND t.round_id IS NULL)) END AS batch_at
                FROM (SELECT DISTINCT route_code,product_id,node_key,execution_site FROM wanted) c
                JOIN portal.production_batch b ON b.route_code=c.route_code AND b.product_id IS NOT DISTINCT FROM c.product_id
                LEFT JOIN portal.production_step_run s ON s.batch_id=b.id AND s.node_key=c.node_key
                WHERE b.entry_mode='STRUCTURED' AND NOT b.is_sample AND (s.id IS NULL OR s.execution_site=c.execution_site)
            ), samples AS (
                SELECT b.id AS batch_id,b.batch_no,b.batch_at,b.created_at,m.id AS metric_id,pick.reading_id,
                       coalesce(pick.mean_value,v.numeric_value)::text AS value,v.point_tag,pick.sample_count
                FROM scoped b JOIN wanted m ON m.node_key=b.node_key
                JOIN LATERAL (
                    SELECT count(*) OVER () AS sample_count,
                           CASE WHEN m.trend_method='AVG' THEN trim_scale(round(avg(r.numeric_value) OVER (),6)) END AS mean_value,
                           CASE WHEN m.trend_method='AVG' OR (m.trend_method='OCCURRENCE' AND r.occurrence<>m.trend_occurrence)
                                THEN NULL ELSE r.id END AS reading_id
                    FROM portal.production_current_reading r
                    WHERE r.run_id=b.run_id AND r.metric_id=m.id AND r.round_id IS NULL AND r.numeric_value IS NOT NULL
                      AND r.unit IS NOT DISTINCT FROM m.unit
                    ORDER BY CASE WHEN m.trend_method='OCCURRENCE' THEN r.occurrence=m.trend_occurrence END DESC,
                             CASE WHEN m.trend_method='MAX' THEN r.numeric_value END DESC,
                             CASE WHEN m.trend_method='MIN' THEN r.numeric_value END,
                             r.measured_at DESC NULLS LAST,r.occurrence DESC LIMIT 1
                ) pick ON true
                LEFT JOIN portal.production_current_reading v ON v.id=pick.reading_id
            ), history AS (
                SELECT batch_id,metric_id,array_agg(value) OVER prior AS reference_values,
                       array_agg(batch_id) OVER prior AS reference_ids,array_agg(batch_no) OVER prior AS reference_nos
                FROM samples WHERE value IS NOT NULL AND batch_at IS NOT NULL
                WINDOW prior AS (PARTITION BY metric_id,point_tag ORDER BY batch_at,created_at,batch_id
                                 ROWS BETWEEN 5 PRECEDING AND 1 PRECEDING)
            )
            """;

    /** 一次查询当前批各项目的参照批。没有确定生产先后的纸单只展示原始记录。 */
    List<Map<String,Object>> references(Actor actor,UUID batchId){
        requireLeader(actor);
        return db.rows(TREND_POINTS+"""
              AND m.trend_enabled AND n.route_code=(SELECT route_code FROM portal.production_batch WHERE id=?)
            """+REFERENCE_WINDOW+"""
            SELECT q.metric_id,q.value,q.point_tag,q.reading_id,m.trend_method AS method,
                   h.reference_values,h.reference_ids,h.reference_nos
            FROM samples q JOIN wanted m ON m.id=q.metric_id
            LEFT JOIN history h USING(batch_id,metric_id)
            WHERE q.batch_id=? AND q.value IS NOT NULL
            """,actor.userId(),batchId,batchId).stream().map(row->Sql.view(row,
                "metric_id,value,point_tag,reading_id,method,reference_values,reference_ids,reference_nos")).toList();
    }

    /** 仅按工艺版本内已启用的子项取数。越权或未开放返回 404，来源无效或混用不同分组返回 400。 */
    List<Map<String,Object>> leaderTrends(Actor actor,List<UUID> ids,int limit,LocalDate from,LocalDate to,UUID batchId,String source){
        requireLeader(actor);
        if(ids.isEmpty() || ids.size()>20 || new HashSet<>(ids).size()!=ids.size())
            throw ApiFault.invalid("请选择 1 至 20 个不同的监测子项");
        if(limit<1 || limit>30)throw ApiFault.invalid("每次可查看 1 至 30 个批次");
        if(from!=null && to!=null && from.isAfter(to))throw ApiFault.invalid("开始日期不能晚于结束日期");
        String[] origins=switch(source){
            case "ONLINE" -> new String[]{"ONLINE"};
            case "HISTORY" -> new String[]{"EXCEL","MANUAL"};
            case "ALL" -> new String[]{"ONLINE","EXCEL","MANUAL"};
            default -> throw ApiFault.invalid("请选择全部、在线或历史批次");
        };
        UUID[] metrics=ids.toArray(UUID[]::new);
        var groups=db.rows("""
            SELECT coalesce(p.id,last_batch.product_id) AS product_id,n.route_code,n.key,n.execution_site,
                   coalesce(nullif(m.project,''),m.name) AS project,m.unit,count(*) AS size
            """+METRIC_SCOPE+" AND m.trend_enabled AND m.id=ANY(?) GROUP BY 1,2,3,4,5,6",actor.userId(),metrics);
        if(groups.stream().mapToLong(g->(long)g.get("size")).sum()!=ids.size())throw ApiFault.hidden();
        if(groups.size()!=1)throw ApiFault.invalid("请选择同一产品工艺版本、工序、监测项目和单位的子项");
        // 范围筛选仅决定横轴批号，缩小图表范围不会改变同一批次的历史参考值。
        return db.rows(TREND_POINTS+" AND m.trend_enabled AND m.id=ANY(?) "+REFERENCE_WINDOW+"""
            , eligible AS (
                SELECT *,coalesce(batch_at,'-infinity'::timestamptz) AS sort_at FROM scoped
                WHERE data_origin=ANY(?) AND (?::date IS NULL OR batch_at>=?::date::timestamp AT TIME ZONE 'Asia/Shanghai')
                  AND (?::date IS NULL OR batch_at<(?::date+1)::timestamp AT TIME ZONE 'Asia/Shanghai')
            ), recent AS (
                SELECT * FROM eligible
                WHERE ?::uuid IS NULL OR (sort_at,created_at,id)<=(SELECT sort_at,created_at,id FROM eligible WHERE id=?)
                ORDER BY sort_at DESC,created_at DESC,id DESC LIMIT ?
            )
            SELECT b.id AS batch_id,b.batch_no,b.created_at,b.data_origin,b.batch_at,m.id AS metric_id,m.trend_method AS method,
                   b.undated AND b.batch_at IS NOT NULL AS date_from_reading,
                   q.value,q.reading_id,v.measured_at,v.occurrence,h.reference_values,h.reference_ids,h.reference_nos,
                   m.process_target::text,m.process_low::text,m.process_high::text,
                   v.point_tag,coalesce(q.sample_count,0)::integer AS count,v.rev,ev.outcome,t.standard_value::text,
                   t.low_limit::text,t.high_limit::text,t.version AS rule_version,a.id AS alert_id,a.status AS alert_status,
                   coalesce(v.numeric_value<t.severe_low OR v.numeric_value>t.severe_high,false) AS severe,
                   x.text_value AS start_time,y.text_value AS end_time
            FROM recent b JOIN wanted m ON m.node_key=b.node_key
            LEFT JOIN samples q ON q.batch_id=b.id AND q.metric_id=m.id
            LEFT JOIN history h ON h.batch_id=b.id AND h.metric_id=m.id
            LEFT JOIN portal.production_current_reading v ON v.id=q.reading_id
            LEFT JOIN portal.production_evaluation ev ON ev.reading_id=v.id AND ev.rev=v.rev
            LEFT JOIN portal.production_rule t ON t.id=ev.rule_id
            LEFT JOIN portal.production_alert a ON a.reading_id=v.id AND a.rev=v.rev
            LEFT JOIN portal.production_current_reading x ON x.run_id=b.run_id AND x.metric_id=m.duration_start_id AND x.round_id IS NULL
            LEFT JOIN portal.production_current_reading y ON y.run_id=b.run_id AND y.metric_id=m.duration_end_id AND y.round_id IS NULL
            ORDER BY b.sort_at,b.created_at,b.id,m.id
            """,actor.userId(),metrics,origins,from,from,to,to,batchId,batchId,limit).stream().map(row->Sql.view(row,
            "batch_id,batch_no,created_at,data_origin,batch_at,date_from_reading,metric_id,method,value,reading_id,measured_at,occurrence,point_tag,count,rev,outcome,standard_value,low_limit,high_limit,"
            +"process_target,process_low,process_high,reference_values,reference_ids,reference_nos,rule_version,alert_id,alert_status,severe,start_time,end_time")).toList();
    }

    /** 只比较同一工艺版指标。普通岗位按职责或代录范围查阅，所有来源只投影有效读数，不附带规则。 */
    List<Map<String,Object>> trends(Actor actor,UUID metric,UUID batch){
        actor.require(Production.VIEW);
        var permissions=actor.actions();
        boolean submit=permissions.contains(Production.SUBMIT),leader=permissions.contains(LEADER);
        if(!submit && !leader && !permissions.contains(ProductionRecords.CORRECT))throw ApiFault.denied();
        var rows=db.rows("""
            SELECT s.id AS run_id,b.id AS batch_id,b.product_name,b.batch_no,s.execution_site,s.equipment_snapshot,
                   s.started_at,r.id AS reading_id,r.occurrence,r.rev,r.measured_at,r.recorded_at,r.numeric_value::text AS value,
                   m.unit,r.point_tag
            FROM portal.production_metric m JOIN portal.production_form f ON f.id=m.form_id
            JOIN portal.production_step_run s ON s.route_code=f.route_code AND s.node_key=f.node_key
            JOIN portal.production_batch b ON b.id=s.batch_id
            LEFT JOIN portal.production_current_reading r ON r.run_id=s.id AND r.metric_id=m.id AND r.round_id IS NULL
            LEFT JOIN portal.production_duty d ON d.batch_id=b.id AND d.node_key=s.node_key
            WHERE m.id=? AND m.value_type='NUMBER' AND b.entry_mode='STRUCTURED' AND NOT b.is_sample
              AND NOT EXISTS(SELECT 1 FROM portal.production_test_point WHERE form_id=f.id)
              AND (?::uuid IS NULL OR b.id=?)
              AND ((? AND d.person_id=?) OR (? AND s.execution_site IN (SELECT workshop FROM portal.production_leader_workshops(?))) OR EXISTS (
                   SELECT 1 FROM portal.production_recorder_scope sc WHERE sc.user_id=? AND sc.enabled AND sc.workshop=s.execution_site
                     AND ((? AND sc.purpose='ENTRY') OR (? AND sc.purpose='CORRECT' AND s.state='CLOSED'))))
            ORDER BY coalesce(r.measured_at,s.started_at),b.batch_no,r.occurrence
            """,metric,batch,batch,submit,actor.userId(),leader,actor.userId(),actor.userId(),submit && permissions.contains(Production.CREATE),
                permissions.contains(ProductionRecords.CORRECT));
        return rows.stream().map(row->Sql.view(row,"run_id,batch_id,product_name,batch_no,execution_site,equipment_snapshot,started_at,reading_id,occurrence,rev,measured_at,recorded_at,value,unit,point_tag")).toList();
    }
}
