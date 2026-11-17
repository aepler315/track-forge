#!/usr/bin/env python3
"""Traceability table generator and checker (plan §0.1 [R0.1-04], §21.4 [R21.4-02]).

  python tools/traceability/traceability.py generate [OUT]  # rewrite docs/traceability.md (or OUT)
  python tools/traceability/traceability.py check           # every R-id cited in it exists in the plan
  python tools/traceability/traceability.py gate M2         # milestone gate: MUSTs with no test/check

`gate <milestone>` lists that milestone's MUST rows whose status is "missing" (no citing test, no
citing code, no hand-checked verdict) and exits 1 when there are any: §21.4 [R21.4-02] "a MUST
with no test or gate blocks its milestone". It reads the plan and sources, not the table.

`generate` derives the M1 and M2 rows from the plan: every bracketed requirement ID, its keyword
(MUST unless the statement says SHOULD only), its milestone from the section map below
(§3 milestone list, with per-ID overrides), and the code and test files that cite the ID
(R0.1-01 says code and tests cite requirements by ID). Status is citation-derived:
covered = a test cites it, partial = only main code cites it, missing = nothing does.
Hand-checked verdicts in MANUAL override the derived status and carry a note; they are the
M1 gate rows and anything a reviewer looked at. Citation status is a starting point, not
proof that a test asserts the requirement.

The JVM test `TraceabilityCheckTest` (core:common) runs the same check inside
testDebugUnitTest, so CI enforces it without this script.
"""
import os
import re
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
PLAN = os.path.join(ROOT, "trackforge-design-plan.md")
OUT = os.path.join(ROOT, "docs", "traceability.md")

# R0, R0.1, R8.3a, R8.6.1, R18.0b, R21.3 ...
ID_RE = re.compile(r"R\d+(?:\.\d+[a-z]?)*[a-z]?-\d+")
DEF_RE = re.compile(r"\[(R\d+(?:\.\d+[a-z]?)*[a-z]?-\d+)\]")
HEADING_RE = re.compile(r"^(#{2,4})\s+(\d+(?:\.\d+[a-z]?)*)\.?\s+(.*)$")

# Section → milestone, from §3 (M1 "Engine & foundation" list). "all" = governance that every
# milestone gate re-runs. Sections not listed default to the per-ID overrides or "—".
SECTION_MILESTONE = {
    "0": "all", "0.1": "all", "1": "M1", "2": "M1", "2.1": "M1", "3": "all",
    "4": "M1", "4.1": "M1", "5": "M1", "6": "M2", "7": "M2",
    "8.1": "M1", "8.2": "M1", "8.3": "M1", "8.3a": "M1", "8.3b": "M1", "8.3c": "M1",
    "8.4": "M1", "8.5": "M3", "8.6": "M1", "8.6.1": "M1", "8.7": "M3", "8.8": "M1",
    "8.9": "M1", "8.10": "M1",
    "9": "M1", "9.1": "M1", "9.2": "M1", "9.3": "M1", "9.4": "M1",
    "10": "M2", "11": "M3", "12": "M1", "13": "M4", "14": "M2", "15": "M2", "16": "M2",
    "17": "M2", "17.1": "M2",
    "18.0": "M1", "18.0a": "M2", "18.0b": "M2", "18.1": "M2", "18.2": "M2", "18.3": "M2",
    "18.4": "M1", "18.5": "M3", "18.6": "M1", "18.7": "M1", "18.7.1": "M1", "18.8": "M1",
    "18.9": "M2", "18.10": "M2", "18.11": "M2",
    "19": "M1", "19.1": "M1", "19.2": "M2", "19.3": "M1", "19.4": "M1", "19.5": "M1",
    "19.6": "M3", "19.7": "M2", "19.8": "M1", "19.9": "M4", "19.10": "M2", "19.11": "M2",
    "19.12": "M2", "19.13": "M2", "19.14": "M4", "19.15": "M1", "19.16": "M1",
    "20": "M4", "21.1": "M1", "21.2": "M1", "21.3": "M2", "21.4": "M1", "21.5": "M1",
    "21.6": "M1", "22": "M1", "22.1": "deferred", "22.2": "deferred", "22.3": "deferred",
}

