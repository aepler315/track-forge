# Optional FFmpeg prebuilts. Sets TF_FFMPEG_AVAILABLE in parent scope when a
# libffmpeg.so exists for the current ANDROID_ABI.

set(TF_FFMPEG_ROOT "${CMAKE_CURRENT_SOURCE_DIR}")
set(TF_FFMPEG_PREBUILT_DIR "${TF_FFMPEG_ROOT}/prebuilts/${ANDROID_ABI}")
set(TF_FFMPEG_SO "${TF_FFMPEG_PREBUILT_DIR}/libffmpeg.so")

if(EXISTS "${TF_FFMPEG_SO}")
    add_library(ffmpeg SHARED IMPORTED GLOBAL)
    set_target_properties(ffmpeg PROPERTIES
        IMPORTED_LOCATION "${TF_FFMPEG_SO}"
    )
    # Headers: prefer prebuilts/<abi>/include, else shared include/
    if(EXISTS "${TF_FFMPEG_PREBUILT_DIR}/include")
        set(TF_FFMPEG_INCLUDE "${TF_FFMPEG_PREBUILT_DIR}/include")
    elseif(EXISTS "${TF_FFMPEG_ROOT}/include")
        set(TF_FFMPEG_INCLUDE "${TF_FFMPEG_ROOT}/include")
    else()
        set(TF_FFMPEG_INCLUDE "")
    endif()
    if(TF_FFMPEG_INCLUDE)
        target_include_directories(ffmpeg INTERFACE "${TF_FFMPEG_INCLUDE}")
    endif()
    set(TF_FFMPEG_AVAILABLE ON PARENT_SCOPE)
    message(STATUS "trackforge: using FFmpeg prebuilt at ${TF_FFMPEG_SO}")
else()
    set(TF_FFMPEG_AVAILABLE OFF PARENT_SCOPE)
    message(STATUS "trackforge: no libffmpeg.so for ABI ${ANDROID_ABI} under prebuilts/ — FFmpeg backend off")
endif()
