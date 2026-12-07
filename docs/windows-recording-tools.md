# Windows recording tools

The Windows recording worker uses FFmpeg and FFprobe for HEVC conversion and Comskip for commercial markers. The application runs each tool from its own installed resources. It uses the same queue, recording metadata, recovery journal, and skip rules as Mobile.

## Prepare the installer assets

1. Download [FFmpeg 9.1 Essentials for Windows x64](https://github.com/GyanD/codexffmpeg/releases/download/9.1/ffmpeg-9.1-essentials_build.7z). Verify SHA-256 `835b9a733445ba7a56a37a26cf7bde84e2f3ce7da2a8ec984276bb2abb1b922c`.
2. Download [Comskip 0.82.012](https://www.kaashoek.com/files/comskip82_012.zip) from the author. Verify SHA-256 `d7753126329c49b64d677c34f85d78c6545ea935b0d738224a675f40f82d36ed`.
3. Extract `ffmpeg.exe`, `ffprobe.exe`, and `comskip.exe` into a build-only folder. Copy the FFmpeg archive's GPL notice as `LICENSE-FFmpeg.txt` and the [Comskip project license](https://raw.githubusercontent.com/erikkaashoek/Comskip/0b0785b320dc15a3cf497a7ed6731a930debee94/LICENSE) as `LICENSE-Comskip.txt`. Add `SOURCES.txt` with the publisher and source links below.
4. Add `-Pnuvio.windows.recordingToolsDir=C:/path/to/recording-tools` to the normal Windows Gradle command. The task checks the three executable hashes and bundles the notices. A developer build without that directory leaves HEVC conversion and automatic commercial detection disabled. Saved markers remain readable.

## Source and distribution notices

- FFmpeg 9.1 is distributed by [Gyan](https://www.gyan.dev/ffmpeg/builds/) under GPL version 3 or later. The [FFmpeg sources](https://ffmpeg.org/releases/ffmpeg-9.1.tar.xz) are available from the project. See the upstream build publisher for configuration and third-party sources.
- The Comskip Windows executable is distributed by the [Comskip author](https://www.comskip.org/). [Comskip project sources](https://github.com/erikkaashoek/Comskip) are available under GPL version 2 or later.

HEVC conversion runs while the app is active and media activity is idle. It leaves the original file in place if conversion fails, the output is not smaller, or the tracks and timeline cannot be preserved. HDR and interlaced recordings stay in their original format. Commercial detection verifies that Comskip read the full recording before publishing any skip markers.
