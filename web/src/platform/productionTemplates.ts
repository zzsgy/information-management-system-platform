import { api } from "./api";
import { processError, type ProcessStandard } from "./productionStandards";

/** 步骤号按单据显示，编码供跨版本核对；增删和调序不改动其余工序的编码。 */
export interface TemplateStep {
  displayNo: string;
  stepCode: string;
  name: string;
  parameters: string;
  equipmentIds: string[];
  /** 详细步骤按数组顺序执行，表内记录项按步骤编码归属。 */
  operations: Operation[];
  forms: StepForm[];
}
export interface Operation {
  code: string;
  name: string;
  note: string;
}
export interface StepForm {
  code: string;
  name: string;
  metrics: TemplateMetric[];
  testPoints: { code: string; name: string }[];
}
/** 时间来源只在当前工序内解析，同名记录项以所属表单和指标编码区分。 */
export interface TimeRef {
  formCode: string;
  metricCode: string;
}
/** 多次测量时的跨批代表值，检测序号随读数保存，独立于该读数的更正次数。 */
export type BatchValueMethod = "LAST" | "MAX" | "MIN" | "AVG" | "OCCURRENCE";
/** 产品工艺与大屏目录共用的曲线选项，不含管理阈值。 */
export interface TrendOptions {
  /** 只控制趋势候选项，不影响生产端填报或管理预警。旧工艺的普通数值默认参与。 */
  trendEnabled?: boolean;
  /** 同一工序、项目和单位没有默认项时，大屏按工艺顺序取前三个可见项。 */
  trendDefault?: boolean;
  /** 留空跟随大屏自动配色。 */
  trendColor?: string | null;
  /** 单次值和计算时长固定为 LAST，旧版多次项默认取末次实测。 */
  trendMethod?: BatchValueMethod;
  /** 仅按指定检测序号取值时使用，从 1 开始。 */
  trendOccurrence?: number | null;
}
export interface TemplateMetric extends TrendOptions, ProcessStandard {
  code: string;
  name: string;
  valueType: "NUMBER" | "TEXT";
  unit: string;
  mode: "ONCE" | "MULTI";
  /** 日期时间沿用文本存储，独立保留填报控件类型。 */
  inputType: "NUMBER" | "TEXT" | "DATETIME" | "DURATION";
  /** 仅自动时长使用。草稿未完成时可暂缺一端或两端。 */
  startRef?: TimeRef;
  endRef?: TimeRef;
  required: boolean;
  project: string;
  operationCode: string;
}

/** 草稿保留原工艺版本号，供启用时核对。 */
export interface ProductRecipe {
  name: string;
  specification: string;
  template: string;
  ownerId: string;
  version: number;
  steps: TemplateStep[];
}
export interface ProductDraft {
  id: string;
  version: number;
  productId: string | null;
  body: ProductRecipe;
}

/** 新插入的条目使用空闲编码，既有编号不随显示顺序改变。 */
export function nextCode(prefix: string, used: string[]) {
  let i = 1;
  while (used.includes(prefix + String(i).padStart(2, "0"))) i++;
  return prefix + String(i).padStart(2, "0");
}
export function newStep(steps: TemplateStep[], name = ""): TemplateStep {
  return {
    name, parameters: "", equipmentIds: [], forms: [], operations: [],
    displayNo: nextCode("", steps.map(s => s.displayNo)),
    stepCode: nextCode("S", steps.map(s => s.stepCode)),
  };
}
export function newMetric(metrics: TemplateMetric[], operationCode = "", name = ""): TemplateMetric {
  return { code: nextCode("M", metrics.map(m => m.code)), name, valueType: "TEXT", unit: "", mode: "ONCE",
    inputType: "TEXT", operationCode, project: "", required: false };
}
export function newForm(forms: StepForm[]): StepForm {
  return { code: nextCode("F", forms.map(f => f.code)), name: "", metrics: [], testPoints: [] };
}

