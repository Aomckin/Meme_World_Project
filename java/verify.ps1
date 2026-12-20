#requires -Version 7.0
param([switch]$Browser, [switch]$Study, [switch]$Curation, [string]$LiveZhaoXi, [switch]$Recovery)
if ($Recovery -and ($Browser -or $Study -or $Curation -or $LiveZhaoXi)) { throw 'Recovery requires its own disposable fixtures.' }
if (($Curation -or $LiveZhaoXi) -and ($Browser -or $Study)) { throw 'Curation requires a separate empty test lab.' }
if ($LiveZhaoXi) {
    $Curation = $true
    $LiveZhaoXi = (Resolve-Path -LiteralPath $LiveZhaoXi -ErrorAction Stop).Path
    if (!(Test-Path -LiteralPath (Join-Path $LiveZhaoXi 'tools/meme_world_tool/live_acceptance.py') -PathType Leaf)) {
        throw 'Pass the trusted ZhaoXi checkout containing the opt-in lab.'
    }
}
$ErrorActionPreference = 'Stop'
$port = 18012
$proc = $null
$owned = $false
Push-Location $PSScriptRoot
try {
    if ([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port -contains $port) {
        throw 'Close the previous test application before reusing the disposable test schema.'
    }
    $env:WORLD_STUDY_TICKET = $null
    $env:WORLD_INVITE_DIGESTS = $null
    $env:WORLD_LAB_INVITES = $null
    if ($Study -and !(Test-Path -LiteralPath '../.runtime/java-study/manifest.json' -PathType Leaf)) { throw 'No study snapshot.' }
    $status = & pwsh -NoProfile -File .\mysql-lab.ps1 status
    if ($status -notlike '*ready on*') {
        & pwsh -NoProfile -File .\mysql-lab.ps1 start
        if ($LASTEXITCODE) { throw 'MySQL lab startup failed.' }
        $owned = $true
    }
    Write-Host 'JUnit resets only world_java_test on 127.0.0.1:13317. Do not run in parallel.'
    & .\mvnw.cmd -ntp -B '-Dworld.jar.name=world-verify' package
    if ($LASTEXITCODE) { throw 'Java regression failed.' }
    if ($Browser -or $Study -or $Curation -or $Recovery) {
        if ($Study) {
            $env:WORLD_STUDY_TICKET = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32)).ToLowerInvariant()
        }
        $base = "http://127.0.0.1:$port"
        $media = '../.runtime/browser-' + [guid]::NewGuid().ToString('N')
        # The regular browser suite contributes 240 distinct generated works to the disposable test schema.
        $uploadLimit = if ($Browser) { 300 } else { 30 }
        $arguments = @('-jar','target/world-verify.jar','--server.address=127.0.0.1',"--server.port=$port", "--world.media=$media",
            '--world.redis.port=0', '--world.upload.shared=false', "--world.upload.limit=$uploadLimit", '--world.upload.window-ms=60000',
            '--spring.datasource.url=jdbc:mysql://127.0.0.1:13317/world_java_test?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true')
        if ($Browser -or $Recovery) {
            $tickets = & .\invitations.ps1 -Count 2
            $env:WORLD_INVITE_DIGESTS = $tickets.Digests
        }
        try {
            $proc = Start-Process -FilePath (Get-Command java.exe).Source -ArgumentList $arguments -PassThru -NoNewWindow
        } finally { $env:WORLD_INVITE_DIGESTS = $null }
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
        if ($Recovery) {
            & .\verify-recovery.ps1 -Server $proc -Media $media -Invitations $tickets.Codes
            return
        }
        $tests = if ($Study -and $Browser) { 'PrivateWalkTest,BrowserAcceptanceTest' } elseif ($Study) { 'PrivateWalkTest' } else { 'BrowserAcceptanceTest' }
        if ($Curation) { $tests = 'CurationBrowserTest' }
        $previousLab = $env:WORLD_LAB_ZHAOXI
        try {
            $env:WORLD_LAB_ZHAOXI = $LiveZhaoXi
            if ($Browser) { $env:WORLD_LAB_INVITES = $tickets.Codes -join ',' }
            & .\mvnw.cmd -ntp -B -f labs/browser/pom.xml "-Dtest=$tests" test
            if ($LASTEXITCODE) { throw 'Edge regression failed.' }
        } finally { $env:WORLD_LAB_ZHAOXI = $previousLab; $env:WORLD_LAB_INVITES = $null }
    }
} finally {
    if ($Study) { $env:WORLD_STUDY_TICKET = $null }
    if ($proc -and !$proc.HasExited) { $proc.Kill(); $proc.WaitForExit() }
    if ($owned) { & pwsh -NoProfile -File .\mysql-lab.ps1 stop }
    Pop-Location
}
