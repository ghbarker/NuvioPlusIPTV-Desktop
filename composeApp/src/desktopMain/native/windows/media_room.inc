/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

// Separate STA and user data for each media account. No access to the player controls bridge.
namespace {
std::atomic<jlong> mediaEpoch{0};
std::atomic<HWND> mediaWindow{nullptr};
constexpr UINT mediaCommand = WM_APP + 121;
constexpr UINT mediaBrowse = WM_APP + 122;
constexpr UINT mediaRead = WM_APP + 123;

// One room owns the WebView. Only its STA touches COM. Coalesce rapid section changes and
// discard late results from an older document, profile or player.
std::mutex mediaLock;
std::wstring pendingMediaPath, mediaResult;
jlong requestedRoom = 0;
unsigned long long mediaRequest = 0;

void resetMediaCards() {
    std::lock_guard<std::mutex> guard(mediaLock);
    ++mediaRequest;
    mediaResult.clear();
}


bool mediaOrigin(const std::wstring& url, bool music) {
    const auto begins = [&](const wchar_t* prefix) { return url.rfind(prefix, 0) == 0; };
    return begins(L"https://www.youtube.com/") || begins(L"https://youtube.com/") ||
           (music && begins(L"https://music.youtube.com/")) ||
           begins(L"https://accounts.google.com/") || begins(L"https://accounts.youtube.com/") ||
           begins(L"https://consent.youtube.com/") || begins(L"https://consent.google.com/");
}

#include "media_player.inc"

constexpr wchar_t musicVideoPrefix[] = L"/music-video/";

bool musicVideoSelection(const std::wstring& path, MediaSelection& item) {
    const auto first = wcslen(musicVideoPrefix);
    const auto split = path.find(L'/', first);
    if (split == std::wstring::npos || path.find(L'/', split + 1) != std::wstring::npos) return false;
    return mediaSelection(std::wstring(playerPrefix) + path.substr(first, split - first) + L"/0" + path.substr(split), item);
}

struct MediaRoom : std::enable_shared_from_this<MediaRoom> {
    // WebView2 callbacks run on this room's STA while runMediaWithHistory is on the stack.
    JNIEnv* env = nullptr;
    jobject history = nullptr;
    jmethodID publishHistory = nullptr;
    HWND hwnd = nullptr, parent = nullptr;
    bool foreground = true, shown = false;
    int width = -1, height = -1;
    ComPtr<ICoreWebView2Environment> runtime;
    std::wstring frameUrl, selectedPlayerId, selectedCaptionPath;
    ComPtr<ICoreWebView2Controller> controller;
    ComPtr<ICoreWebView2> view;
    bool music = false, background = false, failed = false, initialized = false;
    jlong epoch = 0;