/** 工艺仅有可序列化配置，复制时断开 Vue 响应式对象的引用。 */
export function cloneRecipe<T>(value: T): T {
  return JSON.parse(JSON.stringify(value));
}

/** 切回单次或改选其他取值方式时清理失效的检测序号。 */
export function setTrendMethod(item: TemplateMetric, method: BatchValueMethod) {
  item.trendMethod = method;
  if (method !== "OCCURRENCE") delete item.trendOccurrence;
}

/** 记录频次由原始步骤决定，单次项不能沿用原来多次检测的代表值设置。 */
export function setRecordingMode(item: TemplateMetric, mode: TemplateMetric["mode"]) {
  item.mode = mode;
  if (mode === "ONCE" && item.trendMethod) setTrendMethod(item, "LAST");
}

/** 编辑中可暂时空缺，启用时检测序号须能与原始记录对应。 */
function missingOccurrence(item: TemplateMetric) {
  const n = item.trendOccurrence ?? 0;
  return item.trendMethod === "OCCURRENCE" && (!Number.isInteger(n) || n < 1 || n > 2147483647);
}

/** 关闭大屏时取消默认勾选，恢复展示时仍可沿用原配色和取值方式。 */
export function setTrendEnabled(item: TemplateMetric, enabled: boolean) {
  item.trendEnabled = enabled;
  if (!enabled) {
    item.trendDefault = false;
    if (missingOccurrence(item)) setTrendMethod(item, "LAST");
  }
}

/** 工序内按监测项目和单位分组，保留原记录项引用以便草稿、撤销和工艺复制共用。 */
export function recipeTrendGroups(step: TemplateStep) {
  const positions = new Map(step.operations.map((op, i) => [op.code, { order: i, name: op.name }]));
  type Row = { metric: TemplateMetric; stepName: string; formName: string };
  const groups = new Map<string, { project: string; unit: string; rows: Row[]; selected: number; enabled: number }>();
  for (const form of step.forms) {
    if (form.testPoints.length) continue;
    const order = (m: TemplateMetric) => positions.get(m.operationCode)?.order ?? -1;
    const metrics = form.metrics.filter(m => m.valueType === "NUMBER").sort((a,b) => order(a) - order(b));
    for (const metric of metrics) {
      const project = metric.project || metric.name;
      const key = JSON.stringify([project, metric.unit]);
      if (!groups.has(key)) groups.set(key, { project, unit: metric.unit, rows: [], selected: 0, enabled: 0 });
      const group = groups.get(key)!;
      const op = positions.get(metric.operationCode);
      const stepName = op ? (op.order + 1) + " · " + (op.name || "未命名步骤") : "";
      group.rows.push({ metric, stepName, formName: form.name });
      if (metric.trendEnabled !== false) {
        group.enabled++;
        if (metric.trendDefault) group.selected++;
      }
    }
  }
  return [...groups.values()];
}

/** 时长的单位、项目和频次固定。转回手填时移除计算引用，保留名称和必填选项。 */
export function setInputType(item: TemplateMetric, type: TemplateMetric["inputType"]) {
  if (item.inputType !== type) {
    delete item.processTarget;
    delete item.processLow;
    delete item.processHigh;
  }
  if (type === "DURATION") {
    setRecordingMode(item, "ONCE");
    item.unit = "min";
    item.project = "时长";
  } else {
    delete item.startRef;
    delete item.endRef;
    if (type !== "NUMBER" || item.inputType === "DURATION") item.project = item.unit = "";
  }
  item.inputType = type;
  item.valueType = type === "NUMBER" || type === "DURATION" ? "NUMBER" : "TEXT";
  if (item.valueType === "TEXT") {
    delete item.trendEnabled;
    delete item.trendDefault;
    delete item.trendColor;
    delete item.trendMethod;
    delete item.trendOccurrence;
  }
}

