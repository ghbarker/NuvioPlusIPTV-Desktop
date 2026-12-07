# Nuvio + IPTV for Windows

The Windows application uses Brian's NuvioPlusIPTV-Mobile dev commit fd1f11e3431a3da7c402be9e112822207fd4663d and the Compose and libmpv integration from NuvioDesktop commit 61ffbf9fe212bd64c37b58e6b60d891076bd3d21.

## Build on Windows x64

Use JDK 21 x64, the Android SDK used by Gradle, Microsoft C++ Build Tools, and the Microsoft Edge WebView2 Runtime. Extract the Microsoft.Web.WebView2 NuGet package version 1.0.4078.44. Obtain libmpv-2.dll from the pinned NuvioDesktop commit's composeApp/src/desktopMain/native/windows/runtime directory through Git LFS. Its SHA-256 is 07c68bb211f23a218ded0a36eb12207dc3aeb44e5318ffca6ce9dcc7c3173906.

Prepare the optional [Windows recording tools](windows-recording-tools.md) to include HEVC conversion and commercial detection.

    .\gradlew.bat :composeApp:packageMsi -Pnuvio.windows=true -Pnuvio.webview2.dir=C:/path/to/WebView2SDK -Pnuvio.windows.libmpv.runtimeDir=C:/path/to/libmpv -Pnuvio.windows.recordingToolsDir=C:/path/to/recording-tools

Use :composeApp:createDistributable for the app image. Both outputs are under composeApp/build/compose/binaries/main. Windows Installer version 1.1.1 upgrades the earlier 1.1.0 MSI. The application displays the version of the dev build it is based on. Set the existing project backend variables in ignored local.properties or the process environment. Brian's Sports cache and setup sync service require the project's release configuration.

## Windows behavior

- Live TV, Guide, Sports, Calendar, and On Demand use the shared IPTV screens and repositories. Playback and Sports source checking use the bundled libmpv.
- Multiview uses separately managed players. Live TV rewind shows the seekable range held in the playback cache. Adaptive buffering uses libmpv with pitch correction and leaves manually chosen speeds alone.
- Stalker uses a scoped loopback relay for protected playback, Sports checks, and recording. Downloadable Stalker movies and episodes can be saved to a selected Windows folder.
- The Windows folder selector supports writable drives and Windows-mounted network folders. Recording also accepts a manually configured SMB folder.
- Recording schedules, commercial scans, conversion, and notifications run while the app is open. Pending work can resume when the app reopens. Seek thumbnails are available for supported videos on local drives.
- Profiles & Sync can copy supported preferences across profiles and share portable settings. Live TV settings and the backup comparison cache use the current Windows user's data protection key. Use the app's backup export to move a setup between devices.

## Remaining platform work

Windows in-app VPN and Android-specific player and DRM behavior need Windows implementations. The DNS resolver setting applies to Windows playlist, guide, Xtream, and Stalker requests. Native libmpv playback uses Windows DNS. Windows uses its playback cache for rewind, while Android can hold a longer disk-backed window. Account and cloud sync verification needs the release service configuration and test accounts. Provider and network storage verification needs representative services and an SMB share.
