package com.company.platform;

import java.util.*;

/** 公盘诊断复用业务鉴权函数，仅解释授权，不读取文件正文或签发下载地址。 */
final class DriveDiagnosis {
    private DriveDiagnosis() {}

    /** 管理员须有公盘授权和查看资格。直接传入不可见的对象编号也不会暴露名称。 */
    static Map<String,Object> query(Sql db,DirectoryService directory,Actor actor,Map<String,String> query) {
        directory.checkModule(actor,"DRIVE",false);
        actor.require("DRIVE.ACCESS");
        Inputs.only(query,"type","keyword","resourceId","userId","page");
        boolean file=Inputs.choice(query.get("type"),"DOCUMENT","FOLDER").equals("DOCUMENT");
        int page=Inputs.integer(query.get("page"),1,1,100000);
        String match=file ? "drive.can_document" : "drive.can_folder";
        String resource=file ? """
                SELECT id,folder_id,name,collaboration_enabled,publishing_department_id FROM drive.document
                WHERE status='ACTIVE' AND EXISTS (
                    SELECT FROM drive.document_version v JOIN storage.object o ON o.id=v.object_id AND o.state='READY'
                    WHERE v.document_id=drive.document.id AND v.id=drive.document.current_version_id)
                """ : "SELECT id,id AS folder_id,name FROM drive.folder WHERE state='ACTIVE'";
        String visible=resource+" AND "+match+"(?,id,'VIEW')";
        var args=new ArrayList<Object>();
        args.add(actor.userId());
        if (!query.containsKey("resourceId")) {
            String filter=new ListConditions(query,args).contains("keyword","name").sql();
            args.add((page-1)*20);
            args.addFirst(actor.userId());
            var results=db.rows("""
                SELECT r.id,r.name,f.zone,d.name AS department,
                       CASE WHEN drive.can_folder(?,p.id,'VIEW') THEN p.name END AS parent
                FROM (
                """+visible+filter+" ORDER BY name,id LIMIT 21 OFFSET ?) r JOIN drive.folder f ON f.id=r.folder_id "+
                "LEFT JOIN drive.folder p ON p.id="+(file?"f.id":"f.parent_id")+" LEFT JOIN iam.department d ON d.id=f.department_id ORDER BY r.name,r.id",
                args.toArray());
            return Sql.map("items",results.stream().limit(20).toList(),"hasNext",results.size()>20);
        }
        UUID id=Inputs.uuid(query.get("resourceId"));
        var selected=db.required(visible+" AND id=?",actor.userId(),id);
        UUID folder=(UUID)selected.get("folder_id");
        args.clear();
        String filter;
        if (query.containsKey("userId")) {
            filter=" AND u.id=?";
            args.add(Inputs.uuid(query.get("userId")));
        } else {
            // 反查先在数据库按可查看资格过滤，再切页；正查保留未获权员工及原因。
            filter=" AND iam.action_enabled(u.id,'DRIVE.ACCESS') AND "+match+"(u.id,?,'VIEW')";
            args.add(id);
        }
        filter+=new ListConditions(query,args).contains("keyword","concat(u.name,' ',u.employee_no,' ',d.name)").sql();
        args.add((page-1)*20);
        Collections.addAll(args,folder,id,folder,selected.get("publishing_department_id"),file?id:null);
        // 允许与否直接取公盘业务函数。附加的当前委托和个人记录只用于解释，不能单独授予操作能力。
        var people=db.rows("""
            WITH people AS MATERIALIZED (
                SELECT u.id,u.name,u.employee_no,d.name AS department,u.department_id,u.password_setup_required,
                       iam.action_enabled(u.id,'DRIVE.ACCESS') AS access,iam.system_administrator(u.id) AS platform_it
                FROM iam.user_account u JOIN iam.department d ON d.id=u.department_id
                WHERE u.status='ACTIVE'
            """+filter+"""
                ORDER BY u.employee_no,u.id LIMIT 21 OFFSET ?
            ), path AS MATERIALIZED (SELECT id,department_id,zone FROM drive.active_path(?))
            SELECT u.*,a.action,u.access AND %s(u.id,?,a.action) AS allowed,f.zone,
                   u.department_id=f.department_id AS own_department,
                   drive.scope_allows(u.id,f.id,a.action) AS in_scope,
                   drive.scope_allows(u.id,f.id,'VIEW') AS listed,
                   drive.manager_scope(u.id,f.id,a.action) AS delegated,
                   grants.*
            FROM people u CROSS JOIN unnest(ARRAY['VIEW','DOWNLOAD','%s']) WITH ORDINALITY a(action,n)
            JOIN path f ON f.id=?
            CROSS JOIN LATERAL (
                SELECT bool_or(g.effect='DENY' AND g.resource_type='DOCUMENT') AS file_denied,
                       bool_or(g.effect='DENY' AND g.resource_type='FOLDER') AS folder_denied,
                       bool_or(g.effect='DENY' AND g.action='VIEW' AND g.resource_type='DOCUMENT') AS file_view_denied,
                       bool_or(g.effect='DENY' AND g.action='VIEW' AND g.resource_type='FOLDER') AS folder_view_denied,
                       bool_or(g.effect='ALLOW' AND g.resource_type='DOCUMENT' AND g.action=a.action
                            AND d.id IS NOT NULL AND d.department_id=?) AS file_grant,
                       bool_or(g.effect='ALLOW' AND g.resource_type='FOLDER' AND g.action=a.action
                            AND d.id IS NOT NULL AND d.department_id=f.department_id) AS folder_grant
                FROM drive.resource_grant g LEFT JOIN drive.delegation d ON d.id=g.delegation_id
                    AND d.state='ACTIVE' AND a.action=ANY(d.allowed_actions) AND d.folder_id IN (SELECT id FROM path)
                WHERE g.subject_id=u.id AND g.state='ACTIVE'
                  AND (g.action=a.action OR (g.action='VIEW' AND a.action IN ('DOWNLOAD','EDIT')))
                  AND ((g.resource_type='DOCUMENT' AND g.resource_id=?) OR
                       (g.resource_type='FOLDER' AND g.resource_id IN (SELECT id FROM path)))
            ) grants
            ORDER BY u.employee_no,u.id,a.n
            """.formatted(match,file?"EDIT":"UPLOAD"),
            args.toArray());
        var rows=new LinkedHashMap<Object,Map<String,Object>>();
        for (var row : people) {
            var person=rows.computeIfAbsent(row.get("id"),key->Sql.view(row,"id,name,employee_no,department"));
            boolean allowed=Boolean.TRUE.equals(row.get("allowed"));
            person.put((String)row.get("action"),Sql.map("allowed",allowed,"reason",reason(row,selected,allowed)));
        }
        return Sql.map("name",selected.get("name"),"items",rows.values().stream().limit(20).toList(),"hasNext",rows.size()>20);
    }