    enum Command : UINT { Back = 100, Forward, Home, Subscriptions, Channels, Shorts, Gaming,
                          History, Library, Explore, Previous, Next };
    const wchar_t* home() const {
        return music ? L"https://music.youtube.com/" : L"https://www.youtube.com/";
    }
    // Only use links and labels already presented by this browsing page. Never access
    // account fields, cookies, internal APIs, player state or media/license URLs.
    void readCards() {
        if (!view || epoch != mediaEpoch.load() || reading) return;
        unsigned long long request;
        {
            std::lock_guard<std::mutex> guard(mediaLock);
            if (!pendingMediaPath.empty() || navigating) return;
            request = mediaRequest;
        }
        reading = true;
        const auto hr = view->ExecuteScript(!frameUrl.empty()
            ? L"window.readPlayer?.()"
            : LR"CAT((() => {
            const music = location.origin === 'https://music.youtube.com';
            if ((!music && location.origin !== 'https://www.youtube.com') ||
                !/^\/(?:$|feed\/|results|search|explore|library|history|gaming|playlist|channel\/|@|browse\/|podcasts)/.test(location.pathname) ||
                document.querySelector('form[action*="consent"],ytd-consent-bump-v2-lightbox,dialog[open],[role=dialog][aria-modal=true]')) return {web:true};
            const cards = [], seen = new Set();
            const clean = s => (s || '').replace(/\s+/g,' ').trim().slice(0,170);
            const rows = music ?
                'ytmusic-responsive-list-item-renderer,ytmusic-two-row-item-renderer,ytmusic-playlist-shelf-renderer ytmusic-playlist-panel-video-renderer' :
                'ytd-rich-item-renderer,ytd-video-renderer,ytd-grid-video-renderer,ytd-playlist-video-renderer,ytd-playlist-renderer,ytd-channel-renderer,ytd-reel-item-renderer,yt-lockup-view-model';
            for (const row of document.querySelectorAll(rows)) {
                if (cards.length >= 240) break;
                if (row.getClientRects().length === 0 || row.closest('[hidden],[aria-hidden="true"]')) continue;
                let link = row.querySelector('a[href*="/watch?"],a[href*="/shorts/"],a[href*="/playlist?"]') ||
                    row.querySelector('a[href*="/channel/"],a[href*="/@"],a[href*="/browse/"]');
                if (!link) continue;
                const dest = new URL(link.href,location.href);
                if (dest.origin !== location.origin) continue;
                let path = dest.pathname;
                if (path === '/watch' || path === '/playlist') {
                    const k = path === '/watch' ? 'v' : 'list';
                    path += '?' + k + '=' + (dest.searchParams.get(k) || '');
                }
                if (seen.has(path) || path.length > 192) continue;
                const label = row.querySelector('#video-title,.yt-lockup-metadata-view-model__title,.title,#title,h3');
                const title = clean(label?.textContent || label?.title || link.title || link.textContent || link.getAttribute('aria-label'));
                if (!title) continue;
                const author = clean(row.querySelector('#channel-name,.secondary-flex-columns,.subtitle,#byline-container,.yt-content-metadata-view-model__metadata-row')?.textContent);
                const duration = clean(row.querySelector('ytd-thumbnail-overlay-time-status-renderer,.fixed-column,.yt-badge-shape__text')?.textContent);
                const img = row.querySelector('img');
                const art = (img?.currentSrc || img?.src || '').split('?')[0].slice(0,480);
                const shelfNode = !music && location.pathname === '/' &&
                    row.closest('ytd-rich-section-renderer,ytd-rich-shelf-renderer,ytd-shelf-renderer');
                const shelf = shelfNode ? clean(shelfNode.querySelector('#title,.shelf-title,[id="title"]')?.textContent) : '';
                seen.add(path);
                const live = !music && !!row.querySelector('ytd-thumbnail-overlay-time-status-renderer[overlay-style="LIVE"],.badge-style-type-live-now,.yt-badge-shape--live');
                const upcoming = !music && !live && !!row.querySelector('ytd-thumbnail-overlay-time-status-renderer[overlay-style="UPCOMING"],.badge-style-type-upcoming');
                const byline = !music && row.querySelector('#channel-name a[href],#byline-container a[href],.yt-content-metadata-view-model__metadata-row a[href]');
                let channel = '';
                if (byline) {
                    const authorLink = new URL(byline.href, location.href);
                    if (authorLink.origin === location.origin) {
                        try {
                            channel = decodeURIComponent(authorLink.pathname).match(/^\/(?:channel\/[a-zA-Z0-9_-]{1,160}|@[\p{L}\p{N}_.-]{1,160})(?=\/|$)/u)?.[0] || '';
                        } catch { /* A malformed link is unusable as a channel identity. */ }
                    }
                }
                cards.push({path,title,author,duration,art,live,upcoming,channel,shelf});
            }
            return {cards};
        })())CAT", Callback<ICoreWebView2ExecuteScriptCompletedHandler>(
            [weak=weak_from_this(),request](HRESULT code, LPCWSTR json) -> HRESULT {
                auto r = weak.lock();
                if (!r) return S_OK;
                r->reading = false;
                if (!r->hwnd || FAILED(code) || !json || wcslen(json) > 262144) return S_OK;
                std::lock_guard<std::mutex> guard(mediaLock);
                if (r->epoch == mediaEpoch.load() && request == mediaRequest) mediaResult.assign(json);
                return S_OK;
            }).Get());
        if (FAILED(hr)) reading = false;
    }
    bool reading = false, navigating = false;
    void browse() {
        if (!view || epoch != mediaEpoch.load()) return;
        std::wstring path;
        {
            std::lock_guard<std::mutex> guard(mediaLock);
            if (requestedRoom != epoch || pendingMediaPath.empty()) return;
            path.swap(pendingMediaPath);
        }
        MediaSelection item;
        const bool playable = path.rfind(playerPrefix, 0) == 0;
        const bool musicVideo = path.rfind(musicVideoPrefix, 0) == 0;
        if (playable && !mediaSelection(path, item)) return;
        if (musicVideo && (!music || !musicVideoSelection(path, item))) return;
        auto target = std::wstring(home()) + path.substr(1);
        if (playable) target = std::wstring(playerOrigin) + path.substr(wcslen(playerPrefix));
        if (musicVideo) target = L"https://www.youtube.com/watch?v=" + item.id + L"&t=" + item.start + L"s";
        const auto selection = ++selectionId;
        const bool sameItem = playable && item.id == selectedPlayerId;
        const bool sameCaptions = playable && item.captionPath == selectedCaptionPath;
        selectedPlayerId = playable ? item.id : std::wstring{};
        selectedCaptionPath = playable ? item.captionPath : std::wstring{};
        if (playable && !sameItem && sameCaptions && !frameUrl.empty() && !navigating) {
            LPWSTR source = nullptr;
            const bool samePage = SUCCEEDED(view->get_Source(&source)) && source && frameUrl == source;
            CoTaskMemFree(source);
            if (samePage) {
                const auto script = L"window.selectItem?.('" + item.id + L"'," + item.ticket + L"," + item.start + L")";
                if (SUCCEEDED(view->ExecuteScript(script.c_str(), Callback<ICoreWebView2ExecuteScriptCompletedHandler>(
                    [weak=weak_from_this(),selection,target](HRESULT code, LPCWSTR json) -> HRESULT {
                        auto room = weak.lock();
                        if (room && room->hwnd && room->view && room->epoch == mediaEpoch.load() &&
                            selection == room->selectionId && (FAILED(code) || !json || wcscmp(json, L"true") != 0))
                            room->openPage(target, true);
                        return S_OK;
                    }).Get()))) return;
            }
        }
        openPage(target, playable);
    }
    unsigned long long selectionId = 0;
    void openPage(const std::wstring& target, bool playable) {
        navigating = true;
        frameUrl = playable ? target : std::wstring{};
        if (FAILED(view->Navigate(target.c_str()))) navigating = false;
    }
    void command(UINT id) {
        if (!view || epoch != mediaEpoch.load()) return;
        if ((id >= 120 && id <= 125) || (id >= 130000 && id <= 140000)) {
            if (!frameUrl.empty() && !navigating) {
                auto script = L"window.transport?.(" + std::to_wstring(id) + L")";
                view->ExecuteScript(script.c_str(), nullptr);
            }
            return;
        }
        if (id == 112) {
            resetMediaCards();
            view->ExecuteScript(L"if(location.hostname.endsWith('.youtube.com')) window.scrollTo(0,document.documentElement.scrollHeight)", nullptr);
            return;
        }
        switch (id) {
        case Back: view->GoBack(); break;
        case Forward: view->GoForward(); break;
        case Home: view->Navigate(home()); break;
        case Subscriptions: view->Navigate(L"https://www.youtube.com/feed/subscriptions"); break;
        case Channels: view->Navigate(L"https://www.youtube.com/feed/channels"); break;
        case Shorts: view->Navigate(L"https://www.youtube.com/shorts/"); break;
        case Gaming: view->Navigate(L"https://www.youtube.com/gaming"); break;
        case History: view->Navigate(music ? L"https://music.youtube.com/history" : L"https://www.youtube.com/feed/history"); break;
        case Library: view->Navigate(L"https://music.youtube.com/library"); break;
        case Explore: view->Navigate(L"https://music.youtube.com/explore"); break;
        case Previous:
        case Next:
            // Resolve the current page's control on every click, including after Back or Home.
            view->ExecuteScript(id == Next ?
                LR"JS(if (location.hostname === 'music.youtube.com') document.querySelector('ytmusic-player-bar .next-button')?.click();
                    else if (location.hostname === 'www.youtube.com') document.querySelector('.ytp-next-button:not([aria-disabled=true])')?.click();)JS" :
                LR"JS(if (location.hostname === 'music.youtube.com') document.querySelector('ytmusic-player-bar .previous-button')?.click();
                    else if (location.hostname === 'www.youtube.com') document.querySelector('.ytp-prev-button:not([aria-disabled=true])')?.click();)JS", nullptr);
            break;
        }
        if (shown && controller) controller->MoveFocus(COREWEBVIEW2_MOVE_FOCUS_REASON_PROGRAMMATIC);
    }

    void fail() { failed = true; PostMessageW(hwnd, WM_CLOSE, 0, 0); }
    void resize() {
        RECT rect{};
        if (!GetClientRect(parent, &rect)) return;
        // The Compose host becomes one pixel while Music is playing in the background.
        const bool visible = rect.right > 2 && rect.bottom > 2 && IsWindowVisible(parent);
        if (width != rect.right || height != rect.bottom) {
            width = rect.right;
            height = rect.bottom;
            SetWindowPos(hwnd, nullptr, 0, 0, width, height, SWP_NOACTIVATE | SWP_NOZORDER);
            if (controller) {
                // A collapsed browser still lays out a desktop document for native browsing.
                RECT viewport = width <= 2 ? RECT{0, 0, 1280, 720} : rect;
                controller->put_Bounds(viewport);
            }
        }
        const bool wasVisible = shown;
        if (controller && visible != shown) {
            shown = visible;
            controller->put_IsVisible(visible);
            ShowWindow(hwnd, visible ? SW_SHOWNA : SW_HIDE);
        }
        const bool active = visible && GetForegroundWindow() == GetAncestor(parent, GA_ROOT);
        if (visible != wasVisible && view && !frameUrl.empty())
            view->ExecuteScript(visible ? L"window.setActive?.(true)" : L"window.setActive?.(false)", nullptr);
        if (!active && foreground && !background && view && frameUrl.empty())
            view->ExecuteScript(L"document.querySelectorAll('video,audio').forEach(m=>m.pause())", nullptr);
        foreground = active;
    }

    static LRESULT CALLBACK proc(HWND h, UINT msg, WPARAM w, LPARAM l) {
        auto room = reinterpret_cast<MediaRoom*>(GetWindowLongPtrW(h, GWLP_USERDATA));
        if (room) {
            switch (msg) {
            case WM_TIMER:
                if (room->epoch != mediaEpoch.load() || !IsWindow(room->parent)) DestroyWindow(h);
                else if (w == 2 && !room->initialized) room->fail();
                else room->resize();
                return 0;
            case mediaBrowse:
                if (static_cast<jlong>(l) == room->epoch) room->browse();
                return 0;
            case mediaRead:
                if (static_cast<jlong>(l) == room->epoch) room->readCards();
                return 0;
            case mediaCommand:
                if (static_cast<jlong>(l) == room->epoch) room->command(static_cast<UINT>(w));
                return 0;
            case WM_APPCOMMAND:
                if (room->view && GET_APPCOMMAND_LPARAM(l) == APPCOMMAND_BROWSER_BACKWARD) {
                    room->view->GoBack();
                    return TRUE;
                }
                break;
            case WM_DESTROY:
                SetWindowLongPtrW(h, GWLP_USERDATA, 0);
                room->hwnd = nullptr;
                PostQuitMessage(0);
                return 0;
            }
        }
        return DefWindowProcW(h, msg, w, l);
    }
    void attach(ICoreWebView2Controller* owner) {
        controller = owner;
        if (FAILED(controller->get_CoreWebView2(&view)) || !view) return fail();
        ComPtr<ICoreWebView2Settings> settings;
        if (FAILED(view->get_Settings(&settings))) return fail();
        settings->put_IsWebMessageEnabled(FALSE);
        settings->put_AreHostObjectsAllowed(FALSE);
        settings->put_AreDevToolsEnabled(FALSE);
        settings->put_AreDefaultContextMenusEnabled(FALSE);
        settings->put_IsStatusBarEnabled(TRUE);
        EventRegistrationToken token{};
        const bool isMusic = music;
        const std::wstring filter = std::wstring(playerOrigin) + L"*";
        if (FAILED(view->AddWebResourceRequestedFilter(filter.c_str(), COREWEBVIEW2_WEB_RESOURCE_CONTEXT_ALL)) ||
            FAILED(view->add_WebResourceRequested(Callback<ICoreWebView2WebResourceRequestedEventHandler>(
                [weak=weak_from_this()](ICoreWebView2*, ICoreWebView2WebResourceRequestedEventArgs* args) -> HRESULT {
                    auto self = weak.lock();
                    if (!self || self->epoch != mediaEpoch.load()) return E_ABORT;
                    return servePlayer(self->runtime.Get(), args, self->frameUrl);
                }).Get(), &token))) return fail();
        view->add_HistoryChanged(Callback<ICoreWebView2HistoryChangedEventHandler>(
            [weak = weak_from_this()](ICoreWebView2* sender, IUnknown*) -> HRESULT {
                auto room = weak.lock();
                if (!room || !room->hwnd || room->epoch != mediaEpoch.load()) return S_OK;
                BOOL back = FALSE;
                if (SUCCEEDED(sender->get_CanGoBack(&back))) {
                    room->env->CallVoidMethod(room->history, room->publishHistory, static_cast<jint>(back));
                    if (room->env->ExceptionCheck()) room->env->ExceptionClear();
                }
                return S_OK;
            }).Get(), &token);
        if (FAILED(view->add_NavigationStarting(Callback<ICoreWebView2NavigationStartingEventHandler>(
            [isMusic, weak=weak_from_this()](ICoreWebView2*, ICoreWebView2NavigationStartingEventArgs* args) -> HRESULT {
                if (auto r=weak.lock(); r && r->epoch == mediaEpoch.load()) {
                    r->navigating = true;
                    resetMediaCards();
                }
                LPWSTR uri = nullptr;
                auto room = weak.lock();
                if (FAILED(args->get_Uri(&uri)) || !uri || !room ||
                    (!mediaOrigin(uri, isMusic) && (room->frameUrl.empty() || room->frameUrl != uri))) args->put_Cancel(TRUE);
                CoTaskMemFree(uri);
                return S_OK;
            }).Get(), &token))) return fail();
        view->add_NavigationCompleted(Callback<ICoreWebView2NavigationCompletedEventHandler>(
            [weak=weak_from_this()](ICoreWebView2*, ICoreWebView2NavigationCompletedEventArgs*) -> HRESULT {
                if (auto r=weak.lock(); r && r->epoch == mediaEpoch.load()) r->navigating = false;
                return S_OK;
            }).Get(), &token);
        if (FAILED(view->add_NewWindowRequested(Callback<ICoreWebView2NewWindowRequestedEventHandler>(
            [](ICoreWebView2*, ICoreWebView2NewWindowRequestedEventArgs* args) -> HRESULT {
                return args->put_Handled(TRUE);
            }).Get(), &token))) return fail();
        view->add_PermissionRequested(Callback<ICoreWebView2PermissionRequestedEventHandler>(
            [](ICoreWebView2*, ICoreWebView2PermissionRequestedEventArgs* args) -> HRESULT {
                return args->put_State(COREWEBVIEW2_PERMISSION_STATE_DENY);
            }).Get(), &token);
        ComPtr<ICoreWebView2_4> downloads;
        if (SUCCEEDED(view.As(&downloads))) {
            downloads->add_DownloadStarting(Callback<ICoreWebView2DownloadStartingEventHandler>(
                [](ICoreWebView2*, ICoreWebView2DownloadStartingEventArgs* args) -> HRESULT {
                    return args->put_Cancel(TRUE);
                }).Get(), &token);
        }
        width = height = -1;
        controller->put_IsVisible(FALSE);
        resize();
        ComPtr<ICoreWebView2_8> audio;
        if (SUCCEEDED(view.As(&audio))) {
            audio->add_IsDocumentPlayingAudioChanged(
                Callback<ICoreWebView2IsDocumentPlayingAudioChangedEventHandler>(
                    [](ICoreWebView2* sender, IUnknown*) -> HRESULT {
                        ComPtr<ICoreWebView2_8> current;
                        BOOL playing = FALSE;
                        if (SUCCEEDED(sender->QueryInterface(IID_PPV_ARGS(&current))))
                            current->get_IsDocumentPlayingAudio(&playing);
                        SetThreadExecutionState(playing ? ES_CONTINUOUS | ES_DISPLAY_REQUIRED : ES_CONTINUOUS);
                        return S_OK;
                    }).Get(), &token);
        }
        if (!music) {
            // Apply the TV seek steps only on a normal video, never in a search field or on Shorts.
            view->AddScriptToExecuteOnDocumentCreated(LR"JS((() => {
                if (window !== top || location.origin !== 'https://www.youtube.com') return;
                addEventListener('keydown', e => {
                    if (e.defaultPrevented || e.altKey || e.metaKey || e.ctrlKey || e.shiftKey ||
                        location.pathname !== '/watch' || !['ArrowLeft','ArrowRight'].includes(e.key) ||
                        e.target.isContentEditable || e.target.closest?.('input,textarea,select,button,[role="textbox"],[role="menu"],[role="dialog"]')) return;
                    const player = document.querySelector('#movie_player');
                    const v = player?.querySelector('video');
                    if (!v || player.classList.contains('ad-showing') || !Number.isFinite(v.duration) || !v.seekable.length) return;
                    e.preventDefault();
                    e.stopImmediatePropagation();
                    v.currentTime = Math.min(v.duration, Math.max(0, v.currentTime + (e.key === 'ArrowLeft' ? -10 : 30)));
                }, true);
            })())JS", nullptr);
        }

        browse();
        if (!navigating && FAILED(view->Navigate(home()))) return fail();
        initialized = true;
        KillTimer(hwnd, 2);

    }
};

