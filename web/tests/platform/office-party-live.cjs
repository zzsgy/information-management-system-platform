/** 行政与党建端到端验收。只允许专用的本机隔离库，所有授权和业务均走真实 HTTP。 */
const fs = require("node:fs"),
  path = require("node:path"),
  assert = require("node:assert/strict");
const { randomUUID } = require("node:crypto");
const { chromium, expect } = require("@playwright/test");
const cfg = JSON.parse(
  fs.readFileSync(process.env.IMS_PLATFORM_TEST_CONFIG, "utf8"),
);
assert.match(
  cfg.IMS_PLATFORM_DB_URL,
  /^jdbc:postgresql:\/\/127\.0\.0\.1:55463\/ims_platform_dev_\d+$/,
);
assert.equal(String(cfg.IMS_PLATFORM_ISOLATED), "true");
assert.equal(String(cfg.IMS_PLATFORM_PORT), "18549");
assert.equal(cfg.IMS_PLATFORM_BIND_ADDRESS, "127.0.0.1");
const origin = "https://127.0.0.1:18549";
const suffix = randomUUID().slice(0, 8);
const out = process.env.IMS_OFFICE_TEST_OUTPUT;
const sections = [
  "VEHICLE",
  "EXPENSE",
  "PARTY_BRANCH",
  "PARTY_MEMBER",
  "PARTY_EVENT",
  "PARTY_DEVELOPMENT",
  "PARTY_BRIEF",
];
const managerRoles = sections.map((name) => name + "_MANAGE"),
  userRoles = sections.map((name) => name + "_USE");
let browser, admin, roles;
const errors = [];

/** 封装测试请求，断言状态码，日志仅输出路径与业务错误。 */
async function request(
  s,
  route,
  data,
  status = 200,
  method = data ? "PUT" : "GET",
  extra = {},
) {
  const headers = { Origin: origin, ...extra };
  if (s.csrf) headers["X-CSRF-Token"] = s.csrf;
  const r = await s.ctx.request.fetch(origin + "/api/v1" + route, {
    method,
    data,
    headers,
  });
  const payload = await r.json();
  assert.equal(
    r.status(),
    status,
    route + " " + r.status() + " " + payload.message,
  );
  return payload.data;
}
/** 每个账号隔离浏览器上下文，包括 Cookie 和跨页面会话。 */
async function login(no, password) {
  const ctx = await browser.newContext({
    ignoreHTTPSErrors: true,
    viewport: { width: 1470, height: 940 },
    locale: "zh-CN",
    timezoneId: "Asia/Shanghai",
  });
  const s = { ctx };
  const info = await request(
    s,
    "/auth/login",
    { loginName: no, password },
    200,
    "POST",
  );
  s.csrf = info.csrfToken;
  return s;
}
/** 平台人员管理仍需当前管理员本人再验证，验证凭据只在本次请求使用。 */
async function manage(route, body, target, type, action, version, status) {
  const headers = { "X-Operation-Id": randomUUID() };
  const proof = await request(
    admin,
    "/auth/reauthentications",
    {
      password: cfg.IMS_PLATFORM_ADMIN_PASSWORD,
      purpose: "MANAGE",
      objectIds: [target],
      scopeItems: [{ objectType: type, objectId: target, actions: [action] }],
    },
    200,
    "POST",
    headers,
  );
  headers["X-Reauth-Token"] = proof.verificationToken;
  if (version) headers["X-Expected-Version"] = String(version);
  return request(admin, route, body, status, version ? "PUT" : "POST", headers);
}
/** 保留非本次测试范围的默认任职，模拟分项授权、改档与撤销。 */
async function grant(id, selected, status = 200) {
  const route = "/admin/users/" + id + "/roles";
  const old = await request(admin, route);
  const keep = old.roles.filter(
    (r) => ![...managerRoles, ...userRoles].includes(r.code),
  );
  const updated = keep.concat(
    selected.map((code) => roles.find((r) => r.code === code)),
  );
  await manage(
    route,
    { roles: updated.map((r) => ({ roleId: r.id })) },
    id,
    "USER",
    "ASSIGN_ROLES",
    old.authVersion,
    status,
  );
}
/** 临时员工走首次改密流程，不复用已有人员。 */
async function employee(index, duties) {
  const no = "OA" + suffix + index;
  const password = randomUUID() + "Xa1";
  const profile = await request(admin, "/auth/me");
  const person = await manage(
    "/admin/users",
    {
      employeeNo: no,
      companyEmail: no.toLowerCase() + "@biolink.com",
      name: index === 4 ? "姓名匹配" + suffix : "分项验收" + index,
      departmentId: profile.user.departmentId,
      jobTitle: "测试员",
      supervisorId: profile.user.id,
      mobilePhone: "1380000000" + index,
    },
    "00000000-0000-0000-0000-000000000001",
    "COLLECTION",
    "CREATE_USER",
    null,
    201,
  );
  const initial = await login(no, no);
  await request(initial, "/auth/initial-password", {
    temporaryPassword: no,
    newPassword: password,
  });
  await initial.ctx.close();
  await grant(person.id, duties);
  return { ...(await login(no, password)), id: person.id, no, password };
}
/** 动态构造当前时刻相邻时段，不依赖固定演示日期。 */
function period(begin, end) {
  const now = Date.now();
  return {
    startsAt: new Date(now + begin * 60000).toISOString(),
    endsAt: new Date(now + end * 60000).toISOString(),
  };
}

