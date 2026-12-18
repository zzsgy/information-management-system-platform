import { api } from "./api";

/** 每个子项共用同一套名称、路由及授权标识。管理权包含本项使用权。 */
export const officeSections = [
  {
    code: "vehicles",
    name: "车辆管理",
    permission: "VEHICLE",
    parent: "administration",
  },
  {
    code: "party-events",
    name: "三会一课",
    permission: "PARTY_EVENT",
    parent: "party",
  },
  {
    code: "party-development",
    name: "党员发展",
    permission: "PARTY_DEVELOPMENT",
    parent: "party",
  },
  {
    code: "party-briefs",
    name: "党建简报",
    permission: "PARTY_BRIEF",
    parent: "party",
  },
] as const;
/** 只识别独立任职，避免把其他平台权限归入本组。 */
export const officeRoles = new Set(
  officeSections.flatMap(({ permission }) => [
    permission + "_USE",
    permission + "_MANAGE",
  ]),
);

/** 只根据已登录账号的明示动作生成当前可见子项，会议沿用原有身份分流。 */
export function officeTabs(
  can: (action: string) => boolean,
  administrator: boolean,
) {
  return [
    { code: "meetings", name: "会议预约", visible: !administrator },
    { code: "meeting-config", name: "会议配置", visible: administrator },
    ...officeSections.map(({ code, name, permission }) => ({
      code,
      name,
      visible:
        can("PLATFORM." + permission + "_USE") ||
        can("PLATFORM." + permission + "_MANAGE"),
    })),
  ];
}
/** 根据已经过权限过滤的路由生成非空分组，组入口始终为第一个可用子项。 */
export function officeNavigation(tabs: { code: string; name: string }[]) {
  return [
    { code: "administration", name: "行政管理" },
    { code: "party", name: "党建工作" },
  ].flatMap((group) => {
    const items = tabs.filter(
      (tab) =>
        (group.code === "administration" &&
          ["meetings", "meeting-config"].includes(tab.code)) ||
        officeSections.some(
          (section) =>
            section.parent === group.code && section.code === tab.code,
        ),
    );
    return items[0] ? [{ ...group, items, entry: items[0].code }] : [];
  });
}

/** 分页台账对编辑页仅开放重载和重置方法。 */
export interface OfficeListRef {
  refresh(): Promise<void>;
  reset(): void;
}
/** 业务时间按北京时间填写，到服务端传完整时区。 */
export function officeTime(value: string) {
  return value + ":00+08:00";
}
/** 同一编辑会话沿用同一资源编号，重复点击不新建第二份记录。 */
export function saveOffice(path: string, body: object) {
  return api(path, { method: "PUT", body: JSON.stringify(body) });
}
