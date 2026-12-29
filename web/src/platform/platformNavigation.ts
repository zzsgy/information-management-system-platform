import { officeNavigation, officeTabs } from "./office";

/** 菜单项的 code 是可直接收藏的完整路由，包含职责分区所需的查询参数。 */
interface Link {
  /** 页面与视图。 */ code: string;
  /** 菜单名称。 */ name: string;
}
export interface NavigationGroup {
  /** 空标题表示同一业务下的平级菜单。 */ name: string;
  /** 仅包含已授权入口。 */ items: Link[];
}
interface Application extends Link {
  /** 工作台图标。 */ icon: string;
  /** 首个可访问的页面。 */ entry: string;
  /** 当前业务的办理与配置入口。 */ groups: NavigationGroup[];
}

/** 先按动作建立可用入口，再用同一份清单匹配直达链接。服务端仍校验任职和对象范围。 */
export function platformNavigation(
  route: string, can: (action: string) => boolean, it: boolean, shared: boolean, archiveSuper: boolean,
) {
  const users = can("PLATFORM.USERS_MANAGE");
  const departments = can("PLATFORM.DEPARTMENTS_MANAGE");
  const grant = it && can("PLATFORM.ROLES_MANAGE");
  const catalog = can("ARCHIVE.CATALOG_MANAGE");
  const handover = archiveSuper && can("ARCHIVE.CONFIG_MANAGE");
  const operations = can("PLATFORM.OPERATIONS_MANAGE");
  const security = can("PLATFORM.SECURITY_MANAGE");
  const delivery = it ? operations : handover;
  const announcements = can("PLATFORM.ANNOUNCEMENTS_MANAGE");
  const feedback = can("PLATFORM.FEEDBACK_MANAGE");
  const production = can("PLATFORM.PRODUCTION_VIEW");
  const manageProduction = production && can("PLATFORM.PRODUCTION_BATCH");
  const createProduction = production && can("PLATFORM.PRODUCTION_CREATE");
  const equipment = production && (it || can("PLATFORM.PRODUCTION_EQUIPMENT"));
  const review = can("PLATFORM.COMMUNITY_REVIEW");
  const suggestions = can("PLATFORM.COMMUNITY_SUGGESTIONS");
  const submit = production && can("PLATFORM.PRODUCTION_SUBMIT");
  const jobs = submit || (production && (it || can("PLATFORM.PRODUCTION_CORRECT")));
  const register = production && (it || can("PLATFORM.PRODUCTION_REGISTER") || manageProduction);
  const link = (code: string, name: string, visible = true) => visible ? [{ code, name }] : [];
  const group = (name: string, ...lists: Link[][]) => {
    const items = lists.flat();
    return items.length ? [{ name, items }] : [];
  };
  const settings = [
    ...group("组织与账号",
      link("people", "员工账号", users),
      link("people?tab=departments", "组织部门", users && departments),
      link("settings", "组织审批职责", it && departments),
      link("personnel", "员工异动", users),
      link("imports?type=EMPLOYEE", "员工导入", users),
      link("imports?type=DEPARTMENT", "部门导入", departments)),
    ...group("权限管理",
      link("roles?view=assign", "人员授权", grant),
      link("roles", "角色权限模板", grant),
      link("roles?view=effective", "有效权限查询", grant),
      link("diagnosis", "公盘权限诊断", grant && can("DRIVE.ROLES_MANAGE") && can("DRIVE.ACCESS")),
      link("grant-history", "授权变更记录", grant)),
    ...group("业务交接", link("duty-coverage", "职责与交接", grant && users && departments)),
    ...group("平台配置",
      link("portal-admin?tab=sites", "网站管理", can("PLATFORM.SITES_MANAGE")),
      link("scanning?tab=devices", "扫描设备", can("PLATFORM.SCAN_DEVICES_MANAGE"))),
  ];
  if (settings.length) settings.unshift(...group("概览", link("system-settings", "设置概览")));
  const maintenance = [
    ...group("系统运行",
      link("operations-console", "运行监控", operations),
      link("operations-console?view=services", "部署与服务", it && operations),
      link("operations-console?view=backup", "备份与恢复", operations)),
    ...group("安全与审计",
      link("security", "安全告警", security),
      link("security?view=retention", "日志保留", security),
      link("audit", "审计查询", it),
      link("audit?view=storage", "日志存储与归档", security)),
    ...group("消息投递",
      link("message-service", "账号消息", users),
      link("operations", "档案通知", it && delivery)),
  ];

  const applications: Application[] = [];
  function application(code: string, name: string, icon: string, groups: NavigationGroup[]) {
    const entry = groups[0]?.items[0]?.code;
    if (entry) applications.push({ code, name, icon, entry, groups });
  }
  if (can("DRIVE.ACCESS")) application("drive", "企业公盘", "file", group("", link("drive", "企业公盘")));
  application("archive", "档案管理", "archive", [
    ...group("档案业务",
      link("archive", catalog ? "档案台账" : "档案查询"),
      link("archive?view=browse", "档案查询", catalog && can("ARCHIVE.ACCESS")),
      link("workflow", "流程中心", can("ARCHIVE.ACCESS") || departments),
      link("catalog", "目录与保管", catalog),
      link("imports?type=ARCHIVE", "档案导入", catalog),
      link("scanning?tab=batches", "扫描作业", catalog),
      link("evidence", "凭据补录", can("PLATFORM.EVIDENCE_RECORD"))),
    ...group("档案管理",
      link("personnel?tab=handover", "档案交接", handover),
      link("draft-handover", "遗留草稿接管", handover),
      link("settings?tab=fileTypes", "档案文件类型", it),
      link("operations", "档案通知", !it && delivery)),
  ]);
  application("production", "生产中心", "chart", [
    ...group("生产业务",
      link("production", it ? "批次查询" : submit ? "岗位办理" : "记录更正", jobs),
      link(manageProduction ? "production/admin?view=products" : "production?view=products", can("PLATFORM.PRODUCTION_REGISTER") ? "产品登记" : "产品目录", register),
      link("production/admin", manageProduction ? "批次管理" : "生产建批", manageProduction || createProduction),
      link("production/history", "历史导入与补录", production && can("PLATFORM.PRODUCTION_IMPORT")),
      link("production/dashboard", "生产经营大屏", production),
      link("production?view=products", "我的工艺", production && !register)),
    ...group(it ? "生产资料" : "生产配置", link("production/admin?view=equipment", it ? "设备台账" : "设备配置", equipment)),
  ]);
  for (const item of officeNavigation(officeTabs(can, it, shared).filter(tab => tab.visible))) {
    application(item.code, item.name, item.code === "party" ? "flag" : "briefcase", group("", item.items));
  }
  application("community", "百林社区", "message", group("",
    link("community", "社区动态"),
    link("community-admin", review && suggestions ? "内容审核与建议" : review ? "内容审核" : "建议办理", review || suggestions),
    link("community-admin?view=settings", "社区配置", can("PLATFORM.COMMUNITY_CONFIG"))));
  application("technical-library", "技术文库", "file", group("",
    link("technical-library", "阅读与写作"),
    link("library-admin", "技术文库管理", can("PLATFORM.LIBRARY_MANAGE"))));
  application("approvals", "审批中心", "check", group("",
    link("approvals", "审批办理"),
    link("approval-handover", "在途审批改派", can("PLATFORM.APPROVAL_REASSIGN")),
    link("approval-admin", "审批流程管理", can("PLATFORM.APPROVAL_MANAGE_OWN") || can("PLATFORM.APPROVAL_MANAGE_ALL"))));
  application("portal", "公告与反馈", "bell", group("",
    link("portal-admin?tab=announcements", "公告管理", announcements),
    link("portal-admin?tab=feedback", "反馈办理", feedback)));
  if (!users && can("PLATFORM.PERSONNEL_TRANSFER"))
    application("personnel", "员工异动", "briefcase", group("", link("personnel", "转岗办理")));

  const personal = ["home", "announcements", "todos", "inbox", "feedback"];
  const [path, query] = route.split("?");
  const params = new URLSearchParams(query);
  // 兼容历史收藏；带有具体资源编号的链接仍交给原业务组件解析。
  let target = path || "home";
  if (path === "management") target = "system-settings";
  if (path === "employee-departure") target = it && users ? "personnel" : "home";
  if (path === "personnel" && params.get("tab") === "departure" && !(it && users)) target = "home";
  if (path === "physical" && can("ARCHIVE.ACCESS") &&
    (can("ARCHIVE.PHYSICAL_BORROW") || can("ARCHIVE.PHYSICAL_MANAGE"))) target = "workflow";
  if (path === "search") {
    if (can("DRIVE.ACCESS") && can("ARCHIVE.ACCESS")) personal.push("search");
    else target = can("DRIVE.ACCESS") ? "drive" : can("ARCHIVE.ACCESS") ? "archive" : "home";
  }
  if (path === "meetings" && shared && it) {
    if (params.get("id") || params.get("item")) personal.push("meetings");
    else target = "meeting-config";
  }
  if (path === "production-monitor") target = "production";
  // 保留领导原有收藏，侧栏和高亮统一落到生产经营大屏。
  if (path === "production/leader" && can("PLATFORM.PRODUCTION_LEADER_VIEW")) target = "production/dashboard";
  if (target === "production" && production && params.get("follow")) personal.push("production");
  else if (target === "production" && !jobs && params.get("view") !== "products") target = "production/dashboard";
  if (target === "production" && manageProduction && params.get("view") === "products") target = "production/admin";
  if (target === "production/admin" && params.get("view") === "jobs" && jobs) target = "production";
  // 平台 IT 的旧批次管理、产品登记收藏改为只读查询。
  if (target === "production/admin" && it && production && params.get("view") !== "equipment") target = "production";
  // 两个配置页与办理页使用同一路径，不能将无配置权限的直达地址回退为办理页。
  if (target === "production/admin" && params.get("view") === "products" && !manageProduction) target = "home";
  if (target === "production/admin" && params.get("view") === "equipment" && !equipment) target = "home";
  if (target === "community-admin" && params.get("view") === "settings" && !can("PLATFORM.COMMUNITY_CONFIG")) target = "home";

  const entries = [
    { code: "management", groups: settings }, { code: "maintenance", groups: maintenance }, ...applications,
  ].flatMap(owner => owner.groups.flatMap(g => g.items.map(item => ({ owner, code: item.code }))));
  const variants = entries.filter(item => item.code.split("?")[0] === target);
  let selected = variants.find(item => {
    const parts = item.code.split("?")[1]?.split("=");
    return parts && params.get(parts[0]!) === parts[1];
  });
  if (!selected) {
    // 原先的多用途页面未指定分区时，沿用其默认打开顺序。
    const defaults: Record<string, string[]> = {
      imports: ["type=ARCHIVE", "type=EMPLOYEE", "type=DEPARTMENT"],
      scanning: ["tab=batches", "tab=devices"],
      "portal-admin": ["tab=announcements", "tab=sites", "tab=feedback"],
    };
    const choices = defaults[target];
    if (Array.isArray(choices) && !params.has(choices[0]!.split("=")[0]!))
      selected = choices.map(choice => variants.find(item => item.code === target + "?" + choice)).find(Boolean);
    else if (target === "personnel" && !params.has("tab") && !users && !can("PLATFORM.PERSONNEL_TRANSFER"))
      selected = variants[0];
    else if (!["personnel?tab=handover", "settings?tab=fileTypes"].includes(target + "?tab=" + params.get("tab")))
      selected = variants.find(item => item.code === target);
  }
  const page = selected || personal.includes(target) ? target : "home";
  const groups = selected?.owner.groups ?? [];
  const active = selected?.code ?? page;
  return {
    page, active, applications, settings, maintenance,
    module: selected?.owner.code ?? page,
    groups: groups.length === 1 && groups[0]!.items.length === 1 && selected?.owner.code === active ? [] : groups,
  };
}
