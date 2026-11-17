#!/usr/bin/env bash
# Cross-compile TagLib 2.x as its OWN shared library (libtag.so) for the Android ABIs.
#
# §2 LGPL invariant: TagLib (LGPL-2.1 / MPL-1.1) is never statically linked into
# libtrackforge_engine.so or libtrackforge_tags.so; both only carry DT_NEEDED libtag.so.
#
# Reproducible inputs:
#   - TagLib release tarball pinned by version + SHA-256 (below); utfcpp ships inside it.
#   - NDK 28.2.13676358 (r28c) via its own android.toolchain.cmake, API 26, c++_shared.
#   - CMake from PATH; Ninja when on PATH, else Unix Makefiles.
# Works from Git Bash / MSYS on Windows (windows-x86_64 NDK host), Linux/WSL and macOS.
#
# Usage:
#   ANDROID_NDK=<sdk>/ndk/28.2.13676358 bash build_android_lgpl.sh            # all ABIs
#   ANDROID_NDK=...                     bash build_android_lgpl.sh arm64-v8a  # subset
#
# Environment (optional): TAGLIB_TARBALL (local copy of the pinned tarball), TAGLIB_WORK
# (scratch root for .src/.build, default this directory), CMAKE_GENERATOR.
#
# Outputs (tracked in git):
#   prebuilts/<abi>/libtag.so        stripped, SONAME libtag.so, 16 KB LOAD alignment, GNU build ID
#   prebuilts/<abi>/TAGLIB_BUILD.txt build record: tarball, toolchain, CMake options, build ID
#   prebuilts/<abi>/COPYING.LGPL     TagLib licence texts
#   prebuilts/<abi>/COPYING.MPL
#   include/taglib/*.h               public headers (ABI independent)
# Not tracked:
#   symbols/<abi>/libtag.so          unstripped copy (same build ID), archived by
#                                    `:app:packagePrebuiltNativeSymbols` (BN-250)
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TAGLIB_VERSION="${TAGLIB_VERSION:-2.1.1}"
TAGLIB_SHA256="3716d31f7c83cbf17b67c8cf44dd82b2a2f17e6780472287a16823e70305ddba"
TAGLIB_URL="https://github.com/taglib/taglib/releases/download/v${TAGLIB_VERSION}/taglib-${TAGLIB_VERSION}.tar.gz"
API_LEVEL="${API_LEVEL:-26}"
EXPECTED_NDK="28.2.13676358"

NDK="${ANDROID_NDK:-${ANDROID_NDK_HOME:-}}"
if [[ -z "${NDK}" ]]; then
  echo "ERROR: set ANDROID_NDK to <sdk>/ndk/${EXPECTED_NDK}" >&2
  exit 1
fi
NDK_REV="$(sed -n 's/^Pkg.Revision *= *//p' "${NDK}/source.properties" | tr -d '\r')"
if [[ "${NDK_REV}" != "${EXPECTED_NDK}" ]]; then
  echo "ERROR: NDK ${NDK_REV:-unknown} at ${NDK}; this build is pinned to ${EXPECTED_NDK}" >&2
  exit 1
fi

case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) HOST_TAG="windows-x86_64"; EXE=".exe" ;;
  Darwin*) HOST_TAG="darwin-x86_64"; EXE="" ;;
  *) HOST_TAG="linux-x86_64"; EXE="" ;;
esac
TOOLCHAIN="${NDK}/toolchains/llvm/prebuilt/${HOST_TAG}"
STRIP="${TOOLCHAIN}/bin/llvm-strip${EXE}"
READELF="${TOOLCHAIN}/bin/llvm-readelf${EXE}"

# Native CMake on Windows wants mixed (C:/...) paths, not MSYS (/c/...) ones.
native_path() {
  if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else echo "$1"; fi
}

