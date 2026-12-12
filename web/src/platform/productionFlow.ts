import type { ProductionBatch } from "./productionApi";

/** 进入分装后只计入 B15 分装，原生产车间与产品路线仍保留在批次本身。 */
export function flowKey(
  batch: Pick<ProductionBatch, "stage" | "routeCode" | "nodeKey">,
): string {
  if (batch.stage === "prod") return batch.routeCode;
  if (batch.stage === "pack") return "pack";
  return batch.nodeKey;
}

/** 以办理状态为准，已按短少放行并签字的批次即使有余额也不再待交。 */
export function partialHandover(batch: ProductionBatch) {
  return batch.nodeKey === "pick" && batch.pickingState === "PARTIAL";
}

/** 分次交接在两端可查，批次本身仍只有一个主节点。 */
export function matchesFlowNode(batch: ProductionBatch, key: string) {
  return (
    flowKey(batch) === key || (key === "prepare" && partialHandover(batch))
  );
}

/** 同一位置可能有多道工序，如溶糖和乳化。只比较节点键，修改设备或数量不算转序。 */
export type FlowPoint = Pick<
  ProductionBatch,
  "id" | "stage" | "routeCode" | "nodeKey" | "batchNo" | "nodeName"
>;

/** 只对两次读取都在可见范围内的同一批次做动画；首次载入、筛选重现均保持静止。 */
export function flowChanges(before: FlowPoint[], after: FlowPoint[]) {
  const previous = new Map(before.map((b) => [b.id, b]));
  return after.flatMap((batch) => {
    const last = previous.get(batch.id);
    return last && last.nodeKey !== batch.nodeKey
      ? [{ batch, from: flowKey(last), to: flowKey(batch) }]
      : [];
  });
}
