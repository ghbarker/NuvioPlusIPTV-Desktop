# Windows OpenVPN 3 packet adapter

This Windows-only library builds the pinned OpenVPN 3 client with its external TUN factory. It passes IP packets between OpenVPN and a caller-owned userspace network stack. Its only network socket is the OpenVPN transport. The adapter establishes no Windows device, service, route, DNS setting, or firewall rule.

## Build

Use the x64 Native Tools environment for MSVC and CMake 3.22 or newer. Point NUVIO_OPENVPN_DEPS at the source cache populated by the existing Android OpenVPN build or provide the same clean Git checkouts, including mbed TLS submodules.

| Cache directory prefix | Upstream | Commit |
| --- | --- | --- |
| ovpn | OpenVPN/openvpn3 | 4f3bdef73245d4ee9e8216c5d65baccc9568f6ef |
| asio | chriskohlhoff/asio | 231cb29bab30f82712fcd54faaea42424cc6e710 |
| mbedtls | Mbed-TLS/mbedtls | 068ff080b369adfac81509f9b57b2afabaf82dc5 |
| lz4 | lz4/lz4 | ebb370ca83af193212df4dcbadcc5d87bc0de2f0 |

Use one directory per dependency, named prefix followed by a hyphen and the full commit hash. The build verifies the revision and tracked changes. It applies the existing OpenVPN mbed TLS adaptations and Windows-specific overlays in the build directory.

```powershell
cmake -S vpn-android/openvpn/windows -B build/openvpn3-win -G Ninja -DCMAKE_BUILD_TYPE=Release "-DNUVIO_OPENVPN_DEPS=C:/path/to/openvpn-sources"
cmake --build build/openvpn3-win --parallel 2
```

The output is nuvio-openvpn3-win.dll. See the existing OpenVPN and dependency license notices under vpn-android/src/main/assets/vpn-licenses/openvpn.

## Integration

Validate the profile with ProfileImport first. Run one session per protocol thread. Copy callback data before returning, set up a fresh private IP stack in each configure callback, and retire the stack if the session reports down or rejects authentication. The caller must verify an authenticated generation and a tunneled HTTPS request before allowing protected traffic. Keep the existing direct-route exclusions and protection rules in the owner.

## Headless verification

The Windows x64 prototype ran against an Authenticode-verified OpenVPN 2.6.20 console executable extracted from the official MSI. The fixture used generated certificates and ran on localhost with dev null, ifconfig-noexec, route-noexec, and DCO disabled. It verified mutual-certificate TLS, negotiation of a private address and DNS, an outbound IP packet sent through the encrypted UDP data channel, and rejection of the wrong CA and server name. The dev-null fixture does not provide return packets. A separate in-process proof verified callback scheduling on the protocol thread and discarded old queued packets when the client was stopped.

The library can be built independently. The Windows app must connect its network stack and verify inbound and outbound traffic before offering OpenVPN playback protection.
