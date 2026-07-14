#!/usr/bin/env bash
# Stage NDK + FFmpeg source from Windows-downloaded cache into WSL home / project.
set -euo pipefail

CACHE="/mnt/c/Users/aeple/Development/midi-music/track-forge/.cache/ffmpeg-build"
FFDIR="/mnt/c/Users/aeple/Development/midi-music/track-forge/engine/audio/src/main/cpp/third_party/ffmpeg"
NDK_ROOT="${HOME}/android/ndk/28.2.13676358"

mkdir -p "${HOME}/android/ndk" "${FFDIR}/.src"

if [[ ! -d "${NDK_ROOT}/toolchains/llvm/prebuilt/linux-x86_64" ]]; then
  echo "Extracting NDK from cache (this takes a few minutes)..."
  cd /tmp
  rm -rf android-ndk-r28c
  unzip -q "${CACHE}/android-ndk-r28c-linux.zip"
  rm -rf "${NDK_ROOT}"
  mv android-ndk-r28c "${NDK_ROOT}"
fi

ls "${NDK_ROOT}/toolchains/llvm/prebuilt/linux-x86_64/bin" | head -3

cp -f "${CACHE}/ffmpeg-7.1.1.tar.xz" "${FFDIR}/.src/ffmpeg-7.1.1.tar.xz"
echo "export ANDROID_NDK=${NDK_ROOT}"
echo "STAGED_OK"
