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
    code: "expenses",
    name: "费用统计",
    permission: "EXPENSE",
    parent: "administration",
  },
  {
    code: "party-branch",
    name: "支部概况",
    permission: "PARTY_BRANCH",
    parent: "party",
  },
  {
    code: "party-events",
    name: "组织生活",
    permission: "PARTY_EVENT",
    parent: "party",
  },
  {
    code: "party-briefs",
    name: "党务公开",
    permission: "PARTY_BRIEF",
    parent: "party",
  },
  {
    code: "party-members",
    name: "支部党员",
    permission: "PARTY_MEMBER",
    parent: "party",
  },
  {
    code: "party-development",
    name: "党员发展",
    permission: "PARTY_DEVELOPMENT",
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

/** 只根据已登录账号的明示动作生成当前可见子项，具名管理员保留员工会议入口。 */
export function officeTabs(
  can: (action: string) => boolean,
  administrator: boolean,
  sharedAccount = false,
) {
  return [
    { code: "meetings", name: "会议预约", visible: !sharedAccount },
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

/** 只在提交期间把本地文件转成接口要求的 Base64，客户端和服务端分别校验体积。 */
export async function partyFile(file: File, limit: number): Promise<string> {
  if (!file.size || file.size > limit * 1024 * 1024)
    throw new Error("请选择不超过 " + limit + " MB 的有效文件。");
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result).split(",")[1]!);
    reader.onerror = () => reject(new Error("文件读取失败，请重新选择。"));
    reader.readAsDataURL(file);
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
