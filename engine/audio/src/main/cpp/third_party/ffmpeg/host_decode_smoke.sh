#!/usr/bin/env bash
# Host-side decode smoke for the FFmpeg LGPL feature set (BN-250).
#
# Builds FFmpeg 7.1.1 for the Linux host with exactly the Android COMMON_CFG feature set
# (lgpl_features.sh) plus ffprobe, then fully decodes every audio fixture given on the command
# line (default: the androidTest tag corpus) with `ffprobe -count_frames`. A file passes when
# ffprobe exits 0, prints no error-level message and reads at least one audio frame.
#
# This proves the configured demuxers, parsers and decoders work on real bitstreams. The Android
# libffmpeg.so itself is checked on a device by the instrumented suite (Emulator stage).
#
# Usage (Linux/WSL with gcc + make):
#   FFMPEG_TARBALL=/path/ffmpeg-7.1.1.tar.xz FFMPEG_WORK=$HOME/ffmpeg-work bash host_decode_smoke.sh [file ...]
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "${SCRIPT_DIR}/../../../../../../.." && pwd)"
FFMPEG_VERSION="7.1.1"
FFMPEG_SHA256="733984395e0dbbe5c046abda2dc49a5544e7e0e1e2366bba849222ae9e3a03b1"
WORK="${FFMPEG_WORK:-${SCRIPT_DIR}}"
TARBALL="${FFMPEG_TARBALL:-${WORK}/.src/ffmpeg-${FFMPEG_VERSION}.tar.xz}"
JOBS="${JOBS:-$(nproc 2>/dev/null || echo 4)}"

if [[ "$(sha256sum "${TARBALL}" | cut -d' ' -f1)" != "${FFMPEG_SHA256}" ]]; then
  echo "ERROR: ${TARBALL} missing or not the pinned FFmpeg ${FFMPEG_VERSION} tarball" >&2
  exit 1
fi

# shellcheck source=lgpl_features.sh
source "${SCRIPT_DIR}/lgpl_features.sh"

SRC_DIR="${WORK}/.src-host/ffmpeg-${FFMPEG_VERSION}"
BUILD_DIR="${WORK}/.build/host"
if [[ ! -x "${BUILD_DIR}/ffprobe" ]]; then
  rm -rf "${SRC_DIR}" "${BUILD_DIR}"
  mkdir -p "$(dirname "${SRC_DIR}")" "${BUILD_DIR}"
  tar -C "$(dirname "${SRC_DIR}")" -xf "${TARBALL}"
  pushd "${BUILD_DIR}" >/dev/null
  # Same features; only the program switch differs (ffprobe needs avcodec + avformat only).
  "${SRC_DIR}/configure" "${COMMON_CFG[@]}" --enable-ffprobe
  for flag in CONFIG_GPL CONFIG_NONFREE CONFIG_VERSION3; do
    grep -q "^#define ${flag} 0$" config.h || { echo "ERROR: host build ${flag} != 0" >&2; exit 1; }
  done
  make -j"${JOBS}" ffprobe
  popd >/dev/null
fi
FFPROBE="${BUILD_DIR}/ffprobe"

FILES=("$@")
if [[ ${#FILES[@]} -eq 0 ]]; then
  mapfile -t FILES < <(find "${REPO}/engine/audio/src/androidTest/assets" -type f \
    \( -name '*.flac' -o -name '*.mp3' -o -name '*.m4a' -o -name '*.ogg' -o -name '*.opus' \
       -o -name '*.wav' -o -name '*.aiff' -o -name '*.ape' -o -name '*.wv' -o -name '*.dsf' \) | sort)
fi
if [[ ${#FILES[@]} -eq 0 ]]; then
  echo "ERROR: no audio fixtures found" >&2
  exit 1
fi

fail=0
for f in "${FILES[@]}"; do
  err="$(mktemp)"
  if out="$("${FFPROBE}" -v error -count_frames -select_streams a:0 \
      -show_entries stream=codec_name,sample_rate,channels,nb_read_frames \
      -show_entries format=format_name -of compact=p=0 "${f}" 2>"${err}")" \
     && [[ ! -s "${err}" ]] \
     && frames="$(sed -n 's/.*nb_read_frames=\([0-9]*\).*/\1/p' <<<"${out}" | head -1)" \
     && [[ -n "${frames}" && "${frames}" -gt 0 ]]; then
    echo "PASS $(basename "${f}"): $(tr '\n' ' ' <<<"${out}")"
  else
    echo "FAIL $(basename "${f}"): ${out:-} $(cat "${err}")"
    fail=1
  fi
  rm -f "${err}"
done
exit "${fail}"
