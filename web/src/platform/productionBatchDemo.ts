import type { BatchRecord, LeaderBatch } from "./productionBatchComparison";

/** 虚构的展示数据，只在主动选择模拟演示时使用，不发送至生产接口。 */
export const demoBatches: LeaderBatch[] = [];
export const demoRecords: BatchRecord[] = [];

for (const [index, productName] of ["MaXtar 55 HR", "MMA"].entries()) {
  const routeCode = "DEMO-" + index;
  const temperatures = index ? [47, 46, 48, 47, 46, 41] : [65, 67, 66, 68, 66, 79];
  const speeds = index ? [119, 120, 118, 121, 120, 120] : [200, 195, 202, 205, 198, 168];
  for (let i = 0; i < 6; i++) {
    const number = String(i + 1).padStart(3, "0");
    const id = routeCode + "-" + number;
    const current = i === 5;
    const day = "2026-12-" + (10 + i * 3) + "T";
    const at = (clock: string) => day + clock + ":00+08:00";
    demoBatches.push({
      id, batchNo: (index ? "MMA" : "HR") + "-2612-" + number, productName, routeCode, productVersion: 1,
      executionSite: "B33", stored: !current, dataOrigin: "ONLINE",
      createdAt: at("08:00"), firstAt: at("08:25"), lastAt: at(current ? "10:40" : "13:00"),
    });
    const device = (index ? "模拟设备 " : "模拟罐 ") + (i % 2 ? "B" : "A");
    const base: BatchRecord = {
      batchId: id, nodeKey: "check", nodeName: "备料复核", displayNo: "01", state: "CLOSED",
      equipmentSnapshot: null, formName: "复核记录", metricId: "check", metricName: "物料核对",
      mode: "ONCE", valueType: "TEXT", unit: null, value: "一致", occurrence: 1, rev: 1,
      measuredAt: at("08:25"), pointTag: null, testName: null, requestNo: null, roundNo: null, conclusion: null, reportNo: null,
    };
    const step: BatchRecord = {
      ...base, nodeKey: "mix", displayNo: "02", nodeName: index ? "混合" : "溶糖", formName: "中控记录",
      equipmentSnapshot: device, state: current ? "OPEN" : "CLOSED", mode: "MULTI", valueType: "NUMBER",
      metricId: "temp", metricName: "温度", pointTag: "SIM-T", unit: "℃",
    };
    const inspection: BatchRecord = {
      ...base, nodeKey: "test", displayNo: "03", nodeName: "中间请验", formName: "请验记录",
      state: current ? null : "CLOSED", metricId: "appearance", metricName: "外观", testName: "过程检验",
      requestNo: current ? null : 1, roundNo: current ? null : 1, conclusion: current ? null : "符合",
      reportNo: current ? null : "SIM-QC-" + number, measuredAt: current ? null : at("11:20"), value: current ? null : "符合",
    };
    demoRecords.push(base,
      { ...step, value: String(temperatures[0]), measuredAt: at("10:10") },
      { ...step, value: String(temperatures[i]), measuredAt: at("10:40"), occurrence: 2 },
      { ...step, metricId: "speed", metricName: "搅拌转速", unit: "rpm", pointTag: "SIM-S",
        value: String(speeds[i]), measuredAt: at("10:38") },
      { ...step, metricId: "duration", metricName: "运行时长", unit: "min", pointTag: null, mode: "ONCE",
        value: String([42, 40, 44, 41, 43, 42][i]), measuredAt: at("10:40") },
      inspection,
      { ...base, nodeKey: "finish", nodeName: "生产复核", displayNo: "04", formName: "完工记录",
        metricId: "finish", metricName: "复核结果", state: current ? null : "CLOSED",
        value: current ? null : "完成", measuredAt: current ? null : at("13:00") },
    );
  }
}
