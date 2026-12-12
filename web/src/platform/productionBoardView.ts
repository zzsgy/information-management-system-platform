import type { BoardInsights, ProductionBatch } from "./productionApi";
import { boardDay, dailyStats } from "./productionBoardStats";
import { matchesFlowNode, partialHandover } from "./productionFlow";

/** 巡览的展示顺序和停留秒数。切换面板只影响所看批次，报警始终保留全厂范围。 */
export const boardScenes = [
  { key: "all", label: "全厂", seconds: 30 },
  { key: "B33", label: "B33", seconds: 20 },
  { key: "B15", label: "B15", seconds: 20 },
  { key: "quality", label: "质量", seconds: 15 },
  { key: "analysis", label: "分析", seconds: 20 },
] as const;
export type BoardScene = (typeof boardScenes)[number]["key"];

/** 试用设备记录还含用途和“示例”字样，列表先显示罐号，详情保留完整快照。 */
export function displayEquipment(equipment: string | null) {
  if (!equipment) return "—";
  return (
    equipment.match(/\b(?:B\d+-[A-Z]+-\d+|TK\d+|BL-\d+)\b/i)?.[0] ?? equipment
  );
}

/** 路线按建批时的模板归组，转入分装和质量环节后仍可追踪。卡片与展开列表共用同一优先顺序。 */
export function routeBatches(
  batches: ProductionBatch[],
  code: string,
  affected: Set<string>,
) {
  function priority(batch: ProductionBatch) {
    if (batch.openIssues?.length) return 0;
    const alarm = affected.has(batch.id);
    if (batch.stage === "prod") return alarm ? 1 : 2;
    return alarm ? 3 : 4;
  }
  // 同级保留接口返回的最近更新顺序。
  return batches
    .filter((b) => b.routeCode === code && b.stage !== "stored")
    .sort((a, b) => priority(a) - priority(b));
}

/** 停留时间从节点首次进入算起。没有时间依据时不以更新时刻填补。 */
export function timeInStep(at: string | undefined, now: number) {
  if (!at) return "—";
  const minutes = Math.floor((now - Date.parse(at)) / 60000);
  if (!(minutes >= 0)) return "—";
  if (minutes < 60) return minutes + " 分钟";
  return Math.floor(minutes / 60) + " 小时 " + (minutes % 60) + " 分";
}

/** 跨车间交接保留原车间，按当前地点查询时也能找到该批。筛选条件在每次刷新后重新应用。 */
export function selectBoardBatches(
  batches: ProductionBatch[],
  insights: BoardInsights | null,
  affected: Set<string>,
  key: string,
  now: number,
) {
  if (!key) return batches;
  if (key === "partial") return batches.filter(partialHandover);
  if (key.startsWith("route:"))
    return routeBatches(batches, key.slice(6), affected);
  if (key === "active") return batches.filter((b) => b.stage !== "stored");
  if (key === "B15" || key === "B33")
    return batches.filter((b) => b.workshop === key && b.stage !== "stored");
  if (key === "quality")
    return batches.filter((b) => b.stage === "inspect" || b.stage === "qa");
  if (key === "issues") return batches.filter((b) => b.openIssues?.length);
  if (key === "attention") return batches.filter((b) => affected.has(b.id));
  if (key === "today") {
    const today = boardDay(now);
    const stored = new Set(
      insights?.days
        .filter((d) => d.day === today && d.stored)
        .map((d) => d.batchId),
    );
    return batches.filter((b) => stored.has(b.id));
  }
  if (key.startsWith("chart-day-")) {
    const day = key.slice("chart-day-".length);
    const ids = new Set(
      insights?.days
        .filter((d) => d.day === day && (d.started || d.stored))
        .map((d) => d.batchId),
    );
    return batches.filter((b) => ids.has(b.id));
  }
  const period = /^chart-(started|stored)-(7|30)$/.exec(key);
  if (period) {
    const days = dailyStats(
      batches,
      insights?.days || [],
      boardDay(now),
      period[2] === "7" ? 7 : 30,
    );
    const ids = new Set(
      days.flatMap((d) => (period[1] === "started" ? d.started : d.stored)),
    );
    return batches.filter((b) => ids.has(b.id));
  }
  if (key.startsWith("chart-"))
    return batches.filter((b) => b.stage === key.slice(6));
  return batches.filter((b) => matchesFlowNode(b, key));
}
