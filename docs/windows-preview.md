# Nuvio + IPTV for Windows

## Windows 1.1.19

- **Menu & features** sets the opening page, menu order, visibility, divider, automatic fit and where to find Discover. Move pages with the arrows or Alt + Up or Down. Press F6 to open or leave the menu, Alt + 1 through 9 for visible pages, or Ctrl + comma for Settings.
- **TV Guides** offers Compact, Standard, Large and Extra large. Open on the last group, Favorites or the first available group. Ctrl + F searches channels and programmes. Ctrl + Page Up or Page Down changes the Guide day. Ctrl + Home returns to now.
- **Music** and **NuTube** have their own Settings tabs and direct links to liked items and playlists. NuTube also has Watch later. Ctrl + F opens search in the native catalogs. Provider libraries require an appropriate site session.
- **Settings search** includes the Windows tabs, including VPN and Keyboard & mouse. See the [screen review and remaining differences](windows-screen-audit.md).

- **Sports startup** still finds Guide events and quick channels. After a Guide update and a complete search, reopening Windows can reuse the ordered matches for up to four hours on the same local day. A changed Guide, profile, channel list, ranking or schedule makes the app search again. Explicit searches and portal replay checks stay live. The local search snapshot is disposable and excluded from setup sync.
- **Sports scrolling** waits for vertical movement to settle before starting new team and league logo requests. Existing logos stay visible. Windows keeps mouse wheel, drag and arrow navigation.
- **Score pop-ups for other games** controls scoring alerts during Live TV. The game being watched stays quiet, including at full time. Other games can still send final scores. Hide scores still takes precedence.
- **Saved channel labels** now show Channel name, Your pick and League network after a restart.

