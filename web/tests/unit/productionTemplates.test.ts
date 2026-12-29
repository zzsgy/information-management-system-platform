import { describe, expect, it } from "vitest";
import {
  clearMissingTimes, cloneRecipe, incompleteStep, insertOperation, newForm, newMetric, newStep, pastedNames,
  prepareLegacyStep, recipeTrendGroups, removeOperation, renameSource, sampleSteps, setInputType, setRecordingMode, setTrendEnabled,
  setTrendMethod, sugarExample, timeChoices,
} from "../../src/platform/productionTemplates";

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
  it("溶糖示例有九个填写项和一个自动时长，其他工序留给负责人配置", () => {
    const steps = sugarExample();
    expect(steps.map(s => s.name)).toEqual(["溶糖", "乳化", "交联", "清洗", "筛分", "沉降"]);
    expect(steps.slice(1).every(s => !s.operations.length && !s.forms.length)).toBe(true);
    const [sugar] = steps;
    const fields = sugar.forms[0].metrics;
    expect(fields).toHaveLength(10);
    expect(sugar.operations.map(op => fields.filter(m => m.operationCode === op.code).map(m => m.name))).toEqual([
      ["时间（起始）", "时间（终止）", "溶糖总时长"],
      ["加入琼脂糖的批号", "加入琼脂糖的量"],
      ["达到28.0℃时间", "时间（升温开始）"],
      ["转速", "pH（加糖后）", "时间（最高粘度）"],
    ]);
    expect(fields.filter(m => m.inputType === "NUMBER").map(m => [m.project, m.unit])).toEqual([
      ["重量", "kg"], ["转速", "Hz"], ["pH", ""],
    ]);
    expect(fields.filter(m => m.inputType === "DATETIME").map(m => m.valueType)).toEqual(Array(5).fill("TEXT"));
    expect(fields[3]).toMatchObject({ inputType: "TEXT", project: "" });
    expect(fields[2]).toMatchObject({
      inputType: "DURATION", valueType: "NUMBER", mode: "ONCE", unit: "min", project: "时长",
      startRef: { formCode: sugar.forms[0].code, metricCode: fields[0].code },
      endRef: { formCode: sugar.forms[0].code, metricCode: fields[1].code },
    });
    expect(fields.filter(m => m.inputType !== "DURATION").every(m => !("startRef" in m || "endRef" in m))).toBe(true);
    expect(incompleteStep(sugar)).toBe("");
  });
  it("时长可跨步骤和表单，调序或修改来源编码后保留关联，不能选择重复时间", () => {
    const [step] = sugarExample();
    const [start, , duration] = step.forms[0].metrics;
    const form = newForm(step.forms);
    form.name = "升温记录";
    const end = newMetric([], step.operations[2].code, "结束时间");
    setInputType(end, "DATETIME");
    form.metrics.push(end);
    step.forms.push(form);
    // 两表的时间项使用相同编码，依靠表单编码区分。
    expect(end.code).toBe(start.code);
    duration.endRef = { formCode: form.code, metricCode: end.code };
    step.operations.reverse();
    expect(incompleteStep(step)).toBe("");
    renameSource(step, form, "HEAT");
    renameSource(step, form, "END", end);
    expect(duration.endRef).toEqual({ formCode: "HEAT", metricCode: "END" });
    expect(duration.startRef).toEqual({ formCode: step.forms[0].code, metricCode: start.code });
    expect(incompleteStep(step)).toBe("");
    duration.endRef = { ...duration.startRef! };
    expect(incompleteStep(step)).toContain("两个不同");
  });
  it("大屏按工序内的同项目同单位归组，保留未参与项供重新配置，排除请验和文本", () => {
    const [step] = sugarExample();
    const form = step.forms[0];
    const weight = form.metrics.find(m => m.project === "重量")!;
    const check = newForm(step.forms);
    check.name = "称重复核";
    step.forms.push(check);
    const second = { ...weight, name: "复核重量", trendDefault: true, trendColor: "#4898CD" };
    check.metrics.push(second, { ...weight, code: "G", unit: "g", name: "样品重量" });
    const qc = newForm(step.forms);
    qc.testPoints.push({ code: "I", name: "检验" });
    qc.metrics.push({ ...weight, name: "送检重量" });
    step.forms.push(qc);
    const groups = recipeTrendGroups(step);
    expect(groups.map(g => [g.project, g.unit])).toEqual([
      ["时长", "min"], ["重量", "kg"], ["转速", "Hz"], ["pH", ""], ["重量", "g"],
    ]);
    expect(groups[1]).toMatchObject({ selected: 1, enabled: 2 });
    expect(groups[1].rows.map(row => row.metric.name)).toEqual(["加入琼脂糖的量", "复核重量"]);
    setTrendEnabled(groups[1].rows[1].metric, false);
    expect(second).toMatchObject({ trendEnabled: false, trendDefault: false, trendColor: "#4898CD" });
    expect(recipeTrendGroups(step)[1]).toMatchObject({ selected: 0, enabled: 1 });
    setTrendEnabled(second, true);
    expect(recipeTrendGroups(step)[1]).toMatchObject({ selected: 0, enabled: 2 });
  });
  it("多次测量独立配置代表值，复制保留配置，切换时长或文本时清理无效设置", () => {
    const [step] = sugarExample();
    const form = step.forms[0];
    const field = form.metrics.find(m => m.project === "转速")!;
    field.mode = "MULTI";
    field.trendColor = "#24AB87";
    field.trendDefault = true;
    setTrendMethod(field, "OCCURRENCE");
    expect(incompleteStep(step)).toContain("检测序号");
    field.trendOccurrence = 1.5;
    expect(incompleteStep(step)).toContain("检测序号");
    field.trendOccurrence = 2;
    expect(incompleteStep(step)).toBe("");
    const copied = insertOperation(step, 4, step.operations[3]);
    const copy = form.metrics.find(m => m.operationCode === copied && m.name === field.name)!;
    expect(copy).toMatchObject({ trendColor: "#24AB87", trendDefault: true, trendMethod: "OCCURRENCE", trendOccurrence: 2 });
    setTrendMethod(copy, "AVG");
    expect(copy).not.toHaveProperty("trendOccurrence");
    setRecordingMode(copy, "ONCE");
    expect(copy.trendMethod).toBe("LAST");
    expect(field.trendOccurrence).toBe(2);
    setInputType(field, "DURATION");
    expect(field).toMatchObject({ mode: "ONCE", trendMethod: "LAST", trendDefault: true });
    expect(field).not.toHaveProperty("trendOccurrence");
    setInputType(field, "TEXT");
    expect(Object.keys(field).filter(k => k.startsWith("trend"))).toEqual([]);
  });
  it("相同监测项目跨表合计默认曲线数量，项目名留空按指标名称分组", () => {
    const [step] = sugarExample();
    const form = step.forms[0];
    const field = form.metrics.find(m => m.project === "转速")!;
    field.project = "";
    field.trendDefault = true;
    const other = newForm(step.forms);
    other.name = "转速复测";
    step.forms.push(other);
    for (let i = 1; i <= 20; i++) other.metrics.push({ ...field, code: "S" + i });
    expect(incompleteStep(step)).toContain("20 条");
    other.metrics[0].trendDefault = false;
    expect(incompleteStep(step)).toBe("");
  });
  it("复制步骤时仅替换内部时间引用，删除外部来源后新步骤不会沿用旧时间", () => {
    const [step] = sugarExample();
    const form = step.forms[0];
    const [start, , duration] = form.metrics;
    const end = form.metrics.find(m => m.name === "达到28.0℃时间")!;
    duration.endRef = { formCode: form.code, metricCode: end.code };
    duration.required = true;
    const copy = insertOperation(step, 1, step.operations[0]);
    const copied = form.metrics.filter(m => m.operationCode === copy);
    expect(copied[2].startRef?.metricCode).toBe(copied[0].code);
    expect(copied[2].endRef).toEqual(duration.endRef);
    expect(copied[2].required).toBe(true);
    expect(duration.startRef?.metricCode).toBe(start.code);
    removeOperation(step, step.operations.findIndex(o => o.code === end.operationCode));
    expect(duration.endRef).toBeUndefined();
    expect(copied[2].endRef).toBeUndefined();
    expect(incompleteStep(step)).toContain("溶糖总时长");
  });
  it("多次填写、普通文本和请验记录不能作为时间来源，切回手填移除计算设置", () => {
    const [step] = sugarExample();
    const [start, end, duration] = step.forms[0].metrics;
    start.mode = "MULTI";
    setInputType(end, "TEXT");
    const qc = newForm(step.forms);
    qc.name = "请验";
    qc.testPoints.push({ code: "Q", name: "请验点" });
    qc.metrics.push({ ...start, mode: "ONCE" });
    step.forms.push(qc);
    expect(timeChoices(step).map(t => t.ref.formCode)).not.toContain(qc.code);
    expect(incompleteStep(step)).toContain("溶糖总时长");
    clearMissingTimes(step);
    expect(duration).not.toHaveProperty("startRef");
    expect(duration).not.toHaveProperty("endRef");
    const [fresh] = sugarExample();
    const item = fresh.forms[0].metrics[2];
    setInputType(item, "NUMBER");
    expect(item).toMatchObject({ unit: "", project: "", inputType: "NUMBER", valueType: "NUMBER" });
    expect(item).not.toHaveProperty("startRef");
    expect(item).not.toHaveProperty("endRef");
  });
  it("插入同名步骤时复制各表记录项，修改和删除副本不影响原步骤", () => {
    const [step] = sugarExample();
    const source = step.operations[1];
    const extra = newForm(step.forms);
    extra.name = "复核记录";
    extra.metrics.push(newMetric([], source.code, "复核人"));
    step.forms.push(extra);
    const original = cloneRecipe(step);
    const copy = insertOperation(step, 1, source);
    expect(copy).not.toBe(source.code);
    expect(step.operations[1]).toEqual({ ...source, code: copy });
    expect(step.operations[2]).toBe(source);
    for (const form of step.forms) {
      const copies = form.metrics.filter(m => m.operationCode === copy);
      expect(copies.map(m => m.name)).toEqual(form.metrics.filter(m => m.operationCode === source.code).map(m => m.name));
      expect(new Set(form.metrics.map(m => m.code)).size).toBe(form.metrics.length);
      copies[0].name = "副本修改";
    }
    removeOperation(step, 1);
    expect(step).toEqual(original);
  });
  it("旧版每张生产表只转换一次，删除最后一个关联步骤时保留独立请验表", () => {
    const step = newStep([], "清洗");
    for (const name of ["过程记录", "结束记录", "请验表"]) {
      const form = newForm(step.forms);
      form.name = name;
      form.metrics.push(newMetric([], "", "结论"));
      step.forms.push(form);
    }
    const qc = step.forms[2];
    qc.testPoints.push({ code: "Q1", name: "清洗完成" });
    prepareLegacyStep(step);
    prepareLegacyStep(step);
    expect(step.operations.map(op => op.name)).toEqual(["过程记录", "结束记录"]);
    expect(step.forms.map(f => f.metrics[0].operationCode)).toEqual([step.operations[0].code, step.operations[1].code, ""]);
    expect(incompleteStep(step)).toBe("");
    removeOperation(step, 0);
    removeOperation(step, 0);
    expect(step.forms).toEqual([qc]);
  });
  it("启用提示定位缺失的步骤或记录内容，允许仅填写操作说明", () => {
    const step = newStep([], "沉降");
    expect(incompleteStep(step)).toContain("详细步骤");
    insertOperation(step, 0);
    expect(incompleteStep(step)).toContain("第 1 步");
    step.operations[0].name = "检查静置状态";
    expect(incompleteStep(step)).toContain("检查静置状态");
    step.operations[0].note = "按工艺文件核对静置状态";
    expect(incompleteStep(step)).toBe("");
    const form = newForm([]);
    form.name = "复核表";
    step.forms.push(form);
    expect(incompleteStep(step)).toContain("复核表");
    form.metrics.push(newMetric([], step.operations[0].code, "结果"));
    form.testPoints.push({ code: "Q1", name: "" });
    expect(incompleteStep(step)).toContain("请验点");
  });
  it("删除步骤时保留已经命名但尚未补齐记录项的其他草稿表", () => {
    const [sugar] = sugarExample();
    const extra = newForm(sugar.forms);
    extra.name = "待编排的交接记录";
    sugar.forms.push(extra);
    removeOperation(sugar, 1);
    expect(sugar.forms[1]).toBe(extra);
    expect(incompleteStep(sugar)).toContain(extra.name);
  });
  it("粘贴一列 Excel 表头时兼容不同换行符，保留重复名称和单位", () => {
    expect(pastedNames(" 时间（起始） \r\n\r\n转速（Hz）\n  \r转速（Hz）\r\n")).toEqual([
      "时间（起始）", "转速（Hz）", "转速（Hz）",
    ]);
  });
});
