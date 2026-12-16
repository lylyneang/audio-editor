#!/bin/sh
# Build libmp3enc.so (LAME 3.100 encoder + JNI wrapper) for arm64-v8a.
# Run from anywhere; paths are relative to this script.
set -e
cd "$(dirname "$0")"
NDK="${ANDROID_NDK:-$HOME/Android/Sdk/ndk/23.1.7779620}"
BIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
CC="$BIN/aarch64-linux-android24-clang"
SRC=lame-src/lame-3.100/libmp3lame
mkdir -p lib/arm64-v8a
# Source list = libmp3lame_la_SOURCES in lame-3.100/libmp3lame/Makefile.am
"$CC" -O2 -fPIC -shared -DHAVE_CONFIG_H -Wl,-z,max-page-size=16384 \
  -I jni -I lame-src/lame-3.100/include -I "$SRC" \
  jni/mp3enc.c \
  "$SRC/VbrTag.c" "$SRC/bitstream.c" "$SRC/encoder.c" "$SRC/fft.c" \
  "$SRC/gain_analysis.c" "$SRC/id3tag.c" "$SRC/lame.c" "$SRC/newmdct.c" \
  "$SRC/presets.c" "$SRC/psymodel.c" "$SRC/quantize.c" \
  "$SRC/quantize_pvt.c" "$SRC/reservoir.c" "$SRC/set_get.c" \
  "$SRC/tables.c" "$SRC/takehiro.c" "$SRC/util.c" "$SRC/vbrquantize.c" \
  "$SRC/version.c" "$SRC/mpglib_interface.c" \
  -o lib/arm64-v8a/libmp3enc.so -lm
"$BIN/llvm-strip" lib/arm64-v8a/libmp3enc.so
ls -l lib/arm64-v8a/libmp3enc.so
