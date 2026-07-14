# FFmpeg (LGPL) for TrackForge

Design plan §2 / Appendix B: FFmpeg 7 **LGPL-only** build ships as its own
`libffmpeg.so` (never statically linked into `libtrackforge_engine.so`).

## Status

Until prebuilts or a source tree are present under this directory, the engine
uses the **WAV interim decode lane** so Oboe can play real PCM while the full
format matrix is wired.

When this folder provides a working `CMakeLists.txt` that sets
`TF_FFMPEG_AVAILABLE=ON`, the top-level engine CMake defines `TF_HAVE_FFMPEG`
and links the `ffmpeg` target.

## Expected layout (prebuilts)

```
third_party/ffmpeg/
  CMakeLists.txt          # provided — detects prebuilts/
  README.md               # this file
  prebuilts/
    arm64-v8a/
      libffmpeg.so
      include/            # libav* headers (optional shared root)
    armeabi-v7a/...
    x86_64/...
    x86/...
  include/                # OR a single multi-ABI include tree
    libavcodec/...
    libavformat/...
    libavutil/...
    libswresample/...
```

Drop matching ABI `.so` files + headers, then rebuild `:engine:audio`.

## Configure sketch (Appendix B)

```
--disable-gpl --disable-everything
--enable-protocol=file,fd,pipe
--enable-demuxer=flac,mp3,ogg,mov,wav,aiff,ape,wv,dsf,iff,mpegts
--enable-decoder=flac,alac,mp3,aac,vorbis,opus,pcm_*,ape,wavpack,dsd_*
--enable-swresample
--enable-shared --disable-static
```

Verify the license report is LGPL (no GPL filters, no libfdk).

## Build note

Cross-compiling FFmpeg for four Android ABIs is intentional out-of-band work
(NDK + msys/WSL on Windows). Prefer checked-in prebuilts under `prebuilts/`
for CI reproducibility; never commit GPL-configured binaries.
