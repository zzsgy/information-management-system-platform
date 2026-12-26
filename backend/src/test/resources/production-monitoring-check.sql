-- 仅可在有独立前缀的本机开发库运行。整个脚本最后回滚。
\set ON_ERROR_STOP on
BEGIN;
DO $test$
DECLARE
    u uuid;
    b uuid := gen_random_uuid(); b2 uuid := gen_random_uuid();
    r uuid := gen_random_uuid(); r2 uuid := gen_random_uuid();
    f uuid := gen_random_uuid(); m uuid := gen_random_uuid(); mm uuid := gen_random_uuid();
    rd uuid := gen_random_uuid();
    point uuid := gen_random_uuid(); q uuid := gen_random_uuid(); q2 uuid := gen_random_uuid();
    first_round uuid := gen_random_uuid(); rule_id1 uuid := gen_random_uuid(); notice_id uuid := gen_random_uuid();
    slip uuid := gen_random_uuid(); product uuid := gen_random_uuid(); job uuid := gen_random_uuid();
    c integer;
BEGIN
    IF current_database() !~ '^ims_platform_dev_[0-9]+$' OR inet_server_addr() <> '127.0.0.1'::inet THEN
        RAISE EXCEPTION '只支持独立本机开发库';
    END IF;
    SELECT id INTO STRICT u FROM iam.user_account WHERE employee_no='DEMOADM';
    -- 升级和新装均须排除旧角色，规则及处理岗位只继承领导查看。
    SELECT count(*) INTO c FROM iam.permission p WHERE p.code IN ('PLATFORM.PRODUCTION_CREATE','PLATFORM.PRODUCTION_CORRECT','PLATFORM.PRODUCTION_IMPORT','PLATFORM.PRODUCTION_LEADER_VIEW','PLATFORM.PRODUCTION_RULE','PLATFORM.PRODUCTION_HANDLE')
      AND iam.it_management_action(p.code)=(p.action='PRODUCTION_LEADER_VIEW') AND NOT EXISTS (
        SELECT 1 FROM iam.role_permission rp JOIN iam.role r ON r.id=rp.role_id
        WHERE rp.permission_id=p.id AND NOT (r.module='PLATFORM' AND (r.code=p.action OR
            (p.action='PRODUCTION_LEADER_VIEW' AND r.code IN ('PRODUCTION_RULE','PRODUCTION_HANDLE'))))
      )
      AND EXISTS (SELECT FROM iam.role r JOIN iam.role_permission rp ON r.id=rp.role_id
        WHERE rp.permission_id=p.id AND r.module='PLATFORM' AND r.code=p.action AND rp.effect='ALLOW')
      AND p.code NOT IN (SELECT iam.expand_management_action('PLATFORM.PRODUCTION_MANAGE'));
    IF c<>6 THEN RAISE EXCEPTION '动作目录意外授予'; END IF;
    RAISE NOTICE 'PASS 01 仅绑定指定生产岗位，平台 IT 只继承领导查看';
    INSERT INTO portal.production_product(id,name,route_code,owner_id,registered_by)
        VALUES(product,'评审模拟产品','B33_WHITE_V1',u,u);
    INSERT INTO portal.production_batch(id,route_code,product_name,product_id,batch_no,node_key,created_by,entry_mode,is_sample)
        VALUES(b,'B33_WHITE_V1','评审模拟产品',product,'DEMO-001','work_01',u,'STRUCTURED',true),
              (b2,'B33_WHITE_V1','评审模拟产品',product,'DEMO-002','work_01',u,'STRUCTURED',true);
    BEGIN
        INSERT INTO portal.production_batch(id,route_code,product_name,product_id,batch_no,node_key,created_by)
            VALUES(gen_random_uuid(),'B33_WHITE_V1','评审模拟产品',product,'DEMO-001','work_01',u);
        RAISE EXCEPTION '重复建批未拦截';
    EXCEPTION WHEN unique_violation THEN NULL; END;
    RAISE NOTICE 'PASS 02 重复批号';
    INSERT INTO portal.production_step_run(id,batch_id,route_code,node_key,execution_site,state,started_at)
        VALUES(r,b,'B33_WHITE_V1','work_01','B33','OPEN',now());
    BEGIN
        INSERT INTO portal.production_step_run(id,batch_id,route_code,node_key,execution_site,state,started_at)
            VALUES(gen_random_uuid(),b,'B33_WHITE_V1','work_02','B33','OPEN',now());
        RAISE EXCEPTION '同批并行未拦截';
    EXCEPTION WHEN unique_violation THEN NULL; END;
    RAISE NOTICE 'PASS 03 同批只开一个步骤';
    BEGIN
        INSERT INTO portal.production_step_run(id,batch_id,route_code,node_key,execution_site,state,started_at)
            VALUES(gen_random_uuid(),b2,'B33_FINISHED_V1','work_01','B33','OPEN',now());
        RAISE EXCEPTION '错路线未拦截';
    EXCEPTION WHEN foreign_key_violation THEN NULL; END;
    RAISE NOTICE 'PASS 04 错路线';
    INSERT INTO portal.production_form(id,route_code,node_key,code,name,sort_order)
        VALUES(f,'B33_WHITE_V1','work_01','F','演示表',1);
    INSERT INTO portal.production_metric(id,form_id,code,name,value_type,mode,sort_order)
        VALUES(m,f,'X','演示单次','NUMBER','ONCE',1),(mm,f,'Y','演示多次','NUMBER','MULTI',2);
    INSERT INTO portal.production_reading(id,run_id,metric_id,mode,occurrence) VALUES(rd,r,m,'ONCE',1);
    INSERT INTO portal.production_reading_revision(reading_id,rev,numeric_value,recorded_by)
        VALUES(rd,1,82,u);
    BEGIN
        INSERT INTO portal.production_reading(id,run_id,metric_id,mode,occurrence)
            VALUES(gen_random_uuid(),r,m,'ONCE',1);
        RAISE EXCEPTION '空轮次导致重复';
    EXCEPTION WHEN unique_violation THEN NULL; END;
    RAISE NOTICE 'PASS 05 单次记录重复';
    BEGIN
        INSERT INTO portal.production_reading(id,run_id,metric_id,mode,occurrence)
            VALUES(gen_random_uuid(),r,m,'ONCE',2);
        RAISE EXCEPTION '单次序号超界';
    EXCEPTION WHEN check_violation THEN NULL; END;
    RAISE NOTICE 'PASS 06 单次改序号';
    INSERT INTO portal.production_reading(id,run_id,metric_id,mode,occurrence)
        SELECT gen_random_uuid(),r,mm,'MULTI',n FROM generate_series(1,3) n;
    INSERT INTO portal.production_reading_revision(reading_id,rev,numeric_value,measured_at,recorded_by)
        SELECT id,1,occurrence-1,now()-interval '1 minute'*(occurrence*occurrence),u FROM portal.production_reading WHERE run_id=r AND metric_id=mm;
    IF (SELECT count(*) FROM portal.production_current_reading WHERE run_id=r AND metric_id=mm)<>3 OR
        NOT EXISTS(SELECT 1 FROM portal.production_current_reading WHERE run_id=r AND numeric_value=0)
        THEN RAISE EXCEPTION '多次或零值丢失'; END IF;
    RAISE NOTICE 'PASS 07 三次不等距读数含零值';
    BEGIN
        INSERT INTO portal.production_reading_revision(reading_id,rev,numeric_value,recorded_by) VALUES(rd,2,75,u);
        RAISE EXCEPTION '未填更正原因';
    EXCEPTION WHEN check_violation THEN NULL; END;
    RAISE NOTICE 'PASS 08 更正须有原因';
    INSERT INTO portal.production_reading_revision(reading_id,rev,numeric_value,reason,recorded_by)
        VALUES(rd,2,75,'模拟纸单抄录更正',u);
    UPDATE portal.production_reading SET current_rev=2 WHERE id=rd;
    IF (SELECT numeric_value FROM portal.production_current_reading WHERE id=rd) IS DISTINCT FROM 75 OR
        (SELECT count(*) FROM portal.production_reading_revision WHERE reading_id=rd)<>2
        THEN RAISE EXCEPTION '读数版本丢失'; END IF;
    RAISE NOTICE 'PASS 09 保留原值和当前有效值';
    BEGIN
        UPDATE portal.production_reading SET current_rev=4 WHERE id=rd;
        SET CONSTRAINTS portal.production_reading_current IMMEDIATE;
        RAISE EXCEPTION '失效指针未拦截';
    EXCEPTION WHEN foreign_key_violation THEN NULL; END;
    RAISE NOTICE 'PASS 10 当前版本必须存在';
    INSERT INTO portal.production_rule(id,metric_id,version,low_limit,high_limit,enabled,created_by,valid_from)
        VALUES(rule_id1,m,1,60,80,true,u,now());
    BEGIN
        INSERT INTO portal.production_rule(id,metric_id,version,high_limit,enabled,created_by,valid_from)
            VALUES(gen_random_uuid(),m,2,85,true,u,now());
        RAISE EXCEPTION '通用规则重叠';
    EXCEPTION WHEN unique_violation THEN NULL; END;
    RAISE NOTICE 'PASS 11 同指标现行通用规则唯一';
    BEGIN
        INSERT INTO portal.production_rule(id,metric_id,version,low_limit,high_limit,enabled,created_by,valid_from)
            VALUES(gen_random_uuid(),mm,1,80,60,true,u,now());
        RAISE EXCEPTION '上下限错误';
    EXCEPTION WHEN check_violation THEN NULL; END;
    RAISE NOTICE 'PASS 12 上下限顺序';
    -- 以下预置判定结果，只验证存储和关联，不替代 Java 门限计算测试。
    INSERT INTO portal.production_evaluation(reading_id,rev,rule_id,outcome)
        VALUES(rd,1,rule_id1,'HIGH'),(rd,2,rule_id1,'IN_RANGE');
    INSERT INTO portal.production_alert(id,reading_id,rev,direction,trigger_value,low_limit,high_limit)
        VALUES(notice_id,rd,1,'HIGH',82,60,80);
    BEGIN
        INSERT INTO portal.production_alert(id,reading_id,rev,direction,trigger_value,high_limit)
            VALUES(gen_random_uuid(),rd,1,'HIGH',82,80);
        RAISE EXCEPTION '相同来源重复预警';
    EXCEPTION WHEN unique_violation THEN NULL; END;
    RAISE NOTICE 'PASS 13 同版不重复报警';
    BEGIN
        INSERT INTO portal.production_alert(id,reading_id,rev,direction,trigger_value,high_limit)
            VALUES(gen_random_uuid(),rd,2,'HIGH',75,80);
        RAISE EXCEPTION '正常判定误挂报警';
    EXCEPTION WHEN foreign_key_violation THEN NULL; END;
    RAISE NOTICE 'PASS 14 预警只能引用相应的超限判定';
    IF EXISTS(SELECT FROM information_schema.columns WHERE table_schema='portal' AND table_name='production_current_reading'
       AND column_name ~ '(limit|alarm|alert|outcome|rule|threshold)') THEN RAISE EXCEPTION '员工读数投影越界'; END IF;
    RAISE NOTICE 'PASS 15 普通读数视图无报警字段';
    INSERT INTO portal.production_test_point(id,form_id,code,name) VALUES(point,f,'Q','模拟请验点');
    INSERT INTO portal.production_test_request(id,run_id,batch_id,point_id,seq,recorded_by)
        VALUES(q,r,b,point,1,u),(q2,r,b,point,2,u);
    INSERT INTO portal.production_test_round(id,request_id,batch_id,run_id,round_no,conclusion,recorded_by)
        VALUES(first_round,q,b,r,1,'初检反馈',u),(gen_random_uuid(),q,b,r,2,'复检反馈',u);
    IF (SELECT count(*) FROM portal.production_test_round WHERE request_id=q)<>2 OR
       EXISTS(SELECT FROM portal.production_test_round WHERE request_id=q2) THEN RAISE EXCEPTION '轮次关联错误'; END IF;
    RAISE NOTICE 'PASS 16 多次请验与复检独立';
    INSERT INTO portal.production_submission(id,batch_id,node_key,document_type,document_no,result,note,submitted_by)
        VALUES(slip,b2,'work_01','模拟报告','Q-OTHER','演示','',u);
    BEGIN
        UPDATE portal.production_test_round SET submission_id=slip WHERE id=first_round;
        RAISE EXCEPTION '串批报告未阻止';
    EXCEPTION WHEN foreign_key_violation THEN NULL; END;
    RAISE NOTICE 'PASS 17 不能错挂其他批次的检验报告';
    BEGIN
        INSERT INTO portal.production_quality_change(id,request_id,round_id,old_fields,new_fields,reason,actor_id)
            VALUES(gen_random_uuid(),q,first_round,'{}','{}','示例',u);
        RAISE EXCEPTION '更正目标不明确';
    EXCEPTION WHEN check_violation THEN NULL; END;
    RAISE NOTICE 'PASS 18 检验表头更正只绑定一个对象';
    UPDATE portal.production_step_run SET ended_at=now(),state='CLOSED' WHERE id=r;
    INSERT INTO portal.production_step_run(id,batch_id,route_code,node_key,execution_site,state,started_at)
        VALUES(r2,b,'B33_WHITE_V1','transfer','B15','OPEN',now());
    INSERT INTO portal.production_handoff(batch_id,node_key,sent_by,sent_at,sender_name) VALUES(b,'transfer',u,now(),'员工 A');
    BEGIN
        UPDATE portal.production_handoff SET received_at=now()-interval '1 minute',received_by=u,receiver_name='员工 B' WHERE batch_id=b;
        RAISE EXCEPTION '倒序交接';
    EXCEPTION WHEN check_violation THEN NULL; END;
    RAISE NOTICE 'PASS 19 交接时间先后';
    UPDATE portal.production_handoff SET received_at=now(),received_by=u,receiver_name='员工 B' WHERE batch_id=b;
    IF NOT EXISTS(SELECT FROM portal.production_handoff h JOIN portal.production_batch v ON v.id=h.batch_id
       WHERE h.batch_id=b AND v.batch_no='DEMO-001' AND h.received_at IS NOT NULL) THEN RAISE EXCEPTION '移交批号不一致'; END IF;
    RAISE NOTICE 'PASS 20 移交记录引用同一批号';
    INSERT INTO portal.production_import_job(id,source,route_code,actor_id,state) VALUES(job,'MANUAL','B33_WHITE_V1',u,'PREVIEW');
    INSERT INTO portal.production_import_batch(job_id,product_id,batch_no,state) VALUES(job,product,'000003','READY');
    BEGIN
        INSERT INTO portal.production_import_batch(job_id,product_id,batch_no,state) VALUES(job,product,'000003','READY');
        RAISE EXCEPTION '重复任务行未被拦截';
    EXCEPTION WHEN unique_violation THEN NULL; END;
    RAISE NOTICE 'PASS 21 重复历史任务行';
    BEGIN
        INSERT INTO portal.production_import_batch(job_id,product_id,batch_no,state) VALUES(job,product,'000004','DONE');
        RAISE EXCEPTION '无目标不应显示成功';
    EXCEPTION WHEN check_violation THEN NULL; END;
    RAISE NOTICE 'PASS 22 导入成功必须指向批次';
    SET CONSTRAINTS ALL IMMEDIATE;
END
$test$;
ROLLBACK;
