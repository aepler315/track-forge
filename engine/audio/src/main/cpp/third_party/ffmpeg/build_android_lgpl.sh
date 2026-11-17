#!/usr/bin/env bash
# Build FFmpeg 7 LGPL-only shared amalgamation for Android ABIs (Appendix B).
#
# Output (per ABI):
#   prebuilts/<abi>/libffmpeg.so        stripped, SONAME libffmpeg.so, GNU build ID (sha1),
#                                       every LOAD segment aligned 0x4000 (16 KB pages)
#   prebuilts/<abi>/FFMPEG_BUILD.txt    build record: exact configure line, toolchain, build ID
#   prebuilts/<abi>/COPYING.LGPLv2.1
#   symbols/<abi>/libffmpeg.so          unstripped copy (same build ID; git-ignored). Archived by
#                                       `:app:packagePrebuiltNativeSymbols` (BN-250).
# Shared multi-ABI headers also copied to third_party/ffmpeg/include/
#
# Usage (from WSL or Linux with a Linux-host NDK r28c):
#   export ANDROID_NDK=/path/to/android-ndk-r28c   # linux-x86_64 host prebuilt required
#   export FFMPEG_TARBALL=/path/to/ffmpeg-7.1.1.tar.xz   # optional; else .src/ or download
#   export FFMPEG_WORK=$HOME/ffmpeg-work           # optional scratch (ext4 is much faster than /mnt)
#   ./build_android_lgpl.sh                        # all shipped ABIs
#   ./build_android_lgpl.sh arm64-v8a x86_64
#
# License: --disable-gpl --disable-nonfree; ships as separate libffmpeg.so (§2).
#
# Host paths (BN-250): FFmpeg embeds its whole configure line in libavutil
# (avutil_configuration(), shown on the licence notices screen). The line therefore names the
# tools by bare name (the NDK bin dir goes on PATH), lets the NDK clang driver find its own
# sysroot, and installs with DESTDIR instead of an absolute --prefix. The script fails if any
# configure value, or any string in the shipped library, is a host-absolute path.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
FFMPEG_VERSION="7.1.1"
FFMPEG_SHA256="733984395e0dbbe5c046abda2dc49a5544e7e0e1e2366bba849222ae9e3a03b1"
API_LEVEL="${API_LEVEL:-26}"
EXPECTED_NDK="28.2.13676358"
JOBS="${JOBS:-$(nproc 2>/dev/null || echo 4)}"

NDK="${ANDROID_NDK:-${ANDROID_NDK_HOME:-}}"
if [[ -z "${NDK}" ]]; then
  echo "ERROR: set ANDROID_NDK to a Linux-host NDK ${EXPECTED_NDK} root (toolchains/llvm/prebuilt/linux-x86_64)." >&2
  exit 1
fi
NDK_REV="$(sed -n 's/^Pkg.Revision *= *//p' "${NDK}/source.properties" | tr -d '\r')"
if [[ "${NDK_REV}" != "${EXPECTED_NDK}" ]]; then
  echo "ERROR: NDK ${NDK_REV:-unknown} at ${NDK}; this build is pinned to ${EXPECTED_NDK}" >&2
  exit 1
fi
HOST_TAG="linux-x86_64"
TOOLCHAIN="${NDK}/toolchains/llvm/prebuilt/${HOST_TAG}"
if [[ ! -d "${TOOLCHAIN}" ]]; then
  echo "ERROR: missing ${TOOLCHAIN}" >&2
  echo "This script must run on Linux/WSL against a Linux NDK, not the Windows host prebuilt." >&2
  exit 1
fi
# Tools are passed to configure by bare name, so their directory leads PATH.
export PATH="${TOOLCHAIN}/bin:${PATH}"
READELF="llvm-readelf"
STRIP="llvm-strip"

WORK="${FFMPEG_WORK:-${SCRIPT_DIR}}"
SRC_ROOT="${WORK}/.src"
BUILD_ROOT="${WORK}/.build"
OUT_ROOT="${SCRIPT_DIR}/prebuilts"
SYM_ROOT="${SCRIPT_DIR}/symbols"
SRC_DIR="${SRC_ROOT}/ffmpeg-${FFMPEG_VERSION}"
TARBALL="${FFMPEG_TARBALL:-${SRC_ROOT}/ffmpeg-${FFMPEG_VERSION}.tar.xz}"
URL="https://ffmpeg.org/releases/ffmpeg-${FFMPEG_VERSION}.tar.xz"

