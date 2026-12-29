/** 领导批次目录。导入日期不能用作生产日期，纸单可能完全缺少实测时间。 */
export interface LeaderBatch {
  id: string; batchNo: string; productName: string; routeCode: string; productVersion: number | null;
  executionSite: string; dataOrigin: "ONLINE" | "EXCEL" | "MANUAL"; stored: boolean;
  createdAt: string; firstAt: string | null; lastAt: string | null;
}

/** 每行对应一条有效读数。未开始的工序和仅有检验结论的轮次也保留。 */
export interface BatchRecord {
  batchId: string; nodeKey: string; displayNo: string; nodeName: string;
  state: "OPEN" | "CLOSED" | "HISTORY" | null; equipmentSnapshot: string | null;
  formName: string | null; metricId: string | null; metricName: string | null;
  valueType: "NUMBER" | "TEXT" | null; mode: "ONCE" | "MULTI" | null; unit: string | null;
  readingId?: string | null; occurrence: number | null; measuredAt: string | null; pointTag: string | null; rev: number | null;
  value: string | null; testName: string | null; requestNo: number | null; roundNo: number | null;
  conclusion: string | null; reportNo: string | null;
}

export interface References {
  referenceValues?: string[] | null;
  referenceIds?: string[] | null;
  referenceNos?: string[] | null;
}
export interface BatchReference extends References {
  metricId: string; readingId: string | null; value: string; pointTag: string | null;
  method: "MAX" | "MIN" | "AVG" | "LAST" | "OCCURRENCE";
}

export function historyRange(value: number, values: number[]) {
  if (values.length < 3) return { status:"样本不足", range:null };
  const low = Math.min(...values), high = Math.max(...values);
  return { status:value > high ? "偏高" : value < low ? "偏低" : "范围内", range:{low,high} };
}

/** 代表值可能是均值，只有实际取中的原始记录才能在下表标记偏离。 */
export function referenceComparisons(records: BatchRecord[], current: LeaderBatch | undefined, catalog: LeaderBatch[], references: BatchReference[]) {
  const batches = new Map(catalog.map(b => [b.id,b]));
  const rows = records.filter(r => r.batchId===current?.id);
  return references.flatMap(item => {
    const field = rows.find(r=>r.metricId===item.metricId && (!item.readingId || item.readingId===r.readingId));
    if (!field) return [];
    const row = item.method==="AVG" ? {...field,value:item.value,metricName:field.metricName+"（平均）"} : field;
    const points = (item.referenceIds || []).flatMap((id,i)=>{
      const batch = batches.get(id);
      return batch ? [{batch, value:Number(item.referenceValues![i])}] : [];
    });
    const value = Number(item.value);
    return [{ row, points, value, ...historyRange(value,points.map(p=>p.value)) }];
  });
}

export function isActive(b: LeaderBatch) {
  return b.dataOrigin === "ONLINE" && !b.stored;
}

/** 从版本内选定一个在产批。翻阅历史批次不改变当前批和参照范围。 */
export function batchWindow(catalog: LeaderBatch[], route: string, anchorId: string) {
  const batches = catalog.filter(b => b.routeCode === route);
  const active = batches.filter(isActive).sort((a,b) => Date.parse(b.createdAt) - Date.parse(a.createdAt));
  const history = batches.filter(b => !isActive(b)).sort((a,b) =>
    (b.lastAt ? Date.parse(b.lastAt) : 0) - (a.lastAt ? Date.parse(a.lastAt) : 0));
  const current = active.find(b => b.id === anchorId) ?? active[0];
  // 只选在本批首次实测前已有记录的历史批。无在产批时仍可逐批查阅。
  const start = current?.firstAt ? Date.parse(current.firstAt) : 0;
  const prior = history.filter(b => b.lastAt && Date.parse(b.lastAt) < start).slice(0, 5).reverse();
  return { active, history, current, prior };
}

/** 同一指标在每个批次只取最后一次有时间的实测值。请验和复检只在工序明细中显示。 */
function latestReadings(records: BatchRecord[]) {
  const latest = new Map<string, Map<string, BatchRecord>>();
  for (const row of records) {
    if (!row.metricId || row.testName || row.valueType !== "NUMBER" || row.value === null || !row.measuredAt) continue;
    let group = latest.get(row.batchId);
    if (!group) latest.set(row.batchId, group = new Map());
    const old = group.get(row.metricId);
    const diff = old ? Date.parse(row.measuredAt) - Date.parse(old.measuredAt!) : 1;
    if (diff > 0 || (diff === 0 && (row.occurrence ?? 0) > (old!.occurrence ?? 0))) group.set(row.metricId, row);
  }
  return latest;
}

/** 仅用于领导画面提示。至少三批可比才标偏离，等于历史边界仍在范围内。 */
export function compareBatches(records: BatchRecord[], current: LeaderBatch | undefined, prior: LeaderBatch[]) {
  const latest = latestReadings(records);
  const readings = current && latest.get(current.id);
  if (!readings) return [];
  return [...readings.values()].map(row => {
    const points = prior.flatMap(batch => {
      const item = latest.get(batch.id)?.get(row.metricId!);
      return item && item.unit === row.unit ? [{ batch, value: Number(item.value) }] : [];
    });
    const value = Number(row.value);
    return { row, points, value, ...historyRange(value,points.map(p=>p.value)) };
  });
}
