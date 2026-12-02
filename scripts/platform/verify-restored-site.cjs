#!/usr/bin/env node
"use strict";
/** 临时启动恢复站点，使用包内证书验证本机 HTTPS、数据库就绪和匿名保护，检查后关闭。 */
const fs = require("node:fs"), path = require("node:path"), https = require("node:https");
const { spawn, execFileSync } = require("node:child_process");
const { randomBytes, X509Certificate } = require("node:crypto");
const { setTimeout: delay } = require("node:timers/promises");
const assert = require("node:assert/strict"), maintenance = require("./maintenance.cjs");

async function verify(configFile, jarFile, javaFile) {
  const file = maintenance.safe(configFile), root = path.dirname(file);
  const config = JSON.parse(fs.readFileSync(file,"utf8"));
  const report = JSON.parse(fs.readFileSync(path.join(root,"restore-report.json"),"utf8"));
  assert.equal(report.state,"RESTORED_VERIFIED_NOT_OPENED");
  assert.equal(config.IMS_PLATFORM_ISOLATED_RESTORE,"true");
  assert.equal(config.IMS_PLATFORM_BIND_ADDRESS,"127.0.0.1");
  assert.match(config.IMS_PLATFORM_DB_URL,/^jdbc:postgresql:\/\/(?:127\.0\.0\.1|localhost):\d+\/ims_platform_test_restore_[a-z0-9_]+$/);
  assert.equal(config.IMS_PLATFORM_LEDGER_ROOT,path.join(root,"ledger"));
  const certificate = maintenance.safe(config.IMS_PLATFORM_TLS_KEYSTORE);
  assert.ok(maintenance.inside(path.join(root,"privateConfiguration"),certificate),"恢复证书必须来自本次核验的私有配置目录");
  const java = maintenance.safe(javaFile), jar = maintenance.safe(jarFile);
  const port = Number(config.IMS_PLATFORM_PORT);
  assert.ok(Number.isInteger(port)&&port>1024&&port<=65535&&!(await maintenance.listening(port)),"恢复端口无效或已被占用");
  const revision = randomBytes(20).toString("hex");
  const probe = path.join(root,"site-probe-"+revision);
  maintenance.privateDirectory(probe);
  // 临时槽没有 active 文件，任何定时器都不能取得执行权；管道关闭后由 Spring 正常停机。
  const env = { ...process.env, ...config, IMS_SLOT_REVISION: revision, IMS_SLOT_DIRECTORY: probe };
  const keytool = path.join(path.dirname(java),process.platform==="win32"?"keytool.exe":"keytool");
  const list = execFileSync(keytool,["-list","-rfc","-keystore",certificate,"-storetype","PKCS12","-storepass:env","IMS_PLATFORM_TLS_PASSWORD"],{env,windowsHide:true,encoding:"utf8"});
  const ca = list.match(/-----BEGIN CERTIFICATE-----[\s\S]*?-----END CERTIFICATE-----/g);
  assert.ok(ca?.length,"恢复包中没有可验证的 TLS 证书");
  const pins = ca.map(pem=>new X509Certificate(pem).fingerprint256);
  function get(route) {
    return new Promise((resolve,reject)=>{
      const request=https.get({hostname:"127.0.0.1",port,path:route,ca,allowPartialTrustChain:true,
        // 演练连接固定回环地址，验证对端出示归档证书，适配正式证书使用的内网域名。
        checkServerIdentity:(_host,peer)=>pins.includes(peer.fingerprint256)?undefined:Error("恢复站点证书不符"),
        signal:AbortSignal.timeout(3000)},response=>{
        const chunks=[];response.on("data",chunk=>chunks.push(chunk));
        response.on("end",()=>resolve({status:response.statusCode,headers:response.headers,body:Buffer.concat(chunks).toString("utf8")}));
        response.on("error",reject);
      });
      request.on("error",reject);
    });
  }
  const log = fs.openSync(path.join(probe,"application.log"),"wx",0o600);
  const child = spawn(java,["-jar",jar,"--server.address=127.0.0.1","--server.port="+port,
    "--spring.datasource.url="+config.IMS_PLATFORM_DB_URL],{env,cwd:root,windowsHide:true,stdio:["pipe",log,log]});
  fs.closeSync(log);
  const exited = new Promise(resolve=>{child.once("error",resolve);child.once("exit",resolve);});
  let ready = false, catalogWatermark;
  try{
    const deadline=Date.now()+120000;
    while(Date.now()<deadline&&child.exitCode===null){
      try{
        const response=await get("/_ims/ready");
        if(response.status===200&&response.body===revision){
          const databaseEpoch=Number(response.headers["x-ims-catalog-database-epoch"]);
          const ledgerEpoch=Number(response.headers["x-ims-catalog-ledger-epoch"]);
          if(Number.isInteger(databaseEpoch)&&databaseEpoch>=0&&databaseEpoch===ledgerEpoch){
            catalogWatermark={databaseEpoch,ledgerEpoch};
            ready=true;
          }
        }
      }catch{/* 启动期间尚未开始监听。 */}
      if(ready)break;
      if(await Promise.race([exited.then(()=>true),delay(500,false)]))break;
    }
    assert.ok(ready,"恢复站点未通过数据库就绪检查，请查看此次 site-probe 目录内的日志");
    if(report.catalogWatermark)assert.deepEqual(catalogWatermark,report.catalogWatermark,"启动实测目录水位与恢复报告不符");
    assert.equal((await get("/platform.html")).status,200,"恢复包中的平台首页不可用");
    assert.equal((await get("/api/v1/auth/me")).status,401,"恢复站点的匿名身份检查失败");
  }finally{
    child.stdin.end();
    if(!await Promise.race([exited.then(()=>true),delay(15000,false,{ref:false})]))child.kill();
    await exited;
  }
  const result={state:"RESTORED_SITE_CHECKED_AND_CLOSED",httpsCertificateMatched:true,databaseReady:true,homepageReady:true,anonymousAccessDenied:true,catalogWatermark};
  fs.writeFileSync(path.join(probe,"result.json"),JSON.stringify(result,null,2),{flag:"wx",mode:0o600});
  return result;
}
if(require.main===module)verify(...process.argv.slice(2)).then(result=>console.log(JSON.stringify(result))).catch(error=>{console.error(error.message);process.exitCode=1;});
