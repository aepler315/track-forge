# Continuous integration

`.github/workflows/ci.yml` runs on every push, pull request and manual dispatch. It needs no
secrets: it builds debug plus the unsigned release APKs that the release native gates read and
signs no release. A green build of `main` uploads the debug APKs (see below); a failed Gradle job
uploads its test, lint and native-gate reports (kept for 14 days). A failed upload never fails the
job. The Gradle daemon runs on JDK 21 of any vendor, so each Gradle job installs Temurin 21
next to its matrix JDK. History and deviations: BN-084, BN-160, BN-161, BN-180 in
`docs/build-notes.md`.

## Debug APK of every `main` build (BN-467)

Open the run under Actions → CI → the push to `main` and download `TrackForge-debug-apk-<run>`
(sign-in to GitHub needed; the repository is public, so anyone signed in can). The zip holds
`app-arm64-v8a-debug.apk` for almost every phone and `app-armeabi-v7a-debug.apk` for old 32-bit
ones, and is kept for 30 days.

Android installs one build over another only when both have the same signing key. Set the
repository secret `DEBUG_KEYSTORE_BASE64` to the base64 of a debug keystore (store and key password
`android`, alias `androiddebugkey`) and every APK uses it. Without the secret each run signs with a
new key, so the previous build has to be uninstalled first. Never commit the keystore: the
repository is public.

## Jobs

| Check name (as GitHub shows it) | What it runs | §21 gates covered |
|---|---|---|
| `Unit tests, assemble, lint (JDK 17)` | `./gradlew testDebugUnitTest :app:assembleDebug lintDebug :engine:audio:nativeHostTests -PrequireNativeHostTests=true :app:verifyReleaseNativeAlignment :app:verifyReleaseNativePackaging :app:verifyReleaseLicences` | Every JVM and Robolectric unit test in every module, among them `the-black.regression` (`SearchRepositoryRoomIntegrationTest`), the variant matcher corpus (`VariantMatchingTest`) and the stem mix logic (`StemMixTest` and related). Also the debug APK, Android lint, the native host suite through the same Gradle task that `check` uses, and the release native gates (R21.3-48, R21.3-49, R21.1-11; BN-250) on the R8 release APKs |
| `Unit tests, assemble, lint (JDK 21)` | Same as JDK 17, without the native host suite and the release native gates | The same JVM gates on the newer JDK |
| `Native host tests (plain)` | CMake + Ninja + ctest on `engine/audio/src/test/cpp` | Offline render harness (R21.3-01), DSP null and limiter transparency (R21.3-02/03), DSP bus correctness, M1 format-matrix gapless with full DSP on host formats (R21.3-05), dual front end, decode lanes, reverb plate, DSD conditioner, tag logic |
| `Native host tests (address)` | Same, built with `-DTF_SANITIZER=address` | The same suites under AddressSanitizer |

Not in per-commit CI (BN-084 exit criteria): instrumented runs (they run nightly, see below), the
compressed-format half of the format matrix (FFmpeg is not linked into the host build), and every
§21.5 performance gate (REF-P only). The nightly includes the browse → play → variant switch →
practice smoke (`LibraryPlaybackFlowTest`). Still in no workflow at all: fuzzers (none exist yet),
EMU-X posture and resize tests, and the API 26 FTS creation test (M2) (BN-321).

## Nightly emulator matrix

`.github/workflows/nightly-emulator.yml` is the §21.6 [R21.6-02] nightly tier (BN-320, gaps in
BN-321). It runs `./gradlew connectedDebugAndroidTest` (app, core:database and engine:audio, the
modules with instrumented sources) on one hosted x86_64 emulator per §21.5 tier, through
`reactivecircus/android-emulator-runner@v2.38.0`. It needs no secrets and signs nothing.

| Tier (check name `Instrumented tests (<tier>, API <n>)`) | Image | Profile, RAM |
|---|---|---|
| EMU-26 (minSdk floor) | `system-images;android-26;google_apis;x86_64` | `pixel_5`, 2 GB |
| API-30 | `android-30;google_apis;x86_64` | `pixel_5`, 2 GB |
| EMU-35 | `android-35;google_apis;x86_64` | `pixel_5`, 2 GB |
| API-37 | `android-37.0;google_apis;x86_64` | `pixel_5`, 2 GB |
| EMU-X (expanded width) | `android-35;google_apis;x86_64` | `pixel_tablet`, 3 GB |
| EMU-16K (16 KB pages) | `android-35;google_apis_ps16k;x86_64` (the image H4 used, BN-284) | `pixel_5`, 3 GB |

**Triggers and ref.** `schedule` at 07:30 UTC, and `workflow_dispatch` with two optional inputs:
`ref` (what to test) and `tiers` (comma-separated, default `all`). GitHub runs `schedule`, and lists
a workflow for manual dispatch, only from the copy on the default branch (`main`), so **the nightly
does nothing until this file is merged to `main`** (owner action). The tested ref is `inputs.ref`,
else the repository variable `NIGHTLY_REF` (Settings → Secrets and variables → Actions →
Variables; for example `build/m1`), else the branch the run started on. A first job resolves the
ref to one SHA that every tier tests. On a scheduled run it skips the matrix when that ref has no
commit from the last 24 hours.

