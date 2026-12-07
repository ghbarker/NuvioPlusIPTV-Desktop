namespace {

constexpr UINT kProtectedWebTask = WM_APP + 0x4E71;
constexpr UINT kProtectedWebStop = WM_APP + 0x4E72;

class ProtectedWebPlayer : public std::enable_shared_from_this<ProtectedWebPlayer> {
public:
    HWND host = nullptr;
    JavaVM* vm = nullptr;
    jobject sink = nullptr;
    jmethodID sinkMethod = nullptr;
    std::wstring page;
    std::wstring networkPrefix;
    std::wstring profile;

    void start() {
        std::thread([self = shared_from_this()] { self->run(); }).detach();
    }

    void stop() {
        if (stopped.exchange(true)) return;
        if (const DWORD thread = uiId.load()) PostThreadMessageW(thread, kProtectedWebStop, 0, 0);
    }

    void send(std::wstring json) {
        if (stopped.load() || json.size() > 2048) return;
        {
            std::lock_guard<std::mutex> guard(commandsLock);
            if (commands.size() >= 32) commands.pop_front();
            commands.emplace_back(std::move(json));
        }
        if (const DWORD thread = uiId.load()) PostThreadMessageW(thread, kProtectedWebTask, 0, 0);
    }

private:
    std::atomic_bool stopped = false;
    std::atomic<DWORD> uiId = 0;
    std::mutex commandsLock;
    std::deque<std::wstring> commands;
    ComPtr<ICoreWebView2Environment> environment;
    ComPtr<ICoreWebView2Controller> controller;
    ComPtr<ICoreWebView2> webView;
    bool initialized = false;

    void dispatch(const std::wstring& data) {
        if (!vm || !sink || !sinkMethod) return;
        JNIEnv* env = nullptr;
        auto status = vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
        const bool attached = status == JNI_EDETACHED;
        if (attached && vm->AttachCurrentThread(reinterpret_cast<void**>(&env), nullptr) != JNI_OK) return;
        if (env) {
            jstring payload = env->NewString(reinterpret_cast<const jchar*>(data.data()), static_cast<jsize>(data.size()));
            if (payload) {
                env->CallVoidMethod(sink, sinkMethod, payload);
                env->DeleteLocalRef(payload);
            }
            if (env->ExceptionCheck()) env->ExceptionClear();
        }
        if (attached) vm->DetachCurrentThread();
    }

    void clearSink() {
        if (!vm || !sink) return;
        JNIEnv* env = nullptr;
        auto status = vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
        const bool attached = status == JNI_EDETACHED;
        if (attached && vm->AttachCurrentThread(reinterpret_cast<void**>(&env), nullptr) != JNI_OK) return;
        if (env) env->DeleteGlobalRef(sink);
        sink = nullptr;
        if (attached) vm->DetachCurrentThread();
    }

    void fail() {
        if (!stopped.load()) dispatch(L"{\"type\":\"error\"}");
        stop();
    }

    void run() {
        MSG message{};
        PeekMessageW(&message, nullptr, WM_USER, WM_USER, PM_NOREMOVE);
        uiId = GetCurrentThreadId();
        const HRESULT apt = OleInitialize(nullptr);
        if (FAILED(apt)) {
            fail();
            dispatch(L"{\"type\":\"closed\"}");
            clearSink();
            return;
        }
        const auto elapsedStart = std::chrono::steady_clock::now();
        const auto timer = SetTimer(nullptr, 0, 200, nullptr);
        if (!timer || !IsWindow(host)) fail();
        if (!stopped.load()) initialize();
        while (!stopped.load() && GetMessageW(&message, nullptr, 0, 0) > 0) {
            if (message.message == WM_TIMER && message.hwnd == nullptr) {
                if (!IsWindow(host) || (!initialized && std::chrono::steady_clock::now() - elapsedStart > std::chrono::seconds(18))) {
                    fail();
                } else if (controller) {
                    resize();
                }
            } else if (message.message == kProtectedWebTask) {
                sendPending();
            } else if (message.message != kProtectedWebStop) {
                TranslateMessage(&message);
                DispatchMessageW(&message);
            }
        }
        uiId = 0;
        if (timer) KillTimer(nullptr, timer);
        if (controller) controller->Close();
        webView.Reset();
        controller.Reset();
        environment.Reset();
        OleUninitialize();
        dispatch(L"{\"type\":\"closed\"}");
        clearSink();
    }

    void resize() {
        RECT bounds{};
        if (GetClientRect(host, &bounds)) controller->put_Bounds(bounds);
    }

    void sendPending() {
        if (!webView || !initialized) return;
        std::deque<std::wstring> pending;
        {
            std::lock_guard<std::mutex> guard(commandsLock);
            pending.swap(commands);
        }
        for (const auto& data : pending) {
            if (stopped.load()) return;
            webView->PostWebMessageAsJson(data.c_str());
        }
    }

    void initialize() {
        auto weak = weak_from_this();
        const HRESULT launched = CreateCoreWebView2EnvironmentWithOptions(nullptr, profile.c_str(), nullptr,
            Callback<ICoreWebView2CreateCoreWebView2EnvironmentCompletedHandler>(
                [weak](HRESULT result, ICoreWebView2Environment* env) -> HRESULT {
                    auto self = weak.lock();
                    if (!self || self->stopped.load()) return S_OK;
                    if (FAILED(result) || !env) { self->fail(); return S_OK; }
                    self->environment = env;
                    const HRESULT opening = env->CreateCoreWebView2Controller(self->host,
                        Callback<ICoreWebView2CreateCoreWebView2ControllerCompletedHandler>(
                            [weak](HRESULT code, ICoreWebView2Controller* created) -> HRESULT {
                                auto player = weak.lock();
                                if (!player || player->stopped.load()) {
                                    if (created) created->Close();
                                    return S_OK;
                                }
                                if (FAILED(code) || !created || !player->configure(created)) player->fail();
                                return S_OK;
                            }).Get());
                    if (FAILED(opening)) self->fail();
                    return S_OK;
                }).Get());
        if (FAILED(launched)) fail();
    }

    bool configure(ICoreWebView2Controller* created) {
        controller = created;
        resize();
        if (FAILED(controller->get_CoreWebView2(&webView))) return false;
        ComPtr<ICoreWebView2Settings> settings;
        if (FAILED(webView->get_Settings(&settings))) return false;
        settings->put_AreDefaultScriptDialogsEnabled(FALSE);
        settings->put_AreDevToolsEnabled(FALSE);
        settings->put_AreDefaultContextMenusEnabled(FALSE);
        settings->put_AreHostObjectsAllowed(FALSE);
        settings->put_IsStatusBarEnabled(FALSE);
        settings->put_IsZoomControlEnabled(FALSE);
        EventRegistrationToken token{};
        auto weak = weak_from_this();
        if (FAILED(webView->add_NavigationStarting(
            Callback<ICoreWebView2NavigationStartingEventHandler>(
                [weak](ICoreWebView2*, ICoreWebView2NavigationStartingEventArgs* args) -> HRESULT {
                    auto self = weak.lock();
                    LPWSTR url = nullptr;
                    const bool allowed = self && !self->stopped.load() && SUCCEEDED(args->get_Uri(&url)) &&
                        url && self->page == url;
                    CoTaskMemFree(url);
                    if (!allowed) args->put_Cancel(TRUE);
                    return S_OK;
                }).Get(), &token))) return false;
        if (FAILED(webView->add_NewWindowRequested(
            Callback<ICoreWebView2NewWindowRequestedEventHandler>(
                [](ICoreWebView2*, ICoreWebView2NewWindowRequestedEventArgs* args) -> HRESULT {
                    return args->put_Handled(TRUE);
                }).Get(), &token))) return false;
        if (FAILED(webView->add_PermissionRequested(
            Callback<ICoreWebView2PermissionRequestedEventHandler>(
                [weak](ICoreWebView2*, ICoreWebView2PermissionRequestedEventArgs* args) -> HRESULT {
                    auto self = weak.lock();
                    COREWEBVIEW2_PERMISSION_KIND kind{};
                    LPWSTR url = nullptr;
                    const bool allow = self && !self->stopped.load() &&
                        SUCCEEDED(args->get_Uri(&url)) && url && self->page == url &&
                        SUCCEEDED(args->get_PermissionKind(&kind)) && kind == COREWEBVIEW2_PERMISSION_KIND_AUTOPLAY;
                    CoTaskMemFree(url);
                    return args->put_State(allow ? COREWEBVIEW2_PERMISSION_STATE_ALLOW : COREWEBVIEW2_PERMISSION_STATE_DENY);
                }).Get(), &token))) return false;
        if (FAILED(webView->AddWebResourceRequestedFilter(L"*", COREWEBVIEW2_WEB_RESOURCE_CONTEXT_ALL))) return false;
        if (FAILED(webView->add_WebResourceRequested(
            Callback<ICoreWebView2WebResourceRequestedEventHandler>(
                [weak](ICoreWebView2*, ICoreWebView2WebResourceRequestedEventArgs* args) -> HRESULT {
                    auto self = weak.lock();
                    if (!self) return S_OK;
                    ComPtr<ICoreWebView2WebResourceRequest> request;
                    LPWSTR raw = nullptr;
                    if (SUCCEEDED(args->get_Request(&request))) request->get_Uri(&raw);
                    const std::wstring url = raw ? raw : L"";
                    CoTaskMemFree(raw);
                    const auto originEnd = self->networkPrefix.find(L"/", 7);
                    const auto blobOrigin = L"blob:" + self->networkPrefix.substr(0, originEnd) + L"/";
                    const bool accepted = !self->stopped.load() &&
                        (url.rfind(self->networkPrefix, 0) == 0 || url.rfind(blobOrigin, 0) == 0);
                    if (!accepted) {
                        ComPtr<ICoreWebView2WebResourceResponse> blocked;
                        if (SUCCEEDED(self->environment->CreateWebResourceResponse(
                                nullptr, 403, L"Forbidden", L"Cache-Control: no-store", &blocked)))
                            args->put_Response(blocked.Get());
                    }
                    return S_OK;
                }).Get(), &token))) return false;
        if (FAILED(webView->add_WebMessageReceived(
            Callback<ICoreWebView2WebMessageReceivedEventHandler>(
                [weak](ICoreWebView2*, ICoreWebView2WebMessageReceivedEventArgs* args) -> HRESULT {
                    auto self = weak.lock();
                    if (!self || self->stopped.load()) return S_OK;
                    LPWSTR sender = nullptr;
                    LPWSTR json = nullptr;
                    if (SUCCEEDED(args->get_Source(&sender)) && sender && self->page == sender &&
                        SUCCEEDED(args->TryGetWebMessageAsString(&json)) && json && wcslen(json) <= 2048)
                        self->dispatch(json);
                    CoTaskMemFree(sender);
                    CoTaskMemFree(json);
                    return S_OK;
                }).Get(), &token))) return false;
        initialized = SUCCEEDED(webView->Navigate(page.c_str()));
        return initialized;
    }
};

std::mutex protectedWebLock;
std::unordered_map<jlong, std::shared_ptr<ProtectedWebPlayer>> protectedWebPlayers;
std::atomic<jlong> nextProtectedWebId = 1;

std::shared_ptr<ProtectedWebPlayer> protectedWebPlayer(jlong id) {
    std::lock_guard<std::mutex> guard(protectedWebLock);
    auto it = protectedWebPlayers.find(id);
    return it == protectedWebPlayers.end() ? nullptr : it->second;
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_nuvio_app_features_player_desktop_WindowsProtectedPlayerBridge_create(
    JNIEnv* env, jobject, jlong hostPtr, jstring page, jstring profile, jobject sink) {
    auto host = reinterpret_cast<HWND>(static_cast<intptr_t>(hostPtr));
    if (!host || !IsWindow(host) || !sink) return 0;
    auto localPage = toWide(jstringToUtf8(env, page));
    constexpr auto loopback = L"http://127.0.0.1:";
    constexpr auto document = L"/index.html";
    if (localPage.rfind(loopback, 0) != 0 || localPage.size() > 256 ||
        localPage.size() < wcslen(loopback) + wcslen(document) ||
        localPage.compare(localPage.size() - wcslen(document), wcslen(document), document) != 0) return 0;
    auto scopedPrefix = localPage.substr(0, localPage.size() - wcslen(L"index.html"));
    auto sinkClass = env->GetObjectClass(sink);
    auto sinkMethod = sinkClass ? env->GetMethodID(sinkClass, "onMessage", "(Ljava/lang/String;)V") : nullptr;
    if (sinkClass) env->DeleteLocalRef(sinkClass);
    JavaVM* vm = nullptr;
    if (!sinkMethod || env->GetJavaVM(&vm) != JNI_OK) return 0;
    const auto global = env->NewGlobalRef(sink);
    if (!global) return 0;
    try {
        auto player = std::make_shared<ProtectedWebPlayer>();
        player->host = host;
        player->vm = vm;
        player->sink = global;
        player->sinkMethod = sinkMethod;
        player->page = std::move(localPage);
        player->networkPrefix = std::move(scopedPrefix);
        player->profile = toWide(jstringToUtf8(env, profile));
        auto id = nextProtectedWebId++;
        {
            std::lock_guard<std::mutex> guard(protectedWebLock);
            protectedWebPlayers.emplace(id, player);
        }
        try {
            player->start();
        } catch (...) {
            std::lock_guard<std::mutex> guard(protectedWebLock);
            protectedWebPlayers.erase(id);
            throw;
        }
        return id;
    } catch (...) {
        env->DeleteGlobalRef(global);
        return 0;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_nuvio_app_features_player_desktop_WindowsProtectedPlayerBridge_send(
    JNIEnv* env, jobject, jlong id, jstring json) {
    if (auto player = protectedWebPlayer(id)) player->send(toWide(jstringToUtf8(env, json)));
}

extern "C" JNIEXPORT void JNICALL
Java_com_nuvio_app_features_player_desktop_WindowsProtectedPlayerBridge_dispose(JNIEnv*, jobject, jlong id) {
    std::shared_ptr<ProtectedWebPlayer> player;
    {
        std::lock_guard<std::mutex> guard(protectedWebLock);
        auto it = protectedWebPlayers.find(id);
        if (it == protectedWebPlayers.end()) return;
        player = std::move(it->second);
        protectedWebPlayers.erase(it);
    }
    player->stop();
}
