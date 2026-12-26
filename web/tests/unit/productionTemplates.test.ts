import { describe, expect, it } from "vitest";
import { newStep, sampleSteps } from "../../src/platform/productionTemplates";

describe("生产模板草稿", () => {
  it("乳化的两张参数表互相独立，未确认的步骤号不冒充现场编号", () => {
    const white = sampleSteps("B33_WHITE_V1");
    const forms = white.find(s => s.name === "乳化")!.forms;
    expect(forms.map(f => f.name)).toEqual(["乳化过程设备及物料参数记录表一", "乳化过程设备及物料参数记录表二"]);
    forms[0].metrics[0].unit = "kg";
    expect(forms[1].metrics[0].unit).toBe("");
    expect(white.slice(0, 3).map(s => s.displayNo)).toEqual(["待核A", "待核B", "04"]);
  });
  it("MMA 的 23 道工序区分同名清洗、两次请验和连续的 A 至 D", () => {
    const steps = sampleSteps("B33_FINISHED_V1");
    expect(steps).toHaveLength(23);
    expect(steps[4].forms[1].testPoints.map(p => p.name)).toEqual(["清洗中", "清洗完成"]);
    expect(steps[10].forms[1].testPoints).toHaveLength(1);
    expect(steps[10].stepCode).not.toBe(steps[4].stepCode);
    expect(steps.slice(5, 9).map(s => s.name)).toEqual(["溴化 A", "溴化 B", "溴化 C", "溴化 D"]);
    expect(new Set(steps.map(s => s.stepCode)).size).toBe(23);
    expect(steps.every(s => s.equipmentIds.length === 0)).toBe(true);
    expect(newStep(steps).displayNo).toBe("24");
  });
});
