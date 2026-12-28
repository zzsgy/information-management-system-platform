import { describe, expect, it } from "vitest";
import { alerts, directory, trends } from "../../src/platform/productionAlertDemo";

describe("异常预警模拟数据", () => {
  it("只读预警能追溯到当时生效的规则和当前有效读数", () => {
    expect([directory.canManage, directory.canHandle]).toEqual([false, false]);
    expect(new Set(alerts.map(a => a.id)).size).toBe(alerts.length);
    for (const alert of alerts) {
      const rule = directory.rules.find(r => r.id === alert.ruleId)!;
      expect(rule).toMatchObject({
        metricId: alert.metricId, version: alert.ruleVersion, enabled: true,
        lowLimit: alert.lowLimit, highLimit: alert.highLimit, unit: alert.unit,
      });
      expect(Date.parse(alert.triggeredAt)).toBeGreaterThanOrEqual(Date.parse(rule.validFrom));
      if (rule.validUntil) expect(Date.parse(alert.triggeredAt)).toBeLessThan(Date.parse(rule.validUntil));
      if (rule.pointId) expect(rule.tag).toBe(alert.pointTag);
      const rows = trends[alert.metricId].filter(r => r.readingId === alert.readingId);
      expect(rows).toHaveLength(1);
      expect(rows[0]).toMatchObject({
        batchNo: alert.batchNo, value: alert.currentValue, rev: alert.currentRev, measuredAt: alert.measuredAt,
      });
      if (alert.direction === "HIGH") {
        expect(rule.highLimit).not.toBeNull();
        expect(Number(alert.triggerValue)).toBeGreaterThan(Number(rule.highLimit));
      } else {
        expect(rule.lowLimit).not.toBeNull();
        expect(Number(alert.triggerValue)).toBeLessThan(Number(rule.lowLimit));
      }
    }
  });

  it("超限更正后仍超限时，旧版和新版各有独立处理记录", () => {
    const original = alerts.find(a => a.triggerValue === "4.89")!;
    const revised = alerts.find(a => a.readingId === original.readingId && a.rev === 2)!;
    expect(original).toMatchObject({ corrected: true, status: "ACK", currentValue: "48.9", currentRev: 2 });
    expect(revised).toMatchObject({
      corrected: false, status: "NEW", triggerValue: "48.9", ruleId: original.ruleId, actions: [],
    });
    expect(Date.parse(revised.triggeredAt)).toBeGreaterThan(Date.parse(original.actions[0].actedAt));
    expect(alerts.find(a => a.triggerValue === "996")).toMatchObject({ currentValue: "99.6", corrected: true });
    expect(alerts.find(a => a.triggerValue === "0")).toMatchObject({ currentValue: "50", corrected: true, status: "DONE" });
  });

  it("区分正常边界、零值、缺测和规则停用后的读数", () => {
    const entries = trends["AFF-weight"].filter(r => ["98", "102", "101.5"].includes(r.value!));
    expect(entries).toHaveLength(3);
    expect(trends["HAP-count"].map(r => r.value)).toEqual([null, "2", "0", "1"]);
    expect(trends["HAP-time"].map(r => r.value)).toEqual(["32", "32"]);
    for (const row of [...entries, trends["HAP-count"][2], trends["HAP-time"][1]]) {
      expect(alerts.some(a => a.readingId === row.readingId)).toBe(false);
    }
    expect(alerts.find(a => a.triggerValue === "101.8")).toMatchObject({ highLimit: "101.5", pointTag: "SIM-W2" });
    expect(alerts.find(a => a.triggerValue === "101.7")).toMatchObject({ highLimit: "101", ruleVersion: 1 });
  });

  it("备注不改变状态，处理记录按时间倒序展开", () => {
    const notes = alerts.find(a => a.triggerValue === "26")!;
    expect(notes.status).toBe("ACK");
    expect(notes.actions.map(a => a.action)).toEqual(["NOTE", "NOTE", "ACK"]);
    expect(alerts.find(a => a.triggerValue === "1")).toMatchObject({ status: "NEW", actions: [{ action: "NOTE" }] });
    expect(alerts.some(a => a.status === "DONE" && a.actions.length === 1)).toBe(true);
    for (const alert of alerts) {
      expect(alert.version).toBe(alert.actions.length + 1);
      if (alert.status === "DONE") expect(alert.actions[0].action).toBe("DONE");
      if (alert.actions.length) expect(Date.parse(alert.actions.at(-1)!.actedAt)).toBeGreaterThan(Date.parse(alert.triggeredAt));
    }
  });
});
