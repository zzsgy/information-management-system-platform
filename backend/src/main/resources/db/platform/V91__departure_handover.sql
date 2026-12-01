-- ims:rolling-compatible
-- 离职申请仍保留原借阅责任；代登记只记录真实在岗档案员，并沿用原归还审批和交接。
ALTER TABLE archive.physical_return
    ADD COLUMN departure_id uuid REFERENCES iam.employee_departure(id),
    ADD COLUMN recorded_by uuid REFERENCES iam.user_account(id),
    ADD CHECK ((departure_id IS NULL) = (recorded_by IS NULL)),
    -- 旧应用将历史借出按单人模式实收；混合版本运行时，代登记单仍只能以另一人核实同一登记内容结案。
    ADD CONSTRAINT departure_return_receipt_matches CHECK (
        departure_id IS NULL OR (state IN ('PENDING','EXCEPTION') AND reviewed_at IS NULL)
        OR COALESCE(reviewed_at IS NOT NULL AND registered_by IS NOT NULL AND reviewed_by<>registered_by
            AND workflow_instance_id IS NOT NULL
            AND registration->>'result'=CASE state WHEN 'CONFIRMED' THEN 'CONFIRM' ELSE 'EXCEPTION' END
            AND (registration->>'actualReceivedAt')::timestamptz=actual_received_at
            AND (registration->>'actualQuantity')::integer=received_quantity
            AND registration->>'condition'=review_condition, false)
    );
COMMENT ON COLUMN archive.physical_return.departure_id IS '由档案员代报时绑定原借阅人的离职档案';
COMMENT ON COLUMN archive.physical_return.recorded_by IS '离职归还的实际登记人，普通本人归还为空';

-- 前任及每次接替记录独立保存，既有查询、办理入口继续按当前负责人工作。
CREATE TABLE iam.departure_work_handover (
    departure_id uuid NOT NULL REFERENCES iam.employee_departure(id),
    work_type text NOT NULL CHECK (work_type IN ('MEETING','TODO_CREATOR','TODO_ASSIGNEE')),
    object_id uuid NOT NULL,
    successor_id uuid NOT NULL REFERENCES iam.user_account(id),
    operator_id uuid NOT NULL REFERENCES iam.user_account(id),
    handed_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY(departure_id,work_type,object_id)
);
CREATE INDEX departure_handover_origin ON iam.departure_work_handover(object_id,work_type,handed_at);
COMMENT ON TABLE iam.departure_work_handover IS '离职会议及分派待办交接，每条原对象保留前任和真实接手人';
COMMENT ON COLUMN iam.departure_work_handover.departure_id IS '前任的离职主档';
COMMENT ON COLUMN iam.departure_work_handover.work_type IS '会议负责人、待办确认人或待办接收人';
COMMENT ON COLUMN iam.departure_work_handover.object_id IS '被交接的会议或分派待办原始标识';
COMMENT ON COLUMN iam.departure_work_handover.successor_id IS '本次指定的在职个人接手人';
COMMENT ON COLUMN iam.departure_work_handover.operator_id IS '执行本次交接的IT人员管理账号';
COMMENT ON COLUMN iam.departure_work_handover.handed_at IS '实际交接生效时间';
CREATE TRIGGER departure_work_handover_immutable BEFORE UPDATE OR DELETE ON iam.departure_work_handover
    FOR EACH ROW EXECUTE FUNCTION ops.reject_audit_rewrite();
