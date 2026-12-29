import { describe, expect, it } from "vitest";
import { processDeviation, processError, processLabel } from "../../src/platform/productionStandards";
import { incompleteStep, insertOperation, setInputType, setTrendEnabled, sugarExample } from "../../src/platform/productionTemplates";

describe("工艺标准", () => {
  it("无标准不提示，单设目标只展示，单侧限制只检查所设方向", () => {
    expect(processLabel({ unit: "℃" })).toBe("");
    expect(processLabel({ processTarget: "0", unit: "℃" })).toBe("目标 0 ℃");
    expect(processDeviation({ processTarget: "0" }, "1")).toBe("");
    expect(processLabel({ processHigh: "35", unit: "min" })).toBe("上限 35 min");
    expect(processDeviation({ processHigh: "35" }, 35)).toBe("");
    expect(processDeviation({ processHigh: "35" }, 35.01)).toBe("高于工艺上限");
    expect(processDeviation({ processLow: "0" }, "-0.01")).toBe("低于工艺下限");
    expect(processDeviation({ processLow: "0" }, "")).toBe("");
  });

  it("负数、零值和高精度小数按十进制比较，边界值有效", () => {
    const standard = { processTarget: "0", processLow: "-0.1", processHigh: "9007199254740992.00000001", unit: "℃" };
    expect(processError(standard)).toBe("");
    expect(processDeviation(standard, "-0.10")).toBe("");
    expect(processDeviation(standard, "-0.10000001")).toBe("低于工艺下限");
    expect(processDeviation(standard, "9007199254740992.00000002")).toBe("高于工艺上限");
    expect(processError({ processLow: "1", processHigh: "0" })).toContain("工艺下限");
    expect(processError({ processTarget: "0", processLow: "1" })).toContain("工艺目标");
    expect(processError({ processTarget: "1e5" })).toContain("数值");
  });

  it("复制步骤保留工艺标准，取消趋势不清除标准，改填报类型不沿用旧单位的数值", () => {
    const [step] = sugarExample();
    const timer = step.forms[0].metrics[2];
    timer.processHigh = "20";
    timer.processTarget = "30";
    expect(incompleteStep(step)).toContain("溶糖总时长");
    timer.processTarget = "20";
    setTrendEnabled(timer, false);
    expect(incompleteStep(step)).toBe("");
    insertOperation(step, 1, step.operations[0]);
    const copy = step.forms[0].metrics.at(-1)!;
    expect(processLabel(copy)).toBe("目标 20 · 上限 20 min");
    setInputType(copy, "NUMBER");
    expect(processLabel(copy)).toBe("");
    expect(timer.processTarget).toBe("20");
  });
});
