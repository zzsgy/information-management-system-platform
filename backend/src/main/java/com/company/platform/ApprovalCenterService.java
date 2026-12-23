package com.company.platform;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** 通用审批模板、申请及逐级办理；只访问平台审批表和账号目录。 */
@Service
public class ApprovalCenterService {
    /** 申请写入和节点推进共享身份锁与事务。 */
    private final Sql db;
    private final IdentityService identity;

    public ApprovalCenterService(Sql db, IdentityService identity) {
        this.db = db;
        this.identity = identity;
    }

    /** 任一管理范围允许新建，删除能力独立于管理范围。 */
    public void requireAdmin(Actor actor) {
        if (actor.setupRequired() || !(actor.actions().contains("PLATFORM.APPROVAL_MANAGE_ALL") ||
                actor.actions().contains("PLATFORM.APPROVAL_MANAGE_OWN"))) throw ApiFault.denied();
    }

    /** 读取创建人和版本，仅本人职责不能越过创建人边界。 */
    private Map<String,Object> managed(Actor actor, UUID id, boolean delete) {
        requireAdmin(actor);
        if (delete) actor.require("PLATFORM.APPROVAL_DELETE");
        return db.required("""
            SELECT created_by,row_version,deleted_at FROM portal.approval_template
            WHERE id=? AND (created_by=? OR ?)
            """,id,actor.userId(),actor.actions().contains("PLATFORM.APPROVAL_MANAGE_ALL"));
    }

    /** 编辑器只向可管理该流程的账号展示有序人员明细。 */
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Object editor(Actor actor, UUID id) {
        var row = managed(actor,id,false);
        if (row.get("deleted_at")!=null) throw ApiFault.hidden();
        var result=db.required("SELECT name,instructions FROM portal.approval_template WHERE id=?",id);
        result.put("version",row.get("row_version"));
        result.put("people",db.rows("""
            SELECT u.id,u.name,u.employee_no FROM portal.approval_template_step s JOIN iam.user_account u ON u.id=s.approver_id
            WHERE template_id=? ORDER BY position
            """,id).stream().map(p->Sql.view(p,"id,name,employee_no")).toList());
        return result;
    }

    /** 按准确工号选择在职审批人，只返回确认身份所需的信息。 */
    public Object person(Actor actor, String number) {
        requireAdmin(actor);
        var person = db.one("SELECT id,name,employee_no FROM iam.user_account WHERE employee_no=? AND status='ACTIVE'", number.trim());
        if (person == null) throw ApiFault.invalid("未找到该工号的在职员工");
        return Sql.view(person, "id,name,employee_no");
    }

    /** 流程发布后所有员工可看见名称、填写说明以及从前至后的办理人。 */
    public Object templates(Actor actor, UUID approverId) {
        if (approverId != null) requireAdmin(actor);
        return db.rows("""
            SELECT t.id,t.name,t.instructions,t.row_version AS version,(? OR (? AND t.created_by=?)) AS manageable,ARRAY(SELECT u.name FROM portal.approval_template_step s
                JOIN iam.user_account u ON u.id=s.approver_id WHERE s.template_id=t.id ORDER BY s.position) AS approvers,
                EXISTS(SELECT 1 FROM portal.approval_template_step s JOIN iam.user_account u ON u.id=s.approver_id
                       WHERE s.template_id=t.id AND u.status<>'ACTIVE') AS unavailable
            FROM portal.approval_template t WHERE t.deleted_at IS NULL
              AND (?::uuid IS NULL OR ((? OR t.created_by=?) AND EXISTS (
                  SELECT 1 FROM portal.approval_template_step s WHERE s.template_id=t.id AND s.approver_id=?)))
            ORDER BY t.created_at DESC,t.id
            """,actor.actions().contains("PLATFORM.APPROVAL_MANAGE_ALL"),actor.actions().contains("PLATFORM.APPROVAL_MANAGE_OWN"),actor.userId(),
                approverId,actor.actions().contains("PLATFORM.APPROVAL_MANAGE_ALL"),actor.userId(),approverId);
    }

    /** 在统一管理命令事务内校验节点和同名模板；任一步无效则整单回滚。 */
    @Transactional
    public Map<String,Object> create(Actor actor, Map<String,Object> body) {
        requireAdmin(actor);
        Inputs.only(body,"name","instructions","approvers");
        UUID id = UUID.randomUUID();
        if (db.update("""
            INSERT INTO portal.approval_template(id,name,instructions,created_by) VALUES(?,?,?,?)
            ON CONFLICT(name) WHERE deleted_at IS NULL DO NOTHING
            """,id,Inputs.text(body,"name",80),Inputs.text(body,"instructions",2000),actor.userId())!=1)
            throw ApiFault.conflict("已有同名流程");
        writeSteps(id,body);
        return Sql.map("id",id);
    }