mkdir -p "${SRC_ROOT}" "${BUILD_ROOT}" "${OUT_ROOT}" "${SYM_ROOT}"

if [[ ! -f "${TARBALL}" ]]; then
  echo "==> Fetching FFmpeg ${FFMPEG_VERSION}"
  curl -L --fail -o "${TARBALL}" "${URL}"
fi
ACTUAL_SHA="$(sha256sum "${TARBALL}" | cut -d' ' -f1)"
if [[ "${ACTUAL_SHA}" != "${FFMPEG_SHA256}" ]]; then
  echo "ERROR: ${TARBALL} sha256 ${ACTUAL_SHA} != pinned ${FFMPEG_SHA256}" >&2
  exit 1
fi
# Always start from a pristine tree.
rm -rf "${SRC_DIR}"
tar -C "${SRC_ROOT}" -xf "${TARBALL}"

# Appendix B feature set: COMMON_CFG (shared with host_decode_smoke.sh).
# shellcheck source=lgpl_features.sh
source "${SCRIPT_DIR}/lgpl_features.sh"

# Linker flags of the amalgamation link (not part of the configure line):
# GNU build ID for crash symbolication (RB-06) and 16 KB pages on every ABI (RB-08).
AMALGAMATION_LDFLAGS=(-Wl,--build-id=sha1 -Wl,-z,max-page-size=16384)

# Host-absolute path patterns that must never reach the shipped library (BN-250).
host_path_patterns() {
  printf '%s\n' "${NDK}" "${WORK}" "${SCRIPT_DIR}" "${HOME}" "/mnt/" "/home/" "/Users/"
}

