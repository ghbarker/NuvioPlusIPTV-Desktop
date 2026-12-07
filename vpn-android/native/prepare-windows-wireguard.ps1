param(
    [Parameter(Mandatory = $true)]
    [string]$BundleDirectory,
    [string]$GoPath = 'go.exe'
)

$ErrorActionPreference = 'Stop'
$go = (Get-Command $GoPath -CommandType Application -ErrorAction Stop).Source
$bundle = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($BundleDirectory)
New-Item -ItemType Directory -Path $bundle -Force | Out-Null
$exe = Join-Path $bundle 'nuvio-wireguard.exe'
& "$PSScriptRoot/build-windows-wireguard.ps1" -GoPath $go -OutputPath $exe

$licenses = Join-Path $bundle 'licenses'
New-Item -ItemType Directory -Path $licenses -Force | Out-Null
$shared = Join-Path $PSScriptRoot '../src/main/assets/vpn-licenses'
Get-ChildItem -LiteralPath $shared -File -Filter '*.txt' |
    Copy-Item -Destination $licenses
Copy-Item -LiteralPath "$PSScriptRoot/internal/netstack/LICENSE" -Destination "$licenses/netstack-LICENSE.txt"
Copy-Item -LiteralPath "$PSScriptRoot/internal/netstack/README.md" -Destination "$licenses/netstack-changes.md"

$env:GOTOOLCHAIN = 'go1.27.3'
Push-Location -LiteralPath $PSScriptRoot
try {
    $wintun = & $go list -m -mod=readonly -f '{{.Dir}}' golang.zx2c4.com/wintun
    if ($LASTEXITCODE -ne 0 -or !$wintun) { throw 'Wintun dependency license unavailable.' }
    Copy-Item -LiteralPath "$wintun/LICENSE" -Destination "$licenses/Wintun-LICENSE.txt"
    $modules = & $go list -m -mod=readonly -f '{{if .Version}}{{.Path}} {{.Version}}{{end}}' all
    if ($LASTEXITCODE -ne 0) { throw 'Could not list WireGuard dependency versions.' }
} finally {
    Pop-Location
}

@(
    'Nuvio Windows WireGuard helper sources and dependency versions'
    'Nuvio implementation is in vpn-android/native in the app source repository.'
    'Go 1.27.3 https://go.dev/dl/#go1.27.3'
    'WireGuard https://git.zx2c4.com/wireguard-go/'
    'Wintun Go bindings https://git.zx2c4.com/wintun-go/'
    'gVisor https://github.com/google/gvisor'
    'B-tree https://github.com/google/btree'
    'Go x modules https://go.googlesource.com/'
    ''
    $modules
) | Set-Content -LiteralPath (Join-Path $licenses 'sources.txt') -Encoding utf8