/** 按操作顺序列出普通表中的单次日期时间，显示步骤、指标和表名方便区分。 */
export function timeChoices(step: TemplateStep) {
  const ops = new Map(step.operations.map((op, i) => [op.code, { index: i, name: op.name }]));
  return step.forms.flatMap(form => {
    if (!form.code || form.testPoints.length) return [];
    return form.metrics.flatMap(m => {
      const op = ops.get(m.operationCode);
      if (!op || !m.code || m.inputType !== "DATETIME" || m.mode !== "ONCE") return [];
      const label = [op.index + 1 + ". " + op.name, m.name || m.code, form.name || form.code].join(" · ");
      return [{ ref: { formCode: form.code, metricCode: m.code }, label, index: op.index }];
    });
  }).sort((a,b) => a.index - b.index);
}
export function sameTime(a?: TimeRef, b?: TimeRef) {
  return !!a && !!b && a.formCode === b.formCode && a.metricCode === b.metricCode;
}
const ends = ["startRef", "endRef"] as const;

/** 删除、改类型或改为多次记录时清除失效引用，防止新字段复用旧编码后被自动选中。 */
export function clearMissingTimes(step: TemplateStep) {
  const choices = timeChoices(step);
  for (const form of step.forms) for (const item of form.metrics) {
    if (item.inputType !== "DURATION") continue;
    for (const key of ends) {
      if (item[key] && !choices.some(c => sameTime(c.ref, item[key]))) delete item[key];
    }
  }
}

/** 表单或指标改编码时同步调整时长引用，空编码或重名时留给用户重新选择。 */
export function renameSource(step: TemplateStep, form: StepForm, code: string, metric?: TemplateMetric) {
  const previous = form.code;
  const oldMetric = metric?.code;
  if (metric) metric.code = code;
  else form.code = code;
  const duplicate = (metric ? form.metrics : step.forms).filter(item => item.code === code).length > 1;
  for (const group of step.forms) for (const item of group.metrics) {
    if (item.inputType !== "DURATION") continue;
    for (const key of ends) {
      const ref = item[key];
      if (ref?.formCode !== previous || (metric && ref.metricCode !== oldMetric)) continue;
      if (!code || duplicate) delete item[key];
      else item[key] = { formCode: form.code, metricCode: metric?.code || ref.metricCode };
    }
  }
}

/** 同名步骤可重复，复制时为表内新增的每个记录项分配新编码。 */
export function insertOperation(step: TemplateStep, at: number, source?: Operation) {
  const code = nextCode("OP", step.operations.map(o => o.code));
  step.operations.splice(at, 0, { code, name: source?.name || "", note: source?.note || "" });
  if (source) {
    // 复制的起止记录可能排在时长后面。所有表完成复制后再替换内部引用，其他步骤的时间沿用原配置。
    const times: { from: TimeRef; to: TimeRef }[] = [];
    const durations: TemplateMetric[] = [];
    for (const form of step.forms) {
      for (const item of form.metrics.filter(m => m.operationCode === source.code)) {
        const copy = { ...cloneRecipe(item), code: nextCode("M", form.metrics.map(m => m.code)), operationCode: code };
        form.metrics.push(copy);
        if (item.inputType === "DURATION") durations.push(copy);
        if (item.inputType === "DATETIME") times.push({
          from: { formCode: form.code, metricCode: item.code }, to: { formCode: form.code, metricCode: copy.code },
        });
      }
    }
    for (const duration of durations) for (const key of ends) {
      const match = times.find(t => sameTime(t.from, duration[key]));
      if (match) duration[key] = match.to;
    }
  }
  return code;
}

/** 整步删除时同步清理其记录项，不影响同表其他步骤和独立的请验表。 */
export function removeOperation(step: TemplateStep, index: number) {
  const [removed] = step.operations.splice(index, 1);
  step.forms = step.forms.filter(form => {
    if (!form.metrics.some(m => m.operationCode === removed.code)) return true;
    form.metrics = form.metrics.filter(m => m.operationCode !== removed.code);
    return form.metrics.length > 0;
  });
  clearMissingTimes(step);
}