# Per-ID milestone overrides where a section spans milestones.
ID_MILESTONE = {
    "R1-01": "M2", "R1-04": "M2",
    # §21.1 budgets: the M1 performance gates are cold start, scan rate, callback p99.9,
    # single-lane CPU (no own ID; part of R21.1-05's matrix), soak and size (R21.4-03).
    "R21.1-03": "M2", "R21.1-05": "M3", "R21.1-07": "M4", "R21.1-08": "M2", "R21.1-09": "M3",
    "R21.1-10": "M2", "R21.2-03": "M2", "R21.2-06": "M4",
    # §21.3 tests by the §21.4 gate that lists them.
    **{f"R21.3-{n:02d}": "M1" for n in (1, 2, 3, 4, 5, 10, 11, 12, 13, 14, 15, 16, 17, 18, 20, 24, 30, 42, 48, 49, 53)},
    **{f"R21.3-{n:02d}": "M3" for n in (6, 7, 8, 9, 34, 35, 43)},
    **{f"R21.3-{n:02d}": "M4" for n in (40,)},
    "R21.4-04": "M2", "R21.4-05": "M3", "R21.4-06": "M4",
    # §20: .wseq import ships with the M1 EQ editors.
    **{f"R20-{n:02d}": "M1" for n in (12, 13, 14, 16, 17)},
    # --- M2 mapping (package M2-A4, docs/plans/m2-build-plan.json) -------------------------
    # §4 folder flag resolution and play_events semantics land with M2's folder rules and stats
    # capture (§3 M2: "Folder rules", "Stats event capture with the full play_events field set").
    **{f"R4-{n:02d}": "M2" for n in range(3, 12)},
    # §5 tag masks, compilation/album/artist identity, sort keys, art cache and Library Health are
    # M2 (§3 M2: folder rules + tag masks + Library Health, art pipeline), not "Scanner v1".
    **{f"R5-{n:02d}": "M2" for n in range(41, 58)},
    # Variant offsets: the auto-estimation job, manual nudge and stored-offset lane alignment move
    # to M3 pending the owner decision (plan notes "Deferred or blocked"; BN-447).
    "R5-53": "M3", "R5-54": "M3", "R6-18": "M3", "R6-19": "M3", "R10-10": "M3",
    # §14: capture is M2; dashboards, recaps, retention and scrobbling are M4.
    **{f"R14-{n:02d}": "M4" for n in range(21, 32)},
    # §18.7: widget art (R18.7-04) and notification redaction (R18.7-02) are M2 (§3 M2 widgets,
    # privacy system); the notification itself is M1.
    "R18.7-02": "M2", "R18.7-04": "M2",
    # §19.11 scrobbling rows and the scrobble suite are M4.
    "R19.11-02": "M4", "R19.11-03": "M4", "R19.11-05": "M4", "R21.3-37": "M4",
}

# §21.4 [R21.4-03] M1 gate each ID primarily feeds.
GATE = {
    "R21.3-01": "offline harness", "R21.3-02": "DSP null", "R21.3-03": "limiter transparency",
    "R21.3-04": "DSP correctness", "R21.3-05": "gapless harness", "R21.3-30": "cue suite",
    "R21.3-11": "RG/R128", "R21.3-10": "discontinuity", "R21.3-15": "transport events",
    "R21.3-16": "next-track", "R21.3-17": "session timeline", "R21.3-20": "output-profile precedence",
    "R21.3-14": "route-change rebuild", "R21.3-42": "settings inventory", "R21.3-48": "license gate",
    "R21.3-49": "native packaging gate", "R21.3-24": "schema migration chain",
    "R21.1-01": "perf: cold start", "R21.1-02": "perf: scan rate", "R21.1-04": "perf: callback p99.9",
    "R21.1-06": "perf: 24 h soak", "R21.1-11": "perf: size budgets", "R21.2-01": "wakelock rule",
    "R21.4-02": "traceability",
}

