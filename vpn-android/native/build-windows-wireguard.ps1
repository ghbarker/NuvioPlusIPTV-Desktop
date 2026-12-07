param(
    [Parameter(Mandatory = $true)]
    [string]$OutputPath,
    [string]$GoPath = 'go.exe'
)

$ErrorActionPreference = 'Stop'
$go = (Get-Command $GoPath -CommandType Application -ErrorAction Stop).Source
$env:GOOS = 'windows'
$env:GOARCH = 'amd64'
$env:CGO_ENABLED = '0'
$env:GOTOOLCHAIN = 'go1.27.3'
$destination = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputPath)
New-Item -ItemType Directory -Path (Split-Path -Parent $destination) -Force | Out-Null
Push-Location -LiteralPath $PSScriptRoot
try {
    & $go build -mod=readonly -tags nuvio_windows_vpn -trimpath -ldflags '-H windowsgui -s -w -buildid=' -o $destination .
    if ($LASTEXITCODE -ne 0) { throw 'The Windows WireGuard helper did not build.' }
} finally {
    Pop-Location
}
