cmake_minimum_required(VERSION 3.22)
project(nuvio_ovpn3_windows LANGUAGES C CXX)
if(NOT WIN32 OR NOT MSVC)
    message(FATAL_ERROR "This OpenVPN adapter requires MSVC on Windows")
endif()
set(CMAKE_MSVC_RUNTIME_LIBRARY "MultiThreaded$<$<CONFIG:Debug>:Debug>")
set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(ENABLE_PROGRAMS OFF CACHE BOOL "" FORCE)
set(ENABLE_TESTING OFF CACHE BOOL "" FORCE)
if(NOT DEFINED NUVIO_OPENVPN_DEPS)
    message(FATAL_ERROR "Set NUVIO_OPENVPN_DEPS to the directory containing the pinned sources")
endif()
set(ovpn "${NUVIO_OPENVPN_DEPS}/ovpn-4f3bdef73245d4ee9e8216c5d65baccc9568f6ef")
set(asio "${NUVIO_OPENVPN_DEPS}/asio-231cb29bab30f82712fcd54faaea42424cc6e710")
set(mbedtls "${NUVIO_OPENVPN_DEPS}/mbedtls-068ff080b369adfac81509f9b57b2afabaf82dc5")
set(lz4 "${NUVIO_OPENVPN_DEPS}/lz4-ebb370ca83af193212df4dcbadcc5d87bc0de2f0")
find_package(Git REQUIRED)
function(verify_source dir revision)
    execute_process(COMMAND "${GIT_EXECUTABLE}" -C "${dir}" rev-parse HEAD
        OUTPUT_VARIABLE head OUTPUT_STRIP_TRAILING_WHITESPACE COMMAND_ERROR_IS_FATAL ANY)
    execute_process(COMMAND "${GIT_EXECUTABLE}" -C "${dir}" status --porcelain --untracked-files=no --ignore-submodules=none
        OUTPUT_VARIABLE changes OUTPUT_STRIP_TRAILING_WHITESPACE COMMAND_ERROR_IS_FATAL ANY)
    if(NOT head STREQUAL revision OR changes)
        message(FATAL_ERROR "Pinned source checkout differs from ${revision}: ${dir}")
    endif()
endfunction()
verify_source("${ovpn}" 4f3bdef73245d4ee9e8216c5d65baccc9568f6ef)
verify_source("${asio}" 231cb29bab30f82712fcd54faaea42424cc6e710)
verify_source("${mbedtls}" 068ff080b369adfac81509f9b57b2afabaf82dc5)
verify_source("${lz4}" ebb370ca83af193212df4dcbadcc5d87bc0de2f0)
add_subdirectory("${mbedtls}" mbedtls-build EXCLUDE_FROM_ALL)
function(adapt_core_header header old replacement)
    file(READ "${ovpn}/${header}" source)
    string(FIND "${source}" "${old}" match)
    if(match EQUAL -1)
        message(FATAL_ERROR "Recheck ${header} against pinned mbed TLS")
    endif()
    string(REPLACE "${old}" "${replacement}" source "${source}")
    get_filename_component(dir "${header}" DIRECTORY)
    file(MAKE_DIRECTORY "${CMAKE_CURRENT_BINARY_DIR}/overlay/${dir}")
    file(CONFIGURE OUTPUT "${CMAKE_CURRENT_BINARY_DIR}/overlay/${header}" CONTENT "${source}" @ONLY)
endfunction()
adapt_core_header("openvpn/mbedtls/ssl/sslctx.hpp"
    "if (hostname && ((c.flags & SSLConst::ENABLE_CLIENT_SNI) || c.ca_chain))"
    "if ((hostname && (c.flags & SSLConst::ENABLE_CLIENT_SNI)) || c.ca_chain)")
