# Desktop contributions in 1.1.16

The [Windows branch](https://github.com/ghbarker/NuvioPlusIPTV-Desktop/tree/ea94c3786e34cf86e65462acb671be850222d23c) builds on [Nuvio Desktop](https://github.com/NuvioMedia/NuvioDesktop), [Brian’s Mobile fork](https://github.com/homelessbrian/NuvioPlusIPTV-Mobile) and [Brian’s TV fork](https://github.com/homelessbrian/NuvioPlusIPTV). Their existing credits, license terms and third-party notices remain in effect. See the [Windows notes](windows-preview.md) and [license](../LICENSE).

## tacodong and contributors

Thanks to **tacodong and the contributors to [NuvioPlusIPTV-Desktop](https://github.com/tacodong/NuvioPlusIPTV-Desktop/tree/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9)**. We used their GPL-3.0 desktop work at commit `a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9`. The individual source files link to their counterparts where practical. The following list includes smaller adaptations in shared files as well.

| Area | Work used or adapted |
| --- | --- |
| App lifetime | The Main integration, desktop instance lock, DesktopLaunchLinks, app reopen behavior, DesktopMenuBarMode and its tray, Mac, pending work, login and quit helpers. Notification integration and the Advanced settings row use those conventions. |
| Recorder | DesktopRecordingAlarms, DesktopRecordingSleep, DesktopRecordingMove, DesktopRecordingStorage and their connections to RecordingPlatform and LiveTvRecordingScheduler. |
| Navigation | DesktopPointerInput, desktop scrollbar helpers, secondary clicks on Guide, Live TV, Recordings, Sports and League Networks. The Back button hook is in MainAppContent. |
| Sports | Pregame overview, pane layout and preview sizing in SportsDesktopPreGame, SportsGameScreen, SportsChannelPreview and related Hub controls. |
| Accounts | DesktopAccounts, DesktopStorage, account relaunch, session and picker implementations, shared declarations, platform stubs, resources and the changes to AuthRepository, SupabaseProvider, AppGate, sign-in, settings, profiles and image loading. |
| Storage | Interrupted download handling in LiveTvFiles. The versioned resource cleanup also has an upstream source below. |
| Tests and packaging | Account, file, recording, menu bar, startup and launch-link tests. The mouse test draws on LiveTvDesktopRenderTest. Their host build and packaging work informed the manual build checks. |

## Nuvio Desktop

The [Nuvio Desktop contributors](https://github.com/NuvioMedia/NuvioDesktop/tree/5e5ed53cd98d492dc65bf5a92e371644eb7f1969) supplied the native Linux and macOS player bridges and host build approach. The bridge calls were adjusted for this branch’s playback interface. Credit to **nqcifer** and the upstream contributors for [versioned cache pruning and its tests](https://github.com/NuvioMedia/NuvioDesktop/pull/1141). The source snapshot for DesktopCache and the cache tests was `5e5ed53cd98d492dc65bf5a92e371644eb7f1969`.

## Windows integration

ghbarker integrated these changes into the existing Windows branch in December 2026. This includes Windows drive selection and storage isolation, the Windows session protection changes, recording safeguards, preservation of the existing playback routes and new lifecycle, resize and storage tests. This credit applies only to the original additions. No new license restrictions are imposed.

## Music and Downloads in the 1.1.19 preview

The Windows library, file management, profile storage, player integration and tests are original work by ghbarker (2026). The design follows [Brian's Nuvio + IPTV TV fork](https://github.com/homelessbrian/NuvioPlusIPTV/tree/f67d90a0195e63e2e3ee8e451f06817736613405) and [Nuvio One by zoga2o3-ops and contributors](https://github.com/zoga2o3-ops/Nuvio-One/tree/54951ad0aca957299fea1d38f13b76e08097ff60/app/src/main/java/com/nuvio/tv/music). References include the Music library, album grouping, quality controls and [Navidrome support](https://github.com/zoga2o3-ops/Nuvio-One/blob/54951ad0aca957299fea1d38f13b76e08097ff60/app/src/main/java/com/nuvio/tv/music/MusicNavidrome.kt) under GPL-3.0-only.

The Windows streaming, local party and manual folder export code is original work by ghbarker (2026). The behavior follows Nuvio One by zoga2o3-ops and contributors via Brian’s TV fork, including [WebDAV browsing](https://github.com/zoga2o3-ops/Nuvio-One/blob/54951ad0aca957299fea1d38f13b76e08097ff60/app/src/main/java/com/nuvio/tv/music/MusicWebDav.kt), [party hosting](https://github.com/zoga2o3-ops/Nuvio-One/blob/54951ad0aca957299fea1d38f13b76e08097ff60/app/src/main/java/com/nuvio/tv/music/MusicPartyServer.kt) and [music export](https://github.com/zoga2o3-ops/Nuvio-One/blob/54951ad0aca957299fea1d38f13b76e08097ff60/app/src/main/java/com/nuvio/tv/music/MusicDriveUploader.kt). The host generates QR codes locally with [ZXing Core 3.5.3](https://github.com/zxing/zxing/tree/zxing-3.5.3/core), copyright ZXing authors, under [Apache License 2.0](../composeApp/src/desktopMain/resources/licenses/zxing-core.txt).

The Windows NuTube history, Home row and tab controls, and the native Music Now Playing adaptations are original work by ghbarker (2026). The behavior follows Brian’s TV fork and the Nuvio One contributions credited there. Online video continues to use the official YouTube embedded player. Manual lyrics lookup uses LRCLIB, and connected Navidrome servers supply artwork through the existing Subsonic client. [TV NuTube progress](https://github.com/homelessbrian/NuvioPlusIPTV/blob/17f0909a7e7830b0e0ff0513bda8d8c3ce16b6e4/optional-videos/kotlin/com/nuvio/tv/youtube/YouTubeProgress.kt) · [TV Music Now Playing](https://github.com/homelessbrian/NuvioPlusIPTV/blob/17f0909a7e7830b0e0ff0513bda8d8c3ce16b6e4/music-tv/kotlin/com/nuvio/tv/music/MusicNowPlayingScreen.kt) · [YouTube embedded player API](https://developers.google.com/youtube/iframe_api_reference) · [LRCLIB API](https://lrclib.net/docs)
