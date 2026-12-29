import type {
  Delivery, ExecutionMetric, ExecutionStep, MaterialBalance, ProductionDetail,
  ProductionStage, ProductionSubmission, QualityPoint, ReadingRevision,
} from "./productionApi";
import type { Action, Alert } from "./productionLeader";

/** 进度可只传批次，趋势传指标，预警还传触发时的读数与版本。 */
export interface TraceTarget {
  batchId: string;
  batchNo: string;
  nodeKey?: string;
  metricId?: string;
  readingId?: string;
  rev?: number;
}

/** 补录原件未注明实测时间时保留空值，不以导入时间代替。 */
interface TraceRevision extends Omit<ReadingRevision, "measuredAt"> {
  measuredAt: string | null;
}
export interface TraceMetric extends Omit<ExecutionMetric, "readings"> {
  trendEnabled: boolean;
  readings: { id: string; occurrence: number; revisions: TraceRevision[] }[];
}

/** 无权限的车间只返回路线名称、顺序和空集合。 */
export interface TraceNode {
  key: string;
  seq: number;
  stage: ProductionStage;
  name: string;
  displayNo: string;
  stepCode: string;
  executionSite: string;
  visible: boolean;
  owner?: string;
  state?: "OPEN" | "CLOSED" | "HISTORY" | null;
  startedAt?: string;
  endedAt?: string;
  enteredAt?: string;
  equipmentSnapshot?: string;
  parameters?: string;
  operations: NonNullable<ExecutionStep["operations"]>;
  forms: { id: string; name: string; metrics: TraceMetric[] }[];
  quality: QualityPoint[];
  issues: NonNullable<ProductionDetail["issues"]>;
  decisions: NonNullable<ProductionDetail["decisions"]>;
  pauses: { pausedAt: string; resumedAt?: string; reason: string; pausedBy: string; resumedBy?: string }[];
  documents: (Pick<ProductionSubmission, "documentType" | "documentNo" | "result" | "note" | "submittedAt"> & { recorder: string })[];
}

interface TraceAlert extends Pick<Alert, "id" | "readingId" | "rev" | "metricId" | "metricName" |
  "status" | "direction" | "triggerValue" | "unit" | "triggeredAt" | "corrected" | "followId"> {
  nodeKey: string;
  followState?: string;
  lastAction?: Action;
  lastNote?: string;
  operator?: string;
  actedAt?: string;
}

export interface TraceBatch extends Pick<ProductionDetail, "id" | "batchNo" | "productName" | "recipeVersion" |
  "routeCode" | "nodeKey" | "workshop" | "entryMode" | "batchUnit" | "recordNo" |
  "procedureNo" | "procedureVersion" | "pickingState" | "qcDocumentNo" | "qcResult"> {
  dataOrigin: NonNullable<ProductionDetail["dataOrigin"]>;
  createdAt: string;
  batchQuantity: string | null;
  historyDate?: string;
  sourceVisible: boolean;
  materials: MaterialBalance[];
  jobEvents: NonNullable<ProductionDetail["jobEvents"]>;
  handoff?: Partial<NonNullable<Delivery["handoff"]>> & { sentAt: string };
  nodes: TraceNode[];
  alerts: TraceAlert[];
}

/** 跨页面定位按读数和指标的原始标识匹配。同一生产路线内可能有多道同名工序。 */
export function traceLocation(batch: Pick<TraceBatch, "nodes" | "nodeKey">, target: TraceTarget) {
  const nodes = batch.nodes.filter(n => n.visible);
  const fields = nodes.flatMap(node => node.forms.flatMap(f => f.metrics.map(metric => ({ node, metric }))));
  const linked = target.readingId && fields.find(f => f.metric.readings.some(r => r.id === target.readingId &&
    (target.rev == null || r.revisions.some(v => v.rev === target.rev))));
  const match = linked || fields.find(f => f.metric.id === target.metricId);
  const node = match?.node ?? nodes.find(n => n.key === target.nodeKey)
    ?? nodes.find(n => n.key === batch.nodeKey) ?? nodes[0];
  return {
    nodeKey: node?.key,
    metricId: match?.metric.id,
    readingId: linked ? target.readingId : undefined,
    rev: linked ? target.rev : undefined,
    missing: target.readingId ? !linked : target.metricId ? !match : !!target.nodeKey && target.nodeKey !== node?.key,
  };
}

/** 跨表单按步骤归组，填报进度按记录项计数，同一项的多次测量及修订只记一次。 */
export function traceSteps(node: Pick<TraceNode, "operations" | "forms">) {
  type Field = TraceMetric & { formName: string };
  const steps = node.operations.map(op => ({ ...op, metrics: [] as Field[] }));
  const byCode = new Map(steps.map(s => [s.code, s]));
  // 没有步骤编号的旧工艺仍按原表单追溯。
  for (const form of node.forms) {
    const remaining: Field[] = [];
    for (const metric of form.metrics) {
      const group = byCode.get(metric.operationCode)?.metrics ?? remaining;
      group.push({ ...metric, formName: form.name });
    }
    if (remaining.length) steps.push({ code: form.id, name: form.name, note: "", metrics: remaining });
  }
  return steps.map(s => ({ ...s, filled: s.metrics.filter(m => m.readings.length > 0).length }));
}
