#requires -Version 7.0
[CmdletBinding()]
param(
    [ValidateSet('http', 'https', 'both')]
    [string] $Mode = 'http',
    [ValidateRange(1, 65535)]
    [int] $UpstreamPort = 19090,
    [ValidateRange(1, 65535)]
    [int] $HttpPort = 9090,
    [ValidateRange(1, 65535)]
    [int] $HttpsPort = 9443,
    [string] $Keystore,
    [string] $Jar = (Join-Path $PSScriptRoot 'target/jali-transport.jar')
)

$ErrorActionPreference = 'Stop'
$arguments = @('-jar', (Resolve-Path -LiteralPath $Jar).Path, '--mode', $Mode,
    '--upstream-port', "$UpstreamPort", '--http-port', "$HttpPort", '--https-port', "$HttpsPort")
$secretAdded = $false
$secret = $null
try {
    if ($Mode -ne 'http') {
        if ([string]::IsNullOrWhiteSpace($Keystore)) {
            throw 'Supply the private PKCS#12 file with -Keystore.'
        }
        $arguments += @('--keystore', (Resolve-Path -LiteralPath $Keystore).Path)
        if ([string]::IsNullOrEmpty($env:JALI_TLS_STORE_PASSWORD)) {
            $secret = Read-Host 'PKCS#12 password' -AsSecureString
            $env:JALI_TLS_STORE_PASSWORD = [System.Net.NetworkCredential]::new('', $secret).Password
            $secretAdded = $true
        }
    } elseif ($Keystore) {
        throw '-Keystore applies to https and both modes.'
    }
    & java @arguments
    exit $LASTEXITCODE
} finally {
    if ($secretAdded) { Remove-Item -LiteralPath Env:JALI_TLS_STORE_PASSWORD -ErrorAction SilentlyContinue }
    if ($secret) { $secret.Dispose() }
}
