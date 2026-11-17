# TagLib 2 (LGPL-2.1 / MPL-1.1) prebuilts. Sets TF_TAGLIB_AVAILABLE when libtag.so exists
# for the current ANDROID_ABI (built by build_android_lgpl.sh). Imported as its OWN shared
# library — never statically linked into a TrackForge library (§2).

set(TF_TAGLIB_ROOT "${CMAKE_CURRENT_SOURCE_DIR}")
set(TF_TAGLIB_SO "${TF_TAGLIB_ROOT}/prebuilts/${ANDROID_ABI}/libtag.so")
set(TF_TAGLIB_INCLUDE "${TF_TAGLIB_ROOT}/include")

if(EXISTS "${TF_TAGLIB_SO}" AND EXISTS "${TF_TAGLIB_INCLUDE}/taglib/tag.h")
    add_library(taglib SHARED IMPORTED GLOBAL)
    set_target_properties(taglib PROPERTIES IMPORTED_LOCATION "${TF_TAGLIB_SO}")
    # TagLib headers include each other flat ("tstring.h"), so expose include/taglib too.
    target_include_directories(taglib INTERFACE "${TF_TAGLIB_INCLUDE}" "${TF_TAGLIB_INCLUDE}/taglib")
    set(TF_TAGLIB_AVAILABLE ON PARENT_SCOPE)
    message(STATUS "trackforge: using TagLib prebuilt at ${TF_TAGLIB_SO}")
else()
    set(TF_TAGLIB_AVAILABLE OFF PARENT_SCOPE)
    message(STATUS "trackforge: no libtag.so for ABI ${ANDROID_ABI} — tag reader library not built (MMR fallback)")
endif()
