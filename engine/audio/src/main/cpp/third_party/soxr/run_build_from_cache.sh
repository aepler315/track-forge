#!/usr/bin/env bash
set -euo pipefail

CACHE="/mnt/c/Users/aeple/Development/midi-music/track-forge/.cache/ffmpeg-build"
FFDIR="/mnt/c/Users/aeple/Development/midi-music/track-forge/engine/audio/src/main/cpp/third_party/soxr"
export ANDROID_NDK="${CACHE}/android-ndk-r28c"

# Portable cmake
if [[ ! -x "${HOME}/tools/cmake/bin/cmake" ]]; then
  mkdir -p "${HOME}/tools"
  tar -C "${HOME}/tools" -xzf "${CACHE}/cmake-3.30.5-linux-x86_64.tar.gz"
  rm -rf "${HOME}/tools/cmake"
  mv "${HOME}/tools/cmake-3.30.5-linux-x86_64" "${HOME}/tools/cmake"
fi
export PATH="${HOME}/tools/cmake/bin:${PATH}"

chmod -R a+x "${ANDROID_NDK}/toolchains/llvm/prebuilt/linux-x86_64/bin" 2>/dev/null || true

cd "${FFDIR}"
chmod +x build_android_lgpl.sh
if [[ $# -eq 0 ]]; then
  set -- arm64-v8a armeabi-v7a x86_64  # R1-05: x86 is not shipped
fi
./build_android_lgpl.sh "$@"
