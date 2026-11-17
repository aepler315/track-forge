#!/usr/bin/env bash
# Stage the Linux NDK from the repository's git-ignored download cache
# (<repo>/.cache/ffmpeg-build, or $FFMPEG_BUILD_CACHE) into the WSL home, for hosts where the
# NTFS-extracted NDK cannot be executed. Then build with
#   ANDROID_NDK=<printed path> bash run_build_from_cache.sh
set -euo pipefail

FFDIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "${FFDIR}/../../../../../../.." && pwd)"
CACHE="${FFMPEG_BUILD_CACHE:-${REPO}/.cache/ffmpeg-build}"
NDK_ROOT="${HOME}/android/ndk/28.2.13676358"

mkdir -p "${HOME}/android/ndk"

if [[ ! -d "${NDK_ROOT}/toolchains/llvm/prebuilt/linux-x86_64" ]]; then
  echo "Extracting NDK from cache (this takes a few minutes)..."
  tmp="$(mktemp -d)"
  unzip -q "${CACHE}/android-ndk-r28c-linux.zip" -d "${tmp}"
  rm -rf "${NDK_ROOT}"
  mv "${tmp}/android-ndk-r28c" "${NDK_ROOT}"
  rmdir "${tmp}"
fi

ls "${NDK_ROOT}/toolchains/llvm/prebuilt/linux-x86_64/bin" | head -3
echo "export ANDROID_NDK=${NDK_ROOT}"
echo "STAGED_OK"
