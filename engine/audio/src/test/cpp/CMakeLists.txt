cmake_minimum_required(VERSION 3.22)
project(trackforge_native_tests LANGUAGES CXX)
set(CMAKE_CXX_STANDARD 20)
enable_testing()
set(ENGINE ../../main/cpp/engine)
add_executable(native_tests native_tests.cpp ${ENGINE}/engine.cpp ${ENGINE}/decode_lane.cpp ${ENGINE}/lane_resampler.cpp ${ENGINE}/dsp_bus.cpp)
target_include_directories(native_tests PRIVATE stubs ${ENGINE})
target_compile_definitions(native_tests PRIVATE TF_HAVE_STRETCH=1)
target_include_directories(native_tests PRIVATE ../../main/cpp/third_party/signalsmith-stretch ../../main/cpp/third_party/signalsmith-stretch/include)
if(UNIX)
  target_link_libraries(native_tests PRIVATE pthread)
endif()
set(TF_SANITIZER "" CACHE STRING "address or thread")
if(TF_SANITIZER)
  target_compile_options(native_tests PRIVATE -g -fno-omit-frame-pointer -fsanitize=${TF_SANITIZER})
  target_link_options(native_tests PRIVATE -fsanitize=${TF_SANITIZER})
endif()
add_test(NAME production_native COMMAND native_tests)

# Deterministic DSP-bus checks (§8.1 order, pan law, clip protection, limiter
# ceiling, smoothing). No threads or timing, so they are safe on any host.
add_executable(dsp_tests dsp_tests.cpp ${ENGINE}/dsp_bus.cpp)
target_include_directories(dsp_tests PRIVATE stubs ${ENGINE})
target_compile_definitions(dsp_tests PRIVATE TF_HAVE_STRETCH=1)
target_include_directories(dsp_tests PRIVATE ../../main/cpp/third_party/signalsmith-stretch ../../main/cpp/third_party/signalsmith-stretch/include)
add_test(NAME dsp_bus COMMAND dsp_tests)

# R21.3-04 DSP correctness: EQ magnitude vs the analytic biquad at 44.1/48/96 kHz,
# TPDF dither statistics / noise floor / seeding / ceiling, zipper-free changes.
add_executable(dsp_correctness_tests dsp_correctness_tests.cpp ${ENGINE}/dsp_bus.cpp)
target_include_directories(dsp_correctness_tests PRIVATE stubs ${ENGINE})
target_compile_definitions(dsp_correctness_tests PRIVATE TF_HAVE_STRETCH=1)
target_include_directories(dsp_correctness_tests PRIVATE ../../main/cpp/third_party/signalsmith-stretch ../../main/cpp/third_party/signalsmith-stretch/include)
add_test(NAME dsp_correctness COMMAND dsp_correctness_tests)

# BN-230: shared EQ design vectors — the checked-in table the Kotlin EqResponse port is
# tested against must equal what the C++ matched design computes.
add_executable(eq_vectors eq_vectors.cpp)
target_include_directories(eq_vectors PRIVATE ${ENGINE})
add_test(NAME eq_shared_vectors COMMAND eq_vectors check ${CMAKE_CURRENT_SOURCE_DIR}/eq_vectors.tsv)

# DecodeLane buffering (§8.3 rate-scaled rings) on WAV fixtures.
add_executable(lane_tests lane_tests.cpp ${ENGINE}/decode_lane.cpp ${ENGINE}/lane_resampler.cpp)
target_include_directories(lane_tests PRIVATE stubs ${ENGINE})
if(UNIX)
  target_link_libraries(lane_tests PRIVATE pthread)
endif()
add_test(NAME decode_lane COMMAND lane_tests)

# §8.6 output policy helpers (pure functions).
add_executable(output_tests output_tests.cpp)
target_include_directories(output_tests PRIVATE ${ENGINE})
add_test(NAME output_policy COMMAND output_tests)

