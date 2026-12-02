#Requires -Version 5.1
#Requires -RunAsAdministrator
<#
.SYNOPSIS
在 192.168.20.222 上从平台仓库 main 更新 IMS-Platform 的应用 JAR。
.PARAMETER CheckOnly
仅核对部署环境、当前服务及 Git 访问，不拉取、不构建、不重启服务。
.PARAMETER BuildOnly
拉取并完整构建平台，验证部署账号可用的依赖与缓存；构建后退出。
#>
[CmdletBinding(DefaultParameterSetName='Deploy')]
param([Parameter(ParameterSetName='Check')][switch]$CheckOnly,
      [Parameter(ParameterSetName='Build')][switch]$BuildOnly,
      [Parameter(ParameterSetName='Deploy')][Parameter(ParameterSetName='Build')][string]$AcceptanceReceipt)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$server = '192.168.20.222'
$port = 5200
$serviceName = 'IMS-Platform'
$remote = 'https://github.com/zzsgy/information-management-system-platform.git'
$source = 'E:\XinxiGuanliXitong\updates\platform-git-source'
$slotRoot = Join-Path (Split-Path $source) 'blue-green'
$url = "https://${server}:$port"

function Invoke-Git([string[]]$Arguments) {
    & git.exe @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Git 操作失败：$($Arguments[0])" }
}

function Get-LiveJar {
    # NSSM 可能先启动 PowerShell，再由脚本启动 Java。按端口进程向上核对服务归属。
    $service = Get-CimInstance Win32_Service -Filter "Name='$serviceName'"
    $owners = @(Get-NetTCPConnection -State Listen -LocalPort $port | Select-Object -ExpandProperty OwningProcess -Unique)
    if ($service.State -ne 'Running' -or $owners.Count -ne 1) { throw '无法确认 5200 的运行服务。' }
    $java = Get-CimInstance Win32_Process -Filter "ProcessId=$($owners[0])"
    $proc = $java
    while ($proc -and $proc.ProcessId -ne $service.ProcessId) {
        $proc = Get-CimInstance Win32_Process -Filter "ProcessId=$($proc.ParentProcessId)"
    }
    if ($proc -and $java.Name -eq 'node.exe' -and $java.CommandLine.Contains((Join-Path $slotRoot 'blue-green.cjs'))) {
        $activeRevision = [IO.File]::ReadAllText((Join-Path $slotRoot 'active')).Trim()
        if ($activeRevision -notmatch '^[a-f0-9]{40}$') { throw '入口记录的版本无效。' }
        return (Get-Item -LiteralPath (Join-Path $slotRoot "$activeRevision.jar")).FullName
    }
    if (!$proc -or $java.Name -notin 'java.exe','javaw.exe' -or
        $java.CommandLine -notmatch '(?i)\s-jar\s+(?:"([^"]+)"|(\S+))') { throw '未能从 IMS-Platform 的监听进程识别应用 JAR。' }
    $path = ($Matches[1],$Matches[2] -join '')
    if ($path -notmatch '^(?:[A-Za-z]:[\\/]|\\\\)') {
        throw "运行中的 Java 使用相对路径 $path，无法确定实际文件位置。"
    }
    return (Get-Item -LiteralPath $path).FullName
}

function Wait-Platform([string]$ExpectedJar) {
    $deadline = [datetime]::UtcNow.AddMinutes(2)
    do {
        try {
            $running = Get-LiveJar
            if ($running -eq $ExpectedJar) {
                $expectedRevision = if ((Split-Path $ExpectedJar) -eq $slotRoot) { [IO.Path]::GetFileNameWithoutExtension($ExpectedJar) }
                $homeStatus = Get-PlatformStatus '/platform.html' $expectedRevision
                $sessionStatus = Get-PlatformStatus '/api/v1/auth/me'
                if ($homeStatus -eq 200 -and $sessionStatus -eq 401) { return }
                $reason = "首页 HTTP $homeStatus（预期 200），会话接口 HTTP $sessionStatus（预期 401）"
            } else {
                $reason = "监听进程使用 $running，预期 $ExpectedJar"
            }
        } catch { $reason = $_.Exception.Message }
        Write-Verbose $reason
        Start-Sleep -Seconds 2
    } while ([datetime]::UtcNow -lt $deadline)
    throw "平台未在两分钟内通过健康检查。最后一次检查：$reason"
}

