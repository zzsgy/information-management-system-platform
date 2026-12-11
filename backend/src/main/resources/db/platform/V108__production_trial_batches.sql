-- ims:rolling-compatible
-- 试用批和手工登记的正式批共用台账，标记用于说明经营大屏中测试数据所占的数量。
ALTER TABLE portal.production_batch ADD COLUMN is_sample boolean NOT NULL DEFAULT false;
ALTER TABLE portal.production_alarm ADD COLUMN is_sample boolean NOT NULL DEFAULT false;
COMMENT ON COLUMN portal.production_batch.is_sample IS '随版本导入的试用批次';
COMMENT ON COLUMN portal.production_alarm.is_sample IS '随版本导入的模拟仪表报警，含未关联批号的公用设备报警';

-- 已安装的站点在迁移时导入。新装站点由 PlatformSetup 在创建平台通用账号后调用同一入口。
-- 单据归在平台通用账号名下，并明确注明系统导入。时间按导入日平移，保留试用库各记录间的时间差。
CREATE FUNCTION portal.install_production_trial_batches(import_account uuid) RETURNS void
LANGUAGE plpgsql AS $$
DECLARE
    import_time timestamptz := transaction_timestamp();
    added_batches uuid[];
BEGIN
    WITH added AS (
        INSERT INTO portal.production_batch
            (id, batch_no, product_name, route_code, node_key, equipment, version, created_at, updated_at, qc_document_no, created_by, is_sample)
        SELECT id::uuid, batch_no, product_name, route_code, node_key, equipment, version,
               import_time - created_ms * interval '1 millisecond', import_time - updated_ms * interval '1 millisecond',
               qc_document_no, import_account, true
        FROM (VALUES
        ('b0505778-c20b-4fdb-9e80-28d87226724c', '试用-白球-001', '试用白球', 'B33_WHITE_V1', 'work_01', 'TK101', 5, 15857168, 0, NULL),
        ('447e216e-d46b-4477-a459-7b5fdaa461e2', '试用-羟基磷灰石-002', '试用羟基磷灰石', 'B15_HAP_V1', 'qc', '', 18, 15856108, 15855181, '试用-全检报告-002'),
        ('cf0d7a9b-9b1a-46a5-bc23-9227d971c3b2', '试用-成品-003', '试用B33成品', 'B33_FINISHED_V1', 'prepare', '试用备料位 BL-03', 2, 323664, 323501, NULL),
        ('a68a8449-4051-4973-8146-d2cdfcff32fd', '试用-白球-004', '试用白球', 'B33_WHITE_V1', 'work_02', 'TK201', 6, 323449, 0, NULL),
        ('a3ee5fd2-f97b-4b40-ac61-ec72c39b6ff8', '试用-亲和-005', '试用亲和产品', 'B15_AFFINITY_V1', 'qc', '', 19, 323234, 322684, 'DEMO-QC-005'),
        ('4ca192a3-3f09-41c6-ac87-e2ea34c1d8a7', '试用-羟基磷灰石-006', '试用羟基磷灰石', 'B15_HAP_V1', 'fill', '干粉分装秤 B15-DF-01（示例）', 16, 322651, 0, NULL),
        ('42cc87d6-9d67-477a-98c2-928ca7ca1705', '试用-成品-007', '试用B33成品', 'B33_FINISHED_V1', 'fill', '浆料分装秤 B15-FZ-01（示例）', 16, 322123, 0, NULL),
        ('231dd0ff-4731-4e95-bda1-d4f9fea3f581', '试用-亲和-008', '试用亲和产品', 'B15_AFFINITY_V1', 'quarantine', '', 17, 321675, 321277, NULL),
        ('1e2d6eb3-da1d-4592-8cb5-78a360d52c56', '试用-白球-009', '试用白球', 'B33_WHITE_V1', 'release', '', 22, 321244, 320685, 'DEMO-QC-009'),
        ('8e4a11df-a3ee-485a-b31b-d904e2e72a66', '试用-羟基磷灰石-010', '试用羟基磷灰石', 'B15_HAP_V1', 'stored', '', 20, 320662, 320157, 'DEMO-QC-010')
        ) AS sample(id, batch_no, product_name, route_code, node_key, equipment, version, created_ms, updated_ms, qc_document_no)
        ON CONFLICT DO NOTHING
        RETURNING id
    )
    SELECT ARRAY(SELECT id FROM added) INTO added_batches;

    -- 只给本次新增的批次写明细。同号已有记录以及人员后续登记的工序均保留。
    INSERT INTO portal.production_node_event (id, batch_id, node_key, batch_version, equipment, recorded_by, changed_at)
    SELECT gen_random_uuid(), b.id, h.node_key, h.version, h.equipment, import_account,
           import_time - h.age_ms * interval '1 millisecond'
    FROM (VALUES
        ('试用-白球-001', 'instruction', 1, '', 15857154),
        ('试用-白球-001', 'prepare', 2, '', 15856940),
        ('试用-白球-001', 'pick', 3, '', 15856753),
        ('试用-白球-001', 'work_01', 4, 'TK101', 15856536),
        ('试用-羟基磷灰石-002', 'instruction', 1, '', 15856105),
        ('试用-羟基磷灰石-002', 'prepare', 2, '', 15856049),
        ('试用-羟基磷灰石-002', 'pick', 3, '', 15856008),
        ('试用-羟基磷灰石-002', 'work_01', 4, '', 15855971),
        ('试用-羟基磷灰石-002', 'work_02', 5, '', 15855930),
        ('试用-羟基磷灰石-002', 'work_03', 6, '', 15855891),
        ('试用-羟基磷灰石-002', 'work_04', 7, '', 15855850),
        ('试用-羟基磷灰石-002', 'work_05', 8, '', 15855800),
        ('试用-羟基磷灰石-002', 'work_06', 9, '', 15855760),
        ('试用-羟基磷灰石-002', 'work_07', 10, '', 15855722),
        ('试用-羟基磷灰石-002', 'work_08', 11, '', 15855681),
        ('试用-羟基磷灰石-002', 'work_09', 12, '', 15855640),
        ('试用-羟基磷灰石-002', 'work_10', 13, '', 15855601),
        ('试用-羟基磷灰石-002', 'transfer', 14, '', 15855563),
        ('试用-羟基磷灰石-002', 'fill', 15, '', 15855523),
        ('试用-羟基磷灰石-002', 'quarantine', 16, '', 15855484),
        ('试用-羟基磷灰石-002', 'qc', 17, '', 15855444),
        ('试用-成品-003', 'instruction', 1, '', 323657),
        ('试用-成品-003', 'prepare', 2, '试用备料位 BL-03', 323501),
        ('试用-白球-004', 'instruction', 1, '', 323446),
        ('试用-白球-004', 'prepare', 2, '', 323388),
        ('试用-白球-004', 'pick', 3, '', 323356),
        ('试用-白球-004', 'work_01', 4, 'TK102', 323315),
        ('试用-白球-004', 'work_02', 5, 'TK201', 323276),
        ('试用-亲和-005', 'instruction', 1, '', 323231),
        ('试用-亲和-005', 'prepare', 2, '', 323183),
        ('试用-亲和-005', 'pick', 3, '', 323151),
        ('试用-亲和-005', 'work_01', 4, '', 323120),
        ('试用-亲和-005', 'work_02', 5, '', 323088),
        ('试用-亲和-005', 'work_03', 6, '', 323055),
        ('试用-亲和-005', 'work_04', 7, '', 323029),
        ('试用-亲和-005', 'work_05', 8, '', 323001),
        ('试用-亲和-005', 'work_06', 9, '', 322973),
        ('试用-亲和-005', 'work_07', 10, '', 322947),
        ('试用-亲和-005', 'work_08', 11, '', 322916),
        ('试用-亲和-005', 'work_09', 12, '', 322890),
        ('试用-亲和-005', 'transfer', 13, '', 322866),
        ('试用-亲和-005', 'settle', 14, '', 322839),
        ('试用-亲和-005', 'blend', 15, '', 322812),
        ('试用-亲和-005', 'fill', 16, '', 322788),
        ('试用-亲和-005', 'quarantine', 17, '', 322758),
        ('试用-亲和-005', 'qc', 18, '', 322730),
        ('试用-羟基磷灰石-006', 'instruction', 1, '', 322648),
        ('试用-羟基磷灰石-006', 'prepare', 2, '', 322610),
        ('试用-羟基磷灰石-006', 'pick', 3, '', 322559),
        ('试用-羟基磷灰石-006', 'work_01', 4, '', 322535),
        ('试用-羟基磷灰石-006', 'work_02', 5, '', 322509),
        ('试用-羟基磷灰石-006', 'work_03', 6, '', 322481),
        ('试用-羟基磷灰石-006', 'work_04', 7, '', 322455),
        ('试用-羟基磷灰石-006', 'work_05', 8, '', 322417),
        ('试用-羟基磷灰石-006', 'work_06', 9, '', 322324),
        ('试用-羟基磷灰石-006', 'work_07', 10, '', 322299),
        ('试用-羟基磷灰石-006', 'work_08', 11, '', 322268),
        ('试用-羟基磷灰石-006', 'work_09', 12, '', 322242),
        ('试用-羟基磷灰石-006', 'work_10', 13, '', 322213),
        ('试用-羟基磷灰石-006', 'transfer', 14, '', 322184),
        ('试用-羟基磷灰石-006', 'fill', 15, '干粉分装秤 B15-DF-01（示例）', 322159),
        ('试用-成品-007', 'instruction', 1, '', 322121),
        ('试用-成品-007', 'prepare', 2, '', 322082),
        ('试用-成品-007', 'pick', 3, '', 322058),
        ('试用-成品-007', 'work_01', 4, '', 322030),
        ('试用-成品-007', 'work_02', 5, '', 322005),
        ('试用-成品-007', 'work_03', 6, '', 321980),
        ('试用-成品-007', 'work_04', 7, '', 321950),
        ('试用-成品-007', 'work_05', 8, '', 321923),
        ('试用-成品-007', 'work_06', 9, '', 321886),
        ('试用-成品-007', 'work_07', 10, '', 321858),
        ('试用-成品-007', 'work_08', 11, '', 321830),
        ('试用-成品-007', 'transfer', 12, '', 321791),
        ('试用-成品-007', 'settle', 13, '', 321765),
        ('试用-成品-007', 'blend', 14, '', 321736),
        ('试用-成品-007', 'fill', 15, '浆料分装秤 B15-FZ-01（示例）', 321711),
        ('试用-亲和-008', 'instruction', 1, '', 321671),
        ('试用-亲和-008', 'prepare', 2, '', 321630),
        ('试用-亲和-008', 'pick', 3, '', 321606),
        ('试用-亲和-008', 'work_01', 4, '', 321582),
        ('试用-亲和-008', 'work_02', 5, '', 321557),
        ('试用-亲和-008', 'work_03', 6, '', 321527),
        ('试用-亲和-008', 'work_04', 7, '', 321503),
        ('试用-亲和-008', 'work_05', 8, '', 321480),
        ('试用-亲和-008', 'work_06', 9, '', 321457),
        ('试用-亲和-008', 'work_07', 10, '', 321435),
        ('试用-亲和-008', 'work_08', 11, '', 321412),
        ('试用-亲和-008', 'work_09', 12, '', 321388),
        ('试用-亲和-008', 'transfer', 13, '', 321367),
        ('试用-亲和-008', 'settle', 14, '', 321344),
        ('试用-亲和-008', 'blend', 15, '', 321322),
        ('试用-亲和-008', 'fill', 16, '', 321301),
        ('试用-亲和-008', 'quarantine', 17, '', 321277),
        ('试用-白球-009', 'instruction', 1, '', 321243),
        ('试用-白球-009', 'prepare', 2, '', 321208),
        ('试用-白球-009', 'pick', 3, '', 321185),
        ('试用-白球-009', 'work_01', 4, 'TK101', 321163),
        ('试用-白球-009', 'work_02', 5, 'TK202', 321141),
        ('试用-白球-009', 'work_03', 6, '', 321119),
        ('试用-白球-009', 'work_04', 7, '交联罐 TK301（示例）', 321097),
        ('试用-白球-009', 'work_05', 8, '', 321074),
        ('试用-白球-009', 'work_06', 9, '交联罐 TK302（示例）', 321050),
        ('试用-白球-009', 'work_07', 10, '', 321025),
        ('试用-白球-009', 'work_08', 11, '', 321001),
        ('试用-白球-009', 'work_09', 12, '', 320975),
        ('试用-白球-009', 'work_10', 13, '', 320947),
        ('试用-白球-009', 'work_11', 14, '', 320922),
        ('试用-白球-009', 'transfer', 15, '', 320885),
        ('试用-白球-009', 'settle', 16, '', 320860),
        ('试用-白球-009', 'blend', 17, '', 320833),
        ('试用-白球-009', 'fill', 18, '', 320810),
        ('试用-白球-009', 'quarantine', 19, '', 320787),
        ('试用-白球-009', 'qc', 20, '', 320762),
        ('试用-白球-009', 'release', 22, '', 320685),
        ('试用-羟基磷灰石-010', 'instruction', 1, '', 320660),
        ('试用-羟基磷灰石-010', 'prepare', 2, '', 320623),
        ('试用-羟基磷灰石-010', 'pick', 3, '', 320600),
        ('试用-羟基磷灰石-010', 'work_01', 4, '', 320572),
        ('试用-羟基磷灰石-010', 'work_02', 5, '', 320534),
        ('试用-羟基磷灰石-010', 'work_03', 6, '', 320512),
        ('试用-羟基磷灰石-010', 'work_04', 7, '', 320490),
        ('试用-羟基磷灰石-010', 'work_05', 8, '', 320469),
        ('试用-羟基磷灰石-010', 'work_06', 9, '', 320446),
        ('试用-羟基磷灰石-010', 'work_07', 10, '', 320425),
        ('试用-羟基磷灰石-010', 'work_08', 11, '', 320404),
        ('试用-羟基磷灰石-010', 'work_09', 12, '', 320380),
        ('试用-羟基磷灰石-010', 'work_10', 13, '', 320358),
        ('试用-羟基磷灰石-010', 'transfer', 14, '', 320334),
        ('试用-羟基磷灰石-010', 'fill', 15, '', 320310),
        ('试用-羟基磷灰石-010', 'quarantine', 16, '', 320285),
        ('试用-羟基磷灰石-010', 'qc', 17, '', 320264),
        ('试用-羟基磷灰石-010', 'release', 19, '', 320194),
        ('试用-羟基磷灰石-010', 'stored', 20, '', 320157)
    ) AS h(batch_no, node_key, version, equipment, age_ms)
    JOIN portal.production_batch b ON b.batch_no = h.batch_no AND b.id = ANY(added_batches);

    -- 只导入单号、节点和结论。试用机上的附件不引用到本站。
    INSERT INTO portal.production_submission
        (id, batch_id, node_key, document_type, document_no, result, note, submitted_by, submitted_at)
    SELECT gen_random_uuid(), b.id, s.node_key, s.document_type, s.document_no, s.result,
           '系统导入的试用单据', import_account, import_time - s.age_ms * interval '1 millisecond'
    FROM (VALUES
        ('试用-白球-001', 'work_01', '试用投料记录', '试用-投产单-001', '已按本批次指令核对投料', 15468262),
        ('试用-白球-001', 'work_01', '试用投料记录', '试用-单机保护-凭证-002', '已按本批次指令核对投料', 15226418),
        ('试用-羟基磷灰石-002', 'qc', '试用全检报告', '试用-全检报告-002', '试用结论：合格', 15855377),
        ('试用-成品-003', 'instruction', '生产指令单', 'DEMO-ZL-003', '试用生产指令已下发', 323601),
        ('试用-成品-003', 'prepare', '备料单', 'DEMO-JD-003', '待生产领料', 323465),
        ('试用-白球-004', 'instruction', '生产指令单', 'DEMO-ZL-004', '试用生产指令已下发', 323411),
        ('试用-白球-004', 'work_02', '生产批记录', 'DEMO-JD-004', '乳化中', 323246),
        ('试用-亲和-005', 'instruction', '生产指令单', 'DEMO-ZL-005', '试用生产指令已下发', 323200),
        ('试用-亲和-005', 'qc', 'QC 成品全检报告', 'DEMO-QC-005', '试用结论：不合格', 322701),
        ('试用-羟基磷灰石-006', 'instruction', '生产指令单', 'DEMO-ZL-006', '试用生产指令已下发', 322625),
        ('试用-羟基磷灰石-006', 'fill', '干粉分装记录', 'DEMO-JD-006', '分装中', 322134),
        ('试用-成品-007', 'instruction', '生产指令单', 'DEMO-ZL-007', '试用生产指令已下发', 322094),
        ('试用-成品-007', 'transfer', '跨车间物料移交记录', 'DEMO-YJ-007', 'B33 移交至 B15 分装间', 321805),
        ('试用-成品-007', 'fill', '浆料分装记录', 'DEMO-JD-007', 'B15 已接收该 B33 批次，正在分装', 321687),
        ('试用-亲和-008', 'instruction', '生产指令单', 'DEMO-ZL-008', '试用生产指令已下发', 321645),
        ('试用-亲和-008', 'quarantine', '待检区接收记录', 'DEMO-JD-008', '已接收，待 QC 全检', 321255),
        ('试用-白球-009', 'instruction', '生产指令单', 'DEMO-ZL-009', '试用生产指令已下发', 321220),
        ('试用-白球-009', 'transfer', '跨车间物料移交记录', 'DEMO-YJ-009', 'B33 移交至 B15 分装间', 320898),
        ('试用-白球-009', 'qc', 'QC 成品全检报告', 'DEMO-QC-009', '试用结论：合格', 320738),
        ('试用-白球-009', 'release', 'QA 放行单', 'DEMO-QA-009', '模拟已放行', 320698),
        ('试用-羟基磷灰石-010', 'instruction', '生产指令单', 'DEMO-ZL-010', '试用生产指令已下发', 320637),
        ('试用-羟基磷灰石-010', 'qc', 'QC 成品全检报告', 'DEMO-QC-010', '试用结论：合格', 320242),
        ('试用-羟基磷灰石-010', 'release', 'QA 放行单', 'DEMO-QA-010', '模拟已放行', 320208),
        ('试用-羟基磷灰石-010', 'stored', '成品入库单', 'DEMO-RK-010', '模拟正式入库', 320171)
    ) AS s(batch_no, node_key, document_type, document_no, result, age_ms)
    JOIN portal.production_batch b ON b.batch_no = s.batch_no AND b.id = ANY(added_batches);

    UPDATE portal.production_batch b SET qc_submission_id = s.id, qc_result = s.result
    FROM portal.production_submission s
    WHERE b.id = ANY(added_batches) AND s.batch_id = b.id AND s.node_key = 'qc' AND s.document_no = b.qc_document_no;

    INSERT INTO portal.production_alarm
        (id, batch_id, workshop, node_name, equipment, instrument, value, limit_value, unit, direction,
         created_by, occurred_at, resolved_at, resolved_by, is_sample)
    SELECT a.id::uuid, b.id, a.workshop, a.node_name, a.equipment, a.instrument, a.value, a.limit_value, a.unit, a.direction,
           import_account, import_time - a.age_ms * interval '1 millisecond',
           import_time - a.recovery_age_ms * interval '1 millisecond',
           CASE WHEN a.recovery_age_ms IS NOT NULL THEN import_account END, true
    FROM (VALUES
        ('2fa1898b-8bd0-4899-89b2-bec265703b53', '试用-白球-001', 'B33', '溶糖', 'TK101', '试用温度', 72.4, 70, '℃', 'HIGH', 15856206, NULL),
        ('07ca1c13-8c36-4ee4-bc47-295c5927afa4', '试用-白球-004', 'B33', '乳化', 'TK201', '压力', 0.36, 0.3, 'MPa', 'HIGH', 320113, NULL),
        ('61b3be9d-c026-46eb-ba0e-eba4c7a40aed', '试用-羟基磷灰石-006', 'B15', '干粉分装', '干粉分装秤 B15-DF-01（示例）', '重量', 97, 100, 'g', 'LOW', 320097, 320081),
        ('aefaebdb-c4a1-4a0a-a2c0-c1b16c6cc733', '试用-成品-007', 'B15', '浆料分装及贴签', '浆料分装秤 B15-FZ-01（示例）', '重量', 480, 495, 'g', 'LOW', 320071, NULL),
        ('2f1ad706-d515-40a9-a19d-ce0116ed2806', NULL, 'B15', '公用系统供气', '公用空气总管 B15-GQ-01（示例）', '压力', 0.41, 0.48, 'MPa', 'LOW', 320059, NULL)
    ) AS a(id, batch_no, workshop, node_name, equipment, instrument, value, limit_value, unit, direction, age_ms, recovery_age_ms)
    LEFT JOIN portal.production_batch b ON b.batch_no = a.batch_no AND b.id = ANY(added_batches)
    WHERE a.batch_no IS NULL OR b.id IS NOT NULL
    ON CONFLICT (id) DO NOTHING;
END;
$$;

SELECT portal.install_production_trial_batches(id)
FROM iam.user_account WHERE it_shared_account ORDER BY created_at, id LIMIT 1;
