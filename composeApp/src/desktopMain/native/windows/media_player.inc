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

struct MediaSelection {
    std::wstring id, ticket, start, captionPath;
};

bool mediaCaptionPath(const std::wstring& path) {
    if (path.empty()) return true;
    if (path.size() < 4 || path.size() > 38 || path.front() != L'/' || path[2] != L'/' ||
        (path[1] != L'0' && path[1] != L'1')) return false;
    if (path.substr(3) == L"-") return true;
    const auto letters = L"abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
    const auto alphanumerics = L"abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    auto begin = static_cast<size_t>(3);
    auto end = path.find(L'-', begin);
    const auto primary = path.substr(begin, end - begin);
    if (primary.size() < 2 || primary.size() > 8 || primary.find_first_not_of(letters) != std::wstring::npos) return false;
    while (end != std::wstring::npos) {
        begin = end + 1;
        end = path.find(L'-', begin);
        const auto subtag = path.substr(begin, end - begin);
        if (subtag.empty() || subtag.size() > 8 || subtag.find_first_not_of(alphanumerics) != std::wstring::npos) return false;
    }
    return true;
}

bool mediaSelection(const std::wstring& path, MediaSelection& result) {
    const auto first = wcslen(playerPrefix);
    const auto middle = path.find(L'/', first);
    const auto last = middle == std::wstring::npos ? middle : path.find(L'/', middle + 1);
    if (last == std::wstring::npos) return false;
    const auto number = [](const std::wstring& value) {
        return !value.empty() && (value.size() == 1 || value.front() != L'0') &&
            (value.size() < 10 || (value.size() == 10 && value <= L"2147483647")) &&
            value.find_first_not_of(L"0123456789") == std::wstring::npos;
    };
    const auto caption = path.find(L'/', last + 1);
    result = {path.substr(first, middle - first), path.substr(middle + 1, last - middle - 1),
              path.substr(last + 1, caption - last - 1), caption == std::wstring::npos ? L"" : path.substr(caption)};
    return videoId(result.id) && number(result.ticket) && number(result.start) && mediaCaptionPath(result.captionPath);
}

constexpr char mediaFrame[] = R"FRAME(<!doctype html>
<html lang="en"><meta charset="utf-8"><meta name="referrer" content="strict-origin-when-cross-origin">
<title>NuTube</title>
<style>body,html,iframe,#screen{background:black;border:0;margin:0;width:100%;height:100%;overflow:hidden}</style>
<body><div id="screen"></div>
<script>
'use strict';
const route = /^\/([a-zA-Z0-9_-]{11})\/(0|[1-9][0-9]{0,9})\/(0|[1-9][0-9]{0,9})(?:\/([01])\/(-|[a-zA-Z]{2,8}(?:-[a-zA-Z0-9]{1,8})*))?$/.exec(location.pathname);
let id = route?.[1], ticket = Number(route?.[2]);
const start = Number(route?.[3]);
const captionLanguage = route?.[5];
const number = value => Number.isInteger(value) && value >= 0 && value <= 2147483647;
let player, ready = false, error = 0;
let active = !document.hidden;
let switching = false;
const current = () => {
    if (!ready) return false;
    try { return new URL(player.getVideoUrl()).searchParams.get('v') === id; }
    catch { return false; }
};
window.onYouTubeIframeAPIReady = () => {
    if (!id || !number(ticket) || !number(start) || (captionLanguage && captionLanguage.length > 35)) return;
    const playerVars = {controls:1, playsinline:1, origin:location.origin, start};
    if (route[4] === '1') playerVars.cc_load_policy = 1;
    if (captionLanguage && captionLanguage !== '-') playerVars.cc_lang_pref = captionLanguage;
    player = new YT.Player('screen', {
        width:'100%', height:'100%', videoId:id,
        playerVars,
        events:{
            onReady() {
                ready = true;
                if (active && !document.hidden) player.playVideo();
            },
            onStateChange(e) {
                if ((e.data === 1 || e.data === 2 || e.data === 5) && current()) switching = false;
            },
            onAutoplayBlocked() { if (current()) switching = false; },
            onError(e) { if (!switching || current()) error = Number(e.data) || 1; }
        }
    });
};
// Keep the visible provider player, volume and playback session when changing
// tracks. A new document can require another click to start every song.
window.selectItem = (next, request, seconds) => {
    // An overlapping request needs a fresh player to avoid reusing a late event
    // from the current frame (including A -> B -> A).
    if (!ready || switching || !/^[a-zA-Z0-9_-]{11}$/.test(next) || !number(request) || !number(seconds)) return false;
    id = next;
    ticket = request;
    error = 0;
    switching = true;
    if (active && !document.hidden) player.loadVideoById(next, seconds);
    else player.cueVideoById(next, seconds);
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
window.readPlayer = () => {
    const loaded = !switching && current();
    return {
        id, ticket, error, ready: loaded, state: loaded ? player.getPlayerState() : -1,
        position: loaded ? Math.floor(player.getCurrentTime() || 0) : 0,
        duration: loaded ? Math.floor(player.getDuration() || 0) : 0,
        muted: loaded && player.isMuted()
    };
};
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
