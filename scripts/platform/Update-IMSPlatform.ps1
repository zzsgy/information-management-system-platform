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
      [Parameter(ParameterSetName='Build')][switch]$BuildOnly)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$server = '192.168.20.222'
$port = 5200
$serviceName = 'IMS-Platform'
$remote = 'https://github.com/zzsgy/information-management-system-platform.git'
$source = 'E:\XinxiGuanliXitong\updates\platform-git-source'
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
            if ((Get-LiveJar) -eq $ExpectedJar) {
                if ((Get-PlatformStatus '/platform.html') -eq 200 -and (Get-PlatformStatus '/api/v1/auth/me') -eq 401) { return }
            }
        } catch { Write-Verbose $_ }
        Start-Sleep -Seconds 2
    } while ([datetime]::UtcNow -lt $deadline)
    throw '平台未在两分钟内通过 HTTPS 首页及会话接口检查。'
}

function Get-PlatformStatus([string]$Path) {
    $request = [Net.WebRequest]::Create($url + $Path)
    $request.Proxy = $null
    $request.Timeout = 5000
    $request.AllowAutoRedirect = $false
    try { $response = $request.GetResponse() }
    catch [Net.WebException] {
        $response = $_.Exception.Response
        if (!$response) { throw }
    }
    try { return [int]$response.StatusCode } finally { $response.Close() }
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
$live = Get-LiveJar
Wait-Platform $live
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
    if (!$BuildOnly -and (Test-Path -LiteralPath $receipt)) {
        $last = Get-Content -LiteralPath $receipt -Raw | ConvertFrom-Json
        if ($last.revision -eq $revision -and $last.sha256 -eq (Get-FileHash -LiteralPath $live).Hash) {
            Write-Host "服务已运行 $revision。"; return
        }
    }
    & (Join-Path $source 'scripts/platform/build.ps1')
    $artifact = Join-Path $source 'backend/target-platform/archive-service-0.1.0.jar'
    $hash = (Get-FileHash -LiteralPath $artifact).Hash
    if ($BuildOnly) { Write-Host "构建验收通过：$revision；应用 SHA256：$hash。线上服务仍在运行。"; return }
    $stamp = Get-Date -Format 'yyyyMMdd-HHmmss-ffff'
    $stage = "$live.$stamp.new"
    $backup = "$live.$stamp.bak"
    Copy-Item -LiteralPath $artifact -Destination $stage
    try {
        if ((Get-FileHash -LiteralPath $stage).Hash -ne $hash -or (Get-LiveJar) -ne $live) { throw '切换前校验失败。' }
        Stop-Service -Name $serviceName -ErrorAction Stop
        try {
            [IO.File]::Replace($stage,$live,$backup)
            Start-Service -Name $serviceName
            Wait-Platform $live
        } catch {
            $failure = $_.Exception.Message
            if (Test-Path -LiteralPath $backup) {
                Stop-Service -Name $serviceName
                [IO.File]::Replace($backup,$live,"$live.$stamp.failed")
            }
            Start-Service -Name $serviceName
            Wait-Platform $live
            throw "更新失败，原应用已恢复并通过检查。原因：$failure"
        }
        @{revision=$revision;sha256=$hash;backup=$backup} | ConvertTo-Json | Set-Content -LiteralPath $receipt
        Write-Host "部署成功：$revision；上一版应用：$backup"
    } finally {
        if (Test-Path -LiteralPath $stage) { Remove-Item -LiteralPath $stage }
    }
} finally { $lock.Dispose() }
