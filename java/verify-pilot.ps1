#requires -Version 7.1
# Run serially, outside the normal demo and pilot runtimes. Nothing in the drill directory is reused.
$ErrorActionPreference = 'Stop'
$ports = [Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port
if ($ports -contains 18014 -or $ports -contains 13319 -or $ports -contains 18013 -or $ports -contains 13318) { throw 'Stop the pilot and recovery instances first.' }
$guid = [guid]::NewGuid().ToString('N')
$dir = Join-Path $PSScriptRoot "../.runtime/pilot-drill-$guid/java"
$copy = "drill-$guid"
$package = Join-Path $dir 'pilot.mwworld'
$fixture = @{username='keeper';password=[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(20))}
$visitor = @{username='river';password=$fixture.password+'-river'}
$headers = @{'X-World-Client'='java-mvp'}
function Post($address,$endpoint,$data,$who,[int]$expected=200) {
    $request = @{Uri="$address/api/$endpoint";Headers=$headers;Method='POST';WebSession=$who;NoProxy=$true;SkipHttpErrorCheck=$true;TimeoutSec=10}
    if ($data) { $request.Body=ConvertTo-Json $data -Compress; $request.ContentType='application/json' }
    $reply = Invoke-WebRequest @request
    if ($reply.StatusCode -ne $expected) { throw "$endpoint expected $expected, got $($reply.StatusCode)" }
    if ($expected -eq 200) { $reply.Content | ConvertFrom-Json -AsHashtable }
}
function Check-Identities($address) {
    $mode = Invoke-RestMethod "$address/api/gallery-mode" -NoProxy
    if (!$mode.pilot -or $mode.hint) { throw 'Wrong login mode.' }
    foreach ($demo in @(@{username='operator';password='gallery-ops'},@{username='curator';password='gallery-a'},@{username='visitor';password='gallery-b'})) {
        Post $address login $demo ([Microsoft.PowerShell.Commands.WebRequestSession]::new()) 401
    }
    $staff = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
    if (!(Post $address login $fixture $staff).admin) { throw 'Missing registrar.' }
    $member = Post $address login $visitor ([Microsoft.PowerShell.Commands.WebRequestSession]::new())
    if ($member.admin -or $member.username -ne 'river') { throw 'Missing resident.' }
    $pending = Invoke-WebRequest "$address/api/admin/invitations" -WebSession $staff -NoProxy
    if ($pending.Content -ne '[]') { throw 'Pending invitations should not survive a restart or restore.' }
    $actions = Invoke-RestMethod "$address/api/admin/actions" -WebSession $staff -NoProxy
    if ($actions.Count -ne 1 -or $actions[0].reviewer -ne 'keeper' -or $actions[0].outcome -ne 'SUSPENDED') {
        throw 'Independent reviewer or decision was not retained.'
    }
    foreach ($variant in 'thumbnail','original','download') {
        $response = Invoke-WebRequest "$address/media/$($actions[0].artifactId)/$variant" -NoProxy -SkipHttpErrorCheck
        if ($response.StatusCode -ne 404) { throw 'Suspended pilot work still visible.' }
    }
    $staff
}
Push-Location $PSScriptRoot
try {
    & .\mvnw.cmd -ntp -q -DskipTests '-Dworld.jar.name=world-pilot' package
    if ($LASTEXITCODE) { throw 'Pilot build failed.' }
    New-Item -ItemType Directory -Path "$dir/target" -ErrorAction Stop | Out-Null
    foreach ($file in 'pilot.ps1','mysql-lab.ps1','archive.ps1') { Copy-Item -LiteralPath $file -Destination $dir }
    Copy-Item -LiteralPath 'target/world-pilot.jar' -Destination "$dir/target/world-pilot.jar"
    Copy-Item -LiteralPath 'target/world-pilot.jar' -Destination "$dir/target/world-verify.jar"
    $launch = Join-Path $dir 'pilot.ps1'
    $archive = Join-Path $dir 'archive.ps1'
    $env:WORLD_LAB_REGISTRAR = $fixture.password
    try {
        & $launch init -Registrar keeper
        $refused = $false
        try { & $launch init -Registrar another }
        catch { if ($_.Exception.Message -notlike '未创建馆员*') { throw }; $refused=$true }
        if (!$refused) { throw 'Registrar was overwritten.' }
    } finally { $env:WORLD_LAB_REGISTRAR = $null }
    Write-Host 'PASS one offline registrar; second initialization refused'
    $labMaven = Join-Path $PSScriptRoot 'mvnw.cmd'
    $labPom = Join-Path $PSScriptRoot 'labs/browser/pom.xml'
    & $launch open -OnReady {
        param($address)
        $env:WORLD_LAB_REGISTRAR = $fixture.password
        try {
            Push-Location (Split-Path $labMaven -Parent)
            & $labMaven -ntp -B -f $labPom '-Dtest=PilotBrowserTest' test
            if ($LASTEXITCODE) { throw 'Pilot Edge test failed.' }
        } finally { Pop-Location; $env:WORLD_LAB_REGISTRAR = $null }
        $who = Check-Identities $address
        $null = Post $address admin/invitations $null $who
    }
    & $launch open -OnReady {
        param($address)
        $who = Check-Identities $address
        $null = Post $address admin/invitations $null $who
        Write-Host 'PASS isolated restart: staff and resident retained, no demo users or pending invites'
    }
    & $archive backup -Pilot -Drill -File $package
    & $archive restore -Name $copy -File $package -Drill
    & $archive open -Name $copy -Drill -OnReady {
        param($address)
        $who = Check-Identities $address
        $ticket = Post $address admin/invitations $null $who
        if (!$ticket.code) { throw 'Restored registrar could not issue a new invitation.' }
    }
    Write-Host 'PASS pilot backup and independent restore: same identities, new grants only, demo logins disabled'
} finally { Pop-Location }