# Hand-checked verdicts (G3, 2026-11-17; M2-A4 rows below marked "M2-A4"). status, note.
MANUAL = {
    "R21.3-01": ("partial", "Engine::RenderOffline + offline sink and test clock exist; dither is now seedable (DspBus::SeedDither, BN-200). Per-lane and per-stage taps are not exposed."),
    "R21.3-02": ("covered", "ctest dsp_null"),
    "R21.3-03": ("covered", "ctest dsp_null LimiterTransparency, dsp_bus TestLimiterTransparentBelowCeiling"),
    "R21.3-04": ("covered", "ctest dsp_correctness: the bus equals the analytic evaluation of the engine's designed biquads (< 1e-4 dB, bound ±0.1) at 44.1/48/96 kHz, and the matched design (BN-230) follows the analog prototype; TPDF level/PDF/spectrum, peak ≤ ceiling after dither, zipper-free steps, balance law"),
    "R21.3-05": ("partial", "ctest format_matrix covers WAV PCM/float only (host has no FFmpeg); compressed formats and lossy noise-floor joins are not tested (checked by G3)"),
    "R21.3-10": ("partial", "Discontinuity flush (native_tests RequestDiscontinuity, dsp_bus TestDiscontinuityKeepsEqStopClearsIt); no offline first-difference/pre-seek-audio sweep at 0.5× with reverb"),
    "R21.3-11": ("partial", "RG/R128 parsing (host) and application (TestClipProtectionOnlyClampsReplayGain, controller RG tests); no ±0.01 dB measured-output-gain test"),
    "R21.3-12": ("covered", "ctest reverb_plate: RT60 matrix at 44.1/48/96/192 kHz (per D1 report; tolerances not checked again by G3)"),
    "R21.3-15": ("covered", "ctest transport_events: two boundaries 100 ms apart are two TrackBoundary events at exact frames 4800 apart, mid-track decode error cuts to the next item; TransportEventsTest: consecutive boundaries are separate transitions, decode error on item 2 of 3 advances, metadata flips at the boundary's presentation time (BN-231..BN-233)"),
    "R21.3-16": ("partial", "PlaybackControllerTest next-track cases (prefetch arm, gapless promote, crossfade triggers); not one test per R9.3-02 trigger"),
    "R21.3-17": ("partial", "TransportEventsTest/SessionTimelineUidTest (G3): H+1+N+K composition with unique uids over a 50k context, duplicate-row uid on the adapter. H3: the adapter publishes the whole window, checked through a MediaController (TrackForgePlayerTimelineTest, BN-260). Android Auto listing not tested (Auto is M2)"),
    "R21.3-20": ("covered", "OutputProfile precedence tests (resolveActive …, unknown BT → neutral default), per D1 report"),
    "R21.3-24": ("covered", "Robolectric + device AppMigrations tests (BN-102), per D1 report; the .wsbak restore half is M4"),
    "R21.3-30": ("covered", "Cue parser/scanner tests; play_window ctest (BN-099/BN-107), per D1 report"),
    "R21.3-42": ("covered", "M2-A4: core:settings SettingsInventoryTest: registry keys, types, defaults, ranges, steps, options and availability equal docs/settings-inventory.json exactly, and every §19 table row in the plan has an inventory key or a recorded disposition; SettingsRegistryTest: every available key has a production consumer. The 'consumer test' half of R0.1-06 is still only a consumer scan, not a per-key test"),
    "R21.3-48": ("partial", "Build-time gate verify<Variant>Licences + build-logic RulesTest/VendoredArtifactsTest, in check and CI (BN-195, BN-250: also no host paths in the FFmpeg configure line). Runtime half: build_info_jni reads avutil_license, avcodec_license, avformat_license and swresample_license (all four libraries the engine links, BN-290); NativeBuildInfoTest asserts each is 'LGPL version 2.1 or later' plus the configure flags, passed on EMU-35 tf35 x86_64 (I1; avutil-only run on tf35k16 in H4); NativeBuildInfoLicenceTest covers the JNI mapping and the LGPL judgement on the JVM. Still partial only because the 'Gradle dependency-license report' is the hand-kept inventory, a BN-195 interim awaiting owner acceptance (evidence gap, not a cause: the runtime check has not run on arm64)"),
    "R21.3-49": ("partial", "Build-time gates verify<Variant>NativeAlignment/NativePackaging, in check and CI: 16 KB on all ABIs, stripped, build IDs with no exemptions (BN-250). H4, on device: EMU-16K (tf35k16, PAGE_SIZE 16384) boots, loads every packaged .so and passes the instrumented suite 44/44 (BN-284); NativeBuildInfoTest finds soxr cr32s at runtime (x86_64); decode + paused/playing seek smoke passes for FLAC, MP3, Opus, WAV, ALAC, AAC, Vorbis, AIFF, WavPack and DSF on tf35 and tf35k16 (BN-285). Open: APE (no fixture encoder) and arm64 runtime (REF-P)"),
    "R21.3-53": ("partial", "This package checks R-ids cited in traceability.md only; no repo-wide § / R-id citation check"),
    "R21.1-01": ("missing", "NVE: REF-P Macrobenchmark not run"),
    "R21.1-02": ("missing", "NVE: REF-P scan-rate run not done"),
    "R21.1-04": ("missing", "NVE: REF-P; engine histogram not surfaced"),
    "R21.1-06": ("missing", "NVE: REF-P 24 h soak not run"),
    "R21.1-11": ("missing", "FAIL as built: universal unstripped APKs (BN-011)"),
    "R21.1-12": ("missing", "No checked-in 50k fixture generator spec"),
    "R21.2-01": ("partial", "Emulator dumpsys power after 35 s paused (D1); REF-P re-run required"),
    "R21.4-02": ("covered", "This table (M1 and M2 rows since M2-A4) + tools/traceability/traceability.py check + TraceabilityCheckTest; `traceability.py gate M2` lists the M2 MUSTs with no test or check (exit 1 while any remain)"),
    "R21.4-03": ("partial", "See docs/verification/2026-11-17-m1-emulator.md: M1 is not green"),
    "R21.6-02": ("partial", "I3 (BN-320): .github/workflows/nightly-emulator.yml runs connectedDebugAndroidTest nightly on EMU-26 / API 30 / EMU-35 / API 37 / EMU-X / EMU-16K hosted x86_64 emulators. Not yet run on GitHub (it must be merged to main first). Open (BN-321): no fuzzers exist; EMU-X has no posture/resize tests; the API 26 FTS test is M2; KVM on private 2-vCPU runners, API 37 naming and the ps16k image on hosted runners are unverified"),
    "R12-01": ("partial", "Ranges enforced (BN-083); dsp_correctness exercises 16 bands, every type, ±18 dB, Q 0.1–10, preamp −6/+3"),
    "R12-02": ("covered", "dsp_bus TestEqCentreClampAt045; dsp_correctness clamped-band case at 44.1 kHz"),
    "R12-03": ("covered", "TDF-II, float64 coefficients and state, smoothed. Matched design (BN-230): impulse-invariant poles, numerator magnitude-matched to the analog prototype at DC, f0 and 0.45 fs (peak/shelf/LP), HP/notch matched; dsp_correctness stability, continuity and envelope sweeps; EqResponse port pinned by the shared eq_vectors.tsv"),
    "R12-06": ("partial", "Matched design (BN-230): within ±0.1 dB of the analog prototype for bands away from Nyquist; near Nyquist a biquad cannot match it everywhere, so dsp_correctness asserts stated per-case tolerances (0.15–0.6 dB) and an envelope, all far inside the old bilinear (8.4 dB). The HD 650 AutoEq fixture test does not exist yet (R21.3-13)"),
    "R12-15": ("partial", "Engine crossfade exists and is tested (BN-145); host does not bump eqSwapGen yet"),
    "R8.1-05": ("covered", "dsp_bus TestBalanceIsUnityAtCentreAndLinear; dsp_correctness TestBalanceLaw"),
    "R8.1-06": ("covered", "dsp_null, dsp_bus TestStageReturnsToBitExactBypass"),
    "R8.3-01": ("covered", "dsp_bus TestEqStepIsSmoothed, TestGainRampHasNoStep; dsp_correctness zipper suite"),
    "R8.3b-01": ("covered", "Fixed lock-free SPSC event ring written only by the render path, control-thread side queue, one drainer merging by sequence (BN-232); NativeAudioEngine drains on one tf-transport thread; ctest transport_events, TransportEventPumpTest"),
    "R8.3b-02": ("partial", "All eight types are produced (plus Discontinuity), with item tokens (BN-232). The controller acts on TrackBoundary, EndOfStream and DecodeError only; Underrun, StreamDisconnected/Reopened, LoopWrap and CountInDone are delivered but not yet used"),
    "R8.3b-03": ("partial", "Each event carries its engine frame and a presentation time from getTimestamp (or the buffer fallback); the controller adopts a TrackBoundary at it (TransportEventsTest audible-frame test). The R8.3a-02 latency model is not in the stamp (BN-232)"),
    "R8.3b-05": ("covered", "Prepare-time and mid-track decode errors: the engine joins a pre-opened next item at the last decoded sample or stops and reports (BN-231, ctest transport_events); the controller records Library Health DECODE_FAILURE and hard-cuts; three in a row stop (BN-233, TransportEventsTest)"),
    "R8.6-07": ("covered", "dsp_correctness TestDitherOnlyWhenReducingDepth (16/24 dithered, float/int32 not); BN-202"),
    "R9.1-01": ("covered", "SessionTimeline.compose tested (H=10, K=50); TrackForgePlayer publishes it, a MediaController sees every window with per-row durations (TrackForgePlayerTimelineTest, BN-260)"),
    "R9.1-02": ("covered", "uid = queue row for every published window (SessionTimelineUidTest, TrackForgePlayerTimelineTest); mediaId = songId, cue child = its own row (BN-260)"),
    "R9.1-04": ("covered", "seekTo(index) maps to the published row (TrackForgePlayerTimelineTest); forward context jump keeps explicit rows up next and moves the cursor, history row replays (PlaybackControllerTest navigation cases, BN-260)"),
    "R18.0-01": ("covered", "Auto-open decision SetupFlow.shouldAutoOpen (SetupFlowTest), wired once per process in MainActivity; skippable (Skip, close, system back); Run setup again (BN-214, BN-262). Launch path checked on device by H4: a fresh install opened Setup on tf35 and tf35k16 (4 installs), and a relaunch after Done opened the library"),
    "R18.0-03": ("partial", "ScanDryRun: N matched / N orphans before commit, scanner rules and normKeys (ScanDryRunTest); confirm-before-commit flow (SetupFlowTest, BN-262); on device (H4) the preview showed '10 audio files would be scanned' before Add folder. The mirrored-tree diagram is a one-line text example, and the preview skips the minimum-duration filter, stem packs under MAIN roots and per-root variant mapping (BN-268)"),
    "R18.4-02": ("partial", "Swipe prev/next, double-tap action, long-press menu, suspended under lyrics (NowPlayingChromeTest, BN-265). Single tap = immersive not built (visualizer M4); ambient visualizer M4"),
    "R18.4-07": ("covered", "Toggleable secondary row: jump-back, practice, sleep timer, EQ, queue (NowPlayingChrome, BN-265); toggle parsing tested, layout not UI-tested"),
    "R18.4-10": ("partial", "Swipe-up queue peek on the art zone, toggle tested (NowPlayingChromeTest, BN-265). Variant badge surfaces not re-checked here"),
    "R18.8-01": ("partial", "System/light/dark, AMOLED (dark only), dynamic color (ThemeSettingsTest, BN-265). Accent-from-art is M2 per the registry"),
    "R8.6-02": ("partial", "Performance mode and buffer size reach the engine (OutputRouteControllerTest, BN-263); burst sizes resolved at open (ctest output). Auto switching at pause/seek is engine code not exercised by a host test; API 26 no-effect not checked"),
    "R8.6-08": ("partial", "Resampler quality reaches the engine from the setting (OutputRouteControllerTest, BN-263); recipes fixed to LQ/HQ/VHQ (ctest lane SoxrRecipe, static_assert against soxr.h, BN-267). Equal-rate bypass not re-checked here"),
    "R9.1-08": ("partial", "Five nexts advance five items under the test dispatcher (TransportEventsTest); no single FIFO actor, so production interleaving is not proven"),
    "R9.2-05": ("partial", "Media3 MediaButtonReceiver declared, the one MEDIA_BUTTON receiver in the package (PlaybackResumptionTest manifest case); without it Media3 refuses SystemUI's recent root, the cause of its onConnectFailed. onPlaybackResumption answers the persisted remote-visible queue and saved position (PlaybackResumption, BN-301/BN-302), and Media3 handing it back keeps the restored queue (PlaybackResumptionTest end-to-end PLAY through Media3 1.5.1); a cold-start play before the launch restore prepares and starts the persisted row, Resume on launch on or off (PlaybackControllerTest, BN-303). JVM/Robolectric only: the SystemUI card and a Bluetooth PLAY after process death are not verified on a device"),
    "R0.1-04": ("partial", "M1 and M2 rows (M2-A4); M3/M4/deferred listed by count"),
    # --- M2-A4 (settings inventory, secrets, online client), 2026-11-17 ----------------------
    "R19-01": ("covered", "M2-A4: every §19 row maps to registry keys or a disposition in docs/settings-inventory.json; SettingsInventoryTest fails on a missing, extra or different key"),
    "R3-02": ("partial", "M2-A4: §5-§20 requirement IDs map to M1/M2/M3/M4/deferred through SECTION_MILESTONE + ID_MILESTONE; this table lists M1 and M2 rows, later milestones by count. Not every §5-§20 feature without an ID is mapped"),
    "R4-14": ("partial", "M2-A4: devices.perDeviceRules is a versioned envelope (v2, delaySec→connectDelayMs migration; DeviceRulesTest) and recent searches carry a version (RecentSearchesTest). audio.outputProfiles, eq.presets and reverb.library payloads are not yet versioned"),
    "R4-15": ("partial", "M2-A4: KeystoreSecretStore (AES-GCM, Keystore key, noBackupFilesDir), DefaultSettingsRepository refuses secret writes, export records presence only, M1 plaintext migrated at launch (SecretStoreTest, SettingsJsonTest, Robolectric with a software key). Not run against the real AndroidKeyStore on a device; logs redaction relies on no value ever being logged"),
    "R15-05": ("partial", "M2-A4: Discogs/Musixmatch are secret rows backed by SecretStore (SecretStoreTest); the provider UIs that read them are B4/D1"),
    "R19.10-01": ("partial", "M2-A4: every key/token row is a masked secret, outside the settings table, never exported (SettingsRegistryTest, SettingsJsonTest, SecretStoreTest); the masked editor UI writes through SecretStore only once B4/D1 wire it"),
    "R15-02": ("partial", "M2-A4: UserAgent.format = TrackForge/<versionName> (<AppIdentity.CONTACT>), versionName from PackageManager, sent by OnlineClient to MusicBrainz and LRCLIB (OnlineClientTest). The contact is the project repo URL pending the owner (BN-452)"),
    "R15-09": ("covered", "M2-A4: OnlineClient: per-provider token buckets (MusicBrainz ≤1 req/s), serial lanes plus one request in flight app-wide, 429/503 Retry-After (seconds or HTTP-date) with jittered backoff, HTTPS only; MusicBrainzLookup and HttpLrclibClient use it (OnlineClientTest). Discogs ToS verification is D1's"),
    "R21.3-38": ("partial", "M2-A4: OnlineClientTest covers the UA format, the ≤1 req/s bucket and Retry-After; LRCLIB is keyless; no Genius client exists. 'Musixmatch runs only with a user key' is B4's test"),
    "R19.10-06": ("covered", "M2-A4: meta.backupTagsBeforeWrite removed (purged on upgrade), always-on info row; DefaultTagEditorRepository backs up unconditionally (TagEditorRoomIntegrationTest with a stale 'false')"),
    "R14-18": ("partial", "M2-A4: the §19.11 info row states the reversible query-time filter and the unrecoverable earlier drops (SettingsRegistryTest). The play_events KDoc half and the query-time filter itself are B3's"),
    "R18.1-02": ("covered", "LibraryTabs.libraryViews/toggleLibraryView (LibraryTabsTest); M2-A4 added citations"),
    "R18.1-03": ("covered", "LibraryTabs.parse keeps legacy ids, libraryViews ignores them (LibraryTabsTest legacy six-tab case); M2-A4 added citations"),
    "R19.8-01": ("covered", "LibraryTabs.toggleLibraryView refuses the last view (LibraryTabsTest)"),
    "R19.8-02": ("covered", "Legacy six-tab values read without loss (LibraryTabsTest)"),
    "R7-20": ("partial", "M2-A4: RecentSearches codec (versioned, capacity 10, nothing recorded in incognito; RecentSearchesTest) and the internal key; the store, toggle wiring and UI are B1/C1"),
    "R19.13-01": ("partial", "M2-A4: privacy.revealPrivate is a session-only registry row the repository never persists or exports (SettingsJsonTest); reveal-end triggers are D2's"),
    "R19.11-04": ("partial", "M2-A4: Clear history action + internal history.clearedBefore declared; C4 wires the watermark move"),
}

