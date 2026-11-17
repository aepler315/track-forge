# TrackForge — Product & Engineering Design Plan

**Version 1.1 · 2026-11-16 · Working title: TrackForge · Status: ratified v1.1 (audit-amended) — see Revision history**

Brand strings live in one `AppIdentity` constants object. `applicationId`, the `.ws*` extensions, broadcast actions, the DB name and the `.trackforge/` library dot-folder are frozen identifiers. Renaming the product does not change them.

### Revision history

| Version | Date | Sections | Change | Ratified by |
|---|---|---|---|---|
| 1.0 | pre-2026-10-06 | all | Original plan, ratified across three design rounds. §18.1 was later edited in place (commit f6dfa30) without a version bump. v1.1 ratifies that edit retroactively. | Product owner |
| 1.1 | 2026-11-16 | header, §0–§22, App. A/B | Audit amendment (`docs/audits/2026-11-14-design-plan-audit.md`, decisions `docs/audits/2026-11-16-decision-triage.md`). Adds governance: requirement IDs, `docs/build-notes.md`, traceability, settings availability. Ratifies the four-destination navigation (Library · Folders · Playlists · Search). Ratifies FTS `remove_diacritics=1` with Kotlin NFKD folding. Ratifies output profiles and device rules stored as settings JSON. Adds the LGPL checklist, About & licenses (§19.16), native build/packaging rules, distribution posture (per-ABI sideload APKs), performance gates per milestone (reference device: owner's Android 17 phone), and Genius removal (LRCLIB + Musixmatch). Section owners amended §4–§22 per the 27 triage decisions. | Product owner: 2026-11-16 triage. Owner answered #1, #8, #9, #16 and #25; proposed defaults adopted for the rest |

## 0. How to read this document

Every decision here was explicitly ratified by the product owner, across three design rounds plus the v1.1 audit amendment. Nothing is speculative.

Requirement keywords:
- **MUST**: non-negotiable behavior.
- **SHOULD**: expected unless technically blocked. Log any deviation in build notes (§0.1).
- **DEFERRED**: design is final, but implementation is scheduled after M4. Build the data model and interfaces for it now and the feature later. A gap is logged in build notes.

[R0-01] Where this document is silent, choose the least surprising behavior and record the choice in build notes. A-168 default: deviating from unkeyed normative text is handled like a SHOULD. It is logged in build notes and needs no re-ratification.

[R0-02] Settings:
- Do not invent settings not listed in §19, and do not omit any that are.
- Adding, removing or changing a setting's key, type, default or range is a plan amendment.
- A listed setting whose consumer has not shipped yet MUST still be declared. Its registry `availability` is `planned(Mx)` or `deferred`, and it renders disabled with its milestone shown, never as a live control (§4, A-182).

App identity: `applicationId dev.TrackForge.player`. Code packages and namespaces are lowercase (`dev.trackforge.player`).

[R0-03] `applicationId` is frozen for sideload builds. Changing it before any first store upload (lowercase recommended) requires re-ratification.

Interchange file extensions: `.wsviz` (visualizer preset), `.wseq` (EQ preset), `.wsmix` (stem mix/profile), `.wsbak` (backup archive). All interchange formats are JSON (zip for `.wsbak`). The extensions are frozen identifiers.

### 0.1 Build governance

- **[R0.1-01] Requirement IDs.**
  - Every MUST/SHOULD statement carries a stable ID `[R<section>-<nn>]` at its start.
  - IDs are never renumbered or reused. A deleted requirement keeps its ID, marked *withdrawn* in the revision history.
  - New requirements take the next free number in their section.
  - Code comments, tests and build notes cite requirements by ID.
- **[R0.1-02] Build notes = `docs/build-notes.md`.** One row per entry, with columns ID (`BN-nnn`) | Date | Plan ref (§ or requirement ID) | Deviation | Reason | Status | Ratified by.
  - Status values:
    - `interim`: tracked, with an exit criterion.
    - `code-wrong`: the plan stands and the code will be fixed.
    - `needs-ratification`
    - `ratified vX.Y`
    - `closed`
  - Every code comment marking interim or deviating behavior MUST cite its BN row ID.
  - Silent-spec choices, SHOULD deviations and every milestone acceptance run (commit, device, result) are recorded there.
- **[R0.1-03] MUST deviations.**
  - A MUST cannot be waived in build notes. Deviating from one requires owner re-ratification and a plan amendment: a version bump plus a revision-history row.
  - Until ratified, the BN row stays `needs-ratification` and blocks the milestone gate that covers that requirement.
- **[R0.1-04] Traceability.**
  - `docs/traceability.md` maps every requirement ID → milestone (§3) → §21.3 test or named manual check → §21.4 gate.
  - Every feature in §5–§20 maps to a milestone or to the §22 deferred backlog.
  - A requirement with no test and no manual check is a gap, logged in build notes.
- **[R0.1-05] Per-feature definition of done.** A feature is done when all of these hold:
  - its code is merged;
  - its traced §21.3 tests are green;
  - every related §19 setting is wired (`availability: available`) and has a consumer test;
  - every remaining gap has a BN row;
  - it is verified on the reference device (§3).
- **[R0.1-06] Settings inventory.**
  - `docs/settings-inventory.json` gives every §19 row a stable key, type, default, range/options and availability.
  - The §21.3 settings-inventory test asserts that the registry matches it exactly: none missing, none extra.
  - Every `available` key MUST have at least one consumer test (A-061).
- **[R0.1-07] Plan stays normative.**
  - Implementation status lives in `docs/ux-implementation-status.md` and build notes, never in this document.
  - Amendments bump the version and add a revision-history row naming the ratifier.
- **[R0.1-08] Citations.**
  - Code and docs cite only sections that exist in the current plan version.
  - A check (CI, or the manual gate script until CI exists) fails on unresolved § citations, such as `§31`, `§A.6` or `§B.1`.

---

## 1. Product definition

TrackForge is a local-files Android music player for power users and musicians, positioned against Poweramp with six pillars:

1. **Variant-native library.**
   - A song is one canonical entity. Its instrumental and stems are variants discovered from mirrored folder trees.
   - Browse, search, shuffle and playlists deal only in canonical songs.
   - Variant switching lives on the Now Playing screen and never disturbs the queue.
2. **True stem mixer.** All stems of a song play in sample-sync with per-stem faders, mute and solo. Mixes can be saved per song, and global stem profiles ("Drumless") apply across songs.
3. **Musician practice engine.** Pitch-locked tempo, pitch shift with formant preservation, named loops, speed trainer, metronome, markers, waveform seek, per-song practice memory.
4. **Ruthless search.** Strict ranking discipline (§7). [R1-01] The canonical regression case: query `The Black` MUST return the song titled "The Black" first. It must never return a wall of substring matches or variant duplicates.
5. **Per-folder autonomy.** Every folder carries a flag matrix (shuffle/search/stats/remote/private exclusions) and a per-field tag mask.
6. **Exhaustive stats.** A listening-analytics subsystem that becomes more informative and entertaining over time: dashboards, streaks, milestones, variant/practice analytics, shareable recap cards.

[R1-02] **Non-goals (permanent unless re-ratified per §0.1):**
- streaming services;
- Chromecast (vetoed: remote decode bypasses the entire engine);
- audio recording;
- a full skin engine;
- a Tasker/broadcast *command* API (outbound scrobble broadcast only);
- tag-derived browse tabs. Genre/year/composer tabs do not exist, but the tags themselves are still read, editable and searchable.

**Targets:**
- Android 8.0+ (`minSdk 26`).
- Phones and tablets, including foldables and desktop windowing, plus Android Auto.
- Portrait-first, functional landscape.

[R1-03] `compileSdk`/`targetSdk` = the latest stable platform API (37 at v1.1). Never below Google Play's targetSdk floor. Re-ratified yearly.

[R1-04] The app MUST be fully resizable at every window size, with no orientation or aspect-ratio locks. Compact, medium and expanded width classes each have a defined layout (§18).

[R1-05] Release ABIs:
- arm64-v8a (primary; all §21.1 budgets apply to arm64-v8a release builds);
- x86_64 (emulators);
- armeabi-v7a (best-effort, no separate budget).

x86 is not shipped.

---

## 2. Platform & stack

| Layer | Choice | Notes |
|---|---|---|
| Language/UI | Kotlin 2.x, Jetpack Compose, Material 3, single-activity | Hilt DI, Coroutines/Flow |
| Persistence | Room 2.6.1 (framework SQLite) + FTS4 index. FTS uses `tokenizer=unicode61 "remove_diacritics=1"`; indexed text and queries are also folded in Kotlin (NFKD, combining marks stripped) via one shared `SearchText.fold` (§7). WorkManager runs scans, rollups and backups. | Settings live in a typed Room key-value table exposed as Flows (one export path, reactive UI, powers settings search). Schemas are exported and evolve by contiguous migrations (§4 schema evolution). |
| System media surfaces | Media3 `MediaLibraryService` + `MediaSession` wrapping the custom engine via a `Player` adapter. Media3 ≥ 1.5.1, re-pinned to the latest stable release at M2. | Provides notification, lock screen, AVRCP and Android Auto. Media3 does **not** decode or render audio. The adapter's system duties are in §9.1; the session timeline contract is in §9.1. |
| Audio engine | Custom native library (C++20): Oboe (AAudio backend, OpenSL fallback) · FFmpeg 7.1.1 **LGPL build** (decode/demux, `--disable-gpl`) · TagLib 2 (tag read/write) · libsoxr 0.1.3 (resampling) · signalsmith-stretch, MIT (time-stretch/pitch) · custom DSP (EQ, reverb, limiter, dither) | Mandated by ratified scope: N sample-synced stem lanes, pitch-locked stretch, parametric EQ and hi-res output (where the platform honours it, §8.6) are beyond Media3 |
| Visualizer | OpenGL ES 3.0, `GLSurfaceView`/`SurfaceView` + EGL | Three parameterized renderer families (§13) |
| Storage | Storage Access Framework document trees per library root | Needed for `.lrc` sidecar writes and tag write-back on Android 11+. Native code receives file descriptors via a custom `AVIOContext`. |
| Build | R8 enabled for release, with targeted keep rules for native methods and `@Keep` JNI callbacks. A `:baselineprofile` module covers startup, browsing and Now Playing, regenerated per release. | Macrobenchmarks and the instrumentation smoke run on a minified benchmark variant (A-210) |

Persistence rules:
- [R2-01] Structured setting values MUST be stored as typed JSON values in the settings table, never as separate tables. This covers output profiles, per-device rules, and the EQ/reverb preset libraries (§4).
- [R2-02] The settings table MUST be served through a `SettingsRepository`. It loads the table once into an in-memory `StateFlow<Map>`, serves synchronous reads (theme, engine start), derives per-key `distinctUntilChanged` flows, and debounces slider writes until release (A-121).
- [R2-03] Settings declared `secret` (API keys, tokens, session keys) MUST be stored as AES-GCM ciphertext under an Android Keystore key, outside the settings table. They never reach JSON export, `.wsbak`, logs or settings-search previews (§4, §20).

Platform rules:
- [R2-04] Every SAF tree grant MUST be re-validated on app start and before each scan. A root whose grant is lost or whose volume is unmounted becomes unavailable (§4 `roots.availability`) and goes through the Access-lost flow (§5). Its songs MUST NOT be marked missing.
- [R2-05] The Media3 adapter reports `PLAYBACK_TYPE_LOCAL` with `USAGE_MEDIA`/`CONTENT_TYPE_MUSIC`, matching the AAudio stream. Device-volume commands delegate to `STREAM_MUSIC`, and `COMMAND_SET_VOLUME` is not advertised. There is no in-app volume (§8.1, §17).
- [R2-06] Tag I/O target is TagLib 2. Until TagLib 2 is vendored with JNI bindings, the interim reader is `MediaMetadataRetriever`, and tag-editor saves are DB-only. Both are logged in build notes with exit criterion "TagLib read+write live, §21.3 tag-read and round-trip suites green". UI that would claim file write-back is relabelled or disabled meanwhile.

**Licensing constraints:**
- [R2-07] FFmpeg configured LGPL-2.1-or-later only: no libfdk, no GPL filters, no `--enable-version3`, no `--enable-nonfree`.
  - TagLib LGPL/MPL; soxr LGPL; Oboe/Media3/Room Apache-2.0; signalsmith-stretch MIT; FluidSynth (DEFERRED module) LGPL.
- [R2-08] All LGPL components ship as separately linked `.so` files. Do not add GPL dependencies.
- [R2-09] **LGPL distribution checklist (MUST).** Applies to every LGPL library in a build: FFmpeg, soxr and TagLib now, plus FluidSynth and any §22 LGPL library once built.
  1. A per-release source bundle is archived with each release: upstream tarballs, patches as `changes.diff`, build scripts such as `build_android_lgpl.sh`, and the exact configure/CMake lines.
  2. The About screen (§19.16) links to the bundle.
  3. App terms permit modification of the LGPL components and reverse engineering to debug such modifications.
  4. LGPL-2.1-or-later only (see [R2-07]).
  5. Sonames stay recognizable and load dynamically, so a user-built replacement can be dropped in.
  6. Every patch to an LGPL library is published with its source bundle.

  Items 1 (archive), 4 and 5 apply now. Hosting the bundle (item 1), the bundle link (item 2) and the EULA clause (item 3) become MUST at the first public release (§2.1).
- [R2-10] A checked-in third-party inventory lists every native and JVM component, transitive dependencies included: FFmpeg, soxr + pffft, TagLib + utfcpp, signalsmith-stretch/linear, Oboe, Media3, AndroidX, Hilt, Kotlin; later FluidSynth, libsndfile and libusb.
  - Gradle dependencies are collected by AboutLibraries or the oss-licenses plugin. Native libraries are added as manual entries.
  - The in-app §19.16 About & licenses screen MUST render the FFmpeg LGPLv2.1 statement, the exact configure line and the full license text of every inventory entry.
  - License files are excluded from packaging only when that screen reproduces them.
  - Every `.so` in the APK MUST have an inventory entry.
- [R2-11] License gate (M1, re-run every milestone): the build fails unless FFmpeg's `CONFIG_GPL`, `CONFIG_NONFREE` and `CONFIG_VERSION3` are all 0 and every packaged `.so` has an inventory entry. A license grep ending in `|| true` does not count.

**Native build & packaging (MUST):**
- [R2-12] One NDK version (28.2.13676358) is pinned in every module, `:app` included, and every prebuilt (FFmpeg, soxr, TagLib) is built with it.
- [R2-13] Native libraries:
  - Every `.so` is linked with `-Wl,-z,max-page-size=16384` (16 KB pages).
  - Every `.so` carries a GNU build ID.
  - Release libraries are stripped. The check fails if any packaged `.so` contains `.debug_info`.
  - Unstripped copies are archived per versionCode, keyed by build ID, and `debugSymbolLevel` is set to `SYMBOL_TABLE` or higher.
- [R2-14] libffmpeg is linked with `-Bsymbolic` and a version script that exports only `av*`/`swr*`, with no blanket `--whole-archive`, and no TEXTRELs. FFmpeg asm is enabled on arm64-v8a, armeabi-v7a and x86_64.
- [R2-15] Engine and DSP code:
  - Built at `-O2`/`-O3` in every build variant, with `-fvisibility=hidden`, `-ffunction-sections` and `--gc-sections`.
  - Hardening: `-fstack-protector-strong`, `_FORTIFY_SOURCE=2` and full RELRO.
  - `-ffast-math` is forbidden on bit-exact paths, and a denormal policy is set.
  - Performance budgets are measured on release builds only.
- [R2-16] All C++ code, TagLib included, uses `c++_shared` from the pinned NDK. Exactly one `libc++_shared.so` is packaged, and no C++ exception crosses a C-API or JNI boundary.
- [R2-17] Native SIMD: every native DSP dependency builds with its SIMD path active on each shipped ABI, verified by the build check.
  - libsoxr is patched to enable NEON on aarch64 and armeabi-v7a, and `WITH_CR32S=1` is asserted per ABI.
  - Fast/Balanced resampling MUST use the SIMD engine.
  - Audiophile (VHQ) is scalar double precision by design (A-076).
- [R2-18] Native library versions are pinned as above. Upstream security releases are reviewed at least once per milestone and before any public release.
- [R2-19] Size budgets and distribution form are fixed in §2.1 and §21.1. No universal 4-ABI APK.

### 2.1 Distribution & licensing posture

- [R2.1-01] Current channel: personal sideload. Releases ship as per-ABI APKs (`splits.abi`, `universalApk = false`). No AAB for now.
- [R2.1-02] Budgets (§21.1): stripped arm64-v8a native at most 8 MB; arm64-v8a APK at most 20 MB.
- [R2.1-03] Posture: non-commercial, personal use. This posture governs the Last.fm and MetaBrainz terms (§14, §15). Before any public release, the owner MUST ratify the following, and the plan is amended to match:
  - channel (AAB/Play and/or public APKs);
  - app license and EULA;
  - monetization;
  - source-bundle hosting.
- [R2.1-04] Lyrics online providers: LRCLIB (keyless) first, then Musixmatch with a user-supplied key (§15). Genius is not used.

---

## 3. Milestones

[R3-01] Single continuous build, four internal milestones. Each milestone ends with its acceptance criteria (§21.4) green, including its performance gates (§21.5).
- "Green" means every listed test passes and the named manual checks pass on the reference device, on a recorded commit. Each acceptance run is logged in build notes.
- Reference devices:
  - the owner's daily Android 17 phone (performance reference);
  - an API 26 emulator (minSdk floor);
  - a tablet/foldable emulator (expanded width).
- Budgets for other device tiers are provisional.
- Until CI exists, gates run through a manual on-device gate script.

[R3-02] Every feature in §5–§20 is assigned to exactly one milestone below or to the deferred backlog, and is mapped in `docs/traceability.md` (§0.1).

**M1 — Engine & foundation.**
- Native engine with single-lane playback of the full format matrix (§8.2), including DSD→PCM.
- N-lane synchronized transport: paused-open, sample-accurate seek with pre-roll, and swap. The mixer UI comes in M3.
- Complete DSP bus: trim → RG → stretch[bypassed] → EQ → reverb → spatial → limiter → dither.
- EQ editors and presets, AutoEq and `.wseq` import.
- Gapless; three-trigger crossfade; cue (embedded + sidecar).
- Output policy and per-output profiles; ReplayGain.
- Scanner v1 + database.
- First-run Setup (§18.0); Folders/Songs browse shell; queue/transport.
- Sleep timer.
- Media3 session: notification, lock screen, §9.1 adapter duties and timeline contract.
- Now Playing, mini-player, theming.
- Settings framework with registry-backed settings search and availability states.
- Native build/packaging rules and license gate (§2).

**M2 — Library experience.**
- Four primary destinations: Library · Folders · Playlists · Search. Library has three views: Artists · Albums · Songs. Navigation uses NavigationBar on compact widths and NavigationRail on medium/expanded.
- Adaptive compact/medium/expanded layouts.
- Search with the full ranking spec.
- Folder rules + tag masks + Library Health.
- Variant matching, modes, pill, indicator, fallback. Until M3, Stems mode plays the stems flat-summed. Variant switches preserve position and queue.
- Art pipeline.
- Playlists, including the built-in virtual Favorites and Recently played lists; m3u8 import/export.
- Tag editor + online providers.
- Lyrics: embedded, `.lrc`, and online via LRCLIB + Musixmatch.
- Stats event capture with the full `play_events` field set, practice fields included (§4, §14). Dashboards come in M4.
- Per-song stats sheet.
- Widgets; launcher shortcuts; Android Auto.
- Privacy system.
- Device automation: per-device rules, reconnect auto-resume, and opt-in connect-autoplay, off by default.

**M3 — Musician suite.**
- Multi-lane stems mixing: mixer sheet, stem registry, saved mixes, global profiles; stem silence audit.
- Practice suite complete:
  - practice workspace (§18.5, own route);
  - tempo/pitch, loops, markers;
  - metronome, count-in, speed trainer, tap tempo;
  - waveform seek, jump-back, channel isolation;
  - per-song trim & notes.
- Per-song practice memory.

**M4 — Identity & delight.**
- Visualizer: three families, editor, import/export.
- Stats dashboards, milestones, recap cards, variant & practice analytics.
- Scrobbling.
- Manual and scheduled backups (`.wsbak`).
- Performance/battery tightening pass: all §21.5 gates green since the milestone that introduced them.

**Deferred backlog (post-M4, specs in §22):** Smart playlists → MIDI playback (FluidSynth) → bit-perfect USB driver (API 34+ mixer-attributes path first). Chromecast: never.

---

## 4. Data model

Room entities (key fields only; add timestamps/indices as needed). [R4-01] Every file reference MUST store its portable identity — `rootId` + `relPath` (original case, Unicode NFC, `/`-separated, relative to the root) — plus the SAF document ID/URI as a re-derivable cache. `normKey` (§6) is a separate matching key and never replaces `relPath`. [R4-02] User-data tables (`play_events`, `practice_state`, loops, markers, `saved_mixes`, `playlist_items`, `lyrics`, `tag_backups`, rating/favorite) MUST NOT cascade-delete; purges happen only by explicit user action (§5 Library Health).

| Entity | Key fields |
|---|---|
| `roots` | id, rootKey (UNIQUE; `<volumeUuid>:<tree relPath>` from a path-shaped tree document ID, else `<authority>:<tree documentId>` — survives re-pick of the same tree), type {MAIN, INSTRUMENTAL, STEMS}, treeUri, enabled, sortOrder, watch, mappedMainRootId (nullable; for per-root variant mapping), volumeUuid, availability {OK, PERMISSION_LOST, UNMOUNTED}, lastSeenAt (last successful enumeration). Removing a root sets enabled = false (soft-disable, §5); re-adding a tree with the same rootKey re-enables the row |
| `folders` | id, rootId, relPath, parentId, effectiveFlags (materialized, recomputed per subtree on rule change) — scanner-maintained, regenerable |
| `folder_rules` | rootKey, relPath (PK pair), flags bitfield {EXCL_SHUFFLE, EXCL_SEARCH, EXCL_STATS, HIDE_REMOTE, PRIVATE}, flagsRecursive per flag, tagMask (JSON: per-field enable; nullable = inherit), compilationMode {AUTO, ALWAYS, NEVER} (nullable = §19.1 Default compilation display). Survives folder-row regeneration and root re-add |
| `songs` | id, rootId, relPath, cueTrackNo (0 = not a cue child; NOT NULL so the index holds) — **UNIQUE (rootId, relPath, cueTrackNo)**; folderId, normKey (§6), fileName, docUri (cache), title, artist, albumArtist, album, trackNo, trackTotal, discNo, discTotal, year, releaseDate (nullable, ISO-8601 partial date as tagged; year derived), genre, composer, comment (list fields are `'; '`-joined display strings of `song_tag_values`), titleSort/artistSort/albumArtistSort/albumSort (nullable, from sort tags), titleSortKey/artistSortKey/albumArtistSortKey/albumSortKey (derived per §5 R5-48; indexed; recomputed by a background job when §19.8 Ignore leading articles changes), pathTitle/pathArtist/pathAlbum/pathTrackNo (§5 derivation), titleNorm (folded, indexed; §7 tiers 1–2), tagBpm (nullable), mbRecordingId/mbTrackId/mbReleaseId/mbReleaseGroupId/mbArtistId (nullable), discogsReleaseId (nullable), textEncodingGuessed, durationMs, codec, sampleRate, bitDepth, bitrate, channels, rgTrackGain/Peak, rgAlbumGain/Peak, r128TrackGain, r128AlbumGain, isCueChild, cueSourceSongId, cueStartMs, cueEndMs, artSource, artKey (content hash), artSourceSize, artSourceMtime, rating (0–10 half-stars), ratingSource {TAG, USER}, ratingUpdatedAt, favorite, addedAt, fileMtime, fileSize, missing, excluded (scanner-rule exclusion, §5), decodeErrorCode/decodeErrorAt (nullable) |
| `song_tag_values` | songId, field {ARTIST, ALBUM_ARTIST, GENRE, COMPOSER}, ordinal, value — ordered list per field (§5 Tag reading) |
| `albums` / `artists` | Derived (scanner-maintained tables or views, §5 Album & artist identity). albums: albumKey UNIQUE, folderId (after disc-folder folding), displayTitle, albumArtist, year, discCount, artKey. artists: nameKey UNIQUE, displayName, sortKey |
| `variants` | songId, type {INSTRUMENTAL}, rootId, relPath, cueTrackNo (cue-sourced variants, §6), docUri (cache), codec/rate/depth/duration, rgTrackGain/Peak (nullable), status {OK, MISSING}, offsetSamples (nullable, source rate), offsetSource {AUTO, MANUAL}, offsetConfidence |
| `stem_sets` / `stems` | stem_sets: songId, rootId, dirRelPath, dirDocUri (cache), offsetSamples (nullable, set-level), offsetSource, offsetConfidence. stems: stemSetId, rawName, canonicalName (registry alias resolution), relPath, docUri (cache), durationMs, fileOrder, offsetSamples (nullable; per-stem, written only by manual nudge or atomic lead-trim, §6) |
| `variant_overrides` | kind {INSTRUMENTAL, STEM_SET, INDEX_AS_SONGS}, rootKey, orphanRelPath, targetRootKey, targetRelPath, targetCueTrackNo (nullable for INDEX_AS_SONGS) — path-keyed, applied after matching on every scan (§5 Rebind) |
| `health_ignores` | kind, rootKey, relPath — suppresses a Library Health row across rescans |
| `library_health_issues` | id, type (string-encoded, append-only enum), rootId, relPath, songId (nullable), detail JSON, detectedAt — regenerated per scan; buckets in §5 |
| `scan_journal` | rootId, relPath, stage, startedAt — written before native parsing, cleared on completion (§5 quarantine) |
| `stem_registry` | canonicalName, iconKey, colorArgb, sortOrder, aliases (JSON array) |
| `stem_profiles` | id, name, rules (JSON: canonicalName → {gainDb, mute}), absentBehavior {IGNORE} |
| `saved_mixes` | songId (PK), mix (JSON: **sparse session deltas only** — entries keyed by {canonicalName, rawName (NFC, casefolded)} → {gainDb?, mute?, solo?}, plus masterDb?; never contains profile-layer values, §10), updatedAt |
| `practice_state` | songId (PK), tempo, pitchSemis, pitchCents, formantPreserve, lastLoopId (nullable), trimDb, bpm (nullable; seeded from songs.tagBpm, tap tempo overrides), timeSigNum/Den, downbeatOffsetMs, notes, updatedAt. Metronome enable is session state, not persisted. Restore scope per §11 (tempo/pitch/formant/loop selection only while Practice is active; trimDb is an always-on listening correction outside the practice-memory toggle) |
| `loops` / `markers` | loops: songId, name, aMs, bMs, colorArgb, playCount (0 = ∞). markers: songId, name, posMs, colorArgb. aMs < bMs always, bMs − aMs ≥ 100 ms (§8.7). Positions are in the song's own timeline (child-relative for cue children, §5). Implemented as `practice_loops` / `practice_markers` |
| `playlists` / `playlist_items` | playlists: id, name, kind {USER, SMART (DEFERRED §22.1)}, rulesJson (nullable, DEFERRED), updatedAt. Built-in Favorites and Recently played are virtual queries with no rows. playlist_items: playlistId, ordinal, songId **and** (rootId, relPath, cueTrackNo) (m3u8 fidelity for missing files) |
| `queue_items` / `playback_state` | queue_items: id (stable, autogenerated; Media3 uid source, §9.1), songId, ordinal, origin {EXPLICIT, MATERIALISED}. playback_state: currentQueueItemId, positionMs, contextType/contextId, contextCursor (ordinal of the last context item played, §9.1), shuffle/repeat state, variantMode |
| `play_events` | id, eventUuid (UNIQUE), songId, startedAt, tzOffsetMin, msListened (wall-clock active time), msListenedSource (source time advanced, seeks excluded), msInst, msStems (source ms per variant mode; MAIN = remainder), completed (= met the §14 counting rule), endReason {NATURAL, SKIP, STOP} (null while open), skippedAtMs (nullable), variantMode {MAIN, INST, STEMS}, stemsAltered, tempoAtPlay, pitchAtPlay, practice (= practiceMs > 0, stored for indexing), practiceMs, practiceTempoAvg (time-weighted), outputDeviceKey, contextType/contextId, sessionId. **Incognito/private sessions write no rows at all.** Semantics in §4 notes below |
| `daily_stats` | dateLocal, songId (NOT NULL), plays, msListened, skips, msInst, msStems, practiceMs — idempotent watermark-based rollup job; dashboards query rollups unioned with today's raw events, drill-downs query events. Global figures are aggregated at query time (no global row) so EXCL_STATS and privacy filters apply |
| `song_counters` | songId (PK), playCount, skipCount, firstPlayedAt, lastPlayedAt — maintained in the event-close transaction; rebuildable from `play_events` |
| `eq_presets` / `reverb_presets` / `viz_presets` | name, payload JSON, builtIn flag (built-ins read-only). EQ = settings JSON `eq.presets`; reverb = settings JSON `reverb.library`, payload includes size (0.3–1.5, default 1.0, §12); viz storage free (M4) |
| `output_profiles` | **Settings JSON `audio.outputProfiles`.** deviceKey {WIRED, SPEAKER, USB, BT_DEFAULT, bt:\<mac\> (BLUETOOTH_CONNECT granted), btname:\<type+productName\> (otherwise)}, displayName, eqPresetId, reverbPresetId, rgPreampOffset, balance, width, mono, limiterOn (nullable; null = follow global `audio.limiter`), sampleRateOverride (nullable), latencyOffsetMs (default 0, ±500). No volume field. A never-seen BT device resolves to BT_DEFAULT ("Bluetooth (default)", neutral). An active profile's bound EQ/reverb/limiter override the global toggles; globals apply where the profile leaves them unset; EQ/reverb edits write to the active bound preset (§8.6, §12) |
| `device_rules` | **Settings JSON `devices.perDeviceRules`.** deviceKey, profileKey (nullable; null = the device's own profile, else "use profile of device X"), volumePercent (nullable; % of `getStreamMaxVolume`, the only volume preset), autoResume, autoplay (opt-in, default off), cdmAssociationId (nullable), startSource, startPlaylistId (nullable), connectDelayMs |
| `lyrics` | songId, source {EMBEDDED, LRC, ONLINE}, synced, userSelected, body, offsetMs, sourceMtime — one row per (songId, source); precedence re-evaluated when sourceMtime changes (§15) |
| `tag_backups` | id, rootId, relPath, fileSize, fileMtime (file identity at backup time), songId (nullable reference), blobPath (`noBackupFilesDir/tag-backups/<uuid>.bin`: structured TagLib PropertyMap + pictures), sha256, sizeBytes, createdAt — file written once before the first tag write to that file; the row holds metadata only; restorable (§15) |
| `scrobble_queue` | eventUuid, service, payload, attempts, nextAttemptAt |
| `restore_pending` | component, portable song key, payload — unresolved restore records retried after the next scan (§20) |
| `milestones_awarded` | milestoneKey, awardedAt, payload |
| `settings` | key, type, value (string-encoded). Secrets are not stored here (below) |
| `search_index` | FTS4 virtual table, unicode61 `remove_diacritics=1` (§7) |

**Folder flag resolution.** [R4-03] Effective flag F = the folder's own F bit OR F set with recursion on any ancestor (`folder_rules` matched by rootKey + relPath prefix); a non-recursive F covers only the folder's direct files; descendants MUST NOT clear an inherited F. [R4-04] Flags apply only under MAIN roots. An album, artist or folder whose every member song is excluded by a flag is excluded from that surface too. [R4-05] Rules MUST fail closed: a new or re-created folder under a relPath with a recursive PRIVATE ancestor rule inherits it, and a folder detected as renamed (§5 reconciliation) carries its rule. [R4-06] `EXCL_STATS` is a query-time filter: `play_events` rows are still written, the songs never scrobble, and toggling applies retroactively to recorded events and is reversible.

**play_events semantics.** [R4-07] One row per song load (loop wraps and trainer passes stay in the row; repeat-one writes one row per cycle). [R4-08] The row MUST be written at listen start and checkpointed about every 30 s; a row left open by process death is closed on next launch with endReason STOP at its last checkpoint. [R4-09] Skip (dashboards) = endReason SKIP and not completed. Practice = Practice workspace open (`practiceActive`), loop or trainer active, tempo ≠ 1.00 or pitch ≠ 0 (§11, §14). [R4-10] "Clear history" sets the settings watermark `history.clearedBefore`; it MUST NOT delete `play_events` or stats. [R4-11] Editing the §14 counting threshold applies only to events closed after the change; stored `completed` values and `daily_stats` rows are not re-evaluated (§14 R14-02).

**Settings registry (code, not DB):** [R4-12] Every setting MUST be declared once — `key, screen route, title, keywords, type, default, range, availability {AVAILABLE, PLANNED(milestone), DEFERRED}, secret, sinceVersion, migrateFrom` — generating the settings UI, the settings-search index, JSON export, and validation. No orphan settings. [R4-13] Non-AVAILABLE entries render disabled with their milestone label, for every control type. [R4-14] Settings-JSON stores (`audio.outputProfiles`, `devices.perDeviceRules`, `eq.presets`, `reverb.library`) are registry-declared typed values whose payloads carry a version. [R4-15] Settings declared `secret` (every API key, token, secret and session key) MUST be stored as AES-GCM ciphertext under an Android Keystore key outside the `settings` table, and MUST NOT appear in JSON export, `.wsbak`, logs, settings-search previews or Auto Backup (`dataExtractionRules`/`fullBackupContent` exclude them); a backup records only "credential present". [R4-16] *(Withdrawn.)* SettingsRepository behaviour: see §2 R2-02.

### 4.1 Schema evolution (MUST)

- [R4.1-01] Room schemas are exported and committed. The baseline is schema v9, the first shipped version.
- [R4.1-02] Every version bump ships a Migration from each supported prior version plus a MigrationTestHelper test; the chain stays contiguous from v9.
- [R4.1-03] `fallbackToDestructiveMigration` MUST NOT be used outside debug builds.
- [R4.1-04] On downgrade (DB newer than the app), refuse to open and offer a `.wsbak` restore once backup ships (M4); before that, refuse to open and show the downgrade message.
- [R4.1-05] Before migrating, keep an automatic copy of the DB until the next successful launch.
- [R4.1-06] Settings keys migrate through registry `sinceVersion`/`migrateFrom` (old key → new key, or a type converter); unknown keys are preserved.
- [R4.1-07] The `.wsbak` manifest schemaVersion follows this policy: a `.wsbak` from any supported prior schema restores into the current app (§20).
- [R4.1-08] The v9→v10 migration MUST: backfill `songs.rootId/relPath/cueTrackNo` from folder relPath + fileName (cue index from the legacy `#cue=N` docUri), build the unique index, and rewrite legacy cue normKeys `<src>/cue/N` → `<src>#NN`; copy folder flags/tagMask/compilationMode into `folder_rules` (stored AUTO → null); populate `roots.rootKey/volumeUuid/availability`; seed `ratingSource` (rating > 0 → USER, else TAG); give legacy `play_events` generated eventUuids (consumers treat null msListenedSource as msListened and derive null endReason from skippedAtMs); move `tag_backups` BLOBs to files; re-key `lyrics` per (songId, source); drop global `daily_stats` rows and rebuild; create the new tables. Settings: profile `limiterOn` true → null; a non-null profile `volumePreset` ×100 → the matching device rule's `volumePercent` when that is null, then remove the field; delete `meta.geniusKey`; move secrets into the Keystore store; migrate `reverb.library` payloads: damping d (0–1) → fc = 20 kHz × 0.05^d, add size = 1.0 where absent; `within_context` stays stored and reads as Songs (R9-06).
- [R4.1-09] See §6 R6-17.
- [R4.1-10] Pre-v9 schemas (unshipped dev builds) have no migration path; their disposition (a v3→v9 migration, or clear-and-rescan) MUST be recorded in build notes.

---

## 5. Storage & scanner

**Access.** [R5-01] Each root is a SAF tree. Enumerate directories with `DocumentsContract.buildChildDocumentsUriUsingTree` batch queries (never `DocumentFile.listFiles`, which is per-file IPC). Cache document IDs. [R5-02] A null cursor or provider exception from a tree query MUST raise an error, never read as an empty folder. [R5-03] Native decode receives a dup'd file descriptor per file through a custom FFmpeg `AVIOContext` (seekable); Kotlin hands it over with `ParcelFileDescriptor.detachFd()`, native owns it and closes it exactly once (fdsan on in debug builds).

**Root availability & grant lifecycle (MUST).** [R5-04] At launch and before each scan, reconcile `getPersistedUriPermissions()` and volume presence against `roots` and set `availability`. [R5-05] An unavailable root is skipped: its rows stay unchanged and render as unavailable (greyed, skipped at prepare); UNMOUNTED raises no per-file Health rows. [R5-06] A PERMISSION_LOST root enters the **Access lost** Health bucket with a one-tap re-pick that rebinds the existing root row and its files by relPath, keeping every songId. Restored and transferred installs go through the same flow. [R5-07] Locate SHOULD re-pick inside an existing granted tree, and stray single-document grants are released after rebinding, keeping totals under the platform cap (128 ≤ API 29, 512 on 30+). Setup (§18.0) explains that Android 11+ cannot grant a volume root or `Download/` and asks for a subfolder.

**Root validation (MUST).** [R5-08] Adding a MAIN root nested inside another MAIN root, or a tree already configured as a root, is refused at add time. [R5-09] An INSTRUMENTAL or STEMS root nested inside a MAIN root is silently skipped by MAIN scanning, and Music roots shows a warning chip on it.

**Scan pipeline.** [R5-10] Quick scan = diff by (relPath, size, mtime), plus a per-folder diff of image files (name, size, mtime); full scan = re-read all tags. A same-size file whose mtime moved by ≤ 2 s or an exact whole hour counts as unchanged. [R5-11] Stages: enumerate → diff → reconciliation (below) → tag extraction (TagLib, native, fd-based; ReplayGain + R128 tags parsed here) → cue resolution → variant matching (§6) → FTS index update → art resolution (`artSource`, `artKey`). Post-commit, low-priority, resumable jobs: art thumbnails, variant offset estimation, optional waveform pre-generation. [R5-12] Incremental commits keep browse usable mid-scan; Health orphan buckets are computed only after the variant-matching stage commits. [R5-13] All scans run in one unique WorkManager chain: watcher- and launch-triggered quick scans enqueue with KEEP; user-initiated scans append behind the running one. [R5-14] User-initiated full scans run as a foreground worker (FGS type `dataSync`; `mediaProcessing` for waveforms) that checkpoints by relPath on `onTimeout`; background-triggered scans never start an FGS, run in chunks under 10 minutes, and resume from the relPath checkpoint. If POST_NOTIFICATIONS is denied, scans still run silently. [R5-15] Before natively parsing a file, write a `scan_journal` entry and clear it on completion; on process start any uncleared entry quarantines that file — later scans skip it and it is listed under decode failures with Retry. Scan-time tag/probe parsing SHOULD run in a separate `:scanner` process (preferably `isolatedProcess`) that receives fds.

**Song identity & reconciliation (MUST).** [R5-16] A song's identity is (rootId, relPath, cueTrackNo); docUri is a cache. [R5-17] Files are marked `missing` only when their root enumerated successfully in this scan. A tree-query failure, or zero children for a root that previously had content, aborts reconciliation for that root. [R5-18] In the diff stage, pair a row that went missing in this scan with a new file of the same root type when fileSize is equal, durationMs is within ±500 ms and folded title + artist match (filename stem when tags are empty); a unique match re-points the existing row so songId and all user data are kept. Ambiguous matches are not paired; they are listed as relink candidates in Health. No content hash in v1.1. [R5-19] Files dropped by a scanner rule (ignore glob, `.nomedia`, minimum duration) are marked `excluded`, not missing: hidden everywhere, absent from Health, user data kept, restored if the rule stops matching. [R5-20] Missing songs are hidden from browse, search and shuffle, shown greyed in playlists and the queue, and skipped at prepare (the gapless preparer included) with a toast. They are kept until the user Locates, Ignores or Purges them in Health. [R5-21] Removing a root soft-disables it (rows, `folder_rules` and user data kept and hidden); only Health Purge deletes rows. [R5-22] "Delete file" removes the main file only; its `play_events`/stats rows are kept and its instrumental/stem files become Health orphans (§18.3). [R5-23] A rescan never alters the active lane set; matcher changes apply at the next song load (§9). [R5-24] Exports and backups reference songs by the portable key (root mapping + relPath + cueTrackNo, with fileSize/durationMs fallbacks), never surrogate ids (§20).

**Change watching.** [R5-25] Watching is a hint, never the source of truth. Where a tree URI resolves to a real path on primary external storage readable without extra permissions, use inotify (`FileObserver`) on the directory tree; otherwise fall back to `ContentObserver` on MediaStore plus rescan-on-launch. Events coalesce into a debounced quick scan of the affected folders (KEEP); image-file events mark the folder's art dirty. Setting-controlled per §19.1.

**Scanner rules (all in §19.1):** [R5-26] respect `.nomedia` (default on), user glob ignore-list, minimum-duration filter (default off), scan-on-launch (on), watch (on). Dot-directories (including `.trackforge/`) are always skipped.

**Tag reading (MUST).** [R5-27] **Sources, per field:** MP3: ID3v2 > APEv2 > ID3v1 (lower tags only fill empty fields; ID3v1 is never used for a field when an ID3v2 tag exists). FLAC/Ogg/Opus: Vorbis comments (ID3 ignored when a Vorbis block exists). WavPack/APE/MPC: APEv2 > ID3v1. WAV/AIFF/DSF: ID3 > RIFF INFO. MP4: `ilst`. Field map per Picard/hydrogenaudio: albumArtist = TPE2 / ALBUMARTIST / aART; comment = the COMM frame with empty description (UI language, then `eng`, then `XXX`), iTun* COMM frames ignored. [R5-28] **Lists:** values are read as lists (TagLib PropertyMap). artist, albumArtist, genre and composer are stored in `song_tag_values` with `'; '`-joined scalar display columns; until PropertyMap lands each is a single-element list. Split only on NUL or repeated fields, never on `/` (except numeric TRCK/TPOS); never split `feat.` or `;` strings. Numeric ID3 genres map through the ID3v1 table. FTS and §7 tiers match each value separately; each listed artist gets full play credit (§14). [R5-29] **Text decoding:** declared UTF-8/UTF-16 is decoded as declared. For legacy sources (ID3v1, ID3v2 encoding $00, RIFF INFO, `.cue`, `.lrc`): valid UTF-8 decodes as UTF-8; otherwise run `android.icu.text.CharsetDetector` over all legacy strings of the file (or, for cue/lrc, of the album folder) together; below the confidence threshold use the §19.10 Legacy text encoding setting (Auto = detector's best guess). Guessed text sets `songs.textEncodingGuessed`; the tag editor warns before re-encoding it (§15). [R5-30] **Cleanup:** on read, NFC-normalize, strip NUL/control/BOM, trim, collapse internal whitespace; empty becomes null. Equality keys = NFC + casefold (diacritic folding for search only, §7). [R5-31] **Ratings:** read on scan from POPM (TrackForge's own email, then WMP, then the highest of the rest), Vorbis RATING/FMPS_RATING (scale inferred: ≤ 1.0 fraction, ≤ 5 stars, ≤ 10 half-stars, ≤ 100 percent) and MP4 freeform `----:com.apple.iTunes:RATING`, never `rtng`; each maps to 0–10 via the §15 R15-25 table. Scans change `rating` only while `ratingSource = TAG`; an in-app edit sets USER. [R5-32] **Also read:** sort tags (TSOT/TSOP/TSO2/TSOA, Vorbis *SORT, MP4 so*) into `*Sort`; BPM (TBPM, Vorbis BPM, MP4 `tmpo`) into `tagBpm`; Picard MusicBrainz IDs into `mb*Id`. [R5-33] **Embedded art:** front cover (type 3), then Other (0), then the first non-icon, non-back picture; MP4 uses the first `covr`; an undecodable picture falls through to the next §15 tier.

**Cue support (MUST).** [R5-34] Embedded cues (FLAC CUESHEET block, then a Vorbis or APE `CUESHEET` field) and sidecar `.cue`, decoded per Text decoding. When both exist, the §19.1 Cue source precedence setting decides (default Sidecar). [R5-35] Prefer cue-split on = each cue track becomes a `songs` row keyed (rootId, source relPath, cueTrackNo) with `cueStartMs/cueEndMs` referencing the source file, replacing the source in browse and search; off = cue sheets are ignored and the source is one song. The source file is hidden when "hide cue source" is on (default), which applies only while cue-split is on. [R5-36] Child normKey = source normKey + `#NN`; variant matching for children follows §6. [R5-37] Child fields: cue TRACK values, then cue-global values, then file tags. [R5-38] A multi-FILE cue, or a FILE entry that cannot be resolved, goes to Health as "broken cue" until supported. FILE entries resolve only inside the cue's own root, never as absolute paths or URLs, and never from a non-private folder into a PRIVATE one. [R5-39] **Child timeline:** a cue child is a clipped item; every position exposed to the UI, Media3, loops, markers, long-track memory, jump-back and lyrics is child-relative ms in [0, cueEndMs − cueStartMs], and loops/markers are stored child-relative. Consecutive children of one source play as one continuous decode with an engine boundary event and an automatic item transition (§8.3, §9); a non-consecutive child opens the source and seeks sample-accurately to cueStartMs. Children use the source's lyrics with an implicit −cueStartMs offset; waveform peaks are generated per source file and windowed per child; a missing end on the last child means end of file. [R5-40] Cue children are gapless by construction and exempt from crossfade while "Skip crossfade on gapless albums & cue" (§19.3) is on. Edit tags / Delete file on cue children follow §15/§18.3.

**Tag mask fallback derivation.** [R5-41] Let S = the folder segments between the root and the file, with disc-style folders (`^(cd|disc|disk)\s*\d+$`, casefolded) removed. Title = file stem with the Appendix A track-number pattern removed, never stripped to empty; trackNo = its digit group (pattern applied regardless of the §6 lenient toggle). Album = last segment of S when |S| ≥ 2, else empty. Artist (and albumArtist) = second-to-last segment of S when |S| ≥ 2, the only segment when |S| = 1 (`<Artist>/<Song>`), empty when |S| = 0. Higher segments (e.g. Genre) are ignored; a root that is itself an artist folder gets the same rule (documented limitation). Disabled genre/composer/year/disc/etc. = empty. [R5-42] Derivation applies when a field is masked off and also when an enabled field's tag is empty. `tagMask` inherits to descendant folders unless a descendant sets its own. [R5-43] Derivation is display+search-time: store both raw tag and derived value (`path*` columns); the mask picks. FTS indexes the mask-resolved values, and a mask edit triggers a targeted reindex of that folder subtree.

**Compilation rule (ratified).** [R5-44] Folders own grouping: a compilation folder stays one album unit even when per-track artist tags differ. `compilationMode AUTO` shows per-track artists in the track list when tags mismatch; ALWAYS/NEVER override. A folder with no mode of its own (null) uses the §19.1 Default compilation display (default Auto); the per-folder mode is set in Folder Rules (§18.2, §19.1).

**Album & artist identity (ratified).** [R5-45] Album key = (folderId, folded album tag), where CD/Disc subfolders (`^(cd|disc|disk)\s*\d+$`) fold into the parent folder and set discNo when the tag lacks it. Album display name = the album tag (folder name when untagged). [R5-46] Artist key = folded albumArtist ?? artist, formed per `song_tag_values` entry; display name = the most common original spelling. [R5-47] Browse, §7 FTS rows, §9 blocks, §8.8 album context, §14 stats and §17 Auto MUST all use these keys (Media3 ids `album:<albumKey>`, `artist:<nameKey>`). [R5-48] Sort key = the sort tag if present, else the display value with leading articles (The/A/An) removed while §19.8 Ignore leading articles is on; compared with an ICU collator (numeric ordering on); songId is the final tie-break. Album art = the folder image if present, else the most common track artKey (ties to lowest disc/track).

**Art resolution & cache.** [R5-49] Precedence per §15. Variants and stem files never resolve art (stem-folder images are ignored); cue children inherit the source file's art. [R5-50] The art cache is derived and regenerable: entries keyed by content hash of the source image bytes (`songs.artKey`) plus size tier — one entry per unique image; tiers S (~128 px) and M (~512 px) are cached, L is decoded on demand at view size (≤ 1500 px) and kept in memory for the current and next item only. It lives in `noBackupFilesDir/art`, excluded from Auto Backup, LRU-capped at a fixed 300 MB. [R5-51] The thumbnail job hashes picture bytes already read during tag extraction and decodes only unseen hashes; a miss generates on demand, visible items first. A changed folder image set (quick-scan image diff, watcher event) or a tag-editor art write re-resolves the affected songs. [R5-52] "Clear art cache" empties the disk and memory caches, keeps `artSource`/`artKey`, and art regenerates lazily.

**Variant offsets.** [R5-53] A post-commit job estimates `offsetSamples` by cross-correlating main vs instrumental and main vs the stem sum, writing AUTO values only above the confidence threshold (constant recorded in build notes); otherwise the offset stays null (= 0). [R5-54] A MANUAL nudge (§19.2) overrides AUTO and survives rescans for the same (rootId, relPath). Offsets are applied per §8.4; stem lead-trim rules are in §6.

**Library Health screen.** [R5-55] Buckets: orphan instrumentals (no main match); orphan stem sets; unmatched stem files inside matched sets (name collisions); duplicate mains (normKey collision — across roots, first root by sort order wins; within one root, lossless beats lossy, then higher bitrate, then extension order (the order of the §6 R6-05 list, §8.2), then relPath code-point order; loser excluded from browse and flagged; when a root reorder changes the winner, user data stays with the songId that owns it); duplicate variants (several files or stem sets match one main: same tie-break, loser flagged); stem pack in main root (§6; gated by §19.2 Detect stem packs in main roots); missing files (with relink candidates); access lost (per root); broken cues; decode failures (scan-quarantined files included); offset/duration mismatch; songs with no art. [R5-56] Row actions: Locate (re-pick file), Rebind (attach orphan to a chosen main manually — persists in `variant_overrides`), Ignore (persists in `health_ignores`), Retry (decode failures), Index as songs (stem pack), Purge (missing/unavailable rows; confirmation names the user data deleted). [R5-57] Rows under PRIVATE folders are hidden unless revealed (§16).

---

## 6. Variant & stem matching

[R6-01] The algorithm is the product's spine. It MUST be implemented exactly as specified and covered by the test corpus in §21.3; any deviation is a `docs/build-notes.md` entry (§0) until re-ratified.

**Configuration.** Roots are typed and multiple (MAIN / INSTRUMENTAL / STEMS, §4 / §19.1). Instrumental root(s), stems root(s); global pair by default, optional per-main-root mapping. [R6-02] A MAIN root with no explicit mapping MUST match against every enabled INSTRUMENTAL and STEMS root. Suffix lists (user-editable, §19.2): instrumental suffixes default `[" (Instrumental)"]`, stems suffixes default `[" (Stems)"]` (may be empty when trees already mirror without labeled suffixes). [R6-03] Suffix lists MUST apply only under their own variant root type, except that stem-set directories under a STEMS root strip either list (§6 normalize step 2); nothing is suffix-stripped under a MAIN root. Matching is per-path-segment, case-insensitive, extension-agnostic. Optional lenient toggle: ignore leading track numbers (`^\d{1,3}[\s.\-_]+`, Appendix A), default **off**; when on, it applies to every segment, after the suffix strip, under all root types.

**Root display names are irrelevant.** Each MAIN / INSTRUMENTAL / STEMS tree is its own SAF root (§4 / §19.1). The user may name the stems root "Stems", "Artists", or anything else — that folder name is never part of `relPath` / `normKey`. There is no separate browsable "Artists" catalog of stem files; stems are only reached through a canonical song's Stems mode.

**Root overlap.** [R6-04] An INSTRUMENTAL or STEMS root nested inside a MAIN root MUST be skipped by the MAIN scan (its files never become songs), and the Roots screen MUST show a warning chip on the affected roots. A MAIN root nested inside another MAIN root, or a duplicate tree, is refused at add time (§5, §18.0, §19.1).

**normalize(relPath):** for each segment, in order:
1. [R6-05] Extension: directory segments MUST never be extension-stripped. If the final segment names a file, strip its extension only when the text after its last `.` is in the scanner's audio-extension list (case-insensitive; the §8.2 formats): `flac, m4a, mp4, wav, aif, aiff, aifc, mp3, aac, ogg, oga, opus, wv, ape, dsf, dff`. The order of this list is the "§8.2 format order" used by the duplicate-main tie-break (R6-06, §5 R5-55). So `Live 5.15.flac` → `Live 5.15`, and the directory `Mr. Brightside (Stems)/` keeps its dot.
2. Strip one trailing configured suffix if present (compare case-insensitively; instrumental list under the instrumental root, stems list under the stems root, both lists for stem-set directories; none under a MAIN root).
3. Lenient track-number strip, only when the lenient toggle is on.
4. Unicode NFC, casefold, collapse internal whitespace, trim (no diacritic folding — that is §7 only).

Join with `/`. The result is `normKey`.

**Main index:** every main-root audio file → normKey. Artist / Album / Title for display and search prefer tags, but when a tag-mask field is disabled (or as path fallback), derive from hierarchy: for `Artist/Album/Song.flac`, artist = parent-of-album folder, album = parent folder, title = filename stem (track number stripped with the Appendix A pattern when masked, regardless of the lenient toggle; §5). Both ratified depths (`<Artist>/<Song>` and `<Artist>/<Album>/<Song>`) work because normalization is per-segment — depth simply matches depth.

**Main-root canonical selection.** [R6-06] When two or more MAIN files share a normKey, exactly one is canonical: across roots, the first root by sort order wins; within one root, lossless (by probed codec, not extension — `.m4a` may be ALAC or AAC) beats lossy, then higher bitrate, then §8.2 format order (the order of the R6-05 extension list), then relPath code-point order. Losers go to Library Health "duplicate mains" (§5). [R6-07] Canonical, variant and Library Health output MUST be identical for any enumeration order of the same tree (scan-order independence). [R6-08] A file under a MAIN root MUST never become a variant: an instrumental-named file under MAIN (e.g. `Song (Instrumental).flac`) is an ordinary song with its own normKey.

**Stem pack in main root.** [R6-09] While "Detect stem packs in main roots" (§19.2, default on) is on, a MAIN-root directory with ≥2 direct-child audio files, of which ≥60% resolve (after Appendix A trailing-parenthetical extraction and track-number strip, case-insensitive) to a stem-registry canonical name or alias, MUST NOT be indexed as songs; it MUST appear in Library Health bucket "stem pack in main root" with actions Rebind (attach as the stem set of a chosen main) / Ignore / Index as songs. When off, such directories are indexed as ordinary songs. [R6-10] Nothing under a MAIN root is ever dropped silently: every skip produces a Library Health row (R6-09) or a Roots warning chip (R6-04).

**Instrumental match:** file under instrumental root whose normKey equals a main normKey → `variants` row.

**Stems match (preferred layout):** a *directory* under the stems root whose normKey equals a main normKey → `stem_sets` row; every audio file **directly inside** that directory is a stem. Audio in a subdirectory of a stem-set directory is not a stem of that set; the subdirectory is evaluated on its own normKey and, if unmatched, reported as an orphan stem set.

[R6-11] A song has at most one instrumental variant and one stem set: when several variant roots match the same main, the first by root sort order wins and the others go to Library Health as orphans.

**Manual overrides.** [R6-12] Library Health Rebind and Ignore decisions are stored path-keyed (root + relPath, §4) and MUST be re-applied after every match pass, so rescans neither drop rebinds nor resurface ignored items.

[R6-13] **Preferred stems tree (MUST support; preferred for new libraries):**

```
StemsRoot/                         ← SAF root (name arbitrary: "Stems", "Artists", …)
  <Artist>/
    <Album>/
      <Song>/                      ← song folder; its path is the normKey
        drums.flac
        guitar.flac
        bass.flac
        vocals.flac
        piano.flac
        …
```

- **Artist / Album / Title** for the stem set come from the folder path (`Artist` / `Album` / song-folder name), not from inventing a parallel Artists browser of stem files.
- Stem identity = filename (extension stripped), e.g. `drums.flac` → raw name `drums` → registry → canonical **Drums**. Trailing parenthetical still works for legacy packs: `04 Bat Country (Bass).flac` → `Bass`.
- Per-song stem counts MAY vary; never assume a fixed set. Sparse stems (one short blip in a long file) are valid.

[R6-14] **Legacy stems layout (still MUST match):** suffix-labeled mirrors of the main tree, e.g. `Artist (Stems)/Album (Stems)/04 Song (Stems)/04 Song (Bass).flac` — same normKey algorithm, stem name from trailing parenthetical.

**Cue children.** [R6-15] While Prefer cue-split is on (§19.1), a cue child's match identity is (source normKey, cueTrackNo); its serialized normKey is source normKey + `#NN` (two-digit cue index `01`–`99`). `#` is legal inside segments (see "#1 Record" below), so cue children are identified structurally, never by parsing the string. [R6-16] A cue child gets an instrumental variant or stem set only when the variant source — the instrumental file matching the source normKey, or every stem file of the stem set matching the source normKey — resolves to a cue sheet with the same track count; children then match by index. Otherwise the child's variants are unavailable (§10 fallback). While Prefer cue-split is off, cue sheets are ignored and the source file matches as an ordinary main.

**Upgrade migration.** [R6-17] On the first scan after the v9→v10 migration (§4 R4.1-08), the scanner MUST, once: recompute every normKey under these rules (cue keys `<src>/cue/N` → `<src>#NN`; MAIN keys without suffix stripping), delete variant rows created by the removed MAIN-root heuristics, and re-run matching; files released by the cleanup become songs or "duplicate mains" per R6-06. This is the single normative statement of the one-time recompute (§4 R4.1-09 refers here).

**Variant offsets.** [R6-18] The post-commit offset job (§5 R5-53) MUST estimate each instrumental's and stem set's offset against the main by cross-correlation (main vs instrumental; main vs stem sum) and write `offsetSamples` (source rate, §4) only when the estimate's confidence clears a fixed threshold (build-notes constant); otherwise the offset stays null (= 0). Low-confidence estimates and duration mismatches are listed in Library Health bucket "offset / duration mismatch". [R6-19] A per-variant manual nudge (§19.2) MUST override the estimate and survive rescans.

[R6-20] **Worked example — preferred layout (MUST pass as a test):**

```
Main:  MainRoot/Big Star/#1 Record/In The Street.flac
       → normKey: big star/#1 record/in the street
Stems: StemsRoot/Big Star/#1 Record/In The Street/
       → directory normKey identical → stem set
       Files: drums.flac, guitar.flac, piano.flac, vocals.flac, …
```

[R6-21] **Worked example — legacy labeled layout (MUST pass verbatim):**

```
Main:  MainRoot/Avenged Sevenfold/City Of Evil/04 Bat Country.flac
       → normKey: avenged sevenfold/city of evil/04 bat country
Inst:  InstRoot/Avenged Sevenfold (Instrumental)/City Of Evil (Instrumental)/04 Bat Country (Instrumental).flac
       → segments each shed " (Instrumental)" → identical normKey → matched
Stems: StemsRoot/Avenged Sevenfold (Stems)/City Of Evil (Stems)/04 Bat Country (Stems)/
       → directory sheds " (Stems)" per segment → identical normKey → stem set
       Files: 04 Bat Country (Bass|Drums|Guitar|Other|Piano|Vocals).flac → six named stems
```

[R6-22] **Worked example — dots and same-folder formats (MUST pass):**

```
Main:  MainRoot/The Killers/Hot Fuss/03 Mr. Brightside.flac
       → normKey: the killers/hot fuss/03 mr. brightside        (".flac" is an audio extension)
Stems: StemsRoot/The Killers (Stems)/Hot Fuss (Stems)/03 Mr. Brightside (Stems)/
       → directory: no extension strip, sheds " (Stems)" → identical normKey → stem set
Main:  MainRoot/Phish/Live/Live 5.15.flac → normKey: phish/live/live 5.15
Main:  MainRoot/A/B/Song.flac + MainRoot/A/B/Song.mp3 → one normKey a/b/song
       → Song.flac canonical (lossless), Song.mp3 → "duplicate mains"
```

[R6-23] **Non-matches:** orphans MUST go to Library Health, never into the library. Variants and stems are invisible to browse, search, shuffle, playlists, and stats-as-songs; they exist only through their canonical song.

**Stem silence audit (library hygiene, not playback silence-skip; M3).** Many multi-track stem exports are full-song duration with long silent head/tail (or a single mid-file blip). TrackForge MAY scan stem audio under STEMS roots (user-triggered via "Scan stems for reclaimable silence", §19.1), estimate reclaimable bytes if lead/trail silence were trimmed, and prompt the user with a sensitivity control (threshold dB + max-trim/end, §19.1). Results are **permanently logged inside the stems tree itself** at:

- `.trackforge/stem-silence.json` (machine-readable source of truth), and optionally
- `.trackforge/stem-silence.md` (human summary)

under each STEMS root. The log is portable with the library; re-scans update entries in place. [R6-24] Log entries MUST be keyed by relPath + size + mtime, and re-running the audit on an unchanged tree MUST produce an identical log (idempotent). [R6-25] Writing the log MUST require a write grant on that STEMS root and a user confirmation; the scanner skips dot-directories, so `.trackforge/` is never indexed. The `.trackforge/` folder and file names are frozen identifiers (not rebranded). Actual destructive re-encode/trim of stem files is user-confirmed and out of band from the audit log. [R6-26] A destructive trim MUST be tail-only, unless it writes the removed lead duration into the stem's `offsetSamples` and its `stem-silence.json` entry atomically with the file rewrite.

---

## 7. Search

**Index.** [R7-01] FTS4, `tokenizer=unicode61 "remove_diacritics=1"`, on framework SQLite (minSdk 26, Room 2.6.1). `remove_diacritics=2` (SQLite ≥3.27, API 30+) MUST NOT be used. [R7-02] All indexed text and every query MUST pass through one shared `SearchText.fold` before reaching FTS, so FTS rows hold folded text; raw values stay in `songs` / `song_tag_values` for display and for the diacritic-sensitive post-filter.

[R7-03] **`SearchText.fold` (MUST, identical for index, query, ranking and grouping):** Unicode NFKD → strip combining marks → casefold → punctuation to space → collapse whitespace, trim. [R7-04] While Diacritic folding (§19.7) is off, candidates MUST additionally be post-filtered at query and rank time: the query, casefolded but not mark-stripped, must match the raw field under the same tier rule. Toggling never reindexes.

**Coverage.** [R7-05] FTS indexes canonical songs only, columns title, artist, albumArtist, album, genre, composer, comment, fileName+relPath. Albums and artists are matched on their identity keys and display names (§5: album = (folderId, album tag), artist = folded albumArtist ?? artist); playlists and folders by name; all with `SearchText.fold` and tier rules 1–3 using the name as "title". Variants, stems and files under INSTRUMENTAL/STEMS roots are never indexed. [R7-06] Indexed values are the tag-mask-resolved values (§5); a tag-mask change MUST reindex only the affected folder subtree. [R7-07] Multi-value fields (artist, albumArtist, genre, composer; §5 list storage) MUST be matched per value for tiers 4, 6 and 7. [R7-08] Folders/songs under `EXCL_SEARCH` or unrevealed `PRIVATE` folders MUST be filtered at query time from effective (recursion-resolved) folder flags stored outside FTS; flag changes MUST NOT require reindex. [R7-09] Every search call carries a QueryContext {LOCAL_UI, REMOTE}; REMOTE (any controller other than the app's own UI: Auto, AVRCP, voice, Wear) MUST always exclude PRIVATE and HIDE_REMOTE items, even while revealed (§16, §17). Field weight is realized only by the tier order and total order below; no SQL ranking function is used (framework FTS4 has none).

**Ranking (MUST, in strict tier order).** Query is folded per R7-03. [R7-10] Results MUST be totally ordered: tier → play count desc → sortKey(title) → sortKey(artist) → sortKey(album) → songId. Play count = all-time counted plays (§14 counting rule).

| Tier | Match |
|---|---|
| 1 | Exact title == query |
| 2 | Title starts with query |
| 3 | Title contains query as whole word(s) |
| 4 | Artist / album-artist exact or prefix |
| 5 | Album exact or prefix |
| 6 | Artist / album whole-word contains |
| 7 | Other tags (genre, composer, comment) |
| 8 | Filename / path |

[R7-11] **Match definitions (MUST).** All comparisons are on folded text. Tier 1 = folded title equals folded query (`The Black!` is tier 1 for `the black`; `The Black (Remastered)` is not). Tier 2 = folded title begins with folded query (character prefix: `The Blackening` is tier 2). Tier 3 = the query tokens occur in the title as a contiguous token sequence; the last query token may prefix-match (live typing: `paint it bl`). Tiers 4–6 apply the same exact / prefix / whole-word rules to their named fields; tier 7 = token match in genre, composer or comment; tier 8 = token match in fileName+relPath. A mid-word substring (`Blackbird` for `black`) matches no exact tier. Each item is placed in its best (lowest) tier. [R7-12] Tiers 1–2 SHOULD be served by an indexed folded-title column (equality and range queries), and play count SHOULD come from a counter maintained on event writes (§4), not from classifying every FTS hit in Kotlin.

[R7-18] While Index filenames (§19.7) is off, tier 8 is excluded at query time; no reindex.

[R7-13] **Sort keys (MUST; shared with §18.1 browse sorts).** sortKey(field) = the sort tag if present (TITLESORT / ARTISTSORT / ALBUMARTISTSORT / ALBUMSORT; ID3 TSOT / TSOP / TSO2 / TSOA; MP4 sonm / soar / soaa / soal), else the displayed value; leading articles `The `, `A `, `An ` are stripped while "Ignore leading articles" (§19.8, default on) is on. Comparison uses an ICU Collator for the current locale with numeric ordering on. Empty values sort last.

**Fuzzy layer.** Damerau-Levenshtein against an in-memory term dictionary (titles/artists/albums): distance ≤1 for query terms ≥5 chars, ≤2 for ≥9. [R7-14] Fuzzy results MUST only fill when exact tiers return < 10 song results (songs only are counted) and MUST always rank below every exact tier. Toggleable by Typo tolerance (§19.7, default on), which governs library search only.

**Presentation.** Single field, live-as-you-type (debounced ~120 ms). [R7-19] While Live search-as-you-type (§19.7) is off, the query runs on IME submit. [R7-20] Recent searches (§19.7) stores the last N submitted queries, not recorded during incognito (§16). Results grouped Songs / Albums / Artists / Playlists / Folders; section order adapts to where the strongest tier hit landed (a tier-1 title hit puts Songs first). Variants never appear — mode switching is the Now Playing pill's job. Latency is gated per §21.1 (50k-song fixture, fuzzy and exclusion filtering on).

[R7-15] **Golden regression test `the-black.regression` (MUST pass at the M2 gate, §21.4, and in the §21 test gate — manual gate script until CI exists):** seeded from a checked-in fixture file listing every item, the field holding "black", its play count and its expected tier — one item per tier, a play-count tie, a diacritic variant, plus the song "The Black" and its instrumental variant. Query `The Black` MUST return exactly the fixture's expected order and section order: the song first, the instrumental never, and no tier-3+ item above any tier-1/2 item. [R7-16] Companion tests (§21.3) MUST cover fuzzy-below-exact, a folder-flag toggle without reindex, a Diacritic-folding toggle without reindex, QueryContext REMOTE exclusion, and an instrumented test that creates the FTS table on an API 26 emulator.

[R7-17] **Settings search** MUST reuse `SearchText.fold` and the tier rules over the settings registry (title + keywords), with fuzzy always on, independent of Typo tolerance.

---

**Fix notes (group g03: §6, §7)**

Fixed:
1. §4 R4.1-09 vs §6 R6-17: R6-17 is now keyed to "the first scan after the v9→v10 migration (§4 R4.1-08)" and says it is the single normative statement, with R4.1-09 pointing here. Group g02 still needs to cut R4.1-09 down to "See §6 R6-17." Its current text still describes its own pass.
2. R6-05 extension list: added `mp4` (after `m4a`) and `aifc` (after `aiff`). The list order is now stated to be the "§8.2 format order", and R6-06 says the same. I left out `m4b` because §8.2 R8.2-01 doesn't list it. Group g02 should add the same note to R5-55 ("§8.2 extension order" = the R6-05 list order).
3. R6-03: added "except that stem-set directories under a STEMS root strip either list (§6 normalize step 2)". Group g12 (Appendix A RA-01) needs the same exception added.
4. R6-18: "At scan the matcher MUST estimate" is now "The post-commit offset job (§5 R5-53) MUST estimate".
5. §7 vs §19.7: added three new requirements using the issue's wording:
   - R7-18 (Index filenames off excludes tier 8 at query time, no reindex), placed after R7-11/R7-12.
   - R7-19 (Live search-as-you-type off runs the query on IME submit), in Presentation.
   - R7-20 (Recent searches stores the last N submitted queries, none during incognito), in Presentation.

   These IDs are new and not used elsewhere. Group g10's §19.7 Index filenames row cites "R7-05/R7-11" and should change that to R7-18.

The mechanical renames ("Practice overlay" and "master volume") don't occur in this group's text.

## 8. Audio engine (native)

### 8.1 Graph

```
Lane (×1 main/inst, ×N stems):
  demux → decode (FFmpeg; encoder delay/padding trimmed, §8.2) → planar float32 → stereo layout
  → [DSD only: low-pass + convert to PCM in the decode worker, §8.2] → SPSC ring (source rate)

Callback, per song (front end, duplicated A/B for crossfade):
  lane gain (stem fader/mute/solo) → Σ lanes per source-rate group → soxr per group (not instantiated at 1:1)
  → Σ groups → per-song trim → channel isolation (L/R/both) → ReplayGain + preamp (clip-protected)
  → time-stretch / pitch (engaged/bypassed per §8.5)

Shared chain:
  Σ A/B (equal-power) → 16-band parametric EQ (+preamp) → reverb → stereo width → balance → mono
  → [FFT tap] → lookahead limiter (music) → [ + metronome/count-in bus: single instance, own soft clipper ]
  → output gain (duck × sleep fade × transport ramps, ≤ unity) → final safety clip → TPDF dither (integer out only)
  → IAudioSink (Oboe/AAudio)
```

- [R8.1-01] Crossfade duplicates only the per-song front end (lanes → … → stretch/pitch); the two front ends are summed equal-power into one shared EQ-through-dither chain (A-183). A front end is released at fade zero and cleared off the audio thread, or a pre-cleared spare is swapped in (A-214).
- [R8.1-02] Rings hold decoded source-rate PCM. Lane gain, the per-rate-group sum and the grouped resample run after the ring, so fader/mute/solo changes are not delayed by ring depth. Only DSD conversion runs before the ring (A-140, A-185, A-007).
- [R8.1-03] Resamplers are primed and their group delay compensated: every rate group is delayed to a common latency so lane output sample k = source time k/engineRate on every lane. That common delay is part of the latency model L (§8.3a). Lanes whose gain is exactly 0 skip resample and mix but keep their position.
- [R8.1-04] Channel layout: lanes convert to a fixed stereo bus. Mono becomes dual-mono at 0 dB. More than 2 channels get a normalized ITU-R BS.775 downmix with LFE dropped, and Info shows "downmixed" (A-138).
- [R8.1-05] Balance law: linear attenuation of the opposite channel, 0 dB at centre. Width at 1.0 is hard-bypassed (A-015, A-139). Channel isolation sits before RG and the reverb so the reverb tail cannot leak the muted side. L/R semantics are defined in §11.
- [R8.1-06] A stage at identity is hard-bypassed, not computed. This applies to trim 0, RG off, preamps 0, inactive clip protection, stretch bypass, EQ/reverb off, isolation both, width 1, balance 0, mono off, output gain 1.0, metronome off, limiter off, dither off and soxr at 1:1, so the §21.3 null tests can be bit-exact.
- [R8.1-07] FFT tap for the visualizer: after the A/B sum and reverb/spatial stages, before the limiter, the metronome and output gain. The ring carries samples plus the engine frame index; FFT runs off the callback on the visualizer thread (2048-point at ≤48 kHz after decimation, ~45 Hz update, mono downmix + per-band energies) and renders to the presentation clock (§8.3a) (A-143). Per-stem RMS meters tap each lane post-gain. They are computed only while a consumer is visible (§8.9).
- [R8.1-08] **Volume ownership (#15).** User loudness belongs to the platform stream (STREAM_MUSIC). Hardware keys, the system panel, Assistant and AVRCP absolute volume change only the platform stream. There is no in-app volume.
- [R8.1-09] The former "master volume" stage is **output gain**: unity in steady state and never user-facing. It carries only duck (§9), sleep-timer fade and transport de-click ramps (§8.10). It sits after the metronome sum, so duck, sleep fade and pause ramps scale music and click equally. The click keeps its own level (§19.6), independent of any user volume (#15, #18, A-202, A-203, A-204).
- [R8.1-10] Engine gain never replaces or bypasses platform volume or the system hearing-safety limits. The per-device volume preset is a platform-volume percentage applied by device rules (§17), never an engine gain (#3, #15). The Media3 adapter reports PLAYBACK_TYPE_LOCAL with USAGE_MEDIA/CONTENT_TYPE_MUSIC. Device-volume commands delegate to STREAM_MUSIC, and COMMAND_SET_VOLUME is not advertised (A-201).
- [R8.1-11] Metronome placement (#18, A-047): one metronome instance, after the music limiter and the A/B sum, through its own soft clipper. The clicks never drive the music limiter. A non-disableable final safety clip at the ceiling follows, so output cannot hard-clip even with the limiter off (A-137).

### 8.2 Formats (all M1)

FLAC, ALAC, WAV, AIFF, MP3, AAC, OGG Vorbis, Opus, WavPack, APE (all via LGPL FFmpeg); DSD (DSF/DFF) decoded to PCM then standard pipeline (native DSD out is DEFERRED with the USB driver); embedded + sidecar cue. MIDI: DEFERRED (§22.2).

- [R8.2-01] Containers: native FLAC, Ogg (Vorbis, Opus, FLAC), MP4/M4A (AAC, ALAC), raw ADTS AAC, MP3, WAV, AIFF/AIFC, WavPack, APE, DSF, DFF (DST included). The FFmpeg configure line in Appendix B MUST enable the parsers and demuxers/decoders these need, and no Dolby/DTS decoders (A-101).
- [R8.2-02] Gapless decoding: decoders trim encoder delay and padding from codec/container metadata (LAME/Xing tag, iTunSMPB / MP4 edit lists, Opus pre-skip, Ogg end-granule trim). Consecutive tracks join with no gap or overlap, sample-continuous to ≤1 sample (§21.3) (A-136, A-017).
- [R8.2-03] DSD → PCM: FFmpeg's dsd_* output is low-passed and converted in the decode worker before the ring. The passband is ≤24 kHz at engine rates ≤96 kHz, with a 50 kHz LPF above. Gain is a fixed −6 dB. The PCM target rate is 176.4 kHz where §8.6 honours it, otherwise the engine rate, always ≤ the 192 kHz cap. The tech readout shows "DSD64 → PCM <rate>" (A-140, A-025).

### 8.3 Threading & buffering

Oboe callback (never blocks, never allocates); per-lane decode worker feeding a lock-free SPSC ring (target ≥500 ms decoded audio per lane); gapless preparer thread pre-opens the next track per §8.3c; UI→engine parameter changes via lock-free message queue, applied at buffer boundaries with 10–30 ms coefficient smoothing (no zipper noise).

- [R8.3-01] Coefficient smoothing is reserved for user-initiated continuous changes.
- [R8.3-02] **Per-track parameters travel with the audio (A-045).** At a gapless transition the lane writes a boundary marker into its ring at the exact sample. From that sample the bus applies track B's trim, RG and channel isolation as a step, with no ramp. The stretcher applies B's tempo/pitch when the marker reaches its input.
- [R8.3-03] Structural changes (stretch reconfiguration, rate change, EQ band add/remove/type, lane add/release, crossfade front ends) are built off the audio thread and published by atomic pointer swap at a buffer boundary. Retired objects go through a lock-free queue for non-RT deallocation. Rate-dependent buffers are pre-sized for the 192 kHz cap (§8.6) and the maximum lane count (A-141, A-213).
- [R8.3-04] Discrete stage changes (EQ on/off or A/B, band type change, reverb toggle, pre-delay change, preset swap) crossfade the old and new preallocated paths over 20 ms. Bypasses are latency-matched. Reverb-off mutes the reverb input and keeps it running until the tail falls below −90 dBFS; reverb-on starts from cleared state (A-216).
- [R8.3-05] **Lane starvation (A-062):** if any lane's ring underruns, the transport clock holds and all lanes output silence until every ring has refilled. Lanes never slip relative to one another.
- [R8.3-06] The audio thread enables flush-to-zero at stream start (FPCR.FZ on AArch64, FTZ/DAZ on x86) (A-219).
- [R8.3-07] No periodic engine wakeups while paused or idle. Maintenance and retirement are signalled (condition variable/eventfd), not polled (A-180).

### 8.3a Presentation clock (MUST) (#7)

- [R8.3a-01] The engine publishes (framePosition, presentationTimeNs) pairs from Oboe/AAudio `getTimestamp`.
- [R8.3a-02] It maintains a latency model L = stretch inputLatency + outputLatency (+ split interval) + limiter lookahead + resampler-group delay (§8.1). Together the timestamps and L give a mapping between wall time and audible source time.
- [R8.3a-03] Reported playback position is the audible source time (§8.5).
- [R8.3a-04] Every UI sync uses this mapping: seekbar, lyrics, loop and marker overlays, meters, metronome flash and visualizer frames. Metronome scheduling and the tap-tempo phase use it too.
- [R8.3a-05] Tap tempo converts tap wall times to audible source times before fitting BPM and downbeat phase, so stored offsets don't depend on the route.
- [R8.3a-06] Fallback 1: extrapolate the last valid timestamp on CLOCK_MONOTONIC, rejected once older than ~500 ms. Fallback 2, where timestamps are unavailable (OpenSL ES on API 26, some BT stacks): bufferSizeInFrames + a per-route constant (~20 ms speaker/wired, ~200 ms A2DP).
- [R8.3a-07] A per-output latency calibration offset in the output profile (default 0 ms, ±500 ms, §19.4) is added on top of the measured or estimated output latency.

### 8.3b Engine → transport events (A-073)

- [R8.3b-01] The engine publishes typed events on an SPSC event ring. One Kotlin transport thread drains it in order and never merges or coalesces events.
- [R8.3b-02] Event types: `TrackBoundary(frame, itemToken)`, `EndOfStream(token)`, `LoopWrap(frame, count)`, `CountInDone`, `DecodeError(token, code, posMs)`, `Underrun(lane, frames)`, `StreamDisconnected(reason)`, `StreamReopened(rate)`.
- [R8.3b-03] Each event carries its engine frame and the presentation timestamp (§8.3a) at which it becomes audible. Metadata, Media3 item transitions and scrobble boundaries switch at that timestamp, not at the decoder switch.
- [R8.3b-04] The transport publishes Media3 state on the Player's application looper.
- [R8.3b-05] Decode error: record the song in Library Health "decode failures" and hard-cut to the next item. After 3 consecutive failures, stop with a PlaybackException.
- [R8.3b-06] Underrun: no Media3 state change unless it lasts longer than 500 ms, then STATE_BUFFERING.
- [R8.3b-07] StreamDisconnected follows the §8.6 route-change policy with transport state preserved.

### 8.3c Next-track resolution (A-072)

- [R8.3c-01] The engine receives next() from Kotlin's queue (§9.3 R9.3-01) as {uri or lane set, play window, per-track params (trim, RG, isolation, tempo/pitch), transition type, xfMs}, pushed whenever next() changes and no later than max(10 s, xf + 2 s) before the boundary. The engine pre-opens and primes the pushed item in its incoming slot.
- [R8.3c-02] A new push atomically replaces or cancels the pending next in the incoming slot (triggers per §9.3 R9.3-02). Once a crossfade is audible it is committed.
- [R8.3c-03] Repeat-one: next() = current, which gives a seamless loop. An active loop, a trainer run or an armed finish-current-track timer means no pre-open.
- [R8.3c-04] The engine has one incoming slot, shared by gapless, crossfade and variant swap. A variant swap inside the window re-pushes next() in the new mode.
- [R8.3c-05] Stems mode pre-opens all N lanes of the next item.
- [R8.3c-06] A manual-skip crossfade opens its target on demand in the incoming slot. The fade starts once ≥300 ms is buffered; otherwise playback hard-cuts after 500 ms (A-190).

### 8.4 Stems synchronization (MUST)

- [R8.4-01] One transport clock in engine-rate frames. All lanes seek/start/loop on identical frame positions; lane alignment is guaranteed by the rules below (A-007).
- [R8.4-02] Same-rate lanes align to 0 frames. Lanes in different rate groups align to ≤1 frame (A-062).
- [R8.4-03] Stem set duration = max(stem durations); shorter stems emit silence past their end.
- [R8.4-04] **Offsets (#19, A-043):** each lane's position = transport source time + its `offsetSamples` (the set-level value plus the per-stem or per-variant value, converted from source rate). Applies to start, seek, loop and swap.
- [R8.4-05] **Lane seek:** seek to at or before target − codec pre-roll (Opus 3840 samples @ 48 kHz; MP3 ≥2 frames; others 1 frame), decode, then discard by pts (stream timebase, start_time, skip_samples) to the exact target sample.
- [R8.4-06] **Start barrier:** the transport starts only when every lane holds ≥100 ms.
- [R8.4-07] **Variant/stem switching (A-008):**
  - Choose a swap frame Ts = now + prep margin, in source time. The margin is adaptive, ≥250 ms for stem sets.
  - Open the target lanes paused, seek them to Ts (plus their offsets) and pre-roll them per [R8.4-05].
  - At exactly Ts, pre-stretch, on all lanes, swap with an **equal-gain (linear)** fade of the user-set duration (default 30 ms, 0–200 ms, §19.2), then release the old lanes.
  - If the target is not ready by Ts, reschedule; never swap misaligned.
  - Fade law follows the signal: equal-gain for time-aligned coherent swaps (variant/stem); equal-power for uncorrelated material (song crossfades §8.1/§9, loop wraps §8.7).
  - Queue untouched.
- [R8.4-08] Switch edge cases (A-134):
  - A swap whose Ts falls past the target's duration advances as a natural end.
  - A swap during a crossfade applies to the incoming track.
  - A swap during count-in takes effect at transport start.
  - An active loop beyond the target's end is deactivated.
- [R8.4-09] Swaps are session-invisible apart from the §10 badge (A-191). The canonical uid, mediaId and metadata stay. No item transition, broadcast, now-playing update or new play_events row is produced.

### 8.5 Time-stretch / pitch

- [R8.5-01] signalsmith-stretch runs on the summed per-song front end (guarantees lane sync, one instance per front end). Tempo 0.25–2.00× pitch-locked; pitch ±12 semitones + cents; formant-preserve toggle.
- [R8.5-02] Configuration (A-217):
  - block and interval sizes are set in seconds (presetDefault values) per engine rate;
  - splitComputation on;
  - configured off the audio thread;
  - worst-case callback cost verified at 192 kHz.
- [R8.5-03] Reported playback position = **audible** source time (A-005): sourceFramesConsumed − inputLatency − (downstream latency × tempo), mapped through §8.3a. The seekbar, loops and lyrics stay honest under stretch and route latency.
- [R8.5-04] Engage/bypass: the stretcher stays engaged while the Practice workspace is open (`practiceActive`), or once tempo or pitch has been non-unity this session. When bypassed, the dry path runs through a latency-matched delay with a ≥20 ms crossfade, so toggling or crossing 1.00× never shifts time or cold-starts audio.
- [R8.5-05] Seek, loop start, count-in end and crossfade-B start prime the stretcher via `seek()` with at least one block + one interval of preceding input.
- [R8.5-06] The metronome joins *after* the stretch stage, so clicks are never stretched. Clicks are scheduled from the source time of the sample leaving the stretcher, not from the input cursor.
- [R8.5-07] Media3 (A-188):
  - publish PlaybackParameters (speed = tempo, pitch from semitones/cents) on every change, and republish every 5 s while tempo ≠ 1.00;
  - report position discontinuities at loop wraps and count-in end;
  - position is frozen during count-in.

### 8.6 Output policy

- [R8.6-01] Output goes through an **IAudioSink** seam (A-179, A-105, A-164):
  - Oboe/AAudio is the first implementation.
  - An offline memory/file sink, driven by an injectable test clock with per-lane and per-stage taps and seedable dither, runs the full graph headless on host and device (§21.3).
  - IAudioSink exposes a volume capability (hardware / platform / none) for §22.3.
- [R8.6-02] Performance mode setting (auto/low-latency/power-saving). **Auto** = PowerSaving normally, LowLatency only while the metronome, count-in or tap tempo is active, switched only at pause/seek boundaries. Buffer size Auto = 2× burst or the framework default; manual sizes are burst multiples. On API 26, Oboe uses OpenSL ES and the performance-mode setting has no effect (A-184, A-130, A-019).
- [R8.6-03] **Format and rate (#17, A-019):**
  - Default: a float32 shared stream at the device's native rate (PROPERTY_OUTPUT_SAMPLE_RATE / Oboe default). soxr is the only SRC.
  - The **Match source** setting (default value) opens at the source rate only where the platform honours it, otherwise at the native rate:
    - (a) API 34+ USB output via setPreferredMixerAttributes at the source rate/format, using MIXER_BEHAVIOR_BIT_PERFECT when supported and the chain is unity (that path stays DEFERRED in §22.3, redesigned around the mixer-attributes API); or
    - (b) the routed AudioDeviceInfo lists the rate, the route is not A2DP, and AAudioStream_getSampleRate/getFormat confirm the requested values after open.
  - Re-evaluate on every route change.
- [R8.6-04] Unsupported source rate: use the nearest supported rate, preferring an integer multiple in the same family (44.1 kHz / 48 kHz), then the next higher rate (A-025). The engine rate is capped at 192 kHz; higher sources (DXD 352.8/384 kHz) resample to the highest supported rate ≤ the cap (A-213).
- [R8.6-05] Precedence, applied in the engine on every prepare: output-profile `sampleRateOverride` > global forced rate (§19.4 single-select dropdown) > match source (#17, A-025, A-108).
- [R8.6-06] **Gapless rule:** rate changes never reopen the stream while playback is continuous (gapless or crossfading); incoming tracks resample to the current stream rate. The stream adopts a new rate only at a discontinuity: start from stopped/paused, a new context, or an explicit track selection. Rings are refilled at the new rate before start (#17, A-025).
- [R8.6-07] Bit depth Auto (= float32) / 16 / 24 / 32 (integer), matching the §19.4 options. Integer formats (16/24/32) open only where delivered, and 24/32-bit integer only on API 31+. TPDF dither applies only when an integer format is actually delivered (A-019, A-204).
- [R8.6-08] Resampler quality fast/balanced/audiophile = soxr LQ/HQ/VHQ (A-142). Equal-rate lanes never instantiate SRC.
- [R8.6-09] soxr runs its SIMD engine on every shipped ARM ABI. This means the patched vendored copy or a NEON-capable replacement, with the build rule in §2/Appendix B (A-076).
  - The engine logs `soxr_engine()` per resampler at creation.
  - A debug assertion requires the SIMD engine for Fast/Balanced.
  - Audiophile (VHQ) is scalar double-precision on ARM by design.
- [R8.6-10] The tech readout (§18.4) shows the negotiated stream parameters and flags "system mixer" when the OS resamples (A-019).
- [R8.6-11] **Route change:**
  - A disconnect (BECOMING_NOISY or a route change to the speaker) pauses first (§9, §17; #16, A-050).
  - Then rebuild the stream, re-evaluate [R8.6-03]–[R8.6-05], apply the new output profile's EQ/reverb/limiter/latency offset (§19.4), and restore the position.
  - Play/pause state after the rebuild follows §9/§17.

### 8.6.1 Rate-change protocol (A-212)

- [R8.6.1-01] A rate change happens only at a discontinuity ([R8.6-06]). Output ramps out over 5 ms.
- [R8.6.1-02] The new-rate front end and shared chain are built off the audio thread, or taken from buffers preallocated at the cap.
- [R8.6.1-03] Stretch is flushed, the limiter drained, and the reverb restarts from cleared state. Then `StreamReopened(rate)` is emitted (§8.3b).

### 8.7 Loops, metronome, trainer (engine side)

- [R8.7-01] Loops are source-time regions; wrap is sample-accurate with a 5 ms internal crossfade (click-free); optional finite play count.
- [R8.7-02] **Loop wrap mechanism (A-044, A-089):**
  - The decode workers own the active loop. Each lane worker writes [A, B) into its ring, then continues from A, overlapping the B..B+5 ms tail with the A..A+5 ms head (equal-power). The emitted period is exactly B−A on every lane, and all lanes crossfade at the same engine frame.
  - Endpoints convert from ms to engine frames once per loop, rounding half to even, and every lane uses the same converted values.
  - A loop create, nudge or disable takes effect at the next wrap if B is still ahead of the ring write point. Otherwise the ring is flushed and refilled from the correct position with primed pre-roll, without dropout.
- [R8.7-03] Loop wrap never goes through the seek path and never resets bus DSP. Stretch, EQ, reverb and limiter keep running, and reverb tails carry across wraps. Because the splice sits before the stretcher, at tempo ≠ 1.00× it is spread over about one stretch block; this is accepted.
- [R8.7-04] Minimum loop length 100 ms, and A < B always. Enforced in the UI, the nudge controls and the engine.
- [R8.7-05] When a finite loop count is exhausted, playback continues past B (A-133).
- [R8.7-06] Metronome: click generator phase-locked to per-song BPM + downbeat offset (tap-tempo sets both, timed per §8.3a), accent pattern from the editable time signature, own gain, bypasses song DSP.
  - Clicks are derived per sample from audible source time (§8.5).
  - A duplicate click within the fade window of a wrap is suppressed.
  - Metronome enable is session state, not persisted (#5).
  - BPM source: the TBPM/BPM tag when present, else tap tempo. With no BPM, the metronome and count-in are disabled and a notice is shown (#5, #18).
- [R8.7-07] Count-in: N metronome bars at current tempo gate transport start, only when playback is started by a Play press on the Practice workspace transport (§11 R11-20) (not on resume, seek, loop wrap or queue advance) (#5, A-003). Beats sit on the song grid (BPM + downbeat offset), extrapolated back from the start position. The transport enters at its grid-consistent time, with the stretcher pre-rolled during the count-in. `CountInDone` is emitted at entry (#18, A-047).
- [R8.7-08] Speed trainer: state machine — start %, increment per completed loop-pass count, target %, on-complete stop or continue (A-133):
  - it requires an active loop and is disabled otherwise;
  - Continue keeps looping at the target tempo;
  - trainer tempo is transient and never saved to practice memory;
  - no count-in between passes.

### 8.8 ReplayGain & limiter

- [R8.8-01] Modes off/track/album/**smart** (default: album gain inside an album context, else track gain). Album context = the playback context is an album, or the adjacent queue items share the current song's album key (§5) (A-132, A-018).
- [R8.8-02] Separate preamps with/without RG data (±15 dB). Clip protection (on). R128 tags honored (toggle, §19.4).
- [R8.8-03] **Gain math (A-046):**
  - Reference level −18 LUFS (RG 2.0).
  - R128_* → RG-equivalent dB = value/256 + 5.0.
  - Precedence: R128_* for Opus (when R128 tag support is on), REPLAYGAIN_* otherwise, else the no-RG preamp. The Opus header output gain is always applied by the decoder.
  - Applied gain = min(gain + preamp, −20·log10(peak)) when peak is known. When peak is unknown, rely on the limiter; with the limiter off, cap positive gain at 0 dB.
- [R8.8-04] Variant gain source (A-132): Instrumental uses its own RG tags when present, else the main's. Stems mode uses the main's gain plus the limiter.
- [R8.8-05] Protective lookahead limiter (~5 ms) default on, ceiling −0.5 dBFS exposed (−6..0). Music only (§8.1). With content peaking ≤ −3 dBFS it is bit-transparent after lookahead-delay compensation (A-015). Lookahead and release times are specified in ms and sized for the 192 kHz cap.

### 8.9 Telemetry delivery (A-084)

- [R8.9-01] The engine publishes telemetry to lock-free snapshot buffers. Kotlin reads them with a single frame-synchronized reader (`withFrameNanos`), only while a consumer is at least STARTED.
- [R8.9-02] Delivery rates:
  - position for text, the media session and persistence: ≤4 Hz;
  - the seekbar/waveform playhead interpolates every frame from the §8.3a mapping;
  - meters: conflated to ≤30 Hz, with peak-hold decay at draw time, only while the mixer sheet is open;
  - FFT: only while the spectrum overlay or visualizer is active;
  - lyrics line index: derived state that changes only at line boundaries.
- [R8.9-03] Per-frame values are read in the draw phase and never held in screen-level UI state. With the screen off, no UI telemetry is read. Position is persisted on pause, track change and seek, plus every 10–15 s.

### 8.10 Discontinuity policy (MUST) (#18, A-088, A-214, A-215)

| Event | Lane / output fade | Stretch | Limiter | Reverb | EQ |
|---|---|---|---|---|---|
| User jump: seek, jump-back, marker, previous/restart, repeat-one restart, silence-skip, long-track resume | lanes 3 ms out / 3 ms in | `reset()` + `seek()`-primed pre-roll (≥1 block + 1 interval) | cleared | flushed with 30 ms fade | kept |
| Seek while paused | — (silent) | `reset()` immediately, primed before resume | cleared immediately | flushed | kept |
| Hard skip (no crossfade) | output 3 ms out / 3 ms in | reset + primed | cleared | flushed with 30 ms fade | kept |
| Skip/seek during a crossfade | outgoing front end fades in 5 ms, then as above | outgoing released | — | — | — |
| Pause / resume | output gain 10 ms to silence before pause; 10 ms up on resume | state retained | retained | retained | kept |
| Stop | output gain 10 ms to silence | cleared | cleared | cleared | cleared |
| Loop wrap | 5 ms in-ring crossfade (§8.7) | no discontinuity | no discontinuity | carries | kept |
| Variant/stem swap | equal-gain fade at Ts (§8.4) | no discontinuity | no discontinuity | carries | kept |
| Gapless boundary | none; per-track params step at marker (§8.3) | B's tempo/pitch at marker | — | carries | kept |
| Rate reopen | 5 ms out (§8.6.1) | flushed | drained | restarts cleared | rebuilt |

- [R8.10-01] Every transport jump follows this table. No path splices lane audio without its listed fade.
- [R8.10-02] After any jump, no audio from before the jump is heard past the jump point plus the fade (pause → scrub → play included).

---

## 9. Playback semantics & queue

**Model.**
- [R9-01] Playback context (album / artist / folder / playlist / search results / all-songs) + an explicit queue ("Up next"). Play Next and Add to Queue add to the explicit queue; Add to Queue appends.
- [R9-02] **Play Next insertion** (§19.3). *After last play-next item* (default): insert after the current item and its pending Play-Next block, in request order. With no current item, insert at the front. *Immediately next*: insert directly after the current item, ahead of any pending Play-Next block. A multi-item Play Next inserts the selection in order as one block. The Play-Next block is the contiguous run of Play-Next items right after the current item. It ends when those items have played or the user reorders them.
- [R9-03] With Persistent queue on (default), the queue, context, context cursor and position persist across process death (§9.4). With it off, all of them live in memory only, and Resume on launch has nothing to restore.
- [R9-04] When explicit items drain, auto-continue into the context (default on). Auto-continue resumes **after the last context item played** (persisted context cursor, §9.1), never at the start of the context. This includes after a Play-Next song from outside the context.
- [R9-05] **Definitions.**
  - *Play in context* (tap default) sets the context to the list containing the item, starts at that item, and keeps Up next.
  - *Play only* plays that song with no context, so auto-continue has nothing to supply.
  - *Enqueue* = Add to Queue. *Ask* = prompt.
  - *Previous* restarts the current item when position > 3 s, else goes to the previous item (history, §9.1).
  - Starting a new context never clears Up next. Clearing it is an explicit Queue-screen action (§18.2).

**Shuffle.**
- [R9-06] Modes: songs · album-blocks (shuffle albums, tracks in order) · artist-blocks. The former "within-context" is merged into Songs. A stored `within_context` value reads as Songs.
- [R9-07] **Pools.**
  - Songs = the current context's songs, shuffled individually.
  - Album-blocks and artist-blocks = blocks drawn from the current context, keyed by the §5 album and artist keys.
  - **Global shuffle** = the Shuffle All shortcut, the all-songs context, and a shuffle-all connect-autoplay start (§17).
- [R9-08] Anti-repeat window: default last 32, 0–500. Effective window = min(window, pool − 1). The window is session-scoped and not persisted.
- [R9-09] Reshuffle-on-wrap (on).
- [R9-10] **Exclusion rule (MUST).** `EXCL_SHUFFLE` applies to global shuffle, to auto-continue into all-songs and search-results contexts, and to library-wide blocks. Flag resolution follows §16/§4: the folder's own bit OR the flag set with recursion on any ancestor, and no child override. An album or artist block whose every member is excluded is dropped from the pool. `EXCL_SHUFFLE` **never** applies to an explicitly opened folder, album, artist or playlist, including auto-continue into one. An explicitly opened non-excluded parent therefore includes its recursively excluded children.

**Repeat.**
- [R9-11] Repeat off/queue/one. Repeat queue loops the explicit queue plus the context as one sequence. With auto-continue off, it loops the explicit queue only.
- [R9-12] **Resume on launch** (on): restore queue + position, paused. It never starts audio.
- [R9-13] **Long-track memory** (on): per-song saved position for items whose playable duration exceeds the threshold (default 10 min). For a cue child, playable duration is its cue region. Positions are keyed by songId, in source time.
  - Restore only on an explicit start of that item, never on automatic advance (gapless, shuffle, auto-continue).
  - Precedence: Resume on launch > long-track memory > loop A (loop A applies only in Practice, §11).
  - Clear the saved position on natural end.

**Gapless & crossfade.**
- [R9-14] **Gapless** default on, cue-aware.
- [R9-15] **Crossfade:** three independent durations, all default 0 = off.
  - **Manual skip** = any user-originated next, previous or queue/controller jump, from any surface (UI, notification, headset, AVRCP, Auto/Wear).
  - **Shuffle auto-advance** = any automatic advance while shuffle is on.
  - **Natural end** = automatic advance with shuffle off.
  - Automatic skips hard-cut: missing-file advance, missing-variant auto-skip, sleep-timer expiry.
  - Repeat-one restarts and loop wraps never crossfade.
- [R9-16] Crossfade curves and timing:
  - Crossfades between different songs use equal-power. Coherent variant swaps use equal-gain (§8.4).
  - Durations are wall time (post-stretch). The trigger point in source time = A's end − duration × tempo.
  - A manual crossfade opens its target on demand. It fades once 300 ms of the target is buffered; if the target is not ready within 500 ms, it hard-cuts.
- [R9-17] **Skip crossfade on gapless albums & cue** (toggle, default on). It suppresses crossfade and silence skip on gapless album continuations and between cue children; the §5 cue exemption is governed by this toggle. *Gapless album continuation*: unshuffled, the next item has the same §5 album key and trackNo + 1. Without track numbers, it is the next file in folder order.
- [R9-18] **Silence skip** (off): threshold dB + max-trim per end.
  - Applies only at non-gapless boundaries, never to cue children.
  - Detection runs on the Σ of active lanes in the decode worker.
  - It is executed as a seek (§8 discontinuity policy). Reported source time stays untrimmed.
  - A natural-end crossfade triggers from the trimmed end.
- [R9-19] User jumps (seek, Previous-restart, repeat-one restart, long-track resume, silence skip) follow the §8 discontinuity policy.

**Sleep timer.**
- [R9-20] Duration, fade length, finish-current-track (on). With finish-current-track on, once the duration elapses the timer waits for the earliest of:
  - the natural end of the current item (for a cue child, the end of its region);
  - the end of the current loop pass when a loop is active (loop count ignored);
  - the end of the current repetition under repeat-one;
  - 10 min past the duration.
- [R9-21] The fade ends at that point. It starts fade-length earlier, or immediately if less time remains.
- [R9-22] Then playback pauses, the position is saved for long-track memory and resume, and playWhenReady is cleared so no auto-resume (§17) follows.
- [R9-23] While the timer is armed with finish-current-track, nothing is pre-opened and no crossfade starts (§9.3). Expiry during count-in pauses without starting transport.

**Audio focus & interruptions.**
- [R9-24] Transient loss → pause. Transient loss with may-duck → duck (default, level −12 dB) or pause, per the §19.12 Transient focus loss setting. Calls → pause, resume after (on). Mechanics are in §9.2.
- [R9-25] **Connect & resume precedence.** Device-rule fields are in §17.
  - Disconnect (BECOMING_NOISY or route change to the speaker) pauses immediately. Reconnect grace (15 s) holds the position as playback suppression (§9.2).
  - Auto-resume fires only when the same device reconnects within grace. After grace, playback stays paused and never auto-resumes.
  - Connect-autoplay is an opt-in per-device rule (§17), off by default. It starts only when nothing is playing and never interrupts current playback. When both auto-resume and autoplay could apply, auto-resume wins.
  - Call/focus resume resumes only playback that the interruption itself suppressed. A disconnect during the interruption hands control to the disconnect rule, so audio never resumes on the speaker.
  - Resume on launch restores paused and never counts as auto-resume.
  - Sleep-timer expiry suppresses all of these.
- [R9-26] **Headset/BT button remap:** single/double/triple/long → {play-pause, next, previous, jump-back, variant cycle, favorite, none}. Defaults: play-pause / next / previous / none.
  - Remap applies only to raw HEADSETHOOK / PLAY_PAUSE presses. The adapter overrides Media3's own media-button multi-tap handling.
  - Firmware-resolved NEXT/PREVIOUS keycodes pass through as next/previous.
  - Long-press may be claimed by the system assistant. A §19.12 info row states these limits.

**Library changes during playback (MUST).**
- [R9-27] Active lanes keep their file descriptors until the track ends. A rescan never alters the active lane set; matcher changes apply at the next song load.
- [R9-28] An IO error or disappearance of the current main marks it `missing` and advances with a snackbar. Under repeat-one it stops instead.
- [R9-29] The preparer and queue advance skip `missing` entries at prepare time. Missing songs stay hidden from browse.
- [R9-30] "Delete file" (§18.3): the confirmation lists the affected variants and stems. Delete removes the main file and its variant/stem rows only; instrumental and stem files remain and surface as Health orphans. It removes the song from the queue, keeps playlist_items by relPath, and keeps play_events/stats rows.
- [R9-31] All scans run as one unique WorkManager chain. A watcher quick scan uses KEEP while a full scan runs.

### 9.1 Session timeline contract (MUST)

The `Player` adapter (§2) publishes one Media3 timeline derived from the §9 model.
- [R9.1-01] **Composition.** H = 10 history items, the current item, the whole explicit queue, then the next K = 50 context items in play order. It is recomputed on any queue, context, shuffle or repeat change. The full context is never sent.
- [R9.1-02] **Identity.**
  - `MediaItemData` uid = `queue_items.id` for explicit or materialised entries, and `ctx:<contextId>:<ordinal>` for context look-ahead. Duplicate songs therefore never collide.
  - `mediaId` = songId; for cue children, the cue child's id.
- [R9.1-03] **Materialisation & cursor.** A context item becomes a `queue_items` row when it becomes current. The context cursor (last context ordinal played) is persisted. Auto-continue resumes from the cursor.
- [R9.1-04] **Navigation.** `seekTo(index)` on a context item jumps within the context, moves the cursor and keeps the explicit queue. `seekTo` on a history item replays it as a manual previous.
- [R9.1-05] **End state.** `hasNextMediaItem` is true whenever auto-continue or repeat will supply a next. `STATE_ENDED` is reported from the engine's end event, never guessed from position ≥ duration. It is reported only when the queue is exhausted with auto-continue off, or when the queue and context are both exhausted with repeat off.
- [R9.1-06] **Queue title** = "Playing from <context>".
- [R9.1-07] **Shuffle/repeat mapping.**
  - `shuffleModeEnabled` = shuffle ≠ off. Kotlin owns play order, and the timeline is published in play order.
  - A remote shuffle-on applies the §19.3 Shuffle mode default and keeps Play-Next items. Shuffle-off restores context order from the current item.
  - Repeat OFF/ONE/ALL ↔ off/one/queue.
- [R9.1-08] **Serialization.**
  - One single-threaded FIFO actor applies every transport mutation and engine event.
  - Media3 command handlers return futures that complete when the resulting state is published.
  - User commands override inaudible automatic transitions. Five nexts within 50 ms advance five items.
- [R9.1-09] Variant/stem swaps are session-invisible: same uid, mediaId and metadata, and no item transition (§8.4, §10).
- [R9.1-10] Media3 version is pinned per §2 (≥ 1.5.1; re-pin at M2).

### 9.2 Player adapter system duties (MUST)

Media3 performs these only for ExoPlayer, so the adapter owns them:
- [R9.2-01] (a) The mediaPlayback FGS is running before any `requestAudioFocus` call.
- [R9.2-02] (b) LOSS_TRANSIENT pauses. LOSS_TRANSIENT_CAN_DUCK ducks or pauses per §19.12. `setWillPauseWhenDucked(true)` is set so the platform never auto-ducks, and the Duck level is applied as engine output gain (§8.1).
- [R9.2-03] (c) During calls, transient loss and the reconnect grace, the adapter reports `playWhenReady = true` with a playback-suppression reason, never paused. `MediaSessionService` therefore keeps the FGS through interruptions of up to 10 min.
- [R9.2-04] (d) `ACTION_AUDIO_BECOMING_NOISY` pauses playback before the §8.6 route-change rebuild reopens the stream.
- [R9.2-05] (e) Media3's `MediaButtonReceiver` is declared in the manifest. `onPlaybackResumption` restores the last queue and position for system media controls and Bluetooth PLAY when the process is dead.

### 9.3 Next-track resolution (MUST)

Kotlin side; the engine side, with its single incoming slot shared by gapless, crossfade and variant swap, is in §8.3c.
- [R9.3-01] The queue owns next(). It pushes {uri or lane set, play window, per-track params (trim, RG, isolation, tempo/pitch), transition type, xfMs} to the engine whenever next() changes. The push happens no later than max(10 s, xf + 2 s) before the boundary.
- [R9.3-02] Any change to next() atomically replaces or cancels the pending next. This is the single trigger list; §8.3c and §21.3 R21.3-16 reference it. Triggers:
  - queue edit, Play Next / Add to Queue;
  - shuffle on/off or mode change, repeat change;
  - variant mode change, missing-variant setting change;
  - auto-continue resolution (auto-continued items are pre-opened like explicit ones);
  - seek out of the window, loop activation, trainer start;
  - arming the sleep timer with finish-current-track.
  Once a crossfade is audible it is committed.
- [R9.3-03] Repeat-one: next() = current, a seamless loop with no crossfade. Active loop, trainer run, or a sleep timer armed with finish-current-track: no pre-open.
- [R9.3-04] Stems mode pre-opens the next song's full lane set (N lanes) in the current variant mode. A variant swap inside the window re-pushes next() in the new mode.

### 9.4 State restoration

| Item | Persists | Rule |
|---|---|---|
| Explicit queue | yes (Persistent queue on) | `queue_items`, written on every edit |
| Context | yes | type / id / shuffle seed / cursor, never the expanded list |
| Position | yes | [R9.4-01] checkpoint every 5 s while playing and on pause, stop, background |
| Shuffle / repeat / variant mode | yes | |
| Anti-repeat history | no | session-scoped |
| Active loop, trainer run, count-in, sleep timer | no | |
| PRIVATE items | per §16 | |

---

## 10. Variants & stems behavior

**Global mode selector:**
- [R10-01] Main | Instrumental | Stems. Sticky until changed: it survives app restarts, and the startup setting defaults to resume last mode. **Not** per-song by default; per-song stickiness is expressed only through saved mixes (below).
- [R10-02] Variant cycle (headset, notification slot) order: Main → Instrumental → Stems, skipping unavailable modes.
- [R10-03] Inst and Stems modes always show the canonical song's art.

**Missing variant:**
- [R10-04] Play Main, with the pill's missing segment rendered disabled plus a small "unavailable" dot.
- [R10-05] Optional auto-skip-instead (default off). If a full pass over the queue and context finds no playable item in the selected mode, auto-skip pauses with a toast instead of looping.
- [R10-06] Cue children get variants only per §6 (same-track-count cue, matched by index). Otherwise this fallback applies.

**Switching edge cases.**
- [R10-07] A switch to a target shorter than the current position clamps, and the song advances as a natural end.
- [R10-08] A switch during a crossfade applies to the incoming track.
- [R10-09] A mode change re-pushes next() (§9.3).
- [R10-10] Variant and stem lanes open at their stored alignment offset (§4/§6) so swaps align in source time (§8.4).

**Indicator (ratified truth table).**
- [R10-11] A subtle badge appears in Now Playing, the mini-player and widgets when:

| Mode | Condition | Badge |
|---|---|---|
| Main | — | none |
| Instrumental | active | `INST` |
| Stems | every fader at 0 dB, no mute/solo, master 0 dB, no profile rule applied | none |
| Stems | any deviation from flat | `STEMS` |
| any | selected variant missing, fell back to Main | hollow dot on pill |

- [R10-12] "Profile rule applied" = at least one active-profile rule matched a stem that is present.
- [R10-13] The badge is never written into MediaSession metadata (title/subtitle), so it never reaches AVRCP, Auto, broadcasts or scrobblers (§16). On the system notification, mode is shown only by the variant-cycle slot's state icon when that slot is configured (§18.7).
- [R10-14] Pill segments, badges and availability dots carry content and state descriptions. No state is conveyed by colour alone.

**Mixer sheet:**
- [R10-15] Opened from the handle on the pill in Stems mode, as a bottom sheet. One row per stem: registry icon/color, name, fader (−∞…+6 dB), mute, solo (additive; exclusive mode optional). Plus master fader, live per-stem RMS meters, profile dropdown labelled **"Global profile (all songs)"**, Save Mix, Reset Flat.
- [R10-16] Meters follow the presentation clock (§8.3a) and are computed only while the mixer is visible.
- [R10-17] When the NP variant pill is hidden (§19.8), the mixer stays reachable from the NP overflow. In Practice, the same rows are embedded as the Mix tab (§18.5).

**Persistence layers (all three, ratified), precedence low→high:** flat default → **global stem profile** → **saved per-song mix** → **session tweaks**.
- [R10-18] **Global stem profile:** rules keyed by canonical stem name, e.g. "Drumless": Drums → mute. Absent stems are ignored. It applies across every song while active.
- [R10-19] **Saved per-song mix:** explicit Save only; never auto-saved, and not governed by practice memory (§11). It is restored whenever Stems mode becomes active for a song (on entering Stems, or on loading a song while in Stems) if "Enter-Stems state" = saved-else-flat, the default.
- [R10-20] **Session tweaks:** live fader moves, discarded on song change unless saved.
- [R10-21] **Merge (MUST).** Layers merge **per stem**: for each stem and for master, the top-most layer that defines a value wins.
- [R10-22] **Save Mix** stores only the deltas above the profile layer, (saved + tweaks) − profile. It is sparse, keyed per stem by canonicalName + rawName, and never bakes in profile rules.
- [R10-23] **Reset Flat** clears session tweaks and this song's saved mix only (SHOULD offer Undo). It never changes the active profile.
- [R10-24] "Always flat" bypasses the saved mix only; the active profile still applies.
- [R10-25] **Active profile:** none or one, held in the §19.2 setting "Global profile (all songs)" and persisted across restarts. The mixer dropdown writes the same setting.
- [R10-26] **Shared canonical names:** when several files in a set resolve to one canonical name, all their lanes play, profile rules apply to every lane sharing the name, and Health lists them as info. Saved-mix entries whose key no longer matches a present stem are ignored but kept until the next Save.

**Stem registry (fully user-customizable, ratified):**
- [R10-27] Canonical names with icon, color, display order and alias lists ("Vox"→Vocals). Ships pre-seeded with the htdemucs_6s set (Vocals, Drums, Bass, Guitar, Piano, Other) plus common extras (Keys, Synth, Strings, Brass, FX), all editable/deletable.
- [R10-28] Unknown names render with the generic appearance.
- [R10-29] Fader order: registry order (default) or file order.

---

## 11. Practice suite

Practice is a workspace route opened from Now Playing or the long-press menu (§18.5, Decision #2). §18.5 owns its layout (Decision #21): a fixed waveform, loop rail and transport, a tabbed panel whose Mix tab embeds the §10 mixer rows, side-by-side panes in landscape, expanded and tabletop postures, and Back closing the panel first. [R11-01] All practice UI state MUST survive rotation, fold/unfold and resize (§18.5).

**Practice state scope (Decision #5, A-003, A-128).**
- [R11-02] A session-scoped `practiceActive` flag MUST be set while the Practice workspace is open. It is held in memory only, never persisted, and never restored at launch.
- [R11-03] **Per-song practice memory default ON.** Tempo, pitch, formant setting and loop selection MUST auto-save on change. They MUST be restored only while `practiceActive` is true: on entering Practice for the current song, or on a song load while Practice is open.
- [R11-04] Outside Practice, a newly loaded song MUST play at 1.00× / 0 st with formant preserve at its §19.6 default and no active loop. Values changed in the current session stay on the current song until the song changes.
- [R11-05] Practice state MUST never be applied in Android Auto sessions. This covers restore, and `practiceActive` cannot be set from Auto.
- [R11-06] Restored loops MUST start inactive until tapped.
- [R11-07] A Now Playing chip "Practice settings active · Reset" MUST show whenever tempo, pitch or formant is non-default or a loop is active. Reset returns those values to default. Trim is excluded from the chip.
- [R11-08] Loops, markers, notes and BPM/time signature/downbeat MUST always persist, whether the memory toggle is on or off. With memory OFF, tempo, pitch, formant and loop selection are neither saved nor restored.
- [R11-09] Per-song trim is an always-on listening level correction. It MUST persist and apply in every context (shuffle, playlists, Auto, BT autoplay), whatever the memory toggle and `practiceActive` say. The same value is edited from Practice and from the long-press "Gain trim" (§18.3).
- [R11-10] Saved stem mixes are governed solely by §10: they are restored on entering Stems, following the Enter-Stems state. Practice memory never saves or restores a mix.
- [R11-11] Practice memory is clearable per song. Clearing resets the auto-saved fields. Loops, markers and notes are deleted from their own controls.
- [R11-12] Practice playback MUST be flagged in `play_events` (`practice`, practiceMs, practiceTempoAvg; §4, §14 define a practice session), and it never scrobbles (§14).

| Tool | Spec |
|---|---|
| Tempo | [R11-13] 0.25–2.00×, pitch-locked, fine step 0.5%, reset chip |
| Pitch | [R11-14] ±12 semitones + cent fine-tune; formant preserve (default on) |
| Loops | [R11-15] Unlimited named/colored loops per song; A-B set from transport or waveform; ±10 ms nudge per endpoint (step configurable); loop count ∞ or N. [R11-16] Nudges and handle drags MUST keep A < B and never produce a loop shorter than the §8.7 minimum. [R11-17] When a finite count is exhausted, playback continues past B with the loop deactivated (A-133). Wrap mechanics are in §8.7. |
| Speed trainer | [R11-18] start %, increment, passes-per-step, target %, on-complete stop/continue. [R11-19] It MUST require an active loop and is disabled without one. "Continue" keeps looping at the target tempo. Trainer tempo is transient and never saved to practice memory. No count-in between passes (A-133). |
| Count-in | [R11-20] 0–4 bars (default 1) of metronome at current tempo. It MUST run only on a Play press on the Practice workspace transport. It never runs on headset, notification or Auto resume, seek, loop wrap, queue advance or between trainer passes. [R11-21] Beats MUST sit on the song grid (BPM + downbeat offset), extrapolated back from the start position, with the stretcher pre-rolled (§8.7). [R11-22] With no BPM, count-in MUST be disabled and a notice shown. [R11-23] Count-in MUST NOT turn the metronome on: no latch, so the metronome stays in its session state afterwards. |
| Metronome | [R11-24] sound set, accent pattern from editable time signature (default 4/4), volume, visual flash; phase-locked to stored BPM + downbeat offset. [R11-25] The enable is session state (off at session start) and MUST NOT be persisted per song. [R11-26] It is disabled until a BPM is known; there is no 120 BPM fallback. Clicks are scheduled from audible source time (§8.5). Placement after the music limiter with its own soft clipper and an independent level is set in §8.1 (Decision #18). [R11-27] The visual flash MUST be timed by the §8.3a presentation clock, delivered per §8.9 and capped at 3 flashes/s (§18.9). |
| BPM source | [R11-28] `practice_state.bpm` MUST seed from the scanned BPM tag (`songs.tagBpm`, §5: TBPM / Vorbis BPM / MP4 tmpo) when unset. Tap tempo overrides it (A-224). |
| Tap tempo | [R11-29] sets per-song BPM + downbeat phase; it stores them when "Tap-tempo saves BPM" is on, otherwise they apply for the session only. [R11-30] Tap wall times MUST be converted to audible source time via §8.3a before fitting, so the stored phase does not depend on the route. |
| Waveform | [R11-31] on-demand generation + LRU cache (default; cap 500 MB) or pre-generate on scan; zoomable seek; optional L/R split; loop regions and markers drawn on it. [R11-32] In Stems mode it shows the Main variant's peaks, or the stem sum when no Main file exists (A-145). |
| Markers | [R11-33] named, colored, tap-to-jump |
| Jump-back | [R11-34] button, default 5 s (1–60). [R11-35] It MUST subtract N s of source time, clamp at the current item's start (a cue child's region start) and never cross items. Inside an active loop it clamps to A. It never triggers count-in. While paused it seeks without resuming. It is exposed as Media3 seekBack, and its discontinuity handling follows §8 (A-235, Decision #18). |
| Channel isolation | [R11-36] L / R / both. "L" sends the left channel to both ears, and "R" does the same for the right (A-139 recommended semantics). It sits right after Σ lanes and trim (§8.1). |
| Per-song trim | [R11-37] ±15 dB, pre-RG in the chain; a listening correction per R11-09 |
| Notes | [R11-38] free text per song |

[R11-39] Waveform peak files MUST store 8-bit log-companded min/max pairs at 50 pairs/s. They live in the cache dir, keyed by source-file identity (§4 rootId+relPath) + mtime. Cue children window their source file's peaks and never generate their own (§5, A-074). [R11-40] When zoom exceeds 50 px/s, the visible window MUST be decoded on demand at ~1 kHz pairs, held in memory only and kept outside the cache cap, so ±10 ms loop editing has sub-nudge resolution (A-145).

---

## 12. EQ & reverb

**Parametric EQ:** [R12-01] up to 16 bands; per-band type peak / low-shelf / high-shelf / LP / HP / notch; 10 Hz–24 kHz; ±18 dB; Q 0.1–10; preamp −24 to +6 dB (a positive preamp shows a warning).
- [R12-02] Band centres MUST be clamped to ≤ 0.45 × engine rate at stream configure. Clamped bands are flagged in the editor, and their stored values are unchanged (A-225).
- [R12-03] Biquads in transposed direct form II, float64 coefficient computation, smoothed parameter interpolation. Peak and shelf coefficients MUST use a Nyquist-matched design, not plain bilinear. Filter state MUST be float64 for bands below 40 Hz at engine rates ≥ 88.2 kHz (A-225).
- [R12-04] UI: draggable curve editor + numeric entry/band list, A/B compare, optional live spectrum overlay. Presets: save/load, import/export `.wseq` (JSON).
- [R12-05] **AutoEq / Equalizer APO import** (A-090):
  - PK maps to peak, LSC to low-shelf and HSC to high-shelf (RBJ-cookbook shelf with Q; Fc as given).
  - LP/HP/LPQ/HPQ/NO map to LP/HP/notch where the parameters map.
  - OFF lines are ignored. `Filter:` is accepted with or without an index. CRLF and a BOM are accepted.
  - The import MUST be rejected, with a list of the offending lines, when any ON line has an unsupported type or an out-of-range value, or when there are more than 16 ON filters. A file is never partially applied, because the preamp depends on the full filter set.
- [R12-06] Bindable to output profiles. §21.3 tests:
  - each band type's response matches its analog prototype within ±0.1 dB up to 0.45 × fs;
  - the HD 650 AutoEq fixture matches an independent analog-prototype evaluation within ±0.2 dB from 20 Hz to 16 kHz at 48 kHz.

**Reverb:** [R12-07] Dattorro plate topology, defined at reference rate 29,761 Hz and in physical units (A-086, A-087, Decision #27). Default off; per-profile bindable.

| Param | Unit / range | Mapping |
|---|---|---|
| Decay | RT60 at 1 kHz, 0.1–10 s | g = 10^(−1.5 · T_half(size) / RT60), where T_half(size) = size × T_half(1.0) and T_half(1.0) ≈ 0.36 s (one tank half at 29,761 Hz) |
| Size | 0.3–1.5, default 1.0 | scales every diffuser and tank length |
| Pre-delay | 0–200 ms | — |
| Damping | HF cutoff 1–20 kHz | coefficient exp(−2π·fc/fs). Legacy stored 0–1 values migrate as fc = 20 kHz × 0.05^d |
| Diffusion | 0–100% | scales input diffusion 1/2 linearly up to 0.75 / 0.625. Decay diffusion is fixed at 0.70 / 0.50 |
| Wet, Dry | independent linear levels 0–1, shown in dB (dry default 1.0) | no crossfade law |
| Wet low-cut | 20–1000 Hz | — |

- [R12-08] At engine rate fs, every delay and allpass length MUST be round(L × size × fs / 29761). The modulation excursion is fixed at 0.54 ms and the rate at 1.0 Hz, read with fractional-delay interpolation. Input bandwidth is a fixed 18 kHz cutoff, clamped to 0.45 × fs.
- [R12-09] The shortest audible tail depends on Size, because the first tank delays sound before any decay applies. Decay is not clamped to that floor, and this is documented in the editor info.
- [R12-10] All reverb buffers (200 ms pre-delay, diffusers, tank) MUST be preallocated in Configure for size 1.5 at the engine's maximum rate, or rebuilt off the audio thread at stream open. The callback never allocates.
- [R12-11] The wet path MUST be normalized so that pink-noise wet RMS ≤ dry RMS at wet = dry = 1 for every built-in preset.
- [R12-12] Built-in presets are read-only, and their values are frozen once ratified. Values are provisional until the §21.3 IR test is tuned:

| Preset | Size | Decay s | Pre-delay ms | Damping kHz | Diffusion % | Wet | Dry | Low-cut Hz |
|---|---|---|---|---|---|---|---|---|
| Room | 0.5 | 0.45 | 8 | 3.9 | 55 | 0.18 | 1.0 | 100 |
| Studio | 0.7 | 0.9 | 15 | 5.2 | 65 | 0.20 | 1.0 | 80 |
| Hall | 1.2 | 2.2 | 30 | 6.0 | 75 | 0.28 | 1.0 | 70 |
| Plate | 1.0 | 1.6 | 12 | 7.0 | 80 | 0.30 | 1.0 | 90 |
| Cathedral | 1.5 | 5.5 | 45 | 4.5 | 85 | 0.35 | 0.95 | 60 |

- [R12-13] Editing a built-in creates an unbindable Custom state. "Save as" makes a named, bindable user preset, and user presets can be renamed and deleted. Deleting a bound preset unbinds it, so the profile follows global (A-211). EQ presets follow the same rule.
- [R12-14] §21.3 tests (A-086, A-087):
  - each built-in preset's impulse response matches the table;
  - across 44.1, 48, 96 and 192 kHz, T30-derived RT60 agrees within ±5% and the 1–8 kHz energy-decay curves agree within ±1 dB.

**Structural changes (A-216).** [R12-15] The following MUST crossfade between the old and new preallocated paths over 20 ms: EQ on/off, A/B, band add/remove, band type change, preset swap and profile swap. [R12-16] Reverb-off mutes the reverb input and keeps processing until the tail is below −90 dBFS. Reverb-on starts from cleared state. Pre-delay changes crossfade.

**Per-output profiles** (WIRED / SPEAKER / USB / each named BT device). [R12-17] There is one profile per deviceKey (Decision #3). Profiles and device rules are both stored as settings JSON (§4). Each profile binds:
- EQ preset, or unset = follow global;
- reverb preset, or unset = follow global;
- RG preamp offset;
- balance: linear attenuation of the opposite channel, 0 dB at centre;
- width: 1.0 = hard bypass;
- mono;
- limiter on/off, or null = follow global (§19.4 Limiter). Stored `true` migrates to null;
- latency calibration offset (default 0 ms, ±500 ms, applied to the §8.3a mapping; Decision #7);
- optional sample-rate override.

[R12-18] Profiles carry no volume. Per-device volume is `DeviceRule.volumePercent` of STREAM_MUSIC (§17), applied once per connect session (Decision #15, A-079). `OutputProfile.volumePreset` is dropped and migrated per §4.

**Profile resolution (MUST).**
- [R12-19] The route maps to its deviceKey through the §4 mapping table. A §17 `DeviceRule.profileKey` may redirect it to another device's profile; null means the route's own profile.
- [R12-20] A never-seen device gets a neutral profile in which every field follows global. Unknown `bt:<mac>` routes, and all BT routes while BLUETOOTH_CONNECT is denied, resolve to the shared neutral "Bluetooth (default)" profile.
- [R12-21] A bound EQ preset, reverb preset or non-null limiterOn in the active profile overrides the corresponding global toggle (§19.4, §19.5) while that route is active. The global toggles and the global preset apply wherever the profile field is unset.
- [R12-22] While a profile binds a user preset, EQ and reverb edits MUST write to that preset. When the field is unset, edits write to global state. A bound built-in forks to Custom per R12-13.
- [R12-23] Sample-rate precedence: profile override > global forced rate > match source. It is applied on every prepare, and the stream reopens only at a discontinuity (§8.6, Decision #17).
- [R12-24] The profile is auto-applied when a route change is confirmed active. DSP changes go through R12-15.

## 13. Visualizer

**Surfaces:** [R13-01] The visualizer MUST offer fullscreen (tap art in immersive) and ambient-on-Now-Playing modes, with an opacity slider for ambient. Ambient modes per §19.8: *Behind art* = rendered behind the album art at the §19.9 ambient opacity; *Full* = the visualizer replaces the art in the art zone, with art gestures unchanged (A-130, A-135). AMOLED-true-black friendly. [R13-02] Back exits fullscreen before any other dismissal. Insets and gesture exclusion follow the §18 window/gesture contract (A-114).

**Three preset families (ratified), each a parameterized GLES3 renderer:**
1. **Geometric**: symmetric polygon/line systems. Params: geometry family, symmetry order, rotation speed, line weight, glow.
2. **Particle Nebula**: GPU particle system. Params: count, gravity/drag/turbulence, attractors, emission-on-beat. [R13-03] Particle count MUST be clamped to a per-GPU-tier cap whatever the preset says (ES 3.0 has no compute; A-229).
3. **Psychedelic**: feedback framebuffer + kaleidoscope/warp shader + palette cycling (MilkDrop-adjacent, no scripting engine). [R13-04] Float render targets are used only when the needed extension is present. The fallback is RGBA8 feedback with dither (A-229).

**Preset = JSON (`.wsviz`), importable/exportable/shareable (MUST):** [R13-05] A preset holds family, family params, palette (fixed list or art-derived), FFT routing matrix (band ranges → size/speed/color/emission), beat sensitivity, bloom/trails and background. [R13-06] Presets are data only and never carry code. Import uses `ACTION_OPEN_DOCUMENT` as the primary path and is validated per §20 (size cap, non-finite numbers rejected, values clamped to registry ranges, unknown keys dropped). Export and share go through `ACTION_CREATE_DOCUMENT` or a cache-scoped FileProvider grant (A-118, A-155, A-230). [R13-07] Bundled presets per family + user presets. Auto-cycle (off, or an interval of 15 s–10 min, default 60 s when enabled) uses beat-reactive transitions (A-135). [R13-08] The art-derived palette reuses the §18.8 accent seed: extracted off-thread from the cached small art thumbnail, cached with the art, never re-extracted per frame (A-209, A-206).

**Audio input & sync:** [R13-09] Input is the §8.1 visualizer FFT tap: post-reverb, after the A/B crossfade sum, before the limiter, the metronome and output gain (§8.1 R8.1-07). The lock-free ring carries samples plus the engine frame index. The visualizer thread decimates to 48 kHz before the FFT, so bin resolution doesn't depend on the engine rate. FFT work never runs in the audio callback (A-143). [R13-10] Each frame renders the audio for its predicted present time via the §8.3a presentation clock, so visuals don't lead the audible output, Bluetooth included (A-006, Decision #7).

**Accessibility & photosensitivity (MUST, A-065):** [R13-11] Beat-reactive transitions, palette cycling and feedback flashes MUST NOT exceed 3 flashes/s in any mode or preset. [R13-12] When system animations are off or reduce-motion is on, the visualizer uses a bundled non-flashing preset, and auto-cycle and beat-reactive transitions are suppressed. [R13-13] A one-time photosensitivity notice is shown before the first Psychedelic preset runs.

**Performance:** FPS cap (default 60), resolution scale, battery-saver behavior (Reduce / Off). No node editor in v1 (ratified out of scope).
- [R13-14] **Reduce** = FPS cap 30 and resolution scale 50% (A-135).
- [R13-15] **Thermal auto-fallback** (API 29+, `PowerManager` thermal status): SEVERE or higher → Reduce. CRITICAL or higher → visualizer off, art shown. Restore once status falls below MODERATE (hysteresis). [R13-16] Below API 29 (minSdk 26), a frame-time governor stands in: p95 frame time above the cap's budget for 5 s → Reduce, and restore after 30 s within budget (A-229).
- [R13-17] **Acceptance (M4 gate, Decision #8 / A-001):** p95 frame time per family at the default resolution scale holds the FPS cap on the §21.5 reference device (owner's daily Android 17 phone), measured with thermal auto-fallback **disabled** so fallback can't mask a miss. Budgets for other device tiers are provisional. Re-run at every later milestone.

---

## 14. Stats & scrobbling

**Counting rule:** [R14-01] A play counts (`completed` = true) when `msListenedSource` ≥ 50% of the song's duration **or** ≥ 4 minutes. Both thresholds are editable (§19.11; 1–100%, 1–30 min). [R14-02] `completed` is evaluated when the row is closed, under the threshold in force at that time. A threshold edit applies to events recorded after the change. Stored rows and rollups are not re-evaluated. [R14-03] Skips log position (`skippedAtMs`). [R14-04] Plays from incognito sessions and of songs in effective-`PRIVATE` folders write **nothing**: no `play_events`, no `daily_stats` contribution, no scrobble-queue rows, no broadcasts, no milestones (unchanged; §16 owns the privacy surface). [R14-05] Folder `EXCL_STATS` is honored as defined below.

**Counting definitions (Decision #13, A-026, A-014):**
- [R14-06] **Two clocks.** `msListened` = wall-clock active playback time (what `ListenRecorder` measures). It drives "time listened" cards, the heatmap and the variant time split. `msListenedSource` = source time advanced during playback, seeks excluded. Loop wraps aren't seeks: each pass's advance counts. It drives the counting rule and scrobble eligibility.
- [R14-07] **Granularity.** One `play_events` row per song load. Loop wraps, trainer passes and variant switches stay in that row. A variant/stem swap never opens a new row, emits a broadcast or triggers a scrobble (A-191). Repeat-one writes one row per cycle.
- [R14-08] **Durability.** The row is inserted at load with a stable `eventUuid` and checkpointed about every 30 s and on pause. A row left open by process death keeps its last checkpoint and is closed with endReason STOP on the next start. `eventUuid` is also the merge/dedupe key for `.wsbak` restore (Decision #4).
- [R14-09] **End reason.** `endReason` ∈ {NATURAL, SKIP, STOP}. SKIP = a user-initiated advance (next, previous-to-other, queue jump, context change). **Skip, for analytics,** = endReason SKIP **and** not completed. Rollups and skip dashboards MUST use this definition, not the bare presence of `skippedAtMs`.
- [R14-10] **Per-variant time.** `msInst` and `msStems` hold wall-clock time in those modes. MAIN time = `msListened` − `msInst` − `msStems`. `variantMode` and `stemsAltered` record the state at row close.
- [R14-11] **Day boundary.** Each event stores `tzOffsetMin`. Event date = the local date at `startedAt` under that offset. Daily stats, streaks, heatmap and recaps use event dates, so travel never rewrites history.
- [R14-12] **Artist credit.** Each listed track artist (§4 `song_tag_values`, field artist, compared by the §5 normalized equality key) gets full play credit in top/distinct-artist stats (Decision #14, A-091). Albums use the §4 album identity (Decision #11).

**Practice capture (from M2; Decisions #13 and #5, A-014, A-003):**
- [R14-13] **Practice time** = wall-clock playback time during which any of these holds: the Practice workspace is open (`practiceActive`, §11), a loop is active, the speed trainer is running, tempo ≠ 1.00, or pitch ≠ 0.
- [R14-14] Each `play_events` row stores `practiceMs` (practice time in that load) and `practiceTempoAvg` (tempo time-weighted over practice time only; null when `practiceMs` = 0). `practice` (boolean) is stored as `practiceMs > 0`. No separate segments or session table.
- [R14-15] **Practice session** (dashboard unit) = a row with `practice` true. "Most-practiced" = Σ `practiceMs` per song per period. The **tempo-progression chart** = the weekly mean of `practiceTempoAvg`, weighted by `practiceMs`. Practice rows still count as plays when they meet the counting rule, but never scrobble.
- [R14-16] These fields are captured from M2, ahead of the M4 dashboards (§0 build-the-data-model rule). Scripted capture tests (loop, trainer ramp, mid-play variant switch, 0.5× stretch, repeat-one, process death) are §21.3 obligations.

**EXCL_STATS (Decision #13, A-040):** [R14-17] `play_events` rows are still written for songs in effective-`EXCL_STATS` folders. They are excluded **at query time** from dashboards, milestones, recaps and the play-count ordering inputs. Such songs never scrobble, and the outbound broadcast is suppressed for them. [R14-18] Toggling the flag is reversible and applies to all stored rows. Plays suppressed under the pre-v1.1 write-time behaviour no longer exist and can't be restored. The §19.11 info row and the `play_events` KDoc MUST state that a row no longer implies a countable play.

**Event capture (M2):** [R14-19] Capture follows §4 `play_events`, including the fields above plus variantMode, stemsAltered, tempo/pitch at play, output device and context.

**Rollups:** [R14-20] Rollups to `daily_stats` are keyed per (event date, songId) so the EXCL_STATS filter can be applied at query time. They run idempotently from a persisted watermark, so a Doze-delayed or repeated "nightly" job never double-counts (A-113). [R14-21] Dashboards union `daily_stats` with raw events after the watermark, so today's and this week's cards are current before the rollup runs (A-026). Heatmap, variant split, skip position, first plays and practice minutes come from `play_events` or the §4 rollup dimensions (A-227; §4 owns the schema).

**Dashboards (M4):**
- Overview cards (time listened, plays, distinct artists/albums) for today/week/month/year/all-time.
- 24×7 listening-clock heatmap.
- Top songs/artists/albums per period.
- Streaks: consecutive local days with ≥1 counted play.
- Milestone badges with optional notifications ("1,000th play of Bat Country").
- **Variant analytics:** time split Main/Inst/Stems; most-practiced songs by practice-session minutes; a per-song **tempo-progression chart** (the "getting faster" graph).
- Skip analytics: most-skipped, average skip position.
- Format/bitrate breakdown.
- Discovery feed: first plays this period.

[R14-22] **Monthly + yearly recap cards** are auto-generated, rendered offscreen (Compose → PNG) and shareable (default on). [R14-23] Recaps, milestones and their notifications exclude PRIVATE and EXCL_STATS songs (A-153). [R14-24] Retention forever. CSV/JSON export (credentials never included). Reset with confirmation.

**Scrobbling (ratified in):**
- [R14-25] **(a) Outbound now-playing/state broadcasts.** Compatible with the de-facto `com.android.music.metachanged` / `playstatechanged` pattern, plus app-namespaced actions. Action names are frozen identifiers from the app-identity constants (A-097). Read-only, feeds third-party scrobblers, default off. [R14-26] Never sent during incognito or for PRIVATE, HIDE_REMOTE or EXCL_STATS songs (Decision #12, A-120).
- [R14-27] **(b) Native ListenBrainz.** The user pastes a token, stored as a `secret` setting (A-016). Includes the recording MBID when §4 stores one (A-221).
- [R14-28] **(c) Last.fm.** User-supplied API key/secret. Connect uses `auth.getToken` → user approval in a browser / Custom Tab → `auth.getSession`. The app never asks for or handles a Last.fm password. The session key is stored as a `secret` setting. Required Last.fm attribution is shown with the connection (A-103). Present, but requires the user's own credentials.
- [R14-29] **Scrobble eligibility is fixed and not user-editable**, independent of the stats counting rule (Decision #13, A-055). A load scrobbles only when all of these hold:
  - duration > 30 s;
  - `msListenedSource` ≥ min(50% of duration, 4 min);
  - it is the first scrobble for that load (at most one per load; repeat-one cycles are separate loads);
  - `practiceMs` = 0;
  - not incognito, not PRIVATE, not EXCL_STATS;
  - MAIN only (`msInst` = `msStems` = 0), unless §19.11 "Scrobble instrumental/stems plays" (default off) is on.
  
  Cue children are songs (§5) and scrobble with their own metadata.
- [R14-30] Now-playing updates are fire-and-forget and never retried. Only eligible listens enter the offline queue, which retries and delivers each listen once, in order, across offline periods and process death. Queue retry is the only background network path in this section, and it exists only once the user has configured a service (§15).
- [R14-31] No inbound command API (ratified veto).

---

## 15. Metadata, lyrics, art, tag editor

**Providers (ratified; v1.1 inlines the provider decision record and drops the dangling "§31" citation, A-102).**
- [R15-01] Metadata/tags use MusicBrainz (keyless; disable-able via §19.10, which hides MusicBrainz candidates and CAA lookups in Fetch) and MAY use Discogs (personal token field). Art = Cover Art Archive (via release MBID, release-group fallback) + Discogs images.
- [R15-02] Every MusicBrainz request MUST send a compliant `App/Version (contact)` User-Agent. It is defined once from the AppIdentity constants plus BuildConfig `versionName`, with a project contact URL or mailbox (not a personal one, never a placeholder). LRCLIB requests send the same UA.
- [R15-03] Lyrics = **LRCLIB** (keyless, synced `.lrc`, the default and only keyless source), then **Musixmatch** (user-supplied API key, second source). Genius is removed: no key, no scraping, no link-out (owner, decision #9).
- [R15-04] Musixmatch lyrics MUST follow its current API terms. They are shown with the required copyright/tracking attribution, labelled "partial" when the tier returns partial text, and never written to a `.lrc` sidecar, embedded tags, `.wsbak` or exports. DB caching is allowed only as far as the terms permit. The terms are verified and recorded in `docs/build-notes.md` before M2 sign-off.
- [R15-05] Provider credentials (Discogs token, Musixmatch key) are `secret` settings per §4 (A-016). They are Keystore-encrypted and never appear in JSON export, `.wsbak`, logs, settings-search previews or Android Auto Backup. A backup records only "credential present", and the credential is re-entered after restore.

**Network conduct.**
- [R15-06] All network fetches MUST be user-initiated. There are two documented exceptions: when Auto-fetch lyrics is enabled, lyrics are fetched for the now-playing song only, rate-limited (turning the setting on counts as user initiation); and, once the user has configured a scrobbling service, now-playing updates and scrobble-queue delivery (§14 R14-30). No background scraping.
- [R15-07] Auto-fetch MUST NOT run for PRIVATE-folder songs or during an incognito session.
- [R15-08] All provider traffic MUST be HTTPS, with cleartext disabled app-wide. Tokens go in Authorization headers (or the provider-mandated parameter) and are never logged.
- [R15-09] All providers MUST share one online client. It applies per-provider limiters (MusicBrainz serial, ≤1 req/s app-wide), honours 503/429 `Retry-After` with jittered backoff, and never fans requests out in parallel. Discogs ToS is verified before M2 sign-off.

**Identifiers.** [R15-10] The scan SHOULD read the standard Picard MBID keys (recording, track, release, release-group, artist) and the Discogs release ID into nullable `songs` columns (§4). Fetch and CAA use `mbReleaseId` first, and IDs applied through Fetch are stored. The editor shows MBIDs read-only.

**Lyrics.**
- [R15-11] Priority (re-ratified v1.1, decision #24): user-fetched/selected (sidecar or DB) > embedded synced > `.lrc` sidecar > embedded unsynced > cached online. The choice is re-evaluated whenever a source's mtime changes, so a cached row is never sticky. Lyrics follow the canonical song across variants.
- Fetch = manual per-song button. Auto-fetch defaults to off (R15-06).
- [R15-12] Fetched synced lyrics (LRCLIB) are saved as a sidecar next to the file via SAF (default on). Read-only storage falls back to DB-only. Musixmatch results are never saved as sidecars (R15-04). An existing `.lrc` MUST NOT be overwritten without confirmation.
- Synced line highlighting, tap-line-to-seek, per-song offset, font size. Sync is line-level: enhanced (word-level) LRC is parsed but rendered line-level.
- [R15-13] Lyrics sync MUST use the §8.3a presentation-clock mapping to audible source time (A-005, A-006, decision #7). This keeps highlighting correct under time-stretch and on high-latency routes. The current-line index is derived state that changes only at line boundaries (§8.9).
- **Lyrics files.** [R15-14] Sidecar = `<basename>.lrc`, matched case-insensitively. `<basename>.txt` = unsynced. A line with several timestamps becomes one entry per timestamp, stable-sorted. `[offset:]` is applied per LRC convention and added to the per-song offset. A cue child uses `<image>.<NN>.lrc` when present; otherwise it uses the album image's lyrics with an implicit offset of −cueStartMs (§5).
- [R15-15] `.lrc` text is decoded with the §5 legacy-encoding rule (R15-26).

**Album art.**
- [R15-16] Precedence (re-ratified v1.1, decision #24): user-assigned > embedded > named folder image > other folder image.
- [R15-17] Embedded: prefer the front cover (picture type 3), then Other (0), then the first picture that is neither an icon nor a back cover. MP4 uses the first `covr`. Undecodable art falls to the next tier and raises a Library Health item.
- [R15-18] Folder selection (A-080):
  - Candidates are jpg/jpeg/png/webp, matched case-insensitively. Dotfiles (including AppleDouble `._*`) are excluded, as are stems matching `back|cd|disc|inlay|tray|booklet|matrix|AlbumArtSmall|AlbumArt_.*_Small` ([RA-07]).
  - Named tier: stem in the ordered list cover, folder, front, albumart, album. Ties break by list order, then extension order (jpg, jpeg, png, webp), then name.
  - Other tier: largest pixel area (read from the image header only); ties break by name.
  - Scope: the song's folder first. Its parent is searched only when the song folder matches the Appendix A disc-folder pattern ([RA-05]) or holds no candidates. Images in a library root folder are never used.
- [R15-19] Online art is fetched only from the tag editor (candidate picker from CAA/Discogs).
- **Art cache.** [R15-20] The art cache is derived and regenerable.
  - Key: content hash of the source image bytes plus size tier (`songs.artKey`), one entry per unique image.
  - Generation: thumbnails come from a resumable, low-priority job that runs after the scan commits. On a cache miss they generate on demand, visible items first.
  - Storage: `noBackupFilesDir/art`, excluded from Auto Backup, fixed 300 MB LRU (no setting).
  - Invalidation: quick scan diffs each folder's image set (name, size, mtime) and re-resolves affected songs. Tag-editor art writes re-resolve the song or folder.
  - "Clear art cache" empties the disk and memory caches but keeps `artSource`/`artKey`, and art regenerates lazily.
- **Art write.** Art write mode: embed (default) or write `cover.jpg`.
  - [R15-21] Fetched art MUST be normalized before any write. Prefer the CAA 1200 px thumbnail; otherwise downscale the longest side to ≤1200 px and encode JPEG at q90. Reject the result if it still exceeds 2 MB.
  - [R15-22] Embed replaces front-cover pictures only. It applies to the edited track, plus an optional per-action "Apply to folder" (default off).
  - [R15-23] `cover.jpg` mode: if the file exists, confirm, keep a recoverable copy, then overwrite with mode `"wt"`. Never `createDocument` over an existing name. If other named-tier files exist, ask which one to replace. Warn when tracks in the folder carry embedded art that would shadow the new file, and offer to apply the art to all of them. Always write JPEG bytes. On read-only storage, fall back to DB-stored user-assigned art.

**Tag reading (consumed from §4/§5, decision #14).**
- [R15-24] Multi-value tags: artist, album artist, genre and composer are read as ordered lists into `song_tag_values(songId, field, ordinal, value)`.
  - The scalar columns stay as `'; '`-joined display strings.
  - Until TagLib PropertyMap lands, each field is a single-element list.
  - Split only on NUL or repeated fields. `/` never splits, except in numeric TRCK/TPOS. `feat.` and `;`-joined strings are never split.
  - Numeric ID3 genres map through the ID3v1 table.
  - FTS and the §7 tiers match each value separately. Each listed artist gets full play credit (§14).
- [R15-25] Ratings are read on scan:
  - Sources: POPM (TrackForge email first, then WMP, then the highest of the rest); Vorbis RATING/FMPS_RATING, with the scale inferred from the value (≤1.0 fraction, ≤5 stars, ≤10 half-stars, ≤100 percent); MP4 freeform `----:com.apple.iTunes:RATING`. Never `rtng`.
  - Values map to 0–10 (half-stars; 0 = unrated) through the R15-25 table below. Rounding is half-up; results are clamped to 0–10.
  - `songs` gains `ratingSource {TAG, USER}` and `ratingUpdatedAt`. Migration seeds rating > 0 as USER, else TAG.
  - Scans change a rating only while it is TAG; an in-app edit sets USER. Half-star input is kept.

  **R15-25 rating table**

  | Source convention | Raw value / range | TrackForge 0–10 |
  |---|---|---|
  | Any convention | absent, or 0 | 0 (unrated) |
  | POPM, TrackForge email frame (read) | byte 1–255 | round(byte × 10 / 255), min 1 |
  | POPM, TrackForge email frame (write-back, R15-35) | rating r = 1–10 | byte = round(r × 25.5) (lossless round-trip, half-stars kept) |
  | POPM, WMP frame and any other email (read) | byte 1–31 / 32–95 / 96–159 / 160–223 / 224–255 | 2 / 4 / 6 / 8 / 10 |
  | POPM, WMP frame (write-back byte table, R15-35) | rating r = 1–2 / 3–4 / 5–6 / 7–8 / 9–10 | byte 1 / 64 / 128 / 196 / 255 (half-stars round up to the next full star; the exact value is kept in the TrackForge frame) |
  | Vorbis RATING / FMPS_RATING, MP4 freeform RATING: fraction | v ≤ 1.0 | round(v × 10) |
  | same: stars | 1.0 < v ≤ 5 | round(v × 2) |
  | same: half-stars | 5 < v ≤ 10 | round(v) |
  | same: percent | 10 < v ≤ 100 | round(v / 10) |
  | Vorbis RATING (write-back, R15-35) | rating r = 0–10 | r × 10 (0–100 scale) |
  | Anything else (non-numeric, > 100, negative) | — | ignored (rating unchanged) |

- [R15-26] Encoding: declared UTF-8/UTF-16 is decoded as declared. Legacy sources (ID3v1, ID3v2 `$00`, RIFF INFO, `.cue`, `.lrc`) go through three steps: valid UTF-8 first; otherwise `android.icu` CharsetDetector over all of the file's or album's legacy strings together; below the confidence threshold, the §19.10 Legacy text encoding setting (default Auto).
- [R15-27] Track and disc numbers parse from `n/N`, total fields and MP4 pairs; a non-numeric or 0 value becomes null. The full release date is kept and the year is derived from it (§4).

**Tag editor (ratified: simple, single-song, long-press menu).**
- Fields: title, artist(s), album, album artist(s), track/total, disc/total, date, genre(s), composer(s), comment, art. List fields use chip input.
- A **Fetch** button queries MusicBrainz/Discogs and shows tag and art candidates to apply.
- Writes go through TagLib: ID3v2.4 by default (v2.3 option), Vorbis comments, MP4 atoms, APE as appropriate. [R15-28] Lists are written natively (ID3v2.4 NUL-separated). The ID3v2.3 list format is recorded in `docs/build-notes.md` until ratified.
- [R15-29] Lossless editing: open-and-save with no edits MUST change no tag value. Editing one field MUST leave every other value unchanged: lists, totals, full dates, sort tags, MBIDs, POPM play counters and extra pictures (§21.3 tag-read corpus).
- [R15-30] Safe write path (A-031). Open the document `rw`, never truncating. If the new tag fits the existing padding, write in place. Otherwise write a full copy to a sibling temp document, verify it (re-read the tags; check the FLAC STREAMINFO MD5 or run an audio-frame hash/decode probe), then replace the original. Rescan the file immediately after the write. A write to the file now playing is deferred until it stops, or its lane reopens at the same position. On read-only roots the editor is read-only, with an explanation.
- [R15-31] Tag backup is unconditional (A-126). Before the first write to any file (tag edit, art embed or rating write-back), every tag block is saved as a structured PropertyMap plus pictures in a file at `noBackupFilesDir/tag-backups/<uuid>.bin`. The `tag_backups` row holds metadata only, keyed by file identity (rootId + relPath), not songId (A-060). The editor has a restore action, which uses the same safe write path. Tag backups are a §19.14 `.wsbak` component.
- [R15-32] Cue children are read-only in the editor until cue editing is supported. An edit MUST NOT rewrite the album image's tags (A-066).
- [R15-33] Until TagLib is vendored, the interim extractor and DB-only saves are logged in build notes with an exit criterion. The editor labels saves "Library only, file unchanged" (A-177).
- [R15-34] The editor MUST warn before re-encoding text that came from an encoding guess (R15-26).
- Rating write-back defaults to off. [R15-35] When on, it writes the TrackForge POPM email frame and the WMP frame (WMP byte table, R15-25 table), preserving play counters, plus Vorbis RATING on a 0–100 scale.
- No batch editor in v1.

---

## 16. Privacy system

**Threat model (A-156).** PRIVATE hides content from brief device borrowers and from TrackForge's own external surfaces. It does not hide files from other apps, MediaStore or file access, and it does not encrypt. TrackForge never writes `.nomedia` for PRIVATE folders. This paragraph is shown as an info row in §19.13.

- [R16-01] Flag resolution: effective flag = the folder's own bit, OR the flag with recursion set on any ancestor. A descendant cannot clear an inherited flag. A new folder under a relPath with a PRIVATE ancestor rule inherits it, so the rule fails closed (§4 `folder_rules`, decision #12).
- [R16-02] `PRIVATE` folders MUST be invisible everywhere until revealed: browse, search, stats, playlist views, m3u8 export, Library Health, song Info, Folder Rules lists, settings folder pickers, widgets, Auto and Bluetooth metadata.
- **Reveal.** The default reveal method is a session toggle on the Music folders (Roots) screen (§19.1) and the matching §19.13 row (decision #2). An optional Biometric/PIN gate is available.
- [R16-03] Reveal state machine: reveal is held in memory only. It ends on any of: process start; the user's Hide action; screen off (when Auto-hide on screen off is on, the default); the Reveal duration timeout; removal of the last UI task from recents. "App close" means that task removal or process death.
- [R16-04] When reveal ends:
  - a playing private item keeps playing with generic metadata (R16-10);
  - private items are removed from the upcoming in-memory queue;
  - the persisted queue and resume state MUST never contain private items;
  - a private context is never recorded as the Resume, launcher-shortcut, autoplay "last context" or long-track source;
  - the notification, widgets and mini-player refresh immediately.
- [R16-05] Biometric/PIN gate = androidx.biometric `BiometricPrompt`, accepting a biometric or the device screen-lock credential. There is no app-specific PIN. Authenticators by API level (A-059):
  - API 30+: `BIOMETRIC_STRONG | DEVICE_CREDENTIAL`.
  - API 28–29: biometric, falling back to `KeyguardManager.createConfirmDeviceCredentialIntent`.
  - API 26–27: fingerprint or the KeyguardManager credential.
  
  `canAuthenticate` is checked before showing the prompt. Reveal state is set only from the success callback.
- [R16-06] The gate fails closed. Without a secure lock screen, Biometric/PIN cannot be selected; the §19.13 row is disabled with an explanation. If a selected gate later becomes unavailable, reveal stays locked; it never opens silently.
- [R16-07] When the reveal method is Biometric/PIN, these actions MUST require a successful authentication (A-056):
  - changing any §19.13 setting;
  - adding or removing a PRIVATE flag;
  - viewing the private-folder list;
  - exporting a backup or settings file that contains private-scoped data;
  - restoring any component that alters privacy settings or folder flags.
- **Incognito.** While private content is revealed, an **incognito listening session** auto-enables (default on, toggleable). This is the "review while alone" mode. A manual incognito toggle also exists independently. It persists across restarts (ratifies the code) and shows an indicator on Now Playing and the mini-player. Auto-incognito ends with reveal.
- [R16-08] Incognito suppresses (A-157):

| Persisted artifact | During incognito |
|---|---|
| `play_events`, `daily_stats`, milestones, recaps | not written |
| Scrobble queue, ListenBrainz/Last.fm now-playing, outbound broadcasts | not written / not sent |
| Recently played / history, recent searches | not updated |
| Resume, last context, launcher Resume/last-playlist sources, autoplay last-context source | not updated |
| Long-track position memory, practice-memory writes | not written |
| Queue persistence | continues; private items stripped (R16-04) |
| Favorites, ratings, tag edits, playlists (explicit user edits) | written normally |

- [R16-09] Recaps, milestones and milestone notifications MUST never include PRIVATE songs. Playlist views and m3u8 exports omit PRIVATE songs unless revealed (A-153).
- **System surfaces (ratified strict redaction, decision #12).** [R16-10] Redaction happens in one place, the Player adapter's metadata mapping. Generic metadata = app-name title, no artist, album or art.

| Surface | PRIVATE, unrevealed | PRIVATE, revealed | HIDE_REMOTE |
|---|---|---|---|
| In-app browse, search, Now Playing, mini-player | hidden | shown | shown |
| Home-screen widgets (phone projection) | hidden / generic if still playing | shown | shown |
| Notification, lock screen (MediaSession) | generic | generic | generic |
| AVRCP / Auto / Wear now-playing, notification listeners | generic | generic | generic |
| Auto and AVRCP browse & search | omitted | omitted | omitted |
| Outbound now-playing broadcasts (§14) | suppressed | suppressed | suppressed |

- [R16-11] Private and HIDE_REMOTE content is **never** exposed to Android Auto or Bluetooth browse or search, even while revealed (§17.1 caller trust).
- [R16-12] Recents (A-119): while revealed, the recents snapshot is suppressed automatically, using `setRecentsScreenshotEnabled(false)` on API 33+ and `FLAG_SECURE` below. The "Hide in recents screen" toggle (default off) applies this at all times. Screenshot blocking (`FLAG_SECURE` on every API) is a separate "Block screenshots" toggle (default off).
- [R16-13] Exported logs replace PRIVATE paths and titles with hashed placeholders (§19.15).
- Verification: §21.3 private-leak matrix, gated at M2 (A-009, A-057).

---

## 17. Devices, automation, Android Auto

**Device keys.** [R17-01] deviceKey is derived from the `AudioDeviceInfo` type through a mapping table covering BT A2DP, LE Audio, hearing aids, wired, USB/USB-C headsets and HDMI. The key is `bt:<mac>` only when `BLUETOOTH_CONNECT` was granted through an in-context request, with rationale, from the rule editor; otherwise it is type + productName (decision #16). Wired and USB get the same rule set. An Android Auto projection is not a device-rule connect.

**Per-device rules** (each named BT device, plus Wired and USB):
- auto-resume on connect (on)
- autoplay-on-connect (off), with a start source: last context / playlist chosen in the rule / shuffle-all
- profile binding (null = the device's own profile, §12)
- volume preset (null, or 0–100 %)
- connect delay 0–5 s

Pause on disconnect (on), with a 15 s reconnect grace (position held).

- [R17-02] Pause on disconnect MUST act immediately, on `ACTION_AUDIO_BECOMING_NOISY` or a route change to the speaker. No audio leaks to the speaker during grace.
- [R17-03] During grace, the mediaPlayback FGS and MediaSession stay alive. The disconnect is modelled as playback suppression (`playWhenReady=true` plus a suppression reason), not as a pause. A user pause during grace cancels the pending resume.
- [R17-04] Auto-resume fires only when this device's own disconnect paused playback and the same deviceKey reconnects within grace (in-process only). After grace, playback stays paused and the session may stop; queue and position stay persisted per §9. A later reconnect MUST NOT auto-resume. Resume after an audio-focus loss or a call is governed by the §19.12 interruption toggles, not by this rule.
- [R17-05] Autoplay-on-connect is opt-in per device and **off by default** (owner, decision #16).
  - Enabling it in the rule editor creates a CompanionDeviceManager association for that device. This needs the CDM permissions and `REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND`.
  - It fires on the CDM device-present event, including after process death, but only when nothing is playing and auto-resume did not apply. It MUST NOT interrupt current playback. Auto-resume takes precedence.
  - Start source:
    - last context: never a private context, and not updated during incognito;
    - playlist: the `playlistId` chosen in the rule; if that playlist is missing, nothing plays and a notice is shown;
    - shuffle-all: honours `EXCL_SHUFFLE` (§9, decision #23).
  - The editor states that Android 17 may still silence audio started this way (CDM starts are not WIU-exempt). Any failure is logged, never thrown silently.
- **Volume preset (decision #15).** [R17-06] STREAM_MUSIC owns user loudness. The app has no in-app volume control, and §8.1 output gain is unity and never user-facing. `DeviceRule.volumePercent` (percent of `getStreamMaxVolume` for the route; null = leave as is) is the only volume preset in the app; output profiles carry none (§12).
  - It applies once per connect session, after the device is confirmed as the active STREAM_MUSIC route and before un-pause.
  - It is never applied within reconnect grace, after the user adjusted volume this session, above a level the system has reduced for hearing safety, when `isVolumeFixed`, or under Auto projection.
  - Where the platform would ignore it (API 37 without WIU), it is skipped and logged, with no engine-gain fallback.
  - The rule editor offers "Capture current volume".
  - Migration: a non-null `OutputProfile.volumePreset` is copied ×100 into the matching rule when that rule's percent is null, then the field is removed.
- [R17-07] The Media3 adapter declares `PLAYBACK_TYPE_LOCAL` and `USAGE_MEDIA`/`CONTENT_TYPE_MUSIC`. Device-volume commands delegate to STREAM_MUSIC. `COMMAND_SET_VOLUME` is not advertised.

### 17.1 Android Auto (M2, ratified)
Media3 `MediaLibraryService`. The browse tree is a configurable tab subset (default Artists/Albums/Playlists/Songs). Folder `HIDE_REMOTE` and `PRIVATE` flags are always honoured.
- [R17.1-01] Caller trust (A-154): every browse, search and play call carries a `QueryContext {LOCAL_UI, REMOTE(controller)}`. REMOTE = any controller other than the app itself, and it always excludes PRIVATE and HIDE_REMOTE, even while revealed. Accepted controllers: the app itself, system/Bluetooth, signature-verified Auto/Wear/Assistant, and transport-only notification-listener controllers. All others are rejected.
- [R17.1-02] Session metadata follows the §16 surface table.
- [R17.1-03] Auto voice and search map to the §7 ranker in REMOTE context; a voice play starts the ranked results as a SEARCH context. A browse-tap play uses the browse node's parent as its context, starting at the tapped item.
- [R17.1-04] Root tabs are clamped to the host's root-children hint. Large lists are paged or bucketed (A–Z); a full 50k-item list is never returned. Art is served through content-provider URIs. Explicit error states cover no roots, folder access lost and empty library (A-115).
- [R17.1-05] The variant pill is not surfaced on Auto, and the VARIANT_CYCLE custom command is never exposed to Auto controllers; the mode persists from the phone. Practice state (tempo, pitch, loops) is never applied in Auto sessions (A-003).
- [R17.1-06] M2 acceptance uses DHU quality checks (§21.4). The Play Auto opt-in is deferred until the first Play release; distribution is sideload for now.

**Launcher shortcuts (M2):** Shuffle All, Resume, Search, last playlist. [R17-08] Shortcuts are built with the app's own component and are non-exported where possible. Exported entry points accept only enumerated actions and IDs, validate extras, never accept media URIs and never resolve PRIVATE content (A-230). Resume and last playlist never point at a private context. **Widgets & notification:** §18.7.

---

## 18. UX specification

Subsection scheme (v1.1): §18.0 Setup · §18.0a Adaptive layout & state · §18.0b Insets, gestures & Back · §18.1–§18.8 as v1.0 · §18.9 Accessibility · §18.10 List data loading · §18.11 Localization & RTL. Every statement tagged [R18.x-nn] is MUST unless it says SHOULD.

### 18.0 First-run setup & empty states
[R18.0-01] When no enabled MAIN root exists, the app opens the Setup flow; it is skippable, and Settings §19.1 offers "Run setup again". Steps:
1. [R18.0-02] Welcome (one screen explaining MAIN / Instrumentals / Stems roots), then pick the main music folder(s) via SAF. Root validation follows §5/§19.1: nested MAIN roots and duplicate trees are refused at add time with an explanation; a variant root nested inside a MAIN root is accepted and silently skipped by MAIN scanning, with a warning chip on the Roots screen.
2. [R18.0-03] Optional Instrumentals / Stems step: a mirrored-tree diagram plus a dry-run match preview ("N matched / N orphans") computed before anything is committed. Skippable; variant roots can be added later in §19.1.
3. [R18.0-04] Scan runs with an in-app progress banner (count + current folder); browse destinations stay usable and fill in progressively during the scan.
4. [R18.0-05] Completion card: songs, instrumentals and stem sets matched, plus orphan count linking to Library Health.

[R18.0-06] Runtime permissions are requested in context with a one-line rationale, never at launch: POST_NOTIFICATIONS (API 33+) when a full scan, milestone or backup notice first needs it; BLUETOOTH_CONNECT (API 31+) when per-device rules are first opened; the battery-optimisation helper when opt-in connect-autoplay (§17) or scheduled backup (§19.14) is enabled. Denial degrades silently to the in-app equivalent (banner instead of notification; device keyed by type + product name).
[R18.0-07] Lost access: a root whose availability is PERMISSION_LOST or UNMOUNTED (§4/§5) shows a per-root banner "Folder access lost — Re-grant" on Library, Folders and the Roots screen; re-grant re-picks the tree and re-binds by relPath without losing user data.
[R18.0-08] Empty states, each with copy and a primary action: no roots (Library/Folders/Search/Playlists → "Pick music folder" → Setup); scan in progress (banner + partial results); root with zero audio (Roots row chip); empty queue (Queue screen, Now Playing, mini-player hidden, widgets → "Pick music folder" or "Shuffle all", Auto root → "Open TrackForge on your phone", Resume shortcut → opens Library); Search with no results (suggest clearing exclusion filters).

### 18.0a Adaptive layout & state
[R18.0a-01] Every window size and orientation is supported: no `screenOrientation`, `resizeableActivity=false` or aspect-ratio locks (they are ignored on sw600dp+ from targetSdk 36, opt-out removed at 37). This replaces v1.0's "portrait-first".
[R18.0a-02] Layout follows Material 3 window size classes (width):
- **Compact** (<600 dp): bottom NavigationBar; the §18.1–§18.7 phone layouts.
- **Medium** (600–839 dp): NavigationRail replaces the bottom bar; Library views, Folders and Playlists use list-detail.
- **Expanded** (≥840 dp): rail + list-detail + a persistent Now Playing/queue pane.
[R18.0a-03] On medium and expanded, the mixer (outside Practice) opens as a side sheet; the mini-player docks at the bottom of the content pane and is hidden while the persistent NP pane is visible. Height-compact windows (phone landscape) use the §18.4 two-pane NP; Practice is two-pane in landscape, medium/expanded and tabletop posture (§18.5).
[R18.0a-04] State: all UI state — open sheets, practice panel and tab, mixer, scroll positions, list-detail selection, visualizer preset and parameters — survives rotation, fold/unfold, split-screen and desktop-window resize (ViewModel + SavedStateHandle / rememberSaveable; no plain `remember` for user-visible state). The visualizer recreates its GL surface without resetting its state. Playback is service-owned and never interrupted by configuration change.
[R18.0a-05] Acceptance (feeds §21.4): M2 — compact, medium and expanded render on an sw600dp/foldable emulator; a posture change and a desktop-windowing resize keep playback, queue and browse position. M3 — practice and mixer state survive rotation and resize. M4 — visualizer state survives rotation and resize.

### 18.0b Insets, gestures & Back
[R18.0b-01] Edge-to-edge on all API levels: content draws behind system bars; controls are padded by `WindowInsets` (system bars, display cutout, IME). Lists scroll under the navigation bar with bottom content padding.
[R18.0b-02] Gesture-exclusion rects cover only the seekbar thumb track, waveform loop handles and mixer faders where they meet a screen edge, within the platform's 200 dp-per-edge budget; no other surface claims edge exclusions.
[R18.0b-03] Immersive (§18.4 art tap, §13 fullscreen visualizer): system bars hidden with transient swipe-to-reveal; Back or a tap exits immersive.
[R18.0b-04] Predictive back (`OnBackPressedDispatcher` / Compose `PredictiveBackHandler`, no `onBackPressed` overrides). Back dismisses the top-most layer, in this order: open dialog/menu → expanded practice panel (collapses to peek) → Practice (to Now Playing) → mixer/side sheet → immersive → lyrics overlay → Now Playing (minimizes to its browse context) → Queue / Settings screen → detail pane (to its list) → non-start Library view or destination (to Library's first view) → exit.
[R18.0b-05] Verified with gesture navigation on API 36+ (§21.3): no edge drag on seekbar or loop handles triggers Back; every row of the Back order is exercised.

### 18.1 Navigation
[R18.1-01] Single activity; stable primary navigation (ratified v1.1): **Library · Folders · Playlists · Search**. NavigationBar on compact widths, NavigationRail on medium/expanded (§18.0a).
[R18.1-02] Library contains reorderable, hideable **Artists · Albums · Songs** views (§19.8 Library views); at least one view remains available.
[R18.1-03] Legacy six-tab preferences remain stored: `ui.libraryTabs` is read as-is, `folders`, `playlists` and `queue` ids are ignored, and the stored value is never rewritten; Folders, Playlists and Queue do not compete in the library strip.
[R18.1-04] Queue and Settings are toolbar actions; Now Playing opens above the current browse context and minimizes back to it.
[R18.1-05] Folder browsing (the Folders destination, §18.2) is separate from Music folders source configuration (§19.1 Roots screen); root add/remove/reorder lives only in §19.1.
[R18.1-06] Search implements §7 in full, including grouped result sections.
[R18.1-07] Each Library view persists its own sort, density and grid columns; fast-scroll and format badges follow §19.8.
[R18.1-08] Playlists destination lists two built-in virtual lists (M2) pinned above user playlists: **Favorites** (songs.favorite = true) and **Recently played** (most recent play per song, newest first, from `play_events`). They are fixed queries with no rule builder; cannot be renamed, reordered, edited or deleted; honour folder exclusions, PRIVATE visibility (§16) and incognito (incognito sessions write no rows, so add nothing). Recently played supports Remove item (hides that song until its next play; `play_events` untouched) and Clear history (sets the `history.clearedBefore` watermark; `play_events` and stats stay intact).
[R18.1-09] Variant discovery: Songs and Search offer **Has instrumental** / **Has stems** filter chips; when Format badges is on, rows also show INST / STEMS glyphs.

Sort options — Artists: name/recently added/most played · Albums: name/artist/year/added/played · Songs: title/artist/album/added/duration/plays/rating · Folders: natural sort (numeric-aware) · Playlists: manual/name/updated (virtual lists always first).
[R18.1-10] Sort keys: the sort tag (TSOP/TSO2/TSOA/TSOT and equivalents) if present, else the display value; ICU collator for the device locale with numeric ordering; leading articles (The/A/An) ignored when §19.8 Ignore leading articles is on (default on). Secondary keys: Songs by album → album, disc, track; Songs by artist → artist, album, disc, track; Albums by artist → artist, year, album; songId (or albumId/artistId) is the final tie-break in every sort.

### 18.2 Browse screens
[R18.2-01] **Artist page:** header art + play/shuffle; album grid; a **Songs** section beneath for loose files directly in the artist folder (the ratified no-album layout). Album header and tile art follow §5 R5-48; artist art = the art of the artist's first album by sort order (§18.1 Albums sort, R18.1-10), else the most common artKey among the artist's loose songs, else the default placeholder.
[R18.2-02] **Album page:** art header, track list (per-track artists shown per compilationMode), disc groupings; order is disc, then track (nulls last), then natural-sort filename.
[R18.2-03] **Folders destination:** root tree of enabled MAIN roots (variant roots never appear); each row shows flag glyphs (labelled per §18.9). **Long-press any folder → folder menu:** Play · Shuffle · Add to queue · Add to playlist · Folder Rules…. **Folder Rules sheet:** full flag matrix (5 flags × recursive toggles) + tag-mask editor + compilation mode (Default / Auto / Always / Never; Default = §19.1 global), identical to and synced with Settings §19.1.
[R18.2-04] While private content is hidden, PRIVATE folders are absent from the Folders tree and from Folder Rules lists; when the §16 reveal method is Biometric/PIN, adding or removing the PRIVATE flag requires authentication first (fails closed).
[R18.2-05] **Playlist page:** header with Play · Shuffle · Add songs; overflow Rename · Duplicate · Export m3u8 · Delete (confirmed). Drag-reorder; swipe-remove with Undo; missing items shown greyed with Locate (§5). Virtual lists (§18.1) show only Play · Shuffle (Recently played adds Clear history, confirmed).
[R18.2-06] **Multi-select** in Songs, Album, Artist, Playlist and Search lists: bulk Play · Play next · Add to queue · Add to playlist · Remove (playlists only); a top bar shows the count and Select all.
[R18.2-07] **Queue screen** (toolbar action, §18.1), three sections:
- **Now playing.**
- **Up next:** explicit items with the Play-Next block visibly marked; drag-reorder; swipe-remove with Undo.
- **Continuing from <context>:** preview of upcoming context items in play order (shuffled order when shuffle is on). Removing one skips it for this pass; dragging one promotes it into Up next; tapping one jumps within the context and keeps Up next (§9.1).
[R18.2-08] Queue actions: jump-to-current, Clear up next (with Undo), Save queue as playlist; Move up / Move down are the accessible alternatives to drag. Missing entries show greyed and are skipped at prepare (§9).

### 18.3 Song long-press menu
[R18.3-01] Play next · Add to queue · Add to playlist · Go to artist / album · Variants… (shows availability, jumps to mode) · Practice (opens §18.5) · Select (enters §18.2 multi-select) · Edit tags · Stats (per-song page) · Gain trim (the §11 per-song trim) · Info (full tech + paths) · Delete file (SAF confirm).
[R18.3-02] Cue children: Edit tags opens read-only (§15 R15-32) until cue editing is supported; Delete reads "Delete album image (N tracks)…" and its confirm names the source file and N.
[R18.3-03] Delete file removes the main file only; stats rows are kept. The confirm lists the instrumental and stem files that will become Library Health orphans. The song leaves the queue (if it is current, playback advances as on skip); playlist items are kept by relPath and show as missing.

### 18.4 Now Playing (top→bottom)
[R18.4-01] Minimize chevron · "Playing from <context>" (tap = go to context) · overflow (includes Incognito session toggle).
[R18.4-02] **Art zone:** horizontal swipe = prev/next; single tap = immersive (art/visualizer fullscreen); double-tap = configurable action (default favorite; when None, single tap fires immediately with no double-tap delay); long-press = quick menu; ambient visualizer behind art per setting; lyrics overlay toggle button. While the lyrics overlay is shown, art swipe, double-tap and long-press are suspended; tapping a synced line seeks to it.
[R18.4-03] **Variant pill:** segmented Main | Inst | Stems; missing segments disabled with dot; in Stems mode a mixer handle opens the sheet (§10). For songs with no variants the pill collapses to a compact "Main" chip; fallback playback is labelled in text ("Inst unavailable — playing Main"), not only by glyph.
[R18.4-04] Title/artist/album tap-through. Favorite + 5-star rating (visibility toggles); rating input supports half stars (tap = full star, tap left half or drag = half star), matching the §4 half-star scale.
[R18.4-05] **Seekbar:** bar or waveform style; cue/chapter ticks; active loop region overlaid; pull-down while scrubbing = fine-scrub (drag distance scales precision). Playhead shows audible position (§8.3a).
[R18.4-06] **Transport:** shuffle (long-press = mode picker) · prev · play/pause · next · repeat (long-press = modes).
[R18.4-07] **Secondary row (toggleable):** jump-back · practice · sleep timer · EQ · queue.
[R18.4-08] **Tech readout:** `FLAC 24/96 → 24/96 · EQ · RG · ×0.85` (source → output, active processors, tempo if ≠1). Output shows the negotiated stream parameters actually opened (§8.6), with a "system mixer" token when the OS resamples; DSD sources read `DSD64 → <PCM rate>`.
[R18.4-09] Status chips under the title, shown only when applicable: "Practice settings active · Reset" whenever tempo, pitch or formant is non-default or a loop is active (§11 R11-07; trim excluded); "Incognito" while an incognito session is active (§16).
[R18.4-10] Swipe-up = queue peek. The variant badge (§10) shows here, on the mini-player and on the 4×2/4×4 widgets; the notification shows the mode only through the variant-cycle slot icon (§10 R10-13, §18.7).
[R18.4-11] **Fit rules:** transport, seekbar and title stay fully visible without scrolling; the NP root never scrolls vertically. As available height shrinks or fontScale rises, collapse in order: (1) art scales down to ~160 dp, then becomes a thumbnail beside the title; (2) favorite and rating fold into the title row; (3) below 640 dp available height or at fontScale ≥1.3, the secondary row and tech readout move to overflow. Landscape and expanded widths use two panes (art/visualizer | controls).
[R18.4-12] Acceptance (feeds §21.3): screenshot tests at 360×640 and 360×800 dp, fontScale 1.0 and 2.0, portrait and landscape — transport and seekbar fully visible.

### 18.5 Practice workspace
[R18.5-01] Practice is its own route above Now Playing, entered from the NP secondary row or the §18.3 menu; entering sets the session `practiceActive` flag (§11), exiting returns to Now Playing.
[R18.5-02] **Top (fixed, always visible):** the zoomable waveform as primary surface (zoom, loop handles, markers; multi-resolution peaks per §11; in Stems mode it shows the Main peaks, or the stem sum when no Main file exists (§11 R11-32)), the loop/marker rail with add/rename, and a compact transport including the variant mode switch.
[R18.5-03] **Bottom: tabbed panel**, collapsible to a peek height — Speed/Pitch (tempo + pitch sliders with reset chips) · Loops/Markers · Metronome/Count-in/Trainer (metronome, speed trainer, count-in, tap-tempo pad; count-in disabled with a notice when the song has no BPM) · Mix · Notes/Trim/Channel (notes, trim, channel isolation).
[R18.5-04] The **Mix** tab embeds the §10 stem mixer rows (faders, mute/solo, meters, profile) so faders and waveform are visible together; it is disabled with a reason when the song has no stems. Outside Practice the §10 mixer sheet is unchanged.
[R18.5-05] Landscape, medium/expanded and tabletop posture: waveform and panel side by side (tabletop: waveform above the hinge, panel below).
[R18.5-06] Back closes an expanded panel first, then exits Practice to Now Playing (§18.0b).
[R18.5-07] Keep-screen-on honored (default on). Minimum supported size 360×640 dp; acceptance (feeds §21.4 M3): workspace usable at 360×640 dp (screenshot test).

### 18.6 Mini-player
[R18.6-01] Persistent above the bottom navigation on compact widths; docked at the bottom of the content pane on medium/expanded (§18.0a). Shows art, title/artist marquee, play/pause, next, progress hairline, variant badge, and an incognito glyph when incognito is active.
[R18.6-02] Swipe up = expand; horizontal swipe = prev/next; swipe away (downward) = stop, with an Undo snackbar. Stop is also available from the mini-player long-press menu (Stop, with an Undo snackbar; the accessible alternative to the swipe) or by dismissing the paused notification.
[R18.6-03] When private reveal ends (§16), the mini-player refreshes immediately.

### 18.7 Notification & widgets
[R18.7-01] MediaStyle notification: prev/play/next + **two configurable slots** (defaults jump-back, favorite; options: variant cycle, none). Lock-screen art (on; §19.8 Artwork on system surfaces). Widgets: 4×1 bar, 4×2 art+controls, 4×4 art+queue; theme-aware; resizable.
[R18.7-02] Notification and lock screen show generic metadata (the §16 R16-10 generic metadata: app-name title, no artist, album or art) for PRIVATE and HIDE_REMOTE items, redacted once in the Player adapter metadata mapping (§16); widgets follow the §16 surface table (PRIVATE unrevealed: hidden or generic; revealed PRIVATE and HIDE_REMOTE: shown); the notification uses VISIBILITY_PRIVATE with a redacted public version.
[R18.7-03] Behaviour table:

| Event | Behaviour |
|---|---|
| Stop | pauses, dismisses the notification, keeps the queue |
| Swipe paused notification | allowed; equals Stop |
| Widget art tap | opens Now Playing |
| Widget queue row tap | jumps to that entry |
| Empty queue / no roots | widget shows "Pick music folder" (opens §18.0) or "Shuffle all" |
| Variant badge | shown on 4×2 and 4×4 widgets |
| Variant-cycle slot | icon reflects the current mode |

[R18.7-04] Widgets render one shared downsampled RGB_565 art bitmap per update, within the platform's 6×width×height bitmap-byte limit; 4×4 queue rows are text-only or tiny thumbnails; updates use full `updateAppWidget` calls. Toolkit (Glance or RemoteViews), per-API collection API and the API 26–30 theming fallback are an engineering choice recorded in build notes.

#### 18.7.1 Session commands
[R18.7.1-01] Notification slots are Media3 custom session commands: `JUMP_BACK`; `FAVORITE_TOGGLE` (stateful icon and label; enabled only with a current item); `VARIANT_CYCLE` (enabled only when another variant exists; cycles Main → Inst → Stems, skipping unavailable modes).
[R18.7.1-02] The phone notification exposes the two configured slots. Android Auto never receives `VARIANT_CYCLE` (§17: variant pill not surfaced on Auto).

### 18.8 Theming
[R18.8-01] System/light/dark + AMOLED-true-black variant of dark; Material You dynamic color (on); accent-from-art (off). No skin engine (ratified).
[R18.8-02] Accent-from-art, when on, overrides dynamic color on Now Playing and the mini-player only; the rest of the app keeps dynamic color or the default scheme. The seed is extracted off the main thread from the tier-S art thumbnail, cached with the art (shared with the §13 art palette), expanded through M3 tonal palettes, and changes are animated and debounced across track changes.
[R18.8-03] Any art- or wallpaper-derived scheme enforces text contrast ≥4.5:1 (≥3:1 for large text and icons) by tone adjustment.

### 18.9 Accessibility
[R18.9-01] Every gesture action also exists as a visible control or a TalkBack custom action: art prev/next, favorite, quick menu, shuffle/repeat mode pickers, fine-scrub, queue peek, mini-player skip and stop, queue and playlist reorder (Move up / Move down).
[R18.9-02] Pill segments, variant badges, INST/STEMS glyphs, availability dots, folder flag glyphs and stem colours carry content and state descriptions; no state is conveyed by colour or glyph alone.
[R18.9-03] Faders and sliders expose range semantics with dB or % values and step sizes; waveform seek and loop handles expose position semantics. The EQ offers a band list with numeric entry as an alternative to the curve; loop nudge buttons are the accessible path for loop handles.
[R18.9-04] Touch targets ≥48 dp. All layouts verified at fontScale 2.0 (non-linear scaling, API 34+).
[R18.9-05] When system animations are off or reduce-motion is on: the visualizer uses a non-flashing default preset, beat-reactive transitions are off, and marquees do not scroll. In all modes, beat-reactive transitions and the metronome visual flash are capped at 3 flashes/s.
[R18.9-06] A photosensitivity notice is shown before the first Psychedelic visualizer preset runs.
[R18.9-07] Acceptance (feeds §21.3/§21.4): automated Compose accessibility checks on every screen; scripted TalkBack pass over browse → play → variant switch → practice. M2 = checks green; M4 = visualizer reduced-motion and flash compliance.
[R18.9-08] Haptic feedback on fader detents, loop-handle snaps, long-press menus and the tap-tempo pad, gated by §19.8 Haptics (default on); when off, no haptics fire.

### 18.10 List data loading
[R18.10-01] Browse lists load through Paging 3 (Room `PagingSource`) or keyed windowed queries with narrow row projections (id, title, artist, album, duration, artKey, codec/bit-depth for badges); never whole-table entity lists.
[R18.10-02] Each §18.1 sort option has a backing index. Alphabetical sorts use stored, indexed sort-key columns (§4 `songs` titleSortKey / artistSortKey / albumArtistSortKey / albumSortKey, derived per §5 R5-48) computed at scan time (§18.1 R18.1-10 collation, case and diacritic folding, numeric-aware order, article stripping); toggling §19.8 Ignore leading articles recomputes these columns in a background job. The fast-scroll index is a GROUP BY on the sort key's first character.
[R18.10-03] Folders store effective (recursion-resolved) flags, recomputed on flag change; browse visibility is an indexed join on them.
[R18.10-04] Lazy lists and grids use stable songId/albumId/artistId keys and `contentType`.
[R18.10-05] Art tiers: list rows and grid tiles decode tier S, headers and NP tier M, immersive tier L on demand at view size; next-track art is prefetched with gapless preparation (§15).
[R18.10-06] Acceptance (feeds §21.4 M2): fling-scroll of Songs and Albums against a 50k-song fixture meets the §21.1 jank budget.

### 18.11 Localization & RTL
[R18.11-01] All UI strings live in resources; no hard-coded user-visible text.
[R18.11-02] RTL layouts are supported; transport order, seekbar, waveform, loop handles and the EQ frequency axis are exempt from mirroring and stay left-to-right.
[R18.11-03] Alphabetical sorts and the fast-scroll index use ICU collation for the device locale (§18.1).

---

## 19. Settings suite — complete inventory

Root screen: **search bar over all settings** (registry-backed, fuzzy, jumps to the highlighted setting) above sixteen entries in this order: Library · Variants & Stems · Playback & Queue · Audio Engine · EQ & Reverb · Practice · Search · Interface · Visualizer · Metadata, Lyrics & Online · Stats · Devices & Automation · Privacy · Backup · Advanced · About & licenses (§19.16).

Types: toggle, slider, dropdown, multi-select, list-editor, reorder-editor, folder-picker, text, **secret** (masked text; see [R19-04]), action, editor (sub-screen), screen (a navigable view with its own rows and actions), list (read-only list), info (non-interactive statement of fixed behavior), info screen (sub-screen of info rows), per-item (a value stored per entity such as a variant, folder or output profile, edited from that entity's editor; written `per-item <control>`, e.g. per-item slider, when the control matters), internal (registry-declared, no UI, excluded from settings search; included in export only where stated), and composites written `A + B` (e.g. toggle + slider), where each part is a separate registry key.

- [R19-01] Every row in §19 MUST map to exactly one registry key per part (§4 Settings registry) carrying type, default and range/options. The machine-readable settings inventory appendix is the key list. The §21.3 settings inventory test MUST fail on any key that is missing, extra, or differs in type, default or range.
- [R19-02] Every slider MUST state a range and every dropdown or multi-select its full option set, in the row or in the inventory appendix. A row without them is incomplete and is recorded in build notes until the owner supplies them.
- [R19-03] Each registry key MUST carry an availability state {available, planned(Mx), deferred}. Non-available keys render disabled with their milestone or "Deferred" label, for every control type. An available key MUST have at least one consumer test.
- [R19-04] A `secret` setting MUST be stored as AES-GCM ciphertext under an Android Keystore key, outside the `settings` table (R4-15). It MUST NOT appear in JSON export, `.wsbak`, logs or settings-search previews; backups record only "credential present".
- [R19-05] Settings search MUST always use fuzzy matching. The §19.7 Typo tolerance toggle governs library search only.
- [R19-06] A setting removed by an amendment MUST be deleted from the registry, and its stored value ignored on read. A renamed setting MUST keep its stored key or migrate its value once.

### 19.1 Library

| Setting | Type | Default | Notes |
|---|---|---|---|
| Music roots | list-editor | — | add/reorder typed SAF trees (Main / Instrumental / Stems); per-root enable; per-root watch toggle (effective only while Watch for changes is on); Remove = soft-disable (rows, flags and stats kept; re-add restores them). Per-root availability chip (OK / Access lost / Unmounted) with Re-pick. Warning chip on an Instrumental/Stems root nested inside a MAIN root (subtree skipped by MAIN scanning). A MAIN root nested in another MAIN root, and a duplicate tree, are refused at add time. This screen also shows the session Reveal private folders toggle (the same key as the §19.13 row; §16). §5 Root availability, Root validation (R5-04..R5-09, R5-21) |
| Variant mapping | dropdown + editor | Global | Global (every Instrumental/Stems root serves every Main root), or per-main-root mapping table set from Music roots |
| Run setup again | action | — | reopens the §18.0 Setup flow |
| Quick rescan / Full rescan | action ×2 | — | foreground-notified; quick = diff by (relPath, size, mtime), full = re-read all tags (§5) |
| Scan on launch | toggle | on | quick scan |
| Watch for changes | toggle | on | inotify or MediaStore observer per §5; a change is a hint that triggers a debounced quick scan; gates every per-root watch toggle |
| Respect .nomedia | toggle | on | |
| Ignore patterns | list-editor | empty | globs |
| Minimum duration filter | toggle + slider | off (0–60 s) | |
| Prefer cue-split tracks | toggle | on | on = each cue track is a `songs` row that replaces the source in browse and search; off = cue sheets are ignored and the source file is one song. §5 Cue support (R5-35) |
| Hide cue source file | toggle | on | applies only while Prefer cue-split tracks is on |
| Cue source precedence | dropdown | Sidecar | Sidecar · Embedded; the other source is used when the preferred one is absent. §5 Cue support (R5-34) |
| Folder Rules | editor | — | per folder: 5 flags × recursive + tag mask + compilation mode; mirrors the long-press sheet. Rules are stored per (rootKey, relPath) and survive folder regeneration and root re-add (§4 `folder_rules`, R4-03..R4-05). PRIVATE folders listed only while revealed (§16) |
| Tag mask (per folder) | editor | all fields on | enable/disable title/artist/albumArtist/album/track/disc/year/genre/composer/comment; disabled → §5 derivation, which also fills an enabled field whose tag is empty. Inherits to descendant folders unless a descendant sets its own |
| Folder compilation mode (per folder) | dropdown | Default | Default · Auto · Always · Never; Default uses Default compilation display. In Folder Rules and the folder long-press sheet (§18.2) |
| Default compilation display | dropdown | Auto | Auto · Always per-track artists · Never; used by folders whose mode is Default. §5 Compilation rule (R5-44) |
| Library Health | screen | — | §5 buckets, incl. duplicate variants, stem pack in main root, access lost, offset/duration mismatch; row actions incl. Locate, Rebind, Ignore, Retry, Index as songs, Purge. PRIVATE rows hidden unless revealed. §5 Library Health (R5-55..R5-57) |
| Stem silence audit threshold | slider | −50 dB | −90..−20 dB. §6 Stem silence audit |
| Stem silence audit max trim | slider | 60 s | 1..300 s per end |
| Scan stems for reclaimable silence | action | — | requires a STEMS write grant and confirmation; writes `.trackforge/stem-silence.json` (+ `.md`); never trims audio. §6 R6-24/R6-25 |

- [R19.1-01] Root validation is enforced at add time and at every scan per §5 (R5-08, R5-09): nested MAIN roots and duplicate trees MUST be refused; a variant subtree inside a MAIN root MUST be skipped by MAIN scanning and flagged with the warning chip.
- [R19.1-02] Removing a root MUST soft-disable it; data is purged only through the Library Health Purge action after confirmation.

### 19.2 Variants & Stems

| Setting | Type | Default | Notes |
|---|---|---|---|
| Startup variant mode | dropdown | Resume last | or Always Main |
| Missing variant behavior | dropdown | Fall back to Main | or Auto-skip song; auto-skip pauses with a toast after one fruitless pass over queue + context |
| Variant indicator | toggle | on | logic fixed per §10 table; badge on Now Playing, mini-player and widgets; never in session metadata; the notification shows the mode only through the variant-cycle slot icon |
| Instrumental suffixes | list-editor | `" (Instrumental)"` | per-segment, case-insensitive (info row states this); applied only under Instrumental roots and stem-set directories, never under MAIN (§6 R6-03) |
| Stems suffixes | list-editor | `" (Stems)"` | applied only under Stems roots, never under MAIN (§6 R6-03) |
| Lenient: ignore leading track numbers | toggle | off | when on: every segment, after the suffix strip, under all root types (§6 normalize step 3) |
| Detect stem packs in main roots | toggle | on | on = a MAIN folder with ≥2 audio files of which ≥60% resolve to registry names/aliases is listed in Library Health "stem pack in main root" (Rebind / Ignore / Index as songs) and not indexed as songs; off = indexed as songs. §6 R6-09 |
| Variant offset nudge (per instrumental / stem set) | per-item slider | unset (scan estimate when confident, else 0) | ±2000 ms, 1 ms steps (owner confirmation of the range tracked in build notes); stored as offsetSamples at source rate; reached from the Now Playing variant controls and Library Health. §6 R6-18/R6-19, §8.4 |
| Stem Registry | editor | seeded set | name, icon, color, order, aliases; add/edit/delete |
| Unknown stem appearance | dropdown | generic icon+gray | |
| Fader order | dropdown | Registry order | or file order |
| Global profile (all songs) | dropdown | None | None · each defined stem profile; key `variants.activeStemProfileId`; persists across restarts; also set from the mixer sheet (§10) |
| Enter-Stems state | dropdown | Saved mix, else flat | or Always flat (bypasses the saved mix only, never the global profile) |
| Solo mode | dropdown | Additive | or exclusive |
| Stem profiles | editor | one seeded: "Drumless" | rules per canonical name; absent-stem = ignore (info) |
| Variant-switch crossfade | slider | 30 ms | 0–200 ms; equal-gain (linear) fade at a scheduled swap frame (§8.4 R8.4-07) |

- [R19.2-01] Stem layers MUST merge per stem, top-most wins (§10). Save Mix stores only session deltas; Reset Flat clears tweaks and the saved mix only, never the global profile.
- [R19.2-02] A manual offset nudge MUST override the scan estimate for that item and survive rescans; clearing it returns to the estimate.

### 19.3 Playback & Queue

| Setting | Type | Default | Notes |
|---|---|---|---|
| Tap action on song | dropdown | Play in context | Play in context (keeps Up next) · Play only (no context) · Enqueue · Ask |
| Play-next insertion | dropdown | After last play-next item | After last play-next item (after the current item + its pending Play-Next block, in request order) · Immediately next (directly after the current item); both wired (§9) |
| Persistent queue | toggle | on | off = queue, context and position held in memory only; Resume on launch then has nothing to restore |
| Auto-continue into context after queue | toggle | on | |
| Shuffle mode | dropdown | Songs | Songs · Album blocks · Artist blocks; a stored `within_context` value reads as Songs |
| Anti-repeat window | slider | 32 | 0–500; effective = min(window, pool−1), session-scoped |
| Reshuffle on wrap | toggle | on | |
| Shuffle exclusions | info | fixed | Shuffle All, the all-songs context, search contexts and library-wide blocks skip EXCL_SHUFFLE folders; explicitly opened folders, albums, artists and playlists, and auto-continue into them, are never filtered (§9) |
| Repeat | dropdown | Off | Off · Queue (explicit queue + context as one sequence) · One |
| Resume on launch | toggle | on | restores queue + position, paused; precedence over long-track memory |
| Long-track position memory | toggle + slider | on, >10 min | threshold on playable duration (cue region for cue children); keyed by songId in source time; restored only on explicit start, never on automatic advance; precedence resume on launch > long-track memory > loop A; cleared on natural end |
| Gapless | toggle | on | |
| Crossfade: manual / shuffle-advance / natural end | slider ×3 | 0 / 0 / 0 | 0–10 s, wall time; manual = any user-originated next/previous/queue jump from any surface; automatic skips hard-cut; a natural end while shuffled uses shuffle-advance; repeat-one and loop wraps never crossfade |
| Skip crossfade on gapless albums & cue | toggle | on | governs the §5 cue-child exemption and suppresses crossfade and silence skip on gapless album continuations (§9) |
| Silence skip | toggle + sliders | off (threshold −60 dB, max 5 s/end) | applies only at non-gapless boundaries, never to cue children |
| Sleep timer defaults | editor | 30 min, fade 10 s, finish-track on | finish-track waits for the earliest of item end / loop-pass end / repeat-one cycle end / duration + 10 min |

- [R19.3-01] Every surface (UI, notification, AVRCP, headset, Auto, widgets) MUST apply the same Tap action, Play-next and crossfade-origin rules; only automatic skips (auto-skip, timers) are treated as non-manual.

### 19.4 Audio Engine

| Setting | Type | Default | Notes |
|---|---|---|---|
| Output profiles | editor | — | one profile per deviceKey: EQ preset (Follow global · any EQ preset), reverb preset (Follow global · any reverb preset), RG offset, balance/width/mono, limiter (Follow global · On · Off), SR override, latency offset. No volume (volume preset lives in device rules, §19.12). An unknown Bluetooth device resolves to a neutral "Bluetooth (default)" profile. §8.1 [R8.1-10], §8.6 [R8.6-11], §12 |
| Output latency offset (per output profile) | per-item slider | 0 ms | −500..+500 ms, in the profile editor; added to the measured output latency (§8.3a [R8.3a-07]) |
| Volume | info screen | System media volume | no in-app volume; keys, system panel, Assistant and AVRCP drive STREAM_MUSIC only. §8.1 [R8.1-08..10] |
| AAudio performance mode | dropdown | Auto | Auto (= Power saving; Low latency only while metronome, count-in or tap tempo is active, switched at pause/seek) · Low latency · Power saving; no effect on API 26 (OpenSL ES). §8.6 [R8.6-02] |
| Sample rate | dropdown | Match source | Match source (float32 shared stream at the device native rate; the source rate only where the platform honours it: API 34+ USB mixer attributes, or a non-A2DP route that lists the rate and confirms it after open) · forced 44.1/48/88.2/96/176.4/192; single-select; precedence profile override > global forced > match source. §8.6 [R8.6-03..05] |
| Engine rate cap | info | 192 kHz | fixed; higher sources resampled to the highest supported rate ≤ cap. §8.6 [R8.6-04] |
| Bit depth | dropdown | Auto (= float32) | Auto · 16 · 24 · 32-float; integer output formats are 16 and 24 only; the 24 option is hidden below API 31. §8.6 [R8.6-07] |
| Dither | toggle | on (TPDF) | applies only when an integer output format is delivered; row disabled on float output |
| Resampler quality | dropdown | Balanced | Fast = soxr LQ · Balanced = soxr HQ (20-bit) · Audiophile = soxr VHQ; never instantiated at 1:1. §8.6 [R8.6-08] |
| Buffer size | dropdown | Auto (= 2× burst or framework default) | Auto · 1 / 2 / 4 / 8 bursts. §8.6 [R8.6-02] |
| ReplayGain mode | dropdown | Smart | Smart (album gain when the context is an album or neighbours share the album key, else track) · Off · Track · Album |
| RG preamp / no-RG preamp | slider ×2 | 0 dB | ±15 dB |
| Clip protection | toggle | on | applied gain = min(gain + preamp, −20·log10(peak)) when peak is known (§8.8) |
| R128 tag support | toggle | on | R128_* preferred for Opus, converted to the RG reference (+5 dB); REPLAYGAIN_* otherwise (§8.8) |
| Limiter | toggle + slider | on, ceiling −0.5 dBFS | −6..0 dBFS; a profile limiter set to On/Off overrides this toggle while its route is active |
| Processing chain | info screen | fixed order per §8.1 | isolation before RG; limiter → metronome → output gain → safety clip → dither |

- [R19.4-01] An active output profile's bound EQ preset, reverb preset and limiter value MUST override the §19.5 Equalizer/Reverb and §19.4 Limiter toggles; a field set to Follow global uses the global toggle (§12 Profile resolution).
- [R19.4-02] A forced or profile sample rate MUST be honoured on every prepare, not only on route rebuild; the stream reopens only at a discontinuity, never mid-gapless or mid-crossfade (§8.6).

### 19.5 EQ & Reverb

| Setting | Type | Default | Notes |
|---|---|---|---|
| Equalizer | toggle | off | global enable; used by profiles whose EQ binding is Follow global |
| Band editor | editor | 16 bands, type/freq/gain/Q + preamp; curve + numeric; A/B | |
| EQ preamp | slider (in band editor) | 0 dB | −24..+6 dB; warning when positive |
| Spectrum overlay | toggle | off | |
| EQ presets | editor | save/load/delete; import/export `.wseq`; AutoEq import | AutoEq maps PK/LSC/HSC (+ LP/HP/notch where parameters map); any unsupported ON line, out-of-range value or >16 ON filters rejects the whole file with the offending lines listed (§12) |
| Reverb | toggle | off | global enable; used by profiles whose reverb binding is Follow global |
| Reverb preset + params | editor | Room | decay / size / pre-delay / damping / diffusion / wet / dry / wet low-cut |
| Reverb decay | slider (in reverb editor) | per preset | 0.1–10 s RT60 at 1 kHz; the shortest reachable tail depends on Size |
| Reverb size | slider (in reverb editor) | 1.0 | 0.3–1.5; scales all diffuser and tank lengths |
| Reverb pre-delay | slider (in reverb editor) | per preset | 0–200 ms |
| Reverb damping | slider (in reverb editor) | per preset | HF cutoff 1–20 kHz (legacy 0–1 migrated as fc = 20 kHz × 0.05^d) |
| Reverb diffusion | slider (in reverb editor) | per preset | 0–100% |
| Reverb wet / dry | slider ×2 (in reverb editor) | per preset (dry 1.0) | each 0–1 linear, shown in dB; replaces the single wet-dry control |
| Reverb wet low-cut | slider (in reverb editor) | per preset | 20–1000 Hz |
| Reverb presets | editor | built-ins read-only | Save as / rename / delete user presets; editing a built-in creates an unbound Custom state; deleting a preset bound to a profile unbinds it, so that profile follows global (§12 R12-13) |

- [R19.5-01] Built-in reverb presets MUST be read-only; editing one creates an unbound Custom state that becomes bindable only after Save as.

### 19.6 Practice

| Setting | Type | Default | Notes |
|---|---|---|---|
| Per-song practice memory | toggle | on | info: remembers tempo, pitch, formant and loop selection, restored only while Practice is active; loops, markers, notes and BPM/time signature/downbeat are always kept; per-song trim always applies (§11) |
| Tempo fine step | dropdown | 0.5% | |
| Formant preserve | toggle | on | |
| Loop nudge step | dropdown | 10 ms | |
| Default loop count | dropdown | ∞ | an exhausted finite count continues past B |
| Speed trainer defaults | editor | start 70%, +2%, 3 passes/step, target 100%, continue | trainer requires an active loop; Continue keeps looping at the target tempo; trainer tempo is never saved to practice memory; no count-in between passes |
| Count-in bars | dropdown | 1 | 0–4; only for playback started from Practice; disabled with a notice while BPM is unknown |
| Metronome sound / volume / visual flash | dropdown, slider, toggle | Woodblock, 80%, on | click level independent of music gain; flash capped at 3 flashes/s and disabled until BPM is known; metronome on/off is session state, not a setting |
| Tap-tempo saves BPM | toggle | on | off = tapped BPM applies for the session only; BPM seeds from the TBPM/BPM tag when present |
| Waveform generation | dropdown | On-demand + cache | · Pre-generate on scan |
| Waveform cache limit | slider | 500 MB | |
| Waveform L/R split | toggle | off | |
| Jump-back amount | slider | 5 s | 1–60 s of source time; clamps at the current item start (cue region start) and at loop A; never crosses items; never triggers count-in |

- [R19.6-01] Practice state (tempo, pitch, formant, loop selection) MUST NOT be applied outside an active Practice session or in Android Auto sessions, whatever this section's settings are (§11).

### 19.7 Search

| Setting | Type | Default | Notes |
|---|---|---|---|
| Ranking / variant collapsing / folder exclusions | info ×3 | fixed behaviors, stated plainly | |
| Typo tolerance | toggle | on | governs the library search fuzzy layer only; settings search fuzzy is always on ([R19-05]) |
| Diacritic folding | toggle | on | off = query/rank-time post-filter against raw text; never reindexes (§7 R7-04) |
| Index filenames | toggle | on | weighted below tags (info); off = query-time exclusion of tier 8 (fileName + relPath); no reindex (§7 R7-18) |
| Recent searches | toggle + clear action | on | stores the last N submitted queries; not recorded during incognito (§7 R7-20, §16) |
| Live search-as-you-type | toggle | on | off = the query runs on IME submit (§7 R7-19) |

- [R19.7-01] §19.7 toggles MUST take effect at query time and MUST NOT trigger a search-index rebuild.

### 19.8 Interface

| Setting | Type | Default | Notes |
|---|---|---|---|
| Theme | dropdown | System | Light · Dark |
| AMOLED true black | toggle | off | applies to dark |
| Material You dynamic color | toggle | on | |
| Accent from album art | toggle | off | scope: Now Playing + mini-player only; overrides dynamic color there; contrast ≥4.5:1 enforced (§18.8) |
| Library views | reorder/toggle editor | Artists, Albums, Songs — all on | replaces "Library tabs"; ≥1 view visible; legacy `ui.libraryTabs` read as-is, folders/playlists/queue entries ignored (§18.1) |
| Per-view density / grid columns | dropdowns | Comfortable / Auto | renamed from "Per-tab density / grid columns" |
| Ignore leading articles | toggle | on | The / A / An stripped from sort keys (§7, §18.1); toggling recomputes the stored sort-key columns in a background job (§4, §18.10 R18.10-02) |
| Fast scroll | toggle | on | index per §18.1 sort key |
| Format badges | toggle | on | also controls INST / STEMS row glyphs |
| NP: variant pill / tech readout / rating / favorite / secondary row / lyrics button / queue peek | toggle ×7 | all on | fit rules §18.4 |
| NP: seekbar style | dropdown | Bar | Waveform |
| NP: ambient visualizer | dropdown | Off | Behind art (at §19.9 ambient opacity) · Full (visualizer replaces art in the art zone) |
| Gesture: art swipe prev-next | toggle | on | |
| Gesture: double-tap art | dropdown | Favorite | Play/pause · None (None = single tap fires immediately) |
| Gesture: long-press art quick menu | toggle | on | |
| Gesture: seekbar fine scrub | toggle | on | |
| Artwork on system surfaces | toggle | on | renamed from "Lock screen art"; PRIVATE / HIDE_REMOTE items always generic (§16) |
| Notification custom slots | dropdown ×2 | Jump-back · Favorite | options: Jump-back · Favorite · Variant cycle · None |
| Widget options | editor | — | per-widget theme/transparency |
| Haptics | toggle | on | gates haptic feedback on fader detents, loop-handle snaps, long-press menus and the tap-tempo pad (§18.9) |
| Keep screen on in practice | toggle | on | |

- [R19.8-01] Library views MUST keep at least one view visible; the editor MUST refuse to hide the last one.
- [R19.8-02] Stored legacy six-tab values MUST be read without migration loss; folders, playlists and queue entries are ignored, never deleted.
- [R19.8-03] Ignore leading articles MUST affect only sort keys and the fast-scroll index, never displayed text or search matching. Toggling it MUST recompute the stored sort-key columns (§4 titleSortKey/artistSortKey/albumArtistSortKey/albumSortKey, derived per §5 R5-48) in a background job (§18.10 R18.10-02).
- [R19.8-04] Artwork on system surfaces MUST NOT override §16 redaction: PRIVATE and HIDE_REMOTE items show generic art regardless of this toggle.
- [R19.8-05] Accent from album art MUST enforce text contrast ≥4.5:1 and MUST NOT recolor surfaces outside Now Playing and the mini-player.
- [R19.8-06] Notification slots use stable ids JUMP_BACK, FAVORITE_TOGGLE (stateful icon), VARIANT_CYCLE; Variant cycle MUST be enabled only when the current song has another variant, Favorite only when there is a current item.
- [R19.8-07] Every gesture row's action MUST also be reachable as a visible control or TalkBack custom action (§18.9).

### 19.9 Visualizer

| Setting | Type | Default | Notes |
|---|---|---|---|
| Preset browser | editor | — | bundled + user, per-family |
| Ambient opacity | slider | 25% | |
| Auto-cycle presets | toggle + interval | off; 60 s when enabled | 15 s – 10 min |
| Beat-reactive transitions | toggle | on | capped at 3 flashes/s |
| Preset editor | editor | — | §13 params |
| FPS cap / Resolution scale | dropdown / slider | 60 / 100% | |
| Battery saver behavior | dropdown | Reduce | Reduce (= 30 FPS cap + 50% resolution) · Off |
| Thermal auto-fallback | toggle | on | SEVERE → Reduce; CRITICAL → off; restore below MODERATE; frame-time governor below API 29 |
| Photosensitivity & reduced motion | info | fixed | notice before first Psychedelic preset; reduce-motion / animations off → non-flashing default preset |
| Import / Export preset | action ×2 | — | `.wsviz`; import validated per §20 |

- [R19.9-01] Battery saver Reduce MUST cap at 30 FPS and 50% resolution scale while system battery saver is on.
- [R19.9-02] Thermal auto-fallback MUST apply Reduce at thermal status SEVERE or higher, turn the visualizer off at CRITICAL, and restore only below MODERATE; below API 29 a frame-time governor substitutes.
- [R19.9-03] Beat-reactive transitions and any visualizer flashing MUST be capped at 3 flashes/s in all modes; with reduce-motion or system animations off, the visualizer MUST use a non-flashing default preset.
- [R19.9-04] A photosensitivity notice MUST be shown before the first Psychedelic preset runs.
- [R19.9-05] Preset import MUST parse off the main thread, reject files >256 KB, non-finite numbers and unknown families, and clamp params to registry ranges (§20); presets are data-only.

### 19.10 Metadata, Lyrics & Online

| Setting | Type | Default | Notes |
|---|---|---|---|
| MusicBrainz | info + toggle | on | keyless; compliant UA (name/version/contact from BuildConfig, info); ≤1 req/s app-wide |
| Discogs personal token | secret | empty | masked; Keystore |
| LRCLIB | toggle | on | keyless; default lyrics source |
| Musixmatch API key | secret | empty | user-supplied; display-only lyrics with attribution |
| ~~Genius API key~~ | — | — | REMOVED; `meta.geniusKey` deleted on upgrade |
| Auto-fetch lyrics | toggle | off | now-playing only, rate-limited, never PRIVATE/incognito; manual per-song button is primary |
| Save fetched lyrics as .lrc sidecar | toggle | on | DB fallback (info); never for Musixmatch results; never overwrites an existing file without confirmation |
| Synced highlighting / tap-line-to-seek | toggle ×2 | on | |
| Lyrics font size | slider | M | |
| Legacy text encoding | dropdown | Auto | Auto · Windows-1252 · Windows-1251 · Shift-JIS · GBK · Big5 · EUC-KR; used only below detector confidence (§5) |
| Tag write format | dropdown | ID3v2.4 | 2.3 |
| Back up original tags before first write | info | always on | was a toggle (§15) |
| Rating write-back to tags | toggle | off | TrackForge POPM + WMP frame (play counters preserved), Vorbis RATING 0–100 (§15) |
| Art write mode | dropdown | Embed | cover.jpg; Embed = edited track + per-action "Apply to folder" checkbox (default off) |

- [R19.10-01] Every key/token row MUST be type `secret`: stored as Keystore-encrypted ciphertext outside the `settings` table, masked, and never written to settings export, `.wsbak`, logs or settings-search previews (§4).
- [R19.10-02] Genius MUST NOT be offered as a provider; the upgrade MUST delete any stored `meta.geniusKey`.
- [R19.10-03] Musixmatch lyrics MUST be display-only: never written to a sidecar, the lyrics DB, or a backup, and always shown with the provider's required attribution.
- [R19.10-04] Auto-fetch lyrics MUST fetch only for the now-playing song, rate-limited, and MUST NOT fetch for PRIVATE items or during incognito.
- [R19.10-05] All provider traffic MUST use HTTPS with cleartext disabled; credentials go in headers, never in URLs or logs.
- [R19.10-06] Tag backups before first write are unconditional; no setting disables them.
- [R19.10-07] Legacy text encoding MUST apply only to legacy sources (ID3v1, ID3v2 `$00`, RIFF INFO, `.cue`, `.lrc`) after the detector falls below its confidence threshold; declared UTF encodings are never overridden.

### 19.11 Stats

| Setting | Type | Default | Notes |
|---|---|---|---|
| Count threshold | editor | 50% or 4 min | 1–100% / 1–30 min; compares msListenedSource; applies to new events only; does not affect scrobbling |
| Folder & private exclusions | info | fixed | PRIVATE / incognito write nothing; EXCL_STATS rows recorded but hidden from stats (reversible) and never scrobbled |
| Scrobble eligibility | info | fixed | track >30 s; ≥min(50%, 4 min) source time; one per load; never practice / incognito / PRIVATE / EXCL_STATS |
| Milestone notifications | toggle | on | own notification channel; POST_NOTIFICATIONS requested in context |
| Recap cards | toggle | on | monthly + yearly, PNG share |
| Export stats | action | — | CSV / JSON |
| Reset stats | action | — | confirm-gated |
| Clear history | action | — | sets `history.clearedBefore`; play_events and stats kept; also in Recently played overflow |
| Now-playing broadcast (scrobblers) | toggle | off | never sent for incognito, PRIVATE, HIDE_REMOTE, EXCL_STATS |
| Scrobble instrumental/stems plays | toggle | off | MAIN always eligible |
| ListenBrainz token | secret | empty | masked; Keystore |
| Last.fm key / secret / connect | secret ×2 + action | empty | user-supplied; connect = browser/Custom Tab auth (auth.getToken → approve → auth.getSession); session key stored as secret; no password entry |
| `history.clearedBefore` | internal (no UI) | null | timestamp watermark read by Recently played (§4) |

- [R19.11-01] Changing Count threshold MUST apply only to events recorded after the change.
- [R19.11-02] Scrobble eligibility is fixed and MUST NOT be editable; Count threshold MUST NOT influence it.
- [R19.11-03] Now-playing broadcasts and scrobbles MUST NOT be emitted for incognito sessions, PRIVATE or HIDE_REMOTE items, or EXCL_STATS songs.
- [R19.11-04] Clear history MUST only move the `history.clearedBefore` watermark; it MUST NOT delete play_events or alter stats.
- [R19.11-05] Last.fm connect MUST NOT collect the user's Last.fm password in-app.

### 19.12 Devices & Automation

| Setting | Type | Default | Notes |
|---|---|---|---|
| Per-device rules | editor | per BT device + Wired + USB | rule fields below; device key = type + productName unless BLUETOOTH_CONNECT was granted in context from the rule editor |
| · Auto-resume on connect | toggle | on | same device, within Reconnect grace only |
| · Autoplay on connect | toggle | off | opt-in; enabling creates a CompanionDeviceManager association; editor warns Android 17 may still silence it |
| · Start source | dropdown + playlist picker | Last context | Last context · Playlist (playlistId) · Shuffle all |
| · Profile binding | dropdown | Own profile | Own profile · Use profile of <device> |
| · Volume preset | toggle + slider + "Capture current volume" | off (null) | 0–100 % of STREAM_MUSIC max for the route |
| · Connect delay | slider | 0 s | 0–5 s |
| Pause on disconnect | toggle | on | immediate (BECOMING_NOISY / route to speaker) |
| Reconnect grace | slider | 15 s | position held |
| Button remap single/double/triple/long | dropdown ×4 | Play-pause / Next / Previous / None | |
| Button remap limits | info | fixed | remap applies only to raw HEADSETHOOK/PLAY_PAUSE presses; firmware NEXT/PREVIOUS pass through; long-press may be taken by the assistant |
| Transient focus loss | dropdown | Duck | Pause; applies only to may-duck loss; plain transient loss always pauses |
| Duck level | slider | −12 dB | applied as engine output gain (`setWillPauseWhenDucked(true)`) |
| Resume after interruption / after call | toggle ×2 | on | |
| Android Auto | toggle + tab multi-select | on; Artists, Albums, Playlists, Songs | Artists · Albums · Playlists · Songs; clamped to the host root-children limit (§17.1) |

- [R19.12-01] Auto-resume MUST fire only when this device's own disconnect paused playback and the same device reconnects within Reconnect grace; after grace, playback stays paused and never auto-resumes.
- [R19.12-02] Autoplay on connect is opt-in per rule (default off), MUST NOT interrupt current playback, and yields to auto-resume when both apply. Shuffle all honors EXCL_SHUFFLE (§9).
- [R19.12-03] Disabling Autoplay or deleting the rule MUST remove the rule's CDM association.
- [R19.12-04] The Volume preset is the only volume preset (output profiles carry none). It MUST set platform STREAM_MUSIC volume, never engine gain; apply once per connect session after the route is confirmed active and before un-pause; and MUST NOT apply within reconnect grace, after the user adjusted volume this session, when volume is fixed, or under Auto projection. Where the platform ignores it, it is skipped and logged.
- [R19.12-05] Profile binding "Use profile of <device>" MUST resolve to that device's output profile; Own profile resolves to this device's (§12).
- [R19.12-06] Duck level MUST be applied as engine output gain with platform auto-duck disabled; plain transient loss always pauses regardless of Transient focus loss.
- [R19.12-07] Android Auto tab selection MUST be clamped to the host's root-children limit; PRIVATE is never shown and HIDE_REMOTE is honored (§16, §17.1).

### 19.13 Privacy

| Setting | Type | Default | Notes |
|---|---|---|---|
| Reveal private folders | toggle (session-scoped, not persisted) | off | also on the Music folders screen; gated when Reveal method = Biometric/PIN |
| Reveal method | dropdown | Session toggle | Biometric/PIN (device biometric or screen-lock credential; no app PIN); disabled without a secure lock screen |
| Auto-hide on screen off | toggle | on | |
| Reveal duration | dropdown | Until app close | Until app close (task removed from recents or process death) · 5 min · 15 min · 60 min |
| Private folders | list | — | view only while revealed; edited via Folder Rules |
| Privacy threat model | info | fixed | hides content from brief device borrowers and TrackForge's external surfaces; not from other apps, MediaStore or file access; no encryption (§16) |
| Incognito session | toggle (also in NP overflow) | off | persists across restarts; indicator on NP and mini-player |
| Auto-incognito while private revealed | toggle | on | |
| Hide in recents screen | toggle | off | `setRecentsScreenshotEnabled(false)` on API 33+, FLAG_SECURE below; applied automatically while revealed |
| Block screenshots | toggle | off | FLAG_SECURE on all APIs |

- [R19.13-01] Reveal state MUST be held in memory only and MUST end on process start, Hide, screen off (when Auto-hide is on), Reveal-duration timeout, or removal of the last UI task from recents.
- [R19.13-02] When Reveal method = Biometric/PIN, revealing, changing any §19.13 row, viewing Private folders, and the §19.14 gated actions MUST require a successful `BiometricPrompt` authentication; reveal state is set only from the success callback.
- [R19.13-03] Biometric/PIN MUST fail closed: unselectable without a secure lock screen, and if the gate later becomes unavailable, reveal stays locked (no fallback to the session toggle).
- [R19.13-04] Private folder names MUST NOT appear in Settings, Folder Rules lists, Library Health or folder pickers unless revealed.
- [R19.13-05] Hide in recents MUST be applied automatically while reveal is active, independent of its toggle.
- [R19.13-06] The incognito indicator MUST be visible on Now Playing and the mini-player whenever incognito is active.

### 19.14 Backup

| Setting | Type | Default | Notes |
|---|---|---|---|
| Backup folder | folder-picker | unset | lost grant pauses the schedule and raises a banner |
| Components | multi-select | all | Settings · Library rules · Ratings & favorites · Stats · Practice · Stems · Presets · Output · Lyrics · Tag backups · Playlists (contents per §20) |
| Schedule | dropdown | Off | Daily · Weekly |
| Versions kept | slider | 5 | |
| Back up now / Restore | action ×2 | — | Restore: root-mapping step → per-component preview → confirmation |
| Credentials & system backup | info | fixed | secrets never included (re-enter after restore); Android Auto Backup / device transfer limited by `dataExtractionRules` / `fullBackupContent` to non-sensitive prefs; art cache never backed up; `.wsbak` is the only full backup path |

- [R19.14-01] Backups MUST NOT contain any `secret` value; a backup records only "credential present".
- [R19.14-02] The Lyrics component MUST contain only user-owned DB lyrics; Musixmatch results are never included.
- [R19.14-03] Restore MUST begin with a root-mapping step and show a preview before any write; restores rematch rows by (root, relPath), never row ID (§20).
- [R19.14-04] Under Biometric/PIN, exporting a backup that includes private-scoped data, and any restore that alters privacy settings or folder flags, MUST require §16 authentication.
- [R19.14-05] Restoring without Library rules MUST warn that PRIVATE flags will not be restored; Library rules restore before or atomically with components that make content visible.
- [R19.14-06] Restored roots enter the §5 Access-lost flow until re-granted.
- [R19.14-07] A lost Backup folder grant MUST pause the schedule and raise a re-grant banner; no backup is silently dropped.

### 19.15 Advanced

| Setting | Type | Default | Notes |
|---|---|---|---|
| Rebuild search index / Verify & vacuum DB / Clear waveform cache / Clear art cache | action ×4 | — | Clear art cache empties disk + memory caches, keeps `artSource`/`artKey`, regenerates lazily; art cache is a fixed 300 MB LRU (no slider) |
| Logging | toggle + export action | off | secrets redacted; PRIVATE paths/titles hashed; export via FileProvider temporary grant |
| Experimental flags | screen | empty at launch | |
| Battery optimization helper | action | — | OEM allowlist deep-link |
| **MIDI (DEFERRED)** | greyed screen | — | soundfont manager (SF2/SF3 import, default + per-file override), polyphony 128, synth gain 0 dB — visible, disabled, labeled |

- [R19.15-01] Clear art cache MUST NOT clear `songs.artSource`/`artKey`; art regenerates on demand.
- [R19.15-02] Logs MUST NOT contain secret values; PRIVATE paths and titles MUST be replaced with hashed placeholders.
- [R19.15-03] Log export MUST use a FileProvider URI with a temporary read grant; no third-party crash reporting; native tombstones stay local.
- [R19.15-04] The battery helper MUST deep-link to system settings and MUST NOT request REQUEST_IGNORE_BATTERY_OPTIMIZATIONS.

### 19.16 About & licenses

| Setting | Type | Default | Notes |
|---|---|---|---|
| App version | info | build versionName + versionCode | |
| FFmpeg notice | info | FFmpeg LGPLv2.1 statement + exact configure line | release source-bundle link added from the first public release |
| Open-source licenses | editor | — | component list → full license text, generated from the checked-in third-party inventory (§2) |

- [R19.16-01] The FFmpeg notice MUST reproduce the ffmpeg.org/legal LGPLv2.1 statement and the exact configure line of the shipped build.
- [R19.16-02] Open-source licenses MUST list every inventory entry, native and JVM; every `.so` in the APK MUST have an entry (§2, Appendix B.3).
- [R19.16-03] From the first public release, the FFmpeg notice MUST link the per-release source bundle.

---

## 20. Backup & interchange formats

**20.1 `.wsbak` layout.**
- [R20-01] MUST: `.wsbak` = zip: `manifest.json` + per-component JSON exports + `playlists/*.m3u8` + `tag-backups/<uuid>.bin`. Structured exports, not raw DB copies — forward-compatible restores with per-component selection.
- [R20-02] MUST: `manifest.json` = `{format:"wsbak", version (integer major), appVersion, schemaVersion, createdAt, tzOffsetMin, components[], roots[{rootKey, label, type}], counts{}}`.
- [R20-03] MUST: manifest component names map 1:1 to §19.14 Components: Settings (settings KV) · Library rules (folder flags + recursion, tagMask, compilationMode, Health Rebind/Ignore overrides) · Ratings & favorites · Stats (play_events, daily_stats, milestones_awarded) · Practice (practice_state, loops, markers) · Stems (stem_registry, stem_profiles, saved_mixes) · Presets (EQ, reverb, visualizer) · Output (output profiles, per-device rules) · Lyrics (DB-only rows) · Tag backups (`tag_backups` rows + their blob files) · Playlists (m3u8 mirror + playlist_items).
- [R20-04] MUST: secrets (every key, token, secret and session key; §4 `secret` settings) are never written to `.wsbak`, JSON exports or logs; the manifest records only "credential present" per key. After restore they are re-entered or re-authorized.
- [R20-05] MUST: exporting a backup or settings file that contains private-scoped data (Library rules with PRIVATE flags, stats/practice rows of PRIVATE songs) requires §16 authentication when reveal method = Biometric/PIN.
- [R20-06] MUST: the library log `.trackforge/stem-silence.json` uses the same `{format, version, payload}` envelope as §20.4.

**20.2 Portable song key & restore.**
- [R20-07] MUST: exports reference songs by `{rootKey, relPath (original case, NFC), cueTrackNo?, fileSize, durationMs}`, never by surrogate id, treeUri or docId. No content hash in v1.1.
- [R20-08] MUST: restore starts with a root-mapping step: the user re-picks or maps each backed-up root (tree URIs differ across installs); mapped roots go through the §5 Access-lost flow. Resolution order: (rootKey, relPath) → normKey → fileSize + durationMs + folded title/artist. Unresolved records go to a pending table, are reported, and are retried after the next scan.
- [R20-09] MUST: restore semantics: Settings and Presets replace. Every other data component replaces per component, except Stats `play_events`, which merge deduplicated by `eventUuid`.
- [R20-10] MUST: Library rules restore before, or atomically with, any component that makes content visible. Restoring without Library rules warns that PRIVATE flags will not be restored. Restoring any component that alters §19.13 settings or folder flags requires §16 authentication.
- [R20-11] MUST: every restore shows a preview (components, counts, roots, unresolved count) and needs confirmation; the DB copy rule of §4 schema evolution applies before a restore writes.

**20.3 Versioning.**
- [R20-12] MUST: envelope and manifest `version` is an integer major. A reader accepts any major ≤ its own, ignores unknown fields, and refuses a newer major with a clear message. A `.wsbak` from any supported prior schema (≥ v9) restores into the current app. A test fixture is kept per version.
- [R20-13] MUST: `.wsviz`, `.wseq`, `.wsmix`, `.wsbak` are frozen identifiers (survive any rename, §0 app identity).

**20.4 Interchange files.**
- [R20-14] MUST: `.wseq`, `.wsviz`, `.wsmix` are single JSON files with `{format, version, payload}` envelopes.
- [R20-15] MUST: `.wsmix` payload = `{kind: mix|profile, match: {normKey, artist, title} (mix only), stems: {<canonicalName>+<rawName> → {gainDb, mute, solo}}}`. Import binds a mix to the current song when match fails, after confirmation.
- [R20-16] MUST: import entry points: ACTION_OPEN_DOCUMENT is primary. The app also registers VIEW/SEND for the four extensions and for `application/json`, `application/zip`, `application/octet-stream`, and accepts a file only when its envelope or manifest validates. Export goes through ACTION_CREATE_DOCUMENT, or shares through a cache-scoped FileProvider with temporary read grants.
- [R20-17] MUST: import validation, off the main thread: preset file ≤256 KB; `.wsbak` ≤10k zip entries, each JSON entry ≤64 MB, JSON depth ≤32; zip paths whitelisted (no zip-slip); non-finite numbers rejected; values clamped to §19 registry ranges; unknown keys ignored; visualizer presets are data only (no shader code).

**20.5 m3u8.**
- [R20-18] MUST: export: single-root playlist → paths relative to the root; multi-root → `<rootLabel>/<relPath>`. Original case, NFC, `#EXTINF:<sec>,<artist> - <title>`. Duplicates kept. PRIVATE songs omitted unless revealed (the `.wsbak` Playlists component includes them under [R20-05]).
- [R20-19] MUST: import resolves each entry, in order: relative to the m3u8 location; exact relPath under any root; casefolded / longest relPath-suffix match across roots; filename + duration. URL-encoded entries are decoded. Variant files map to their canonical song. Entries resolve only inside configured roots (never absolute paths outside them or URLs), and an entry from a non-private folder never resolves into a PRIVATE folder. Unresolved entries are kept as missing items.

**20.6 Schedule & platform backup.**
- [R20-20] MUST: WorkManager schedule, N-version rotation in the chosen SAF folder. Scheduled runs stay under WorkManager constraints and the 10-min worker limit (chunked, resumable); Back up now runs in the foreground.
- [R20-21] MUST: Android Auto Backup and device transfer are limited by `dataExtractionRules` (API 31+) and `fullBackupContent` (≤30): the Room DB, the Keystore-backed secret store, `noBackupFilesDir` (tag backups, art cache) and caches are excluded. `.wsbak` is the only full backup path.
- [R20-22] MUST: the app registers as a handler for all four extensions (per [R20-16]).

---

## 21. Non-functional requirements

**21.1 Performance budgets** (measured per §21.5 on REF-P, release/minified builds, engine at 48 kHz unless stated; figures for other device tiers are provisional):
- [R21.1-01] MUST: cold start → interactive browse: Macrobenchmark `StartupMode.COLD` → `reportFullyDrawn` (first browse page populated), 10k-song DB, p90 <1.2 s (p50 recorded).
- [R21.1-02] MUST: scan on SAF with batched child queries: enumeration + diff ≥2,000 entries/s; full tag read ≥100 files/s on internal storage with 4 parallel fd workers. Art thumbnails and waveforms are post-commit jobs outside the figure. SD card is measured and recorded, not gated.
- [R21.1-03] MUST: search: p95 <30 ms at 50k songs, from query dispatch to result list emitted, warm, fixed query mix, fuzzy + exclusion-flag filtering on.
- [R21.1-04] MUST: audio callback wall time p99.9 ≤50% of the burst period at the active performance mode and burst size (replaces "<2 ms typical").
- [R21.1-05] MUST: 8-lane FLAC stems + stretch + EQ ≤35% of one big core. Worst-case matrix: 8 lanes, 44.1 kHz stems on a 48 kHz stream (resampling case), Balanced resampler, 16-band EQ, reverb on, 0.85× / +2 st; per-thread CPU via simpleperf with decode workers included. Variant-switch and crossfade-overlap peaks are recorded separately, provisional ceiling 50% of one big core. Audiophile (VHQ) resampling is excluded from this scenario and recorded.
- [R21.1-06] MUST: zero underruns (AAudio `xRunCount` = 0) in a 24 h soak: screen off, power-saving mode, playlist mixing source rates, cue, crossfade, stems.
- [R21.1-07] MUST: visualizer holds its FPS cap at default resolution scale: p95 frame time ≤ 1/cap per family, measured with thermal fallback disabled; thermal behaviour (§13) is checked separately.
- [R21.1-08] MUST: Songs/Albums fling at 50k songs with a cold art cache: <1% janky frames (JankStats / FrameTimingMetric). A grid tile shows its placeholder ≤300 ms after scrolling settles. Opening/closing Now Playing drops ≤1 frame. The mixer sheet with 8 live meters holds the display refresh rate.
- [R21.1-09] MUST: app PSS (`dumpsys meminfo`) ≤250 MB in Now Playing with practice and mixer open. Image memory cache ≤1/8 of max heap, trimmed on `onTrimMemory`. Tier-S thumbnail decode ≤10 ms, off the main thread.
- [R21.1-10] MUST: no main-thread disk or SAF I/O (StrictMode penalty in debug builds).
- [R21.1-11] MUST: size: stripped arm64-v8a native ≤8 MB; arm64-v8a APK download ≤20 MB. Distribution form per Appendix B.2 (per-ABI APKs).
- [R21.1-12] MUST: fixture library: generated 50k-song fixture (and its 10k subset) checked in as a generator spec: ≥60% FLAC, ≥20% MP3, remainder AAC/Opus/ALAC/WavPack; ≥5% songs with instrumental variants, ≥1% with stem sets; depth Artist/Album/Song plus loose songs; PRIVATE and EXCL_* folders present.

**21.2 Battery:**
- [R21.2-01] MUST: no wakelocks while paused >30 s (except sleep-timer fade), verified with `dumpsys power`.
- [R21.2-02] MUST: watcher events coalesce into at most one quick scan per §5 debounce window.
- [R21.2-03] MUST: rollups/backups only on WorkManager constraints; rollups are idempotent and watermark-based, so a Doze-delayed run catches up.
- [R21.2-04] MUST: screen-off playback does no UI- or telemetry-driven main-thread work.
- [R21.2-05] MUST: no periodic engine wakeups while paused (no polling maintenance thread).
- [R21.2-06] SHOULD: screen-off playback current on REF-P is measured each milestone; the owner sets the mA figure (build-notes row), and until then a >10% regression against the previous milestone fails.

**21.3 Test plan (MUST):**

*Engine (offline render harness):*
- [R21.3-01] MUST: **offline render harness:** the engine core also builds for host with a deterministic offline `IAudioSink`, an injectable test clock, per-lane and per-stage taps and seedable dither. All engine tests below render audio and assert on output samples, headless on host.
- [R21.3-02] MUST: **DSP null tests:** 16- and 24-bit integer sources (FLAC, WAV, AIFF, ALAC, WavPack). Every stage at identity is hard-bypassed: trim 0, RG off, preamps 0, clip protection inactive, stretch bypassed (1.00×, pitch 0), EQ off, reverb off, isolation both, width 1, balance 0, mono off, output gain 1.0, metronome off, limiter off, dither off, crossfade 0, no profile bindings. Stream rate = source rate (soxr not instantiated), output depth ≥ source depth, smoothers snap, start/seek ramp window excluded, constant bypass delay aligned. Samples at the `IAudioSink` input equal the decoded PCM sample-for-sample (32-bit sources to 24 bits).
- [R21.3-03] MUST: **limiter transparency:** limiter on, content ≤ −3 dBFS → bit-exact after lookahead compensation.
- [R21.3-04] MUST: **DSP correctness:** sample peak ≤ limiter ceiling after dither; EQ magnitude within ±0.1 dB of the analytic biquad; TPDF dither level/spectrum within stated tolerance; parameter changes zipper-free; balance law per §8.1.
- [R21.3-05] MUST: **gapless:** per format, a sine sweep split across 3 tracks renders sample-continuous (≤1 sample) with encoder delay/padding honored; lossy discontinuity ≤ codec noise floor.
- [R21.3-06] MUST: **stretch position-honesty:** cross-correlate output with source; |reported − audible| ≤5 ms over tempo {0.25, 0.5, 0.85, 1.0, 1.5, 2.0} × pitch {−12, 0, +7} × formant on/off; no gap or jump sweeping tempo through 1.00×; loop points stable within ±1 block over 50 passes at 0.5× with no level dip or stutter at the wrap; metronome onset within 1 ms of the grid in output time at 0.5–2.0×.
- [R21.3-07] MUST: **stem-sync:** impulse train per lane, mixed codecs (FLAC/MP3/AAC/Opus) and mixed rates (44.1/48/96 kHz), captured on per-lane taps. Operations: start, N random seeks, 100 loop wraps, a variant/stem switch, a short stem reaching its end, forced starvation of one lane. Tolerance: 0 frames between same-rate lanes, ≤1 frame for resampled lanes; the §8.4 starvation rule holds.
- [R21.3-08] MUST: **variant switch & crossfade:** target lanes land at Ts ±1 frame; equal-gain swap between identical sources has no +3 dB bump; peak deviation ≤0.5 dB and no gap on swap and on song crossfade.
- [R21.3-09] MUST: **loop wrap:** click-free; period = B − A samples; no bus reset (reverb tail carries); minimum loop 100 ms enforced.
- [R21.3-10] MUST: **discontinuities:** offline seeks at 1.00× and 0.5× with reverb on show no first-difference spike and no pre-seek audio after jump + fade; a seek while paused clears stretch and limiter; pause/stop/resume on a full-scale 1 kHz sine is click-free; the metronome leaves music-limiter gain reduction unchanged.
- [R21.3-11] MUST: **RG/R128:** parsing suite plus application: known tags produce measured output gain within ±0.01 dB, precedence per §8.8.
- [R21.3-12] MUST: **reverb:** each built-in preset's impulse response at 44.1/48/96/192 kHz: T30-derived RT60 within ±5% across rates and of the preset table, 1–8 kHz EDC within ±1 dB. CPU during 30 s of silence after reverb stays within 10% of music (denormals flushed).
- [R21.3-13] MUST: **AutoEq:** the HD 650 fixture's imported response matches an independent RBJ evaluation within ±0.2 dB, 20 Hz–16 kHz at 48 kHz; invalid files are rejected whole.
- [R21.3-14] MUST: route-change resume position and DSD output level, each with a numeric tolerance stated in the test.

*Transport & platform:*
- [R21.3-15] MUST: **transport events:** two boundaries 100 ms apart → two item transitions; a decode error on item 2 of 3 advances to item 3; metadata flips at the audible frame.
- [R21.3-16] MUST: **next-track resolution:** one test per §8.3 invalidation trigger; auto-continue gapless; repeat-one with a natural-end crossfade.
- [R21.3-17] MUST: **session timeline:** a queue with a duplicate song plus a 50k all-songs context publishes ≤ H+1+N+K items with unique uids; Auto lists them; auto-continue resumes at the correct context position after a Play Next from outside it.
- [R21.3-18] MUST: **sleep timer:** finish-track with an ∞ loop pauses at the end of the pass; with repeat-one at the end of the repetition; no audio of the next item is heard.
- [R21.3-19] MUST: **volume:** a volume key changes STREAM_MUSIC and leaves engine output gain unchanged. The device volume preset lands on the BT device's index, once per connect session, never within reconnect grace, never after a user adjustment that session, never when `isVolumeFixed` or under Auto projection.
- [R21.3-20] MUST: **output-profile precedence:** a bound EQ/reverb/limiter beats the global toggle; a null limiter follows the global; globals apply with no profile; an unknown BT device resolves to the neutral "Bluetooth (default)" profile.
- [R21.3-21] MUST: **Android 17 hardening:** on API 35 and API 37 with `cmd audio set-enable-hardening throw`: a call >1 min auto-resumes; a navigation prompt ducks at the configured level; unplugging pauses before the route rebuild; AVRCP PLAY after process death resumes the last queue; a BT reconnect inside grace resumes; outside grace playback stays paused unless an opt-in autoplay rule (CDM association) exists, which starts its chosen playlist or fails visibly, never with an exception; autoplay is off by default and never interrupts current playback.

*Library & data:*
- [R21.3-22] MUST: **matcher corpus:** both §6 worked examples verbatim; depth-mixed, suffix-at-every-level, missing-track-number (lenient on/off), diacritics, case, duplicate-key, orphan, per-song-stem-subfolder; dotted stem-set directory (`Mr. Brightside (Stems)/`), dotted filename (`Live 5.15.flac`), same-folder dual format (`Song.flac` + `Song.mp3`); stem-pack-shaped folder in a MAIN root → STEM_PACK_IN_MAIN_ROOT; instrumental-named file in a MAIN root → DUPLICATE_MAIN (no suffix stripping under MAIN); scan-order independence (shuffled enumeration → identical canonical/variant/Health output); a variant root nested in MAIN skipped by the MAIN scan, nested MAIN roots and duplicate trees refused. Each case lists expected normKeys, matches, stem names and Health buckets in a checked-in fixture.
- [R21.3-23] MUST: **identity & reconciliation:** a move/rename matched by size + duration + folded title/artist keeps the songId and its user data; a revoked or unmounted root marks nothing missing; removing a root soft-disables it.
- [R21.3-24] MUST: **schema migrations:** MigrationTestHelper covers the contiguous chain from v9 to current at every version bump; a `.wsbak` from each supported prior schema restores.
- [R21.3-25] MUST: **`the-black.regression`** golden ranking test (§7), seeded from a checked-in fixture file (every row's fields, play count and expected tier), asserting full equality of order and sections; plus fuzzy, exclusion-flag, tier, tie-break, fuzzy-below-exact and flag-toggle-without-reindex tests; the diacritic-folding toggle acts at query time.
- [R21.3-26] MUST: instrumented test creates `search_index` (FTS4, `remove_diacritics=1`) on an API 26 emulator.
- [R21.3-27] MUST: **sort order suite:** articles (The/A/An), accents, case, digits (numeric order), empty values, sort tags, songId final tie-break.
- [R21.3-28] MUST: **tag read corpus:** fixtures with expected normalized values for MP3 (v2.3/v2.4/v1/APE combinations), FLAC with stray ID3, WavPack with APE and embedded cue, M4A, Opus, WAV with INFO + id3 chunk, DSF; covering multi-value lists, totals, dates, MBIDs, comment selection, each rating convention, Shift-JIS cue, CP1251 ID3v2.3 and GBK `.lrc`.
- [R21.3-29] MUST: **tag write safety:** fault injection kills the process mid-write and the file stays playable with original or new tags; per-container restore (FLAC, MP3, MP4, Ogg, APE/WV); a fixture with ≥3 MB of embedded art.
- [R21.3-30] MUST: **cue suite:** embedded/sidecar (sidecar wins), encodings, gapless boundaries; loop and marker positions round-trip child-relative; consecutive children produce exactly one auto transition each with no reopen; multi-FILE sheets go to Health as broken cue; delete and tag edit on a cue child, and delete of a main with variants, behave per §18.3.
- [R21.3-31] MUST: **LRC/SYLT parser suite**, plus lyrics precedence per §15.
- [R21.3-32] MUST: **art:** selection corpus (`front.jpg` vs `back.jpg`, `AlbumArtSmall`, `._front.jpg`, `cover.png` vs `folder.jpg`, webp, multi-disc parent cover, loose songs in an artist folder, large unnamed vs tiny named); replacing `cover.jpg` then a quick scan shows the new art.
- [R21.3-33] MUST: **shuffle pools:** global shuffle and auto-continue into all-songs/search skip EXCL_SHUFFLE folders (recursive and non-recursive); explicitly opened folder/album/artist/playlist contexts are never filtered; anti-repeat window = min(window, pool − 1).
- [R21.3-34] MUST: **practice scope:** stored tempo/pitch/formant/loop never apply outside Practice and never in Auto; restored loops start inactive; count-in runs only for overlay-started playback.
- [R21.3-35] MUST: **stem mix layering:** per-stem top-most wins; Save Mix stores only session deltas; Reset Flat clears tweaks and saved mix only; Always flat keeps the profile; `.wsmix` round-trips.
- [R21.3-36] MUST: **stats capture:** scripted loop, trainer ramp, mid-play variant switch and 0.5× stretch produce the §4 `play_events` fields; the row checkpoints about every 30 s and survives process death; EXCL_STATS filters at query time and is reversible.
- [R21.3-37] MUST: **scrobbling:** eligibility unit tests (30 s floor, min(50%, 4 min) source time, one per load, practice/loop/trainer exclusion, incognito/private, INST/STEMS toggle, EXCL_STATS, no now-playing retry); the queue delivers exactly once, in order, across airplane mode and process death.
- [R21.3-38] MUST: **HTTP clients:** MusicBrainz UA matches `App/Version (contact)` and a token bucket enforces ≤1 req/s; LRCLIB needs no key; Musixmatch runs only with a user key; no Genius client exists.
- [R21.3-39] MUST: **secrets:** no secret value appears in settings export, `.wsbak`, exported logs or settings-search previews; `dataExtractionRules`/`fullBackupContent` exclude per [R20-21].
- [R21.3-40] MUST: **backup:** per-component `.wsbak` round-trip; restore on a fresh install with root mapping resolves by relPath; play_events merge without duplicates; a newer major is refused; import-validation cases per [R20-17] (zip-slip, oversize, NaN, depth).
- [R21.3-41] MUST: **m3u8** round-trip, including missing files, multi-root playlists and PRIVATE omission.
- [R21.3-42] MUST: **settings inventory:** registry keys, types, defaults and ranges equal `settings-inventory.json` exactly; every key has a consumer test or a `disabled-until-Mx` status recorded in build notes.
- [R21.3-43] MUST: **stem silence audit** is idempotent (second run changes nothing).

*Privacy:*
- [R21.3-44] MUST: **private-leak matrix** (instrumentation): seed one PRIVATE and one public folder; PRIVATE titles, art and paths are absent from browse, search (local and REMOTE), the Auto browse/search tree, AVRCP browse, MediaSession metadata (including while revealed), notification and lock screen, widgets, persisted queue/resume state, launcher shortcuts, stats/rollups/recaps/milestones, playlists and m3u8 export, `.wsbak`/JSON exports without auth, the now-playing broadcast, the scrobble queue, recent searches, Library Health, logs. HIDE_REMOTE items are absent from Auto/AVRCP browse and search.
- [R21.3-45] MUST: **incognito:** a scripted incognito or revealed session adds zero rows to `play_events`, `daily_stats`, `scrobble_queue`, History/Recently played, and sends no broadcast.
- [R21.3-46] MUST: **privacy gate:** one test per §16 gated action (§19.13 changes, PRIVATE flag edits, private-folder list, private-scoped export, privacy-altering restore) and per filtered surface; reveal ends on process start, Hide, screen off, timeout and task removal, with playback continuing redacted.
- [R21.3-47] MUST: **indicator truth table:** parameterized over every §10 row.

*Build, security & UI:*
- [R21.3-48] MUST: **license gate:** `avutil_license()`/`avcodec_license()` report LGPL at runtime; FFmpeg `config.h` has CONFIG_GPL = CONFIG_NONFREE = CONFIG_VERSION3 = 0 (script check fails the build); readelf NEEDED / nm show no FFmpeg, soxr or TagLib objects statically linked into the engine `.so`; the Gradle dependency-license report fails on any GPL artifact; every packaged `.so` has a third-party inventory entry.
- [R21.3-49] MUST: **native packaging gate** per Appendix B.2: no `.debug_info`, 16 KB alignment (ELF scan + `zipalign -c -P 16`), exactly one `libc++_shared`, build IDs present, soxr SIMD engine active per ABI, per-format decode/seek smoke; boot + playback on a 16 KB page-size emulator.
- [R21.3-50] MUST: **fuzzing:** libFuzzer targets for the AVIOContext/demux path, TagLib read, and the cue, LRC, m3u8, AutoEq and `.ws*` import parsers; a HWASan job runs the engine suite.
- [R21.3-51] MUST: **instrumentation smoke** on the browse→play→variant-switch→practice path, run on the minified release variant.
- [R21.3-52] MUST: **UI suites:** first-run journey (§18.0 setup, dry-run match preview, empty states); automated Compose accessibility checks on every screen plus a scripted TalkBack pass over the smoke path; screenshot tests at compact/medium/expanded × fontScale 1.0/2.0 × light/dark; Now Playing at 360×640 and 360×800 dp, portrait and landscape, with transport and seekbar fully visible; UI state survives rotation, fold/unfold and resize.
- [R21.3-53] MUST: **citation check:** CI fails on any § reference or requirement ID in code or docs that does not resolve in this plan.

**21.4 Milestone acceptance:**
- [R21.4-01] MUST: a milestone is green when every listed test passes on a recorded commit in the §21.6 tiers, every listed performance gate passes on REF-P per §21.5, and every listed manual check passes on the stated device. Performance gates and migration tests, once introduced, re-run green at every later milestone.
- [R21.4-02] MUST: every MUST/SHOULD ID maps to milestone → §21.3 test → §21.4 gate in a traceability table (`docs/traceability.md`); a MUST with no test or gate blocks its milestone.
- [R21.4-03] MUST: **M1:** offline harness; DSP null + limiter transparency + DSP correctness; gapless harness test for every format with full DSP on (replaces "plays gaplessly"); cue suite; RG/R128 parsing + application; discontinuity, transport-event, next-track and session-timeline tests; crossfade-trigger tests incl. auto-disable; route-change rebuild + output-profile precedence; queue/position restore after process death; settings-search and settings-inventory tests; license and native packaging gates; schema migration chain. Performance: cold start, scan rate, callback p99.9, single-lane full-DSP CPU, single-lane 24 h soak, wakelock rule, size budgets. UX: notification, lock-screen and mini-player controls verified on REF-P (checklist).
- [R21.4-04] MUST: **M2:** matcher corpus; identity & reconciliation; `the-black.regression` + ranking tests; API 26 FTS test; sort order suite; tag read corpus; tag-editor round-trip: for every corpus file, open + save with no edits changes no tag value, editing one field leaves every other value unchanged (lists, totals, full dates, sort tags, MBIDs, POPM counters, extra pictures), and restoring from the backup reproduces the original values, incl. the ≥3 MB art fixture and fault injection; LRC/SYLT, art and shuffle-pool tests; private-leak matrix, incognito and privacy-gate tests (Auto/BT cases re-run against the M1 session); indicator truth table; m3u8 round-trip; counting-rule and `play_events` capture tests; HTTP client tests; Android 17 hardening checks. Performance: search p95, list jank, placeholder, NP transition, main-thread I/O. UX: first-run journey; empty states; navigation + Back behaviour; screenshot matrix incl. EMU-X layouts and a foldable posture/resize keeping playback, queue and browse position; accessibility checks green; Android Auto: a Media3 MediaBrowser test client plus the DHU checklist (browse tree within host limits, transport, PRIVATE/HIDE_REMOTE absent, voice query returns the tier-1 hit first) replace "Auto browse works".
- [R21.4-05] MUST: **M3:** stem-sync, variant-switch, loop-wrap, stretch position-honesty, practice-scope and stem-mix-layering tests; practice memory round-trip (tempo, pitch, formant, BPM/time signature/downbeat; loops, markers, notes and trim always persist); trainer completes a scripted run; stem silence audit idempotence; `.wsmix` round-trip. Performance: 8-lane worst-case CPU + variant-switch/crossfade peaks; stems 24 h soak; PSS ceiling; mixer meters at refresh rate. UX: practice workspace usable at 360×640 dp and in landscape with mixer and loop controls usable together; practice and mixer state survive rotation and resize.
- [R21.4-06] MUST: **M4:** preset import/export round-trips; per-component `.wsbak` backup/restore round-trip incl. fresh-install root mapping; recap golden image from fixture data with the milestone catalog and card fields enumerated; dashboard queries against a fixture DB; scrobble eligibility + exactly-once queue tests; full 24 h soak. Performance: visualizer p95 frame time per family + thermal behaviour; screen-off current per [R21.2-06]; all earlier gates re-run. UX: visualizer reduced-motion and flash compliance; visualizer state survives rotation and resize.

**21.5 Measurement protocol & device matrix (MUST):**
- [R21.5-01] MUST: devices (owner, 2026-11-16):

| ID | Device | Role |
|---|---|---|
| REF-P | owner's daily Android 17 (API 37) phone | performance reference; all §21.1/§21.2 gates; manual checklists; API 37 hardening |
| EMU-26 | API 26 emulator | minSdk floor: functional suites, FTS creation, OpenSL ES path |
| EMU-X | tablet/foldable emulator (expanded width, posture changes) | adaptive layout, screenshot matrix, config-change state |
| EMU-35 | API 35 emulator | hardening checks ([R21.3-21]) |
| EMU-16K | 16 KB page-size emulator | native alignment boot + playback |
| (prov.) | API 26–28 low-end, mid-range, flagship physical devices | provisional tiers; budgets recorded, not gated, until the owner names devices |

- [R21.5-02] MUST: methods: cold start = Macrobenchmark COLD, ≥10 iterations, p50/p90, on a minified benchmark variant with the Baseline Profile; search = microbenchmark over the 50k fixture and fixed query mix, p95; callback = engine wall-time histogram, p99.9 as % of burst period, with burst size and performance mode recorded; stems CPU = simpleperf per-thread over the [R21.1-05] matrix; soak = `xRunCount` over 24 h; visualizer = p95 frame time per family, thermal fallback disabled; jank = JankStats/FrameTimingMetric fling script; PSS = `dumpsys meminfo` at a scripted state; wakelocks = `dumpsys power`; current = on-device battery stats over 30 min screen-off playback.
- [R21.5-03] MUST: every result records device ID, build variant, commit, engine rate, burst, performance mode and fixture version. Until CI exists, a scripted on-device gate (`tools/perf-gate`) produces this record and it is attached to the milestone's build-notes row.
- [R21.5-04] MUST: UI tests use runners that work on Android 17 without Espresso (engineering choice, recorded in build notes): Robolectric + Roborazzi for screenshot and Compose-semantics tests on host; UI Automator / Maestro flows for on-device journeys.

**21.6 CI tiers (MUST):**
- [R21.6-01] MUST: per commit: JVM unit tests, host offline-harness engine tests, lint, license + native packaging gates, settings inventory test, citation check.
- [R21.6-02] MUST: nightly: emulator matrix EMU-26 / API 30 / EMU-35 / API 37 / EMU-X / EMU-16K running smoke, privacy, migration and UI suites; fuzzers for a fixed time budget.
- [R21.6-03] MUST: per milestone: REF-P performance gates, soaks and manual checklists per §21.5.
- [R21.6-04] MUST: until hosted CI exists, the same tiers run from checked-in local scripts; "green" = all tiers pass on one recorded commit.

---

## 22. Deferred module designs (final, build post-M4)

- [R22-01] MUST: DEFERRED seams exist by M1: the `IAudioSink` output boundary (Oboe as first implementation) exposing a volume capability {hardware, platform, none}, and a lane interface with a MIDI lane stub. Each module's tables arrive in the §4 migration that ships it.

**22.1 Smart playlists.** Rule schema: `{group: AND|OR, rules: [{field, op, value}], nestedGroups[]}` + sort + limit, stored as `playlists.kind = SMART` + `rulesJson`. Fields: title, artist, albumArtist, album, genre, year, rating, favorite, playCount, skipCount, lastPlayed, addedDate, duration, codec, bitDepth, sampleRate, folder, hasInstrumental, hasStems, bpm, practiceMinutes. Ops: is / is not / contains / starts / ends / < / > / between / in-last-N-days / is-set. Compiles to SQL; live-updates via Room invalidation. UI: rule-builder rows with grouped AND/OR chips.
- [R22.1-01] MUST: smart playlists behave as contexts everywhere; EXCL_SHUFFLE applies per §9 pool rules; PRIVATE visibility per §16.
- [R22.1-02] MUST: field sources: artist/albumArtist/genre/composer match any value of the §5 list (each value separately); rating = 0–10 half-stars; playCount = counted plays (§14); skipCount = events with endReason SKIP and not completed; practiceMinutes = Σ `play_events.practiceMs`; bpm = `practice_state.bpm` if set, else the tag BPM.
- [R22.1-03] MUST: the built-in Favorites and Recently played lists (§18.1, M2) are fixed queries, not smart playlists, and do not wait for this module.

**22.2 MIDI playback.** FluidSynth as a new lane type rendering at engine rate into the standard bus (full DSP applies). Soundfont manager per §19.15. Tempo = native sequencer rate (artifact-free — bypasses the stretch stage); pitch = coarse transpose + fine tuning. Seek via tick→ms map; duration from the sequence; loops/markers in ms as usual. Polyphony cap 64–256 (default 128), synth gain. `.mid`/`.midi` join the scanner format list behind a flag; no waveform (flat placeholder).
- [R22.2-01] MUST: FluidSynth ships under the Appendix B.3 LGPL checklist and Appendix B.2 packaging rules (pinned NDK, `c++_shared`, 16 KB alignment, inventory entry).

**22.3 Bit-perfect USB output (outline).**
- [R22.3-01] MUST: primary path on API 34+: USB output via `setPreferredMixerAttributes` at the source rate/format, with `MIXER_BEHAVIOR_BIT_PERFECT` when supported and the chain is unity (§21.3 null-test definition). The libusb path (USB host API, UAC1/2 descriptor parsing, isochronous OUT with exclusive claim, integer passthrough bypassing the mixer) is only for API <34 or HALs without bit-perfect support. Native DSD (DoP first) rides these paths.
- [R22.3-02] MUST: passthrough volume uses the DAC's hardware volume control when present; otherwise the user is told output is at a fixed level. Large, isolated module; nothing in the M1 engine may preclude a second output backend behind `IAudioSink` ([R22-01]).

**22.4 Chromecast:** permanently out (ratified) — remote decode bypasses EQ, stems, and practice, which are the product.

**22.5 Deferred to first public release (owner, 2026-11-16).** Distribution is personal sideload until then. Deferred: hosting the per-release LGPL source bundle next to the binary and the EULA clause (Appendix B.3 items 1 and 3); an AAB for Play and Play-only compliance work. The bundles themselves are archived from now on.

---

## Appendix A — Default suffix/pattern reference

- [RA-01] MUST: instrumental suffixes: `" (Instrumental)"`. Stems suffixes: `" (Stems)"`. Suffix lists strip only under their own INST/STEMS roots; nothing is suffix-stripped under a MAIN root.
- [RA-02] MUST: stem-name extraction: final trailing `\s\(([^()]+)\)` of the filename stem.
- [RA-03] MUST: track-number strip `^\d{1,3}[\s.\-_]+` (§6 lenient matching; always for §5 title/trackNo derivation, never to an empty title).
- [RA-04] MUST: extension strip: final segment only, and only when the text after its last `.` is in the scanner's audio-extension list (§8.2, case-insensitive); directory segments are never extension-stripped.
- [RA-05] MUST: disc folder: `^(cd|disc|disk)\s*\d+$` (casefolded).
- [RA-06] MUST: stem pack in MAIN root: a directory with ≥2 audio files where ≥60% of its direct child audio files resolve (after [RA-03]) to stem-registry names or aliases → STEM_PACK_IN_MAIN_ROOT (§19.2 toggle, default on).
- [RA-07] MUST: art candidates: extensions jpg, jpeg, png, webp (case-insensitive); named stems in order cover, folder, front, albumart, album; excluded: dotfiles (incl. `._*`) and stems matching `back|cd|disc|inlay|tray|booklet|matrix|AlbumArtSmall|AlbumArt_.*_Small`.
- [RA-08] MUST: all matcher comparisons casefolded, NFC-normalized, whitespace-collapsed, per path segment.

## Appendix B — FFmpeg build sketch

**B.1 FFmpeg configure.**
- [RB-01] MUST: LGPL-2.1-or-later config: `--disable-gpl --disable-nonfree --disable-everything`, never `--enable-version3`/`--enable-nonfree`/`--enable-gpl`. Then enable demuxers (flac, mp3, ogg, mov/mp4/m4a, wav, aiff, ape, wv, dsf, iff/dff, mpegts, aac [ADTS]); decoders (flac, alac, mp3, mp3float, aac, vorbis, opus, pcm_*, ape, wavpack, dsd_lsbf/msbf[_planar], dst); parsers (flac, mpegaudio, aac, opus, vorbis); protocols (fd) only; swresample. No Dolby or DTS decoders without owner approval.
- [RB-02] MUST: asm enabled on arm64-v8a, armeabi-v7a and x86_64. The exact configure line and build script are archived with each release; `build_android_lgpl.sh` is the source of truth and this list is its minimum.
- [RB-03] MUST: verify: CI fails unless CONFIG_GPL, CONFIG_NONFREE and CONFIG_VERSION3 are 0 (no `|| true`), plus the runtime license check and per-format decode/seek smoke ([R21.3-48], [R21.3-49]).

**B.2 Native build & packaging.**
- [RB-04] MUST: NDK 28.2.13676358 pinned in every module, `:app` included; every prebuilt (FFmpeg, soxr, TagLib, later FluidSynth) is built with it.
- [RB-05] MUST: release ABIs: arm64-v8a, armeabi-v7a, x86_64; x86 is not shipped. Distribution: per-ABI APKs (`splits.abi`, `universalApk = false`); no AAB until the first public release (§22.5).
- [RB-06] MUST: release `.so` files are stripped (CI fails on any `.debug_info`); every `.so` has a GNU build ID; unstripped copies are archived per versionCode keyed by build ID; `debugSymbolLevel` = SYMBOL_TABLE.
- [RB-07] MUST: libffmpeg links with a version script exporting only `av*`/`swr*`, `-Bsymbolic`, no blanket `--whole-archive`, no TEXTREL. Engine: `-fvisibility=hidden -ffunction-sections -Wl,--gc-sections`, -O2 or higher in every variant. Hardening: `-fstack-protector-strong`, `_FORTIFY_SOURCE=2`, full RELRO.
- [RB-08] MUST: every `.so` linked with `-Wl,-z,max-page-size=16384`.
- [RB-09] MUST: all C++ code (TagLib included) uses `c++_shared` from the pinned NDK; exactly one `libc++_shared.so` is packaged; no exception crosses a C-API or JNI boundary.
- [RB-10] MUST: soxr builds with its SIMD path active on each shipped ABI (§2 native SIMD); CI asserts `WITH_CR32S=1` per ABI.

**B.3 LGPL distribution checklist** (operational form of §2; applies to FFmpeg, soxr, TagLib now, FluidSynth when built):
- [RB-11] MUST: (1) each release archives a source bundle: upstream tarballs, patches as `changes.diff`, build scripts, exact configure/CMake lines. Hosting it next to the binary (or a written offer) is deferred to the first public release (§22.5). (2) About & licenses (§19.16) shows the FFmpeg LGPL statement and the exact configure line, and links the hosted bundle once hosted. (3) Before the first public release, the app terms permit modification of the LGPL components and reverse engineering to debug such modifications. (4) LGPL-2.1-or-later only. (5) Library sonames stay recognizable and are loaded dynamically so a user-built replacement can be dropped in. (6) Every patch to an LGPL library is published in the bundle.
- [RB-12] MUST: a checked-in third-party inventory lists every native and JVM component, transitive included (FFmpeg, soxr + pffft, TagLib + utfcpp, signalsmith-stretch/linear, Oboe, Media3, AndroidX; later FluidSynth, libusb); it generates the §19.16 license list. License files are stripped from the APK only when the in-app screen reproduces them.
