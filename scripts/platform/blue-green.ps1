# 两个版本短时共用数据库，只在旧版可继续读写的情况下执行新迁移。
function Get-Migrations($Archive,[string]$SourceDirectory) {
    $migrations = @{}
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        foreach ($entry in ($Archive.Entries | Where-Object FullName -like 'BOOT-INF/classes/db/platform/*.sql')) {
            $reader = [IO.StreamReader]::new($entry.Open())
            try {
                # 同一 SQL 在 Windows 检出和 Git 源包中可能使用不同换行。
                $sql = $reader.ReadToEnd().Replace("`r`n","`n").Replace("`r","`n")
                if ($SourceDirectory) {
                    $sourceFile = Join-Path $SourceDirectory $entry.Name
                    if (![IO.File]::Exists($sourceFile) -or $sql -cne [IO.File]::ReadAllText($sourceFile).Replace("`r`n","`n").Replace("`r","`n")) {
                        throw "候选 JAR 数据库迁移与验收提交不符：$($entry.Name)"
                    }
                }
                $migrations[$entry.FullName] = [Convert]::ToBase64String($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($sql)))
            } finally { $reader.Dispose() }
        }
    } finally { $sha.Dispose() }
    if ($SourceDirectory -and $migrations.Count -ne @(Get-ChildItem -LiteralPath $SourceDirectory -Filter 'V*__*.sql' -File).Count) {
        throw '候选 JAR 数据库迁移集合与验收提交不符。'
    }
    return $migrations
}

function Confirm-PlatformBuild([string]$Artifact,[string]$Revision,[string]$ExpectedHash,[string]$AcceptanceReceipt) {
    # 旧宿主入口只会调用仓内的 Stage-PlatformRelease，构建凭据应在它切换应用前生成。
    $updateDir = Split-Path $slotRoot
    $gate = Join-Path $PSScriptRoot 'Test-ReleaseAcceptance.ps1'
    $receipt = if ($AcceptanceReceipt) { (Get-Item -LiteralPath $AcceptanceReceipt).FullName } else { Join-Path $updateDir "acceptance\$Revision.json" }
    if (!(Test-Path -LiteralPath $receipt)) {
        & pwsh.exe -NoProfile -File $gate -Receipt $receipt | Out-Host
        if ($LASTEXITCODE -ne 0) { throw '发布专项验收失败。可从验收机提供相同提交的凭据。' }
    }
    $verified = & $gate -Receipt $receipt -VerifyOnly
    if ($verified.revision -cne $Revision) { throw '构建提交与验收凭据不符。' }
    $jarHash = (Get-FileHash -LiteralPath $Artifact -Algorithm SHA256).Hash
    if ($jarHash -ne $ExpectedHash) { throw '候选 JAR 与构建时的 SHA-256 不符。' }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $archive = [IO.Compression.ZipFile]::OpenRead($Artifact)
    try {
        $web = $archive.GetEntry('BOOT-INF/classes/static/platform.html')
        if (!$web -or $web.Length -eq 0) { throw '候选 JAR 缺少平台网页入口。' }
        $stream = $web.Open()
        try { $webHash = (Get-FileHash -InputStream $stream -Algorithm SHA256).Hash } finally { $stream.Dispose() }
        # 相同最大版本号也可能来自旧构建，逐一核对实际打包的迁移内容。
        $null = Get-Migrations $archive (Join-Path $PSScriptRoot '../../backend/src/main/resources/db/platform')
    } finally { $archive.Dispose() }
    $verified | Add-Member -NotePropertyName jarSha256 -NotePropertyValue $jarHash
    $verified | Add-Member -NotePropertyName webEntrySha256 -NotePropertyValue $webHash
    $verified | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $updateDir "platform-built-$Revision.json") -Encoding UTF8
    return $verified
}