function Get-PlatformStatus([string]$Path,[string]$ExpectedRevision) {
    # 部署账号可能没有员工电脑的内网根证书。复用项目内的公司公钥，仍验证服务器身份。
    $root = Join-Path $source 'desktop/todo-helper/IMS-LAN-CA.cer'
    $status = @'
const https = require('node:https');
const fs = require('node:fs');
const { X509Certificate } = require('node:crypto');
const [url, root] = process.argv.slice(2);
const options = {};
if (fs.existsSync(root)) {
    const cert = new X509Certificate(fs.readFileSync(root));
    if (cert.fingerprint256.replaceAll(':', '') !== '5E203EB5F874567A1B1B34B7E9B621BC40F76692F9D8FA2E4A6792717A5A375E') {
        throw new Error('Unexpected IMS LAN CA fingerprint');
    }
    options.ca = cert.toString();
}
https.get(url, { ...options, signal: AbortSignal.timeout(5000) }, response => {
    if (process.argv[4] && response.headers['x-ims-revision'] !== process.argv[4]) {
        console.log('Unexpected gateway revision'); process.exitCode = 1;
    } else console.log(response.statusCode);
    response.destroy();
}).on('error', error => { console.log(error.code + ': ' + error.message); process.exitCode = 1; });
'@ | node.exe --use-system-ca - ($url + $Path) $root $ExpectedRevision
    if ($LASTEXITCODE -ne 0) { throw "HTTPS 请求 $Path 失败：$status" }
    return [int]$status
}

if (!(Get-NetIPAddress -AddressFamily IPv4 -IPAddress $server -ErrorAction SilentlyContinue)) {
    throw "请在 $server 宿主机上运行。"
}
# 复用宿主机的便携工具，仅配置本次部署进程，服务账号继续使用原有环境。
$toolRoot = 'E:\XinxiGuanliXitong\env'
foreach ($entry in @{jdk='javac.exe';maven='mvn.cmd'}.GetEnumerator()) {
    $dir = Join-Path $toolRoot $entry.Key
    if (!(Test-Path -LiteralPath $dir)) { continue }
    $tools = @(Get-ChildItem -LiteralPath $dir -Filter $entry.Value -File -Depth 2 | Where-Object { $_.Directory.Name -eq 'bin' })
    if ($tools.Count -gt 1) { throw "$dir 下存在多个 $($entry.Value)，请确认部署工具版本。" }
    if ($tools.Count -eq 1) {
        $env:Path = $tools[0].Directory.FullName + ';' + $env:Path
        if ($entry.Key -eq 'jdk') { $env:JAVA_HOME = $tools[0].Directory.Parent.FullName }
    }
}
if (Test-Path "$toolRoot\maven-repo") { $env:MAVEN_OPTS = "$env:MAVEN_OPTS -Dmaven.repo.local=$toolRoot\maven-repo" }
if (Test-Path "$toolRoot\npm-cache") { $env:npm_config_cache = "$toolRoot\npm-cache" }
foreach ($bin in "$env:ProgramFiles\Git\cmd","$env:ProgramFiles\nodejs") {
    if (Test-Path -LiteralPath $bin) { $env:Path += ";$bin" }
}
foreach ($tool in 'git.exe','node.exe','npm.cmd','mvn.cmd','javac.exe') { Get-Command $tool | Out-Null }
if (!(Test-Path "$env:WINDIR\Microsoft.NET\Framework64\v4.0.30319\csc.exe")) { throw '缺少托盘助手需要的 .NET Framework 编译器。' }
# 使用独立管理员终端构建，避免测试继承业务库的连接参数。
if ($env:IMS_PLATFORM_DB_URL -or $env:IMS_TEST_DB_URL -or $env:SPRING_DATASOURCE_URL) {
    throw '部署终端带有数据库连接配置，请使用独立的构建终端。'
}
if (!$BuildOnly) {
    $live = Get-LiveJar
    Wait-Platform $live
}
Invoke-Git @('ls-remote','--exit-code',$remote,'refs/heads/main')
if ($CheckOnly) { Write-Host "检查通过。实际部署目标：$live"; return }

