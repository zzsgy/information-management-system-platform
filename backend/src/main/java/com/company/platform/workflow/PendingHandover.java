package com.company.platform.workflow;

import com.company.platform.*;
import com.company.platform.archive.ArchiveAuthority;
import com.company.platform.storage.StorageBoundaries;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** 通用审批按单据改派，档案草稿只在原经办人无法登录时接管。两类交接均不修改角色或模板。 */
@Service
public class PendingHandover {
    private final Sql db;
    private final Commands commands;
    private final ArchiveAuthority authority;
    private final StorageBoundaries protection;

    public PendingHandover(Sql db, Commands commands, ArchiveAuthority authority, StorageBoundaries protection) {
        this.db = db;
        this.commands = commands;
        this.authority = authority;
        this.protection = protection;
    }

    /** 读取待办与历史时只返回定位业务所需的编号、部门或流程名，不授予审批正文及档案内容读取权。 */
    @Transactional(readOnly=true)
    public Map<String,Object> list(Actor actor, boolean archive, Map<String,String> query) {
        requireAccess(actor, archive);
        Inputs.only(query, "scope", "userId", "page", "pageSize", "keyword");
        UUID from = Inputs.nullableUuid(query.get("userId"));
        String scope = Inputs.choice(query.getOrDefault("scope", from == null || archive ? "attention" : "pending"),
                "attention", "history", "pending");
        if (archive && scope.equals("pending")) throw ApiFault.invalid("在任档案员请走档案交接");
        int page = Inputs.integer(query.get("page"), 1, 1, 100000);
        int size = Inputs.integer(query.get("pageSize"), 20, 1, 100);
        String keyword = query.getOrDefault("keyword","").trim();
        if (keyword.length() > 128) throw ApiFault.invalid("姓名或工号最多 128 个字符");
        boolean history = scope.equals("history");
        String source = history ? historySource(archive) : archive ? DRAFTS : APPROVALS;
        String filter = " FROM (" + source + ") work JOIN iam.user_account u ON u.id=work.from_user_id" +
                " WHERE (?::uuid IS NULL OR u.id=?) AND position(lower(?) in lower(concat_ws(' ',u.name,u.employee_no)))>0";
        if (!archive && scope.equals("attention")) filter += " AND (u.status<>'ACTIVE' OR u.password_setup_required)";
        long total = db.count("SELECT count(*)" + filter, from, from, keyword);
        String order = history ? "created_at DESC,work.event_id" : "created_at,work.id,work.step_position";
        String fields = "id,title,created_at,from_user_id,from_name,from_no,step_position" +
                (history ? ",event_id,to_name,to_no,operator_name,reason" : ",account_state,current_step,applicant,row_version");
        var rows = db.rows("""
                SELECT work.*,u.name AS from_name,u.employee_no AS from_no,
                  CASE WHEN u.status='ACTIVE' AND u.password_setup_required THEN 'SETUP' ELSE u.status END AS account_state
                """ + filter + " ORDER BY work." + order + " LIMIT ? OFFSET ?",from,from,keyword,size,(page-1)*size);
        return Sql.map("page",page,"pageSize",size,"total",total,"items",rows.stream().map(row->Sql.view(row,fields)).toList());
    }

    /** 当前及后续未办步骤都需交接，不能在上一节点驳回后继续改派。 */
    private static final String APPROVALS = """
            SELECT r.id,r.template_name AS title,r.created_at,r.current_step,s.position AS step_position,
                   s.approver_id AS from_user_id,a.name AS applicant
            FROM portal.approval_request r JOIN portal.approval_step s ON s.request_id=r.id
            JOIN iam.user_account a ON a.id=r.applicant_id
            WHERE r.state='PENDING' AND s.result IS NULL AND s.position>=r.current_step
            """;
    /** 在任者由原档案交接流程连同职责和待办移交。 */
    private static final String DRAFTS = """
            SELECT c.id,d.name AS title,c.created_at,c.row_version,u.id AS from_user_id,NULL::integer AS step_position
            FROM archive.catalog_change c JOIN iam.department d ON d.id=c.department_id
            JOIN iam.user_account u ON u.id=COALESCE(c.managed_by,c.created_by)
            WHERE c.state='DRAFT' AND u.status IN ('DISABLED','DEPARTED')
            """;

    /** 按独立权限读取对应交接历史，已完成或再次改派的单据也保留每次交接。 */
    private String historySource(boolean archive) {
        return """
                SELECT h.id AS event_id,h.created_at,h.from_user_id,h.step_position,h.reason,
                       t.name AS to_name,t.employee_no AS to_no,o.name AS operator_name,
                """ + (archive ? """
                       c.id,d.name AS title
                FROM iam.pending_work_handover h JOIN archive.catalog_change c ON c.id=h.draft_id
                JOIN iam.department d ON d.id=c.department_id
                """ : """
                       r.id,r.template_name AS title
                FROM iam.pending_work_handover h JOIN portal.approval_request r ON r.id=h.approval_id
                """) + """
                JOIN iam.user_account t ON t.id=h.to_user_id JOIN iam.user_account o ON o.id=h.operator_id
                """;
    }

