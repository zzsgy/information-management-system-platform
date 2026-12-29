import type { ProcessStandard } from "./productionStandards";
import type { TrendOptions } from "./productionTemplates";

/** 指标归属确定的路线版本，同名工序按显示序号和表单区分。 */
export interface Metric extends TrendOptions, ProcessStandard {
  id: string;
  name: string;
  unit: string | null;
  nodeKey: string;
  executionSite: string;
  displayNo: string;
  nodeName: string;
  formName: string;
  routeCode: string;
  productName: string;
  productVersion: number | null;
  /** 目录按工艺版本返回可比较的生产子项，旧演示数据没有项目分类。 */
  productId?: string | null;
  lastBatchAt?: string | null;
  project?: string;
  operationName?: string | null;
  mode?: "ONCE" | "MULTI";
  inputType?: string;
  /** 只有历史纸单的旧工艺只提供对照，不开放规则维护。 */
  historyOnly?: boolean;
}
export interface Point {
  id: string;
  routeCode: string;
  nodeKey: string;
  tag: string;
  deviceCode: string;
}
export interface Limits {
  standardValue?: string | null;
  severeLow?: string | null;
  severeHigh?: string | null;
  staleMinutes?: number | null;
  lowLimit: string | null;
  highLimit: string | null;
  unit: string | null;
}
export interface Rule extends Limits {
  id: string;
  metricId: string;
  pointId: string | null;
  version: number;
  enabled: boolean;
  validFrom: string;
  validUntil: string | null;
  author: string;
  tag: string | null;
  deviceCode: string | null;
}
export interface Directory {
  metrics: Metric[];
  points: Point[];
  rules: Rule[];
  canManage: boolean;
  canHandle: boolean;
}
export const actions = { ACK: "确认报警", NOTE: "添加备注", DONE: "标记已处理" };
export type Action = keyof typeof actions;
/** 保留触发时的值和界限，当前值仅用于对照，不覆盖原始证据。 */
export interface Alert extends Limits, ProcessStandard {
  batchId?: string;
  severe?: boolean;
  followId?: string;
  id: string;
  readingId: string;
  direction: "HIGH" | "LOW";
  triggerValue: string;
  triggeredAt: string;
  status: "NEW" | "ACK" | "DONE";
  version: number;
  batchNo: string;
  productName: string;
  executionSite: string;
  nodeName: string;
  displayNo: string;
  metricId: string;
  metricName: string;
  formName: string;
  equipmentSnapshot: string | null;
  pointTag: string | null;
  corrected: boolean;
  rev: number;
  ruleVersion: number;
  measuredAt: string;
  currentValue: string;
  currentRev: number;
}
export interface Detail extends Alert {
  actions: { seq: number; action: Action; note: string; actedAt: string; operator: string }[];
}