**Emulator.** A udev rule opens `/dev/kvm` to the runner user, and `disable-linux-hw-accel: false`
makes a runner without KVM fail at boot instead of running unaccelerated. The debug and test APKs
are built before the emulator starts. The in-emulator Gradle run uses a 2 GB heap because
private-repo runners have 2 vCPU and 7 GB, and two tiers boot a 3 GB guest.

**Uploads.** None on success. When a tier fails it uploads
`**/build/reports/androidTests/connected/` and `**/build/outputs/androidTest-results/connected/`
(7 days) with `continue-on-error`, the BN-180 convention. The account's artifact quota is
exhausted, so expect that upload to fail. The job log still has Gradle's failure summary.

**Caches.** Same NDK/CMake key as `ci.yml`. Per-tier AVD cache (`~/.android/avd/*`, a booted
snapshot, key `avd-v1-<tier>-<api>-<target>-x86_64-<profile>-<ram>`). The system image itself is
downloaded on each run. Only the EMU-35 tier writes the Gradle cache and the `ccache-nightly-` key;
the other tiers read them. A run on `main` can read only `main`'s caches, not CI's branch caches,
so the ccache restore falls back to CI's `ccache-android-…-jdk17-` prefix only on manual runs on a
branch where CI ran. Six AVD snapshots (likely 1–3 GB each) can push CI's caches out of the
repository's 10 GB LRU budget. If that happens, drop the AVD cache steps or the tiers you need least.

**Cost.** A full night is about six jobs of 40–70 min each. On a private repository that counts
against the account's included Actions minutes. The 24-hour skip and the `tiers` input are the
controls. Disable the workflow in the Actions tab to stop it entirely.

**Not yet verified (BN-321).** No hosted run has happened. KVM on 2-vCPU private runners, the
action's handling of `api-level: 37.0`, and the ps16k image booting on a hosted runner are untested.
The suite has only ever run on API 35 (tf35, tf35k16), never on API 26, 30, 37 or a tablet.

## Recommended required checks (owner action)

Branch protection is a repository setting. CI does not configure it. Recommended for `main` and
`build/*`:

- `Unit tests, assemble, lint (JDK 17)`: holds `the-black.regression`, the matcher corpus,
  stem-sync logic and the native suite through Gradle (§21.4 R21.4-03/04/05)
- `Native host tests (plain)`: DSP null tests and the M1 gapless format matrix
- `Native host tests (address)`: memory safety of the engine sources
- Optional: `Unit tests, assemble, lint (JDK 21)`

In the GitHub UI: Settings → Branches → Add rule → "Require status checks to pass before merging".
Then pick the names above. They appear only after the workflow has run once on a branch.

## Caching

- **Gradle**: `gradle/actions/setup-gradle@v5`, which covers the wrapper, dependencies and the
  local build cache. v5 is the last MIT-licensed caching release. v6 moved caching into the
  proprietary `gradle-actions-caching` component, under Gradle's terms of use. If you move to v6,
  set `cache-provider: basic` (the MIT provider, v6.1+) unless the owner accepts those terms. Pushes on any branch write the cache and pull
  requests only read it. Writes are not limited to `main`, because `main` rarely runs CI.
- **NDK and CMake**: `actions/cache` keeps `$ANDROID_HOME/ndk/<NDK_VERSION>` and
  `cmake/<CMAKE_VERSION>`, keyed on both versions. On a hit, `sdkmanager` skips them.
- **Compiler output**: ccache. The host jobs pass `-DCMAKE_CXX_COMPILER_LAUNCHER=ccache`. The
  Android job passes `-Ptrackforge.ccache=true`, which adds the launcher to the NDK
  `externalNativeBuild` arguments and to the Gradle native host task. The flag is opt-in, so local
  builds keep their configuration. The cache key hashes the engine sources and restores from the
  newest prefix. `.cxx/` and CMake build directories are not cached, because a fresh checkout
  changes every mtime and ninja would rebuild anyway.

Keep `NDK_VERSION` and `CMAKE_VERSION` in the workflow in step with
`engine/audio/build.gradle.kts`.

## Native host tests locally

`./gradlew :engine:audio:nativeHostTests` (also part of `check`) configures, builds and runs the
host suite into `engine/audio/build/native-host-tests/<plain|sanitizer>`. It looks for cmake,
ctest and ninja on PATH, then in the Android SDK's `cmake/<version>/bin`, and for a host C++
compiler (`c++`, `g++`, `clang++`, `cl`, or `CXX`). If one is missing, the task logs
`Native host tests SKIPPED: …` and does nothing. Under `CI=true` or `-PrequireNativeHostTests=true`
it fails instead. `-PnativeHostSanitizer=address` builds the ASan variant (GCC or Clang).

On Windows, run ctest from PowerShell or through Gradle. It hangs under Git Bash.

## Linting the workflows

`actionlint` 1.7.7, with shellcheck 0.10.0, reports no findings on `ci.yml` or
`nightly-emulator.yml` (rechecked 2026-11-17, BN-320). To re-run it, use the release binaries
from github.com/rhysd/actionlint and github.com/koalaman/shellcheck, or
`go install github.com/rhysd/actionlint/cmd/actionlint@v1.7.7`:
`actionlint -shellcheck <path-to-shellcheck> .github/workflows/ci.yml .github/workflows/nightly-emulator.yml`.
