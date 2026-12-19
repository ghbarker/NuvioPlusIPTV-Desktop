@echo off
rem Run in an x64 Visual Studio developer prompt from the extracted source folder.
rem Requires CMake 3.22, Python, Ninja and a Windows SDK in PATH.
setlocal
cd /d "%~dp0"
cmake -G Ninja -S mbedtls -B tls -DCMAKE_BUILD_TYPE=Release -DCMAKE_POLICY_DEFAULT_CMP0091=NEW -DCMAKE_MSVC_RUNTIME_LIBRARY=MultiThreaded -DENABLE_PROGRAMS=OFF -DENABLE_TESTING=OFF -DBUILD_SHARED_LIBS=OFF || exit /b 1
cmake --build tls --target mbedtls || exit /b 1
cmake -G Ninja -S source -B out -DCMAKE_BUILD_TYPE=Release -DCMAKE_POLICY_DEFAULT_CMP0091=NEW -DCMAKE_MSVC_RUNTIME_LIBRARY=MultiThreaded -DMBED=ON "-DMBED_INCLUDE_PATH=%CD:\=/%/mbedtls/include" "-DMBED_LIBRARY_PATH=%CD:\=/%/tls/library" -DENABLE_LZ4=OFF -DENABLE_LZO=OFF -DENABLE_PKCS11=OFF -DBUILD_TESTING=OFF -DUSE_WERROR=OFF || exit /b 1
cmake --build out --target openvpn || exit /b 1
copy /Y out\openvpn.exe nuvio-openvpn2.exe
