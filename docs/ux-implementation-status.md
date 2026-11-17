# UX implementation status — October 7, 2026 (settings items refreshed November 16, 2026)

> **Update 2026-11-16 (P5 settings/output):** the settings root now shows the sixteen §19 entries directly
> (task groups retired, BN-009); search hits jump to and flash the setting; registry keys carry an
> availability state and non-available keys render disabled with "Arrives in Mx"/"Deferred" (R19-03, BN-027);
> Quick rescan (planned) and Full rescan (available) are separate rows; "Library tabs" is now
> "Library views" (BN-002). Lines below that contradict this are historical.

## Implemented foundation

- Four stable primary destinations: Library, Folders, Playlists, Search.
- Artists, Albums and Songs are Library views; legacy order/visibility settings remain compatible.
- Settings, music-source management, Queue and Now Playing open above the browse context.
- ~~Settings organized into seven task-based groups~~ — superseded 2026-11-16: sixteen §19 root entries.
- Unavailable settings (every control type, via registry availability) are disabled and labelled with their milestone rather than silently doing nothing.
- Full rescan is available; Quick rescan is listed disabled ("Arrives in M1") until the scanner diffs by (relPath, size, mtime).
- Empty library screens link directly to music folder setup.
- Folders browses playable music with private-folder filtering; source management is separate.
- Songs has visible overflow buttons, new-playlist creation, submenu return and working Practice access.
- Playlist renaming requires Save; playlist deletion and queue clearing require confirmation.
- System Back handles existing artist/album/playlist/settings detail state.
- Artist/album sorting shows explicit choices rather than cycling silently.
- Now Playing can scroll; speed/pitch presets wrap.

## Second implementation slice

- Search now includes artist and album groups alongside the existing ranked/fuzzy song results.
- Search details have Play all, visible song actions, and Back to the preserved query/results.
- Search query and detail selection use SavedStateHandle; result and detail scroll positions are separate.
- Group results and detail tracks honor privacy, recursive search exclusions, missing-file and cue-source visibility.
- Playlist details offer searchable multi-selection Add songs, including when empty, plus Shuffle.
- Picker selection survives recreation; additions are atomic with success/error feedback.
- Selected playlist and rename drafts survive recreation.
- Queue removal offers snackbar Undo for the most recent removal. Structural queue changes invalidate recovery;
  restoring an entry preserves its identity/order without rewinding playback or selecting it again.
- Added regressions for group matching/exclusions, duplicate queue identity, stale Undo, and batch playlist rollback.

## Validation

- Debug app assembly and instrumentation-source compilation succeeded.
- Core settings unit tests: 48 tests, zero failures/errors (including library visibility and group coverage).
- Second-slice validation: core data 277 tests, queue feature 1 test, settings 48 tests; zero failures/errors.
- Debug assembly and instrumentation-source compilation also passed for the second slice.
- `git diff --check` passed.
- Connected smoke tests attempted: all three were blocked in Espresso by Android 17
  `NoSuchMethodException: android.hardware.input.InputManager.getInstance` before UI assertions.
- Direct launch verification was not completed: device user/profile permissions and lock state
  prevented a usable foreground app inspection. Do not consider device UX validated.

## Remaining approved work

- Convert remaining state-driven detail screens to nested navigation with SavedStateHandle restoration.
- Shared song menus across folder/artist/album/playlist rows; dedicated Song details destination.
- Cleaner accessible queue reorder controls (existing Move up/Move down actions remain available).
- Broader success/error feedback for import/export and shared song actions.
- Compact-screen transport prioritization and a fully focused Practice workspace.
- ~~Complete availability audit of settings consumers~~ — done 2026-11-16 (consumer-scan test in SettingsRegistryTest). Remaining: setting dependencies (e.g. auto-cycle interval while auto-cycle is off).
- Setup progress, scan completion and lost-folder-permission recovery.
- Device verification on a supported Espresso/device combination, including TalkBack, large text,
  landscape, privacy regression, process recreation and practice/playback journeys.

Existing uncommitted playback/engine changes were preserved. This is the first implementation
slice, not a claim that the complete audit plan has been delivered.