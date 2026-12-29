import type { ExecutionMetric, ExecutionStep } from "./productionApi";

/** 新工艺以详细步骤为填报单位，历史版本继续按原表单提交，避免重编旧批次。 */
export interface ReadingGroup {
  key: string;
  name: string;
  note: string;
  scope: { operationCode: string } | { formId: string };
  metrics: (ExecutionMetric & { formName: string })[];
}
export function readingGroups(step?: ExecutionStep): ReadingGroup[] {
  if (!step?.forms) return [];
  if (!step.operations?.length) return step.forms.map(f => ({
    key: f.id, name: f.name, note: "", scope: { formId: f.id },
    metrics: f.metrics.map(m => ({ ...m, formName: f.name })),
  }));
  const groups = step.operations.map(o => ({
    key: o.code, name: o.name, note: o.note, scope: { operationCode: o.code },
    metrics: [] as ReadingGroup["metrics"],
  }));
  const byCode = new Map(groups.map(g => [g.key, g]));
  for (const form of step.forms) {
    for (const m of form.metrics) byCode.get(m.operationCode)?.metrics.push({ ...m, formName: form.name });
  }
  return groups;
}

/** 日期时间控件按上海当地时间解释，预览与后台均按秒差取分钟，保留至多两位小数。 */
export function minutesBetween(start?: string, end?: string) {
  if (!start || !end) return null;
  const delta = Date.parse(end + "+08:00") - Date.parse(start + "+08:00");
  return Number.isFinite(delta) ? Math.round(delta / 600) / 100 : null;
}

/** 只用当前工序、同一批次内的来源。编辑值优先，未填的另一端从最近生效的修订中取。 */
export function durationViews(groups: ReadingGroup[], changes: Record<string,string>) {
  const fields = groups.flatMap(g => g.metrics);
  const sources = new Map(fields.map(m => [m.id, m]));
  const result = new Map<string, { from: string; to: string; minutes: number | null; pending: boolean; partial: boolean }>();
  for (const m of fields) {
    if (m.inputType !== "DURATION") continue;
    const from = sources.get(m.durationStartId!), to = sources.get(m.durationEndId!);
    if (!from || !to) continue;
    const start = changes[from.id] ?? from.readings[0]?.revisions[0].value;
    const end = changes[to.id] ?? to.readings[0]?.revisions[0].value;
    result.set(m.id, {
      from: from.name, to: to.name, minutes: minutesBetween(start, end),
      pending: !!(changes[from.id] || changes[to.id]), partial: !!start !== !!end,
    });
  }
  return result;
}

/** 必填在结束工序时统一核对。允许分次保存，零值和已经完成的一次多次测量均算已记录。 */
export function missingReadings(groups: ReadingGroup[]) {
  const timers = durationViews(groups, {});
  const missing = new Set<string>();
  for (const g of groups) {
    for (const m of g.metrics) {
      if (m.inputType === "DURATION") {
        if (!m.readings.length && (m.required || timers.get(m.id)?.partial))
          missing.add(g.name + " · " + m.name + "（补齐起止时间）");
      } else if (m.required && !m.readings.length) missing.add(g.name + " · " + m.name);
    }
  }
  return [...missing];
}
