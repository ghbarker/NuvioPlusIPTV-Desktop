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

bool mediaOrigin(const std::wstring& url, bool music) {
    const auto begins = [&](const wchar_t* prefix) { return url.rfind(prefix, 0) == 0; };
    return begins(L"https://www.youtube.com/") || begins(L"https://youtube.com/") ||
           (music && begins(L"https://music.youtube.com/")) ||
           begins(L"https://accounts.google.com/") || begins(L"https://accounts.youtube.com/") ||
           begins(L"https://consent.youtube.com/") || begins(L"https://consent.google.com/");
}

struct MediaRoom {
    HWND hwnd = nullptr;
    ComPtr<ICoreWebView2Controller> controller;
    ComPtr<ICoreWebView2> view;
    bool music = false, background = false, failed = false, initialized = false;
    jlong epoch = 0;

    void fail() { failed = true; PostMessageW(hwnd, WM_CLOSE, 0, 0); }
    void resize() {
        RECT rect{};
        if (controller && GetClientRect(hwnd, &rect)) controller->put_Bounds(rect);
    }

    static LRESULT CALLBACK proc(HWND h, UINT msg, WPARAM w, LPARAM l) {
        auto room = reinterpret_cast<MediaRoom*>(GetWindowLongPtrW(h, GWLP_USERDATA));
        if (room) {
            switch (msg) {
            case WM_TIMER:
                if (room->epoch != mediaEpoch.load()) DestroyWindow(h);
                else if (w == 2 && !room->initialized) room->fail();
                return 0;
            case WM_SIZE: room->resize(); break;
            case WM_ACTIVATE:
                if (LOWORD(w) == WA_INACTIVE && !room->background && room->view)
                    room->view->ExecuteScript(L"document.querySelectorAll('video,audio').forEach(m=>m.pause())", nullptr);
                break;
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
        if (FAILED(view->add_NavigationStarting(Callback<ICoreWebView2NavigationStartingEventHandler>(
            [isMusic](ICoreWebView2*, ICoreWebView2NavigationStartingEventArgs* args) -> HRESULT {
                LPWSTR uri = nullptr;
                if (FAILED(args->get_Uri(&uri)) || !uri || !mediaOrigin(uri, isMusic)) args->put_Cancel(TRUE);
                CoTaskMemFree(uri);
                return S_OK;
            }).Get(), &token))) return fail();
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
        resize();
        controller->put_IsVisible(TRUE);
        if (FAILED(view->Navigate(music ? L"https://music.youtube.com/" : L"https://www.youtube.com/"))) return fail();
        initialized = true;
        KillTimer(hwnd, 2);
        ShowWindow(hwnd, SW_SHOW);
        controller->MoveFocus(COREWEBVIEW2_MOVE_FOCUS_REASON_PROGRAMMATIC);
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
    auto h = CreateWindowExW(0, wc.lpszClassName, room->music ? L"Nuvio + IPTV  |  YouTube Music" : L"Nuvio + IPTV  |  NuTube",
        WS_OVERLAPPEDWINDOW, CW_USEDEFAULT, CW_USEDEFAULT, 1120, 730, nullptr, nullptr, wc.hInstance, nullptr);
    if (!h) return false;
    room->hwnd = h;
    SetWindowLongPtrW(h, GWLP_USERDATA, reinterpret_cast<LONG_PTR>(room.get()));
    std::weak_ptr<MediaRoom> weak = room;
    if (!SetTimer(h, 1, 100, nullptr) || !SetTimer(h, 2, 20000, nullptr) ||
        FAILED(CreateCoreWebView2EnvironmentWithOptions(nullptr, folder.c_str(), nullptr,
            Callback<ICoreWebView2CreateCoreWebView2EnvironmentCompletedHandler>(
            [weak](HRESULT hr, ICoreWebView2Environment* env) -> HRESULT {
                auto r = weak.lock();
                if (!r || !r->hwnd) return S_OK;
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
    if (room->controller) room->controller->Close();
    if (room->hwnd) DestroyWindow(room->hwnd);
    return !room->failed;
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_closeMediaRoom(JNIEnv*, jobject) {
    return ++mediaEpoch;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_runMediaRoom(
    JNIEnv* env, jobject, jlong epoch, jstring directory, jboolean music, jboolean background
) {
    if (epoch != mediaEpoch.load()) return JNI_TRUE;
    if (FAILED(OleInitialize(nullptr))) return JNI_FALSE;
    bool ok = false;
    try {
        auto room = std::make_shared<MediaRoom>();
        room->music = music;
        room->background = music && background;
        room->epoch = epoch;
        ok = runRoom(room, toWide(jstringToUtf8(env, directory)));
    } catch (...) { ok = false; }
    OleUninitialize();
    return ok ? JNI_TRUE : JNI_FALSE;
}
