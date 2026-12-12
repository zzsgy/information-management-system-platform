import { describe, expect, it } from "vitest";
import type {
  ProductionBatch,
  BoardInsights,
} from "../../src/platform/productionApi";
import {
  displayEquipment,
  selectBoardBatches,
  timeInStep,
} from "../../src/platform/productionBoardView";

const now = Date.parse("2026-12-11T16:15:00Z");
const batch: ProductionBatch = {
  id: "existing",
  batchNo: "002",
  productName: "成品",
  workshop: "B33",
  stage: "pack",
  routeCode: "B33_FINISHED_V1",
  nodeKey: "fill",
  nodeName: "浆料分装",
  location: "B15 分装间",
  equipment: "浆料分装秤 B15-FZ-01（示例）",
  version: 3,
  updatedAt: "2026-12-11T16:12:00Z",
  isSample: true,
  qcSubmissionId: null,
  qcResult: null,
  qcDocumentNo: null,
};
const all: ProductionBatch[] = [
  batch,
  {
    ...batch,
    id: "stored",
    batchNo: "003",
    stage: "stored",
    nodeKey: "stored",
    nodeName: "正式入库",
    location: "成品仓库",
  },
];
const insights: BoardInsights = {
  events: [],
  entered: [],
  days: [
    { day: "2026-12-12", batchId: "stored", started: false, stored: true },
    { day: "2026-12-05", batchId: "existing", started: true, stored: false },
  ],
};
const select = (key: string) =>
  selectBoardBatches(all, insights, new Set(["existing"]), key, now).map(
    (b) => b.id,
  );

describe("生产大屏明细联动", () => {
  it("B33 移交后仍属于原生产车间，分装图与环形图都能找到同一批", () => {
    for (const key of ["B33", "pack", "chart-pack", "attention", "active"])
      expect(select(key)).toEqual(["existing"]);
    expect(select("B15")).toEqual([]);
    expect(displayEquipment(batch.equipment)).toBe("B15-FZ-01");
  });
  it("按上海自然日联动入库和趋势，当前批次最近更新不能充当投产时间", () => {
    for (const key of [
      "today",
      "chart-day-2026-12-12",
      "chart-stored-7",
      "stored",
    ])
      expect(select(key)).toEqual(["stored"]);
    expect(select("chart-started-7")).toEqual([]);
    expect(select("chart-started-30")).toEqual(["existing"]);
    expect(timeInStep(undefined, now)).toBe("—");
    expect(timeInStep("2026-12-11T14:10:00Z", now)).toBe("2 小时 5 分");
  });
  it("分次交接可从两端查看同一批，继续办理并签字后不再算仓库待交", () => {
    const handover: ProductionBatch = {
      ...batch,
      stage: "prep",
      nodeKey: "pick",
      pickingState: "PARTIAL",
      materials: [
        {
          id: "a",
          name: "物料A",
          planned: 100,
          received: 60,
          remaining: 40,
          unit: "kg",
        },
      ],
    };
    const filter = (key: string) =>
      selectBoardBatches([handover], insights, new Set(), key, now);
    for (const key of ["pick", "prepare", "partial", "chart-prep", "active"])
      expect(filter(key)).toEqual([handover]);
    handover.pickingState = "CHECKED";
    expect(filter("prepare")).toEqual([]);
    expect(filter("partial")).toEqual([]);
    expect(filter("pick")).toEqual([handover]);
  });
  it("同模板不同执行版本列在同一路线，优先办理异常和在产报警，跨车间分装只参与跟踪", () => {
    const running: ProductionBatch = {
      ...batch,
      id: "normal",
      executionRoute: "rev-1",
      stage: "prod",
      nodeKey: "step_4",
    };
    const alarm = { ...running, id: "alarm", executionRoute: "rev-2" };
    const issue = {
      ...batch,
      id: "issue",
      openIssues: [
        {
          id: "x",
          nodeKey: "fill",
          description: "重量有差异",
          assignee: "张三",
          createdAt: batch.updatedAt,
        },
      ],
    };
    const items = [
      ...all,
      running,
      alarm,
      issue,
      { ...running, id: "other", routeCode: "B33_WHITE_V1" },
    ];
    const filter = (key: string) =>
      selectBoardBatches(items, insights, new Set(["alarm"]), key, now).map(
        (b) => b.id,
      );
    expect(filter("route:" + batch.routeCode)).toEqual([
      "issue",
      "alarm",
      "normal",
      "existing",
    ]);
    expect(filter(batch.routeCode)).toEqual(["normal", "alarm"]);
  });
});
