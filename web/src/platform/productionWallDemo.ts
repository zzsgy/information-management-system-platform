import { productionLocal } from "./productionApi";
import { minutesBetween } from "./productionExecution";
import { maxtarSamples } from "./productionMaxtarDemo";
import type { BatchRecord, LeaderBatch } from "./productionBatchComparison";
import type { Action, Detail, Directory, Rule } from "./productionLeader";
import { day, type WallData, type WallRow, type WallAlert } from "./productionWall";

export const demoPeople = [
  ["SIM33", "员工 A（B33）"],
  ["SIM15", "员工 B（B15）"],
  ["SIM03", "员工 C（协办）"],
  ["SIM04", "员工 D（抄送）"],
].map(([id, name]) => ({ id, employeeNo: id, name }));

const products = [
  ["HR", "MaXtar 55 HR", "B33"],
  ["MM", "MMA", "B33"],
  ["AF", "B15 亲和产品", "B15"],
  ["HP", "B15 干粉产品", "B15"],
] as const;
const stages = [
  ["生产指令单", "prep"],
  ["仓库备料", "prep"],
  ["生产领料", "prep"],
  ["现场记录", "prod"],
  ["完工复核", "prod"],
  ["移交 B15 分装间", "pack"],
  ["沉降", "pack"],
  ["均浆", "pack"],
  ["浆料分装及贴签", "pack"],
  ["仓库待检区接收", "inspect"],
  ["QC 成品全检", "inspect"],
  ["QA 放行登记", "qa"],
  ["正式入库", "stored"],
];
type Scenario = [node: number, description: string, value?: number];
const cases: Record<string, Scenario[]> = {
  HR: [
    [4, "严重偏高 · 可转交或电话联系", 79],
    [1, "生产指令草稿"],
    [3, "已交接待签字 · 单据编号待核对"],
    [4, "暂停跟进 · 等待纸单补齐", 65],
    [6, "B33 已移交 · 等 B15 签收", 67],
    [10, "待检区已接收", 66],
    [11, "全检合格 · 等待放行", 65],
    [5, "已登记复核件数", 65],
    [4, "已电话联系 · 无待办", 59],
  ],
  MM: [
    [4, "严重偏低 · 已反馈进展并附核对单", 43],
    [2, "指令已下达 · 等仓库接收"],
    [3, "领料核对完成 · 待开工"],
    [4, "已恢复 · 签名核对通过", 68],
    [6, "B15 已接收 · 沿用 B33 总批号", 68],
    [11, "待送检", 66],
    [12, "放行登记完成 · 等待入库", 67],
    [4, "等于上限 · 历史偏高", 75],
    [4, "已确认并处理", 57],
  ],
  AF: [
    [4, "普通偏高 · 合并反馈待确认", 77],
    [2, "已接单 · 等仓库备料"],
    [4, "中间请验 · 等待报告", 66],
    [4, "备用设备 · 适用专用规则", 78],
    [9, "浆料分装及贴签", 68],
    [11, "已送检 · 等待结果", 68],
    [13, "今日入库", 68],
    [4, "77 更正为 67 · 原预警留痕", 67],
    [4, "转交后领导确认结束", 79],
  ],
  HP: [
    [4, "普通偏低 · 合并反馈待确认", 56],
    [2, "已备料 · 等待交接"],
    [4, "数据未更新 · 计划逾期", 65],
    [4, "工序结束 · 等待下一步", 66],
    [9, "干粉分装", 68],
    [11, "全检不合格 · 暂停放行", 67],
    [13, "今日入库", 68],
    [4, "连续超限 · 超时已催办", 81],
    [4, "已退回 · 要求补充反馈", 58],
  ],
};

