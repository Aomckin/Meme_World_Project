#requires -Version 7.0
# Called only by verify.ps1 -Recovery after its guarded test reset and empty-service check.
param([Parameter(Mandatory)][Diagnostics.Process]$Server,
      [Parameter(Mandatory)][ValidatePattern('^\.\./\.runtime/browser-[a-f0-9]{32}$')][string]$Media,
      [Parameter(Mandatory)][ValidateCount(2,2)][string[]]$Invitations)
$ErrorActionPreference = 'Stop'
if ($Server.HasExited -or !$Server.CommandLine.Contains('127.0.0.1:13317/world_java_test?') -or
        !$Server.CommandLine.Contains("--world.media=$Media") -or !$Server.CommandLine.Contains('--server.port=18012')) {
    throw 'Expected the disposable test application.'
}
$origin = 'http://127.0.0.1:18012'
$fixture = [IO.Directory]::CreateDirectory((Join-Path $PSScriptRoot "../.runtime/recovery-test-$([guid]::NewGuid().ToString('N'))")).FullName
$copyName = 'drill-' + [guid]::NewGuid().ToString('N')
$package = Join-Path $fixture 'synthetic.mwworld'
$auth = @{username='dawn_test';password=[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(20))}
$session = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
$headers = @{'X-World-Client'='java-mvp'}
function Request([string]$method, [string]$endpoint, $payload, $who = $session, $extra = $headers, [int]$expected = 200) {
    $params = @{Method=$method;Uri="$origin/api/$endpoint";Headers=$extra;NoProxy=$true;SkipHttpErrorCheck=$true;TimeoutSec=10}
    if ($who) { $params.WebSession = $who }
    if ($payload) {
        $params.Body = ConvertTo-Json $payload -Depth 8 -Compress
        $params.ContentType = 'application/json; charset=utf-8'
    }
    $response = Invoke-WebRequest @params
    if ($response.StatusCode -ne $expected) { throw "$method $endpoint returned HTTP $($response.StatusCode), expected $expected" }
    if ($response.Content -and $expected -eq 200) { $response.Content | ConvertFrom-Json -AsHashtable }
}
function Capture {
    $view = [ordered]@{}
    foreach ($endpoint in 'collection','collection/organization',"exhibitions/$draftId",'museums','museums/dawn_test',"exhibitions/$showId",'holdings','feedback') {
        $view[$endpoint] = Request GET $endpoint
    }
    if ($view.collection.Count -ne 2 -or $view['museums/dawn_test'].shows.Count -ne 1 -or $view["exhibitions/$showId"].items.Count -ne 2) {
        throw 'Expected two visible works, two placements and a single published show.'
    }
    foreach ($work in $ids[0..1]) {
        foreach ($variant in 'original','thumbnail','download') {
            $response = Invoke-WebRequest "$origin/media/$work/$variant" -NoProxy -TimeoutSec 5
            $bytes = $response.Content
            if ($work -eq $ids[1]) {
                if ($variant -eq 'thumbnail') {
                    if ($response.Headers.'Content-Type' -notlike 'image/png*') { throw 'Expected static PNG thumbnail.' }
                } elseif ([Convert]::ToHexString($bytes) -ne [Convert]::ToHexString($gifBytes)) { throw 'Animation bytes changed.' }
                if ($variant -eq 'download' -and $response.Headers.'Content-Disposition' -notmatch '\.gif') { throw 'Unexpected animation filename.' }
            }
            $view["$work/$variant"] = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($bytes))
        }
    }
    ConvertTo-Json $view -Depth 12 -Compress
}
$null = Request POST register ($auth + @{invitation=$Invitations[0]})
$otherAuth = @{username='dusk_test';password=[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(20))}
$other = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
$null = Request POST register ($otherAuth + @{invitation=$Invitations[1]}) $other
$ids = foreach ($color in 'Navy','Coral','Olive') {
    $png = Join-Path $fixture "$color.png"
    $image = [Drawing.Bitmap]::new(120,80)
    $g = [Drawing.Graphics]::FromImage($image)
    try {
        $g.Clear([Drawing.Color]::FromName($color))
        $g.FillEllipse([Drawing.Brushes]::Ivory,73,18,32,32)
        $image.Save($png,[Drawing.Imaging.ImageFormat]::Png)
    } finally { $g.Dispose(); $image.Dispose() }
    if ($color -eq 'Coral') {
        # Two synthetic, one-pixel frames. The archive must preserve the full animation, not the preview.
        $gifBytes=[Convert]::FromHexString('47494638396101000100800100ff00000000ff21f904000a0000002c000000000100010000020244010021f904000a0000002c00000000010001000002024c01003b')
        $png=Join-Path $fixture 'coral.gif'
        [IO.File]::WriteAllBytes($png,$gifBytes)
    }
    $form = @{title="窗前 $color";destination='public';requestId=[guid]::NewGuid().ToString();image=Get-Item -LiteralPath $png}
    $result = Invoke-RestMethod "$origin/api/contributions" -NoProxy -Method Post -Headers $headers -WebSession $session -Form $form
    $result.artifactId
}
$deadline = [datetime]::UtcNow.AddSeconds(15)
do {
    $ready = @((Request GET holdings) | Where-Object thumbnailReady).Count -eq 3
    if (!$ready) { Start-Sleep -Milliseconds 200 }
} while (!$ready -and [datetime]::UtcNow -lt $deadline)
if (!$ready) { throw 'Thumbnails did not finish.' }
$operator = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
$null = Request POST login @{username='operator';password='gallery-ops'} $operator
$report = Request POST reports @{artifactId=$ids[2];category='PRIVACY';detail='演练用的说明'}
Request POST "admin/reports/$($report.id)/decision" @{outcome='SUSPENDED';reason='演练核对完成'} $operator
$pending = Request POST reports @{artifactId=$ids[1];category='OTHER';detail='另一条待办'} $other
Request PUT "collection/$($ids[0])" @{note="只在我的书桌 🍂`n保留引号 ' 和换行"}
Request PUT "collection/$($ids[0])/curation" @{description='自制月亮';scene='傍晚';mood='安静'}
Request POST collection/organize @{ids=$ids[0..1];tag='初冬';add=$true}
$null = Request POST collection/folders @{ids=$ids[0..1];name='小窗'}
$wall = @{title='日落之前';intro='两扇窗';items=@(@{artifactId=$ids[1];caption='先看橙色';frame='ivory'},@{artifactId=$ids[0];caption='回到深蓝';frame='black'})}
$showId = (Request POST exhibitions $wall).id
Request POST "exhibitions/$showId/publish" @{expectedVersion=1}
Request PUT museums/me @{name='窗前美术馆';intro='回到原地';published=$true;theme='dusk';emblem='sprout';motto='山高月小';coverId=$ids[0];featuredId=$showId}
Request PUT "collection/$($ids[0])/reflection" @{reflection='只在此处的感想'}
$accession = (Request GET "holdings/$($ids[0])/history").createdAt
$letter = Request POST feedback @{category='DISPUTE';reportId=$report.id;detail='请核对这条回执'}
Request POST "admin/feedback/$($letter.id)/reply" @{reply='已复核，保留原处理'} $operator
$null = Request POST feedback @{category='IDEA';detail='仅另一人可读的建议'} $other
$plan = $wall + @{requestId=[guid]::NewGuid().ToString()}
$grant = Request POST curation/grant @{writable=$true}
$draftId = (Request POST agent/exhibitions $plan $null @{Authorization="Bearer $($grant.token)"}).id
# The same public work must retain two independent sets of private data.
$shared = $ids[0]
Request POST "collection/$shared" $null $other
Request PUT "collection/$shared" @{note='另一位收藏者的笔记'} $other
Request POST collection/organize @{ids=@($shared);tag='长夜';add=$true} $other
$folder = Request POST collection/folders @{ids=@($shared);name='夜景'} $other
$otherDraft = (Request POST exhibitions @{title='晚归';intro='';items=@($wall.items[1])} $other).id
function OtherSnapshot {
    $works = @(Request GET collection $null $other)
    $index = Request GET collection/organization $null $other
    $draft = Request GET "exhibitions/$otherDraft" $null $other
    if ($works.Count -ne 1 -or $works[0].id -ne $shared -or $works[0].note -cne '另一位收藏者的笔记' -or $works[0].description -or
        $index.folders.Count -ne 1 -or $index.folders[0].name -cne '夜景' -or $index.tags.Count -ne 1 -or
        ($index.tags["$shared"] -join ',') -cne '长夜' -or $draft.owner -ne $otherAuth.username -or $draft.published) {
        throw 'Second member did not receive just their own collection and draft.'
    }
    ConvertTo-Json -InputObject @($works,$index,$draft) -Depth 12 -Compress
}
$otherBefore = OtherSnapshot
$before = Capture
$Server.Kill(); $Server.WaitForExit()
$source = Split-Path $Media -Leaf
& java -jar target/world-verify.jar archive backup $package $source
if ($LASTEXITCODE) { throw 'Pairing synthetic test DB and media failed.' }
$damaged = Join-Path $fixture 'damaged.mwworld'
$bytes = [IO.File]::ReadAllBytes($package)
$bytes[100] = $bytes[100] -bxor 1
[IO.File]::WriteAllBytes($damaged,$bytes)
function Expect-Rejection($archive) {
    $refused = $false
    try { & .\archive.ps1 restore -Drill -Name $copyName -File $archive }
    catch { $refused = $true }
    if (!$refused) { throw 'Should have refused this restore.' }
}
Expect-Rejection $damaged
if (Test-Path -LiteralPath "../.runtime/copy-$copyName") { throw 'Damaged archive created a directory.' }
& .\archive.ps1 restore -Drill -File $package -Name $copyName
Expect-Rejection $package
Write-Host 'PASS refused damaged archive before provisioning and refused reuse of the restored directory'
& .\archive.ps1 open -Drill -Name $copyName -OnReady {
    param($address)
    $origin = $address
    Request GET collection $null $session $headers 401
    $session = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
    $member = Request POST login $auth
    if ($member.admin -or $member.username -ne $auth.username -or $member.recovery -ne $copyName -or (Request GET curation/grant).active) { throw 'Restored identity mismatch.' }
    Request GET agent/collection $null $null @{Authorization="Bearer $($grant.token)"} 401
    $other = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
    $second = Request POST login $otherAuth $other
    if ($second.admin -or $second.username -ne $otherAuth.username -or (OtherSnapshot) -cne $otherBefore) { throw 'Second member restore differs.' }
    $mine = @(Request GET reports)
    $theirs = @(Request GET reports $null $other)
    $staff = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
    $null = Request POST login @{username='operator';password='gallery-ops'} $staff
    $history = @(Request GET admin/actions $null $staff)
    if ($mine.Count -ne 1 -or $mine[0].id -ne $report.id -or $mine[0].outcome -ne 'SUSPENDED' -or $mine[0].reason -ne '演练核对完成' -or
        $theirs.Count -ne 1 -or $theirs[0].id -ne $pending.id -or $theirs[0].outcome -or
        $history.Count -ne 1 -or $history[0].reportId -ne $report.id -or $history[0].reviewer -ne 'operator') { throw 'Report ownership or decision history differs.' }
    $letters = @(Request GET feedback)
    $otherLetters = @(Request GET feedback $null $other)
    if ($letters.Count -ne 1 -or $letters[0].reply -ne '已复核，保留原处理' -or $letters[0].reportId -ne $report.id -or
            $otherLetters.Count -ne 1 -or $otherLetters[0].detail -ne '仅另一人可读的建议' -or $otherLetters[0].reply -or
            (Request GET museums/dawn_test).theme -ne 'dusk') { throw 'Missing or mixed feedback or theme after restore.' }
    Write-Host 'PASS recovered private feedback, dispute reply, museum theme and separate moderation history'
    Request GET "exhibitions/$otherDraft" $null $session $headers 404
    Request GET "exhibitions/$draftId" $null $other $headers 404
    Request PUT "collection/folders/$($folder.id)" @{name='不应写入'} $session $headers 404
    Request PUT "collection/$shared" @{note='恢复后只修改自己的笔记'} $other
    if ((Capture) -cne $before) { throw 'Restored collection, organization, museum, exhibition or media differs.' }
    Write-Host 'PASS two invited accounts: separate notes, tags, folders, private drafts and independent edits after restore'
    Request GET "exhibitions/$draftId" $null $null $headers 404
    $guestView = Request GET museums/dawn_test $null $null
    if ($guestView.shows.Count -ne 1 -or $guestView.shows[0].id -ne $showId) { throw 'Unexpected guest directory.' }
    $record = Request GET "holdings/$shared/history" $null $null
    $lobby = Request GET lobby $null $null
    $saved = (Request GET collection) | Where-Object id -eq $shared
    if (!$accession -or $record.createdAt -ne $accession -or $record.shows.Count -ne 1 -or $record.shows[0].id -ne $showId -or
        $lobby.shows.Count -ne 1 -or $lobby.recent.Count -ne 2 -or $saved.reflection -ne '只在此处的感想' -or
        $guestView.emblem -ne 'sprout' -or $guestView.motto -ne '山高月小' -or $guestView.coverId -ne $shared -or $guestView.featuredId -ne $showId) {
        throw 'Accession, public lobby, private reflection or museum identity differs.'
    }
    Write-Host 'PASS restored public lobby, accession, private reflection, emblem, custom cover and featured show'
    foreach ($variant in 'original','thumbnail','download') {
        $hidden = Invoke-WebRequest "$origin/media/$($ids[2])/$variant" -NoProxy -SkipHttpErrorCheck
        if ($hidden.StatusCode -ne 404) { throw 'Suspended work became accessible.' }
    }
    $fresh = Request POST curation/grant @{writable=$true}
    $receipt = Request POST agent/exhibitions $plan $null @{Authorization="Bearer $($fresh.token)"}
    if (!$receipt.replayed -or $receipt.id -ne $draftId) { throw 'Lost draft receipt.' }
    $new = Request POST exhibitions $wall
    if ($new.id -le $draftId) { throw 'New exhibition ID collided with restored data.' }
    Write-Host 'PASS recovered login, private notes/tags/folder/hints/timestamps, public museum, wall order/frames, hidden draft and suspended media'
    Write-Host 'PASS byte-exact original/thumbnail/download; no old session or grant, preserved draft replay and new writes'
}
Write-Host "PASS independent recovery drill ($copyName); original demo DB and media not used"
