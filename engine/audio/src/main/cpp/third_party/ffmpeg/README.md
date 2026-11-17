# FFmpeg (LGPL) for TrackForge

Design plan §2 / Appendix B: FFmpeg 7 **LGPL-only** build ships as its own
`libffmpeg.so` (never statically linked into `libtrackforge_engine.so`).

## Status

| State | Behavior |
|---|---|
| Prebuilts present for `ANDROID_ABI` | `TF_HAVE_FFMPEG` on — full §8.2 matrix via AVIO-on-fd |
| Missing prebuilts | WAV interim decode lane only (PCM float/int) |

| Pin | Value |
|---|---|
| FFmpeg | 7.1.1 release tarball, SHA-256 `733984395e0dbbe5c046abda2dc49a5544e7e0e1e2366bba849222ae9e3a03b1` |
| NDK | r28c = 28.2.13676358, **Linux host** (`toolchains/llvm/prebuilt/linux-x86_64`), clang 19.0.1 (Android 13624864), API 26 |
| ABIs | arm64-v8a, armeabi-v7a, x86_64 (R1-05; x86 is not shipped) |
| ELF | SONAME `libffmpeg.so`, GNU build ID (`--build-id=sha1`), every LOAD aligned 0x4000 on all ABIs, stripped |

## Build prebuilts (WSL / Linux)

The NDK must be the Linux one; Windows NDK host tags do not work from WSL.

```bash
# Uses <repo>/.cache/ffmpeg-build/{android-ndk-r28c, ffmpeg-7.1.1.tar.xz} (git-ignored download
# cache; override with FFMPEG_BUILD_CACHE) and scratch on ext4 (~/.cache/trackforge-ffmpeg).
bash run_build_from_cache.sh                     # all three ABIs
bash run_build_from_cache.sh arm64-v8a           # subset

# Or directly:
ANDROID_NDK=/path/android-ndk-r28c FFMPEG_TARBALL=/path/ffmpeg-7.1.1.tar.xz \
  FFMPEG_WORK=$HOME/ffmpeg-work bash build_android_lgpl.sh
```

`setup_wsl_build_deps.sh` downloads the Linux NDK r28c into `$HOME` when there is no cache.

Outputs:

```
prebuilts/<abi>/libffmpeg.so        tracked; stripped
prebuilts/<abi>/FFMPEG_BUILD.txt    tracked build record: exact configure line, toolchain, build ID
prebuilts/<abi>/COPYING.LGPLv2.1    tracked
prebuilts/<abi>/LICENSE_REPORT.txt  git-ignored; CONFIG_GPL/NONFREE/VERSION3 lines of config.h
prebuilts/<abi>/include/            git-ignored per-ABI header copy
include/                            tracked shared header tree used by CMake
symbols/<abi>/libffmpeg.so          git-ignored unstripped copy (same build ID), see below
```

The script fails unless config.h has `CONFIG_GPL`, `CONFIG_NONFREE` and `CONFIG_VERSION3` all 0,
the SONAME is `libffmpeg.so`, both copies carry the same GNU build ID, every LOAD segment is
16 KB aligned, the configure line has no host-absolute value, and the shipped bytes contain none
of the NDK, scratch, script or `$HOME` paths.

## Configure line (BN-250)

FFmpeg compiles its whole configure line into libavutil; `avutil_configuration()` returns it and
the licence notices screen shows it. So the build names every tool by bare name (the NDK `bin`
directory leads `PATH`), lets the NDK clang driver find its own sysroot, installs with `DESTDIR`
instead of an absolute `--prefix`, and configures out of tree through a relative `src` link so
FFmpeg's inline-header `__FILE__` strings stay relative too. The arm64-v8a line, verbatim:

```
--target-os=android --arch=aarch64 --cpu=armv8-a --enable-cross-compile
--cc=aarch64-linux-android26-clang --cxx=aarch64-linux-android26-clang++ --ar=llvm-ar
--nm=llvm-nm --ranlib=llvm-ranlib --strip=llvm-strip --extra-cflags='-O3 -fPIC'
--extra-ldflags= --extra-libs=-lm <lgpl_features.sh COMMON_CFG>
```

`armeabi-v7a` uses `--arch=arm --cpu=armv7-a`, `armv7a-linux-androideabi26-clang` and
`--extra-cflags='-O3 -fPIC -mfpu=neon -mfloat-abi=softfp'`; `x86_64` uses `--arch=x86_64
--cpu=x86-64` and `x86_64-linux-android26-clang`. Each ABI's exact line is in its
`FFMPEG_BUILD.txt` and is checked against the library by `VendoredArtifactsTest`.

The feature set (`lgpl_features.sh`, shared with the host smoke):

```
--disable-gpl --disable-nonfree --disable-debug --disable-doc --disable-programs
--disable-avdevice --disable-avfilter --disable-swscale --disable-postproc --disable-network
--disable-iconv --disable-zlib --disable-bzlib --disable-lzma --disable-sdl2 --disable-xlib
--disable-everything --enable-avcodec --enable-avformat --enable-avutil --enable-swresample
--enable-protocol=file,fd,pipe
--enable-demuxer=flac,mp3,ogg,mov,wav,aiff,ape,wv,dsf,iff,mpegts,aac
--enable-parser=aac,flac,mpegaudio,vorbis,opus,ac3
--enable-decoder=flac,alac,mp3,mp3float,aac,aac_fixed,vorbis,opus,ape,wavpack
--enable-decoder=pcm_{s16,s24,s32}{le,be},pcm_f32{le,be},pcm_f64{le,be},pcm_u8,pcm_s8
--enable-decoder=pcm_s24le_planar,pcm_s32le_planar,pcm_s16le_planar,pcm_f32le_planar
--enable-decoder=dsd_lsbf,dsd_msbf,dsd_lsbf_planar,dsd_msbf_planar
--enable-bsf=aac_adtstoasc,mp3_header_decompress
--enable-static --disable-shared --enable-pic --disable-asm --disable-x86asm
```

The static libraries are amalgamated with
`clang -shared -Wl,-soname,libffmpeg.so -Wl,--build-id=sha1 -Wl,-z,max-page-size=16384
-Wl,--whole-archive libavformat.a libavcodec.a libswresample.a libavutil.a -Wl,--no-whole-archive
-lm -llog`, then `llvm-strip --strip-unneeded`.

## Symbols (BN-250)

The unstripped link output stays in `symbols/<abi>/libffmpeg.so` (git-ignored, ~2.5 MB each;
FFmpeg is built `--disable-debug`, so it holds the symbol table only). On the machine that built
the prebuilts, `./gradlew :app:packagePrebuiltNativeSymbols` checks each copy's build ID against
the vendored library and writes
`app/build/outputs/native-debug-symbols/prebuilt/prebuilt-native-symbols.zip`
(`<abi>/<so>` plus `BUILD_IDS.txt`, the same layout as AGP's `native-debug-symbols.zip`). Keep
that zip with the release whose `FFMPEG_BUILD.txt` build IDs it lists.

## Host decode smoke

`host_decode_smoke.sh` builds FFmpeg for the Linux host with the same `lgpl_features.sh` plus
`ffprobe` and decodes every frame of the androidTest audio fixtures (`ffprobe -count_frames`).
The Android libraries themselves are exercised by the instrumented suite.

```bash
FFMPEG_TARBALL=.../ffmpeg-7.1.1.tar.xz FFMPEG_WORK=$HOME/ffmpeg-work bash host_decode_smoke.sh
```