export interface DemoBatch extends LeaderBatch {
  row: WallRow;
  scenario: string;
  /** 补录单上的生产日期，缺失时沿用首次实测日。 */
  historyDate?: string;
  nodes: string[];
  tag: string;
  qc: string;
}
type Reading = BatchRecord & { batchNo: string; readingId: string; runId: string; recordedAt: string | null; startTime?: string; endTime?: string };
export interface DemoSession {
  board: WallData;
  alerts: (Detail & WallAlert)[];
  directory: Directory;
  demoBatches: DemoBatch[];
  demoRecords: Reading[];
  trends: Record<string, Reading[]>;
  logs: Record<string, string[]>;
  people: typeof demoPeople;
}

export function changeDemoRule(
  directory: Directory,
  rule: Pick<
    Rule,
    "metricId" | "pointId" | "enabled" | "lowLimit" | "highLimit" | "standardValue" | "severeHigh" | "severeLow" | "staleMinutes"
  >,
  at = new Date().toISOString(),
) {
  const { metricId, pointId, lowLimit, highLimit, severeLow, severeHigh, staleMinutes } = rule;
  const old = directory.rules.find((r) => r.metricId === metricId && r.pointId === pointId && !r.validUntil);
  const num = (v?: string | null) => (v == null || v === "" ? null : Number(v));
  const lo = num(lowLimit),
    hi = num(highLimit),
    sl = num(severeLow),
    sh = num(severeHigh);
  const standard = num(rule.standardValue);
  if ([lo, hi, sl, sh, standard].some((x) => x !== null && !Number.isFinite(x))) throw new Error("请填写有效数字");
  if (lo === null && hi === null) throw new Error("至少填写一个界限");
  if (lo !== null && hi !== null && lo > hi) throw new Error("下限不能大于上限");
  if (standard !== null && ((lo !== null && standard < lo) || (hi !== null && standard > hi)))
    throw new Error("标准值应在上下限范围内");
  if (sl !== null && (lo === null || sl >= lo)) throw new Error("严重下限应低于普通下限");
  if (sh !== null && (hi === null || sh <= hi)) throw new Error("严重上限应高于普通上限");
  if (staleMinutes != null && (!Number.isInteger(staleMinutes) || staleMinutes < 1))
    throw new Error("未更新时间请填正整数");
  const point = directory.points.find((p) => p.id === pointId);
  const version = (old?.version || 0) + 1;
  if (old) old.validUntil = at;
  directory.rules.unshift({
    ...rule,
    id: [metricId, pointId, version].join("-"),
    version,
    tag: point?.tag ?? null,
    deviceCode: point?.deviceCode ?? null,
    unit: directory.metrics.find((m) => m.id === metricId)!.unit,
    author: "模拟领导",
    validFrom: at,
    validUntil: null,
    lowLimit: lowLimit || null,
    highLimit: highLimit || null,
    severeLow: severeLow || null,
    severeHigh: severeHigh || null,
  });
}

export function demoAction(item: Detail, action: Action, note: string, actedAt = new Date().toISOString()) {
  item.actions.unshift({ seq: item.version++, action, note, operator: "演示用户", actedAt });
  if (action !== "NOTE") item.status = action;
}

function record(
  session: DemoSession,
  b: DemoBatch,
  key: string,
  value: string,
  at: string,
  pointTag: string | null,
  occurrence = 1,
): Reading {
  const metric = session.directory.metrics.find((m) => m.id === b.routeCode + key)!;
  const { id: metricId, nodeKey, nodeName, displayNo, formName, unit } = metric;
  const row: Reading = {
    batchId: b.id,
    batchNo: b.batchNo,
    nodeKey,
    nodeName,
    displayNo,
    formName,
    unit,
    metricId,
    metricName: metric.name,
    equipmentSnapshot: pointTag ? b.row.equipment! : null,
    valueType: "NUMBER",
    mode: metric.mode ?? "ONCE",
    value,
    pointTag,
    state: b.dataOrigin !== "ONLINE" ? "HISTORY" : b.row.nodeKey === nodeKey && !b.row.endedAt ? "OPEN" : "CLOSED",
    occurrence,
    measuredAt: at,
    rev: 1,
    recordedAt: at,
    runId: b.id + nodeKey,
    readingId: b.id + metricId + occurrence,
    testName: null,
    requestNo: null,
    roundNo: null,
    conclusion: null,
    reportNo: null,
  };
  session.demoRecords.push(row);
  session.trends[metricId].push(row);
  return row;
}

