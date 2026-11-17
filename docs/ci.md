# Continuous integration

`.github/workflows/ci.yml` runs on every push, pull request and manual dispatch. It needs no
secrets: it builds debug plus the unsigned release APKs that the release native gates read,
signs nothing and uploads only test, lint and native-gate reports as workflow artifacts (kept for
14 days), and only from a failed Gradle job; a failed upload never fails the job. The Gradle daemon runs on JDK 21 of any vendor, so each Gradle job installs Temurin 21
next to its matrix JDK. History and deviations: BN-084, BN-160, BN-161, BN-180 in
`docs/build-notes.md`.

## Jobs

| Check name (as GitHub shows it) | What it runs | §21 gates covered |
|---|---|---|
| `Unit tests, assemble, lint (JDK 17)` | `./gradlew testDebugUnitTest :app:assembleDebug lintDebug :engine:audio:nativeHostTests -PrequireNativeHostTests=true :app:verifyReleaseNativeAlignment :app:verifyReleaseNativePackaging :app:verifyReleaseLicences` | Every JVM and Robolectric unit test in every module, among them `the-black.regression` (`SearchRepositoryRoomIntegrationTest`), the variant matcher corpus (`VariantMatchingTest`) and the stem mix logic (`StemMixTest` and related). Also the debug APK, Android lint, the native host suite through the same Gradle task that `check` uses, and the release native gates (R21.3-48, R21.3-49, R21.1-11; BN-250) on the R8 release APKs |
| `Unit tests, assemble, lint (JDK 21)` | Same as JDK 17, without the native host suite and the release native gates | The same JVM gates on the newer JDK |
| `Native host tests (plain)` | CMake + Ninja + ctest on `engine/audio/src/test/cpp` | Offline render harness (R21.3-01), DSP null and limiter transparency (R21.3-02/03), DSP bus correctness, M1 format-matrix gapless with full DSP on host formats (R21.3-05), dual front end, decode lanes, reverb plate, DSD conditioner, tag logic |
| `Native host tests (address)` | Same, built with `-DTF_SANITIZER=address` | The same suites under AddressSanitizer |

Not in CI (BN-084 exit criteria): instrumented and managed-device runs (the browse → play →
variant switch → practice smoke, API 26 FTS creation, 16 KB page-size boot), the compressed-format
half of the format matrix (FFmpeg is not linked into the host build), and every §21.5 performance
gate (REF-P only). Those stay manual or on the emulator lane.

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

## Linting the workflow

`actionlint` 1.7.7, with shellcheck 0.10.0, reports no findings on `ci.yml`. To re-run it, use
the release binary from github.com/rhysd/actionlint:
`actionlint -shellcheck <path-to-shellcheck> .github/workflows/ci.yml`.
