# TrackForge

A power-user Android music player: gapless/crossfade playback, variant & stem
mixing, practice loops, a full native DSP bus (trim, ReplayGain, pitch-locked
time-stretch, EQ, plate reverb, limiter, dither), Android Auto, home-screen
widgets, and a private-folder vault.

Status: **M1 milestone** (`0.1.0-m1`), pre-release. The single source of truth
for product/engineering decisions is [`trackforge-design-plan.md`](trackforge-design-plan.md);
Kotlin/C++ code comments cite its `§` sections throughout.

## Modules

| Module | Purpose |
| --- | --- |
| `:app` | Application, `MediaLibraryService` (notification/lock-screen/AVRCP/Auto), widgets, shortcuts |
| `:core:model` | Immutable domain entities |
| `:core:database` | Room (schema JSONs exported to `core/database/schemas/`) |
| `:core:data` | Repositories: library, queue, playlists, search, stats, privacy, lyrics, tags, waveform |
| `:core:common` | Pure logic: parsers (CUE/LRC/M3U8), play windows, variant matching, DSP math — the unit-test workhorse |
| `:core:settings` | Settings registry + typed keys |
| `:engine:audio` | C++ Oboe engine (`libtrackforge_engine.so`) + JNI surface, published to `:app` via prefab |
| `:feature:*` | Compose screens + ViewModels per tab |

## Getting an APK

Every green build of `main` has a debug APK attached: [Actions → CI](https://github.com/aepler315/track-forge/actions/workflows/ci.yml?query=branch%3Amain),
open the newest run, and download `TrackForge-debug-apk-…` under Artifacts. See
[docs/ci.md](docs/ci.md) for installing one build over another.

## Playing from a Plex server

Settings → Library → Music folders → **Add from a Plex server…** signs in to Plex and lists the
folders of the server's music libraries; choose which are Main, Instrumentals and Stems. The
folders must belong to a Plex *music* library, and the server's *Secure connections* setting must
be Preferred or Required (TrackForge uses HTTPS only). Limits: BN-460 and BN-461 in
[`docs/build-notes.md`](docs/build-notes.md).

## Building

Prerequisites (see `gradle/libs.versions.toml` for pinned versions):

- JDK 17 or 21 for the build; the Gradle daemon needs a JDK 21 of any vendor (`gradle/gradle-daemon-jvm.properties`; Android Studio's jbr qualifies)
- Android SDK 35 + **NDK r28.2.13676358** + CMake ≥ 3.22.1
- `local.properties` with `sdk.dir=...`

Run builds from a **Windows shell** (`gradlew.bat`); the WSL-side wrapper has no
JDK available:

```
gradlew.bat :app:assembleDebug          # full build incl. native engine
gradlew.bat test                        # all JVM unit tests
gradlew.bat :core:common:testDebugUnitTest
```

Known environment quirk: with an IDE open, Gradle may fail to delete
`build/generated/res/resValues/debug` (Windows file locks). Close the IDE or
stop its daemons (`gradlew.bat --stop`) before running tests.

## Line endings

`.gitattributes` pins first-party sources to LF in the index and on checkout,
so `core.autocrlf` is not needed on either side. `gradlew.bat` stays CRLF
(Windows batch), and vendored binaries (`*.so`, `gradle-wrapper.jar`) are
excluded from normalization.

## Database migrations

Schema JSONs are exported to `core/database/schemas/dev.trackforge.player.core.database.AppDatabase/`
on every version bump (v9 is the first exported schema). The production builder has **no
destructive fallback** — an unmapped bump crashes at DB open instead of silently wiping
user data, and `AppMigrationsTest` fails the build when `AppDatabase.VERSION` advances
without a contiguous migration chain. To bump:

1. Raise `AppDatabase.VERSION` in `core/database/.../AppDatabase.kt`.
2. Commit the schema JSON KSP generates under `core/database/schemas/`.
3. Write the `Migration(old, new)` and register it in `AppMigrations.ALL`.
4. Add a `MigrationTestHelper` test (room-testing + Robolectric, same pattern as the
   `:core:data` integration tests) and run `gradlew.bat :core:database:testDebugUnitTest`.

## Playback error state

`EnginePlaybackState.error` latches the latest engine transport failure instead of a
log-only swallow: `NativeAudioEngine` sets it (stage + uri + message), `PlaybackController.engineError`
exposes it to UI/session consumers, and it clears only on a successful `prepare()`.
Latest failure wins; state polling preserves the latch. Stages: PREPARE, PREPARE_FALLBACK
(silence-clock only), PREPARE_NEXT, TRANSITION, OUTPUT_STREAM, STEMS, VARIANT_SWAP.

## Third-party / licensing

FFmpeg 7.1.1, soxr 0.1.3, and signalsmith-stretch are vendored under
`engine/audio/src/main/cpp/third_party/`. Each LGPL library builds as **its own
shared library** (`libffmpeg.so`, `libsoxr.so`) — never statically linked into
`libtrackforge_engine.so` — with prebuilt binaries + license files tracked in
VCS and full sources reproducible via the build scripts in the same folders.