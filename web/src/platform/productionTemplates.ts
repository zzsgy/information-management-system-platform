import { api } from "./api";

/** 步骤号按单据显示，编码供跨版本核对；增删和调序不改动其余工序的编码。 */
export interface TemplateStep {
  displayNo: string;
  stepCode: string;
  name: string;
  parameters: string;
  equipmentIds: string[];
  forms: StepForm[];
}
export interface StepForm {
  code: string;
  name: string;
  metrics: TemplateMetric[];
  testPoints: { code: string; name: string }[];
}
export interface TemplateMetric {
  code: string;
  name: string;
  valueType: "NUMBER" | "TEXT";
  unit: string;
  mode: "ONCE" | "MULTI";
}

/** 新插入的条目使用空闲编码，既有编号不随显示顺序改变。 */
export function nextCode(prefix: string, used: string[]) {
  let i = 1;
  while (used.includes(prefix + String(i).padStart(2, "0"))) i++;
  return prefix + String(i).padStart(2, "0");
}
export function newStep(steps: TemplateStep[], name = ""): TemplateStep {
  return {
    name, parameters: "", equipmentIds: [], forms: [],
    displayNo: nextCode("", steps.map(s => s.displayNo)),
    stepCode: nextCode("S", steps.map(s => s.stepCode)),
  };
}
export function newMetric(metrics: TemplateMetric[]): TemplateMetric {
  return { code: nextCode("M", metrics.map(m => m.code)), name: "", valueType: "NUMBER", unit: "", mode: "ONCE" };
}
export function newForm(forms: StepForm[]): StepForm {
  return { code: nextCode("F", forms.map(f => f.code)), name: "", metrics: [newMetric([])], testPoints: [] };
}

/** 旧路线未编步骤号，按生产段从 01 起生成编辑草稿，不把备料节点计入。 */
export async function loadTemplate(route: string, preview: boolean) {
  const { items } = await api<{items: TemplateStep[]}>("/production/routes/" + encodeURIComponent(route) + "/steps");
  return items.map((step, i) => {
    const no = String(i + 1).padStart(2, "0");
    return { ...step, parameters: step.parameters || "", displayNo: step.displayNo || (preview ? "—" : no), stepCode: step.stepCode || (preview ? "未配置" : "S" + no) };
  });
}

export const samples = [
  { template: "B33_WHITE_V1", name: "MaXtar 55 HR" },
  { template: "B33_FINISHED_V1", name: "MaXtar MMA（禾元）" },
];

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
        { code: "VALUE", name: "示例读数", valueType: "NUMBER", unit: "", mode: "MULTI" },
        { code: "NOTE", name: "记录说明", valueType: "TEXT", unit: "", mode: "ONCE" },
      ];
      step.forms.push(form);
    }
    if (!white && [4, 5, 10, 11, 12, 13, 15, 16, 18, 19].includes(n)) {
      const qc = newForm(step.forms);
      qc.name = "中间请验记录";
      qc.metrics = [{ code: "RESULT", name: "检验结论", valueType: "TEXT", unit: "", mode: "ONCE" }];
      qc.testPoints = n === 5
        ? [{ code: "QC01", name: "清洗中" }, { code: "QC02", name: "清洗完成" }]
        : [{ code: "QC01", name: "中间请验" }];
      step.forms.push(qc);
    }
    return step;
  });
}
