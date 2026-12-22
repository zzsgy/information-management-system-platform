/** 行政支出和车辆台账共用金额格式、业务时间及分类，不在前端累加浮点数。 */
export const categories = [
  "车辆费用",
  "接待费用",
  "酒店",
  "租房",
  "水电",
  "广告",
  "礼品",
  "福利",
  "其他",
];
export const vehicleItems = [
  "加油",
  "充电",
  "过路费",
  "停车费",
  "保养",
  "维修",
  "保险",
  "其他车费",
];
export interface Expense {
  id: string;
  version: number;
  category: string;
  item: string;
  amount: number;
  occurredOn: string;
  department: string;
  note: string;
  plate?: string;
  tripId?: string;
  editor: string;
  odometer?: number;
  nextService?: string;
}
export function money(value: number) {
  return value.toLocaleString("zh-CN", { style: "currency", currency: "CNY" });
}
/** 北京时间用于日期和出车表单的默认值。 */
export function localMinute() {
  return new Date(Date.now() + 8 * 3600000).toISOString().slice(0, 16);
}
