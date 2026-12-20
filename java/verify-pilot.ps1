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
    $resident = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
    $member = Post $address login $visitor $resident
    if ($member.admin -or $member.username -ne 'river') { throw 'Missing resident.' }
    $pending = Invoke-WebRequest "$address/api/admin/invitations" -WebSession $staff -NoProxy
    if ($pending.Content -ne '[]') { throw 'Pending invitations should not survive a restart or restore.' }
    $letters = Invoke-RestMethod "$address/api/admin/feedback" -WebSession $staff -NoProxy
    $museumView = Invoke-RestMethod "$address/api/museums/river" -WebSession $staff -NoProxy
    if ($letters.Count -ne 1 -or $letters[0].reply -ne '原作仍暂停展示' -or $museumView.theme -ne 'dusk' -or $museumView.shows.Count -ne 1) {
        throw 'Pilot feedback, theme or published exhibition missing.'
    }
    $saved = Invoke-RestMethod "$address/api/collection" -WebSession $resident -NoProxy
    if ($saved.Count -ne 1 -or $saved[0].reflection -ne '只给自己的动画感想' -or $museumView.motto -ne '灯火里的树影' -or
        $museumView.emblem -ne 'orbit' -or $museumView.featuredId -ne $museumView.shows[0].id) {
        throw 'Pilot museum identity, featured show or private reflection missing.'
    }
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
    $hostRoot=[IO.Path]::GetFullPath("$dir/../.runtime/pilot")
    $candidate=[IO.Path]::GetFullPath("$dir/target/world-pilot.jar")
    $address='http://127.0.0.1:18014'
    function Assert-Host {
        $s=& $launch status
        if ($s.Status -ne 'ready' -or !$s.Media -or !$s.Database -or !(Test-Path -LiteralPath $s.Log)) { throw 'Pilot not ready or not writing its log.' }
        $s
    }
    try {
        # The test-only working copy is not the published jar. Normal start must work even when builds fail.
        [IO.File]::WriteAllText($candidate,'incomplete build')
        [IO.File]::WriteAllText("$hostRoot/schedule.json",'{"time":"00:00"}')
        & pwsh -NoProfile -File $launch start
        if ($LASTEXITCODE) { throw 'Detached startup failed.' }
        $deadline=[datetime]::UtcNow.AddSeconds(30)
        while (!(Test-Path -LiteralPath "$hostRoot/backup.json")) {
            if ([datetime]::UtcNow -gt $deadline) { throw 'Daily snapshot did not run.' }
            Start-Sleep -Milliseconds 250
        }
        $initial=Assert-Host
        if ($initial.Backup -ne 'ok') { throw 'Daily snapshot failed.' }
        $daily="$hostRoot/backups/$($initial.File)"
        $null=Check-Identities $address
        $refused=$false
        try { & $launch update } catch { if ($_.Exception.Message -notlike '候选版本*') { throw }; $refused=$true }
        if (!$refused -or (Assert-Host).PID -ne $initial.PID) { throw 'Broken build interrupted the running gallery.' }
        Write-Host 'PASS detached startup without build; verified daily backup; invalid build never stopped running release'
        function Test-Candidate([string]$entry,[string]$extra) {
            Copy-Item -LiteralPath "$dir/target/world-verify.jar" -Destination $candidate -Force
            $resource="BOOT-INF/classes/$entry"
            $file=[IO.Path]::GetFullPath("$dir/stage/$resource")
            $null=[IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($file))
            $zip=[IO.Compression.ZipFile]::OpenRead($candidate)
            try { [IO.Compression.ZipFileExtensions]::ExtractToFile($zip.GetEntry($resource),$file,$true) }
            finally { $zip.Dispose() }
            [IO.File]::AppendAllText($file,"`n$extra`n")
            & jar.exe --update --file $candidate -C "$dir/stage" $resource
            if ($LASTEXITCODE) { throw 'Cannot build variant of the drill package.' }
        }
        Test-Candidate 'schema.sql' '-- drill: schema change requires explicit migration'
        $refused=$false
        try { & $launch update } catch { if ($_.Exception.Message -notlike '数据结构不同*') { throw }; $refused=$true }
        if (!$refused -or (Assert-Host).PID -ne $initial.PID) { throw 'Unexpected automatic schema switch.' }
        Test-Candidate 'application.properties' 'world.rate.write-limit=0'
        $refused=$false
        try { & $launch update } catch { if ($_.Exception.Message -notlike '进程提前退出*') { throw }; $refused=$true }
        $fallback=Assert-Host
        if (!$refused -or $fallback.Release -ne $initial.Release -or $fallback.PID -eq $initial.PID) { throw 'Failed cutover did not return to previous version.' }
        $null=Check-Identities $address
        Write-Host 'PASS changed schema refused before shutdown; invalid runtime automatically returned to prior release'
        Test-Candidate 'static/index.html' '<!-- new-pilot-build -->'
        & $launch update
        $new=Assert-Host
        if ($new.Release -eq $initial.Release -or $new.Previous -ne $initial.Release -or (Invoke-WebRequest $address -NoProxy).Content -notmatch 'new-pilot-build') { throw 'Expected a new build.' }
        $null=Check-Identities $address
        & $launch rollback
        $old=Assert-Host
        if ($old.Release -ne $initial.Release -or $old.Previous -ne $new.Release -or (Invoke-WebRequest $address -NoProxy).Content -match 'new-pilot-build') { throw 'Rollback did not restore prior assets.' }
        $null=Check-Identities $address
        $hot=& $launch backup
        if ($hot -eq $daily -or !(Test-Path -LiteralPath $hot) -or !(Test-Path -LiteralPath $daily) -or (Assert-Host).PID -ne $old.PID) { throw 'Manual snapshot failed.' }
        Write-Host 'PASS actual updated page and rollback; retained accounts and media permissions; manual backup resumed same process'
    } finally { & $launch stop }
    $cert=[IO.Path]::GetFullPath("$dir/drill.p12")
    $env:WORLD_LAB_CERT=[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(20))
    try {
        & keytool.exe -genkeypair -alias pilot -dname CN=localhost -keyalg EC -groupname secp256r1 -validity 2 -ext SAN=IP:127.0.0.1 -storetype PKCS12 -keystore $cert -storepass:env WORLD_LAB_CERT
        if ($LASTEXITCODE) { throw 'Could not prepare the isolated test certificate.' }
        [IO.File]::WriteAllText("$hostRoot/limits.properties",'world.rate.write-limit=1')
        & $launch start -Address 127.0.0.1 -Certificate $cert
        $env:WORLD_LAB_REGISTRAR=$fixture.password
        & $labMaven -ntp -B -f $labPom '-Dtest=PilotHttpsTest' test
        if ($LASTEXITCODE) { throw 'HTTPS Edge test failed.' }
    } finally {
        $env:WORLD_LAB_CERT=$null
        $env:WORLD_LAB_REGISTRAR=$null
        & $launch stop
    }
    & $archive backup -Pilot -Drill -File $package
    & $archive restore -Name $copy -File $hot -Drill
    & $archive open -Name $copy -Drill -OnReady {
        param($address)
        $who = Check-Identities $address
        $ticket = Post $address admin/invitations $null $who
        if (!$ticket.code) { throw 'Restored registrar could not issue a new invitation.' }
    }
    Write-Host 'PASS pilot backup and independent restore: same identities, new grants only, demo logins disabled'
} finally { Pop-Location }
