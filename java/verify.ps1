#requires -Version 7.0
param([string]$Python)
$ErrorActionPreference = 'Stop'
$port = 18012
$proc = $null
$owned = $false
Push-Location $PSScriptRoot
try {
    if ([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port -contains $port) {
        throw 'Close the previous test application before reusing the disposable test schema.'
    }
    $status = & pwsh -NoProfile -File .\mysql-lab.ps1 status
    if ($status -notlike '*ready on*') {
        & pwsh -NoProfile -File .\mysql-lab.ps1 start
        if ($LASTEXITCODE) { throw 'MySQL lab startup failed.' }
        $owned = $true
    }
    Write-Host 'JUnit resets only world_java_test on 127.0.0.1:13317. Do not run in parallel.'
    & .\mvnw.cmd -ntp -B '-Dworld.jar.name=world-verify' package
    if ($LASTEXITCODE) { throw 'Java regression failed.' }
    if ($Python) {
        $base = "http://127.0.0.1:$port"
        $media = '../.runtime/browser-' + [guid]::NewGuid().ToString('N')
        $arguments = @('-jar','target/world-verify.jar',"--server.port=$port", "--world.media=$media",
            '--world.redis.port=0', '--world.upload.shared=false', '--world.upload.limit=30', '--world.upload.window-ms=60000',
            '--spring.datasource.url=jdbc:mysql://127.0.0.1:13317/world_java_test?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true')
        $proc = Start-Process -FilePath (Get-Command java.exe).Source -ArgumentList $arguments -PassThru -NoNewWindow
        $ready = $false
        $deadline = [datetime]::UtcNow.AddSeconds(40)
        do {
            if ($proc.WaitForExit(300)) { throw 'Browser test service exited.' }
            try {
                $r = Invoke-WebRequest "$base/api/holdings" -NoProxy -TimeoutSec 2
                $ready = $r.StatusCode -eq 200 -and $r.Content -eq '[]'
            } catch [System.Net.Http.HttpRequestException], [System.Threading.Tasks.TaskCanceledException] {
                if ($proc.HasExited) { throw }
            }
        } while (!$ready -and [datetime]::UtcNow -lt $deadline)
        if (!$ready) { throw 'Browser tests require an empty lab.' }
        & $Python -X utf8 -B accept_browser.py --url $base --screenshots
        if ($LASTEXITCODE) { throw 'Edge regression failed.' }
    }
} finally {
    if ($proc -and !$proc.HasExited) { $proc.Kill(); $proc.WaitForExit() }
    if ($owned) { & pwsh -NoProfile -File .\mysql-lab.ps1 stop }
    Pop-Location
}
