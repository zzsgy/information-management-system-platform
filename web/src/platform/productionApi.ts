import { api, profile, requestFetch, responseError } from "./api";
import { interactionRequest } from "./interaction";
import type { ProcessStandard } from "./productionStandards";

/** 生产监控固定任职与车间用途配套，多个领导角色共用同一查看范围。 */
export const productionRoleScopes: Record<string,string> = {
  PRODUCTION_CREATE: "ENTRY", PRODUCTION_CORRECT: "CORRECT", PRODUCTION_IMPORT: "IMPORT",
  PRODUCTION_LEADER_VIEW: "LEADER", PRODUCTION_RULE: "LEADER", PRODUCTION_HANDLE: "LEADER",
};
/** 大屏和操作台统一使用的流程分组。 */
export type ProductionStage =
  | "prep"
  | "prod"
  | "pack"
  | "inspect"
  | "qa"
  | "stored";
/** 生产路线的节点键区分同名工序，例如不同交联环节后的清洗。 */
export interface ProductionNode {
  parameters?: string;
  /** 进度分组。 */ stage: ProductionStage;
  /** 本条路线内的稳定标识。 */ key: string;
  /** 节点显示名称。 */ name: string;
  /** 办理位置，包含跨车间分装及仓库待检区。 */ location: string;
}
/** 可新建批次的生产路线，由后端统一维护。 */
export interface ProductionRoute {
  /** 路线标识。 */ code: string;
  /** 路线名称。 */ name: string;
  /** 原生产车间。 */ workshop: string;
  /** 按实际进度顺序排列的节点。 */ nodes: ProductionNode[];
}
/** 设备配置可改名或停用，登记到原批次和报警的设备文字作为当时快照保留。 */
export interface ProductionEquipment {
  id: string;
  workshop: string;
  code: string;
  name: string;
  nodeName: string;
  /** 车间已确认的编号和演示用编号分别显示。 */
  status: "CONFIRMED" | "EXAMPLE";
  enabled: boolean;
  /** 仅设备管理页可读写。编号已确认不代表其位号已确认。 */
  points?: { tag: string; confirmed: boolean }[];
  version: number;
}
/** 按当前角色读取设备目录，包含启停状态，以便管理员维护和表单筛选。 */
export function getProductionEquipment(signal?: AbortSignal) {
  return api<{ items: ProductionEquipment[] }>("/production/equipment", { signal });
}
/** 节点的办理位置决定设备所在车间。例如 B33 批次转入 B15 分装后使用 B15 目录。 */
export function nodeWorkshop(location: string) {
  return location.match(/\bB\d+\b/)?.[0] ?? "";
}
/** 批次概览中的当前进度。公司批号标签与内部主键分开使用。 */
/** 按物料自己的单位核对余额，不跨单位求和。 */
export interface MaterialBalance { id:string; name:string; planned:number; received:number; remaining:number; unit:string }
export interface ProductionIssue { id:string; nodeKey:string; description:string; assignee:string; createdAt:string; reporter?:string; decision?:string; resolution?:string; decider?:string; decidedAt?:string }
/** 已启用产品。工艺维护权限由服务端按登记岗及产品负责人逐项判定。 */
export interface ProductionProduct {
  id:string; name:string; specification?:string; workshop:string; routeCode:string; templateCode:string;
  ownerId:string; owner:string; version:number; canEdit?:boolean;
  /** 建批时核对产品负责人能否办理生产指令。 */
  ownerAccess?: ProductionPerson["ownerAccess"];
}
export interface ProductionPerson {
  id:string; name:string; employeeNo:string;
  /** 仅登记岗指派负责人时返回的当前生产权限范围。 */
  ownerAccess?: "NONE" | "VIEW" | "SUBMIT";
}
export interface ProductionCatalog { products:ProductionProduct[]; people:ProductionPerson[] }
export const pickLabels:Record<string,string> = {DRAFT:"待送达生产指令",SENT:"指令已送达，待仓库签收",RECEIVED:"已签收，仓库备料中",READY:"备料完成，待交接",PARTIAL:"仓库还有料待交，生产已接收一部分",DELIVERED:"仓库已交齐，生产待核对签字",CHECKED:"领料已核对签字"};
/** 交齐并签字至投产之间仍显示领料已完成；进入生产后用本批工序展示。 */
export function materialStage(batch:ProductionBatch){
  if(!batch.pickingState)return "";
  if(batch.pickingState==="CHECKED")return batch.nodeKey==="pick"?"领料完成，待投产":"";
  return pickLabels[batch.pickingState]||"";
}
export interface ProductionBatch {
  /** 旧入口只允许办理在线旧批次。 */
  entryMode?: "LEGACY" | "STRUCTURED";
  dataOrigin?: "ONLINE" | "EXCEL" | "MANUAL";
  currentOwner?:string; myDuty?:boolean;
  productId?:string; executionRoute?:string; leadId?:string; pickingState?:string;
  materials?:MaterialBalance[]; openIssues?:ProductionIssue[];
  /** 由平台导入供现场试用的示例批次。 */ isSample: boolean;
  /** 管理员选定并核对的全检原记录主键。 */ qcSubmissionId: string | null;
  /** 当前环节归类。 */ stage: ProductionStage;
  /** 已登记在全检节点的结果与原报告编号。 */ qcResult: string | null;
  /** 对应报告单号。 */ qcDocumentNo: string | null;
  /** 系统内部主键。 */ id: string;
  /** 原生产车间。 */ workshop: string;
  /** 创建时选择的路线。 */ routeCode: string;
  /** 实际产品名称。 */ productName: string;
  /** 对外显示的生产批号。 */ batchNo: string;
  /** 当前节点键。 */ nodeKey: string;
  /** 当前节点名称。 */ nodeName: string;
  /** 本批目前所在地点。 */ location: string;
  /** 当前所用设备或罐号。 */ equipment: string | null;
  /** 进度修改版本。 */ version: number;
  /** 最近一次更新的时间。 */ updatedAt: string;
}
/** 设备在触发时的记录；未核实关联的报警可以不带批号。 */
export interface ProductionAlarm {
  /** 导入的模拟报警，或后续登记在试用批次上的报警。 */ sampleAlarm: boolean;
  /** 报警记录主键。 */ id: string;
  /** 关联的批次主键，共用设备可以暂空。 */ batchId: string | null;
  /** 报警归属车间。 */ workshop: string;
  /** 已确认的批号。 */ batchNo: string | null;
  /** 已确认的产品名。 */ productName: string | null;
  /** 触发时工序。 */ nodeName: string;
  /** 设备或罐号。 */ equipment: string;
  /** 仪表类型或测点名。 */ instrument: string;
  /** 触发时仪表读数。 */ value: number;
  /** 同单位的限值。 */ limitValue: number;
  /** 读数单位。 */ unit: string;
  /** 超上限或低于下限。 */ direction: "HIGH" | "LOW";
  /** 是否仍在报警。 */ active: boolean;
  /** 发生时间。 */ occurredAt: string;
  /** 已确认恢复的时间。 */ resolvedAt: string | null;
}
/** 提交时绑定到一个节点的一份单据或文件。 */
export interface ProductionSubmission {
  /** 提交记录标识。 */ id: string;
  /** 所属节点主键。 */ nodeKey: string;
  /** 提交节点的显示名称。 */ nodeName: string;
  /** 所填资料或单据的名称。 */ documentType: string;
  /** 检验结果或处理结论。 */ result: string | null;
  /** 纸质或电子单据编号。 */ documentNo: string | null;
  /** 已填报的内容或结论。 */ note: string | null;
  /** 提交人员。 */ submittedBy: string;
  /** 平台收到记录的时间。 */ submittedAt: string;
  /** 通过检测的原件，可无附件。 */ attachment: {
    id: string;
    name: string;
  } | null;
}
/** 详情只返回当前账号可查看的提交。 */
export interface ProductionDetail extends ProductionBatch {
  /** 建批时固定的产品工艺版本，历史批次可能没有版本号。 */
  recipeVersion?: number | null;
  batchQuantity?:number; batchUnit?:string; procedureNo?:string; procedureVersion?:string; recordNo?:string;
  authorName?:string; approverName?:string; reviewerName?:string;
  duties?:{nodeKey:string;personId:string;name:string}[];
  jobEvents?:{id:string;kind:string;occurredAt:string;recordedAt:string;owner:string;recorder:string;givers:string;receivers:string;note:string;documentNo:string;evidenceId?:string;materials:string}[];
  issues?:ProductionIssue[];
  decisions?:{issueId:string;decision:string;resolution:string;decider:string;decidedAt:string}[];
  /** 管理员已登记的进度变更，最新记录在前。 */ history: {
    nodeKey: string;
    nodeName: string;
    location: string;
    equipment: string | null;
    changedAt: string;
  }[];
  /** 已提交记录。 */ submissions: ProductionSubmission[];
  /** 仅旧台账管理页另行加载。 */ alarms?: ProductionAlarm[];
}
/** 员工、管理台和经营大屏共用同一次业务查询。 */
export interface ProductionOverview {
  canRegister?:boolean; canEditProducts?:boolean; versions?:ProductionRoute[];
  /** 可维护批次、进度和报警。 */ canManage: boolean;
  /** 单独持有设备维护职责时，仍然不能管理批次或查看其原件。 */ canManageEquipment: boolean;
  /** 可提交节点单据。 */ canSubmit: boolean;
  /** 可用生产路线。 */ routes: ProductionRoute[];
  /** 可查看的批次。 */ batches: ProductionBatch[];
  /** 独立建批岗获准建批的车间。 */ createWorkshops?: string[];
  /** 仅离线预览和旧台账管理页提供。 */ alarms?: ProductionAlarm[];
}
/** 管理页独立读取旧台账。普通生产页面不请求此接口。 */
export function getEquipmentAlarms(signal: AbortSignal, activity: boolean, batchId?: string) {
  return api<{ items: ProductionAlarm[] }>(
    "/production/alarms" + (batchId ? "?batchId=" + encodeURIComponent(batchId) : ""),
    { signal }, activity,
  );
}
/** 按登录用户鉴权读取概览；大屏后台轮询时不延长登录。 */
export function getProductionOverview(signal?: AbortSignal, activity = true) {
  return api<ProductionOverview>("/production/overview", { signal }, activity);
}
/** 仅大屏读取生产履历。日期为上海自然日，事件时间为带时区的时间戳。 */
export interface BoardInsights {
  /** 同日同批最多一行。不根据批次最后修改时间推断投产或入库。 */
  days: { day: string; batchId: string; started: boolean; stored: boolean }[];
  /** 公用设备可以没有批号，报警事件 id 中保留原记录标识。 */
  events: {
    id: string;
    batchId: string | null;
    at: string;
    kind: "node" | "job" | "issue" | "alarm" | "recovery";
    label: string;
  }[];
  /** 在途批次当前节点的首次进入时间。缺少履历时不计停留时间。 */
  entered: { batchId: string; at: string }[];
}

