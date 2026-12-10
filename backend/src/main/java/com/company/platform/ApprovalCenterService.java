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

    /** 仅已完成设密的平台 IT 管理员可配置流程或查询审批人。 */
    public void requireAdmin(Actor actor) {
        if (!actor.systemAdministrator()) throw ApiFault.denied();
    }

    /** 按准确工号选择在职审批人，只返回确认身份所需的信息。 */
    public Object person(Actor actor, String number) {
        requireAdmin(actor);
        var person = db.one("SELECT id,name,employee_no FROM iam.user_account WHERE employee_no=? AND status='ACTIVE'", number.trim());
        if (person == null) throw ApiFault.invalid("未找到该工号的在职员工");
        return Sql.view(person, "id,name,employee_no");
    }

    /** 流程发布后所有员工可看见名称、填写说明以及从前至后的办理人。 */
    public Object templates() {
        return db.rows("""
            SELECT t.id,t.name,t.instructions,ARRAY(SELECT u.name FROM portal.approval_template_step s
                JOIN iam.user_account u ON u.id=s.approver_id WHERE s.template_id=t.id ORDER BY s.position) AS approvers
            FROM portal.approval_template t ORDER BY t.created_at DESC,t.id
            """);
    }

    /** 在统一管理命令事务内校验节点和同名模板；任一步无效则整单回滚。 */
    public Map<String,Object> create(Actor actor, Map<String,Object> body) {
        Inputs.only(body, "name", "instructions", "approvers");
        String name = Inputs.text(body, "name", 80);
        String instructions = Inputs.text(body, "instructions", 2000);
        if (!(body.get("approvers") instanceof List<?> list) || list.isEmpty() || list.size()>12)
            throw ApiFault.invalid("请选择 1 至 12 名审批人");
        var people = list.stream().map(Inputs::uuid).toList();
        if (new HashSet<>(people).size()!=people.size()) throw ApiFault.invalid("审批人不能重复");
        UUID id = UUID.randomUUID();
        if (db.update("INSERT INTO portal.approval_template(id,name,instructions,created_by) VALUES(?,?,?,?) ON CONFLICT(name) DO NOTHING",
                id,name,instructions,actor.userId())!=1) throw ApiFault.conflict("已有同名流程");
        for (int i=0; i<people.size(); i++) {
            if (db.update("""
                INSERT INTO portal.approval_template_step(template_id,position,approver_id)
                SELECT ?,?,id FROM iam.user_account WHERE id=? AND status='ACTIVE'
                """,id,i+1,people.get(i))!=1) throw ApiFault.invalid("有审批人已停用，请重新选择");
        }
        return Sql.map("id",id);
    }

    /** 发起申请时快照办理顺序。同一账号重复提交相同编号返回原申请，修改载荷则冲突。 */
    @Transactional
    public Object submit(Actor actor, UUID id, Map<String,Object> body) {
        identity.lockActor(actor);
        Inputs.only(body,"templateId","subject","details");
        UUID template = Inputs.uuid(body.get("templateId"));
        String subject = Inputs.text(body,"subject",120);
        String details = Inputs.text(body,"details",3000);
        db.required("SELECT id FROM portal.approval_template WHERE id=?",template);
        if (db.update("""
            INSERT INTO portal.approval_request(id,template_id,applicant_id,subject,details)
            VALUES(?,?,?,?,?) ON CONFLICT(id) DO NOTHING
            """,id,template,actor.userId(),subject,details)==0) {
            var prior = db.required("SELECT template_id,subject,details FROM portal.approval_request WHERE id=? AND applicant_id=?",id,actor.userId());
            if (!template.equals(prior.get("template_id")) || !subject.equals(prior.get("subject")) || !details.equals(prior.get("details")))
                throw ApiFault.conflict("此申请编号已提交其他内容");
            return Sql.map("id",id);
        }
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
            SELECT r.id,r.subject,r.state,r.created_at,t.name AS template,u.name AS applicant
            FROM portal.approval_request r JOIN portal.approval_template t ON t.id=r.template_id
            JOIN iam.user_account u ON u.id=r.applicant_id WHERE
            """ + predicate + " ORDER BY r.created_at DESC,r.id LIMIT 16 OFFSET ?", actor.userId(),(page-1L)*15);
        return Sql.map("items",rows.stream().limit(15).map(r->Sql.view(r,"id,subject,state,created_at,template,applicant")).toList(),"hasNext",rows.size()>15);
    }

    /** 详情限申请人和指定审批人。以同一事务快照返回办理进度与当前可执行动作。 */
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Object detail(Actor actor, UUID id) {
        var request = db.required("""
            SELECT r.subject,r.details,r.state,r.current_step,r.created_at,t.name AS template,u.name AS applicant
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