    /** 同时存在多个来源时先解释实际限制，普通员工的禁止查看也会限制下载和编辑。 */
    private static String reason(Map<String,Object> row,Map<String,Object> selected,boolean allowed) {
        String action=(String)row.get("action");
        if (allowed) {
            if (Boolean.TRUE.equals(row.get("platform_it")) && Set.of("VIEW","DOWNLOAD").contains(action)) return "平台 IT 默认可读";
            if (Boolean.TRUE.equals(row.get("delegated"))) return "部门负责人委托";
            if (Boolean.TRUE.equals(row.get("file_grant"))) return "文件个人授权";
            if (Boolean.TRUE.equals(row.get("folder_grant"))) return "目录个人授权";
            if ("UPLOAD".equals(action)) return "DEPARTMENT_INTERNAL".equals(row.get("zone")) ? "本部门内部目录" : "在任部门负责人";
            if (!"DEPARTMENT_INTERNAL".equals(row.get("zone"))) return "共享目录默认开放";
            return Boolean.TRUE.equals(row.get("own_department")) ? "本部门内部目录" : "公盘角色或上级部门管理范围";
        }
        if (Boolean.TRUE.equals(row.get("password_setup_required"))) return "未完成首次设密";
        if (!Boolean.TRUE.equals(row.get("access"))) return "无公盘访问权限";
        if (!Boolean.TRUE.equals(row.get("listed"))) return "不在目录有效名单内";
        if (!Boolean.TRUE.equals(row.get("in_scope"))) return "机密目录限制";
        if (Boolean.TRUE.equals(row.get("file_denied")) || Boolean.TRUE.equals(row.get("folder_denied"))) {
            if (Boolean.TRUE.equals(row.get("file_view_denied"))) return "文件明确禁止查看";
            if (Boolean.TRUE.equals(row.get("folder_view_denied"))) return "目录明确禁止查看";
            return Boolean.TRUE.equals(row.get("file_denied")) ? "文件明确禁止此操作" : "目录明确禁止此操作";
        }
        if ("EDIT".equals(action) && Boolean.FALSE.equals(selected.get("collaboration_enabled"))) return "文件尚未开启协作";
        return "无对应的有效授权";
    }
}
