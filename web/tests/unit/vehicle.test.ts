import { describe, expect, it } from "vitest";
import { chargeTotal } from "../../src/platform/vehicleCosts";
import {
  actions,
  stages,
  withVisibleRoutes,
  type Trip,
  type CarChoice,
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
  it("同车多单只显示对应状态的可见行程，待出行先展示最近一次", () => {
    const car: CarChoice = {
      plate: "验收01",
      model: "轿车",
      seats: 5,
      status: "BOOKED",
    };
    const now = Date.parse("2026-12-28T08:00:00+08:00");
    const upcoming = {
      plate: car.plate,
      state: "DISPATCHED",
      applicant: "申请人",
      destination: "新区",
      startsAt: "2026-12-29T08:00:00+08:00",
      endsAt: "2026-12-29T10:00:00+08:00",
    } as Trip;
    const later = {
      ...upcoming,
      rider: "后一单",
      startsAt: "2026-12-30T09:00:00+08:00",
    };
    const late = {
      ...upcoming,
      startsAt: "2026-12-28T07:00:00+08:00",
      rider: "待出发",
    };
    const trips = [later, late, upcoming];
    expect(withVisibleRoutes([car], trips, now)[0].rider).toBe("申请人");
    expect(
      withVisibleRoutes([{ ...car, status: "BUSY" }], trips, now)[0].rider,
    ).toBe("待出发");
    expect(
      withVisibleRoutes([{ ...car, status: "OUT" }], trips, now)[0],
    ).not.toHaveProperty("rider");
    expect(withVisibleRoutes([car], [], now)).toEqual([car]);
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
