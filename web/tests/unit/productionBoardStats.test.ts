import { describe, expect, it } from "vitest";
import {
  boardDay,
  dailyStats,
  stageStats,
} from "../../src/platform/productionBoardStats";

describe("生产经营大屏统计", () => {
  it("按上海自然日截取近七天，区分在图内记两次和列表只展示同一批一次", () => {
    const now = Date.parse("2026-12-31T16:00:01Z");
    expect(boardDay(now)).toBe("2027-01-01");
    const series = dailyStats(
      [{ id: "A" }, { id: "B" }],
      [
        { day: "2026-12-25", batchId: "B", started: true, stored: false },
        { day: "2026-12-26", batchId: "B", started: true, stored: false },
        { day: "2027-01-01", batchId: "A", started: true, stored: true },
        { day: "2027-01-01", batchId: "C", started: false, stored: true },
      ],
      boardDay(now),
      7,
    );
    expect(series).toHaveLength(7);
    expect(series[0]).toMatchObject({ day: "2026-12-26", started: ["B"] });
    expect(series[1].ids).toEqual([]);
    expect(series.at(-1)).toMatchObject({
      started: ["A"],
      stored: ["A"],
      ids: ["A"],
    });
    expect(dailyStats([], [], boardDay(now), 30)).toHaveLength(30);
  });

  it("排除已入库和缺少进入时间的样本，环图仍保留无时间的在途批次", () => {
    const groups = stageStats(
      [
        { id: "A", stage: "prod" },
        { id: "B", stage: "prod" },
        { id: "C", stage: "prod" },
        { id: "D", stage: "stored" },
        { id: "E", stage: "inspect" },
      ],
      [
        { batchId: "A", at: "2026-12-12T08:00:00+08:00" },
        { batchId: "B", at: "2026-12-12T10:00:00+08:00" },
      ],
      Date.parse("2026-12-12T12:00:00+08:00"),
    );
    expect(groups.flatMap((s) => s.ids)).toEqual(["A", "B", "C", "E"]);
    expect(groups.find((s) => s.key === "chart-prod")).toMatchObject({
      mean: 10_800_000,
      measured: 2,
    });
    expect(groups.find((s) => s.key === "chart-inspect")?.mean).toBeNull();
  });
});
