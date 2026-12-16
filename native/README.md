# Native MP3 encoder (LAME) for Audio Editor

Real Save-as-MP3: Android has no MP3 encoder, so LAME 3.100
(libmp3lame, encoder only, unmodified) is statically linked into one
JNI library.

## Files
- `lib/arm64-v8a/libmp3enc.so` — stripped arm64 (AArch64, API 24+,
  16 KB page aligned), 235,488 bytes. Package it as
  `lib/arm64-v8a/libmp3enc.so` in the APK. Note: arm64 only — 32-bit
  devices would need an armeabi-v7a build (same script, different
  clang target) or a fallback.
- `jni/mp3enc.c` — JNI wrapper + shared core `mp3enc_encode_pcm`.
- `jni/config.h` — minimal hand-written LAME config.h (no NASM/SSE/
  decoder; mpglib_interface.c compiles empty).
- `build-native.sh` — rebuilds the .so with NDK 23.1.7779620
  (`aarch64-linux-android24-clang -O2 -fPIC -shared`, then llvm-strip).
- `lame-src/lame-3.100.tar.gz` — upstream tarball from SourceForge,
  SHA-256 `ddfe36cab873794038ae2c1210557ad34857a4b6bdc515785d1da9e175b1da1e`
  (matches Ubuntu/HandBrake published checksum), plus extracted tree.
- `LICENSE-LAME.txt` — LAME COPYING (GNU Library GPL v2 or later).
- `host-test/` — host CLI + synthetic-sine MP3s used for verification.

## Java integration
```java
package com.lyly.audioeditor;
public final class Mp3Encoder {
    static { System.loadLibrary("mp3enc"); }
    // interleavedPcm: 16-bit PCM L,R,L,R.. (stereo) or plain (mono)
    // channels 1|2, sampleRate 8000..48000, bitrateKbps CBR (clamped 8..320, <=0 = 128)
    // returns 0 ok; -1 bad args, -2 open failed, -3/-4 LAME init,
    // -5 encode, -6 write, -7 flush, -8 JNI access. Partial file removed on error.
    public static native int nativeEncode(short[] interleavedPcm, int channels,
            int sampleRate, int bitrateKbps, String outPath);
}
```
Encoding is CBR, joint stereo (mono for 1 channel), LAME quality 2,
Xing/LAME tag written and fixed up (`lame_mp3_tags_fid`), no ID3.
Call it off the UI thread for long files.

## License note (LGPL)
LAME is LGPL v2-or-later: shipping the .so is fine provided the app
acknowledges LAME (link www.mp3dev.org), includes the license text
(`LICENSE-LAME.txt`), and LAME source is available — the unmodified
tarball is kept in `lame-src/`; any modifications to LAME itself
(none made) would have to be released under LGPL. The wrapper code
in `jni/` is the app's own.

## Verification (host, same sources + same core)
`host-test/mp3enc_host_test` (gcc, `-DMP3ENC_NO_JNI`) encoded a
440 Hz sine: stereo 44.1 kHz/128 kbps/2 s and mono 44.1 kHz/64 kbps/1 s.
ffprobe: codec mp3, exact durations 2.000/1.000 s; first bytes
`ff fb 90 64` / `ff fb 50 c4` (MPEG-1 Layer III sync); ffmpeg decodes
cleanly, mean volume -9.5 dB. Not yet run on a real arm64 device.
