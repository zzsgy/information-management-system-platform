package com.company.platform.production;

import com.company.platform.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Component;

import static com.company.platform.Inputs.*;
import static com.company.platform.production.ProductionRecords.time;
import static com.company.platform.production.ProductionRecords.version;

/** 生产段以后的节点按建批路线顺序办理。分装交接始终属于原批次。 */
@Component
class ProductionDelivery {
    private final Sql db;
    private final ProductionWork work;
    ProductionDelivery(Sql db, ProductionWork work) { this.db=db; this.work=work; }

    /** transfer 是唯一需要两方在同一节点分别记账的环节。接收前不能展开后续分装。 */
    private Map<String,Object> state(Actor actor,UUID batch,boolean lock) {
        var row=db.required("""
            SELECT b.version,b.route_code,b.node_key,b.qc_submission_id,r.workshop,c.stage AS current_stage,
                   run.state,run.ended_at,run.started_at,h.sent_at,h.received_at,h.sender_name,h.receiver_name,
                   su.name AS sent_by,ru.name AS received_by,n.key,n.name,n.stage,
                   d.person_id,cd.person_id AS current_owner
            FROM portal.production_batch b JOIN portal.production_route r ON r.code=b.route_code
            JOIN portal.production_node c ON c.route_code=r.code AND c.key=b.node_key
            LEFT JOIN portal.production_step_run run ON run.batch_id=b.id AND run.node_key=c.key
            LEFT JOIN portal.production_handoff h ON h.batch_id=b.id AND h.node_key='transfer'
            LEFT JOIN iam.user_account su ON su.id=h.sent_by LEFT JOIN iam.user_account ru ON ru.id=h.received_by
            LEFT JOIN portal.production_node n ON n.route_code=r.code AND n.seq=c.seq+1
            LEFT JOIN portal.production_duty d ON d.batch_id=b.id AND d.node_key=n.key
            LEFT JOIN portal.production_duty cd ON cd.batch_id=b.id AND cd.node_key=c.key
            WHERE b.id=? AND b.entry_mode='STRUCTURED' AND b.data_origin='ONLINE' AND NOT b.is_sample
            """+(lock?" FOR UPDATE OF b":""),batch);
        String key=(String)row.get("key"), site=(String)row.get("workshop");
        boolean cross="B33".equals(site), waiting=row.get("sent_at")!=null && row.get("received_at")==null;
        boolean send="transfer".equals(key) && cross;
        boolean receive=waiting || "transfer".equals(key) && !cross;
        boolean pack="pack".equals(row.get("stage"));
        boolean ready=waiting || key!=null && !"prod".equals(row.get("stage")) &&
            ("CLOSED".equals(row.get("state")) || "qc".equals(row.get("node_key")) && row.get("qc_submission_id")!=null);
        boolean b15=work.entry(actor,"B15");
        // 建批时各节点默认归批次负责人。不能凭这份默认分工让 B33 同时代表 B15 接收。
        boolean allowed;
        if(send)allowed=actor.userId().equals(row.get("current_owner")) || work.entry(actor,"B33");
        else if(cross && (pack || waiting))allowed=b15;
        else allowed=actor.userId().equals(row.get("person_id")) || pack && b15 || "qc".equals(key) && work.entry(actor,site);
        row.put("action",send?"SEND":receive?"RECEIVE":"ADVANCE");
        row.put("allowed",allowed && actor.actions().contains(Production.SUBMIT));
        row.put("ready",ready);
        if(waiting){row.put("key","transfer");row.put("name","B15 分装间接收");}
        return row;
    }

    /** 对岗位返回下一项手续。交接双方姓名仅供本批经办岗位或对应中控查看。 */
    Map<String,Object> view(Actor actor,UUID batch) {
        var row=state(actor,batch,false);
        var view=Sql.view(row,"key,name,stage,workshop,action,allowed,ready,version");
        if(row.get("sent_at")!=null && (actor.systemAdministrator() || actor.actions().contains(Production.SUBMIT) &&
            (actor.userId().equals(work.duty(batch,"transfer")) || work.entry(actor,"B15") || work.entry(actor,"B33")
            || db.one("SELECT 1 FROM portal.production_handoff WHERE batch_id=? AND sent_by=?",batch,actor.userId())!=null)))
            view.put("handoff",Sql.view(row,"sent_at,received_at,sender_name,receiver_name,sent_by,received_by"));
        return view;
    }

