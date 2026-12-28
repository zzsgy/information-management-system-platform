import { demoBatches, demoRecords } from "./productionBatchDemo";

/** 模拟预警和历史批次共用 B33 的批号、设备与有效读数。 */
const b33 = demoBatches.filter(b => !b.stored).flatMap(batch =>
  demoRecords.filter(r => r.batchId === batch.id && r.valueType === "NUMBER" && r.occurrence === 1).map(r => ({
    id: batch.routeCode + "-" + r.metricId, key: r.metricId, name: r.metricName!, unit: r.unit!,
    routeCode: batch.routeCode, productName: batch.productName, productVersion: batch.productVersion,
    executionSite: batch.executionSite, nodeKey: r.nodeKey, displayNo: r.displayNo,
    nodeName: r.nodeName, formName: r.formName!,
  })));

const slurry = {
  routeCode: "AFF", productName: "模拟亲和产品", productVersion: 1, executionSite: "B15",
  nodeKey: "pack", displayNo: "05", nodeName: "浆料分装及贴签", formName: "分装复核记录",
};
const powder = { ...slurry, routeCode: "HAP", productName: "模拟羟基磷灰石", nodeName: "干粉分装" };
const metrics = [
  ...b33,
  { ...slurry, id: "AFF-weight", name: "分装净重", unit: "g" },
  { ...slurry, id: "AFF-time", name: "复核用时", unit: "min" },
  { ...powder, id: "HAP-weight", name: "分装净重", unit: "g" },
  { ...powder, id: "HAP-count", name: "标签差异数", unit: "件" },
  { ...powder, id: "HAP-time", name: "复核用时", unit: "min" },
];
const pointB = { ...slurry, id: "scale-b", tag: "SIM-W2", deviceCode: "模拟分装秤 B" };
const changed = "2026-12-24T08:00:00+08:00";

/** 直接指定各示例触发时的规则快照，避免用今天的规则重算旧记录。 */
function rule(metricId: string, lowLimit: string | null, highLimit: string | null,
  options: { previous?: boolean; version?: number; disabled?: boolean; point?: typeof pointB } = {}) {
  const { previous, version = 1, disabled, point } = options;
  return {
    id: [metricId, point?.id ?? "all", version].join("-"), metricId, version,
    pointId: point?.id ?? null, tag: point?.tag ?? null, deviceCode: point?.deviceCode ?? null,
    unit: metrics.find(m => m.id === metricId)!.unit, lowLimit, highLimit,
    severeHigh: metricId==="DEMO-0-temp" ? "78" : null,
    enabled: !disabled, author: "模拟主管", validUntil: previous ? changed : null,
    validFrom: version === 1 ? "2026-12-01T08:00:00+08:00" : changed,
  };
}

const weight = rule("AFF-weight", "98", "102", { version: 2 });
const oldWeight = rule("AFF-weight", "99", "101", { previous: true });
const scaleB = rule("AFF-weight", "98.5", "101.5", { point: pointB });
const time = rule("AFF-time", null, "25");
const dryWeight = rule("HAP-weight", "49", null);
const labels = rule("HAP-count", null, "0");
const disabledTime = rule("HAP-time", null, "30", { version: 2, disabled: true });
const oldTime = rule("HAP-time", null, "30", { previous: true });

/** 仅模拟预警处理，阈值规则仍然只读。MMA 的转速、运行时长保留为有趋势但未配置预警的对照项。 */
export const directory = {
  metrics, points: [pointB], canManage: false, canHandle: true,
  rules: [
    rule("DEMO-0-temp", "60", "75"), rule("DEMO-0-speed", "180", "220"),
    rule("DEMO-0-duration", "40", "44"), rule("DEMO-1-temp", "44", "50"),
    weight, oldWeight, scaleB, time, dryWeight, labels,
    disabledTime, oldTime,
  ],
};

type Action = "ACK" | "NOTE" | "DONE";
type Steps = [Action, string][];
interface Reading {
  batchId: string; batchNo: string; equipmentSnapshot: string | null; pointTag: string | null;
  measuredAt: string; occurrence: number; value: string; rev: number;
}

