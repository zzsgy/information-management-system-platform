package com.company.platform;

import java.util.*;

/** 登录鉴权和人员权限查询共用同一套生效规则，仅权限查询收集来源。 */
public record ActionPermissions(
        /** 当前有效任职，仅返回角色公开字段。 */ List<Map<String,Object>> roles,
        /** 结算拒绝和固定管理能力后的动作编号。 */ Set<String> actions) {
    /** 按账号状态、设密情况和 IT 通用账号标记结算任职及动作。 */
    public static ActionPermissions resolve(Sql db, Map<String,Object> account) {
        return resolve(db, account, null);
    }

    /** 查询时用 sources 按动作记录允许和拒绝依据。登录请求传空，省去解释文本。 */
    static ActionPermissions resolve(Sql db, Map<String,Object> account, Map<String,List<String>> sources) {
        if (!"ACTIVE".equals(account.get("status")) || Boolean.TRUE.equals(account.get("password_setup_required")))
            return new ActionPermissions(List.of(), Set.of());
        var user = account.get("id");
        var roles = db.rows("""
                SELECT r.* FROM iam.user_role ur JOIN iam.role r ON r.id=ur.role_id
                WHERE ur.user_id=? AND ur.state='ACTIVE' AND r.status='ACTIVE'
                  AND ur.valid_from<=CURRENT_TIMESTAMP AND (ur.valid_until IS NULL OR ur.valid_until>CURRENT_TIMESTAMP)
                ORDER BY r.module,r.code
                """, user).stream().map(r -> Sql.view(r, IdentityService.ROLE_FIELDS)).toList();
        Set<String> allow = new HashSet<>(), deny = new HashSet<>();
        for (var row : db.rows("""
                SELECT iam.expand_management_action(p.code) AS code,rp.effect,r.name FROM iam.user_role ur JOIN iam.role r ON r.id=ur.role_id
                JOIN iam.role_permission rp ON rp.role_id=r.id JOIN iam.permission p ON p.id=rp.permission_id AND p.module=r.module
                WHERE ur.user_id=? AND ur.state='ACTIVE' AND r.status='ACTIVE'
                  AND ur.valid_from<=CURRENT_TIMESTAMP AND (ur.valid_until IS NULL OR ur.valid_until>CURRENT_TIMESTAMP)
                  AND rp.scope_policy='COMPANY' AND (r.module,r.code)<>('PLATFORM','IT_ADMIN')
                """, user)) {
            String code = (String) row.get("code");
            boolean denied = "DENY".equals(row.get("effect"));
            (denied ? deny : allow).add(code);
            if (sources != null) source(sources, code, row.get("name") + (denied ? " · 拒绝" : " · 允许"));
        }
        // 历史个人授权只采纳拒绝记录。平台 IT 固定能力在普通角色和个人拒绝结算后单列。
        for (var row : db.rows("""
                SELECT iam.expand_management_action(p.code) AS code FROM iam.permission_assignment pa JOIN iam.permission p ON p.id=pa.permission_id
                WHERE pa.user_id=? AND pa.state='ACTIVE' AND pa.effect='DENY'
                  AND pa.valid_from<=CURRENT_TIMESTAMP AND (pa.valid_until IS NULL OR pa.valid_until>CURRENT_TIMESTAMP)
                """, user)) {
            String code = (String) row.get("code");
            deny.add(code);
            source(sources, code, "个人拒绝");
        }
        allow.removeAll(deny);
        if (roles.stream().anyMatch(r -> "PLATFORM".equals(r.get("module")) && "IT_ADMIN".equals(r.get("code")))) {
            // 与 iam.action_enabled 一致，兼任的生产岗位不得给平台 IT 叠加写权限。
            for (String code : new HashSet<>(allow)) {
                if (code.startsWith("PLATFORM.PRODUCTION_")) {
                    allow.remove(code);
                    source(sources, code, "平台 IT 仅可查看生产数据");
                }
            }
            for (var row : db.rows("SELECT code FROM iam.permission WHERE iam.it_management_action(code)")) {
                String code = (String) row.get("code");
                allow.add(code);
                source(sources, code, "平台 IT 固定动作");
            }
            if (Boolean.TRUE.equals(account.get("it_shared_account"))) {
                for (String code : List.of("ARCHIVE.ACCESS", "ARCHIVE.PHYSICAL_BORROW", "ARCHIVE.IT_SHARED_BORROW")) {
                    allow.add(code);
                    source(sources, code, "IT 通用账号借阅");
                }
            }
            if (allow.contains("PLATFORM.ROLES_MANAGE") && db.count("SELECT count(*) FROM iam.user_role WHERE module='ARCHIVE' AND role_code='SUPER_ADMIN'")==0) {
                allow.add("ARCHIVE.INITIAL_ADMIN_ASSIGN");
                source(sources, "ARCHIVE.INITIAL_ADMIN_ASSIGN", "尚未设立首位档案管理员");
            }
        } else {
            for (String code : List.of("PLATFORM.ROLES_MANAGE", "PLATFORM.SECURITY_MANAGE")) {
                if (allow.remove(code)) source(sources, code, "仅限平台 IT");
            }
        }
        return new ActionPermissions(roles, Set.copyOf(allow));
    }

    /** 同一动作可有多项依据，后续来源不覆盖原记录。 */
    private static void source(Map<String,List<String>> sources, String code, String reason) {
        if (sources != null) sources.computeIfAbsent(code, key -> new ArrayList<>()).add(reason);
    }
}
