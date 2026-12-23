# Optional Android media features

The Android Mobile personal library adapts code from [Nuvio + IPTV for TV](https://github.com/homelessbrian/NuvioPlusIPTV/tree/7e76e57bbfda0ccaa62f39b1bbec2fdd45ff986b/app/src/main/java/com/nuvio/tv/mediaextras) for phone and tablet controls, profile changes and Android media services. The original TV provenance follows.

The original integrated video and music experience for TV is the work of
[Nuvio One](https://github.com/zoga2o3-ops/Nuvio-One/tree/54951ad0aca957299fea1d38f13b76e08097ff60)
by zoga2o3-ops, samde and contributors. See the [video screen history](https://github.com/zoga2o3-ops/Nuvio-One/commits/54951ad0aca957299fea1d38f13b76e08097ff60/app/src/main/java/com/nuvio/tv/youtube/YouTubeScreen.kt)
and [Music history](https://github.com/zoga2o3-ops/Nuvio-One/commits/54951ad0aca957299fea1d38f13b76e08097ff60/app/src/main/java/com/nuvio/tv/music).
Contributions from samde include Music add-on sources, stream selection, account
storage, phone setup, Last.fm, library navigation and focus handling.
Thank you for bringing both experiences to Android TV.

This work builds on [NuvioTV](https://github.com/NuvioMedia/NuvioTV) by NuvioMedia
and [Nuvio + IPTV](https://github.com/homelessbrian/NuvioPlusIPTV) by homelessbrian
and contributors. See the [Nuvio One acknowledgements](https://github.com/zoga2o3-ops/Nuvio-One/blob/54951ad0aca957299fea1d38f13b76e08097ff60/README.md#credits)
for the upstream projects behind these features.

## Source and modifications

On 2026-12-16 ghbarker adapted the following sources for Nuvio + IPTV.
The links identify the precise revision used. The original authors retain
their rights. These adaptations are distributed under the [GNU GPL v3](LICENSE).

| File originally in com/nuvio/tv/mediaextras | Original source | Changes |
| --- | --- | --- |
| LocalMusicRepository.kt | [Nuvio One](https://github.com/zoga2o3-ops/Nuvio-One/blob/54951ad0aca957299fea1d38f13b76e08097ff60/app/src/main/java/com/nuvio/tv/music/LocalMusicRepository.kt) by zoga2o3-ops | On-demand MediaStore lookup for device and USB audio |
| MusicWebDav.kt | [Nuvio One](https://github.com/zoga2o3-ops/Nuvio-One/blob/54951ad0aca957299fea1d38f13b76e08097ff60/app/src/main/java/com/nuvio/tv/music/MusicWebDav.kt) by zoga2o3-ops | Profile-specific client, bounded responses and folder checks |
| MusicNavidrome.kt | [Nuvio One](https://github.com/zoga2o3-ops/Nuvio-One/blob/54951ad0aca957299fea1d38f13b76e08097ff60/app/src/main/java/com/nuvio/tv/music/MusicNavidrome.kt) by zoga2o3-ops | Profile-specific login, album pages and credential-free queue references |
| Song.kt | [BitChord](https://github.com/kushagrasinghx/BitChord) by Kushagra Singh and contributors, via [Nuvio One Models.kt](https://github.com/zoga2o3-ops/Nuvio-One/blob/54951ad0aca957299fea1d38f13b76e08097ff60/app/src/main/java/com/music/bitchord/data/model/Models.kt) | Reduced song model for personal music |

The Mobile port also adapts the TV MusicSession, protected profile storage, library traversal and channel name cleaner. The Android video interface uses the existing Mobile trailer resolver and AndroidX Media3. The Mobile additions are credited to ghbarker and preserve the existing project licence.

## Windows media follow-up

NuTube Home's Windows feed adapter follows
[Nuvio + IPTV's Android TV row ordering](https://github.com/homelessbrian/NuvioPlusIPTV/blob/bfac5990adc71b8d797d425c50757cecca042e5a/optional-videos/kotlin/com/nuvio/tv/youtube/YouTubeViewModel.kt)
and the TV browse format used by [SmartTube's MediaServiceCore](https://github.com/yuliskov/MediaServiceCore)
by Yurii Liskov and contributors, as shipped in the pinned Nuvio One tree above.

The Windows Music add-on settings and matching workflow were adapted from
[Nuvio + IPTV's Music add-on implementation](https://github.com/homelessbrian/NuvioPlusIPTV/blob/17f0909a7e7830b0e0ff0513bda8d8c3ce16b6e4/music-tv/kotlin/com/nuvio/tv/music/MusicAddons.kt),
which credits [Nuvio One](https://github.com/zoga2o3-ops/Nuvio-One/blob/54951ad0aca957299fea1d38f13b76e08097ff60/app/src/main/java/com/nuvio/tv/music/MusicAddons.kt)
by zoga2o3-ops, samde and contributors. The Windows implementation uses its own
profile storage, network routing and native playback.

SponsorBlock and DeArrow community data are provided by their respective
projects. See [SponsorBlock](https://github.com/ajayyy/SponsorBlock) and
[DeArrow](https://github.com/ajayyy/DeArrow).

The unified Windows YouTube Music & NuTube TV-parity layer adapts the following
upstream sources under GNU GPL v3:

| File in composeApp/src/desktopMain/kotlin/com/nuvio/app/tv | Original source | Changes |
| --- | --- | --- |
| TvYouTubeAuth.kt | [SmartTube MediaServiceCore](https://github.com/yuliskov/MediaServiceCore) via [Nuvio + IPTV TV](https://github.com/homelessbrian/NuvioPlusIPTV) | Pure-JVM dynamic TV device-code sign-in, QR activation and DPAPI token vault |
| NuTubeLiveChat.kt | [Nuvio + IPTV TV](https://github.com/homelessbrian/NuvioPlusIPTV) / [Nuvio One](https://github.com/zoga2o3-ops/Nuvio-One) | Pure-JVM InnerTube live chat poller and configurable overlay |
| music/YtMusicModels.kt, music/YtMusicInnertube.kt, music/YtMusicParser.kt, music/YtMusicRepository.kt, music/MusicFilters.kt | [BitChord](https://github.com/kushagrasinghx/BitChord) by Kushagra Singh and contributors, via [Nuvio One](https://github.com/zoga2o3-ops/Nuvio-One) & [Nuvio + IPTV TV](https://github.com/homelessbrian/NuvioPlusIPTV) | Pure-JVM YouTube Music InnerTube client, parsers and repository routed through Windows playback VPN |
| music/WindowsMusicCurator.kt | [Nuvio One](https://github.com/zoga2o3-ops/Nuvio-One) & [Nuvio + IPTV TV](https://github.com/homelessbrian/NuvioPlusIPTV) | Profile-scoped desktop listening history and personal taste curator |
| music/UnifiedMusicScreen.kt, music/UnifiedMusicController.kt, music/MusicAuroraAndVinyl.kt | [Nuvio One](https://github.com/zoga2o3-ops/Nuvio-One) & [Nuvio + IPTV TV](https://github.com/homelessbrian/NuvioPlusIPTV) | Compose Desktop 6-tab unified Music UI, hero vinyl/aurora visuals, and download progress ring |

The Windows media tools build can bundle FFmpeg and ffprobe from
[Gyan's FFmpeg builds](https://github.com/GyanD/codexffmpeg/releases/tag/9.1).
The package includes the license and source notice. The corresponding
[FFmpeg source](https://ffmpeg.org/releases/ffmpeg-9.1.tar.xz) is available
from FFmpeg. The build verifies the archive and executable checksums.