/** 多个预警版本共用同一条读数。趋势只收录更正后的值。 */
function sample(metricId: string, row: Reading) {
  const metric = metrics.find(m => m.id === metricId)!;
  return {
    ...row, unit: metric.unit, runId: row.batchId + "-" + metric.nodeKey,
    readingId: row.batchId + "-" + metricId + "-" + row.occurrence,
    recordedAt: new Date(Date.parse(row.measuredAt) + (row.rev === 1 ? 1 : 11) * 60000).toISOString(),
  };
}

function alertSnapshot(row: ReturnType<typeof sample>, limits: ReturnType<typeof rule>, steps: Steps,
  original?: string) {
  const metric = metrics.find(m => m.id === limits.metricId)!;
  const rev = original === undefined ? row.rev : 1;
  const triggerValue = original ?? row.value;
  const triggeredAt = original === undefined ? row.recordedAt : new Date(Date.parse(row.measuredAt) + 60000).toISOString();
  const direction: "HIGH" | "LOW" = limits.highLimit !== null && Number(triggerValue) > Number(limits.highLimit) ? "HIGH" : "LOW";
  const actions = steps.map(([action, note], i) => ({
    action, note, seq: i + 1, operator: i % 2 ? "主管 B" : "主管 A",
    actedAt: new Date(Date.parse(triggeredAt) + (2 + i * 3) * 60000).toISOString(),
  })).reverse();
  const status: "NEW" | "ACK" | "DONE" = actions[0]?.action === "DONE" ? "DONE" :
    actions.some(a => a.action === "ACK") ? "ACK" : "NEW";
  return {
    id: row.readingId + "-v" + rev, readingId: row.readingId, status, version: actions.length + 1, actions,
    batchNo: row.batchNo, productName: metric.productName, executionSite: metric.executionSite,
    displayNo: metric.displayNo, nodeName: metric.nodeName, formName: metric.formName,
    metricId: metric.id, metricName: metric.name, equipmentSnapshot: row.equipmentSnapshot,
    pointTag: row.pointTag, unit: row.unit, direction, triggerValue, triggeredAt, measuredAt: row.measuredAt, rev,
    severe: !!limits.severeHigh && Number(triggerValue)>Number(limits.severeHigh), severeHigh: limits.severeHigh,
    ruleId: limits.id, ruleVersion: limits.version, lowLimit: limits.lowLimit, highLimit: limits.highLimit,
    corrected: row.rev !== rev, currentValue: row.value, currentRev: row.rev,
  };
}

export const alerts: ReturnType<typeof alertSnapshot>[] = [];
/** 没有实测记录的批次只能作为缺测项，不得当作零值。 */
interface Missing {
  batchId: string; batchNo: string; equipmentSnapshot: null; pointTag: null; runId: string; unit: string;
  readingId: null; occurrence: null; value: null; rev: null; measuredAt: null; recordedAt: null;
}
export const trends: Record<string, (ReturnType<typeof sample> | Missing)[]> = Object.fromEntries(metrics.map(m => [m.id, []]));

const b33Cases: Record<string, Steps> = {
  "DEMO-0-temp": [],
  "DEMO-0-speed": [["ACK", "已通知中控核对该时段的转速记录。"]],
  "DEMO-1-temp": [["ACK", "已收到预警，等待现场反馈。"]],
};
for (const metric of b33) {
  const rows: ReturnType<typeof sample>[] = [];
  trends[metric.id] = rows;
  for (const batch of demoBatches.filter(b => b.routeCode === metric.routeCode)) {
    for (const r of demoRecords.filter(r => r.batchId === batch.id && r.metricId === metric.key)) {
      rows.push(sample(metric.id, {
        batchId: batch.id, batchNo: batch.batchNo, equipmentSnapshot: r.equipmentSnapshot, pointTag: r.pointTag,
        occurrence: r.occurrence!, rev: r.rev!, value: r.value!, measuredAt: r.measuredAt!,
      }));
    }
  }
  if (b33Cases[metric.id]) {
    alerts.push(alertSnapshot(rows.at(-1)!, directory.rules.find(r => r.metricId === metric.id)!, b33Cases[metric.id]));
  }
}

/** 省略 steps 表示当前值没有预警，空数组表示已触发但尚无操作。 */
interface Entry {
  at: string; value: string; steps?: Steps;
  before?: { value: string; steps: Steps };
}

