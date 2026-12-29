/** 随工艺版本绑定到记录项。未设边界时只展示目标，不推算允许偏差。 */
export interface ProcessStandard {
  processTarget?: string | null;
  processLow?: string | null;
  processHigh?: string | null;
}

export function processLabel({ processTarget: target, processLow: low, processHigh: high, unit }: ProcessStandard & { unit?: string | null }) {
  const parts: string[] = [];
  if (target) parts.push("目标 " + target);
  if (low && high) parts.push("范围 " + low + " ～ " + high);
  else if (low) parts.push("下限 " + low);
  else if (high) parts.push("上限 " + high);
  return parts.length ? parts.join(" · ") + (unit ? " " + unit : "") : "";
}

/** 与填报接口相同的十进制精度。转为定点整数，避免大数或相邻小数在边界处被舍入。 */
function fixed(value?: string | number | null) {
  const text = String(value ?? "").trim();
  if (!/^-?[0-9]{1,16}(?:\.[0-9]{1,8})?$/.test(text)) return;
  const [whole, fraction = ""] = text.split(".");
  return BigInt(whole + fraction.padEnd(8, "0"));
}

export function processDeviation(standard: ProcessStandard, value?: string | number | null) {
  const actual = fixed(value);
  if (actual === undefined) return "";
  const low = fixed(standard.processLow), high = fixed(standard.processHigh);
  if (low !== undefined && actual < low) return "低于工艺下限";
  if (high !== undefined && actual > high) return "高于工艺上限";
  return "";
}

export function processError({ processTarget, processLow, processHigh }: ProcessStandard) {
  const target = fixed(processTarget), low = fixed(processLow), high = fixed(processHigh);
  if ((processTarget && target === undefined) || (processLow && low === undefined) || (processHigh && high === undefined))
    return "工艺标准须为数值，最多 16 位整数和 8 位小数";
  if (low !== undefined && high !== undefined && low > high) return "工艺下限不能大于工艺上限";
  if (target !== undefined && ((low !== undefined && target < low) || (high !== undefined && target > high)))
    return "工艺目标应在已设置的工艺界限内";
  return "";
}
