import { test, expect, chromium, type Page } from "@playwright/test";
import { readFileSync, mkdirSync, mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { resolve } from "node:path";

/** 口令仅从用户专有配置读取，不出现在测试数据快照或日志里。 */
const config = JSON.parse(
  readFileSync(process.env.IMS_PLATFORM_TEST_CONFIG!, "utf8"),
);
/** 截图只覆盖非秘密页面，单独保存在被忽略的验收目录。 */
const screenshots = resolve("platform-test-results/screenshots");
mkdirSync(screenshots, { recursive: true });

/** 通过真实表单登录，不注入 localStorage 或绕过服务端会话。 */
async function signIn(page: Page) {
  await page.goto("/");
  await page
    .getByLabel("工号或姓名", { exact: true })
    .fill(config.IMS_PLATFORM_ADMIN_NO);
  await page
    .getByLabel("登录密码", { exact: true })
    .fill(config.IMS_PLATFORM_ADMIN_PASSWORD);
  await page.getByRole("button", { name: "登录工作台" }).click();
  await expect(page).toHaveURL(/#\/home$/);
  await expect(
    page.getByRole("heading", { name: /好！平台管理员/ }),
  ).toBeVisible();
}

test("同一浏览器跨标签页保留登录，正常退出 Edge 再打开须重新登录", async ({ baseURL }) => {
  const userData = mkdtempSync(resolve(tmpdir(), "ims-browser-session-"));
  const options = { channel: "msedge", headless: true, baseURL, ignoreHTTPSErrors: true };
  try {
    const browser = await chromium.launchPersistentContext(userData, options);
    try {
      const first = await browser.newPage();
      await signIn(first);
      const cookie = (await browser.cookies(baseURL)).find(item => item.name === "IMS_SESSION");
      expect(cookie?.expires).toBe(-1);
      const second = await browser.newPage();
      await first.close();
      await second.goto("/");
      await expect(second.getByRole("heading", { name: /好！平台管理员/ })).toBeVisible();
      await second.reload();
      expect((await second.request.get("/api/v1/auth/me")).status()).toBe(200);
    } finally {
      await browser.close();
    }
    const reopened = await chromium.launchPersistentContext(userData, options);
    try {
      expect((await reopened.cookies(baseURL)).some(item => item.name === "IMS_SESSION")).toBe(false);
      expect((await reopened.request.get("/api/v1/auth/me")).status()).toBe(401);
      const page = await reopened.newPage();
      await page.goto("/");
      await expect(page.getByRole("button", { name: "登录工作台" })).toBeVisible();
    } finally {
      await reopened.close();
    }
  } finally {
    rmSync(userData, { recursive: true, force: true, maxRetries: 4 });
  }
});

/** 原生对话框的再验证走真实后端，取消和关闭都不能产生写入。 */
async function verify(page: Page) {
  const dialog = page
    .getByRole("dialog")
    .filter({ has: page.getByRole("heading", { name: "验证本人身份" }) });
  await expect(dialog).toBeVisible();
  await dialog
    .getByLabel("本人登录密码")
    .fill(config.IMS_PLATFORM_ADMIN_PASSWORD);
  await dialog.getByRole("button", { name: "确认并继续" }).click();
}

test("管理侧栏保留选中底色，业务数据接入旧链接回到首页", async ({ page }) => {
  await signIn(page);
  const apps = page.getByRole("navigation", { name: "我的应用" });
  await page.getByRole("link", { name: "系统设置", exact: true }).click();
  const settings = page.getByRole("navigation", { name: "系统设置", exact: true });
  await expect(apps).toHaveCount(0);
  await expect(settings.getByRole("link", { name: "设置概览" })).toHaveAttribute("aria-current", "page");
  await expect(page.getByRole("heading", { name: "业务职责交接" })).toBeVisible();
  const main = page.getByRole("main");
  const quick = main.getByRole("searchbox", { name: "搜索管理功能" });
  await quick.fill("转岗");
  await expect(main.getByRole("link", { name: /员工异动/ })).toHaveAttribute("href", "#/personnel");
  await quick.fill("在途审批改派");
  await expect(main.getByRole("link", { name: "在途审批改派", exact: true })).toHaveAttribute("href", "#/approval-handover");
  await quick.fill("职责与交接");
  await main.getByRole("link", { name: /^职责与交接/ }).click();
  await expect(settings.getByRole("link", { name: "职责与交接" })).toHaveAttribute("aria-current", "page");
  await expect(main.getByRole("heading", { name: "业务职责分工" })).toBeVisible();
  await expect(main.getByRole("link", { name: /通用审批改派\s*\d+/ })).toHaveAttribute("href", "#/approval-handover");
  await main.getByRole("button", { name: /查看\s*IT 管理员名单/ }).click();
  await expect(main.getByRole("region", { name: "人员名单" }).getByRole("link").first()).toBeVisible();
  await settings.getByRole("link", { name: "授权变更记录" }).click();
  await expect(main.getByRole("heading", { name: "授权变更记录" })).toBeVisible();
  await expect(main.locator(".grant-history .filters .confirmed-date-field")).toHaveCount(2);
  const historyWidth = await main.locator(".grant-history").evaluate(el => el.clientWidth);
  await expect(main.getByText(/没有匹配的授权变更|共 \d+ 条 · 第 1 页/)).toBeVisible();

  // 仅在管理员持有公盘授权管理和访问权时，核查诊断入口和两种查询方式。
  const profile = (await (await page.request.get("/api/v1/auth/me")).json()).data;
  const diagnosis = settings.getByRole("link", { name: "公盘权限诊断" });
  if (profile.actions.includes("DRIVE.ROLES_MANAGE") && profile.actions.includes("DRIVE.ACCESS")) {
    await diagnosis.click();
    await expect(main.getByRole("heading", { name: "公盘权限诊断" })).toBeVisible();
    await expect(main.getByRole("form", { name: "查找公盘资源" })).toBeVisible();
    expect(await main.locator(".diagnosis").evaluate(el => el.clientWidth)).toBeGreaterThanOrEqual(historyWidth * 0.9);
    await main.getByRole("button", { name: "按员工核对" }).click();
    await expect(main.getByRole("button", { name: "按员工核对" })).toHaveAttribute("aria-pressed", "true");
    await main.getByRole("button", { name: "可查看人员" }).click();
    await expect(main.getByRole("button", { name: "可查看人员" })).toHaveAttribute("aria-pressed", "true");
  } else {
    await expect(diagnosis).toHaveCount(0);
  }
  await settings.getByRole("link", { name: "设置概览" }).click();
  await page.getByRole("main").getByRole("link", { name: "需要改派", exact: false }).click();
  await expect(page.getByRole("button", { name: "需要改派" })).toHaveAttribute("aria-pressed", "true");
  await page.getByRole("link", { name: "系统设置", exact: true }).click();
  const people = settings.getByRole("link", { name: "员工账号", exact: true });
  await people.click();
  await expect(people).toHaveAttribute("aria-current", "page");
  await expect(people).toHaveCSS("box-shadow", "none");
  await expect(people).not.toHaveCSS("background-color", "rgba(0, 0, 0, 0)");
  await expect(settings.getByRole("link", { name: "员工导入" })).toBeVisible();
  await expect(apps.getByRole("link", { name: "业务数据接入" })).toHaveCount(0);

  await expect(settings.getByRole("link", { name: "生产中心", exact: true })).toHaveCount(0);
  await expect(settings.getByRole("link", { name: "技术文库管理" })).toHaveCount(0);
  await expect(settings.getByRole("link", { name: "运行监控" })).toHaveCount(0);
  await page.getByRole("link", { name: "返回工作台", exact: true }).click();
  await apps.getByRole("link", { name: "技术文库", exact: true }).click();
  await apps.getByRole("link", { name: "技术文库管理" }).click();
  await expect(page.getByRole("heading", { name: "技术文库管理" })).toBeVisible();
  await expect(page.getByRole("button", { name: "建议回音壁" })).toHaveCount(0);
  await page.getByRole("link", { name: "系统设置", exact: true }).click();
  await settings.getByRole("link", { name: "员工异动" }).click();
  await page.getByRole("button", { name: "员工离职", exact: true }).click();
  await expect(page.getByRole("heading", { name: "员工异动" })).toBeVisible();
  await page.getByRole("link", { name: "返回工作台", exact: true }).click();
  await expect(apps).toBeVisible();

  await page.goto("/platform.html#/data-intake");
  await expect(apps.getByRole("link", { name: "首页", exact: true })).toHaveAttribute("aria-current", "page");
  await expect(page.getByRole("heading", { name: /好！平台管理员/ })).toBeVisible();
  await page.setViewportSize({ width: 390, height: 844 });
  await page.getByRole("button", { name: "打开左侧导航" }).click();
  const menu = page.getByRole("dialog", { name: "系统导航" });
  await expect(menu.getByRole("link", { name: "业务数据接入" })).toHaveCount(0);
  await menu.getByRole("link", { name: "生产中心", exact: true }).click();
  await expect(page.getByRole("heading", { name: "生产中心", exact: true })).toBeVisible();
  await page.getByRole("link", { name: "系统设置", exact: true }).click();
  await page.getByRole("button", { name: "打开左侧导航" }).click();
  await expect(menu.getByRole("link", { name: "技术文库管理", exact: true })).toHaveCount(0);
  await expect(menu.getByRole("link", { name: "百林社区", exact: true })).toHaveCount(0);
  await menu.getByRole("link", { name: "组织审批职责", exact: true }).click();
  await expect(page.getByRole("heading", { name: "组织审批职责", exact: true })).toBeVisible();
});

test("首页社区与技术文库双栏展示，排行可进入文章点赞", async ({ page }) => {
  await signIn(page);
  const community = page.getByRole("region", { name: "百林社区", exact: true });
  const library = page.getByRole("region", { name: "技术文库", exact: true });
  const publicData = async (path: string) => {
    const response = await page.request.get("/api/v1/" + path);
    expect(response.ok()).toBeTruthy();
    return (await response.json()).data as { id: string; title: string; participantCount?: number }[];
  };
  const posts = await publicData("community/headlines");
  const articles = await publicData("technical-library/popular");
  expect(posts.length).toBeLessThanOrEqual(5);
  expect(articles.length).toBeLessThanOrEqual(5);
  await expect(community.getByRole("listitem")).toHaveCount(posts.length);
  await expect(library.getByRole("listitem")).toHaveCount(articles.length);
  for (const [index, article] of articles.entries()) {
    const row = library.getByRole("listitem").nth(index);
    await expect(row.getByRole("link")).toHaveAttribute("href", "#/technical-library?article="+article.id);
    await expect(row).toContainText(article.title);
    await expect(row).toContainText(article.participantCount+" 人互动");
  }
  const left = (await community.boundingBox())!, right = (await library.boundingBox())!;
  const news = (await page.locator(".workspace-news").boundingBox())!;
  expect(Math.abs(right.x - news.x)).toBeLessThan(2);
  expect(Math.abs(right.y - left.y)).toBeLessThan(2);
  expect(right.x).toBeGreaterThan(left.x);
  await page.locator(".workspace-feeds").screenshot({ path: resolve(screenshots, "workspace-community-library.png") });
  if (articles.length) {
    await library.getByRole("listitem").first().getByRole("link").click();
    await expect(page.getByRole("heading", { level: 2, name: articles[0].title, exact: true })).toBeVisible();
    // 宽屏文章与侧栏之间只留网格栏距，防止正文二次居中重新产生大块空白。
    await page.setViewportSize({ width: 2048, height: 900 });
    await expect(page.getByRole("separator", { name: "调整文库目录宽度" })).toHaveAttribute("aria-valuenow", "256");
    const paper = (await page.locator(".tech-paper").boundingBox())!;
    const catalog = (await page.locator(".tech-catalog").boundingBox())!;
    const columnGap = await page.locator(".tech-layout").evaluate(el => parseFloat(getComputedStyle(el).columnGap));
    expect(Math.abs(paper.x - catalog.x - catalog.width - columnGap)).toBeLessThan(2);
    const toc = page.locator(".tech-outline");
    if (await toc.count()) {
      const outline = (await toc.boundingBox())!;
      expect(Math.abs(outline.x - paper.x - paper.width - columnGap)).toBeLessThan(2);
      expect(outline.width).toBeGreaterThan(200);
    }
    for (const name of (await toc.count()) ? ["文库目录", "本文目录"] : ["文库目录"]) {
      const grip = page.getByRole("separator", { name: "调整" + name + "宽度" });
      await grip.scrollIntoViewIfNeeded();
      const box = (await grip.boundingBox())!;
      const initial = Number(await grip.getAttribute("aria-valuenow"));
      const x = box.x + box.width / 2, y = box.y + 20;
      await page.mouse.move(x, y);
      await page.mouse.down();
      await page.mouse.move(x + (name === "文库目录" ? 64 : -64), y);
      await page.mouse.up();
      await expect(grip).toHaveAttribute("aria-valuenow", String(initial + 64));
      await expect.poll(async () => (await page.locator(".tech-paper").boundingBox())!.width).toBeCloseTo(paper.width - 64, 0);
      await page.getByRole("button", { name: "收起" + name }).click();
      await expect(page.getByRole("navigation", { name, exact: true })).toBeHidden();
      await expect.poll(async () => (await page.locator(".tech-paper").boundingBox())!.width).toBeGreaterThan(paper.width);
      await page.getByRole("button", { name: "展开" + name }).click();
      await expect(grip).toHaveAttribute("aria-valuenow", String(initial + 64));
      for (let i = 0; i < 4; i++) await grip.press(name === "文库目录" ? "ArrowLeft" : "ArrowRight");
      await expect(grip).toHaveAttribute("aria-valuenow", String(initial));
    }
    const like = page.getByRole("button", { name: /^(已点赞|点赞) \d+$/ });
    const original = await like.getAttribute("aria-pressed");
    await like.click();
    await expect(like).toHaveAttribute("aria-pressed", original === "true" ? "false" : "true");
    await like.click();
    await expect(like).toHaveAttribute("aria-pressed", original!);
    await page.getByRole("link", { name: "返回工作台", exact: true }).click();
  }
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(library).toBeVisible();
  const mobileLeft = (await community.boundingBox())!, mobileRight = (await library.boundingBox())!;
  expect(mobileRight.y).toBeGreaterThanOrEqual(mobileLeft.y + mobileLeft.height);
  expect(mobileRight.x + mobileRight.width).toBeLessThanOrEqual(391);
});

test("技术文库共用公告工具栏，贴纸与段落格式随工作稿恢复",async ({page})=>{
  await signIn(page);
  await page.goto("/#/technical-library?mode=write");
  const editor=page.getByRole("textbox",{name:"正文",exact:true});
  await page.getByLabel("文章标题").fill("设备点检说明");
  await editor.fill("检查项目");
  await editor.press("Control+a");
  const toolbar=page.getByRole("toolbar",{name:"正文格式"});
  await toolbar.getByLabel("字号",{exact:true}).selectOption("16pt");
  await toolbar.getByLabel("首行缩进").selectOption("2em");
  await editor.press("Control+End");
  await toolbar.getByRole("button",{name:/表情/}).click();
  await page.getByRole("button",{name:"社区贴纸"}).click();
  await page.getByRole("button",{name:"插入贴纸收到啦"}).click();
  await page.getByRole("button",{name:"保存草稿"}).click();
  await expect(page).toHaveURL(/mode=edit&edit=/);
  await page.reload();
  await page.getByRole("button",{name:"预览",exact:true}).click();
  const preview=page.locator(".hub-preview");
  await expect(preview.locator(".community-sticker")).toBeVisible();
  await expect(preview.locator(".ql-editor > p")).toHaveCSS("text-indent","34px");
});

test("技术文库导入本地配图，保存到私稿后刷新仍可阅读", async ({page}) => {
  await signIn(page);
  await page.getByRole("navigation",{name:"我的应用"}).getByRole("link",{name:"技术文库",exact:true}).click();
  await page.getByRole("link",{name:"导入文档",exact:true}).click();
  const input=page.getByLabel("选择文档和配图");
  const draft={name:"图文阅读.md",mimeType:"text/markdown",buffer:Buffer.from("## 设备图\n\n![设备图][figure]\n\n[figure]: ./figure.png\n\n~~~md\n![代码示例](sample.png)\n~~~")};
  await input.setInputFiles(draft);
  await expect(page.getByRole("alert").filter({hasText:"未能匹配配图"})).toBeVisible();
  const image={name:"figure.png",mimeType:"image/png",buffer:Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGMwntkBAAJXAVWh+1pDAAAAAElFTkSuQmCC","base64")};
  await input.setInputFiles([draft,image]);
  const preview=page.locator(".hub-preview");
  await expect(preview.getByRole("heading",{name:"设备图"})).toBeVisible();
  await expect(preview.locator("img")).toHaveCount(1);
  await page.getByRole("button",{name:"保存草稿"}).click();
  await expect(page.getByRole("status").filter({hasText:"草稿已保存"})).toBeVisible();
  await expect(page).toHaveURL(/mode=edit&edit=/);
  await page.reload();
  await page.getByRole("button",{name:"预览",exact:true}).click();
  await expect.poll(()=>preview.locator("img").evaluate(img=>(img as HTMLImageElement).naturalWidth)).toBe(1);
});

test("生产经营大屏按车间汇总，不在普通页面加载管理台账", async ({ page }) => {
  await signIn(page);
  const restricted: string[] = [];
  page.on("request", request => {
    if (/\/production\/(alarms|leader)\b/.test(request.url())) restricted.push(request.url());
  });
  await page.goto("/#/production/dashboard");
  const board = page.getByRole("region", { name: "车间跟踪" });
  await expect(board).toBeVisible();
  await expect(page.locator(".production-board")).not.toContainText(/设备报警|上限|下限|提示音/);
  await expect(page.getByRole("navigation", { name: "生产大屏视图" }).getByRole("button")).toHaveText(["经营总览", "生产明细", "历史批次", "异常预警"]);
  const shops = board.getByRole("button");
  await expect(shops).toHaveCount(2);
  for (const shop of await shops.all()) {
    const total = Number(await shop.locator(".shop-title b").textContent());
    const counts = await shop.locator(".shop-counts strong").allTextContents();
    expect(counts.map(Number).reduce((sum, count) => sum + count, 0)).toBe(total);
    await shop.click();
    await expect(shop).toHaveAttribute("aria-pressed", "true");
  }
  const batch = page.locator(".production-board .batch-link").first();
  if (await batch.isVisible()) {
    await batch.click();
    const detail = page.getByRole("dialog");
    await expect(detail).toBeVisible();
    await expect(detail).not.toContainText(/报警|预警|上限|下限/);
  }
  expect(restricted).toEqual([]);
});

test("领导总览模拟转交、反馈与结束不写入正式业务", async ({page}) => {
  await signIn(page);
  const writes:string[]=[];
  page.on("request", request=>{
    if(request.url().includes("/production/") && request.method()!=="GET")writes.push(request.url());
  });
  await page.goto("/#/production/dashboard");
  const loaded=page.waitForResponse(r=>r.url().endsWith("/production/leader/overview"));
  await page.getByRole("button",{name:"领导总览"}).click();
  expect((await loaded).status()).toBe(200);
  const wall=page.getByRole("main",{name:"领导经营总览"});
  const click=async(name:string)=>wall.getByRole("button",{name,exact:true}).click();
  await expect(wall.getByRole("button",{name:"转交跟进"})).toHaveCount(0);
  await click("模拟演示");
  await page.getByRole("button",{name:"预警跟进",exact:true}).click();
  await expect(wall).toContainText("本批 ↑ 偏高");
  await click("查看详情");
  await click("记录电话联系");
  await expect(wall).toContainText("未生成待办");
  await click("转交跟进");
  await click("确认转交");
  await wall.locator(".wall-case").click();
  await wall.locator("textarea").fill("已完成现场核对");
  await click("模拟主办人反馈");
  await wall.locator(".wall-case").click();
  await click("确认结束");
  await expect(wall).toContainText("7 条 · 6 组");
  await click("重置演示");
  await expect(wall).toContainText("8 条 · 7 组");
  await click("退出模拟");
  await expect(wall).not.toContainText("SIM-HR-006");
  expect(writes).toEqual([]);
});

test("领导总览模拟演示可查看 MaXtar 35 HPR 的 40 批历史记录和分工序趋势", async ({page}) => {
  await signIn(page);
  await page.goto("/#/production/dashboard?view=trend");
  const trend = page.getByRole("region",{name:"跨批次趋势"});
  const columns = trend.getByRole("button",{name:/^查看批次 SIM-/});
  const limit = trend.getByLabel("批次范围",{exact:true});
  const click = (name:string) => page.getByRole("button",{name,exact:true}).click();
  const writes:string[]=[];
  page.on("request", req=>{
    if(req.url().includes("/production/") && req.method()!=="GET") writes.push(req.url());
  });
  await click("模拟演示");
  await expect(trend.getByLabel("产品与工艺版本").locator("option:checked")).toHaveText("MaXtar 35 HPR · V1");
  await expect(columns).toHaveCount(10);
  await expect(columns.last()).toHaveAccessibleName("查看批次 SIM-261228");
  await columns.last().click();
  await click("本批记录");
  const record = page.getByRole("dialog",{name:"本批记录"});
  await expect(record).toContainText("手工补录");
  await expect(record).toContainText("483 min");
  await click("关闭 ×");
  await trend.getByLabel("数据来源").selectOption("HISTORY");
  await limit.selectOption("30");
  await expect(columns).toHaveCount(30);
  await expect(columns.first()).toHaveAccessibleName("查看批次 SIM-261031");
  await limit.selectOption("40");
  await expect(columns).toHaveCount(40);
  await expect(columns.first()).toHaveAccessibleName("查看批次 SIM-261011");
  const plot = trend.locator(".pm-plot-window");
  const openPicker = () => trend.getByRole("button",{name:/选择子项/}).click();
  const picker = page.getByRole("dialog",{name:"选择监测子项"});
  const items = picker.locator("tbody");
  const extra = items.getByRole("checkbox",{checked:false}).first();
  // 调整宽度后等图表完成重排，再检查所有批次可见且间隔显示的批号不相交。
  for (const [width,height] of [[1366,768],[1920,1080]]) {
    await page.setViewportSize({width,height});
    await expect.poll(() => plot.evaluate(el=>{
      const bounds=el.getBoundingClientRect();
      const inside=(element:Element)=>{
        const {left,right,width,height}=element.getBoundingClientRect();
        return width>0 && height>0 && left>=bounds.left && right<=bounds.right;
      };
      const buttons=Array.from(el.querySelectorAll(".pm-columns button"));
      const labels=Array.from(el.querySelectorAll(".pm-x"));
      return {
        overflow:el.scrollWidth-el.clientWidth,
        visible:buttons.filter(inside).length,
        points:Array.from(el.querySelectorAll(".pm-dot")).filter(inside).length,
        spaced:labels.length>2 && labels.length<buttons.length && labels.every((label,i)=>
          inside(label) && (!i || labels[i-1].getBoundingClientRect().right<=label.getBoundingClientRect().left)),
      };
    })).toEqual({overflow:0,visible:40,points:120,spaced:true});
    await expect(columns.first().locator(".pm-x")).toContainText("SIM-261011");
    await expect(columns.last().locator(".pm-x")).toContainText("SIM-261228");
    await openPicker();
    await expect(items.getByRole("checkbox")).toHaveCount(11);
    await expect(items.getByRole("checkbox",{checked:true})).toHaveCount(3);
    // 复选框和单项按钮同行，表格和弹窗都不需要横向滚动。
    expect(await picker.evaluate(el=>{
      const table=el.querySelector("table")!;
      return el.scrollWidth<=el.clientWidth && table.offsetWidth<=table.parentElement!.clientWidth &&
        Array.from(table.tBodies[0].rows).every(row=>{
          const box=row.querySelector("input")!.getBoundingClientRect();
          const action=row.querySelector("button")!.getBoundingClientRect();
          return row.offsetHeight<=64 && box.right<action.left && box.top<action.bottom && action.top<box.bottom;
        });
    })).toBe(true);
    await extra.check();
    await click("取消");
    await expect(plot.locator(".pm-dot")).toHaveCount(120);
  }
  const unlabelled=columns.filter({hasNot:page.locator(".pm-x")}).first();
  const name=(await unlabelled.getAttribute("aria-label"))!;
  await click(name);
  await expect(trend.locator(".pm-number b")).toHaveText(name.replace("查看批次 ",""));
  await click("跟随最新");
  await expect(trend.locator(".pm-number b")).toHaveText("SIM-261228");
  await openPicker();
  await extra.check();
  await click("应用选择");
  await expect(plot.locator(".pm-dot")).toHaveCount(160);
  await openPicker();
  await items.getByRole("button",{name:"只看此项"}).first().click();
  await expect(plot.locator(".pm-dot")).toHaveCount(40);
  await openPicker();
  await click("恢复默认");
  await click("应用选择");
  await expect(plot.locator(".pm-dot")).toHaveCount(120);
  await trend.getByLabel("监测项目").selectOption({label:"粘度（cP）"});
  await expect(trend.getByRole("img",{name:"粘度随批次的变化趋势"})).toBeVisible();
  await openPicker();
  await expect(items.getByRole("checkbox")).toHaveCount(8);
  const selectAll=picker.getByRole("checkbox",{name:"全选子项"});
  await selectAll.click();
  await expect(items.getByRole("checkbox",{checked:true})).toHaveCount(8);
  await click("应用选择");
  await expect(plot.locator(".pm-dot")).toHaveCount(320);
  const values=trend.locator(".pm-values");
  await expect(values.getByRole("button")).toHaveCount(8);
  expect(await values.evaluate(el=>el.scrollWidth===el.clientWidth && el.scrollHeight===el.clientHeight)).toBe(true);
  await openPicker();
  await selectAll.click();
  await expect(picker.getByRole("button",{name:"应用选择"})).toBeDisabled();
  await click("取消");
  await trend.getByLabel("生产工序").selectOption({label:"02 乳化 · B33"});
  await trend.getByLabel("监测项目").selectOption({label:"粒径（μm）"});
  await expect(trend.getByRole("img",{name:"粒径随批次的变化趋势"}).locator("path")).toHaveCount(2);
  await page.getByRole("button",{name:/批次与录入/}).click();
  await page.getByLabel("搜索演示批次").fill("MaXtar 35 HPR");
  const ledger = page.getByRole("main",{name:"全流程模拟批次"});
  await expect(ledger).toContainText("40 / 98 批");
  await expect(ledger).toContainText("SIM-261011");
  const times=ledger.getByRole("table",{name:"工序时长"});
  await expect(times.locator("tbody tr")).toHaveCount(11);
  await expect(times.getByRole("row",{name:/升温至92℃/}).locator("td")).toHaveText([
    /升温至92℃/,"467 min","2026/10/11 07:31","2026/10/11 15:18",
  ]);
  await expect(ledger.getByRole("table",{name:"其他检测记录"}).locator("tbody tr")).toHaveCount(16);
  await click("返回监控");
  await click("退出模拟");
  await expect(columns).toHaveCount(0);
  expect(writes).toEqual([]);
});

test("领导总览按来源筛选批次，模拟视图退出后不覆盖本机偏好", async ({page}) => {
  await signIn(page);
  await page.goto("/#/production/dashboard?view=trend");
  const click = (name:string) => page.getByRole("button",{name,exact:true}).click();
  const trend = page.getByRole("region",{name:"跨批次趋势"});
  const columns = trend.getByRole("button",{name:/^查看批次 /});
  const saved = () => page.evaluate(() => Object.entries(localStorage).filter(([key]) => key.startsWith("ims.production.trends.")));
  const before=await saved();
  await click("模拟演示");
  await trend.getByLabel("产品与工艺版本").selectOption("HR");
  await trend.getByLabel("数据来源").selectOption("HISTORY");
  await expect(columns).toHaveCount(2);
  await expect(trend).toContainText("近 10 批 · 实际 2 批");
  await click("查看批次 SIM-HR-EXCEL");
  await click("本批记录");
  await expect(page.getByRole("dialog")).toContainText("Excel 导入");
  await click("关闭 ×");
  await click("常用视图");
  await page.getByLabel("视图名称").fill("纸单对照");
  await click("保存当前视图");
  await click("关闭 ×");
  await trend.getByLabel("数据来源").selectOption("ONLINE");
  await trend.getByLabel("批次范围",{exact:true}).selectOption("custom");
  await page.getByLabel("自定义批次数量").fill("7");
  await click("应用范围");
  await expect(columns).toHaveCount(7);
  await click("常用视图");
  await click("打开视图 纸单对照");
  await expect(columns).toHaveCount(2);
  await click("退出模拟");
  await expect(trend).not.toContainText("SIM-HR-EXCEL");
  expect(await saved()).toEqual(before);
});

test("全流程模拟共享规则、录入、历史和跟进状态，退出后恢复只读范围", async ({ page }) => {
  await signIn(page);
  await page.goto("/#/production/dashboard");
  const click = (name:string) => page.getByRole("button",{name,exact:true}).click();
  await click("异常预警");
  await click("查看模拟数据");
  const panel = page.getByRole("region", {name:"异常预警", exact:true});
  await expect(panel).toContainText("SIM-HR-006");
  const writes:string[]=[];
  page.on("request",req=>{
    if(req.url().includes("/production/") && req.method()!=="GET") writes.push(req.url());
  });
  await click("阈值规则");
  await page.getByLabel("上限 分",{exact:true}).fill("72");
  await click("保存规则");
  await expect(panel).toContainText("生效中 · V3");
  await click("生产明细");
  await page.getByLabel("搜索演示批次").fill("SIM-HR-006");
  await page.getByRole("spinbutton").fill("74");
  await click("模拟录入");
  await expect(page.getByRole("main",{name:"全流程模拟批次"})).toContainText("普通预警 · 超上限");
  await click("历史批次");
  await expect(page.getByText("高于历史最高值 6 分",{exact:true})).toBeVisible();
  await click("异常预警");
  await expect(panel.getByRole("complementary")).toContainText("74 分");
  await click("转交跟进");
  await click("确认转交");
  await click("异常预警");
  await click("查看跟进");
  await expect(page.getByRole("dialog")).toContainText("SIM-HR-006");
  await click("关闭 ×");
  await click("重置演示");
  await click("异常预警");
  await click("阈值规则");
  await expect(panel).toContainText("生效中 · V2");
  await click("退出模拟");
  await expect(panel.getByRole("button",{name:"查看模拟数据"})).toBeVisible();
  await expect(panel.getByRole("button",{name:"保存规则"})).toHaveCount(0);
  expect(writes).toEqual([]);
});

test("平台 IT 只读查看两车间大屏与生产台账", async ({ page }) => {
  await signIn(page);
  const writes: string[] = [];
  page.on("request", request => {
    if (request.url().includes("/production/") && request.method() !== "GET") writes.push(request.url());
  });
  await page.goto("/#/production/dashboard");
  const tabs = page.getByRole("navigation", { name: "生产大屏视图" });
  await tabs.getByRole("button", { name: "历史批次" }).click();
  await page.getByRole("button", { name: "查看模拟数据" }).click();
  await expect(page.getByText("↑ 偏高", { exact: true }).first()).toBeVisible();
  await page.getByRole("button",{name:"退出模拟",exact:true}).click();
  await tabs.getByRole("button", { name: "异常预警" }).click();
  await page.getByRole("button", { name: "阈值规则" }).click();
  await expect(page.getByRole("button", { name: "阈值规则" })).toHaveAttribute("aria-pressed", "true");
  await expect(page.getByRole("button", { name: /保存规则|启用规则|停用规则/ })).toHaveCount(0);
  await page.goto("/#/production/admin");
  await expect(page.getByRole("heading", { name: "批次台账" })).toBeVisible();
  await expect(page.getByRole("heading", { name: "设备报警" })).toBeVisible();
  await expect(page.getByRole("button", { name: /新建批次|提交单据|登记设备报警|登记已恢复/ })).toHaveCount(0);
  await page.goto("/#/production/admin?view=products");
  await expect(page.getByRole("heading", { name: "产品目录" })).toBeVisible();
  await expect(page.getByRole("button", { name: /新建产品|编辑产品/ })).toHaveCount(0);
  await page.goto("/#/production/admin?view=equipment");
  await expect(page.getByRole("heading", { name: "设备台账" })).toBeVisible();
  await expect(page.getByRole("button", { name: /新增设备|编辑 / })).toHaveCount(0);
  expect(writes).toEqual([]);
});

test("异常预警演示可查详情和趋势，退出后恢复正式预警", async ({ page }) => {
  await signIn(page);
  await page.goto("/#/production/dashboard");
  await page.getByRole("navigation", { name: "生产大屏视图" }).getByRole("button", { name: "异常预警" }).click();
  const panel = page.getByRole("region", { name: "异常预警", exact: true });
  const tabs = panel.getByRole("navigation", { name: "预警视图" });
  const enter = panel.getByRole("button", { name: "专项示例" });
  await expect(panel.getByText("暂无待处理的预警")).toBeVisible();
  const queries: string[] = [];
  page.on("request", request => {
    if (/\/production\/(leader|trends)\b/.test(request.url())) queries.push(request.url());
  });
  await enter.click();
  await expect(panel.getByText(/模拟数据 · 退出后清空操作/)).toBeVisible();
  const detail = panel.getByRole("complementary");
  const rows = panel.locator(".alert-row");
  await expect(rows).toHaveCount(8);
  await expect(panel.getByText("未确认 4 · 已确认 4")).toBeVisible();
  await expect(detail).toContainText("79 ℃");
  await expect(detail.getByRole("button", { name: "确认报警" })).toBeVisible();
  await rows.filter({ hasText: "48.9 g" }).click();
  await expect(detail).toContainText("触发值 · V2");
  await expect(detail).toContainText("≥ 49 g");
  await rows.filter({ hasText: "26 min" }).click();
  await expect(detail.locator("article")).toHaveCount(3);
  await rows.filter({ hasText: "101.8 g" }).click();
  await expect(detail).toContainText("98.5 – 101.5 g");
  await detail.getByRole("button", { name: /查看趋势/ }).click();
  const trend = panel.getByRole("region", { name: "历史趋势图" });
  await expect(trend.locator("tr.current")).toContainText("AFF-2612-005");
  await expect(trend.locator("tr.current")).toContainText("101.8 g");
  await tabs.getByRole("button", { name: "阈值规则" }).click();
  await expect(panel.getByText("98 – 102 g", { exact: true })).toBeVisible();
  await expect(panel.getByText("99 – 101 g", { exact: true })).toBeVisible();
  await panel.getByLabel("适用位号").selectOption({ label: "模拟分装秤 B · SIM-W2" });
  await expect(panel.getByText("98.5 – 101.5 g", { exact: true })).toBeVisible();
  await expect(panel.locator("form")).toHaveCount(0);
  await tabs.getByRole("button", { name: /来源已更正/ }).click();
  await expect(rows).toHaveCount(4);
  await rows.filter({ hasText: "4.89 g" }).click();
  await expect(detail).toContainText("当前 V2 · 48.9 g");
  await expect(detail).toContainText("请核对小数点位置");
  await rows.filter({ hasText: "996 g" }).click();
  await expect(detail).toContainText("当前 V2 · 99.6 g");
  await detail.getByRole("button", { name: /查看趋势/ }).click();
  await expect(trend.locator("tr.current")).toContainText("99.6 g");
  await expect(trend.getByRole("button", { name: "996 g", exact: true })).toHaveCount(0);
  await tabs.getByRole("button", { name: /已处理/ }).click();
  await expect(rows).toHaveCount(6);
  await rows.filter({ hasText: "97.2 g" }).click();
  await expect(detail).toContainText("已核对复称记录");
  await rows.filter({ hasText: "已更正" }).click();
  await expect(detail).toContainText("当前 V2 · 50 g");
  await expect(detail.locator("article")).toHaveCount(1);
  await rows.filter({ hasText: "32 min" }).click();
  await detail.getByRole("button", { name: /查看趋势/ }).click();
  await tabs.getByRole("button", { name: "阈值规则" }).click();
  await expect(panel.getByText("复核用时 · 已停用 · V2")).toBeVisible();
  expect(queries).toEqual([]);
  const resumed = page.waitForResponse(r => r.url().endsWith("/production/leader/alerts"));
  await panel.getByRole("button", { name: "退出模拟演示" }).click();
  expect((await resumed).ok()).toBeTruthy();
  await expect(enter).toBeVisible();
  await expect(panel.getByText("暂无待处理的预警")).toBeVisible();
  await expect(panel.locator(".alert-row")).toHaveCount(0);
});

test("异常预警演示能确认、备注、处理和重置，退出丢弃操作", async ({ page }) => {
  await signIn(page);
  await page.goto("/#/production/dashboard");
  await page.getByRole("navigation", { name: "生产大屏视图" }).getByRole("button", { name: "异常预警" }).click();
  const panel = page.getByRole("region", { name: "异常预警", exact: true });
  const tabs = panel.getByRole("navigation", { name: "预警视图" });
  const detail = panel.getByRole("complementary");
  const rows = panel.locator(".alert-row");
  const note = detail.getByRole("textbox", { name: "处理备注" });
  const confirm = detail.getByRole("button", { name: "确认报警" });
  const addNote = detail.getByRole("button", { name: "添加备注" });
  const finish = detail.getByRole("button", { name: "标记已处理" });
  const enter = panel.getByRole("button", { name: "专项示例" });
  await expect(panel.getByText("暂无待处理的预警")).toBeVisible();
  const calls: string[] = [];
  page.on("request", request => {
    if (/\/production\/(leader|trends)\b/.test(request.url())) calls.push(request.url());
  });
  await enter.click();
  await note.fill("   ");
  await expect(addNote).toBeDisabled();
  await note.fill("第一次核对");
  await addNote.click();
  await expect(rows.first()).toContainText("未确认");
  await expect(note).toHaveValue("");
  await confirm.click();
  await expect(confirm).toHaveCount(0);
  await expect(rows.first()).toContainText("已确认");
  await expect(panel.getByText("未确认 3 · 已确认 5")).toBeVisible();
  await note.fill("等待反馈");
  await addNote.click();
  await rows.nth(1).click();
  await rows.first().click();
  await expect(detail.locator("article")).toHaveCount(3);
  await note.fill("已完成核实");
  await finish.click();
  await expect(rows).toHaveCount(7);
  await expect(tabs.getByRole("button", { name: /已处理.*7/ })).toBeVisible();
  await tabs.getByRole("button", { name: /已处理/ }).click();
  await expect(detail.locator("article")).toHaveText([
    /标记已处理.*演示用户.*已完成核实/s, /添加备注.*等待反馈/s, /确认报警.*演示用户/s, /添加备注.*第一次核对/s,
  ]);
  await expect(note).toHaveCount(0);
  await tabs.getByRole("button", { name: /来源已更正/ }).click();
  await rows.filter({ hasText: "996 g" }).click();
  await finish.click();
  await expect(rows).toHaveCount(3);
  await panel.getByRole("button", { name: "重置模拟数据" }).click();
  await expect(panel.getByText("未确认 4 · 已确认 4")).toBeVisible();
  await expect(tabs.getByRole("button", { name: /来源已更正.*4/ })).toBeVisible();
  await expect(tabs.getByRole("button", { name: /已处理.*6/ })).toBeVisible();
  await expect(detail.locator("article")).toHaveCount(0);
  for (let i = 0; i < 8; i++) await finish.click();
  await expect(panel.getByText("暂无待处理的预警")).toBeVisible();
  await expect(detail.getByText("选择一条预警查看详情")).toBeVisible();
  expect(calls).toEqual([]);
  await panel.getByRole("button", { name: "退出模拟演示" }).click();
  await expect(panel.getByText("暂无待处理的预警")).toBeVisible();
  await expect(note).toHaveCount(0);
  await enter.click();
  await expect(rows).toHaveCount(8);
  await expect(confirm).toBeVisible();
  await expect(detail.locator("article")).toHaveCount(0);
});

test("工作台优化回归：搜索焦点、待办入口与生产中心入口", async ({ page }) => {
  await signIn(page);
  const search = page.getByRole("textbox", { name: "搜索关键词" });
  // 首页问候先于权限加载完成，等可用的搜索入口出现再按快捷键。
  await expect(search).toBeVisible();
  await page.keyboard.press("Control+k");
  await expect(search).toBeFocused();

  const guidance = "查看生产批次进度、工序记录与检验结果";
  const apps = page.getByRole("navigation", { name: "我的应用" });
  const production = apps.getByRole("link", { name: "生产中心", exact: true });
  await expect(production).toHaveAttribute("title", guidance);
  await expect(production).toHaveAttribute("href", "#/production");
  await production.click();
  await expect(page.getByRole("heading", { level: 1, name: "生产中心" })).toBeVisible();
  await apps.getByRole("link", { name: "首页", exact: true }).click();
  await expect(apps.getByRole("link", { name: "首页", exact: true })).toBeVisible();
  await expect(apps.getByRole("link", { name: "百林社区", exact: true })).toBeVisible();
  await apps.getByRole("link", { name: "审批中心", exact: true }).click();
  await expect(page.getByRole("heading", { name: "审批中心", exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "新增流程" })).toHaveCount(0);
  await apps.getByRole("link", { name: "审批流程管理", exact: true }).click();
  await expect(page.getByRole("button", { name: "新增流程" })).toBeVisible();
  // 用同一次真实请求的结果核对空状态、分页总数和记录数量，避免依赖固定业务数据。
  for (const [scope, name, empty] of [
    ["attention", "异常审批人", "暂无符合条件的待交接事项"],
    ["pending", "全部未办节点", "暂无符合条件的待交接事项"],
    ["history", "交接记录", "暂无交接记录"],
  ] as const) {
    const response = page.waitForResponse(res => {
      const url = new URL(res.url());
      return url.pathname === "/api/v1/admin/approvals/handovers" && url.searchParams.get("scope") === scope;
    });
    const tab = page.getByRole("navigation", { name: "交接范围" }).getByRole("button", { name });
    if (scope === "attention") await apps.getByRole("link", { name: "在途审批改派", exact: true }).click();
    else await tab.click();
    const result = await response;
    expect(result.ok()).toBeTruthy();
    const data = (await result.json()).data;
    await expect(page.getByRole("heading", { name: "通用审批改派" })).toBeVisible();
    await expect(tab).toHaveAttribute("aria-pressed", "true");
    await expect(page.getByText("共 " + data.total + " 项 · 第 1 页", { exact: true })).toBeVisible();
    if (data.items.length) await expect(page.getByRole("main").locator("tbody tr")).toHaveCount(data.items.length);
    else await expect(page.getByText(empty, { exact: true })).toBeVisible();
  }
  await page.getByRole("link", { name: "返回工作台首页" }).click();

  const newTask = page.getByRole("button", { name: "新建待办", exact: true });
  await newTask.click();
  const dialog = page.getByRole("dialog", { name: "新建个人待办" });
  const title = dialog.getByLabel("标题", { exact: true });
  await title.fill("保持焦点");
  await page.keyboard.press("Control+k");
  await expect(title).toBeFocused();
  await dialog.getByRole("button", { name: "关闭待办弹窗" }).click();
  await page.getByRole("link", { name: "查看待办与已办", exact: true }).click();
  await expect(page.getByRole("heading", { level: 1, name: "我的待办" })).toBeVisible();
  await expect(newTask).toBeVisible();

  await page.goto("/platform.html#/drive");
  await page.getByRole("button", { name: "目录与权限", exact: true }).click();
  const management = page.getByRole("dialog", { name: "公盘管理配置" });
  const close = management.getByRole("button", { name: "关闭公盘管理配置" });
  await close.focus();
  await page.keyboard.press("Control+k");
  await expect(close).toBeFocused();
  await close.click();
  await page.keyboard.press("Control+k");
  await expect(search).toBeFocused();
});

test("公盘默认可找旧文件，重置保留共享部门，回收站可查保留期已满的记录", async ({ page }) => {
  await signIn(page);
  // 直接检查前端发给真实接口的范围，空库也能防止暗中加回最近一周。
  const firstFiles = page.waitForResponse(response => response.url().includes("/drive/documents?"));
  await page.goto("/platform.html#/drive?keyword=" + encodeURIComponent("历史资料"));
  const files = await firstFiles;
  expect(files.ok()).toBeTruthy();
  const query = new URL(files.url()).searchParams;
  expect(query.get("keyword")).toBe("历史资料");
  expect(query.get("space")).toBe("ALL");
  const adminNote = page.getByText(/当前为平台管理员视图/);
  await expect(adminNote).toBeVisible();
  expect(query.has("uploadedFrom") || query.has("uploadedTo")).toBeFalsy();

  await page.getByRole("group", { name: "资料空间分组" }).getByRole("button", { name: "部门共享" }).click();
  await expect(adminNote).toHaveCount(0);
  const departments = page.getByRole("group", { name: "共享部门" });
  const department = departments.getByRole("button").nth(1);
  await department.click();
  const bar = page.getByRole("form", { name: "公盘文件筛选" });
  await bar.getByRole("button", { name: "更多筛选" }).click();
  await bar.getByRole("button", { name: /上传日期范围/ }).click();
  const preset = page.getByRole("dialog", { name: "上传日期范围" });
  await preset.getByRole("combobox").selectOption("7");
  await preset.getByRole("button", { name: "确定" }).click();
  const from = bar.getByLabel("上传开始日期", { exact: true });
  await expect(from).not.toHaveValue("");
  await bar.getByRole("button", { name: "重置" }).click();
  await expect(from).toHaveValue("");
  await expect(bar.getByRole("searchbox")).toHaveValue("");
  await expect(department).toHaveAttribute("aria-pressed", "true");
  await page.keyboard.press("Alt+ArrowUp");
  await expect(departments.getByRole("button", { name: "全部部门" })).toHaveAttribute("aria-pressed", "true");

  await page.getByRole("button", { name: "回收站", exact: true }).click();
  const recycle = page.getByRole("form", { name: "回收站筛选" });
  await recycle.getByLabel("保留状态").selectOption("ELAPSED");
  const requests = ["/drive/recycle?", "/drive/recycle/folders?"].map(path =>
    page.waitForResponse(response => response.url().includes(path) && response.url().includes("retention=ELAPSED")),
  );
  await recycle.getByRole("button", { name: "搜索", exact: true }).click();
  for (const response of await Promise.all(requests)) {
    expect(response.ok()).toBeTruthy();
    const params = new URL(response.url()).searchParams;
    expect(params.has("deletedFrom") || params.has("deletedTo")).toBeFalsy();
  }

  await page.getByRole("button", { name: "企业公盘", exact: true }).click();
  await page.getByRole("search", { name: "资料搜索" }).getByRole("button", { name: "搜索" }).click();
  await expect(bar.getByRole("searchbox")).toHaveValue("历史资料");
  await expect(page.getByRole("group", { name: "资料空间分组" }).getByRole("button", { name: "我能查看的文件" })).toHaveAttribute("aria-pressed", "true");
  await expect(adminNote).toBeVisible();
  await expect(bar.getByRole("searchbox")).toHaveAttribute("placeholder", "搜索我能查看的文件");

  // 管理面板关闭后把键盘焦点交还入口，不让 Tab 选到遮罩后的文件。
  const manage = page.getByRole("button", { name: "目录与权限", exact: true });
  await manage.click();
  const panel = page.getByRole("dialog", { name: "公盘管理配置" });
  const close = panel.getByRole("button", { name: "关闭公盘管理配置" });
  await expect(close).toBeFocused();
  await close.press("Shift+Tab");
  await expect(panel.getByRole("button", { name: "关闭", exact: true })).toBeFocused();
  await page.keyboard.press("Escape");
  await expect(panel).toBeHidden();
  await expect(manage).toBeFocused();

  await page.setViewportSize({ width: 390, height: 844 });
  await page.getByRole("group", { name: "资料空间分组" }).getByRole("button", { name: "部门共享" }).click();
  const picker = page.getByRole("combobox", { name: "选择共享部门" });
  const [id] = await picker.selectOption({ index: 1 });
  await bar.getByRole("button", { name: "重置" }).click();
  await expect(picker).toHaveValue(id!);
  await expect(page.locator(".drive-table-wrap")).toHaveAttribute("aria-busy", "false");
  expect(await page.locator(".drive-table-wrap").evaluate(el => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(1);
});

test("公盘按用途选择负责人权限，取消验证不创建委托", async ({ page }) => {
  await signIn(page);
  await page.goto("/platform.html#/drive");
  await page.getByRole("button", { name: "目录与权限", exact: true }).click();
  const panel = page.getByRole("dialog", { name: "公盘管理配置" });
  await panel.getByRole("button", { name: "新建目录", exact: true }).click();
  const name = "权限验收" + Date.now();
  await panel.getByLabel("目录名称").fill(name);
  await panel.getByLabel("所属部门").selectOption({ index: 1 });
  await panel.getByLabel("分区").selectOption("DEPARTMENT_INTERNAL");
  await expect(panel.getByText(/默认本部门员工可以查看/)).toBeVisible();
  const department = panel.getByLabel("所属部门");
  await expect(department).toBeEnabled();
  if (await panel.getByRole("button", { name: "创建目录", exact: true }).count()) {
    await panel.getByRole("button", { name: "创建目录", exact: true }).click();
    await page.getByLabel("本人登录密码").fill(config.IMS_PLATFORM_ADMIN_PASSWORD);
    await page.getByRole("button", { name: "确认并继续" }).click();
    await expect(panel.getByRole("status")).toContainText(name);
  }
  await panel.getByRole("button", { name: "设置权限", exact: true }).click();
  const target = await panel.getByLabel("顶层目录").locator("option:checked").innerText();
  expect(target).toContain("部门内部");
  const steps = panel.getByRole("list", { name: "负责人权限配置进度" });
  await expect(steps.getByRole("listitem")).toHaveCount(3);
  await expect(steps).toContainText("待设置");
  const save = panel.getByRole("button", { name: "保存负责人权限" });
  await expect(save).toBeDisabled();
  await panel.getByRole("button", { name: "收集部门资料" }).click();
  await panel.getByText("逐项调整权限").click();
  await expect(panel.getByLabel("上传文件")).toBeChecked();
  await expect(panel.getByRole("button", { name: /收集部门资料/ })).toHaveAttribute("aria-pressed", "true");
  await expect(steps).toContainText("待设置");
  await expect(panel.getByLabel("永久清理")).not.toBeChecked();
  await panel.getByRole("button", { name: "组织在线协作" }).click();
  await expect(panel.getByLabel("上传文件")).not.toBeChecked();
  await expect(panel.getByLabel("管理在线协作")).toBeChecked();
  await panel.getByLabel("委托原因").fill("测试取消授权");
  await save.click();
  await expect(page.getByLabel("本人登录密码")).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(panel.getByLabel("委托原因")).toHaveValue("测试取消授权");
  await panel.getByRole("button", { name: "已分配目录" }).click();
  await expect(panel.getByRole("table")).not.toContainText(target.split(" · ")[0]!);
});

test("管理员查找设置、人员和权限时保留当前授权，运维页支持直接定位", async ({ page }) => {
  await signIn(page);
  await page.goto("/platform.html#/people");
  const search = page.getByRole("searchbox", { name: "查找设置" });
  await search.fill("不存在的菜单");
  await expect(page.getByText("没有匹配的设置", { exact: false })).toBeVisible();
  await search.press("Escape");
  await expect(search).toHaveValue("");
  const form = page.getByRole("form", { name: "人员筛选" });
  const reset = page.getByRole("button", { name: "一键重置待设密密码" });
  await expect(reset).toBeEnabled();
  await form.getByLabel("搜索姓名或工号").fill("尚未应用");
  await expect(reset).toBeDisabled();
  await form.getByRole("button", { name: "重置" }).click();
  await expect(reset).toBeEnabled();

  await page.setViewportSize({ width: 900, height: 800 });
  const list = page.locator(".directory-list");
  await expect(list.getByRole("button", { name: "编辑", exact: true }).first()).toBeVisible();
  expect(await list.evaluate(el => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(1);

  await page.setViewportSize({ width: 1366, height: 768 });
  await search.fill("分配人员角色");
  await search.press("Enter");
  const assignment = page.getByRole("dialog", { name: "分配人员角色" });
  await expect(assignment).toBeVisible();
  await assignment.getByRole("button", { name: "取消", exact: true }).click();
  await expect(search).toHaveValue("");
  await page.getByRole("link", { name: "角色权限模板", exact: true }).click();
  await page.getByRole("searchbox", { name: "搜索角色" }).fill("it_admin");
  await page.getByRole("button", { name: /查看权限 · / }).click();
  const dialog = page.getByRole("dialog");
  const permission = dialog.getByRole("searchbox", { name: "搜索权限" });
  await expect(permission).toBeVisible();
  const options = dialog.getByRole("combobox");
  const count = await options.count();
  expect(count).toBeGreaterThan(0);
  await expect(options.first()).toBeDisabled();
  await expect(dialog.getByRole("button", { name: "编辑角色模板" })).toHaveCount(0);
  await expect(dialog.getByText(/个在任账号使用此模板/)).toBeVisible();
  await permission.fill("权限无匹配项");
  await permission.press("Enter");
  await expect(dialog.getByText("没有匹配的权限")).toBeVisible();
  await dialog.getByRole("button", { name: "清除", exact: true }).click();
  await expect(options).toHaveCount(count);
  await dialog.getByRole("button", { name: "关闭权限配置" }).click();
  await page.getByRole("link", { name: "有效权限查询", exact: true }).click();
  await page.getByRole("searchbox", { name: "员工姓名或工号" }).fill(config.IMS_PLATFORM_ADMIN_NO);
  await page.getByRole("button", { name: "查询员工" }).click();
  await page.getByRole("searchbox", { name: "搜索有效权限" }).fill("PLATFORM.ROLES_MANAGE");
  await expect(page.locator(".action-row").filter({ hasText: "PLATFORM.ROLES_MANAGE" })).toContainText("平台 IT 固定动作");

  await page.getByRole("link", { name: "运维与审计", exact: true }).click();
  await expect(page.getByRole("heading", { name: "运行监控", exact: true })).toBeVisible();
  await expect(page.getByRole("region", { name: "部署运行配置" })).toHaveCount(0);
  await expect(page.getByRole("region", { name: "备份计划" })).toHaveCount(0);
  await search.fill("备份与恢复");
  await search.press("Enter");
  const jump = page.getByRole("navigation", { name: "运维快速定位" });
  await jump.getByRole("button", { name: "任务与备份记录" }).click();
  const tasks = page.getByRole("region", { name: "任务与备份记录" });
  await expect(tasks).toBeFocused();
  await expect(tasks.getByRole("navigation", { name: "运维分类" })).toBeInViewport();
  await expect(page).toHaveURL(/#\/operations-console\?view=backup$/);
  await expect(tasks.getByRole("button", { name: "独立备份", exact: true })).toHaveAttribute("aria-pressed", "true");

  // 只改变页面上的输入，切换任务分类不能改写备份计划草稿。
  const retention = page.getByRole("region", { name: "备份计划" }).getByLabel("保留天数");
  await expect(tasks.locator(".ops-table")).toHaveAttribute("aria-busy", "false");
  const draft = (await retention.inputValue()) === "36" ? "37" : "36";
  await retention.fill(draft);
  await page.setViewportSize({ width: 390, height: 844 });
  await tasks.getByRole("button", { name: "维护任务", exact: true }).click();
  await expect(tasks.locator(".ops-table")).toHaveAttribute("aria-busy", "false");
  await expect(retention).toHaveValue(draft);
  expect(await tasks.locator(".ops-table").evaluate(el => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(1);
});

test("运维与审计各页面只加载对应数据，刷新保留当前分区", async ({ page }) => {
  await signIn(page);
  const nav = page.getByRole("navigation", { name: "运维与审计", exact: true });
  const reads = new Set<string>();
  page.on("request", request => {
    if (request.method() === "GET") reads.add(new URL(request.url()).pathname);
  });
  // 等实际接口返回后再检查隔离情况，避免异步页面尚未挂载时断言通过。
  async function visit(name: string, endpoint: string) {
    reads.clear();
    const response = page.waitForResponse(r => new URL(r.url()).pathname === "/api/v1/admin/" + endpoint);
    await page.getByRole("link", { name, exact: true }).click();
    expect((await response).ok()).toBe(true);
    const title = name === "运维与审计" ? "运行监控" : name;
    await expect(page.getByRole("heading", { name: title, exact: true })).toBeVisible();
    await expect(nav.getByRole("link", { name: title, exact: true })).toHaveAttribute("aria-current", "page");
  }
  await visit("运维与审计", "operations/lists/runs");
  expect(reads.has("/api/v1/admin/operations/lists/backups")).toBe(false);
  expect(reads.has("/api/v1/admin/operations/service-configurations")).toBe(false);
  await visit("部署与服务", "operations/service-configurations");
  expect(reads.has("/api/v1/admin/operations/lists/runs")).toBe(false);
  await expect(page.getByRole("region", { name: "部署运行配置" })).toBeVisible();
  await visit("备份与恢复", "operations/lists/backups");
  await expect(page.getByRole("region", { name: "备份计划" })).toBeVisible();
  await expect(page.getByRole("region", { name: "部署运行配置" })).toHaveCount(0);
  await visit("安全告警", "security");
  await expect(page.getByRole("button", { name: "保存保留策略" })).toHaveCount(0);
  await visit("日志保留", "security");
  await expect(page.getByRole("button", { name: "保存保留策略" })).toBeDisabled();
  await expect(page.getByRole("table")).toHaveCount(0);
  await visit("审计查询", "audit-events");
  expect(reads.has("/api/v1/admin/audit-storage")).toBe(false);
  await visit("日志存储与归档", "audit-storage");
  expect(reads.has("/api/v1/admin/audit-events")).toBe(false);
  await page.reload();
  await expect(page.getByRole("heading", { name: "日志存储与归档" })).toBeVisible();
  await visit("账号消息", "account-messages");
  expect(reads.has("/api/v1/admin/archive/notification-deliveries")).toBe(false);
  await visit("档案通知", "archive/notification-deliveries");
  expect(reads.has("/api/v1/admin/account-messages")).toBe(false);
});

test("文库列表和审核入口互通，跨专题查阅后能原样返回搜索范围", async ({ page }) => {
  await signIn(page);
  await page.goto("/platform.html#/technical-library");
  await page.getByRole("main").getByRole("link", { name: "技术文库管理", exact: true }).click();
  await page.getByLabel("内容类型").selectOption("BLOG");
  await page.getByLabel("审核状态").selectOption("PUBLISHED");
  await expect(page.locator(".review-count")).toBeVisible();
  const first = page.locator(".review-item").first();
  if (await first.count()) {
    await first.getByRole("button", { name: "查看全文" }).click();
    await expect(first.getByRole("button", { name: "收起全文" })).toHaveAttribute("aria-expanded", "true");
  }
  await page.getByRole("link", { name: "返回技术文库" }).click();
  await expect(page.locator(".tech-index-heading")).toBeVisible();
  const entry = page.locator(".tech-entry").first();
  const nextPage = page.getByRole("navigation", { name: "文章分页" }).getByRole("link", { name: "下一页" });
  if (await nextPage.count()) {
    const last = page.locator(".tech-entry").last();
    const lastTitle = await last.locator("strong").innerText();
    await last.click();
    const neighbors = page.getByRole("navigation", { name: "相邻文章" });
    await neighbors.getByRole("link", { name: /^下一篇/ }).click();
    await expect(page).toHaveURL(/page=2&article=/);
    await neighbors.getByRole("link", { name: /^上一篇/ }).click();
    await expect(page.locator(".tech-title")).toHaveText(lastTitle);
    await page.getByRole("link", { name: "返回文章列表" }).click();
    await expect(page.locator(".tech-index-heading")).toBeVisible();
  }
  if (await entry.count()) {
    const title = (await entry.locator("strong").innerText()).trim().slice(0, 12);
    const input = page.getByRole("searchbox", { name: "搜索技术文章" });
    await input.fill(title);
    await input.press("Enter");
    await expect(page.locator(".tech-index-heading h2")).toHaveText("搜索结果");
    await input.fill("尚未提交的新搜索");
    await entry.click();
    await page.getByRole("link", { name: "返回搜索结果" }).click();
    await expect(input).toHaveValue(title);
    const params = new URLSearchParams(new URL(page.url()).hash.split("?")[1]);
    expect(params.has("topic")).toBeFalsy();
    expect(params.get("page")).toBe("1");
    await expect(entry).toBeVisible();
  }
});

test("清朗青按钮文字可读，图片主题侧栏能透出壁纸", async ({ page }) => {
  await page.emulateMedia({ reducedMotion: "reduce" });
  await signIn(page);
  const account = page.getByRole("button", { name: /账号菜单$/ });
  await account.click();
  await page.getByRole("button", { name: "主题设置" }).click();
  const themes = page.getByRole("dialog", { name: "主题设置" });
  await themes.getByRole("radio", { name: "清朗青" }).check();
  const contrast = await themes.getByRole("button", { name: "完成" }).evaluate(button => {
    const style = getComputedStyle(button);
    // 让浏览器解析最终颜色，再按 sRGB 相对亮度计算普通文本的对比度。
    const pixel = document.createElement("canvas").getContext("2d")!;
    function luminance(color: string) {
      pixel.fillStyle = color;
      pixel.fillRect(0, 0, 1, 1);
      const [r, g, b] = Array.from(pixel.getImageData(0, 0, 1, 1).data, byte => {
        const s = byte / 255;
        return s <= 0.04045 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4;
      });
      return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }
    const text = luminance(style.color), background = luminance(style.backgroundColor);
    return (Math.max(text, background) + 0.05) / (Math.min(text, background) + 0.05);
  });
  expect(contrast).toBeGreaterThanOrEqual(4.5);

  await themes.getByRole("radio", { name: "浅纸草木" }).check();
  await themes.getByRole("button", { name: "完成" }).click();
  const sidebar = page.getByRole("navigation", { name: "我的应用" });
  await expect(sidebar).toHaveCSS("backdrop-filter", /blur\([1-9]/);
  const opacity = await sidebar.evaluate(nav => {
    const pixel = document.createElement("canvas").getContext("2d")!;
    pixel.fillStyle = getComputedStyle(nav).backgroundColor;
    pixel.fillRect(0, 0, 1, 1);
    return pixel.getImageData(0, 0, 1, 1).data[3];
  });
  expect(opacity).toBeGreaterThan(0);
  expect(opacity).toBeLessThan(255);
});

test("待办提醒在确定后生效，取消和 Escape 保留原值及待办表单", async ({ page }) => {
  await signIn(page);
  await page.goto("/platform.html#/todos");
  await page.getByRole("button", { name: "新建待办", exact: true }).click();
  const form = page.locator('dialog[aria-labelledby="todo-title"]');
  const field = form.getByLabel(/提醒时间/);
  const picker = page.getByRole("dialog", { name: "选择日期和时间" });
  const title = "时间选择验收 " + Date.now();
  await form.getByLabel("标题", { exact: true }).fill(title);
  await field.click();
  await picker.getByLabel("小时", { exact: true }).selectOption("09");
  await picker.getByLabel("分钟", { exact: true }).selectOption("37");
  await expect(field).toHaveValue("");
  await page.keyboard.press("Escape");
  await expect(picker).toBeHidden();
  await expect(field).toBeFocused();
  await expect(form.getByLabel("标题", { exact: true })).toHaveValue(title);

  await field.press("Enter");
  await picker.getByRole("button", { name: "下个月" }).click();
  await picker.getByRole("grid").getByText("15", { exact: true }).click();
  await picker.getByLabel("小时", { exact: true }).selectOption("09");
  await picker.getByLabel("分钟", { exact: true }).selectOption("37");
  await expect(field).toHaveValue("");
  await picker.getByRole("button", { name: "确定", exact: true }).click();
  await expect(picker).toBeHidden();
  await expect(field).toHaveValue(/^\d{4}-\d{2}-15T09:37$/);
  const confirmed = await field.inputValue();
  await field.click();
  await picker.getByRole("button", { name: "清除" }).click();
  await picker.getByRole("button", { name: "取消" }).click();
  await expect(field).toHaveValue(confirmed);

  const saved = page.waitForResponse(response =>
    response.url().endsWith("/api/v1/portal/todos") && response.request().method() === "POST");
  await form.getByRole("button", { name: "保存", exact: true }).click();
  const response = await saved;
  expect(response.ok()).toBe(true);
  expect(response.request().postDataJSON().remindAt).toBe(new Date(confirmed + ":00+08:00").toISOString());
  await expect(form).toBeHidden();
});

test("操作日期与快捷范围均在确定后应用", async ({ page }) => {
  await signIn(page);
  await page.goto("/platform.html#/audit");
  const from = page.getByLabel("开始日期", { exact: true });
  const original = await from.inputValue();
  const shortcut = page.getByRole("button", { name: /操作日期范围/ });
  await shortcut.click();
  const presets = page.getByRole("dialog", { name: "操作日期范围" });
  await presets.getByRole("combobox").selectOption("30");
  await expect(from).toHaveValue(original);
  await presets.getByRole("button", { name: "确定" }).click();
  await expect(from).not.toHaveValue(original);
  const applied = await from.inputValue();
  await from.click();
  const picker = page.getByRole("dialog", { name: "选择日期", exact: true });
  await picker.getByRole("button", { name: "清除" }).click();
  await expect(from).toHaveValue(applied);
  await picker.getByRole("button", { name: "确定" }).click();
  await expect(picker).toBeHidden();
  await expect(from).toHaveValue("");
  await expect(page.getByRole("button", { name: "导出本次查询" })).toBeDisabled();
});

test("制度修订由发布人选择重新签收，并能切换历史批次", async ({ page }) => {
  await signIn(page);
  await page.goto("/platform.html#/portal-admin");
  await page.getByRole("button", { name: "新建公告" }).click();
  await page.locator("form.portal-form").getByLabel("公告标题", { exact: true }).fill("签收验收 " + Date.now());
  await page.getByLabel(/^分类/).selectOption("制度通知");
  await page.getByLabel(/^状态/).selectOption("PUBLISHED");
  await page.getByLabel("正文", { exact: true }).fill("第一版制度");
  const signature = page.getByRole("checkbox", { name: /要求员工签收本版/ });
  await expect(signature).not.toBeChecked();
  await signature.check();
  await page.getByRole("button", { name: "保存公告" }).click();
  await verify(page);
  await page.getByRole("button", { name: "编辑公告" }).click();
  await expect(signature).not.toBeChecked();
  await page.getByLabel("正文", { exact: true }).fill("第二版制度");
  await signature.check();
  await page.getByRole("button", { name: "保存公告" }).click();
  await verify(page);
  await page.getByRole("button", { name: "阅读统计" }).click();
  const batch = page.getByLabel("签收批次");
  await expect(batch).toHaveValue("2");
  await batch.selectOption("1");
  await expect(batch).toHaveValue("1");
  await expect(page.getByText("名单和部门按本次发起签收时留存。")).toBeVisible();
  // 撤下本用例刚发布的公告，避免强制阅读弹窗挡住随后登录的验收账号。
  await page.getByRole("button", { name: "关闭阅读统计" }).click();
  await page.getByRole("button", { name: "编辑公告" }).click();
  await page.getByLabel(/^状态/).selectOption("WITHDRAWN");
  await page.getByRole("button", { name: "保存公告" }).click();
  await verify(page);
  await expect(page.getByRole("button", { name: "编辑公告" })).toBeVisible();
});

test("组织任职、人员导入和档案交接使用独立入口", async ({ page }) => {
  await signIn(page);
  await page.goto("/platform.html#/settings");
  const settings = page.getByRole("navigation", { name: "系统设置", exact: true });
  await expect(page.getByRole("heading", { name: "组织审批职责", exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "配置总经理" })).toBeVisible();
  await expect(page.getByRole("navigation", { name: "配置分类" })).toHaveCount(0);
  await settings.getByRole("link", { name: "员工导入", exact: true }).click();
  const kind = page.getByRole("combobox", { name: "导入类型" });
  await expect(kind).toHaveValue("EMPLOYEE");
  await expect(kind.locator("option")).toHaveText(["员工账号", "组织部门"]);
  await settings.getByRole("link", { name: "部门导入", exact: true }).click();
  await expect(kind).toHaveValue("DEPARTMENT");

  await page.goto("/platform.html#/settings?tab=fileTypes");
  await expect(page.getByRole("heading", { name: "档案文件类型" })).toBeVisible();
  await expect(page.getByRole("button", { name: "配置总经理" })).toHaveCount(0);
  // 平台 IT 不自动兼任档案管理员，按隔离库的真实任职核对直达行为。
  const account = await (await page.request.get("/api/v1/auth/me")).json();
  await page.goto("/platform.html#/personnel?tab=handover");
  if (account.data.actions.includes("ARCHIVE.CONFIG_MANAGE") &&
    account.data.roles.some((role: { module: string; code: string }) => role.module === "ARCHIVE" && role.code === "SUPER_ADMIN")) {
    await expect(page.getByRole("heading", { name: "档案员交接" })).toBeVisible();
  } else {
    await expect(page.getByRole("navigation", { name: "我的应用" })).toBeVisible();
    await expect(page.getByRole("heading", { name: "档案员交接" })).toHaveCount(0);
  }
  await expect(page.getByRole("navigation", { name: "员工异动办理类型" })).toHaveCount(0);
  await page.goto("/platform.html#/personnel?tab=transfer");
  await expect(page.getByRole("heading", { name: "核对转岗影响" })).toBeVisible();
  await expect(page.getByRole("button", { name: "档案员交接" })).toHaveCount(0);
});

test("人员与部门真实创建、角色分配、权限查看及审计查询", async ({ page, browser, baseURL }) => {
  const errors: string[] = [];
  page.on("pageerror", (error) => errors.push(error.message));
  const suffix = Date.now().toString(36);
  await signIn(page);
  await page.getByRole("link", { name: "系统设置", exact: true }).click();
  const peopleNav = page.getByRole("navigation", { name: "系统设置", exact: true });
  await peopleNav.getByRole("link", { name: "组织部门", exact: true }).click();
  await expect(page.getByRole("tab", { name: "部门管理" })).toHaveAttribute("aria-selected", "true");
  await page.getByRole("button", { name: "新增部门" }).click();
  const departmentDialog = page
    .getByRole("dialog")
    .filter({ has: page.getByRole("heading", { name: "新增部门" }) });
  await departmentDialog.getByLabel("部门名称").fill("网页验收部门" + suffix);
  await departmentDialog.getByLabel("部门编码").fill("WEB" + suffix);
  await departmentDialog
    .getByRole("button", { name: "保存", exact: true })
    .click();
  await verify(page);
  await expect(departmentDialog).not.toBeVisible();
  await page.getByRole("tab", { name: "人员管理" }).click();
  await page.getByRole("button", { name: "新增人员" }).click();
  const userDialog = page
    .getByRole("dialog")
    .filter({ has: page.getByRole("heading", { name: "新增人员" }) });
  await userDialog.getByLabel("公司工号").fill("WEB" + suffix);
  await userDialog
    .getByLabel("姓名", { exact: true })
    .fill("网页验收人员" + suffix);
  await userDialog
    .getByLabel("所属部门")
    .selectOption({ label: "网页验收部门" + suffix });
  await userDialog.getByLabel("职位", { exact: true }).fill("验收专员");
  await userDialog.getByPlaceholder("主管姓名或工号").fill(config.IMS_PLATFORM_ADMIN_NO);
  await userDialog.getByRole("button", { name: "查找", exact: true }).click();
  await userDialog.getByLabel("直属主管").selectOption({
    label: `平台管理员 · ${config.IMS_PLATFORM_ADMIN_NO}`,
  });
  await userDialog.getByLabel("手机号").fill("13800000001");
  await userDialog.getByLabel("公司邮箱").fill("web" + suffix + "@biolink.com");
  await userDialog.getByRole("button", { name: "保存", exact: true }).click();
  await verify(page);
  await expect(userDialog).not.toBeVisible();
  await page.getByRole("dialog", { name: "领取初始密码" })
    .getByRole("button", { name: "关闭", exact: true }).click();
  // 仅预览，不提交更正或正式转岗，后续继续用原部门和原授权验证员工登录。
  await page.getByLabel("搜索姓名或工号").fill("WEB" + suffix);
  await page.getByRole("form", { name: "人员筛选" }).getByRole("button", { name: "搜索", exact: true }).click();
  const staffRow = page.getByRole("row").filter({ hasText: "网页验收人员" + suffix });
  await page.getByLabel("筛选账号状态").selectOption("PENDING");
  await expect(staffRow).toContainText("待设密");
  await page.getByRole("button", { name: "一键重置待设密密码" }).click();
  const pendingList = page.getByRole("dialog", { name: "核对批量重置名单" });
  await expect(pendingList).toContainText("1 个待设密账号");
  await expect(pendingList.getByRole("row").last()).toContainText("网页验收部门" + suffix);
  await pendingList.getByRole("button", { name: "取消" }).click();
  await staffRow.getByRole("link", { name: "查看权限" }).click();
  await expect(page).toHaveURL(/roles\?view=effective&userId=/);
  await page.goBack();
  await expect(page.getByLabel("搜索姓名或工号")).toHaveValue("WEB" + suffix);
  await expect(page.getByLabel("筛选账号状态")).toHaveValue("PENDING");
  await staffRow.getByRole("button", { name: "编辑", exact: true }).click();
  const editor = page.getByRole("dialog", { name: "编辑人员" });
  const department = editor.getByLabel("所属部门");
  const current = await department.inputValue();
  const target = await department.locator(`option:enabled:not([value="${current}"])`).first().getAttribute("value");
  await department.selectOption(target!);
  await expect(editor.getByRole("button", { name: "保存", exact: true })).toBeDisabled();
  await editor.getByRole("button", { name: /资料更正/ }).click();
  await expect(editor.locator(".change-impact")).toContainText("公司级角色");
  await expect(editor.getByRole("button", { name: "确认更正" })).toBeDisabled();
  await editor.getByLabel("部门更正原因").fill("仅验证更正表单");
  await expect(editor.getByRole("button", { name: "确认更正" })).toBeEnabled();
  await editor.getByRole("button", { name: /正式转岗/ }).click();
  await expect(editor.locator(".change-impact")).toContainText("全部角色");
  await expect(editor.getByRole("button", { name: "保存", exact: true })).toBeDisabled();
  await editor.getByRole("link", { name: /前往办理正式转岗/ }).click();
  await expect(page.getByRole("heading", { name: new RegExp("网页验收人员" + suffix) })).toBeVisible();
  await expect(page.getByLabel("新部门")).toHaveValue(target!);
  await expect(page.getByLabel("批准依据")).toHaveValue("");
  await expect(page.getByRole("button", { name: "确认转岗并回收旧授权" })).toBeDisabled();
  await page.getByLabel("批准依据").fill("前一人的记录");
  await page.getByRole("searchbox", { name: "姓名或工号", exact: true }).fill("无匹配的员工" + suffix);
  await page.getByRole("button", { name: "查询", exact: true }).click();
  await expect(page.getByText("未找到员工", { exact: true })).toBeVisible();
  await expect(page.getByLabel("批准依据")).toHaveCount(0);
  await peopleNav.getByRole("link", { name: "员工账号", exact: true }).click();
  await expect(page.getByRole("form", { name: "人员筛选" })).toBeVisible();
  // 使用独立浏览器会话核对授权前后同一员工实际可达的页面。
  const employee = await browser.newPage({ baseURL, ignoreHTTPSErrors: true });
  const employeeNo = "WEB" + suffix;
  const password = "Test" + suffix + "27";
  async function employeeLogin(secret: string) {
    await employee.goto("/");
    await employee.getByLabel("工号或姓名", { exact: true }).fill(employeeNo);
    await employee.getByLabel("登录密码", { exact: true }).fill(secret);
    await employee.getByRole("button", { name: "登录工作台" }).click();
  }
  await employeeLogin(employeeNo);
  await employee.getByLabel("设置新密码", { exact: true }).fill(password);
  await employee.getByLabel("再次输入新密码", { exact: true }).fill(password);
  await employee.getByRole("button", { name: "设置密码", exact: true }).click();
  await expect(employee.getByLabel("登录密码", { exact: true })).toBeVisible();
  await employeeLogin(password);
  await expect(employee.getByRole("navigation", { name: "我的应用" })).toBeVisible();
  await expect(employee.getByRole("link", { name: "系统设置", exact: true })).toHaveCount(0);
  const employeeApps = employee.getByRole("navigation", { name: "我的应用" });
  await employeeApps.getByRole("link", { name: "审批中心", exact: true }).click();
  await expect(employee.getByRole("heading", { name: "审批中心", exact: true })).toBeVisible();
  await expect(employeeApps.getByRole("link", { name: /在途审批改派|审批流程管理/ })).toHaveCount(0);
  // 直接打开管理链接也须回到本人工作台，不能沿用管理员的选中页面。
  for (const route of ["approval-handover", "draft-handover", "duty-coverage", "grant-history", "diagnosis"]) {
    await employee.goto("/platform.html#/" + route);
    await expect(employeeApps.getByRole("link", { name: "首页", exact: true })).toHaveAttribute("aria-current", "page");
    await expect(employee.getByRole("heading", { name: /通用审批改派|遗留草稿接管|职责与交接|授权变更记录|公盘权限诊断/ })).toHaveCount(0);
  }
  await employee.goto("/platform.html#/technical-library");
  await expect(employee.locator(".tech-index-heading")).toBeVisible();
  await expect(employee.getByRole("link", { name: "技术文库管理", exact: true })).toHaveCount(0);
  await employee.goto("/platform.html#/drive");
  await expect(employee.getByRole("group", { name: "资料空间分组" })).toBeVisible();
  await employee.getByRole("group", { name: "资料空间分组" }).getByRole("button", { name: "我能查看的文件" }).click();
  await expect(employee.getByPlaceholder("搜索我能查看的文件")).toBeVisible();
  await expect(employee.getByText(/当前为(平台|公盘)管理员视图/)).toHaveCount(0);
  await expect(employee.getByRole("button", { name: "目录与权限", exact: true })).toHaveCount(0);
  await employee.goto("/platform.html#/library-admin");
  await expect(employee.getByRole("navigation", { name: "我的应用" })).toBeVisible();
  await page.getByLabel("搜索姓名或工号").fill("WEB" + suffix);
  await page.getByRole("main").getByRole("button", { name: "搜索", exact: true }).click();
  await expect(
    page.getByRole("cell", { name: "网页验收人员" + suffix + " WEB" + suffix, exact: true }),
  ).toBeVisible();
  // 从人员行进入时锁定已经选中的员工，取消后可以继续使用原来的筛选结果。
  const quickAssign = page.getByRole("button", { name: "分配角色 · 网页验收人员" + suffix + " " + employeeNo });
  await quickAssign.click();
  const direct = page.getByRole("dialog", { name: "分配人员角色" });
  await expect(direct.getByText(employeeNo, { exact: true })).toBeVisible();
  await expect(direct.getByRole("combobox", { name: "选择人员" })).toHaveCount(0);
  await expect(direct.getByRole("radio", { name: "职员", exact: true })).toBeChecked();
  const directSave = direct.getByRole("button", { name: "保存角色" });
  await expect(directSave).toBeDisabled();
  await direct.getByRole("radio", { name: "未分配公盘角色", exact: true }).check();
  await expect(direct.getByRole("status")).toContainText("将移除 公盘 · 职员");
  await direct.getByRole("radio", { name: "职员", exact: true }).check();
  await expect(directSave).toBeDisabled();
  await direct.getByRole("checkbox", { name: "周会组织人员", exact: true }).check();
  await expect(direct.getByRole("status")).toContainText("将新增 平台 · 周会组织人员");
  await expect(directSave).toBeEnabled();
  await direct.getByRole("button", { name: "取消", exact: true }).click();
  await expect(quickAssign).toBeFocused();
  await expect(page.getByLabel("搜索姓名或工号")).toHaveValue(employeeNo);
  await page.getByRole("link", { name: "人员授权", exact: true }).click();
  const roleDialog = page
    .getByRole("dialog")
    .filter({ has: page.getByRole("heading", { name: "分配人员角色" }) });
  const employeeSelect = roleDialog.getByRole("combobox", { name: "选择人员" });
  await employeeSelect.click();
  await employeeSelect.fill("WEB" + suffix);
  await roleDialog
    .getByRole("option", { name: `网页验收人员${suffix}（WEB${suffix}）`, exact: true })
    .click();
  // 新员工自动取得公盘职员角色，额外授予周会组织人员才能验证任职发生变化。
  await expect(roleDialog.getByRole("radio", { name: "职员", exact: true })).toBeChecked();
  await roleDialog.getByRole("heading", { name: "分配人员角色", exact: true }).click();
  const organizer = roleDialog.getByRole("checkbox", { name: "周会组织人员", exact: true });
  await expect(organizer).not.toBeChecked();
  await organizer.check();
  await roleDialog.getByRole("checkbox", { name: "业务管理员", exact: true }).check();
  await expect(roleDialog.getByRole("button", { name: "保存角色" })).toBeDisabled();
  await roleDialog.getByRole("checkbox", { name: "技术文库管理", exact: true }).check();
  // 删除职责须配套选择管理范围，去掉删除职责后可继续提交其它任职。
  const deleteFlow = roleDialog.getByRole("checkbox", { name: "审批流程 · 删除", exact: true });
  const ownFlow = roleDialog.getByRole("checkbox", { name: "审批流程 · 管理本人", exact: true });
  await deleteFlow.check();
  await expect(roleDialog.getByRole("alert")).toContainText("请同时选择");
  await expect(roleDialog.getByRole("button", { name: "保存角色" })).toBeDisabled();
  await ownFlow.check();
  await expect(roleDialog.getByRole("button", { name: "保存角色" })).toBeEnabled();
  await ownFlow.uncheck();
  await deleteFlow.uncheck();
  await roleDialog.getByRole("button", { name: "保存角色" }).click();
  const assignment = page.waitForResponse(response =>
    response.request().method() === "PUT" && /\/admin\/users\/[^/]+\/roles$/.test(response.url()));
  await verify(page);
  const saved = await assignment;
  expect(saved.ok()).toBeTruthy();
  await expect(roleDialog).not.toBeVisible();
  await expect(page.locator(".effective-permissions h2")).toContainText(employeeNo);
  await expect(page.locator(".action-row").filter({ hasText: "PLATFORM.LIBRARY_MANAGE" })).toContainText("技术文库管理 · 允许");
  const assignedRoles = await page.request.get(saved.url());
  expect(assignedRoles.ok()).toBeTruthy();
  expect((await assignedRoles.json()).data.roles).toEqual(expect.arrayContaining([
    expect.objectContaining({ module: "DRIVE", code: "STAFF" }),
    expect.objectContaining({ module: "PLATFORM", code: "MEETING_ORGANIZER" }),
    expect.objectContaining({ module: "PLATFORM", code: "BUSINESS_ADMIN" }),
    expect.objectContaining({ module: "PLATFORM", code: "LIBRARY_MANAGER" }),
  ]));
  await employeeLogin(password);
  const applications = employee.getByRole("navigation", { name: "我的应用", exact: true });
  await applications.getByRole("link", { name: "技术文库", exact: true }).click();
  await applications.getByRole("link", { name: "技术文库管理", exact: true }).click();
  await expect(employee.getByRole("heading", { name: "技术文库管理" })).toBeVisible();
  await expect(employee.getByRole("link", { name: "系统设置", exact: true })).toHaveCount(0);
  const forbidden = await employee.request.get(saved.url().replace(/\/roles$/, "/effective-permissions"));
  expect(forbidden.status()).toBe(403);
  await employee.goto("/platform.html#/roles?view=effective");
  await expect(employee.getByRole("heading", { name: "有效权限查询", exact: true })).toHaveCount(0);
  await employee.goto("/platform.html#/community-admin");
  await expect(employee.getByRole("navigation", { name: "我的应用" })).toBeVisible();
  await employee.close();
  await page.getByRole("link", { name: "角色权限模板", exact: true }).click();
  await page.getByRole("article").filter({
    has: page.getByRole("heading", { name: "周会组织人员", exact: true }),
  }).getByRole("button", { name: /查看权限/ }).click();
  await expect(page.getByRole("heading", { name: "周会组织人员 · 权限配置" })).toBeVisible();
  const template = page.getByRole("dialog", { name: "周会组织人员 · 权限配置" });
  await expect(template.getByText(/[1-9]\d* 个在任账号使用此模板/)).toBeVisible();
  await expect(template.getByRole("combobox").first()).toBeDisabled();
  await template.getByRole("button", { name: "编辑角色模板" }).click();
  await expect(template.getByRole("combobox").first()).toBeEnabled();
  await expect(template.getByRole("button", { name: "保存权限" })).toBeDisabled();
  await page.getByRole("button", { name: "关闭", exact: true }).click();
  await page.getByRole("link", { name: "运维与审计", exact: true }).click();
  await page.getByRole("link", { name: "审计查询", exact: true }).click();
  await page.getByLabel("请求编号").fill(saved.headers()["x-request-id"]!);
  await page.getByRole("button", { name: "查询", exact: true }).click();
  await expect(
    page.getByRole("cell", { name: "分配角色", exact: true }).first(),
  ).toBeVisible();
  await page.screenshot({
    path: resolve(screenshots, "audit-desktop.png"),
    fullPage: true,
  });
  expect(errors).toEqual([]);
});

test("电脑浏览器排版、Cookie 与浏览器存储边界", async ({ page }) => {
  const errors: string[] = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.goto("/");
  await expect(page.getByRole("heading", { name: "欢迎回来" })).toBeVisible();
  await expect(
    page.getByText("登录已失效，请重新登录", { exact: true }),
  ).toHaveCount(0);
  await page.screenshot({
    path: resolve(screenshots, "login-desktop.png"),
    fullPage: true,
  });
  await signIn(page);
  // 用户确认本批仅验收电脑端；不继续手机端专项适配或验收。
  for (const width of [1440, 1280, 1920]) {
    await page.setViewportSize({ width, height: 1000 });
    await page.getByRole("banner").getByRole("link", { name: "返回工作台首页" }).click();
    await expect(
      page.getByRole("heading", { name: /好！平台管理员/ }),
    ).toBeVisible();
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= innerWidth,
      ),
    ).toBe(true);
    await page.screenshot({
      path: resolve(screenshots, `workspace-${width}.png`),
      fullPage: true,
    });
    await page.getByRole("link", { name: "系统设置", exact: true }).click();
    await page.getByRole("navigation", { name: "系统设置", exact: true })
      .getByRole("link", { name: "员工账号", exact: true }).click();
    await expect(page.getByRole("heading", { name: "组织与人员" })).toBeVisible();
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= innerWidth,
      ),
    ).toBe(true);
    await page.screenshot({
      path: resolve(screenshots, `people-${width}.png`),
      fullPage: true,
    });
  }
  const profile = await (await page.request.get("/api/v1/auth/me")).json();
  const lastQuoteKey = `ims-home-quote-last:${profile.data.user.id}`;
  const storage = await page.evaluate(key => ({
    local: Object.keys(localStorage),
    session: Object.keys(sessionStorage),
    validQuoteMarker: /^[0-9a-f]{1,8}$/.test(sessionStorage.getItem(key) ?? ""),
    sessionCookieVisible: document.cookie.includes("IMS_SESSION"),
  }), lastQuoteKey);
  expect(storage.local).toEqual([]);
  // 首页仅暂存本人的上一条首页词指纹，其他键或内容仍会使验收失败。
  expect(storage.session).toEqual([lastQuoteKey]);
  expect(storage.validQuoteMarker).toBe(true);
  expect(storage.sessionCookieVisible).toBe(false);
  await page.getByRole("button", { name: /账号菜单$/ }).click();
  await page.getByRole("button", { name: "退出登录", exact: true }).click();
  await expect(page.getByRole("heading", { name: "欢迎回来" })).toBeVisible();
  expect(errors).toEqual([]);
});