/** 测试账号覆盖两名管理者、综合使用者、党务读者及各用车节点，另由平台 IT 负责授权。 */
async function main() {
  admin = await login(
    cfg.IMS_PLATFORM_ADMIN_NO,
    cfg.IMS_PLATFORM_ADMIN_PASSWORD,
  );
  roles = (await request(admin, "/admin/roles?module=PLATFORM&pageSize=100"))
    .items;
  for (const code of [...managerRoles, ...userRoles])
    assert.ok(
      roles.some((r) => r.code === code),
      code,
    );
  // IT 也不能改写固定角色，或把本项权限转入通用员工角色。
  const fixed = roles.find((r) => r.code === "PARTY_DEVELOPMENT_MANAGE");
  const regular = roles.find((r) => r.code === "MEMBER");
  const detail = await request(admin, "/admin/roles/" + fixed.id);
  for (const r of [fixed, regular]) {
    const permissions = r === fixed ? [] : detail.assignments;
    await manage(
      "/admin/roles/" + r.id + "/permissions",
      { permissions },
      r.id,
      "ROLE",
      "ROLE_PERMISSIONS",
      r.rowVersion,
      400,
    );
  }
  const manager = await employee(1, managerRoles),
    member = await employee(2, userRoles),
    peer = await employee(3, ["VEHICLE_MANAGE"]),
    reader = await employee(4, ["PARTY_BRIEF_USE", "PARTY_BRANCH_USE"]);
  const it = await request(admin, "/auth/me");
  for (const code of [...managerRoles, ...userRoles])
    assert.ok(!it.actions.includes("PLATFORM." + code));
  for (const name of [
    "vehicles",
    "trips",
    "events",
    "development",
    "briefs",
    "branch",
    "members",
  ]) {
    await request(manager, "/office/" + name);
    await request(member, "/office/" + name);
    if (!["vehicles", "trips"].includes(name))
      await request(peer, "/office/" + name, undefined, 403);
  }
  await grant(member.id, ["VEHICLE_USE", "VEHICLE_MANAGE"], 400);
  await request(member, "/office/vehicles");
  console.log("独立分项任职、跨项拒绝、双选回滚通过");
  // 车辆管理者只维护三种模块职责，部门负责人来自公司现有任职。
  const dept = await employee(5, ["VEHICLE_USE"]),
    am = await employee(6, ["VEHICLE_USE"]),
    driver = await employee(7, ["VEHICLE_USE"]),
    deputy = await employee(8, ["VEHICLE_USE"]);
  const deptId = it.user.departmentId;
  const org = (
    await request(admin, "/admin/organization-duties")
  ).departments.find((x) => x.id === deptId);
  await manage(
    "/admin/departments/" + deptId + "/management-duties",
    {
      duties: [
        {
          dutyType: "DEPARTMENT_MANAGER",
          userId: dept.id,
          validFrom: new Date().toISOString(),
        },
      ],
      changeReason: "车辆隔离测试",
      approvalRef: suffix,
    },
    deptId,
    "DEPARTMENT",
    "MANAGEMENT_DUTIES",
    org.rowVersion,
  );
  Object.assign(dept, await login(dept.no, dept.password));
  const team = "/office/vehicle-team";
  const people = [
    { id: am.id, duty: "ADMIN" },
    { id: manager.id, duty: "SUPERVISOR" },
    { id: driver.id, duty: "DRIVER" },
    { id: deputy.id, duty: "SUPERVISOR" },
  ];
  // 匹配当前实际登录人的待办，不读取其他账号的任务列表。
  const waiting = async (s, route) =>
    (await request(s, "/portal/dashboard-tasks?pageSize=100")).items.some(
      (t) => t.entry === "#/vehicles?trip=" + route.split("/").pop(),
    );
  const setupTeam = async (group) =>
    request(manager, team, {
      version: (await request(manager, team)).version,
      people: group,
    });
  await request(driver, team, { people, version: 1 }, 403);
  await setupTeam(people);
  await request(
    manager,
    team,
    {
      version: (await request(manager, team)).version,
      people: [...people, { id: peer.id, duty: "DISPATCHER" }],
    },
    400,
  );
  assert.deepEqual((await request(peer, team)).duties, []);
  // 并发调度：同车同时段只能成功一笔，冲突后保留原状态，归还后释放车辆。
  const plate = "验" + suffix.toUpperCase(),
    car = "/office/vehicles/" + randomUUID();
  const vehicle = { plate, seats: 5, state: "ACTIVE", model: "公务车" };
  await request(member, car, vehicle, 403);
  await request(manager, car, vehicle);
  await request(manager, "/office/vehicles/" + randomUUID(), vehicle, 409);
  const schedule = {
    destination: "研发园区",
    purpose: "工作交流 · " + suffix,
    passengers: 4,
    ...period(-60, 60),
  };
  const trips = Array.from(
    { length: 3 },
    () => "/office/trips/" + randomUUID(),
  );
  for (const route of trips) await request(member, route, schedule);
  await request(manager, trips[0] + "/cancel", { version: 1 }, 404);
  const dispatch = {
    plate,
    driverId: driver.id,
    version: 3,
    destination: schedule.destination,
    purpose: schedule.purpose,
  };
  await request(member, trips[0] + "/approve", { version: 1 }, 403);
  await request(am, trips[0] + "/approve", { version: 1 }, 403);
  await request(
    peer,
    "/office/trips/" + randomUUID() + "/direct",
    { ...schedule, plate, driverId: driver.id },
    403,
  );
  // 更换行政经理时未办事项转交，两个候选中任一人办结后同步关闭。
  assert.ok(await waiting(dept, trips[0]));
  await request(dept, trips[0] + "/approve", { version: 1 });
  assert.ok(await waiting(am, trips[0]));
  const substitute = { id: driver.id, duty: "ADMIN" };
  await setupTeam([...people.slice(1), substitute]);
  assert.ok(!(await waiting(am, trips[0])));
  assert.ok(await waiting(driver, trips[0]));
  await setupTeam([...people, substitute]);
  await request(am, trips[0] + "/approve", { version: 2 });
  await setupTeam(people);
  await request(dept, trips[1] + "/approve", { version: 1 });
  await request(am, trips[1] + "/approve", { version: 2 });
  await request(dept, trips[0] + "/dispatch", dispatch, 403);
  await request(
    peer,
    trips[0] + "/dispatch",
    { ...dispatch, initialKm: "1020.4" },
    403,
  );
  // 主管缺位时接手在途派车待办，复任后交回。行政经理不能设置任职。
  const noLead = people.filter((p) => p.duty !== "SUPERVISOR");
  await request(
    am,
    team,
    { version: (await request(am, team)).version, people: noLead },
    403,
  );
  await setupTeam(noLead);
  assert.ok(await waiting(am, trips[0]));
  assert.ok(!(await waiting(manager, trips[0])));
  await setupTeam(people);
  assert.ok(!(await waiting(am, trips[0])));
  const results = await Promise.all(
    [manager, deputy].map(async (s, i) => {
      const r = await s.ctx.request.put(
        origin + "/api/v1" + trips[i] + "/dispatch",
        { headers: { Origin: origin, "X-CSRF-Token": s.csrf }, data: dispatch },
      );
      return r.status();
    }),
  );
  assert.deepEqual(results.slice().sort(), [200, 409]);
  await request(
    manager,
    car,
    { ...vehicle, state: "SERVICE", version: 1 },
    409,
  );
  const done = trips[results.indexOf(200)],
    pending = trips[results.indexOf(409)];
  await request(manager, done + "/return", { version: 1 }, 409);
  // 按待派单再次核对冲突。出车、收车分别验证实录时间和仪表读数。
  const cars = await request(
    manager,
    "/office/fleet?trip=" + pending.split("/").pop(),
  );
  assert.equal(cars.find((v) => v.plate === plate).reason, "时段冲突");
  // 台账管理员不能代替主管填首读数，司机不得绕过入库值指定公里数。
  assert.ok(await waiting(manager, done));
  assert.ok(await waiting(deputy, done));
  const waitingCar = (await request(manager, "/office/fleet")).find(
    (v) => v.plate === plate,
  );
  assert.equal(waitingCar.status, "LATE_START");
  assert.equal(waitingCar.destination, schedule.destination);
  assert.equal(
    (await request(driver, "/office/fleet")).find((v) => v.plate === plate)
      .rider,
    "分项验收2",
  );
  await request(manager, done + "/meter", { version: 4, initialKm: "1020.4" });
  assert.ok(await waiting(driver, done));
  const departure = {
    time: period(-45, -10).startsAt,
    carCheck: "正常",
    cleanCheck: "合格",
    version: 5,
  };
  await request(manager, done + "/depart", departure, 403);
  await request(driver, done + "/depart", { ...departure, km: "1020.4" }, 400);
  await request(
    driver,
    done + "/depart",
    { ...departure, cleanCheck: "已清洁复核" },
    400,
  );
  await request(driver, done + "/depart", departure);
  assert.equal(
    (await request(member, "/office/fleet")).find((v) => v.plate === plate)
      .status,
    "OUT",
  );
  const arrival = {
    time: period(-25, -5).endsAt,
    km: "1051.8",
    version: 6,
    parking: "地下车库 A-01",
    returnCheck: "车况正常",
    costs: [],
  };
  await request(driver, done + "/return", { ...arrival, km: "1019" }, 400);
  await request(
    driver,
    done + "/return",
    { ...arrival, time: departure.time },
    400,
  );
  await request(
    driver,
    done + "/return",
    {
      ...arrival,
      costs: [
        { item: "加油", amount: "128" },
        { item: "停车费", amount: "3.333" },
      ],
    },
    400,
  );
  assert.equal(
    (
      await request(
        manager,
        "/office/car-costs?plate=" + encodeURIComponent(plate),
      )
    ).total,
    0,
  );
  await request(driver, done + "/return", arrival);
  assert.ok(await waiting(manager, done));
  assert.equal(
    (await request(member, "/office/fleet")).find((v) => v.plate === plate)
      .status,
    "REVIEW",
  );
  const review = {
    version: 7,
    review: "DIFFERENT",
    differences: ["parking", "meter"],
    differenceNote: "需复核",
  };
  await request(driver, done + "/check", review, 403);
  await request(
    manager,
    done + "/check",
    { ...review, differences: [randomUUID()] },
    400,
  );
  await request(manager, done + "/check", review);
  assert.ok(!(await waiting(manager, done)));
  const notices = (
    await request(am, "/portal/inbox?pageSize=100")
  ).items.filter((n) => n.sourceId === done.split("/").pop());
  for (const key of ["BACK", "SENT", "OUT"])
    assert.equal(notices.filter((n) => n.kind === key).length, 1);
  const log = await request(
    member,
    "/office/trips?filter=TRAVEL&keyword=" + suffix,
  );
  assert.equal(log.total, 1);
  assert.equal(log.items[0].distance, 31.4);
  assert.ok(log.items[0].department);
  assert.equal(log.items[0].costs, undefined);
  assert.equal(log.items[0].rider, "分项验收2");
  // 管理台和车辆页共用同一条流水，跨角色更正不重复汇总。
  const entry = randomUUID(),
    cost = "/office/car-costs/" + entry,
    expense = "/office/expenses/" + entry;
  const data = {
    category: "车辆费用",
    item: "加油",
    amount: "173.82",
    plate,
    occurredOn: "2026-12-01",
    department: "行政部",
    tripId: log.items[0].id,
    note: "验收" + suffix,
  };
  await request(peer, cost, data);
  await request(peer, cost, data, 409);
  await request(peer, "/office/expenses", undefined, 403);
  await request(manager, expense, { ...data, version: 1, amount: "176.03" });
  await request(peer, cost, { ...data, version: 1 }, 409);
  await request(manager, "/office/car-costs/" + randomUUID(), {
    ...data,
    tripId: undefined,
    item: "保养",
    amount: "0",
    odometer: "1051.8",
    nextService: "2027-06-01",
  });
  const other = {
    category: "酒店",
    item: "协议酒店住宿",
    amount: "259.90",
    occurredOn: "2026-12-03",
    department: "行政部",
    note: "接待" + suffix,
  };
  await request(manager, "/office/expenses/" + randomUUID(), other);
  await request(
    manager,
    "/office/expenses/" + randomUUID(),
    { ...other, amount: "2.008" },
    400,
  );
  // 车辆及行政共用范围过滤，零元保养可查，明细、类别和总计采用同一条件。
  const serviceQuery = new URLSearchParams({
    plate,
    item: "保养",
    source: "manual",
    department: "行政部",
    editor: "分项验收1",
    note: suffix,
    minAmount: "0",
    maxAmount: "0",
    minKm: "1051.8",
    maxKm: "1051.8",
    from: "2026-12-01",
    to: "2026-12-01",
    serviceFrom: "2027-06-01",
    serviceTo: "2027-06-01",
  });
  for (const scope of ["expenses", "car-costs"]) {
    const route = "/office/" + scope + "?";
    const filtered = await request(manager, route + serviceQuery);
    assert.equal(filtered.total, 1);
    assert.equal(filtered.amount, 0);
    assert.equal(filtered.groups.length, 1);
    assert.equal(filtered.items[0].item, "保养");
    assert.equal(
      (
        await request(
          manager,
          route +
            "source=trip&minAmount=176&plate=" +
            encodeURIComponent(plate),
        )
      ).amount,
      176.03,
    );
    for (const invalid of [
      "minKm=3&maxKm=1",
      "minAmount=1.001",
      "source=unknown",
      "serviceFrom=2028-01-01&serviceTo=2027-01-01",
    ])
      await request(manager, route + invalid, undefined, 400);
  }
  const stats = await request(member, "/office/expenses?keyword=" + suffix);
  assert.equal(stats.total, 3);
  assert.equal(stats.amount, 435.93);
  assert.equal(
    (await request(peer, "/office/car-costs?keyword=" + suffix)).total,
    2,
  );
  assert.equal(
    (await request(member, "/office/expenses?to=2026-12-01&keyword=" + suffix))
      .amount,
    176.03,
  );
  console.log("出车检查、里程、费用权限、金额精度与跨入口统计通过");
  await request(manager, pending + "/reject", {
    version: 3,
    reason: "行程变更",
  });
  await request(member, trips[2] + "/cancel", { version: 1 });
  await request(manager, car, { ...vehicle, seats: 4, version: 2 });
  // 主管仅有车辆使用权，也能单独维护车险和保养，不得修改基础车辆或获取行政费用权限。
  const care = {
    version: 3,
    insuranceFrom: "2026-01-01",
    insuranceTo: "2026-12-31",
    nextService: "2027-02-01",
  };
  const ledgerRow = async (s) =>
    (await request(s, "/office/vehicles?keyword=" + encodeURIComponent(plate)))
      .items[0];
  assert.equal((await ledgerRow(deputy)).nextService, "2027-06-01");
  await request(driver, car + "/care", care, 403);
  await request(deputy, car, { ...vehicle, version: 3 }, 403);
  await request(
    deputy,
    car + "/care",
    { ...care, insuranceTo: "2025-01-01" },
    400,
  );
  await request(deputy, car + "/care", { ...care, model: "越权" }, 400);
  await request(deputy, car + "/care", care);
  await request(deputy, car + "/care", care, 409);
  await request(deputy, "/office/expenses", undefined, 403);
  assert.equal((await ledgerRow(manager)).insuranceFrom, care.insuranceFrom);
  // 测试费用失败、重试、带单号的费用隔离。两类费用入口均按车牌汇总新增金额。
  const batchPath = "/office/car-costs/batch/" + randomUUID();
  const batch = {
    plate,
    department: "测试费用",
    occurredOn: "2026-12-20",
    lines: [
      { item: "停车费", amount: "12.50", note: "临时停车" },
      {
        item: "保养",
        amount: "0",
        note: "轮胎检查",
        nextService: "2027-07-31",
        odometer: "1051.8",
      },
    ],
  };
  const carCosts = async () =>
    await request(
      deputy,
      "/office/car-costs?plate=" + encodeURIComponent(plate),
    );
  await request(driver, batchPath, batch, 403);
  await request(deputy, batchPath, { ...batch, lines: [] }, 400);
  await request(
    deputy,
    batchPath,
    { ...batch, lines: [batch.lines[0], { item: "加油", amount: "1.001" }] },
    400,
  );
  assert.equal((await carCosts()).total, 2);
  await request(deputy, batchPath, batch);
  await request(deputy, batchPath, batch, 409);
  assert.equal((await carCosts()).total, 4);
  // 仅获主管岗位不能更正已入账的历史流水。
  await request(
    deputy,
    batchPath.replace("/batch/", "/"),
    {
      plate,
      department: batch.department,
      occurredOn: batch.occurredOn,
      category: "车辆费用",
      item: "停车费",
      amount: "50",
      version: 1,
    },
    403,
  );
  const registered = await ledgerRow(deputy);
  assert.equal(registered.services.length, 2);
  assert.equal(registered.services[0].note, "轮胎检查");
  assert.equal(registered.nextService, "2027-07-31");
  assert.equal((await ledgerRow(driver)).services[0].note, null);
  console.log("主管车险与保养、重复提交防护、批量费用回滚和权限隔离通过");

  const extra = "/office/trips/" + randomUUID();
  await request(manager, extra, { ...schedule, destination: "行政服务中心" });
  await request(dept, extra + "/approve", { version: 1 });
  await request(am, extra + "/approve", { version: 2 });
  await request(manager, extra + "/dispatch", dispatch, 409);
  const scoped = await request(member, "/office/trips?keyword=" + suffix);
  assert.equal(scoped.total, 3);
  assert.deepEqual(scoped.items.map((row) => row.state).sort(), [
    "CANCELLED",
    "REJECTED",
    "RETURNED",
  ]);
  assert.equal(
    (
      await request(
        manager,
        "/office/trips?keyword=" + suffix + "&filter=PENDING",
      )
    ).total,
    1,
  );
  console.log("用车归属、并发派车、版本冲突、座位校验和归还通过");

  // 签到不接受代签、过时签到或其他人的签到名单。
  const agenda = {
    kind: "CLASS",
    title: "专题党课与学习交流",
    location: "培训室 " + suffix,
    agenda: "集体学习",
  };
  const event = "/office/events/" + randomUUID();
  await request(member, event, { ...agenda, ...period(-60, 60) }, 403);
  await request(manager, event, { ...agenda, ...period(-60, 60) });
  await request(member, event + "/attend", { userId: manager.id }, 400);
  await request(member, event + "/attend", {});
  await request(member, event + "/attend", {});
  await request(
    manager,
    event + "/minutes",
    { version: 1, minutes: "提前归档" },
    409,
  );
  const events = "/office/events?filter=CLASS&keyword=" + suffix;
  const signed = (await request(member, events)).items[0];
  assert.equal(signed.signed, true);
  assert.equal(signed.attendees, undefined);
  assert.deepEqual((await request(manager, events)).items[0].attendees, [
    "分项验收2",
  ]);
  const past = "/office/events/" + randomUUID(),
    future = "/office/events/" + randomUUID();
  await request(manager, past, {
    ...agenda,
    kind: "GROUP",
    title: "党小组学习交流会",
    ...period(-180, -60),
  });
  await request(member, past + "/attend", {}, 409);
  await request(manager, past + "/minutes", {
    version: 1,
    minutes: "已归档的纪要",
  });
  await request(manager, future, {
    ...agenda,
    kind: "COMMITTEE",
    title: "支委会工作安排",
    ...period(60, 120),
  });
  await request(manager, future + "/cancel", { version: 1 });
  assert.deepEqual(
    (await request(member, "/office/events?keyword=" + suffix)).items
      .map((r) => r.state)
      .sort(),
    ["CANCELLED", "FILED", "OPEN"],
  );

  // 本人档案不向同权限的其他员工展示，非法跳级不会污染历史。
  const profile = "/office/development/" + randomUUID(),
    date = new Date().toISOString().slice(0, 10);
  const record = { stage: "APPLICANT", recordedOn: date, note: "首次记录" };
  await request(manager, profile, { ...record, employeeNo: member.no });
  await request(
    manager,
    "/office/development/" + randomUUID(),
    { ...record, employeeNo: member.no },
    409,
  );
  await request(manager, "/office/development/" + randomUUID(), {
    ...record,
    employeeNo: peer.no,
  });
  await request(member, profile + "/records", { ...record, version: 1 }, 403);
  await request(
    manager,
    profile + "/records",
    { ...record, stage: "MEMBER", version: 1 },
    409,
  );
  await request(manager, profile + "/records", {
    ...record,
    stage: "ACTIVIST",
    version: 1,
    note: "培养记录",
  });
  const own = await request(member, "/office/development");
  assert.equal(own.total, 1);
  assert.equal(own.items[0].employeeNo, member.no);
  assert.deepEqual(
    own.items[0].history.map((r) => r.stage),
    ["APPLICANT", "ACTIVIST"],
  );
  assert.equal(
    (await request(member, "/office/development?keyword=" + peer.no)).total,
    0,
  );

  // 普通员工只见已发布版本，撤回后搜索统计也不可见。
  const brief = "/office/briefs/" + randomUUID(),
    content = "学习简报" + suffix;
  const draft = { title: content, content: "概述与工作安排" };
  const visible = async () =>
    (await request(member, "/office/briefs?keyword=" + suffix)).total;
  await request(manager, brief, draft);
  assert.equal(await visible(), 0);
  await request(member, brief + "/publish", { version: 1 }, 403);
  await request(manager, brief + "/publish", { version: 1 });
  assert.equal(await visible(), 1);
  await request(manager, brief, { ...draft, version: 2 }, 409);
  await request(manager, brief + "/withdraw", { version: 2 });
  assert.equal(await visible(), 0);
  await request(manager, brief, { ...draft, version: 3 });
  await request(manager, brief + "/publish", { version: 4 });
  console.log("签到隐私、活动归档、发展档案隔离、简报发布撤回通过");
  // 管理接口保存支部结构与经重编码的岗位照片，过期版本不能覆盖。
  const asset = await manager.ctx.newPage();
  await asset.setContent(
    '<div style="height:240px;width:200px;display:grid;place-items:center;background:#dfebff;color:#2358ad;font:bold 65px sans-serif">示</div>',
  );
  const png = (await asset.locator("div").screenshot({ type: "png" })).toString(
    "base64",
  );
  const pdf = (await asset.pdf()).toString("base64");
  await asset.close();
  const branchRoute = "/office/branch";
  const { version } = await request(manager, branchRoute);
  const branch = {
    name: "示例党支部",
    summary: "本页为独立验收环境的合成资料。",
    version,
    officers: [
      { name: "示例支委", duty: "支部书记", team: "支部委员会", photo: png },
      { name: "示例委员", duty: "组织委员", team: "支部委员会" },
    ],
  };
  await request(manager, branchRoute, branch);
  await request(manager, branchRoute, branch, 409);
  const photo = origin + "/api/v1/office/branch/" + (version + 1) + "/photos/1";
  assert.equal((await member.ctx.request.get(photo)).status(), 200);
  assert.equal((await peer.ctx.request.get(photo)).status(), 403);
  const file = "/office/briefs/" + randomUUID();
  await request(manager, file, {
    title: "公示材料",
    kind: "NOTICE",
    content: "附件预览",
    stamp: pdf,
    images: [{ offset: 2, data: png }],
    file: pdf,
  });
  const preview = origin + "/api/v1" + file + "/pages/1";
  assert.equal((await reader.ctx.request.get(preview)).status(), 404);
  await request(manager, file + "/publish", { version: 1 });
  assert.equal((await reader.ctx.request.get(preview)).status(), 200);
  for (const slot of ["inline", "stamp"])
    assert.equal(
      (await reader.ctx.request.get(preview + "?slot=" + slot)).status(),
      200,
    );
  await request(manager, file + "/withdraw", { version: 2 });
  for (const slot of ["inline", "stamp"])
    assert.equal(
      (await reader.ctx.request.get(preview + "?slot=" + slot)).status(),
      404,
    );
  await request(manager, file, {
    title: "修订测试",
    content: "",
    version: 3,
    images: [{ page: 1, offset: 0 }],
  });
  await request(manager, file, {
    title: "盖章文件",
    content: "",
    version: 4,
    images: [],
  });
  await request(
    manager,
    file,
    { title: "空白正文", content: "", version: 5, images: [], stamp: null },
    400,
  );
  assert.equal(
    (await manager.ctx.request.get(preview + "?slot=stamp")).status(),
    200,
  );
  assert.equal((await reader.ctx.request.get(preview)).status(), 404);
  // 发展档案转入时不复制账号档案覆盖手填资料，转入后原地址不能继续修改。
  const oldProfile = "/office/roster/development/" + profile.split("/").pop();
  await request(manager, oldProfile, {
    version: 1,
    身份证号码: "000000000000000001",
    联系电话: "12345678901",
    家庭具体地址: "合成示例地址",
    所在支部: "示例党支部",
  });
  await request(manager, profile + "/records", {
    ...record,
    stage: "CANDIDATE",
    version: 2,
  });
  await request(manager, profile + "/records", {
    ...record,
    stage: "PROBATION",
    version: 3,
  });
  assert.equal((await request(member, "/office/development")).total, 0);
  await request(
    manager,
    oldProfile,
    { version: 2, 备注: "转入后不能覆盖" },
    409,
  );
  await request(
    manager,
    profile + "/records",
    { ...record, stage: "PROBATION", version: 4 },
    409,
  );
  const movedProfile = (
    await request(member, "/office/members?filter=PROBATION")
  ).items[0];
  assert.equal(movedProfile.fields.身份, "预备党员");
  assert.equal(movedProfile.fields.职务, "测试员");
  assert.equal(movedProfile.history.length, 4);
  const details = "/office/roster/members/" + movedProfile.id;
  assert.equal(
    (
      await request(
        manager,
        "/office/candidates?scope=branch&keyword=" + member.no,
      )
    ).items.length,
    0,
  );
  await request(manager, details, { version: 1, 身份: "正式党员" });
  assert.equal(
    (await request(member, "/office/members?filter=MEMBER")).total,
    1,
  );
  const candidates = await request(
    manager,
    "/office/candidates?scope=branch&keyword=" + suffix,
  );
  assert.equal(candidates.items.length, 1);
  assert.deepEqual(Object.keys(candidates.items[0]).sort(), [
    "employeeNo",
    "memberId",
    "name",
  ]);
  assert.equal(
    (
      await request(
        manager,
        "/office/candidates?scope=development&keyword=" + suffix,
      )
    ).items.length,
    8, // 含仅有车辆使用权的第二名主管。
  );
  const members = await request(member, "/office/members");
  assert.equal(members.total, 1);
  assert.equal(members.items[0].fields.家庭具体地址, "****");
  assert.equal(members.items[0].fields.身份证号码, "****0001");
  assert.equal(
    (await request(manager, details)).fields.联系电话,
    "12345678901",
  );
  await request(reader, details, undefined, 403);
  await request(member, details, undefined, 403);
  await request(manager, details, { version: 2, 备注: "更正资料" });
  await request(manager, details, { version: 1, 备注: "冲突资料" }, 409);
  assert.equal(
    (await request(member, "/office/members")).items[0].fields.备注,
    "更正资料",
  );
  console.log("支委照片、名册脱敏、党务文件发布与撤回权限通过");
  // 工号可缺省，姓名必填。建档时只补空白职务，手填电话及后续清空不被覆盖。
  const byName = "/office/roster/members/" + randomUUID();
  await request(manager, byName, { 工号: reader.no }, 400);
  await request(
    manager,
    byName,
    { 工号: manager.no, 姓名: "姓名匹配" + suffix },
    400,
  );
  await request(manager, byName, {
    姓名: "姓名匹配" + suffix,
    身份: "预备党员",
    联系电话: "12345678000",
  });
  const initialPerson = (await request(manager, byName)).fields;
  assert.equal(initialPerson.职务, "测试员");
  assert.equal(initialPerson.联系电话, "12345678000");
  await request(manager, byName, {
    version: 1,
    职务: "",
    联系电话: "12345678001",
  });
  assert.equal((await request(manager, byName)).fields.职务, "");
  // 从侧栏切换分组，在独立页面真实保存草稿并刷新验证。
  async function open(s, route) {
    const p = await s.ctx.newPage();
    p.setDefaultTimeout(7000);
    p.on("pageerror", (e) => errors.push(e.message));
    await p.goto(origin + "/#/" + route);
    return p;
  }
  const button = (page, name) =>
    page.getByRole("button", { name, exact: true });
  const shot = async (p, name) => {
    if (out)
      await p.screenshot({
        path: path.join(out, name + ".png"),
        animations: "disabled",
      });
  };
  const m = await open(manager, "vehicles");
  const side = m.locator(".workspace-sidebar:visible");
  await expect(side).toContainText("会议预约");
  await expect(side).toContainText("车辆管理");
  await expect(m.locator(".office-panel")).toContainText(schedule.destination);
  // 使用本轮标识检索，重复执行时仅展示本轮合成数据。
  async function filter(p) {
    await p.locator(".office-tools input").fill(suffix);
    await button(p, "查询").click();
    await p.mouse.move(5, 5);
  }
  await filter(m);
  await expect(m.locator(".office-row")).toHaveCount(4);
  await shot(m, "vehicles");
  // 已登记车牌只能选取，座位不足的车不可派出，司机只接受有效岗位账号。
  const win = m.locator("dialog.office-dialog");
  await button(m, "安排派车").click();
  const plateSelect = win.getByLabel("调度车牌号");
  await expect(
    plateSelect.locator("option").filter({ hasText: plate }),
  ).toHaveJSProperty("disabled", true);
  await win.getByRole("combobox", { name: "驾驶员" }).selectOption(driver.id);
  await expect(win.getByRole("combobox", { name: "驾驶员" })).toHaveValue(
    driver.id,
  );
  await shot(m, "dispatch");
  await button(win, "取消").click();
  await expect(button(m, "出行记录")).toHaveCount(0);
  await expect(m.getByRole("heading", { name: "出行记录" })).toBeVisible();
  for (const tab of ["待我办理", "车辆台账"]) {
    await button(m, tab).click();
    await expect(m.locator(".fleet")).toHaveCount(0);
  }
  await button(m, "用车调度").click();
  await m.locator(".office-tools select").selectOption("TRAVEL");
  await filter(m);
  await expect(m.locator(".travel-log")).toContainText("31.4 公里");
  await button(m, "登记费用").click();
  await win.getByLabel("费用项目").selectOption({ label: "停车费" });
  await win.getByLabel("金额（元）").fill("20.00");
  await win.getByLabel("备注").fill("停车" + suffix);
  await button(win, "保存记录").click();
  await expect(win).toHaveCount(0);
  // 列表展示合计，展开后才能看到逐笔费用。
  await m.locator(".trip-record .plate").click();
  await expect(m.locator(".trip-record .plate")).toHaveAttribute(
    "aria-expanded",
    "true",
  );
  const number = log.items[0].dispatchNo;
  assert.match(number, /^BLK27-.+-\d{8}-\d{2,}$/);
  await expect(m.locator(".detail-body")).toContainText(number);
  await expect(
    m.locator(".trip-record .charge").filter({ hasText: "停车" + suffix }),
  ).toContainText("停车费");
  await m.locator(".detail-body").scrollIntoViewIfNeeded();
  await shot(m, "trip-detail");
  await m.setViewportSize({ width: 390, height: 855 });
  await m.locator(".travel-log").scrollIntoViewIfNeeded();
  assert.ok(
    await m.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
  );
  await shot(m, "trip-phone");
  await m.setViewportSize({ width: 1470, height: 940 });
  // 单据与按日期下载都经原账号重新鉴权。列表只命中一条时批量结果仍应覆盖其他页。
  const report = "/office/trip-export?";
  const startDay = new Date(Date.parse(schedule.startsAt) + 8 * 3600000)
    .toISOString()
    .slice(0, 10);
  const savedTrip = log.items[0].id;
  await request(
    driver,
    report + "id=" + extra.split("/").pop(),
    undefined,
    404,
  );
  await request(reader, report + "id=" + savedTrip, undefined, 403);
  await request(
    manager,
    report + "id=" + savedTrip + "&from=" + startDay,
    undefined,
    400,
  );
  await request(
    manager,
    report + "from=2026-12-03&to=2026-12-01",
    undefined,
    400,
  );
  const sample = await member.ctx.request.get(
    origin + "/api/v1" + report + "id=" + savedTrip,
  );
  assert.equal(sample.status(), 200);
  assert.match(sample.headers()["cache-control"], /no-store/);
  assert.equal(sample.headers()["content-type"], "application/pdf");
  assert.equal((await sample.body()).subarray(0, 5).toString(), "%PDF-");
  if (out) fs.writeFileSync(path.join(out, "rider.pdf"), await sample.body());
  for (const [name, file] of [
    ["导出表单", "trip.pdf"],
    ["批量导出", "trips.xlsx"],
  ]) {
    await button(m, name).click();
    const download = m.waitForEvent("download");
    await button(win, name === "导出表单" ? "导出 PDF" : "导出 Excel").click();
    const workbook = await download;
    if (name === "导出表单")
      assert.equal(
        workbook.suggestedFilename(),
        "百林科（兰州）派车单-" + number + ".pdf",
      );
    else assert.match(workbook.suggestedFilename(), /\.xlsx$/);
    if (out) await workbook.saveAs(path.join(out, file));
    await expect(win).toHaveCount(0);
  }
  await button(m, "车辆台账").click();
  await m.locator(".office-tools input").fill(plate);
  await button(m, "查询").click();
  const vehicleRow = m.locator(".office-row").filter({ hasText: plate });
  await expect(vehicleRow).toContainText("2027-07-31");
  await vehicleRow.locator("summary").click();
  await expect(vehicleRow).toContainText("轮胎检查");
  await expect(m.getByText("导出 Excel成功", { exact: true })).toHaveCount(0);
  await shot(m, "insurance");
  await button(vehicleRow, "登记保养").click();
  await expect(win.getByLabel("费用项目")).toHaveValue("保养");
  await button(win, "＋ 新增费用").click();
  await expect(win.locator(".trip-charges thead tr")).toHaveCount(1);
  await win.getByLabel("金额（元）").first().fill("0");
  await win.getByLabel("金额（元）").last().fill("15.00");
  await expect(win.locator(".trip-charges footer")).toContainText("15.00");
  await shot(m, "supervisor-charge");
  await button(win, "取消").click();
  console.log("单据下载、批量导出、不可见记录隔离、台账保养和主管费用表通过");
  await button(m, "费用与保养").click();
  await m.locator(".cost-keyword input").fill(suffix);
  await button(m, "查询").click();
  await expect(m.locator(".total")).toContainText("208.53");
  await expect(m.locator(".ledger th").first()).toHaveText("车牌号");
  await expect(m.getByText("保存记录成功", { exact: true })).toHaveCount(0);
  await m.mouse.move(5, 5);
  await shot(m, "vehicle-costs");
  await button(m, "显示字段").click();
  await m.locator(".columns").getByLabel("经办人").uncheck();
  await expect(m.locator(".ledger th.editor")).toHaveCount(0);
  await side.getByText("费用统计", { exact: true }).click();
  await expect(m.locator(".cost-page h1")).toHaveText("费用统计");
  await m.locator(".cost-keyword input").fill(suffix);
  await button(m, "查询").click();
  await expect(m.locator(".total")).toContainText("468.43");
  await m.mouse.move(5, 5);
  await expect(m.getByText("保存记录成功", { exact: true })).toHaveCount(0);
  await shot(m, "expenses");
  // 直派复用前次收车读数。在实际截止后等待定时扫描，核验红色提醒的对象与去重。
  const lateId = randomUUID(),
    late = "/office/trips/" + lateId;
  const lateNotices = async (s) =>
    (await request(s, "/portal/inbox?pageSize=100")).items.filter(
      (n) => n.sourceId === lateId && n.kind === "LATE",
    );
  await request(am, late + "/direct", {
    ...schedule,
    passengers: 1,
    plate,
    driverId: driver.id,
    ...period(-10, 0.2),
  });
  assert.equal(
    (await request(driver, "/office/trips?keyword=" + lateId)).items[0]
      .previousKm,
    1051.8,
  );
  await request(driver, late + "/depart", {
    ...departure,
    time: new Date(Date.now() - 1000).toISOString(),
    version: 1,
  });
  await expect
    .poll(async () => (await lateNotices(manager)).length, {
      timeout: 85000,
      intervals: [3000],
    })
    .toBe(1);
  assert.equal((await lateNotices(am)).length, 1);
  assert.equal((await lateNotices(peer)).length, 0);
  assert.equal((await lateNotices(deputy)).length, 1);
  // 与本趟行程无关的普通使用者只能看到超时状态。
  const publicCard = (await request(member, "/office/fleet")).find(
    (v) => v.plate === plate,
  );
  assert.equal(publicCard.status, "OVERDUE");
  for (const key of ["rider", "destination", "endsAt"])
    assert.equal(publicCard[key], null);
  const latePage = await open(manager, "vehicles");
  await expect(
    latePage.locator(".fleet-card.late").filter({ hasText: plate }),
  ).toContainText("逾期未归");
  const visibleCar = latePage
    .locator(".fleet-card.late")
    .filter({ hasText: plate });
  await expect(visibleCar).toContainText(schedule.destination);
  await expect(visibleCar).toContainText("预计收车");
  await latePage.close();
  // 按真实司机权限从单号直达回厂，点输入框左侧应打开时间选择器。取消草稿不写账。
  const driverPage = await open(driver, "vehicles?trip=" + lateId);
  await button(driverPage, "登记回厂").click();
  const returnForm = driverPage.locator("dialog.office-dialog");
  await returnForm
    .getByLabel("实际收车时间")
    .click({ position: { x: 9, y: 16 } });
  await button(driverPage.locator(".time-selection-dialog"), "确定").click();
  for (const value of ["5.60", "136.70"]) {
    await button(returnForm, "＋ 新增费用").click();
    await returnForm.getByLabel("金额（元）").last().fill(value);
  }
  await expect(returnForm.locator(".trip-charges thead tr")).toHaveCount(1);
  await expect(returnForm.locator(".trip-charges footer")).toContainText(
    "142.30",
  );
  await shot(driverPage, "driver-charge");
  await button(returnForm, "取消").click();
  await driverPage.close();
  await request(driver, late + "/return", {
    ...arrival,
    time: new Date().toISOString(),
    version: 2,
    km: "1060.1",
    costs: [
      { item: "停车费", amount: "5.60" },
      { item: "加油", amount: "136.70" },
    ],
  });
  const billed = (await request(manager, "/office/trips?keyword=" + lateId))
    .items[0];
  assert.equal(billed.costs.length, 2);
  await setupTeam(noLead);
  assert.ok(await waiting(am, late));
  await request(manager, late + "/check", { ...review, version: 3 }, 403);
  await request(am, late + "/check", {
    ...review,
    version: 3,
    differences: [billed.costs[0].id, "parking"],
  });
  assert.equal((await lateNotices(manager)).length, 1);
  await setupTeam(people);
  // 已收车允许行政经理更正，未授予该岗位的车辆管理者无权移除。
  const pageAdmin = await open(am, "vehicles?trip=" + lateId);
  await button(pageAdmin, "更正行程").click();
  const correction = pageAdmin.locator("dialog.office-dialog");
  await correction.getByLabel("出车事宜").fill("更正记录 " + suffix);
  await shot(pageAdmin, "correction");
  await button(correction, "保存更正").click();
  await expect(correction).toHaveCount(0);
  await pageAdmin.close();
  const revised = (await request(am, "/office/trips?keyword=" + lateId))
    .items[0];
  assert.equal(revised.purpose, "更正记录 " + suffix);
  await request(manager, late + "/remove", { version: revised.version }, 403);
  await request(am, late + "/remove", { version: revised.version - 1 }, 409);
  await request(am, "/office/car-costs/" + billed.costs[1].id + "/remove", {
    version: 1,
  });
  await request(am, late + "/remove", { version: revised.version + 1 });
  assert.equal((await request(am, "/office/trips?keyword=" + lateId)).total, 0);
  assert.equal(
    (
      await request(am, "/office/car-costs?plate=" + encodeURIComponent(plate))
    ).items.some((e) => e.tripId === lateId),
    false,
  );
  const spare = "/office/vehicles/" + randomUUID();
  const sparePlate = "测·" + suffix.toUpperCase();
  await request(am, spare, { ...vehicle, plate: sparePlate });
  await request(am, spare, {
    ...vehicle,
    plate: sparePlate,
    model: "测试车辆",
    version: 1,
  });
  await request(am, spare + "/remove", { version: 2 });
  assert.ok(
    !(await request(am, "/office/fleet")).some((v) => v.plate === sparePlate),
  );
  console.log("主管空缺、恢复转交、行政更正移除及费用撤回通过");
  // 在未来同一天先撤销、再派同一车辆，单号不变且旧号永不复用。
  const planned = period(2880, 2940);
  const day = new Date(Date.parse(planned.startsAt) + 8 * 3600000)
    .toISOString()
    .slice(0, 10)
    .replaceAll("-", "");
  for (const serial of ["01", "02"]) {
    const id = randomUUID();
    const path = "/office/trips/" + id;
    await request(am, path + "/direct", {
      ...schedule,
      ...planned,
      passengers: 1,
      plate,
      driverId: driver.id,
    });
    const currentNumber = async () =>
      (await request(manager, "/office/trips?keyword=" + id)).items[0]
        .dispatchNo;
    const expected = "BLK27-" + plate + "-" + day + "-" + serial;
    assert.equal(await currentNumber(), expected);
    await request(manager, path + "/void", {
      version: 1,
      reason: "验证撤销留号",
    });
    assert.equal(await currentNumber(), expected);
  }
  console.log("超时标红、去重抄送、批量随车费用和撤销后同日流水号通过");
  // 两张表的显示偏好相互独立，刷新后隐藏列仍可参与筛选。
  await expect(m.locator(".ledger th").first()).toHaveText("发生日期");
  await expect(m.locator(".ledger th.editor")).toHaveCount(1);
  await button(m, "显示字段").click();
  await m.locator(".columns").getByLabel("备注").uncheck();
  await m.reload();
  await expect(m.locator(".ledger th.editor")).toHaveCount(1);
  await expect(m.locator(".ledger th.note")).toHaveCount(0);
  await m.getByRole("button", { name: /更多筛选/ }).click();
  await m.locator(".extra-filter").getByLabel("备注").fill(suffix);
  await m.getByLabel("最低金额").fill("200");
  await button(m, "查询").click();
  await expect(m.locator(".total")).toContainText("259.90");
  await button(m, "显示字段").click();
  await button(m, "全部显示").click();
  await expect(m.locator(".ledger th.note")).toHaveCount(1);
  await shot(m, "expense-filters");
  await m.setViewportSize({ width: 390, height: 844 });
  assert.ok(
    await m.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
  );
  await m.setViewportSize({ width: 1470, height: 940 });
  console.log("选车、司机、行程与费用页面通过");
  await side.getByText("党建工作", { exact: true }).click();
  await expect(m.locator(".branch-page")).toContainText("示例党支部");
  await m.mouse.move(5, 5);
  assert.ok((await m.locator(".branch-page").boundingBox()).width > 1000);
  await shot(m, "branch");
  await button(m, "编辑支部信息").click();
  await button(win, "从支部党员中选择").last().click();
  await win.getByLabel("搜索姓名或工号").fill(member.no);
  await win
    .locator(".org-results button")
    .filter({ hasText: member.no })
    .click();
  await expect(win.getByLabel("姓名", { exact: true }).last()).toHaveValue(
    "分项验收2",
  );
  await button(win, "取消").click();
  await side.getByText("组织生活", { exact: true }).click();
  await expect(m.locator(".office-panel")).toContainText(agenda.title);
  await filter(m);
  await expect(m.locator(".office-row")).toHaveCount(3);
  await shot(m, "party");
  assert.deepEqual(
    (await m.locator(".party-categories button").allTextContents())
      .map((t) => t.trim())
      .slice(0, 4),
    ["全部", "支委会会议", "主题党日", "党员大会"],
  );
  await button(m, "党课").click();
  await expect(m.locator(".office-row")).toHaveCount(1);
  await button(m, "发起会议").click();
  await expect(m.locator(".office-dialog select")).toHaveCount(1);
  await button(m, "取消").click();
  await side.getByText("支部党员", { exact: true }).click();
  await expect(m.locator(".party-sheet th")).toHaveCount(32);
  await expect(m.locator(".office-page h1")).toHaveText("支部党员");
  const person = m
    .locator(".party-sheet tbody tr")
    .filter({ hasText: member.no });
  await expect(person).toContainText("****0001");
  await button(person, "编辑").click();
  const edit = m.locator("dialog.office-dialog");
  await expect(edit.getByLabel("身份证号码")).toHaveValue("000000000000000001");
  await edit.getByLabel("职务", { exact: true }).fill("组织委员");
  await button(edit, "保存资料").click();
  await expect(person).toContainText("组织委员");
  await button(m, "录入支部党员").click();
  await button(edit, "从公司人员中选择").click();
  await edit.getByLabel("搜索姓名或工号").fill(manager.no);
  await edit
    .locator(".org-results button")
    .filter({ hasText: manager.no })
    .click();
  await expect(edit.getByLabel("员工工号")).toHaveValue(manager.no);
  await button(edit, "保存资料").click();
  await expect(m.locator(".party-sheet")).toContainText(manager.no);
  // 移除必须是名册管理者，过期版本和支委任职均阻止操作。
  await request(member, details + "/remove", { detailsVersion: 4 }, 403);
  await request(manager, details + "/remove", { detailsVersion: 3 }, 409);
  const committee = {
    ...branch,
    version: version + 1,
    officers: [
      ...branch.officers,
      {
        memberId: movedProfile.id,
        name: "分项验收2",
        team: "支部委员会",
        duty: "委员",
      },
    ],
  };
  await request(manager, branchRoute, committee);
  await request(manager, details + "/remove", { detailsVersion: 4 }, 409);
  await request(manager, branchRoute, { ...branch, version: version + 2 });
  await side.getByText("党员发展", { exact: true }).click();
  await expect(m.locator(".office-page h1")).toHaveText("党员发展");
  await expect(m.locator(".party-sheet")).toContainText(peer.no);
  await expect(m.locator(".party-sheet")).not.toContainText(member.no);
  await m.mouse.move(5, 5);
  await expect(m.getByText("保存资料成功", { exact: true })).toHaveCount(0);
  await shot(m, "roster");
  // 通过界面推进最后一阶段，并核对筛选及历史信息。
  const developing = m
    .locator(".party-sheet tbody tr")
    .filter({ hasText: peer.no });
  for (const label of ["入党积极分子", "发展对象", "预备党员"]) {
    const transfer = label === "预备党员";
    await button(
      developing,
      transfer ? "转为预备党员" : "新增培养记录",
    ).click();
    const identity = edit.getByRole("combobox", { name: "身份" });
    await expect(
      identity.locator("option").filter({ hasText: "正式党员" }),
    ).toHaveCount(0);
    if (!transfer) await identity.selectOption({ label });
    else await expect(identity).toHaveValue("PROBATION");
    await edit.getByLabel("记录日期").fill(date);
    await edit.getByLabel("培养记录", { exact: true }).fill("测试" + label);
    await button(edit, "保存记录").click();
    await expect(edit).toHaveCount(0);
    if (!transfer) await expect(developing).toContainText(label);
  }
  await expect(developing).toHaveCount(0);
  await side.getByText("支部党员", { exact: true }).click();
  await expect(developing).toContainText("预备党员");
  await button(developing, "历程").click();
  await expect(edit.locator("li")).toHaveCount(4);
  await button(edit.locator("footer"), "关闭").click();
  await filter(m);
  await expect(m.getByText("保存记录成功", { exact: true })).toHaveCount(0);
  await shot(m, "members");
  await m.setViewportSize({ width: 390, height: 844 });
  assert.ok(
    await m.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
  );
  await shot(m, "roster-mobile");
  await m.setViewportSize({ width: 1470, height: 940 });
  // 已转入人员移除后，不能重新暴露原发展档案，也不能沿旧链接修改。
  const retired = (await request(manager, "/office/members?keyword=" + peer.no))
    .items[0];
  await button(developing, "移除").click();
  await expect(edit).toContainText(peer.no);
  await button(edit, "确认移除").click();
  await expect(developing).toHaveCount(0);
  await request(
    manager,
    "/office/roster/members/" + retired.id,
    undefined,
    404,
  );
  assert.equal(
    (await request(manager, "/office/development?keyword=" + peer.no)).total,
    0,
  );
  const newProfile = randomUUID(),
    fresh = "/office/roster/development/" + newProfile;
  await request(manager, "/office/development/" + newProfile, {
    ...record,
    employeeNo: peer.no,
  });
  await request(
    manager,
    fresh + "/remove",
    { version: 2, detailsVersion: 1 },
    409,
  );
  await request(manager, fresh + "/remove", { version: 1, detailsVersion: 1 });
  await request(manager, fresh, undefined, 404);
  await request(
    manager,
    "/office/development/" + newProfile + "/records",
    { ...record, version: 1 },
    404,
  );
  await side.getByText("党务公开", { exact: true }).click();
  await button(m, "新增文件").click();
  const dlg = m.locator("dialog.office-dialog"),
    page = m.locator(".brief-editor");
  await expect(dlg).toHaveCount(0);
  await page.getByLabel("文件标题").fill("界面验收" + suffix);
  const text = page.getByRole("textbox", { name: "正文", exact: true });
  await text.click();
  await m.keyboard.type("段落一段落二");
  await m.keyboard.press("Control+a");
  await button(page, "加粗").click();
  await button(page, "斜体").click();
  // 逐项检查富文本工具栏应用字形，再按既有用例验证保存和重载。
  for (const font of [
    "fz-title",
    "fangsong-gb",
    "simhei",
    "kaiti-gb",
    "times-new",
    "simsun",
    "puhui",
  ]) {
    await page.getByLabel("字体", { exact: true }).selectOption(font);
    await expect(page.locator(".ql-font-" + font).first()).toBeVisible();
  }
  await page.getByLabel("字体", { exact: true }).selectOption("noto-serif");
  await page.getByLabel("字号").selectOption("20px");
  await page.getByLabel("段落样式").selectOption("2");
  await button(page, "居中").click();
  await expect(text.locator("h2.ql-align-center strong em")).toHaveCount(1);
  await m.keyboard.press("Home");
  for (let i = 0; i < 3; i++) await m.keyboard.press("ArrowRight");
  await text.evaluate((box, base64) => {
    const data = new DataTransfer();
    data.items.add(
      new File(
        [Uint8Array.from(atob(base64), (c) => c.charCodeAt(0))],
        "图片.png",
        { type: "image/png" },
      ),
    );
    box.dispatchEvent(
      new ClipboardEvent("paste", {
        clipboardData: data,
        bubbles: true,
        cancelable: true,
      }),
    );
  }, png);
  await expect(text.locator("img")).toHaveCount(1);
  await page.locator(".insert-image input").setInputFiles({
    name: "插图.png",
    mimeType: "image/png",
    buffer: Buffer.from(png, "base64"),
  });
  await expect(text.locator("img")).toHaveCount(2);
  await shot(m, "editor");
  await m.setViewportSize({ width: 390, height: 844 });
  assert.ok(
    await m.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
  );
  await m.setViewportSize({ width: 1470, height: 940 });
  await page.getByLabel("盖章文件").setInputFiles({
    name: "验收.pdf",
    mimeType: "application/pdf",
    buffer: Buffer.from(pdf, "base64"),
  });
  await page.getByLabel("附件（可选）").setInputFiles({
    name: "附件.png",
    mimeType: "image/png",
    buffer: Buffer.from(png, "base64"),
  });
  await button(page, "保存草稿").click();
  await expect(page).toHaveCount(0);
  await m.reload();
  await expect(m.locator(".office-panel")).toContainText("界面验收" + suffix);
  await button(
    m.locator(".office-row").filter({ hasText: "界面验收" + suffix }),
    "阅读全文",
  ).click();
  await expect(dlg.locator(".reading-body img")).toHaveCount(3);
  const rich = dlg.locator(".reading-body .ql-editor");
  await expect(rich).toHaveText("段落一段落二");
  await expect(rich.locator("h2.ql-align-center")).toHaveCount(1);
  await expect(rich.locator("strong em").first()).toBeVisible();
  await expect(rich.locator(".ql-font-noto-serif").first()).toHaveCSS(
    "font-size",
    "20px",
  );
  const article = (
    await request(manager, "/office/briefs?keyword=" + suffix)
  ).items.find((r) => r.title === "界面验收" + suffix);
  assert.deepEqual(article.offsets, [3, 3]);
  const imgs = dlg.locator(".flow-dialog-body img");
  await expect(imgs).toHaveCount(4);
  await imgs.last().scrollIntoViewIfNeeded();
  await expect
    .poll(() =>
      imgs.evaluateAll((nodes) => nodes.every((n) => n.naturalWidth > 0)),
    )
    .toBe(true);
  await dlg.locator(".flow-dialog-body").evaluate((el) => (el.scrollTop = 0));
  await shot(m, "document");
  await button(dlg.locator("footer"), "关闭").click();
  // 直接刷新编辑地址，二次保存旧图与原格式。
  const draftRow = m
    .locator(".office-row")
    .filter({ hasText: "界面验收" + suffix });
  await button(draftRow, "编辑").click();
  await expect(page.locator(".ql-editor img")).toHaveCount(2);
  await m.reload();
  await expect(page.locator("h2.ql-align-center img")).toHaveCount(2);
  await expect(page.locator(".ql-font-noto-serif").first()).toHaveCSS(
    "font-size",
    "20px",
  );
  await button(page, "保存草稿").click();
  await expect(page).toHaveCount(0);
  const readPath = "/office/briefs/" + article.id;
  const revision = await request(manager, readPath);
  assert.deepEqual(revision.offsets, [3, 3]);
  assert.equal(revision.stamps, 1);
  assert.equal(revision.pages, 1);
  await request(reader, readPath, undefined, 404);
  const e = await open(member, "party-briefs");
  await expect(e.locator(".office-panel")).toContainText(content);
  await expect(e.locator(".office-panel")).not.toContainText(
    "界面验收" + suffix,
  );
  await expect(button(e, "新增文件")).toHaveCount(0);
  await e.setViewportSize({ width: 390, height: 844 });
  assert.ok(
    await e.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
  );
  await shot(e, "mobile");
  await request(manager, readPath + "/publish", { version: revision.version });
  const published = await request(reader, readPath);
  assert.deepEqual(published.formats, revision.formats);
  await request(manager, readPath + "/withdraw", {
    version: published.version,
  });
  await request(reader, readPath, undefined, 404);
  await e.close();
  console.log(
    "页面转册与培养历程、独立编辑页、图片定位、排版重载及撤回检查通过",
  );
  // 首页禁用定位时不发请求。浏览器授予模拟坐标后，用受控天气响应检查网格精度与表情。
  const home = await open(manager, "home");
  await expect(home.locator("#workspace-greeting")).toContainText(
    "好！分项验收1",
  );
  await expect(home.locator(".greeting-meta time")).toContainText("月");
  await shot(home, "home");
  await manager.ctx.setGeolocation({ latitude: 36.018, longitude: 104.039 });
  await manager.ctx.grantPermissions(["geolocation"], { origin });
  await home.route("**/portal/home/weather?**", (route) => {
    assert.match(route.request().url(), /lat=360&lon=1040$/);
    return route.fulfill({
      json: { code: "OK", message: "模拟预报", data: "rain" },
    });
  });
  await button(home, "天气表情设置").click();
  await button(home, "开启定位天气").click();
  await expect(home.locator(".weather-pop")).toContainText("有雨");
  await button(home.locator(".weather-pop"), "关闭").click();
  await shot(home, "weather");
  await home.close();
  // 实际人员配置页面仅撤销一项，其他任职保持，原会话立即失效。
  const a = await open(admin, "roles");
  await button(a, "分配人员角色").click();
  const form = a
    .locator("dialog[open]")
    .filter({ has: a.locator(".office-grants") });
  await expect(form.locator(".office-grants select")).toHaveCount(7);
  await form.locator(".el-select").click();
  await form.locator(".el-select input").first().fill(member.no);
  await form
    .locator(".el-select-dropdown__item")
    .filter({ hasText: member.no })
    .first()
    .click();
  const choice = form
    .locator(".office-grants label")
    .filter({ hasText: "党务公开" })
    .locator("select");
  await expect(choice.locator("option:checked")).toHaveText("使用");
  await expect(form.locator(".selected-person")).toContainText(member.no);
  await expect(form.locator(".el-select-dropdown:visible")).toHaveCount(0);
  await choice.scrollIntoViewIfNeeded();
  await shot(a, "grants");
  await choice.selectOption({ label: "未授权" });
  await button(form, "保存角色").click();
  const confirm = a
    .locator("dialog[open]")
    .filter({ has: button(a, "确认并继续") });
  await confirm
    .locator("input[type=password]")
    .fill(cfg.IMS_PLATFORM_ADMIN_PASSWORD);
  await button(confirm, "确认并继续").click();
  await expect(form).toHaveCount(0);
  await request(member, "/office/briefs", undefined, 401);
  const next = await login(member.no, member.password);
  await request(next, "/office/briefs", undefined, 403);
  await request(next, "/office/events");
  assert.equal((await next.ctx.request.get(preview)).status(), 403);
  assert.equal((await manager.ctx.request.get(photo)).status(), 404);
  const currentPhoto =
    origin + "/api/v1/office/branch/" + (version + 3) + "/photos/1";
  assert.equal((await next.ctx.request.get(currentPhoto)).status(), 200);
  await grant(reader.id, ["PARTY_BRIEF_USE"]);
  const revoked = await login(reader.no, reader.password);
  assert.equal((await revoked.ctx.request.get(currentPhoto)).status(), 403);
  await request(revoked, "/office/briefs");
  assert.deepEqual(errors, []);
  console.log("浏览器导航、草稿保存、移动端、按项撤权及会话失效通过");
}
(async () => {
  browser = await chromium.launch({ channel: "chrome", headless: true });
  try {
    await main();
  } finally {
    await browser.close();
  }
})().catch((error) => {
  console.error(error.message, error.stack.split("\n").slice(-4).join("\n"));
  process.exitCode = 1;
});
