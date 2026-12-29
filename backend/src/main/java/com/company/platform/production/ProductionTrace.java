package com.company.platform.production;

import com.company.platform.*;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** 追溯沿用建批时的工艺版本。路线可以贯穿两车间，原始记录只展开发生在授权车间的节点。 */
@Service
class ProductionTrace {
    private final Sql db;
    private final ProductionMonitoring monitoring;
    private final ProductionWork work;
    private final ProductionRecords records;
    private final ProductionQuality quality;

    ProductionTrace(Sql db,ProductionMonitoring monitoring,ProductionWork work,ProductionRecords records,ProductionQuality quality){
        this.db=db; this.monitoring=monitoring; this.work=work; this.records=records; this.quality=quality;
    }

    /** B15 分装须有本批实际交接或执行记录，不能只凭 B33 路线包含将来的分装环节查看批次。 */
    Map<String,Object> read(Actor actor,UUID id){
        monitoring.requireLeader(actor);
        var batch=db.required("""
            WITH scope AS (SELECT workshop FROM portal.production_leader_workshops(?))
            SELECT b.id,b.product_name,b.batch_no,b.route_code,b.recipe_version,b.node_key,b.created_at,b.history_date,
                   b.data_origin,b.entry_mode,b.batch_quantity::text,b.batch_unit,b.record_no,b.procedure_no,b.procedure_version,
                   b.picking_state,b.qc_document_no,b.qc_result,r.workshop,r.workshop IN (SELECT workshop FROM scope) AS source_visible,
                   'B15' IN (SELECT workshop FROM scope) AS pack_visible
            FROM portal.production_batch b JOIN portal.production_route r ON r.code=b.route_code
            WHERE b.id=? AND NOT b.is_sample AND (
                r.workshop IN (SELECT workshop FROM scope) OR
                EXISTS(SELECT 1 FROM portal.production_step_run s JOIN scope sc ON sc.workshop=s.execution_site WHERE s.batch_id=b.id) OR
                (b.entry_mode='LEGACY' AND 'B15' IN (SELECT workshop FROM scope) AND EXISTS(
                    SELECT 1 FROM portal.production_node n WHERE n.route_code=b.route_code AND n.key=b.node_key AND n.stage='pack')))
            """,actor.userId(),id);
        boolean source=(boolean)batch.get("source_visible");
        var result=Sql.view(batch,"id,product_name,batch_no,route_code,recipe_version,node_key,created_at,history_date,data_origin,"+
            "entry_mode,batch_quantity,batch_unit,workshop,source_visible");
        if(source)result.putAll(Sql.view(batch,"record_no,procedure_no,procedure_version,picking_state,qc_document_no,qc_result"));
        result.put("materials",source?db.rows("SELECT * FROM portal.production_material_balance WHERE batch_id=? ORDER BY seq",id)
            .stream().map(row->Sql.view(row,"id,name,unit,planned,received,remaining")).toList():List.of());
        result.put("jobEvents",source?work.jobEvents(id):List.of());
        var handoff=db.one("""
            SELECT h.sent_at,h.received_at,h.sender_name,h.receiver_name,s.name AS sent_by,r.name AS received_by
            FROM portal.production_handoff h JOIN iam.user_account s ON s.id=h.sent_by
            LEFT JOIN iam.user_account r ON r.id=h.received_by WHERE h.batch_id=? AND h.node_key='transfer'
            """,id);
        if(handoff!=null){
            var transfer=Sql.view(handoff,"sent_at,received_at");
            if(source)transfer.putAll(Sql.view(handoff,"sender_name,sent_by"));
            if((boolean)batch.get("pack_visible"))transfer.putAll(Sql.view(handoff,"receiver_name,received_by"));
            result.put("handoff",transfer);
        }
        result.put("nodes",nodes(actor,id,(String)batch.get("route_code")));
        result.put("alerts",alerts(actor,id));
        return result;
    }

