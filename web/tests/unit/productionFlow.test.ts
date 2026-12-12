import { describe, expect, it } from "vitest";
import { flowChanges, flowKey, type FlowPoint } from "../../src/platform/productionFlow";

const start: FlowPoint = {
  id: "a",
  batchNo: "001",
  routeCode: "B33_WHITE_V1",
  nodeKey: "work_01",
  nodeName: "溶糖",
  stage: "prod",
};

describe("经营大屏批次流转", () => {
  it("按内部批次识别转序，跨车间只切换到分装节点", () => {
    const handoff: FlowPoint = {
      ...start,
      stage: "pack",
      nodeKey: "transfer",
      nodeName: "B33 移交 B15 分装间",
    };
    expect(flowKey(handoff)).toBe("pack");
    expect(flowChanges([start], [handoff])).toEqual([{ batch: handoff, from: start.routeCode, to: "pack" }]);
    expect(flowChanges([start], [{ ...handoff, id: "b" }])).toEqual([]);
  });
  it("只变更工序才亮起，重刷和重新筛选不播放动画", () => {
    const current = { ...start, equipment: "TK102" };
    expect(flowChanges([start], [current])).toEqual([]);
    expect(flowChanges([], [start])).toEqual([]);
    const next = { ...start, nodeKey: "work_02", nodeName: "乳化" };
    expect(flowChanges([start], [next])).toEqual([{ batch: next, from: start.routeCode, to: start.routeCode }]);
  });
  it("当前工序区分仓库待检和 QC 全检，各用独立筛选条件", () => {
    expect(flowKey({ ...start, stage: "inspect", nodeKey: "quarantine" })).toBe("quarantine");
    expect(flowKey({ ...start, stage: "inspect", nodeKey: "qc" })).toBe("qc");
  });
});