SECTIONS_SKIP_DIRS = {".git", "build", ".gradle", "third_party", ".idea", ".claude", "node_modules", ".cxx"}
CHECKER_SUBJECTS = {"R21.4-02", "R0.1-04"}
TEST_SOURCE_RE = re.compile(r"(Tests?\.(kt|java)|_tests?\.(cpp|cc|c))$")
CODE_EXT = (".kt", ".kts", ".java", ".cpp", ".h", ".c", ".cc", ".py", ".sh", ".yml", ".xml", ".txt")


def related(prefix, section):
    """Same section, or one is a dotted ancestor of the other (8.3a in 8, 21.3 in 21)."""
    a, b = prefix.split("."), section.split(".")
    n = min(len(a), len(b))
    return a[:n] == b[:n]


def parse_plan(text):
    """{id: (section, keyword, statement)} for every bracketed ID, plus the ordered list."""
    reqs, order = {}, []
    section = "0"
    heading_must = False
    for line in text.splitlines():
        m = HEADING_RE.match(line)
        if m:
            section = m.group(2)
            heading_must = "(MUST)" in m.group(3)
            continue
        for rid in DEF_RE.findall(line):
            if rid in reqs:
                continue
            prefix = rid[1:rid.index("-")]
            # A bracketed ID of another section on this line is a citation; keep looking.
            if not related(prefix, section):
                continue
            if "MUST" in line or heading_must:
                kw = "MUST"
            elif "SHOULD" in line:
                kw = "SHOULD"
            else:
                kw = "MUST"  # keyed statements are MUST/SHOULD (R0.1-01); unmarked read as MUST
            stmt = re.sub(r"\s+", " ", DEF_RE.sub("", line)).strip(" -*")
            reqs[rid] = (prefix, kw, stmt)
            order.append(rid)
    # Any bracketed ID never seen in its own section (defined inside a table, for example).
    for rid in DEF_RE.findall(text):
        if rid not in reqs:
            reqs[rid] = (rid[1:rid.index("-")], "MUST", "")
            order.append(rid)
    return reqs, order


