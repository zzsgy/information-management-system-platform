package com.company.platform;

import java.util.UUID;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 工作台待办与站内消息。所有业务写入同事务推送；轮询补发跨时段、部门换人和超时提醒。 */
@Service
public class VehicleNotices {
    /** 平台参数化查询组件。 */
    private final Sql db;

    /** 沿用业务数据库事务，无外部消息通道。 */
    public VehicleNotices(Sql db) { this.db=db; }

    /** 每分钟核对未完成行程。多实例用配置行和消息唯一键去重，锁顺序与业务操作一致。 */
    @Scheduled(fixedDelay=60000,initialDelay=15000)
    @Transactional
    public void scan() {
        if (db.one("SELECT singleton FROM portal.vehicle_policy FOR UPDATE SKIP LOCKED")==null) return;
        refresh(null);
    }

    /** 调度、实际外出、确认回厂和逾期抄送；同一账号有多种职责也只收一条。 */
    void copy(UUID trip,String kind,String title,boolean supervisors) {
        db.update("""
            INSERT INTO portal.trip_notice(trip_id,user_id,kind,content)
            SELECT t.id,s.user_id,?,?||' · '||v.plate||' · '||t.destination
            FROM portal.office_trip t JOIN portal.office_vehicle v ON v.id=t.vehicle_id
            CROSS JOIN portal.vehicle_staff s
            WHERE t.id=? AND (s.duty='ADMIN' OR (? AND s.duty='SUPERVISOR'))
            ON CONFLICT DO NOTHING
            """,kind,title,trip,supervisors);
    }

    /** 单据变更时只同步该单。配置变更及周期检查传空，已处理或已撤权的节点自动关闭。 */
    void refresh(UUID trip) {
        db.update("""
            UPDATE portal.trip_notice n SET retired_at=now()
            WHERE is_task AND retired_at IS NULL AND (?::uuid IS NULL OR trip_id=?)
            AND NOT EXISTS(SELECT 1 FROM portal.trip_handler h
              WHERE h.id=n.trip_id AND h.user_id=n.user_id AND h.stage=n.kind)
            """,trip,trip);
        db.update("""
            INSERT INTO portal.trip_notice(trip_id,user_id,kind,content,is_task)
            SELECT t.id,h.user_id,h.stage,
              CASE h.stage WHEN 'DEPT' THEN '部门审批' WHEN 'ADMIN' THEN '行政审批'
                WHEN 'DISPATCH' THEN '安排派车' WHEN 'ASSIGN' THEN '关联驾驶员'
                WHEN 'METER' THEN '登记初始里程' WHEN 'DEPART' THEN '登记出车'
                WHEN 'RETURN' THEN '登记回厂' WHEN 'CHECK' THEN '核对收车' END
              ||' · '||coalesce(v.plate,t.rider)||' · '||t.destination,true
            FROM portal.trip_handler h JOIN portal.office_trip t ON t.id=h.id
            LEFT JOIN portal.office_vehicle v ON v.id=t.vehicle_id
            WHERE (?::uuid IS NULL OR t.id=?) ON CONFLICT DO NOTHING
            """,trip,trip);
        db.update("""
            INSERT INTO portal.trip_notice(trip_id,user_id,kind,content)
            SELECT t.id,s.user_id,'LATE','逾期未归 · '||v.plate||' · 预计 '||
              to_char(t.ends_at AT TIME ZONE 'Asia/Shanghai','MM-DD HH24:MI')||' 回厂'
            FROM portal.office_trip t JOIN portal.office_vehicle v ON v.id=t.vehicle_id
            CROSS JOIN portal.vehicle_staff s
            WHERE t.removed_at IS NULL AND (?::uuid IS NULL OR t.id=?) AND s.duty IN ('SUPERVISOR','ADMIN')
            AND t.state='DISPATCHED' AND t.departed_at IS NOT NULL AND t.arrived_at IS NULL AND t.ends_at<now()
            ON CONFLICT DO NOTHING
            """,trip,trip);
    }
}