/** 阈值和版本在触发时复制，之后改规则不重算当时的预警。 */
export function addDemoReading(s: DemoSession, b: DemoBatch, value: number, at = new Date().toISOString()) {
  const key = b.routeCode + "N";
  const occurrence = s.trends[key].filter((r) => r.batchId === b.id).length + 1;
  const row = record(s, b, "N", String(value), at, b.tag, occurrence);
  b.lastAt = b.row.measuredAt = b.row.updatedAt = at;
  b.row.staleName = undefined;
  const rules = s.directory.rules.filter((r) => r.metricId === key && r.enabled && !r.validUntil);
  const rule = rules.find((r) => r.tag === b.tag) ?? rules.find((r) => !r.pointId);
  if (!rule || b.dataOrigin !== "ONLINE") return;
  const { lowLimit, highLimit, severeLow, severeHigh } = rule;
  const direction =
    highLimit !== null && value > Number(highLimit)
      ? "HIGH"
      : lowLimit !== null && value < Number(lowLimit)
        ? "LOW"
        : null;
  if (!direction) return;
  const severe =
    (severeHigh != null && value > Number(severeHigh)) || (severeLow != null && value < Number(severeLow));
  const prior = s.alerts.find(
    (a) =>
      a.batchNo === b.batchNo &&
      a.readingId === b.id + key + (occurrence - 1) &&
      a.status !== "DONE" &&
      !a.corrected &&
      a.direction === direction,
  );
  const ownerId = b.executionSite === "B33" ? "SIM33" : "SIM15";
  const a: DemoSession["alerts"][number] = {
    ...rule,
    id: row.readingId,
    readingId: row.readingId,
    batchNo: b.batchNo,
    productName: b.productName,
    executionSite: b.executionSite,
    nodeName: row.nodeName,
    displayNo: row.displayNo,
    formName: row.formName!,
    metricName: row.metricName!,
    pointTag: b.tag,
    equipmentSnapshot: row.equipmentSnapshot,
    triggerValue: String(value),
    currentValue: String(value),
    direction,
    severe,
    measuredAt: at,
    triggeredAt: at,
    status: "NEW",
    actions: [],
    corrected: false,
    rev: 1,
    currentRev: 1,
    ruleVersion: rule.version,
    version: 1,
    ownerId,
    siteOwner: s.board.shops!.find((p) => p.workshop === b.executionSite)?.personId,
    episode: prior?.episode ?? prior?.id,
    followId: prior?.followId,
  };
  if (a.followId) {
    const f = s.board.follows.find((f) => f.id === a.followId)!;
    f.total++;
  }
  s.alerts.unshift(a);
  return a;
}

