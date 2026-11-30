"use strict";
// NSSM 托管一个固定 HTTPS 入口；两个 JVM 继承原服务账号、工作目录和业务配置。
const fs = require("node:fs");
const path = require("node:path");
const https = require("node:https");
const http = require("node:http");
const { spawn } = require("node:child_process");
const { setTimeout: delay } = require("node:timers/promises");
const [directory, java, ...original] = process.argv.slice(2);
const at = (name) => path.join(directory, name);
const text = (name) => fs.readFileSync(at(name), "utf8").trim();
const port = Number(process.env.IMS_EDGE_PORT || 5200);
const slots = (process.env.IMS_EDGE_SLOTS || "15201,15202")
  .split(",")
  .map(Number);
const jarIndex = original.indexOf("-jar");
if (jarIndex < 0 || !original[jarIndex + 1])
  throw Error("缺少原服务的 Java 启动参数");
let active;
const children = new Set();

function atomic(name, value) {
  fs.writeFileSync(at(name + ".tmp"), value);
  fs.renameSync(at(name + ".tmp"), at(name));
}

// 只读取 TLS 所需的配置。部署包使用的 .properties 与 NSSM 环境均可沿用。
function certificate() {
  const settings = Object.fromEntries(
    original
      .filter((v) => /^(-D|--).+=/.test(v))
      .map((v) => {
        const n = v.indexOf("=");
        return [v.slice(2, n), v.slice(n + 1)];
      }),
  );
  const env = process.env;
  const file =
    settings["spring.config.additional-location"] ||
    env.SPRING_CONFIG_ADDITIONAL_LOCATION;
  const props = {};
  if (file && /^(?:optional:)?file:.*\.properties$/i.test(file)) {
    for (const line of fs
      .readFileSync(file.replace(/^(?:optional:)?file:/i, ""), "utf8")
      .split(/\r?\n/)) {
      const m = line.match(/^\s*([\w.-]+)\s*=\s*(.*)$/);
      if (m) props[m[1]] = m[2].replace(/\\\\/g, "\\");
    }
  }
  const get = (key, alias) =>
    settings[key] ??
    env[key.toUpperCase().replaceAll(".", "_").replaceAll("-", "_")] ??
    props[key] ??
    settings[alias] ??
    env[alias] ??
    props[alias];
  const location = get("server.ssl.key-store", "IMS_PLATFORM_TLS_KEYSTORE");
  const passphrase = get(
    "server.ssl.key-store-password",
    "IMS_PLATFORM_TLS_PASSWORD",
  );
  if (!location || !passphrase)
    throw Error("无法读取原服务的 PKCS12 路径和口令");
  return { pfx: fs.readFileSync(location.replace(/^file:/i, "")), passphrase };
}

async function check(slot, route, expected) {
  const response = await fetch("http://127.0.0.1:" + slot.port + route, {
    signal: AbortSignal.timeout(4000),
  });
  const body = await response.text();
  if (response.status !== expected)
    throw Error(route + " HTTP " + response.status);
  return body;
}

async function boot(revision, backendPort) {
  if (!/^[0-9a-f]{40}$/.test(revision)) throw Error("无效的构建版本");
  const args = [...original];
  args[jarIndex + 1] = at(revision + ".jar");
  // 以槽专用值覆盖原端口参数，保留所有其他 JVM 和 Spring 参数。
  const overrides = {
    "server.port": backendPort,
    "server.address": "127.0.0.1",
    "server.ssl.enabled": "false",
    "server.forward-headers-strategy": "native",
    "spring.web.resources.static-locations":
      "classpath:/META-INF/resources/,classpath:/resources/,classpath:/static/,classpath:/public/," +
      require("node:url").pathToFileURL(at("public") + path.sep).href,
    "logging.file.name": at("platform-" + backendPort + ".log"),
    "spring.task.scheduling.shutdown.await-termination": "true",
    "spring.task.scheduling.shutdown.await-termination-period": "120s",
  };
  const filtered = args.filter(
    (a) => !Object.keys(overrides).some((k) => a.startsWith("--" + k + "=")),
  );
  for (const [k, v] of Object.entries(overrides))
    filtered.push("--" + k + "=" + v);
  const child = spawn(java, filtered, {
    windowsHide: true,
    stdio: ["pipe", "inherit", "inherit"],
    env: {
      ...process.env,
      IMS_SLOT_REVISION: revision,
      IMS_SLOT_DIRECTORY: directory,
    },
  });
  const slot = {
    revision,
    port: backendPort,
    child,
    count: 0,
    agent: new http.Agent({ keepAlive: true }),
  };
  children.add(slot);
  child.on("error", () => {
    slot.failed = true;
    children.delete(slot);
  });
  child.once("exit", () => {
    children.delete(slot);
    slot.agent.destroy();
    slot.failed = true;
    if (active === slot) process.exit(1);
  });
  let reason = "启动超时";
  try {
    const deadline = Date.now() + 120000;
    while (Date.now() < deadline && !slot.failed) {
      try {
        if ((await check(slot, "/_ims/ready", 200)) !== revision)
          throw Error("版本不符");
        await check(slot, "/platform.html", 200);
        await check(slot, "/api/v1/auth/me", 401);
        return slot;
      } catch (e) {
        reason = e.message;
      }
      await delay(1000);
    }
    throw Error("候选服务未就绪：" + reason);
  } catch (e) {
    child.kill();
    throw e;
  }
}

