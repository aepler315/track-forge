# TrackForge — Product & Engineering Design Plan

**Version 1.0 · Working title: TrackForge (rename = one constants file + `applicationId`) · Status: ratified, build-ready**

## 0. How to read this document

Every decision here was explicitly ratified by the product owner across three design rounds; nothing is speculative. Requirement keywords: **MUST** = non-negotiable behavior, **SHOULD** = expected unless technically blocked (flag deviations in build notes), **DEFERRED** = design is final but implementation is scheduled after M4 — build the data model and interfaces for it now, the feature later. Where this document is silent, choose the least surprising behavior and record the choice in build notes. Do not invent settings not listed in §19; do not omit any that are.

App identity: `applicationId dev.TrackForge.player`. Interchange file extensions: `.wsviz` (visualizer preset), `.wseq` (EQ preset), `.wsmix` (stem mix/profile), `.wsbak` (backup archive). All interchange formats are JSON (zip for `.wsbak`).

---

## 1. Product definition

TrackForge is a local-files Android music player for power users and musicians, positioned against Poweramp with six pillars:

1. **Variant-native library.** A song is one canonical entity; its instrumental and stems are variants discovered from mirrored folder trees. Browse, search, shuffle, and playlists deal only in canonical songs. Variant switching lives on the Now Playing screen and never disturbs the queue.
2. **True stem mixer.** All stems of a song play in sample-sync with per-stem faders, mute, solo — plus saved per-song mixes and global stem profiles ("Drumless").
3. **Musician practice engine.** Pitch-locked tempo, pitch shift with formant preservation, named loops, speed trainer, metronome, markers, waveform seek, per-song practice memory.
4. **Ruthless search.** Strict ranking discipline (§7). The canonical regression case: query `The Black` MUST return the song titled "The Black" first, never a wall of substring matches, and never variant duplicates.
5. **Per-folder autonomy.** Every folder carries a flag matrix (shuffle/search/stats/remote/private exclusions) and a per-field tag mask.
6. **Exhaustive stats.** A listening-analytics subsystem that becomes more informative and entertaining over time: dashboards, streaks, milestones, variant/practice analytics, shareable recap cards.

**Non-goals (permanent unless re-ratified):** streaming services, Chromecast (vetoed — remote decode bypasses the entire engine), audio recording, a full skin engine, a Tasker/broadcast *command* API (outbound scrobble broadcast only), tag-derived browse tabs (genre/year/composer tabs do not exist; the tags themselves are still read, editable, and searchable).

**Targets:** Android 8.0+ (`minSdk 26`, `targetSdk` = current), phones and tablets, Android Auto. Portrait-first, functional landscape.

---

## 2. Platform & stack

| Layer | Choice | Notes |
|---|---|---|
| Language/UI | Kotlin 2.x, Jetpack Compose, Material 3, single-activity | Hilt DI, Coroutines/Flow |
| Persistence | Room (SQLite) + FTS4 index; WorkManager for scans/rollups/backups | Settings live in a typed Room key-value table exposed as Flows (one export path, reactive UI, powers settings search) |
| System media surfaces | Media3 `MediaLibraryService` + `MediaSession` wrapping the custom engine via a `Player` adapter | Gets notification, lock screen, AVRCP, Android Auto. Media3 does **not** decode or render audio |
| Audio engine | Custom native library (C++20): Oboe (AAudio backend, OpenSL fallback) · FFmpeg 7 **LGPL build** (decode/demux, `--disable-gpl`) · TagLib 2 (tag read/write) · libsoxr (resampling) · signalsmith-stretch, MIT (time-stretch/pitch) · custom DSP (EQ, reverb, limiter, dither) | Mandated by ratified scope: N sample-synced stem lanes + pitch-locked stretch + parametric EQ + hi-res output is beyond Media3 |
| Visualizer | OpenGL ES 3.0, `GLSurfaceView`/`SurfaceView` + EGL | Three parameterized renderer families (§13) |
| Storage | Storage Access Framework document trees per library root | Needed for `.lrc` sidecar writes and tag write-back on Android 11+. Native code receives file descriptors via custom `AVIOContext` |

**Licensing constraints (MUST):** FFmpeg configured LGPL-only (no libfdk, no GPL filters); TagLib LGPL/MPL; soxr LGPL; Oboe/Media3/Room Apache-2.0; signalsmith-stretch MIT; FluidSynth (DEFERRED module) LGPL. All LGPL components ship as separately linked `.so` files. Do not add GPL dependencies.

---

## 3. Milestones

Single continuous build, four internal milestones. Each milestone ends with its acceptance criteria (§21.4) green.

**M1 — Engine & foundation.** Native engine with single-lane playback of the full format matrix (§8.2) incl. DSD→PCM; complete DSP bus (trim → RG → stretch[bypassed] → EQ → reverb → spatial → limiter → dither); gapless; three-trigger crossfade; cue (embedded + sidecar); output policy & per-output profiles; ReplayGain; scanner v1 + database; Folders/Songs browse shell; queue/transport; Media3 session, notification, lock screen; settings framework with registry-backed settings search.

**M2 — Library experience.** All six tabs; search with full ranking spec; folder rules + tag masks + Library Health; variant matching, modes, pill, indicator, fallback; art pipeline; playlists + m3u8 import/export; tag editor + online providers; lyrics (embedded/.lrc/online); stats event capture (dashboards come in M4); widgets; Android Auto; privacy system; device automation.

**M3 — Musician suite.** Multi-lane stems engine + mixer sheet + stem registry + saved mixes + global profiles; practice suite complete: tempo/pitch, loops, markers, metronome, count-in, speed trainer, tap tempo, waveform seek, jump-back, channel isolation, per-song trim & notes; per-song practice memory.

**M4 — Identity & delight.** Visualizer (three families, editor, import/export); stats dashboards, milestones, recap cards, variant & practice analytics; scrobbling; scheduled backups; performance/battery polish pass.

**Deferred backlog (post-M4, specs in §22):** Smart playlists → MIDI playback (FluidSynth) → bit-perfect USB driver. Chromecast: never.

---

## 4. Data model

Room entities (key fields only; add timestamps/indices as needed). All file references store both SAF document ID and normalized relative path.