/** 一列 Excel 表头逐行录入，保留原文字及重复名称，不推测工艺数值。 */
export function pastedNames(text: string) {
  return text.split(/\r\n?|\n/).map(s => s.trim()).filter(Boolean);
}

/** 旧表仅在编辑副本里生成待确认的详细步骤，查看已启用版本时保持原样。 */
export function prepareLegacyStep(step: TemplateStep) {
  if (step.operations.length) return;
  for (const form of step.forms.filter(f => !f.testPoints.length)) {
    const code = insertOperation(step, step.operations.length);
    step.operations.at(-1)!.name = form.name;
    for (const item of form.metrics) item.operationCode = code;
  }
}

/** 旧路线未编步骤号，按生产段从 01 起生成编辑草稿，不把备料节点计入。 */
export async function loadTemplate(route: string, preview: boolean) {
  const { items } = await api<{items: TemplateStep[]}>("/production/routes/" + encodeURIComponent(route) + "/steps");
  return items.map((step, i) => {
    const no = String(i + 1).padStart(2, "0");
    const result = { ...step, parameters: step.parameters || "", displayNo: step.displayNo || (preview ? "—" : no), stepCode: step.stepCode || (preview ? "未配置" : "S" + no) };
    if (!preview) prepareLegacyStep(result);
    return result;
  });
}

export const samples = [
  { template: "B33_WHITE_V1", name: "MaXtar 55 HR" },
  { template: "B33_FINISHED_V1", name: "MaXtar MMA（禾元）" },
];

/** 仅在主动选用示例时带入九个填写项和一项自动时长，其他工序留待负责人编排。 */
export function sugarExample() {
  const steps: TemplateStep[] = [];
  for (const name of ["溶糖", "乳化", "交联", "清洗", "筛分", "沉降"]) steps.push(newStep(steps, name));
  const sugar = steps[0];
  const form = newForm([]);
  form.name = "溶糖过程记录";
  sugar.forms.push(form);
  const rows: [string, [string, TemplateMetric["inputType"], string?, string?][]][] = [
    ["起止时间", [["时间（起始）", "DATETIME"], ["时间（终止）", "DATETIME"]]],
    ["加入琼脂糖", [["加入琼脂糖的批号", "TEXT"], ["加入琼脂糖的量", "NUMBER", "kg", "重量"]]],
    ["温度与升温记录", [["达到28.0℃时间", "DATETIME"], ["时间（升温开始）", "DATETIME"]]],
    ["搅拌及检测记录", [["转速", "NUMBER", "Hz", "转速"], ["pH（加糖后）", "NUMBER", "", "pH"], ["时间（最高粘度）", "DATETIME"]]],
  ];
  for (const [title, fields] of rows) {
    const code = insertOperation(sugar, sugar.operations.length);
    sugar.operations.at(-1)!.name = title;
    for (const [name, inputType, unit = "", project = ""] of fields) {
      form.metrics.push({ ...newMetric(form.metrics, code, name), inputType, unit, project,
        valueType: inputType === "NUMBER" ? "NUMBER" : "TEXT" });
    }
  }
  const duration = newMetric(form.metrics, sugar.operations[0].code, "溶糖总时长");
  setInputType(duration, "DURATION");
  duration.startRef = { formCode: form.code, metricCode: form.metrics[0].code };
  duration.endRef = { formCode: form.code, metricCode: form.metrics[1].code };
  form.metrics.splice(2, 0, duration);
  return steps;
}