    /** 由命令事务锁定身份，校验版本后更新；申请实例的节点快照不参与模板变更。 */
    @Transactional
    public Map<String,Object> change(Commands.Context ctx, UUID id, Map<String,Object> body, boolean delete) {
        var template = managed(ctx.actor(),id,delete);
        Commands.version(ctx,template);
        if(template.get("deleted_at")!=null) throw ApiFault.conflict("流程已删除");
        if(delete) {
            Inputs.only(body);
            db.update("UPDATE portal.approval_template SET deleted_at=now(),row_version=row_version+1 WHERE id=?",id);
        } else {
            Inputs.only(body,"name","instructions","approvers");
            String name=Inputs.text(body,"name",80);
            if(db.count("SELECT count(*) FROM portal.approval_template WHERE id<>? AND name=? AND deleted_at IS NULL",id,name)>0)
                throw ApiFault.conflict("已有同名流程");
            db.update("UPDATE portal.approval_template SET name=?,instructions=?,row_version=row_version+1 WHERE id=?",name,Inputs.text(body,"instructions",2000),id);
            db.update("DELETE FROM portal.approval_template_step WHERE template_id=?",id);
            writeSteps(id,body);
        }
        return Sql.map("id",id);
    }

    /** 命令回执只重读当前操作者仍有管理权的对象。 */
    public Map<String,Object> receipt(Actor actor, UUID id, boolean delete) {
        managed(actor,id,delete);
        return Sql.map("id",id);
    }

    /** 创建与修改流程共用人数、重复人员、在职状态检查和节点排序。 */
    private void writeSteps(UUID id, Map<String,Object> body) {
        if (!(body.get("approvers") instanceof List<?> list) || list.isEmpty() || list.size()>12)
            throw ApiFault.invalid("请选择 1 至 12 名审批人");
        var people = list.stream().map(Inputs::uuid).toList();
        if (new HashSet<>(people).size()!=people.size()) throw ApiFault.invalid("审批人不能重复");
        for (int i=0; i<people.size(); i++) {
            if (db.update("""
                INSERT INTO portal.approval_template_step(template_id,position,approver_id)
                SELECT ?,?,id FROM iam.user_account WHERE id=? AND status='ACTIVE'
                """,id,i+1,people.get(i))!=1) throw ApiFault.invalid("有审批人已停用，请重新选择");
        }
    }

    /** 发起申请时快照办理顺序。同一账号重复提交相同编号返回原申请，修改载荷则冲突。 */
    @Transactional
    public Object submit(Actor actor, UUID id, Map<String,Object> body) {
        identity.lockActor(actor);
        Inputs.only(body,"templateId","subject","details","version");
        UUID template = Inputs.uuid(body.get("templateId"));
        String subject = Inputs.text(body,"subject",120);
        String details = Inputs.text(body,"details",3000);
        var current = db.required("SELECT name,row_version,deleted_at FROM portal.approval_template WHERE id=? FOR SHARE",template);
        if (db.update("""
            INSERT INTO portal.approval_request(id,template_id,applicant_id,subject,details,template_name)
            VALUES(?,?,?,?,?,?) ON CONFLICT(id) DO NOTHING
            """,id,template,actor.userId(),subject,details,current.get("name"))==0) {
            var prior = db.required("SELECT template_id,subject,details FROM portal.approval_request WHERE id=? AND applicant_id=?",id,actor.userId());
            if (!template.equals(prior.get("template_id")) || !subject.equals(prior.get("subject")) || !details.equals(prior.get("details")))
                throw ApiFault.conflict("此申请编号已提交其他内容");
            return Sql.map("id",id);
        }
        if (current.get("deleted_at")!=null) throw ApiFault.conflict("此流程已删除，请重新选择");
        if (body.containsKey("version") && !current.get("row_version").equals(Inputs.integer(body.get("version"),0,1,Integer.MAX_VALUE)))
            throw ApiFault.conflict("流程已更新，请重新选择并确认审批人");
        var steps = db.rows("""
            SELECT s.position,s.approver_id,u.status FROM portal.approval_template_step s
            JOIN iam.user_account u ON u.id=s.approver_id WHERE s.template_id=? ORDER BY s.position
            """,template);
        for (var step : steps) {
            if (!"ACTIVE".equals(step.get("status"))) throw ApiFault.conflict("流程包含已停用的审批人，请联系管理员发布新流程");
            if (actor.userId().equals(step.get("approver_id"))) throw ApiFault.conflict("申请人不能审批自己的申请，请选择其他流程");
            db.update("INSERT INTO portal.approval_step(request_id,position,approver_id) VALUES(?,?,?)",id,step.get("position"),step.get("approver_id"));
        }
        return Sql.map("id",id);
    }

