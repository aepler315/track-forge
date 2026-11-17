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

`build_android_lgpl.sh` builds soxr 0.1.3 (tarball pinned by SHA-256, never downloaded) with
NDK 28.2.13676358 for arm64-v8a, armeabi-v7a and x86_64. It works from Git Bash on Windows.

```bash
ANDROID_NDK=<sdk>/ndk/28.2.13676358 SOXR_TARBALL=<path>/soxr-0.1.3.tar.gz bash build_android_lgpl.sh
```

SIMD (§2 [R2-17], [RB-10], BN-190):
- `patches/changes.diff` adds AArch64 NEON to upstream soxr, which only knew `__arm__`.
- `WITH_CR32=OFF` drops the scalar single-precision engine, so Fast (QQ) and Balanced (MQ)
  always run `cr32s` (NEON or SSE). Audiophile (VHQ) stays scalar double by design (A-076).
- The script fails unless `soxr-config.h` has `WITH_CR32S 1` and `WITH_CR32 0`, and records the
  flags in `prebuilts/<abi>/SOXR_BUILD.txt`. `:app:verify<Variant>NativePackaging` re-checks that file and
  the engine names compiled into each packaged `libsoxr.so`.

## Layout

```
third_party/soxr/
  CMakeLists.txt
  README.md
  build_android_lgpl.sh
  include/
  patches/changes.diff
  prebuilts/<abi>/libsoxr.so
  prebuilts/<abi>/SOXR_BUILD.txt
```
