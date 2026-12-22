/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
// Hidden, isolated WebView2 host for the opt-in public DRM integration test.
// Build instructions are in README.md. No provider URLs or credentials are logged.
#include <windows.h>
#include <WebView2.h>
#include <wrl.h>
#include <cstdio>
#include <cwchar>
#include <string>

using Microsoft::WRL::Callback;
using Microsoft::WRL::ComPtr;
static ComPtr<ICoreWebView2Controller> controller;
static ComPtr<ICoreWebView2> view;
static std::wstring page, profile;
static bool keyUsable = false;
static int result = 8; static long long maxPosition = 0;

static const wchar_t* script = LR"JS(
const update = MediaKeySession.prototype.update;
MediaKeySession.prototype.update = function(...args) {
    const session = this;
    const report = () => {
        for (const status of session.keyStatuses.values()) {
            if (status === 'usable') {
                window.chrome.webview.postMessage(JSON.stringify({type:'probe-key-usable'}));
                break;
            }
        }
    };
    session.addEventListener('keystatuseschange', report);
    const promise = update.apply(session, args);
    promise.then(report, () => {});
    return promise;
};
)JS";

int wmain(int argc, wchar_t** argv) {
    if (argc != 2 || wcsncmp(argv[1], L"http://127.0.0.1:", 17) != 0) return 1;
    page = argv[1];
    wchar_t temp[MAX_PATH];
    if (!GetTempPathW(MAX_PATH, temp)) return 2;
    profile = std::wstring(temp) + L"NuvioDrmProbe-" + std::to_wstring(GetCurrentProcessId());
    // Hidden hosts are subject to browser autoplay/background throttling.
    SetEnvironmentVariableW(L"WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS",
        L"--autoplay-policy=no-user-gesture-required --disable-background-timer-throttling --disable-renderer-backgrounding --disable-backgrounding-occluded-windows");
    if (FAILED(OleInitialize(nullptr))) return 2;
    HWND host = CreateWindowExW(0, L"STATIC", L"DRM test", WS_OVERLAPPED,
        0, 0, 640, 360, nullptr, nullptr, GetModuleHandleW(nullptr), nullptr);
    if (!host) { OleUninitialize(); return 2; }
    HRESULT hr = CreateCoreWebView2EnvironmentWithOptions(nullptr, profile.c_str(), nullptr,
        Callback<ICoreWebView2CreateCoreWebView2EnvironmentCompletedHandler>(
        [host](HRESULT status, ICoreWebView2Environment* env) -> HRESULT {
            if (FAILED(status) || !env) { PostQuitMessage(1); return S_OK; }
            env->CreateCoreWebView2Controller(host,
                Callback<ICoreWebView2CreateCoreWebView2ControllerCompletedHandler>(
                [](HRESULT status, ICoreWebView2Controller* c) -> HRESULT {
                    if (FAILED(status) || !c) { PostQuitMessage(1); return S_OK; }
                    controller = c;
                    c->put_IsVisible(TRUE);
                    RECT bounds = {0, 0, 640, 360};
                    c->put_Bounds(bounds);
                    c->get_CoreWebView2(&view);
                    EventRegistrationToken token;
                    view->add_WebMessageReceived(Callback<ICoreWebView2WebMessageReceivedEventHandler>(
                        [](ICoreWebView2* w, ICoreWebView2WebMessageReceivedEventArgs* a) -> HRESULT {
                            LPWSTR raw = nullptr;
                            if (FAILED(a->TryGetWebMessageAsString(&raw)) || !raw) return S_OK;
                            std::wstring message(raw);
                            CoTaskMemFree(raw);
                            if (message.find(L"\"type\":\"ready\"") != std::wstring::npos)
                                w->PostWebMessageAsJson(L"{\"type\":\"start\",\"play\":true,\"positionMs\":60000}");
                            if (message.find(L"\"type\":\"probe-key-usable\"") != std::wstring::npos) {
                                keyUsable = true;
                                puts("DRM key usable");
                            }
                            if (message.find(L"\"type\":\"error\"") != std::wstring::npos) {
                                puts("DRM playback error"); result = 3; PostQuitMessage(0);
                            }
                            auto pos = message.find(L"\"positionMs\":");
                            if (pos != std::wstring::npos) {
                                auto current = _wtoi64(message.c_str()+pos+13);
                                if (current > maxPosition) maxPosition = current;
                            }
                            if (keyUsable && maxPosition >= 60100) {
                                puts("DRM playback advanced after seek");
                                result = 0; PostQuitMessage(0);
                            }
                            fflush(stdout);
                            return S_OK;
                        }).Get(), &token);
                    view->AddScriptToExecuteOnDocumentCreated(script,
                        Callback<ICoreWebView2AddScriptToExecuteOnDocumentCreatedCompletedHandler>(
                            [](HRESULT status, LPCWSTR) -> HRESULT {
                                if (FAILED(status)) { PostQuitMessage(1); return S_OK; }
                                view->Navigate(page.c_str());
                                return S_OK;
                            }).Get());
                    return S_OK;
                }).Get());
            return S_OK;
        }).Get());
    if (FAILED(hr)) { DestroyWindow(host); OleUninitialize(); return 2; }
    SetTimer(host, 1, 60000, nullptr);
    MSG msg;
    while (GetMessageW(&msg, nullptr, 0, 0) > 0) {
        if (msg.message == WM_TIMER) { printf("DRM playback timed out, max position %lld ms\n", maxPosition); break; }
        TranslateMessage(&msg); DispatchMessageW(&msg);
    }
    if (controller) controller->Close();
    view.Reset(); controller.Reset();
    DestroyWindow(host); OleUninitialize();
    return result;
}