    /** 以路线为主表保留未开工节点。共用记录按节点键归组，不能按可能同名的工序归并。 */
    private List<Map<String,Object>> nodes(Actor actor,UUID batch,String route){
        var operations=records.operations(route);
        var forms=records.recordForms(batch,true);
        var points=quality.points(batch);
        var issues=work.issues(batch).stream().collect(Collectors.groupingBy(i->i.get("nodeKey")));
        var decisions=work.decisions(batch).stream().collect(Collectors.groupingBy(d->d.get("issueId")));
        var pauses=db.rows("""
            SELECT s.node_key,p.paused_at,p.resumed_at,p.reason,u.name AS paused_by,v.name AS resumed_by
            FROM portal.production_pause p JOIN portal.production_step_run s ON s.id=p.run_id
            JOIN iam.user_account u ON u.id=p.paused_by LEFT JOIN iam.user_account v ON v.id=p.resumed_by
            WHERE s.batch_id=? ORDER BY p.paused_at
            """,batch).stream().collect(Collectors.groupingBy(p->p.get("node_key"),Collectors.mapping(
                p->Sql.view(p,"paused_at,resumed_at,reason,paused_by,resumed_by"),Collectors.toList())));
        var documents=db.rows("""
            SELECT d.node_key,d.document_type,d.document_no,d.result,d.note,d.submitted_at,u.name AS recorder
            FROM portal.production_submission d JOIN iam.user_account u ON u.id=d.submitted_by
            WHERE d.batch_id=? ORDER BY d.submitted_at
            """,batch).stream().collect(Collectors.groupingBy(d->d.get("node_key"),Collectors.mapping(
                d->Sql.view(d,"document_type,document_no,result,note,submitted_at,recorder"),Collectors.toList())));
        return db.rows("""
            SELECT n.key,n.name,n.seq,n.stage,n.display_no,n.step_code,n.parameters,site.execution_site,
                   site.execution_site IN (SELECT workshop FROM portal.production_leader_workshops(?)) AS visible,
                   s.id AS run_id,s.state,s.started_at,s.ended_at,coalesce(s.equipment_snapshot,e.equipment) AS equipment_snapshot,
                   e.entered_at,u.name AS owner
            FROM portal.production_node n JOIN portal.production_route r ON r.code=n.route_code
            LEFT JOIN portal.production_step_run s ON s.batch_id=? AND s.node_key=n.key
            CROSS JOIN LATERAL (SELECT coalesce(s.execution_site,CASE WHEN n.stage='pack' THEN 'B15'
                WHEN n.stage='prod' THEN n.execution_site END,r.workshop) AS execution_site) site
            LEFT JOIN portal.production_duty d ON d.batch_id=? AND d.node_key=n.key
            LEFT JOIN iam.user_account u ON u.id=d.person_id
            LEFT JOIN LATERAL (
                SELECT x.equipment,min(x.changed_at) OVER () AS entered_at FROM portal.production_node_event x
                WHERE x.batch_id=? AND x.node_key=n.key ORDER BY x.batch_version DESC LIMIT 1
            ) e ON true
            WHERE n.route_code=? ORDER BY n.seq
            """,actor.userId(),batch,batch,batch,route).stream().map(row->{
                var node=Sql.view(row,"key,name,seq,stage,display_no,step_code,execution_site,visible");
                boolean visible=(boolean)row.get("visible");
                Object key=row.get("key");
                if(visible)node.putAll(Sql.view(row,"run_id,state,started_at,ended_at,equipment_snapshot,entered_at,owner,parameters"));
                node.put("operations",visible?operations.getOrDefault(key,List.of()):List.of());
                node.put("forms",visible?forms.getOrDefault(key,List.of()):List.of());
                node.put("quality",visible?points.getOrDefault(key,List.of()):List.of());
                node.put("pauses",visible?pauses.getOrDefault(key,List.of()):List.of());
                node.put("documents",visible?documents.getOrDefault(key,List.of()):List.of());
                var reports=visible?issues.getOrDefault(key,List.of()):List.<Map<String,Object>>of();
                node.put("issues",reports);
                node.put("decisions",reports.stream().flatMap(i->decisions.getOrDefault(i.get("id"),List.of()).stream()).toList());
                return node;
            }).toList();
    }

    /** 预警按原始读数及触发版本定位，已结案或读数已更正的记录仍保留当时触发值。 */
    private List<Map<String,Object>> alerts(Actor actor,UUID batch){
        return db.rows("""
            SELECT a.id,a.reading_id,a.rev,r.metric_id,s.node_key,m.name AS metric_name,a.status,a.direction,a.trigger_value::text,
                   a.unit,a.triggered_at,r.current_rev<>a.rev AS corrected,f.id AS follow_id,f.state AS follow_state,
                   x.action AS last_action,x.note AS last_note,x.operator,x.acted_at
            FROM portal.production_alert a JOIN portal.production_reading r ON r.id=a.reading_id
            JOIN portal.production_step_run s ON s.id=r.run_id JOIN portal.production_metric m ON m.id=r.metric_id
            JOIN portal.production_leader_workshops(?) sc ON sc.workshop=s.execution_site
            LEFT JOIN portal.production_follow_alert fa ON fa.alert_id=a.id
            LEFT JOIN portal.production_follow f ON f.id=fa.follow_id
            LEFT JOIN LATERAL (
                SELECT h.action,h.note,u.name AS operator,h.acted_at FROM portal.production_alert_action h
                JOIN iam.user_account u ON u.id=h.actor_id WHERE h.alert_id=a.id ORDER BY h.seq DESC LIMIT 1
            ) x ON true
            WHERE s.batch_id=? AND s.state<>'HISTORY' ORDER BY a.triggered_at DESC,a.id
            """,actor.userId(),batch).stream().map(row->Sql.view(row,
                "id,reading_id,rev,metric_id,node_key,metric_name,status,direction,trigger_value,unit,triggered_at,"+
                "corrected,follow_id,follow_state,last_action,last_note,operator,acted_at")).toList();
    }
}