| Entity | Key fields |
|---|---|
| `roots` | id, type {MAIN, INSTRUMENTAL, STEMS}, treeUri, enabled, sortOrder, watch, mappedMainRootId (nullable; for per-root variant mapping) |
| `folders` | id, rootId, relPath, parentId, flags bitfield {EXCL_SHUFFLE, EXCL_SEARCH, EXCL_STATS, HIDE_REMOTE, PRIVATE}, flagsRecursive per flag, tagMask (JSON: per-field enable), compilationMode {AUTO, ALWAYS, NEVER} |
| `songs` | id, folderId, normKey (§6), fileName, docUri, title, artist, albumArtist, album, trackNo, trackTotal, discNo, year, genre, composer, comment, durationMs, codec, sampleRate, bitDepth, bitrate, channels, rgTrackGain/Peak, rgAlbumGain/Peak, r128TrackGain, r128AlbumGain, isCueChild, cueSourceSongId, cueStartMs, cueEndMs, artSource, rating (0–10 half-stars), favorite, addedAt, fileMtime, fileSize, missing |
| `variants` | songId, type {INSTRUMENTAL}, docUri, codec/rate/depth/duration, status {OK, MISSING} |
| `stem_sets` / `stems` | stem_sets: songId, dirDocUri, dirRelPath. stems: stemSetId, rawName, canonicalName (registry alias resolution), docUri, durationMs, fileOrder |
| `stem_registry` | canonicalName, iconKey, colorArgb, sortOrder, aliases (JSON array) |
| `stem_profiles` | id, name, rules (JSON: canonicalName → {gainDb, mute}), absentBehavior {IGNORE} |
| `saved_mixes` | songId (PK), mix (JSON: per-stem gainDb/mute/solo + masterDb), updatedAt |
| `practice_state` | songId (PK), tempo, pitchSemis, pitchCents, formantPreserve, trimDb, bpm, timeSigNum/Den, downbeatOffsetMs, notes, updatedAt |
| `loops` / `markers` | loops: songId, name, aMs, bMs, colorArgb, playCount (0 = ∞). markers: songId, name, posMs, colorArgb |
| `playlists` / `playlist_items` | ordered items store songId **and** relPath (m3u8 fidelity for missing files) |
| `play_events` | id, songId, startedAt, msListened, completed, skippedAtMs (nullable), variantMode {MAIN, INST, STEMS}, stemsAltered, tempoAtPlay, pitchAtPlay, outputDeviceKey, contextType/contextId, sessionId. **Private sessions write no rows at all** |
| `daily_stats` | date, songId (nullable = global row), plays, msListened, skips — nightly rollup job; dashboards query rollups, drill-downs query events |
| `eq_presets` / `reverb_presets` / `viz_presets` | name, payload JSON, builtIn flag |
| `output_profiles` | deviceKey {WIRED, SPEAKER, USB, bt:\<mac\>}, displayName, eqPresetId, reverbPresetId, volumePreset (nullable), rgPreampOffset, balance, width, mono, limiterOn, sampleRateOverride (nullable) |
| `lyrics` | songId, source {EMBEDDED, LRC, ONLINE}, synced, body, offsetMs |
| `tag_backups` | songId, originalTagBlob (BLOB), createdAt — written once before first tag write, restorable |
| `scrobble_queue` | pending submissions with retry state |
| `milestones_awarded` | milestoneKey, awardedAt, payload |
| `settings` | key, type, value (string-encoded) |
| `search_index` | FTS4 virtual table (§7) |

**Settings registry (code, not DB):** every setting is declared once — `key, screen route, title, keywords, type, default, range` — generating the settings UI, the settings-search index, JSON export, and validation. No orphan settings.

---

## 5. Storage & scanner

**Access.** Each root is a SAF tree. Enumerate directories with `DocumentsContract.buildChildDocumentsUriUsingTree` batch queries (never `DocumentFile.listFiles`, which is per-file IPC). Cache document IDs. Native decode receives a dup'd file descriptor per file through a custom FFmpeg `AVIOContext` (seekable).

**Scan pipeline.** Quick scan = diff by (relPath, size, mtime); full scan = re-read all tags. Stages: enumerate → diff → tag extraction (TagLib, native, fd-based; ReplayGain + R128 tags parsed here) → cue resolution → variant matching (§6) → FTS index update → art thumbnail extraction → optional waveform pre-generation. Runs in WorkManager, foreground-notification for full scans, incremental commits so browse is usable mid-scan.

**Change watching.** Where a tree URI resolves to a real path on primary external storage, use inotify (`FileObserver`) on the directory tree; otherwise fall back to `ContentObserver` on MediaStore plus rescan-on-launch. Setting-controlled per §19.1.

**Scanner rules (all in §19.1):** respect `.nomedia` (default on), user glob ignore-list, minimum-duration filter (default off), scan-on-launch (on), watch (on).

**Cue support (MUST).** Embedded FLAC CUESHEET and sidecar `.cue` (UTF-8 / Windows-1252 detection). Each cue track becomes a `songs` row with `cueStartMs/cueEndMs` referencing the source file; source file hidden when "hide cue source" is on (default). Cue children are gapless by construction and exempt from crossfade.

**Tag mask fallback derivation.** When a folder's tag mask disables a field, derive: title = filename minus extension minus leading track number; artist/album = folder names per hierarchy position; trackNo = leading digits of filename; disabled genre/composer/etc. = empty. Derivation is display+search-time (store both raw tag and derived value; the mask picks).

**Compilation rule (ratified).** Folders own grouping: a compilation folder stays one album unit even when per-track artist tags differ. `compilationMode AUTO` (default) shows per-track artists in the track list when tags mismatch; ALWAYS/NEVER override.

**Library Health screen.** Buckets: orphan instrumentals (no main match), orphan stem sets, unmatched stem files inside matched sets (name collisions), duplicate mains (normKey collision — first root by sort order wins, loser flagged), missing files, broken cues, decode failures, songs with no art. Row actions: Locate (re-pick file), Rebind (attach orphan to a chosen main manually — persists as an explicit override in `variants`/`stem_sets`), Ignore (suppress).

---

## 6. Variant & stem matching

The algorithm is the product's spine. It MUST be implemented exactly as specified and covered by the test corpus in §21.3.

**Configuration.** Instrumental root(s), stems root(s); global pair by default, optional per-main-root mapping. Suffix lists (user-editable, §19.2): instrumental suffixes default `[" (Instrumental)"]`, stems suffixes default `[" (Stems)"]` (may be empty when trees already mirror without labeled suffixes). Matching is per-path-segment, case-insensitive, extension-agnostic. Optional lenient toggle: ignore leading track numbers (`^\d{1,3}[\s.\-_]+`), default **off**.

**Root display names are irrelevant.** Each MAIN / INSTRUMENTAL / STEMS tree is its own SAF root (§4 / §19.1). The user may name the stems root "Stems", "Artists", or anything else — that folder name is never part of `relPath` / `normKey`. There is no separate browsable "Artists" catalog of stem files; stems are only reached through a canonical song's Stems mode.

**normalize(relPath):** for each segment: strip extension (final segment only) → strip one trailing configured suffix if present (compare case-insensitively; instrumental list under the instrumental root, stems list under the stems root, both lists for stem-set directories) → Unicode NFC, casefold, collapse internal whitespace, trim. Join with `/`. The result is `normKey`.

