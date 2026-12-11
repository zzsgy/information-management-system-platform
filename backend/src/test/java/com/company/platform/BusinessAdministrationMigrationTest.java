package com.company.platform;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/** 使用真实 V105 数据验证文库审核拆分及原生产任职升级。 */
@EnabledIfEnvironmentVariable(named="IMS_BUSINESS_ROLE_MIGRATION_INTEGRATION", matches="yes")
class BusinessAdministrationMigrationTest {
    @Test void keepsReviewGrantsDenialsAndProductionTerm() {
        String url = System.getenv("IMS_PLATFORM_DB_URL");
        if (url == null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:55518/ims_platform_dev_[0-9]+"))
            throw new IllegalStateException("只允许系统设置迁移专用隔离库");
        var source = new DriverManagerDataSource(url,System.getenv("IMS_PLATFORM_DB_USER"),System.getenv("IMS_PLATFORM_DB_PASSWORD"));
        var config = Flyway.configure().dataSource(source).locations("classpath:db/platform")
                .defaultSchema("platform_meta").schemas("platform_meta");
        config.target("105").load().migrate();
        var db = new Sql(new JdbcTemplate(source));
        UUID user=UUID.randomUUID(), allow=UUID.randomUUID(), deny=UUID.randomUUID();
        db.update("""
                INSERT INTO iam.user_account(id,employee_no,name,department_id,status,company_email,password_hash)
                SELECT ?,'MIG106','迁移验收',id,'ACTIVE','m106@biolink.com','unused' FROM iam.department WHERE code='ROOT'
                """,user);
        db.rows("SELECT iam.install_production_roles(?)",user);
        db.update("INSERT INTO iam.role(id,module,code,name) VALUES(?,'PLATFORM','OLD_REVIEW','原审核'),(?,'PLATFORM','OLD_DENY','原拒绝')",allow,deny);
        db.update("""
                INSERT INTO iam.role_permission(role_id,permission_id,effect,scope_policy,changed_by)
                SELECT r.id,p.id,CASE WHEN r.id=? THEN 'ALLOW' ELSE 'DENY' END,'COMPANY',?
                FROM iam.role r CROSS JOIN iam.permission p WHERE r.id IN (?,?) AND p.code='PLATFORM.COMMUNITY_MANAGE'
                """,allow,user,allow,deny);
        db.update("""
                INSERT INTO iam.permission_assignment(id,user_id,permission_id,effect,scope_type,valid_from,granted_by)
                SELECT gen_random_uuid(),?,id,'DENY','COMPANY',now(),? FROM iam.permission WHERE code='PLATFORM.COMMUNITY_MANAGE'
                """,user,user);
        db.update("""
                INSERT INTO iam.user_role(id,user_id,role_id,module,role_code,valid_from,valid_until,assigned_by,approval_ref)
                SELECT gen_random_uuid(),?,id,module,code,now(),now()+interval '1 day',?,'批准编号'
                FROM iam.role WHERE module='PLATFORM' AND code='PRODUCTION_MANAGER'
                """,user,user);

        config.target("106").load().migrate();
        String effect="SELECT rp.effect FROM iam.role_permission rp JOIN iam.permission p ON p.id=rp.permission_id WHERE rp.role_id=? AND p.code='PLATFORM.LIBRARY_MANAGE'";
        assertEquals("ALLOW",db.required(effect,allow).get("effect"));
        assertEquals("DENY",db.required(effect,deny).get("effect"));
        assertEquals(1,db.count("SELECT count(*) FROM iam.permission_assignment a JOIN iam.permission p ON p.id=a.permission_id WHERE a.user_id=? AND a.effect='DENY' AND p.code='PLATFORM.LIBRARY_MANAGE'",user));
        assertEquals(1,db.count("""
                SELECT count(*) FROM iam.user_role old JOIN iam.user_role added USING(user_id,valid_from,valid_until,approval_ref,assigned_by)
                WHERE old.user_id=? AND old.role_code='PRODUCTION_MANAGER' AND added.role_code='BUSINESS_ADMIN'
                """,user));
    }
}
