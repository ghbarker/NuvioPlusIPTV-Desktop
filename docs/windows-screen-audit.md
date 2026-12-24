# Windows and TV screen review

## December 24 TV match

Reference [Brian’s TV dev at e056bce7a0](https://github.com/homelessbrian/NuvioPlusIPTV/tree/e056bce7a0). Every TV change since the last match was compared with the Windows code. Guide, recordings, sync, On Demand, Calendar, Sports, Live TV, Music and NuTube fixes that apply here were brought over, each group with desktop tests that failed first.

Not brought over, because Windows does it another way or already behaves like this:

- Speed and memory work for TV boxes, remote-control focus fixes and the soft launch.
- Seek previews. Windows makes them with its own reader, for local files, while seeking.
- Player fixes in the TV’s Android player. Windows plays with mpv and has its own reconnect rules.
- NuTube retry and client switching. A retry on Windows already asks for a new link.
- Phone setup pages, saved lyrics sources and the Music queue store.

Several small changes have no test of their own, such as no reminder for a game that is off or over and closing an old network folder in the background. The Android and iOS versions of the shared code were edited but not built.

## December 22 full Windows polish verification

The Windows clock now follows the shared 24-hour preference used by the Guide and Calendar. The packaged app was launched on a separate Windows desktop with fresh app-data directories. Fullscreen and restore were exercised there without switching the user's desktop.

The desktop test suite covers navigation, Guide, Sports, Calendar, settings, playback controls, Music and NuTube through their respective automated fixtures. Optional offscreen captures exercise the actual details hero and Music Home components with locally supplied artwork. These captures use sample data and do not represent a signed-in account or a live provider session. The capture test is enabled by setting `NUVIO_VISUAL_POLISH_DIR` to a private fixture directory.

## December 22 screen polish

Reference [Brian’s TV dev](https://github.com/homelessbrian/NuvioPlusIPTV/tree/95e2911fdf6caba18b9d13660ee9442998d04624).
The Windows wide layout reuses the shared Guide, Sports, Calendar and Settings screens. The separate channel browser now places groups on the left in full width, preserves the selected group across reopening, and uses the shared PIN dialog for locked groups. In a narrow preview pane, groups use a dropdown. Channel rows and the programme preview show the shared channel logo.

Common Windows actions now have recognizable icons and settings switches have larger, consistent rows. Keyboard and mouse interactions remain available. The offscreen channel-browser test exercises group selection and All. The desktop test suite and MSI build passed.

The shared screens still have platform-specific paths. Live provider data, signed-in catalogs and visual comparison at every window size remain separate checks. The older notes below describe earlier passes and their limitations.

December 21, 2026 · Windows 1.1.19 local preview compared with
[Brian’s Android TV dev at f67d90a](https://github.com/homelessbrian/NuvioPlusIPTV/tree/f67d90a0195e63e2e3ee8e451f06817736613405).
The Windows starting point was 73d04660e. This review covers the wide TV layout, with a keyboard and mouse.
The compact desktop layout has its own navigation. Changing window size should never send a user back to their startup page.

## Sports settings and media follow-up

[Brian’s Modern Guide](https://github.com/homelessbrian/NuvioPlusIPTV/tree/17f0909a7e7830b0e0ff0513bda8d8c3ce16b6e4) is the Windows Guide reference for this pass and future parity work.

### Current parity pass

The Windows Modern Guide has the time-slot choices and two-line programme titles from [TV PR #475](https://github.com/homelessbrian/NuvioPlusIPTV/pull/475). Three through six half-hour slots fit the space available beside the channel names. Changing the scale preserves the time being browsed. Automatic keeps the existing roughly three-hour layout. The new choices use TV’s setting keys in profile copies, backups and shared setup.

Sports’ explicit **Check streams first** can run with automatic page checks switched off. It retains the requested channels through indexing and network changes, gives them priority within the existing timeout and respects the configured check count. It retries an earlier failed result once the source is eligible. Playback and recording still have priority. [TV PR #479](https://github.com/homelessbrian/NuvioPlusIPTV/pull/479) concerns competition between targeted Sports channel searches. Windows uses a bulk matcher and a separate explicit match path, with publication checks for explicit results.

| Area | Windows work in this pass | Remaining differences and validation |
| --- | --- | --- |
| NuTube browsing | Profile-local filters for watched, upcoming and live videos, hidden words and channels, and search categories across loaded results. Queue navigation uses the same restrictions. | Watched status comes from Windows playback history. Filters use the channel and status information available on each card. |
| NuTube playback | The embedded player can open with captions and a preferred subtitle language. | The embedded player chooses quality. The public API provides neither a quality setter nor scrub thumbnail access. Related-video autoplay beyond the loaded queue has no replacement in the YouTube Data API. Region-specific search would need a registered Data API project. |
| NuTube account and downloads | The existing provider pages continue to handle signed-in actions in each app profile’s web session. | Native YouTube account and playlist controls would need an authorized OAuth integration. The Data API excludes Watch later and viewing history. Offline downloads remain in the official provider experience. |
| Music player | Play next, Add to queue, track mixes, and an editable online queue. Watch on YouTube opens the same verified video at the current position, with a way back to Music. Now Playing wraps its controls when the window is narrow and updates the cover when it finishes loading. | Online tracks still use the official embedded player. The Watch action uses the current video. Online mixes use the loaded queue, while local mixes use the current library and Navidrome can request similar songs. |
| Music library and services | My music includes Discover. Navidrome and WebDAV have direct entries under Music Settings. Last.fm follows the documented browser approval flow when the Windows build has app credentials, with per-profile opt-in and local session storage. | Last.fm live authorization and provider-backed libraries need separate test accounts. Account-backed Music views remain on the provider’s pages. |
| Music transfers and settings | The optional tray setting lets active downloads and exports finish after the window closes. The Music and NuTube enable switches use the TV setup fields, with explicit opt-in for device sync and identity checks on current backups. | Direct Drive upload needs a separately registered Desktop OAuth client and an in-app transfer integration. The existing setup-backup grant is reserved for backup. Export to a mounted Drive folder already works through folder export. |

Provider references [YouTube embedded player parameters](https://developers.google.com/youtube/player_parameters), [player API](https://developers.google.com/youtube/iframe_api_reference), [Data API revision history](https://developers.google.com/youtube/data/revision_history), [YouTube OAuth](https://developers.google.com/youtube/data/guides/authentication) and [Google Desktop OAuth](https://developers.google.com/identity/protocols/oauth2/native-app).

The Windows 1.1.19 x64 preview built and packaged successfully. Verification passed 369 desktop tests and four JavaScript suites, with one Unix-only test skipped. At 1366 × 768 and 860 × 480, offscreen checks exercised Guide slot sizing and title wrapping, Guide/Channels navigation, Sports settings and return navigation, and NuTube settings, browsing and resume. The native player passed local audio and loopback Sports playback tests. A public YouTube embed opened at the requested seek position and played in an isolated headless browser. Test profile and backup data were disposable.

### Previous parity snapshot

Windows now opens the grouped Sports settings from both the Sports gear and main Settings. The page covers following and row order, playback, reminders, channel preferences and saved links, and replays and highlights. Channel order uses the existing shared preference. Removing a single channel link leaves the other choices in place. The Video Window preference governs channel selection on game pages and League Networks. Preview and fullscreen stay separate from choosing a stream for a recording or switching a player pane.

On wide Windows layouts, holding Enter or the primary mouse button on a Sports Hub game plays its best eligible feed in the video window. With Video Window off, it plays fullscreen. A regular press still follows Game Autoplay, and right-click opens game details. Holding a finished game uses an eligible archive when available. Windows gamepads currently send a single Enter click for their confirm button, so holding that button still acts as a click. The baseline short-press check also reproduced a timeout to game details with Check Streams First on and automatic channel checks off.

NuTube’s native page can return from the embedded view to the same card list. The online settings page includes columns, clock and native Shorts visibility. These display preferences are saved locally by Windows profile. Music’s Play all and Shuffle use the same selected collection when a search narrows the displayed tracks.

At this snapshot, Windows stored the media enable switches locally and opened Navidrome and WebDAV setup from My music. See the current parity pass for the updated settings paths.

### NuTube and Music follow-up

TV reference is [Brian’s dev at `17f0909a7`](https://github.com/homelessbrian/NuvioPlusIPTV/tree/17f0909a7e7830b0e0ff0513bda8d8c3ce16b6e4). The comparison covers app controls and playback behavior. Signed-in provider pages need separate end-to-end checks.

With Hide Shorts enabled, Previous and Next now skip hidden clips as well. The Windows Music queue updates the running sequence when a track is removed, including for Navidrome and WebDAV. Clear upcoming keeps the current song playing.

NuTube stores progress on this PC for each Windows app profile. Open an unfinished video to resume, use Start from beginning to replay it, or turn on **Continue Watching on Home** in NuTube settings. Autoplay uses the loaded videos in order and skips hidden Shorts and live entries. Settings also let you reorder tabs, hide tabs, and reopen the last used tab. These functions use playback information from the official embedded player.

Music’s native Now Playing screen gives the active local, Navidrome or WebDAV queue a single place for transport, repeat, shuffle, sleep timer and live speed, equalizer and skip-silence settings. Its tabs show lyrics, queue, track information and options. It can read local LRC and plain-text lyrics, and offers a manual lyrics lookup. The official online Music player has repeat controls for the loaded queue.

| Area | TV behavior still missing from the Windows app |
| --- | --- |
| NuTube browsing | Native search filters and filters for watched or upcoming videos, words, or channels. |
| NuTube playback | Related-video autoplay beyond the loaded Windows queue, and more app controls for preferred subtitles, quality, content region and thumbnail previews. |
| NuTube account and downloads | TV has native device sign-in and account switching, video and playlist actions, and management of offline videos. Windows opens provider pages in a separate web session for each app profile. Offline video access needs a supported download source. |
| Music player | TV radio, music video switching and its native player for the online catalog. The Windows embedded online player pauses when hidden. |
| Music library and services | TV has native Discover, an account-backed library, additional Music sources and Last.fm scrobbling. Windows already supports local playlists, likes, history, album downloads, Navidrome, WebDAV and Party. How these interact with each provider account needs testing. |
| Music downloads and settings | TV has an account-backed Google Drive uploader and background transfers. Windows exports to a selected folder, including a mounted cloud folder, and keeps transfers tied to the open profile. TV also puts Navidrome and WebDAV in Music Integrations and includes the feature switches in shared setup. |

Related TV source [NuTube settings](https://github.com/homelessbrian/NuvioPlusIPTV/blob/17f0909a7e7830b0e0ff0513bda8d8c3ce16b6e4/optional-videos/kotlin/com/nuvio/tv/ui/screens/settings/YouTubeSettingsContent.kt), [NuTube player](https://github.com/homelessbrian/NuvioPlusIPTV/blob/17f0909a7e7830b0e0ff0513bda8d8c3ce16b6e4/optional-videos/kotlin/com/nuvio/tv/youtube/VideoPlayer.kt), [Music Now Playing](https://github.com/homelessbrian/NuvioPlusIPTV/blob/17f0909a7e7830b0e0ff0513bda8d8c3ce16b6e4/music-tv/kotlin/com/nuvio/tv/music/MusicNowPlayingScreen.kt), and [Music Integrations](https://github.com/homelessbrian/NuvioPlusIPTV/blob/17f0909a7e7830b0e0ff0513bda8d8c3ce16b6e4/music-tv/kotlin/com/nuvio/tv/music/MusicIntegrationsScreen.kt).

## December 22 parity pass

Compared the Windows 1.1.19 source at `57e10c6f2` with
[TV dev at `17f0909a7`](https://github.com/homelessbrian/NuvioPlusIPTV/tree/17f0909a7e7830b0e0ff0513bda8d8c3ce16b6e4).
The Windows Guide uses the opening-tab preference from TV and the channel badge key from
[TV PR #474](https://github.com/homelessbrian/NuvioPlusIPTV/pull/474).

| Screen | Updated behavior | Further parity checks |
| --- | --- | --- |
| Guide and Channels | Separate tabs use one station selection path and retain the selected group. Switching to Channels reads current listings and preserves the selected Guide day. The last tab stays local to the profile. The badge switch is shared. | Check Modern Guide alternate provider streams and live preview continuity with a test provider. |
| Sports | My Sports separates live and today's games from upcoming dates. Featured cards respect autoplay. Opening details cancels an earlier autoplay check. Search focuses the text input on supported tabs. | Match the full TV Sports settings panel and check score refresh and stream probing against test feeds. |
| Calendar | The gear offers filters and a choice between a details page and Live TV options when there is a matching airing. | Verify recurring reminders and live provider playback independently. |
| Recordings | New recording opens a channel picker and the existing scheduling dialog. The picker respects hidden and locked channels. | Verify unattended capture and storage destinations with an isolated Windows scheduled task. |

The screen checklist and counts below describe the earlier snapshot. They are useful for tracking
settings and platform-specific differences that remain.

## Screen checklist

The middle column describes the implementation inspected in source. The last column lists acceptance checks and differences. The test record below distinguishes exercised flows from source review.

| Screen | Windows behavior and changes | Checks or remaining differences |
|---|---|---|
| Startup and profile choice | Apply the saved opening destination once after profile and root navigation are ready. Ignore a hidden or unavailable destination and fall back to Home. | Exercise cold sign-in, saved sessions, direct links and profile changes on Windows. |
| Side menu | Read the TV menu order, page visibility, divider and fit preferences. Keep the Settings gear accessible. A short window scrolls instead of compressing targets below 32 logical pixels. | Hover expands temporarily. F6 opens and closes. Alt + 1 through 9 follow visible pages. Quick channels, Multi-view, playback and profile actions are outside the numbered pages. |
| Home | TvHomeHero follows the current selection and cancels stale trailer work. The menu can now hide Home when a different startup destination is enabled. | Verify matching catalog order, layout variants, inline playback and trailer timing against a populated TV profile. |
| Search and Discover | Choose Discover in Search, as a separate menu page, or off. Separate browsing from text entry, retaining the existing search. | Windows shares a catalog implementation between both destinations. Validate mixed addon and server content. |
| Library, collections and details | TvLibrary has source tabs and a search header. Detail layouts and poster rows use the wide-window preferences. | Check watched states, poster expansion, different metadata sources, long names and return focus with real libraries. |
| Calendar | Windows has a TV browse header, month grid and event layout. | Check month navigation and event artwork at both test sizes. Verify day changes, external events and reminders separately. |
| TV Guide | Group column, time ruler and visible listing rows. Last group, Favorites and first group use the TV opening preference. Four Guide sizes now control text and row height. | Verify legacy group settings, resizing, cursor movement, scrolling and drag without tuning. TV's distinct Modern and Classic interfaces still have differences on Windows. |
| Channels and overlay | Quick channels and live controls have Windows-specific presentation. | Simple Live TV, opening on the channels tab and detailed overlay settings lack direct equivalents in the shared Windows model. |
| Sports and game pages | Windows uses TvSportsGame, native game rows, previews and league navigation. | Check game to league and return. The Sports settings model lacks TV's logo provider selection. Live scores and provider ranking require separate checks. |
| On Demand | Browse categories, grids, series, and hide or restore categories. | Check scrolling and selection, including long titles and hidden categories. Provider authorization and streams need separate checks. |
| Multi-view | Windows has a dedicated live grid and stream selection. | Check full-screen return, active pane and audio routing with live channels. No assumption that Windows and Android decoders behave identically. |
| Recordings | TvRecordedPane includes series grouping and episode navigation. Windows uses a scheduled task for closed-app recording. | Check arrow movement in folders. Closed-app capture needs a signed-in Windows session. Do not schedule a real task as part of the screen review. |
| Downloads | Dedicated page and Settings category. Windows paths and transfer destinations are device-specific. | Check a disposable queue and file destinations. Drive, SMB and protected content need independent credentials and capability checks. |
| Music | Online first. Liked and Playlists are direct catalog tabs. My music opens the separate local library with its own saved songs, lists and queue. | Check Ctrl + F and Escape. Online lists depend on the provider session. The local library is distinct from the online account. |
| NuTube | Added Playlists, Watch later and Liked next to the existing catalog tabs. Ctrl + F opens search on the native browsing surface. | Windows retains the original site when a native grid cannot be shown. Account access, site keyboard focus and online playback require separate checks. |
| Video and audio players | TvPlaybackControls, WindowsLiveControls and the native audio queue have different control paths. | Verify keyboard seeking, stream changes, audio, subtitles and focus return separately for each path. WebView2 support and a suitable license are required for protected content. |

## Settings

The category reference is TV's SettingsCatalog. Windows keeps full-width settings with tabs across the top and an always-available sidebar gear.
TV hides some categories based on profile, build, installed features and mode. A tab name alone does not establish that every control is equivalent.

| TV area | Windows location and review |
|---|---|
| Settings search | Index the Windows panels as well as standard and Live TV rows. Desktop-only results are restricted to the wide layout. |
| Account, Profiles & Sync, Watch Party | Existing account and sharing panels. Profile switching and party controls depend on the host. Check profile restrictions and sharing consent using disposable accounts. |
| Appearance, Layout | Existing theme and layout controls. TV-specific poster, sidebar and animation preferences need comparison. |
| Menu & features | Open on, order, reset, page visibility, Discover placement, divider, fit, preview and Windows layout. Arrow buttons and Alt + Up or Down reorder. |
| Content Discovery | Existing catalog settings plus the Discover placement choice in Menu & features. |
| Playback | Check actual support per engine. Android renderer, HDR, subtitle styling, passthrough and buffer options cannot be assumed to transfer to mpv or WebView2. |
| Remote buttons | Keyboard & mouse lists PC shortcuts. A full remapping editor is outstanding. |
| Live TV, TV Guides, Sports, Calendar, On Demand, Recordings, Backup | Existing grouped settings, with dedicated Guide, Recordings and Backup tabs. Guide size and opening group are searchable choices. |
| Downloads, Music, NuTube | Separate tabs. The Music and NuTube switches change the same profile choices as the menu editor. Media services stay opt-in. |
| VPN | A dedicated tab opens Windows VPN profiles. Existing routing, tunnel verification and failure behavior are unchanged. |
| Integrations, Tracking | Separate integration and Trakt screens. Confirm each service and matching account scope before claiming full tracking parity. |
| Advanced, About | Desktop update and diagnostic behavior is platform-specific. Debug-only and hidden TV categories are excluded from release-facing parity. |

## How to interpret the settings inventory

There are 575 TV and 455 Windows declarations in the two SharingCatalog files at these revisions. They describe settings exposed to sharing, not all controls in the app.
For each TV declaration, compare owner, key and nested path. If there is no unique match, try key and path, a normalized leaf name, then a normalized caption.
The result is 202 exact identifiers, 109 matching keys and paths, 14 leaf-name candidates, 68 caption candidates and 182 entries needing individual mapping.
An exact identifier still requires behavior checks. A missing identifier can indicate a local-only setting, a different name, a different platform or a missing feature. No synchronization is needed to compare the code.

The Windows LiveTvSettings constructor has 166 names in common with TV's 177. The 11 TV-only names are keepLiveOnHome, modernCardGradient, modernFlags, modernFullBar, modernInterface, modernMotion, modernSize, openLiveTvTab, overlayShowDetails, searchEverythingCatalog and simpleLiveTv. The SportsSettings constructors share 34 of TV's 35 named fields. These are source counts only.

## Test record

- The full Windows x64 MSI built successfully. The desktop JUnit run against the packaged classes passed 229 tests. One Unix socket cancellation test was skipped on Windows. Loading 653 shell, settings, download and music classes also succeeded.
- Offscreen Compose guest sessions used disposable settings, a synthetic 280-channel lineup, sample listings and blocked external HTTP requests. The settings screen's online request failed as expected with this network setup. No real account was connected or synced.
- At 1366 × 768 and 860 × 480, exercised the menu, F6, numbered shortcuts after reordering, Ctrl + comma, Guide scroll and drag without tuning, text sizes, Guide search, day paging, returning to now, Music and NuTube search and Escape. Text-entry mode declined the paging and Home shortcuts.
- In the larger window, selected Large and Favorites in TV Guides and verified the saved choices. Checked the sidebar fit switch by clicking its label twice. The preference-store regression test reopened saved data, copied menu settings and isolated subsequent profile edits.
- At both widths, checked the Calendar views, On Demand categories, hiding and restoring, series navigation, recording episode selection without unintentional playback, the Downloads menu link, and Sports game and league Back actions. Home, Search, Discover, Library and the additional settings screens were checked on the first build during this pass. The Guide text and keyboard refinements were then rebuilt and tested.
- Local media checks covered album downloads, playback and seeking in the native player, auto-advance between test Navidrome and WebDAV sources, a two-guest party, and movie downloads including duplicates and a missing drive.
- Compared the final MSI with the built distribution. All 393 common files matched by SHA-256. The MSI contains the expected application marker in place of the build-only manifest. Public client configuration was present.
- No in-place installation, live provider sign-in, production synchronization, third-party online playback, VPN tunnel, hardware DRM or closed-app recording test was performed in this pass. No Windows performance measurements or pixel-equivalence claims are implied.

## Attribution

The Windows adaptations follow Brian's Nuvio + IPTV menu identifiers, opening choices and Classic Guide scale ratios. The Music and NuTube layouts draw on Nuvio One and Brian's ports. The Windows fork retains its NuvioDesktop base. Existing source notices remain in place.
