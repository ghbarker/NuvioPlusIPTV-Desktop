# Windows playback VPN helper

The Windows x64 app can bundle the userspace playback tunnel and its notices. Both
WireGuard and the optional OpenVPN 3 client use the same private IP stack,
authenticated loopback proxy, media transport, DNS handling, and bounded
reachability probe. Neither protocol creates a system adapter or changes system
routes. The executable keeps its original nuvio-wireguard.exe name so older
WireGuard callers can launch it unchanged.

## Build and verify

Use Go 1.27.3 and run this script from the repository root.

    .\vpn-android\native\prepare-windows-wireguard.ps1 -BundleDirectory C:\build\nuvio-windows-vpn

To add OpenVPN, build the pinned [Windows OpenVPN 3 adapter](../openvpn/windows/README.md).
Supply its absolute path and the SHA-256 of that build as -OpenVpnDll and
-OpenVpnDllSha256. The script verifies the hash before and after copying the DLL
and includes the OpenVPN notices. The helper loads nuvio-openvpn3-win.dll from
its own directory. A bundle without that DLL still supports WireGuard.

On Windows, run 'go test -tags nuvio_windows_vpn -count=1 ./...' in
vpn-android/native. Set NUVIO_WINDOWS_WIREGUARD_HELPER to the helper's absolute
path to test WireGuard against a local synthetic peer. Set
NUVIO_WINDOWS_OPENVPN_HELPER and NUVIO_WINDOWS_OPENVPN_PROFILE to use the helper
with a local OpenVPN TLS fixture. NUVIO_WINDOWS_OPENVPN_MEDIA_URL optionally
checks a bidirectional HTTP fixture through the same peer. These tests require
no user's account or provider.

The WireGuard fixture also accepts a headless JVM command as a JSON argument
array in NUVIO_WINDOWS_WIREGUARD_CLIENT_JSON. It appends the executable path,
a temporary synthetic profile path, and the local fixture media URL.

## Control protocol

Start the executable with stdin and stdout pipes, then send one UTF-8 JSON line.
The token is a random 32–64-character URL-safe secret. It belongs in the proxy's
Basic authentication password with username nuvio. Profile and credential
values belong in the input pipe.

- WireGuard accepts a config, token, and tunnelHttps. The protocol value
  wireguard is optional. In validation mode the helper returns valid or
  invalid_profile. At startup ready includes the bound loopback port.
- OpenVPN requires the protocol value openvpn and a self-contained OpenVPN 3
  config that the caller has preflighted with ProfileImport. Provide
  username and password as separate optional fields. Set clientCertOptional
  and allowLegacyCbc only when the validated profile requires them.
- A validation request sets validate to true. OpenVPN returns valid with
  credentialsRequired, invalid_profile, or engine_unavailable. Validation
  makes no VPN connection.
- OpenVPN ready follows an authenticated native connection and includes the
  loopback port and connected flag. Startup can return credentials_required,
  authentication_rejected, engine_unavailable, or startup_failed. Allow at
  least 30 seconds for an OpenVPN startup response.

After ready, send a single command at a time and read its reply before the next
command. The probe command returns ok only after a tunneled HTTPS check and
the corresponding active WireGuard handshake or authenticated OpenVPN
generation. Failed probes return unverified with a sanitized detail. Ready and
connected describe the transport and do not establish successful reachability.
The probe has an eight-second budget.

Stats returns rxBytes, txBytes, and handshakeMs. OpenVPN returns connected and
uses zero for handshakeMs. Stop closes the sessions and returns stopped, and
EOF closes the helper.

HTTP requests use the active tunnel. With tunnelHttps enabled, HTTPS CONNECT
also uses the tunnel, and failure rejects both protected request types.
HTTP-only mode permits direct CONNECT intentionally. The application owns
the scope guard for every media request, including redirects. Playback engines,
network paths, and protocols outside this managed transport require their own
routing safeguards.