bool runRoom(const std::shared_ptr<MediaRoom>& room, const std::wstring& folder) {
    WNDCLASSW wc{};
    wc.hInstance = GetModuleHandleW(nullptr);
    wc.lpfnWndProc = MediaRoom::proc;
    wc.lpszClassName = L"NuvioMediaRoom";
    wc.hCursor = LoadCursor(nullptr, IDC_ARROW);
    wc.hbrBackground = reinterpret_cast<HBRUSH>(GetStockObject(BLACK_BRUSH));
    if (!RegisterClassW(&wc) && GetLastError() != ERROR_CLASS_ALREADY_EXISTS) return false;
    DWORD pid = 0;
    if (!GetWindowThreadProcessId(room->parent, &pid) || pid != GetCurrentProcessId()) return false;
    auto h = CreateWindowExW(0, wc.lpszClassName, L"", WS_CHILD | WS_CLIPCHILDREN | WS_CLIPSIBLINGS,
        0, 0, 1, 1, room->parent, nullptr, wc.hInstance, nullptr);
    if (!h) return false;
    mediaWindow.store(h);
    room->hwnd = h;
    SetWindowLongPtrW(h, GWLP_USERDATA, reinterpret_cast<LONG_PTR>(room.get()));
    std::weak_ptr<MediaRoom> weak = room;
    if (!SetTimer(h, 1, 100, nullptr) || !SetTimer(h, 2, 20000, nullptr) ||
        FAILED(CreateCoreWebView2EnvironmentWithOptions(nullptr, folder.c_str(), nullptr,
            Callback<ICoreWebView2CreateCoreWebView2EnvironmentCompletedHandler>(
            [weak](HRESULT hr, ICoreWebView2Environment* env) -> HRESULT {
                auto r = weak.lock();
                if (!r || !r->hwnd) return S_OK;
                r->runtime = env;
                if (FAILED(hr) || !env || FAILED(env->CreateCoreWebView2Controller(r->hwnd,
                    Callback<ICoreWebView2CreateCoreWebView2ControllerCompletedHandler>(
                    [weak](HRESULT hr2, ICoreWebView2Controller* owner) -> HRESULT {
                        auto self = weak.lock();
                        if (self && self->hwnd) {
                            if (FAILED(hr2) || !owner) self->fail();
                            else if (self->epoch == mediaEpoch.load()) self->attach(owner);
                        }
                        return S_OK;
                    }).Get()))) r->fail();
                return S_OK;
            }).Get()))) room->fail();
    MSG msg{};
    while (GetMessageW(&msg, nullptr, 0, 0) > 0) {
        TranslateMessage(&msg);
        DispatchMessageW(&msg);
    }
    mediaWindow.store(nullptr);
    if (room->controller) room->controller->Close();
    SetThreadExecutionState(ES_CONTINUOUS);
    if (room->hwnd) DestroyWindow(room->hwnd);
    return !room->failed;
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_closeMediaRoom(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> guard(mediaLock);
    pendingMediaPath.clear();
    mediaResult.clear();
    ++mediaRequest;
    return ++mediaEpoch;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_mediaOpen(
    JNIEnv* env, jobject, jlong epoch, jstring target
) {
    if (!target || env->GetStringLength(target) > 2048) return JNI_FALSE;
    std::wstring path = toWide(jstringToUtf8(env, target));
    if (path.empty() || path.front() != '/' || path.find(L"//") != std::wstring::npos ||
        path.find_first_of(L"\\\r\n") != std::wstring::npos) return JNI_FALSE;
    MediaSelection item;
    if (path.rfind(playerPrefix, 0) == 0 && !mediaSelection(path, item)) return JNI_FALSE;
    if (path.rfind(musicVideoPrefix, 0) == 0 && !musicVideoSelection(path, item)) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(mediaLock);
    if (epoch != mediaEpoch.load()) return JNI_FALSE;
    ++mediaRequest;
    requestedRoom = epoch;
    pendingMediaPath = std::move(path);
    mediaResult.clear();
    if (HWND h = mediaWindow.load()) PostMessageW(h, mediaBrowse, 0, epoch);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_mediaCards(JNIEnv* env, jobject, jlong epoch) {
    auto h = mediaWindow.load();
    if (!h || epoch != mediaEpoch.load()) return nullptr;
    std::wstring result;
    {
        std::lock_guard<std::mutex> guard(mediaLock);
        if (epoch != mediaEpoch.load()) return nullptr;
        result.swap(mediaResult);
    }
    PostMessageW(h, mediaRead, 0, epoch);
    return result.empty() ? nullptr : env->NewString(reinterpret_cast<const jchar*>(result.data()),
        static_cast<jsize>(result.size()));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_mediaCommand(
    JNIEnv*, jobject, jlong epoch, jint action
) {
    HWND h = mediaWindow.load();
    return h && mediaEpoch.load() == epoch && PostMessageW(h, mediaCommand, action, epoch);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_runMediaWithHistory(
    JNIEnv* env, jobject, jlong epoch, jlong parent, jstring directory, jboolean music, jboolean background, jobject history
) {
    if (epoch != mediaEpoch.load()) return JNI_TRUE;
    if (!history) return JNI_FALSE;
    auto accept = env->GetMethodID(env->GetObjectClass(history), "accept", "(I)V");
    if (!accept) return JNI_FALSE;
    if (FAILED(OleInitialize(nullptr))) return JNI_FALSE;
    bool ok = false;
    try {
        auto room = std::make_shared<MediaRoom>();
        room->env = env;
        room->history = history;
        room->publishHistory = accept;
        room->music = music;
        room->background = music && background;
        room->epoch = epoch;
        room->parent = reinterpret_cast<HWND>(parent);
        ok = runRoom(room, toWide(jstringToUtf8(env, directory)));
    } catch (...) { ok = false; }
    OleUninitialize();
    return ok ? JNI_TRUE : JNI_FALSE;
}