function series(limits: ReturnType<typeof rule>, batchNo: string, day: number, entries: Entry[]) {
  const scale = limits.metricId.endsWith("-weight");
  const dry = limits === dryWeight;
  entries.forEach(({ at, value, before, steps }, i) => {
    const row = sample(limits.metricId, {
      batchId: batchNo, batchNo, occurrence: i + 1, rev: before ? 2 : 1, value,
      measuredAt: "2026-12-" + day + "T" + at + ":00+08:00",
      equipmentSnapshot: scale ? limits.deviceCode ?? (dry ? "模拟干粉秤" : "模拟分装秤 A") : null,
      pointTag: scale ? limits.tag ?? (dry ? "SIM-DW" : "SIM-W") : null,
    });
    trends[limits.metricId].push(row);
    if (before) alerts.push(alertSnapshot(row, limits, before.steps, before.value));
    if (steps) alerts.push(alertSnapshot(row, limits, steps));
  });
}

// 旧版通用规则和秤 B 专用规则都比当前通用规则更窄。
series(oldWeight, "AFF-2612-004", 23, [
  { at: "09:12", value: "101.7", steps: [["DONE", "已按当日 V1 规则复核并登记。"]] },
]);
series(scaleB, "AFF-2612-005", 24, [
  { at: "09:10", value: "101.5" },
  { at: "09:30", value: "98.2", steps: [["ACK", "已确认使用分装秤 B。"], ["NOTE", "已核对对应位号。"], ["DONE", "复核结果已归档。"]] },
  { at: "09:50", value: "99.4", before: { value: "98.4", steps: [["ACK", "已申请核对原始记录。"]] } },
  { at: "10:15", value: "101.8", steps: [["ACK", "该位号适用专用上限 101.5 g。"]] },
]);
series(weight, "AFF-2612-006", 25, [
  { at: "09:10", value: "100.1" },
  { at: "09:30", value: "99.6", before: { value: "996", steps: [] } },
  { at: "09:50", value: "97.2", steps: [["ACK", "已通知分装人员复核称量记录。"], ["DONE", "已核对复称记录，后续读数为 100.3 g。"]] },
  { at: "09:54", value: "100.3" },
  { at: "10:15", value: "98" },
  { at: "10:25", value: "102" },
  { at: "10:39", value: "103.5", steps: [] },
]);
series(time, "AFF-2612-006", 25, [
  { at: "09:15", value: "25", before: { value: "29", steps: [["NOTE", "待核对计时起点。"]] } },
  { at: "10:17", value: "26", steps: [["ACK", ""], ["NOTE", "已核对起止时间。"], ["NOTE", "等待班组补充说明。"]] },
]);

// 更正后仍低于下限时，保留旧触发快照，并为 V2 新增一条独立预警。
series(dryWeight, "HAP-2612-006", 25, [
  { at: "08:32", value: "50", before: { value: "0", steps: [["DONE", "已核实为误录，交由授权人员更正。"]] } },
  { at: "09:05", value: "49" },
  { at: "10:23", value: "48.9", before: { value: "4.89", steps: [["ACK", "请核对小数点位置。"]] }, steps: [] },
]);
series(labels, "HAP-2612-006", 25, [
  { at: "08:50", value: "2", steps: [["NOTE", "已收到复核单。"], ["DONE", "已核对后续清点记录。"]] },
  { at: "08:54", value: "0" },
  { at: "10:31", value: "1", steps: [["NOTE", "已联系现场，尚待确认。"]] },
]);
series(oldTime, "HAP-2612-004", 23, [
  { at: "10:30", value: "32", steps: [["ACK", "确认当时计时记录。"], ["DONE", "记录已复核。"]] },
]);
series(disabledTime, "HAP-2612-006", 25, [
  { at: "09:35", value: "32" },
]);
trends["HAP-count"].unshift({
  batchId: "HAP-2612-004", batchNo: "HAP-2612-004", runId: "HAP-2612-004-pack", unit: "件",
  equipmentSnapshot: null, pointTag: null, readingId: null, occurrence: null, value: null,
  rev: null, measuredAt: null, recordedAt: null,
});
alerts.sort((a, b) => Date.parse(b.triggeredAt) - Date.parse(a.triggeredAt));
