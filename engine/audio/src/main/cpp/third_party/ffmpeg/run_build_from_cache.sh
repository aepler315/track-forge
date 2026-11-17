#!/usr/bin/env bash
# Build LGPL libffmpeg.so from WSL using the Linux NDK r28c and the FFmpeg tarball kept in the
# repository's git-ignored download cache (<repo>/.cache/ffmpeg-build, or $FFMPEG_BUILD_CACHE).
# Scratch goes to an ext4 directory ($FFMPEG_WORK, default ~/.cache/trackforge-ffmpeg) because
# building on a /mnt drive is several times slower. Only prebuilts/ and symbols/ are written here.
set -euo pipefail

FFDIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "${FFDIR}/../../../../../../.." && pwd)"
CACHE="${FFMPEG_BUILD_CACHE:-${REPO}/.cache/ffmpeg-build}"
export ANDROID_NDK="${ANDROID_NDK:-${CACHE}/android-ndk-r28c}"
export FFMPEG_TARBALL="${FFMPEG_TARBALL:-${CACHE}/ffmpeg-7.1.1.tar.xz}"
export FFMPEG_WORK="${FFMPEG_WORK:-${HOME}/.cache/trackforge-ffmpeg}"

BIN="${ANDROID_NDK}/toolchains/llvm/prebuilt/linux-x86_64/bin"
if [[ ! -x "${BIN}/clang" ]]; then
  echo "ERROR: cannot execute ${BIN}/clang; extract android-ndk-r28c-linux.zip to ext4 if NTFS blocks +x" >&2
  exit 1
fi

echo "ANDROID_NDK=${ANDROID_NDK}"
echo "FFMPEG_TARBALL=${FFMPEG_TARBALL}"
echo "FFMPEG_WORK=${FFMPEG_WORK}"
bash "${FFDIR}/build_android_lgpl.sh" "$@"
