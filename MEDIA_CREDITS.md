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

The Windows Music add-on settings and matching workflow were adapted from
[Nuvio + IPTV's Music add-on implementation](https://github.com/homelessbrian/NuvioPlusIPTV/blob/17f0909a7e7830b0e0ff0513bda8d8c3ce16b6e4/music-tv/kotlin/com/nuvio/tv/music/MusicAddons.kt),
which credits [Nuvio One](https://github.com/zoga2o3-ops/Nuvio-One/blob/54951ad0aca957299fea1d38f13b76e08097ff60/app/src/main/java/com/nuvio/tv/music/MusicAddons.kt)
by zoga2o3-ops, samde and contributors. The Windows implementation uses its own
profile storage, network routing and native playback.

SponsorBlock and DeArrow community data are provided by their respective
projects. See [SponsorBlock](https://github.com/ajayyy/SponsorBlock) and
[DeArrow](https://github.com/ajayyy/DeArrow). Their optional integrations
default to off on Windows.

The Windows media tools build can bundle FFmpeg and ffprobe from
[Gyan's FFmpeg builds](https://github.com/GyanD/codexffmpeg/releases/tag/9.1).
The package includes the license and source notice. The corresponding
[FFmpeg source](https://ffmpeg.org/releases/ffmpeg-9.1.tar.xz) is available
from FFmpeg. The build verifies the archive and executable checksums.
