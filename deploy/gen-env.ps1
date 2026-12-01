# Creates deploy/.env with random keys; never overwrites an existing file. (ASCII only: Windows PowerShell 5 reads scripts as ANSI.)
$ErrorActionPreference = 'Stop'
$target = Join-Path $PSScriptRoot '.env'
if (Test-Path $target) { throw 'deploy/.env already exists, not overwritten' }
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
function New-Bytes([int]$n) { $b = New-Object byte[] $n; $rng.GetBytes($b); return ,$b }
$lines = Get-Content (Join-Path $PSScriptRoot '.env.example') -Encoding UTF8 | ForEach-Object {
    if ($_ -match '^(LEARNINGE_INTERNAL_TOKEN|LEARNINGE_SERVER_KEY|LEARNINGE_PSEUDONYM_KEY|LEARNINGE_ADMIN_PROXY_TOKEN)=$') {
        $_ + [Convert]::ToBase64String((New-Bytes 32))
    } elseif ($_ -match '^MONGO_\w+_PASSWORD=$') {
        $_ + (-join ((New-Bytes 24) | ForEach-Object { $_.ToString('x2') }))
    } else { $_ }
}
[System.IO.File]::WriteAllLines($target, [string[]]$lines, (New-Object System.Text.UTF8Encoding $false))
Write-Output 'Created deploy/.env'
