#requires -Version 7.0
# Plaintext codes are for the local host only. Pass only their digests to the server process.
param([Parameter(Mandatory)][ValidateRange(1,20)][int]$Count)
$codes = @(for ($i = 0; $i -lt $Count; $i++) {
    [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(16)).ToLowerInvariant()
})
$digests = foreach ($code in $codes) {
    [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes($code))).ToLowerInvariant()
}
[pscustomobject]@{ Codes = $codes; Digests = $digests -join ',' }
