#!/usr/bin/env bash
# Build LGPL libffmpeg.so using Windows-extracted NDK/FFmpeg under .cache.
set -euo pipefail

CACHE="/mnt/c/Users/aeple/Development/midi-music/track-forge/.cache/ffmpeg-build"
FFDIR="/mnt/c/Users/aeple/Development/midi-music/track-forge/engine/audio/src/main/cpp/third_party/ffmpeg"
export ANDROID_NDK="${CACHE}/android-ndk-r28c"

if [[ ! -d "${ANDROID_NDK}/toolchains/llvm/prebuilt/linux-x86_64" ]]; then
  echo "ERROR: NDK not found at ${ANDROID_NDK}" >&2
  exit 1
fi

# Ensure clang is executable (NTFS extract often drops +x).
BIN="${ANDROID_NDK}/toolchains/llvm/prebuilt/linux-x86_64/bin"
chmod -R a+x "${BIN}" 2>/dev/null || true
if [[ ! -x "${BIN}/clang" ]]; then
  # Last resort: invoke via bash won't work for shebang; try fixing one file
  chmod a+x "${BIN}/"* 2>/dev/null || true
fi
if [[ ! -x "${BIN}/clang" ]]; then
  echo "ERROR: cannot execute ${BIN}/clang — copy NDK to ext4 \$HOME if NTFS blocks +x" >&2
  ls -la "${BIN}/clang" || true
  exit 1
fi

if [[ ! -f "${FFDIR}/.src/ffmpeg-7.1.1/configure" ]]; then
  mkdir -p "${FFDIR}/.src"
  tar -C "${FFDIR}/.src" -xf "${CACHE}/ffmpeg-7.1.1.tar.xz"
fi

export PATH="${HOME}/tools:${PATH}"
cd "${FFDIR}"
chmod +x build_android_lgpl.sh

if [[ $# -eq 0 ]]; then
  set -- arm64-v8a x86_64
fi

echo "ANDROID_NDK=${ANDROID_NDK}"
./build_android_lgpl.sh "$@"
