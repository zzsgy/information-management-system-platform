import type { ProductionAlarm, ProductionBatch } from "./productionApi";
import { displayEquipment } from "./productionBoardView";

/** 模拟标记在报警面板和详情单独呈现，测点名称保留现场输入。 */
export function displayAlarm(
  a: Pick<ProductionAlarm, "instrument" | "direction">,
) {
  return a.instrument + (a.direction === "HIGH" ? "高报警" : "低报警");
}

/** 读数保留源精度，消除小数相减时的浮点尾差。 */
export function alarmDeviation(
  a: Pick<ProductionAlarm, "value" | "limitValue">,
) {
  return Number(Math.abs(a.value - a.limitValue).toPrecision(12));
}

/** 仪表量程未知，标尺仅示意相对限值的偏差。零限值不画比例。 */
export function markerOffset(a: Pick<ProductionAlarm, "value" | "limitValue">) {
  if (a.limitValue === 0) return null;
  return Math.min(48, (100 * alarmDeviation(a)) / Math.abs(a.limitValue)) + "%";
}

export function isCurrentAlarm(
  b: Pick<ProductionBatch, "equipment" | "nodeName">,
  a: Pick<ProductionAlarm, "equipment" | "nodeName">,
) {
  return (
    !!b.equipment &&
    b.nodeName === a.nodeName &&
    displayEquipment(b.equipment) === displayEquipment(a.equipment)
  );
}

/** 换罐后仍可追溯旧报警，不能把报警读数归给当前罐。 */
export function batchAlarmLabel(
  b: Pick<ProductionBatch, "equipment" | "nodeName">,
  a: Pick<
    ProductionAlarm,
    "equipment" | "nodeName" | "instrument" | "direction"
  >,
) {
  if (!isCurrentAlarm(b, a)) return displayEquipment(a.equipment) + " 报警";
  return displayAlarm(a);
}