WORK="${TAGLIB_WORK:-${SCRIPT_DIR}}"
SRC_ROOT="${WORK}/.src"
BUILD_ROOT="${WORK}/.build"
OUT_ROOT="${SCRIPT_DIR}/prebuilts"
SYM_ROOT="${SCRIPT_DIR}/symbols"
SRC_DIR="${SRC_ROOT}/taglib-${TAGLIB_VERSION}"
TARBALL="${TAGLIB_TARBALL:-${SRC_ROOT}/taglib-${TAGLIB_VERSION}.tar.gz}"
mkdir -p "${SRC_ROOT}" "${BUILD_ROOT}" "${OUT_ROOT}" "${SYM_ROOT}"
if [[ -z "${CMAKE_GENERATOR:-}" ]]; then
  if command -v ninja >/dev/null 2>&1; then CMAKE_GENERATOR="Ninja"; else CMAKE_GENERATOR="Unix Makefiles"; fi
fi

sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi
}

if [[ ! -f "${TARBALL}" ]]; then
  echo "==> Fetching TagLib ${TAGLIB_VERSION}"
  curl -L --fail -o "${TARBALL}" "${TAGLIB_URL}"
fi
ACTUAL_SHA="$(sha256_of "${TARBALL}")"
if [[ "${ACTUAL_SHA}" != "${TAGLIB_SHA256}" ]]; then
  echo "ERROR: ${TARBALL} sha256 ${ACTUAL_SHA} != pinned ${TAGLIB_SHA256}" >&2
  exit 1
fi
# Always start from a pristine tree.
rm -rf "${SRC_DIR}"
tar -C "${SRC_ROOT}" -xzf "${TARBALL}"

build_id_of() {
  "${READELF}" -n "$1" | sed -n 's/.*Build ID: *\([0-9a-f]*\).*/\1/p' | head -1
}

