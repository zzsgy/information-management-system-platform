package com.company.platform;

import java.util.*;

/** 复用现有角色管理范围和审计事件，查询不会创建角色或改变员工会话。 */
final class AccessReview {
    private AccessReview() {}

    /** 旧事件按当前目录补全名称，只有新事件关联办理时的快照。 */
    static Map<String,Object> history(DirectoryService directory, Actor actor, Map<String,String> query) {
        directory.checkModule(actor, "PLATFORM", false);
        Inputs.only(query,"page","pageSize","userId","requestId","keyword","operator","module","action","dateFrom","dateTo");
        List<Object> args = new ArrayList<>();
        String filters = new ListConditions(query,args)
            .contains("keyword","target_name").contains("operator","concat(operator_name,' ',operator_number)")
            .choice("module","module","PLATFORM","DRIVE","ARCHIVE")
            .choice("action","action","ASSIGN_ROLES","ROLE_PERMISSIONS").dates("date","occurred_at").sql();
        if (query.containsKey("userId")) {
            filters += " AND action='ASSIGN_ROLES' AND resource_id=?";
            args.add(Inputs.uuid(query.get("userId")));
        }
        if (query.containsKey("requestId")) {
            filters += " AND request_id=?";
            args.add(Inputs.uuid(query.get("requestId")));
        }
        for (String module : List.of("ARCHIVE","DRIVE")) {
            if (!actor.actions().contains(module+".ROLES_MANAGE")) {
                filters += " AND module<>?";
                args.add(module);
            }
        }
        var params = new HashMap<>(query);
        params.put("sort","occurredAt:desc");
        return directory.page("""
            (SELECT a.id,a.action,a.occurred_at,a.module,a.request_id,a.resource_id,
                    u.name AS operator_name,u.employee_no AS operator_number,
                    coalesce(c.target_name,r.name,t.name||'（'||t.employee_no||'）') AS target_name,
                    c.changes::text AS changes,c.reason
             FROM ops.audit_event a LEFT JOIN iam.user_account u ON u.id=a.actor_id
             LEFT JOIN iam.authorization_change c ON c.event_id=a.id
             LEFT JOIN iam.user_account t ON a.resource_type='USER' AND t.id=a.resource_id
             LEFT JOIN iam.role r ON a.resource_type='ROLE' AND r.id=a.resource_id
             WHERE a.record_kind='BUSINESS_EVENT' AND a.result='SUCCEEDED'
               AND a.action IN ('ASSIGN_ROLES','ROLE_PERMISSIONS')) logs
            """," WHERE true"+filters,args,params,"occurredAt,id",row->{
            var item=Sql.view(row,"action,occurred_at,module,operator_name,operator_number,target_name,request_id,resource_id,reason");
            if (row.get("changes")!=null)
                item.put("changes",Crypto.JSON.readValue((String)row.get("changes"),List.class));
            return item;
        });
    }

    /** 模板显示将被刷新会话的任职名单，业务分工只显示有实际办理资格的员工。 */
    static Map<String,Object> holders(DirectoryService directory, Actor actor, Map<String,String> query) {
        directory.checkModule(actor,"PLATFORM",false);
        Inputs.only(query,"roleId","duty","keyword","page","pageSize");
        String source;
        List<Object> args=new ArrayList<>();
        if (query.containsKey("roleId")) {
            UUID roleId=Inputs.uuid(query.get("roleId"));
            directory.role(actor,roleId);
            args.add(roleId);
            source="""
                SELECT DISTINCT ur.user_id, (ur.valid_from<=now() AND (ur.valid_until IS NULL OR ur.valid_until>now())
                    AND r.status='ACTIVE') AS valid FROM iam.user_role ur JOIN iam.role r ON r.id=ur.role_id
                WHERE ur.role_id=? AND ur.state='ACTIVE'
                """;
        } else if ("IT_ADMIN".equals(query.get("duty"))) {
            source="SELECT id AS user_id,true AS valid FROM iam.user_account WHERE iam.system_administrator(id)";
        } else {
            args.add(Inputs.text(query,"duty",64));
            source="SELECT user_id,true AS valid FROM iam.duty_holder WHERE code=?";
        }
        String where=new ListConditions(query,args).contains("keyword","concat(name,' ',employee_no,' ',department)").sql();
        var params=new HashMap<>(query);
        params.put("sort","employeeNo:asc");
        return directory.page("""
            (SELECT u.id,u.name,u.employee_no,d.name AS department,u.status,u.password_setup_required,h.valid
             FROM iam.user_account u JOIN iam.department d ON d.id=u.department_id JOIN (
            """+source+") h ON u.id=h.user_id) members"," WHERE true"+where,args,params,"employeeNo,id",
            row->Sql.view(row,"id,name,employee_no,department,status,password_setup_required,valid"));
    }

    /** 在管理命令事务内核对分工人员。清空分工不会收回已有操作资格。 */
    static Map<String,Object> setContacts(Sql db,DirectoryService directory,UUID permission,UUID operator,Map<String,Object> body) {
        Inputs.only(body,"principal","alternate");
        UUID principal=Inputs.nullableUuid(body.get("principal")),alternate=Inputs.nullableUuid(body.get("alternate"));
        if (alternate!=null && (principal==null || alternate.equals(principal)))
            throw ApiFault.invalid("请先选择主办人，备份人员须与主办人不同");
        var duty=directory.duties().stream().filter(row->permission.equals(row.get("id"))).findFirst().orElseThrow(ApiFault::hidden);
        for (UUID user : Arrays.asList(principal,alternate)) {
            if (user!=null && db.count("SELECT count(*) FROM iam.duty_holder WHERE code=? AND user_id=?",duty.get("code"),user)==0)
                throw ApiFault.conflict("所选员工已不具备此项职责，请刷新名单");
        }
        db.update("""
            INSERT INTO iam.duty_contact(permission_id,principal,alternate,changed_by) VALUES(?,?,?,?)
            ON CONFLICT (permission_id) DO UPDATE SET principal=excluded.principal,alternate=excluded.alternate,
                changed_by=excluded.changed_by,changed_at=now()
            """,permission,principal,alternate,operator);
        return Sql.map("objectId",permission,"state","SUCCEEDED");
    }
}