def milestone(rid, prefix):
    if rid in ID_MILESTONE:
        return ID_MILESTONE[rid]
    return SECTION_MILESTONE.get(prefix, "—")


def scan_citations():
    """{id: ([main files], [test files])} from the repository sources."""
    cites = {}
    for dirpath, dirnames, filenames in os.walk(ROOT):
        dirnames[:] = [d for d in dirnames if d not in SECTIONS_SKIP_DIRS]
        for name in filenames:
            if not name.endswith(CODE_EXT):
                continue
            path = os.path.join(dirpath, name)
            rel = os.path.relpath(path, ROOT).replace(os.sep, "/")
            if rel.startswith("tools/traceability/"):
                continue
            try:
                with open(path, encoding="utf-8", errors="replace") as f:
                    body = f.read()
            except OSError:
                continue
            in_test_tree = "/src/test/" in rel or "/src/androidTest/" in rel
            if in_test_tree and not TEST_SOURCE_RE.search(name):
                continue  # fixtures, fakes and build files under test/ are not tests
            is_test = in_test_tree
            ids = set(ID_RE.findall(body))
            if rel.endswith("/TraceabilityCheckTest.kt"):
                # The checker's own test uses other IDs only as parser samples; it covers
                # nothing but the traceability requirements themselves.
                ids &= CHECKER_SUBJECTS
            for rid in ids:
                main, tests = cites.setdefault(rid, ([], []))
                (tests if is_test else main).append(rel)
    return cites


