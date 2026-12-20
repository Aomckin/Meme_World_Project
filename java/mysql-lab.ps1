#requires -Version 7.0
param([ValidateSet('start','stop','status')][string]$Action = 'status', [switch]$Pilot,
      [ValidatePattern('^copy-[a-z0-9][a-z0-9_-]{0,39}$')][string]$Copy)
$ErrorActionPreference = 'Stop'
$runtime = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../.runtime'))
if ($Pilot -and $Copy) { throw 'Choose a pilot or a recovery instance, not both.' }
if ($Pilot) {
    $runtime = Join-Path $runtime 'pilot'
    if ((Test-Path -LiteralPath $runtime) -and (Get-Item -LiteralPath $runtime).LinkType) { throw 'Expected an independent pilot directory.' }
}
if ($Copy) {
    $runtime = Join-Path $runtime $Copy
    if (!(Test-Path -LiteralPath $runtime -PathType Container) -or (Get-Item -LiteralPath $runtime).LinkType) { throw 'Expected a real, reserved recovery directory.' }
}
$root = Join-Path $runtime 'java-mysql'
$bin = if ($env:WORLD_MYSQL_BIN) { $env:WORLD_MYSQL_BIN } else { 'C:\Program Files\MySQL\MySQL Server 8.0\bin' }
$server = Join-Path $bin 'mysqld.exe'
$admin = Join-Path $bin 'mysqladmin.exe'
$data = Join-Path $root 'data'
$pidPath = Join-Path $root 'lab.pid'
$cfg = Join-Path $root 'control.cnf'
$props = Join-Path $root 'client.properties'
$port = if ($Pilot) { 13319 } elseif ($Copy) { 13318 } else { 13317 }
function Get-LabProcess {
    if (!(Test-Path -LiteralPath $pidPath)) { return }
    $serverId = [int](Get-Content -LiteralPath $pidPath -Raw)
    $process = Get-Process -Id $serverId -ErrorAction SilentlyContinue
    if ($process -and $process.ProcessName -eq 'mysqld' -and $process.CommandLine.Contains("--datadir=$data")) { return $process }
}
function Test-LabReady {
    if (!(Get-LabProcess)) { return $false }
    & $admin "--defaults-file=$cfg" --connect-timeout=1 status *> $null
    return ($LASTEXITCODE -eq 0)
}
if ($Action -eq 'status') {
    if (Test-LabReady) { "World Java MySQL ready on 127.0.0.1:$port" } else { 'World Java MySQL stopped or not ready' }
    exit 0
}
if ($Action -eq 'stop') {
    $process = Get-LabProcess
    if (!$process) { 'No owned instance to stop'; exit 0 }
    if (!(Test-LabReady)) { throw 'Cannot verify lab instance. No shutdown attempted.' }
    & $admin "--defaults-file=$cfg" --shutdown-timeout=15 shutdown
    if ($LASTEXITCODE -or !$process.WaitForExit(15000)) { throw 'Lab shutdown did not complete.' }
    'World Java MySQL stopped'
    exit 0
}
if (Test-LabReady) { 'World Java MySQL already running'; exit 0 }
if (Get-LabProcess) { throw 'Lab is still starting or unavailable. Check .runtime/java-mysql/mysql.err.' }
if ([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port -contains $port) {
    throw "TCP port $port is occupied. Will not connect to another instance."
}
if (!(Test-Path -LiteralPath $server)) { throw 'Point WORLD_MYSQL_BIN to the MySQL 8 bin folder.' }
if (!(Test-Path -LiteralPath $data)) {
    New-Item -ItemType Directory -Force -Path $root | Out-Null
    $appPassword = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24))
    $stopPassword = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24))
    $init = Join-Path $root 'initialize.sql'
    $schemas = if ($Pilot) { 'world_java_pilot' } else { 'world_java_demo','world_java_test' }
    $grants = foreach ($schema in $schemas) {
        "CREATE DATABASE $schema CHARACTER SET utf8mb4;"
        "GRANT SELECT,INSERT,UPDATE,DELETE,CREATE,REFERENCES ON ``$($schema.Replace('_','\_'))``.* TO 'world'@'127.0.0.1';"
    }
    @"
ALTER USER 'root'@'localhost' ACCOUNT LOCK;
CREATE USER 'world'@'127.0.0.1' IDENTIFIED BY '$appPassword';
$($grants -join "`n")
CREATE USER 'world_stop'@'127.0.0.1' IDENTIFIED BY '$stopPassword';
GRANT SHUTDOWN ON *.* TO 'world_stop'@'127.0.0.1';
"@ | Set-Content -LiteralPath $init -Encoding ascii
    try {
        & $server --no-defaults --initialize-insecure "--datadir=$data" "--init-file=$init" "--log-error=$root\mysql.err" --skip-log-bin
        if ($LASTEXITCODE) { throw 'Lab initialization failed. Inspect .runtime/java-mysql/mysql.err; no automatic reset.' }
    } finally {
        if ((Resolve-Path -LiteralPath $init).Path -eq (Join-Path $root 'initialize.sql')) { Remove-Item -LiteralPath $init }
    }
    "spring.datasource.username=world`nspring.datasource.password=$appPassword" | Set-Content -LiteralPath $props -Encoding ascii
    "[client]`nprotocol=tcp`nhost=127.0.0.1`nport=$port`nuser=world_stop`npassword=$stopPassword" | Set-Content -LiteralPath $cfg -Encoding ascii
}
if (!(Test-Path -LiteralPath $cfg) -or !(Test-Path -LiteralPath $props)) { throw 'Missing lab configuration. Will not modify an existing data directory.' }
$arguments = @('--no-defaults','--no-monitor',"`"--datadir=$data`"","`"--pid-file=$pidPath`"","`"--log-error=$root\mysql.err`"",
    '--bind-address=127.0.0.1',"--port=$port",'--mysqlx=OFF','--skip-log-bin','--skip-name-resolve','--secure-file-priv=NULL')
$proc = Start-Process -FilePath $server -ArgumentList $arguments -WorkingDirectory $root -WindowStyle Hidden -PassThru
$deadline = [datetime]::UtcNow.AddSeconds(30)
do {
    if (Test-LabReady) { "World Java MySQL ready on 127.0.0.1:$port"; exit 0 }
    if ($proc.WaitForExit(300)) { break }
} while ([datetime]::UtcNow -lt $deadline)
throw 'Lab did not become ready. Check .runtime/java-mysql/mysql.err.'