function Stage-PlatformRelease([string]$Current,[string]$Artifact,[string]$Revision,[string]$ExpectedHash,[string]$AcceptanceReceipt) {
    $verified = Confirm-PlatformBuild $Artifact $Revision $ExpectedHash $AcceptanceReceipt
    $old = [IO.Compression.ZipFile]::OpenRead($Current)
    try {
        $new = [IO.Compression.ZipFile]::OpenRead($Artifact)
        try {
            $before = Get-Migrations $old
            $after = Get-Migrations $new
            if (!$before.Count) { throw '无法识别当前版本的平台迁移。' }
            foreach ($name in $before.Keys) {
                if ($after[$name] -cne $before[$name]) { throw "已有迁移发生变化：$name。当前版本继续运行。" }
            }
            foreach ($name in $after.Keys) {
                if ($before.ContainsKey($name)) { continue }
                $reader = [IO.StreamReader]::new($new.GetEntry($name).Open())
                try {
                    if ($reader.ReadLine() -cne '-- ims:rolling-compatible') {
                        throw "新增迁移 $name 尚未标记为兼容旧版本，需要在维护窗口发布。"
                    }
                } finally { $reader.Dispose() }
            }
            if (!$new.GetEntry('BOOT-INF/classes/com/company/platform/SlotReadiness.class')) { throw '该构建不支持蓝绿部署。' }
            # 已打开的旧页面可能稍后才请求异步 JS 或 CSS；缓存仅包含构建生成的公开资源。
            $assets = [IO.Directory]::CreateDirectory((Join-Path $slotRoot 'public/assets')).FullName
            foreach ($zip in $old,$new) {
                foreach ($entry in $zip.Entries) {
                    if ($entry.FullName -notmatch '^BOOT-INF/classes/static/assets/([A-Za-z0-9_.-]+-[A-Za-z0-9_-]{8,}\.[A-Za-z0-9]+)$') { continue }
                    $dest = Join-Path $assets $Matches[1]
                    if (!(Test-Path -LiteralPath $dest)) {
                        [IO.Compression.ZipFileExtensions]::ExtractToFile($entry,"$dest.new",$true)
                        [IO.File]::Move("$dest.new",$dest)
                    }
                }
            }
        } finally { $new.Dispose() }
    } finally { $old.Dispose() }
    $target = Join-Path $slotRoot "$Revision.jar"
    if (!(Test-Path -LiteralPath $target) -or (Get-FileHash -LiteralPath $target).Hash -ne $ExpectedHash) {
        Copy-Item -LiteralPath $Artifact -Destination "$target.new" -Force
        if ((Get-FileHash -LiteralPath "$target.new").Hash -ne $ExpectedHash) { throw '发布包复制校验失败。' }
        if (Test-Path -LiteralPath $target) { [IO.File]::Replace("$target.new",$target,"$target.previous") } else { [IO.File]::Move("$target.new",$target) }
    }
    if ((Get-FileHash -LiteralPath $target).Hash -ne $ExpectedHash) { throw '同版本已有不同构建产物，请核对后重试。' }
    return $verified
}