// 逐请求选槽。关闭网页时释放上游连接，绝不重放已发出的业务写请求。
function proxy(req, res) {
  if (
    !active ||
    !req.url.startsWith("/") ||
    req.url.startsWith("//") ||
    req.url.startsWith("/_ims/")
  ) {
    res.writeHead(404).end();
    return;
  }
  const slot = active,
    headers = { ...req.headers };
  for (const key of [
    ...String(headers.connection || "")
      .split(",")
      .map((v) => v.trim().toLowerCase()),
    "connection",
    "keep-alive",
    "transfer-encoding",
    "upgrade",
    "proxy-connection",
    "te",
    "trailer",
    "forwarded",
    "x-forwarded-for",
    "x-forwarded-host",
    "x-forwarded-port",
    "x-forwarded-proto",
  ])
    delete headers[key];
  headers["x-forwarded-for"] = req.socket.remoteAddress.replace(
    /^::ffff:/i,
    "",
  );
  headers["x-forwarded-proto"] = "https";
  headers["x-forwarded-port"] = String(port);
  const upstream = http.request(
    {
      hostname: "127.0.0.1",
      port: slot.port,
      method: req.method,
      path: req.url,
      headers,
      agent: slot.agent,
    },
    (reply) => {
      const h = { ...reply.headers };
      delete h.connection;
      delete h["keep-alive"];
      delete h["transfer-encoding"];
      h["x-ims-revision"] = slot.revision;
      res.writeHead(reply.statusCode, h);
      reply.on("error", () => res.destroy());
      reply.pipe(res);
    },
  );
  slot.count++;
  upstream.once("close", () => {
    slot.count--;
  });
  upstream.on("error", () => {
    if (!res.headersSent) res.writeHead(502).end();
    else res.destroy();
  });
  res.on("close", () => {
    if (!res.writableFinished) upstream.destroy();
  });
  req.on("error", () => upstream.destroy());
  req.pipe(upstream);
}

async function run() {
  const server = https.createServer(certificate(), proxy);
  active = await boot(text("active"), slots[0]);
  await new Promise((resolve, reject) =>
    server
      .once("error", reject)
      .listen(
        port,
        process.env.IMS_EDGE_ADDRESS || text("listen-address"),
        resolve,
      ),
  );
  for (;;) {
    await delay(250);
    if (!fs.existsSync(at("requested"))) continue;
    const revision = text("requested");
    let error;
    try {
      if (revision !== active.revision) {
        const old = active,
          nextPort = slots.find((p) => p !== old.port);
        const deadline = Date.now() + 120000;
        while ([...children].some((s) => s.port === nextPort)) {
          if (Date.now() >= deadline)
            throw Error("上一实例仍在处理请求，请稍后重试");
          await delay(200);
        }
        const next = await boot(revision, nextPort);
        try {
          atomic("active", revision);
        } catch (e) {
          next.child.stdin.end();
          throw e;
        }
        active = next;
        // 等旧请求把上游响应读完，下载和保存均不在切换时强行中止。
        (async () => {
          while (old.count > 0) await delay(100);
          old.agent.destroy();
          old.child.stdin.end();
        })();
      }
    } catch (e) {
      error = e.message;
    }
    atomic(
      "result.json",
      JSON.stringify({ revision, active: active.revision, error }),
    );
    fs.unlinkSync(at("requested"));
  }
}
async function main() {
  if (process.env.IMS_EDGE_VALIDATE_CERTIFICATE === "1") {
    https.createServer(certificate());
    return;
  }
  await run();
}
main().catch((e) => {
  console.error("蓝绿入口启动失败：" + e.message);
  process.exit(1);
});
