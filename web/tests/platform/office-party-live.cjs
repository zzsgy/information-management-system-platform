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
const sections = ["VEHICLE", "PARTY_EVENT", "PARTY_DEVELOPMENT", "PARTY_BRIEF"];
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
      name: "分项验收" + index,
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

/** 四个测试账号包括两位可并行派单的管理者、一名员工、平台 IT。 */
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
    peer = await employee(3, ["VEHICLE_MANAGE"]);
  const it = await request(admin, "/auth/me");
  for (const code of [...managerRoles, ...userRoles])
    assert.ok(!it.actions.includes("PLATFORM." + code));
  for (const name of ["vehicles", "trips", "events", "development", "briefs"]) {
    await request(manager, "/office/" + name);
    await request(member, "/office/" + name);
    if (!["vehicles", "trips"].includes(name))
      await request(peer, "/office/" + name, undefined, 403);
  }
  await grant(member.id, ["VEHICLE_USE", "VEHICLE_MANAGE"], 400);
  await request(member, "/office/vehicles");
  console.log("独立分项任职、跨项拒绝、双选回滚通过");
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
    ...period(-1, 60),
  };
  const trips = Array.from(
    { length: 3 },
    () => "/office/trips/" + randomUUID(),
  );
  for (const route of trips) await request(member, route, schedule);
  await request(manager, trips[0] + "/cancel", { version: 1 }, 404);
  const dispatch = { plate, driver: "验收司机", version: 1 };
  await request(member, trips[0] + "/dispatch", dispatch, 403);
  const results = await Promise.all(
    [manager, peer].map(async (s, i) => {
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
  await request(manager, done + "/return", { version: 2 });
  await request(manager, pending + "/reject", {
    version: 1,
    reason: "行程变更",
  });
  await request(member, trips[2] + "/cancel", { version: 1 });
  await request(manager, car, { ...vehicle, seats: 4, version: 1 });
  const extra = "/office/trips/" + randomUUID();
  await request(manager, extra, { ...schedule, destination: "行政服务中心" });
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
  // 从侧栏切换分组，再通过对话框真实保存草稿并刷新验证。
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
  await side.getByText("党建工作", { exact: true }).click();
  await expect(m.locator(".office-panel")).toContainText(agenda.title);
  await filter(m);
  await expect(m.locator(".office-row")).toHaveCount(3);
  await shot(m, "party");
  await side.getByText("党员发展", { exact: true }).click();
  await expect(m.locator(".office-panel")).toContainText(member.no);
  await side.getByText("党建简报", { exact: true }).click();
  await button(m, "撰写简报").click();
  const dlg = m.locator("dialog.office-dialog");
  await dlg.getByLabel("简报标题").fill("界面验收" + suffix);
  await dlg.getByLabel("正文").fill("草稿内容");
  await button(dlg, "保存草稿").click();
  await expect(dlg).toHaveCount(0);
  await m.reload();
  await expect(m.locator(".office-panel")).toContainText("界面验收" + suffix);
  const e = await open(member, "party-briefs");
  await expect(e.locator(".office-panel")).toContainText(content);
  await expect(e.locator(".office-panel")).not.toContainText(
    "界面验收" + suffix,
  );
  await expect(button(e, "撰写简报")).toHaveCount(0);
  await e.setViewportSize({ width: 390, height: 844 });
  assert.ok(
    await e.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
  );
  await shot(e, "mobile");
  await e.close();
  // 实际人员配置页面仅撤销一项，其他任职保持，原会话立即失效。
  const a = await open(admin, "roles");
  await button(a, "分配人员角色").click();
  const form = a
    .locator("dialog[open]")
    .filter({ has: a.locator(".office-grants") });
  await expect(form.locator(".office-grants select")).toHaveCount(4);
  await form.locator(".el-select").click();
  await form.locator(".el-select input").first().fill(member.no);
  await form
    .locator(".el-select-dropdown__item")
    .filter({ hasText: member.no })
    .first()
    .click();
  const choice = form.locator(".office-grants select").last();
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