    /** 按完整工号核对具名接手人；无权、停用、未设密或不具备相应目录维护权时不可选。 */
    public Map<String,Object> candidate(Actor actor, boolean archive, UUID id, String employeeNo) {
        requireAccess(actor, archive);
        var target = db.one("""
                SELECT id,name,employee_no FROM iam.user_account
                WHERE employee_no=? AND status='ACTIVE' AND NOT password_setup_required AND NOT it_shared_account
                """, employeeNo.trim());
        if (target == null) throw ApiFault.invalid("请填写已设密、在职的具名员工工号");
        UUID to = (UUID)target.get("id");
        if (archive) requireManager(id,to);
        else requireApprover(id,to);
        return Sql.view(target,"id,name,employee_no");
    }

    /** 本人再验证绑定实际单据，写事务中重新检查办理权、原办理人及接手人资格，失败时交接记录一同回滚。 */
    public Map<String,Object> transfer(Commands.Context ctx, boolean archive, UUID id, Map<String,Object> body) {
        Inputs.only(body, "fromUserId", "toUserId", "position", "reason");
        UUID from = Inputs.uuid(body.get("fromUserId")), to = Inputs.uuid(body.get("toUserId"));
        String reason = Inputs.text(body,"reason",1000);
        Integer position = archive ? null : Inputs.integer(body.get("position"),0,1,12);
        if (from.equals(to)) throw ApiFault.invalid("请选择另一位接手人");
        String action = archive ? "TAKE_OVER_CATALOG_DRAFT" : "REASSIGN_APPROVAL";
        return commands.run(ctx,body,archive ? "ARCHIVE_REVISION" : "APPROVAL_REQUEST",id,action,
                () -> requireAccess(ctx.actor(),archive), () -> {
            if (db.one("""
                    SELECT id FROM iam.user_account WHERE id=? AND status='ACTIVE'
                    AND NOT password_setup_required AND NOT it_shared_account FOR SHARE
                    """,to)==null) throw ApiFault.conflict("接手人已不可用，请重新选择");
            if (archive) {
                protection.requireWritable("ARCHIVE", action);
                var draft = db.required("""
                        SELECT c.row_version FROM archive.catalog_change c JOIN iam.user_account u ON u.id=COALESCE(c.managed_by,c.created_by)
                        WHERE c.id=? AND c.state='DRAFT' AND u.id=? AND u.status IN ('DISABLED','DEPARTED') FOR UPDATE OF c
                        """,id,from);
                Commands.version(ctx,draft);
                requireManager(id,to);
                db.update("UPDATE archive.catalog_change SET managed_by=?,row_version=row_version+1 WHERE id=?",to,id);
            } else {
                // 审批决定也先锁申请主单，保证已作出的决定不可被改写。
                db.required("SELECT id FROM portal.approval_request WHERE id=? AND state='PENDING' AND current_step<=? FOR UPDATE",id,position);
                requireApprover(id,to);
                if (db.update("""
                        UPDATE portal.approval_step SET approver_id=?
                        WHERE request_id=? AND position=? AND approver_id=? AND result IS NULL
                        """,to,id,position,from)!=1) throw ApiFault.conflict("审批节点已变化，请刷新后再改派");
            }
            db.update("""
                    INSERT INTO iam.pending_work_handover(id,approval_id,step_position,draft_id,from_user_id,to_user_id,operator_id,reason,request_id)
                    VALUES(?,?,?,?,?,?,?,?,?)
                    """,UUID.randomUUID(),archive?null:id,position,archive?id:null,from,to,ctx.actor().userId(),reason,ctx.request());
            return Sql.map("objectId",id);
        }, key -> Sql.map("objectId",key));
    }

    private void requireAccess(Actor actor, boolean archive) {
        if (archive) authority.requireSuper(actor,"ARCHIVE.CONFIG_MANAGE");
        else actor.require("PLATFORM.APPROVAL_REASSIGN");
    }

    /** 沿用流程编排的申请人回避和审批人不重复规则，限定到本张申请。 */
    private void requireApprover(UUID id, UUID to) {
        if (db.count("""
                SELECT count(*) FROM portal.approval_request r WHERE r.id=? AND r.state='PENDING' AND r.applicant_id<>?
                AND NOT EXISTS(SELECT 1 FROM portal.approval_step WHERE request_id=r.id AND approver_id=?)
                """,id,to,to)==0) throw ApiFault.conflict("请确认申请仍在审批中，接手人不能是申请人或本单已有审批人");
    }

    /** 草稿移交沿用已有部门范围和目录管理权限，不能临时赋予接手人档案权限。 */
    private void requireManager(UUID id, UUID to) {
        if (db.count("SELECT count(*) FROM archive.catalog_change WHERE id=? AND state='DRAFT' AND archive.catalog_manager(?,department_id)",id,to)==0)
            throw ApiFault.conflict("请确认草稿仍未送审，接手人须具备该部门的档案目录管理权限");
    }
}
