/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
// Nuvio's Windows MSI UpgradeCode identifies this app across installations.
// The host document is supplied by the app in memory. No DNS lookup, temporary
// HTML file or user-controlled markup is needed to host the official player.
constexpr wchar_t playerOrigin[] = L"https://nuvio-plus-iptv.db40b4f2-62b7-46c2-ba73-a6d0f4efbe06/";
constexpr wchar_t playerPrefix[] = L"/player/";

bool videoId(const std::wstring& id) {
    return id.size() == 11 &&
        id.find_first_not_of(L"abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_") == std::wstring::npos;
}

constexpr char mediaFrame[] = R"FRAME(<!doctype html>
<html lang="en"><meta charset="utf-8"><meta name="referrer" content="strict-origin-when-cross-origin">
<title>NuTube</title>
<style>body,html,iframe,#screen{background:black;border:0;margin:0;width:100%;height:100%;overflow:hidden}</style>
<body><div id="screen"></div>
<script>
'use strict';
let id = location.pathname.slice(1);
let player, ready = false, error = 0;
let active = !document.hidden;
window.onYouTubeIframeAPIReady = () => {
    if (!/^[a-zA-Z0-9_-]{11}$/.test(id)) return;
    player = new YT.Player('screen', {
        width:'100%', height:'100%', videoId:id,
        playerVars:{controls:1, playsinline:1, origin:location.origin},
        events:{
            onReady() {
                ready = true;
                if (active && !document.hidden) player.playVideo();
            },
            onError(e) { error = Number(e.data) || 1; }
        }
    });
};
// Keep the visible provider player, volume and playback session when changing
// tracks. A new document can require another click to start every song.
window.selectItem = next => {
    if (!ready || !/^[a-zA-Z0-9_-]{11}$/.test(next)) return false;
    if (active && !document.hidden) player.loadVideoById(next, 0);
    else player.cueVideoById(next, 0);
    id = next;
    error = 0;
    return true;
};
window.transport = command => {
    if (!ready) return;
    if (command === 121) { player.pauseVideo(); return; }
    if (document.hidden || !active || error) return;
    const duration = player.getDuration();
    switch(command) {
        case 120: player.playVideo(); break;
        case 122:
        case 123:
            if (duration > 0) player.seekTo(Math.max(0, Math.min(duration, player.getCurrentTime() + (command === 122 ? -10 : 30))), true);
            break;
        case 124: player.mute(); break;
        case 125: player.unMute(); break;
        default:
            if (duration > 0 && command >= 130000 && command <= 140000)
                player.seekTo((command - 130000) / 10000 * duration, true);
    }
};
window.setActive = value => {
    active = value;
    if (!value) window.transport(121);
};
document.addEventListener('visibilitychange', () => window.setActive(!document.hidden));
window.readPlayer = () => ({
    id, error, ready, state: ready ? player.getPlayerState() : -1,
    position: ready ? Math.floor(player.getCurrentTime() || 0) : 0,
    duration: ready ? Math.floor(player.getDuration() || 0) : 0,
    muted: ready && player.isMuted()
});
</script>
<script src="https://www.youtube.com/iframe_api"></script>
</body></html>)FRAME";

HRESULT servePlayer(ICoreWebView2Environment* runtime, ICoreWebView2WebResourceRequestedEventArgs* args,
                    const std::wstring& target) {
    ComPtr<ICoreWebView2WebResourceRequest> request;
    LPWSTR raw = nullptr;
    if (FAILED(args->get_Request(&request)) || !request || FAILED(request->get_Uri(&raw))) return E_FAIL;
    const bool allowed = raw && !target.empty() && target == raw;
    CoTaskMemFree(raw);
    ComPtr<IStream> page;
    if (allowed) {
        if (FAILED(CreateStreamOnHGlobal(nullptr, TRUE, &page))) return E_FAIL;
        ULONG written = 0;
        const auto size = static_cast<ULONG>(sizeof(mediaFrame) - 1);
        if (FAILED(page->Write(mediaFrame, size, &written)) || written != size ||
            FAILED(page->Seek(LARGE_INTEGER{}, STREAM_SEEK_SET, nullptr))) return E_FAIL;
    }
    ComPtr<ICoreWebView2WebResourceResponse> response;
    const auto hr = runtime->CreateWebResourceResponse(page.Get(), allowed ? 200 : 404, allowed ? L"OK" : L"Not Found",
        L"Content-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\n"
        L"Content-Security-Policy: default-src 'none'; script-src 'unsafe-inline' https://www.youtube.com https://s.ytimg.com; "
        L"frame-src https://www.youtube.com; style-src 'unsafe-inline'; base-uri 'none'; frame-ancestors 'none'",
        &response);
    return FAILED(hr) ? hr : args->put_Response(response.Get());
}
