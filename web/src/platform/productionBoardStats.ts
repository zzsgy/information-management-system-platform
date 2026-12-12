import type { BoardInsights, ProductionBatch } from "./productionApi";

/** 已入库批次只参与历史趋势。分次交接按主节点归一，避免仓储和生产各算一次。 */
const trackingStages = [
  ["prep", "指令领料", "var(--f-blue)"],
  ["prod", "车间生产", "var(--f-cyan)"],
  ["pack", "B15 分装", "var(--f-violet)"],
  ["inspect", "待检全检", "var(--f-gold)"],
  ["qa", "QA 放行", "var(--qa-tone)"],
] as const;

/** 按当前筛选的批次分组。缺少进入时间的批次保留在环图中，但不计入停留均值。 */
export function stageStats(
  batches: Pick<ProductionBatch, "id" | "stage">[],
  entered: BoardInsights["entered"],
  now: number,
) {
  // 后端给出的进入时刻与记录修改时间不同，单位统一为毫秒。
  const arrival = new Map(entered.map((e) => [e.batchId, Date.parse(e.at)]));
  return trackingStages.map(([code, label, color]) => {
    const ids = batches.filter((b) => b.stage === code).map((b) => b.id);
    const elapsed = ids
      .map((id) => now - (arrival.get(id) ?? NaN))
      .filter((ms) => ms >= 0);
    const mean = elapsed.length
      ? elapsed.reduce((a, b) => a + b, 0) / elapsed.length
      : null;
    return {
      key: "chart-" + code,
      label,
      color,
      ids,
      mean,
      measured: elapsed.length,
    };
  });
}

/** 工厂按上海自然日汇总，墙屏电脑的系统时区不影响日期划分。 */
export function boardDay(now: number) {
  return new Date(now + 8 * 3_600_000).toISOString().slice(0, 10);
}

/** 只在成功读到统计结果后补齐无事件日期。某批同日投产又入库时，两条线各记一次、点选列表只返回一批。 */
export function dailyStats(
  batches: Pick<ProductionBatch, "id">[],
  days: BoardInsights["days"],
  today: string,
  count: 7 | 30,
) {
  const scope = new Set(batches.map((b) => b.id));
  const calendar = new Map<
    string,
    { started: Set<string>; stored: Set<string> }
  >();
  // today 是上海当地日期，用 UTC 日期运算回推 N 天，跨月跨年由 Date 处理。
  const last = Date.parse(today);
  for (let back = count - 1; back >= 0; back--) {
    const day = new Date(last - back * 86_400_000).toISOString().slice(0, 10);
    calendar.set(day, { started: new Set(), stored: new Set() });
  }
  for (const event of days) {
    const bucket = calendar.get(event.day);
    if (!bucket || !scope.has(event.batchId)) continue;
    if (event.started) bucket.started.add(event.batchId);
    if (event.stored) bucket.stored.add(event.batchId);
  }
  return Array.from(calendar, ([day, entry]) => ({
    day,
    label: day.slice(5).replace("-", "/"),
    started: [...entry.started],
    stored: [...entry.stored],
    ids: [...new Set([...entry.started, ...entry.stored])],
  }));
}
