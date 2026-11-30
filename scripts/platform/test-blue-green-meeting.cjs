"use strict";
// 只在已准备好的回环隔离实例运行。用真实编辑器、会话和两份 JAR 重现跨版本自动保存。
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const { promisify } = require("node:util");
const { execFile } = require("node:child_process");
const { setTimeout: delay } = require("node:timers/promises");
const { chromium } = require("../../web/node_modules/@playwright/test");
const base = "https://127.0.0.1:19375";
const [directory, target, meeting] = process.argv.slice(2);

async function verify() {
  if (
    process.env.IMS_SLOT_QA !== "yes" ||
    !/^[a-f0-9]{40}$/.test(target) ||
    !/^[a-f0-9-]{36}$/.test(meeting)
  )
    throw Error("请指定隔离验收目录、准备好的候选版本及测试会议 ID");
  const old = fs.readFileSync(path.join(directory, "active"), "utf8").trim();
  assert.notEqual(old, target);
  const browser = await chromium.launch({
    executablePath: process.env.IMS_SLOT_QA_BROWSER,
    headless: true,
  });
  try {
    const context = await browser.newContext({ ignoreHTTPSErrors: true });
    const login = await context.request.post(base + "/api/v1/auth/login", {
      data: {
        loginName: process.env.IMS_SLOT_QA_USER,
        password: process.env.IMS_SLOT_QA_PASSWORD,
      },
    });
    assert.equal(login.status(), 200);
    assert.equal(login.headers()["x-ims-revision"], old);
    const cookie = async () =>
      (await context.cookies(base)).find((item) => item.name === "IMS_SESSION")
        .value;
    const originalSession = await cookie();
    const page = await context.newPage();
    await page.goto(base + "/platform.html#/meetings?id=" + meeting);
    const editor = page.getByRole("textbox", { name: "会议决议", exact: true });
    await editor.waitFor();
    const note = "蓝绿切换验收 " + Date.now();
    const asset = await page
      .locator("script[type=module][src]")
      .first()
      .getAttribute("src");
    const assetBytes = await (await context.request.get(base + asset)).body();
    let release;
    const hold = new Promise((resolve) => {
      release = resolve;
    });
    let writes = 0;
    // 只延迟请求，不伪造响应。切换后由浏览器向原 HTTPS 地址发出真实 PUT。
    await page.route("**/live-decisions", async (route) => {
      writes++;
      await hold;
      await route.continue();
    });
    const queued = page.waitForRequest((request) =>
      request.url().endsWith("/live-decisions"),
    );
    await editor.fill(note);
    await queued;
    const switched = promisify(execFile)(
      "powershell.exe",
      [
        "-NoProfile",
        "-Command",
        "$ErrorActionPreference='Stop'; $slotRoot=$env:IMS_QA_DIRECTORY; . $env:IMS_QA_SWITCH; Switch-PlatformRelease $env:IMS_QA_REVISION",
      ],
      {
        env: {
          ...process.env,
          IMS_QA_DIRECTORY: directory,
          IMS_QA_SWITCH: path.join(__dirname, "blue-green.ps1"),
          IMS_QA_REVISION: target,
        },
      },
    );
    let done = false;
    const switching = switched.finally(() => {
      done = true;
    });
    let probes = 0;
    const sessions = (async () => {
      while (!done) {
        assert.equal(
          (await context.request.get(base + "/api/v1/auth/me")).status(),
          200,
        );
        probes++;
        await delay(100);
      }
    })();
    try {
      await Promise.all([switching, sessions]);
      const result = page.waitForResponse((response) =>
        response.url().endsWith("/live-decisions"),
      );
      release();
      const write = await result;
      assert.equal(write.status(), 200);
      assert.equal(write.headers()["x-ims-revision"], target);
      await page.getByText("已保存", { exact: true }).waitFor();
      assert.equal(writes, 1);
      assert.equal(await cookie(), originalSession);
      assert.deepEqual(
        await (await context.request.get(base + asset)).body(),
        assetBytes,
      );
      await page.reload();
      await editor.waitFor();
      assert.equal(await editor.innerText(), note);
      console.log(
        "已验证旧页单次自动保存、新版回读、登录会话和旧网页资源。会话探测通过 " +
          probes +
          " 次。",
      );
    } finally {
      release();
    }
  } finally {
    await browser.close();
  }
}

verify().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