def short(paths, limit=3):
    if not paths:
        return "—"
    names = sorted(set(paths))
    def label(p):
        if "/src/" in p:
            module, _, rest = p.partition("/src/")
            return f"{module}:{rest.rsplit('/', 1)[-1]}"
        return p
    shown = ", ".join(f"`{label(p)}`" for p in names[:limit])
    return shown + (f" (+{len(names) - limit})" if len(names) > limit else "")


def esc(s):
    return s.replace("|", "\\|")


def statuses(target_ms):
    """[(id, keyword, status)] for one milestone, with the same derivation as `generate`."""
    with open(PLAN, encoding="utf-8") as f:
        reqs, order = parse_plan(f.read())
    cites = scan_citations()
    out = []
    for rid in order:
        prefix, kw, _ = reqs[rid]
        if milestone(rid, prefix) != target_ms:
            continue
        main, tests = cites.get(rid, ([], []))
        status = "covered" if tests else ("partial" if main else "missing")
        if rid in MANUAL:
            status = MANUAL[rid][0]
        out.append((rid, kw, status))
    return out


def gate(target_ms):
    """§21.4 [R21.4-02]: a MUST with no test or gate blocks its milestone."""
    rows = statuses(target_ms)
    blocking = [rid for rid, kw, status in rows if kw == "MUST" and status == "missing"]
    print(f"gate {target_ms}: {len(rows)} requirements, {len(blocking)} MUST rows with no test or check")
    for rid in blocking:
        print(f"  {rid}")
    return 1 if blocking else 0


