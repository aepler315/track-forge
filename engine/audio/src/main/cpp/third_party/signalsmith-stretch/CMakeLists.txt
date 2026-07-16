# signalsmith-stretch (MIT) + signalsmith-linear (MIT) — header-only.
# Linked into libtrackforge_engine (MIT may be static; not an LGPL .so).

set(TF_STRETCH_AVAILABLE ON PARENT_SCOPE)
set(TF_STRETCH_INCLUDE_DIR "${CMAKE_CURRENT_SOURCE_DIR}" PARENT_SCOPE)
set(TF_STRETCH_LINEAR_INCLUDE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/include" PARENT_SCOPE)

message(STATUS "trackforge: signalsmith-stretch header-only ENABLED (MIT)")
