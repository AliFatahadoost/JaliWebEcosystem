#requires -Version 7.0
[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [ValidateSet('codex', 'claude', 'qwen')]
    [string] $Client,

    [ValidateRange(1, 65535)]
    [int] $PanelPort = 9090,

    [switch] $Https,

    [ValidatePattern('^(?-i:JALI_MCP_[A-Z0-9_]{1,55})$')]
    [string] $SessionTokenEnv = 'JALI_MCP_SESSION',

    [string[]] $ClientArguments = @()
)

$ErrorActionPreference = 'Stop'
$target = [EnvironmentVariableTarget]::Process
if ($null -ne [Environment]::GetEnvironmentVariable($SessionTokenEnv, $target)) {
    throw 'The selected session variable already exists. Launch from a clean shell.'
}

$clientCommand = Get-Command $Client -CommandType Application, ExternalScript -ErrorAction Stop | Select-Object -First 1
if ($Https -and !$PSBoundParameters.ContainsKey('PanelPort')) { $PanelPort = 9443 }
$scheme = if ($Https) { 'https' } else { 'http' }
$cookieName = if ($Https) { '__Host-jali_tls_session' } else { 'jali_session' }
$panel = [Uri]("${scheme}://127.0.0.1:$PanelPort/")
$requests = @{
    WebSession = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
    Headers = @{ Origin = $panel.GetLeftPart([UriPartial]::Authority) }
    Method = 'Post'
    ContentType = 'application/json'
    MaximumRedirection = 0
    TimeoutSec = 15
    NoProxy = $true
}

$sessionToken = $null
$clientExitCode = 0
$environmentSet = $false
try {
    $credential = Get-Credential -Message 'Enter the credentials for your dedicated Jali developer account.'
    if ($null -eq $credential) {
        throw 'Developer sign-in was canceled.'
    }
    $developerName = $credential.UserName.Trim()
    try {
        $loginBody = @{
            username = $developerName
            password = $credential.GetNetworkCredential().Password
        } | ConvertTo-Json -Compress

        $login = Invoke-RestMethod @requests -Uri ([Uri]::new($panel, 'api/auth/login')) -Body $loginBody
    } catch {
        throw 'Jali developer sign-in failed. Check the local panel, account and password.'
    } finally {
        $loginBody = $null
        $credential.Password.Dispose()
        $credential = $null
    }

    $cookies = @($requests.WebSession.Cookies.GetCookies($panel) | Where-Object Name -CEQ $cookieName)
    if ($cookies.Count -ne 1 -or $cookies[0].Value -cnotmatch '^[A-Za-z0-9_-]{32,128}$') {
        throw 'Jali did not return the expected session cookie.'
    }
    $sessionToken = $cookies[0].Value
    if ($login.success -isnot [bool] -or !$login.success -or $login.user.administrator -isnot [bool] -or
            $login.user.administrator -or $login.user.mustChangePassword -isnot [bool] -or
            $login.user.mustChangePassword -or
            ![string]::Equals($login.user.username, $developerName, [StringComparison]::OrdinalIgnoreCase)) {
        throw 'Use an active Jali developer account that has completed any required password change.'
    }

    [Environment]::SetEnvironmentVariable($SessionTokenEnv, $sessionToken, $target)
    $environmentSet = $true
    $LASTEXITCODE = 0
    & $clientCommand.Source @ClientArguments
    $clientExitCode = $LASTEXITCODE
} finally {
    if ($environmentSet) {
        Remove-Item -LiteralPath "Env:$SessionTokenEnv" -ErrorAction SilentlyContinue
    }
    if ($null -ne $sessionToken) {
        try {
            $null = Invoke-RestMethod @requests -Uri ([Uri]::new($panel, 'api/auth/logout')) -Body '{}'
        } catch {
            Write-Warning 'Jali could not confirm sign-out of the session created for this launch.'
        }
    }
    $sessionToken = $null
}

exit $clientExitCode