build_abi() {
  local abi="$1"
  case "${abi}" in
    arm64-v8a|armeabi-v7a|x86_64) ;;
    *) echo "Unknown or unshipped ABI ${abi} (R1-05: arm64-v8a, armeabi-v7a, x86_64)" >&2; return 1 ;;
  esac
  local build_dir="${BUILD_ROOT}/${abi}"
  local install_dir="${build_dir}/install"
  rm -rf "${build_dir}"
  mkdir -p "${build_dir}"

  echo "==> Configuring TagLib ${TAGLIB_VERSION} for ${abi}"
  # - CMAKE_PLATFORM_NO_VERSIONED_SONAME: the APK ships libtag.so only, so the SONAME (and
  #   every consumer's DT_NEEDED) must be exactly libtag.so, never libtag.so.2.
  # - max-page-size=16384: 16 KB page devices (r28 defaults to it; pinned explicitly).
  # - build-id=sha1: GNU build ID for crash symbolication (RB-06; was =none until BN-250).
  # - WITH_ZLIB=OFF: no zlib dependency; only compressed ID3v2 frames (rare) go unread.
  # - VISIBILITY_HIDDEN: only TAGLIB_EXPORT symbols are exported.
  cmake -G "${CMAKE_GENERATOR}" -S "$(native_path "${SRC_DIR}")" -B "$(native_path "${build_dir}")" \
    -DCMAKE_TOOLCHAIN_FILE="$(native_path "${NDK}/build/cmake/android.toolchain.cmake")" \
    -DANDROID_ABI="${abi}" \
    -DANDROID_PLATFORM="android-${API_LEVEL}" \
    -DANDROID_STL=c++_shared \
    -DCMAKE_BUILD_TYPE=Release \
    -DBUILD_SHARED_LIBS=ON \
    -DBUILD_TESTING=OFF \
    -DBUILD_EXAMPLES=OFF \
    -DBUILD_BINDINGS=OFF \
    -DVISIBILITY_HIDDEN=ON \
    -DWITH_ZLIB=OFF \
    -DCMAKE_PLATFORM_NO_VERSIONED_SONAME=ON \
    -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384 -Wl,--build-id=sha1" \
    -DCMAKE_INSTALL_PREFIX="$(native_path "${install_dir}")"

  echo "==> Building TagLib ${abi}"
  cmake --build "$(native_path "${build_dir}")" --parallel
  cmake --install "$(native_path "${build_dir}")"

  local so
  so="$(find "${install_dir}" -name 'libtag.so' | head -1)"
  if [[ -z "${so}" ]]; then
    echo "ERROR: libtag.so not installed for ${abi}" >&2
    return 1
  fi
  local out_dir="${OUT_ROOT}/${abi}"
  local sym_dir="${SYM_ROOT}/${abi}"
  mkdir -p "${out_dir}" "${sym_dir}"
  # Ship the stripped copy; keep the unstripped one (same build ID) for the symbols archive.
  cp -fL "${so}" "${sym_dir}/libtag.so"
  cp -f "${sym_dir}/libtag.so" "${out_dir}/libtag.so"
  "${STRIP}" --strip-unneeded "${out_dir}/libtag.so"
  cp -f "${SRC_DIR}/COPYING.LGPL" "${out_dir}/COPYING.LGPL"
  cp -f "${SRC_DIR}/COPYING.MPL" "${out_dir}/COPYING.MPL"

  # Gates: exact SONAME, no versioned DT_NEEDED, 16 KB LOAD alignment, build ID in both copies.
  local soname
  soname="$("${READELF}" -d "${out_dir}/libtag.so" | sed -n 's/.*(SONAME).*\[\(.*\)\].*/\1/p')"
  if [[ "${soname}" != "libtag.so" ]]; then
    echo "ERROR: ${abi} SONAME is '${soname}', expected libtag.so" >&2
    return 1
  fi
  if "${READELF}" -lW "${out_dir}/libtag.so" | awk '$1=="LOAD"{print $NF}' | grep -qv '^0x4000$'; then
    echo "ERROR: ${abi} libtag.so has a LOAD segment not aligned to 16 KB" >&2
    "${READELF}" -lW "${out_dir}/libtag.so" | grep LOAD >&2
    return 1
  fi
  local build_id sym_build_id
  build_id="$(build_id_of "${out_dir}/libtag.so")"
  sym_build_id="$(build_id_of "${sym_dir}/libtag.so")"
  if [[ -z "${build_id}" || "${build_id}" != "${sym_build_id}" ]]; then
    echo "ERROR: ${abi} libtag.so build ID '${build_id}' missing or != unstripped '${sym_build_id}'" >&2
    return 1
  fi

  {
    echo "# Written by build_android_lgpl.sh (BN-250)."
    echo "taglib.version=${TAGLIB_VERSION}"
    echo "taglib.sha256=${TAGLIB_SHA256}"
    echo "ndk=${EXPECTED_NDK}"
    echo "clang=$("${TOOLCHAIN}/bin/clang${EXE}" --version | head -1)"
    echo "cmake=$(cmake --version | head -1)"
    echo "generator=${CMAKE_GENERATOR}"
    echo "host.os=$(uname -sr)"
    echo "abi=${abi}"
    echo "api=${API_LEVEL}"
    echo "options=ANDROID_STL=c++_shared CMAKE_BUILD_TYPE=Release BUILD_SHARED_LIBS=ON BUILD_TESTING=OFF BUILD_EXAMPLES=OFF BUILD_BINDINGS=OFF VISIBILITY_HIDDEN=ON WITH_ZLIB=OFF CMAKE_PLATFORM_NO_VERSIONED_SONAME=ON"
    echo "ldflags=-Wl,-z,max-page-size=16384 -Wl,--build-id=sha1"
    echo "strip=llvm-strip --strip-unneeded"
    echo "build_id=${build_id}"
  } > "${out_dir}/TAGLIB_BUILD.txt"

  if [[ ! -f "${SCRIPT_DIR}/include/taglib/tag.h" ]]; then
    rm -rf "${SCRIPT_DIR}/include"
    mkdir -p "${SCRIPT_DIR}/include"
    cp -R "${install_dir}/include/taglib" "${SCRIPT_DIR}/include/taglib"
  fi
  echo "==> Done ${abi}: ${out_dir}/libtag.so ($(du -h "${out_dir}/libtag.so" | cut -f1)), build ID ${build_id}"
}

ABIS=("$@")
if [[ ${#ABIS[@]} -eq 0 ]]; then
  ABIS=(arm64-v8a armeabi-v7a x86_64)  # R1-05: x86 is not shipped
fi
for abi in "${ABIS[@]}"; do
  build_abi "${abi}"
done
echo "All done. Rebuild :engine:audio; third_party/taglib/CMakeLists.txt imports the prebuilts."