/** 这批演示纸单只在历史目录和趋势中可见，不进入在产队列或在线预警。 */
function appendMaxtarHistory(session: DemoSession) {
  const product = { routeCode: "HPR35", productName: "MaXtar 35 HPR", productVersion: 1, executionSite: "B33" };
  // 按原次序追加模拟子项，保留既有纸单的指标 ID、默认前三条曲线及其配色。
  const timers = [
    "升温至92℃", "反应", "降温", "加水至28℃", "升温前等待", "溶解", "加料", "调节pH", "乙酸搅拌", "静置", "转移",
  ];
  const viscosity = [
    "92℃粘度（在线）", "92℃粘度（手动）", "溶解结束粘度（在线）", "降温结束粘度", "反应结束粘度",
    "溶解结束粘度（手动）", "加NaOH+AGE后粘度", "加60%乙酸后粘度",
  ];
  const sugar = { nodeKey: "SUGAR", displayNo: "01", nodeName: "溶糖", formName: "溶糖过程记录" };
  const emulsion = { nodeKey: "EMULSIFY", displayNo: "02", nodeName: "乳化", formName: "乳化过程记录" };
  // 趋势根据最近批次定位到这组样本，原演示的规则维护和录入顺序保持不变。
  const lastBatchAt = maxtarSamples.at(-1)!.slots[0][0] + "+08:00";
  function metric(step: typeof sugar, key: string, project: string, name: string, unit: string) {
    const id = product.routeCode + key;
    session.directory.metrics.push({
      ...product, ...step, id, name, project, unit, lastBatchAt, historyOnly: true,
      mode: key === "TEMP" ? "MULTI" : "ONCE", inputType: project === "时长" ? "DURATION" : "NUMBER",
    });
    session.trends[id] = [];
  }
  timers.forEach((name, i) => metric(sugar, "T" + i, "时长", name, "min"));
  viscosity.forEach((name, i) => metric(sugar, "V" + i, "粘度", name, "cP"));
  metric(sugar, "TEMP", "温度", "温度实测", "℃");
  metric(sugar, "WEIGHT", "重量", "物料重量", "kg");
  metric(sugar, "SAMPLE", "重量", "样品重量", "g");
  metric(emulsion, "EMTEMP", "温度", "温度实测", "℃");
  metric(emulsion, "D1", "粒径", "粒径1", "μm");
  metric(emulsion, "D2", "粒径", "粒径2", "μm");

  for (const sample of maxtarSamples) {
    const { no: id, slots, vis } = sample;
    // 沿用原模拟纸单的测量时点。偏移量以分钟计，跨日仍按北京时间计算。
    const at = (time: string, offset = 0) => new Date(Date.parse(time + "+08:00") + offset * 60000).toISOString();
    const [[start, heated], [reactionStart, reacted], [, cooled]] = slots;
    const firstAt = at(start), lastAt = at(cooled, 81);
    const batch: DemoBatch = {
      ...product, id, batchNo: id, dataOrigin: "MANUAL", stored: false, createdAt: firstAt, firstAt, lastAt,
      historyDate: start.slice(0, 10), nodes: [sugar.nodeName, emulsion.nodeName], tag: "", qc: "",
      scenario: "溶糖与乳化工艺记录",
      row: {
        id, batchNo: id, productName: product.productName, workshop: "B33", site: "B33",
        nodeKey: emulsion.nodeKey, nodeName: emulsion.nodeName, stage: "prod", position: 2, steps: 2,
        createdAt: firstAt, startedAt: firstAt, updatedAt: lastAt, endedAt: lastAt, pausedSeconds: 0,
      },
    };
    session.demoBatches.push(batch);
    // 仅在演示中按样本时刻生成可复现的分段，分段可与升温、降温总时段重叠，不参与累计。
    // 起止字段与原纸单一样使用北京时间，记录时刻才转成 UTC。
    const shift = (time: string, minutes: number) => productionLocal(at(time, minutes)).slice(0, 16);
    const seed = Number(start.slice(-2));
    const watered = shift(start, 11 + seed % 15);
    const dissolved = shift(heated, 4);
    const adjusted = shift(reacted, 10 + seed % 7);
    const rested = shift(cooled, 8 + seed % 3);
    const intervals = [
      ...slots,
      [start, watered], [watered, shift(watered, 14 + seed % 5)],
      [shift(dissolved, -(125 + seed % 11)), dissolved], [shift(reactionStart, -(1 + seed % 2)), reactionStart],
      [reacted, adjusted], [adjusted, shift(adjusted, 5 + seed % 6)],
      [cooled, rested], [rested, shift(rested, 8 + seed % 5)],
    ];
    intervals.forEach(([startTime, endTime], i) => {
      const duration = record(session, batch, "T" + i, String(minutesBetween(startTime, endTime)), at(endTime), null);
      duration.startTime = startTime;
      duration.endTime = endTime;
      // 起止时间保留在批次明细里，不能当作独立数值曲线。
      for (const [label, value] of [["开始", startTime], ["结束", endTime]]) {
        session.demoRecords.push({
          ...duration, metricId: duration.metricId + label, readingId: duration.readingId + label,
          metricName: timers[i] + label + "时间", valueType: "TEXT", unit: null, value,
          measuredAt: at(value), recordedAt: at(value),
        });
      }
    });
    const measured = [heated, shift(heated, 1), dissolved, cooled, reacted, dissolved, reactionStart, adjusted];
    const readings = [...vis, vis[2] - 10 - seed % 7, vis[2] + 3 + seed % 5, vis[4] + 12 + seed % 6];
    readings.forEach((v, i) => record(session, batch, "V" + i, String(v), at(measured[i]), null));
    sample.temps.forEach((v, i) => record(session, batch, "TEMP", String(v), at(heated, i * 3 - 6), null, i + 1));
    record(session, batch, "WEIGHT", String(sample.material), firstAt, null);
    record(session, batch, "SAMPLE", String(sample.sample), at(cooled, 1), null);
    record(session, batch, "EMTEMP", String(sample.emTemp), at(cooled, 26), null);
    record(session, batch, "D1", String(sample.d1), at(cooled, 50), null);
    record(session, batch, "D2", String(sample.d2), lastAt, null);
  }
}

