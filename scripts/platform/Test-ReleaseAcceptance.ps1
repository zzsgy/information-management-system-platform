#Requires -Version 5.1
<#
.SYNOPSIS
在全新的本机 PostgreSQL 中执行发布专项并留存凭据，或核对同一提交在验收机生成的凭据。
.PARAMETER Receipt
运维控制的凭据文件。正式部署只采用对应当前干净提交的通过结果。
.PARAMETER TestRoot
新隔离环境的英文绝对路径。默认在凭据旁生成独立目录，保留日志供排查。
#>
[CmdletBinding()]
param([Parameter(Mandatory)][string]$Receipt, [switch]$VerifyOnly,
      [string]$PostgresBin = $env:IMS_TEST_POSTGRES_BIN, [string]$TestRoot,
      [string]$MavenCommand = 'mvn.cmd')
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$revision = & git -C $repo rev-parse HEAD
if ($LASTEXITCODE -ne 0 -or $revision -notmatch '^[0-9a-f]{40}$') { throw '无法识别待验收提交。' }
$changes = & git -C $repo status --porcelain
if ($LASTEXITCODE -ne 0 -or $changes) { throw '发布凭据必须在干净的提交上生成和使用。' }
$suites = @('MeetingIntegrationTest','CatalogResponseHttpIntegrationTest','UploadPostgresIntegrationTest','PortalIntegrationTest','NationalWorkCalendarTest')
$migrations = Get-ChildItem -LiteralPath (Join-Path $repo 'backend/src/main/resources/db/platform') -Filter 'V*__*.sql'
$expectedMigration = ($migrations | ForEach-Object { [int]($_.Name.Split('_')[0].Substring(1)) } | Measure-Object -Maximum).Maximum
$receiptPath = [IO.Path]::GetFullPath($Receipt)
if ($VerifyOnly) {
    $record = Get-Content -Raw -Encoding UTF8 -LiteralPath $receiptPath | ConvertFrom-Json
    if ($record.revision -cne $revision -or $record.migration -ne $expectedMigration) { throw '验收凭据与本次发布的提交或数据库版本不匹配。' }
    foreach ($suite in $suites) {
        $result = @($record.suites | Where-Object { $_.name -ceq $suite })
        if ($result.Count -ne 1 -or $result[0].executed -lt 1 -or $result[0].skipped -ne 0 -or $result[0].failed -ne 0) { throw "未取得 $suite 全部执行并通过的记录。" }
    }
    Write-Host "已核对发布验收凭据 $receiptPath"
    return $record
}
if ($PSVersionTable.PSVersion.Major -lt 7) { throw '生成凭据请使用 pwsh 7，读取已有凭据可使用 Windows PowerShell。' }
if (!$PostgresBin) { $PostgresBin = Split-Path (Get-Command pg_ctl.exe -ErrorAction Stop).Source }
if (!$TestRoot) { $TestRoot = Join-Path (Split-Path $receiptPath) ('qa-' + [guid]::NewGuid().ToString('N')) }
if (Test-Path -LiteralPath $TestRoot) { throw '发布验收需要全新的隔离目录。' }
# 仅在本次验收中替换站点配置。即使从交互式 PowerShell 调用，也应还原调用方的环境。
$scoped = '^(IMS_PLATFORM_|SPRING_|IMS_.*_INTEGRATION$|PGPASSWORD$)'
$prior = @(Get-ChildItem Env: | Where-Object { $_.Name -match $scoped } | Select-Object Name,Value)
$dbDir = Join-Path $TestRoot 'postgres'
try {
    foreach ($entry in $prior) { [Environment]::SetEnvironmentVariable($entry.Name,$null,'Process') }
    & (Join-Path $PSScriptRoot 'create-local-environment.ps1') -Root $TestRoot -PostgresBin $PostgresBin -DatabasePort 55514 -ApplicationPort 18514
    $config = Get-Content -Raw -LiteralPath (Join-Path $TestRoot 'platform.private.json') | ConvertFrom-Json -AsHashtable
    foreach ($key in $config.Keys) { [Environment]::SetEnvironmentVariable($key,$config[$key],'Process') }
    $env:IMS_PLATFORM_STORAGE_PRIMARY = Join-Path $TestRoot 'primary'
    $env:IMS_PLATFORM_STORAGE_SECONDARY = Join-Path $TestRoot 'secondary'
    $env:IMS_PLATFORM_LOG_FILE = Join-Path $TestRoot 'platform.log'
    $env:IMS_STORAGE_INTEGRATION = 'yes'
    $env:IMS_PORTAL_INTEGRATION = 'yes'
    $env:IMS_MEETING_INTEGRATION = 'yes'
    $env:IMS_RESPONSE_CONTRACT_INTEGRATION = 'yes'
    $build = Join-Path $TestRoot 'build'
    $log = Join-Path $TestRoot 'maven.log'
    & $MavenCommand -B --no-transfer-progress -f (Join-Path $repo 'backend/pom.xml') -Pplatform "-Dims.build.directory=$build" "-Dtest=$($suites -join ',')" test *> $log
    if ($LASTEXITCODE -ne 0) { throw "发布专项失败，详见 $log" }
    $results = foreach ($suite in $suites) {
        $file = @(Get-ChildItem -LiteralPath (Join-Path $build 'surefire-reports') -Filter "TEST-*.$suite.xml")
        if ($file.Count -ne 1) { throw "缺少 $suite 的本轮独立报告。" }
        $xml = ([xml](Get-Content -Raw -Encoding UTF8 -LiteralPath $file[0].FullName)).testsuite
        $failed = [int]$xml.errors + [int]$xml.failures
        $executed = [int]$xml.tests - [int]$xml.skipped
        if ($executed -lt 1 -or $xml.skipped -ne '0' -or $failed -ne 0) { throw "$suite 未全部通过或有跳过项目。" }
        [ordered]@{name=$suite;executed=$executed;skipped=[int]$xml.skipped;failed=$failed}
    }
    # 从本轮库读取 Flyway 实际落库版本，防止只看迁移脚本号误报验收。
    $dbName = $config.IMS_PLATFORM_DB_URL.Split('/')[-1]
    $env:PGPASSWORD = $config.IMS_PLATFORM_DB_PASSWORD
    $migration = & (Join-Path $PostgresBin 'psql.exe') -X -A -t -h 127.0.0.1 -p 55514 -U $config.IMS_PLATFORM_DB_USER -d $dbName -v ON_ERROR_STOP=1 -c 'SELECT version FROM platform_meta.flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1'
    if ($LASTEXITCODE -ne 0 -or $migration -ne [string]$expectedMigration) { throw '验收库未达到待发布迁移版本。' }
    $testedRevision = & git -C $repo rev-parse HEAD
    if ($LASTEXITCODE -ne 0 -or $testedRevision -cne $revision) { throw '验收期间提交已切换，请在目标提交上重新验收。' }
    $changes = & git -C $repo status --porcelain
    if ($LASTEXITCODE -ne 0 -or $changes) { throw '验收期间源码发生变化，本轮不能生成发布凭据。' }
    $record = [ordered]@{revision=$revision;migration=[int]$migration;verifiedAt=[DateTime]::UtcNow.ToString('o');suites=@($results)}
} finally {
    Get-ChildItem Env: | Where-Object { $_.Name -match $scoped } | ForEach-Object { [Environment]::SetEnvironmentVariable($_.Name,$null,'Process') }
    foreach ($entry in $prior) { [Environment]::SetEnvironmentVariable($entry.Name,$entry.Value,'Process') }
    if (Test-Path -LiteralPath (Join-Path $dbDir 'postmaster.pid')) {
        & (Join-Path $PostgresBin 'pg_ctl.exe') -D $dbDir -m fast -w stop | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "验收库未正常停止，请检查 $dbDir。" }
    }
}
[IO.Directory]::CreateDirectory((Split-Path $receiptPath)) | Out-Null
[IO.File]::WriteAllText($receiptPath,($record | ConvertTo-Json -Depth 4),[Text.UTF8Encoding]::new($false))
Write-Host "发布专项全部通过，凭据已写入 $receiptPath。"
