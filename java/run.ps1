#requires -Version 7.0
param([switch]$NoBrowser, [switch]$Check, [switch]$Study)
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
$owned = $false
$proc = $null
try {
    if ([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port -contains 8012) {
        throw 'Port 8012 is occupied. Close the other Java demo first.'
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
    try {
        $proc = Start-Process -FilePath $java -ArgumentList '-jar','target/world-java.jar','--server.address=127.0.0.1' -NoNewWindow -PassThru
    } finally { $env:WORLD_STUDY_TICKET = $null }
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
