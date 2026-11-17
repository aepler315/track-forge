# TrackForge native audio engine — top-level CMake entry (§B.2).
#
# §2 LGPL invariant: each third-party lib builds as its OWN shared library
# (libffmpeg.so, libtag.so, libsoxr.so, libsignalsmith_stretch.so).
# Oboe (Apache-2.0) is consumed as a shared prefab library.
#
# Each third_party subdirectory is guarded by EXISTS so the project configures
# and builds the engine shell even before the vendored sources are fetched
# (see third_party/*/README.md for the pinned versions + fetch commands).

cmake_minimum_required(VERSION 3.22.1)
project(trackforge_audio LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Oboe from the AAR prefab (com.google.oboe:oboe).
find_package(oboe REQUIRED CONFIG)

# --- Third-party LGPL libs (each its own SHARED .so) -----------------------
set(TF_THIRD_PARTY_LIBS "")
set(TF_HAVE_FFMPEG OFF)

if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/third_party/ffmpeg/CMakeLists.txt")
    add_subdirectory(third_party/ffmpeg)
    # third_party/ffmpeg sets TF_FFMPEG_AVAILABLE when prebuilts or a source build exist.
    if(TF_FFMPEG_AVAILABLE)
        set(TF_HAVE_FFMPEG ON)
        list(APPEND TF_THIRD_PARTY_LIBS ffmpeg)
    endif()
else()
    message(STATUS "trackforge: third_party/ffmpeg not vendored yet — WAV interim decode only. See third_party/ffmpeg/README.md.")
endif()

# TagLib is consumed only by libtrackforge_tags.so (scan-time tag reader, below); the engine
# itself never links it.
set(TF_HAVE_TAGLIB OFF)
if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/third_party/taglib/CMakeLists.txt")
    add_subdirectory(third_party/taglib)
    if(TF_TAGLIB_AVAILABLE)
        set(TF_HAVE_TAGLIB ON)
    endif()
else()
    message(STATUS "trackforge: third_party/taglib not vendored yet — building without libtag.so. See third_party/taglib/README.md.")
endif()

set(TF_HAVE_SOXR OFF)
if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/third_party/soxr/CMakeLists.txt")
    add_subdirectory(third_party/soxr)
    if(TF_SOXR_AVAILABLE)
        set(TF_HAVE_SOXR ON)
        list(APPEND TF_THIRD_PARTY_LIBS soxr)
    endif()
else()
    message(STATUS "trackforge: third_party/soxr not vendored yet — linear fallback resampler. See third_party/soxr/README.md.")
endif()

set(TF_HAVE_STRETCH OFF)
if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/third_party/signalsmith-stretch/CMakeLists.txt")
    add_subdirectory(third_party/signalsmith-stretch)
    # Header-only MIT — no separate .so; TF_STRETCH_* dirs exported by subdirectory.
    if(TF_STRETCH_AVAILABLE)
        set(TF_HAVE_STRETCH ON)
    endif()
else()
    message(STATUS "trackforge: third_party/signalsmith-stretch not vendored yet — linear-resample stretch fallback. See third_party/signalsmith-stretch/README.md.")
endif()

# --- googletest (test-only) ------------------------------------------------
if(BUILD_TESTING AND EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/third_party/googletest/CMakeLists.txt")
    enable_testing()
    add_subdirectory(third_party/googletest)
endif()

# --- Engine sources (explicit list so new files are not missed by GLOB cache) ---
add_library(trackforge_engine SHARED
    engine/engine.cpp
    engine/dsp_bus.cpp
    engine/decode_lane.cpp
    engine/lane_resampler.cpp
    jni/jni_bridge.cpp
    jni/build_info_jni.cpp
)

# dsp_biquad.h is header-only; listed via includes from dsp_bus.

target_include_directories(trackforge_engine
    PUBLIC
        "${CMAKE_CURRENT_SOURCE_DIR}/engine"
    PRIVATE
        "${CMAKE_CURRENT_SOURCE_DIR}/jni"
)

if(TF_HAVE_FFMPEG)
    target_compile_definitions(trackforge_engine PRIVATE TF_HAVE_FFMPEG=1)
    message(STATUS "trackforge: FFmpeg backend ENABLED")
else()
    message(STATUS "trackforge: FFmpeg backend disabled (WAV interim decode active)")
endif()

if(TF_HAVE_SOXR)
    target_compile_definitions(trackforge_engine PRIVATE TF_HAVE_SOXR=1)
    message(STATUS "trackforge: soxr resampler ENABLED")
else()
    message(STATUS "trackforge: soxr disabled (linear fallback resampler)")
endif()

if(TF_HAVE_STRETCH)
    target_compile_definitions(trackforge_engine PRIVATE TF_HAVE_STRETCH=1)
    target_include_directories(trackforge_engine PRIVATE
        "${TF_STRETCH_INCLUDE_DIR}"
        "${TF_STRETCH_LINEAR_INCLUDE_DIR}"
    )
    message(STATUS "trackforge: signalsmith-stretch ENABLED")
else()
    message(STATUS "trackforge: signalsmith-stretch disabled (tempo uses linear resample fallback)")
endif()

# Oboe is shared via prefab. The LGPL libs are
# linked as their own .so dependencies — never collapsed.
target_link_libraries(trackforge_engine
    PRIVATE
        ${TF_THIRD_PARTY_LIBS}
        oboe::oboe
        log
        android
)

# --- Scan-time tag reader (§5 R5-11, §15): JNI over TagLib -----------------------------
# Its own .so so the scanner never loads Oboe/the engine, and so libtag.so (LGPL) stays a
# DT_NEEDED of this library only. Absent prebuilts → Kotlin falls back to MediaMetadataRetriever.
if(TF_HAVE_TAGLIB)
    add_library(trackforge_tags SHARED
        tags/tag_reader_jni.cpp
        tags/tag_logic.cpp
    )
    target_include_directories(trackforge_tags PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/tags")
    target_link_libraries(trackforge_tags PRIVATE taglib log)
    message(STATUS "trackforge: tag reader (libtrackforge_tags.so) ENABLED")
endif()
