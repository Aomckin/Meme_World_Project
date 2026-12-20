#requires -Version 7.1
# Windows single-machine host. Only init and update compile the working tree.
param([ValidateSet('init','open','check','start','status','stop','update','rollback','backup')][string]$Action='open',
      [ValidatePattern('^[a-zA-Z][a-zA-Z0-9_-]{2,23}$')][string]$Registrar,
      [string]$Address,[string]$Certificate,[switch]$NoBrowser,[scriptblock]$OnReady)
$ErrorActionPreference='Stop'
if (($Action -eq 'init') -ne [bool]$Registrar) { throw '首次初始化请用 init -Registrar 账号名。' }
$drill = (Split-Path (Split-Path $PSScriptRoot -Parent) -Leaf) -cmatch '^pilot-drill-[a-f0-9]{32}$'
if ($OnReady -and (!$drill -or $Action -ne 'open')) { throw 'Only an isolated open drill may supply a callback.' }
$root = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../.runtime/pilot'))
$stateFile = "$root/releases.json"
$runFile = "$root/active.json"
$java = (Get-Command java.exe).Source
$https=[bool]$Certificate
if ([bool]$Address -ne $https -or ($https -and $Action -notin 'start','open','check','update','rollback')) { throw '请在开馆或切版时同时指定 -Address 和 -Certificate。' }
if (!$https) { $Address='127.0.0.1' }
$url = if ($https) { "https://${Address}:18014" } else { 'http://127.0.0.1:18014' }
function Save-State($path,$data) {
    $tmp = "$path.tmp"
    [IO.File]::WriteAllText($tmp,($data | ConvertTo-Json -Depth 6))
    if ([IO.Path]::GetDirectoryName($path) -ne $root -or $path -notin $runFile,$stateFile) { throw 'Unexpected state path.' }
    [IO.File]::Move($tmp,$path,$true)
}
function Read-State($path) {
    if (Test-Path -LiteralPath $path -PathType Leaf) { [IO.File]::ReadAllText($path) | ConvertFrom-Json -AsHashtable }
}
function Get-Owner {
    $active = Read-State $runFile
    if (!$active) { return }
    $key = [guid]::ParseExact($active.run,'D').ToString()
    $process = Get-Process -Id $active.process -ErrorAction SilentlyContinue
    if (!$process) { return }
    # A stale PID can be reassigned by Windows. Never target that process or its database.
    if ($process.ProcessName -ne 'javaw' -or !$process.CommandLine.Contains("--world.host.run=$key")) { return }
    [pscustomobject]@{Proc=$process;Run=$key;Dir=[IO.Path]::GetFullPath("$root/runs/$key");Url=$active.url;Release=$active.release}
}
function Start-Database {
    if ([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port -contains 13319) { throw '内测数据库端口已占用。请先核对 mysql-lab.ps1 status -Pilot。' }
    & pwsh -NoProfile -File .\mysql-lab.ps1 start -Pilot | Out-Host
    if ($LASTEXITCODE) { throw '内测库未能启动。' }
}
function Stop-Database {
    & pwsh -NoProfile -File .\mysql-lab.ps1 stop -Pilot | Out-Host
    if ($LASTEXITCODE) { throw '内测库未能正常关闭。' }
}
function Stop-Pilot($owner) {
    if (!$owner) { return }
    [IO.File]::WriteAllText("$($owner.Dir)/stop",'stop')
    if (!$owner.Proc.WaitForExit(90000)) { throw '已请求停馆，仍在等待请求或备份完成；未强制关闭。' }
    Stop-Database
}
function Get-ReleaseJar($release) {
    if ($release.id -cnotmatch '^[a-f0-9]{32}$') { throw '无效版本号。' }
    $jar = "$root/releases/$($release.id).jar"
    if ((Get-FileHash -LiteralPath $jar).Hash -ne $release.hash) { throw '发布包校验失败。' }
    $jar
}
function Build-Release {
    if (!$drill) {
        & .\mvnw.cmd -ntp -q -DskipTests '-Dworld.jar.name=world-pilot' package | Out-Host
        if ($LASTEXITCODE) { throw '构建失败；当前版本未切换。' }
    }
    $id=[guid]::NewGuid().ToString('N')
    $jar="$root/releases/$id.jar"
    [IO.File]::Copy((Join-Path $PSScriptRoot 'target/world-pilot.jar'),$jar,$false)
    $schema = & $java -jar $jar archive schema
    if ($LASTEXITCODE -or $schema -cnotmatch '^[a-f0-9]{64}$') { throw '候选版本无法启动或架构校验失败。' }
    $commit='drill'
    if (!$drill) {
        $commit=git rev-parse --short HEAD
        if ($LASTEXITCODE) { throw '无法识别源码版本。' }
        if (git status --porcelain -- src/main pom.xml) { $commit+='+local' }
    }
    @{id=$id;hash=(Get-FileHash -LiteralPath $jar).Hash;schema=$schema;source=$commit;built=[datetime]::UtcNow.ToString('o')}
}
function Get-LaunchOptions {
    $settings=@()
    $limits="$root/limits.properties"
    if (Test-Path -LiteralPath $limits) {
        foreach ($line in [IO.File]::ReadAllLines($limits)) {
            if ($line -match '^\s*(#|$)') { continue }
            if ($line -cnotmatch '^world\.(media\.(max-bytes|min-free-bytes)|rate\.(login-limit|register-limit|write-limit|window-ms)|upload\.limit)=[1-9][0-9]*$') { throw 'limits.properties 仅支持文档列出的正整数属性。' }
            $settings+="--$line"
        }
    }
    $plan=Read-State "$root/schedule.json"
    if ($plan) {
        if ($plan.time -notmatch '^([01][0-9]|2[0-3]):[0-5][0-9]$') { throw 'schedule.json 的 time 应为 HH:mm。' }
        $settings+="--world.backup.time=$($plan.time)"
        if ($plan.mirror) {
            $mirror=[string]$plan.mirror
            if ($mirror -notmatch '^[A-Za-z]:[\\/]' -or [IO.Path]::GetPathRoot($mirror) -eq [IO.Path]::GetPathRoot($root)) { throw '第二份备份应选择其他卷的绝对路径。' }
            $settings+="--world.backup.mirror=$([IO.Path]::GetFullPath($mirror))"
        }
    }
    $settings
}
function Start-Pilot($release) {
    $jar=Get-ReleaseJar $release
    if ([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port -contains 18014) { throw '内测网页端口已被占用。' }
    $run=[guid]::NewGuid().ToString()
    $control=[IO.Directory]::CreateDirectory("$root/runs/$run").FullName
    $info=[Diagnostics.ProcessStartInfo]::new((Get-Command javaw.exe).Source)
    $info.WorkingDirectory=$PSScriptRoot
    $info.UseShellExecute=$false
    $info.CreateNoWindow=$true
    foreach ($key in @($info.Environment.Keys)) {
        if ($key -match '^(SPRING_|SERVER_|WORLD_|LOGGING_)') { $null=$info.Environment.Remove($key) }
    }
    $arguments=@('-jar',$jar,"--world.host.run=$run","--world.host.release=$($release.id)","--server.address=$Address",'--server.port=18014',
        '--server.servlet.session.cookie.name=WORLD_PILOT_SESSION','--server.shutdown=graceful','--spring.lifecycle.timeout-per-shutdown-phase=30s',
        '--world.mode=pilot','--world.recovery=','--world.instance=../.runtime/pilot','--world.media=../.runtime/pilot/java-media',
        '--world.redis.port=0','--world.upload.shared=false','--spring.sql.init.mode=never','--spring.task.scheduling.pool.size=1',
        '--spring.datasource.url=jdbc:mysql://127.0.0.1:13319/world_java_pilot?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true',
        '--logging.file.name=../.runtime/pilot/logs/pilot.log','--logging.logback.rollingpolicy.max-file-size=8MB',
        '--logging.logback.rollingpolicy.total-size-cap=64MB','--logging.logback.rollingpolicy.max-history=14') + $settings
    if ($https) {
        $arguments+=@('--world.access.https=true','--server.ssl.enabled=true','--server.ssl.key-store-type=PKCS12','--server.servlet.session.cookie.secure=true')
        $info.Environment['SERVER_SSL_KEY_STORE']=$certUri
        $info.Environment['SERVER_SSL_KEY_STORE_PASSWORD']=$certPassword
    }
    foreach ($arg in $arguments) { $info.ArgumentList.Add($arg) }
    Start-Database
    $proc=$null
    try {
        $proc=[Diagnostics.Process]::Start($info)
        Save-State $runFile @{process=$proc.Id;run=$run;url=$url;release=$release.id}
        $deadline=[datetime]::UtcNow.AddSeconds(50)
        do {
            if ($proc.WaitForExit(300)) { throw '进程提前退出，请看 .runtime/pilot/logs/pilot.log。' }
            $health=Read-State "$control/health.json"
            if ($health.database -and $health.media -and $health.pid -eq $proc.Id -and $health.release -eq $release.id) {
                Write-Host "独立内测馆：$url · $($release.source) · $($release.id.Substring(0,8))"
                return Get-Owner
            }
        } while ([datetime]::UtcNow -lt $deadline)
        throw '内测馆健康检查超时。'
    } catch {
        if ($proc -and !$proc.HasExited) { $proc.Kill(); $proc.WaitForExit() }
        Stop-Database
        throw
    }
}
function Show-Status($owner,$state) {
    $health=if ($owner) { Read-State "$($owner.Dir)/health.json" }
    $last=Read-State "$root/backup.json"
    $phase=if (!$owner) { 'stopped' } elseif ($owner.Release -ne $state.current.id -or $health.pid -ne $owner.Proc.Id) { 'degraded' } elseif ($health.phase -eq 'backup') { 'backup' } elseif (!$health.database -or !$health.media -or ([datetime]::UtcNow-([datetime]$health.checkedAt).ToUniversalTime()).TotalSeconds -gt 20) { 'degraded' } else { 'ready' }
    [pscustomobject]@{Status=$phase;Url=$owner.Url;PID=$owner.Proc.Id;Started=$owner.Proc.StartTime;Source=$state.current.source;
        Release=$state.current.id;Previous=$state.previous.id;Database=$health.database;Media=$health.media;LowDisk=$health.lowDisk;
        FreeGiB=[math]::Round([IO.DriveInfo]::new([IO.Path]::GetPathRoot($root)).AvailableFreeSpace/1GB,2);
        Backup=$last.status;BackupDate=$last.date;File=$last.file;Log="$root/logs/pilot.log"}
}
if ($Action -eq 'status' -and !(Test-Path -LiteralPath $root)) { Write-Output '尚未初始化独立内测馆。'; return }
if ($Action -ne 'init' -and !(Test-Path -LiteralPath "$root/java-mysql/client.properties" -PathType Leaf)) { throw '请先执行 pilot.ps1 init -Registrar 账号名。' }
if ((Test-Path -LiteralPath $root) -and (Get-Item -LiteralPath $root).LinkType) { throw '不能使用链接目录作为内测馆。' }
$null=[IO.Directory]::CreateDirectory("$root/releases")
$mutex=[IO.File]::Open("$root/host.lock",'OpenOrCreate','ReadWrite','None')
Push-Location $PSScriptRoot
try {
    $state=Read-State $stateFile
    $owner=Get-Owner
    if ($Action -eq 'status') { Show-Status $owner $state; return }
    if ($owner -and $Action -ne 'stop' -and $owner.Release -ne $state.current.id) { throw '运行版本与发布记录不同，请先停馆并核对发布记录。' }
    if ($Action -eq 'stop') { Stop-Pilot $owner; return }
    if ($Action -eq 'backup') {
        if (!$owner) { throw '未运行。停馆备份请使用 archive.ps1 backup -Pilot。' }
        $ticket=[guid]::NewGuid().ToString()
        $cmd="$($owner.Dir)/backup"
        $receipt="$($owner.Dir)/$ticket.json"
        [IO.File]::WriteAllText("$cmd.tmp",$ticket)
        if ($owner.Dir -ne [IO.Path]::GetFullPath("$root/runs/$($owner.Run)")) { throw '内测馆目录不匹配。' }
        [IO.File]::Move("$cmd.tmp",$cmd,$false)
        $deadline=[datetime]::UtcNow.AddMinutes(30)
        while (!(Test-Path -LiteralPath $receipt)) {
            if ($owner.Proc.WaitForExit(500) -or [datetime]::UtcNow -gt $deadline) { throw '未收到备份结果，请查阅状态与日志。' }
        }
        $result=Read-State $receipt
        if ($result.status -ne 'ok') { throw "备份未全部成功：$($result.status)；本机文件：$($result.file)。" }
        Write-Output "$root/backups/$($result.file)"
        return
    }
    if ($owner -and $Action -notin 'update','rollback') { throw '内测馆运行中。请先执行 status 核对。' }
    if ($owner -and $owner.Url -ne $url) { throw '运行中的访问模式与地址不符。请指定相同的地址及证书，或停馆后再切换。' }
    if ($Action -eq 'init') {
        if ($state) { throw '未创建馆员。已有馆员不会被覆盖。' }
        $candidate=Build-Release
        Start-Database
        try {
            if ($drill) { $password=$env:WORLD_LAB_REGISTRAR } else {
                $password=Read-Host '馆员密码（至少 12 个字符，不超过 72 个 UTF-8 字节）' -MaskInput
                if ($password -cne (Read-Host '再次输入密码' -MaskInput)) { throw '两次密码不同，未初始化。' }
            }
            $OutputEncoding=[Text.UTF8Encoding]::new($false)
            $password | & $java -jar (Get-ReleaseJar $candidate) init-registrar pilot $Registrar
            if ($LASTEXITCODE) { throw '未创建馆员。已有馆员不会被覆盖。' }
            Save-State $stateFile @{current=$candidate;previous=$null}
        } finally { $password=$null; Stop-Database }
        Write-Host '馆员已初始化。请运行 pwsh -NoProfile -File java/pilot.ps1 start。'
        return
    }
    $settings=@(Get-LaunchOptions)
    if ($https) {
        if (![IO.Path]::IsPathFullyQualified($Certificate) -or !(Test-Path -LiteralPath $Certificate -PathType Leaf)) { throw '请指定证书的本地完整路径。' }
        $certUri=([uri]::new([IO.Path]::GetFullPath($Certificate))).AbsoluteUri
        $certPassword=if ($drill) { $env:WORLD_LAB_CERT } else { Read-Host '证书口令' -MaskInput }
        if (!$certPassword) { throw '证书口令不可为空。' }
    }
    if ($Action -in 'update','rollback') {
        if ($Action -eq 'rollback' -and !$state.previous) { throw '没有可回退的前一版本。' }
        $candidate=if ($Action -eq 'update') { Build-Release } else { $state.previous }
        $null=Get-ReleaseJar $candidate
        # First adoption of the independent pilot created by 87e266e. Never infer compatibility from a version label.
        $schema=if ($state) { $state.current.schema } else { '5c721feb5b4e0b652c04cac3452cebc26f60a001d977c32dedb2ddbf36e2992e' }
        if ($schema -ne $candidate.schema) { throw '数据结构不同，拒绝自动切版。先使用原版停馆备份并核实迁移和恢复方案。' }
        if ($state) { $null=Get-ReleaseJar $state.current }
        Stop-Pilot $owner
        $next=$null
        try {
            $next=Start-Pilot $candidate
            Save-State $stateFile @{current=$candidate;previous=$state.current}
        } catch {
            if ($next) { Stop-Pilot $next }
            if ($owner) { Write-Warning '切版未成功，重新启动原版本。'; $null=Start-Pilot $state.current }
            throw
        }
        return
    }
    if (!$state) { throw '旧内测馆首次接入请执行 update。' }
    $opened=Start-Pilot $state.current
    if ($Action -eq 'start') { return }
    # Foreground compatibility mode. Release the command lock while waiting for the user.
    $mutex.Dispose()
    try {
        if ($OnReady) { & $OnReady $url; return }
        if ($Action -eq 'check') { return }
        if (!$NoBrowser) { Start-Process $url }
        Write-Host '在本窗口按 Ctrl+C 停止。'
        while (!$opened.Proc.WaitForExit(500)) { }
    } finally {
        if (!$opened.Proc.HasExited) { Stop-Pilot $opened }
    }
} finally {
    $certPassword=$null
    $mutex.Dispose()
    Pop-Location
}