$updateDir = Split-Path $source
[IO.Directory]::CreateDirectory($updateDir) | Out-Null
# 多次点击同一命令时，仅允许一个进程使用构建目录和切换应用。
$lock = [IO.File]::Open((Join-Path $updateDir 'platform-deploy.lock'),'OpenOrCreate','Write','None')
try {
    if (!(Test-Path -LiteralPath $source)) {
        Invoke-Git @('clone','--branch','main','--single-branch',$remote,$source)
    }
    if ((Invoke-Git @('-C',$source,'remote','get-url','origin')) -ne $remote -or
        (Invoke-Git @('-C',$source,'branch','--show-current')) -ne 'main' -or
        (Invoke-Git @('-C',$source,'status','--porcelain'))) { throw '部署源码目录的远端、分支或工作区不符合要求。' }
    Invoke-Git @('-C',$source,'fetch','origin','main')
    Invoke-Git @('-C',$source,'merge','--ff-only','FETCH_HEAD')
    $revision = Invoke-Git @('-C',$source,'rev-parse','HEAD')
    if ($revision -ne (Invoke-Git @('-C',$source,'rev-parse','FETCH_HEAD'))) { throw '部署源码包含本地提交。' }
    $receipt = Join-Path $updateDir 'platform-deployed.json'
    if (!$BuildOnly -and $live -eq (Join-Path $slotRoot "$revision.jar")) { Write-Host "服务已运行 $revision。"; return }
    & (Join-Path $source 'scripts/platform/build.ps1')
    $artifact = Join-Path $source 'backend/target-platform/archive-service-0.1.0.jar'
    $hash = (Get-FileHash -LiteralPath $artifact).Hash
    . (Join-Path $source 'scripts/platform/blue-green.ps1')
    if ($BuildOnly) {
        $verified = Confirm-PlatformBuild $artifact $revision $hash $AcceptanceReceipt
        Write-Host "构建验收通过：$revision；应用 SHA256：$hash。"
        return
    }
    $dir = [IO.Directory]::CreateDirectory($slotRoot)
    # 仅管理员及服务账号可选择将由 LocalSystem 启动的版本。
    $acl = [Security.AccessControl.DirectorySecurity]::new()
    $acl.SetAccessRuleProtection($true,$false)
    foreach ($sid in 'S-1-5-18','S-1-5-32-544') {
        $principal = [Security.Principal.SecurityIdentifier]::new($sid)
        $acl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new($principal,'FullControl','ContainerInherit,ObjectInherit','None','Allow'))
    }
    Set-Acl -LiteralPath $dir.FullName -AclObject $acl
    $verified = Stage-PlatformRelease $live $artifact $revision $hash $AcceptanceReceipt
    if ((Split-Path $live) -eq $slotRoot) {
        $gateway = Join-Path $slotRoot 'blue-green.cjs'
        $gatewaySource = Join-Path $source 'scripts/platform/blue-green.cjs'
        if ((Get-FileHash $gatewaySource).Hash -ne (Get-FileHash $gateway).Hash) {
            & node.exe --check $gatewaySource
            if ($LASTEXITCODE) { throw '新版入口程序校验失败。' }
            Copy-Item -LiteralPath $gatewaySource -Destination "$gateway.new" -Force
            [IO.File]::Replace("$gateway.new",$gateway,"$gateway.bak")
            Write-Host '入口程序已准备好，在下个维护窗口重启服务时生效。本次应用照常平滑切换。'
        }
        Switch-PlatformRelease $revision
        try { Wait-Platform (Join-Path $slotRoot "$revision.jar") }
        catch {
            $reason = $_.Exception.Message
            Switch-PlatformRelease ([IO.Path]::GetFileNameWithoutExtension($live))
            Wait-Platform $live
            throw "新版本外部检查失败，已恢复上一版本：$reason"
        }
    }
    else { Install-PlatformGateway $revision }
    @{revision=$revision;sha256=$hash;previous=$live;acceptance=$verified} | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath $receipt -Encoding UTF8
    Write-Host "部署成功：$revision；上一版应用：$live"
} finally { $lock.Dispose() }
