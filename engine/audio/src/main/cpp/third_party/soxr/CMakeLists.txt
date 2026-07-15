# Optional libsoxr LGPL prebuilts. Sets TF_SOXR_AVAILABLE when libsoxr.so exists
# for the current ANDROID_ABI (built via build_android_lgpl.sh).

set(TF_SOXR_ROOT "${CMAKE_CURRENT_SOURCE_DIR}")
set(TF_SOXR_PREBUILT_DIR "${TF_SOXR_ROOT}/prebuilts/${ANDROID_ABI}")
set(TF_SOXR_SO "${TF_SOXR_PREBUILT_DIR}/libsoxr.so")

if(EXISTS "${TF_SOXR_SO}")
    add_library(soxr SHARED IMPORTED GLOBAL)
    set_target_properties(soxr PROPERTIES
        IMPORTED_LOCATION "${TF_SOXR_SO}"
    )

    if(EXISTS "${TF_SOXR_ROOT}/include/soxr.h")
        set(TF_SOXR_INCLUDE "${TF_SOXR_ROOT}/include")
    elseif(EXISTS "${TF_SOXR_PREBUILT_DIR}/include/soxr.h")
        set(TF_SOXR_INCLUDE "${TF_SOXR_PREBUILT_DIR}/include")
    else()
        set(TF_SOXR_INCLUDE "")
    endif()

    if(TF_SOXR_INCLUDE)
        target_include_directories(soxr INTERFACE "${TF_SOXR_INCLUDE}")
    else()
        message(WARNING "trackforge: libsoxr.so found but soxr.h missing — soxr disabled")
        set(TF_SOXR_AVAILABLE OFF PARENT_SCOPE)
        return()
    endif()

    set(TF_SOXR_AVAILABLE ON PARENT_SCOPE)
    message(STATUS "trackforge: using soxr prebuilt at ${TF_SOXR_SO}")
else()
    set(TF_SOXR_AVAILABLE OFF PARENT_SCOPE)
    message(STATUS "trackforge: no libsoxr.so for ABI ${ANDROID_ABI} — linear resampler fallback")
endif()
