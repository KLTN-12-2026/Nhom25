param(
    [Parameter(Mandatory = $true)][string]$PublicIp,
    [Parameter(Mandatory = $true)][string]$RelayIp,
    [Parameter(Mandatory = $true)][string]$Realm
)
$ErrorActionPreference = 'Stop'
foreach ($value in @($PublicIp, $RelayIp)) {
    $parsed = $null
    if (-not [System.Net.IPAddress]::TryParse($value, [ref]$parsed) -or
        $parsed.AddressFamily -ne [System.Net.Sockets.AddressFamily]::InterNetwork -or $parsed.ToString() -ne $value) {
        throw 'PublicIp and RelayIp must be valid IPv4 addresses of the TURN host.'
    }
}
$publicBytes = ([System.Net.IPAddress]::Parse($PublicIp)).GetAddressBytes()
if ($publicBytes[0] -in @(0, 10, 127) -or $publicBytes[0] -ge 224 -or
    ($publicBytes[0] -eq 172 -and $publicBytes[1] -ge 16 -and $publicBytes[1] -le 31) -or
    ($publicBytes[0] -eq 192 -and $publicBytes[1] -eq 168) -or
    ($publicBytes[0] -eq 169 -and $publicBytes[1] -eq 254) -or
    ($publicBytes[0] -eq 100 -and $publicBytes[1] -ge 64 -and $publicBytes[1] -le 127)) {
    throw 'PublicIp is private, loopback, link-local or CGNAT. Dev Tunnels does not replace a reachable public IP.'
}
if ($Realm -notmatch '^[a-zA-Z0-9][a-zA-Z0-9.-]*$') { throw 'Realm must be a hostname or IPv4 address.' }
$runtimePath = Join-Path $PSScriptRoot 'runtime'
$configPath = Join-Path $runtimePath 'turnserver.conf'
$backendPath = Join-Path $runtimePath 'backend.env'
if ((Test-Path -LiteralPath $configPath) -or (Test-Path -LiteralPath $backendPath)) {
    throw 'Runtime files already exist. Refusing to overwrite or rotate the active secret.'
}
$secretBytes = New-Object byte[] 48
$generator = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try { $generator.GetBytes($secretBytes) } finally { $generator.Dispose() }
$sharedSecret = [Convert]::ToBase64String($secretBytes)
$config = @"
listening-port=3478
listening-ip=0.0.0.0
relay-ip=$RelayIp
external-ip=$PublicIp/$RelayIp
fingerprint
use-auth-secret
static-auth-secret=$sharedSecret
realm=$Realm
server-name=$Realm
min-port=49160
max-port=49260
user-quota=12
total-quota=120
# CLI remains disabled by default.
no-tls
no-dtls
no-multicast-peers
# Loopback peers remain denied by default; do not enable allow-loopback-peers.
denied-peer-ip=0.0.0.0-0.255.255.255
denied-peer-ip=10.0.0.0-10.255.255.255
denied-peer-ip=127.0.0.0-127.255.255.255
denied-peer-ip=169.254.0.0-169.254.255.255
denied-peer-ip=172.16.0.0-172.31.255.255
denied-peer-ip=192.168.0.0-192.168.255.255
denied-peer-ip=224.0.0.0-255.255.255.255
log-file=stdout
simple-log
"@
$backend = @"
TURN_URLS=turn:${Realm}:3478?transport=udp,turn:${Realm}:3478?transport=tcp
TURN_SHARED_SECRET=$sharedSecret
"@
New-Item -ItemType Directory -Path $runtimePath -Force | Out-Null
$encoding = New-Object System.Text.UTF8Encoding($false)
[System.IO.File]::WriteAllText($configPath, $config, $encoding)
[System.IO.File]::WriteAllText($backendPath, $backend, $encoding)
Write-Output 'Generated runtime/turnserver.conf and runtime/backend.env. These contain secrets; do not commit or share them.'
Write-Output 'No server was started and no firewall or environment setting was changed.'
