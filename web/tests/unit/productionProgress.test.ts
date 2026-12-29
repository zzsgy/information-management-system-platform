import { describe, expect, it } from "vitest";
import { materialMilestones, progressRows, type WallRow } from "../../src/platform/productionWall";
import { demoSession } from "../../src/platform/productionWallDemo";

const now = Date.parse("2026-12-25T11:00:00+08:00");
const { rows } = demoSession(now).board;

describe("批次进度", () => {
  it("按执行车间定位分装批次，保留其原车间与总批号", () => {
    const handoff = rows.find(r => r.workshop === "B33" && r.site === "B15" && r.stage === "pack")!;
    expect(progressRows(rows, "B15", "pack", " " + handoff.batchNo.toLowerCase() + " ", now)).toEqual([handoff]);
    expect(progressRows(rows, "B33", "", handoff.batchNo, now)).toEqual([]);
    expect(progressRows(rows, "", "prod", handoff.batchNo, now)).toEqual([]);
  });
  it("总览计数进入后可以继续在跟踪中、生产、今日入库及提醒内搜索", () => {
    expect(progressRows(rows, "", "active", "", now)).toHaveLength(34);
    expect(progressRows(rows, "", "stored", "", now)).toHaveLength(2);
    expect(progressRows(rows, "", "prod", "MaXtar 55 HR", now).length).toBeGreaterThan(0);
    expect(progressRows(rows, "", "timing", "SIM-HP-009", now)).toHaveLength(1);
    expect(progressRows(rows, "", "timing", "SIM-HP-008", now)).toHaveLength(1);
    expect(progressRows(rows, "", "timing", "SIM-HR-009", now)).toHaveLength(1);
    expect(progressRows(rows, "", "timing", "正式入库", now)).toHaveLength(0);
  });
  it("分次交接后展示最后一次交接时间及次数，核对签字后不再显示待办", () => {
    const partial: WallRow = { ...rows[0], pickingState: "PARTIAL", lastHandoverAt: "2026-12-25T01:00:00Z", handoverCount: 2 };
    expect(materialMilestones(partial).filter(j => j.waiting)).toEqual([
      expect.objectContaining({ name: "领料交接", at: partial.lastHandoverAt, count: 2, status: "部分交接" }),
    ]);
    const delivered = materialMilestones({ ...partial, pickingState: "DELIVERED" });
    expect(delivered.filter(j => j.waiting).map(j => j.name)).toEqual(["核对签字"]);
    const signed = materialMilestones({ ...partial, pickingState: "CHECKED", checkedAt: "2026-12-25T02:00:00Z" });
    expect(signed.some(j => j.waiting)).toBe(false);
    expect(signed.at(-1)?.at).toBe("2026-12-25T02:00:00Z");
  });
  it("旧台账和无原车间授权的批次不推断指令、领料时间", () => {
    expect(materialMilestones({ ...rows[0], pickingState: null })).toEqual([]);
    const jobs = materialMilestones({ ...rows[0], pickingState: "RECEIVED" });
    expect(jobs.filter(j => j.waiting).map(j => j.name)).toEqual(["仓库备料"]);
    expect(jobs.some(j => j.at)).toBe(false);
  });
});
