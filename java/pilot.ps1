#requires -Version 7.1
# Local-only pilot. It never inherits the demo database, startup invites or study access.
param([ValidateSet('init','open','check')][string]$Action='open',
      [ValidatePattern('^[a-zA-Z][a-zA-Z0-9_-]{2,23}$')][string]$Registrar,
      [switch]$NoBrowser,
      # Only the isolated acceptance launcher supplies a callback in its own copied runtime.
      [scriptblock]$OnReady)
$ErrorActionPreference = 'Stop'
if (($Action -eq 'init') -ne [bool]$Registrar) { throw '首次初始化请用 init -Registrar 账号名；日常启动用 open。' }
$drill = (Split-Path (Split-Path $PSScriptRoot -Parent) -Leaf) -cmatch '^pilot-drill-[a-f0-9]{32}$'
if ($OnReady -and !$drill) { throw 'Only the isolated pilot drill may supply a callback.' }
$root = Join-Path $PSScriptRoot '../.runtime/pilot'
if ($Action -ne 'init' -and !(Test-Path -LiteralPath "$root/java-mysql/client.properties" -PathType Leaf)) {
    throw '尚未初始化独立内测馆。请先运行 pilot.ps1 init -Registrar 账号名。'
}
$owned = $false
$proc = $null
Push-Location $PSScriptRoot
try {
    $ports = [Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port
    if ($ports -contains 18014 -or $ports -contains 13319) { throw '请先关闭正在运行的内测馆和内测数据库。' }
    $java = (Get-Command java.exe).Source
    $jar = 'target/world-pilot.jar'
    if (!$drill) {
        & .\mvnw.cmd -ntp -q -DskipTests '-Dworld.jar.name=world-pilot' package
        if ($LASTEXITCODE) { throw '构建内测馆失败。' }
    }
    & pwsh -NoProfile -File .\mysql-lab.ps1 start -Pilot
    if ($LASTEXITCODE) { throw '独立内测库启动失败。' }
    $owned = $true
    if ($Action -eq 'init') {
        if ($drill) { $password = $env:WORLD_LAB_REGISTRAR } else {
            $password = Read-Host '馆员密码（至少 12 个字符，不超过 72 个 UTF-8 字节）' -MaskInput
            if ($password -cne (Read-Host '再次输入密码' -MaskInput)) { throw '两次密码不同，未初始化。' }
        }
        try {
            $OutputEncoding = [Text.UTF8Encoding]::new($false)
            $password | & $java -jar $jar init-registrar pilot $Registrar
            if ($LASTEXITCODE) { throw '未创建馆员。请检查提示，已有馆员不会被覆盖。' }
        } finally { $password = $null }
        Write-Host '馆员已初始化。请运行 pwsh -NoProfile -File java/pilot.ps1 open。'
        return
    }
    $env:WORLD_STUDY_TICKET = $null
    $env:WORLD_INVITE_DIGESTS = $null
    $url = 'http://127.0.0.1:18014'
    $arguments = @('-jar',$jar,'--server.address=127.0.0.1','--server.port=18014','--server.servlet.session.cookie.name=WORLD_PILOT_SESSION',
        '--world.mode=pilot','--world.recovery=','--world.instance=../.runtime/pilot','--world.media=../.runtime/pilot/java-media',
        '--world.redis.port=0','--world.upload.shared=false',
        '--spring.datasource.url=jdbc:mysql://127.0.0.1:13319/world_java_pilot?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true')
    $proc = Start-Process -FilePath $java -ArgumentList $arguments -NoNewWindow -PassThru
    $deadline = [datetime]::UtcNow.AddSeconds(45)
    $ready = $false
    do {
        if ($proc.WaitForExit(300)) { throw '内测馆启动失败。请确认已初始化馆员。' }
        try {
            $mode = Invoke-RestMethod "$url/api/gallery-mode" -NoProxy -TimeoutSec 2
            if (!$mode.pilot) { throw '未进入独立内测模式。' }
            $ready = $true
        } catch [System.Net.Http.HttpRequestException], [System.Threading.Tasks.TaskCanceledException] {
            if ($proc.HasExited) { throw }
        }
    } while (!$ready -and [datetime]::UtcNow -lt $deadline)
    if (!$ready) { throw '内测馆启动超时。' }
    Write-Host "独立内测馆：$url · 仅限本机 · 登录后选择「馆藏管理 → 会员邀请」。"
    if ($OnReady) { & $OnReady $url; return }
    if ($Action -eq 'check') { return }
    if (!$NoBrowser) { Start-Process $url }
    Write-Host '在本窗口按 Ctrl+C 停止。'
    while (!$proc.WaitForExit(500)) { }
    if ($proc.ExitCode) { throw '内测馆异常退出。' }
} finally {
    if ($proc -and !$proc.HasExited) { $proc.Kill(); $proc.WaitForExit() }
    if ($owned) { & pwsh -NoProfile -File .\mysql-lab.ps1 stop -Pilot; if ($LASTEXITCODE) { Write-Warning '请检查内测库是否已停止。' } }
    Pop-Location
}
