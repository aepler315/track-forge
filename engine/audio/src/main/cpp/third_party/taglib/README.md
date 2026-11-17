# TagLib 2 (LGPL-2.1 / MPL-1.1) for TrackForge

Design plan §2 / §5 / §15: scan-time tag reading goes through TagLib 2, shipped as its own
`libtag.so`. It is never statically linked into a TrackForge library. The JNI reader
`libtrackforge_tags.so` (`../../tags/`) carries only `DT_NEEDED libtag.so`, and
`libtrackforge_engine.so` does not depend on TagLib at all.

| Pin | Value |
|---|---|
| TagLib | 2.1.1 release tarball (utfcpp bundled) |
| SHA-256 | `3716d31f7c83cbf17b67c8cf44dd82b2a2f17e6780472287a16823e70305ddba` |
| NDK | 28.2.13676358 (r28c), `android.toolchain.cmake`, API 26, `c++_shared` |
| ABIs | arm64-v8a, armeabi-v7a, x86_64 (all of `:engine:audio` abiFilters; x86 dropped by BN-192) |
| Options | shared, hidden visibility, `WITH_ZLIB=OFF`, no bindings/tests/examples |
| ELF gates | SONAME exactly `libtag.so`; every LOAD segment aligned 0x4000 (16 KB pages) |

`WITH_ZLIB=OFF` means compressed ID3v2 frames (the ID3v2.4 `c` flag, very rare in
practice) are skipped. Every other frame reads normally.

## Rebuild the prebuilts

Run this from Git Bash on Windows, or from a Linux or macOS shell, with CMake and Ninja on PATH:

```bash
export ANDROID_NDK="$LOCALAPPDATA/Android/Sdk/ndk/28.2.13676358"   # or your SDK path
bash build_android_lgpl.sh                 # all four ABIs
# bash build_android_lgpl.sh arm64-v8a     # subset
```

The script downloads the tarball and checks it against the pinned SHA-256. It also accepts
a tarball that is already in `.src/`. It fails when the NDK revision, the SONAME or the
16 KB alignment does not match.

Outputs (tracked):

```
prebuilts/<abi>/libtag.so
prebuilts/<abi>/COPYING.LGPL
prebuilts/<abi>/COPYING.MPL
include/taglib/*.h
```

`.src/` and `.build/` are scratch and git-ignored.