**Main index:** every main-root audio file → normKey. Artist / Album / Title for display and search prefer tags, but when a tag-mask field is disabled (or as path fallback), derive from hierarchy: for `Artist/Album/Song.flac`, artist = parent-of-album folder, album = parent folder, title = filename stem (track number stripped when masked). Both ratified depths (`<Artist>/<Song>` and `<Artist>/<Album>/<Song>`) work because normalization is per-segment — depth simply matches depth.

**Instrumental match:** file under instrumental root whose normKey equals a main normKey → `variants` row.

**Stems match (preferred layout):** a *directory* under the stems root whose normKey equals a main normKey → `stem_sets` row; every audio file **directly inside** that directory is a stem.

**Preferred stems tree (MUST support; preferred for new libraries):**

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

**Legacy stems layout (still MUST match):** suffix-labeled mirrors of the main tree, e.g. `Artist (Stems)/Album (Stems)/04 Song (Stems)/04 Song (Bass).flac` — same normKey algorithm, stem name from trailing parenthetical.

**Worked example — preferred layout (MUST pass as a test):**

```
Main:  MainRoot/Big Star/#1 Record/In The Street.flac
       → normKey: big star/#1 record/in the street
Stems: StemsRoot/Big Star/#1 Record/In The Street/
       → directory normKey identical → stem set
       Files: drums.flac, guitar.flac, piano.flac, vocals.flac, …
```

**Worked example — legacy labeled layout (MUST pass verbatim):**

```
Main:  MainRoot/Avenged Sevenfold/City Of Evil/04 Bat Country.flac
       → normKey: avenged sevenfold/city of evil/04 bat country
Inst:  InstRoot/Avenged Sevenfold (Instrumental)/City Of Evil (Instrumental)/04 Bat Country (Instrumental).flac
       → segments each shed " (Instrumental)" → identical normKey → matched
Stems: StemsRoot/Avenged Sevenfold (Stems)/City Of Evil (Stems)/04 Bat Country (Stems)/
       → directory sheds " (Stems)" per segment → identical normKey → stem set
       Files: 04 Bat Country (Bass|Drums|Guitar|Other|Piano|Vocals).flac → six named stems
```

**Non-matches:** orphans go to Library Health, never into the library. Variants and stems are invisible to browse, search, shuffle, playlists, and stats-as-songs; they exist only through their canonical song.

**Stem silence audit (library hygiene, not playback silence-skip).** Many multi-track stem exports are full-song duration with long silent head/tail (or a single mid-file blip). TrackForge MAY scan stem audio under STEMS roots, estimate reclaimable bytes if lead/trail silence were trimmed, and prompt the user with a sensitivity control (threshold dB + max-trim/end). Results are **permanently logged inside the stems tree itself** at:

- `.trackforge/stem-silence.json` (machine-readable source of truth), and optionally
- `.trackforge/stem-silence.md` (human summary)

under each STEMS root. The log is portable with the library; re-scans update entries in place. Actual destructive re-encode/trim of stem files is user-confirmed and out of band from the audit log.

---

## 7. Search

**Index.** FTS4, `tokenizer=unicode61 "remove_diacritics=2"`. Indexed fields with weights: title, artist, albumArtist, album, genre, composer, comment, fileName+relPath (lowest). Only canonical songs, albums, artists, playlists, and folders are indexed; folders/songs under `EXCL_SEARCH` or unrevealed `PRIVATE` folders are filtered at query time (flag changes must not require reindex).

**Ranking (MUST, in strict tier order).** Query is diacritic-folded and casefolded. Within a tier: play count desc, then alphabetical.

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

**Fuzzy layer.** Damerau-Levenshtein against an in-memory term dictionary (titles/artists/albums): distance ≤1 for query terms ≥5 chars, ≤2 for ≥9. Fuzzy results only fill when exact tiers return < 10 items and always rank below every exact tier. Toggleable (§19.7, default on).

**Presentation.** Single field, live-as-you-type (debounced ~120 ms). Results grouped Songs / Albums / Artists / Playlists / Folders; section order adapts to where the strongest tier hit landed (a tier-1 title hit puts Songs first). Variants never appear — mode switching is the Now Playing pill's job.

**Golden regression test `the-black.regression` (MUST ship in CI):** library seeded with the song "The Black", its instrumental variant, and 15 items containing "black" in assorted fields; query `The Black` returns the song first, the instrumental never, and no tier-3+ item above any tier-1/2 item.

**Settings search** reuses the same tokenizer over the settings registry (title + keywords), fuzzy on.

---

## 8. Audio engine (native)

### 8.1 Graph

```
Lane (×1 main/inst, ×N stems):
  demux → decode (FFmpeg) → planar float32 → soxr resample (engine rate) → lane gain (stem fader/mute/solo)

Bus:
  Σ lanes → per-song trim → ReplayGain + preamp (clip-protected) → time-stretch / pitch (bypassed at 1.00×/0)
  → 16-band parametric EQ (+preamp) → reverb → channel isolation (L/R/both) → stereo width → balance → mono
  → master volume → [ + metronome/count-in bus, DSP-bypassing ] → lookahead limiter → TPDF dither (16-bit out) → AAudio
```

Crossfade instantiates two bus graphs (A/B) summed equal-power before the shared limiter/dither/output. FFT tap for the visualizer sits post-reverb pre-limiter (2048-point, ~45 Hz update, mono downmix + per-band energies via lock-free ring). Per-stem RMS meters tap each lane post-gain.

### 8.2 Formats (all M1)

FLAC, ALAC, WAV, AIFF, MP3, AAC, OGG Vorbis, Opus, WavPack, APE (all via LGPL FFmpeg); DSD (DSF/DFF) decoded to PCM then standard pipeline (native DSD out is DEFERRED with the USB driver); embedded + sidecar cue. MIDI: DEFERRED (§22.2).

### 8.3 Threading & buffering

Oboe callback (never blocks, never allocates); per-lane decode worker feeding a lock-free SPSC ring (target ≥500 ms decoded audio per lane); gapless preparer thread pre-opens the next track ~10 s out; UI→engine parameter changes via lock-free message queue, applied at buffer boundaries with 10–30 ms coefficient smoothing (no zipper noise).

### 8.4 Stems synchronization (MUST)

One transport clock in engine-rate frames. All lanes seek/start/loop on identical frame positions; per-lane soxr guarantees rate alignment. Stem set duration = max(stem durations); shorter stems emit silence past their end. Variant/stem switching: open target lanes paused → seek to the current *source-time* position → 30 ms equal-power swap (duration user-set 0–200 ms) → release old lanes. Queue untouched.

### 8.5 Time-stretch / pitch