/** 预览中直接定位首个未编完的工序。编码、设备归属及版本冲突由启用接口核定。 */
export function incompleteStep(step: TemplateStep) {
  if (!step.name || !step.stepCode || !step.displayNo) return "请补全工序名称、编号和编码";
  if (!step.operations.length) return "请添加详细步骤";
  const linked = new Set(step.forms.flatMap(f => f.metrics.map(m => m.operationCode)));
  const times = timeChoices(step);
  for (const [i, op] of step.operations.entries()) {
    if (!op.name) return "请填写第 " + (i + 1) + " 步的名称";
    if (!op.note && !linked.has(op.code)) return "请为「" + op.name + "」填写操作说明或添加记录项";
  }
  for (const form of step.forms) {
    if (!form.name || !form.code) return "请补全记录表名称和编码";
    if (!form.metrics.length || form.metrics.some(m => !m.name || !m.code)) return "请补全「" + form.name + "」的记录项";
    if (form.testPoints.some(p => !p.name || !p.code)) return "请补全「" + form.name + "」的请验点";
    for (const item of form.metrics) {
      const issue = processError(item);
      if (issue) return "「" + item.name + "」的" + issue;
      if (missingOccurrence(item))
        return "请在大屏曲线设置中为「" + item.name + "」填写正整数检测序号";
      if (item.inputType !== "DURATION") continue;
      if (form.testPoints.length) return "请验表不能配置自动时长";
      if (sameTime(item.startRef, item.endRef) || ends.some(key => !times.some(t => sameTime(t.ref, item[key]))))
        return "请为「" + item.name + "」选择两个不同的单次日期时间";
    }
  }
  const overflow = recipeTrendGroups(step).find(g => g.selected > 20);
  if (overflow) return "请将「" + overflow.project + "」的默认曲线减少到 20 条以内";
  return "";
}

/** 只复用样单中的主要步骤及表名。演示字段待中控核对，不生成任何现场设备或批次。 */
export function sampleSteps(template: string): TemplateStep[] {
  const white = template === samples[0].template;
  const names = white
    ? ["溶糖", "乳化", "清洗", "沉降确定重量", "交联一次", "清洗", "交联二次", "清洗", "交联三次", "清洗", "筛分"]
    : ["定量", "AGE活化 A", "AGE活化 B", "清洗 A", "清洗 B", "溴化 A", "溴化 B", "溴化 C", "溴化 D",
       "清洗 A", "清洗 B", "清洗 C", "清洗 D", "交联配基", "清洗 A", "清洗 B", "BLK-2035处理", "清洗 A",
       "清洗 B", "BLK-1006处理", "清洗 A", "清洗 B", "筛分"];
  return names.map((name, index) => {
    const n = index + 1;
    const no = String(white && n > 2 ? n + 1 : n).padStart(2, "0");
    const step = newStep([], name);
    step.displayNo = white && n < 3 ? (n === 1 ? "待核A" : "待核B") : no;
    step.stepCode = (white ? "HR-" : "MMA-") + no;
    const records = white && name === "乳化"
      ? ["乳化过程设备及物料参数记录表一", "乳化过程设备及物料参数记录表二"]
      : [name + "记录表"];
    for (const title of records) {
      const form = newForm(step.forms);
      form.name = title;
      form.metrics = [
        { ...newMetric([]), code: "VALUE", name: "示例读数", valueType: "NUMBER", inputType: "NUMBER", mode: "MULTI" },
        { ...newMetric([]), code: "NOTE", name: "记录说明" },
      ];
      step.forms.push(form);
    }
    if (!white && [4, 5, 10, 11, 12, 13, 15, 16, 18, 19].includes(n)) {
      const qc = newForm(step.forms);
      qc.name = "中间请验记录";
      qc.metrics = [{ ...newMetric([]), code: "RESULT", name: "检验结论" }];
      qc.testPoints = n === 5
        ? [{ code: "QC01", name: "清洗中" }, { code: "QC02", name: "清洗完成" }]
        : [{ code: "QC01", name: "中间请验" }];
      step.forms.push(qc);
    }
    prepareLegacyStep(step);
    return step;
  });
}
