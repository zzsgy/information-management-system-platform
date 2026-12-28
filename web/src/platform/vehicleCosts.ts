/** 司机收车时每行记录一个项目，输入中的小数点与末尾零原样保留。 */
export interface TripCharge {
  /** 支出类型沿用行政费用的车辆分类。 */
  item: string;
  /** 人民币元，最多两位小数。 */
  amount: string;
  /** 具体用途或票据说明。 */
  note: string;
  /** 仅主管单独登记保养时可附加里程和下次保养日期。 */
  odometer?: string;
  nextService?: string;
}

/** 逐笔换算成整数分后再汇总；未填或超精度的行不能计入已确认总额。 */
export function chargeTotal(rows: Pick<TripCharge, "amount">[]): number | null {
  let cents = 0; // 50 行费用上限内可用安全整数累加
  for (const { amount } of rows) {
    const value = String(amount);
    if (!/^\d{1,10}(\.\d{1,2})?$/.test(value)) return null;
    const [yuan, fraction = ""] = value.split(".");
    cents += Number(yuan) * 100 + Number(fraction.padEnd(2, "0"));
  }
  return cents / 100;
}