configure_abi() {
  local abi="$1"
  case "${abi}" in
    arm64-v8a)
      ARCH=aarch64
      CPU=armv8-a
      TRIPLE=aarch64-linux-android
      EXTRA_CFLAGS="-O3 -fPIC"
      ;;
    armeabi-v7a)
      ARCH=arm
      CPU=armv7-a
      TRIPLE=armv7a-linux-androideabi
      EXTRA_CFLAGS="-O3 -fPIC -mfpu=neon -mfloat-abi=softfp"
      ;;
    x86_64)
      ARCH=x86_64
      CPU=x86-64
      TRIPLE=x86_64-linux-android
      EXTRA_CFLAGS="-O3 -fPIC"
      ;;
    *)
      echo "Unknown or unshipped ABI: ${abi} (R1-05: arm64-v8a, armeabi-v7a, x86_64)" >&2
      return 1
      ;;
  esac
  EXTRA_LDFLAGS=""

  local CC="${TRIPLE}${API_LEVEL}-clang"
  local CXX="${TRIPLE}${API_LEVEL}-clang++"
  if ! command -v "${CC}" >/dev/null; then
    echo "ERROR: compiler not found on PATH: ${CC}" >&2
    return 1
  fi

  local build_dir="${BUILD_ROOT}/${abi}"
  local stage="${build_dir}/stage"
  rm -rf "${build_dir}"
  mkdir -p "${build_dir}"
  pushd "${build_dir}" >/dev/null

  echo "==> Configuring FFmpeg for ${abi} (${TRIPLE})"
  # Out-of-tree build through a relative `src` link: configure then uses SRC_PATH=src, so the
  # __FILE__ strings of FFmpeg's inline-header asserts stay relative (no host path, BN-250).
  ln -s "${SRC_DIR}" src
  ./src/configure \
    --target-os=android \
    --arch="${ARCH}" \
    --cpu="${CPU}" \
    --enable-cross-compile \
    --cc="${CC}" \
    --cxx="${CXX}" \
    --ar=llvm-ar \
    --nm=llvm-nm \
    --ranlib=llvm-ranlib \
    --strip=llvm-strip \
    --extra-cflags="${EXTRA_CFLAGS}" \
    --extra-ldflags="${EXTRA_LDFLAGS}" \
    --extra-libs="-lm" \
    "${COMMON_CFG[@]}"

  # Licence gate (§2 [R2-11], [RB-03], BN-191; replaces the old `|| true` report of BN-014):
  # config.h must say CONFIG_GPL = CONFIG_NONFREE = CONFIG_VERSION3 = 0, or the build fails.
  local config_h="${build_dir}/config.h"
  if [[ ! -f "${config_h}" ]]; then
    echo "ERROR: ${config_h} missing; cannot verify the FFmpeg licence" >&2
    exit 1
  fi
  local flag value
  for flag in CONFIG_GPL CONFIG_NONFREE CONFIG_VERSION3; do
    value="$(sed -n "s/^#define ${flag} \([0-9]\)$/\1/p" "${config_h}")"
    if [[ "${value}" != "0" ]]; then
      echo "ERROR: ${abi} FFmpeg ${flag}=${value:-missing}; the build must be LGPL-2.1-or-later only" >&2
      exit 1
    fi
  done
  local configuration
  configuration="$(sed -n 's/^#define FFMPEG_CONFIGURATION "\(.*\)"$/\1/p' "${config_h}")"
  # Host-path gate on the configure line (BN-250): no value may be an absolute path.
  if grep -Eq '(^| )--[a-z0-9-]+=['"'"'"]?(/|[A-Za-z]:[\\/])' <<<"${configuration}"; then
    echo "ERROR: ${abi} FFmpeg configure line carries a host-absolute path:" >&2
    echo "${configuration}" >&2
    exit 1
  fi

  echo "==> Building ${abi}"
  make -j"${JOBS}"
  make install DESTDIR="${stage}"
  local libdir incdir
  libdir="$(dirname "$(find "${stage}" -name libavutil.a | head -1)")"
  incdir="$(dirname "$(find "${stage}" -type d -name libavutil -path '*/include/*' | head -1)")"

  # Amalgamate static libs into one LGPL shared object (libffmpeg.so).
  local out_dir="${OUT_ROOT}/${abi}"
  local sym_dir="${SYM_ROOT}/${abi}"
  mkdir -p "${out_dir}" "${sym_dir}"
  echo "==> Linking amalgamated libffmpeg.so for ${abi}"
  "${CC}" -shared -Wl,-soname,libffmpeg.so \
    "${AMALGAMATION_LDFLAGS[@]}" \
    -o "${sym_dir}/libffmpeg.so" \
    -Wl,--whole-archive \
    "${libdir}/libavformat.a" \
    "${libdir}/libavcodec.a" \
    "${libdir}/libswresample.a" \
    "${libdir}/libavutil.a" \
    -Wl,--no-whole-archive \
    -lm -llog

  # Ship the stripped copy; keep the unstripped one (same build ID) for the symbols archive.
  cp -f "${sym_dir}/libffmpeg.so" "${out_dir}/libffmpeg.so"
  "${STRIP}" --strip-unneeded "${out_dir}/libffmpeg.so"

  # ELF gates: SONAME, GNU build ID (identical in both copies), 16 KB LOAD alignment.
  local soname build_id sym_build_id
  soname="$("${READELF}" -d "${out_dir}/libffmpeg.so" | sed -n 's/.*(SONAME).*\[\(.*\)\].*/\1/p')"
  if [[ "${soname}" != "libffmpeg.so" ]]; then
    echo "ERROR: ${abi} SONAME is '${soname}', expected libffmpeg.so" >&2
    exit 1
  fi
  build_id="$("${READELF}" -n "${out_dir}/libffmpeg.so" | sed -n 's/.*Build ID: *\([0-9a-f]*\).*/\1/p' | head -1)"
  sym_build_id="$("${READELF}" -n "${sym_dir}/libffmpeg.so" | sed -n 's/.*Build ID: *\([0-9a-f]*\).*/\1/p' | head -1)"
  if [[ -z "${build_id}" || "${build_id}" != "${sym_build_id}" ]]; then
    echo "ERROR: ${abi} libffmpeg.so build ID '${build_id}' missing or != unstripped '${sym_build_id}'" >&2
    exit 1
  fi
  if "${READELF}" -lW "${out_dir}/libffmpeg.so" | awk '$1=="LOAD"{print $NF}' | grep -qv '^0x4000$'; then
    echo "ERROR: ${abi} libffmpeg.so has a LOAD segment not aligned to 16 KB" >&2
    "${READELF}" -lW "${out_dir}/libffmpeg.so" | grep LOAD >&2
    exit 1
  fi
  # Host-path gate on the shipped bytes (BN-250).
  local pattern
  while IFS= read -r pattern; do
    if grep -aqF -- "${pattern}" "${out_dir}/libffmpeg.so"; then
      echo "ERROR: ${abi} libffmpeg.so contains the host path '${pattern}'" >&2
      grep -aoF -- "${pattern}" "${out_dir}/libffmpeg.so" | head -3 >&2
      exit 1
    fi
  done < <(host_path_patterns)

  # Headers (ABI-identical; keep a copy per ABI and a shared tree; git-ignored per ABI).
  rm -rf "${out_dir}/include"
  cp -a "${incdir}" "${out_dir}/include"

  grep -E '^#define (CONFIG_GPL|CONFIG_NONFREE|CONFIG_VERSION3|FFMPEG_LICENSE|FFMPEG_CONFIGURATION) ' \
    "${config_h}" > "${out_dir}/LICENSE_REPORT.txt"
  cp "${SRC_DIR}/COPYING.LGPLv2.1" "${out_dir}/COPYING.LGPLv2.1"

  # Tracked build record (BN-250): exact configure line and toolchain, read by reviewers and
  # cross-checked against the embedded configure line by VendoredArtifactsTest.
  {
    echo "# Written by build_android_lgpl.sh (BN-250). configure= is FFMPEG_CONFIGURATION verbatim."
    echo "ffmpeg.version=${FFMPEG_VERSION}"
    echo "ffmpeg.sha256=${FFMPEG_SHA256}"
    echo "ndk=${EXPECTED_NDK}"
    echo "clang=$("${CC}" --version | head -1)"
    echo "host.make=$(make --version | head -1)"
    echo "host.cc=$(cc --version 2>/dev/null | head -1)"
    echo "host.os=$(uname -sr)"
    echo "abi=${abi}"
    echo "api=${API_LEVEL}"
    echo "license=$(sed -n 's/^#define FFMPEG_LICENSE "\(.*\)"$/\1/p' "${config_h}")"
    echo "amalgamation.ldflags=-shared -Wl,-soname,libffmpeg.so ${AMALGAMATION_LDFLAGS[*]} -Wl,--whole-archive libavformat.a libavcodec.a libswresample.a libavutil.a -Wl,--no-whole-archive -lm -llog"
    echo "strip=llvm-strip --strip-unneeded"
    echo "build_id=${build_id}"
    echo "configure=${configuration}"
  } > "${out_dir}/FFMPEG_BUILD.txt"

  popd >/dev/null
  echo "==> Done ${abi}: ${out_dir}/libffmpeg.so ($(du -h "${out_dir}/libffmpeg.so" | cut -f1)), build ID ${build_id}"
}

ABIS=("$@")
if [[ ${#ABIS[@]} -eq 0 ]]; then
  ABIS=(arm64-v8a armeabi-v7a x86_64)  # R1-05: x86 is not shipped
fi

for abi in "${ABIS[@]}"; do
  configure_abi "${abi}"
done

# Shared include tree (headers are arch-independent). Prefer arm64 headers if present.
SHARED_INCLUDE="${SCRIPT_DIR}/include"
if [[ -d "${OUT_ROOT}/arm64-v8a/include" ]]; then
  rm -rf "${SHARED_INCLUDE}"
  cp -a "${OUT_ROOT}/arm64-v8a/include" "${SHARED_INCLUDE}"
elif [[ -d "${OUT_ROOT}/${ABIS[0]}/include" ]]; then
  rm -rf "${SHARED_INCLUDE}"
  cp -a "${OUT_ROOT}/${ABIS[0]}/include" "${SHARED_INCLUDE}"
fi

echo ""
echo "All done. Prebuilts under ${OUT_ROOT}, unstripped copies under ${SYM_ROOT}"
echo "Rebuild :engine:audio to pick up TF_HAVE_FFMPEG."
