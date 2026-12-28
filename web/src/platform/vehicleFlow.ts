/** 车辆模块内四项职责，与后台的使用、管理任职相互独立。 */
export const dutyNames = {
  ADMIN: "行政经理",
  SUPERVISOR: "车辆主管",
  DISPATCHER: "派车人",
  DRIVER: "司机",
};
export type Duty = keyof typeof dutyNames;
/** 候选仅含员工公开身份；失效任职可从配置中移除。 */
export interface Person {
  id: string;
  name: string;
  employeeNo: string;
  department?: string;
}
export interface Assignment extends Person {
  duty: Duty;
  active: boolean;
}
export interface Team {
  version: number;
  duties: Duty[];
  people?: Assignment[];
}
/** 状态与动作分开，必须以后端按登录人给出的当前办理资格为准。 */
export const stages = {
  DEPT: "待部门审批",
  ADMIN: "待行政审批",
  DISPATCH: "待派车",
  ASSIGN: "待关联司机",
  METER: "待录入初始里程",
  DEPART: "待出车",
  RETURN: "已出车",
  CHECK: "待主管收车",
  RETURNED: "已收车",
  REJECTED: "已驳回",
  CANCELLED: "已取消",
};
export const titles = {
  apply: "申请用车",
  direct: "直接派车",
  approve: "审批通过",
  reject: "驳回申请",
  cancel: "取消申请",
  dispatch: "安排派车",
  assign: "关联司机",
  meter: "登记初始里程",
  depart: "登记出车",
  return: "登记回厂",
  check: "确认收车",
  void: "撤销派车",
};
export type Action = keyof typeof titles;
/** 当前节点对应主操作，已结束的单据无办理入口。 */
export const actions: Partial<Record<keyof typeof stages, Action>> = {
  DEPT: "approve",
  ADMIN: "approve",
  DISPATCH: "dispatch",
  ASSIGN: "assign",
  METER: "meter",
  DEPART: "depart",
  RETURN: "return",
  CHECK: "check",
};
/** 车辆状态由服务端按实时车况和行程阶段推导。 */
export const carStates = {
  ACTIVE: "可调度",
  SERVICE: "维保中",
  INACTIVE: "已停用",
};
export const statuses = {
  ...carStates,
  OVERDUE: "逾期未归",
  OUT: "已出车",
  BUSY: "超时未出车",
  BOOKED: "派出待出行",
  REVIEW: "待核对收车",
};
export interface CarChoice {
  plate: string;
  model: string;
  seats: number;
  status: keyof typeof statuses;
  /** 仅对有权查阅本次用车单的人员展示。 */
  rider?: string;
  destination?: string;
  endsAt?: string;
  /** 选车时的冲突原因、上次读数或首次登记值。 */
  reason?: string;
  previousKm?: number;
}
/** 用车单的申请、调度与实际行驶数据；金额用元，里程用公里。 */
export interface Trip {
  id: string;
  version: number;
  applicant: string;
  rider: string;
  department: string;
  mine: boolean;
  destination: string;
  purpose: string;
  passengers: number;
  startsAt: string;
  endsAt: string;
  state: string;
  stage: keyof typeof stages;
  direct: boolean;
  handler: boolean;
  overdue: boolean;
  plate?: string;
  driver?: string;
  dispatchNote?: string;
  reason?: string;
  departedAt?: string;
  outKm?: number;
  previousKm?: number;
  carCheck?: string;
  cleanCheck?: string;
  checkNote?: string;
  arrivedAt?: string;
  returnedAt?: string;
  checkedAt?: string;
  inKm?: number;
  distance?: number;
  parking?: string;
  returnCheck?: string;
  differences?: string[];
  differenceNote?: string;
  /** 费用按行返回，偏差选择绑定流水编号，重复项目不合并。 */
  costs?: { id: string; item: string; amount: number; note: string }[];
  events: { action: Action; name: string; createdAt: string }[];
}
/** 状态取自车队查询。同车多次预约时优先显示实际行驶或待核对的一单，其余按计划时间先后匹配。
 * 看不到当前行程时不拿其他预约替代，车辆状态不依赖客户端推算。 */
export function withVisibleRoutes(
  cars: CarChoice[],
  trips: Trip[],
  now = Date.now(),
): CarChoice[] {
  const active = new Map<string, Trip>();
  for (const trip of trips) {
    if (!trip.plate || trip.state !== "DISPATCHED") continue;
    const kind = trip.arrivedAt
      ? "REVIEW"
      : trip.departedAt
        ? trip.overdue
          ? "OVERDUE"
          : "OUT"
        : Date.parse(trip.startsAt) <= now
          ? "BUSY"
          : "BOOKED";
    const key = trip.plate + ":" + kind;
    const earlier = active.get(key);
    if (!earlier || Date.parse(earlier.startsAt) > Date.parse(trip.startsAt))
      active.set(key, trip);
  }
  return cars.map((car) => {
    const row = active.get(car.plate + ":" + car.status);
    return row
      ? {
          ...car,
          rider: row.rider || row.applicant,
          destination: row.destination,
          endsAt: row.endsAt,
        }
      : car;
  });
}
/** 车库核对字段及缺少费用项的兜底选项。 */
export const reviewFields: Record<string, string> = {
  parking: "停放位置",
  vehicle: "回厂车况",
  time: "出车及收车时间",
  meter: "里程读数",
  fees: "费用漏报",
};
/** 已标记的偏差用可读项目展示，费用行保留项目名称和金额。 */
export function issueLabel(row: Trip, key: string) {
  const cost = row.costs?.find((c) => c.id === key);
  return cost
    ? cost.item + " " + cost.amount + " 元"
    : reviewFields[key] || "费用明细";
}