def generate(out=OUT):
    with open(PLAN, encoding="utf-8") as f:
        reqs, order = parse_plan(f.read())
    cites = scan_citations()
    rows, by_ms = [], {}
    counts = {ms: {"covered": 0, "partial": 0, "missing": 0} for ms in ("M1", "M2")}
    for rid in order:
        prefix, kw, stmt = reqs[rid]
        ms = milestone(rid, prefix)
        by_ms.setdefault(ms, []).append(rid)
        if ms not in ("M1", "M2", "all"):
            continue
        main, tests = cites.get(rid, ([], []))
        status = "covered" if tests else ("partial" if main else "missing")
        note = ""
        if rid in MANUAL:
            status, note = MANUAL[rid]
        else:
            note = "citation-derived"
        counts["M2" if ms == "M2" else "M1"][status] += 1
        text = stmt if len(stmt) <= 110 else stmt[:107].rstrip() + "…"
        gate = f"R21.4-03 {GATE[rid]}" if rid in GATE else {"M1": "R21.4-03", "M2": "R21.4-04"}.get(ms, "every gate")
        rows.append(f"| {rid} | {kw} | {ms} | {esc(text)} | {short(main)} | {short(tests)} | {gate} | **{status}** | {esc(note)} |")

    def pick(kw, m2):
        return [r for r in rows if r.split("|")[2].strip() == kw and (r.split("|")[3].strip() == "M2") == m2]
    must_rows, should_rows = pick("MUST", False), pick("SHOULD", False)
    m2_must_rows, m2_should_rows = pick("MUST", True), pick("SHOULD", True)
    header = "| ID | Kw | MS | Requirement (plan v1.1, abridged) | Code | Tests | §21.4 gate | Status | Notes |\n|---|---|---|---|---|---|---|---|---|"
    other = "\n".join(
        f"| {ms} | {len(ids)} | {', '.join(ids[:6])}{' …' if len(ids) > 6 else ''} |"
        for ms, ids in sorted(by_ms.items()) if ms not in ("M1", "M2", "all")
    )
    c1, c2 = counts["M1"], counts["M2"]
    doc = f"""# Traceability (M1, M2)

Plan: `trackforge-design-plan.md` v1.1. Required by §0.1 [R0.1-04] and §21.4 [R21.4-02]: every requirement ID maps to its milestone, the §21.3 test (or named manual check) that covers it, and the §21.4 gate. A MUST with no test or gate blocks its milestone.

**Generated** by `python tools/traceability/traceability.py generate`; **checked** by `… check` and by the JVM test `TraceabilityCheckTest` (core:common, runs in `testDebugUnitTest`), which fail when this file cites an R-id that the plan does not define. Regenerate after adding citations; edit verdicts in the script's `MANUAL` table, not here.

How the rows are derived:
- **IDs**: every bracketed `[R…]` ID in the plan, at the statement that defines it. Keyword: MUST unless the statement says SHOULD only (R0.1-01 keys only MUST/SHOULD statements).
- **Milestone**: from §3's milestone lists, section by section, with per-ID overrides for sections that span milestones (§21.1 budgets and §21.3 tests by the §21.4 gate that lists them, §20 `.wseq` import with the M1 EQ editors). §5 is assigned to M1 as "Scanner v1" wholesale, although its folder-rule and Library Health parts are M2 in §3. "all" = governance every gate re-runs.
- **Code / Tests**: source files that cite the ID (R0.1-01 asks code and tests to cite IDs). Up to three are shown.
- **Status**: *covered* = a test file cites the ID; *partial* = only production code cites it; *missing* = nothing does. That is **citation-derived** and says nothing about what a test asserts. Rows with a note other than "citation-derived" were **hand-checked** (the §21.4 [R21.4-03] gate rows and the rows G3 touched); their verdict overrides the derived one.

Totals for M1 + all rows: covered {c1['covered']}, partial {c1['partial']}, missing {c1['missing']}. Totals for M2 rows: covered {c2['covered']}, partial {c2['partial']}, missing {c2['missing']}. Many citation-derived "covered" rows have not been read against their tests, and "missing" often means only that the code does not cite the ID. Treat the table as the starting map that R21.4-02 asks for, not as a gate verdict. The M1 gate verdicts are in `docs/verification/2026-11-17-m1-emulator.md`.

## M1 MUST requirements

{header}
{chr(10).join(must_rows)}

## M1 SHOULD requirements

{header}
{chr(10).join(should_rows)}

## M2 MUST requirements

{header}
{chr(10).join(m2_must_rows)}

## M2 SHOULD requirements

{header}
{chr(10).join(m2_should_rows)}

## Requirements outside M1 and M2 (not mapped here)

| Milestone | IDs | First IDs |
|---|---|---|
{other}
"""
    with open(out, "w", encoding="utf-8", newline="\n") as f:
        f.write(doc)
    print(f"wrote {out}: {len(rows)} rows {counts}")


def check(path=OUT, plan=PLAN):
    with open(plan, encoding="utf-8") as f:
        defined = set(DEF_RE.findall(f.read()))
    with open(path, encoding="utf-8") as f:
        cited = set(ID_RE.findall(f.read()))
    unknown = sorted(cited - defined)
    if unknown:
        print("traceability: R-ids not defined in the plan: " + ", ".join(unknown), file=sys.stderr)
        return 1
    print(f"traceability: {len(cited)} cited R-ids all exist in the plan")
    return 0


if __name__ == "__main__":
    cmd = sys.argv[1] if len(sys.argv) > 1 else "check"
    if cmd == "generate":
        target = sys.argv[2] if len(sys.argv) > 2 else OUT
        generate(target)
        sys.exit(check(target))
    if cmd == "gate":
        sys.exit(gate(sys.argv[2] if len(sys.argv) > 2 else "M2"))
    sys.exit(check())