signalsmith-stretch on the summed bus (guarantees lane sync, one instance of cost). Tempo 0.25–2.00× pitch-locked; pitch ±12 semitones + cents; formant-preserve toggle. Reported playback position = source-time (input-frame consumption), so seekbar/loops/lyrics stay honest under stretch. Metronome joins *after* the stretch stage — clicks are never stretched.

### 8.6 Output policy

AAudio, performance mode setting (auto/low-latency/power-saving). Sample-rate policy **match source**: open stream at source rate when supported, else nearest; forced-rate override list available. On gapless transition with mismatched rates: resample the incoming track to the current stream rate until the track boundary, then reopen — no mid-album gap. Bit depth auto/16/24/32-float; TPDF dither only on 16-bit output. Resampler quality fast/balanced/audiophile = soxr QQ/MQ/VHQ. Route change (device swap) → rebuild stream, apply the new output profile (§19.4), resume position.

### 8.7 Loops, metronome, trainer (engine side)

Loops are source-time regions; wrap is sample-accurate with a 5 ms internal crossfade (click-free); optional finite play count. Metronome: click generator phase-locked to per-song BPM + downbeat offset (tap-tempo sets both), accent pattern from the editable time signature, own gain, bypasses song DSP. Count-in: N metronome bars gate transport start at current tempo. Speed trainer: state machine — start %, increment per completed loop-pass count, target %, on-complete stop or continue.

### 8.8 ReplayGain & limiter