These Windows adaptations draw on [Brian’s startup search change](https://github.com/homelessbrian/NuvioPlusIPTV/commit/f67d90a0195e63e2e3ee8e451f06817736613405), [watched-game alerts](https://github.com/homelessbrian/NuvioPlusIPTV/pull/466) and [Sports scrolling](https://github.com/homelessbrian/NuvioPlusIPTV/pull/468).

- **NuTube and Music** have Windows tabs, search, cards and playback controls. Select a video or song to play it in the app. Use Previous and Next to move between playable cards in the loaded list. Back restores your selection. Choose **Watch on YouTube** or **Open YouTube Music** for titles that need the original page. Use the globe on the grid for account and consent screens.
- **Local tracks** uses the native audio player. Drag the time slider to seek or use the previous and next controls to move through your queue.
- **Protected playback** checks the requested PlayReady or Widevine system in WebView2 at runtime. The player sends license requests only to the configured license service, including when a PlayReady message suggests another destination. Audio and subtitle selectors appear when the stream offers them. A system can be present even if a provider denies a license or requires unsupported hardware.
- **Scheduled recording with Nuvio closed** uses Windows Task Scheduler for the next saved recording. Leave Windows signed in. Locking the PC is fine. Windows can start the recorder quietly before the programme without opening Home or syncing your settings. Open Nuvio during a capture to manage it normally.
- **Closing during a recording** leaves active work in the tray. Choosing Quit and confirming stops an active recording. If Windows cannot schedule a start or the recording is due soon, keep Nuvio in the tray when prompted. Live reminders and score alerts still need the app running.
- In the TV layout, open the gear at the bottom of the sidebar. Settings fills the page. Use the tabs across the top for **Menu & features**, **Live TV**, **TV Guides** and other categories.
- Open **TV Guide** from the sidebar. Choose a group on the left or select **All channels** at the top when that group is enabled. The programme panel follows the highlighted listing.
- Roll the wheel over channel names or listings to scroll the channels. Roll over the group list to move just those groups. To browse earlier or later times, use Shift + wheel, scroll over the clock ruler, drag horizontally or use the arrows beside the day. Dragging vertically scrolls without playing a channel.
- The sidebar stays available in Calendar, On Demand, Recordings, Downloads and Sports details. Opening another sidebar section replaces the previous section. Back still returns through detail pages inside a section.
- In Calendar, choose Agenda, Week or Month. Scroll across a date in Agenda, or pick a day in Week or Month to see its cards. A narrower window puts the filters in a dropdown.
- In Recordings, select a series on the left to browse episodes. Press Enter on an episode to watch it, or Left to return to the series. Right-click a series or recording for more options.
- In On Demand, point at a poster or highlight it with the keyboard to see its details. Switching between Movies and Series, hiding a category or changing profiles clears the previous selection.

## Windows 1.1.18

- Move the pointer over the TV sidebar to read the labels. Move away to collapse it. Click the menu button to keep it open while you browse.
- While watching a live channel, choose **Channels** or **Guide** to tune another station. The video stays visible beside the panel. **Streams** shows available alternatives for the station or game. **Game** opens stats for a matched event. **Multiview** opens the pane picker.
- Press **Q** during live playback to open alternate streams, or Channels when there are no alternatives. For a movie or episode with sources, **Q** opens Sources.
- In Calendar, team and league badges fit inside the day tiles. Wide windows show the month and the selected day's events side by side.
- **Music** and **NuTube** open inside Nuvio. Choose **Local tracks** in Music for your own files. **Back** returns to the previous screen. **Previous page** moves through the website's history.

## Windows 1.1.17

The 1.1.16 installer omitted the public Nuvio client configuration. Both password sign-in and creating a link could fail before reaching Nuvio. Finish any recordings and file transfers, quit the app and install 1.1.17 in place. There is no need to reset your password or clear your settings.

## Windows 1.1.16

- **Recordings and reminders** can continue in the tray after closing the window. Reopen from the tray or launch the app again. When there is no more work, an ordinary launch exits after a 30-second grace period. Choosing Quit during recording asks for confirmation. If the tray is unavailable, closing the window follows the quit path.
- **Settings → Advanced → Open in the background at login** is optional and off by default. The app stays in the tray when launched at login on a supported desktop. Recording requests prevent idle sleep during capture. The recording task requests a wake from sleep where Windows and hardware permit wake timers. For reliable recording leave the PC awake, signed in and connected to the network and destination drive. A powered-off PC cannot record. Only the selected account runs its scheduled work.
- **Guide and Sports** support secondary click and desktop scrolling. The browser Back button on a mouse navigates back. Sports fits the preview and controls to the available height and keeps a single preview across layout changes.
- **Recording storage** can use a chosen writable folder. The app creates its own recording subfolder. A missing drive prevents capture there. Reconnect the drive or select a different folder. Local moves verify the copy before removing the source. Keep both drives connected until the transfer finishes.
- **Switch account** restarts the app with separate settings, sessions and caches. Finish any recordings and file transfers first. Signing out removes the selected account’s app data. Files recorded in the internal folder are detached under `%APPDATA%/NuvioPlusIPTV/saved-recordings` and are not imported into the next account. External folders stay on disk.
- **Build checks** run manually from Verify desktop builds. The workflow has read access and checks Windows, Linux and macOS packaging on their respective hosts. Packaging can still run when an independent test fails. Failed tests remain visible and fail the check. The non-Windows targets require system mpv and are experimental. The workflow does not publish or sync branches. Existing profile sync choices are unchanged.

Thanks to [tacodong and contributors](desktop-credits.md) and the Nuvio Desktop team for the original implementations.

## Windows 1.1.15

This build tracks [TV dev at 0c56d98c6](https://github.com/homelessbrian/NuvioPlusIPTV/tree/0c56d98c6138a1cb17968c5d6ba893788db2a095). It also includes Brian’s shared [Continue Watching](https://github.com/homelessbrian/NuvioPlusIPTV-Mobile/commit/c0c4340e4) and [saved Guide logo](https://github.com/homelessbrian/NuvioPlusIPTV-Mobile/commit/ee6361139) changes. The newest card wins when the same title appears through both an add-on and On Demand.

- **Guide** keeps the last completed coverage result for the current view during a refresh. In the wide TV layout, Now aligns the first visible channel’s show with the time ruler and keeps the clock visible. Search checks replay eligibility before applying the results limit. An empty response from a portal leaves saved history in place.
- **Sports** checks each kickoff at its own time, distinguishes NBC Sports California from NBC Sports Bay Area, and refreshes League Networks when a provider replaces a stream. A verified working source takes priority over an unchecked one for the Best badge. Custom Channel Order still applies. The channel in the preview is marked Playing.
- **Multi-view** can open the second pane picker over an eligible live channel without retuning the original player. Back keeps the pane with sound. Returning to a different pane uses the grid’s single-pane controls. The original player is released when its channel is removed. Recordings, replay, and streams outside the ordinary Live TV list use the existing launch path.
- **NuTube** adds shortcuts for subscriptions, channels, Shorts, Gaming and history. On a regular watch page, Left goes back 10 seconds and Right goes forward 30 seconds. The site supplies results, filters, playlists and Shorts. **Music** exposes the local playback settings in both menus. Changing songs invalidates an older pending selection.

### Android TV review coverage on December 20, 2026

| TV pull request | Windows behavior |
| --- | --- |
| [453](https://github.com/homelessbrian/NuvioPlusIPTV/pull/453) | The existing sticky preview gains a selected channel badge. Resizing fits the previous frame while the next one renders. |
| [454](https://github.com/homelessbrian/NuvioPlusIPTV/pull/454) and [460](https://github.com/homelessbrian/NuvioPlusIPTV/pull/460) | Live time alignment and refresh continuity. Group changes on Windows already require explicit selection. |
| [455](https://github.com/homelessbrian/NuvioPlusIPTV/pull/455) | Android Media3 test repair. Windows uses libmpv. |
| [456](https://github.com/homelessbrian/NuvioPlusIPTV/pull/456) | In-player Multi-view and audible pane ownership. |
| [457](https://github.com/homelessbrian/NuvioPlusIPTV/pull/457) | Previous and Next use the current WebView2 page. Availability depends on the site exposing those controls. |
| [458](https://github.com/homelessbrian/NuvioPlusIPTV/pull/458) and [459](https://github.com/homelessbrian/NuvioPlusIPTV/pull/459) | Windows plays local audio directly. Online Music can advance through the loaded cards with autoplay. Switching between audio and video versions still depends on the provider. |

The Windows grids read a bounded set of public display links from the active WebView2 page. Provider changes or a page that needs interaction can return you to the original site. Playback, authentication, consent and online queues remain in WebView2. The Android extractor, offline downloads from these services and a separate local video history shelf are outside this path. WebView2 uses the Windows connection and its own profile directory. The Windows shortcuts do not change the VPN coverage described below.

## Windows 1.1.14 preview

The Windows app combines the shared IPTV and catalog code from [Nuvio + IPTV Mobile](https://github.com/homelessbrian/NuvioPlusIPTV-Mobile/tree/6173a63d1) with the Windows player and layout. This preview was compared against [Android TV](https://github.com/homelessbrian/NuvioPlusIPTV/tree/65a43fe27). It includes selected upstream [NuvioDesktop](https://github.com/NuvioMedia/NuvioDesktop/tree/5e5ed53cd98d492dc65bf5a92e371644eb7f1969) changes for navigation, artwork, downloads and the Windows playback engine.

### What to try

- In **Menu & features**, enable **TV layout in wide windows**. Maximize the window, open the Guide and use the arrows beside the day counter. Each step moves the guide forward or back by 24 hours. The clock returns to the current time. The number of available pages follows the future guide setting.
- Browse backwards into a gap on a catch-up channel. Windows can request missing past shows from an Xtream playlist with its built-in guide enabled. It only requests visible stations after scrolling pauses. Responses are held in memory for this Guide session. Provider availability and catch-up rights still determine what can play.
- Choose **Use only in Sports Hub** in a playlist's actions. The source stays available to Sports and disappears from the normal Guide. The Windows playlist menu presents this action once.
- Compare Sports matches with the actual listings. Regional games should no longer appear on unrelated local affiliates or during unrelated programming. Calendar entries for the same show under different services now combine when the identifiers match.
- Try Guide quality badges, the detailed row option and the new Guide search settings. Earlier settings and device-specific Windows player controls remain available.

The sections below describe features accumulated since Windows 1.1.6. Availability differs by platform. In particular, Windows uses WebView2 for online Music and NuTube, and its VPN covers selected network clients. See **Remaining platform work** below before enabling a VPN.

## Windows 1.1.13 preview

- **Sports** keeps the preview, score and game controls beside channel choices and match information when there is room. On a league's Table tab, games can sit beside the standings. Narrow windows fall back to a single list. League Networks uses up to four columns.
- **Menu & features** lets each profile switch off Show Sports in two panes. The choice is part of Windows media backup and sharing. Fit Details to the TV window also sizes the episode shelf to fit complete cards.
- **VPN profiles** selects OpenVPN 2 for supported UDP profiles with a fragment directive. Other OpenVPN profiles continue to use OpenVPN 3. Changing engines is never a fallback for an unsuccessful login. The compatibility process uses a private packet pipe and needs a tunnel IPv4 address and DNS. See [Windows compatibility build](../vpn-android/openvpn2/windows/README.md).
- **Playback protection** adds Playback and app web requests. In addition to IPTV and built-in playback it covers the shared API, add-ons, artwork, downloads and sync web clients. Change the setting before starting a transfer. The choice stays on this PC. Network shares, webhooks, embedded browsers and separate programs have their own connections. Use a system VPN if you need every connection to be protected.

## Windows 1.1.12 preview

- **Sports** shows All Events in horizontal game rows grouped by league in TV layout. Keep using the sport, day and league selectors, standings and league visibility controls. Select a game for its details. The last card keeps focus when pressing Right. Live cards show possession for football, cricket and baseball where the feed supplies it. Football banners show records and ranks when available. Hide scores suppresses possession and records.
- **Details** sizes the banner to the height of the TV window and opens the secondary actions with Play. Use Show More for a longer synopsis. Arrow keys navigate the Details page.
- **Menu & features** adds profile controls for the Sports clock, My Sports banner, All Events rows and automatic Details sizing. These participate in the Windows profile backup and sharing catalog.
- **VPN profiles → Playback protection → Playback, playlists and guides** adds both HTTP and HTTPS provider requests to playback protection. Playlist, guide, Xtream and Stalker portal updates may start the tunnel in the background. Existing playback-only scopes are unchanged. Provider requests in this mode fail if the tunnel cannot be opened. Account services, artwork, other applications and other network clients do not inherit this choice.
- **Live TV → Pause and rewind** enables the rewind options. Turn on **Rewind from when I tuned in** to enable temporary disk storage on this PC. It starts on the next tune with at least 4 GiB free. The actual rewind range depends on the stream and the selected minutes. The player checks storage every two seconds. At about 8 GiB written per stream or less than 2 GiB free it reloads the channel in memory and clears rewind history. Leave disk storage off for memory-only playback.

## Windows 1.1.11 preview

- Under **Menu & features → TV Guide in wide windows**, choose whether to show the preview, the info panel, its logo and playlist name, program times and an outline for the playing channel. Turn off both top panels to fit more rows. With the preview disabled, selecting a channel opens playback directly.

- Music adds a sleep timer for a running local queue, Previous and Next controls, and four equalizer presets. Equalizer preferences join profile backup and sharing. Selecting a different track manually starts a new session and cancels the timer.
- Picture-in-picture reattaches the video surface after a source change. Windows loads its bundled native bindings through a versioned cache.

- The Windows playback overlay follows the current title, timeline, audio tracks, subtitles and episode choices. A Live TV channel change updates the title and hides series and source controls. Commands from a retired session are ignored.
- In wide TV layout, the Guide reads nearby rows in blocks of 24 and reuses the overlap when scrolling. Weekday labels distinguish earlier and later days. The compact layout keeps its existing loading behavior.
- Home uses upstream prefetch scheduling and background options in the standard desktop layout. The wide TV layout keeps its pinned banner and Live TV preview. This update also brings over upstream focus, episode order, detail actions and translation changes.
- Windows checks stable releases from the public Desktop fork. Updates require a version-matched MSI with a published SHA-256 digest. The app checks the download again before starting Windows Installer at your request.
- P2P is optional and requires consent. It uses the computer’s network connection, which exposes your IP address to peers. Playback protection disables P2P playback and downloads.

## Windows 1.1.10 preview

Turn on **TV layout in wide windows** in **Menu & features**. Wide windows use the TV layout from 860 × 480 logical pixels. The compact layout remains available.

- **Settings** has a left menu with category shortcuts, profile and account controls, and direct entries for Guide, Sports, On Demand, Calendar, Recordings and Backup. Use the main Live TV entry for the complete settings list. Search is visible on the Settings landing page.
- **Search** offers All, Live TV, On Demand and Catalogs while a query is active. Only enabled sources appear. Select a recent query to run it again, select its × to forget it, or clear the history.
- **Library** can narrow saved items by name in rows or in the grid. The search follows the current library filters. Cloud and connected server views keep their own sources.
- **Playback** uses a clock and a bottom toolbar in the TV layout. Available controls depend on the stream. The second row under More includes speed, aspect ratio, stream information and lock. The native Windows video overlay has its own TV layout with a clock, skip buttons for seekable streams, More, and keyboard navigation. Escape collapses More first. Compact, picture-in-picture, protected playback, legacy and locked controls keep their own layouts.
- **Nuvio server** sign-in supports saving a custom server and returning to the official server. This uses the configuration storage from NuvioDesktop.
- **Trailers** can play in the app. With Home hero trailers enabled in Layout, the TV banner waits for a selection to settle for 800 ms. It starts muted and yields to the Live TV preview. Inline trailer surfaces stay off when playback protection is on. The full player routes separate audio and video through playback protection when enabled. Source joining follows NuvioDesktop’s mpv implementation.
- **External players** can use an installed player or a locally selected executable. VLC and mpv provide progress feedback on supported launches. The default remains the built-in player. Automatic handoff stays internal for unavailable players, unsupported request headers, separate audio and protected network playback. An external process does not inherit Nuvio's playback VPN.
- **Controller Input** in Advanced allows users of keyboard mapping software to disable direct gamepad input. Held inputs are cleared when the app loses focus. Controller scrolling animates a single move and responds to repeated moves. Left and Right can move the text cursor while editing.
- **Tracking** uses the MDBList v2 scrobble endpoints. A repeated stop acknowledged with HTTP 409 counts as watched.

### Built-in Usenet on Windows x64

The Windows build includes the engine published by NuvioMedia for release `usenet-desktop-7aa1cabcf859a259`. Gradle verifies the Windows binary against the checksum from NuvioDesktop commit `841a190fb` and includes the notices from `native/usenet/licenses`. The engine starts on demand or with the prewarm preference. The app keeps provider and indexer settings local to the profile, protected by Windows DPAPI. Transferring a setup to a different PC requires configuring these sources again.

The separate engine cannot inherit the playback VPN. While that option is on, Nuvio does not start the engine or offer new built-in Usenet searches. Enabling playback protection stops the running engine. Provider setup tests and tuning use the PC network. A system VPN is a separate setting.

### Source scope

This preview adapts changes from [NuvioDesktop](https://github.com/NuvioMedia/NuvioDesktop/tree/5e5ed53cd98d492dc65bf5a92e371644eb7f1969) including external player discovery and playback monitoring, keyboard and gamepad behavior, cache cleanup on failed writes, plugin callback ordering, maximized window bounds and IntroDB time formatting. The MDBList changes follow NuvioMedia/NuvioTV commits 5192f2433 and 9706bbc25. The IPTV reference for 1.1.10 was homelessbrian/NuvioPlusIPTV at 7e76e57bb. The Windows shell retains Windows playback, storage and device-specific settings. Android-only catch-up caching is hidden on Windows. The 1.1.10 preview did not enable P2P, automatic app upgrades or Google Drive backup. These are selective ports. History on each branch also contains platform-only changes, translations and work already present through the shared Mobile source.

## Windows 1.1.9 preview

Windows opens with a TV layout in windows at least 860 × 480 logical pixels. Resize below that size to use the compact layout, or disable **TV layout in wide windows** in **Menu & features**. This layout choice stays on this Windows installation.

### Navigation and playback

- Open the menu at the top of the left rail to see the icon labels. Press Left from the first poster or My Sports card to open the menu. Right or Escape returns to the card. Right at the end of the row keeps that card selected.
- Home uses a fixed feature area. Pause on a catalog or Continue Watching card to update the title and artwork. The feature area respects the Home banner preference. Live video can occupy the right side while browsing.
- In **TV Guide**, select a channel for a live preview. Click the video or choose the same channel again for full screen. Select a program for details, recording and replay options. Move between programs to update the description. The grid keeps the title readable when the start of a program has scrolled away.
- **Preview first in Guide and Home** defaults on for profiles with no saved preference. Turn it off for direct tuning. A preview can continue into Home or collections. Close it to free the connection. The preview uses Windows Multiview playback and does not mark a Sports game as playing or send playback webhooks.
- **My Sports** shows the selected matchup above horizontal game rows. Pause on a game to update the matchup. The score visibility option applies to both. The other Sports views retain their existing content.
- **Quick channels** opens a searchable channel list with current and upcoming programs. In compact mode this is **TV view** on the toolbar. In that mode **Modern navigation shortcuts** adds Home, Sports, Library and Search to the toolbar.
- Android launcher integration and system remote mappings are specific to Android TV. See the newer preview above for Windows layout changes.

### Music and NuTube

- **Music** opens the online music catalogue first. Choose **My music** → **Add local files**, then play a track and open **Now Playing** for lyrics, queue, track information and options. Repeat and shuffle apply to the current queue. Speed, equalizer and silence skipping can change while a local or server track is playing.
- **NuTube** presents the supported YouTube links in a Windows grid and keeps playback inside the app. Each account and profile gets separate directories for Music and NuTube. Website sessions stay on this PC. A playback-only VPN does not cover these views or the webhook receiver. Use the Windows network settings for those connections.
- Windows controls include play, pause, mute, skip back 10 seconds and skip ahead 30 seconds. Seeking requires a known duration. These controls work with the visible [YouTube player](https://developers.google.com/youtube/iframe_api_reference) in WebView2. Account access, availability and the stream itself remain with the provider. If embedding is unavailable, open the original page from the player header.
- Turn on **Continue Watching on Home** under **Settings → NuTube** to show unfinished videos. Embedded NuTube playback resumes from its saved position, and autoplay uses the loaded list. Tab order, visibility, last tab and playback progress are stored for this Windows profile. The embedded player pauses when hidden. **Keep music playing while browsing** is available for local tracks. Android's separate online media engine and offline YouTube downloads remain platform differences.

### My music and Downloads

- In the TV layout, open **Settings → Downloads** or use the gear in **Downloads**. Choosing a folder applies to new direct movie, episode and On Demand file downloads. A folder transfer starts the file again after a pause. Existing downloads keep their location. Reconnect the drive if it is unavailable. Torrent transfers use their own storage.
- Turn on Music under **Settings → Menu & features** to see **Downloads → Music** and extra folder and quality choices. The music folder is independent of the video folder. Use a local or mounted drive with write access.
- **Music → My music** has songs, albums, artists, playlists, likes, history and the playback queue. Local files use the folder as the album name and read an artist from filenames like Artist - Title.flac. Saving a local file offline creates a separate copy. Remove in Downloads only targets those copies and files retrieved from the music server.
- **My music → Navidrome** accepts an HTTPS Subsonic server, or plain HTTP on this PC's loopback address. Sign-in is temporary unless you select **Remember on this PC**. Windows protects saved credentials. Disconnect removes them. Server details, playlists, library, folders and download quality stay local to the profile.
- Choose **Download all** on an album or playlist or save individual tracks. Original keeps the source format for supported audio. The 128, 192 and 320 kbps choices request MP3 conversion from the server. Actual conversion depends on server support.
- Transfers run one track at a time while the app and profile stay open. Check **Downloads → Music** to pause, cancel or retry. Resume starts that track again. Changing profiles, disabling Music or quitting stops pending transfers. Saved tracks remain available offline. Downloading an album again skips saved tracks.
- Use **Play** or **Play all** in Navidrome to stream directly. Use **My music → WebDAV** to open a folder, play supported files or download them in their original format. Supply the folder’s HTTPS address and sign in if required. Windows accepts HTTP only on loopback. The browser stays within that server and folder, without following redirects. Seeking depends on server range support.
- In **My music → Party**, choose a private network on this PC. Let guests scan the code or use the link on that network. The link uses local HTTP. Share it only with people you trust. Guests can see track titles and artists from your local and downloaded library. They can request tracks, withdraw their own requests and vote to skip. Two different network addresses count as two votes. A shared address counts once. The host reviews requests by default, starts the queue and can lock requests. **End party**, disabling Music or switching profiles closes the link. Nuvio does not change Windows Firewall rules.
- In **Settings → Downloads → Copy music**, select a folder, including a mounted Google Drive folder, then confirm the one-time copy to **Nuvio Music**. A cloud folder may upload files through its own desktop client. Each file keeps its format. Repeat copies skip identical files and report conflicts without overwriting. Cancelling keeps completed files.
- Windows does not sign in to Google Drive directly, synchronize the library automatically, or save files from the online YouTube Music or NuTube players.
- Eight menu and audio preferences are available in **Profiles & Sync** under **Windows media**. Local file paths, web sessions and webhook credentials stay outside the transferable settings. Use a matching account and profile for restore. Windows-specific keys require a receiving build that understands them.

### Home Assistant

Go to **Menu & features → Home Assistant playback webhooks**, enter the receiver URL, save it and choose **Test webhook**. Enable **Send playback events** after checking that the automation received the test. Replacing the URL resets consent. Disconnect removes the destination. The Windows user account protects it with DPAPI. Use HTTPS or HTTP on a trusted private network. Anyone using this installation can use the settings, which apply across profiles.

Movies and episodes are selected by default. Live TV is optional. Supported transitions include playback start, pause, resume, stop, finish, chapter change, credits and continuous episode changes. Buffering does not trigger a pause. Credits require a recognized chapter or marker. The payload can reveal titles, viewing positions, episode details and channel names. Delivery is best effort with no redirect, retry or disk queue. External players and separate media windows do not send events.

## Windows 1.1.7 preview

- Open an enabled live playlist’s actions and choose **Use only in Sports Hub (hide from Live TV)**. Sports can still match and check its channels. Choose **Show in Live TV and Sports Hub** to reverse it. Existing playlists keep their visibility.
- In an Xtream login, add up to five backup servers for the same account. Supported API, guide and playback requests can try another host on connection failure or a server error. A 401 or 403 ends the attempt. The working host is remembered during the session. Exported backup files omit the extra hosts.
- In the Guide, **Has listings** excludes filler such as “No scheduled event” even when it carries a description.
- Sports follows merge individually. The shared Guide and channel matching code reduces memory use on large lineups and retains saved listings when XMLTV downloads are incomplete.

## Upstream updates

The GitHub fork's `Dev` branch mirrors `NuvioMedia/NuvioDesktop`. Windows IPTV work belongs on `iptv-dev`. Its first integration commit has upstream `Dev` as its first parent and the verified Windows IPTV history as its second parent. That gives subsequent NuvioDesktop merges a real upstream merge base and preserves the source of the IPTV changes.

In a clone of the fork, add `https://github.com/NuvioMedia/NuvioDesktop.git` as the `upstream` remote. Fetch upstream and merge `upstream/Dev` into `iptv-dev` through a review branch. Build and verify Windows playback, settings, and sync on the merged tree before updating `iptv-dev`.

## Build on Windows x64

Windows packaging requires `NUVIO_SUPABASE_URL` and `NUVIO_SUPABASE_ANON_KEY` in the build environment or the ignored root `local.properties` file. Use only the public client configuration intended for distribution. Never use a service role key. Run `:composeApp:verifyWindowsSignInConfig -Pnuvio.windows=true` for a quick check before packaging. The manual GitHub workflow reads the same two names from Actions secrets on Windows.

Use JDK 25 x64 (released installers ship its runtime), the Android SDK used by Gradle, Microsoft C++ Build Tools, and the Microsoft Edge WebView2 Runtime. Extract the Microsoft.Web.WebView2 NuGet package version 1.0.4078.44. Obtain libmpv-2.dll from the pinned NuvioDesktop commit's composeApp/src/desktopMain/native/windows/runtime directory through Git LFS. Its SHA-256 is 07c68bb211f23a218ded0a36eb12207dc3aeb44e5318ffca6ce9dcc7c3173906.

Prepare the optional [Windows recording tools](windows-recording-tools.md) to include HEVC conversion and commercial detection. Follow the [Windows VPN build instructions](../vpn-android/native/WINDOWS.md) and pass `-Pnuvio.windows.wireGuardDir=C:/path/to/vpn-bundle` to include VPN profile validation, connection verification, and playback routing. Include the OpenVPN companion DLL in that bundle to enable OpenVPN profiles.

    .\gradlew.bat :composeApp:packageMsi -Pnuvio.windows=true -Pnuvio.webview2.dir=C:/path/to/WebView2SDK -Pnuvio.windows.libmpv.runtimeDir=C:/path/to/libmpv -Pnuvio.windows.recordingToolsDir=C:/path/to/recording-tools

Use `:composeApp:createDistributable` for the app image. Both outputs are under `composeApp/build/compose/binaries/main`. The installer upgrades earlier Windows packages in the same installer family. The application displays the Windows package version. Brian's Sports cache and setup sync service require the project's release configuration, including `LIVETV_APP_KEY` when the Worker requires it. Google Drive authorization uses `GOOGLE_DRIVE_CLIENT_ID` and `GOOGLE_DRIVE_CLIENT_SECRET`.

## Windows behavior

- Live TV, Guide, Sports, Calendar, and On Demand use the shared IPTV screens and repositories. Playback and Sports source checking use the bundled libmpv.
- Multi-view retains a compatible live player and manages each additional stream separately. Live TV rewind shows the seekable range held in the playback cache. Adaptive buffering uses libmpv with pitch correction and leaves manually chosen speeds alone.
- Stalker uses a scoped loopback relay for protected playback, Sports checks, and recording. Downloadable Stalker movies and episodes can be saved to a selected Windows folder.
- The Windows folder selector supports writable drives and Windows-mounted network folders. Recording also accepts a manually configured SMB folder.
- Save completed SMB recordings for offline viewing from the Recordings menu. The local copy uses the same staged transfer and validation as Mobile.
- Manage groups and channels can move entries to either end of the list. Favorites can be sorted by saved order, name, or channel number.
- The Windows mpv player supports saved audio delay for individual Live TV channels. Crash Report shows uncaught JVM failures and prior sessions that did not record a clean shutdown.
- Scheduling an episode creates one visible **Nuvio Plus IPTV - Recording** task for the next recording. Cancelling the last schedule removes it. You do not need Open at login. The task runs as the signed-in user and contains no login credentials or stream links. Series recordings already in the schedule can start while closed. Open the app periodically to refresh the guide and discover new episodes. Pending file work can resume when the app reopens. Seek thumbnails are available for supported videos on local drives.
- Profiles & Sync can copy supported preferences across profiles and share portable settings. Live TV settings and the backup comparison cache use the current Windows user's data protection key. Use the app's backup export to move a setup between devices.

- VPN profiles support import, selection, removal, and Android-compatible setup backups. Windows seals saved profiles using DPAPI. The built-in player, Multiview, Sports checks, and live recording can start WireGuard or OpenVPN 3 automatically when a supported stream needs the tunnel. Enter OpenVPN service credentials in VPN profiles if the configuration requires them. HTTP-only mode routes HTTPS media directly. HTTP and HTTPS mode keeps both schemes in the tunnel. The protection mode is local to this device.
- Windows can play ClearKey MP4 and DASH with one distinct content key. DASH also accepts an authorized ClearKey license response. Eligible PlayReady and Widevine streams use WebView2 with the playback VPN off. A private portal or protected VPN route cannot fall through to a direct connection. Setup Sync applies saved options after the matching account and profile load.

## Remaining platform work

The app web option does not route every process or socket. The playback relay supports HLS, MPEG-TS, and progressive sources. Protected mode blocks DASH, remote subtitle URLs, and external player handoff. The DNS resolver setting applies to Windows playlist, guide, Xtream, and Stalker requests. Native libmpv playback uses Windows DNS. Windows uses a temporary player file for optional disk rewind. Android uses a different rolling buffer. Live cloud sync verification requires the release service configuration and a signed-in session. Provider and network storage verification needs representative services and an SMB share.
