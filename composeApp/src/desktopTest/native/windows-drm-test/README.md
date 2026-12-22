# Windows DRM integration probe

Run from an x64 Visual Studio developer command prompt with the Microsoft
WebView2 SDK installed. Set WEBVIEW2_SDK to the SDK's build/native directory.

```bat
cl /nologo /EHsc /std:c++17 /I"%WEBVIEW2_SDK%\include" composeApp\src\desktopTest\native\windows-drm-test\probe.cpp /Fe:%TEMP%\nuvio-drm-probe.exe /link "%WEBVIEW2_SDK%\x64\WebView2LoaderStatic.lib" ole32.lib user32.lib advapi32.lib version.lib
set NUVIO_DRM_PROBE=%TEMP%\nuvio-drm-probe.exe
gradlew.bat -Pnuvio.windows=true :composeApp:desktopTest --tests "*ProtectedPlaybackIntegrationTest"
```

The test uses public DRM samples, an invisible WebView2 window and a unique
temporary browser profile. It requires network access to the sample and
license servers and a compatible installed WebView2 runtime. The test-only
browser flags allow autoplay and reduce background throttling. It verifies a
usable key and playback advancing after a seek. The probe's temporary profile
can be removed after the test process exits. Normal tests skip this opt-in test.