/** 同概览要求生产查看权限。统计失败时大屏继续展示业务快照。 */
export function getBoardInsights(signal: AbortSignal, activity: boolean) {
  return api<BoardInsights>("/production/board-insights", { signal }, activity);
}
/** 按内部主键读取批次详情及当前账号有权打开的记录。 */
export function getProductionDetail(id: string, signal?: AbortSignal, activity=true) {
  return api<ProductionDetail>(
    `/production/batches/${encodeURIComponent(id)}`,
    { signal }, activity,
  );
}
/** 同一份写入请求遇到网络错误时沿用原操作号，改变表单后重新生成。 */
export function productionWriter() {
  let previous = "",
    operation = "";
  return async <T>(path: string, method: "POST" | "PUT", body: object) => {
    const json = JSON.stringify(body);
    const signature = [method, path, json].join("\n");
    if (signature !== previous) {
      operation = crypto.randomUUID();
      previous = signature;
    }
    const result = await api<T>("/production" + path, {
      method,
      body: json,
      headers: { "X-Operation-Id": operation },
    });
    previous = "";
    return result;
  };
}
/** 下载已绑定到指定批次的原件，由服务端校验本人的资料范围与文件状态。 */
export async function downloadProductionAttachment(
  batchId: string,
  attachment: NonNullable<ProductionSubmission["attachment"]>,
) {
  return downloadProductionFile(`/api/v1/production/batches/${encodeURIComponent(batchId)}/attachments/${encodeURIComponent(attachment.id)}`, attachment.name);
}
export async function downloadProductionFile(path: string, name: string) {
  const response = await requestFetch(
    path,
    {
      credentials: "same-origin",
      cache: "no-store",
      headers: {
        "X-CSRF-Token": profile.value?.csrfToken ?? "",
        "X-Request-Id": interactionRequest(true),
        "X-User-Activity": "1",
      },
    },
  );
  if (!response.ok) throw await responseError(response, "文件下载失败");
  const url = URL.createObjectURL(await response.blob());
  const link = document.createElement("a");
  link.href = url;
  link.download = name;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

/** 工序记录按实测时间倒序显示，修订从最新到最早排列。数值原样按十进制文本传递。 */
export interface ReadingRevision {
  rev: number; value: string; unit: string; measuredAt: string; recordedAt: string;
  recorder: string; pointTag: string | null; reason: string | null;
}
export interface StepReading { id: string; occurrence: number; revisions: ReadingRevision[] }
export interface ExecutionMetric extends ProcessStandard {
  id: string; name: string; valueType: "NUMBER" | "TEXT"; mode: "ONCE" | "MULTI";
  unit: string; readings: StepReading[];
  /** 详细步骤和自动计时来源均来自本批次绑定的工艺。 */
  operationCode: string;
  inputType: "NUMBER" | "TEXT" | "DATETIME" | "DURATION";
  required: boolean;
  project: string;
  durationStartId?: string | null;
  durationEndId?: string | null;
}
export interface ExecutionStep {
  key: string; name: string; displayNo: string; stepCode: string; executionSite: string;
  state: "OPEN" | "CLOSED" | null; ready: boolean; writer: boolean; corrector: boolean;
  runId?: string; runVersion?: number; pausedAt?: string; startedAt?: string; endedAt?: string;
  /** 仅当前可办理或可查阅的工序返回详细配置和已结束的实际起止时长。 */
  operations?: {code:string; name:string; note:string}[];
  elapsedMinutes?: number | null;
  parameters?: string; equipmentSnapshot?: string;
  equipment?: { id: string; name: string; code: string; enabled: boolean }[];
  points?: { id: string; tag: string }[];
  forms?: { id: string; name: string; metrics: ExecutionMetric[] }[];
}
/** 一次请验下每轮结果、当前有效读数和授权更正依据。 */
export interface QualityChange {
  reason: string; operator: string; changedAt: string; previous: string; revised: string;
}
export interface QualityRound {
  id: string; roundNo: number; reportNo: string; finishedAt: string; conclusion: string;
  recorder: string; recordedAt: string; submissionId: string; changes: QualityChange[];
  values: {metricId: string; rev: number; value: string}[];
}
export interface QualityRequest {
  id: string; seq: number; sentAt: string; senderName: string; recorder: string;
  recordedAt: string; rounds: QualityRound[]; changes: QualityChange[];
}
export interface QualityPoint {
  id: string; code: string; name: string; formName: string;
  metrics: Pick<ExecutionMetric, "id" | "name" | "valueType" | "unit">[];
  requests: QualityRequest[];
}
export interface QualityGroup {
  id: string; nodeKey: string; state: "OPEN" | "CLOSED"; version: number;
  writer: boolean; corrector: boolean; points: QualityPoint[];
}
/** 交接办理权和下一节点均由服务端根据建批版本返回。 */
export interface Delivery {
  key: string | null; name: string; action: "SEND" | "RECEIVE" | "ADVANCE";
  ready: boolean; allowed: boolean; version: number; workshop: string;
  handoff?: {
    sentAt: string; senderName: string; sentBy: string;
    receivedAt?: string; receiverName?: string; receivedBy?: string;
  };
}
export interface RecordBook {
  batchVersion: number; items: ExecutionStep[]; quality: QualityGroup[]; delivery: Delivery;
}

/** 工序可在一分钟内多次测量，预警与对比明细按实测时间显示到秒。 */
const readingTime = new Intl.DateTimeFormat("zh-CN", {
  timeZone: "Asia/Shanghai", year: "numeric", month: "2-digit", day: "2-digit",
  hour: "2-digit", minute: "2-digit", second: "2-digit", hour12: false,
});
export function productionTime(iso: string) {
  return readingTime.format(new Date(iso));
}

// 与平台记录时间统一使用上海时间。浏览器所在时区不影响录入值。
export function productionLocal(iso?: string) {
  return new Date((iso ? Date.parse(iso) : Date.now()) + 8 * 3600000).toISOString().slice(0, 19);
}
export const productionUtc = (value: string) => new Date(value + "+08:00").toISOString();
