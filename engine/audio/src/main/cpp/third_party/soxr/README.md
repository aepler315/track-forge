# libsoxr (LGPL) for TrackForge

Design plan §2 / §8.1 / §8.6: per-lane sample-rate conversion ships as its own
`libsoxr.so` (never statically linked into `libtrackforge_engine.so`).

Quality mapping (settings §19.4 resampler):

| UI | soxr recipe |
|---|---|
| Fast | `SOXR_QQ` |
| Balanced (default) | `SOXR_MQ` |
| Audiophile | `SOXR_VHQ` |

## Build prebuilts

Requires the same Linux NDK used for FFmpeg (see `../ffmpeg/README.md`).

```bash
# After FFmpeg cache is staged:
export ANDROID_NDK=/mnt/c/Users/aeple/Development/midi-music/track-forge/.cache/ffmpeg-build/android-ndk-r28c

bash build_android_lgpl.sh            # all ABIs
# bash build_android_lgpl.sh arm64-v8a x86_64
```

Outputs:

```
prebuilts/<abi>/libsoxr.so
include/soxr.h (+ soxr-config.h bits as needed)
```

## Layout

```
third_party/soxr/
  CMakeLists.txt
  README.md
  build_android_lgpl.sh
  include/
  prebuilts/<abi>/libsoxr.so
```
