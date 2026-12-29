import { describe, expect, it } from "vitest";
import { platformNavigation } from "../../src/platform/platformNavigation";

function menu(route: string, actions: string[], it = false, shared = false, archiveSuper = false) {
  return platformNavigation(route, action => actions.includes(action), it, shared, archiveSuper);
}

describe("工作台与管理入口按实际职责分区", () => {
  it("社区审核、建议办理和配置只开放各自入口，直接访问配置同样受限", () => {
    const config = "community-admin?view=settings";
    for (const [action, label] of [["REVIEW","内容审核"],["SUGGESTIONS","建议办理"]] as const) {
      const permission = ["PLATFORM.COMMUNITY_" + action];
      expect(menu("community-admin", permission).groups[0]?.items.map(item => item.name)).toEqual(["社区动态",label]);
      expect(menu(config, permission).page).toBe("home");
    }
    expect(menu(config, ["PLATFORM.COMMUNITY_CONFIG"]).active).toBe(config);
    expect(menu("community-admin", ["PLATFORM.COMMUNITY_CONFIG"]).page).toBe("home");
  });
  it("批次人员不能维护设备，设备人员不能建批，两项均需生产查看", () => {
    const route = "production/admin?view=equipment";
    const equipment = ["PLATFORM.PRODUCTION_VIEW", "PLATFORM.PRODUCTION_EQUIPMENT"];
    const batches = ["PLATFORM.PRODUCTION_VIEW", "PLATFORM.PRODUCTION_BATCH"];
    expect(menu(route, equipment).active).toBe(route);
    const create = ["PLATFORM.PRODUCTION_VIEW", "PLATFORM.PRODUCTION_CREATE"];
    expect(menu("production/admin", create).active).toBe("production/admin");
    expect(menu(route, create).page).toBe("home");
    expect(menu("production/admin?view=products", create).page).toBe("home");
    expect(menu("production/admin", equipment).page).toBe("home");
    expect(menu(route, batches).page).toBe("home");
    expect(menu("production/admin", batches).active).toBe("production/admin");
    expect(menu(route, ["PLATFORM.PRODUCTION_EQUIPMENT"]).page).toBe("home");
  });
  it("普通员工和文库审核员不能通过旧入口进入设置或运维", () => {
    for (const actions of [[], ["PLATFORM.LIBRARY_MANAGE"]]) {
      for (const route of ["management", "system-settings", "operations-console", "roles?view=assign", "community-admin"]) {
        expect(menu(route, actions).page).toBe("home");
      }
    }
    expect(menu("library-admin", ["PLATFORM.LIBRARY_MANAGE"]).module).toBe("technical-library");
  });
  it("档案经办和设备配置可以分别授予，旧地址按原有优先级打开", () => {
    const catalog = ["ARCHIVE.CATALOG_MANAGE"];
    const device = ["PLATFORM.SCAN_DEVICES_MANAGE"];
    expect(menu("scanning", catalog).active).toBe("scanning?tab=batches");
    expect(menu("scanning", device).module).toBe("management");
    expect(menu("scanning?tab=devices", catalog).page).toBe("home");
    expect(menu("scanning?tab=batches", device).page).toBe("home");
    expect(menu("scanning?tab=devices", [...catalog, ...device]).module).toBe("management");
    expect(menu("imports?type=EMPLOYEE", catalog).page).toBe("home");
    expect(menu("imports", [...catalog, "PLATFORM.USERS_MANAGE"]).module).toBe("archive");
  });
  it("公告、反馈办理不附带网站管理，业务直达保留其它参数", () => {
    const feedback = ["PLATFORM.FEEDBACK_MANAGE"];
    expect(menu("portal-admin?tab=sites", feedback).page).toBe("home");
    expect(menu("portal-admin?id=1&tab=feedback", feedback).module).toBe("portal");
    expect(menu("portal-admin", feedback).settings).toEqual([]);
    expect(menu("portal-admin", ["PLATFORM.SITES_MANAGE"]).module).toBe("management");
  });
  it("改派与通知队列需要匹配当前管理身份", () => {
    const config = ["ARCHIVE.CONFIG_MANAGE"];
    expect(menu("operations", config).page).toBe("home");
    expect(menu("operations", config, false, false, true).module).toBe("archive");
    expect(menu("operations", config, true, false, true).page).toBe("home");
    expect(menu("operations", ["PLATFORM.OPERATIONS_MANAGE"], true).module).toBe("maintenance");
    expect(menu("personnel?tab=handover", config).page).toBe("home");
    expect(menu("personnel", config, false, false, true).module).toBe("archive");
  });
  it("单独转岗职责不能打开离职办理", () => {
    const actions = ["PLATFORM.PERSONNEL_TRANSFER"];
    expect(menu("personnel?tab=transfer&userId=1", actions).module).toBe("personnel");
    expect(menu("personnel?tab=departure", actions).page).toBe("home");
    expect(menu("employee-departure", actions).page).toBe("home");
    expect(menu("employee-departure", ["PLATFORM.USERS_MANAGE"], true).module).toBe("management");
  });
  it("具名 IT 与通用 IT 的预约、配置和具体会议链接分流", () => {
    expect(menu("meetings", [], true).page).toBe("meetings");
    expect(menu("meeting-config", [], true).page).toBe("meeting-config");
    expect(menu("meetings", [], true, true).page).toBe("meeting-config");
    expect(menu("meetings?id=1", [], true, true).page).toBe("meetings");
    expect(menu("meeting-config", []).page).toBe("home");
  });
  it("历史批次只向具备查看与导入权的账号开放", () => {
    const view = "PLATFORM.PRODUCTION_VIEW", upload = "PLATFORM.PRODUCTION_IMPORT";
    expect(menu("production?follow=123", [view, "PLATFORM.PRODUCTION_HANDLE"]).page).toBe("production");
    expect(menu("production/history", [view, "PLATFORM.PRODUCTION_SUBMIT"]).page).toBe("home");
    expect(menu("production/history", [upload]).page).toBe("home");
    expect(menu("production/history", [view, upload]).page).toBe("production/history");
  });
  it("生产中心只有一个大屏入口，旧领导收藏按权限进入同一大屏", () => {
    const view = ["PLATFORM.PRODUCTION_VIEW"];
    expect(menu("production/leader", [...view, "PLATFORM.PRODUCTION_SUBMIT"]).page).toBe("home");
    const leader = menu("production/leader", [...view, "PLATFORM.PRODUCTION_LEADER_VIEW", "PLATFORM.PRODUCTION_IMPORT"]);
    expect(leader.page).toBe("production/dashboard");
    expect(leader.active).toBe("production/dashboard");
    const links = leader.groups.flatMap(group => group.items);
    expect(links.filter(item => item.name.includes("大屏")).map(item => item.name)).toEqual(["生产经营大屏"]);
    expect(links.find(item => item.code === "production/history")?.name).toBe("历史导入与补录");
    expect(menu("production/leader", ["PLATFORM.PRODUCTION_LEADER_VIEW"]).page).toBe("home");
  });
  it("平台 IT 通过只读入口查看批次、产品、设备和大屏，旧链接仍可用", () => {
    const actions = ["PLATFORM.PRODUCTION_VIEW", "PLATFORM.PRODUCTION_LEADER_VIEW"];
    for (const shared of [false, true]) {
      const open = (path: string) => menu(path, actions, true, shared);
      expect(open("production").groups.flatMap(g => g.items.map(i => i.name))).toEqual(
        ["批次查询", "产品目录", "生产经营大屏", "设备台账"],
      );
      expect(open("production/admin").page).toBe("production");
      expect(open("production/admin?view=products").active).toBe("production?view=products");
      expect(open("production/admin?view=equipment").active).toBe("production/admin?view=equipment");
      expect(open("production/leader").page).toBe("production/dashboard");
      expect(open("production/history").page).toBe("home");
    }
  });
  it("仅有生产查看权进入大屏，保留旧链接和产品登记入口", () => {
    const view = ["PLATFORM.PRODUCTION_VIEW"];
    const correct = [...view,"PLATFORM.PRODUCTION_CORRECT"];
    expect(menu("production", correct).page).toBe("production");
    expect(menu("production/admin", correct).page).toBe("home");
    expect(menu("production-monitor", view).page).toBe("production/dashboard");
    expect(menu("production/admin", view).page).toBe("home");
    expect(menu("production?view=products", [...view,"PLATFORM.PRODUCTION_REGISTER"]).active).toBe("production?view=products");
  });
  it("有生产查看权可从我的工艺进入，登记和管理岗位沿用各自的产品入口", () => {
    const route = "production?view=products";
    const view = "PLATFORM.PRODUCTION_VIEW";
    expect(menu(route, []).page).toBe("home");
    for (const [actions, title, active] of [
      [[view], "我的工艺", route],
      [[view, "PLATFORM.PRODUCTION_SUBMIT"], "我的工艺", route],
      [[view, "PLATFORM.PRODUCTION_REGISTER"], "产品登记", route],
      [[view, "PLATFORM.PRODUCTION_BATCH"], "产品目录", "production/admin?view=products"],
    ] as const) {
      const selected = menu(route, [...actions]);
      const entries = selected.groups.flatMap(g => g.items).filter(i => i.code.endsWith("?view=products"));
      expect(selected.active).toBe(active);
      expect(entries.map(i => i.name)).toEqual([title]);
    }
  });
});
