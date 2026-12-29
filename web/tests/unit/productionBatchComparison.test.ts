import { describe, expect, it } from "vitest";
import { batchWindow, compareBatches, referenceComparisons, type LeaderBatch } from "../../src/platform/productionBatchComparison";
import { demoBatches, demoRecords } from "../../src/platform/productionBatchDemo";

const route = demoBatches[0].routeCode;
const { current, prior } = batchWindow(demoBatches, route, "");
const temperature = demoRecords.find(r => r.batchId === current.id && r.metricId === "temp" && r.occurrence === 2)!;

describe("领导大屏历史批次对比", () => {
  it("在线对比采用服务端子项代表值，原记录按读数定位，均值不标记某次实测", () => {
    const first = {...temperature,readingId:"r1",occurrence:1,value:"0"};
    const last = {...temperature,readingId:"r2"};
    const input = {metricId:"temp",readingId:"r1",value:"0",pointTag:null,
      referenceIds:prior.slice(-3).map(b=>b.id),referenceValues:["10","20","30"]};
    const [min] = referenceComparisons([first,last],current,demoBatches,[{...input,method:"MIN"}]);
    expect(min.row).toBe(first);
    expect(min.status).toBe("偏低");
    expect(min.points.map(p=>p.batch.id)).toEqual(input.referenceIds);
    const [mean] = referenceComparisons([first,last],current,demoBatches,[{...input,method:"AVG",readingId:null,value:"39.5"}]);
    expect(mean.row).not.toBe(first);
    expect(mean.row.value).toBe("39.5");
    expect(mean.status).toBe("偏高");
  });
  it("同一产品温度偏高、转速偏低、时长正常，另一产品独立计算", () => {
    const results = compareBatches(demoRecords, current, prior);
    expect(results.map(c => [c.row.metricName, c.status, c.value])).toEqual([
      ["温度", "偏高", 79], ["搅拌转速", "偏低", 168], ["运行时长", "范围内", 42],
    ]);
    expect(results[0].range).toEqual({ low: 65, high: 68 });
    expect(results[0].points.map(p => p.value)).toEqual([65, 67, 66, 68, 66]);
    const other = batchWindow(demoBatches, demoBatches.at(-1)!.routeCode, "");
    expect(compareBatches(demoRecords, other.current, other.prior)[0].status).toBe("偏低");
  });

  it("取同版本此前最近五批，包含导入及补录，排除其他在产批、未知日期和未来记录", () => {
    const extra: LeaderBatch[] = [
      { ...prior[0], id: "older", lastAt: "2026-01-01T00:00:00Z" },
      { ...prior[0], id: "unknown", lastAt: null, dataOrigin: "EXCEL" },
      { ...prior[0], id: "later", lastAt: "2026-12-30T00:00:00Z", dataOrigin: "MANUAL" },
      { ...current, id: "other" }, { ...prior[0], id: "v2", routeCode: "version2" },
    ];
    const rows: LeaderBatch[] = [...extra, current, { ...prior[0], dataOrigin: "EXCEL" },
      { ...prior[1], dataOrigin: "MANUAL" }, ...prior.slice(2)];
    const picked = batchWindow(rows, route, current.id);
    expect(picked.current.id).toBe(current.id);
    expect(picked.prior.map(b => b.id)).toEqual(prior.map(b => b.id));
    expect(picked.history).toHaveLength(8);
    expect(batchWindow(rows, route, "other").current.id).toBe("other");
  });

  it("按实测时间取末值，等于历史边界为范围内，零值有效", () => {
    for (const [value, status] of [["65","范围内"], ["68","范围内"], ["0","偏低"]]) {
      const records = [{ ...temperature, value, occurrence: 3 }, ...demoRecords,
        { ...temperature, value: "999", measuredAt: null },
        { ...temperature, value: "999", measuredAt: "2026-12-25T00:00:00Z", occurrence: 4 }];
      const result = compareBatches(records, current, prior)[0];
      expect(result.status).toBe(status);
      expect(result.value).toBe(Number(value));
    }
  });

  it("缺测、单位不一致和请验值不补零，样本不足或仅有历史时不报异常", () => {
    const rows = prior.map((b,i) => ({
      ...temperature, batchId: b.id, testName: i === 0 ? "送检" : null,
      unit: i === 1 ? "K" : "℃", value: i === 2 ? null : "10",
    }));
    const result = compareBatches([temperature, ...rows], current, prior)[0];
    expect(result.points).toHaveLength(2);
    expect(result.status).toBe("样本不足");
    expect(result.range).toBeNull();
    expect(compareBatches(rows, undefined, prior)).toEqual([]);
  });
});
