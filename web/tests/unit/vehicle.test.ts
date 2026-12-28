import { describe, expect, it } from "vitest";
import { chargeTotal } from "../../src/platform/vehicleCosts";
import {
  actions,
  stages,
  dutyNames,
  statuses,
} from "../../src/platform/vehicleFlow";

/** 覆盖费用输入中的金额精度和不同节点的页面入口。 */
describe("用车办理", () => {
  it("费用逐行按分合计，容许同一项目多次发生", () => {
    expect(chargeTotal([])).toBe(0);
    expect(
      chargeTotal([
        { amount: "0.10" },
        { amount: "0.20" },
        { amount: "125.6" },
      ]),
    ).toBe(125.9);
    for (const amount of ["", "-1", "0.001", "5e2", "10000000000"])
      expect(chargeTotal([{ amount }])).toBeNull();
  });
  it("岗位仅保留经理、主管和司机，出发与回厂超时状态分别提示", () => {
    expect(Object.keys(dutyNames)).toEqual(["ADMIN", "SUPERVISOR", "DRIVER"]);
    expect(statuses.LATE_START).toBe("超时未出车");
    expect(statuses.OVERDUE).toBe("逾期未归");
  });
  it("司机登记与主管确认分开，已结束单据没有办理入口", () => {
    expect(actions.RETURN).toBe("return");
    expect(actions.CHECK).toBe("check");
    expect(Object.keys(stages).filter((key) => !(key in actions))).toEqual([
      "RETURNED",
      "REJECTED",
      "CANCELLED",
    ]);
  });
});
