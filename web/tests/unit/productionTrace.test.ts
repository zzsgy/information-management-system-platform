import { describe, expect, it } from "vitest";
import { traceLocation, traceSteps, type TraceMetric, type TraceNode } from "../../src/platform/productionTrace";

const batch = { batchId: "batch", batchNo: "6231261013" };
function cleaning(key: string): TraceNode {
  const reading = {
    rev: 1, value: "0", unit: "℃", measuredAt: null, recordedAt: "2026-09-15T18:01:22Z",
    recorder: "张工", pointTag: "TT01", reason: null,
  };
  const metric: TraceMetric = {
    id: key + "-temp", operationCode: "test", name: "清洗温度", project: "温度", inputType: "NUMBER",
    mode: "MULTI", required: true, trendEnabled: true, valueType: "NUMBER", unit: "℃",
    readings: [
      { id: key + "-first", occurrence: 1, revisions: [reading] },
      { id: key + "-second", occurrence: 2, revisions: [
        { ...reading, rev: 2, value: "15", reason: "核对原始记录" }, { ...reading, value: "51" },
      ] },
    ],
  };
  return {
    key, name: "清洗", seq: 1, stage: "prod", displayNo: "01", executionSite: "B33", stepCode: key,
    visible: true, quality: [], documents: [], pauses: [], issues: [], decisions: [],
    operations: [{ code: "prepare", name: "准备", note: "核对设备" }, { code: "test", name: "测量", note: "" }],
    forms: [
      { id: "temp", name: "温度记录", metrics: [metric] },
      { id: "weight", name: "重量记录", metrics: [{ ...metric, id: key + "-weight", name: "重量", unit: "kg", readings: [] }] },
    ],
  };
}

describe("批次追溯", () => {
  const first = cleaning("first"), second = cleaning("second");
  const data = { nodeKey: first.key, nodes: [first, second] };
  it("同名工序按原指标定位，预警定位到具体实测和触发版本", () => {
    expect(traceLocation(data, { ...batch, metricId: "second-temp" })).toMatchObject({ nodeKey: "second", missing: false });
    const old = { ...batch, readingId: "second-second", rev: 1 };
    expect(traceLocation(data, old)).toMatchObject({
      nodeKey: "second", metricId: "second-temp", readingId: old.readingId, rev: 1, missing: false,
    });
    expect(traceLocation(data, { ...old, rev: 3 })).toMatchObject({ missing: true, readingId: undefined });
  });
  it("隐藏车间不可选，明确提示原记录不可见，按授权回到可查看的节点", () => {
    const scoped = { nodeKey: first.key, nodes: [{ ...first, visible: false }, second] };
    expect(traceLocation(scoped, { ...batch, metricId: "first-temp" })).toMatchObject({
      nodeKey: "second", metricId: undefined, missing: true,
    });
    expect(traceLocation(scoped, batch)).toMatchObject({ nodeKey: "second", missing: false });
    expect(traceLocation(data, { ...batch, nodeKey: "second" })).toMatchObject({ nodeKey: "second", missing: false });
  });
  it("保留纯操作说明，多次读数和原值更正只占一个已填项，不抹掉零值或空实测时间", () => {
    const steps = traceSteps(first);
    expect(steps.map(s => [s.name, s.filled, s.metrics.length])).toEqual([["准备", 0, 0], ["测量", 1, 2]]);
    const samples = steps[1].metrics[0].readings;
    expect(samples[0].revisions[0]).toMatchObject({ value: "0", measuredAt: null });
    expect(samples[1].revisions.map(v => v.value)).toEqual(["15", "51"]);
  });
  it("旧工艺按表单展示已填与未填记录", () => {
    const steps = traceSteps({ ...first, operations: [] });
    expect(steps.map(s => [s.name, s.filled])).toEqual([["温度记录", 1], ["重量记录", 0]]);
  });
});
