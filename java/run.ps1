#requires -Version 7.0
param([switch]$NoBrowser, [switch]$Check)
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
$owned = $false
$proc = $null
try {
    if ([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port -contains 8012) {
        throw 'Port 8012 is occupied. Close the other Java demo first.'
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
    $proc = Start-Process -FilePath $java -ArgumentList '-jar','target/world-java.jar' -NoNewWindow -PassThru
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
        if (!$NoBrowser) { Start-Process $url }
        while (!$proc.WaitForExit(500)) { }
        if ($proc.ExitCode) { throw "Java exited with code $($proc.ExitCode)." }
    }
} finally {
    if ($proc -and !$proc.HasExited) { $proc.Kill(); $proc.WaitForExit() }
    if ($owned) { & pwsh -NoProfile -File .\mysql-lab.ps1 stop }
    Pop-Location
}
