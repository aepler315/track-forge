#!/usr/bin/env bash
set -euo pipefail

# Paths derive from this script's location (BN-250 removed the hard-coded owner paths).
FFDIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "${FFDIR}/../../../../../../.." && pwd)"
CACHE="${FFMPEG_BUILD_CACHE:-${REPO}/.cache/ffmpeg-build}"
export ANDROID_NDK="${ANDROID_NDK:-${CACHE}/android-ndk-r28c}"
export SOXR_TARBALL="${SOXR_TARBALL:-${CACHE}/soxr-0.1.3.tar.gz}"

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
