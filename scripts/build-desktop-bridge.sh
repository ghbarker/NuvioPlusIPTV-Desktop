#!/usr/bin/env bash
# Host build adapted from NuvioMedia/NuvioDesktop and tacodong/NuvioPlusIPTV-Desktop.
# See docs/desktop-credits.md. Only the native library for this host is built.
set -euo pipefail
platform=$1 jdk=$2 src=$3 out=$4
mkdir -p "$(dirname "$out")"
if [[ "$platform" == linux ]]; then
    flags=$(pkg-config --cflags --libs mpv webkit2gtk-4.1 gtk+-3.0 x11 xcomposite xext)
    c++ -std=c++17 -shared -fPIC -O2 -I"$jdk/include" -I"$jdk/include/linux" "$src" -o "$out" $flags -lpthread
elif [[ "$platform" == macos ]]; then
    flags=$(pkg-config --cflags --libs mpv)
    xcrun clang++ -std=c++17 -dynamiclib -fobjc-arc -ObjC++ -O2 \
        -I"$jdk/include" -I"$jdk/include/darwin" "$src" -o "$out" $flags \
        -framework UniformTypeIdentifiers -framework AppKit -framework IOKit -framework OpenGL \
        -framework QuartzCore -framework WebKit -framework Metal -framework Security -framework MediaPlayer
else
    exit 2
fi
test -s "$out"