Modes off/track/album/**smart** (default: album gain inside an album context, else track gain). Separate preamps with/without RG data (±15 dB). Clip protection via peak tags (on). R128 tags honored. Protective lookahead limiter (~5 ms) default on, ceiling −0.5 dBFS exposed (−6..0).

---

## 9. Playback semantics & queue

**Model.** Playback context (album / artist / folder / playlist / search results / all-songs) + an explicit queue (Play Next inserts after the last Play-Next item; Add to Queue appends). Queue and position persist across process death. When explicit items drain, auto-continue into the context (default on).

**Shuffle.** Modes: songs · album-blocks (shuffle albums, tracks in order) · artist-blocks · within-context. Anti-repeat window (default last 32, 0–500), reshuffle-on-wrap (on). **Exclusion rule (MUST):** global shuffle and any auto-continue pool skip songs in `EXCL_SHUFFLE` folders (per-flag recursion honored); explicitly opening such a folder and shuffling *it* works normally.

**Repeat** off/queue/one. **Resume on launch** (on): restore queue + position, paused. **Long-track memory** (on): per-song saved position for files > threshold (default 10 min).

**Gapless** default on, cue-aware. **Crossfade:** three independent durations — manual skip, shuffle auto-advance, natural end (all default 0 = off); equal-power; auto-disabled for gapless album continuations and cue children (toggle, default on). **Silence skip** (off): threshold dB + max-trim per end. **Sleep timer:** duration, fade length, finish-current-track (on).

**Audio focus:** transient loss → duck (default, level −12 dB) or pause; calls → pause, resume after (on). Headset/BT button remap: single/double/triple/long → {play-pause, next, previous, jump-back, variant cycle, favorite, none}; defaults play-pause / next / previous / none.

---

## 10. Variants & stems behavior

**Global mode selector:** Main | Instrumental | Stems. Sticky until changed (survives app restarts; startup setting = resume last mode). **Not** per-song by default — per-song stickiness is expressed only through saved mixes (below).

**Missing variant:** play Main with the pill's missing segment rendered disabled + a small "unavailable" dot; optional auto-skip-instead (default off).

**Indicator (ratified truth table).** A subtle badge appears on Now Playing, the mini-player, and the notification when:

| Mode | Condition | Badge |
|---|---|---|
| Main | — | none |
| Instrumental | active | `INST` |
| Stems | every fader at 0 dB, no mute/solo, master 0 dB, no profile rule applied | none |
| Stems | any deviation from flat | `STEMS` |
| any | selected variant missing, fell back to Main | hollow dot on pill |

**Mixer sheet** (handle on the pill in Stems mode → bottom sheet): one row per stem — registry icon/color, name, fader (−∞…+6 dB), mute, solo (additive; exclusive mode optional) — plus master fader, live per-stem RMS meters, profile dropdown, Save Mix, Reset Flat.

**Persistence layers (all three, ratified), precedence low→high:** flat default → **global stem profile** (rules keyed by canonical stem name, e.g. "Drumless": Drums → mute; absent stems ignored; applies across every song while active) → **saved per-song mix** (explicit save; auto-restored when entering Stems on that song if "enter-stems state" = saved-else-flat, the default) → **session tweaks** (live fader moves; discarded on song change unless saved).

**Stem registry (fully user-customizable, ratified):** canonical names with icon, color, display order, and alias lists ("Vox"→Vocals). Ships pre-seeded with the htdemucs_6s set (Vocals, Drums, Bass, Guitar, Piano, Other) plus common extras (Keys, Synth, Strings, Brass, FX) — all editable/deletable. Unknown names render with the generic appearance. Fader order: registry order (default) or file order.

---

## 11. Practice suite

Practice is an overlay state on Now Playing (§18.5). **Per-song practice memory default ON** — remembers tempo, pitch, formant setting, loops, markers, saved mix, trim, BPM/time signature, notes; restored on song load; clearable per song.

| Tool | Spec |
|---|---|
| Tempo | 0.25–2.00×, pitch-locked, fine step 0.5%, reset chip |
| Pitch | ±12 semitones + cent fine-tune; formant preserve (default on) |
| Loops | Unlimited named/colored loops per song; A-B set from transport or waveform; ±10 ms nudge per endpoint (step configurable); loop count ∞ or N |
| Speed trainer | start %, increment, passes-per-step, target %, on-complete stop/continue |
| Count-in | 0–4 bars (default 1) of metronome at current tempo before start |
| Metronome | sound set, accent pattern from editable time signature (default 4/4), volume, visual flash; phase-locked to stored BPM + downbeat offset |
| Tap tempo | sets and stores per-song BPM + downbeat phase |
| Waveform | on-demand generation + LRU cache (default; cap 500 MB) or pre-generate on scan; zoomable seek; optional L/R split; loop regions and markers drawn on it |
| Markers | named, colored, tap-to-jump |
| Jump-back | button, default 5 s (1–60) |
| Channel isolation | L / R / both |
| Per-song trim | ±15 dB, pre-RG in the chain |
| Notes | free text per song |

Waveform peak files: 8-bit min/max pairs at ~50 px/s, stored in cache dir keyed by songId+mtime.

---

## 12. EQ & reverb

**Parametric EQ:** up to 16 bands; per-band type peak / low-shelf / high-shelf / LP / HP / notch; 10 Hz–24 kHz; ±18 dB; Q 0.1–10; preamp. Biquads in transposed direct form II, float64 coefficient computation, smoothed parameter interpolation. UI: draggable curve editor + numeric entry, A/B compare, optional live spectrum overlay. Presets: save/load, import/export `.wseq` (JSON), **AutoEq parametric import** (parses "Preamp: x dB" + "Filter N: ON PK Fc … Gain … Q …" text). Bindable to output profiles.

**Reverb:** Dattorro plate topology. Presets Room/Studio/Hall/Plate/Cathedral/Custom; params decay 0.1–10 s, pre-delay 0–200 ms, damping, diffusion, wet/dry, wet low-cut 20–1000 Hz. Default off; per-profile bindable.

**Per-output profiles** (WIRED / SPEAKER / USB / each named BT device): each binds EQ preset, reverb preset, optional volume preset, RG preamp offset, balance/width/mono, limiter on/off, optional sample-rate override. Auto-applied on route change.

---

## 13. Visualizer

**Surfaces:** fullscreen (tap art in immersive) and ambient-behind-art on Now Playing (opacity slider). AMOLED-true-black friendly.

**Three preset families (ratified), each a parameterized GLES3 renderer:**
1. **Geometric** — symmetric polygon/line systems: geometry family, symmetry order, rotation speed, line weight, glow.
2. **Particle Nebula** — GPU particle system: count, gravity/drag/turbulence, attractors, emission-on-beat.
3. **Psychedelic** — feedback framebuffer + kaleidoscope/warp shader + palette cycling (MilkDrop-adjacent without a scripting engine).

**Preset = JSON (`.wsviz`), importable/exportable/shareable (MUST):** family, family params, palette (fixed list or art-derived), FFT routing matrix (band ranges → size/speed/color/emission), beat sensitivity, bloom/trails, background. Bundled presets per family + user presets; auto-cycle (off, interval) with beat-reactive transitions.

**Performance:** FPS cap (default 60), resolution scale, battery-saver behavior (reduce/off), thermal auto-fallback via `PowerManager` thermal status. No node editor in v1 (ratified out of scope).

---

## 14. Stats & scrobbling

**Counting rule:** a play counts at ≥50% listened **or** ≥4 minutes (both editable). Skips log position. Folder `EXCL_STATS` honored; private/incognito sessions write **nothing**.

**Event capture (M2)** per §4 `play_events`, including variantMode, stemsAltered, tempo/pitch at play, output device, context. **Nightly rollups** to `daily_stats`.

**Dashboards (M4):** overview cards (time listened, plays, distinct artists/albums) for today/week/month/year/all-time; 24×7 listening-clock heatmap; top songs/artists/albums per period; streaks (consecutive days with ≥1 counted play); milestone badges with optional notifications ("1,000th play of Bat Country"); **variant analytics** — time split Main/Inst/Stems, most-practiced songs by practice-session minutes, and a per-song **tempo-progression chart** (average practice tempo by week — the "getting faster" graph); skip analytics (most-skipped, average skip position); format/bitrate breakdown; discovery feed (first plays this period). **Monthly + yearly recap cards** auto-generated, rendered offscreen (Compose → PNG) and shareable (default on). Retention forever; CSV/JSON export; reset with confirmation.

**Scrobbling (ratified in):** (a) outbound now-playing/state broadcasts compatible with the de-facto `com.android.music.metachanged` / `playstatechanged` pattern plus app-namespaced actions — read-only, feeds third-party scrobblers, default off; (b) native **ListenBrainz** (user pastes token) with offline queue + retry; (c) Last.fm fields (user-supplied API key/secret → session) — present but requires the user's own credentials. Scrobble threshold follows the counting rule. No inbound command API (ratified veto).

---

## 15. Metadata, lyrics, art, tag editor

**Providers (ratified §31):** metadata/tags = MusicBrainz (keyless; MUST send compliant `App/Version (contact)` UA, ≤1 req/s) + Discogs (personal token field). Art = Cover Art Archive (via MBID) + Discogs images. Lyrics = **LRCLIB** (keyless, synced `.lrc`, the default) + optional Musixmatch key + optional Genius key (Genius = plain text only). All network fetches are user-initiated; no background scraping.

**Lyrics.** Priority embedded tag > `.lrc` sidecar > online. Fetch = manual per-song button (auto-fetch default off). Fetched synced lyrics saved as a sidecar next to the file via SAF (default on; DB-only fallback for read-only storage). Synced line highlighting, tap-line-to-seek, per-song offset, font size. Line-level sync; enhanced (word-level) LRC parsed but rendered line-level. Under time-stretch, sync uses source-time (already guaranteed by §8.5).

**Album art precedence (ratified):** embedded > `cover.*`/`folder.*` (jpg/png) > any `*.jpg`/`*.png` in the folder > user-assigned. Online art fetched only from the tag-editor interface (candidate picker from CAA/Discogs). Art write mode: embed (default) or write `cover.jpg`.

**Tag editor (ratified: simple, single-song, long-press menu).** Fields: title, artist, album, album artist, track/total, disc, year, genre, composer, comment, art. A **Fetch** button queries MusicBrainz/Discogs and shows tag + art candidates to apply. Writes via TagLib — ID3v2.4 default (v2.3 option), Vorbis comments, MP4 atoms, APE as appropriate. Before the first write to any file, the complete original tag block is stored in `tag_backups` (restore action in the editor). Rating write-back (POPM / RATING / rate atoms) default off. No batch editor in v1.

---

## 16. Privacy system

`PRIVATE` folders are invisible everywhere (browse, search, stats, widgets, Auto, Bluetooth metadata) until revealed. **Reveal default = session toggle** (Folders-tab overflow + Settings); optional biometric/PIN gate (`BiometricPrompt`). Reveal lasts until app close; auto-hide on screen off (default on). While revealed, an **incognito listening session** auto-enables (default on, toggleable): no history, no stats, no recents, no scrobbles — this is the "review while alone" mode. Manual incognito toggle also exists independently. Private content is **never** exposed to Android Auto or Bluetooth browse even while revealed. Optional `FLAG_SECURE` recents-thumbnail hiding (default off).

---

## 17. Devices, automation, Android Auto

**Per-device rules** (each named BT device; wired and USB get the same rule set): auto-resume on connect (on), autoplay-on-connect (off) with start source (last context / playlist / shuffle-all), bound output profile, volume preset, connect delay 0–5 s. Pause on disconnect (on) with 15 s reconnect grace (position held). 

**Android Auto (M2, ratified):** Media3 `MediaLibraryService`; browse tree = configurable tab subset (default Artists/Albums/Playlists/Songs); folder `HIDE_REMOTE` and `PRIVATE` flags always honored; Auto voice/search maps to the §7 ranker. Variant pill is not surfaced on Auto (mode persists from phone).

**Launcher shortcuts:** Shuffle All, Resume, Search, last playlist. **Widgets & notification:** §18.7.

---

## 18. UX specification

### 18.1 Navigation
Single activity; bottom-sheet Now Playing over a tabbed library. Reorderable tab strip, defaults (ratified): **Artists · Albums · Songs · Folders · Playlists · Queue** — all six on, no tag-derived tabs exist. Global search icon → §7 experience. Per-tab: persistent sort, density, grid columns; fast-scroll with alpha bubble; format badges ("FLAC 24/96") toggleable.

Sort options — Artists: name/recently added/most played · Albums: name/artist/year/added/played · Songs: title/artist/album/added/duration/plays/rating · Folders: natural sort (numeric-aware) · Playlists: manual/name/updated.

### 18.2 Browse screens
**Artist page:** header art + play/shuffle; album grid; a **Songs** section beneath for loose files directly in the artist folder (the ratified no-album layout). **Album page:** art header, track list (per-track artists shown per compilationMode), disc groupings. **Folders tab:** root tree; each row shows flag glyphs; **long-press any folder → Folder Rules sheet** — full flag matrix (5 flags × recursive toggles) + tag-mask editor, identical to and synced with Settings §19.1. **Queue tab:** drag-reorder, swipe-remove, context header, jump-to-current.

### 18.3 Song long-press menu
Play next · Add to queue · Add to playlist · Go to artist / album · Variants… (shows availability, jumps to mode) · Practice · Edit tags · Stats (per-song page) · Gain trim · Info (full tech + paths) · Delete file (SAF confirm).

### 18.4 Now Playing (top→bottom)
Minimize chevron · "Playing from <context>" (tap = go to context) · overflow. **Art zone:** horizontal swipe = prev/next; single tap = immersive (art/visualizer fullscreen); double-tap = configurable action (default favorite); long-press = quick menu; ambient visualizer behind art per setting; lyrics overlay toggle button. **Variant pill:** segmented Main | Inst | Stems; missing segments disabled with dot; in Stems mode a mixer handle opens the sheet (§10). Title/artist/album tap-through. Favorite + 5-star rating (visibility toggles). **Seekbar:** bar or waveform style; cue/chapter ticks; active loop region overlaid; pull-down while scrubbing = fine-scrub (drag distance scales precision). **Transport:** shuffle (long-press = mode picker) · prev · play/pause · next · repeat (long-press = modes). **Secondary row (toggleable):** jump-back · practice · sleep timer · EQ · queue. **Tech readout:** `FLAC 24/96 → 24/96 · EQ · RG · ×0.85` (source → output, active processors, tempo if ≠1). Swipe-up = queue peek. Variant badge (§10) lives here, on the mini-player, and in the notification.

### 18.5 Practice overlay
Waveform becomes the primary surface (zoom, loop handles, markers); loop/marker rail with add/rename; tempo + pitch sliders with reset chips; panels for metronome, speed trainer, count-in; tap-tempo pad; channel isolation; trim; notes. Keep-screen-on honored (default on).

### 18.6 Mini-player
Persistent above the tab bar: art, title/artist marquee, play/pause, next; swipe up = expand, swipe away = stop; progress hairline; variant badge.

### 18.7 Notification & widgets
MediaStyle notification: prev/play/next + **two configurable slots** (defaults jump-back, favorite; options: variant cycle, none). Lock-screen art (on). Widgets: 4×1 bar, 4×2 art+controls, 4×4 art+queue; theme-aware; resizable.

### 18.8 Theming
System/light/dark + AMOLED-true-black variant of dark; Material You dynamic color (on); accent-from-art (off). No skin engine (ratified).

---

## 19. Settings suite — complete inventory

Root screen: **search bar over all settings** (registry-backed, fuzzy, jumps to the highlighted setting) above fifteen entries in this order. Types: toggle, slider, dropdown, multi-select, list-editor, folder-picker, text (keys masked), action, editor (sub-screen), info (non-interactive statement of fixed behavior).

### 19.1 Library

| Setting | Type | Default | Notes |
|---|---|---|---|
| Music roots | list-editor | — | add/remove/reorder SAF trees; per-root enable; per-root watch toggle |
| Instrumentals root / Stems root | folder-picker ×2 | unset | global pair |
| Variant mapping | dropdown + editor | Global | Global pair, or per-main-root mapping table |
| Quick rescan / Full rescan | action ×2 | — | foreground-notified |
| Scan on launch | toggle | on | quick scan |
| Watch for changes | toggle | on | inotify or MediaStore observer per §5 |
| Respect .nomedia | toggle | on | |
| Ignore patterns | list-editor | empty | globs |
| Minimum duration filter | toggle + slider | off (0–60 s) | |
| Prefer cue-split tracks | toggle | on | |
| Hide cue source file | toggle | on | |
| Folder Rules | editor | — | per-folder: 5 flags × recursive; mirrors long-press sheet |
| Tag mask (per folder) | editor | all fields on | enable/disable title/artist/albumArtist/album/track/disc/year/genre/composer/comment; disabled → §5 derivation |
| Compilation display | dropdown | Auto | Auto / Always per-track artists / Never |
| Library Health | screen | — | §5 buckets + actions |

### 19.2 Variants & Stems

| Setting | Type | Default | Notes |
|---|---|---|---|
| Startup variant mode | dropdown | Resume last | or Always Main |
| Missing variant behavior | dropdown | Fall back to Main | or Auto-skip song |
| Variant indicator | toggle | on | logic fixed per §10 table |
| Instrumental suffixes | list-editor | `" (Instrumental)"` | per-segment, case-insensitive (info row states this) |
| Stems suffixes | list-editor | `" (Stems)"` | |
| Lenient: ignore leading track numbers | toggle | off | §6 |
| Stem Registry | editor | seeded set | name, icon, color, order, aliases; add/edit/delete |
| Unknown stem appearance | dropdown | generic icon+gray | |
| Fader order | dropdown | Registry order | or file order |
| Enter-Stems state | dropdown | Saved mix, else flat | or Always flat |
| Solo mode | dropdown | Additive | or exclusive |
| Stem profiles | editor | one seeded: "Drumless" | rules per canonical name; absent-stem = ignore (info) |
| Variant-switch crossfade | slider | 30 ms | 0–200 |

### 19.3 Playback & Queue

| Setting | Type | Default |
|---|---|---|
| Tap action on song | dropdown | Play in context (· Play only · Enqueue · Ask) |
| Play-next insertion | dropdown | After last play-next item (· Immediately next) |
| Persistent queue | toggle | on |
| Auto-continue into context after queue | toggle | on |
| Shuffle mode | dropdown | Songs (· Album blocks · Artist blocks · Within context) |
| Anti-repeat window | slider | 32 (0–500) |
| Reshuffle on wrap | toggle | on |
| Shuffle exclusions | info | fixed: global shuffle skips flagged folders; explicit in-folder shuffle works |
| Repeat | dropdown | Off (· Queue · One) |
| Resume on launch | toggle | on |
| Long-track position memory | toggle + slider | on, >10 min |
| Gapless | toggle | on |
| Crossfade: manual / shuffle-advance / natural end | slider ×3 | 0 / 0 / 0 (0–10 s) |
| Skip crossfade on gapless albums & cue | toggle | on |
| Silence skip | toggle + sliders | off (threshold −60 dB, max 5 s/end) |
| Sleep timer defaults | editor | 30 min, fade 10 s, finish-track on |

### 19.4 Audio Engine

| Setting | Type | Default |
|---|---|---|
| Output profiles | editor | — (per device: EQ, reverb, volume, RG offset, balance/width/mono, limiter, SR override) |
| AAudio performance mode | dropdown | Auto (· Low latency · Power saving) |
| Sample rate | dropdown | Match source (· forced: 44.1/48/88.2/96/176.4/192) |
| Bit depth | dropdown | Auto (· 16 · 24 · 32-float) |
| Dither (16-bit out) | toggle | on (TPDF, info) |
| Resampler quality | dropdown | Balanced (· Fast · Audiophile) |
| Buffer size | dropdown | Auto (· manual frame sizes) |
| ReplayGain mode | dropdown | Smart (· Off · Track · Album) |
| RG preamp / no-RG preamp | slider ×2 | 0 dB (±15) |
| Clip protection | toggle | on |
| R128 tag support | toggle | on |
| Limiter | toggle + slider | on, ceiling −0.5 dBFS (−6..0) |
| Processing chain | info screen | fixed order per §8.1 |

### 19.5 EQ & Reverb

| Setting | Type | Default |
|---|---|---|
| Equalizer | toggle | off |
| Band editor | editor | 16 bands, type/freq/gain/Q + preamp; curve + numeric; A/B |
| Spectrum overlay | toggle | off |
| EQ presets | editor | save/load/delete; import/export `.wseq`; AutoEq import |
| Reverb | toggle | off |
| Reverb preset + params | editor | Room; decay/pre-delay/damping/diffusion/wet-dry/wet low-cut |

### 19.6 Practice

| Setting | Type | Default |
|---|---|---|
| Per-song practice memory | toggle | on (info lists what's remembered) |
| Tempo fine step | dropdown | 0.5% |
| Formant preserve | toggle | on |
| Loop nudge step | dropdown | 10 ms |
| Default loop count | dropdown | ∞ |
| Speed trainer defaults | editor | start 70%, +2%, 3 passes/step, target 100%, continue |
| Count-in bars | dropdown | 1 (0–4) |
| Metronome sound / volume / visual flash | dropdown, slider, toggle | Woodblock, 80%, on |
| Tap-tempo saves BPM | toggle | on |
| Waveform generation | dropdown | On-demand + cache (· Pre-generate on scan) |
| Waveform cache limit | slider | 500 MB |
| Waveform L/R split | toggle | off |
| Jump-back amount | slider | 5 s (1–60) |

### 19.7 Search

| Setting | Type | Default |
|---|---|---|
| Ranking / variant collapsing / folder exclusions | info ×3 | fixed behaviors, stated plainly |
| Typo tolerance | toggle | on |
| Diacritic folding | toggle | on |
| Index filenames | toggle | on (weighted below tags, info) |
| Recent searches | toggle + clear action | on |
| Live search-as-you-type | toggle | on |

### 19.8 Interface

| Setting | Type | Default |
|---|---|---|
| Theme | dropdown | System (· Light · Dark) |
| AMOLED true black | toggle | off (applies to dark) |
| Material You dynamic color | toggle | on |
| Accent from album art | toggle | off |
| Library tabs | reorder/toggle editor | Artists, Albums, Songs, Folders, Playlists, Queue — all on |
| Per-tab density / grid columns | dropdowns | Comfortable / Auto |
| Fast scroll | toggle | on |
| Format badges | toggle | on |
| NP: variant pill / tech readout / rating / favorite / secondary row / lyrics button / queue peek | toggle ×7 | all on |
| NP: seekbar style | dropdown | Bar (· Waveform) |
| NP: ambient visualizer | dropdown | Off (· Behind art · Full) |
| Gesture: art swipe prev-next | toggle | on |
| Gesture: double-tap art | dropdown | Favorite (· Play/pause · None) |
| Gesture: long-press art quick menu | toggle | on |
| Gesture: seekbar fine scrub | toggle | on |
| Lock screen art | toggle | on |
| Notification custom slots | dropdown ×2 | Jump-back · Favorite (options: variant cycle, none) |
| Widget options | editor | per-widget theme/transparency |
| Haptics | toggle | on |
| Keep screen on in practice | toggle | on |

### 19.9 Visualizer

| Setting | Type | Default |
|---|---|---|
| Preset browser | editor | bundled + user, per-family |
| Ambient opacity | slider | 25% |
| Auto-cycle presets | toggle + interval | off |
| Beat-reactive transitions | toggle | on |
| Preset editor | editor | §13 params |
| FPS cap / Resolution scale | dropdown / slider | 60 / 100% |
| Battery saver behavior | dropdown | Reduce (· Off) |
| Thermal auto-fallback | toggle | on |
| Import / Export preset | action ×2 | `.wsviz` |

### 19.10 Metadata, Lyrics & Online

| Setting | Type | Default |
|---|---|---|
| MusicBrainz | info + toggle | on (keyless; compliant UA, info) |
| Discogs personal token | text (masked) | empty |
| LRCLIB | toggle | on (keyless) |
| Musixmatch API key / Genius API key | text ×2 | empty |
| Auto-fetch lyrics | toggle | off (manual per-song button is primary) |
| Save fetched lyrics as .lrc sidecar | toggle | on (DB fallback, info) |
| Synced highlighting / tap-line-to-seek | toggle ×2 | on |
| Lyrics font size | slider | M |
| Tag write format | dropdown | ID3v2.4 (· 2.3) |
| Back up original tags before first write | toggle | on |
| Rating write-back to tags | toggle | off |
| Art write mode | dropdown | Embed (· cover.jpg) |

### 19.11 Stats

| Setting | Type | Default |
|---|---|---|
| Count threshold | editor | 50% or 4 min (both editable) |
| Folder & private exclusions | info | fixed |
| Milestone notifications | toggle | on |
| Recap cards | toggle | on (monthly + yearly, PNG share) |
| Export stats | action | CSV / JSON |
| Reset stats | action | confirm-gated |
| Now-playing broadcast (scrobblers) | toggle | off |
| ListenBrainz token | text (masked) | empty |
| Last.fm key / secret / connect | text ×2 + action | empty (user-supplied credentials) |

### 19.12 Devices & Automation

| Setting | Type | Default |
|---|---|---|
| Per-device rules | editor | per BT device + Wired + USB: auto-resume on, autoplay off, start source Last context, profile none, volume preset off, delay 0 s |
| Pause on disconnect | toggle | on |
| Reconnect grace | slider | 15 s |
| Button remap single/double/triple/long | dropdown ×4 | Play-pause / Next / Previous / None |
| Transient focus loss | dropdown | Duck (· Pause) |
| Duck level | slider | −12 dB |
| Resume after interruption / after call | toggle ×2 | on |
| Android Auto | toggle + tab multi-select | on; Artists, Albums, Playlists, Songs |

### 19.13 Privacy

| Setting | Type | Default |
|---|---|---|
| Private folders | list (view; edited via Folder Rules) | — |
| Reveal method | dropdown | Session toggle (· Biometric/PIN) |
| Auto-hide on screen off | toggle | on |
| Reveal duration | dropdown | Until app close |
| Incognito session | toggle (also in NP overflow) | off |
| Auto-incognito while private revealed | toggle | on |
| Hide in recents screen | toggle | off |

### 19.14 Backup

| Setting | Type | Default |
|---|---|---|
| Backup folder | folder-picker | unset |
| Components | multi-select | all: settings, database (ratings/stats/practice), playlists (m3u8 mirror), stem profiles, EQ presets, visualizer presets |
| Schedule | dropdown | Off (· Daily · Weekly) |
| Versions kept | slider | 5 |
| Back up now / Restore | action ×2 | per-component restore picker |

### 19.15 Advanced

| Setting | Type | Default |
|---|---|---|
| Rebuild search index / Verify & vacuum DB / Clear waveform cache / Clear art cache | action ×4 | — |
| Logging | toggle + export action | off |
| Experimental flags | screen | empty at launch |
| Battery optimization helper | action | OEM allowlist deep-link |
| **MIDI (DEFERRED)** | greyed screen | soundfont manager (SF2/SF3 import, default + per-file override), polyphony 128, synth gain 0 dB — visible, disabled, labeled |

---

## 20. Backup & interchange formats

`.wsbak` = zip: `manifest.json` (app version, schema version, timestamp, components) + per-component JSON exports + `playlists/*.m3u8` (relative paths). Structured exports, not raw DB copies — forward-compatible restores with per-component selection. WorkManager schedule, N-version rotation in the chosen SAF folder. `.wseq`, `.wsviz`, `.wsmix` are single JSON files with `{format, version, payload}` envelopes; the app registers as a handler for all four extensions.

---

## 21. Non-functional requirements

**21.1 Performance budgets:** cold start → interactive browse <1.2 s (warm DB); scan ≥100 files/s on SAF with batched child queries; search results <30 ms at 50k songs; audio callback CPU <2 ms typical; 8-lane FLAC stems + stretch + EQ ≤35% of one big core on a mid-range SoC; zero underruns in a 24 h soak; visualizer holds its FPS cap at default resolution scale.

**21.2 Battery:** no wakelocks while paused >30 s (except sleep-timer fade); watchers coalesce; rollups/backups only on WorkManager constraints.

**21.3 Test plan (MUST):**
- **DSP null tests:** unity chain (EQ/reverb off, RG off, 1.00×, dither off, matching rates) is bit-exact for integer sources.
- **Matcher corpus:** the §6 worked example verbatim; plus depth-mixed, suffix-at-every-level, missing-track-number (lenient on/off), diacritics, case, duplicate-key, orphan, and per-song-stem-subfolder cases.
- **`the-black.regression`** golden ranking test (§7) plus fuzzy and exclusion-flag ranking tests.
- Cue suite (embedded/sidecar, encodings, gapless boundaries), RG/R128 parsing suite, stretch position-honesty test (loop points stable at 0.5×), stem-sync test (inter-lane offset ≤1 frame after seek), instrumentation smoke on the browse→play→variant-switch→practice path.

**21.4 Milestone acceptance:** M1 = format matrix plays gaplessly with full DSP + profiles, null tests green. M2 = matcher corpus + `the-black.regression` green; Auto browse works; tag editor round-trips with backup blob. M3 = stem-sync test green; practice memory round-trips; trainer completes a scripted run. M4 = preset import/export round-trips; recap card renders; scrobble queue survives airplane mode.

---

## 22. Deferred module designs (final, build post-M4)

**22.1 Smart playlists.** Rule schema: `{group: AND|OR, rules: [{field, op, value}], nestedGroups[]}` + sort + limit. Fields: title, artist, albumArtist, album, genre, year, rating, favorite, playCount, skipCount, lastPlayed, addedDate, duration, codec, bitDepth, sampleRate, folder, hasInstrumental, hasStems, bpm, practiceMinutes. Ops: is / is not / contains / starts / ends / < / > / between / in-last-N-days / is-set. Compiles to SQL; live-updates via Room invalidation. UI: rule-builder rows with grouped AND/OR chips. Smart playlists behave as contexts everywhere (shuffle exclusions still apply).

**22.2 MIDI playback.** FluidSynth as a new lane type rendering at engine rate into the standard bus (full DSP applies). Soundfont manager per §19.15. Tempo = native sequencer rate (artifact-free — bypasses the stretch stage); pitch = coarse transpose + fine tuning. Seek via tick→ms map; duration from the sequence; loops/markers in ms as usual. Polyphony cap 64–256 (default 128), synth gain. `.mid`/`.midi` join the scanner format list behind a flag; no waveform (flat placeholder).

**22.3 Bit-perfect USB output (outline).** USB host API + libusb; UAC1/2 descriptor parsing; isochronous OUT with exclusive claim; integer passthrough bypassing the mixer when chain is unity; native DSD (DoP first) rides this path. Large, isolated module; nothing in the M1 engine may preclude a second output backend behind the `IAudioSink` interface.

**22.4 Chromecast:** permanently out (ratified) — remote decode bypasses EQ, stems, and practice, which are the product.

---

## Appendix A — Default suffix/pattern reference

Instrumental suffixes: `" (Instrumental)"`. Stems suffixes: `" (Stems)"`. Stem-name extraction: final trailing `\s\(([^()]+)\)` of the filename stem. Track-number strip (lenient mode only): `^\d{1,3}[\s.\-_]+`. All comparisons casefolded, NFC-normalized, whitespace-collapsed, per path segment.

## Appendix B — FFmpeg build sketch

LGPL config: `--disable-gpl --disable-everything` then enable demuxers (flac, mp3, ogg, mov/mp4/m4a, wav, aiff, ape, wv, dsf, iff/dff, mpegts) and decoders (flac, alac, mp3, aac, vorbis, opus, pcm_*, ape, wavpack, dsd_lsbf/msbf[_planar]) + protocols (fd, file, pipe) + swresample. Verify final license report emits LGPL.