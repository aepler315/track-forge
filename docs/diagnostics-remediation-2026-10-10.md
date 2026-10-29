# Build/test diagnostics remediation — October 10, 2026

## Verified results

- Fresh baseline debug assembly, Android-test compilation, full `test` task and debug lint succeeded.
- Baseline app device tests: 4/4 failed in Espresso input injection; engine device tests: 2/2 passed.
- After remediation: full JVM validation succeeded (946 test executions across debug and release variants, zero failures/errors).
- Device validation on SM-S948U1 / Android 17: app 4/4 and engine 2/2 passed, including real playback, variant switching and practice speed selection.
- Release assembly (including R8/resource shrinking) and release lint succeeded. Release APK is unsigned.
- Final release lint: zero errors, 47 warnings (42 dependency-update occurrences, 4 AGP-version occurrences, 1 target-SDK warning).
- Final JVM/debug validation emitted no Kotlin compiler warnings.
- Host CMake/CTest production-native target: 1/1 passed.
- Release APK passed `zipalign -c -P 16 -v 4`. All packaged arm64-v8a and x86_64 ELF LOAD segments have at least 16 KB alignment. Some 32-bit ELF segments remain 4 KB aligned; no claim of all-ABI 16 KB ELF alignment is made.
- `git diff --check` passed; existing working-tree work was preserved.

## Changes

- Coordinated AndroidX Test core/rules/runner 1.7.0 and Espresso 3.7.0 update; resolved runtime graph retains Compose UI test 1.7.6 and selects Espresso 3.7.0. Official release notes describe replacing reflective `InputManager.getInstance` access with `getSystemService`.
- Explicit JUnit Platform launcher 1.11.3 runtime dependency for modules using JUnit Platform (aligned with existing Jupiter 5.11.3).
- AutoMirrored queue/playlist icons; widget API-31 attributes moved to `xml-v31`; adaptive/themed launcher icon declared.
- Valid launcher shortcut usage reporting, including Search, with focused regression tests.
- Exported Media3 service retained for controller discovery; session connection rejects untrusted controllers. Its narrowly scoped lint exemption is documented in the manifest. Rejection regression test passes; Android Auto and third-party controller compatibility still need manual verification.
- Reused JSON encoders/decoders; scoped coroutine experimental API opt-in; deprecated parcelable retrieval replaced by IntentCompat.
- Device fixtures use a debug-only Hilt entry point instead of ViewModel reflection. A custom instrumentation runner redirects only `trackforge.db` to a fresh test-only database; WorkManager paths and the real library database are not redirected/deleted.
- Practice test scrolls the toggle and nested list using semantics. Existing timeout values were not increased; the WAV fixture was extended from 3 seconds to 60 seconds so playback remains live during UI assertions.

## Important limitations / remaining work

1. The device's preexisting schema-3 library has no registered migration path to schema 9. This is a real upgrade compatibility issue, not fixed by isolating test data. Do not delete user data or add destructive fallback to conceal it; reconstruct/validate the supported historical schemas before implementing migrations.
2. Broad AGP/Kotlin/KSP/Compose/Room/Media3/other runtime upgrades and target-SDK migration are intentionally deferred to separately validated coordinated batches. Dependency lint occurrences repeat across modules; they are not unique upgrade requests.
3. Gradle still reports AGP-owned Boolean-property/null-attribute deprecations and an SDK XML tooling mismatch. Native symbol stripping warnings remain. No blanket warning suppression was introduced.
4. Launcher icon appearance, RTL, widgets on API 26–30 and 31+, shortcut integration, notifications and Android Auto require manual checks; the automated results do not establish these.
5. Device UI tests require an awake, unlocked device. Dozing produced misleading missing-Compose-hierarchy failures; waking and dismissing a non-secure keyguard resolved them. Secure lock bypass is not attempted.
6. Moving the icon resource directory exposed stale incremental AGP resource state. Explicit debug/release resource regeneration resolved it without resetting source changes.

## Reproduction

From `V:/Development/track-forge`, use `diagnostics-validation.ps1 -Stage verify`, `-Stage device`, `-Stage release`, or `-Stage dependencies`. The script uses the Windows wrapper and local Android Studio JBR, refreshes resource tasks and saves stage-specific logs/exit codes. Local `diagnostics-*.log` and `.exit` artifacts are ignored by Git. Reports remain under the modules' normal build report directories.

Canonical external references: Android Developers AndroidX Test release notes; Android Developers `MediaSession.ControllerInfo.isTrusted` API reference. Dependency versions were chosen for this minimal fix, not claimed to be the latest available versions.