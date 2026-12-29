import { describe, it, expect } from "vitest";
import { announcement, comparison, groupedAlerts, timing } from "../../src/platform/productionWall";
import { addDemoReading, changeDemoRule, demoAction, demoSession } from "../../src/platform/productionWallDemo";
import { batchWindow, compareBatches } from "../../src/platform/productionBatchComparison";

const now = Date.parse("2026-12-25T11:00:00+08:00");
describe("领导经营总览", () => {
  it("暂停计入总历时，作业和等待不重复累计", () => {
    const data = demoSession(now).board;
    const row = (id: string) => data.rows.find((b) => b.id === id)!;
    const r = timing(row("SIM-HR-009"), now);
    expect([r.total, r.active, r.wait]).toEqual([8400, 7200, 0]);
    expect(r.notices).toContain("工序超时");
    expect(timing(row("SIM-HP-009"), now)).toMatchObject({ total: 1260, wait: 2580, notices: ["等待超时"] });
    expect(timing(row("SIM-HP-008"), now).notices).toContain("未更新");
    expect(timing({ ...row("SIM-HP-008"), stopped: true }, now).notices).not.toContain("未更新");
  });
  it("连续超限仅显示最新严重读数，更正和已处理不再提示", () => {
    const session = demoSession(now);
    const groups = groupedAlerts(session.board.alerts);
    expect(groups).toHaveLength(7);
    expect(groups.filter((a) => a.batchNo === "SIM-HP-013").map((a) => a.triggerValue)).toEqual(["81"]);
    expect(announcement(groups.slice(0, 1))).toBe("B33，MaXtar 55 HR，HR 现场记录，模拟读数，严重超上限");
    expect(groups.some((a) => a.corrected || a.status === "DONE")).toBe(false);
    expect(session.alerts.find((a) => a.corrected)).toMatchObject({ currentValue: "67", triggerValue: "77" });
    expect(session.board.follows.map((f) => session.alerts.filter((a) => a.followId === f.id).length)).toEqual([
      2, 2, 1, 1, 1,
    ]);
  });
  it("五条路线共用同一批次目录和预警读数，历史补录不进入在产统计", () => {
    const s = demoSession(now);
    expect(new Set(s.demoBatches.map((b) => b.id)).size).toBe(98);
    expect(s.board.rows.filter((b) => b.stage !== "stored")).toHaveLength(34);
    expect(s.board.rows.filter((b) => b.stage === "stored")).toHaveLength(2);
    expect(s.directory.metrics).toHaveLength(37);
    expect(s.directory.rules.filter((r) => !r.validUntil && r.enabled)).toHaveLength(14);
    for (const code of ["HR", "MM", "AF", "HP"]) {
      const { prior, current } = batchWindow(s.demoBatches, code, "");
      expect(prior).toHaveLength(5);
      expect(current?.batchNo).toBe("SIM-" + code + "-006");
      const score = compareBatches(s.demoRecords, current, prior).find((c) => c.row.metricId === code + "N")!;
      expect(score.range).toEqual({ low: 65, high: 68 });
      expect(score.status).toBe(["HR", "AF"].includes(code) ? "偏高" : "偏低");
      const a = s.alerts.find((a) => a.batchNo === current!.batchNo)!;
      const samples = s.trends[a.metricId];
      expect(
        comparison([...samples, { ...samples.at(-1)!, pointTag: "other", value: "988" }], a).at(-1)?.value,
      ).toBe(score.value);
      expect(s.demoRecords.find((r) => r.readingId === a.readingId)?.value).toBe(a.triggerValue);
    }
  });
  it("位号优先、边界、停用回退和规则版本只作用于新记录，重置后恢复", () => {
    const s = demoSession(now),
      b = s.demoBatches.find((b) => b.id === "SIM-AF-009")!;
    const special = s.directory.rules.find((r) => r.tag === b.tag)!;
    expect(addDemoReading(s, b, 80)).toBeUndefined();
    expect(addDemoReading(s, b, 81)).toMatchObject({ severe: false });
    changeDemoRule(s.directory, { ...special, enabled: false });
    const a = addDemoReading(s, b, 81)!;
    expect(a).toMatchObject({ severe: true, highLimit: "75", ruleVersion: 2 });
    const rule = s.directory.rules.find((r) => r.metricId === a.metricId && !r.pointId && !r.validUntil)!;
    expect(() => changeDemoRule(s.directory, { ...rule, severeLow: "62" })).toThrow("严重下限");
    changeDemoRule(s.directory, { ...rule, highLimit: "81", severeHigh: "95" });
    expect(addDemoReading(s, b, 81)).toBeUndefined();
    expect(addDemoReading(s, b, 82)).toMatchObject({ ruleVersion: 3, severe: false });
    expect(a.highLimit).toBe("75");
    demoAction(a, "ACK", "跟进");
    expect(s.board.alerts.find((x) => x.id === a.id)?.status).toBe("ACK");
    expect(demoSession(now).alerts.some((x) => x.id === a.id)).toBe(false);
  });
});