    /** 办理真实发生的节点，执行时间不得倒置。QA 放行和仓库入库须分别登记凭据。 */
    UUID advance(Actor actor,UUID batch,String action,Map<String,Object> body) {
        only(body,"nodeKey","batchVersion","occurredAt","personName","documentNo");
        var row=state(actor,batch,true);
        String key=text(body,"nodeKey",40);
        if(!action.equals(row.get("action")) || !key.equals(row.get("key")) || !Boolean.TRUE.equals(row.get("ready")))
            throw ApiFault.conflict("请按本批路线依次办理，核对上一步及全检确认状态");
        if(!Boolean.TRUE.equals(row.get("allowed")))throw ApiFault.denied();
        version(body,"batchVersion",row.get("version"));
        work.requireProgress(batch);
        Timestamp at=time(body,"occurredAt");
        String person=text(body,"personName",100);
        String previous=(String)(row.get("ended_at")!=null?row.get("ended_at"):row.get("started_at"));
        if(at.toInstant().isBefore(Instant.parse(previous)))throw ApiFault.invalid("办理时间不能早于上一环节");
        boolean send=action.equals("SEND"), receive=action.equals("RECEIVE"), qc=key.equals("qc");
        if(receive && row.get("sent_at")!=null){
            db.update("""
                UPDATE portal.production_handoff SET received_at=?,receiver_name=?,received_by=?,version=version+1
                WHERE batch_id=? AND node_key='transfer'
                """,at,person,actor.userId(),batch);
            db.update("UPDATE portal.production_step_run SET state='CLOSED',ended_at=?,version=version+1 WHERE batch_id=? AND node_key='transfer'",at,batch);
            db.update("UPDATE portal.production_batch SET version=version+1,updated_at=clock_timestamp() WHERE id=?",batch);
            return batch;
        }
        String document=Set.of("release","stored").contains(key)?text(body,"documentNo",120):ProductionWork.optional(body,"documentNo",120);
        if(key.equals("release")){
            if(db.one("""
                SELECT 1 FROM portal.production_test_round t WHERE t.batch_id=? AND t.finished_at>?
                AND t.run_id=(SELECT id FROM portal.production_step_run WHERE batch_id=? AND node_key='qc')
                UNION ALL SELECT 1 FROM portal.production_test_request q JOIN portal.production_step_run s ON s.id=q.run_id
                WHERE s.batch_id=? AND s.node_key='qc' AND q.sent_at>?
                """,batch,at,batch,batch,at)!=null)throw ApiFault.invalid("放行时间不能早于成品送检或检验完成时间");
            db.update("UPDATE portal.production_step_run SET state='CLOSED',ended_at=?,version=version+1 WHERE batch_id=? AND node_key='qc'",at,batch);
        }
        boolean open=send || qc;
        String site="pack".equals(row.get("stage"))?"B15":(String)row.get("workshop");
        db.update("""
            INSERT INTO portal.production_step_run(id,batch_id,route_code,node_key,execution_site,state,started_at,ended_at)
            VALUES(?,?,?,?,?,?,?,?)
            """,UUID.randomUUID(),batch,row.get("route_code"),key,site,open?"OPEN":"CLOSED",at,open?null:at);
        if(send){
            db.update("INSERT INTO portal.production_handoff(batch_id,node_key,sent_by,sent_at,sender_name) VALUES(?,'transfer',?,?,?)",
                batch,actor.userId(),at,person);
        }else{
            // B15 自产只记接收凭据，不虚构 B33 移交方。
            db.update("""
                INSERT INTO portal.production_submission(id,batch_id,node_key,document_type,document_no,result,note,submitted_by)
                VALUES(?,?,?,?,?,'',?,?)
                """,UUID.randomUUID(),batch,key,row.get("name"),document,"实际经办人："+person,actor.userId());
        }
        if(qc){
            // 老版本产品也有公共 qc 节点。按版本补齐共用的全检请验点，不给旧批次补写业务数据。
            db.update("""
                INSERT INTO portal.production_form(id,route_code,node_key,code,name,sort_order)
                VALUES(gen_random_uuid(),?,'qc','FINAL','成品全检',1) ON CONFLICT DO NOTHING
                """,row.get("route_code"));
            db.update("""
                INSERT INTO portal.production_test_point(id,form_id,code,name)
                SELECT gen_random_uuid(),id,'FINAL','成品全检' FROM portal.production_form
                WHERE route_code=? AND node_key='qc' AND code='FINAL' ON CONFLICT DO NOTHING
                """,row.get("route_code"));
        }
        db.update("UPDATE portal.production_batch SET node_key=?,equipment='',version=version+1,updated_at=clock_timestamp() WHERE id=?",key,batch);
        Production.recordNodeEvent(db,actor,batch);
        return batch;
    }
}
