import { describe, expect, it } from "vitest";
import { durationViews, minutesBetween, missingReadings, readingGroups } from "../../src/platform/productionExecution";
import type { ExecutionMetric, ExecutionStep, StepReading } from "../../src/platform/productionApi";

function reading(value: string): StepReading {
  return { id: "reading", occurrence: 1, revisions: [{
    rev: 1, value, unit: "", measuredAt: "2026-09-08T16:30:00Z", recordedAt: "2026-09-08T16:32:00Z",
    recorder: "测试", pointTag: null, reason: null,
  }] };
}

function sugar(): ExecutionStep {
  const from: ExecutionMetric = {
    id: "from", name: "升温开始", mode: "ONCE", operationCode: "heat", inputType: "DATETIME",
    valueType: "TEXT", required: true, readings: [], project: "", unit: "",
  };
  return {
    key: "sugar", name: "溶糖", displayNo: "01", stepCode: "sugar", executionSite: "B33",
    state: "OPEN", ready: false, writer: true, corrector: false,
    operations: [
      { code: "check", name: "准备", note: "核对设备" },
      { code: "heat", name: "升温", note: "" },
      { code: "test", name: "检测", note: "" },
    ],
    forms: [
      { id: "a", name: "过程记录", metrics: [from] },
      { id: "b", name: "升温记录", metrics: [
        { ...from, id: "to", name: "升温结束", required: false },
        { ...from, id: "span", name: "升温时长", valueType: "NUMBER", inputType: "DURATION",
          durationStartId: "from", durationEndId: "to", project: "时长", unit: "min", required: false },
        { ...from, id: "temp", name: "温度", operationCode: "test", valueType: "NUMBER",
          inputType: "NUMBER", mode: "MULTI", unit: "℃", readings: [reading("0")] },
      ] },
    ],
  };
}

describe("按本批工艺填写生产记录", () => {
  it("保留纯说明操作，同一步骤下的多张表合并提交，其他步骤不混入", () => {
    const groups = readingGroups(sugar());
    expect(groups.map(g => g.name)).toEqual(["准备", "升温", "检测"]);
    expect(groups[0]).toMatchObject({ note: "核对设备", metrics: [] });
    expect(groups[1].scope).toEqual({ operationCode: "heat" });
    expect(groups[1].metrics.map(m => m.id)).toEqual(["from", "to", "span"]);
    expect(groups[2].metrics.map(m => m.id)).toEqual(["temp"]);
  });
  it("无步骤的旧批次仍按原表单提交，未授权工序不显示记录", () => {
    const legacy = { ...sugar(), operations: [] };
    expect(readingGroups(legacy).map(g => g.scope)).toEqual([{formId: "a"}, {formId: "b"}]);
    expect(readingGroups({ ...sugar(), forms: undefined })).toEqual([]);
  });
  it("按实际日期跨日，秒差折算到小数点后两位，区分零、负值和缺测", () => {
    const start = "2026-09-08T23:45";
    expect(minutesBetween(start, "2026-09-09T00:15")).toBe(30);
    expect(minutesBetween(start, "2026-09-09T00:15:01")).toBe(30.02);
    expect(minutesBetween(start, start)).toBe(0);
    expect(minutesBetween(start, "2026-09-08T23:40")).toBe(-5);
    expect(minutesBetween(start)).toBeNull();
  });
  it("可分开记录起止时间，用当前修改值和已保存的另一端预览时长", () => {
    const groups = readingGroups(sugar());
    const [from, to, span] = groups[1].metrics;
    expect(missingReadings(groups)).toEqual(["升温 · 升温开始"]);
    from.readings = [reading("2026-09-08T23:45")];
    expect(missingReadings(groups)).toEqual(["升温 · 升温时长（补齐起止时间）"]);
    expect(durationViews(groups, { to: "2026-09-09T00:15" }).get("span")).toMatchObject({ minutes: 30, pending: true });
    to.readings = [reading("2026-09-09T00:15")];
    span.readings = [reading("30")];
    expect(missingReadings(groups)).toEqual([]);
    expect(durationViews(groups, { from: "2026-09-08T23:40" }).get("span")?.minutes).toBe(35);
    expect(durationViews(groups, {}).get("span")?.minutes).toBe(30);
  });
});