# §8.2 DSD → PCM conditioning (decimating FIR + fixed gain).
add_executable(dsd_tests dsd_tests.cpp)
target_include_directories(dsd_tests PRIVATE ${ENGINE})
add_test(NAME dsd_conditioner COMMAND dsd_tests)

# §12 Dattorro plate: RT60 matrix, normalization, toggle tail, smoothing (R21.3-12).
add_executable(reverb_tests reverb_tests.cpp)
target_include_directories(reverb_tests PRIVATE ${ENGINE})
add_test(NAME reverb_plate COMMAND reverb_tests)

# Offline render harness (R21.3-01): engine + lanes + bus driven by
# Engine::RenderOffline, no Oboe callback thread. One executable per suite so the
# engine singleton starts clean.
function(tf_engine_test name)
  add_executable(${name} ${ARGN} ${ENGINE}/engine.cpp ${ENGINE}/decode_lane.cpp ${ENGINE}/lane_resampler.cpp ${ENGINE}/dsp_bus.cpp)
  target_include_directories(${name} PRIVATE stubs ${ENGINE})
  target_compile_definitions(${name} PRIVATE TF_HAVE_STRETCH=1)
  target_include_directories(${name} PRIVATE ../../main/cpp/third_party/signalsmith-stretch ../../main/cpp/third_party/signalsmith-stretch/include)
  if(UNIX)
    target_link_libraries(${name} PRIVATE pthread)
  endif()
endfunction()

# §21.3 DSP null tests (R21.3-02) + limiter transparency (R21.3-03).
tf_engine_test(null_tests null_tests.cpp)
add_test(NAME dsp_null COMMAND null_tests)

# §8.1 dual front end, R8.3-02 gapless step, §9 stem queue transitions.
tf_engine_test(xfade_tests xfade_tests.cpp)
add_test(NAME dual_front_end COMMAND xfade_tests)

# §21.4 M1 format-matrix gapless acceptance on generated fixtures (host formats).
tf_engine_test(format_matrix_tests format_matrix_tests.cpp)
add_test(NAME format_matrix COMMAND format_matrix_tests)
# §5/§15 scan-time tag reader, TagLib-independent half: POPM rating mapping (R15-25) and the
# FLAC CUESHEET block parser behind embedded cue children (R5-34).
add_executable(tag_logic_tests tag_logic_tests.cpp ../../main/cpp/tags/tag_logic.cpp)
target_include_directories(tag_logic_tests PRIVATE ../../main/cpp/tags)
add_test(NAME tag_logic COMMAND tag_logic_tests)

# R8.3-05 hold at a gapless join; BN-082 frame-exact stem join.
tf_engine_test(join_tests join_tests.cpp)
add_test(NAME gapless_join COMMAND join_tests)

# Window end vs has-sounded; R21.3-30 cue child N -> N+1 continuity (BN-099).
tf_engine_test(window_tests window_tests.cpp)
add_test(NAME play_window COMMAND window_tests)

# §8.1 R8.1-07 / §12 R12-04 spectrum tap + FFT reader for the EQ overlay (BN-213).
add_executable(spectrum_tests spectrum_tests.cpp ${ENGINE}/dsp_bus.cpp)
target_include_directories(spectrum_tests PRIVATE stubs ${ENGINE})
target_compile_definitions(spectrum_tests PRIVATE TF_HAVE_STRETCH=1)
target_include_directories(spectrum_tests PRIVATE ../../main/cpp/third_party/signalsmith-stretch ../../main/cpp/third_party/signalsmith-stretch/include)
if(UNIX)
  target_link_libraries(spectrum_tests PRIVATE pthread)
endif()
add_test(NAME spectrum_tap COMMAND spectrum_tests)

# §8.3b transport event ring (BN-232) and mid-track decode errors (BN-231), offline harness.
tf_engine_test(transport_event_tests transport_event_tests.cpp)
add_test(NAME transport_events COMMAND transport_event_tests)

# BN-216: Play on an already-running stream (after the last natural end) is not an output failure.
tf_engine_test(start_state_tests start_state_tests.cpp)
add_test(NAME start_state COMMAND start_state_tests)
