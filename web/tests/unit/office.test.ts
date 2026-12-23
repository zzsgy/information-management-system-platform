import { describe, expect, it } from "vitest";
import {
  officeNavigation,
  officeTabs,
  officeTime,
} from "../../src/platform/office";

/** 模拟平台权限清单，导航和直达路由使用相同过滤结果。 */
function menu(actions: string[], administrator = false) {
  return officeNavigation(
    officeTabs((action) => actions.includes(action), administrator).filter(
      (tab) => tab.visible,
    ),
  );
}
describe("行政与党建的分项导航", () => {
  it("没有新权限时保留员工会议原入口，不出现空党建组", () => {
    const groups = menu([]);
    expect(groups.map((group) => group.code)).toEqual(["administration"]);
    expect(groups[0]?.entry).toEqual("meetings");
    expect(groups[0]?.items).toHaveLength(1);
  });
  it("具名 IT 可以预约会议，通用 IT 只显示配置，两者均不额外获得党建权限", () => {
    expect(menu([], true).flatMap(group => group.items.map(item => item.code))).toEqual(["meetings", "meeting-config"]);
    expect(officeTabs(() => false, true, true).filter(tab => tab.visible).map(tab => tab.code)).toEqual(["meeting-config"]);
  });
  it("党建仅有原简报权限时，一级导航直达党务公开", () => {
    const party = menu(["PLATFORM.PARTY_BRIEF_USE"])[1];
    expect(party?.entry).toBe("party-briefs");
    expect(party?.items.map((item) => item.name)).toEqual(["党务公开"]);
  });
  it("管理权与使用权均能进入本项，不赋予相邻业务权限", () => {
    const groups = menu([
      "PLATFORM.VEHICLE_MANAGE",
      "PLATFORM.PARTY_EVENT_USE",
      "PLATFORM.PARTY_DEVELOPMENT_MANAGE",
    ]);
    expect(groups.map((group) => group.items.map((item) => item.code))).toEqual(
      [
        ["meetings", "vehicles"],
        ["party-events", "party-development"],
      ],
    );
  });
  it("支部五项按业务顺序独立展示", () => {
    const group = menu(
      [
        "PARTY_BRANCH",
        "PARTY_EVENT",
        "PARTY_BRIEF",
        "PARTY_MEMBER",
        "PARTY_DEVELOPMENT",
      ].map((code) => "PLATFORM." + code + "_USE"),
    )[1];
    expect(group?.items.map((item) => item.name)).toEqual([
      "支部概况",
      "组织生活",
      "党务公开",
      "支部党员",
      "党员发展",
    ]);
  });
  it("费用统计独立授权，不附带车辆调度权限", () => {
    for (const level of ["USE", "MANAGE"]) {
      expect(
        menu(["PLATFORM.EXPENSE_" + level])[0]?.items.map((t) => t.code),
      ).toEqual(["meetings", "expenses"]);
    }
  });
  it("业务时段不跟随浏览器系统时区漂移", () => {
    expect(officeTime("2026-12-16T10:10")).toBe("2026-12-16T10:10:00+08:00");
  });
});
