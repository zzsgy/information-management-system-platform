import { expect, test, type APIRequestContext } from "@playwright/test";
import { readFileSync } from "node:fs";
import type { MeetingDetail } from "../../src/platform/meeting";

const config = JSON.parse(readFileSync(process.env.IMS_PLATFORM_TEST_CONFIG!, "utf8"));

/** 发起人和受邀员工用各自的会话，沿用会议导出验收的隔离账号。 */
async function login(client: APIRequestContext, loginName: string) {
  const response = await client.post("/api/v1/auth/login", {
    data: { loginName, password: config.IMS_PLATFORM_ADMIN_PASSWORD },
  });
  expect(response.ok()).toBeTruthy();
  return (await (await client.get("/api/v1/auth/me")).json()).data;
}

test("名单读取失败后可继续选人，参会回复丢失响应时回查且保留协调草稿", async ({ page, request }) => {
  const organizer = await login(request, config.IMS_PLATFORM_ADMIN_NO);
  const { user } = await login(page.request, config.IMS_MEETING_EXPORT_INVITEE_NO);
  const headers = { "X-CSRF-Token": organizer.csrfToken };
  const start = Date.now() + 165 * 86400000;
  const meeting = await request.post("/api/v1/meetings", {
    headers,
    data: {
      subject: "受邀回复与协调验收", description: "隔离验收临时地点", roomId: null, kind: "ORDINARY",
      startsAt: new Date(start).toISOString(), endsAt: new Date(start + 1800000).toISOString(),
      attendeeIds: [user.id], materialTypes: ["REPORT", "COORDINATION", "WEEKLY_PLAN"],
      shareAll: false, trackFollowUp: false,
    },
  });
  const body = await meeting.json();
  expect(meeting.ok(), body.message).toBeTruthy();
  const path = "/api/v1/meetings/" + body.data.id;
  try {
    await page.goto("/#/meetings?id=" + body.data.id);
    const form = page.locator("#meeting-material-COORDINATION");
    await form.getByRole("button", { name: /添加协调事宜/ }).click();
    const subject = form.getByLabel("具体事宜 第 1 行");
    await subject.fill("对接进度");
    await form.getByLabel("期望结果 第 1 行").fill("完成复核");
    const people = "**/meetings/people?*";
    let reads = 0;
    await page.route(people, route => {
      reads++;
      return route.abort("connectionreset");
    });
    await form.getByLabel("配合部门 第 1 行").selectOption(user.departmentId);
    const picker = form.getByRole("combobox", { name: "责任人 第 1 行" });
    const retry = form.getByRole("button", { name: "重新加载责任人" });
    await expect(retry).toBeVisible();
    await expect(picker).toBeEnabled();
    expect(reads).toBe(2);
    const submit = form.getByRole("button", { name: "提交协调事宜" });
    await submit.click();
    await expect(form).toContainText("第 1 行责任人名单加载失败");

    // 第一次请求未送达，员工主动再提交时让服务端完成写入，但中断浏览器接收响应。
    let writes = 0;
    await page.route("**" + path + "/reply", async route => {
      writes++;
      if (writes === 2) expect((await route.fetch()).ok()).toBeTruthy();
      await route.abort("connectionreset");
    });
    const reply = page.locator("#meeting-reply");
    const accept = reply.getByRole("button", { name: "参加", exact: true });
    await accept.click();
    await expect(reply.getByRole("alert")).toContainText("服务器当前记录为「未回复」");
    expect(writes).toBe(1);
    await accept.click();
    await expect(reply.getByRole("status")).toContainText("已参加，协调事宜尚未提交");
    expect(writes).toBe(2);
    await expect(subject).toHaveValue("对接进度");

    await page.unroute(people);
    await retry.click();
    await picker.click();
    await page.getByRole("option").filter({ hasText: "· " + config.IMS_MEETING_EXPORT_INVITEE_NO }).click();
    await submit.click();
    await expect(form.getByRole("status")).toContainText("已提交");
    const saved: MeetingDetail = (await (await request.get(path)).json()).data;
    const attendee = saved.attendees.find(person => person.userId === user.id);
    expect(attendee?.reply).toBe("ACCEPTED");
    const material = attendee?.materials?.find(item => item.kind === "COORDINATION");
    expect(material?.data.rows?.[0].assigneeId).toBe(user.id);
  } finally {
    const cancelled = await request.post(path + "/cancel", { headers, data: { reason: "隔离验收结束" } });
    expect(cancelled.ok()).toBeTruthy();
  }
});
