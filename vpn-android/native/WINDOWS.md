# Windows WireGuard helper

The Windows x64 app may package the WireGuard userspace tunnel and its notices from
a dedicated bundle directory. The helper uses the same packet stack, media
transport, private DNS and bounded verification as Android's stream-only
WireGuard modes. It opens an authenticated local HTTP proxy and an encrypted UDP
connection to the configured WireGuard peer. No system adapter or routes are
created. Only traffic sent to its proxy can use this tunnel.

## Build and verify

Use Go 1.27.3 and run this script from the repository root.

    .\vpn-android\native\prepare-windows-wireguard.ps1 -BundleDirectory C:\build\nuvio-windows-vpn

The bundle contains the executable and the licenses directory. On Windows,
run 'go test -tags nuvio_windows_vpn -count=1 ./...' in vpn-android/native.
Set NUVIO_WINDOWS_WIREGUARD_HELPER to the built executable's absolute path to
also test the artifact with a synthetic in-process WireGuard peer. The fixture
keeps media and DNS inside the private virtual network.

A desktop integration test can set NUVIO_WINDOWS_WIREGUARD_CLIENT_JSON to a JSON
array containing a headless JVM command and its arguments. The fixture then
appends the helper path, a temporary synthetic .conf file path, and the local
fixture media URL. No real VPN profile or account is required.

## Control protocol

Start the executable with stdin and stdout pipes. Send one UTF-8 JSON line.
Use the config, token, and tunnelHttps properties to start the tunnel. The token
is a random 32–64-character URL-safe secret and belongs only in the proxy's
Basic authorization password. The username is nuvio. Neither the token nor
configuration should travel in arguments, environment variables, or logs.

- With validate set to true, the helper returns valid or invalid_profile and
  exits without making network requests.
- A configured helper responds with status ready and its loopback port. This
  confirms configuration only.
- The probe command returns status ok after a tunneled HTTPS check and a verified
  WireGuard handshake. Failures return unverified and a sanitized detail. The
  command has an eight-second budget.
- The stats command returns status stats with rxBytes, txBytes, and handshakeMs.
- The stop command closes existing connections, responds with status stopped, and
  exits. Closing stdin also shuts down the child.

HTTP requests use the tunnel. With tunnelHttps enabled, CONNECT also uses the
tunnel, and a tunnel failure rejects either type. In HTTP-only mode, CONNECT uses
the direct network according to that scope. The client must guard its own
requests, including redirects, and block protected requests before verification
or after session loss. WireGuard does not grant protection to any playback
engine, auxiliary process, or protocol that the application has not routed.
