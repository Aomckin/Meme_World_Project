#requires -Version 7.0
# Server archives are private data. Never restore over an existing gallery, even with an empty schema.
param(
    [Parameter(Mandatory,Position=0)][ValidateSet('backup','check','restore','open')][string]$Action,
    [string]$File,
    [ValidatePattern('^[a-z0-9][a-z0-9_-]{0,39}$')][string]$Name,
    [switch]$NoBrowser, [switch]$Pilot,
    # Internal: the isolated recovery drill supplies an already built jar and an in-process assertion callback.
    [switch]$Drill, [scriptblock]$OnReady
)
$ErrorActionPreference = 'Stop'
if ($Action -in 'restore','open' -and !$Name) { throw '请指定新的恢复馆名称 -Name，例如 spring。' }
if ($Action -in 'restore','check' -and !$File) { throw '请提供 -File 备份文件路径。' }
if ($Action -eq 'open' -and $File) { throw '打开恢复馆只需要 -Name。' }
if ($Name -and $Name -cnotmatch '^[a-z0-9][a-z0-9_-]{0,39}$') { throw '恢复馆名称仅用小写字母、数字、下划线和短横线。' }
if ($Drill) {
    if ($Pilot) {
        if ((Split-Path (Split-Path $PSScriptRoot -Parent) -Leaf) -cnotmatch '^pilot-drill-[a-f0-9]{32}$') { throw 'Expected an isolated pilot drill.' }
    } elseif (!$Name -or $Name -notmatch '^drill-[a-f0-9]{32}$') { throw 'Drills require an isolated name.' }
}
if ($OnReady -and !$Drill) { throw 'Only the recovery drill supplies a callback.' }
$runtime = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../.runtime'))
if ($Pilot -and ($Name -or $Action -ne 'backup')) { throw '-Pilot is only for backing up the original pilot.' }
$instance = if ($Pilot) { 'pilot' } elseif ($Name) { "copy-$Name" } else { 'main' }
$root = if ($Name -or $Pilot) { Join-Path $runtime $instance } else { $runtime }
$marker = Join-Path $root 'restored.ok'
# Keep a single -Pilot switch as an array; splatting a scalar string passes one character at a time.
$dbArgs = @(if ($Pilot) { '-Pilot' } elseif ($Name) { '-Copy',$instance })
$port = if ($Pilot) { 13319 } elseif ($Name) { 13318 } else { 13317 }
if ($File) {
    $File = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($File)
    if ([IO.Path]::GetExtension($File) -ne '.mwworld') { throw '请选择 .mwworld 服务端备份文件。' }
} elseif ($Action -eq 'backup') {
    $dir = [IO.Directory]::CreateDirectory((Join-Path $PSScriptRoot '../backups')).FullName
    $File = Join-Path $dir ("world-$instance-" + (Get-Date -Format 'yyyyMMdd-HHmmss') + '.mwworld')
}
if ($Action -eq 'backup' -and (Test-Path -LiteralPath $File)) { throw '目标备份已存在，不会覆盖。' }
if ($Action -eq 'restore' -and (Test-Path -LiteralPath $root)) { throw '这个恢复目录已经存在，请换一个新名称。' }
if ($Action -in 'backup','open') {
    if ($Name -and !(Test-Path -LiteralPath $marker -PathType Leaf)) { throw '只能使用已成功恢复的副本。' }
    foreach ($path in 'java-mysql/data','java-mysql/client.properties','java-media') {
        if (!(Test-Path -LiteralPath (Join-Path $root $path))) { throw '找不到完整的本机馆数据，不会新建空库代替。' }
    }
}
$java = (Get-Command java.exe).Source
$proc = $null
$owned = $false
Push-Location $PSScriptRoot
try {
    $jar = 'target/world-verify.jar'
    if ($Pilot -and (Test-Path -LiteralPath "$root/releases.json" -PathType Leaf)) {
        $current=([IO.File]::ReadAllText("$root/releases.json") | ConvertFrom-Json).current
        if ($current.id -cnotmatch '^[a-f0-9]{32}$') { throw '无法识别内测馆发布版本。' }
        $jar="$root/releases/$($current.id).jar"
        if ((Get-FileHash -LiteralPath $jar).Hash -ne $current.hash) { throw '当前发布包校验失败。' }
    } elseif (!$Drill) {
        & .\mvnw.cmd -ntp -q -DskipTests '-Dworld.jar.name=world-archive' package
        if ($LASTEXITCODE) { throw 'Maven package failed.' }
        $jar = 'target/world-archive.jar'
    }
    if ($Action -in 'check','restore') {
        & $java -jar $jar archive check $File
        if ($LASTEXITCODE) { throw '文件校验失败，未创建恢复馆。' }
        if ($Action -eq 'check') { return }
    }
    # Refuse live or already running instances, including a second recovery on the shared recovery ports.
    $listeners = [Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port
    if ($listeners -contains $port -or $listeners -contains 18013 -or (!$Name -and ($listeners -contains 8012 -or $listeners -contains 18012 -or $listeners -contains 18014))) {
        throw '请先停止对应的展馆及其数据库，再进行离线操作。'
    }
    if ($Action -eq 'restore') {
        [IO.Directory]::CreateDirectory($runtime) | Out-Null
        New-Item -ItemType Directory -Path $root -ErrorAction Stop | Out-Null
    }
    & pwsh -NoProfile -File .\mysql-lab.ps1 start @dbArgs
    if ($LASTEXITCODE) { throw '无法启动指定的本机 MySQL。' }
    $owned = $true
    if ($Action -eq 'backup') {
        & $java -jar $jar archive backup $File $instance
        if ($LASTEXITCODE) { throw '备份未完成，不要使用本次输出，请检查源馆和磁盘空间。' }
        Write-Host "已完成配对备份：$File"
        Write-Host '含账号密码摘要、私人笔记与原图，文件未加密，请另存到可信的加密介质。'
    } elseif ($Action -eq 'restore') {
        & $java -jar $jar archive restore $File $instance
        if ($LASTEXITCODE) { throw '恢复未完成，副本不会开放。原馆未修改。请保留现场并换新名称重试。' }
        [IO.File]::WriteAllText($marker,'world-archive-v1')
        Write-Host "独立副本已就绪。打开：pwsh -NoProfile -File java/archive.ps1 open -Name $Name"
    } else {
        $url = 'http://127.0.0.1:18013'
        $env:WORLD_STUDY_TICKET = $null
        $env:WORLD_INVITE_DIGESTS = $null
        $arguments = @('-jar',$jar,'--server.address=127.0.0.1','--server.port=18013','--server.servlet.session.cookie.name=WORLD_RECOVERY_SESSION',
            "--world.recovery=$Name", "--world.instance=../.runtime/$instance", "--world.media=../.runtime/$instance/java-media",'--world.redis.port=0','--world.upload.shared=false',
            '--spring.datasource.url=jdbc:mysql://127.0.0.1:13318/world_java_demo?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true')
        $proc = Start-Process -FilePath $java -ArgumentList $arguments -PassThru -NoNewWindow
        $ready = $false
        $deadline = [datetime]::UtcNow.AddSeconds(45)
        do {
            if ($proc.WaitForExit(300)) { throw '恢复馆启动失败。' }
            try {
                $r = Invoke-WebRequest "$url/api/holdings" -NoProxy -TimeoutSec 2
                $ready = $r.StatusCode -eq 200 -and $r.Headers.'Content-Type' -like 'application/json*'
            } catch [System.Net.Http.HttpRequestException], [System.Threading.Tasks.TaskCanceledException] {
                if ($proc.HasExited) { throw }
            }
        } while (!$ready -and [datetime]::UtcNow -lt $deadline)
        if (!$ready) { throw '恢复馆启动超时。' }
        Write-Host "恢复馆 $Name 已启动：$url · 修改仅写入副本，按 Ctrl+C 停止。"
        if ($OnReady) { & $OnReady $url; return }
        if (!$NoBrowser) { Start-Process $url }
        while (!$proc.WaitForExit(500)) { }
        if ($proc.ExitCode) { throw '恢复馆异常退出。' }
    }
} finally {
    if ($proc -and !$proc.HasExited) { $proc.Kill(); $proc.WaitForExit() }
    if ($owned) { & pwsh -NoProfile -File .\mysql-lab.ps1 stop @dbArgs; if ($LASTEXITCODE) { Write-Warning '请检查本机 MySQL 是否已经关闭。' } }
    Pop-Location
}
