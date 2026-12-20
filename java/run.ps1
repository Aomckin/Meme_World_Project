#requires -Version 7.0
param([switch]$NoBrowser, [switch]$Check, [switch]$Study, [switch]$Choose, [ValidateRange(0,20)][int]$Invites=0)
$ErrorActionPreference = 'Stop'
if ($Choose) {
    Write-Host '迷因世界 · 选择启动方式'
    Write-Host '  1  普通展馆（收藏、布展和参观）'
    Write-Host '  2  私人试展（本机 200 张原图）'
    Write-Host '  3  普通展馆 + 两张一次性邀请（只在本机窗口显示）'
    do {
        $selection = Read-Host '输入 1、2 或 3 后按回车，直接回车退出'
        if ([string]::IsNullOrWhiteSpace($selection)) { return }
    } until ($selection.Trim() -in '1','2','3')
    $Study = $selection.Trim() -eq '2'
    if ($selection.Trim() -eq '3') { $Invites = 2 }
}
if ($Invites -and ($Study -or $Check)) { throw '邀请只能由普通开馆窗口签发。' }
$env:WORLD_INVITE_DIGESTS = $null
Push-Location $PSScriptRoot
$owned = $false
$proc = $null
try {
    if ([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port -contains 8012) {
        throw '端口 8012 已被占用。如果已经开馆，请先在原启动窗口按 Ctrl+C 停止，再重新打开。'
    }
    $env:WORLD_STUDY_TICKET = $null
    if ($Study -and ($NoBrowser -or $Check)) { throw 'A private study requires a local browser.' }
    if ($Study -and !(Test-Path -LiteralPath '../.runtime/java-study/manifest.json' -PathType Leaf)) {
        throw '未找到私人试展快照。请用普通启动器开馆，不会自动读取 Vault。'
    }
    $java = (Get-Command java.exe).Source
    & .\mvnw.cmd -ntp -q -DskipTests package
    if ($LASTEXITCODE) { throw 'Maven package failed.' }
    $status = & pwsh -NoProfile -File .\mysql-lab.ps1 status
    if ($status -notlike '*ready on*') {
        & pwsh -NoProfile -File .\mysql-lab.ps1 start
        if ($LASTEXITCODE) { throw 'MySQL lab startup failed.' }
        $owned = $true
    }
    $url = 'http://127.0.0.1:8012'
    $open = $url
    if ($Study) {
        $ticket = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32)).ToLowerInvariant()
        $open = "$url/walk.html?study#ticket=$ticket"
        $env:WORLD_STUDY_TICKET = $ticket
    }
    if ($Invites) {
        $tickets = & .\invitations.ps1 -Count $Invites
        $env:WORLD_INVITE_DIGESTS = $tickets.Digests
    }
    try {
        $proc = Start-Process -FilePath $java -ArgumentList '-jar','target/world-java.jar','--server.address=127.0.0.1' -NoNewWindow -PassThru
    } finally { $env:WORLD_STUDY_TICKET = $null; $env:WORLD_INVITE_DIGESTS = $null }
    $deadline = [DateTime]::UtcNow.AddSeconds(45)
    $ready = $false
    do {
        if ($proc.WaitForExit(300)) { throw 'Java exited during startup.' }
        try {
            $response = Invoke-WebRequest "$url/api/holdings" -NoProxy -TimeoutSec 2
            $ready = $response.StatusCode -eq 200 -and $response.Headers.'Content-Type' -like 'application/json*'
        } catch [System.Net.Http.HttpRequestException], [System.Threading.Tasks.TaskCanceledException] {
            if ($proc.HasExited) { throw }
        }
    } while (!$ready -and [DateTime]::UtcNow -lt $deadline)
    if (!$ready) { throw 'Java did not become ready.' }
    Write-Host "Java 演示馆已启动：$url  |  仅限本机，按 Ctrl+C 停止。"
    Write-Host '测试账号：curator / gallery-a    visitor / gallery-b    operator / gallery-ops'
    if ($Invites) {
        Write-Host '一次性邀请码 · 开馆后 30 分钟内有效，停服即失效。请逐人私下交付，不要分享窗口截图。'
        foreach ($code in $tickets.Codes) { Write-Host "  $code" }
        Write-Host '受邀者：登录 → 我有邀请码。已注册的账号下次直接登录即可。'
    }
    if (!$Check) {
        if (!$NoBrowser) { Start-Process $open }
        while (!$proc.WaitForExit(500)) { }
        if ($proc.ExitCode) { throw "Java exited with code $($proc.ExitCode)." }
    }
} finally {
    if ($proc -and !$proc.HasExited) { $proc.Kill(); $proc.WaitForExit() }
    if ($owned) { & pwsh -NoProfile -File .\mysql-lab.ps1 stop }
    Pop-Location
}