adapt_core_header("openvpn/mbedtls/crypto/cipher.hpp" "// set key and encrypt/decrypt mode"
    "if (mbedtls_cipher_info_get_mode(ci) == MBEDTLS_MODE_CBC && mbedtls_cipher_set_padding_mode(&ctx, MBEDTLS_PADDING_PKCS7) != 0) throw mbedtls_cipher_error(\"CBC padding\");")
# The stock Windows MAC lookup couples to TAP headers. This user-mode engine
# does not send a physical adapter's address as its VPN hardware identifier.
adapt_core_header("openvpn/netconf/hwaddr.hpp"
    "#if defined(OPENVPN_PLATFORM_WIN) && !defined(OPENVPN_PLATFORM_UWP)"
    "#if defined(OPENVPN_PLATFORM_WIN) && !defined(OPENVPN_PLATFORM_UWP) && !defined(OPENVPN_EXTERNAL_TUN_FACTORY)")
# The Windows DCO descriptor is unreachable with an external packet factory.
# Avoid its native TAP/Wintun declarations entirely in that build.
adapt_core_header("openvpn/transport/dco.hpp"
    "#if defined(OPENVPN_PLATFORM_WIN)"
    "#if defined(OPENVPN_PLATFORM_WIN) && !defined(OPENVPN_EXTERNAL_TUN_FACTORY)")
adapt_core_header("openvpn/client/cliopt.hpp"
    "#if defined(OPENVPN_PLATFORM_WIN)"
    "#if defined(OPENVPN_PLATFORM_WIN) && !defined(OPENVPN_EXTERNAL_TUN_FACTORY)")
# MSVC does not accept legacy-only conditionals inside logging macro arguments.
# Remove only these two mbed TLS 2.x diagnostic arguments for the pinned 3.6 build.
set(ssl_overlay "${CMAKE_CURRENT_BINARY_DIR}/overlay/openvpn/mbedtls/ssl/sslctx.hpp")
file(READ "${ssl_overlay}" ssl_text)
set(legacy_mode_log "#if MBEDTLS_VERSION_NUMBER < 0x03000000[\r\n]+[ ]+<< \"mode=\" << mode[\r\n]+#endif[\r\n]+")
string(REGEX MATCHALL "${legacy_mode_log}" legacy_mode_matches "${ssl_text}")
list(LENGTH legacy_mode_matches legacy_mode_count)
if(NOT legacy_mode_count EQUAL 2)
    message(FATAL_ERROR "Recheck the pinned mbed TLS 2.x diagnostic arguments")
endif()
string(REGEX REPLACE "${legacy_mode_log}" "" ssl_text "${ssl_text}")
file(CONFIGURE OUTPUT "${ssl_overlay}" CONTENT "${ssl_text}" @ONLY)
add_library(ovpn_core STATIC "${ovpn}/client/ovpncli.cpp" "${ovpn}/openvpn/crypto/data_epoch.cpp" "${lz4}/lib/lz4.c")
target_include_directories(ovpn_core PUBLIC "${CMAKE_CURRENT_BINARY_DIR}/overlay" "${ovpn}" "${asio}/asio/include" "${lz4}/lib")
target_compile_definitions(ovpn_core PUBLIC OPENVPN_EXTERNAL_TUN_FACTORY ASIO_STANDALONE USE_ASIO USE_MBEDTLS HAVE_LZ4 OPENVPN_CORE_API_VISIBILITY_HIDDEN _WIN32_WINNT=0x0A00 NOMINMAX WIN32_LEAN_AND_MEAN)
target_compile_options(ovpn_core PUBLIC $<$<COMPILE_LANGUAGE:CXX>:/Zc:__cplusplus;/Zc:preprocessor;/bigobj>)
target_link_libraries(ovpn_core PUBLIC mbedtls mbedx509 mbedcrypto ws2_32 mswsock bcrypt)

add_library(nuvio-openvpn3-win SHARED win_packet_adapter.cpp)
target_link_libraries(nuvio-openvpn3-win PRIVATE ovpn_core)
