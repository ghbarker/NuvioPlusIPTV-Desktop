# Nuvio + IPTV for Windows

This preview is based on NuvioPlusIPTV-Mobile dev commit fd1f11e3431a3da7c402be9e112822207fd4663d. It takes the Windows Compose and libmpv integration from NuvioDesktop commit 61ffbf9fe212bd64c37b58e6b60d891076bd3d21 and uses the fork's IPTV screens and repositories.

## Build on Windows x64

Use JDK 21 x64, the Android SDK used by this project's Gradle configuration, Microsoft C++ Build Tools, and the Microsoft Edge WebView2 Runtime. Extract the Microsoft.Web.WebView2 NuGet package version 1.0.4078.44 into a local directory. Obtain libmpv-2.dll from the pinned NuvioDesktop commit's composeApp/src/desktopMain/native/windows/runtime directory through Git LFS. Its SHA-256 is 07c68bb211f23a218ded0a36eb12207dc3aeb44e5318ffca6ce9dcc7c3173906.

    .\gradlew.bat :composeApp:packageMsi -Pnuvio.windows=true -Pnuvio.webview2.dir=C:/path/to/WebView2SDK -Pnuvio.windows.libmpv.runtimeDir=C:/path/to/libmpv

Use :composeApp:createDistributable for the app image. The build writes both under composeApp/build/compose/binaries/main. Set the existing project backend variables in ignored local.properties or the process environment for a connected build. Brian's Sports cache and setup sync service require the project's release configuration.

Windows uses a separate NuvioPlusIPTV data directory under AppData. Windows protects Live TV settings and the backup comparison cache with the current Windows user's data protection key. Use the app's backup export to move the setup between devices.

## Preview coverage

The shared screens include Live TV, Guide, Sports, Calendar, and On Demand. This build has Windows file pickers for guides and backups, bundled native playback, and local recording capture. Network Folder accepts manual SMB addresses. Scheduled recordings run while the app is open.

In-app VPN, Stalker transport, Multiview, timeshift, HEVC recording conversion, commercial detection, system notifications, and automatic setup sharing require further Windows work. Account features, syncing to supported services, and real-provider behavior require the corresponding credentials and a configured test environment.