function Install-PlatformGateway([string]$Revision) {
    $svc = Get-CimInstance Win32_Service -Filter "Name='$serviceName'"
    if ($svc.StartName -ne 'LocalSystem' -or [IO.Path]::GetFileName($svc.PathName.Trim('"')) -ne 'nssm.exe') { throw '首次切换仅支持现有的 LocalSystem NSSM 服务。' }
    $key = Get-Item "HKLM:\SYSTEM\CurrentControlSet\Services\$serviceName\Parameters"
    $app = $key.GetValue('Application')
    $params = $key.GetValue('AppParameters')
    if ([IO.Path]::GetFileName($app.Trim('"')) -ne 'java.exe' -or $params -notmatch '(?:^|\s)-jar\s') { throw '未识别到直接启动 Java 的 NSSM 配置。' }
    foreach ($slotPort in 15201,15202) {
        if (Get-NetTCPConnection -LocalPort $slotPort -State Listen -ErrorAction SilentlyContinue) { throw "本机端口 $slotPort 已占用。" }
    }
    $addresses = @(Get-NetTCPConnection -LocalPort $port -State Listen | Select-Object -ExpandProperty LocalAddress -Unique)
    if ($addresses.Count -ne 1) { throw '当前入口使用多个监听地址，请先核对网卡绑定。' }
    [IO.File]::WriteAllText((Join-Path $slotRoot 'listen-address'),$addresses[0])
    $gateway = Join-Path $slotRoot 'blue-green.cjs'
    Copy-Item -LiteralPath (Join-Path $source 'scripts/platform/blue-green.cjs') -Destination $gateway -Force
    $node = (Get-Command node.exe).Source
    & $node --check $gateway
    if ($LASTEXITCODE) { throw '入口程序校验失败。' }
    # 在停服前用相同启动参数试读 PKCS12，口令只经进程环境传递。
    $launchArgs = '"{0}" "{1}" "{2}" {3}' -f $gateway,$slotRoot,$app.Trim('"'),$params
    $probe = [Diagnostics.ProcessStartInfo]::new($node,$launchArgs)
    $probe.UseShellExecute = $false
    $probe.CreateNoWindow = $true
    $probe.WorkingDirectory = $key.GetValue('AppDirectory',[IO.Path]::GetDirectoryName($app.Trim('"')))
    foreach ($entry in @($key.GetValue('AppEnvironment')) + @($key.GetValue('AppEnvironmentExtra'))) {
        if ($entry -and $entry.IndexOf('=') -gt 0) {
            $separator = $entry.IndexOf('=')
            $probe.EnvironmentVariables[$entry.Substring(0,$separator)] = $entry.Substring($separator + 1)
        }
    }
    $probe.EnvironmentVariables['IMS_EDGE_VALIDATE_CERTIFICATE'] = '1'
    $process = [Diagnostics.Process]::Start($probe)
    $process.WaitForExit()
    if ($process.ExitCode -ne 0) { throw '入口证书预检失败，当前服务继续运行。' }
    [IO.File]::WriteAllText((Join-Path $slotRoot 'active'),$Revision)
    # 保存原启动配置到原注册表权限边界内。NSSM 服务名、工作目录和服务账号继续沿用。
    $registry = [Microsoft.Win32.Registry]::LocalMachine.OpenSubKey("SYSTEM\CurrentControlSet\Services\$serviceName\Parameters",$true)
    try {
        $appRaw = $registry.GetValue('Application',$null,'DoNotExpandEnvironmentNames')
        $paramsRaw = $registry.GetValue('AppParameters',$null,'DoNotExpandEnvironmentNames')
        $appKind = $registry.GetValueKind('Application')
        $paramsKind = $registry.GetValueKind('AppParameters')
        $registry.SetValue('ImsLegacyApplication',$appRaw,$appKind)
        $registry.SetValue('ImsLegacyParameters',$paramsRaw,$paramsKind)
        Stop-Service $serviceName -ErrorAction Stop
        try {
            $registry.SetValue('Application',$node,$appKind)
            $registry.SetValue('AppParameters',('"{0}" "{1}" "{2}" {3}' -f $gateway,$slotRoot,$app.Trim('"'),$paramsRaw),$paramsKind)
            Start-Service $serviceName
            Wait-Platform (Join-Path $slotRoot "$Revision.jar")
        } catch {
            $reason = $_.Exception.Message
            Stop-Service $serviceName -ErrorAction Stop
            $registry.SetValue('Application',$appRaw,$appKind)
            $registry.SetValue('AppParameters',$paramsRaw,$paramsKind)
            Start-Service $serviceName
            Wait-Platform $live
            throw "首次切换失败，原服务已恢复：$reason"
        }
    } finally { $registry.Dispose() }
}

function Switch-PlatformRelease([string]$Revision) {
    $request = Join-Path $slotRoot 'requested'
    $result = Join-Path $slotRoot 'result.json'
    if (Test-Path -LiteralPath $request) { throw '已有切换任务，请等待结果。' }
    if (Test-Path -LiteralPath $result) { Remove-Item -LiteralPath $result }
    [IO.File]::WriteAllText("$request.new",$Revision)
    [IO.File]::Move("$request.new",$request)
    $deadline = [DateTime]::UtcNow.AddMinutes(5)
    while (!(Test-Path -LiteralPath $result)) {
        if ([DateTime]::UtcNow -gt $deadline) { throw '入口尚未返回切换结果，请查看服务日志和 active 版本。' }
        Start-Sleep -Milliseconds 500
    }
    $outcome = [IO.File]::ReadAllText($result) | ConvertFrom-Json
    if ($outcome.PSObject.Properties['error']) { throw "候选版本未上线：$($outcome.error)" }
    if ($outcome.revision -ne $Revision -or $outcome.active -ne $Revision) { throw '入口返回的版本与请求不符。' }
}
