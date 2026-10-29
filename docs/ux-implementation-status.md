# UX implementation status — October 7, 2026

## Implemented foundation

- Four stable primary destinations: Library, Folders, Playlists, Search.
- Artists, Albums and Songs are Library views; legacy order/visibility settings remain compatible.
- Settings, music-source management, Queue and Now Playing open above the browse context.
- Settings organized into seven task-based groups without changing stored preference keys.
- Unavailable settings actions/editors are disabled and explained rather than silently doing nothing.
- One library scan action is exposed instead of duplicate quick/full scan promises.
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
- Complete availability audit of settings consumers, detailed editors and dependencies.
- Setup progress, scan completion and lost-folder-permission recovery.
- Device verification on a supported Espresso/device combination, including TalkBack, large text,
  landscape, privacy regression, process recreation and practice/playback journeys.

Existing uncommitted playback/engine changes were preserved. This is the first implementation
slice, not a claim that the complete audit plan has been delivered.