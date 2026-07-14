# FFmpeg (LGPL) for TrackForge

Design plan §2 / Appendix B: FFmpeg 7 **LGPL-only** build ships as its own
`libffmpeg.so` (never statically linked into `libtrackforge_engine.so`).

## Status

| State | Behavior |
|---|---|
| Prebuilts present for `ANDROID_ABI` | `TF_HAVE_FFMPEG` on — full §8.2 matrix via AVIO-on-fd |
| Missing prebuilts | WAV interim decode lane only (PCM float/int) |

## Build prebuilts (Linux / WSL)

Host must be Linux with a **Linux** NDK (`toolchains/llvm/prebuilt/linux-x86_64`).
Windows NDK host tags will not work from WSL.

```bash
# One-time user-local deps (no sudo): nasm + NDK r28c
bash setup_wsl_build_deps.sh
# Script prints: export ANDROID_NDK=...

export ANDROID_NDK=$HOME/android/ndk/28.2.13676358
export PATH=$HOME/tools:$PATH

# All ABIs (arm64-v8a armeabi-v7a x86_64 x86) or pass a subset:
bash build_android_lgpl.sh
# bash build_android_lgpl.sh arm64-v8a x86_64
```

Outputs:

```
prebuilts/<abi>/libffmpeg.so
prebuilts/<abi>/include/libav*/
prebuilts/<abi>/COPYING.LGPLv2.1
prebuilts/<abi>/LICENSE_REPORT.txt
include/          # shared header tree used by CMake
```

Then rebuild `:engine:audio` / `:app`.

## Configure sketch (Appendix B)

Applied by `build_android_lgpl.sh`:

```
--disable-gpl --disable-nonfree --disable-everything
--enable-protocol=file,fd,pipe
--enable-demuxer=flac,mp3,ogg,mov,wav,aiff,ape,wv,dsf,iff,mpegts,aac,m4a
--enable-decoder=flac,alac,mp3,aac,vorbis,opus,pcm_*,ape,wavpack,dsd_*
--enable-swresample
--enable-static → amalgamated into libffmpeg.so
```

Verify `LICENSE_REPORT.txt` shows no GPL/nonfree.

## Layout

```
third_party/ffmpeg/
  CMakeLists.txt
  README.md
  build_android_lgpl.sh
  setup_wsl_build_deps.sh
  include/                  # after build
  prebuilts/
    arm64-v8a/libffmpeg.so
    armeabi-v7a/...
    x86_64/...
    x86/...
```

Gradle packages `prebuilts/` as `jniLibs` so `libffmpeg.so` is in the APK/AAR.

## Binary size / VCS

`libffmpeg.so` is large (~5–15 MB per ABI). Prefer Git LFS or a release
artifact download if the repo must stay small; the engine builds without it.
