# OpenVPN 2 on Windows

Use the source archive in vpn-tools/licenses/openvpn2 with build.cmd in an x64
Visual Studio developer prompt. The archive already contains the changes.
For a fresh source tree use OpenVPN 2.7.9 (7b60c2aa34992639691e3a2d651fe27301e2e9d5)
in source/, apply windows-pipes.patch there, and supply include/tap-windows.h
(SHA256 0b9ea5e4b4dc2c2764fde3383440af9a11a1ead3f2a4bbec674be40da384d10e).
Place mbedTLS 068ff080b369adfac81509f9b57b2afabaf82dc5 with its submodules in mbedtls/.
The modified engine is a standalone program. Keep the upstream licensing files
and complete matching source archive in the bundle when replacing the executable.

Changes by ghbarker, December 2026. The Windows client uses inherited pipes
for IPv4 packets, internal DNS and profile input. It requires a null interface,
manual IP settings and disabled route execution. Only the validated fragment
profile path selects it. No downgrade on authentication or connection failure.