    /** 各页签在数据库按本人身份筛选，返回一页和是否还有下页。 */
    public Object requests(Actor actor, String scope, int page) {
        if (page<1) throw ApiFault.invalid("页码必须大于零");
        String predicate = switch(scope) {
            case "mine" -> "r.applicant_id=?";
            case "pending" -> "r.state='PENDING' AND EXISTS (SELECT 1 FROM portal.approval_step s WHERE s.request_id=r.id AND s.position=r.current_step AND s.approver_id=?)";
            case "handled" -> "EXISTS (SELECT 1 FROM portal.approval_step s WHERE s.request_id=r.id AND s.result IS NOT NULL AND s.approver_id=?)";
            default -> throw ApiFault.invalid("未知的申请范围");
        };
        var rows = db.rows("""
            SELECT r.id,r.subject,r.state,r.created_at,r.template_name AS template,u.name AS applicant
            FROM portal.approval_request r JOIN portal.approval_template t ON t.id=r.template_id
            JOIN iam.user_account u ON u.id=r.applicant_id WHERE
            """ + predicate + " ORDER BY r.created_at DESC,r.id LIMIT 16 OFFSET ?", actor.userId(),(page-1L)*15);
        return Sql.map("items",rows.stream().limit(15).map(r->Sql.view(r,"id,subject,state,created_at,template,applicant")).toList(),"hasNext",rows.size()>15);
    }

    /** 详情限申请人和指定审批人。以同一事务快照返回办理进度与当前可执行动作。 */
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Object detail(Actor actor, UUID id) {
        var request = db.required("""
            SELECT r.subject,r.details,r.state,r.current_step,r.created_at,r.template_name AS template,u.name AS applicant
            FROM portal.approval_request r JOIN portal.approval_template t ON t.id=r.template_id
            JOIN iam.user_account u ON u.id=r.applicant_id WHERE r.id=? AND
            (r.applicant_id=? OR EXISTS(SELECT 1 FROM portal.approval_step s WHERE s.request_id=r.id AND s.approver_id=?))
            """,id,actor.userId(),actor.userId());
        var steps = db.rows("""
            SELECT s.position,u.name,s.note,s.result,s.decided_at,s.approver_id=? AS assigned
            FROM portal.approval_step s JOIN iam.user_account u ON u.id=s.approver_id
            WHERE s.request_id=? ORDER BY s.position
            """,actor.userId(),id);
        var result = Sql.view(request,"subject,details,state,current_step,created_at,template,applicant");
        result.put("id",id);
        result.put("steps",steps.stream().map(s->Sql.view(s,"position,name,note,result,decided_at")).toList());
        result.put("canDecide","PENDING".equals(request.get("state")) && steps.stream().anyMatch(
                s->s.get("position").equals(request.get("current_step")) && Boolean.TRUE.equals(s.get("assigned"))));
        return result;
    }

    /** 锁定申请后核验节点归属及顺序；相同决定可重试，驳回或最后一人通过即结束。 */
    @Transactional
    public Object decide(Actor actor, UUID id, int position, Map<String,Object> body) {
        identity.lockActor(actor);
        Inputs.only(body,"result","note");
        String result = Inputs.choice(body.get("result"),"APPROVED","REJECTED");
        var raw = body.getOrDefault("note","");
        if (!(raw instanceof String text) || text.length()>1000) throw ApiFault.invalid("审批意见最多 1000 字");
        String note = text.trim();
        var request = db.required("SELECT state,current_step FROM portal.approval_request WHERE id=? FOR UPDATE",id);
        var step = db.required("SELECT result,note FROM portal.approval_step WHERE request_id=? AND position=? AND approver_id=?",id,position,actor.userId());
        if (result.equals(step.get("result")) && note.equals(step.get("note"))) return Sql.map("id",id);
        if (!"PENDING".equals(request.get("state")) || !Objects.equals(position,request.get("current_step")) || step.get("result")!=null)
            throw ApiFault.conflict("此节点当前不能办理，请刷新进度");
        db.update("UPDATE portal.approval_step SET result=?,note=?,decided_at=now() WHERE request_id=? AND position=?",result,note,id,position);
        boolean advance = result.equals("APPROVED") && db.count("SELECT count(*) FROM portal.approval_step WHERE request_id=? AND position=?",id,position+1)==1;
        db.update("UPDATE portal.approval_request SET state=?,current_step=? WHERE id=?",advance?"PENDING":result,advance?position+1:position,id);
        return Sql.map("id",id);
    }
}