export function demoSession(now = Date.now()): DemoSession {
  const ago = (min: number) => new Date(now - min * 60000).toISOString();
  const alerts: DemoSession["alerts"] = [];
  const directory: Directory = { metrics: [], points: [], rules: [], canHandle: true, canManage: true };
  const board: WallData = {
    alerts,
    rows: [],
    follows: [],
    shops: ["B33", "B15"].map((workshop, i) => ({
      workshop,
      personId: demoPeople[i].id,
      name: demoPeople[i].name,
    })),
  };
  const s: DemoSession = {
    board,
    alerts,
    directory,
    people: demoPeople,
    demoBatches: [],
    demoRecords: [],
    trends: {},
    logs: {},
  };
  for (const [code, productName, workshop] of products) {
    const productVersion = code === "MM" ? 2 : 1;
    const product = { routeCode: code, productName, productVersion, executionSite: workshop };
    for (const [key, name, unit] of [
      ["N", "模拟读数", "分"],
      ["C", "核对件数", "件"],
      ["K", "复核件数", "件"],
    ]) {
      const end = key === "K";
      directory.metrics.push({
        ...product,
        id: code + key,
        mode: key === "N" ? "MULTI" : "ONCE",
        name,
        unit,
        nodeKey: end ? "5" : "4",
        displayNo: end ? "02" : "01",
        nodeName: code + (end ? " 完工复核" : " 现场记录"),
        formName: end ? "完工核对" : "中控记录",
      });
      s.trends[code + key] = [];
    }
    for (const i of [1, 2])
      for (const suffix of ["A", "B"]) {
        const deviceCode = "SIM-" + code + "-0" + i,
          tag = deviceCode + "-" + suffix;
        directory.points.push({ id: tag, tag, deviceCode, nodeKey: "4", routeCode: code });
      }
    const base = { enabled: true, metricId: code + "N", pointId: null, lowLimit: "60", highLimit: "75" };
    changeDemoRule(directory, { ...base, lowLimit: "55", highLimit: "85" }, ago(15000));
    changeDemoRule(directory, { ...base, severeHigh: "78", severeLow: "50", staleMinutes: 45 }, ago(14000));
    changeDemoRule(
      directory,
      { ...base, highLimit: "80", severeHigh: "90", pointId: "SIM-" + code + "-02-A" },
      ago(14000),
    );
    changeDemoRule(directory, { ...base, metricId: code + "C", lowLimit: "10", highLimit: null }, ago(14000));
    const review = { ...base, metricId: code + "K", lowLimit: null, highLimit: "30" };
    if (code !== "HP") changeDemoRule(directory, review, ago(14000));
    if (code === "AF") changeDemoRule(directory, { ...review, enabled: false }, ago(13000));

    const nodes = stages
      .map(([name], i) => {
        if (i === 5 && workshop === "B15") return "B15 分装间接收";
        if (i === 8 && code === "HP") return "干粉分装";
        return i === 3 || i === 4 ? code + " " + name : name;
      })
      .filter((_, i) => code !== "HP" || (i !== 6 && i !== 7));
    for (let i = 1; i <= (code === "HR" ? 16 : 14); i++) {
      const imported = i > 14,
        history = i <= 5;
      const [node, scenario, score]: Scenario = imported
        ? [4, i === 15 ? "Excel 历史导入" : "纸质记录补录", i === 15 ? 68 : 66]
        : history
          ? [13, i === 1 ? "正常基线 · 含中间请验和复检" : "正常历史基线", [65, 67, 66, 68, 66][i - 1]]
          : cases[code][i - 6];
      const batchNo =
        "SIM-" + code + "-" + (imported ? (i === 15 ? "EXCEL" : "PAPER") : String(i).padStart(3, "0"));
      const device = "SIM-" + code + (batchNo === "SIM-AF-009" ? "-02" : "-01");
      const stage = stages[node - 1][1],
        site = stage === "pack" ? "B15" : workshop;
      const position = node - (code === "HP" && node >= 9 ? 2 : 0);
      const minutes = history
        ? (7 - i) * 1440
        : imported
          ? 30000
          : batchNo === "SIM-HP-008"
            ? 170
            : batchNo === "SIM-HR-009"
              ? 140
              : node === 13
                ? 26
                : i === 6
                  ? 35
                  : 55 + i;
      const createdAt = ago(minutes + 45),
        startedAt = ago(minutes);
      const paused = batchNo === "SIM-HR-009",
        waiting = batchNo === "SIM-HP-009";
      const row: WallRow = {
        id: batchNo,
        batchNo,
        productName,
        workshop,
        site,
        nodeName: nodes[position - 1],
        nodeKey: String(node),
        position,
        steps: nodes.length,
        stage,
        createdAt,
        startedAt,
        updatedAt: startedAt,
        firstStart: node >= 4 ? startedAt : undefined,
        stopped: paused,
        pausedSeconds: paused ? 1200 : batchNo === "SIM-MM-009" ? 600 : 0,
        endedAt: waiting ? ago(43) : undefined,
        workMinutes: 120,
        waitMinutes: 30,
        owner: site === "B33" ? demoPeople[0].name : demoPeople[1].name,
        equipment: node >= 4 ? device : undefined,
        finishOn: minutes > 120 && !history && !imported ? day(now - 86400000) : undefined,
      };
      const qc =
        node >= 12 || batchNo === "SIM-HR-012" || imported ? "合格" : batchNo === "SIM-HP-011" ? "不合格" : "";
      const b: DemoBatch = {
        ...product,
        id: batchNo,
        batchNo,
        dataOrigin: imported ? (i === 15 ? "EXCEL" : "MANUAL") : "ONLINE",
        stored: node === 13,
        createdAt,
        firstAt: score === undefined ? null : startedAt,
        lastAt: null,
        row,
        nodes,
        scenario,
        tag: device + "-A",
        qc,
      };
      s.demoBatches.push(b);
      if (!history && !imported) board.rows.push(row);
      if (score === undefined) continue;
      if (!imported) {
        const count = record(s, b, "C", "12", startedAt, device + "-B");
        s.demoRecords.push({
          ...count,
          metricId: code + "T",
          metricName: "交接说明",
          valueType: "TEXT",
          value: "测试记录 " + batchNo,
          pointTag: null,
          unit: null,
        });
        addDemoReading(s, b, 65, ago(minutes - 1));
      }
      const at =
        history || imported || node > 4
          ? ago(minutes - 3)
          : ago(i === 6 ? ["HR", "MM", "AF", "HP"].indexOf(code) + 1 : 12);
      if (batchNo === "SIM-HP-013") addDemoReading(s, b, 77, ago(16));
      if (batchNo === "SIM-AF-013") {
        const original = addDemoReading(s, b, 77, at)!;
        Object.assign(original, { corrected: true, currentValue: "67", currentRev: 2 });
        Object.assign(s.demoRecords.at(-1)!, { value: "67", rev: 2 });
      } else if (batchNo === "SIM-HP-008") row.staleName = "模拟读数";
      else if (!paused) addDemoReading(s, b, score, at);
      const last = s.demoRecords.at(-1)!;
      if (i === 1 || waiting || batchNo === "SIM-AF-008" || imported) {
        const rounds = imported ? ["已核对"] : batchNo === "SIM-AF-008" ? [null] : ["待复核", "复检完成"];
        rounds.forEach((conclusion, index) =>
          s.demoRecords.push({
            ...last,
            formName: "中间请验记录",
            testName: "中间送检",
            requestNo: 1,
            roundNo: index + 1,
            conclusion,
            reportNo: conclusion ? batchNo + "-M" + (index + 1) : null,
            metricId: null,
            metricName: null,
            pointTag: null,
            value: null,
            valueType: null,
            unit: null,
          }),
        );
      }
      if (node >= 5) {
        b.lastAt = ago(minutes - 5);
        record(s, b, "K", "12", b.lastAt, null);
      }
    }
  }
  const byNo = (id: string) => alerts.find((a) => a.batchNo === "SIM-" + id)!;
  demoAction(byNo("HR-014"), "NOTE", "已电话联系员工 A，无需派单", ago(8));
  demoAction(byNo("MM-014"), "ACK", "已确认记录", ago(9));
  demoAction(byNo("MM-014"), "DONE", "已核对并结束", ago(7));
  demoAction(byNo("AF-006"), "ACK", "请核对本批记录", ago(2));
  demoAction(byNo("AF-014"), "DONE", "领导确认结束", ago(5));
  const tasks: [string[], string, string, string[], number?][] = [
    [["HP-013"], "OPEN", "请补充本批记录核对情况", ["已催办", "主办 · 正在查阅纸单", "草稿 · 等待回复"], 5],
    [
      ["AF-006", "HP-006"],
      "REVIEW",
      "请对照两批记录反馈",
      ["协办 · 已核对记录来源", "主办 · 已核对两批原始记录"],
      -180,
    ],
    [["HP-014"], "OPEN", "请补录核对时间", ["领导退回 · 请注明实际核对时间"]],
    [["MM-006"], "OPEN", "请现场核实并反馈", ["主办 · 已附演示核对单"], -120],
    [["AF-014"], "DONE", "复核单据编号", ["协办 · 编号一致", "主办 · 核对完成", "领导确认结束"]],
  ];
  for (const [ids, state, advice, logs, due] of tasks) {
    const id = "follow-" + ids[0],
      related = alerts.filter((a) => ids.includes(a.batchNo.slice(4)));
    related.forEach((a) => (a.followId = id));
    s.logs[id] = ["协办 · 员工 C　抄送 · 员工 D", ...logs];
    board.follows.push({
      id,
      state,
      advice,
      total: related.length,
      mine: true,
      deadline: due ? ago(due) : undefined,
      owner: demoPeople[related[0].executionSite === "B33" ? 0 : 1].name,
    });
  }
  appendMaxtarHistory(s);
  for (const list of Object.values(s.trends))
    list.sort((a, b) => Date.parse(a.measuredAt!) - Date.parse(b.measuredAt!));
  board.rows.sort((a, b) => Date.parse(b.updatedAt) - Date.parse(a.updatedAt));
  alerts.sort((a, b) => Date.parse(b.triggeredAt) - Date.parse(a.triggeredAt));
  return s;
}
