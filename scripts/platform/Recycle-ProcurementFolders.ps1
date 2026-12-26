#Requires -Version 5.1
# 只回收明确选中的采购部内部子目录，保留文件及历史。
[CmdletBinding()]
param([string]$OperatorNo,[string]$ConfigPath,[string]$PostgresBin,[string]$RestoreBatch,[switch]$Apply)
$ErrorActionPreference = 'Stop'
$utf8 = [Text.UTF8Encoding]::new($false)
$nl = [Environment]::NewLine
$windowsUser = [Security.Principal.WindowsIdentity]::GetCurrent()

# 配置只从本机原服务和指定的部署文件读取，不试连其它数据库。
$settings = @{}
$serviceDir = ''
$taskConfig = ''
$taskBin = ''
$source = $ConfigPath
if (!$ConfigPath) {
    $key = Get-Item -LiteralPath 'HKLM:\SYSTEM\CurrentControlSet\Services\IMS-Platform\Parameters' -ErrorAction SilentlyContinue
    if ($key) {
        $serviceDir = ([string]$key.GetValue('AppDirectory')).Trim('"')
        $arguments = [string]$key.GetValue('AppParameters')
        foreach ($entry in @($key.GetValue('AppEnvironment')) + @($key.GetValue('AppEnvironmentExtra'))) {
            if ($entry -match '^(IMS_PLATFORM_DB_(?:URL|USER|PASSWORD)|IMS_BACKUP_POSTGRES_BIN|SPRING_CONFIG_ADDITIONAL_LOCATION)=(.*)$') {
                $settings[$Matches[1]] = $Matches[2]
            }
        }
        $location = $settings.SPRING_CONFIG_ADDITIONAL_LOCATION
        if ($arguments -match '(?i)--spring\.config\.additional-location=(?:optional:)?(?:file:)?(?:"([^"]+)"|([^"]+?\.(?:properties|json)))') {
            $location = $Matches[1] + $Matches[2]
        }
        if ($location) {
            $ConfigPath = $location.Trim('"') -replace '^(optional:)?file:', ''
            $ConfigPath = [Uri]::UnescapeDataString($ConfigPath.Trim('"')) -replace '^/+([a-zA-Z]:)', '$1'
            if (![IO.Path]::IsPathRooted($ConfigPath)) { $ConfigPath = Join-Path $serviceDir $ConfigPath }
        }
        $source = 'IMS-Platform 服务环境'
    }
    if (Get-Command Get-ScheduledTask -ErrorAction SilentlyContinue) {
        $job = Get-ScheduledTask -TaskName 'IMS-Operations-Agent' -ErrorAction SilentlyContinue
        $jobArgs = [string]$job.Actions.Arguments
        if ($jobArgs -match '--config\s+"([^"]+)"') { $taskConfig = $Matches[1] }
        if ($jobArgs -match '--postgres-bin\s+"([^"]+)"') { $taskBin = $Matches[1] }
    }
    if (!$settings.IMS_PLATFORM_DB_URL -and !$ConfigPath) {
        if ($taskConfig) { $ConfigPath = $taskConfig }
        elseif ($serviceDir) {
            $ConfigPath = @('deployment.properties','ims-data\managed.properties') |
                ForEach-Object { Join-Path $serviceDir $_ } | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
        }
    }
}
if ($ConfigPath) {
    $source = (Get-Item -LiteralPath $ConfigPath).FullName
    $values = @{}
    if ($source -match '\.json$') {
        try { $json = [IO.File]::ReadAllText($source) | ConvertFrom-Json }
        catch { throw '私有 JSON 配置读取失败，请检查文件格式。' }
        foreach ($k in 'IMS_PLATFORM_DB_URL','IMS_PLATFORM_DB_USER','IMS_PLATFORM_DB_PASSWORD','IMS_BACKUP_POSTGRES_BIN','IMS_PLATFORM_ISOLATED') {
            $values[$k] = $json.$k
        }
    } else {
        foreach ($line in [IO.File]::ReadLines($source)) {
            if ($line -match '^\s*(IMS_PLATFORM_DB_(?:URL|USER|PASSWORD)|IMS_BACKUP_POSTGRES_BIN)\s*=(.*)$') {
                $values[$Matches[1]] = $Matches[2].Trim()
            }
        }
    }
    foreach ($k in $values.Keys) { if (!$settings[$k]) { $settings[$k] = $values[$k] } }
}
if (!$settings.IMS_PLATFORM_DB_USER -or !$settings.IMS_PLATFORM_DB_PASSWORD -or
    $settings.IMS_PLATFORM_DB_URL -notmatch '^jdbc:postgresql://(127\.0\.0\.1|localhost):(\d{1,5})/([A-Za-z0-9_]+)(?:\?.*)?$') {
    throw '未识别本机 IMS 数据库。请用 -ConfigPath 指定实际的部署 properties 或运维 JSON。'
}
$dbPort = $Matches[2]
$dbName = $Matches[3]
$isolated = $settings.IMS_PLATFORM_ISOLATED -eq 'true' -and $dbName -match '^ims_platform_dev_[0-9]+$'
if ($Apply -and !$isolated -and
    !([Security.Principal.WindowsPrincipal]::new($windowsUser)).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw '实际清理或恢复请用管理员身份打开 Windows PowerShell。'
}
if ($PostgresBin) {
    $exe = Join-Path $PostgresBin 'psql.exe'
} else {
    $dirs = @($taskBin,$settings.IMS_BACKUP_POSTGRES_BIN)
    if ($serviceDir) { $dirs += Join-Path $serviceDir 'runtime\postgresql\bin' }
    if ($ConfigPath) {
        $base = Split-Path $source
        $dirs += Join-Path $base 'postgres-runtime\bin'
        $dirs += Join-Path $base 'runtime\postgresql\bin'
        $dirs += Join-Path $base '..\runtime\postgresql\bin'
    }
    $listener = Get-NetTCPConnection -LocalPort $dbPort -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($listener) {
        $dbProcess = Get-Process -Id $listener.OwningProcess -ErrorAction SilentlyContinue
        if ($dbProcess.ProcessName -eq 'postgres' -and $dbProcess.Path) { $dirs += Split-Path $dbProcess.Path }
    }
    $onPath = Get-Command psql.exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($onPath) { $dirs += Split-Path $onPath.Source }
    $exe = $dirs | Where-Object { $_ } | ForEach-Object { Join-Path $_ 'psql.exe' } |
        Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } | Select-Object -First 1
}
if (!$exe -or !(Test-Path -LiteralPath $exe -PathType Leaf)) { throw '找不到 psql.exe。请用 -PostgresBin 指定 PostgreSQL 的 bin 文件夹。' }
if (!$OperatorNo) { $OperatorNo = Read-Host '请输入本次操作的 IMS 平台 IT 管理员工号' }
if ([string]::IsNullOrWhiteSpace($OperatorNo)) { throw '未填写工号，已停止。' }
$employee = [BitConverter]::ToString($utf8.GetBytes($OperatorNo.Trim())).Replace('-','')
    $batch = [guid]::NewGuid().ToString()
    $work = Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) ('IMS-Maintenance\' + (Get-Date -Format 'yyyyMMdd-HHmmss') + '-' + $batch.Substring(0,8))
    [void][IO.Directory]::CreateDirectory($work)
    & "$env:SystemRoot\System32\icacls.exe" $work /inheritance:r /grant:r ('*'+$windowsUser.User.Value+':(OI)(CI)F') '*S-1-5-18:(OI)(CI)F' | Out-Null
    if ($LASTEXITCODE) { throw '无法限制备份目录权限，已停止。' }
Write-Host "配置来源  $source"
Write-Host "本机数据库  127.0.0.1:$dbPort / $dbName    Windows 账号  $($windowsUser.Name)"
Write-Host "批次目录  $work"

# 仅在子进程设置数据库凭据。psql 从标准输入接收 UTF-8 脚本，任一出错即断开并回滚事务。
function Invoke-ImsLocalSql([string]$Sql) {
    $start = [Diagnostics.ProcessStartInfo]::new($exe, '-X -w -qAt -v ON_ERROR_STOP=1 -f -')
    $start.WorkingDirectory = $work
    $start.UseShellExecute = $false
    $start.CreateNoWindow = $true
    $start.RedirectStandardInput = $true
    $start.RedirectStandardOutput = $true
    $start.RedirectStandardError = $true
    $start.StandardOutputEncoding = $utf8
    $start.StandardErrorEncoding = $utf8
    $envs = $start.EnvironmentVariables
    foreach ($k in @($envs.Keys)) { if ($k -like 'PG*') { $envs.Remove($k) } }
    $envs['PGHOST'] = '127.0.0.1'
    $envs['PGPORT'] = $dbPort
    $envs['PGDATABASE'] = $dbName
    $envs['PGUSER'] = $settings.IMS_PLATFORM_DB_USER
    $envs['PGPASSWORD'] = $settings.IMS_PLATFORM_DB_PASSWORD
    $envs['PGCONNECT_TIMEOUT'] = '8'
    $envs['PGCLIENTENCODING'] = 'UTF8'
    $envs['PGAPPNAME'] = 'IMS-Maintenance-' + $batch.Substring(0,8)
    $process = [Diagnostics.Process]::Start($start)
    try {
        $stdout = $process.StandardOutput.ReadToEndAsync()
        $stderr = $process.StandardError.ReadToEndAsync()
        $bytes = $utf8.GetBytes($Sql + $nl)
        $process.StandardInput.BaseStream.Write($bytes,0,$bytes.Length)
        $process.StandardInput.Close()
        $process.WaitForExit()
        $result = $stdout.Result.Trim()
        if ($process.ExitCode) {
            $lines = $stderr.Result -split '\r?\n' | Where-Object { $_ -match 'ERROR|FATAL|psql:|错误|致命' } | Select-Object -Last 3
            throw ("数据库未返回成功。请核对批次，不要重复执行。 " + ($lines -join ' '))
        }
        return $result | ConvertFrom-Json
    } finally { $process.Dispose() }
}

$sql = @'
BEGIN;
SET LOCAL lock_timeout='5s';
SET LOCAL statement_timeout='120s';
@LOCK@
CREATE TEMP TABLE staff AS SELECT id FROM iam.user_account
 WHERE employee_no=convert_from(decode('@EMP@','hex'),'UTF8') AND iam.system_administrator(id) AND iam.action_enabled(id,'DRIVE.ACCESS');
DO $guard$
BEGIN
 IF (SELECT count(*) FROM staff)<>1 THEN RAISE EXCEPTION '需要有效的平台 IT 管理员工号和公盘访问权'; END IF;
 IF (SELECT count(*) FROM iam.department WHERE code='PD' AND name='采购部')<>1 THEN RAISE EXCEPTION '未找到采购部 PD'; END IF;
END $guard$;
CREATE TEMP TABLE candidates AS
WITH RECURSIVE tree AS (
 SELECT f.id,f.name::text AS path,0 AS depth FROM drive.folder f JOIN iam.department d ON d.id=f.department_id
 WHERE d.code='PD' AND f.zone='DEPARTMENT_INTERNAL' AND f.folder_level='TOP' AND f.state='ACTIVE'
 UNION ALL
 SELECT f.id,t.path||' / '||f.name,t.depth+1 FROM tree t JOIN drive.folder f ON f.parent_id=t.id
 JOIN iam.department d ON d.id=f.department_id
 WHERE d.code='PD' AND f.zone='DEPARTMENT_INTERNAL' AND f.folder_level='CHILD'
 AND (f.state='ACTIVE' OR (f.state='RECYCLED' AND f.recycle_group_id='@GROUP@')) AND t.depth<128
)
SELECT t.path,t.depth,f.id,f.row_version,f.parent_id,
 coalesce(u.name,'无创建人记录') AS creator,
 CASE WHEN f.state='RECYCLED' THEN '恢复'
 WHEN u.id IS NULL OR COALESCE((SELECT c.from_department_id FROM iam.department_change c WHERE c.user_id=u.id
   AND c.created_at>f.created_at ORDER BY c.created_at,c.id LIMIT 1),u.department_id) IS DISTINCT FROM f.department_id THEN '未确认由采购部创建'
 WHEN EXISTS(SELECT FROM drive.folder_scope WHERE folder_id=f.id) THEN '限制名单'
 WHEN EXISTS(SELECT FROM drive.resource_grant g WHERE g.subject_id=s.id AND g.effect='DENY' AND g.state='ACTIVE'
   AND g.action IN ('DELETE','FOLDER_MANAGE') AND g.resource_type IN ('FOLDER','DRIVE_COLLECTION') AND g.resource_id IN (SELECT id FROM drive.active_path(f.id))) THEN '禁止删除'
 WHEN EXISTS(SELECT FROM drive.document WHERE folder_id=f.id AND status<>'RECYCLED') THEN '含在用文件'
 WHEN EXISTS(SELECT FROM storage.upload_session WHERE module='DRIVE' AND business_context_id=f.id
   AND (state='CHECK_PENDING' OR (state='OPEN' AND expires_at>now()))) THEN '上传中'
 ELSE '可选' END AS disposition
FROM tree t JOIN drive.folder f ON f.id=t.id CROSS JOIN staff s
LEFT JOIN LATERAL (SELECT actor_id FROM ops.audit_event WHERE module='DRIVE' AND resource_type='FOLDER'
 AND resource_id=f.id AND action='CREATE_FOLDER' AND result='SUCCEEDED' ORDER BY occurred_at LIMIT 1) a ON true
LEFT JOIN iam.user_account u ON u.id=a.actor_id
WHERE t.depth>0 AND @FILTER@;
'@
$group = $batch
$filter = "f.state='ACTIVE' AND drive.can_folder(s.id,f.id,'VIEW')"
if ($RestoreBatch) {
    $group = ([guid]$RestoreBatch).ToString()
    $filter = "f.state='RECYCLED' AND f.recycle_group_id='$group' AND EXISTS(SELECT FROM ops.audit_event a WHERE a.request_id='$group' AND a.resource_id=f.id AND a.action='RECYCLE_FOLDER' AND a.occurred_at=f.deleted_at)"
}
$sql = $sql.Replace('@EMP@',$employee).Replace('@FILTER@',$filter).Replace('@GROUP@',$group)
$plan = Invoke-ImsLocalSql ($sql.Replace('@LOCK@','') + $nl + "SELECT json_build_object('managers',(SELECT string_agg(u.name||' ('||u.employee_no||')',', ') FROM iam.department_manager m JOIN iam.department d ON d.id=m.department_id JOIN iam.user_account u ON u.id=m.user_id WHERE d.code='PD' AND m.duty_type='DEPARTMENT_MANAGER' AND u.status='ACTIVE' AND m.valid_from<=now() AND (m.valid_until IS NULL OR m.valid_until>now())), 'rows',json_agg(c ORDER BY path,id)) FROM candidates c; ROLLBACK;")
if ($plan.managers) { Write-Host "采购部现任负责人  $($plan.managers)" } else { Write-Warning '未查到采购部在任负责人，请在组织与人员中核对任职。' }
Write-Host '本脚本只处理选中的子目录。负责人网页权限由新版公盘根据任职判断。'
if (!$plan.rows) { Write-Host '没有对应的采购部内部子文件夹，未修改。'; return }
$rows = @($plan.rows)
for ($i=0;$i -lt $rows.Count;$i++) {
    $row=$rows[$i]
    Write-Host ("[{0}] {1}  创建人 {2}  {3}" -f ($i+1),$row.path,$row.creator,$row.disposition)
}
if (!$Apply) { Write-Host '仅预览，未修改。正式执行请加 -Apply。'; return }
if ($RestoreBatch) {
    $selected = $rows
    $verb='恢复'
} else {
    $verb='回收'
    $inputText = Read-Host '输入要回收的编号，用逗号分隔。子文件夹也要逐个列出，直接回车取消'
    if (!$inputText) { return }
    $selected = @(foreach ($number in ($inputText.Trim() -split '[,， ]+' | Sort-Object -Unique)) {
        if ($number -notmatch '^[1-9][0-9]*$' -or [int]$number -gt $rows.Count) { throw '编号无效，未操作' }
        $row=$rows[([int]$number-1)]
        if ($row.disposition -ne '可选') { throw "此文件夹不可回收 $($row.path)" }
        $row
    })
}
$selected | ForEach-Object { Write-Host "$verb  $($_.path)" }
$code='FOLDER-'+$batch.Substring(0,8)
if ((Read-Host "确认$verb $($selected.Count) 个文件夹请输入 $code ，直接回车取消").Trim() -ne $code) { Write-Host '未确认，未修改。'; return }
$values = ($selected | ForEach-Object {
    $hex=[BitConverter]::ToString($utf8.GetBytes($_.path)).Replace('-','')
    "('$($_.id)'::uuid,$($_.row_version),convert_from(decode('$hex','hex'),'UTF8'))"
}) -join ','
$execute=$sql.Replace('@LOCK@','LOCK TABLE drive.folder,drive.document,storage.upload_session,drive.folder_scope IN SHARE ROW EXCLUSIVE MODE;') + $nl
$execute += @'
CREATE TEMP TABLE chosen AS SELECT c.* FROM candidates c JOIN (VALUES @VALUES@) v(id,row_version,path)
 USING(id,row_version,path) WHERE disposition IN ('可选','恢复');
DO $guard$
BEGIN
 IF (SELECT count(*) FROM chosen)<>@COUNT@ THEN RAISE EXCEPTION '预览后目录状态变化，请重新核对'; END IF;
 IF @RESTORE@ THEN
   IF (SELECT count(*) FROM drive.folder WHERE recycle_group_id='@GROUP@' AND state='RECYCLED')<>@COUNT@
   THEN RAISE EXCEPTION '有上级目录尚未恢复，已停止'; END IF;
 ELSIF EXISTS(SELECT FROM chosen x JOIN drive.folder f ON f.parent_id=x.id WHERE f.state NOT IN ('RECYCLED','PURGED')
     AND NOT EXISTS(SELECT FROM chosen y WHERE y.id=f.id))
 THEN RAISE EXCEPTION '包含未勾选或不可回收的子目录，请先处理子目录'; END IF;
END $guard$;
UPDATE drive.folder f SET @SET@,row_version=f.row_version+1,updated_at=now() FROM chosen c CROSS JOIN staff s WHERE f.id=c.id;
INSERT INTO ops.audit_event(id,event_id,occurred_at,actor_id,module,resource_type,resource_id,action,result,request_id,record_kind,severity,ingested_at)
 SELECT gen_random_uuid(),gen_random_uuid(),now(),s.id,'DRIVE','FOLDER',c.id,'@ACTION@','SUCCEEDED','@BATCH@','BUSINESS_EVENT','INFO',clock_timestamp()
 FROM chosen c CROSS JOIN staff s;
SELECT json_build_object('count',count(*)) FROM chosen;
COMMIT;
'@
if ($RestoreBatch) {
    $execute=$execute.Replace('@RESTORE@','true').Replace('@SET@',"state='ACTIVE',deleted_by=NULL,deleted_at=NULL,recycle_group_id=NULL").Replace('@ACTION@','RESTORE_FOLDER')
} else {
    $execute=$execute.Replace('@RESTORE@','false').Replace('@SET@',"state='RECYCLED',deleted_by=s.id,deleted_at=now(),recycle_group_id='$batch'").Replace('@ACTION@','RECYCLE_FOLDER')
}
$execute=$execute.Replace('@GROUP@',$group).Replace('@BATCH@',$batch).Replace('@COUNT@',[string]$selected.Count).Replace('@VALUES@',$values)
$selected | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $work 'folders.json') -Encoding UTF8
$done=Invoke-ImsLocalSql $execute
Write-Host "$verb 成功，共 $($done.count) 个文件夹。批次 $batch"
if (!$RestoreBatch) { Write-Host "如需撤销本批次，用本脚本参数 -RestoreBatch $batch -Apply 。恢复文件前先恢复目录。" }
