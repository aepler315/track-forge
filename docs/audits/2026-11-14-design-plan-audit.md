# TrackForge design plan audit — 2026-11-14

Audit of `trackforge-design-plan.md` (v1.0, "ratified, build-ready"). 333 raw findings from 11 lenses plus a completeness-critic round; 319 survived adversarial verification and were merged into 237 items; 14 were refuted.

| Severity | Items |
|---|---|
| blocker | 0 |
| high | 10 |
| medium | 86 |
| low | 128 |
| nit | 13 |

## Verdict

No. The plan is not sound enough to keep building to as-is. The audit holds 96 verified findings, 10 high and 86 medium. None of them disputes the core stack (C++20 engine on Oboe/FFmpeg LGPL/soxr/signalsmith-stretch, Compose/Material 3, Room, the Media3 session wrapper, the GLES visualizer) or the M1-M4 milestone structure. The architecture can stay, and so can the plan's skeleton: §19 settings inventory, §21 test plan and §22 deferrals. The problems are undefined semantics, missing contracts and acceptance that cannot be measured. Performance budgets name no device or method and gate no milestone (A-001). Several MUSTs have no test (A-009). Milestone acceptance is partial and not observable (A-017). The 'ratified' plan was also edited in place: §18.1's four-destination nav now contradicts the six-tab model elsewhere (A-013, A-070). Four things must change before further implementation. (1) Version the plan and adopt a deviation log. (2) Settle the decisions that shape the schema, because each is costly to migrate later: song identity, album/artist entities, the output-profile/device-rule model, practice and stats capture from M2, tag storage and the SQLite strategy. Add a schema-migration policy alongside them (A-020). (3) Write the engine timing contracts before more M3 stem and practice work: the latency model and presentation clock (A-005, A-006), sample-accurate stem seek and variant swap (A-007, A-008), gapless boundary markers (A-045), next-track resolution (A-072) and the engine event channel (A-073). (4) Remove legal exposure before any distribution: drop Genius scraping, and adopt an LGPL distribution checklist with a licenses screen (A-052, A-053, A-054). Many amendments need no owner decision and should simply be made: normKey extension stripping and its tie-break (A-004); the missing tests (A-009, A-057, A-062, A-096) plus an offline render harness (A-048); secrets kept out of exports and backups (A-016); containment for native parsers (A-058); tag-backup blobs moved to files (A-060); and ARM SIMD for soxr (A-076). The list of owner decisions below is not the whole set of fixes.

## Decisions needed from the product owner

1. Adopt build governance or not: plan revision table and bump to 1.1, stable requirement IDs, build-notes deviation log with owner sign-off for any MUST, requirement-to-test traceability, and observable per-milestone acceptance including UX criteria (A-034, A-070, A-017, A-061, A-069).
2. Navigation: ratify §18.1's four destinations (rewrite §3 M2, §19.8, §16 and §18.2, define migration of the stored six-tab preference) or revert to six tabs; also decide where Favorites, History and Recents appear, e.g. as system playlists (A-013, A-067).
3. Output profiles: keep them keyed per device (remove 'bound output profile', add device_rules) or switch to named profiles plus device_rules; either way, ratify that a bound profile's EQ, reverb and limiter override the global DSP toggles (A-002).
4. Song identity and reconciliation: primary key (rootId, relPath) with move detection; root states OK/PERMISSION_LOST/UNMOUNTED with no missing-marking unless the root enumerated; rules for library changes during playback; a portable restore key with per-component merge; recovery from lost SAF grants (A-023, A-024, A-037, A-029, A-051).
5. Practice state scope: applies only while the overlay is open or a per-song 'practice active' flag is set; what Memory OFF restores versus what always persists; count-in only from the overlay; metronome enable as session state (A-003).
6. MAIN-root matcher heuristics: keep them, documenting exact thresholds with a §19.2 toggle and Library Health buckets, or remove them and restore root-typed normalization (A-010).
7. Presentation clock: adopt an engine-published framePosition/presentationTime mapping plus a stretch and limiter latency model for every UI sync and the metronome, and choose the fallback when timestamps are unavailable (A-006, A-005).
8. Performance gating: name three reference devices (low-end API 26-28, a named mid-range SoC, a flagship); set tool, statistic and threshold for cold start, search, scroll jank and the app PSS ceiling; make each a milestone gate (A-001, A-085).
9. Legal: remove Genius or reduce it to a metadata link-out with LRCLIB as the sole keyless lyrics source; commit to the LGPL checklist (per-release source bundle or written offer, EULA permitting reverse engineering, LGPL-2.1-or-later only) and an About & licenses screen (A-054, A-053, A-052).
10. SQLite strategy for FTS remove_diacritics=2: bundle SQLite (Room 2.7+, up from the pinned 2.6.1), raise minSdk to 30, or use remove_diacritics=1 with app-side NFKD folding (A-011).
11. Browse entities: album and artist folder-based or tag-based, with display-name rules; compilation mode per folder in Folder Rules or drop folders.compilationMode; sort keys with an article-stripping toggle and collation (A-018, A-036, A-094).
12. Privacy policy: a per-surface show/generic/suppress table for revealed PRIVATE and HIDE_REMOTE songs; a definition of HIDE_REMOTE; whether folder flags recurse and children can override; reveal-end triggers; system credential via BiometricPrompt or an app PIN; which settings and admin actions need authentication (A-012, A-028, A-040, A-056, A-059).
13. Stats and scrobbling: definitions of msListened, skip and completed, plus per-variant handling; a practice-session definition captured from M2 (play_events columns or a practice_sessions table); fixed scrobble eligibility excluding practice loops, with a variant default; EXCL_STATS scope and whether toggling it is retroactive (A-026, A-014, A-055, A-040).
14. Tag-read policy: store multi-value artist, genre and composer as lists or as strings; rating source precedence and who owns a rating after an in-app edit (tag or user); legacy-encoding detection plus a §19.10 fallback setting (A-091, A-095, A-093).
15. Volume ownership: the platform STREAM_MUSIC owns user loudness and §8.1 master volume becomes an internal output gain, or the app keeps its own master volume; volumePreset as a percentage of the platform stream, applied once per connect session (A-078, A-079).
16. Connect behaviour: auto-resume only within the reconnect grace window; autoplay after grace either dropped or built on a CompanionDeviceManager association, accepting possible silencing on API 37; add a playlist start source (A-042, A-049).
17. Output format: default to a float32 shared stream at the device's native rate, with integer match-source only where the platform honours it (API 34+ USB bit-perfect), or keep §8.6 as written; ratify the sample-rate precedence and the gapless reopen rule (A-019, A-025).
18. Engine discontinuities: adopt a per-event discontinuity policy table (lane fade, stretch, limiter, reverb, EQ); place the metronome after the music limiter with reserved headroom or its own clipper; count-in aligned to the song grid (A-088, A-047).
19. Cue and variant alignment: meaning of 'Prefer cue-split', variant rule for cue children, embedded versus sidecar cue precedence and multi-FILE handling; per-variant and per-stem offsetSamples with automatic estimation, a manual nudge and a stem-trim rule (A-038, A-043).
20. Media3 session timeline: history window H and context look-ahead K (50-100 suggested), stable queue-entry ids, and a pinned minimum Media3 version for the player adapter's system duties (A-071, A-050).
21. Layout: a practice workspace with a waveform rail and a tabbed bottom panel that embeds the mixer; adaptive window-size-class layouts with no orientation locks, replacing portrait-first; Now Playing priority breakpoints for compact screens and large fonts (A-064, A-033, A-063).
22. Mixer layering: the top-most layer per stem wins, or another rule; whether 'Always flat' bypasses the global profile; the active profile stored as a registry setting (A-027).
23. Shuffle: define each mode's pool, and whether EXCL_SHUFFLE covers global shuffle, Shuffle All, connect autoplay and auto-continue into all-songs or search contexts but not explicitly opened ones (A-022).
24. Art and lyrics: user-chosen sources rank first, then synced before unsynced; the folder-art candidate, exclusion and tie-break algorithm, including whether webp counts; art cache keyed by content hash; fetched-art cap (1200 or 1500 px, size limit) and cover.jpg overwrite behaviour (A-021, A-080, A-081, A-082).
25. Distribution: AAB with ABI splits, per-ABI APKs or a universal APK; a per-ABI stripped native-size budget and a download-size target; one pinned NDK version (A-077).
26. First-run flow: pick the main root, then optional variant roots, with a dry-run match preview; root validation that excludes variant subtrees from MAIN scanning and refuses nested MAIN roots (A-032).
27. Reverb: add a Size control (e.g. 0.3-1.5) with buffers preallocated for the maximum size, or raise the decay minimum to what the fixed tank can produce (A-087).

## Blocker (0)

None.

## High (10)

### A-001 — Performance budgets are unmeasurable and gate no milestone
**Severity:** high · **§:** §3 (M4), §8.3, §13, §21.1, §21.2, §21.4 · **Found by:** testability, owner-alignment

**Problem.** Two gaps that make each other worse.

(1) **Nothing gates on the budgets.** §3 makes §21.4 the only milestone gate ("Each milestone ends with its acceptance criteria (§21.4) green."). §21.4 lists only functional criteria. No §21.1 or §21.2 budget is checked at any milestone. Performance appears only as M4's "performance/battery polish pass".

(2) **The budgets can't be measured as written.**
- "Mid-range SoC" and "big core" are undefined.
- The 35% stems figure fixes none of the conditions: engine sample rate (44.1 vs 192 kHz is about 4× the work), resampler quality (QQ to VHQ), stretch ratio, EQ band count, reverb, crossfade overlap. It also doesn't say whether decode workers count.
- "Audio callback CPU <2 ms typical" gives no buffer size and no percentile. On a 96-frame/48 kHz burst, 2 ms is 100% of the deadline.
- Cold start doesn't define "interactive" or the library size.
- Scan rate doesn't say quick or full scan, which storage medium, or whether the art and waveform stages count.
- Search doesn't say p50 or p95, cold or warm, or whether fuzzy matching and flag filtering are included.
- The 24 h soak has no configuration (screen off, performance mode, stems, rate changes).
- "Watchers coalesce" (§21.2) can't be measured.
- The visualizer can "hold its FPS cap" by letting the §13 thermal auto-fallback quietly lower resolution.
- There is no screen-off playback power budget.

Skeptics narrowed the claim. The facts hold, but because nothing gates on these budgets, the immediate effect is that they go unenforced, not that they get disputed. Both gaps have to be fixed together.

**Impact.** Every milestone can go green with no performance check, against the owner's first rule ("Prioritize performance above all else"). The architecture behind the hardest budgets is fixed early:
- M1: bus topology, per-lane SPSC rings of at least 500 ms (§8.3), threading, the A/B crossfade graphs.
- M2: query-time flag filtering, ranking tiers in SQL versus Kotlin.

Yet the 8-lane budget is first exercised at M3, and search is never gated. Defects surface after two or three milestones of dependent code, which means expensive rework. The M4 polish pass has no target to aim at.

**Recommended amendment.**
(a) Add:
> **21.5 Measurement protocol (MUST).** Reference devices (owner names them): one API 26–28 low-end device, one named mid-range SoC, one flagship.
> - Cold start: Macrobenchmark `StartupMode.COLD` → `reportFullyDrawn`, fixed 10k-song DB, p50 + p90.
> - Scan: full scan of a fixed corpus, internal storage and SD card.
> - Search: microbenchmark on a generated 50k-song fixture, fixed query mix, p95, fuzzy + exclusion-flag filtering included.
> - Audio callback: wall-time histogram, p99 as % of buffer period, at the stated burst size and performance mode.
> - Stems CPU: per-thread CPU via simpleperf, decode workers included. Worst-case matrix: 8 FLAC lanes, 48 kHz, Balanced resampler, 16-band EQ, reverb on, 0.85× / +2 st, crossfade overlap and variant-switch peak.
> - Soak: AAudio `xRunCount` = 0 over 24 h; screen off, power-saving mode, playlist mixing source rates, cue, crossfade, stems.
> - Visualizer: p95 frame time per family at default scale, thermal fallback disabled.
> - Battery: screen-off playback mA budget (owner sets the figure); `dumpsys` wakelock check for the >30 s paused rule.

(b) Append to §21.4:
> Performance gates, re-run at every later milestone: **M1** cold start, scan rate, callback p99, single-lane full-DSP CPU, single-lane 24 h soak, screen-off mA, wakelock rule. **M2** search p95 <30 ms at 50k songs, fuzzy + exclusion filtering on. **M3** 8-lane worst-case CPU + variant-switch/crossfade peak + stems soak. **M4** visualizer FPS on the low-end device + thermal behaviour.

(c) In §3 M4, replace "performance/battery polish pass" with "performance/battery tightening pass (all §21.5 gates green since the milestone that introduced them)".

**Decision needed:** Yes — Which reference devices (low-end API 26–28, mid-range, flagship) and which screen-off playback current budget should the gates use?

**Sources:** plan text (§3 L47/L55, §21.1 L659, §21.2 L661, §21.4 L669); V:/Development/.claude/CLAUDE.md

### A-002 — No precedence among output profiles, per-device rules and global DSP toggles
**Severity:** high · **§:** §4 (output_profiles), §8.6, §12, §17, §19.4, §19.5, §19.12 · **Found by:** consistency, ambiguity

**Problem.** The plan describes per-device configuration in two incompatible ways and sets no conflict rules.
- §4 keys `output_profiles` by "deviceKey {WIRED, SPEAKER, USB, bt:<mac>}", so there is one profile per device, "Auto-applied on route change" (§12, §8.6).
- §17 and §19.12 give each device rule a "bound output profile" (default "profile none"), which implies named, reusable profiles.
- Volume preset exists in both `output_profiles.volumePreset` (§4/§12/§19.4) and the device rules (§17/§19.12). That is two sources of truth edited on two screens. The plan also doesn't say whether it is the system STREAM_MUSIC index or the engine's master gain.
- Device-rule fields (auto-resume, autoplay, start source with playlist id, connect delay) have no §4 entity.
- The global toggles (§19.5 Equalizer off, Reverb off; §19.4 Limiter on, Sample rate) have no precedence against the profile's eqPresetId, reverbPresetId, limiterOn and sampleRateOverride. For example, a profile can bind an EQ preset while the global Equalizer is off.
- Also undefined:
  - which profile a never-seen device or "profile none" uses;
  - whether an EQ edit made while on a device changes the bound preset, the profile, or global state;
  - the deviceKey for HDMI, LE Audio (randomized addresses), hearing aids, USB-C headsets and Android Auto projection.

The text contradicts itself rather than staying silent, so §0's "choose the least surprising behavior" fallback doesn't settle it. Skeptics found some sub-claims overstated, but the core precedence contradiction stands. One reports that the existing implementation already produces DSP state that depends on which event fired last.

**Impact.** EQ, reverb and limiter state after a route change is nondeterministic, and two screens edit the same value. The §4 schema will need rework and a persisted-data migration later.

**Recommended amendment.** Apply whichever option the owner picks.
- **(a) One profile per device:** keep §4 `output_profiles` keyed by deviceKey. Delete "bound output profile, volume preset," from §17 and "profile none, volume preset off," from §19.12. Add `device_rules{deviceKey, autoResume, autoplay, startSource, startPlaylistId?, connectDelayMs}`. A never-seen device gets a profile cloned from a "Default" profile.
- **(b) Named profiles:** change §4 to `output_profiles{id, name, eqPresetId, reverbPresetId, rgPreampOffset, balance, width, mono, limiterOn, sampleRateOverride?}` plus `device_rules{deviceKey, autoResume, autoplay, startSource, startPlaylistId?, profileId?, volumePreset?, connectDelayMs}`. "Profile none" uses the global settings.

In either case, add to §12:
> **Profile resolution (MUST).** [Owner picks one] (i) The global Equalizer, Reverb and Limiter toggles are master enables: off bypasses the stage whatever the profile says. Or (ii) a bound profile's EQ, reverb and limiter values override the global toggles while its route is active. EQ and reverb edits write to the active profile's bound preset. Volume preset = the system media (STREAM_MUSIC) volume index, stored in exactly one table. deviceKey is derived from `AudioDeviceInfo` type by a mapping table that covers HDMI, LE Audio (including how randomized addresses are keyed), hearing aids, USB-C headsets and Android Auto.

**Decision needed:** Yes — Are output profiles one-per-device (a) or named and bound by device rules (b), and do global DSP toggles act as master enables or yield to the active profile?

**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L81, L244, L324, L375, L480, L498, L608

### A-003 — Practice memory "restored on song load" re-applies practice state in normal listening
**Severity:** high · **§:** §4, §8.7, §10, §11, §14, §17, §18.5, §19.6 · **Found by:** ambiguity, ux-product

**Problem.** §11 calls Practice "an overlay state on Now Playing" but ties restore to "restored on song load". Nothing limits it to practice mode, or excludes Android Auto, shuffle or BT autoplay. Read literally, a song once practised at 0.70× and −2 st with an A-B loop plays slowed and transposed in shuffle-all, playlists, Auto and BT autoplay. It may also loop, because the plan doesn't say whether restored loops are active. The only cue is the small tech readout ("×0.85"). §11 is explicit, so §0's least-surprising fallback doesn't apply. Skeptics report that an implementation which followed the text literally already hit this. Further gaps:
- Auto-save and explicit save are not distinguished. §10's "session tweaks (… discarded on song change unless saved)" contradicts auto-remember.
- Saved mix is governed by both §10 (explicit Save plus Enter-Stems state) and the §11 toggle.
- With memory OFF, it is unclear whether loops, markers and notes persist (they are separate tables, "unlimited per song"), and whether trim is forgotten. Trim is also offered as "Gain trim" in the long-press menu (§18.3).
- Count-in (default 1 bar; §8.7 "N metronome bars gate transport start") could gate every play, resume, seek and loop wrap, or only starts from the practice overlay.
- The metronome has no on/off state in §19.6 or in the practice state.
- Behaviour with an unknown BPM (no tap tempo; is the TBPM tag used?) is unspecified.
- §4 `play_events.tempoAtPlay` and the practice analytics mix listening plays with practice plays.

**Impact.** Either listening breaks (songs slowed, transposed, looping or preceded by clicks, including in the car, and users struggle to find the cause or clear it), or the practice feature breaks. Rework risk in M3 is high.

**Recommended amendment.** Replace the §11 sentence "**Per-song practice memory default ON** — remembers tempo, pitch, formant setting, loops, markers, saved mix, trim, BPM/time signature, notes; restored on song load; clearable per song." with:
> **Per-song practice memory default ON** — auto-saves on change: tempo, pitch, formant setting, trim, loop selection. Restored only while Practice is active (entered from Now Playing or the long-press menu). Restored loops start inactive until tapped. Outside Practice, songs play at 1.00× / 0 st unless changed in the current session. A Now Playing chip "Practice settings active · Reset" shows whenever tempo, pitch or trim is non-default. Practice state is never applied in Android Auto sessions. Loops, markers, notes and BPM/time signature/downbeat always persist, whatever this toggle is set to. Saved stem mixes are governed solely by §10. Clearable per song.

Other changes:
- **§8.7:** "Count-in: N metronome bars gate transport start only when playback starts from the Practice overlay (not on resume, seek, loop wrap or queue advance)."
- **Metronome:** its enable is session state and is not persisted.
- **BPM source:** the TBPM/BPM tag when present; otherwise the metronome and count-in stay disabled until tap tempo.
- **§4 and §14:** add `practice` (boolean) to `play_events`; the §14 tempo and practice analytics filter on it.
- **§19.6:** update the info row to match.

**Decision needed:** Yes — Confirm practice tempo/pitch/formant/loops restore only inside Practice (never in normal listening or Auto), and say whether per-song trim (also long-press "Gain trim") is practice-only or a listening level correction.

**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L78, L248, L288, L296, L304, L394, L515

### A-004 — normalize() strips "extensions" from dotted stem-set directories; same-root normKey collisions have no tie-break
**Severity:** high · **§:** §5, §6, §21.3, Appendix A · **Found by:** ambiguity

**Problem.** §6 normalize() says "strip extension (final segment only)" and doesn't distinguish files from directories. L115 requires §6 to be "implemented exactly as specified". For stems, the matched final segment is a *directory* (L127). Applied literally, every stem-set directory whose name contains a dot gets cut at its last dot: "St. Anger" becomes "St", "Mr. Brightside" becomes "Mr". The main file "Mr. Brightside.flac" normalizes to "Mr. Brightside", so the two never match. Skeptics confirm this directory case and report that it has already caused a defect in the build.

Two secondary issues, which skeptics narrowed:
- "Extension" is undefined for dotted filenames such as "Live 5.15.flac" or "Song.v2.mp3": it could mean everything after the last dot, or only a known audio extension.
- Matching is extension-agnostic, so "Song.flac" and "Song.mp3" in one folder share a normKey. The §5 duplicate rule only covers collisions across roots ("first root by sort order wins").

**Impact.** Stem sets for any title containing a dot silently land in Library Health as orphans, or match the wrong song. Same-folder dual-format duplicates get an arbitrary winner that can change from one scan to the next.

**Recommended amendment.**
- In §6 normalize(), replace "strip extension (final segment only)" with:
> if the final segment names a file, strip its extension only when the text after its last `.` is in the scanner's audio-extension list (§8.2 formats, case-insensitive); directory segments are never extension-stripped
- In §5 Library Health, replace "duplicate mains (normKey collision — first root by sort order wins, loser flagged)" with:
> duplicate mains (normKey collision — across roots, first root by sort order wins; within one root, lossless beats lossy, then higher bitrate, then §8.2 extension order, then relPath code-point order; loser flagged)
- Add three cases to the §21.3 matcher corpus: a dotted stem-set directory ("Mr. Brightside (Stems)/"), a dotted filename ("Live 5.15.flac"), and a same-folder dual-format pair ("Song.flac" + "Song.mp3").

**Decision needed:** No

**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L109, L115, L121, L127, L687

### A-005 — Time-stretch latency is not modeled in reported position, metronome, bypass or seeks
**Severity:** high · **§:** §8.1, §8.5, §8.7, §11, §15 (Lyrics), §21.3 · **Found by:** audio-engine

**Problem.** signalsmith-stretch has built-in latency equal to inputLatency() + outputLatency(). With the stock presets that is roughly one STFT block (about 100 ms or more), plus one more interval when splitComputation is on. A skeptic who read the vendored header found it larger than the finding stated. §8.5 defines "Reported playback position = source-time (input-frame consumption)", and that position runs ahead of the audible output by the full latency. So the plan doesn't just leave latency out; it names the wrong clock. Consequences:
- (a) The seekbar, lyric highlight and loop/marker overlays run early.
- (b) The metronome is phase-locked to source position but joins after the stretch stage (§8.5), so clicks lead the music by the latency. 100 ms is a 16th note at 150 BPM.
- (c) Under §8.1's "bypassed at 1.00×/0", crossing 1.00× or tapping the reset chip adds or removes about 100 ms of delay and cold-starts the stretcher. The result is an audible jump or gap.
- (d) After a seek, loop start, count-in end or crossfade-B start, the stretcher outputs a latency's worth of silence or ramp-in unless it is primed with seek().
- (e) The §21.3 "stretch position-honesty test (loop points stable at 0.5×)" checks reported positions, so it passes while the audio is offset.

**Impact.** The core practice features (click against the track, loop overlays, tap-to-seek lyrics) are audibly and visibly misaligned, and every tempo reset glitches. Fixing it means rework in the M3 engine core.

**Recommended amendment.**
- In §8.5, replace "Reported playback position = source-time (input-frame consumption), so seekbar/loops/lyrics stay honest under stretch." with:
> The engine maintains a latency model L = stretch inputLatency + outputLatency (+ split interval) + limiter lookahead + output latency (§8.3a, see A-006). Reported position is the *audible* source time: sourceFramesConsumed − inputLatency − (downstream latency × tempo). The metronome schedules clicks from the source time of the sample leaving the stretcher, not from the input cursor. Seek, loop start, count-in end and crossfade-B start prime the stretcher via `seek()` with at least block + interval of preceding input.
- In §8.1, replace "(bypassed at 1.00×/0)" with:
> (stays engaged while the Practice overlay is open, or once tempo or pitch has been non-unity this session; when bypassed, the dry path runs through a latency-matched delay with a ≥20 ms crossfade so toggling never shifts time)
- In §21.3, replace "stretch position-honesty test (loop points stable at 0.5×)" with:
> stretch position-honesty test: cross-correlate the rendered output with the source; |reported − audible| ≤ 5 ms at 0.5×, 1.0× and 1.5×; no gap or jump when sweeping tempo through 1.00×
- The DSP null test aligns for the constant bypass delay. A pure delay stays bit-exact.

**Decision needed:** No

**Sources:** https://github.com/Signalsmith-Audio/signalsmith-stretch; V:/Development/track-forge/engine/audio/src/main/cpp/engine/dsp_stretch.h

### A-006 — No presentation clock or output-latency compensation for tap tempo, visuals, meters and lyrics
**Severity:** high · **§:** §8.5, §8.7, §10 (mixer RMS meters), §11 (tap tempo, metronome visual flash), §13, §15 (Lyrics) · **Found by:** audio-engine

**Problem.** The plan never uses `AAudioStream_getTimestamp` or any output-latency figure. Click and music share one stream, so they stay aligned with each other. Every mapping between audio time and human or UI time, though, is off by the output-path latency: about 10–40 ms on speaker and wired, and 150–300+ ms on A2DP.

Skeptics judge only the tap-tempo part material. Tap tempo records taps in wall time while the user hears delayed audio. The stored downbeat offset is therefore wrong by the output latency plus the stretch latency × tempo. A phase tapped on Bluetooth and replayed on wired stays out of phase permanently. §8.5's "source-time (input-frame consumption)" is the wrong reference clock for this.

Skeptics called the rest overstated. The metronome visual flash, lyric highlight, seekbar, per-stem RMS meters and visualizer all run ahead of what is heard. The meters are tapped before the stretcher and limiter, so they also lead by the stretch latency.

**Impact.** On any non-trivial route, the per-song BPM and downbeat data that the musician features depend on is corrupted. On Bluetooth, visual sync is visibly wrong.

**Recommended amendment.**
- Add:
> **8.3a Presentation clock (MUST).** The engine publishes (framePosition, presentationTimeNs) pairs from Oboe/AAudio `getTimestamp`. Combined with its known DSP latency (stretch + limiter, §8.5), these give a mapping between wall time and audible source time. All UI sync uses this mapping: seekbar, lyrics, loop/marker overlays, meters, metronome flash, visualizer frames. Tap tempo converts tap wall times to audible source times before fitting BPM and phase, so stored downbeat offsets don't depend on the route. Where timestamps are unavailable (OpenSL ES on API 26, some BT stacks), fall back to a latency estimate.
- If the owner ratifies it, add a per-output latency calibration offset to §19. The owner sets its default and range. §0 forbids settings not listed in §19.

**Decision needed:** Yes — Ratify a per-output latency calibration setting (currently barred by §0's "Do not invent settings not listed in §19")?

**Sources:** https://developer.android.com/ndk/reference/group/audio; https://github.com/google/oboe/blob/main/docs/FullGuide.md; https://developer.android.com/ndk/guides/audio/audio-latency

### A-007 — Stem sync lacks sample-accurate seek with pre-roll, and its test can't detect misalignment
**Severity:** high · **§:** §8.1, §8.3, §8.4, §21.3 (stem-sync test), §21.4 (M3) · **Found by:** audio-engine

**Problem.** §8.4 states "All lanes seek/start/loop on identical frame positions; per-lane soxr guarantees rate alignment" but gives no mechanism. Identical transport frame numbers do not mean identical content positions, because FFmpeg seeks land on packet boundaries:
- FLAC frames run to 4096+ samples, and seeks are imprecise without a seektable.
- MP3's bit reservoir needs the preceding frames.
- AAC uses 1024-sample frames with priming.
- Opus requires 80 ms of pre-roll (RFC 7845 §4.6).

Exact alignment means decoding from before the target and discarding up to the exact sample by pts (stream timebase, start_time, skip_samples). The §21.3 test ("inter-lane offset ≤1 frame after seek") compares counters, so it can pass while the audio is misaligned.

Skeptics narrowed the claim:
- With uniform codec and rate, the stems stay aligned with each other.
- The resampler group-delay mismatch ("rate alignment" is not delay alignment) applies only to mixed-rate stem sets, for example 44.1k + 48k.
- The current engine (engine.cpp) already has a start barrier and per-lane underrun handling. The plan doesn't specify either, so a conforming rebuild could omit them, and then a lane that stalls on a SAF read while the others advance desyncs permanently.

**Impact.** Seeks and loop wraps land off-target. Mixed-codec or mixed-rate sets, and any set after an I/O stall, get audible flamming or phasing between stems. The M3 acceptance test does not catch it.

**Recommended amendment.**
- In §8.4, replace "per-lane soxr guarantees rate alignment" with "lane alignment is guaranteed by the rules below", and append:
> **Lane seek (MUST):** seek to at or before target − codec pre-roll (Opus 3840 samples @ 48 kHz; MP3 at least 2 frames; others 1 frame), decode, then discard to the exact target sample by pts.
> **Resampling:** resamplers are primed and their delay compensated so that lane output sample k = source time k/engineRate on every lane. When all lanes share a source rate, resample once after Σ; use per-lane SRC only for odd-rate lanes.
> **Start barrier:** the transport starts only when every lane holds ≥100 ms.
> **Lane underrun:** an underrunning lane emits silence and drops the matching input so it stays locked. It never stalls on its own.
- Update the §8.1 lane diagram for the post-Σ resample.
- In §21.3, replace "stem-sync test (inter-lane offset ≤1 frame after seek)" with:
> stem-sync test: stems carry an impulse at a known sample, in mixed codecs (FLAC/MP3/AAC/Opus) and mixed rates; output impulse alignment ≤1 frame after random seeks and loop wraps

**Decision needed:** No

**Sources:** https://datatracker.ietf.org/doc/html/rfc7845#section-4.6; https://ffmpeg.org/doxygen/trunk/group__lavf__decoding.html; V:/Development/track-forge/engine/audio/src/main/cpp/engine/engine.cpp (per skeptic review)

### A-008 — Variant/stem swap is mis-timed and uses an equal-power fade on coherent material
**Severity:** high · **§:** §8.4, §10, §19.2 (Variant-switch crossfade) · **Found by:** audio-engine

**Problem.** §8.4 says: "open target lanes paused → seek to the current *source-time* position → 30 ms equal-power swap (duration user-set 0–200 ms) → release old lanes."

(1) **Timing.** This is the main problem. Skeptics report it already shows up in the code and no test catches it. Opening the SAF fds, avformat_open, seeking and decode-discard for 1–8 lanes takes tens to hundreds of ms, and the transport keeps moving meanwhile. Seeking to "the current" position therefore leaves an offset equal to the preparation time. A misaligned crossfade between correlated signals produces comb filtering or a flam.

(2) **Fade law.** This is minor at the 30 ms default and becomes audible toward 200 ms. Main, instrumental and the stem sum are highly correlated and time-aligned. An equal-power (cos/sin) fade between coherent signals peaks at 1.414× (+3 dB) mid-fade. Equal-gain (linear) is the correct law for coherent swaps. The current engine uses cos/sin here.

**Impact.** Every variant switch, the product's signature interaction, either stutters and flams or swells.

**Recommended amendment.**
- In §8.4, replace the sentence that begins "Variant/stem switching:" with:
> Variant/stem switching: choose a swap frame Ts = now + prep margin in source time (adaptive; ≥250 ms for stem sets). Open the target lanes paused, seek them to Ts and pre-roll them (per the lane-seek rule, A-007). The swap starts exactly at Ts, pre-stretch, on all lanes, using an **equal-gain (linear)** fade of the user-set duration (default 30 ms, range 0–200 ms). Then release the old lanes. If the target is not ready by Ts, reschedule; never swap misaligned. Equal-power fades are reserved for crossfades between different songs (§8.1, §9). Queue untouched.
- Add to §21.3 a variant-switch test: target lanes land at Ts ±1 frame, and there is no +3 dB bump when switching between identical sources.

**Decision needed:** No

**Sources:** V:/Development/track-forge/engine/audio/src/main/cpp/engine/engine.cpp; plan text (§8.4 L236, §19.2 L453)

### A-009 — Several MUSTs and ratified invariants have no §21.3 test
**Severity:** high · **§:** §2, §4, §9, §10, §14, §15, §16, §17, §21.3, §21.4, Appendix B · **Found by:** testability
**Problem.** §21.3 has eight test items: DSP null, the matcher corpus, `the-black.regression` with fuzzy and exclusion-flag ranking, the cue suite, RG/R128, stretch position-honesty, stem sync, and instrumentation smoke. None of them covers these MUSTs or ratified invariants:
- **Licensing (§2 L41):** “All LGPL components ship as separately linked `.so` files. Do not add GPL dependencies.” Appendix B says “Verify final license report emits LGPL”, but that check never reaches §21.3 or any gate.
- **Shuffle exclusion (§9):** the MUST rule has no test. The existing exclusion-flag tests cover search ranking only.
- **Private sessions (§4 L78, §14, §16):** “Private sessions write no rows at all” is untested. That covers `play_events`, recents, `scrobble_queue` and outbound broadcasts.
- **Auto/Bluetooth browse (§16, §17):** nothing tests that private content stays out of Auto and Bluetooth browse even while revealed. M1 ships the Media3 session and BT metadata before the M2 privacy system, so this needs a check applied back to the M1 surfaces.
- **MusicBrainz (§15):** the rule “MUST send compliant `App/Version (contact)` UA, ≤1 req/s” is untested.
- **Indicator (§10):** the ratified truth table is untested.

§21.4 M2 acceptance also has no privacy, shuffle-exclusion or remote-redaction criterion.
**Impact.** Every test could pass while the build still has an accidental GPL dependency or static link (legal exposure), privacy leaks, or a MusicBrainz UA or rate violation that gets the app blocked.
**Recommended amendment.** Append to §21.3:
- “**License gate:** a runtime test that `avutil_license()` and `avcodec_license()` report LGPL. A build check (readelf NEEDED / nm) that no FFmpeg, soxr or TagLib objects are statically linked into the engine `.so`. A Gradle dependency-license report that fails the build on any GPL artifact.”
- “**Shuffle pool tests:** global shuffle and auto-continue skip `EXCL_SHUFFLE` folders, with recursive and non-recursive flags both honored. Explicitly shuffling a flagged folder plays it normally.”
- “**Privacy suite:** incognito and revealed sessions leave zero `play_events`, recents and `scrobble_queue` rows, and send no outbound broadcasts. `PRIVATE` and `HIDE_REMOTE` items are absent from the `MediaLibraryService` tree, Auto search, BT metadata, widgets and search, including while revealed.”
- “**HTTP client tests:** the MusicBrainz UA matches `App/Version (contact)`, and a token bucket enforces ≤1 req/s.”
- “**Indicator truth table:** a parameterized test covering every §10 row.”

In §21.4, add “license gate green” to M1. Add “privacy suite, shuffle pool and indicator truth-table tests green” to M2. Run the privacy suite’s Auto/BT cases against the M1 Media3 session once M2 lands.
**Decision needed:** No
**Sources:** plan text (V:/Development/track-forge/trackforge-design-plan.md: L41, L78, Appendix B L691, §21.3 L663–667, §21.4 L669)

### A-010 — Undocumented MAIN-root matcher heuristics violate §6 “exactly as specified”
**Severity:** high · **§:** §5 Library Health, §6, §21.3 · **Found by:** drift
**Problem.** §6 (L115) says the matcher “MUST be implemented exactly as specified”. Its normalize step (L119) strips the “instrumental list under the instrumental root, stems list under the stems root”, so nothing is stripped under MAIN. L172 says “orphans go to Library Health, never into the library”. Commits 6a48b65 and af9c66b added three deviations to `FolderScanner.scanMainRoot` without any plan change:
1. **Stem-pack skip.** FolderScanner.kt:205–226 calls `StemPackDetector.isStemPackDirectory`. Any MAIN directory where at least 2 files, and at least 60% of its files, are named like registry stems is skipped. The skip is logged only to Timber. There is no Library Health row, no setting and no plan rule.
2. **Suffix stripping under MAIN.** L243–247 normalize MAIN paths with both the instrumental and the stems suffix lists.
3. **Collision becomes a variant.** L254–272: when two MAIN files share a normKey and one relPath contains “instrumental”, that file is upserted as an INSTRUMENTAL variant of whichever file was scanned first.

The result depends on scan order. If `Song (Instrumental).flac` is scanned first it becomes the canonical song, and the real main is flagged DUPLICATE_MAIN and hidden.
**Impact.**
- Real albums disappear without trace, for example a two-track folder with `Piano` and `Strings`, or a genuine instrumental album in a main root.
- The wrong file can become canonical.
- The §6 guarantee that variants come only from INSTRUMENTAL/STEMS roots is broken.
- The §21.3 corpus “duplicate-key” and “orphan” cases are invalidated.
**Recommended amendment.** Decide each heuristic separately.

**If kept**, add after §6 “Main index”: “**Main-root heuristics.** (i) A main-root directory in which at least 2 audio files, making up at least 60% of its audio files, match stem-registry names or aliases is not indexed as songs. It appears in Library Health bucket ‘stem pack in main root’ with actions Rebind / Ignore / Index as songs. (ii) Under a main root, both suffix lists are stripped [exact rule]. (iii) On a main-root normKey collision, a file whose path contains ‘instrumental’ [becomes a variant / goes to Library Health bucket ‘instrumental in main root’]. Canonical selection never depends on scan order.” Then:
- Add a §19.2 toggle for each kept heuristic.
- Add the new buckets to the §5 Library Health list (L109).
- Never drop a file or directory silently.

**If removed**, delete the three heuristics and restore root-typed normalization, so that nothing is stripped under MAIN.

**Either way**, add to the §21.3 matcher corpus: “scan-order independence (same corpus, shuffled enumeration order, identical canonical/variant/health output); stem-pack-shaped and instrumental-named folders inside a main root.”
**Decision needed:** Yes — Should each MAIN-root heuristic (stem-pack skip, dual-suffix MAIN normalization, ‘instrumental’ collision → variant) become a ratified §6 rule with Library Health routing and a toggle, or be removed?
**Sources:** V:/Development/track-forge/core/data/src/main/kotlin/dev/trackforge/player/core/data/scan/FolderScanner.kt; V:/Development/track-forge/core/common/src/main/kotlin/dev/trackforge/player/core/common/StemPackDetector.kt; V:/Development/track-forge/core/model/src/main/kotlin/dev/trackforge/player/core/model/HealthIssueType.kt; plan text L109, L115, L119, L172

## Medium (86)

### A-011 — §7 `remove_diacritics=2` cannot be created on framework SQLite at minSdk 26–29, and the plan was never amended
**Severity:** medium · **§:** §1 Targets, §2 Persistence, §4, §7 Index, §19.7 Diacritic folding, §21.3 · **Found by:** consistency, platform, data-architecture, drift, owner-alignment
**Problem.** §7 (L185) specifies “FTS4, `tokenizer=unicode61 "remove_diacritics=2"`”.
- `remove_diacritics=2` was added in SQLite 3.27.0. FTS4 uses the FTS3 module’s unicode61 tokenizer, and older versions of it accept only 0 or 1 and return an error for any other value.
- §1 sets `minSdk 26`. §2 says only “Room (SQLite) + FTS4 index” and never mandates a bundled SQLite.
- Framework SQLite is 3.18–3.22 on API 26–29 and reaches 3.27+ only at API 30. The specified CREATE VIRTUAL TABLE therefore fails on Android 8–10.
- The build already falls back to `remove_diacritics=1` under a §0 build note in SongFts.kt, but that note exists only as a code comment.

Narrowed: `=2` sits in §7’s index line, not under a MUST keyword. The defect is that an infeasible spec was never amended.

Related gaps:
- **Diacritic toggle.** The §19.7 “Diacritic folding” toggle has no consumer and no defined implementation. Tokenizer args are fixed when the table is created, so toggling them requires a reindex.
- **Entity coverage.** §7 indexes “canonical songs, albums, artists, playlists, and folders”. The build indexes songs only and computes artist and album groups separately (LibrarySearchGroups.kt).
- **Weights.** “Indexed fields with weights” has no SQL realization: framework FTS4 has no ranking function, and custom functions cannot be registered.
- **Room version.** The build pins Room 2.6.1, and `BundledSQLiteDriver` needs Room 2.7+.
**Impact.**
- Built literally, database creation crashes on API 26–29.
- The current fallback folds characters with multiple combining marks less thoroughly. That affects the §7 ranking, and the §21.3 diacritics and golden tests now check improvised behavior.
- A later agent could “fix” the code back to `=2` and crash table creation.
- Search behavior differs by API level.
**Recommended amendment.** The owner picks one option, then the plan is amended to match.
- **(a) Bundle SQLite.** §2 Persistence becomes: “Room 2.7+ (SQLite) using the androidx.sqlite bundled driver (`BundledSQLiteDriver`, SQLite ≥3.27) on all API levels + FTS4 index; …”. §7 keeps `=2`. Costs about 1–2 MB per ABI and requires upgrading Room from 2.6.1. FTS5 (bm25 column weights, `^` initial-token anchor) can optionally be ratified separately.
- **(b) Ratify `=1`.** §7 Index becomes: “FTS4, `tokenizer=unicode61 "remove_diacritics=1"`; indexed text and queries are also NFKD-folded with combining marks stripped in Kotlin, stored in normalized shadow columns.” The §19.7 toggle then chooses between the folded and unfolded columns at query time, with no reindex.
- **(c) Raise minSdk to 30** in §1.

Whichever option is chosen:
- Define “weights” as Kotlin-side tie-breakers, or drop them.
- State which entities FTS covers and how artist and album groups are matched.
- Add to §21.3: “instrumented test creates `search_index` on an API 26 emulator.”
**Decision needed:** Yes — Bundle a modern SQLite (Room 2.7+ `BundledSQLiteDriver`, keep `remove_diacritics=2`), ratify `remove_diacritics=1` with Kotlin NFKD folding, or raise minSdk to 30?
**Sources:** https://www.sqlite.org/releaselog/3_27_0.html; https://www.sqlite.org/src/info/7149dacf1d440a19; https://www.sqlite.org/fts3.html#tokenizer; https://developer.android.com/reference/android/database/sqlite/package-summary; https://developer.android.com/kotlin/multiplatform/sqlite; https://coderapp.vercel.app/answer/77337296; V:/Development/track-forge/core/database/src/main/kotlin/dev/trackforge/player/core/database/SongFts.kt; V:/Development/track-forge/core/data/src/main/kotlin/dev/trackforge/player/core/data/search/LibrarySearchGroups.kt; V:/Development/track-forge/gradle/libs.versions.toml; plan text L26, L35, L185, L529

### A-012 — Now-playing metadata for private and HIDE_REMOTE tracks on system surfaces: §16 contradicts itself and HIDE_REMOTE is undefined
**Severity:** medium · **§:** §2, §4 folders flags, §10 Indicator, §14 Scrobbling, §16, §17, §18.7, §19.8 Lock screen art, §19.13 · **Found by:** consistency, security-privacy, ux-product, platform, drift
**Problem.** §16 (L369) hides PRIVATE content from “browse, search, stats, widgets, Auto, Bluetooth metadata” until revealed. It then says private content is “**never** exposed to Android Auto or Bluetooth browse even while revealed”.

Narrowed: the claim that §16 protects only browse was refuted, because these surfaces are hidden before reveal. What remains:
- After reveal, only Auto and BT *browse* are protected.
- The two sentences disagree about BT metadata.
- Nothing says what the MediaSession publishes while a revealed private song plays.

Platform constraint: one Media3 session feeds the notification (API 33+ media controls render from the session), the lock screen (§18.7 “Lock-screen art (on)”), AVRCP now-playing, Auto now-playing, Wear, notification-listener scrobblers, and the §14 `metachanged` broadcast. Splitting local from remote surfaces therefore needs a separate notification projection.

Other gaps:
- `HIDE_REMOTE` appears only as a name, in §4 and §17.
- “Auto-hide on screen off” (on by default) collides with background listening. The plan does not say whether the current private track keeps playing, what happens to private items later in the queue, or whether they stay in the persisted queue.
- “App close” is ambiguous when `MediaLibraryService` keeps the process alive.
- The §19.13 “Reveal duration” dropdown has one value.
- There is no incognito indicator, and whether incognito persists across restarts is unspecified.
- The §10 notification badge can only be done as title/subtitle text on API 33+, and that text then reaches AVRCP, Auto and scrobblers.
- “Lock screen art” cannot apply only to the lock screen; removing artwork removes it everywhere.
- On API 26+, implicit `metachanged` broadcasts never reach manifest receivers, and any app can read them.

Narrowed: these are buildable with the caveats above, not unbuildable.

**Drift.** The audit repair changed `PlaybackPresentation.remote` to always project with revealed = false and to strip HIDE_REMOTE folders. `TrackForgePlayer` publishes that projection as the only session. As a result:
- The phone’s own notification and lock screen show a generic “TrackForge” title even while revealed.
- HIDE_REMOTE content is also scrubbed from local surfaces.
- The code comment still says “while unrevealed”.
**Impact.**
- Private titles and art can reach car displays, lock screens, widgets and third-party scrobblers, or remote metadata goes blank unexpectedly.
- Testers following §16/§18.7 will report the current strict redaction as a bug, or “fix” it and leak private metadata to Bluetooth.
- Auto-hide behavior cannot be tested.
**Recommended amendment.** Replace the last two sentences of §16 with:

“Private content is **never** exposed to Android Auto or Bluetooth browse or search, revealed or not. While the current item belongs to a PRIVATE folder, the session MediaMetadata is redacted (title ‘Private track’, no artist, album or art) on every surface it feeds: notification, lock screen, AVRCP, Auto, Wear and notification listeners. Outbound broadcasts are suppressed. The notification uses VISIBILITY_PRIVATE with a redacted public version. Redaction happens in one place, the Player adapter’s metadata mapping. [If Android Auto is connected, private items cannot be started and the current private item is skipped.]”

Then add:
- **A per-surface table** with rows for notification, lock screen, widgets, AVRCP, Auto now-playing and outbound broadcast, and columns for revealed-PRIVATE and HIDE_REMOTE. Each cell is one of show / generic ‘Private track’ / suppress. If any local surface differs from the remote ones, require a separate notification projection.
- **A definition of HIDE_REMOTE**: omitted from Auto/BT browse and search, generic on AVRCP/Auto now-playing, and [shown / redacted] on local surfaces.
- **Auto-hide on screen off**: either the current track continues redacted and private items are removed from the upcoming queue, or playback pauses. In both cases the persisted queue never keeps private items after reveal ends.
- **Remaining fixes**:
  - Define “app close” precisely.
  - List real Reveal duration options.
  - Show an incognito indicator in Now Playing and the mini-player, and specify whether incognito persists across restarts.
  - Specify the badge as a subtitle suffix, or drop it on API 33+.
  - Rename the setting to “Artwork on system surfaces”.
  - State the broadcast limits in the §19.11 info row.
  - Fix the code comment.
**Decision needed:** Yes — For a playing revealed-PRIVATE track, and separately for HIDE_REMOTE (including the phone’s own notification and lock screen), which surfaces show real metadata, a generic ‘Private track’, or nothing? And while Auto or BT is connected, is private playback redacted or blocked?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md (§4 L68, §14, §16 L369, §17 L377, §18.7 L406, §19.13 L624); https://developer.android.com/media/media3/session/background-playback; V:/Development/track-forge/core/data/src/main/kotlin/dev/trackforge/player/core/data/playback/PlaybackPresentation.kt; V:/Development/track-forge/app/src/main/kotlin/dev/trackforge/player/app/playback/TrackForgePlayer.kt; V:/Development/track-forge/docs/audits/2026-10-06-repair-verification.txt

### A-013 — §18.1 now has four navigation destinations, but six-tab text remains elsewhere in the plan
**Severity:** medium · **§:** §0, §3 M2, §16, §17, §18.1, §18.2, §18.5, §18.6, §19.8, §19.12 · **Found by:** consistency, ambiguity, ux-product, drift
**Problem.** Commit f6dfa30 rewrote only §18.1 (L386): “stable primary navigation: **Library · Folders · Playlists · Search**”. Library holds the Artists · Albums · Songs views, “Queue and Settings are toolbar actions”, and “Legacy six-tab preferences remain stored”.

Six-tab text that is now stale:
- §3 M2 (L51): “All six tabs”.
- §18.2 (L391): “Folders tab”, with long-press → Folder Rules sheet and flag glyphs. FolderBrowseScreen has neither; rules and flags live in RootsScreen. §18.2 also has a “Queue tab”.
- §16 (L369): reveal toggle in the “Folders-tab overflow”. The code puts it in RootsScreen.
- §18.5: Practice as an overlay. The code opens a separate `practice-player` route.
- §18.6 (L403): “Persistent above the tab bar”.
- §19.8 (L542): “Library tabs | reorder/toggle editor | Artists, Albums, Songs, Folders, Playlists, Queue — all on”, plus L543 “Per-tab density / grid columns”. The registry summary for `ui.libraryTabs` still lists six; LibraryTabsScreen edits only three.
- §17 (L377) and §19.12: Auto browse is a “configurable tab subset”.

Other issues:
- Search is a primary destination, but the six-tab model never had a Search tab.
- §18.1 contains build-status text (“Search currently searches songs; the full §7 experience remains planned”, “remain planned where not implemented”) in a document that §0 calls ratified and non-speculative.
- No pattern is given for compact versus medium/expanded widths.

Narrowed: §18.1 states the supersession explicitly, so the shell to build can be determined. “All six tabs” is §3 scope text, not a §21.4 M2 acceptance criterion. The defect is stale text, an undefined effect for the legacy setting, and status prose inside the spec.
**Impact.**
- Implementers following §18.2 or §16 will rebuild long-press rules and the reveal toggle in the wrong place, or undo the nav change.
- §0 (“do not omit any”) forces shipping a six-entry editor whose Folders/Playlists/Queue entries do nothing, against §4 “No orphan settings”.
- What the Auto tab options mean is undefined.
- The registry, key migration and Auto root logic will need rework.
**Recommended amendment.** If the four-destination model is ratified:
- **§3 M2:** replace “All six tabs” with “Four primary destinations (Library · Folders · Playlists · Search); Library views Artists · Albums · Songs”.
- **§18.2:** rename “Queue tab” to “Queue screen”. Separate Folders browse from Music folders management, and say where long-press Folder Rules and flag glyphs live.
- **§16:** replace “Folders-tab overflow” with the chosen location.
- **§18.5:** say whether Practice is an overlay or its own route.
- **§18.6:** “Persistent above the bottom navigation”.
- **§19.8:** replace L542 with “| Library views | reorder/toggle editor | Artists, Albums, Songs — all on (≥1 visible) |”. Rename L543 to “Per-view density / grid columns”. State how legacy six-tab keys migrate or are retired, and update the `ui.libraryTabs` registry summary.
- **§17 and §19.12:** define Auto roots separately, for example “up to 4 browsable roots chosen from Artists/Albums/Songs/Playlists/Folders”.
- **§18.1:** specify a NavigationBar on compact widths and a NavigationRail on medium/expanded. Move all build-status sentences to docs/ux-implementation-status.md.

Otherwise, revert §18.1 to the six-tab strip.
**Decision needed:** Yes — Ratify the §18.1 four-destination model and amend the dependent sections, or revert to six tabs?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md (L51, L369, L377, L386, L391, L403, L542–543); V:/Development/track-forge/docs/ux-implementation-status.md; V:/Development/track-forge/app/src/main/kotlin/dev/trackforge/player/app/MainActivity.kt; V:/Development/track-forge/feature/folders/src/main/kotlin/dev/trackforge/player/feature/folders/FolderBrowseScreen.kt; V:/Development/track-forge/feature/folders/src/main/kotlin/dev/trackforge/player/feature/folders/RootsScreen.kt; V:/Development/track-forge/core/settings/src/main/kotlin/dev/trackforge/player/core/settings/LibraryTabs.kt; V:/Development/track-forge/core/settings/src/main/kotlin/dev/trackforge/player/core/settings/SettingsRegistry.kt

### A-014 — M2 `play_events` cannot feed M4 practice analytics, and “practice session” is undefined
**Severity:** medium · **§:** §0, §3 M2/M4, §4 play_events, §8.4, §8.7, §11, §14, §22.1 · **Found by:** consistency, ambiguity, data-architecture, testability
**Problem.** The M4 dashboards in §14 (L349) need “most-practiced songs by practice-session minutes” and “average practice tempo by week”. §22.1 (L675) smart playlists use `practiceMinutes` and `bpm`. The data model doesn’t support this:
- **Schema.** §4 `play_events` (L78) stores one start-sampled `variantMode`, `stemsAltered`, `tempoAtPlay` and `pitchAtPlay` per row. It has no practice flag (overlay open, loop active, trainer passes) and there is no practice-session entity. `practice_state` (L75) holds per-song settings and records no time.
- **Definition.** “Practice session” is never defined.
- **Mid-play changes.** The speed trainer ramps tempo and variants switch during a play, so a single tempo value misrepresents the “getting faster” chart.
- **Counting rules left open:**
  - whether looped playback (say 20 min on a 30 s loop) is one event, and how it counts toward plays and milestones;
  - whether `msListened` is wall-clock or source time under stretch (at 0.5×, wall time doubles, which changes the ≥50% / ≥4 min rule and time listened);
  - when the row is written (a row written only at track end is lost on process death).

Capture starts in M2 (L347) and the dashboards arrive in M4. §0 requires building the data model for deferred features now.

Narrowed: “history can never be backfilled” was judged overstated. The schema and definition gaps are real.
**Impact.**
- History recorded in M2–M3 yields a wrong or empty variant time split, practice minutes and tempo chart.
- M4 needs a Room migration.
- The M4 queries have no fixture contract.
**Recommended amendment.**
1. Add to §14: “**Practice session:** time during which the Practice overlay is open, a loop is active, tempo ≠ 1.00, pitch ≠ 0, or the speed trainer is running.”
2. Add to §4 one of:
   - (a) `play_segments` | eventId, startSourceMs, endSourceMs, wallMs, variantMode, tempo, pitch, stemsAltered, practiceActive, loopId. A row is written on every mode or tempo change and every loop wrap.
   - (b) `practice_sessions` | songId, startedAt, durationMs, avgTempo (time-weighted), maxTempo, loopId, trainerPasses.

   Either way, add `msListenedSource`, `msListenedWall` and an event UUID to `play_events`.
3. Extend the §14 counting rule: “Counting uses source time; one play per event regardless of loop passes or trainer steps. The row is written at start and checkpointed about every 30 s.”
4. Capture this from M2/M3, as §0 requires. Add an M2 test that asserts event fields for scripted scenarios: loop, trainer ramp, mid-play variant switch, and 0.5× stretch.
**Decision needed:** Yes — How is a practice session defined, and how do looped and stretched playback count toward plays, msListened and milestones (source time or wall time; one play per event or one per loop pass)?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md (L75, L78, L347, L349, L675)

### A-015 — DSP null test: the “unity chain” definition leaves out the default-on limiter, depth matching and a capture point
**Severity:** medium · **§:** §8.1, §8.6, §8.8, §19.4, §21.3, §21.4 M1, §22.3 · **Found by:** consistency, ambiguity, audio-engine, testability
**Problem.** §21.3 (L664) reads: “unity chain (EQ/reverb off, RG off, 1.00×, dither off, matching rates) is bit-exact for integer sources.”

Narrowed: “unity chain” naturally means every stage at identity, which is how §22.3 uses “when chain is unity”. The build’s `DspBus::CalculateUnity()` already reads it that way, so the test is not impossible.

Remaining gaps:
- **Limiter.** The lookahead limiter is on by default, with a −0.5 dBFS ceiling and about 5 ms of lookahead (§8.8 L252, §19.4 L491). The parenthetical names the other default-on stages (RG, dither) but not the limiter.
- **Other stages not named:** trim, clip protection, master volume, balance/width/mono, channel isolation, metronome, stem/master faders, and output-profile bindings (EQ/reverb/limiter).
- **Bit depth.** Output depth is not tied to source depth, and a 24-bit source sent to 16-bit output cannot null. §8.6 offers no 32-bit integer output.
- **32-bit sources.** “Integer sources” includes 32-bit PCM, which cannot round-trip through float32 planar lanes (24-bit significand).
- **Capture point.** None is given. On Android’s shared path AudioFlinger applies volume and mixing, so exactness can only be checked at the engine’s sink.
- **Implementation hazards:**
  - no balance law is specified, and the code applies cos/sin panning whenever width, mono or isolation engages;
  - M/S width at 1.0 is not bit-exact in float;
  - one-pole smoothers can stall 1 ulp short of target;
  - soxr at 1:1 is not guaranteed to be identity;
  - start/seek ramps alter the first samples.
**Impact.** The M1 acceptance criterion (§21.4 “null tests green”) either fails spuriously or gets weakened ad hoc.
**Recommended amendment.** Replace the L664 bullet with:
- “**DSP null tests:** Sources are 16- and 24-bit integer PCM (FLAC, WAV, AIFF, ALAC, WavPack). Every stage at identity is hard-bypassed, not computed: trim 0, RG off, preamps 0, clip protection inactive, stretch bypassed (1.00×, pitch 0), EQ off, reverb off, isolation both, width 1, balance 0, mono off, master volume 1.0, metronome off, limiter off, dither off, crossfade 0, no output-profile bindings. Stream rate equals source rate (soxr not instantiated), and output depth is at least source depth. Smoothers snap to target, and the start/seek ramp is disabled or its window excluded. Samples captured by a test sink at the `IAudioSink` input equal the decoded PCM (int / 2^(N−1)) sample-for-sample. 32-bit integer sources must match to 24 bits.”
- “**Limiter transparency:** with the limiter on and content peaking at or below −3 dBFS, output is bit-exact after compensating the lookahead delay.”

Add to §8.1: “Balance law: linear attenuation of the opposite channel, 0 dB at center.”
**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md (L221, L252, L491, L664, L669, §22.3 L679); V:/Development/track-forge/engine/audio/src/main/cpp/engine/dsp_bus.cpp

### A-016 — API tokens and secrets are plain settings that flow into JSON export, `.wsbak`, logs and Android Auto Backup
**Severity:** medium · **§:** §2 Persistence, §4 Settings registry, §14, §19 types, §19.10, §19.11, §19.14, §19.15 Logging, §20 · **Found by:** licensing-online, security-privacy, data-architecture, owner-alignment
**Problem.** §2 (L35) says “Settings live in a typed Room key-value table exposed as Flows (one export path…)”. §4 (L89) says every setting generates “the settings UI, the settings-search index, JSON export, and validation”, with no secret or exclude-from-export attribute.

Credentials are ordinary settings (SettingsRegistry.kt:556–619):
- the Discogs personal token and ListenBrainz token are marked “(masked)”;
- the Musixmatch and Genius keys are plain “text ×2”, not even masked;
- the Last.fm key/secret are ordinary settings.

The Last.fm session key produced by §14’s “→ session” is not in the inventory at all. “text (keys masked)” (L415) affects only the UI.

Ways the credentials leave the device:
- **`.wsbak`.** §19.14 (L634) defaults Components to “all: settings, …”, and §20 then writes an unencrypted zip of per-component JSON to a user-chosen SAF folder that is often cloud-synced and is shareable.
- **Logs.** §19.15 Logging has an export action.
- **Android backup.** The plan says nothing about Auto Backup or device transfer. The manifest ships `android:allowBackup="true"` with no `dataExtractionRules` or `fullBackupContent`, so the Room DB (tokens, play history, the private folder list, practice notes) goes to Google Drive and transfer targets. SAF tree URIs that won’t work on the new device get restored too.
**Impact.**
- Leaked tokens give write access to users’ ListenBrainz, Last.fm and Discogs accounts, and a Last.fm secret is tied to the user’s own API account.
- Shared backup files become credential leaks.
- Private listening data leaves the device, breaking the §16 promise.
- The exposure grows once user-supplied, billable AI provider keys (Anthropic, OpenAI, Gemini, OpenRouter, required by the owner’s rules) join the same registry.
**Recommended amendment.**
- **Add to §4 after L89:** “Settings declared `secret` (every API key, token, secret and session key, including the Last.fm session key) are stored as AES-GCM ciphertext under an Android Keystore key, outside the `settings` table. They are never written to JSON export, `.wsbak`, logs or settings-search previews; a backup records only ‘credential present’. After restore they are re-entered or re-authorized.”
- **Optional:** an opt-in, passphrase-encrypted ‘include credentials’ backup component.
- **Add to §20 / §19.14:** “Android Auto Backup and device transfer are disabled, or limited by `dataExtractionRules` / `fullBackupContent` to non-sensitive preferences; `.wsbak` is the only backup path.”
- **Add to §19.15 Logging:** “secrets are redacted.”
- **Add to §21.3:** “test asserts no secret value appears in settings export, `.wsbak` or exported logs.”
**Decision needed:** No
**Sources:** https://listenbrainz.readthedocs.io/en/latest/users/api/core.html; https://www.last.fm/api/tos; https://developer.android.com/identity/data/autobackup; V:/Development/track-forge/app/src/main/AndroidManifest.xml; V:/Development/track-forge/core/settings/src/main/kotlin/dev/trackforge/player/core/settings/SettingsRegistry.kt; V:/Development/track-forge/trackforge-design-plan.md (L35, L89, L415, L634, L644, L653)

### A-017 — §21.4 milestone gates are partial and lack observable pass conditions

**Severity:** medium · **§:** §3, §8.6, §9, §14, §16, §17, §21.1, §21.2, §21.3, §21.4 · **Found by:** consistency, ambiguity, testability

**Problem.** §21.4 (L669) is the only milestone gate, and it names only a few checks per milestone. Because §21.3 is headed "Test plan (MUST)", its suites are mandatory anyway. The gap is that no milestone owns them, so nothing says when they must pass. Unowned:
- §21.3 suites: the cue suite, the RG/R128 parsing suite, the fuzzy and exclusion-flag ranking tests, the stretch position-honesty test, and the browse→play→variant-switch→practice instrumentation smoke.
- §21.1/§21.2 budgets: cold start, <30 ms search, the 8-lane CPU budget, the 24 h zero-underrun soak, the wakelock rule, and visualizer FPS.

Much of the §3 scope has no gate at all:
- M1: three-trigger crossfade and its auto-disable, Media3 session/notification/lock screen, route-change rebuild with profile apply, queue persistence across process death, settings search.
- M2: privacy, folder rules and tag masks, Library Health, m3u8, lyrics, play_events capture, widgets, device automation.
- M3: the mixer, profile/saved-mix/session precedence, the indicator truth table, loop wrap, metronome phase lock.
- M4: dashboards, milestones, variant/practice analytics, backup/restore.

The gates that do exist have no observable pass condition:
- "Plays gaplessly" has no boundary criterion. §8 never specifies MP3/AAC/Opus encoder delay, padding or pre-skip (LAME/Xing, iTunSMPB).
- The null test (L664) covers only the bypassed chain ("EQ/reverb off, RG off, 1.00×, dither off"). EQ, reverb, limiter and dither could all be wrong and "full DSP" would still pass.
- "Auto browse works" has no test method.
- The tag round-trip names no containers, so MP3 alone passes.
- "Recap card renders" is trivially satisfiable.
- "Survives airplane mode" doesn't say whether it covers process death, duplicates or ordering.
- The §21.1 budgets name no reference device ("mid-range SoC"), no percentile ("typical"), no library composition and no measurement method (does the <30 ms search budget include fuzzy?).

**Impact.** The MUST suites still bind, but "milestone green" is subjective. A milestone can be declared done while its headline features are defective, for example EQ magnitude wrong under "full DSP". Defects in M2 event capture would surface only when the M4 dashboards are built.

**Recommended amendment.** Replace L669 with:
"**21.4 Milestone acceptance.** A milestone is green when every listed test passes in CI and the named scripted manual checks pass on the reference device.
- **M1:** DSP null tests. DSP correctness: EQ magnitude matches the analytic biquad within ±0.1 dB, the limiter never exceeds its ceiling, TPDF dither statistics hold, parameter smoothing is zipper-free. Gapless: for every format, rendered output across a track boundary equals the concatenated decoded PCM, with encoder delay/padding honored (specified in §8). Cue suite. RG/R128 parsing suite plus RG mode application. Crossfade-trigger tests, including auto-disable. Route-change rebuild and profile apply. Queue/position restore after process death. Settings-search test. Media3 notification and lock-screen checklist.
- **M2:** Matcher corpus. `the-black.regression`. Fuzzy and exclusion-flag ranking tests. Private-content leak test covering search, Auto, BT metadata, widgets and stats. m3u8 round-trip, including missing files. Counting-rule and play_events capture tests. Tag-editor round-trip per container (ID3v2.3, ID3v2.4, Vorbis, MP4, APE) with the backup blob. Auto: a Media3 MediaBrowser test client plus a DHU checklist, passing when the configured tab subset is browsable and a voice query returns the tier-1 hit first.
- **M3:** Stem-sync test. Stretch position-honesty test. 8-lane CPU budget. Indicator truth table. Profile/saved-mix/session precedence. Loop-wrap discontinuity bound. Metronome drift bound. Practice memory round-trip. Trainer completes a scripted run.
- **M4:** Preset import/export round-trips. Per-component .wsbak backup/restore round-trip. Recap golden image from fixture data, with the milestone catalog and card fields enumerated. Scrobble queue delivers exactly once, in order, across airplane mode and process death. Dashboard queries against a fixture DB. 24 h soak. All §21.1/§21.2 budgets. Instrumentation smoke."

Placing the budgets in M4 matches the perf polish pass in §3 L55. Also amend §21.1: name the reference device, give a p50/p95 for each budget, define the library composition (50k songs and its format mix), and say whether search timing includes fuzzy matching.

**Decision needed:** No

**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L47, V:/Development/track-forge/trackforge-design-plan.md:L349, V:/Development/track-forge/trackforge-design-plan.md:L659, V:/Development/track-forge/trackforge-design-plan.md:L669

### A-018 — Artist entity undefined; album identity only partly defined

**Severity:** medium · **§:** §4, §5 (Compilation rule), §6 (Main index), §7, §8.8, §9, §14, §17, §18.1, §18.2 · **Found by:** consistency, ambiguity, data-architecture

**Problem.** Album identity is partly set: §5 L107 says "Folders own grouping: a compilation folder stays one album unit", which makes the folder the album unit. Three album cases remain open:
- Multi-disc subfolders (Album/CD1, Album/CD2) become two albums under folder grouping.
- Tag-mask derivation ("artist/album = folder names per hierarchy position") would give album='CD1' and artist=<album name>.
- No display-name rule exists when album tags within a folder are mixed.

Artist identity is undefined. §18.2 L391 ("loose files directly in the artist folder") implies artist = folder. But §6 display and search "prefer tags", and §7 tiers 4–6 rank on the artist, albumArtist and album tags. Open questions:
- Do the Artists view and Auto's Artists tab key on albumArtist, artist, or the parent folder?
- How are 'A feat. B' and 'A; B' split?
- How are a 'Various' folder and one tag-artist spread over two folders resolved?

§7 indexes "albums, artists", but §4 defines neither the entities nor their keys. Consumers that depend on this definition:
- the Artists and Albums tabs and their "most played" sorts (§18.1)
- search result groups
- album-blocks and artist-blocks shuffle (§9)
- smart RG "album context" (§8.8)
- top and distinct artist/album stats (§14)
- Auto browse mediaIds (§17)
- Go to artist/album

**Impact.** Each consumer invents its own grouping. Artists get duplicated or split, views disagree with search results, and the dashboard's top album need not match the Albums view. Rework spans browse, shuffle, RG, search and stats.

**Recommended amendment.** Add to §5 after the Compilation rule:
"**Album & artist identity (ratified).**
- **Album key** = the owning folder (folderId). Subfolders matching `^(cd|disc|disk)\s*\d+$` fold into the parent album and set discNo.
- **Album display name** = the album tag if it is consistent within the folder, else the majority tag, else the folder name.
- **Artist key** = folded albumArtist ?? artist. No multi-artist splitting in v1.
- **Artist page Songs section** = songs with that artist key located directly in the artist's folder.
- Browse, §7 FTS rows, §9 blocks, §8.8 album context, §14 stats and §17 Auto all use these keys."

In §4, add scanner-maintained derived `albums(id, albumKey UNIQUE, rootId, folderId, displayTitle, albumArtist, year, discCount, artSongId)` and `artists(id, nameKey UNIQUE, displayName)`. These can be tables or views, since §4 lists "key fields only". Generate the FTS album and artist rows from them, and use stable Media3 mediaIds `album:<albumKey>` and `artist:<nameKey>`. Alternative if the owner prefers folder-based artists: Artist = artist folder, display name = albumArtist tag majority, else folder name.

**Decision needed:** Yes — Is an Artist keyed by tag (albumArtist ?? artist) or by artist folder, and do CD/Disc subfolders fold into their parent album?

**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L107, V:/Development/track-forge/trackforge-design-plan.md:L123, V:/Development/track-forge/trackforge-design-plan.md:L252, V:/Development/track-forge/trackforge-design-plan.md:L260, V:/Development/track-forge/trackforge-design-plan.md:L391

### A-019 — "Match source" ignores the Android mixer: the engine runs at hi-res rates that the OS then resamples again

**Severity:** medium · **§:** §2 (Audio engine, hi-res output), §8.1, §8.2, §8.6, §18.4, §19.4, §21.1, §22.3 · **Found by:** audio-engine, platform, owner-alignment

**Problem.** §8.6 says "open stream at source rate when supported, else nearest" but never defines "supported". A shared AAudio/Oboe stream opens at almost any requested rate. AudioFlinger then resamples to the HAL mixer rate, often 48 kHz. Only MMAP/direct paths run at the device's native rate, and A2DP runs at the codec rate. So "supported" is nearly always true. With the default Match source setting, the whole engine runs at 2–4× the sample count the device actually plays:
- every lane and the summed bus
- signalsmith-stretch, the 16-band EQ, the reverb and the limiter
- the FFT tap
- DSD→PCM output at 176.4/192 kHz

A second framework resample follows, which bypasses the soxr quality setting (§19.4). The build already does this: engine.cpp sets desired_sample_rate_ to the source rate and opens a Shared/LowLatency stream. Further issues:
- Reopening per track on rate changes adds gaps and renegotiation for no fidelity gain.
- The §18.4 readout `FLAC 24/96 → 24/96` ("source → output") shows requested values, not delivered ones.
- AAUDIO_FORMAT_PCM_I24_PACKED/I32 exist only from API 31, but minSdk is 26.
- On the shared path, I16 output with TPDF dither only adds noise ahead of a float mixer.
- Android 14+ provides getSupportedMixerAttributes/setPreferredMixerAttributes for USB, with optional MIXER_BEHAVIOR_BIT_PERFECT. §22.3's libusb design ignores this.
- On API 26, Oboe uses OpenSL ES rather than AAudio, so the AAudio performance-mode setting does nothing there.

**Impact.** Following §8.6 literally still produces correct audio, so this is not a rework of the output layer. The costs:
- CPU and battery use rise by the rate ratio on the most common routes. The hit is largest in the M3 stems+stretch case that the §21.1 ≤35%-of-a-core budget protects, with underrun risk on mid-range SoCs playing hi-res libraries.
- Double resampling lowers quality and makes the soxr setting moot.
- The tech readout is misleading.
- The deferred §22.3 module is designed around an outdated approach.

**Recommended amendment.** Replace the sample-rate and bit-depth sentences of §8.6 with:
"Default: a float32 shared stream at the device's native rate (PROPERTY_OUTPUT_SAMPLE_RATE / Oboe default). soxr is the only SRC, and dither is off for float output.
**Match source** opens at the source rate only where the platform honours it:
(a) API 34+ USB output, via setPreferredMixerAttributes at the source rate/format, using MIXER_BEHAVIOR_BIT_PERFECT when supported and the chain is unity; or
(b) the routed AudioDeviceInfo natively lists the rate, the route is not A2DP, and AAudioStream_getSampleRate/getFormat confirm the requested values after open.
Re-evaluate on every route change.
Integer output formats (24/32) are available only on API 31+. TPDF dither applies only when an integer format is actually delivered.
On API 26, Oboe uses OpenSL ES and the performance-mode setting has no effect."

Related edits:
- §19.4: hide the 24/32-bit options below API 31, and scope the Dither row to integer output.
- §18.4: the readout shows the negotiated stream parameters and flags "system mixer" when the OS resamples.
- §21.1: state the engine rate in every budget scenario. Optionally cap the engine rate at ≤96 kHz while stretch or pitch is active.
- §22.3: use the platform mixer-attributes API first, and libusb only for API <34 or unsupported HALs.

**Decision needed:** Yes — Should "Match source" stay a user-facing promise when only direct/USB paths honour it, and does the API 34+ USB bit-perfect path move into M1/M4 or stay deferred in §22.3?

**Sources:** https://developer.android.com/reference/android/media/AudioMixerAttributes, https://developer.android.com/ndk/reference/group/audio, https://developer.android.com/ndk/guides/audio/audio-latency, https://developer.android.com/ndk/guides/audio/aaudio/aaudio, https://developer.android.com/media/platform/improve-audio-playback, https://source.android.com/docs/core/audio/preferred-mixer-attr, V:/Development/track-forge/engine/audio/src/main/cpp/engine/engine.cpp, V:/Development/track-forge/trackforge-design-plan.md

### A-020 — No Room schema-evolution policy or migration tests in the plan

**Severity:** medium · **§:** §0, §2, §4, §20, §21.3, §21.4 · **Found by:** data-architecture, testability, drift

**Problem.** The DB holds data that exists nowhere else:
- stats ("Retention forever")
- ratings (write-back is off by default)
- practice memory and loops
- playlists that hold relPaths for missing files

The plan mentions schemas only in §20: the .wsbak manifest's "schema version" and "forward-compatible restores". §4 says only "add timestamps/indices as needed". The plan is silent on Room schema versioning, exported schemas, migration tests, destructive fallback, downgrade, and settings-KV key or type migration. A sound policy exists, but only outside the plan:
- README: no fallbackToDestructiveMigration; AppMigrationsTest gates version bumps; FIRST_SHIPPED_SCHEMA_VERSION = 9.
- AppMigrations.kt: exported schemas, a contiguous chain from v9, MigrationTestHelper tests.

The 2026-10-10 diagnostics doc records that a device's "preexisting schema-3 library has no registered migration path to schema 9". The gap was left unfixed deliberately and has no owner. No test checks that a .wsbak from an older schema restores into a newer app.

**Impact.** Contributors or agents working from the plan alone can add `fallbackToDestructiveMigration()` or bump the schema without a migration. Either wipes user history or crashes the app on open. Renamed settings orphan their values silently, and the pre-v9 gap stays an unowned risk.

**Recommended amendment.** Add §4.x:
"**Schema evolution (MUST).**
- Room schemas are exported and committed. The baseline is schema v9, the first shipped version.
- Every version bump ships a Migration from each supported prior version, plus a MigrationTestHelper test. The chain stays contiguous from v9.
- `fallbackToDestructiveMigration` is never used outside debug builds.
- On downgrade, refuse to open and offer a .wsbak restore.
- Before migrating, keep an automatic copy of the DB until the next successful launch.
- Settings registry entries carry `sinceVersion` and `migrateFrom` (old key → new key, or a type converter). Unknown keys are preserved.
- The .wsbak manifest schemaVersion follows this policy: a .wsbak from any supported prior schema restores into the current app."

Add the migration-chain tests and the prior-schema .wsbak restore test to §21.3 and to every §21.4 milestone. Per §0, record the schema-3 device in build notes with a disposition: add a v3→v9 migration, or declare pre-v9 builds unsupported (clear and restore).

**Decision needed:** No

**Sources:** V:/Development/track-forge/trackforge-design-plan.md, V:/Development/track-forge/core/database/src/main/kotlin/dev/trackforge/player/core/database/AppMigrations.kt, V:/Development/track-forge/README.md, V:/Development/track-forge/docs/diagnostics-remediation-2026-10-10.md

### A-021 — Embedded unsynced lyrics hide fetched synced lyrics; DB-only user art ranks last

**Severity:** medium · **§:** §5 (Library Health), §15 (Lyrics, Album art precedence), §19.10 · **Found by:** consistency, ambiguity

**Problem.**

*Lyrics* (§15 L359) are ranked "Priority embedded tag > `.lrc` sidecar > online", and fetched synced lyrics are saved as a `.lrc` sidecar by default (DB-only fallback on read-only storage). Many files carry embedded unsynced lyrics. For those, fetching LRCLIB synced lyrics has no visible effect: the embedded text wins, so synced highlighting and tap-to-seek never appear. DB-only online lyrics always rank last.

*Art* (§15 L361, ratified): the gap is narrower than first claimed. Art applied in the tag editor is embedded by default ("Art write mode: embed (default) or write `cover.jpg`"), so it already wins. What remains:
- A DB-only user assignment, e.g. on read-only storage, ranks below "any `*.jpg`/`*.png` in the folder", so a stray back-cover scan overrides it.
- When a folder has several images, which one is picked is undefined.

Also unaddressed:
- whether the Auto-fetch lyrics toggle (§19.10, default off) fits "All network fetches are user-initiated"
- lyrics for cue children, which share one sidecar per source file
- lyrics across variants (Instrumental mode)

**Impact.** User actions appear to do nothing, which reads as a defect. Image selection will vary between engineers.

**Recommended amendment.** Replace the first sentence of the §15 Lyrics paragraph with:
"Priority: user-fetched/selected (sidecar or DB) > embedded synced > `.lrc` sidecar > embedded unsynced > cached online. Lyrics follow the canonical song across variants. Enabling Auto-fetch counts as user initiation under the §15 network rule."

Also specify how cue children look up lyrics. Art (re-ratification required) becomes:
"user-assigned > embedded > `cover.*`/`folder.*` (jpg/png) > any `*.jpg`/`*.png` in the folder. Among several images, prefer names containing front, cover or folder, then the largest."

**Decision needed:** Yes — Re-ratify lyrics as user-fetched first and synced before unsynced, and move user-assigned art from last to first?

**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L357, V:/Development/track-forge/trackforge-design-plan.md:L359, V:/Development/track-forge/trackforge-design-plan.md:L361

### A-022 — Shuffle pools and EXCL_SHUFFLE scope undefined; the auto-continue rule contradicts the explicit-context carve-out

**Severity:** medium · **§:** §9 (Model, Shuffle), §17, §19.3, §22.1 · **Found by:** consistency, ambiguity

**Problem.** §9 L260 says "global shuffle and any auto-continue pool skip songs in `EXCL_SHUFFLE` folders". The only carve-out is "explicitly opening such a folder and shuffling *it*". After the explicit queue drains, auto-continue runs into the context (L258). Suppose that context is an album or folder the user explicitly opened inside an EXCL_SHUFFLE folder. "Any auto-continue pool" then skips all of it, and playback stops or jumps elsewhere after the Play Next items. This contradicts the carve-out and the §19.3 L466 info row ("global shuffle skips flagged folders; explicit in-folder shuffle works"). §22.1 L675 adds that smart playlists behave as contexts "(shuffle exclusions still apply)", which implies contexts in general apply exclusions.

"Global shuffle" is never defined. The plan never says how the Songs and Within-context pools differ; the implementation's ShuffleOrder.kt maps both to the same branch. Also unstated:
- a non-excluded parent folder that contains a recursively excluded child
- artist or album pages whose folder is excluded
- manual playlists that contain excluded songs
- the anti-repeat window when the pool is smaller than it (a 10-track album against the default 32), and whether the window persists across sessions
- what Repeat: queue loops while auto-continue is on

**Impact.** Core playback behavior diverges between engineers, tests cannot assert it, and playback stops unexpectedly in excluded folders.

**Recommended amendment.** Replace the §9 exclusion rule with:
"**Pools.** Songs = the current context's songs, shuffled individually. Global shuffle = the Shuffle All shortcut, the all-songs context, and the shuffle-all autoplay-on-connect start source. Album-blocks and artist-blocks = blocks drawn from the current context. [Owner: define how Within context differs from Songs, or merge them.]
**Exclusion rule (MUST).** EXCL_SHUFFLE applies to global shuffle, to auto-continue into all-songs and search contexts, and to library-wide blocks. It never applies to an explicitly opened folder, album, artist or playlist, including auto-continue into one. [State whether an explicitly opened non-excluded parent includes its recursively excluded children.]
Effective anti-repeat window = min(window, pool−1), session-scoped. Repeat: queue loops the explicit queue plus the context as one sequence."

Update the §19.3 info row to match, and change §22.1 to "(exclusions apply per §9)".

**Decision needed:** Yes — Should EXCL_SHUFFLE apply only to library-wide pools (Shuffle All, all-songs, search) and never to explicitly opened contexts or auto-continue into them, and how does Within context differ from Songs?

**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L258, V:/Development/track-forge/trackforge-design-plan.md:L260, V:/Development/track-forge/trackforge-design-plan.md:L466, V:/Development/track-forge/trackforge-design-plan.md:L675

### A-023 — Path-bound song identity strands user data on rename, move, root re-add or root reorder

**Severity:** medium · **§:** §4, §5, §9, §11, §14, §18.3, §20 · **Found by:** ambiguity, data-architecture

**Problem.** Song identity is implied but never specified. §4 L63 stores "both SAF document ID and normalized relative path", §5 L97's quick scan diffs by (relPath, size, mtime), and `songs` has a `missing` column. But `songs` uses a surrogate id with no rootId or relPath column (relPath lives on `folders`), and ExternalStorageProvider docIds are path-derived ('primary:Music/...'). Each of these therefore appears as one missing row plus one new row with a new id:
- an external rename (a fixed track number, a retitled file)
- a move between folders
- re-picking a root (new treeUri, so new docIds)

The implementation keys rows by docUri and marks anything not re-persisted as missing (FolderScanner.kt L364–L372). Everything keyed by songId stays on the missing row: playlist_items, play_events, practice_state, loops, markers, saved_mixes, lyrics, tag_backups, and rating/favorite. With write-back off, the DB is the only copy of ratings. The only recovery is manual, through Library Health's "Locate (re-pick file)" (§5 L109). So the data is stranded rather than lost silently.

Also undefined:
- Duplicate mains resolve by "first root by sort order wins", so reordering roots flips which file is canonical.
- Whether missing rows appear in browse, play from queues and playlists, count in stats, or are ever purged.
- Whether the duplicate loser stays browsable.
- Cue-child identity (track index).
- Any ON DELETE policy. The implementation has no FKs, and deleteRoot purges songs, saved mixes and folders while play_events, practice and playlist rows are left dangling.

**Impact.** Practice memory, forever-retained stats and ratings detach whenever users reorganize their library, for example adding an album level, fixing a typo or moving to an SD card. They stay detached until each file is located by hand. Media3/Auto resumption needs stable media IDs. Engineers would build incompatible reconciliation logic.

**Recommended amendment.** Add "§5 Song identity & reconciliation":
"(1) `songs` gains rootId and relPath (original case), with a unique index on (rootId, relPath, cueTrackNo). docId is only a cache.
(2) In the diff stage, pair rows that went missing in this scan with new rows by (fileSize, durationMs, folded title/artist), plus a content hash of the first and last 64 KB if ratified. On a match, re-point the existing row so the songId is kept.
(3) Missing rows are hidden from browse, search and shuffle, shown greyed in playlists and the queue, and skipped at prepare with a toast. They are kept until the user Locates, Ignores or purges them in Library Health, which lists relink candidates.
(4) User-data tables never cascade-delete. Purges happen only by explicit user action.
(5) Removing a root soft-disables it by default.
(6) The duplicate-main loser is excluded from browse and listed in Health. When a root reorder changes the winner, user data stays with the songId that owns it."

**Decision needed:** Yes — Invest in automatic move/rename re-binding (metadata match, optionally a content fingerprint), or accept detachment on moves and rely on manual Locate?

**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L63, V:/Development/track-forge/trackforge-design-plan.md:L69, V:/Development/track-forge/trackforge-design-plan.md:L109, V:/Development/track-forge/core/data/src/main/kotlin/dev/trackforge/player/core/data/scan/FolderScanner.kt:L364-L372, V:/Development/track-forge/core/data/src/main/kotlin/dev/trackforge/player/core/data/DefaultLibraryRepository.kt, V:/Development/track-forge/core/model/src/main/kotlin/dev/trackforge/player/core/model/Song.kt

### A-024 — Unavailable roots and denied permissions undefined: scans mass-mark files missing, and folder rules are lost on root re-add

**Severity:** medium · **§:** §2, §4, §5, §12, §16, §17, §19.1, §19.14 · **Found by:** ambiguity, data-architecture

**Problem.** The plan never separates "root unavailable" from "file missing". `roots` (§4 L67) has only `enabled`: no volume UUID, availability, lastSeenAt or permission state. §5 and §19.1 say nothing about any of these:
- a revoked persisted grant (reinstall, revoked in Files, OEM cleanup)
- an unmounted SD or USB-OTG volume
- a reformatted card (new volume UUID in the treeUri)
- a renamed or deleted root folder
- a provider failure
- a lost backup-folder grant (§19.14)

The implementation reconciles on "not persisted this walk" (FolderScanner.kt L364–L372), so a scan during an unmount marks the whole root missing. Rows dropped by a new ignore pattern or minimum-duration filter are also treated as missing.

Privacy, narrowed: folder rules, including PRIVATE, live on folder rows with surrogate ids, and deleteRoot deletes those rows. Re-adding a root, or renaming a private folder from a PC, creates new folder rows with default flags, so formerly private content appears in browse, search, stats, widgets and Auto. An unmount alone keeps the rows and does not fail open.

Runtime permissions are never listed with denial fallbacks, although minSdk is 26:
- POST_NOTIFICATIONS (13+), for scan and playback notifications
- BLUETOOTH_CONNECT (12+), to read `bt:<mac>` and the device name that §17 per-device profiles depend on
- biometric enrollment, for the §16 reveal gate

**Impact.** Mass false "missing" flags flood Library Health and break queues and playlists. This is recoverable on remount, but combined with A-023 it detaches user data. Privacy fails open on root re-add or folder rename. Per-device rules have no fallback when BT permission is denied. Scheduled backups fail silently.

**Recommended amendment.** Add `volumeUuid, availability {OK, UNMOUNTED, PERMISSION_LOST}, lastSeenAt` to the §4 `roots` table. Add to §5:
"**Root availability (MUST).**
- At launch and before each scan, check persisted URI permissions and volume presence.
- Skip an unavailable root: leave its rows unchanged, render them as unavailable, and show a re-grant CTA.
- Mark a file missing only if its root enumerated successfully. A tree-query failure, or zero children for a root that previously had content, aborts reconciliation for that root.
- Songs excluded by a scanner rule (ignore glob, `.nomedia`, minimum duration) are removed from the library, not flagged missing."

Move folder rules into `folder_rules(rootKey, relPath, flags, flagsRecursive, tagMask, compilationMode)` so they survive folder-row regeneration and root re-add. Fail closed: a new folder under a relPath with a PRIVATE ancestor rule inherits it, and renamed folders are matched using the A-023 identity heuristics.

Add a runtime-permission list with fallbacks:
- BLUETOOTH_CONNECT denied: all BT devices share one 'Bluetooth' deviceKey.
- POST_NOTIFICATIONS denied: scans still run, silently.
- No biometric enrolled: state the reveal-gate fallback.

§19.14: a lost backup-folder grant pauses the schedule and raises a banner.

**Decision needed:** Yes — Ratify skip-and-preserve for unavailable roots and one shared Bluetooth profile when BLUETOOTH_CONNECT is denied?

**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L39, V:/Development/track-forge/trackforge-design-plan.md:L81, V:/Development/track-forge/trackforge-design-plan.md:L95, V:/Development/track-forge/trackforge-design-plan.md:L375, V:/Development/track-forge/core/data/src/main/kotlin/dev/trackforge/player/core/data/scan/FolderScanner.kt:L364-L372, V:/Development/track-forge/core/data/src/main/kotlin/dev/trackforge/player/core/data/DefaultLibraryRepository.kt, V:/Development/track-forge/docs/ux-implementation-status.md

### A-025 — Gapless mismatched-rate reopen rule contradicts itself; rate selection and precedence undefined
**Severity:** medium · **§:** §8.2, §8.6, §9, §12, §19.4 · **Found by:** ambiguity, audio-engine
**Problem.** §8.6 (L244) says: “On gapless transition with mismatched rates: resample the incoming track to the current stream rate until the track boundary, then reopen — no mid-album gap.” The incoming track starts *at* a boundary, so the rule can only mean one of two things. Reopening immediately is a gap. Reopening at the next boundary is also a gap, because §9 makes gapless the default for every transition, so that boundary is another gapless join. No other section says when the stream rate changes during continuous playback; §8.1/§8.4 only say lanes resample to “engine rate”. The same policy has five more gaps:
- “When supported” can't be observed on most Android outputs, because AAudio accepts any rate and resamples in the mixer.
- “Else nearest” gives no rounding direction and no rule for choosing between the 44.1 kHz and 48 kHz families.
- The DSD→PCM rate (§8.2) is unspecified, so “match source” is undefined for DSD.
- §8.6 promises a “forced-rate override list”, but §19.4 (L482) has a single-select dropdown.
- Precedence between the global forced rate and an output profile's `sampleRateOverride` (§4) is unstated.
**Impact.** Engines will differ: some will produce gaps inside mixed-rate albums, others will resample needlessly. Every AAudio reopen means stop/close/open/start, which takes tens to hundreds of ms, and BT/USB renegotiation can click. A reopen also throws away up to 500 ms per lane of ring audio already resampled to the old rate. The bit-exact null test depends on this rule.
**Recommended amendment.** Replace the §8.6 text from “Sample-rate policy” through “no mid-album gap.” with: “Sample-rate policy **match source**. A rate is supported if `AudioDeviceInfo.getSampleRates()` lists it for the route and the opened stream's actual rate confirms it. If the source rate is unsupported, use the nearest rate: first an integer multiple in the same family (44.1 kHz / 48 kHz), then the next higher rate. DSD decodes to PCM at 176.4 kHz for DSD64 and 352.8 kHz for DSD128, capped to the device. Precedence: output-profile `sampleRateOverride` > global forced rate (§19.4) > match source. **Rate changes never reopen the stream while playback is continuous (gapless or crossfading)**: incoming tracks resample to the current stream rate. The stream adopts a new source rate only at a discontinuity: start from stopped/paused, a new context, or an explicit track selection. In other words, at the first boundary that is not a gapless continuation, or at stop/pause. Rings are refilled at the new rate before start.” Change “forced-rate override list available” to match the §19.4 single-select dropdown. If a list is intended, change §19.4 instead, because §0 forbids settings not listed in §19.
**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L244, L228, L482, L264

### A-026 — “Listened”, skip, completed and day boundary undefined; code has drifted to wall-clock counting
**Severity:** medium · **§:** §4, §7, §14, §16 · **Found by:** ambiguity, drift
**Problem.** §14 (L345) says “a play counts at ≥50% listened **or** ≥4 minutes (both editable)”. Neither §14 nor §4 `play_events.msListened` says whether “listened” means source time or wall time. The build has already chosen: since audit Task 6, `ListenRecorder` accumulates wall-clock active time (“independent of source position, tempo and loops”). That choice was never recorded in the plan. Under it, at 0.5× tempo the 50% threshold is reached after about 25% of the song, and looping an 8-bar section for 4 minutes counts as a play and as a scrobble (L351: “Scrobble threshold follows the counting rule”). Source time has its own problems: forward seeks inflate it, and loop passes inflate both measures. The remaining items are secondary. Skeptics note they are ordinary conventions that §0 covers (“choose the least surprising behavior and record the choice in build notes”), so they need recording rather than fixing:
- event granularity: one row per load, or one per loop pass or repeat-one cycle;
- the meaning of “skip”;
- `completed` versus counted;
- a mid-play variant switch produces one event with a single `variantMode`, yet M4 needs a “time split Main/Inst/Stems”;
- the day boundary and timezone for `daily_stats`, streaks, heatmap and recaps;
- data for the today/week cards before the nightly rollup runs, since “dashboards query rollups”;
- whether instrumental and practice plays scrobble.
**Impact.** Play counts, scrobble eligibility, the play-count ordering in search (§7) and the dashboards (“most practiced”, tempo progression) all depend on this definition. Settling it later means reinterpreting rows already recorded. Streaks can break at midnight or when the user travels. M4 dashboards would rest on M2 events that lack per-mode time.
**Recommended amendment.** Add to §14 after the Counting rule: “**Counting definitions.** `msListened` = [wall-clock active playback time, as `ListenRecorder` currently does | source-time audio advanced, excluding seeks]; the threshold compares it with the song's duration. Practice loops [count | do not count] toward plays and scrobbles. Scrobble eligibility is stated per variant mode and tempo. One `play_events` row per song load; a mid-play variant switch splits the row into segments (or add per-mode ms columns). Skip = user-initiated advance before the count threshold. `completed` = reached the natural end. Event date = local date at `startedAt`, with the tz offset stored on the event. Dashboards union `daily_stats` with today's raw events.” Add the tz-offset column to §4 `play_events`, and consider a separate `sourceMsCovered` field for `completed`.
**Decision needed:** Yes — Is “listened” wall-clock active time (what `ListenRecorder` does now) or source time excluding seeks, and do practice loops count toward plays and scrobbles?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L345, L349, L351, L78, L79, L187; V:/Development/track-forge/core/data/src/main/kotlin/dev/trackforge/player/core/data/stats/ListenRecorder.kt; V:/Development/track-forge/docs/audits/2026-10-06-6.1-sol-implementation-prompt.txt

### A-027 — Global stem profile vs saved per-song mix: per-stem merge, Save/Reset behaviour and restore timing undefined
**Severity:** medium · **§:** §4, §5, §6, §10, §11, §19.2, §20 · **Found by:** ambiguity, ux-product
**Problem.** §10 (L288) fixes the layer order (“flat default → global stem profile → saved per-song mix → session tweaks”), and §4 stores `saved_mixes.mix` as “per-stem gainDb/mute/solo + masterDb”. Nothing says how the layers combine for each stem. If a saved mix stores a value for every stem, it fully overrides the profile, so “Drumless” stops muting drums on any song that has a saved mix. If it stores only the stems the user touched, the profile still applies. The plan also leaves these open:
- what Save Mix captures while a profile is active;
- what Reset Flat does to the profile;
- whether “Enter-Stems state: Always flat” (§19.2, L450) bypasses the profile;
- how the active profile is turned on and persisted. Its dropdown sits in the per-song mixer sheet but affects every song, and §19 has no field for it.

§11 (L296) also conflicts with §10: §11 restores the saved mix “on song load”, §10 “when entering Stems on that song”.

The rest weighs less; a skeptic judged most of it answerable from the plan or §0's fallback:
- Which key a saved mix uses per stem (stem id, rawName or canonicalName), and what happens when stems are added or renamed after saving.
- Two files can resolve to one canonical name (vocals.flac + Vox.wav). Health lists them as “unmatched stem files”, but whether they play is unclear.
- The badge's “no profile rule applied” is ambiguous when none of the profile's stems are present.
- `.wsmix` (“stem mix/profile”) has no payload definition, no rule for binding a per-song mix to a song on import, and no UI entry point in §19.
**Impact.** Users turn on Drumless and still hear drums on songs with saved mixes. The variant badge becomes inconsistent. The mix JSON format gets reworked after M3. `.wsmix` import/export can't be built without inventing UI, which §0 forbids.
**Recommended amendment.** Append to the §10 Persistence layers: “Layers merge **per stem**: for each stem, the top-most layer that defines a value wins. A saved mix stores only the stems the user changed [alternative: profile mutes always apply on top of a saved mix]. Save Mix captures the session deltas. Reset Flat clears session tweaks and the saved mix only; it never changes the active profile. ‘Always flat’ [does | does not] bypass the active profile. The active profile is a registry setting and persists across restarts. Saved mixes key stems by canonicalName + rawName. When files share a canonical name, all their lanes play, profile rules apply to every lane sharing the name, and Health lists them as info. ‘Profile rule applied’ = at least one rule matched a stem that is present.” Label the mixer dropdown “Global profile (all songs)”. Add an active-profile row and `.wsmix` import/export actions to §19.2. Make §10 and §11 agree on when the saved mix is restored. Define the `.wsmix` payload in §20 as `{kind: mix|profile, match: {normKey, artist, title}}`.
**Decision needed:** Yes — Does a saved per-song mix store only the stems the user touched, so the global profile still applies to the rest, or do profile mutes always apply on top of a saved mix?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L282, L288, L74, L109, L653, L296, L450

### A-028 — Private reveal has no defined end, no hide behaviour, and no limit on persisted state
**Severity:** medium · **§:** §9, §14, §16, §17, §18.6, §18.7, §19.13 · **Found by:** ambiguity, security-privacy
**Problem.** §16 (L369) says “Reveal lasts until app close; auto-hide on screen off (default on).” Three things are missing.

(1) **When reveal ends.** Android has no “app close” event. The foreground MediaLibraryService keeps the process alive after the activity finishes, so reveal state held in memory can outlive what the user thinks of as closing the app. Activity finish, task swipe and process death are all candidates. §19.13 “Reveal duration” is a dropdown with only one listed value, “Until app close”.

(2) **What happens at hide.** Auto-hide is on by default and most listening happens with the screen off. The plan doesn't say whether a playing or queued private track stops, is skipped, or keeps playing (visibly or redacted) when reveal ends.

(3) **What persists.** Several kinds of state outlive the reveal and none is limited to it:
- the queue: “Queue and position persist across process death” (§9);
- “Resume on launch (on): restore queue + position, paused”;
- long-track position memory;
- the launcher shortcuts “Resume” and “last playlist”;
- autoplay-on-connect with start source “last context” (§17);
- the mini-player (§18.6) and the 4×4 art+queue widget (§18.7).

§16 sets the governing rule: PRIVATE folders are “invisible everywhere (browse, search, stats, widgets, Auto, Bluetooth metadata) until revealed”. That already covers widgets, BT metadata and older stats while hidden. Nothing says how persisted state honours it. The build has already hit this: audit Task 3 (P1) records that reveal, then play or enqueue a private song, then hide or screen-off, left private content visible.

Also open:
- While revealed, §16 bars private content only from Auto/BT *browse*. Now-playing metadata on the notification, lock screen and AVRCP is not addressed.
- Playlists that contain private songs: counts, m3u8 export, backup.
- Whether “PIN” means the device credential or an app PIN. An app PIN needs setup UI that §19 doesn't have.
- Which writes incognito's “no recents” suppresses: recently played, recent searches, Resume/last context, long-track position, practice memory, the persisted queue.
- Whether incognito survives a restart.
**Impact.** After auto-hide, the next launch can restore a queue holding private songs into the mini-player, widget and notification. With autoplay on, plugging into the car can resume a private context on the head unit. Privacy then rests on code choices nobody specified, and it can't be tested. Filling the gaps means inventing settings, which §0 forbids.
**Recommended amendment.** Replace “Reveal lasts until app close; auto-hide on screen off (default on).” with: “**Reveal state machine.** Reveal is held in memory only. It ends on process start, the user's Hide action, screen off (when Auto-hide is on), the Reveal-duration timeout, or removal of the last UI task from recents. On hide: (a) a playing private item [stops | keeps playing with generic redacted metadata]; (b) private items are removed from the in-memory and persisted queue, or tagged reveal-scoped and never persisted; (c) a private context is never recorded as the Resume, launcher-shortcut, autoplay ‘last context’ or long-track source; (d) notification, widgets and mini-player refresh immediately. While hidden, playlists and stats omit private items. Biometric/PIN = device credential via `BiometricPrompt`. Incognito suppresses play_events, scrobbles, recently played, recent searches, Resume/last-context updates, long-track position, practice-memory writes and queue persistence. It lasts until the process ends and is not restored on restart.” In §19.13, list the Reveal duration options (e.g. Until hide · 5 · 15 · 60 min) or make it an info row.
**Decision needed:** Yes — When reveal ends while a private track is playing, does playback stop or continue with generic redacted metadata, and may private now-playing metadata reach the notification, lock screen and AVRCP while revealed?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L369, L622, L624, L625, L258, L262, L375, L379, L405; V:/Development/track-forge/docs/audits/2026-10-06-6.1-sol-implementation-prompt.txt (Task 3, P1)

### A-029 — Backup restore has no portable song key, merge rule, version rule or full component list
**Severity:** medium · **§:** §4, §6, §10, §19.14, §20 · **Found by:** ambiguity, data-architecture
**Problem.** §20 (L653) promises “Structured exports, not raw DB copies — forward-compatible restores with per-component selection.” It specifies very little of that:
- **No song key.** On a reinstall or new device, treeUris, docIds and root/folder/song ids all change. §20 never says what key exported ratings, stats, practice, loops, markers, saved mixes and playlist items use to point at songs. §4 already stores a relative path for every file reference (L63), so a portable key can be derived; §20 just never says exports use it.
- **No root mapping.** Nothing says how backed-up roots map to current ones, and SAF roots have to be re-granted.
- **No merge/replace rule.** `play_events` has no UUID, so restoring stats into a DB that already has events, or restoring twice, duplicates them.
- **No version rule.** “Forward-compatible” has no direction, and the `{format, version, payload}` envelope says nothing about a newer schemaVersion or unknown fields.
- **Incomplete components.** §19.14 lists “settings, database (ratings/stats/practice), playlists (m3u8 mirror), stem profiles, EQ presets, visualizer presets”. That leaves out data stored outside `settings`: folder flags and tag masks including PRIVATE (`folders`, L68), the stem registry, output profiles, device rules, lyrics offsets and tag_backups.
- **Related gaps.** `.trackforge/stem-silence.json` has no version envelope. The `.wsmix` stem key is undefined (A-027) and so is the m3u8 path base (A-030).
- **Secrets.** Nothing says whether masked secrets (ListenBrainz, Discogs, Last.fm secret/session) go into a zip on shared storage.

Scope, per the skeptics: backup is M4 work, §21.4 has no backup acceptance criterion, and the code has only registry stubs. Fixing the plan now is cheap.
**Impact.** A cross-device restore silently drops stats, practice and ratings, or attaches them to the wrong songs. Restoring again duplicates events. PRIVATE flags are lost. Tokens may land in backups on shared storage. The “forward-compatible restores” promise can't be met.
**Recommended amendment.** Add to §20:

“**Portable song key.** Exports reference songs by `{rootLabel, relPath (original case, NFC), cueTrackNo?, fileSize, durationMs, optional content hash}`, never by surrogate id. Restore starts with a root-mapping step in which the user re-picks or maps each backed-up root. It then resolves by relPath, falling back to normKey and then size + duration + tags. Unresolved records go to a pending table and are retried after the next scan.

**Restore semantics.** Settings and presets are replaced. Data components are [replaced per component | merged: `play_events` deduplicated by an event UUID, practice and ratings newest-`updatedAt`-wins].

**Versioning.** `version` is an integer major. A reader accepts any major ≤ its own, ignores unknown fields, and refuses a newer major with a clear message. A test fixture is kept for every version.

**Secrets** are excluded by default.”

Also:
- In §19.14, list each component's contents and add folder rules/tag masks, the stem registry, output profiles and device rules.
- Add `uuid` to §4 `play_events`.
- Put the envelope on `stem-silence.json`.
- Add a backup round-trip criterion to M4 in §21.4.
**Decision needed:** Yes — Should restore replace each selected component or merge (event-UUID dedupe for stats, newest-updatedAt-wins for practice and ratings), and are API secrets excluded from backups by default?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L634, L653, L86, L63, L68

### A-030 — Playlist relPath and m3u8 path resolution ambiguous across roots
**Severity:** medium · **§:** §2, §3, §4, §20 · **Found by:** ambiguity, data-architecture
**Problem.** The plan says three things about playlist paths:
- §4: “All file references store both SAF document ID and normalized relative path” (L63).
- `playlist_items`: “store songId **and** relPath (m3u8 fidelity for missing files)” (L77).
- §20: “`playlists/*.m3u8` (relative paths)”.

No rootId is stored, so nobody knows which root a relPath is relative to. When roots share subpaths, a missing item can't be re-resolved, and an export can't name the root. If “normalized” means casefolded, as in normKey, exported m3u8 files carry the wrong case for case-sensitive consumers.

Export is unspecified: paths could be relative to the playlist file (the `playlists/` folder in `.wsbak`) or to a root; multi-root playlists have no rule; `#EXTINF` content is not stated.

Import has no resolution order and no rule for:
- absolute device paths (`/storage/emulated/0/Music/…`) and Windows paths;
- paths relative to the m3u8 versus to a root;
- case sensitivity and URL-encoded entries;
- entries pointing at instrumental or stem files;
- excluded or private songs, and duplicates.
**Impact.** Playlists don't round-trip, missing items can't be relinked, and the M2 deliverable “playlists + m3u8 import/export” (L51) can't be tested.
**Recommended amendment.** Change the §4 `playlist_items` row to “ordered items store songId **and** (rootId, relPath in original case, NFC) (m3u8 fidelity for missing files)”. Add to §20: “**m3u8.** For a single-root playlist, export paths relative to the root. When a playlist spans roots, add a root-name prefix, or make paths relative to a base the user picks. Use original case and NFC, and state what `#EXTINF` contains. Import resolves each entry by trying, in order: relative to the m3u8 location; exact relPath under any root; casefolded or longest relPath-suffix match across roots; filename + duration. Variant (instrumental/stem) files map to their canonical song. Unresolved entries are kept as missing items.” Also state how URL-encoded entries, duplicates and private/excluded songs are handled.
**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L77, L653, L63, L51

### A-031 — Tag write-back can corrupt audio if interrupted; tag-block backup cannot restore it
**Severity:** medium · **§:** §2, §4, §5, §6, §15, §18.3, §19.10, §21.4 · **Found by:** ambiguity, security-privacy
**Problem.** §15 (L363) says: “Writes via TagLib — ID3v2.4 default (v2.3 option), Vorbis comments, MP4 atoms, APE as appropriate. Before the first write to any file, the complete original tag block is stored in `tag_backups`”.

**Unsafe writes.** TagLib writes in place through the SAF fd. A new tag can outgrow the existing padding: embedded art is the default write mode (§19.10 “Art write mode | Embed”), and long comments or a v2.3→v2.4 upgrade do the same. When that happens, `FileStream::insert()` shifts the rest of the file forward in place, with no temp file. An interruption (crash, ANR kill, provider or SD-card I/O error, low storage) then leaves the audio truncated or shifted, and a tag blob can't repair it. The fd open mode is also unspecified, and some providers or modes truncate on open (`w`/`rwt`).

**Restore isn't generic.** A raw-blob restore can't work across formats: MP4 `ilst` sits inside `moov` alongside chunk offsets, and Ogg comments need repagination and CRCs.

**Unspecified cases:**
- editing a cue child: write the `.cue`, write the source, or disable editing;
- editing a file that is currently being decoded (open fd);
- read-only SAF roots;
- “before the first write” is detected per songId, which is unstable;
- whether a write triggers an immediate rescan when mtime changes.

Minor: “as appropriate” leaves WAV/AIFF/DSF, and MP3 files carrying both ID3 and APE, undecided (a skeptic rated a per-format table low value). Also bundled in: overwriting existing `cover.jpg`/`.lrc` files, what “Delete file” does to variants and stems, and the stem silence-trim re-encode, none of which has a backup or verification spec.
**Impact.** A one-time, unrecoverable loss of user audio, the worst defect a local-files player can have. The M2 acceptance test “tag editor round-trips with backup blob” (§21.4) can pass on FLAC while restore is broken for MP4 and Ogg.
**Recommended amendment.** Replace the §15 sentence “Before the first write … (restore action in the editor).” with: “Tag writes open the document `rw` (never truncating). If the new tag fits the existing padding, write in place. Otherwise write a full copy to a sibling temp document, verify it (re-read the tags; check the FLAC STREAMINFO MD5 or run an audio-frame hash/decode probe), then replace the original. Before the first write to a file, every tag block is stored in `tag_backups` as a structured TagLib PropertyMap plus pictures, keyed by file identity rather than songId; restore uses the same safe write path. Writes to the file currently playing are deferred, or its lane reopens at the same position. Cue children are read-only in the editor (or edits rewrite the `.cue`). The file is rescanned immediately after a write.”

Also:
- State behaviour on read-only roots.
- Change `originalTagBlob (BLOB)` in the §4 `tag_backups` row to match.
- Existing `cover.jpg`/`.lrc` files are never overwritten without confirmation (or are versioned).
- Delete file lists the variants and stems it affects and requires typed confirmation.
- Stem trims write new files and remove the originals only after verification.
- Add to §21.3 a fault-injection test that kills the process mid-write, and per-container restore tests (FLAC, MP3, MP4, Ogg, APE/WV).
**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L363, L83, L669, L588; TagLib upstream `tfilestream.cpp` (`FileStream::insert`)

### A-032 — No root-overlap validation, first-run flow, empty states or permission handling
**Severity:** medium · **§:** §1, §5, §6, §17, §18, §19.1, §19.11, §19.14, §19.15 · **Found by:** ambiguity, ux-product
**Problem.** **Overlapping roots (main issue).** Roots are never checked against each other. If an Instrumentals or Stems root sits inside a MAIN root (e.g. `/Music` and `/Music/Instrumentals`), its files are also scanned as mains and show up in the library. That contradicts §6 (L172): “orphans go to Library Health, never into the library. Variants and stems are invisible to browse, search, shuffle, playlists…”. Nested MAIN roots produce duplicates.

**Setup and empty states.** The only way to add music is the §19.1 “Music roots” list-editor. Missing:
- a first-run flow that explains MAIN/INSTRUMENTAL/STEMS roots and the mirrored-tree convention;
- in-app scan progress (only full scans get a foreground notification);
- a first-scan summary (unmatched variants go silently to Library Health inside Settings);
- empty states for no roots, scan in progress, a root with zero audio, and an empty queue in Now Playing, widgets, Auto and the Resume shortcut.

**Runtime permissions.** The plan never mentions:
- POST_NOTIFICATIONS (API 33+), needed for the scan notification, milestone notifications (default on) and backup notices; media-session notifications are exempt;
- BLUETOOTH_CONNECT (API 31+), needed to identify named BT devices for per-device rules;
- the battery-optimisation exemption that autoplay-on-connect and scheduled backups depend on.

**Lost folder access.** When SAF access is lost (SD card removed, grant revoked) there is no recovery UX. `docs/ux-implementation-status.md:52` lists “Setup progress, scan completion and lost-folder-permission recovery” as approved remaining work, but the plan never specifies it.
**Impact.** A common folder layout puts variants into browse and search. Each engineer invents their own first-run and empty behaviour. Per-device and notification features fail silently without permissions, and there is nothing to test against.
**Recommended amendment.** Add to §19.1/§5: “**Root validation (MUST).** A subtree configured as an Instrumentals or Stems root is [excluded from MAIN scanning | refused]. A MAIN root nested inside another MAIN root is refused.” Add §18.0 Setup:
1. Welcome, then pick the main music folder(s).
2. An optional instrumentals/stems step with a mirrored-tree diagram and a dry-run match preview (N matched / N orphans).
3. An in-app scan progress banner; browse stays usable during the scan.
4. A completion card: songs, instrumentals and stem sets matched, plus orphans linked to Library Health.
5. Permissions requested in context with a rationale: notifications when a full scan, milestones or backups first need them; Bluetooth when per-device rules are opened; the battery helper when autoplay-on-connect or scheduled backup is enabled.
6. A per-root “Folder access lost — Re-grant” banner.
7. Empty Library/Folders/Search/Auto states linking to setup, with empty-state copy for each screen.

Add a first-run journey test to §21.3.
**Decision needed:** Yes — Should a variant (Instrumentals/Stems) root nested inside a MAIN root be silently excluded from MAIN scanning, or refused when configured?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L172, L421; V:/Development/track-forge/docs/ux-implementation-status.md (L52); https://developer.android.com/develop/ui/views/notifications/notification-permission; https://developer.android.com/develop/connectivity/bluetooth/bt-permissions

### A-033 — No large-screen/adaptive layout spec, config-change state rule, or acceptance
**Severity:** medium · **§:** §1 Targets, §2, §18 (incl. §18.6, §19.8), §21.4 · **Found by:** platform, ux-product
**Problem.** The platform facts are correct. For apps targeting API 36, Android 16 ignores `screenOrientation`, `resizeableActivity`, min/max aspect ratio and `setRequestedOrientation` on sw600dp+ displays. At API 37 the `PROPERTY_COMPAT_ALLOW_RESTRICTED_RESIZABILITY` opt-out goes away. Because §1 sets `targetSdk` = current, every tablet, unfolded foldable, split-screen and desktop window will run TrackForge at arbitrary sizes and recreate it often.

The plan does not actually conflict with this: "Portrait-first, functional landscape" asks for no orientation lock (narrowed by skeptics). The real problem is a coverage gap. The only large-screen text is §1 "phones and tablets" and the §19.8 "Per-tab density / grid columns" row. Everything in §18 assumes a phone in portrait:
- §18.6 puts the mini-player "Persistent above the tab bar", but §18.1 no longer defines a tab bar.
- The mixer is a bottom sheet.
- The practice overlay takes over the whole surface.

The plan also lacks:
- window size classes, a nav rail, list-detail, two-pane Now Playing or tabletop posture
- a rule that practice, mixer or visualizer GL state survives configuration change or resize
- any large-screen check in §21.4

**Impact.** Tablets and foldables get a stretched phone UI. Practice, mixer and visualizer state is lost on rotation or resize. Play flags large-screen quality issues, and layouts get reworked late.
**Recommended amendment.**
> §1 Targets: "… phones and tablets (incl. foldables and desktop windowing), Android Auto. Portrait-first, functional landscape. Fully resizable at every window size, with no orientation or aspect-ratio locks (ignored on sw600dp+ from targetSdk 36; the opt-out ends at 37)."
>
> New §18.0 Adaptive layout, using Material 3 window size classes:
> - **Compact** (<600 dp): the §18.1–18.7 phone layouts.
> - **Medium** (600–839 dp): a navigation rail replaces the bottom bar, and Library, Folders and Playlists use list-detail.
> - **Expanded** (≥840 dp): rail plus list-detail plus a persistent Now Playing/queue pane.
> - On medium and expanded, the mixer and practice open as a side sheet, and the mini-player docks at the bottom of the content pane.
> - Practice is two-pane in landscape and in tabletop posture.
>
> **State (MUST):** all UI state (sheets, practice panels, mixer, scroll position, visualizer preset and parameters) survives rotation, fold/unfold and resize (ViewModel + SavedStateHandle). The visualizer recreates its GL surface without resetting its state. Playback is service-owned and is not interrupted.
>
> §21.4 add:
> - M2: compact, medium and expanded layouts render on an sw600dp emulator, and a foldable posture change and a desktop-windowing resize keep playback, queue and browse position.
> - M3: practice and mixer state survive rotation and resize.
> - M4: visualizer state survives rotation and resize.

**Decision needed:** No
**Sources:** https://developer.android.com/about/versions/16/behavior-changes-16 ; https://developer.android.com/about/versions/17/behavior-changes-17 ; plan text

### A-034 — "Build notes" undefined, no deviation log or requirement IDs, and implementation status has leaked into the ratified spec
**Severity:** medium · **§:** §0, §1 non-goals, §3, §18.1, §18.2, §18.6, §19, §19.1, §19.8 · **Found by:** testability, drift
**Problem.**

*What the plan lacks:*
- §0 sends SHOULD deviations to build notes ("flag deviations in build notes") and silent-spec choices too ("record the choice in build notes"). It never says where build notes live or what form they take, and the repo has no such file.
- "Re-ratified" appears only in the §1 non-goals, with no process attached.
- There are no requirement IDs and no traceability.
- Milestone-level done already exists: §3 says "Each milestone ends with its acceptance criteria (§21.4) green." What is missing is a per-feature definition of done.

*Consequence 1: status text now contradicts ratified text.* §18.1 was rewritten to match the code. It now reads "stable primary navigation: **Library · Folders · Playlists · Search**" and "Queue and Settings are toolbar actions", and it carries status text: "Search currently searches songs; the full §7 experience remains planned." and "… remain planned where not implemented." That contradicts:
- M2 "All six tabs"
- §18.2 "**Queue tab:**"
- the §19.8 Library tabs default "Artists, Albums, Songs, Folders, Playlists, Queue — all on"
- §18.6 "above the tab bar"

*Consequence 2: deviations are scattered and never reconciled with the plan.*
- One self-labelled §0 build note, a comment in `SongFts.kt`.
- "Ruling:" lines in the agent folder `.superpowers/audit-six-repairs/progress.md`.
- Audit prompt and verification text.
- Code comments such as "Interim TagExtractor" and "File writes (TagLib) are a later binding".
- `docs/ux-implementation-status.md`, which records seven settings groups against §19's "fifteen entries in this order", and one scan action against §19.1's "Quick rescan / Full rescan | action ×2".

Unlogged rulings include: incomplete stem sets rejected whole, the 1 ms maintenance poll, the DB-only tag editor, and the Play Next semantics.

**Impact.** The plan no longer says one thing. M2 acceptance is ambiguous. Nobody can tell which MUST or SHOULD items are knowingly unmet, so later agents re-derive or contradict past rulings, and milestone acceptance cannot be audited.
**Recommended amendment.**

In §0, replace both "build notes" clauses with:
> "Build notes = `docs/build-notes.md`, one row per entry: ID, date, plan §/requirement ID, decision or deviation, rationale, classification (plan stale / code wrong), status (interim / permanent / needs ratification), owner, commit. Any code comment marking interim or deviating behavior MUST cite its row ID. A MUST cannot be deviated from in build notes; changing one requires re-ratification and a plan edit."

Add §23 Build governance:
- (a) Stable IDs on every normative statement.
- (b) Build notes as defined in §0.
- (c) A traceability table: requirement → milestone → §21.3 test → §21.4 gate.
- (d) A per-feature definition of done that feeds the §3/§21.4 milestone gate: code, the related §21.3 tests, every related §19 setting wired, a build-notes row for any gap, and verification on a reference device.
- (e) The plan stays normative. Implementation status lives in `docs/ux-implementation-status.md`, never in plan text.

Then:
- Strike the status sentences from §18.1.
- Seed `docs/build-notes.md` with the rulings above and this audit's items.
- Either re-ratify four-destination navigation (updating M2, §18.2 Queue tab, §18.6 "tab bar" and the §19.8 Library tabs default), or restore six tabs in §18.1.

**Decision needed:** Yes — Re-ratify the four-destination navigation (Library · Folders · Playlists · Search; Queue/Settings as toolbar actions) and update M2/§18.2/§18.6/§19.8, or restore the six-tab spec?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md ; V:/Development/track-forge/docs/ux-implementation-status.md ; V:/Development/track-forge/core/database/src/main/kotlin/dev/trackforge/player/core/database/SongFts.kt ; V:/Development/track-forge/.superpowers/audit-six-repairs/progress.md ; V:/Development/track-forge/docs/audits/2026-10-06-repair-verification.txt

### A-035 — §19.14 backup components are ambiguous and omit folder rules (incl. PRIVATE) and tag_backups
**Severity:** medium · **§:** §19.14, §20, §4, §15, §16 · **Found by:** consistency
**Problem.** §19.14 is the only place that lists backup components. §20 defines the `.wsbak` layout ("manifest.json … + per-component JSON exports") but not the components themselves.

The component list is ambiguous. "database (ratings/stats/practice)" sits beside "stem profiles, EQ presets, visualizer presets", which are also §4 tables. So "database" cannot mean every table, and its parenthetical is the only definition. Read that way, two omissions carry real weight:
- **`folders` rows:** flags including PRIVATE, `flagsRecursive`, `tagMask`, `compilationMode`. These live in the `folders` table, not the settings KV, so "settings" does not cover them.
- **`tag_backups`:** the only copy of each file's original tag block, which the §15 editor restore action depends on.

Coverage of the rest is unclear. Some may fall under "practice" or "stats", and some matter little:
- saved_mixes, loops, markers, milestones_awarded
- stem_registry, reverb_presets, output_profiles, the §17 per-device rules
- DB-only lyrics rows (§15 "DB-only fallback for read-only storage")
- Library Health Rebind overrides (stored in `variants`/`stem_sets`) and Ignore suppressions

The plan also does not say how restored rows are matched to files on another device.

**Impact.** Restoring on a new device brings back previously PRIVATE folders unflagged, so private content appears in browse, search and Auto. That contradicts §16 "invisible everywhere". Losing `tag_backups` breaks the editor's restore action for restored libraries.
**Recommended amendment.** Replace the §19.14 Components default with an exhaustive list mapped to §4:
> "all: Settings (settings KV) · Library rules (folders: flags + recursion, tagMask, compilationMode; Health Rebind/Ignore overrides) · Ratings & favorites · Stats (play_events, daily_stats, milestones_awarded) · Practice (practice_state, loops, markers) · Stems (stem_registry, stem_profiles, saved_mixes) · Presets (eq_presets, reverb_presets, viz_presets) · Output (output_profiles, per-device rules) · Lyrics (DB-only rows) · Tag backups (tag_backups) · Playlists (m3u8 mirror + playlist_items)"

Add to §20:
> "Manifest component names map 1:1 to §19.14. Restore rematches every folder-, song- or file-keyed row by (root, relPath), never by row ID; §4 already stores both SAF document ID and normalized relative path. Roots are user-mapped when tree URIs differ. Unmatched rows are reported. Library rules restore before, or atomically with, any component that makes content visible. Restoring without Library rules warns that PRIVATE flags will not be restored."

**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md

### A-036 — Per-folder compilationMode (§4/§5) has no UI; §19.1 exposes only a global dropdown
**Severity:** medium · **§:** §4 folders, §5 Compilation rule, §18.2, §19.1 · **Found by:** consistency
**Problem.** §4 stores `compilationMode {AUTO, ALWAYS, NEVER}` on each folder, and §5 says "Folders own grouping … `compilationMode AUTO` (default) … ALWAYS/NEVER override." But neither Folder Rules surface has a compilation control:
- §18.2 sheet: "full flag matrix (5 flags × recursive toggles) + tag-mask editor"
- §19.1 row: "per-folder: 5 flags × recursive"

§19.1 offers only a global "Compilation display | dropdown | Auto | Auto / Always per-track artists / Never". The plan never says how that global value relates to the per-folder column: default, override, or the same thing.

The value meanings themselves are consistent. §5, the §18.2 Album page ("per-track artists shown per compilationMode") and §19.1 all treat the mode as per-track-artist display. The defect is scope and UI only.

**Impact.** The per-folder override cannot be set and becomes an orphan column, or builders invent their own precedence between the two values. §0 ("Do not invent settings not listed in §19") bars adding the missing control without a plan change.
**Recommended amendment.**

Option A, keep per-folder:
- §4: make `compilationMode` nullable; null = use the global default.
- §18.2: "full flag matrix (5 flags × recursive toggles) + tag-mask editor + compilation mode (Default / Auto / Always / Never)".
- §19.1 Folder Rules notes: "per-folder: 5 flags × recursive + compilation mode; mirrors long-press sheet".
- Rename the §19.1 row: "Default compilation display | dropdown | Auto | Auto / Always per-track artists / Never; used by folders with no mode of their own".

Option B, global only:
- Drop `folders.compilationMode` from §4.
- Reword §5 "ALWAYS/NEVER override" as "the §19.1 Compilation display setting may force ALWAYS/NEVER".

**Decision needed:** Yes — Should compilation display be overridable per folder (add it to Folder Rules; global becomes the default), or global only (drop `folders.compilationMode`)?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md

### A-037 — No rule for a main that goes missing mid-playback, missing queue entries, or "Delete file" on the playing or queued song
**Severity:** medium · **§:** §5, §8.3, §9, §10, §18.3 · **Found by:** ambiguity
**Problem.** Much of this is already bounded:
- §0's least-surprising catch-all
- the §10 missing-variant fallback ("play Main with the pill's missing segment rendered disabled")
- the `songs.missing` column, plus the Health "missing files" bucket with Locate
- `playlist_items`, which keep relPath "for missing files"
- §21.2 "watchers coalesce"

Still unspecified:
1. The current **main** file disappears or throws IO errors mid-decode. A variant has a fallback; a main does not.
2. Queued songs become missing.
3. The gapless preparer, which "pre-opens the next track ~10 s out" (§8.3), finds that track missing or invalidated.
4. A rescan re-matches while the user is in Inst or Stems mode: a stem set gains or loses files, or the variant becomes an orphan. The plan does not say whether active lanes change.
5. §18.3 "Delete file (SAF confirm)" targets the playing or queued song. Its effect on variants, stems, playlist_items and play_events/stats rows is not stated.
6. A watcher-triggered quick scan overlaps a running full scan. "Runs in WorkManager" names no uniqueness policy.
7. "Incremental commits so browse is usable mid-scan" lets instrumentals commit before their mains, so Health briefly shows false orphans.

**Impact.** Implementations diverge in the playback path, and the edge cases cannot be tested. Whether a crash or stall happens depends on the implementation; skeptics judged "crashes" overstated. Instrumentation tests on the §21.3 browse→play→variant-switch path may be flaky.
**Recommended amendment.** Add to §9:
> **Library changes during playback (MUST).**
> - Active lanes keep their file descriptors until the track ends. A rescan never alters the active lane set; matcher changes apply at the next song load.
> - An IO error or disappearance of the current main marks it `missing` and advances with a snackbar. With repeat-one it stops instead.
> - The gapless preparer and queue advance skip `missing` entries at prepare time.
> - The "Delete file" confirmation lists the affected variants and stems. Delete removes [main only | main + variants + stems] (owner decision), removes the song from the queue, keeps playlist_items by relPath, and [keeps | purges] its stats rows.
> - All scans run as one unique WorkManager chain with a stated policy (watcher quick scan = KEEP while a full scan runs).
> - Health orphan buckets are computed only after the variant-matching stage commits.

**Decision needed:** Yes — Should "Delete file" remove only the main file or also its instrumental and stem files, and should its play_events/stats rows be kept or purged?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L97 ; V:/Development/track-forge/trackforge-design-plan.md:L232 ; V:/Development/track-forge/trackforge-design-plan.md:L274 ; V:/Development/track-forge/trackforge-design-plan.md:L394

### A-038 — Cue semantics: "Prefer cue-split" undefined, cue children share one normKey, cue precedence unset, crossfade rules conflict
**Severity:** medium · **§:** §5, §6, §9, §19.1, §19.3 · **Found by:** ambiguity
**Problem.** Points (b) and (d) are enough on their own for medium. Point (a) holds but has low impact.

- **(a)** "Prefer cue-split tracks | toggle | on" appears only in §19.1 and is never defined. How it differs from "Hide cue source file" is unclear, and the implementation read it as "resolve cue sheets at all".
- **(b)** normKey = normalize(relPath) (§6). Every child of one cue shares the source file's relPath, so all children get the same normKey, and §6 has no cue rule. The implementation invented `<normKey>/cue/N` (`FolderScanner.kt`), which no instrumental or stem layout can ever match. Variant matching for cue albums is therefore undefined.
- **(c)** When both an embedded CUESHEET and a sidecar `.cue` exist, the plan does not say which wins. A multi-FILE cue (one `.cue` referencing per-track files) is also undefined.
- **(d)** The crossfade rule conflicts between sections:
  - §5 is unconditional: "Cue children are gapless by construction and exempt from crossfade."
  - §9 puts it behind a toggle: "auto-disabled for … cue children (toggle, default on)".
  - §19.3 has the toggle: "Skip crossfade on gapless albums & cue | toggle | on".

**Impact.** Cue albums can never have variants. Children with identical keys may trip the duplicate-main bucket ("normKey collision"). Crossfade behavior depends on which section the engineer reads.
**Recommended amendment.**
- §19.1 Prefer cue-split notes: "on = each cue track is a `songs` row (§5) that replaces the source in browse and search; off = cue sheets are ignored and the source file is one song. 'Hide cue source file' applies only when on."
- §6, add: "**Cue children:** normKey = source normKey + `#NN` (two-digit cue track index). A cue child gets an instrumental or stem variant only when the variant source resolves to a cue with the same track count, matched by index. Otherwise its variants are unavailable (§10 fallback)."
  - Log the current `/cue/N` scheme as a build-notes deviation.
- §5, add: "When both exist, [embedded | sidecar] cue wins. A multi-FILE cue either overlays metadata on the referenced files or goes to Health as 'broken cue'."
- §5 L103: replace "and exempt from crossfade" with "and exempt from crossfade while 'Skip crossfade on gapless albums & cue' (§19.3) is on".

**Decision needed:** Yes — Should cue-album children be able to carry instrumental/stem variants (matched by track index against a same-track-count cue), and which wins when embedded and sidecar cues both exist?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L103 ; V:/Development/track-forge/trackforge-design-plan.md:L264 ; V:/Development/track-forge/trackforge-design-plan.md:L430 ; V:/Development/track-forge/trackforge-design-plan.md:L472 ; V:/Development/track-forge/core/data/src/main/kotlin/dev/trackforge/player/core/data/scan/FolderScanner.kt:L360 ; V:/Development/track-forge/core/data/src/main/kotlin/dev/trackforge/player/core/data/scan/FolderScanner.kt:L474

### A-039 — Tag-mask path derivation undefined outside Artist/Album/Song; tagMask has no inheritance rule
**Severity:** medium · **§:** §4, §5, §6, §19.1, Appendix A · **Found by:** ambiguity
**Problem.** §5 says only "artist/album = folder names per hierarchy position". §6 gives a single example: for `Artist/Album/Song.flac`, artist = parent-of-album and album = parent folder. Derivation is undefined for:
- the ratified `<Artist>/<Song>` depth (is album the artist folder name, or empty?)
- files directly in a root
- depth 4 and deeper (`Genre/Artist/Album`, `Album/CD1`)
- roots that are themselves an artist folder

Other gaps:
- "(or as path fallback)" leaves unclear whether derivation also runs when the mask is on but the tag is empty.
- Folder flags have `flagsRecursive`, but `tagMask` has no inheritance rule, so a mask on an Artist folder may or may not reach its album subfolders.
- The title strip names no pattern. The plan's only track-number regex, Appendix A `^\d{1,3}[\s.\-_]+`, is labelled "(lenient mode only)", and lenient defaults to off (§6), so it does not formally apply. A naive leading-digits strip turns `1979.flac` into an empty title. The Appendix A regex would not, because there is no separator after the digits.

**Impact.** Displayed and searchable artist, album and title values differ between implementations. Search tiers 4–6 and album grouping depend on them.
**Recommended amendment.** Replace the body of §5 "Tag mask fallback derivation". The rule is anchored to the file, matching §6's example, rather than to the root, so `Genre/Artist/Album/Song` yields artist = Artist.
> Let S = the folder segments between the root and the file, with disc-style folders (`^(cd|disc|disk)\s*\d+$`, casefolded) removed.
> - **Title** = file stem with the derivation track-number pattern removed, never stripped to empty.
> - **Album** = last segment of S when |S| ≥ 2, else empty.
> - **Artist** = second-to-last segment of S when |S| ≥ 2; the only segment when |S| = 1 (`<Artist>/<Song>`, album empty, the §18.2 no-album layout); empty when |S| = 0.
> - Higher segments (e.g. Genre) are ignored. A root that is itself an artist folder is outside the ratified layouts and gets the same rule (a documented limitation).
> - Derivation applies when a field is masked off and also when an enabled field's tag is empty.
> - `tagMask` inherits to descendant folders unless a descendant sets its own.
> - The derivation track-number pattern is Appendix A's `^\d{1,3}[\s.\-_]+`, applied regardless of the §6 lenient toggle. trackNo = its digit group.

In Appendix A, change "Track-number strip (lenient mode only)" to "Track-number strip (§6 lenient matching; always for §5 title/trackNo derivation)".

**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L105 ; V:/Development/track-forge/trackforge-design-plan.md:L123 ; V:/Development/track-forge/trackforge-design-plan.md:L433

### A-040 — HIDE_REMOTE scope beyond Auto and EXCL_STATS semantics undefined; implied flag-recursion rule unstated
**Severity:** medium · **§:** §1, §4, §7, §9, §14, §16, §17, §18.2 · **Found by:** ambiguity
**Problem.** Skeptics narrowed this finding.

*Inferable, but not written down:*
- **Recursion.** §4 has only a `flags` bit and a `flagsRecursive` bit per flag, with no explicit-off state, and §9 says "per-flag recursion honored". So a child cannot clear an inherited flag, and the effective flag = the folder's own bit OR any ancestor with that flag set recursively. The plan never states this rule.

*Already covered:*
- **PRIVATE.** §16 lists "browse, search, stats, widgets, Auto, Bluetooth metadata" and "never exposed to Android Auto or Bluetooth browse".

*Real gaps:*
1. **HIDE_REMOTE.** Only §17 Auto browse addresses it ("folder `HIDE_REMOTE` and `PRIVATE` flags always honored"). AVRCP browse, AVRCP now-playing metadata, the notification, lock screen, widgets and the scrobble broadcast are unaddressed. The implementation labels the flag "Hide from Auto / Bluetooth" (`FolderRules.kt` L51).
2. **EXCL_STATS.** §14 says only "Folder `EXCL_STATS` honored", while the same sentence is precise that "private/incognito sessions write **nothing**". It is unclear whether EXCL_STATS suppresses `play_events` rows at write time (history lost for good) or filters at query time. §7's "flag changes must not require reindex" is a query-time precedent, but only for search. The plan also does not say whether the flag stops scrobbles ("Scrobble threshold follows the counting rule") or milestones.

*Minor:*
- Whether flags can be set on folders under INSTRUMENTAL/STEMS roots (inert, since §6 variants exist only through their canonical song).
- Whether albums, artists or folders whose songs are all excluded still appear in search.

**Impact.** HIDE_REMOTE either leaks to Bluetooth surfaces or over-hides. Write-time EXCL_STATS destroys history irreversibly. Filters end up inconsistent from one surface to another.
**Recommended amendment.**

Add under the §4 `folders` table:
> "**Flag resolution:** effective F = the folder's own F bit, OR F set with recursion on any ancestor. A non-recursive F covers only the folder's direct files. Descendants cannot clear an inherited F (no tri-state). Flags apply only to folders under MAIN roots. An album, artist or folder whose every member song is excluded by a flag is excluded from that surface too."

§17:
> "`HIDE_REMOTE` = excluded from Android Auto browse/search and AVRCP browse. While such a song plays, AVRCP now-playing metadata is [shown | blanked] (owner decision). The phone notification, lock screen and widgets are unaffected."

§14:
> "`EXCL_STATS`: `play_events` rows are still written. Songs in EXCL_STATS folders are excluded at query time from dashboards, milestones and recaps (rollups filtered or rebuilt on flag change) and are never scrobbled. Toggling the flag applies retroactively and is reversible."

**Decision needed:** Yes — Should HIDE_REMOTE also blank AVRCP now-playing metadata, and should EXCL_STATS be a reversible query-time filter (rows still written, never scrobbled) rather than write-time suppression?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L68 ; V:/Development/track-forge/trackforge-design-plan.md:L185 ; V:/Development/track-forge/trackforge-design-plan.md:L345 ; V:/Development/track-forge/trackforge-design-plan.md:L377 ; V:/Development/track-forge/core/data/src/main/kotlin/dev/trackforge/player/core/data/folders/FolderRules.kt:L51

### A-041 — Search tiers lack normative match definitions and a reproducible golden fixture
**Severity:** medium · **§:** §7, §19.7, §21.3 · **Found by:** ambiguity
**Problem.** §7 pins down the canonical case: "The Black" comes first, variants never appear, and no tier-3+ item ranks above a tier-1/2 item. §0 also says that where the plan is silent, implementers "choose the least surprising behavior". The tier rules themselves are still not normative:
- Tier 2 "Title starts with query" can be read as a character prefix ("The Blackening" matches "the black") or as a token prefix.
- Tier 3 "Title contains query as whole word(s)" does not say whether a multi-word query must appear as a contiguous phrase or may match tokens in any order. It also does not say whether the last token may prefix-match during live typing ("The Bla", "paint it bl"). The same questions apply to tiers 4–6.
- Mid-word substrings ("Blackbird" for "black") are not assigned to any tier.
- "Exact" has no rule for punctuation or qualifiers ("The Black!", "The Black (Remastered)").
- The tiers cover song fields only. Albums, artists, playlists and folders are still indexed, grouped and used to set the adaptive section order.
- "Play count" is not tied to a definition: all-time or windowed counts under the §14 counting rule.
- The fuzzy "< 10 items" threshold could count all results or songs only.
- The golden fixture ("15 items containing \"black\" in assorted fields") is not specified, so nobody can reproduce it.
- The §19.7 Diacritic folding and Index filenames toggles are not reconciled with the fixed `remove_diacritics=2` index. The plan's no-reindex rule is stated only for folder flags, but a folded index cannot do diacritic-sensitive matching at all.
**Impact.** The canonical query will behave as specified. Edge-case ranking (prefixes, multi-word queries, punctuation, partial tokens while typing, album/artist/playlist results) will differ between implementations. Because the fixture is undefined, `the-black.regression` can stay green while the UX diverges.
**Recommended amendment.** Add after the §7 tier table:
> **Match definitions (MUST).** Folding is applied identically to query and fields: NFKC → casefold → diacritic strip → punctuation to space → whitespace collapse/trim. Tier 1 = folded title equals folded query. Tier 2 = folded title begins with folded query (character prefix). Tier 3 = query tokens occur in the title as a contiguous token sequence; the last query token may prefix-match (live typing). Tiers 4–6 apply the same exact/prefix/whole-word rules to their named fields. Album, artist and playlist results use their name as the "title" for tiers 1–3. Play count = all-time counted plays (§14 counting rule). The fuzzy fill threshold counts song results only.

Change the golden test to seed from a fixture data file checked into the repo. The file lists every seeded item, the field that holds "black", its play count and its expected tier. For §19.7, implement Diacritic folding as a query-time comparison against unfolded shadow columns, so no reindex is needed. Alternatively, remove that row from §19.7 as an explicit amendment, because §0 forbids omitting listed settings. Implement Index filenames as a query-time exclusion of the fileName+relPath column.
**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L185, L187, L200, L204, L529 (and L345 for the §14 counting rule)

### A-042 — Auto-resume, autoplay and reconnect grace semantics are undefined
**Severity:** medium · **§:** §17, §19.12, §9 · **Found by:** ambiguity
**Problem.** §17 lists "auto-resume on connect (on), autoplay-on-connect (off) ... Pause on disconnect (on) with 15 s reconnect grace (position held)". §19.12 repeats the defaults (auto-resume on, autoplay off, start source Last context, Reconnect grace 15 s). Neither section defines:
- When auto-resume applies: only after this device's own disconnect paused playback, only within the grace window, or on any connect.
- How auto-resume differs from autoplay, and which one wins when both apply.
- What happens when grace expires: whether the foreground service stops, and whether a later reconnect can still auto-resume. It is also unstated when the position is *not* "held".
- How the "playlist" start source picks a playlist. The rule has no playlist selector field.
- How these rules interact with §9 Resume on launch, §9 focus/call resume ("calls → pause, resume after") and Android Auto connections.
**Impact.** Playback may start unexpectedly when a car or headset connects, or fail to resume when the user expects it to. Implementers will each choose differently.
**Recommended amendment.** Replace the §17 device-rule sentence with:
> Auto-resume on connect (on): resumes only if this device's disconnect paused playback and the device reconnects within Reconnect grace; the position is held for that window. When grace expires, playback stays paused and the playback session may stop (queue and position remain persisted per §9); a later reconnect does not auto-resume. Autoplay-on-connect (off): on any connect while nothing is playing, start from the start source (last context / playlist, chosen in the rule / shuffle-all). When both could apply, auto-resume takes precedence.

Add a playlist picker to the §19.12 Per-device rules editor. Also state whether an Android Auto connection counts as a device connect, and how auto-resume yields to §9 Resume on launch and to call/focus resume.
**Decision needed:** Yes — Should auto-resume fire only after this device's own disconnect-pause within the grace window, with autoplay covering every other connect while idle?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md:L375, L608 (and L262, L266 for the §9 interactions)

### A-043 — No per-variant or per-stem time offset, and stem lead-trim breaks sync
**Severity:** medium · **§:** §4 (variants, stem_sets, stems), §8.4, §6 Stem silence audit, §11 practice memory, §5 Library Health · **Found by:** audio-engine
**Problem.** §8.4 switches variants by seeking "to the current *source-time* position" and starts all lanes on identical frames. That assumes main, instrumental and every stem share one timeline. The §4 `variants`, `stem_sets` and `stems` rows have no offset field. The only length handling is "shorter stems emit silence past their end", which covers the tail only. Independently sourced files often differ in lead-in, edit or length. Encoder delay (LAME ~1105 samples, untrimmed AAC 2112) is mostly absorbed by the gapless decoding the plan already requires, so it matters only for files without usable gapless metadata. Separately, §6 allows a destructive trim of stem lead/trail silence ("user-confirmed and out of band from the audit log"). Removing leading silence shifts that stem earlier, and nothing records or applies a compensating start offset.
**Impact.** Libraries whose variants are offset will jump on every swap. Loops, markers and practice memory are keyed by songId in source time, so they land in the wrong place in the other modes. A library-hygiene action silently destroys stem sync.
**Recommended amendment.**
- §4: add a nullable `offsetSamples` (at source rate) to `variants` and to `stems`, with an optional set-level value on `stem_sets`. In §8.4, replace "seek to the current *source-time* position" with "seek each target lane to the current source-time position plus its `offsetSamples`".
- §5/§6: estimate the offset at scan by cross-correlating main vs instrumental and main vs the stem sum, and provide a manual nudge. Add a Library Health bucket "offset / duration mismatch".
- §6 Stem silence audit, add: "Destructive trim is tail-only, or it writes the removed lead duration into the stem's `offsetSamples` and its `.trackforge/stem-silence.json` entry atomically with the file rewrite."
- The nudge is a new control, so §0 requires it to be added to §19.
**Decision needed:** Yes — Ratify a per-variant/per-stem offset field with scan-time auto-estimation and a manual nudge control (a new §19 setting)?
**Sources:** https://wiki.hydrogenaud.io/index.php?title=Gapless_playback; V:/Development/track-forge/trackforge-design-plan.md:L70–71, L109, L174–179, L236

### A-044 — Loop wrap mechanism with a 500 ms decode-ahead ring is unspecified
**Severity:** medium · **§:** §8.7, §8.3, §11 Loops / Speed trainer · **Found by:** audio-engine
**Problem.** The plan states the outcome but not the mechanism. §8.7 says "wrap is sample-accurate with a 5 ms internal crossfade (click-free)", and §8.4 says lanes "loop on identical frame positions". Each lane keeps ≥500 ms decoded ahead (§8.3) and the callback never decodes, so the wrap cannot be a seek at wrap time. The decode workers must know the active loop and write [A,B) followed by A… into each ring. The plan leaves these undefined:
- What happens when a loop is created, nudged by ±10 ms (§11) or disabled while audio past B is already buffered.
- Which samples the 5 ms crossfade overlaps (the B..B+5 ms tail vs the A head). This decides whether the loop period is exactly B−A, which the speed-trainer pass count and metronome phase depend on.
- The minimum loop length, for loops shorter than 2× the fade or the stretch block.
- Metronome behaviour at a wrap that does not fall on a beat boundary (duplicate or missing click).
**Impact.** Implementations will produce dropouts on loop edits, drifting loop periods or clicks, which means rework in M3.
**Recommended amendment.** Append to §8.7:
> **Loop wrap mechanism (MUST).** The decode workers own the active loop. In loop mode each lane worker writes [A, B) into its ring, then continues from A, overlapping the B..B+5 ms tail with the A..A+5 ms head (equal-power), so the emitted period is exactly B−A on every lane. A loop create, nudge or disable takes effect at the next wrap if B is still ahead of the ring write point; otherwise the ring is flushed and refilled from the correct position with a primed pre-roll, without dropout. Minimum loop length = max(50 ms, 4× fade). Metronome clicks are derived per sample from source time; a duplicate click within the fade window of a wrap is suppressed.
**Decision needed:** No
**Sources:** V:/Development/track-forge/engine/audio/src/main/cpp/engine/engine.cpp; V:/Development/track-forge/trackforge-design-plan.md:L232, L236, L248, L302

### A-045 — Per-track gain, trim and tempo at gapless joins arrive as smoothed buffer-boundary messages
**Severity:** medium · **§:** §8.3, §8.1, §8.8, §11 Per-song practice memory, §9 Crossfade · **Found by:** audio-engine
**Problem.** §8.1 puts per-song trim, ReplayGain, stretch and channel isolation on one bus after "Σ lanes"; only crossfade gets a second bus graph. Several of these values change at a gapless boundary: RG track gain (track mode, or smart mode outside an album context), per-song trim, and restored practice-memory tempo, pitch and isolation. The boundary falls mid-buffer. The only delivery path is the §8.3 UI queue, "applied at buffer boundaries with 10–30 ms coefficient smoothing". As a result A's tail gets B's gain, or a ramp straddles the join. Nothing makes a restored tempo take effect when the boundary reaches the stretcher input. Under stretch, the plan also does not say whether §9 crossfade durations are wall time or source time, and that decides where natural-end crossfades trigger.
**Impact.** Audible level steps or ramps at continuous-mix and live-album joins in track mode, and tempo changes landing off the boundary.
**Recommended amendment.** Add to §8.3:
> Per-track parameters travel with the audio. At a gapless transition the lane writes a boundary marker into its ring at the exact sample. The bus applies track B's trim, RG and channel isolation from that sample as a step, and the stretcher applies B's tempo/pitch when the marker reaches its input. Coefficient smoothing is reserved for user-initiated changes.

Add to §9 Crossfade: "Crossfade durations are wall time (post-stretch); the trigger point in source time = A's end − duration × tempo."
**Decision needed:** No
**Sources:** plan text (V:/Development/track-forge/trackforge-design-plan.md:L219–224, L232, L252, L264, L296)

### A-046 — ReplayGain/R128 math, precedence and clip-protection formula are unspecified
**Severity:** medium · **§:** §8.8, §4 songs (rg*/r128*), §19.4, §21.3 RG/R128 parsing suite · **Found by:** audio-engine
**Problem.** All §8.8 says is "Clip protection via peak tags (on). R128 tags honored." R128_TRACK_GAIN and R128_ALBUM_GAIN (RFC 7845) are Q7.8 fixed-point dB values relative to the EBU R128 reference of −23 LUFS. ReplayGain 2.0 targets −18 LUFS. Applied directly, R128-tagged Opus files play ~5 dB quieter than RG-tagged files. The plan also does not define:
- precedence when both tag families are present;
- that R128 values are relative to the Opus header output gain, which is already applied;
- the clip-protection formula;
- the fallback for R128-only files, which carry no peak (RFC 7845 notes that peak is unreliable for lossy codecs).
The §21.3 suite tests parsing only, not the gain actually applied.
**Impact.** Loudness mismatches across formats, and an RG implementation that cannot be tested.
**Recommended amendment.** Replace the §8.8 sentence with:
> Reference level −18 LUFS (RG 2.0). R128_* → RG-equivalent dB = value/256 + 5.0. Precedence: R128_* for Opus (when R128 tag support is on), REPLAYGAIN_* otherwise, else the no-RG preamp. The Opus header output gain is always applied by the decoder. Applied gain = min(gain + preamp, −20·log10(peak)) when peak is known. When peak is unknown, rely on the limiter; with the limiter off, cap positive gain at 0 dB.

Add to §21.3: "RG/R128 application tests: known tags produce a measured output gain within ±0.01 dB."
**Decision needed:** No
**Sources:** https://datatracker.ietf.org/doc/html/rfc7845#section-5.2.1; https://wiki.hydrogenaud.io/index.php?title=ReplayGain_2.0_specification; V:/Development/track-forge/trackforge-design-plan.md:L69, L252, L490, L667

### A-047 — Metronome summed into the limiter pumps the music, and count-in grid alignment is unspecified
**Severity:** medium · **§:** §8.1, §8.7, §11 Count-in / Metronome · **Found by:** audio-engine
**Problem.**
1. §8.1 adds the click as "→ master volume → [ + metronome/count-in bus, DSP-bypassing ] → lookahead limiter". Music clip-protected to near 0 dBFS, plus a click at the 80% default (§19.6), exceeds the −0.5 dBFS ceiling (§8.8) on every beat. The ~5 ms lookahead limiter then ducks the music around each click, a rhythmic pumping heard exactly while practicing.
2. The click joins after master volume, so lowering the in-app volume leaves the click loud.
3. Count-in "gate[s] transport start at current tempo" but the plan does not say how its beats align when the start or loop-A position is not on a downbeat; the grid has to be extrapolated back from the start position via BPM and downbeat offset. It also does not cover songs with no stored BPM, or pre-rolling the stretcher during the count-in so the first source sample emerges on time.
4. With the A/B crossfade graphs (§8.1), it is unclear which graph owns the metronome.
**Impact.** An audible artifact in the core practice feature, and count-ins that land off the beat.
**Recommended amendment.** Change the §8.1 bus tail to:
`→ master volume → lookahead limiter (music) → [ + metronome/count-in bus: single instance after the A/B sum, reserved headroom ] → final safety clip → TPDF dither (16-bit out) → AAudio`

Add beneath it: "While the metronome is on, either the music ceiling is lowered by the click peak, or the click passes through its own soft clipper." If the owner decides that master volume scales the click, master volume moves after the sum.

Add to §8.7: "Count-in beats sit on the song grid (BPM + downbeat offset), extrapolated back from the start position. The transport enters at its grid-consistent time, with the stretcher pre-rolled during the count-in. With no stored BPM, count-in is disabled and a notice is shown."
**Decision needed:** Yes — Should master volume scale the metronome/count-in click, or should the click keep its own independent level?
**Sources:** V:/Development/track-forge/engine/audio/src/main/cpp/engine/dsp_bus.cpp; V:/Development/track-forge/trackforge-design-plan.md:L221, L224, L248, L252, L304, L516

### A-048 — Engine tests mostly check bookkeeping, and DSP output away from unity is untested
**Severity:** medium · **§:** §21.3, §21.4 M1/M3 · **Found by:** audio-engine
**Problem.** §21.3 has two audio-level checks:
- the unity-chain "DSP null tests", which check for bit-exact output only with every stage off or at unity;
- the cue suite's gapless boundaries.

The remaining checks test bookkeeping. The RG suite tests parsing, not applied gain. The position-honesty test checks reported positions. The stem-sync test ("inter-lane offset ≤1 frame after seek") can pass by comparing counters.

Nothing tests any of the following:
- the limiter ceiling is never exceeded, including after dither;
- dither level and spectrum;
- EQ magnitude response;
- level continuity on variant swap and crossfade (no +3 dB bump, no gap);
- loop wraps are click-free and period-exact;
- metronome phase against the audio at 0.5–2.0×;
- lossy-codec gapless continuity outside cue files;
- position after a route change;
- DSD output level.

The M1 criterion "format matrix plays gaplessly with full DSP" has no defined measurement.
**Impact.** Milestones can go green while audible defects ship.
**Recommended amendment.** Add to §21.3:
> **Offline render harness (MUST):** the engine core also builds for desktop with a deterministic offline callback; DSP tests render audio and assert on output samples. Required tests:
> - Limiter: sample peak ≤ ceiling after dither.
> - EQ: magnitude response within 0.1 dB of analytic.
> - Variant swap and crossfade: peak deviation ≤0.5 dB, no gap.
> - Loop wrap: click-free; period = B−A samples.
> - Metronome: click onset within 1 ms of the grid in output time at 0.5–2.0×.
> - Lossy gapless: discontinuity ≤ codec noise floor.
> - Dither level/spectrum, route-change resume position and DSD level, each with a numeric tolerance set in the test plan.

In §21.4, replace M1's "plays gaplessly with full DSP" with "passes the harness gapless-discontinuity test for every format with full DSP on".
**Decision needed:** No
**Sources:** plan text (V:/Development/track-forge/trackforge-design-plan.md:L664–669)

### A-049 — Device-connect automation and volume presets fail when triggered from the background
**Severity:** medium · **§:** §17 Per-device rules, §19.12, §12 Per-output profiles · **Found by:** platform
**Problem.** §17 and §19.12 specify auto-resume on connect (default on), autoplay-on-connect (default off) with a start source, a bound output profile, a volume preset (default off) and a 0–5 s connect delay. §12 profiles are “Auto-applied on route change”. The plan never mentions background starts, foreground services, `BLUETOOTH_CONNECT`, CompanionDeviceManager, headset intents or `setStreamVolume`. Suppose a device connects while TrackForge is not in the foreground and the mediaPlayback FGS is not running:
1. On API 31+, starting an FGS from the background throws `ForegroundServiceStartNotAllowedException`. A Bluetooth connection is not on the exemption list.
2. On Android 15 (target 35+), `requestAudioFocus` returns FAILED unless the app is the top app or holds an FGS.
3. On Android 17, for all apps, playback, focus and volume calls are silenced without a visible activity or a non-short FGS. At target 37 the FGS also needs while-in-use (WIU) status. Background-started FGSs lack it, except those started from a notification, a widget or an external media key.
4. A volume preset applied through `setStreamVolume` is silently ignored in the background on 17.
5. A manifest receiver cannot get `ACTION_HEADSET_PLUG`, and USB attach arrives as an activity intent. The wired/USB “same rule set” therefore works only while the process is alive.
6. On 31+, the BT name and MAC need the `BLUETOOTH_CONNECT` (Nearby devices) runtime permission. Without it, `AudioDeviceInfo` addresses are anonymised, so `bt:<mac>` keys are unreliable.

Two cases still work. A PLAY sent by the car or headset over AVRCP arrives as a media button, which is exempt and carries WIU. A reconnect inside the grace window also works if the FGS was kept alive. Narrowed by review: these features are not impossible in general. The failure is limited to connects that happen outside a live FGS or grace window.
**Impact.** Auto-resume is the only device rule on by default. It will fail silently in the field for connects outside the grace window, and so will the opt-in autoplay and volume preset. Symfonium users report this same pattern. No milestone gate exercises device rules, so the failure would first appear after release.
**Recommended amendment.** Replace the §17 Per-device rules paragraph with:
> **Per-device rules** (each named BT device; wired and USB get the same rule set, applied only while the process is alive): **auto-resume on connect** (on) covers a reconnect inside the reconnect grace window. During the grace window the mediaPlayback FGS and MediaSession stay alive, and the disconnect is modeled as playback suppression (`playWhenReady=true` + suppression reason), not as pause. **Autoplay-on-connect** (off) beyond the grace window: [Option A: removed] / [Option B: requires a CompanionDeviceManager association for each device, created from the rule editor, plus `REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND`. The editor states that on API 37 audio may still be silenced, because CDM starts are not on the WIU list]. Start source (last context / playlist / shuffle-all), bound output profile, **volume preset applied as engine gain (never `AudioManager` stream volume)**, connect delay 0–5 s. Device key: `bt:<mac>` only when `BLUETOOTH_CONNECT` was granted through an in-context request, with rationale, from the rule editor; otherwise type + productName. Pause on disconnect (on) with 15 s reconnect grace (position held).

In §19.12, change the Per-device rules default to “auto-resume on (within reconnect grace)”. Add to §21.3 an Android 17 soak run with `adb shell cmd audio set-enable-hardening throw` covering three cases:
- a BT reconnect inside the grace window resumes playback;
- a BT reconnect outside the window behaves as the chosen option specifies, with no exception and no silent failure;
- a call interruption.

**Decision needed:** Yes — Should autoplay-on-connect beyond the grace window be dropped, or kept through a per-device CompanionDeviceManager association that may still be silenced on Android 17? And should BT devices be keyed by MAC (needs the Nearby devices permission) or by type + productName?
**Sources:** https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start · https://developer.android.com/about/versions/17/changes/bg-audio · https://developer.android.com/about/versions/17/behavior-changes-17 · https://issuetracker.google.com/issues/375228130 · https://support.symfonium.app/t/auto-playback-on-bt-connect/5551 · https://android.googlesource.com/platform/frameworks/base/+/a23b5ffbd90f · V:/Development/track-forge/app/src/main/AndroidManifest.xml

### A-050 — No section assigns the system duties the custom Media3 Player adapter must handle
**Severity:** medium · **§:** §2 System media surfaces, §9 Audio focus, §9 Resume on launch, §8.6 Route change, §19.12 · **Found by:** platform
**Problem.** Media3 handles audio focus, becoming-noisy and wake handling only inside ExoPlayer. §2 wraps a custom engine “via a `Player` adapter”, so the app owns all of these duties. The plan describes only the intended behaviour (“transient loss → duck (default, level −12 dB) or pause; calls → pause, resume after (on)”). It does not specify:
(a) **Ordering.** On Android 15 (target 35+), a focus request fails unless the app is the top app or holds an FGS, so the FGS must be running first.
(b) **Focus loss types.** §9 and §19.12 treat `AUDIOFOCUS_LOSS_TRANSIENT`, which must pause, the same as `LOSS_TRANSIENT_CAN_DUCK`. On API 26+ the platform also ducks automatically without calling the app back. A user-set −12 dB level therefore needs `setWillPauseWhenDucked(true)` plus gain applied in the engine.
(c) **Keeping the FGS.** During calls, transient loss and the reconnect grace, the adapter must report `playWhenReady=true` with a suppression reason, not paused, so that `MediaSessionService` keeps the FGS. Android 17 guidance is to keep it through interruptions under 10 minutes. Otherwise “resume after call” breaks under the Android 15 and 17 rules.
(d) **Unplugging.** `ACTION_AUDIO_BECOMING_NOISY` must pause playback before the §8.6 route-change rebuild reopens the stream on the speaker.
(e) **Playback resumption.** On Android 11+, resuming from system media controls, or from a Bluetooth PLAY while the process is dead, needs Media3's `MediaButtonReceiver` in the manifest plus `onPlaybackResumption`. §9 “Resume on launch” covers only app launch.
**Impact.** Expect focus failures, silent playback, no auto-resume after calls, ducking applied twice or at the wrong level, audio bursting from the phone speaker on unplug, and no resumption from the car. These are the most common defects in custom-engine players.
**Recommended amendment.** Change the §9 focus sentence to: “Audio focus: transient loss → pause; transient loss with may-duck → duck (default, level −12 dB) or pause; calls → pause, resume after (on).” Then add:
> **9.1 Player adapter system duties (MUST).** Media3 performs these only for ExoPlayer, so the `Player` adapter owns them:
> (a) The mediaPlayback FGS is running before any `requestAudioFocus` call.
> (b) LOSS_TRANSIENT pauses. LOSS_TRANSIENT_CAN_DUCK ducks per §19.12, with `setWillPauseWhenDucked(true)` so the platform does not auto-duck, and the Duck level is applied as engine gain.
> (c) During calls, transient loss and the reconnect grace, the adapter reports `playWhenReady=true` with a playback-suppression reason, never paused, so that `MediaSessionService` keeps the FGS through interruptions of up to 10 min.
> (d) `ACTION_AUDIO_BECOMING_NOISY` pauses playback before the §8.6 route-change rebuild.
> (e) Media3's `MediaButtonReceiver` is declared in the manifest, and `onPlaybackResumption` restores the last queue and position for system media controls and Bluetooth PLAY when the process is dead.

Pin a minimum Media3 version in §2. Add to §21.3 the following checks, run on API 35 and 37 with `cmd audio set-enable-hardening throw`:
- a call longer than 1 minute auto-resumes;
- a navigation prompt ducks at the configured level;
- unplugging pauses;
- AVRCP PLAY after the process is killed resumes the last queue.

**Decision needed:** No
**Sources:** https://developer.android.com/about/versions/17/changes/bg-audio · https://developer.android.com/media/media3/session/background-playback · https://issuetracker.google.com/issues/375228130

### A-051 — No design for losing SAF grants on restore, transfer or reinstall, for picker limits and grant caps, or for Auto Backup rules
**Severity:** medium · **§:** §2 Storage, §4 roots.treeUri, §5 Library Health, §19.14/§20 Backup, §19.10/§19.11 tokens · **Found by:** platform
**Problem.**
- **Lost grants.** Persisted URI permissions are not restored by Auto Backup, device-to-device transfer, `.wsbak` restore or reinstall. The plan stores `roots.treeUri`, and every file reference stores “both SAF document ID and normalized relative path”. It has no “root access lost” state and no re-grant flow.
- **Backup rules.** The repo manifest sets `allowBackup=true`, and the plan specifies no backup or data-extraction rules. Auto Backup would therefore copy the database with dead treeUris and plaintext tokens (ListenBrainz, Last.fm, Discogs, Musixmatch, Genius).
- **Picker limits.** On Android 11+ the folder picker refuses volume roots and Download/, so music stored at an SD-card root cannot be added as a root.
- **Grant cap.** Persisted grants are capped at 128 (≤API 29) and 512 (30+). Each use of §5's per-file “Locate (re-pick file)” consumes one.
**Impact.** After a restore or a phone migration the library appears empty or broken. Secrets leak into cloud backups. Locate eventually fails once the cap is reached.
**Recommended amendment.** Add to §5:
> **Grant lifecycle.** At startup, reconcile `getPersistedUriPermissions()` against `roots`. A root without a live grant enters an **Access lost** Library Health bucket, with a one-tap re-pick that rebinds the root and its files by relPath. Locate re-picks inside an existing granted tree where possible, and releases stray single-document grants after rebinding, so the total stays under the platform cap. Onboarding explains that Android 11+ cannot grant a volume root or Download/ and asks for a subfolder.

Add to §19.14/§20: “Android Auto Backup is governed by `dataExtractionRules` (API 31+) and `fullBackupContent` (≤30). Both exclude every §19.10/§19.11 token and key; alternatively, tokens are never backed up. Restored roots go through the Access lost flow.”
**Decision needed:** No
**Sources:** V:/Development/track-forge/app/src/main/AndroidManifest.xml · plan text

### A-052 — No About / open-source licenses screen, and §0 forbids adding one
**Severity:** medium · **§:** §0, §2 Licensing constraints, §18.1, §19 root (fifteen entries), §19.15 · **Found by:** licensing-online
**Problem.** Several bundled components require attribution inside the app:
- FFmpeg's checklist asks for the statement that the software “uses libraries from the FFmpeg project under the LGPLv2.1” in the about box.
- LGPL-2.1 §6 requires a prominent notice and a copy of the license.
- MIT (signalsmith-stretch, plus signalsmith-linear in the repo) requires the copyright and permission notice in all copies, binaries included.
- Apache-2.0 (Oboe, Media3, Room, AndroidX, Hilt, Kotlin) requires the license text and any NOTICE contents.
- soxr bundles pffft, whose FFTPACK-derived BSD-style terms require the notice in binary distributions.

§2 constrains only which licenses are acceptable and how libraries are linked. Nothing in the plan provides a surface for notices:
- §19 fixes fifteen root entries “in this order”, and none is About/Licenses.
- The §18.1 toolbar actions are only Queue and Settings.
- §0 says “Do not invent settings not listed in §19”.

The repo already shows the gap. `app/build.gradle.kts` excludes `/META-INF/{AL2.0,LGPL2.1}`, `LICENSE.md` and `LICENSE-notice.md` from the APK. The prebuilt COPYING.LGPLv2.1 and LICENCE files sit beside the `.so` prebuilts and are never surfaced in the app.
**Impact.** Built literally, every APK ships without the required LGPL, MIT and Apache attribution, which is a license breach in every distribution channel. A builder who adds the screen anyway is deviating from a ratified inventory.
**Recommended amendment.** In §19, change “fifteen entries” to “sixteen entries” and add:
> ### 19.16 About & licenses
> | Setting | Type | Default |
> |---|---|---|
> | App version | info | — |
> | FFmpeg notice | info | the FFmpeg LGPLv2.1 statement required by ffmpeg.org/legal.html, the exact configure line, and a link to the release source bundle |
> | Open-source licenses | editor (component list → full license text) | generated from the third-party inventory |

Add to §2:
> A checked-in third-party inventory lists every native and JVM component, transitive dependencies included: FFmpeg, soxr + pffft, TagLib + utfcpp, signalsmith-stretch/linear, Oboe, Media3, AndroidX; later FluidSynth, libsndfile and libusb. AboutLibraries or the oss-licenses plugin collects the Gradle dependencies; native libraries are added as manual entries. License files are excluded from packaging only if the in-app screen reproduces them. Acceptance check: every `.so` in the APK has an inventory entry.

**Decision needed:** No
**Sources:** https://ffmpeg.org/legal.html · https://www.gnu.org/licenses/old-licenses/lgpl-2.1.html · V:/Development/track-forge/app/build.gradle.kts · V:/Development/track-forge/engine/audio/src/main/cpp/third_party/signalsmith-stretch/LICENSE_LINEAR.txt

### A-053 — Shipping LGPL libraries as separate .so files is necessary but not sufficient for compliance
**Severity:** medium · **§:** §2 Licensing constraints, Appendix B, §22.2, §22.3 · **Found by:** licensing-online
**Problem.** “All LGPL components ship as separately linked `.so` files” satisfies the relinking route of LGPL-2.1 §6(b). Apart from Appendix B's “Verify final license report emits LGPL”, it is the plan's only compliance mechanism. Missing:
- **Corresponding source.** The exact source of each shipped version must accompany the app or be covered by a written offer (§6(a)/(c)/(d)). That means FFmpeg 7.1.1 and soxr 0.1.3 as in the repo, TagLib 2, and later FluidSynth. LGPL-2.1 §0 counts the scripts that control compilation and installation as source. The repo builds a custom libffmpeg.so by amalgamating static archives with `build_android_lgpl.sh` (`--disable-asm` etc.), so that script, the full configure line and any patches belong in the source bundle. FFmpeg's checklist also asks for a changes.diff, hosted on the same server as the binary.
- **App terms.** The EULA/ToS must permit modification for the user's own use and reverse engineering to debug such modifications. The plan never states the app's own license or EULA.
- **License version.** Nothing forbids `--enable-version3`. LGPLv3 adds Installation Information obligations, which are awkward for signed APKs and AABs.
- **Library names and interface.** Nothing requires keeping sonames unobfuscated or the exported interface stable, so a replacement `.so` built by a user may not load.
- **Patches.** There is no policy for publishing patches to FFmpeg, soxr or TagLib.
**Impact.** Distribution can infringe the LGPL even though the linking architecture is correct. Producing source bundles for past releases after the fact is hard if the exact build inputs were not archived per release.
**Recommended amendment.** Append to §2 Licensing constraints:
> **LGPL distribution checklist (MUST).** Applies to every LGPL library shipped in a release: FFmpeg, soxr and TagLib now, plus FluidSynth and any LGPL library from §22.2/§22.3 once built.
> 1. Produce a source bundle containing the upstream tarballs, patches as changes.diff, the build scripts (e.g. `build_android_lgpl.sh`) and the exact configure/CMake lines. Host it next to the binary, or ship a 3-year written offer.
> 2. The About screen links the bundle.
> 3. The app's EULA/ToS permits modification of the LGPL components, and reverse engineering to debug such modifications.
> 4. LGPL-2.1-or-later only: no `--enable-version3`, no `--enable-nonfree`.
> 5. Library sonames stay recognizable and are loaded dynamically, so a user-built replacement can be dropped in.
> 6. Any patch to an LGPL library is published.

Append to Appendix B: “No `--enable-version3` or `--enable-nonfree`. Archive the exact configure line and build script with each release.”
**Decision needed:** No
**Sources:** https://www.gnu.org/licenses/old-licenses/lgpl-2.1.html · https://ffmpeg.org/legal.html · V:/Development/track-forge/engine/audio/src/main/cpp/third_party/ffmpeg/build_android_lgpl.sh · V:/Development/track-forge/engine/audio/src/main/cpp/third_party/soxr/build_android_lgpl.sh

### A-054 — The Genius lyrics provider can only be built by scraping, which Genius's terms prohibit
**Severity:** medium · **§:** §15 Providers, §19.10 · **Found by:** licensing-online
**Problem.** §15 ratifies “optional Genius key (Genius = plain text only)” as a lyrics source. §19.10 lists a “Genius API key” field, and §0 forbids omitting any §19 setting. The official Genius API returns song, artist and annotation metadata plus the page URL, but no lyrics text; lyricsgenius and others document this. The only way to get lyrics is to fetch and parse genius.com HTML. Genius's terms bar scraping and data-mining, and Genius relied on that clause against Google/LyricFind. The contract claim was later held preempted, but the clause remains, and so does Genius's willingness to enforce it. A user-supplied key does not change what the API returns.
**Impact.** The feature cannot be built as specified. If it is built anyway, it becomes an HTML scraper that breaches the provider's terms and breaks whenever genius.com markup changes.
**Recommended amendment.** Choose one:
- **(A) Remove Genius.** Change the §15 lyrics clause to “Lyrics = **LRCLIB** (keyless, synced `.lrc`, the default) + optional Musixmatch key.” and the §19.10 row to “Musixmatch API key | text | empty”.
- **(B) Re-scope Genius to metadata.** Keep the key, but change §15 to “Genius key: song/annotation metadata lookup with an ‘Open on Genius’ link-out; no lyrics text is fetched or stored”, and relabel the §19.10 row to match.

Either way, re-ratify the provider list with LRCLIB as the only keyless lyrics source.
**Decision needed:** Yes — Should Genius be removed entirely, or kept as a metadata lookup with an “Open on Genius” link-out and no lyrics text?
**Sources:** https://johnwmillr.github.io/scraping-genius-lyrics/ · https://bigishdata.com/2016/09/27/getting-song-lyrics-from-geniuss-api-scraping/ · https://masslawblog.com/contracts/does-genius-have-an-illegal-scraping-case-against-google/ · https://www.theregister.com/2023/06/26/supreme_court_google_genius/

### A-055 — Scrobble eligibility follows the editable counting rule and ignores the services' rules and practice playback
**Severity:** medium · **§:** §14 Counting rule, §14 Scrobbling, §11, §10, §4 play_events, §21.4 M4 · **Found by:** licensing-online
**Problem.** §14 says “Scrobble threshold follows the counting rule”, and the counting rule (≥50% or ≥4 min) is “both editable”. The services' rules are fixed. Last.fm requires a track longer than 30 s, played for half its duration or 4 minutes, whichever comes first. ListenBrainz asks for half or 4 minutes, whichever is lower, and for nothing below that to be submitted. The defaults match apart from the 30 s floor. The gaps:
- **Editable threshold.** A user who sets 10% submits non-compliant listens, and there is no 30 s minimum.
- **Practice playback.** At defaults, a 20 s loop repeated for 4 minutes counts and scrobbles, and so do speed-trainer runs.
- **Variants.** INST/STEMS playback is scrobbled as the vocal recording.
- **Tempo.** At speeds other than 1.00×, it is unclear whether `msListened` measures wall time or source time.
- **Folder flags and cue children.** It is not stated whether EXCL_STATS (honored by the counting rule) and HIDE_REMOTE suppress scrobbles. Cue children are not addressed. Incognito and private-revealed sessions already send no scrobbles under §16.
- **Now-playing retries.** Last.fm says failed now-playing calls must not be retried, but the plan specifies one undifferentiated “offline queue + retry”.
- **Acceptance.** M4 tests only that the scrobble queue survives airplane mode, not eligibility.
**Impact.** Users' public listening profiles fill with practice reps and variant plays, and submissions break the services' published rules. Each user supplies their own ListenBrainz token and Last.fm key/secret, so any enforcement falls on that user's own key or account, not on an app-wide key.
**Recommended amendment.** Replace “Scrobble threshold follows the counting rule.” with:
> **Scrobble eligibility** is fixed, not user-editable, and independent of the stats counting rule:
> - Track duration must exceed 30 s.
> - At least 50% of the duration or 4 min of **source-time** listening, whichever is lower.
> - At most one scrobble per song load.
> - Never scrobbled: practice-overlay sessions, loop repeats, trainer runs, incognito/private sessions (§16).
> - MAIN plays scrobble; INST/STEMS plays scrobble only when “Scrobble instrumental/stems plays” (§19.11 toggle, default off) is on.
> - EXCL_STATS [and HIDE_REMOTE — decide] folders suppress scrobbles. Cue-child handling is stated explicitly.
> - Now-playing updates are fire-and-forget; only listens enter the offline queue + retry.

Add to §21.4 M4: “Scrobble eligibility unit tests are green: 30 s floor, threshold, loop/practice/trainer exclusion, variant rule, folder flags, no now-playing retry.”
**Decision needed:** Yes — Should INST/STEMS plays scrobble (suggested: optional, default off), and should EXCL_STATS and HIDE_REMOTE folders suppress scrobbles?
**Sources:** https://www.last.fm/api/scrobbling · https://listenbrainz.readthedocs.io/en/latest/users/api/core.html

### A-056 — The privacy gate can be bypassed through Settings, Folder Rules and backup/restore, and admin screens show private folder names
**Severity:** medium · **§:** §16, §19.13, §19.1, §18.2, §18.3, §5, §19.14, §20 · **Found by:** security-privacy
**Problem.** The plan's only authentication is the optional `BiometricPrompt` on the reveal action (§16). Nothing requires it for:
(a) changing §19.13 “Reveal method” from Biometric/PIN back to Session toggle;
(b) clearing the PRIVATE flag in the §19.1 Folder Rules editor, which lists folders independently of the Folders tab;
(c) viewing §19.13 “Private folders | list (view; edited via Folder Rules)”, which shows folder names while they are hidden;
(d) §5 Library Health buckets (missing files, decode failures, no art, duplicates) and §18.3 “Info (full tech + paths)”, neither of which is stated to filter private items;
(e) exporting a `.wsbak` or settings JSON that contains the private-folder list and private songs' history;
(f) restoring a `.wsbak` whose settings switch the reveal method off or clear PRIVATE flags. Per §20 the app is a handler for any `.wsbak` file.

Item (c) directly contradicts §16 (“`PRIVATE` folders are invisible everywhere … until revealed”), and it applies even under the default Session toggle. The other items are left unstated rather than contradicted.
**Impact.** For users who opt into Biometric/PIN, anyone holding the unlocked phone can defeat the gate in a few taps without ever reaching the prompt. For all users, private folder names appear in Settings, and possibly in Library Health and Info, without a reveal, contrary to §16.
**Recommended amendment.** Add to §16:
> When reveal method = Biometric/PIN, the following require a successful authentication: changing any §19.13 setting; adding or removing the PRIVATE flag; viewing the private-folder list; exporting a backup or settings file that includes private-scoped data; restoring any component that alters privacy settings or folder flags. Library Health, song Info, Folder Rules lists and settings-adjacent folder pickers filter PRIVATE folders unless revealed.

Change the §19.13 row to “Private folders | list (view only while revealed; edited via Folder Rules) | —”. Add to §21.3 one test per gated action and one per filtered surface.
**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md §5, §16, §18.2, §18.3, §19.1, §19.13, §19.14, §20

### A-057 — No privacy tests in the test plan or milestone acceptance
**Severity:** medium · **§:** §3, §16, §21.3, §21.4 (also §4, §14) · **Found by:** security-privacy
**Problem.** §3 puts the "privacy system" in M2. §16 says PRIVATE folders are "invisible everywhere (browse, search, stats, widgets, Auto, Bluetooth metadata) until revealed" and that incognito means "no history, no stats, no recents, no scrobbles". §4 and §14 back that up: "Private sessions write no rows at all" and "private/incognito sessions write **nothing**". Nothing in §21.3 or §21.4 tests any of this. The only test near privacy is §21.3's "`the-black.regression` golden ranking test (§7) plus fuzzy and exclusion-flag ranking tests", and that covers ranking, not whether private items leak onto other surfaces. The M2 gate ("matcher corpus + `the-black.regression` green; Auto browse works; tag editor round-trips with backup blob") would still pass with every privacy leak found elsewhere in this audit present.
**Impact.** Privacy regressions can ship while the suite is green, and there is no objective test for "privacy system done".
**Recommended amendment.** Add to §21.3: "**Private-leak matrix** (instrumentation, MUST). Seed one PRIVATE folder and one public folder. Assert that PRIVATE titles, art and paths are absent from: browse; search (local and REMOTE contexts); the Android Auto browse and search tree; AVRCP browse; MediaSession metadata after hide; the notification and lock screen; widgets; the persisted queue and resume state; launcher shortcuts; stats, rollups, recaps and milestones; playlists and m3u8 export; `.wsbak` and JSON exports; the now-playing broadcast; the scrobble queue; recent searches; Library Health; logs. Incognito: a scripted session adds zero rows to `play_events`, `daily_stats` and `scrobble_queue`." Change the M2 line in §21.4 to: "M2 = matcher corpus + `the-black.regression` green; **private-leak matrix green**; Auto browse works; tag editor round-trips with backup blob."
**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md §3, §4, §14, §16, §21.3, §21.4

### A-058 — Native parsing at scan time has no crash containment (plus unneeded FFmpeg protocols and no hardening)
**Severity:** medium · **§:** §2, §5, §8.3, §19.1, §21.3, Appendix B · **Found by:** security-privacy
**Problem.** *Core (upheld by skeptic review):* §5 does tag extraction "(TagLib, native, fd-based …)" and probing inside the app process, "in WorkManager". §19.1 turns on "Scan on launch" and "Watch for changes" by default. A malformed file that crashes TagLib or FFmpeg kills the app process mid-scan. Scans commit incrementally, and quick scan diffs by (relPath, size, mtime). So the file that crashed was never committed, and the next launch parses it again: a crash loop the user can't escape. The plan has no per-file scan journal and no quarantine, even though Library Health already has a "decode failures" bucket. *Secondary (defense-in-depth; skeptic review judged most of these overstated as stated vulnerabilities):*
- No compiler hardening, sanitizer CI or fuzz targets in §21.3.
- No version pinning or security-update cadence for FFmpeg 7, TagLib 2 or soxr.
- §5 passes "a dup'd file descriptor per file" but never says who owns or closes it.
- Appendix B enables "protocols (fd, file, pipe)". All I/O goes through a custom AVIOContext, so the file and pipe protocols are unneeded surface.
- No scope is stated for resolving cue FILE directives and m3u8 entries, e.g. a `../` path from a public cue or playlist into a PRIVATE folder.
**Impact.** One bad file can make the app unusable on every launch. Parser memory-safety bugs run with the app process's privileges: library-root write grants, network access, stored tokens. Unscoped cue or m3u8 resolution could surface private audio under public entries.
**Recommended amendment.** *Core.* Add to §5 "Scan pipeline": "Before natively parsing each file, write a scan-journal entry (docId, stage), and clear it on completion. On process start, any uncleared entry quarantines that file: later scans skip it, and it is listed under Library Health → decode failures with a Retry action. Scan-time tag and probe parsing SHOULD run in a separate `:scanner` process (preferably `isolatedProcess`) that receives fds, so a parser crash kills only that process." *Hardening (lower priority):*
- (a) Appendix B: replace `+ protocols (fd, file, pipe) + swresample` with `+ protocols (fd) + swresample`.
- (b) §5: "Kotlin hands the dup'd fd over with `ParcelFileDescriptor.detachFd()`. Native owns it and closes it exactly once. fdsan is enabled in debug builds."
- (c) Native build: `-fstack-protector-strong`, `_FORTIFY_SOURCE=2`, full RELRO, plus a HWASan CI job.
- (d) §21.3: libFuzzer targets for the AVIOContext/demux path, TagLib read, and the cue, LRC, m3u8 and AutoEq parsers.
- (e) §5 cue support and playlist import: "Cue FILE and m3u8 entries resolve only inside the same configured root, never as absolute paths or URLs. An entry in a non-private folder never resolves into a PRIVATE folder."
- (f) §2: pin FFmpeg, TagLib and soxr versions and state a security-update cadence.
**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md §2, §5, §8.3, §19.1, §21.3, Appendix B

### A-059 — Biometric/PIN reveal gate: authenticators per API level and the no-secure-lock case are undefined
**Severity:** medium · **§:** §1, §16, §19.13 · **Found by:** security-privacy
**Problem.** §16 specifies an "optional biometric/PIN gate (`BiometricPrompt`)", and §19.13 has "Reveal method | dropdown | Session toggle (· Biometric/PIN)". So "PIN" means the system device credential through BiometricPrompt, not an app-specific PIN, and the concerns about app-PIN storage, KDF hashing and rate limits apply only if the owner wants an app PIN. Three things remain unspecified:
- **Authenticators per API level.** With `minSdk 26` (§1), the gate has to go through androidx.biometric, and the allowed authenticator combinations differ by API level. Per the androidx `BiometricManager.Authenticators` reference, `BIOMETRIC_STRONG | DEVICE_CREDENTIAL` is unsupported on API 28–29, and `DEVICE_CREDENTIAL` alone is unsupported before API 30.
- **No secure lock.** The plan doesn't say what happens when the device has no secure lock screen or no enrolled biometric.
- **Binding.** The plan doesn't say whether reveal is tied to a successful authentication result (e.g. a Keystore key with `setUserAuthenticationRequired`) or just flips a session flag.
**Impact.** Implementers decide semantics and fallback per device. On some API levels or devices the gate silently drops to no authentication (fail-open), or locks users out of their own folders (fail-closed).
**Recommended amendment.** In §16, replace "optional biometric/PIN gate (`BiometricPrompt`)" with: "optional Biometric/PIN gate = androidx.biometric `BiometricPrompt`, accepting a biometric or the device screen-lock credential. There is no app-specific PIN. Authenticators by API level:
- API 30+: `BIOMETRIC_STRONG | DEVICE_CREDENTIAL`.
- API 28–29: biometric, falling back to `KeyguardManager.createConfirmDeviceCredentialIntent`.
- API 26–27: fingerprint or the KeyguardManager credential.

If the device has no secure lock screen, Biometric/PIN can't be selected in §19.13, and the row is disabled with an explanation. If a selected gate later becomes unavailable, reveal never opens silently (behavior per decision below). Reveal state is set only from the authentication-success callback." If the owner instead wants an app PIN, specify a salted PBKDF2 or Argon2 hash, backoff after 5 attempts, and storage excluded from backup.
**Decision needed:** Yes — When the device has no secure lock screen, or the gate later becomes unavailable, should Biometric/PIN fail closed (unselectable/locked), or fall back to the plain session toggle?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md §1 (minSdk 26), §16, §19.13; https://developer.android.com/reference/androidx/biometric/BiometricManager.Authenticators

### A-060 — tag_backups keeps the full tag block, embedded art included, as a Room BLOB that can exceed CursorWindow
**Severity:** medium · **§:** §4, §15, §21.4 · **Found by:** data-architecture
**Problem.** §4 defines "`tag_backups` | songId, originalTagBlob (BLOB), createdAt", and §15 says "the complete original tag block is stored in `tag_backups`". A complete tag block includes embedded pictures (ID3 APIC, FLAC PICTURE, MP4 covr), which are commonly 1–10 MB. The plan sets no size limit, doesn't exclude pictures and names no other storage. Android's default CursorWindow is 2 MB, and reading a row whose BLOB is larger throws `SQLiteBlobTooBigException`. The M2 gate "tag editor round-trips with backup blob" (§21.4) won't catch this if the fixtures are small. Large blobs also bloat the DB and any backup built from it.
**Impact.** Restoring original tags fails for exactly the files most likely to have large covers. The backup gets written but can't be read back.
**Recommended amendment.**
- §4: replace the row with "`tag_backups` | songId, blobPath (file at `noBackupFilesDir/tag-backups/<uuid>.bin`), sha256, sizeBytes, createdAt — file written once before first tag write, restorable; the row holds metadata only".
- §21.4 M2: change to "tag editor round-trips with backup blob, **including a fixture with ≥3 MB of embedded art**".
- §19.14/§20: state explicitly whether tag backups are a `.wsbak` component.
**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md §4, §15, §19.14, §20, §21.4; https://developer.android.com/reference/android/database/sqlite/SQLiteBlobTooBigException

### A-061 — The §19 completeness rule has no verifying test and doesn't cover settings nothing reads
**Severity:** medium · **§:** §0, §4, §19 · **Found by:** testability
**Problem.** §0 says: "Do not invent settings not listed in §19; do not omit any that are." §4 says every setting is declared once in the registry ("key, screen route, title, keywords, type, default, range") and that there are "No orphan settings." But §19 lists about 200 settings in prose tables with no stable keys, and no test compares the registry against §19. "No orphan settings" catches undeclared settings, not declared settings that nothing reads. The status doc shows the drift has already started:
- "Complete availability audit of settings consumers, detailed editors and dependencies" is still open (line 51).
- Settings are "organized into seven task-based groups" (line 8), against §19's "fifteen entries in this order".
- "One library scan action is exposed instead of duplicate quick/full scan promises" (line 10), against §19.1's "Quick rescan / Full rescan | action ×2".

Line 9 ("Unavailable settings actions/editors are disabled and explained") partly mitigates dead toggles, but nothing tracks or tests it.
**Impact.** Settings go missing, carry the wrong default or range, or do nothing, and the build stays green. §0's hard rule can't be enforced.
**Recommended amendment.** Add a machine-readable appendix (e.g. `settings-inventory.json`) that gives every §19 row a stable key, type, default and range, and have the §19 tables reference those keys. Add to §21.3: "**Settings inventory test:** registry keys, types, defaults and ranges equal the appendix exactly, with none missing and none extra. Every key has at least one consumer test, or an explicit registry status `disabled-until-Mx` (UI disabled with an explanation) recorded in build notes." Record intentional deviations, such as the regrouping and the merged scan action, in build notes or re-ratify them in §19.
**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md §0, §4, §19; V:/Development/track-forge/docs/ux-implementation-status.md lines 8–10, 51

### A-062 — The stem-sync test loosens the §8.4 MUST and covers only seek
**Severity:** medium · **§:** §8.4, §21.3, §21.4 (also §8.3, §8.5) · **Found by:** testability
**Problem.** §8.4 is a MUST: "All lanes seek/start/loop on identical frame positions." On a variant or stem switch, target lanes seek "to the current *source-time* position", and "shorter stems emit silence past their end". The only check in §21.3 is "stem-sync test (inter-lane offset ≤1 frame after seek)", and §21.4 makes it the only M3 engine gate ("M3 = stem-sync test green; …"). That test allows 1 frame where the MUST says identical, and it only exercises seek. Left untested: start; loop wrap; source-time alignment on a variant or stem switch; lanes at different source rates (per-lane soxr); silence padding after a short stem ends; long-run alignment; and one lane's ring underrunning. The plan doesn't define what happens when a lane starves (all lanes stall, or the starved lane slips), or how to measure the offset when only the summed bus can be observed. Stretch runs on the summed bus (§8.5), so it can't create an inter-lane offset by construction; test it only as a regression guard.
**Impact.** The realistic failures, misalignment after loops, switches or lane starvation, would all pass M3.
**Recommended amendment.** Replace the §21.3 parenthetical with: "**stem-sync test:**
- Signals: an impulse train per lane, at mixed source rates (44.1, 48 and 96 kHz), captured through per-lane taps on the offline sink.
- Operations: start, N random seeks, 100 loop wraps, a variant/stem switch, a short stem reaching its end, and forced starvation of one lane.
- Tolerance: 0 frames between same-rate lanes, ≤1 frame for resampled lanes."

Add to §8.3/§8.4: "**Lane starvation:** if any lane's ring underruns, the transport clock holds and all lanes output silence until every ring has refilled. Lanes never slip relative to one another."
**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md §8.3, §8.4, §8.5, §21.3, §21.4

### A-063 — Now Playing has no collapse order for compact phones, large fonts or landscape
**Severity:** medium · **§:** §1 (Targets), §18.4, §19.8 · **Found by:** ux-product
**Problem.** §18.4 stacks, from top to bottom:
- top bar (chevron, context, overflow)
- art zone
- variant pill with mixer handle
- title/artist/album
- favorite + 5-star row
- seekbar (waveform style, cue ticks, loop overlay)
- 5-button transport
- "Secondary row (toggleable): jump-back · practice · sleep timer · EQ · queue"
- tech readout
- lyrics toggle

§19.8 lets users hide seven NP elements ("toggle ×7 | all on"). But every default is on, and nothing collapses automatically by height, font scale or orientation. §1 promises only "Portrait-first, functional landscape" and never defines "functional". The auditor estimates about 800dp with all defaults on, on a 360dp-wide phone. Common 360×640–800dp phones have roughly 640–760dp usable, and that is before Android 14+ non-linear font scaling (up to 200%) or landscape (about 360dp tall). The implementation made NP scroll (status doc line 17: "Now Playing can scroll"), which competes with two vertical gestures the plan assigns: "Swipe-up = queue peek" and "pull-down while scrubbing = fine-scrub". "Compact-screen transport prioritization" is still open (status doc line 50).
**Impact.** On small phones and at large font sizes the transport gets clipped or scrolled off screen, the vertical gestures conflict with scrolling, and the layout gets reworked repeatedly.
**Recommended amendment.** Add to §18.4: "**Fit rules (MUST):** transport, seekbar and title stay visible without scrolling. As available height shrinks or fontScale rises, collapse in this order:
1. Art scales down to a minimum of about 160dp, then becomes a thumbnail beside the title.
2. Favorite and rating fold into the title row.
3. Below a defined height threshold, or at fontScale ≥1.3, the secondary row and tech readout move to overflow.

Landscape and expanded widths use two panes (art/visualizer | controls). The NP root never scrolls vertically." Add to §21.3/§21.4: "NP screenshot tests at 360×640dp and 360×800dp, at fontScale 1.0 and 2.0, in portrait and landscape: transport and seekbar fully visible."
**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md §1, §18.4, §19.8; V:/Development/track-forge/docs/ux-implementation-status.md lines 17, 50; https://developer.android.com/about/versions/14/features#non-linear-font-scaling

### A-064 — The practice overlay has no layout model and no defined relationship to the mixer sheet
**Severity:** medium · **§:** §10, §11, §18.5, §19.8 · **Found by:** ux-product
**Problem.** §18.5 is one sentence: "Waveform becomes the primary surface (zoom, loop handles, markers); loop/marker rail with add/rename; tempo + pitch sliders with reset chips; panels for metronome, speed trainer, count-in; tap-tempo pad; channel isolation; trim; notes." Tool behavior is specified (the §11 table, §19.6 defaults), but the layout isn't: there is no hierarchy, no panel model, and no phone or landscape arrangement. The headline workflow is looping a passage at 80% with drums muted, which needs the waveform/loop, tempo and the stem mixer on screen together. But the mixer is a separate bottom sheet, opened from the pill's handle "in Stems mode" (§10). The plan doesn't say whether the pill and handle stay reachable in practice, or how the sheet and the overlay stack. Back and exit ordering (panel, then overlay, then NP) is also unspecified. Status doc line 50 lists "a fully focused Practice workspace" as open work.
**Impact.** This is UI-layer only, with no engine or data impact. Builders improvise layouts, the core musician workflow needs constant sheet toggling, and the practice UI will probably be redone.
**Recommended amendment.** Replace §18.5 with: "**Practice workspace.**
- Top (fixed): the zoomable waveform, the loop/marker rail and a compact transport, always visible.
- Bottom: a tabbed panel with tabs Speed/Pitch · Loops/Markers · Metronome/Count-in/Trainer · Mix · Notes/Trim/Channel. The Mix tab embeds the §10 stem mixer rows (faders, mute/solo, meters, profile), so faders and waveform are visible together. The panel collapses to a peek height.
- Landscape and expanded widths (including tabletop posture): waveform and panel side by side.
- Back: closes an expanded panel first, then exits practice to Now Playing.
- Keep-screen-on is honored (default on). Minimum supported size: 360×640dp."

Add to §21.4 M3: "practice workspace usable at 360×640dp (screenshot test)."
**Decision needed:** Yes — While in practice, should the stem mixer be embedded as a Mix tab of a tabbed practice workspace, or stay the separate §10 bottom sheet?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md §10, §11, §18.5, §19.6, §19.8; V:/Development/track-forge/docs/ux-implementation-status.md line 50

### A-065 — Accessibility and photosensitivity are never specified
**Severity:** medium · **§:** §10, §11, §12, §13, §18.4, §18.6, §18.8, §19.8, §21.3, §21.4 · **Found by:** ux-product
**Problem.** All three skeptics searched the whole plan (§0–§22 and the appendices) and found no mention of accessibility, TalkBack, content descriptions, contrast, touch targets, font scaling, reduced motion or photosensitivity. The plan has three kinds of gap:
- **Gesture-only actions.** Art swipe to skip, art double-tap to favorite, art long-press for the quick menu, long-press on shuffle/repeat for the mode pickers, pull-down fine-scrub, swipe-up queue peek, mini-player swipe-away to stop, and dragging loop handles and EQ curve points.
- **State shown only by a small glyph or by colour.** The hollow dot vs the "unavailable" dot, the INST/STEMS badge, folder flag glyphs and stem colours.
- **Custom controls with no defined semantics.** Faders (−∞…+6 dB), waveform seek and the 16-point EQ curve.

Two features can exceed the WCAG 2.3.1 threshold of three flashes per second. One is the Psychedelic visualizer (feedback framebuffer, palette cycling, beat-reactive transitions). The other is the metronome visual flash, which is on by default (§19) and flashes more than 3 times per second above 180 BPM. The system remove-animations setting is never honoured. Accent-from-art (§18.8, §19.8) and dynamic colour over artwork have no minimum contrast. §21.3 and §21.4 contain no accessibility tests, and docs/ux-implementation-status.md says TalkBack and large-text checks have never been done.
**Impact.** Skeptics agree the omission is real but say the original impact was overstated. The narrower version: without a spec, Compose screens will ship gesture-only paths and unlabeled custom controls that TalkBack users cannot reach. The default-on metronome flash and the Psychedelic presets carry a photosensitivity risk. Play pre-launch accessibility reports will flag missing labels and small targets. Adding semantics to finished screens costs more than specifying them now.
**Recommended amendment.** Add a new section:
> **§18.9 Accessibility (MUST).**
> - Every gesture action also exists as a visible control or a TalkBack custom action. This covers art skip, favorite, quick menu, shuffle/repeat mode pickers, fine-scrub, queue peek and mini-player stop.
> - Pill segments, variant badges, availability dots and folder flag glyphs carry content descriptions and state descriptions. No state is conveyed by colour alone.
> - Faders and sliders expose range semantics with dB or % values and step sizes.
> - Touch targets are at least 48 dp.
> - The EQ offers a band list with numeric entry as an alternative to the curve. Loop nudge buttons are the accessible path for loop handles.
> - When theming from art or dynamic colour, text contrast of at least 4.5:1 is enforced.
> - All layouts are verified at fontScale 2.0.
> - When system animations are off or reduce-motion is on, the visualizer uses a non-flashing default preset. Beat-reactive transitions and the metronome visual flash are capped at 3 flashes/s in all modes.
> - A photosensitivity notice is shown before the first Psychedelic preset runs.

Add to §21.3: "Automated Compose accessibility checks on every screen; a scripted TalkBack pass over browse→play→variant-switch→practice." Add to §21.4: M2 = accessibility checks green; M4 = visualizer reduced-motion and flash compliance.
**Decision needed:** No
**Sources:** https://www.w3.org/WAI/WCAG22/Understanding/three-flashes-or-below-threshold.html ; https://developer.android.com/guide/topics/ui/accessibility/apps ; V:/Development/track-forge/docs/ux-implementation-status.md

### A-066 — Delete file / Edit tags on a cue child act on the whole album image
**Severity:** medium · **§:** §4, §5 (Cue support), §6, §15 (Tag editor), §18.3 · **Found by:** ux-product
**Problem.** §18.3 offers "Edit tags" and "Delete file (SAF confirm)" on every song, with no exception. Under §5 and §4, each cue track is a `songs` row that points into the source file (`isCueChild`, `cueSourceSongId`, `cueStartMs/cueEndMs`). The plan never says how either action treats cue children. As written:
- **Delete file.** Deleting track 3 of a single-file FLAC+CUE album deletes the entire album image.
- **Edit tags.** The §15 editor is a single-song TagLib writer. On a cue child it would write the album file's tags, when it should edit the cue track's TITLE/PERFORMER in the CUESHEET or `.cue`.
- **Deleting a main with variants.** For a main song with an instrumental or stems, the plan doesn't say whether the variant files are offered for deletion.

Skeptics narrowed this finding. The other two parts are partly mitigated by the plan: tag writes are recoverable through `tag_backups` (§15), and orphaned variants surface in Library Health (§5) with Rebind/Ignore. The unmitigated core is delete on a cue child, plus the undefined cue-child tag semantics.
**Impact.** One tap on a single track can unrecoverably delete a whole album image, and the SAF confirm doesn't say so. Cue-child tag edits would put track metadata into album-level tags. Variant files silently become orphans.
**Recommended amendment.** Replace the §18.3 tail with:
> "… · Edit tags (cue children: edits that track's TITLE/PERFORMER in the CUESHEET or sidecar `.cue`, or is read-only until supported) · … · Delete file (SAF confirm). For cue children the item reads 'Delete album image (N tracks)…' and the confirm names the source file and N. For songs with variants the confirm lists the instrumental and stem files and offers 'Also delete variants' (default off); otherwise it warns that they will appear as Library Health orphans."

Add §21.3 regression tests for three cases: delete on a cue child, tag edit on a cue child, and delete of a main that has variants.
**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md

### A-067 — No favorites list or listening-history view in M1–M4
**Severity:** medium · **§:** §4 (songs.favorite), §9, §16, §18.1, §18.4, §18.7, §19.8, §22.1 · **Found by:** ux-product
**Problem.** `favorite` can be set from the NP button, the art double-tap (default per §18.4/§19.8), the headset remap (§9) and the notification slot (§18.7). Songs can also be rated 0–10 half-stars (§4). Nothing in M1–M4 lists favorites. The only route is the `favorite` field of the smart-playlist engine (§22.1), which is deferred past M4.

§16 says incognito suppresses "no history, no stats, no recents, no scrobbles", but no history or recently-played surface is defined anywhere. `play_events` exist, but the M4 dashboards are not a listening history.

Skeptics narrowed the finding. Recently added, Most played and Top rated are already reachable as §18.1 sort options (artists by recently added/most played, albums by added/played, songs by added/plays/rating). The remaining gap is a Favorites list and a History view.
**Impact.** Favoriting from four entry points has nothing to browse until after M4. Builders will invent screens. The incognito suppression in §16 can't be specified or tested against surfaces that don't exist.
**Recommended amendment.** Add to §18.1:
> "The Playlists destination contains built-in system lists (M2): **Favorites** and **Recently played (History)**. They are fixed queries with no rule builder. They honour folder exclusions, PRIVATE visibility and incognito (§16). History supports Remove item and Clear history. 'Recents' in §16 means the Recently played list."

Optionally add Top rated, Recently added and Most played as convenience lists. Add to §21.3: "An incognito session writes no History rows and changes no Recently played entries."
**Decision needed:** Yes — Should Favorites and Recently played ship as built-in lists in M2, or should favorites stay browsable only through the deferred (post-M4) smart playlists?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md

### A-068 — The queue screen doesn't define how the explicit queue and the context continuation are shown or edited
**Severity:** medium · **§:** §9, §18.1, §18.2, §18.4 · **Found by:** ux-product
**Problem.** The whole queue UI spec is §18.2 ("Queue tab: drag-reorder, swipe-remove, context header, jump-to-current") plus the §18.4 swipe-up peek and queue button. §9 defines two layers: explicit Play next / Add to queue items, and auto-continue into the playback context. The spec leaves these open:
- whether upcoming context tracks are listed;
- whether context tracks can be reordered or removed, and what that does to the context;
- how the Play-Next block is marked;
- how shuffle order is displayed.

Clear queue, Save queue as playlist and Undo are missing. §18.2 still calls it a "tab", although §18.1 now makes Queue a toolbar action.
**Impact.** Queue implementations will diverge, users will be surprised by what plays next, and the UI will need rework once the §9 rules surface on screen.
**Recommended amendment.** Replace the §18.2 queue sentence with:
> "**Queue screen** (toolbar action, §18.1), in three sections:
> - **Now playing.**
> - **Up next:** the explicit items, with the Play-Next block visibly marked. Drag to reorder; swipe to remove, with Undo.
> - **Continuing from <context>:** a preview of upcoming context items in play order (shuffled order when shuffle is on). Removing an item skips it for this pass. Dragging an item promotes it into Up next.
>
> Actions: jump-to-current, Clear up next (with Undo), Save queue as playlist. Move up / Move down are the accessible alternatives to drag."
**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md ; V:/Development/track-forge/docs/ux-implementation-status.md

### A-069 — Milestone acceptance has no UX criteria
**Severity:** medium · **§:** §21.3, §21.4 · **Found by:** ux-product
**Problem.** §21.4 gates milestones only on engine, matcher/search, tag, stems, practice and preset tests. The only UI coverage is one item in §21.3 ("instrumentation smoke on the browse→play→variant-switch→practice path") and the vague M2 criterion "Auto browse works". Nothing covers navigation, first run, compact or large-screen layouts, font scale, TalkBack, contrast, notification and widget controls, or privacy surfaces. A whole-plan search found no other hits. docs/ux-implementation-status.md reports device UX as unvalidated and Espresso as blocked on Android 17, so even the one smoke path may not run.
**Impact.** M2 and M3 can be declared green while the UX is broken.
**Recommended amendment.** Append to §21.4:
> - **M1:** notification, lock-screen and mini-player controls verified.
> - **M2:** first-run journey; empty states; navigation plus the Back behaviour table; screenshot tests at compact/medium/expanded × fontScale 1.0/2.0 × light/dark; automated accessibility checks green; privacy redaction verified; Android Auto DHU checklist passes. The DHU checklist replaces "Auto browse works" and covers the browse tree, transport, and PRIVATE content being absent.
> - **M3:** practice workspace usable at 360×640 dp and in landscape, with mixer and loop controls usable together.
> - **M4:** visualizer reduced-motion and flash compliance.

Add "§21.5 Device matrix". It names the phones, the tablet or foldable, and the emulator API levels each gate runs on, plus the UI-test runner to use while Espresso is blocked on Android 17.
**Decision needed:** No
**Sources:** V:/Development/track-forge/docs/ux-implementation-status.md

### A-070 — The ratified plan was edited in place with no versioning, and the edit adds status prose that is already stale
**Severity:** medium · **§:** header, §0, §18.1 · **Found by:** drift
**Problem.** The header still reads "Version 1.0 · … · Status: ratified, build-ready". §0 says "Every decision here was explicitly ratified by the product owner". The ratified §18.1 text ('all six on … (ratified)') was replaced inside commit f6dfa30, "Save uncommitted audit-six-repairs work and docs". The plan has no revision table, changelog or amendment procedure. Its only re-ratification language is the §1 non-goals clause ("permanent unless re-ratified"). Nothing records who approved the change.

The new text also mixes implementation status into the spec: "Search currently searches songs; the full §7 experience remains planned" and "… remain planned where not implemented". That status is already outdated. `SongsViewModel` now renders `LibrarySearchGroups` (artist and album groups) on the Search destination.
**Impact.** Readers can't tell ratified requirements from status notes or agent edits. Status sentences rot within weeks and then contradict the code, which erodes trust in the whole document.
**Recommended amendment.**
1. Change the header to "Version 1.1 · … · Status: ratified (see Revision history)".
2. After §0, add a **Revision history** table with the columns Version | Date | Sections | Change | Ratified by. Row 1.0 is the original. Row 1.1 is the §18.1 navigation change (Library · Folders · Playlists · Search; Queue and Settings as toolbar actions), with the owner's ratification recorded.
3. Add to §0: "Amendments bump the version and add a revision-history row naming the ratifier. Implementation status lives in docs/ux-implementation-status.md and build notes, never in this document."
4. In §18.1, delete "Search currently searches songs; the full §7 experience remains planned. Per-view persistent sort, density, grid columns, fast-scroll and format badges remain planned where not implemented." Replace it with the normative "Search implements §7. Each Library view has persistent sort, density, grid columns, fast-scroll and format badges." Move the status to docs/ux-implementation-status.md.
**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md ; V:/Development/track-forge/feature/songs/src/main/kotlin/dev/trackforge/player/feature/songs/SongsViewModel.kt ; V:/Development/track-forge/docs/ux-implementation-status.md

### A-071 — The §9 queue model has no mapping onto the Media3 session timeline, and the context resume point is undefined
**Severity:** medium · **§:** §2, §9, §17, §18.4, §18.7, §21.4 · **Found by:** gap-playback-control-plane
**Problem.** §9 defines two lists: a playback context, and an explicit queue (Play Next inserts after the last Play-Next item, Add to Queue appends) that auto-continues into the context. §2 only says "`MediaSession` wrapping the custom engine via a `Player` adapter". Media3 exposes one ordered list of `MediaItemData`, with `mediaItemIndex`, `hasNext/hasPreviousMediaItem`, `STATE_ENDED` and `seekTo(index)`. The plan never defines:
- what that list contains;
- the item uid;
- whether auto-continued songs become explicit-queue rows;
- where auto-continue resumes in the context after a Play-Next song from elsewhere;
- what a controller's tap on a context item does;
- whether `hasNextMediaItem` is true when auto-continue will supply a next;
- when `STATE_ENDED` is reported.

The code shows the contract being invented:
- A one-item playlist with uid = song.id (TrackForgePlayer.kt 146-161).
- In media3-common 1.5.1, `SimpleBasePlayer.State.Builder.setPlaylist` asserts "Duplicate MediaItemData UID in playlist", so naively widening the list to the queue would throw as soon as a song appears twice.
- `tryAutoContinue` copies context songs into the explicit queue one at a time (PlaybackController.kt 1433-1447).
- `PlaybackContext.nextId` restarts at the context's first song when the current song is not in the context (PlaybackContext.kt 67-71).
- ENDED is guessed as position ≥ duration (TrackForgePlayer.kt 113).

Skeptics narrowed this finding. The Media3 controller impact is mostly prospective. Today controllers see a one-item queue with `hasNextMediaItem` false: a degraded Android Auto queue and AVRCP list, not a crash. The 50k-item timeline and the duplicate-uid crash happen only if someone widens the list naively. The resume point is a real §9 gap that has already produced a defect. After a Play-Next song from outside the context, auto-continue restarts the context from its first song.
**Impact.** Auto and AVRCP show a single item and no next. Phone and controllers can disagree about what comes next. Any future widening of the timeline risks duplicate-uid crashes or full-context re-sends. Users who Play-Next a song from outside the album are thrown back to track 1. The only acceptance criterion is "Auto browse works".
**Recommended amendment.** Add **§9.1 Session timeline contract**:
1. **Composition.** History window of H items, then the current item, the whole explicit queue, and the next K context items (owner sets K; 50–100 suggested). Recomputed on any queue, context or shuffle change.
2. **Identity.** The `MediaItemData` uid is a stable queue-entry id. Context items get a synthetic id (contextId + ordinal). `mediaId` is the canonical songId (the cue child's id for cue children).
3. **Materialisation and resume.** State whether context items enter the explicit queue when they become current, or never. When explicit items drain, auto-continue resumes after the last context item played, not at the start of the context.
4. **Navigation.** `seekTo(index)` on a context item jumps within the context. The owner decides whether the explicit queue is kept or discarded.
5. **End state.** `hasNextMediaItem` is true whenever auto-continue or repeat-queue will supply a next. `STATE_ENDED` is reported only when the queue is exhausted and auto-continue is off, or the context is exhausted.
6. **Queue title** is "Playing from <context>".

Add a §21.3 test: a queue containing a duplicate song plus a 50k all-songs context publishes at most H+1+N+K items, the Auto queue lists them, and auto-continue resumes at the correct context position after a Play-Next from outside it.
**Decision needed:** Yes — Should the session timeline expose K upcoming context items (and what K), and should tapping a context item on a controller keep or discard the explicit queue?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md ; V:/Development/track-forge/app/src/main/kotlin/dev/trackforge/player/app/playback/TrackForgePlayer.kt ; V:/Development/track-forge/core/data/src/main/kotlin/dev/trackforge/player/core/data/playback/PlaybackController.kt ; V:/Development/track-forge/core/data/src/main/kotlin/dev/trackforge/player/core/data/playback/PlaybackContext.kt ; https://developer.android.com/reference/androidx/media3/common/SimpleBasePlayer

### A-072 — The gapless preparer has no next-track contract, invalidation rules or incoming-slot model
**Severity:** medium · **§:** §8.1, §8.3, §8.4, §9, §10, §19.3, §19.6 · **Found by:** gap-playback-control-plane
**Problem.** The only text on the preparer is §8.3's "gapless preparer thread pre-opens the next track ~10 s out". Skeptics narrowed the ownership point. §2's layering implies that Kotlin owns the queue, context, shuffle and repeat, so "who resolves next" is implied. What the plan never states is the push contract to the engine. The real gaps are:
- **Invalidation.** Nothing says what cancels or replaces a pre-opened track: a queue reorder or remove, Play Next or Add to Queue inside the window, a shuffle toggle or mode change, repeat switching to one, a variant-mode change, a missing-variant setting change, a seek back out of the window, an active loop, a trainer run, or an armed sleep timer.
- **Incoming slots.** The gapless next, the crossfade B graph (§8.1) and the variant-swap target (§8.4) all need incoming lanes. The plan doesn't say how many slots the engine has or how they are shared.
- **Stems mode.** Pre-opening N lanes is unspecified.
- **Repeat-one.** The plan doesn't say whether to pre-open the same track for a seamless loop or nothing.
- **Lead time.** Crossfades run up to 10 s (§19.3). A 10 s fade must already be decoding at T−10 s, so pre-opening "~10 s out" leaves no margin.

The code shows rules being invented in PlaybackController.kt:
- `maybePrefetchAndArm` (1014-1082) only looks at the next explicit-queue row, or wraps under repeat-queue. Auto-continued songs are added only at the boundary, so they are never pre-opened.
- It returns early in STEMS mode (1032).
- It never checks `RepeatMode.ONE`. With a natural-end crossfade above 0 it begins a transition to the next queue item even under repeat-one (1070-1080).
- `cancelNext` is called only from play, seek, queue-tap, jump and variant-swap paths (299, 325, 387, 423, 703, 861), never on queue edits or shuffle/repeat changes.
- The variant swap reuses the single `prepareNext` slot and drops the gapless pre-open (701-703, 729).
- The lead time comes from an invented `TransitionPolicy.prepareLeadMs(xf)` (1049).
**Impact.** Gapless silently fails for auto-continued tracks and in Stems mode. A natural-end crossfade can override repeat-one. Edits in the last ~10 s leave a stale pre-opened track or turn a gapless transition into a hard cut. The M1 gate ("format matrix plays gaplessly") can't be specified against this.
**Recommended amendment.** Add **§8.3.1 Next-track resolution**:
> - Kotlin's queue owns next(). It pushes {uri or lanes, play window, gain, transition type, xfMs} to the engine whenever next() changes, and no later than max(10 s, xf + 2 s) before the boundary.
> - Any change to next() atomically replaces or cancels the pending next. Triggers: queue edit, Play Next / Add to Queue, shuffle, repeat or shuffle-mode change, variant mode, missing-variant setting, auto-continue resolution, loop activation, sleep-timer arm. Once a crossfade is audible it is committed.
> - Repeat-one: next() = current, giving a seamless loop. Active loop or trainer run: no pre-open.
> - The engine has one incoming slot, shared by gapless, crossfade and variant swap. A variant swap inside the window re-pushes next() in the new mode.
> - Stems mode pre-opens N lanes, or the plan states that Stems mode hard-cuts and why.

Add one §21.3 test per invalidation trigger, plus tests for auto-continue gapless and repeat-one with a natural-end crossfade.
**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md ; V:/Development/track-forge/core/data/src/main/kotlin/dev/trackforge/player/core/data/playback/PlaybackController.kt

### A-073 — No engine-to-Kotlin event channel
**Severity:** medium · **§:** §8.3, §8.6, §2, §5, §21.3 · **Found by:** gap-playback-control-plane
**Problem.** §8.3 defines only one direction: "UI→engine parameter changes via lock-free message queue, applied at buffer boundaries". The reverse path, engine to Kotlin transport, is never specified:
- **Event set.** Track boundary, end of stream, loop wrap, count-in complete, decode error (with file and position), underrun, stream disconnect, and the §8.6 rate-mismatch reopen.
- **Delivery semantics.** Queued edges or a polled state snapshot? A snapshot merges two boundaries that arrive close together, such as short cue children or quick skips.
- **Audible-frame stamping.** The ring holds at least 500 ms (§8.3), so the decoder reaches a boundary up to a ring's depth before it is heard. Metadata keyed to the decoder switch flips early.
- **Threading.** Oboe error callbacks run on a separate thread, but a Media3 Player may be used only on its application looper.
- **Media3 mapping.** Should an underrun report STATE_BUFFERING? Should a decode error skip to the next item or stop with a PlaybackException?

Narrowed by skeptics: route-change *policy* already exists in §8.6 ("rebuild stream, apply the new output profile (§19.4), resume position"). For disconnects, only the reporting path is missing. Exact field lists and thresholds are engineering detail. The plan-level gap is the channel contract plus the error and underrun policy.

The code already invents its own rules:
- `PlaybackController.kt` 239-266 reads level-triggered `ended`/`transitionComplete` booleans and a `loopWrapCount` from a StateFlow with `distinctUntilChanged`.
- `TrackForgePlayer.kt` 110-137 turns any engine error into STATE_IDLE with "Playback failed. Select a track to retry." One corrupt file therefore stops a 50k-song shuffle.

**Impact.**
- Transitions can be lost or doubled, because level flags pass through `distinctUntilChanged`.
- Lock-screen and scrobble metadata change up to about 500 ms before the boundary is heard.
- Error behaviour differs between surfaces.
- No §21.3 suite (for example cue "gapless boundaries") can assert transport events.

**Recommended amendment.** Add a subsection after §8.3:

"**Engine → transport events.**
- The engine publishes typed events on an SPSC event ring. One Kotlin transport thread drains it in order and never merges or coalesces events.
- Event types: `TrackBoundary(frame, itemToken)`, `EndOfStream(token)`, `LoopWrap(frame, count)`, `CountInDone`, `DecodeError(token, code, posMs)`, `Underrun(lane, frames)`, `StreamDisconnected(reason)`, `StreamReopened(rate)`.
- Each event carries its engine frame and the presentation timestamp at which it becomes audible. Metadata, Media3 item transitions and scrobble boundaries switch at that timestamp.
- The transport publishes Media3 state on the Player's application looper.
- Decode error: record the song in the Library Health 'decode failures' bucket and hard-cut to the next item. After 3 consecutive failures, stop with a PlaybackException.
- Underrun: no Media3 state change unless it lasts longer than 500 ms, then STATE_BUFFERING.
- StreamDisconnected follows the §8.6 route-change policy with transport state preserved."

Add to §21.3: "Transport-event tests: two boundaries 100 ms apart produce two item transitions. A decode error on item 2 of a 3-item queue advances to item 3. Metadata flips at the audible frame, not at the decoder switch."
**Decision needed:** No
**Sources:** plan text (§8.3, §8.6); V:/Development/track-forge/core/data/src/main/kotlin/dev/trackforge/player/core/data/playback/PlaybackController.kt; V:/Development/track-forge/app/src/main/kotlin/dev/trackforge/player/app/playback/TrackForgePlayer.kt

### A-074 — Cue children have no timeline, timebase or boundary contract
**Severity:** medium · **§:** §4, §5, §8.3, §11, §15, §21.3 · **Found by:** gap-playback-control-plane
**Problem.** The plan mentions cue children only in these places:
- §4: `isCueChild`, `cueSourceSongId`, `cueStartMs`, `cueEndMs`.
- §5: "Cue children are gapless by construction and exempt from crossfade".
- §9: "cue-aware".
- §18.4: "cue/chapter ticks".
- §21.3: "gapless boundaries".

"Gapless by construction" states an outcome without a mechanism. The plan leaves undefined:
1. **Presentation.** Is a cue child shown to Media3 and the UI as a clipped item (duration = cueEnd − cueStart, child-relative position) or on the source file's timeline?
2. **Timebase** for each of these:
   - loops and markers (§4 `aMs`/`bMs`/`posMs`);
   - lyrics (the `.lrc` sidecar and the §15 per-song offset exist per file, not per child);
   - waveform peaks (§11 "keyed by songId+mtime": child or source?);
   - the long-track threshold (§9);
   - jump-back clamps.
3. **Playback.** Do consecutive children play as one continuous decode with a metadata-only boundary at cueEnd, or as separate opens of the same file that need the §8.3 preparer and a sample-accurate seek?
4. **Missing end.** What is the last child's `cueEndMs` when the sheet omits it?
5. **Transition type.** A child boundary should be reported as an automatic item transition even though the URIs are identical. The plan doesn't say so.

The code shows the gap:
- `PlaybackController.kt` 59-60 (`activeWindow`) invents a "play window" that maps cue regions to display-relative positions.
- `maybePrefetchAndArm` returns early when the next item shares the current file's `docUri` (line 1029), so consecutive children are never pre-opened.
- The prepare collector special-cases a matching `docUri` (208-210).

**Impact.**
- Gapless cue playback is an M1 scope item (§3) and a §21.3 suite, yet it rests on an undefined mechanism.
- Different features may store loops, markers and lyric offsets in different timebases, and practice memory and backups would carry the inconsistency forward.
- Lyrics for a cue-split album cannot line up per track.

**Recommended amendment.** Append to §5 "Cue support":

"**Cue child timeline.**
- A cue child is a clipped item. Every position exposed to the UI, Media3, loops, markers, long-track memory, jump-back and lyrics is child-relative ms in [0, cueEndMs − cueStartMs]. Loops and markers are stored child-relative.
- Consecutive children of one source, in queue order, play as a single continuous decode. The engine emits `TrackBoundary` at the cueEnd frame, and Kotlin advances the queue without reopening (Media3 `MEDIA_ITEM_TRANSITION_REASON_AUTO`).
- A non-consecutive child opens the source and seeks sample-accurately to cueStartMs.
- Children use the source's lyrics with an implicit offset of −cueStartMs.
- Waveform peaks are generated once per source file and windowed per child.
- A missing end time on the last child means end of file."

Add to the §21.3 cue suite:
- loop and marker positions round-trip child-relative;
- consecutive children produce exactly one auto transition each, with no reopen.
**Decision needed:** No
**Sources:** plan text (§4, §5, §9, §11, §15, §18.4, §21.3); V:/Development/track-forge/core/data/src/main/kotlin/dev/trackforge/player/core/data/playback/PlaybackController.kt

### A-075 — Sleep timer's finish-current-track has no end condition under loops or repeat-one
**Severity:** medium · **§:** §9, §19.3, §19.6, §8.7, §11 · **Found by:** gap-playback-control-plane
**Problem.** The sleep timer is specified in two places only:
- §9: "**Sleep timer:** duration, fade length, finish-current-track (on)".
- §19.3: "30 min, fade 10 s, finish-track on".

Finish-track is on by default and waits for the current track to end. Under three common conditions the track never ends, so the timer never fires:
- an active loop at the default count of ∞ (§19.6; §4 `playCount` 0 = ∞);
- repeat-one;
- a speed-trainer run (§8.7).

Also undefined:
- what counts as the end for a cue child, and whether a 70-minute track is waited out in full;
- whether the fade covers the last fade-length of the track or starts after the end;
- that the gapless pre-open (about 10 s out, §8.3) and the natural-end crossfade must be suppressed while the timer is armed;
- what expiry does: pause or stop, whether position is saved for long-track memory and resume, and whether playWhenReady is cleared so §17 auto-resume on connect cannot restart playback;
- expiry during count-in.

Neither §21.3 nor §21.4 has a sleep-timer test. §21.2 mentions the fade only as a wakelock exception.

**Impact.**
- The default configuration fails for musicians practising with loops: the player keeps playing.
- The next track can be pre-opened or crossfaded in before the pause.
- Implementations will diverge.

**Recommended amendment.** Replace the §9 sleep-timer clause with:

"**Sleep timer:** duration, fade length, finish-current-track (on).
- With finish-current-track on, once the duration elapses the timer waits for the earliest of:
  - (a) the natural end of the current item (for a cue child, the end of its region);
  - (b) the end of the current loop pass when a loop is active (loop count ignored);
  - (c) the end of the current repetition under repeat-one;
  - (d) 10 minutes past the duration.
- The fade ends at that point. It starts fade-length earlier, or immediately if less time remains.
- Playback then pauses. Position is saved for long-track memory and resume, and playWhenReady is cleared so no auto-resume follows.
- While the timer is armed with finish-current-track, no next item is pre-opened and no crossfade starts.
- Expiry during count-in pauses without starting transport."

Add to §21.3: "Sleep-timer tests:
- finish-track with an ∞ loop pauses at the end of the loop pass;
- with repeat-one it pauses at the end of the repetition;
- no audio from the next item is heard before the pause."
**Decision needed:** No
**Sources:** plan text (§9, §19.3, §19.6, §4, §8.3, §8.7, §17, §21.2)

### A-076 — Vendored soxr runs its scalar engines on every ARM ABI
**Severity:** medium · **§:** §2, §8.1, §8.4, §8.6, §21.1, Appendix B · **Found by:** gap-native-toolchain-binary
**Problem.** The plan sets requirements for soxr but says nothing about SIMD or per-ABI build requirements. Appendix B covers only FFmpeg. The requirements it does set:
- libsoxr runs per lane (§2, §8.1; §8.4 "per-lane soxr guarantees rate alignment").
- Quality settings fast/balanced/audiophile map to QQ/MQ/VHQ (§8.6).
- §21.1 budgets "8-lane FLAC stems + stretch + EQ ≤35% of one big core on a mid-range SoC".

The vendored soxr 0.1.3 (last upstream release, 2018) behaves differently per ABI:
- **arm64-v8a: no SIMD engine at all.** FindSIMD32.cmake tries NEON only when `CMAKE_SYSTEM_PROCESSOR` matches `^arm`, and the sources gate NEON on `__arm__` (cr-core.c, dev32s.h, pffft.c). AArch64 matches neither, so arm64-v8a's soxr-config.h has `WITH_CR32S 0` and `WITH_CR64S 0`.
- **armeabi-v7a: SIMD compiled in but not selected.** CR32S is built, but `cpu_has_simd32()` detects NEON only through libavutil. With `AVUTIL_FOUND 0` it returns false, and `soxr_create` picks scalar `_soxr_rate32_cb` unless the `SOXR_USE_SIMD` environment variable is set.
- **x86/x86_64: full SIMD.** They get SSE (cr32s) and AVX (cr64s).
- **Audiophile (VHQ) is scalar double on all ARM.** It uses the double-precision engine, whose SIMD variant is AVX-only by design (FindSIMD64 skips ARM).
- **Not observable at runtime.** `lane_resampler.cpp` never logs `soxr_engine()`.

Narrowed by skeptics: the 8-lane budget scenario usually does not resample at all. Under the §8.6 match-source policy, stems at the stream rate run 1:1, and that case is unaffected. The cost appears only when a lane resamples:
- source rate ≠ engine rate, including the §8.6 gapless rate-mismatch bridge;
- a forced-rate override;
- DSD decoded by FFmpeg at fs/8 (≥352.8 kHz).

**Impact.**
- Whenever lanes resample, real phones run soxr's slow path once per lane, 8× in the stem scenario.
- Profiling on emulators or x86 ChromeOS runs the SIMD path and overstates ARM headroom.
- The §21.1 budget cannot be judged against what actually ships.

**Recommended amendment.** Add to §2, after the licensing constraints, and reference it from Appendix B:

"**Native SIMD (MUST).** Every native DSP dependency builds with its SIMD path active on each shipped ABI, verified in CI.
- libsoxr: either patch the vendored copy, or replace it with a resampler that has AArch64 NEON. The patch:
  - FindSIMD32 matches `^(arm|aarch64)`;
  - accept `__aarch64__`/`__ARM_NEON` wherever `__arm__` is tested;
  - `cpu_has_simd32()` returns true on aarch64 and on armeabi-v7a, since the NDK assumes NEON there.
- CI asserts `WITH_CR32S=1` in each ABI's soxr-config.h.
- The engine logs `soxr_engine()` per lane, and a debug assertion requires the SIMD engine for Fast/Balanced.
- Audiophile (VHQ) is scalar double-precision on ARM by design."

Amend §21.1: "The 8-lane budget is measured on ARM hardware at Balanced quality and includes a resampling case (for example 44.1 kHz stems on a 48 kHz stream). Audiophile is budgeted separately or excluded from the 8-lane scenario."
**Decision needed:** No
**Sources:**
- V:/Development/track-forge/engine/audio/src/main/cpp/third_party/soxr/.build/arm64-v8a/soxr-config.h
- V:/Development/track-forge/engine/audio/src/main/cpp/third_party/soxr/.build/armeabi-v7a/soxr-config.h
- V:/Development/track-forge/engine/audio/src/main/cpp/third_party/soxr/.src/soxr-0.1.3/cmake/Modules/FindSIMD32.cmake
- V:/Development/track-forge/engine/audio/src/main/cpp/third_party/soxr/.src/soxr-0.1.3/cmake/Modules/FindSIMD64.cmake
- V:/Development/track-forge/engine/audio/src/main/cpp/third_party/soxr/.src/soxr-0.1.3/src/soxr.c
- V:/Development/track-forge/engine/audio/src/main/cpp/third_party/soxr/.src/soxr-0.1.3/src/cr-core.c
- V:/Development/track-forge/engine/audio/src/main/cpp/third_party/soxr/build_android_lgpl.sh
- V:/Development/track-forge/engine/audio/src/main/cpp/engine/lane_resampler.cpp

### A-077 — No native size budget, strip rule or distribution form
**Severity:** medium · **§:** §0, §2, §3 M4, §21.1 · **Found by:** gap-native-toolchain-binary
**Problem.** The plan sets no APK/AAB size target, no per-ABI native budget, no rule that release native libraries are stripped, and no choice between an AAB and per-ABI APKs. §21.1 lists only runtime budgets, and the M4 "performance/battery polish pass" has no size gate.

Evidence from the current build:
- **APK size.** `app-release-unsigned.apk` (built 2026-10-10) is 66.3 MB. Its 24 `lib/` entries are all Stored (`useLegacyPackaging=false`) and total about 61.7 MB across four ABIs. arm64 alone is about 16.85 MB.
- **Debug info left in.** In `:app`'s `stripReleaseDebugSymbols` output these libraries still carry `.debug_info`/`.symtab` (stripped size from the engine module in brackets):
  - `libc++_shared.so`: 9.2 MB (1.25 MB);
  - `liboboe.so`: 3.2 MB (0.3 MB);
  - `libtrackforge_engine.so`: 1.96 MB (0.47 MB).
- **Likely cause.** Only `:engine:audio` pins `ndkVersion 28.2.13676358`, which is the only NDK installed. `:app` has no pin, so its strip step probably cannot find AGP's default NDK and copies the libraries through unchanged. `docs/diagnostics-remediation-2026-10-10.md` notes that native strip warnings remain.
- **Stripped baseline.** Stripped arm64 natives come to about 4.45 MB today, before TagLib 2 (not yet vendored) is added.
- **Symbol exports.** `libffmpeg.so` is linked with `--whole-archive` and no version script, so it exports 1,701 dynamic symbols, 741 of them internal `ff_`/`avpriv_`. The engine exports 610 symbols and is built without `-fvisibility=hidden`.

Narrowed by skeptics: AGP strips release native libraries by default. The unstripped libraries are therefore a build-configuration defect the repo already tracks, not something the plan caused. The plan-level gap is the missing size budget, distribution decision and CI guard. Severity was downgraded from high.

**Impact.**
- A universal or sideloaded APK carries roughly 13× the native payload one stripped ABI needs, and Stored entries keep the install footprint just as large.
- An AAB would still serve unstripped per-ABI libraries (about 16.8 MB for arm64).
- No milestone gate or test would catch growth from TagLib or the deferred FluidSynth module (§22.2).

**Recommended amendment.**

Add to §2: "**Native build & packaging (MUST):**
- (a) One NDK version is pinned in every module, `:app` included, and every prebuilt is built with it.
- (b) Release native libraries are stripped. CI fails if any packaged `.so` contains `.debug_info`.
- (c) libffmpeg is linked with a version script exporting only `av*`/`swr*`, without blanket `--whole-archive`. Engine code is built with `-fvisibility=hidden`, `-ffunction-sections` and `--gc-sections`."

Add to §21.1:
- "Per-ABI stripped native budget: ‹owner› MB."
- "Download-size target: ‹owner› MB."
- "Distribution form: ‹AAB with ABI splits | per-ABI APKs for sideloading›. A universal 4-ABI APK only if justified."
**Decision needed:** Yes — What per-ABI stripped native budget and download-size target apply, and does the app ship as an AAB with ABI splits, as per-ABI sideload APKs, or as a universal APK?
**Sources:**
- V:/Development/track-forge/app/build/outputs/apk/release/app-release-unsigned.apk
- V:/Development/track-forge/app/build/intermediates/stripped_native_libs/release/stripReleaseDebugSymbols/out/lib/arm64-v8a/
- V:/Development/track-forge/engine/audio/build/intermediates/stripped_native_libs/debug/stripDebugDebugSymbols/out/lib/arm64-v8a/
- V:/Development/track-forge/app/build.gradle.kts
- V:/Development/track-forge/engine/audio/build.gradle.kts
- V:/Development/track-forge/docs/diagnostics-remediation-2026-10-10.md
- V:/Development/track-forge/engine/audio/src/main/cpp/third_party/ffmpeg/build_android_lgpl.sh

### A-078 — The §8.1 master-volume stage has no owner, range or platform mapping
**Severity:** medium · **§:** §8.1, §2, §4, §18.4, §19.4, §19.8, §21.3 · **Found by:** gap-volume-architecture
**Problem.** The §8.1 bus contains "→ master volume → [ + metronome/count-in bus, DSP-bypassing ] → lookahead limiter". Nothing else defines the stage:
- §19.4 has no row for it. The "Processing chain" info row only gives the order.
- §4 has no field for it. `output_profiles.volumePreset` and `saved_mixes.masterDb` are different things.
- It has no range, default or persistence.
- §18.4 Now Playing and the §19.8 NP toggles have no volume control.

Narrowed by skeptics: "master" does appear elsewhere. The §10 mixer-sheet "master fader" is the stems-mixer master (`saved_mixes.masterDb`), not this bus stage.

The plan never mentions STREAM_MUSIC, hardware volume keys, the system volume panel, Assistant, Bluetooth AVRCP absolute volume, or Media3 `Player.setVolume`/`setDeviceVolume`. That leaves three plausible readings that cannot coexist:
- **(a) Engine digital gain with an in-app control.** Keys, the panel and AVRCP would drive a separate system gain that multiplies with it, and the plan has no UI for the engine one.
- **(b) A mirror of STREAM_MUSIC.** Applying it again in the engine would double-attenuate, because the platform already applies stream volume after the app.
- **(c) Media3 remote device volume.** Keys would drive engine gain, Bluetooth absolute volume would be decoupled from what is heard, and the system would show a remote-style slider for a local player.

**Impact.** The choice touches M1 work and the M2 per-device volume presets (§17):
- the Player adapter and session configuration (§2);
- output SNR (§8.6);
- limiter behaviour (§8.8);
- the M1 null test.

If developers build different readings, the result is a quiet-app bug (system volume at max while the engine still attenuates) or two volume controls fighting. Skeptics judged the rework claims overstated. The real cost is ambiguity, and it is cheapest to settle before the M1 adapter work.

**Recommended amendment.** Add under the §8.1 graph and rename the stage:

"**Volume ownership.**
- User loudness is owned by the platform stream (STREAM_MUSIC). Android maps it to AVRCP absolute volume on Bluetooth and to hardware volume where available.
- Hardware keys, the system panel, Assistant and AVRCP change only the platform stream.
- The bus stage formerly called 'master volume' is now **output gain**. It is unity by default and never shown as a user volume. It carries only app-internal gains: duck (§9), sleep-timer fade, and transport de-click ramps."

Add a §19.4 row: "Volume | info screen | System media volume; no in-app volume."

If the owner wants an in-app volume instead, specify:
- its range (at most 0 dB);
- where the control lives;
- its persistence and per-route behaviour;
- how it composes with the keys, which still drive the platform stream.

Add to §21.3: "Pressing a volume key changes STREAM_MUSIC and leaves the engine output gain unchanged."
**Decision needed:** Yes — Is user loudness owned only by the system media volume, with the engine stage reduced to an internal unity output gain, or does the product need its own in-app volume control?
**Sources:** plan text (§4, §8.1, §10, §18.4, §19.4, §19.8); https://developer.android.com/reference/androidx/media3/common/Player; https://developer.android.com/reference/androidx/media3/common/DeviceInfo

### A-079 — Per-device volume preset has no layer, unit, target device or timing
**Severity:** medium · **§:** §4 output_profiles, §8.6, §12, §17, §19.4, §19.12 · **Found by:** gap-volume-architecture
**Problem.** The preset is named in five places, and none gives a layer, unit, range, target or timing: §4 "volumePreset (nullable)", §12 "optional volume preset", §19.4 "volume", §17 "volume preset", §19.12 "volume preset off". A reviewer reports the build has already run into this ambiguity. The open points:
1. **Layer and unit.**
   - A STREAM_MUSIC index has a device-specific range (`getStreamMaxVolume` varies by device and OEM). An index restored from a `.wsbak` on another phone gives a different level.
   - Bluetooth absolute volume uses its own scale.
   - An engine-gain preset is a hidden attenuation that the system panel never shows.
2. **Precedence.** Android already keeps STREAM_MUSIC per output device. A stream-index preset overrides that memory, and the plan doesn't say which wins.
3. **Target device.** `setStreamVolume` acts on whichever device currently carries STREAM_MUSIC. With the default connect delay of 0 s, a preset applied on the Bluetooth-connected event, before A2DP is the active route, can be written to the speaker's or the previous device's index.
4. **Ordering.** On route change, §8.6 rebuilds the stream, applies the profile, then resumes. A platform volume write is asynchronous and can land after resume as an audible jump. No ramp is specified.
5. **Re-application.** §12 says profiles are "Auto-applied on route change". As written, that re-applies the preset on every reconnect, including inside the 15 s grace (§17), and overwrites a volume the user just set. No rule limits it.
6. **Platform refusal.**
   - Fixed-volume devices (`AudioManager.isVolumeFixed`) and Android Auto projection ignore the phone's stream volume.
   - Raising volume on headsets can be blocked or deferred by the system safe-volume warning.

**Impact.**
- Volume is written to the wrong device.
- Loudness jumps at connect.
- Presets undo adjustments the user has just made.
- Presets fail silently.
- An engine-gain preset conflicts with reading (b) in A-078.
- None of this can be tested as written.

**Recommended amendment.** Change §4 to `volumePresetPct (nullable, 0–100)` and add to §17:

"**Volume preset**
- What it is: the target platform media volume as a percentage of `getStreamMaxVolume` for that route. Null means leave volume as is.
- When it applies: once per connect session, after the device is confirmed as the active STREAM_MUSIC route and before un-pausing.
- It is never re-applied within reconnect grace, after the user has adjusted volume in this session, or after a system hearing-safety reduction.
- It is skipped when volume is fixed (`isVolumeFixed`) or under Android Auto projection.
- The profile editor offers 'capture current volume'."

Qualify §12's "Auto-applied on route change" with "(volume preset: once per connect session, §17)". If engine gain is chosen instead, specify its range (at most 0 dB) and how it is displayed.

Add to §21.3:
- the preset lands on the Bluetooth device's index, not the speaker's;
- it is not re-applied after a dropout within grace.
**Decision needed:** Yes — Does the volume preset set platform media volume (as a percentage of the route's maximum) or an engine gain, and does it apply on every connect or once per connect session?
**Sources:** plan text (§4, §8.6, §12, §17, §19.4, §19.12)

### A-080 — Folder art selection has no tie-breaks, exclusions or search scope
**Severity:** medium · **§:** §15 Album art precedence, §18.2 Artist page (loose songs), §21.3 · **Found by:** gap-art-and-ui-performance
**Problem.** §15's one rule for folder art is "embedded > `cover.*`/`folder.*` (jpg/png) > any `*.jpg`/`*.png` in the folder > user-assigned". It cannot be implemented deterministically:
- **(a) Tier 3 has no pick rule when several files match.** Real album folders also hold:
  - `back.jpg`, `cd.jpg`, `inlay.jpg`, booklet scans and artist photos;
  - `front.jpg`, the EAC/foobar convention for the cover, which tier 2 does not cover;
  - Windows Media Player's thumbnail-size `AlbumArtSmall.jpg`/`AlbumArt_{GUID}_Small.jpg`;
  - macOS AppleDouble `._*.jpg` files on FAT/exFAT cards, which match the glob but are not images.
- **(b) Tier 2 has no tie-break** between `cover.jpg`, `cover.png`, `folder.jpg` and `Folder.JPG`. Whether `.jpeg`, uppercase extensions or `.webp` count is undefined.
- **(c) "In the folder" is undefined** for multi-disc layouts (`Album/CD1`, `Album/Disc 2`, with the cover in the parent) and for `Artwork`/`Scans` subfolders.
- **(d) Artist photos leak into album art.** In the ratified loose-songs-in-artist-folder layout (§18.2), an artist photo becomes every loose song's album art.
- **(e) Resolution is ignored.** Tiers based on name alone can't prefer a larger image.

§21.3 has no art corpus.

The build has already diverged:
- `ArtResolver.kt` 68-77 picks the lowest lowercase filename in both tiers, accepting jpg/jpeg/png case-insensitively.
- `FolderScanner.kt` 215-218 groups images by exact parent folder and does not filter dotfiles.
- As a result `back.jpg` and `AlbumArtSmall.jpg` beat `front.jpg`, and `._front.jpg` sorts first, giving undecodable art.

Scope: only songs without embedded art reach tiers 2 and 3. Reviewers judged the breadth of impact overstated.

**Impact.**
- Visibly wrong art (back covers, disc scans, thumbnails, broken resource forks) in libraries that rely on folder art.
- No testable oracle.
- Divergence that is already shipping in the build.

**Recommended amendment.** Replace the §15 art line with:

"**Album art precedence (ratified order, exact selection):** embedded > named folder image > other folder image > user-assigned.
- **Candidates:** files with extension jpg/jpeg/png, matched case-insensitively (webp per owner). Exclude dotfiles, including AppleDouble `._*`, and stems matching `back|cd|disc|inlay|tray|booklet|matrix|AlbumArtSmall|AlbumArt_*_Small`.
- **Named tier:** the stem is in the ordered list (cover, folder, front, albumart, album). Ties break by list order, then extension order (jpg, jpeg, png), then name.
- **Other tier:** largest pixel area, reading the image header only. Ties break by name.
- **Scope:** search the song's folder first. Search its parent only when the song folder matches a disc pattern (`CD\s?\d+`, `Disc\s?\d+`) or holds no candidates.
- Never use images from a library root folder."

Add to §21.3: "Art-selection corpus covering:
- `front.jpg` vs `back.jpg`;
- an `AlbumArtSmall` thumbnail;
- `._front.jpg`;
- `cover.png` vs `folder.jpg`;
- a multi-disc parent cover;
- loose songs in an artist folder;
- a large unnamed scan vs a tiny named file."

The parent-folder fallback above interacts with (d), so it depends on the owner's answer below.
**Decision needed:** Yes — Should images in an artist folder count as album art for loose songs (and as a fallback for albums under it), should a minimum size (e.g. 300 px) let a larger unnamed image beat a tiny named one, and is webp a candidate?
**Sources:** plan text (§15, §18.2, §21.3); V:/Development/track-forge/core/common/src/main/kotlin/dev/trackforge/player/core/common/ArtResolver.kt; V:/Development/track-forge/core/data/src/main/kotlin/dev/trackforge/player/core/data/scan/FolderScanner.kt

### A-081 — Art cache has no key, dedupe, invalidation, location, cap or "Clear" semantics
**Severity:** medium · **§:** §4 songs.artSource, §5 Scan pipeline, §11 Waveform (contrast), §15, §19.15 · **Found by:** gap-art-and-ui-performance
**Problem.** The art cache appears in the plan only as the §5 stage "art thumbnail extraction" and the §19.15 "Clear art cache" action. Nothing else is specified:
1. **Key.** `artSource` is a locator. A replaced `cover.jpg` or a re-embedded picture keeps the same docUri, so a change goes undetected.
2. **Dedupe.** An album whose 12 tracks embed the same picture gets 12 entries unless entries are keyed by content.
3. **Invalidation.** Quick scan diffs only audio files by (relPath, size, mtime). Adding, replacing or deleting `cover.jpg`/`folder.jpg` does not re-resolve `artSource` until a full rescan. No rule covers tag-editor art writes or watcher events on image files.
4. **Location.** `cacheDir` is purged by the OS under storage pressure. `filesDir` is never purged but is included in Auto Backup unless excluded.
5. **Cap/eviction.** The waveform cache has a 500 MB LRU. The art cache has none.
6. **Clear.** The plan does not say whether art regenerates lazily or stays blank until the next full scan, or whether memory caches and the notification bitmap are also cleared.
7. **Cost.** Decoding and re-encoding every song's embedded picture at scan time repeats the work per track. Nothing says the stage is deduped, deferred, or done on demand.

Skeptics narrowed the claim: §0 ("choose the least surprising behavior and record the choice in build notes") formally covers this silence. The §19.15 action and the 50k-song target still need one shared contract.
**Impact.** Stale, missing or broken art after ordinary folder edits. Unbounded storage at 50k songs. A slow first scan spent re-decoding identical album art. Implementers are already inventing the policy: the build has no thumbnail cache at all (scan stores only the `artSource` string), and the gap map proposes docUri+mtime keys, which cannot dedupe.
**Recommended amendment.** In §5, replace "→ art thumbnail extraction →" with "→ art resolution (`artSource`, `artKey`) → post-commit art thumbnail job (§15) →". In §4 `songs`, add `artKey` plus the art source's size and mtime. Add to §15:
> **Art cache (derived, regenerable).** Entries are keyed by a content hash of the source image bytes plus the size tier, with one entry per unique image. `songs.artKey` holds the hash. Thumbnails are generated in a separate, resumable, low-priority job after the scan commits. The job hashes picture bytes already read during tag extraction and decodes only unseen hashes. A cache miss generates on demand, visible items first. Quick scan also diffs image files per folder (name, size, mtime) and re-resolves art for songs in any folder whose image set changed. Watcher events on image files mark the folder dirty. Tag-editor art writes re-resolve the affected song or folder. The cache lives in `noBackupFilesDir/art` (or in `cacheDir` with mandatory lazy regeneration), is excluded from Auto Backup, and is LRU-capped at [fixed 300 MB | §19 "Art cache limit"]. "Clear art cache" empties the disk and memory caches and keeps `artSource`/`artKey`; art then regenerates lazily.

Add a §21.3 test: replace `cover.jpg`, run a quick scan, and the new art shows. A §19 slider needs ratification because §0 says "Do not invent settings not listed in §19".
**Decision needed:** Yes — Should the art cache use a fixed cap (for example 300 MB), or get a new §19 "Art cache limit" slider?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md; V:/Development/track-forge/core/common/src/main/kotlin/dev/trackforge/player/core/common/ArtResolver.kt; V:/Development/track-forge/docs/audits/2026-11-14-implementation-gap-map.md

### A-082 — Fetched art is not normalized before embedding, and cover.jpg mode has no overwrite, collision or shadowing rules
**Severity:** medium · **§:** §15 Album art precedence / Art write mode, §15 Tag editor, §19.10 Art write mode · **Found by:** gap-art-and-ui-performance
**Problem.**
- **(a) No size or format rule.** Nothing caps the dimensions, bytes or format of the candidate that gets embedded. Cover Art Archive serves originals as uploaded, often thousands of pixels and several MB. It also offers 250/500/1200 px thumbnails, which the plan does not select. A FLAC metadata block length is a 24-bit field, so a PICTURE block must be under 16 MiB. A skeptic disputes that the plan as written would produce *invalid* FLAC, but the ceiling itself is real. Originals that are not JPEG or PNG need transcoding.
- **(b) Only one track changes.** The editor is single-song and embed is the default, so only the edited track gets the new art. The album's other tracks keep the old picture, and the album tile depends on which track is chosen.
- **(c) cover.jpg mode has no rules.**
  - An existing `cover.jpg` is overwritten with no backup. `tag_backups` holds the original tag block, not sidecar images.
  - SAF `createDocument` on an existing name makes providers such as ExternalStorageProvider pick a unique name like "cover (1).jpg". That name falls into precedence tier 3.
  - When `cover.png` or `folder.jpg` already exists, the tie inside tier 2 is undefined.
  - Embedded art outranks `cover.*`, so any track with embedded art keeps showing its old art and the write appears to do nothing.
  - A PNG candidate can be saved under a `.jpg` name.
  - Read-only trees have no art fallback, while lyrics have a DB fallback.

Skeptics narrowed the claim: this is a user-initiated, single-song M2 feature, and the §0 catch-all applies.
**Impact.** Multi-MB pictures copied into audio files. A picture of 16 MiB or more cannot be written to FLAC. A user's existing cover file is destroyed. Duplicate "cover (1).jpg" files appear. The cover.jpg write mode silently has no effect. The build is already inventing values: the gap map proposes "longest side around 1200 px, quality 90" with no plan basis.
**Recommended amendment.** After "Art write mode: embed (default) or write `cover.jpg`." in §15, add:
> Fetched art is normalized before any write. Prefer the CAA 1200 px thumbnail; otherwise downscale the longest side to ≤1200 px, encode JPEG at q≈90, and reject the result if it is still over 2 MB. Embedding replaces front-cover pictures only. In `cover.jpg` mode, if `cover.jpg` exists, confirm with the user, keep a recoverable copy, and open the file for overwrite (mode "wt"). Never `createDocument` over an existing name. If other tier-2 files (`cover.png`, `folder.*`) exist, ask which one to replace. If tracks in the folder carry embedded art that would shadow the new file, warn and offer to apply the art to all of them or to remove theirs. Always write JPEG bytes to `cover.jpg`. On read-only storage, fall back to DB-stored art, as lyrics do.

The owner may choose 1500 px instead of 1200 px.
**Decision needed:** Yes — Does "embed" apply to the edited track only, or to every track in its album folder?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md; https://xiph.org/flac/format.html; https://musicbrainz.org/doc/Cover_Art_Archive/API; V:/Development/track-forge/docs/audits/2026-11-14-implementation-gap-map.md

### A-083 — No data-loading contract for 50k-row browse lists
**Severity:** medium · **§:** §7 query-time flag filtering, §16, §18.1 Sort options, §18.2, §19.8 Per-tab density / Fast scroll / Format badges, §21.1 · **Found by:** gap-art-and-ui-performance
**Problem.** The plan targets 50k songs and lists 7 song sorts, 5 album sorts and 3 artist sorts, plus fast scroll and format badges. It never says how lists load. Unspecified:
- paging or windowed queries versus loading whole tables;
- a narrow row projection for list rows versus the full ~45-column `songs` entity;
- alphabetical sort-key semantics (collation, case and diacritic folding, numeric-aware order, leading-article handling), which would also drive the fast-scroll index;
- effective (recursion-resolved) PRIVATE/EXCL_* flags stored on folders, so browse visibility filtering is an indexed join instead of a recursive check per row.

§7 already requires query-time filtering with "flag changes must not require reindex". Storing effective flags on folders, outside the FTS index, is compatible with that rule.

Skeptics narrowed the claim. §4 delegates indices ("add timestamps/indices as needed"), and stable lazy-list keys with contentType are ordinary Compose practice. The real gaps are paging/projection, sort-key semantics and effective-flag materialization. §18.1 itself says per-view sort, fast-scroll and badges "remain planned where not implemented".
**Impact.** Every list emission sorts and maps the whole library in memory. At 50k songs on mid-range devices that means GC churn, slow first frames and janky fast scroll. The build already shows this: `SongDao.observeAll()` / `LibraryRepository.observeAllSongs()` return `Flow<List<Song>>` of full entities for the whole library, and no Paging is used anywhere.
**Recommended amendment.** Add §18.9 "List data loading":
> Browse lists MUST load through Paging 3 (Room `PagingSource`) or keyed windowed queries, with narrow row projections (id, title, artist, album, duration, artKey, codec/bit-depth for badges). They never load whole-table entity lists. Each §18.1 sort option has a backing index. Alphabetical sorts use a stored sort-key column computed at scan time (collation, case and diacritic folding, numeric-aware order). The fast-scroll index is a GROUP BY on the sort key's first character. Folders store effective (recursion-resolved) flags, recomputed on flag change, and browse visibility is an indexed join on them. Lazy lists and grids use songId/albumId keys and contentType.

Leading-article ("The") handling is an owner preference. Until the owner states it, record the chosen behaviour in build notes per §0. Add an acceptance check that fling-scrolls Songs and Albums against a 50k-song fixture.
**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md; V:/Development/track-forge/core/database/src/main/kotlin/dev/trackforge/player/core/database/dao/SongDao.kt; V:/Development/track-forge/core/data/src/main/kotlin/dev/trackforge/player/core/data/DefaultLibraryRepository.kt

### A-084 — Engine telemetry has producers but no rule for delivering it to the UI
**Severity:** medium · **§:** §8.1 FFT tap / per-stem RMS meters, §8.5 source-time position, §10 Mixer sheet live meters, §11 Metronome visual flash, §12 Spectrum overlay, §15 Synced line highlighting, §18.4 Seekbar / waveform, §21.2 Battery · **Found by:** gap-art-and-ui-performance
**Problem.** The plan defines many high-rate producers: "FFT tap … (2048-point, ~45 Hz update … via lock-free ring)", up to N per-stem RMS meters, source-time position, lyrics line highlighting, metronome flash, the waveform playhead, the loop overlay and the tech readout. It never says how they reach the UI. Unspecified:
- the delivery rate for each consumer;
- conflation;
- lifecycle gating: no FFT or meter computation and no JNI polling when no visible consumer exists, the screen is off, or the app is in the background;
- keeping per-frame values out of screen-level Compose state: read them in the draw phase or a Canvas, and draw the playhead by interpolating source-time × tempo on the frame clock.

The only consumer-side rules in the plan are §13's visualizer FPS cap and thermal/battery fallback. §21.2 covers only wakelocks while paused. This finding is separate from the reported native maintenance thread and presentation-clock skew findings; it concerns the consumer side only.
**Impact.** Recomposition storms in Now Playing, the mixer sheet with 8 live meters, the lyrics overlay and the practice waveform, causing jank. Battery drain during screen-off playback. The build already shows this:
- `NativeAudioEngine` polls JNI every 100 ms for as long as playback runs, whether or not any UI is visible.
- `positionMs` sits inside the screen-wide `NowPlayingUiState`, so every tick emits a new screen-wide state object.
- Queue position is written to Room every 2 s during playback.

**Recommended amendment.** Add §8.9 "Telemetry delivery":
> The engine publishes telemetry to lock-free snapshot buffers. The Kotlin side reads them with a single frame-synchronized reader (`withFrameNanos`), and only while a consumer is at least STARTED. Position state for text, the media session and persistence updates at ≤4 Hz. The seekbar/waveform playhead interpolates every frame from source-time × tempo. Meters are conflated to ≤30 Hz, with peak-hold decay computed at draw time, and run only while the mixer sheet is open. FFT is computed only while the spectrum overlay or visualizer is active. The lyrics line index is derived state that changes only at line boundaries. Per-frame values are read in the draw phase and never held in screen-level UI state. With the screen off, no UI telemetry is read. Playback position is persisted on pause, track change and seek, plus every 10–15 s.

Add to §21.2: "Screen-off playback causes no telemetry-driven main-thread work."
**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md; V:/Development/track-forge/core/data/src/main/kotlin/dev/trackforge/player/core/data/playback/NativeAudioEngine.kt; V:/Development/track-forge/feature/nowplaying/src/main/kotlin/dev/trackforge/player/feature/nowplaying/NowPlayingViewModel.kt; V:/Development/track-forge/core/data/src/main/kotlin/dev/trackforge/player/core/data/playback/PlaybackController.kt

### A-085 — §21.1 has no frame-pacing, memory, image-decode or UI-power budgets
**Severity:** medium · **§:** §21.1 Performance budgets, §21.2 Battery · **Found by:** gap-art-and-ui-performance
**Problem.** §21.1 budgets only cold start, scan rate, search latency at 50k songs, audio callback CPU, 8-lane stem CPU, the 24 h underrun soak and visualizer FPS. §21.2 covers only paused wakelocks, coalesced watchers and WorkManager constraints. Whole categories are missing:
- frame pacing for flinging 50k-row lists and the art grid, the Now Playing open transition, practice waveform zoom, and the mixer sheet with live meters;
- a memory/PSS ceiling, an image memory-cache ceiling, and behaviour on `onTrimMemory`;
- latency for decoding thumbnails and hero art off the main thread;
- UI-side power with Now Playing visible or during screen-off playback.

This does not repeat the reported "listed NFRs are unmeasurable" finding: these NFRs do not exist at all. A skeptic upheld the finding.
**Impact.** The art pipeline (A-081), list loading (A-083) and telemetry delivery (A-084) have no target to be checked against. Jank, memory spikes and UI battery drain at 50k songs violate no requirement.
**Recommended amendment.** Append to §21.1:
> Songs/Albums fling at 50k songs with a cold art cache: <1% janky frames. A grid tile shows its placeholder for ≤300 ms after scrolling settles. Opening or closing Now Playing drops ≤1 frame. The mixer sheet with 8 live meters holds the display refresh rate. App PSS stays ≤[owner ceiling, e.g. 250 MB] in Now Playing with practice and mixer open. The image memory cache is ≤1/8 of max heap and is trimmed on `onTrimMemory`. Tier-S thumbnail decode takes ≤10 ms, off the main thread. No main-thread disk or SAF I/O (enforced with StrictMode in debug builds).

Append to §21.2: "Screen-off playback does no UI-driven work."
**Decision needed:** Yes — What app PSS ceiling (for example 250 MB) applies in Now Playing with practice and mixer open?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md

### A-086 — Dattorro reverb has no reference-rate scaling rule
**Severity:** medium · **§:** §2, §8.3, §8.6, §12 · **Found by:** gap-rate-dependent-dsp-state
**Problem.** Dattorro publishes the plate as sample counts at 29,761 Hz:
- tank allpasses 672/908, delays 4453/4217, allpasses 1800/2656, delays 3720/3163 (one tank half is ≈10.6–10.9k samples, ≈358 ms);
- the modulation excursion is given in samples;
- bandwidth and damping are given as one-pole coefficients.

§12 says only "Reverb: Dattorro plate topology." Skeptics narrowed the claim: the user-facing params already have physical units ("decay 0.1–10 s, pre-delay 0–200 ms, … wet low-cut 20–1000 Hz"). The gap is the internal constants: no reference rate, no scaling rule, and no units for damping, diffusion or modulation. §21.3 has no cross-rate reverb test.

Under §8.6 "match source", the stream opens at the source rate (44.1–192 kHz) wherever the device supports it.
- **Delay lengths.** Used as raw counts, a tank half shrinks to ≈241 ms at 44.1 kHz and ≈55 ms at 192 kHz. The Faust standard-library port does exactly this and also drops the modulation, so the trap is already in widely copied code.
- **Damping.** Unscaled one-pole coefficients move the damping cutoff roughly in proportion to the rate: a rolloff near 3 kHz at 29.761 kHz lands near 19 kHz at 192 kHz.
- **Buffers.** Buffer sizes depend on the rate. At 192 kHz, 200 ms of pre-delay is 38,400 frames per channel, and the scaled tank is ≈139k samples. §8.3 says the callback "never allocates".

**Impact.** The same preset sounds like a different room from track to track within one queue, depending on each file's sample rate. Hi-res tracks get a small, bright, metallic reverb. Buffers sized for 44.1/48 kHz either overflow or allocate in the callback when a 96/192 kHz track starts. User presets bake in the first build's rate behaviour, so a later fix changes their saved sound. Exposure is limited because reverb is "Default off" (§12).
**Recommended amendment.** Append to §12:
> The reverb is defined at reference rate 29,761 Hz and in physical units. At engine rate fs:
> - every delay and allpass length = round(L × fs / 29761);
> - modulation excursion and rate are fixed values in ms and Hz, listed in this paragraph, read with fractional-delay interpolation;
> - bandwidth and damping are cutoff frequencies in Hz, converted to coefficients as exp(−2π·fc/fs);
> - decay uses the RT60 mapping defined in the reverb parameter table (A-087).
>
> All reverb buffers (200 ms pre-delay, diffusers, tank) are allocated at engine init for the engine's maximum rate, or rebuilt off the audio thread at stream open.

Add a §21.3 test: render each built-in preset's impulse response at 44.1, 48, 96 and 192 kHz. T30-derived RT60 must agree within ±5%, and band-limited (1–8 kHz) energy-decay curves within ±1 dB, across rates.
**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md; https://raw.githubusercontent.com/grame-cncm/faustlibraries/master/reverbs.lib; https://ccrma.stanford.edu/~dattorro/EffectDesignPart1.pdf

### A-087 — Reverb damping, diffusion and wet/dry have no units, decay mapping and preset values are undefined, and 0.1 s decay is unreachable on a fixed tank
**Severity:** medium · **§:** §0, §4, §8.8, §12, §19.5 · **Found by:** gap-rate-dependent-dsp-state
**Problem.** §12 lists "params decay 0.1–10 s, pre-delay 0–200 ms, damping, diffusion, wet/dry, wet low-cut 20–1000 Hz". §4 `reverb_presets` stores a free-form "payload JSON".
- **(a) No units.** Damping, diffusion and wet/dry have no unit, range or default. The reference topology (as in the Faust port) exposes bandwidth, two input-diffusion coefficients, two decay-diffusion coefficients, decay and damping. How one "diffusion" control maps onto them is unspecified.
- **(b) Decay is not a time.** Dattorro's decay is a feedback gain applied twice per tank half, not seconds. The plan gives no mapping. For a target RT60 it would be g = 10^(−1.5·T_half/RT60), with T_half ≈ 0.36 s.
- **(c) 0.1 s is unreachable.** At 0.1 s, g ≈ 4×10⁻⁶, so recirculation is effectively off. But each half's first delay (4453/4217 samples, ≈150/142 ms) is heard before any decay multiplication. The response length is therefore set by tank geometry, not by the setting. With no size parameter, Room and Studio can differ from Plate and Cathedral only in decay and damping.
- **(d) No wet/dry law.** A single linear crossfade drops dry 6 dB at 50% and removes it at 100%. Without wet-level normalization, a long decay adds level against the default-on −0.5 dBFS limiter (§8.8).
- **(e) No preset values.** The five named presets (default "Room" per §19.5) have no parameter values.

Skeptics confirmed the technical core (decay as a gain, fixed-tank geometry). They narrowed the rest: §0's "least surprising behavior" rule covers missing values, and some supporting claims were overstated.
**Impact.** Each implementer invents the mappings, so presets cannot be tested. Built-in presets are bound to output profiles and stored in backups, so any later retuning changes users' sound. Room and Studio risk sounding like a short plate. Enabling reverb can cause a loudness jump and push the limiter into sustained gain reduction. §0 ("Do not invent settings not listed in §19") bars adding the missing size control without amending §19.5.
**Recommended amendment.** Replace the §12 param list with a reverb parameter table, mirrored in §19.5:
- **Decay:** RT60 at 1 kHz in seconds; g = 10^(−1.5·T_half(size)/RT60).
- **Size (decision):** either a size control (e.g. 0.3–1.5) that scales all diffuser and tank lengths, with buffers preallocated for maximum size at maximum rate; or raise the decay minimum to what the fixed tank can produce (measure it; likely ≈0.4–0.5 s).
- **Damping:** HF cutoff in Hz (e.g. 1–20 kHz).
- **Diffusion:** 0–100%, driving input diffusion 1/2; decay-diffusion values fixed and listed.
- **Wet and dry:** independent levels in dB (dry default 0 dB), or a mix % with a stated law.
- **Normalization:** wet path normalized so pink-noise wet RMS ≤ dry RMS at every preset.
- **Presets:** a value table for Room, Studio, Hall, Plate and Cathedral.

Update the §19.5 row: "Reverb preset + params | editor | Room; decay/[size]/pre-delay/damping/diffusion/wet/dry/wet low-cut". Add a §21.3 test: built-in preset impulse responses match the table.
**Decision needed:** Yes — Add a reverb "Size" control to §19.5, or raise the decay minimum to what the fixed Dattorro tank can produce (likely ≈0.4–0.5 s)?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md; https://raw.githubusercontent.com/grame-cncm/faustlibraries/master/reverbs.lib; https://ccrma.stanford.edu/~dattorro/EffectDesignPart1.pdf

### A-088 — Seek-type jumps have no declick and no rule for stretch, limiter and reverb state
**Severity:** medium · **§:** §8.4, §8.5, §8.7, §8.8, §9, §11, §15, §18.4 · **Found by:** gap-rate-dependent-dsp-state
**Problem.** Click-free handling is specified only for loop wrap (§8.7, "5 ms internal crossfade") and the variant swap (§8.4, 30 ms). §8.3's "10–30 ms coefficient smoothing (no zipper noise)" covers parameter changes, not transport jumps. §8.4 says only "All lanes seek/start/loop on identical frame positions".

These events splice the lane signal with no fade:
- seekbar scrub and fine-scrub, waveform tap, marker tap, tap-line-to-seek;
- jump-back (default 5 s, remappable to headset buttons);
- Previous-restart and repeat-one restart;
- long-track resume;
- silence-skip jumps.

The state carried across a jump is also undefined:
- **Reverb.** The tank, with up to 10 s of tail from the old position, may keep ringing or be flushed.
- **Stretch.** signalsmith-stretch holds about one block (≈0.12 s at the default preset) of old-position audio, which plays after the jump unless the stretcher is `reset()` or primed with `seek()`. The library provides both. The reported latency finding covers timing, not this choice.
- **Limiter.** It holds ≈5 ms of old audio and its current gain reduction.

Concrete defect: pause, drag a loop handle or scrub, then press play. A blip of stale pre-pause audio plays before the new position.

Skeptics narrowed the claim: §0's catch-all applies and the severity was overstated. The gap itself was confirmed.
**Impact.** Each jump can click, and practice users press jump-back dozens of times per session. Pause-scrub-play produces stale-audio blips. Whether reverb smears across the jump or its tail hard-cuts depends on each implementer's guess. No §21.3 test would catch any of it.
**Recommended amendment.** Add a "Discontinuity policy" table to §8:
- **Rows:** seek, jump-back, marker jump, previous/restart, repeat-one, silence-skip, skip, pause/resume, stop, loop wrap, variant swap, rate reopen.
- **Columns:** lane fade, stretch, limiter, reverb, EQ.

Seek row:
- lanes fade out 3 ms and back in 3 ms around the jump;
- stretch is `reset()`, then `seek()`-primed with ≥1 block + 1 interval of pre-roll from the new position;
- limiter lookahead and gain state are cleared;
- EQ state is kept;
- reverb: keeps ringing, or is flushed with a 30 ms fade (owner decision).

A seek issued while paused clears stretch and limiter state immediately. Add a §21.3 test: offline-render seeks at 1.00× and 0.5× with reverb on, and assert no first-difference spike and no pre-seek audio after the jump point plus the fade.
**Decision needed:** Yes — On a seek, should the reverb tail keep ringing, or be flushed with a 30 ms fade?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md; https://github.com/Signalsmith-Audio/signalsmith-stretch; https://raw.githubusercontent.com/Signalsmith-Audio/signalsmith-stretch/main/signalsmith-stretch.h

### A-089 — Loop wrap: bus-state carry-over, minimum loop length, endpoint precision
**Severity:** medium · **§:** §8.7, §8.5, §11, §4, §21.3 · **Found by:** gap-rate-dependent-dsp-state
**Problem.** §8.7 says only "wrap is sample-accurate with a 5 ms internal crossfade (click-free); optional finite play count". §8.4 says lanes "seek/start/loop on identical frame positions". Neither section says what bus DSP state does at a wrap. (The decode-ring side is covered by a separate finding.) The specific gaps:
- (a) Nothing says a wrap must avoid the seek path. If the wrap uses seek, and seek resets stretch and limiter, every loop pass at a tempo other than 1.00× re-primes the stretcher.
- (b) The 5 ms crossfade runs before the STFT stretch stage, which uses a 0.12 s block at the default preset. At tempos other than 1.00× the splice is spread over about one block of output, so a little of the loop start can be heard before the wrap point.
- (c) There is no minimum loop length and no A < B check. The ±10 ms nudge (§14 Loops row) and waveform dragging can produce loops shorter than the 2×5 ms crossfade or one stretch block, and loops with A ≥ B.
- (d) Endpoints are stored as integer ms (§4 `aMs`/`bMs`). One ms is 44–192 frames, so "sample-accurate" cannot hold. Stems at different source rates also have no shared rounding rule for keeping the ≤1-frame sync.
- (e) The plan does not say whether reverb tails carry across the wrap.

**Impact.** If the wrap goes through the seek path, it stutters for about the stretch latency on every pass at practice tempos. A zero-length or inverted loop can spin the engine. If each lane rounds its own endpoints, stem lanes can drift apart by up to one frame per endpoint, which erodes the ≤1-frame stem-sync guarantee.

**Recommended amendment.** Append to §8.7:

> "Loop wrap never goes through the seek path and never resets bus DSP. Stretch, EQ, reverb and limiter keep running, and reverb tails carry across wraps. All lanes crossfade at the same engine frame. The minimum loop length is 100 ms, enforced in the UI, in the nudge controls and in the engine, and A < B always holds. Endpoints are converted from ms to engine frames once per loop, rounding half to even, and every lane uses the same converted values."

Also say where the crossfade sits relative to the stretch stage, either by accepting the roughly one-block splice spread at tempos other than 1.00× or by moving the splice. If true sample accuracy is required, store endpoints in µs or in source frames instead of integer ms. Extend the §21.3 stretch position-honesty test so a 0.5× loop wrap shows no level dip, no stutter and no discontinuity at the wrap.

**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md (§8.4 line 236, §8.7 line 248, §4 line 76, §14 line 302, §21.3 line 667); https://raw.githubusercontent.com/Signalsmith-Audio/signalsmith-stretch/main/signalsmith-stretch.h

### A-090 — AutoEq import spec covers only PK lines; shelf mapping and parser edge cases undefined
**Severity:** medium · **§:** §12, §19.5, §21.3 · **Found by:** gap-rate-dependent-dsp-state
**Problem.** §12 already lists low-shelf and high-shelf band types ("peak / low-shelf / high-shelf / LP / HP / notch"), so the DSP supports shelves. The gap is in the import spec, which quotes only "Preamp: x dB" + "Filter N: ON PK Fc … Gain … Q …".

Current AutoEq output includes shelf filters. The oratory1990 Sennheiser HD 650 ParametricEQ.txt has `Preamp: -6.1 dB`, `Filter 1: ON LSC Fc 105 Hz Gain 6.4 dB Q 0.70`, `Filter 6: ON HSC Fc 10000 Hz Gain -2.1 dB Q 0.70` and eight PK filters.

The plan leaves all of the following undefined:
- the mapping from LSC/HSC to TrackForge's shelf bands, including how shelf Q and Fc are defined (RBJ-cookbook Q or slope);
- OFF lines;
- other Equalizer APO types (LP/HP/LPQ/HPQ, NO, BP, AP, fixed-slope LS/HS, BW Oct in place of Q);
- `Filter:` with no index;
- files with more than 16 ON filters;
- values outside §12's ranges (±18 dB, Q 0.1–10);
- positive preamps (§12 and §19.5 give the EQ preamp no range at all);
- CRLF line endings and a BOM.

**Impact.** A parser written to the literal quoted pattern either rejects any profile that contains shelves or silently drops them. If it drops them, it keeps a preamp computed for the full set. For the HD 650 the result loses the +6.4 dB bass shelf and the −2.1 dB treble shelf but still applies −6.1 dB of headroom it no longer needs. Because the import appears to succeed, the user cannot tell.

**Recommended amendment.** Replace the AutoEq clause in §12 with:

> "AutoEq/Equalizer APO import maps PK → peak, LSC → low-shelf and HSC → high-shelf (RBJ-cookbook shelf with Q; Fc as given). LP/HP/LPQ/HPQ/NO map to LP/HP/notch where the parameters map. OFF lines are ignored. `Filter:` is accepted with or without an index; CRLF and a BOM are accepted. If any ON line has an unsupported type or an out-of-range value, or there are more than 16 ON filters, the import is rejected with a list of the offending lines. A file is never partially applied, because the preamp depends on the full filter set. EQ preamp range: −24 to +6 dB; a positive preamp shows a warning."

The preamp range above is a proposed value. Add a §21.3 fixture: the HD 650 AutoEq file, whose imported magnitude response must match an independent RBJ-cookbook evaluation within ±0.2 dB from 20 Hz to 16 kHz at 48 kHz.

**Decision needed:** No
**Sources:** https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results/oratory1990/over-ear/Sennheiser%20HD%20650/Sennheiser%20HD%20650%20ParametricEQ.txt; V:/Development/track-forge/trackforge-design-plan.md (§12 line 320, §19.5 line 499/501)

### A-091 — Multi-value tags (artist, album artist, genre, composer) have no read/store/index/write rule
**Severity:** medium · **§:** §4 songs, §5 Scan pipeline, §7 Ranking tiers 4/6/7, §14 Dashboards, §15 Tag editor, §22.1 Smart playlists · **Found by:** gap-tag-value-semantics
**Problem.** Every supported tag format can hold several values in one field:
- ID3v2.4 text frames hold NUL-separated lists.
- ID3v2.3 uses '/' as the separator for TPE1/TCOM/TEXT/TOLY/TOPE, which collides with names such as 'AC/DC'.
- Vorbis comments repeat ARTIST and GENRE fields.
- APEv2 items hold NUL-separated values.
- MP4 freeform atoms can carry several data atoms.
- ID3 genres can be numeric references ('(17)', '17', '(17)Rock').

§4 stores one scalar per field, and §5 says only "tag extraction (TagLib…)". The plan never says whether the scanner keeps the first value, joins the values (and with what separator) or stores a list, or whether delimiter-joined single strings are split. TagLib's basic Tag accessors join or truncate values, while PropertyMap returns StringLists, so whichever API the builder happens to call silently decides the behaviour.

**Impact.** FTS token matching on genre, composer and comment (tier 7) still finds a value inside a joined string, so that path is not broken. The real damage is elsewhere:
- Search: with a joined 'Artist A / Artist B', the query 'Artist B' fails tier 4 (exact/prefix), drops to tier 6 and ranks below tier-5 album hits.
- Stats: §14 'distinct artists' and 'top artists' count the joined string as one artist and give the real artists no credit.
- Smart playlists (DEFERRED): `is` rules such as 'genre is Rock' miss multi-valued genres.
- Naive splitting on '/' breaks AC/DC.
- Editing: the editor has one text box per field, so a save collapses repeated Vorbis ARTIST fields or an ID3v2.4 list into one joined value. In practice that loss is permanent, and the M2 'round-trips' criterion does not catch it.

The §0 'least surprising behaviour' clause does not settle this. Players disagree (first value versus joined), and because the editor writes back, a wrong guess destroys data.

**Recommended amendment.** Add to §5:

> "Tag values are read as lists (TagLib PropertyMap). artist, albumArtist, genre and composer are stored as ordered lists (child table `song_tag_values(songId, field, ordinal, value)` or a JSON array) plus a display string joined with '; '. ID3v2.3/2.4 text is split only on NUL; '/' is never a separator except in numeric TRCK/TPOS. Delimiter-joined single strings ('A feat. B', 'A; B') are not split. Numeric genre references map through the ID3v1/Winamp genre table. FTS and tiers 4/6/7 match each value separately. Stats give each listed artist full credit for a play. The tag editor edits lists (chip input) and writes them back natively (ID3v2.4 NUL-separated; ID3v2.3 per owner decision)."

Mirror the list semantics in §22.1 operators.

**Decision needed:** Yes — What display separator should joined lists use, should each listed artist get full play credit in stats, and how should lists be written to ID3v2.3?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md:69, :187-198, :349, :363; https://id3.org/id3v2.4.0-structure; https://id3.org/id3v2.3.0; https://xiph.org/vorbis/doc/v-comment.html; https://picard-docs.musicbrainz.org/en/appendices/tag_mapping.html

### A-092 — No read precedence between co-existing tag types and no per-format field map
**Severity:** medium · **§:** §5 Scan pipeline, §5 Cue support, §4 songs, §7 tier 7, §18.3 Info · **Found by:** gap-tag-value-semantics
**Problem.** §5 says only "tag extraction (TagLib, native, fd-based; ReplayGain + R128 tags parsed here)", and §15 covers write formats only. Files routinely carry several tag types:
- MP3: ID3v2 + ID3v1, often plus APEv2 from MP3Gain or foobar2000.
- FLAC: stray ID3v2/ID3v1 next to Vorbis comments.
- WavPack/APE: APEv2 + ID3v1.
- WAV/AIFF: RIFF INFO + an id3 chunk.
- DSF: a trailing ID3v2.

The plan never says whether one tag wins outright or values merge field by field, and TagLib's APIs disagree: the MPEG TagUnion falls back per field, while properties() returns a single tag. There is also no field map:
- Album artist can come from TPE2, TXXX:ALBUMARTIST, Vorbis ALBUMARTIST or 'ALBUM ARTIST', or MP4 aART.
- For comment, iTunes-encoded MP3s carry extra COMM frames (iTunNORM, iTunSMPB, iTunPGAP) whose payloads are hex strings, and COMM frames also vary by language.
- Embedded cues are named only as the FLAC CUESHEET block, but foobar2000/EAC also write a CUESHEET Vorbis field and WavPack/APE images embed an APE 'Cuesheet' item.
- Cue children have no rule for whether cue TITLE/PERFORMER/SONGWRITER/REM DATE/REM GENRE override the image file's tags.

**Impact.**
- A 30-character ID3v1 value can fill in for, or win over, a missing ID3v2 field, so truncated albums appear.
- iTunNORM hex shows on the Info screen and is indexed in tier 7, where numeric queries match it.
- Cues embedded in WavPack/APE or stored as a Vorbis field are silently ignored, so those cue+image rips play as one long track.
- Cue children inherit the image's album-level ARTIST instead of each track's PERFORMER, which breaks artist display on compilation images.

§0 does not catch this, because the builder never sees that a choice is being made: the behaviour is whatever the chosen TagLib call returns.

**Recommended amendment.** Add a §5 "Tag sources" table:
- MP3: ID3v2 > APEv2 > ID3v1, per field; lower tags only fill empty fields, and ID3v1 is never used for a field when an ID3v2 tag exists.
- FLAC/Ogg/Opus: Vorbis comments; ignore ID3 when a Vorbis comment block exists.
- WavPack/APE/MPC: APEv2 > ID3v1.
- WAV/AIFF/DSF: ID3 > RIFF INFO.
- MP4: ilst.

Then add a field map following the Picard/hydrogenaudio tag mapping:
- albumArtist = TPE2 / ALBUMARTIST / aART.
- comment = the COMM frame with an empty description, preferring the UI language, then 'eng', then 'XXX'; COMM frames with iTun* descriptions are ignored.
- Embedded cue sources: FLAC CUESHEET block, then a Vorbis or APE CUESHEET field.
- Cue-child fields: cue TRACK values, then cue-global values, then file tags.

**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md:97, :103; https://wiki.hydrogenaud.io/index.php?title=Tag_Mapping; https://picard-docs.musicbrainz.org/en/appendices/tag_mapping.html; https://taglib.org/api/

### A-093 — No legacy text-encoding fallback; cue detection only tells UTF-8 from Windows-1252
**Severity:** medium · **§:** §5 Cue support, §5 Scan pipeline, §15 Tag editor, §15 Lyrics, §21.3 Cue suite · **Found by:** gap-tag-value-semantics
**Problem.** The plan's only encoding rule is §5's "sidecar `.cue` (UTF-8 / Windows-1252 detection)". §21.3 lists "encodings" for the cue suite without naming any. Nothing covers the other legacy text sources:
- ID3v1 has no encoding field. The spec says ISO-8859-1, but files in practice use the tagger's local codepage.
- ID3v2.3 frames flagged $00 (ISO-8859-1) often hold CP1251, GBK/GB18030, Big5, Shift-JIS or EUC-KR bytes from older Windows taggers.
- RIFF INFO has no declared encoding.
- .lrc files arrive as GBK, Shift-JIS, UTF-16 or UTF-8 with a BOM.
- Shift-JIS and GBK cues, the norm for Japanese and Chinese CUE+image rips, decode as cp1252 mojibake under the current rule.

TagLib decodes Latin-1 strictly unless a string handler is installed, so doing nothing yields mojibake.

**Impact.** Whole Cyrillic or CJK libraries show garbled titles and artists. Searches typed in the real script never match, and grouping and sorting split. Because the editor writes ID3v2.4 UTF-8 (or v2.3 UTF-16), one save of any field turns the misdecoded text into valid but wrong Unicode for good. The original bytes then survive only in `tag_backups`, which the user has no reason to restore. §0 cannot resolve this: the fix needs per-file detection with a confidence threshold plus a user-chosen fallback codepage, and §0 forbids inventing settings.

**Recommended amendment.** Add to §5:

> "Text decoding: frames that declare UTF-8/UTF-16 are decoded as declared. For ID3v1, ID3v2 frames with encoding $00, RIFF INFO, .cue and .lrc: if the bytes are valid UTF-8, decode as UTF-8; otherwise run a charset detector (ICU CharsetDetector or juniversalchardet) over all legacy strings of the file, or of the album folder, together. Below a confidence threshold, use the Legacy text encoding setting."

Add a §19.10 row: "Legacy text encoding | dropdown | Auto (· Windows-1252 · 1251 · Shift-JIS · GBK · Big5 · EUC-KR)". The tag editor warns before re-encoding a file whose text came from a fallback guess. Add Shift-JIS cue, CP1251 ID3v2.3 and GBK .lrc fixtures to §21.3.

**Decision needed:** Yes — Approve adding a "Legacy text encoding" setting (default Auto) to §19.10?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md:103, :363, :667; https://id3.org/id3v2.3.0; https://id3.org/ID3v1; https://taglib.org/api/

### A-094 — Search tie-break and browse sorts lack sort key, collation, sort-tag/article rule and final tie-breaker
**Severity:** medium · **§:** §7 Ranking, §7 Golden regression test, §18.1 Sort options, §19.8 Interface · **Found by:** gap-tag-value-semantics
**Problem.** §7 says "Within a tier: play count desc, then alphabetical", and §18.1 lists name/title/artist/album sorts. Neither defines:
- what 'alphabetical' sorts by: the title, the matched artist or album for tiers 4–6, the masked display value or the raw tag;
- the collation;
- what breaks ties after the alphabetical step;
- secondary keys: songs sorted by album should then go by disc and track, not by title.

Only Folders gets numeric-aware sorting. The available collations give different orders:
- SQLite BINARY compares bytes, so 'Zebra' sorts before 'apple' and 'Édith' after 'z'.
- NOCASE folds ASCII only.
- Room @ColumnInfo LOCALIZED/UNICODE and ICU Collator in Kotlin each order differently.

Also unaddressed:
- sort tags (ARTISTSORT/ALBUMARTISTSORT/ALBUMSORT/TITLESORT, ID3 TSOP/TSO2/TSOA/TSOT, MP4 soar/soaa/soal/sonm);
- leading articles ('The Beatles' under T or under B);
- numeric order outside Folders ('Vol. 2' versus 'Vol. 10');
- where empty, digit-led and symbol-led values go.

**Impact.** Two tier-1 hits with equal play counts and the same title (covers by different artists, for example) have no defined order. They can swap between debounced keystrokes, or between SQL and in-memory sorting. The golden test as written checks only tier precedence, so it neither breaks nor catches this, and it cannot pin a full order. Browse lists look wrong for lower-case, accented and article-led names, and the fast-scroll index disagrees with the list. Japanese artists sort by kanji code point even when the files carry romanized sort tags. Adding collation-key columns later means Room column, index and migration rework. §0 cannot fill the gap: ignore-articles and use-sort-tags are user preferences, and §19 lists no settings for them.

**Recommended amendment.** Add a "Sort keys" rule to §7/§18.1:

> "sortKey(field) = the sort tag if present, else the displayed value; leading articles ('The ', 'A ', 'An ') are stripped when 'Ignore articles when sorting' (§19.8) is on. Comparison uses an ICU Collator (current locale, numeric collation on, secondary strength). Precomputed collation-key columns are stored, indexed and rebuilt on locale change, so SQL ORDER BY stays fast. Empty values sort last and display as 'Unknown'. §7 total order: tier → playCount desc → sortKey(title) → sortKey(artist) → sortKey(album) → songId."

Define secondary keys for each §18.1 sort (Songs by album: album, disc, track; by artist: artist, album, disc, track). Add the §19.8 toggle and extend the golden test to assert the full order of its fixture.

**Decision needed:** Yes — Which leading articles are ignored, and is that on by default? Are sort tags honoured for ordering and indexed for search?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md:187, :204, :388; https://www.sqlite.org/datatype3.html#collating_sequences; https://developer.android.com/reference/androidx/room/ColumnInfo; https://unicode-org.github.io/icu/userguide/collation/; https://picard-docs.musicbrainz.org/en/appendices/tag_mapping.html

### A-095 — Rating read-on-scan, tag-vs-database precedence and POPM/Vorbis/MP4 scale mappings undefined
**Severity:** medium · **§:** §4 songs.rating, §5 full scan, §15 Rating write-back, §18.1 Songs sort by rating, §18.4 5-star rating, §19.10, §19.14 Components, §22.1 rating field · **Found by:** gap-tag-value-semantics
**Problem.** The plan has `rating (0–10 half-stars)` in §4 and "Rating write-back (POPM / RATING / rate atoms) default off" in §15. It never says:
- (a) whether the scanner reads ratings from tags at all (§5 names only ReplayGain/R128 as specially parsed);
- (b) what a full scan ("re-read all tags") or a re-read after an in-app tag edit does to a `songs.rating` the user set in the app, which sits in the same row as the tag fields;
- (c) which POPM frame to read, given that POPM frames are keyed by email and files often carry several (e.g. Windows Media Player 9 Series, users@musicbrainz.org), which email TrackForge writes, and whether the POPM play counter is preserved;
- (d) which byte convention applies: WMP uses 1/64/128/196/255 for 1–5 stars, others use linear or half-star bands, and 0 means unrated;
- (e) the Vorbis scale: RATING appears as 0–100, 1–5 or 0–5, alongside FMPS_RATING 0.0–1.0;
- (f) the MP4 target: there is no standard rating atom, and 'rtng' is the content-advisory (explicit/clean) atom, so "rate atoms" invites writing into rtng;
- (g) how half-star input works on §18.4's "5-star rating", given that §4 stores half-stars.

**Impact.** How bad this is depends on what the builder picks:
- If tags are read and a scan overwrites the database, ratings set while write-back is off (the default) are wiped on the next full scan.
- If tags are never read, ratings made in WMP, MediaMonkey, foobar2000 or Picard never appear, and the §18.1 rating sort, §22.1 rules and §19.14 ratings backup leave them out.
- A wrong scale shifts a 3★ rating to 2★ or 4★ on a round-trip.
- Writing into rtng flips explicit/clean flags in other apps.

§0 does not settle this: the conventions conflict, and a wrong guess overwrites user data.

**Recommended amendment.** Add to §15/§5:

> "Ratings are read on scan from POPM (prefer TrackForge's own email, then WMP, then the highest of the rest), from Vorbis RATING/FMPS_RATING (scale inferred from the value range: ≤1.0 fraction, ≤5 stars, ≤10 half-stars, ≤100 percent) and from the MP4 freeform `----:com.apple.iTunes:RATING` atom, never from rtng. Each maps to 0–10 through a published table. Add `ratingSource {TAG, USER}` and `ratingUpdatedAt` to `songs`. Once the user rates in the app the database wins, and scans change rating only while ratingSource = TAG. Write-back updates TrackForge's POPM frame and the WMP frame using the WMP byte table, preserves play counters, and writes Vorbis RATING on a 0–100 scale."

In §18.4, either define half-star input or declare full-star input only, with half-stars from tags still displayed. Add a mapping fixture for each convention.

**Decision needed:** Yes — Which rating conventions does write-back use (POPM email(s), WMP byte table, Vorbis scale, MP4 freeform atom), and does an in-app rating always win over tag values on rescan?
**Sources:** V:/Development/track-forge/trackforge-design-plan.md:69, :97, :363, :397, :587, :634; https://id3.org/id3v2.4.0-frames; https://id3.org/id3v2.3.0; https://atomicparsley.sourceforge.net/mpeg-4files.html; https://picard-docs.musicbrainz.org/en/appendices/tag_mapping.html

### A-096 — No tag-read test suite; M2 'round-trips with backup blob' passes even when editing loses data
**Severity:** medium · **§:** §21.3 Test plan, §21.4 M2 acceptance, §15 Tag editor · **Found by:** gap-tag-value-semantics
**Problem.** §21.3 has only two metadata-parsing suites: the cue suite and the RG/R128 parsing suite. Nothing tests:
- multi-value fields;
- precedence between tag types;
- comment-frame selection;
- n/N totals and date parsing;
- legacy encodings;
- rating-scale mapping;
- sort-tag and collation order;
- LRC/SYLT parsing.

The §21.4 M2 criterion ("tag editor round-trips with backup blob") does not say what must survive a round-trip. A single-value ASCII file passes, while lists, totals, full dates, sort tags, MBIDs and POPM counters can be destroyed on other files.

**Impact.** Every gap in A-091 to A-095 can ship with M2 marked green. Regressions in the areas that decide whether users trust the library go undetected.

**Recommended amendment.**

1. Add to §21.3 a "Tag read corpus (MUST)": fixture files per format, each with expected normalized values covering lists, totals, dates, legacy encodings, each rating convention, MBIDs and comment selection. Formats:
   - MP3 with v2.3/v2.4/v1/APE combinations;
   - FLAC with stray ID3;
   - WavPack with APE and an embedded cue;
   - M4A;
   - Opus;
   - WAV with INFO plus an id3 chunk;
   - DSF.
2. Add a "Sort order suite" covering articles, accents, case, digits, empty values and sort tags.
3. Add an "LRC/SYLT parser suite".
4. Replace the §21.4 M2 tag clause with:

> "For every corpus file: opening and saving with no edits changes no tag value. Editing one field leaves every other value unchanged (lists, totals, full dates, sort tags, MBIDs, POPM counters, extra pictures). Restoring from the backup blob reproduces the original values."

**Decision needed:** No
**Sources:** V:/Development/track-forge/trackforge-design-plan.md:663-669

## Low & nits (141)

| ID | sev | § | issue | recommendation |
|---|---|---|---|---|
| A-097 | low | Header, §0, §6 Stem silence audit, §20, §15, §0 App identity, §14 Scrobbling (a), §1, header, §6 | **Rename is not one constants file; brand baked into identifiers** — Brand is hard-coded in applicationId (permanent after first Play upload), .trackforge/ library logs, .ws* extensions from an old title, UA strings, broadcast actions and DB name; no trademark clearance. | Finalise a lowercase applicationId before first Play upload; add an AppIdentity constants object; freeze .ws* extensions, broadcast actions and library dot-folder as stable identifiers; add trademark clearance; amend header claim. |
| A-098 | low | §4, §5 Library Health, §6 Non-matches, §9, §10, §15, §18.4, §19.3, §19.7, §0, §17, §19.8, §19.12, §22.1, §22.2, §5, §19.14, §20 | **§4 data model omits persisted state and diverges from v9 schema** — §4 lacks queue, playback state, resume positions, shuffle history, library health, overrides, recent searches, device rules and deferred-module tables; lists preset/profile tables the code stores as settings JSON. | Amend §4 to the v9 schema: add queue_items, playback_state, library_health_issues, resume, shuffle, override flags, recent_searches, device_rules and smart-playlist tables; ratify settings-JSON presets or plan migration; list required indices. |
| A-099 | low | §6 Stem silence audit, §3, §5, §19.1, §19.2, §21.3, §0, §6, §19 | **Stem silence audit lacks milestone, trigger, settings, scanner exclusion and test** — §6 audit has no milestone or entry point; its threshold/max-trim controls (already in code registry) are absent from §19; STEMS write access, scanner skip of .trackforge/ and idempotence test unstated. | Defer to §22 or assign M3; add the three §19 rows with ratified defaults/ranges; require STEMS write grant and confirmation; scanner skips dot-directories; key entries by relPath+size+mtime; add idempotence test. |
| A-100 | low | §21.3, §21.4 M2, §6, §5 Library Health, §19.1, §21.4, Appendix A, §5 | **Matcher corpus lacks expected outcomes and omits a worked example** — §21.3 cites one §6 worked example, not both; corpus categories lack expected results, including stem subfolders, lenient strip scope, same-root extension collisions, multi-root and stem-name rules. | Add an appendix table mapping each input tree to expected normKeys, matches, stem names and Health buckets; include both worked examples verbatim; define subfolder, lenient-strip and same-root tie-break rules. |
| A-101 | low | §8.2, Appendix B, §21.4 M1 | **Appendix B FFmpeg config misses parsers, ADTS demuxer, DST, license guards** — --disable-everything drops parsers, breaking FLAC/MP3 framing and seeking; no aac demuxer for raw .aac; no dst decoder for DFF; no forbidden-flag list; containers unlisted; script has diverged. | Replace Appendix B with the working script's exact configure line, adding parsers, aac demuxer, dst/mp3float decoders; forbid gpl/nonfree/version3 and Dolby/DTS; list containers in §8.2; CI per-format decode/seek smoke test. |
| A-102 | low | §15 Providers, §15, §3, Appendix A, Appendix B | **Plan and code cite sections that do not exist** — §15 cites 'ratified §31', but the plan ends at §22; code cites §A.6, §B.1, §B.2, §C, §I, §3.2, §3.4, §31, absent from every plan version. | Commit the companion document with stated precedence, or fold its rules into the plan and rewrite citations; inline the provider decision record; add a CI grep for unresolved § citations. |
| A-103 | low | §14, §19.11, §14 Scrobbling (c) | **Last.fm auth flow unspecified, risks password handling; ToS obligations ignored** — The connect flow is undefined; auth.getMobileSession would collect Last.fm passwords. Session-key storage and broadcast extras are unspecified. Last.fm ToS attribution, trademark and non-commercial terms are unaddressed. | Specify auth.getToken, browser/Custom Tab approval, then auth.getSession, with no password handling; store the session key as a secret; list broadcast extras; decide key model after commercial status; add required attribution. |
| A-104 | low | §19, §19.1, §4 settings registry, §0, §5 | **§19 settings structure contradicts approved UX: seven groups, one scan action** — Build uses seven task groups (Variants under Practice, Stats under Privacy) and one 'Scan' action keyed quickRescan, but every scan is full; §19 still mandates fifteen entries and two rescans. | Ratify the seven groups with a section-to-group mapping (reconsider Variants and Stats placement) or revert; implement the §5 quick diff with an advanced re-read-tags action; fold accepted UX deviations into the plan. |
| A-105 | low | §0, §4, §19.15, §22.1, §22.2, §22.3 | **DEFERRED modules lack the data models and interfaces §0 requires now** — §4 has no smart-playlist rules storage or soundfont entities; skipCount, lastPlayed, practiceMinutes and bpm have no source; IAudioSink and MIDI lane abstractions are unspecified, so M4 scope is unclear. | Add playlists.kind and rulesJson, soundfonts and per-song override tables, derived skipCount/lastPlayed views, an ILane interface with MIDI stub, and IAudioSink in §8.6; or amend §0 to defer schemas. |
| A-106 | low | §3, §9, §12, §17, §18.3, §18.4, §18.6, §18.8, §20, §6, §18 | **Many specified features belong to no milestone and lack acceptance gates** — §3 omits EQ editors and presets, AutoEq/.wseq, sleep timer, audio focus, Now Playing, mini-player, theming, launcher shortcuts, per-song stats, manual backup/.wsbak, .wsmix and the stem silence audit. | Add a traceability table assigning every §5–§20 feature to a milestone or the deferred backlog, each with its test or manual check; e.g. playback/EQ/UI items to M1, shortcuts to M2, backup to M4. |
| A-107 | low | §15 Providers, §15 Lyrics, §19.10, §15 | **Auto-fetch lyrics contradicts user-initiated-only network rule and leaks private titles** — When enabled, auto-fetch sends each song's artist/title to providers without user action, has undefined scope, isn't excluded for PRIVATE/incognito, and HTTPS-only and header-token rules are missing. | Amend §15: auto-fetch is the documented exception, now-playing only, rate-limited, never for PRIVATE or incognito; all provider traffic HTTPS with cleartext disabled; tokens in Authorization headers, never logged. |
| A-108 | low | §4 Settings registry, §19 header, §19.1, §19.3, §19.6, §19.8, §19.9, §19.10, §19.12, §19.13, §19.14, §19.15, §19, §0, §4 | **§19 rows use undeclared types and lack ranges or option sets** — §19 uses types outside the declared set (screen, info screen, list view, editors, composites), and many sliders/dropdowns lack ranges, options or defaults, so registry type/range fields can't be filled. | Extend the declared type enumeration to cover screens, list views, editors and composites; owner supplies ranges, options and defaults for every listed row; reconcile §8.6 override list with §19.4 single-select. |
| A-109 | low | §4 roots, §6 Configuration, §19.1, §6 | **Variant root configuration in §19.1 conflicts with multi-root typed roots** — §19.1 offers single instrumental/stems pickers, now dead 'Not available' registry keys, while §4/§6 and the build use multiple typed roots; adding roots, fallback and watch gating are unspecified. | Amend §19.1: Music roots manages typed roots (Main/Instrumental/Stems) with a per-main-root mapping; delete the folder-picker row and registry keys; define unmapped-root fallback; global Watch gates per-root watch. |
| A-110 | low | §21.1, §8.1 Crossfade, §8.3, §8.6, §13 Performance, §8.1, §8.4 | **Performance budgets are unmeasurable and omit worst-case crossfade and swap load** — §21.1 leaves engine rate, reference SoC and thread accounting unspecified, uses 'typical' not worst case, and has no budget for stem crossfades (16 lanes, two stretchers) or variant swaps. | Name a reference SoC; budget at 48 kHz, capping DSP at 96 kHz with stems; measure engine CPU/wall time; callback p99.9 ≤50% burst; add a crossfade worst-case budget or degraded fallback. |
| A-111 | low | §1 Targets, §2, §21.4 | **targetSdk 'current' pins nothing; build stuck at 35, below Play floor** — Play requires targetSdk 36 since 2026-08-31, but the build pins 35 and defers migration; behaviours enabled by 36/37 (edge-to-edge, predictive back) and 16 KB alignment are unspecified. | Set an explicit policy (e.g. compileSdk/targetSdk 37, never below Play's floor, re-ratified yearly); add a platform behaviour contract mapping 35–37 changes to owning sections; CI gate on targetSdk floor. |
| A-112 | low | §5 Change watching, §19.1 Watch for changes, §5, §19.1, §21.2 | **Change watching needs undeclared storage permissions; MediaStore fallback misses files** — SAF grants give no path access; inotify on raw paths needs READ_MEDIA_AUDIO/READ_EXTERNAL_STORAGE, undeclared. FUSE and MediaStore hide sidecars, .nomedia folders, .trackforge/ and unindexed trees. | Owner decides: declare READ_MEDIA_AUDIO (plus legacy permission) or stay SAF-only. Treat watching as a hint triggering debounced quick scans; rely on scan-on-launch plus periodic WorkManager scans; spike on APIs 30/33/35. |
| A-113 | low | §5 Scan pipeline, §19.1 Quick/Full rescan, §11/§19.6 Pre-generate waveforms, §6 Stem silence audit, §21.2, §2, §5, §4, §14, §20 | **Background work design ignores foreground-service rules and Doze-delayed rollups** — No FGS type, start-context, timeout or quota design; background-triggered scans can't start an FGS; workers stop at 10 minutes; Doze can delay 'nightly' rollups by days. | Full scans user-initiated in foreground with dataSync (mediaProcessing for waveforms/audit) and onTimeout; checkpoint by relPath; chunk background scans under 10 minutes; idempotent watermark-based rollups; request POST_NOTIFICATIONS first. |
| A-114 | low | §18.4, §18.5, §18.6, §13 fullscreen/immersive, §18.1 Now Playing minimizes back, §18.1, §10, §13 | **No window-inset, gesture-exclusion or predictive-back contract for layered UI** — At target 36 edge-to-edge is forced and predictive back replaces onBackPressed, yet edge drags collide with back gestures and Back behaviour per stacked overlay and immersive exit is undefined. | Add §18.0 window and gesture contract: inset handling, gesture-exclusion zones for seekbar and waveform handles, immersive rules, and a Back/dismiss table per overlay; test with gesture navigation on API 36. |
| A-115 | low | §17 Android Auto, §19.12 Android Auto tab multi-select, §21.4 M2, §17, §19.12, §21.4, §10, §11 | **Android Auto spec ignores car browse limits, artwork, errors and opt-in** — Free tab multi-select exceeds the root-children hint; 50k-item lists lack paging or bucketing; art needs a provider; no error states, phone-mode reset or Play opt-in; 'Auto browse works' is untestable. | Add §17.1: clamp tabs to the host hint, bucket or page large lists, art ContentProvider, explicit error states, a normal-playback command or reset, Play opt-in; replace M2 criterion with DHU quality checks. |
| A-116 | low | §2 Licensing, Appendix B, §21.4 M1, §22.2 FluidSynth, §1 Targets, §2 Audio engine, §21 | **Plan omits Play's 16 KB page-size alignment requirement for native libraries** — Play requires 16 KB-aligned 64-bit .so files since 2025-11-01; FFmpeg, soxr, TagLib and FluidSynth build outside Gradle; the plan has no alignment rule or check, though the build complies. | Add to Appendix B and §2: pin NDK r28+, link every .so with max-page-size=16384; add M1/CI checks: ELF alignment scan, zipalign -c -P 16, and boot plus playback on a 16 KB emulator. |
| A-117 | low | §15 Providers, §14 Scrobbling, §19.15 Logging / Battery optimization helper, (omission), §19.10 Auto-fetch lyrics, §19.11, §16 | **No Play compliance section; network rule contradicted, data sharing undisclosed** — Plan lacks Data safety inventory, privacy policy, FGS declarations, Auto opt-in and battery-request rules; scrobble retries, auto-fetch and now-playing break 'user-initiated only' while history and metadata leave the device. | Add §23 Distribution & Play compliance: per-provider data inventory, privacy policy with in-app link, FGS list, Auto opt-in, no REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, scrobble disclosures; enumerate allowed network paths, none for PRIVATE/incognito; gate M4 on it. |
| A-118 | low | §20, §0 interchange extensions, §13 shareable presets, §0, §19.2 | **Extension-based file handler registration fails for content URIs; .wsmix lacks UI** — content:// URIs from Files, Drive and Gmail carry no extension, so pathPattern filters don't match; custom extensions have no MIME type; §19.2 has no .wsmix import/export entry. | Make ACTION_OPEN_DOCUMENT import primary; register VIEW/SEND for json, zip and octet-stream, validating the format envelope or manifest; export via ACTION_CREATE_DOCUMENT or FileProvider; add .wsmix rows to §19.2. |
| A-119 | low | §16, §19.13 Hide in recents screen, §19.13 | **Recents hiding uses over-broad FLAG_SECURE and misses revealed private content** — FLAG_SECURE also blocks screenshots and recording; the default-off global toggle lets recents snapshots capture revealed private names, which auto-hide doesn't clear. API 33+ offers setRecentsScreenshotEnabled(false). | Use setRecentsScreenshotEnabled(false) on API 33+, FLAG_SECURE below; apply automatically while reveal is active; keep the global toggle for always-on, with screenshot blocking as a separate explicit option. |
| A-120 | low | §16, §14 Scrobbling (a), §2 System media surfaces, §17, §4 folders flags, §14, §19.11 | **Incognito and private playback leak via MediaSession metadata and now-playing broadcast** — MediaSession metadata reaches notifications, AVRCP and listener-based scrobblers during incognito; the implicit metachanged broadcast, readable by any app, isn't suppressed for incognito, PRIVATE or EXCL_STATS content. | Publish genericized session metadata during incognito/private playback, or disclose the leak in §16; never broadcast for incognito, PRIVATE, HIDE_REMOTE or EXCL_STATS; label the toggle; add a leak-matrix instrumentation test. |
| A-121 | low | §2, §4, §19, §21.1, §8.6, §5 | **Room-backed settings need an in-memory cache; table-wide invalidation fans out** — Room invalidates whole tables, so each slider write re-runs every per-key settings query; theme and engine start need synchronous reads, which Room forbids on main thread. | Specify a SettingsRepository: load the table once into an in-memory StateFlow<Map>, serve synchronous reads, derive per-key distinctUntilChanged flows, debounce slider writes to release; engine subscribes to cache; batch scan commits. |
| A-122 | low | §15 Album art precedence, §15 Tag editor (art field), §5 tag extraction, §15 Tag editor art field, §4 songs.artSource | **Embedded art doesn't say which picture wins or what edits replace** — Files often hold several typed pictures (front, back, icon, artist). The plan doesn't pick one, define decode-failure fallthrough, or say whether tag-editor art edits replace all pictures. | Prefer front cover (3), then Other (0), then first non-icon, non-back picture; MP4 uses first covr. Undecodable art falls to next tier plus Library Health. Editor replaces only front cover; add corpus cases. |
| A-123 | low | §18.1, §0, §7, §3 M2, §19.8 | **§18.1 status caveats downgrade MUST requirements set elsewhere** — §18.1 describes current codebase status ('currently', 'where not implemented'), conflicting with §0's ratified plan and MUSTs in §7, §3 M2 and §19.8 for search ranking, grouping and view settings. | Move status language to docs/ux-implementation-status.md. Restate §18.1 normatively: search implements §7 fully with grouped sections; each view persists sort, density and grid columns; fast-scroll and badges follow §19.8. |
| A-124 | low | §4 songs, §5 Tag mask fallback, §6 Main index, §7 Index, §19.1 Tag mask | **Raw vs derived tag values: no storage, reindex rule or albumArtist derivation** — §5 needs raw and mask-derived values, but §4 songs stores one set. §7 neither indexes both nor reindexes on mask change. Derivation for albumArtist, disc and year is undefined. | Add derived columns (title, artist, album, trackNo) or a raw-tags table. FTS indexes mask-resolved values; a mask edit triggers targeted reindex of that folder. albumArtist derives from artist folder; disc/year empty. |
| A-125 | low | §0, §20, §10, §19.2, §3, §21.4 | **.wsmix file handler is registered but never defined or scheduled** — §0 and §20 register .wsmix, but no mixer or profile UI imports/exports it, payload and song binding are undefined (songId isn't portable), and no milestone or setting covers it. | Drop .wsmix from §0/§20, or add Stem profiles Import/Export to §19.2 and a mixer 'Export mix' action keyed by canonical stem name, bound to current song on import; schedule in M3 with round-trip test. |
| A-126 | low | §15, §4 tag_backups, §19.10, §21.4 M2 | **Tag backup is mandatory in §15/§4 but a toggle in §19.10** — §15, §4 and M2 acceptance require backups unconditionally; §19.10 makes them optional. Off leaves Restore with nothing; enabling after edits backs up already-modified tags as 'original'. | Make it an always-on info row, or amend §15: when off, hide Restore; enabling later backs up current tags at next write, labelled not-original. |
| A-127 | low | §7, §19.7 | **§19.7 search toggles conflict with §7's fixed tokenizer and ranking tiers** — FTS4 fixes diacritic folding at table creation, so toggling needs a rebuild and alters golden tests. 'Index filenames' omits query-time vs reindex; settings-search typo tolerance is unstated. | Make Diacritic folding a fixed-on info row, or define it as query-time accent-sensitive post-filtering without reindex. Define Index filenames as query-time tier-8 exclusion. State whether Typo tolerance governs settings search. |
| A-128 | low | §10 Persistence layers, §11, §18.3, §19.2 Enter-Stems state, §19.6, §21.4 M3 | **Practice memory scope overlaps saved-mix rules and per-song trim** — §11 lists 'saved mix' under practice memory, leaving unclear whether it auto-saves mixes (contradicting §10) or, when off, blocks explicit saved mixes, loops or trim from restoring. | Amend §11: practice memory governs implicit state only (tempo, pitch, formant, BPM/time signature/downbeat). Loops, markers, notes and per-song trim always persist; saved mixes follow §10 Enter-Stems state. Align M3 round-trip fields. |
| A-129 | low | §16, §19.13, §0 | **Reveal toggle missing from §19.13; Reveal duration and 'app close' undefined** — §16 puts the reveal toggle in Settings, but §19.13 omits it, an inventory mismatch. 'Reveal duration' has one option, and 'app close' is undefined when MediaLibraryService outlives the activity. | Add §19.13 row 'Reveal private folders' (session toggle, default off). Make Reveal duration an info row or list options. Define app close as task removed from recents with playback stopped, or process death. |
| A-130 | low | §19.1, §19.4, §19.8, §5, §8.3, §10, §13 | **Several §19 settings lack behaviour; hiding variant pill removes mixer access** — 'Prefer cue-split tracks', 'Buffer size' manual sizes and ambient visualizer 'Full' have no defined behaviour. Hiding the NP variant pill removes the only route to the stem mixer. | Prefer cue-split off indexes the cue source as one song. Buffer size means Oboe bursts, options listed. 'Full' means visualizer replaces art, or drop it. Hidden pill: mixer via NP overflow, fallback in badge. |
| A-131 | low | §9, §19.3, §21.4 | **Crossfade triggers overlap and 'gapless album continuation' is undefined** — Shuffle auto-advance and natural end both match a shuffled natural end; 'manual skip' scope is unclear; gapless continuation is undefined; repeat-one, loop-wrap and sleep-timer interactions are unstated. | Shuffled natural end uses shuffle duration. Manual: any user next, previous or jump. Gapless: same album key, trackNo+1 (or next folder file), unshuffled; no crossfade or silence skip. Repeat-one/loop wraps never crossfade. |
| A-132 | low | §8.8, §8.1, §4, §19.4 | **Smart-RG album context, R128/RG precedence and variant gain sources undefined** — 'Album context' is undefined. R128 vs RG precedence and the ~5 dB reference offset are unstated, as is Opus header gain. Instrumental and Stems modes lack a defined gain source. | Album context: contextType album, or neighbours share the album key. Prefer R128, converted to RG reference (+5 dB). Instrumental uses own tags (add rg fields to variants), else main's. Stems uses main's gain plus limiter. |
| A-133 | low | §8.7, §11, §19.6, §21.4 | **Finite loop exhaustion and speed-trainer completion behaviour unspecified** — Unstated: behaviour after N loop passes, whether the trainer works without a loop, what 'Continue' means, whether trainer tempo saves to memory, and count-in between steps. M3 depends on it. | Exhausted loop count continues past B. Trainer requires an active loop, disabled otherwise. Continue keeps looping at target tempo. Trainer tempo is transient, not saved to memory. No count-in between passes. |
| A-134 | low | §8.4, §10, §9, §18.7, §19.2 | **Variant switching edge cases, cycle order and auto-skip loops unspecified** — Unspecified: switching past the target variant's duration, during crossfade, gapless prep, count-in or an out-of-range loop; variant-cycle order and skipping unavailable ones; auto-skip looping forever with repeat-queue. | Clamp past-end positions, advancing as natural end. Crossfade switches apply to incoming track; re-prepare next track on mode change. Cycle Main→Inst→Stems, skipping unavailable. Auto-skip pauses with toast after one fruitless pass. Unify dot semantics. |
| A-135 | low | §13, §19.9, §19.8, §21.1 | **Visualizer 'reduce' and thermal fallback targets undefined** — 'Reduce' and 'fallback' have no targets, and thermal trigger levels and hysteresis are unstated. Ambient 'Full' overlaps fullscreen, and the auto-cycle interval range is unspecified. | Reduce = 30 FPS cap and 50% resolution. Thermal SEVERE or higher reduces; CRITICAL turns the visualizer off; restore below MODERATE. Clarify ambient 'Full'. |
| A-136 | low | §9 Gapless, §8.3, §21.3 Cue suite, §21.4 M1 | **Lossy gapless ignores encoder delay/padding; no measurable gapless test** — The plan never addresses encoder delay and padding (LAME/Xing, iTunSMPB/edit lists, Opus pre-skip, Ogg granules). The only gapless test covers cue boundaries; delays also misalign lossy variants/stems with FLAC mains. | Add to §8.3: decoders trim delay and padding from container/codec metadata, joining tracks with no gap or overlap. Test: sine sweep split across 3 tracks per format must render sample-continuous (≤1 sample). |
| A-137 | low | §8.1, §8.8, §4 output_profiles.limiterOn, §12 EQ ±18 dB, §10 faders +6 dB | **Clip protection covers only RG stage; limiter can be disabled** — Peak-tag clip protection applies only at RG, but EQ (+18 dB), stretching, stem faders (+6 dB), reverb and metronome raise peaks later. With the limiter off, output hard-clips. | Add a non-disableable final soft clipper at the ceiling, or when the limiter is off apply automatic headroom: max positive EQ gain plus max stem gain (+3 dB with stretch). |
| A-138 | low | §8.1, §8.2, §8.5, §10 | **No channel-layout policy for multichannel sources or mono stems** — Multichannel sources (5.1 FLAC/WAV, SACD DSD) and mono stems hit a stereo-only bus. The stretcher zeroes extra channels; no downmix matrix or mono gain law is defined. | Add to §8.1: lanes convert to a fixed stereo bus. Mono becomes dual-mono at 0 dB; >2 channels use normalized ITU-R BS.775 downmix, LFE dropped, Info shows 'downmixed'. Test 5.1 and mono fixtures. |
| A-139 | low | §8.1, §11 Channel isolation, §12 Per-output profiles | **Balance law and isolation undefined; isolation sits after cross-feeding reverb** — No balance law; equal-power panning drops 3 dB when isolation engages. Isolation after the Dattorro plate leaks the other side via the tail. 'L' could mean mute R or L-to-both. | Move channel isolation right after Σ lanes and trim. Balance linearly attenuates the opposite channel (0 dB centre); hard-bypass width at 1.0. Owner chooses isolation semantics: L→both ears (recommended) or mute R. |
| A-140 | low | §8.2, §8.6, §8.3, §18.4 Tech readout, Appendix B | **DSD-to-PCM conversion rate, filtering, gain and SRC placement unspecified** — FFmpeg dsd_* decoders output DSD/8 rates (352.8 kHz+) with ultrasonic noise. Undefined: 'source rate' meaning, the ultrasonic low-pass, DSD gain convention, and where resampling sits relative to the ring. | Resample DSD in the decode worker before the ring: passband ≤24 kHz at engine rates ≤96 kHz, 50 kHz LPF above. Fixed −6 dB gain. Readout 'DSD64 → PCM rate'. All SRC on worker. |
| A-141 | low | §8.3, §8.4, §8.1 Crossfade | **No mechanism for allocating structural changes under never-allocate callback** — Only parameter messages exist. Stretch reconfiguration, rate changes, EQ band counts, lane add/release and crossfade graphs need allocation, with no stated way to avoid allocating or locking in the callback. | Add to §8.3: build structural changes off-thread, publish via atomic pointer swap at buffer boundaries, retire through a lock-free queue for non-RT deallocation. Pre-size buffers for 192 kHz and maximum lanes. |
| A-142 | low | §8.6, §19.4 Resampler quality | **Resampler presets map Fast to cubic and default Balanced to 16-bit** — SOXR_QQ is cubic interpolation without anti-alias filtering, aliasing audibly when downsampling hi-res or DSD. Default SOXR_MQ is 16-bit precision, contradicting hi-res positioning. Equal-rate SRC bypass is unstated. | Map Fast to SOXR_LQ, Balanced to SOXR_HQ (20-bit), Audiophile to SOXR_VHQ, and never instantiate SRC at 1:1. |
| A-143 | low | §8.1, §13 | **Visualizer tap point, FFT sizing and A/V sync ambiguous** — The tap may precede or follow volume and metronome, and must follow the crossfade sum. A fixed 2048-sample FFT degrades at 192 kHz; off-callback FFT and A/V sync are unstated. | Tap after the A/B sum and reverb, before master volume and metronome. Ring carries samples plus engine frame index; visualizer thread decimates to 48 kHz before FFT and renders frames to the presentation clock. |
| A-144 | low | §9 Silence skip, §19.3 | **Silence skip interactions with gapless, cue, stems and position undefined** — Undefined: whether silence skip applies to gapless continuations and cue children, which lanes decide in Stems mode, whether timing stays in source time, natural-end crossfade triggers, and worker look-ahead. | Apply only at non-gapless boundaries, never to cue children. Detect on the Σ of active lanes in the worker; implement as a seek keeping source time untrimmed; natural-end crossfades use the trimmed end. |
| A-145 | low | §11 Waveform / Loops, §18.5 | **Waveform peaks too coarse for 10 ms loop editing and quiet stems** — 50 pairs/s gives 20 ms resolution, coarser than ±10 ms loop nudge. Linear 8-bit puts −48 dB at 1 LSB, flattening quiet passages and sparse stems. Stems-mode waveform is unspecified. | Use multi-resolution peaks: the 50/s cache plus on-demand ~1 kHz decode of the visible window when zoomed. Store log/companded 8-bit amplitude. Stems mode shows the current mix (or main). |
| A-146 | low | §18.7, §19.8 Widget options, §16 widgets honour PRIVATE | **Art+queue widget risks Android 17 bitmap limit; no widget toolkit chosen** — At target 37, widget updates exceeding 6×width×height bitmap bytes throw IllegalArgumentException; resizable art-plus-queue widgets hit this. Glance vs RemoteViews, per-API collection APIs and pre-31 theming are unchosen. | Use one shared downsampled RGB_565 art bitmap per update, text-only or tiny-thumbnail queue rows, full updateAppWidget calls; choose toolkit, collection API per level and 26–30 theming fallback. Verify via dumpsys appwidget on tablet. |
| A-147 | low | §9 Headset/BT button remap, §19.12 | **Headset button remap only works for raw HEADSETHOOK/PLAY_PAUSE presses** — Most Bluetooth headsets resolve multi-press in firmware (sending NEXT/PREVIOUS) and long-press triggers the assistant; only raw HEADSETHOOK/PLAY_PAUSE reaches the app, where Media3's own double-tap handling interferes. | Scope the remap to raw HEADSETHOOK/PLAY_PAUSE presses, override the Media3 session's media-button handling, and add a §19.12 info row explaining the limits. |
| A-148 | low | §21.4, Appendix B, §3 M1 | **No licensing acceptance criterion; license report check cannot fail** — §21.4 lacks a licensing criterion; Appendix B's check isn't in CI, and build_android_lgpl.sh's grep ends '\|\| true', so GPL/nonfree builds pass. Notices and source bundles go unchecked. | Add an M1 criterion: CI fails unless CONFIG_GPL, CONFIG_NONFREE and CONFIG_VERSION3 are 0; optionally check avcodec_license() at runtime; require a notices entry per .so and an LGPL source bundle per release. |
| A-149 | low | §8.2, §2 Licensing constraints, Appendix B | **AAC/HE-AAC patent exposure from FFmpeg's bundled decoder is undecided** — The plan decodes AAC (including SBR/PS) with FFmpeg's decoder; FFmpeg puts patent liability on distributors and LGPL grants no patent license, unlike platform MediaCodec AAC. Other formats carry little exposure. | Owner decides: (a) decode AAC/M4A via NDK AMediaCodec, keeping FFmpeg demux and disabling its aac decoder; or (b) keep FFmpeg AAC with recorded counsel sign-off. Either way, forbid Dolby/DTS decoders without approval. |
| A-150 | low | §1 Targets, §2, §14, §15, §17, §21.4 M2 | **Distribution channel, app license and commercial status are never stated** — The plan never states Play/F-Droid/GitHub distribution, proprietary versus open-source licensing, or revenue, yet Last.fm's non-commercial ToS, MetaBrainz commercial tiers and LGPL source-hosting obligations depend on them. | Add '§2.1 Distribution & licensing posture' (channels, app license, monetization, EULA owner) and derive Last.fm/MetaBrainz posture, source-bundle hosting, the AAC decision, Play compliance, and Play-installed Auto acceptance builds from it. |
| A-151 | low | §15 Providers, §15 Lyrics, §19.10 | **Musixmatch terms likely conflict with default .lrc sidecar saving** — Secondary sources (official terms unretrieved) say Musixmatch's free API returns ~30% of lyrics, restricts storage and requires copyright/tracking display; the plan saves all lyrics to sidecar and DB, unattributed. | Confirm current terms. If confirmed, drop Musixmatch or make its lyrics display-only: never written to sidecar, DB or backups, shown with required copyright/tracking, and labelled partial on the free tier. |
| A-152 | low | §15 Providers, §19.10 | **Online provider conduct underspecified; MusicBrainz lacks app-wide limiter and backoff** — MusicBrainz declines every request from an IP over ~1/s, and CGNAT yields 503s for compliant clients; no serial limiter, backoff or project contact is specified. LRCLIB's User-Agent request is unaddressed. | Add a shared online-client spec: one UA constant (name/version/contact), per-provider limiters (MusicBrainz serial ≤1/s app-wide), 503/429 Retry-After with jitter, no parallel fan-out; verify Discogs ToS before M2 sign-off. |
| A-153 | low | §4, §14, §16, §19.11, §19.13, §20 | **Private-stats rules contradict; derived outputs can expose private songs** — §4/§14 say private sessions write no rows, but §16 implies query-time filtering, and auto-incognito can be off. Pre-aggregated global daily_stats, milestone notifications, recaps, playlists and exports can leak private songs. | Owner chooses: (A) never record PRIVATE-folder plays; or (B) record them with reveal-scoped reads and private/non-private rollup splits. Either way, recaps and milestones exclude private songs; playlist views and m3u8 exports filter unless revealed. |
| A-154 | low | §2, §7, §16, §17, §4 | **No caller-trust policy for MediaLibraryService; search lacks remote/local context** — §7 filters only unrevealed PRIVATE items, but §16/§17 require Auto and Bluetooth to exclude private and HIDE_REMOTE items even when revealed. The ranker lacks query context; 'remote' is undefined. | Give search, browse and play APIs a QueryContext {LOCAL_UI, REMOTE(controller)}; REMOTE always excludes PRIVATE and HIDE_REMOTE. Remote means any non-self controller. Accept self, system/Bluetooth, signature-verified Auto/Wear/Assistant and transport-only notification-listener controllers; reject others; add DHU/AVRCP tests. |
| A-155 | low | §20, §12, §13, §10, §19.14, §19.4 | **Imported .wsbak/.wseq/.wsviz/.wsmix files have no validation spec** — Exported handler activity accepts content URIs from any app, yet §20 defines only an envelope: no size/depth limits, NaN/Inf rejection, range clamping, zip-slip protection or restore confirmation. | Add §20 import validation: off-main-thread parsing capped at preset ≤256 KB, .wsbak ≤64 MB/10k entries, depth ≤32; reject non-finite numbers; clamp to registry ranges, drop unknown keys; data-only visualizers; whitelisted .wsbak paths; previewed, confirmed restores. |
| A-156 | low | §16, §19.13, §5, §19.1 | **No threat model for 'private'; 'vault' framing overpromises an in-app filter** — Reveal is one unauthenticated tap; PRIVATE is only a DB flag: files remain on shared storage, visible to MediaStore and other apps. Adding .nomedia conflicts with TrackForge's default 'Respect .nomedia'. | Add a §16 threat-model paragraph: PRIVATE hides content from brief device borrowers and TrackForge's external surfaces, not from other apps, MediaStore or file access, and doesn't encrypt. Show it in §19.13; specify .nomedia interaction. |
| A-157 | low | §16, §14, §4, §19.7, §9, §11, §17 | **Incognito doesn't specify which persisted writes it suppresses** — §4, §14 and §16 describe incognito differently and 'recents' is undefined. Unsettled: recent searches (on by default), position and practice memory, favorites/ratings, queue persistence, resume context, shortcuts, autoplay, milestones, broadcasts. | Replace the phrase with a §16 table listing each persisted artifact and whether incognito suppresses it; at minimum suppress recent searches and resume/shortcut/autoplay sources. |
| A-158 | low | §19.15, §16 | **Log export lacks redaction rules; crash reporting unaddressed** — Exported logs will contain SAF URIs, paths and titles (including PRIVATE folders), token-bearing HTTP requests and Bluetooth names/MACs; redaction, sharing method and any crash reporter are unspecified. | Add to §19.15: logs never contain secrets; PRIVATE paths and titles become hashed placeholders; export via FileProvider URI with temporary read grant; no third-party crash reporting; native tombstones stay local. |
| A-159 | low | §7, §4, §5, §21.1, §21.3 | **Ranking spec needs unstored data; <30 ms target lacks measurement definition** — FTS4 can't anchor exact/prefix tiers, so short prefixes force Kotlin classification of most rows; play-count sorting lacks a counter column; recursive flag filtering walks every candidate; no measurement is defined. | Amend §4/§7: indexed songs.titleNorm for tiers 1–2 via = and range queries; song_counters table maintained on event writes; materialized folders.effectiveFlags recomputed per subtree; derived display columns; define the latency measurement. |
| A-160 | low | §5, §6, §4, §19.1 | **Library Health rebinds and ignores lack durable storage; rescans regenerate tables** — variants and stem_sets are regenerated each scan with no AUTO/MANUAL source, orphan relPath or ignore table, so rescans drop or duplicate rebinds and resurface ignores. Instrumental root count is contradictory. | Add path-keyed variant_overrides(rootKey, orphanRelPath, targetSongKey, kind) applied after matching, health_ignores(kind, rootKey, relPath) and songs.decodeErrorCode/At. Settle instrumental/stem root cardinality and uniqueness: (songId, type, rootId) or first-by-root-order wins, losers to Health. |
| A-161 | low | §9, §10, §16, §17, §2 | **No state-restoration contract for process death, persisted queue or private reveal** — Unspecified: large-context persistence (50k rows versus seed and cursor), position checkpoint frequency, which modes, loops and timers restore, and what 'app close' means. Persisted revealed PRIVATE tracks may leak on restore. | Add §9.x restoration table (item, persists, where, frequency). Never persist private items, or strip them on unrevealed restore; keep incognito while any are queued; persist context as type/id/seed/cursor; checkpoint every 5–10 s and on pause. |
| A-162 | low | §4, §14, §19.11, §5 | **Stats semantics undefined: threshold edits, EXCL_STATS timing, tag attribution, timezones, heatmap** — Unspecified: whether threshold edits re-evaluate history (daily_stats bakes it in), whether EXCL_STATS applies at write or query time, whether tag edits or deletions rewrite history, and timezone keying. | Owner decides threshold retroactivity, EXCL_STATS timing and snapshot-versus-live tags. Spec daily_stats(dateLocal, songId NOT NULL) plus a separate global table, or compute heatmap/global cards from events; store tzOffset per event. |
| A-163 | low | §5, §21.1, §21.3, §11 | **'≥100 files/s on SAF' undefined; serial full scans likely miss it** — The target names no scan, stage or storage. Quick scans pass, but serial full scans (fd IPC, TagLib over FUSE, DB/FTS inserts, art decoding) likely exceed 10 ms/file on SD/OTG. | Split targets: enumeration+diff ≥2,000 entries/s; full tag read ≥100 files/s on internal storage, a named device, 4 parallel fd workers. Defer art/waveforms outside the target; add a 10k-file benchmark; tolerate ±2 s/exact-hour mtime shifts. |
| A-164 | low | §8.1, §8.3, §21.3, §22.3 | **No deterministic offline render sink, test clock or per-lane taps** — Most §21.3 tests (null tests, gapless cues, stretch honesty, stem sync, trainer) need deterministic captured rendering, but only the real-time Oboe path is specified, so tests are device-only and timing-dependent. | M1 must provide an offline memory/file IAudioSink driving the full graph from an injectable test clock on host and device, with per-lane/per-stage taps and seedable dither; require all §21.3 engine tests headless on host. |
| A-165 | low | §3, §8.4, §10 | **M2 variant switching and Stems UI depend on M3 multi-lane engine** — §8.4 variant switching needs two simultaneous lane sets, but M1 is single-lane; multi-lane arrives in M3. M2's Stems pill and indicator need M3 mixer state; M2 Stems behavior is unstated. | Move N-lane synchronized transport (paused-open, seek, swap) into M1 engine scope; keep mixer UI, profiles and saved mixes in M3. Define M2 Stems as disabled or flat-summed; add M2 criterion: switches preserve position and queue. |
| A-166 | low | §0, §3, §19 | **Single continuous build has no cut line, priorities or gate enforcement** — The team-sized scope (native engine, stems, renderers, ~200 settings) has no estimates, priorities or MVP cut line; §0 forbids omitting settings, M2 bundles ~14 areas, and milestone gating is unstated. | Owner decides: split M2 (M2a search/rules/variants/playlists; M2b tags, lyrics, Auto, widgets, automation, privacy); mark items must-ship or may-slip; state whether work may pass unaccepted milestones; record every acceptance run in build notes. |
| A-167 | low | §7, §21.3, §1 | **'MUST ship in CI' but no CI, test tiers or device matrix** — Undefined: what CI runs, where, how often, milestone 'green', and a device/API matrix. The repo has no CI; validation uses local PowerShell scripts and Espresso was blocked on Android 17. | Add §21.6 CI: per commit JVM, host-native offline-sink tests, lint and license gate; nightly emulator matrix (API 26/30/34/latest) with smoke and privacy suites; per-milestone reference-device perf/soak. Green = all tiers pass on a recorded commit. |
| A-168 | low | §0 | **SHOULD tier never used; status of unkeyed requirements undefined** — SHOULD appears only in its definition and ~13 statements carry MUST; most behavior is unkeyed, so its acceptance status is unclear and the deviation rule applies to nothing. | Owner decision: declare in §0 how unkeyed normative text is classified (e.g. unkeyed = SHOULD) and explicitly tag the items that gate each milestone. |
| A-169 | low | §7, §21.3 | **Golden ranking test is weaker than §7 MUST; fixture unspecified** — The assertion passes with misordered tiers 3–8, wrong tiebreaks, fuzzy above tier 8, or wrong section order. The 15-item fixture isn't enumerated, fuzzy/flag tests lack cases, and no-reindex is untested. | Add an appendix fixture listing every row's fields and play counts (one item per tier, ties, a diacritic variant), exact expected order and sections with full equality, plus tier, tiebreak, fuzzy-below-exact and flag-toggle-without-reindex tests. |
| A-170 | low | §8.5, §21.3, §8.7 | **Stretch position-honesty test covers one ratio with no tolerance** — The test uses one ratio although tempo spans 0.25–2.00× and pitch ±12 semitones with formant preserve; 'stable' lacks tolerance or iteration count; seekbar/lyrics honesty and unstretched metronome clicks are untested. | Parameterize tempo {0.25, 0.5, 0.85, 1.0, 1.5, 2.0}, pitch {−12, 0, +7} and formant preserve on/off; assert source time at each loop wrap within ±N frames over 50 passes; assert metronome spacing matches BPM. |
| A-171 | low | §18.2, §18.3, §18.4, §18.6, §15 Lyrics, §9, §19.8 | **Inconsistent gestures across surfaces; folders lack play/enqueue menu** — Horizontal swipe skips on Now Playing art but stops (undefined) on the mini-player; lyrics on art clash with tap, double-tap, swipe and queue-peek gestures; folders have no play/enqueue menu. | Gesture map: mini-player swipe skips; stop only via notification dismissal or explicit action with Undo; suspend art gestures under lyrics except tap-to-seek; folder long-press opens Play/Shuffle/Queue/Playlist/Rules menu; when double-tap is None, single tap fires immediately. |
| A-172 | low | §5, §6, §8, §10, §15, §17, §18 | **Empty, loading and error states unspecified across library, playback, Auto, online** — No empty states (no roots, empty playlist, no search results), loading states (mid-scan, waveform generation, art, stems) or playback errors (decode failure, moved file, revoked SAF) are defined. | Add a §18 screen × empty/loading/error matrix. Stop after N playback failures with a Library Health snackbar; auto-skip stops after one pass; waveform placeholder; online errors name provider with Retry; Undo snackbars. |
| A-173 | low | §1 pillar 6, §14, §18.1, §18.3, §19.11 | **Stats pillar, recap cards and milestones lack navigation and delivery surfaces** — Only per-song stats are reachable, via long-press. M4 dashboards, analytics, tempo chart and discovery feed have no destination; recap card placement and milestone notification channel/permission are undefined. | Choose an entry point: toolbar/overflow destination or a fifth primary destination. Notify on recap generation and keep a persistent Stats card with Share/Save. Give milestones a dedicated channel; request POST_NOTIFICATIONS in context. |
| A-174 | low | §18.2, §18.3, §4 playlists, §20 | **No playlist detail screen and no multi-select in browse lists** — Playlists is a primary destination but its screen (rename, delete, reorder, remove, add, duplicate, m3u8 export, missing-file rows) is unspecified. No list supports multi-select bulk actions; the build invented one. | Add a §18.2 playlist page: Play/Shuffle/Add songs header, Rename/Duplicate/Export/confirmed Delete overflow, drag-reorder, swipe-remove with Undo, greyed missing items with Locate. Add multi-select bulk actions; owner decides long-press trigger. |
| A-175 | low | §1 pillars 1–2, §10, §18.3, §18.4, §19.8 | **Variant availability invisible in browse lists, noisy on Now Playing** — The Main/Inst/Stems pill always shows, so most songs display disabled segments; near-identical dot glyphs mean unavailable versus fallback. Browse rows lack variant markers and filters. | Collapse the pill to a compact chip for variant-less songs. Label fallback in text. Add INST/STEMS row glyphs under the format-badges toggle, plus Has stems/Has instrumental filter chips in Songs and Search. |
| A-176 | low | §18, §18.1 sort options, §7 | **No localization or RTL policy for the media UI** — The plan omits string resources, RTL layout (transport, seekbars, waveform, loop handles and EQ axis must stay left-to-right) and locale-aware sorting for lists, fast-scroll index and search. | State that all UI strings live in resources and RTL is supported, exempting transport, timelines and the EQ axis from mirroring. Use ICU collation for the device locale in alphabetical sorts and fast-scroll index. |
| A-177 | low | §2, §5, §8.8, §15, §4 tag_backups, §21.4 M1/M2 | **TagLib not vendored; interim extractor leaves tag features unmet, undocumented** — The MediaMetadataRetriever extractor never sets ReplayGain/R128/peaks (Smart RG inert), comments, tech fields or lyrics, and cannot read embedded FLAC cuesheets (an M1 MUST). TagEditor saves only to Room. | Log the interim extractor and DB-only tag editor in build notes with an exit criterion. Vendor TagLib 2 per §2, or amend §2/§5 to allow FFmpeg-side parsing. Meanwhile hide/relabel tag-editor save; stop claiming M1-complete. |
| A-178 | low | §9, §19.3 | **Play Next semantics ambiguous in plan; 'Immediately next' option is dead** — §9 says 'after the last Play-Next item', permitting the bug the audit fixed (QueueRepository inserts after the current item's pending block). §19.3's 'Immediately next' option has no consumer. | Amend §9: Play Next inserts after the current item and its pending Play-Next items, in request order; with no current item, at the front. Wire up or remove 'Immediately next'. |
| A-179 | low | §0, §22.3, §8.6 | **No IAudioSink output seam; engine inherits Oboe callback directly** — §0 requires DEFERRED features' interfaces now, but Engine::Impl subclasses oboe::AudioStreamDataCallback with no output abstraction. Smart-playlist rule schema and MIDI lane hook are also missing; no build note records this. | Introduce an IAudioSink boundary now with Oboe as the first implementation, as part of M1 completion, or amend §0/§22.3 to drop the 'interfaces now' rule for USB and record it in build notes. |
| A-180 | low | §21.2, §8.3 | **Engine maintenance thread polls every 1 ms for process lifetime** — Maintain() loops sleep_for(1 ms) from construction to shutdown, even while paused or idle, conflicting with §21.2 battery rules. Verification deferred power work; no build note or follow-up exists. | Log as a known deviation in build notes. Replace polling with a condition variable or eventfd signalled when retirement is pending. Add a §21.2 acceptance check: no periodic engine wakeups while paused. |
| A-181 | low | §15, §19.10 | **MusicBrainz/LRCLIB User-Agent uses placeholder contact, failing §15 MUST** — Both clients hard-code 'TrackForge/0.1.0 (trackforge@local)': the contact is unreachable, and the duplicated version literal doesn't follow versionName ('0.1.0-m1'). | Define the UA once from BuildConfig plus a project contact URL or mailbox (not a personal one). Record it in build notes and add a unit test asserting the format. |
| A-182 | low | §0, §4 Settings registry, §19 | **Many unbuilt settings render as live controls; no 'unavailable' state** — SettingsScreen gates only actions, editors and folder pickers. About 91 of 187 registry keys lack consumers; toggles like ui.theme, audio.resamplerQuality and variants.soloMode look live but do nothing. | Amend §0/§4: add a registry availability field (available/planned(milestone)/deferred), rendered disabled with milestone, gating every control type. Add a test failing when an available key lacks a consumer; track gaps in build notes. |
| A-183 | low | §8.1, §9, §21.1 | **Crossfade duplicates the whole bus, including shared linear stages** — EQ, reverb, isolation, width, balance, mono and master are linear with shared parameters, yet crossfade duplicates them, doubling 16-band EQ and Dattorro reverb work. Only lanes→trim→RG→stretch is per-song. | Amend §8.1: duplicate only the per-song front end (lanes→trim→RG/preamp→stretch/pitch), summed equal-power into one shared EQ-through-dither chain. Add a crossfade-overlap scenario to §21.1. |
| A-184 | low | §8.6, §19.4, §8.3, §8.1, §21.1, §21.2 | **'Auto' performance mode and buffer size undefined; build hard-codes LowLatency** — §19.4 defaults both to Auto without defining it. The engine hard-codes LowLatency, causing small bursts, frequent wakeups and no deep buffer during screen-off playback, straining the callback budget. | Define in §8.6: Auto = PowerSaving normally, LowLatency only while metronome, count-in or tap tempo is active, switched at pause/seek boundaries; buffer 2× burst or framework default. Move FFT/RMS off-callback, disabled when unseen. |
| A-185 | low | §8.1, §8.3, §8.4, §10, §21.1 | **Stem lanes decode and resample muted stems, one resampler per lane** — Lane gain applies after full decode and per-lane soxr with one thread per lane, so muted stems still cost decode, resample and mix, and same-rate stems run N resamplers. | Amend §8.1/§8.3: group lanes by source rate, apply gain and sum before one resample per group. Zero-gain lanes skip resample/mix. Use a fill-scheduled decode pool; compute stem RMS only when mixer visible. |
| A-186 | low | §8.8, §5, §11, §19.4, §4 | **Opportunity: background loudness analysis to fill missing ReplayGain** — Smart RG relies entirely on tags; untagged files use a fixed preamp, causing loudness jumps in mixed libraries and leaving clip protection without peak data. | Ratify local EBU R128 analysis (libebur128, MIT) as charging/idle WorkManager work computing track/album gain and true peak, stored with a TAG/ANALYZED source marker; tags win. Share decode with waveform generation. |
| A-187 | low | §8.7, §11, §4 practice_state, §22.1, §19.6 | **Opportunity: estimate BPM, downbeat and key to pre-fill practice state** — BPM and downbeat come only from tap tempo, so metronome, count-in and speed trainer are unusable until the user taps. The scanner ignores BPM and key tags. | Read TBPM/TKEY/INITIALKEY tags; otherwise run local beat tracking and chroma key estimation when practice opens, preferring the drums stem. Store as overridable suggestions; show key beside pitch. Implement in-house, avoiding §2-banned GPL/AGPL libraries. |
| A-188 | low | §8.5, §8.7, §11, §19.6, §2 | **Source-time position lacks PlaybackParameters, discontinuity, count-in and remote-speed rules** — Controllers extrapolate position from speed, but the plan doesn't require publishing tempo as PlaybackParameters, discontinuities at loop wraps, a count-in transport state, periodic republish, or remote setPlaybackSpeed policy. | Add to §8.5: publish PlaybackParameters (speed=tempo, pitch from semitones/cents) on every change; report discontinuities at loop wraps and count-in end; freeze position during count-in; republish every 5 s when tempo≠1; define remote setPlaybackSpeed policy. |
| A-189 | low | §9, §18.4, §19.3, §17 | **Four shuffle modes and repeat aren't mapped to Media3 shuffle/repeat commands** — Media3 exposes boolean shuffle, ShuffleOrder and OFF/ONE/ALL repeat, used by car, Auto and Wear. The plan doesn't decide shuffle implementation, shuffle-off behavior, or which mode remote shuffle applies. | Add to §9.1: shuffleModeEnabled = shuffle≠off; Kotlin owns play order (owner may choose ShuffleOrder). Remote shuffle-on applies the §19.3 default mode, keeping Play Next items; off restores context order. Map repeat OFF/ONE/ALL to off/one/queue. |
| A-190 | low | §9, §8.3, §19.3, §10, §19.12 | **Crossfade trigger ignores skip origin; manual crossfade lacks on-demand incoming lane** — Skips arrive from UI, queue, notification, AVRCP, headset, Auto/Wear, auto-skip and timers, but 'manual skip' is undefined. Mid-track manual crossfades need on-demand target opening the preparer doesn't provide. | Amend §9: manual skip is any user-originated next/previous/queue jump from any surface; automatic skips hard-cut. Owner decides Previous handling. Open the target on demand, fade once 300 ms buffered, else hard-cut after 500 ms. |
| A-191 | low | §8.4, §10, §14, §1 | **Variant/stem swap visibility to Media3, broadcasts and scrobblers is undefined** — Swaps change the playing file and usually duration, but the plan doesn't fix uid/mediaId/URI, published duration, discontinuity reporting, or forbid item transitions, broadcasts and new play events. | Add to §8.4: swaps are session-invisible except the §10 badge; canonical uid, mediaId and metadata stay; owner picks published duration; no item transition, broadcast, playing_now or play_events row. Extend the §21.3 swap test. |
| A-192 | low | §18.7, §19.8, §9, §17, §19.12, §11 | **Notification slots lack session-command contract; variant cycle could reach Auto/Wear** — Android 13+ and Auto/Wear render session custom actions, but the plan omits SessionCommand ids, per-controller exposure, state-bearing icons and labels, and availability conditions. | Add §18.7.1: ids JUMP_BACK, FAVORITE_TOGGLE (stateful icon), VARIANT_CYCLE; enable variant cycle only with another variant, favorite only with a current item. Phone gets configured slots; owner decides Auto (exclude variant cycle) and Wear. |
| A-193 | low | §2, §8.3, §9 | **No ordering or serialization rule for concurrent transport commands** — Commands arrive concurrently from Media3, UI, headset, timers, trainer and engine transitions, with no single ordered executor or precedence, e.g. next during crossfade adoption or variant swap. | Add to §9.1: one single-threaded FIFO actor handles transport mutations and engine events; Media3 handlers return futures completing on publish; user commands override inaudible automatic transitions. Test: 5 nexts in 50 ms advance 5. |
| A-194 | low | §9, §19.3, §5, §11, §8.3 | **Long-track memory lacks unit, trigger, precedence and clearing rules** — Unclear whether cue children use file or child duration and keys; whether restore happens on gapless or shuffle advance (breaking gapless albums); precedence versus resume and loops; when to clear. | Amend §9: use the item's playable duration; key by songId in source time; restore only on explicit start, never automatic advance; precedence resume-on-launch, then long-track memory, then loop A; clear on natural end. |
| A-195 | low | §9, §17, §7, §19.3 | **Remote play requests from Auto, voice and AVRCP lack §9 context mapping** — The plan doesn't say what context Media3 remote play requests create: browse-tap context, voice search tiers and hit count, explicit queue replace/keep, remote Tap action, or stats contextType. | Add to §17: remote plays use the browse node's parent as context from the requested item; owner decides queue replacement (recommend replace); ignore Tap action; voice plays top N hits in §7 order. |
| A-196 | low | §1 Targets, §2, §21.1, §21.4 | **No target ABIs named; build ships four, budget ABI undefined** — minSdk 26 admits 32-bit and x86 devices; the build ships arm64-v8a, armeabi-v7a, x86_64 and x86. The plan names no ABI list, §21.1 budget ABI, or reduced tier for weak ABIs. | Owner decides, §2 records: ship arm64-v8a plus x86_64, drop x86, keep armeabi-v7a only with a reduced tier; §21.1 budgets apply to arm64-v8a release builds; 32-bit caps and test device if kept. |
| A-197 | low | Appendix B, §2, §8.2, §21.1 | **FFmpeg asm disabled on all ABIs; only 32-bit x86 needs it** — Appendix B has no asm/NEON policy. The build script disables asm for every ABI, though aarch64 asm is PIC-capable; the manual link lacks -Bsymbolic and a version script. | Enable asm on arm64, armv7 and x86_64; disable only on x86 or drop it. Link with -Bsymbolic plus version script, CI-check no TEXTREL, and benchmark per-codec decode speed on arm64. |
| A-198 | low | §2, §8.2, Appendix B | **No native debug-symbol policy; FFmpeg crashes cannot be symbolicated** — libffmpeg.so lacks a GNU build ID, FFmpeg and soxr are stripped in place with no unstripped copies kept, and no module sets debugSymbolLevel. | Require a build ID on every .so, compile prebuilts with -g, archive unstripped copies per versionCode keyed by build ID, set debugSymbolLevel SYMBOL_TABLE or FULL, and CI-check both. |
| A-199 | low | §2, §15, §22.2 | **No shared-STL contract for separately linked C++ libraries** — §2 requires several separately linked C++ libraries (engine, Oboe, TagLib 2) that must share one libc++_shared; nothing enforces it, and it works today only because TagLib isn't built. | All C++ code, TagLib included, uses c++_shared from the pinned NDK; package exactly one libc++_shared; no exceptions cross C-API/JNI boundaries; CI checks NEEDED entries and stray std:: symbols. |
| A-200 | low | §8.5, §12, §21.1, §2 | **No compiler/SIMD policy for DSP; debug builds compile engine at -O0** — Engine and header-only signalsmith code take default flags (-O0 in debug); the stretch uses a generic FFT, not the vendored pffft; optimization, vectorization, fast-math and denormal policy are unstated. | Compile engine and DSP at -O2/-O3 in every variant; measure budgets on release only; benchmark and choose the stretch FFT backend (e.g. pffft NEON); set a denormal policy; forbid -ffast-math on bit-exact paths. |
| A-201 | low | §2, §8.6, §17 | **Media3 adapter volume contract unspecified; volume keys may drive wrong control** — The plan doesn't define the adapter's DeviceInfo (local or remote), AudioAttributes, or which player-gain and device-volume commands are advertised, so keys and controllers may act unpredictably. | Specify PLAYBACK_TYPE_LOCAL, USAGE_MEDIA/CONTENT_TYPE_MUSIC matching the AAudio stream; device-volume commands delegate to STREAM_MUSIC or aren't advertised; COMMAND_SET_VOLUME is unadvertised or mapped to output gain; add instrumentation test. |
| A-202 | low | §8.1, §9, §19.3, §19.12, §8.7, §11 | **Duck, sleep fade and master volume lack a post-metronome gain point** — §8.1 has no stage for duck, sleep-timer fade or transport ramps; the only candidate, master volume, precedes the metronome sum, so clicks stay full level while music ducks or fades. | Define one output gain (master x duck x sleep fade x transport ramp) applied after crossfade and metronome sums, before the limiter; state any click exemption explicitly; test duck lowers music and click equally. |
| A-203 | low | §8.1, §8.8, §19.4, §12 | **Master volume before limiter makes limiting volume-dependent; range undefined** — With up to +18 dB EQ and +15 dB preamp/trim upstream, limiter gain reduction and tonal balance change with where and how loud volume is set; the plan doesn't specify. | Ratify master volume as attenuation-only (≤0 dB); manage headroom upstream, e.g. default-on EQ auto-preamp; keep the limiter ceiling absolute and independent of platform volume; test gain reduction at 0 and -20 dB. |
| A-204 | low | §8.1, §8.6, §19.4, §17 | **Engine attenuation before 16-bit output loses resolution; platform volume not preferred** — Digital attenuation before 16-bit quantization costs about one bit per 6 dB against the dither floor (~11 bits at -30 dB); the plan never prefers platform or hardware volume. | Amend §8.6: engine gain is unity in steady state, with loudness from platform, AVRCP or USB DAC; engine attenuation only for transient gains; Auto bit depth picks float32 when any gain/DSP active. |
| A-205 | low | §8.8, §11, §12, §10, §4 output_profiles, §17, §19.4, §19.12 | **No hearing-safety position for large pre-limiter gains or volume presets** — Trim, preamps, EQ and stem faders stack large positive gain into a loudness-maximising limiter invisible to EU safe-volume checks; nothing caps it or stops presets undoing system safety reductions. | Warn once or cap when pre-limiter gain exceeds ~+12 dB on headphone routes; route volume presets through AudioManager, never exceeding post-safety levels; never use engine gain to bypass limits; bound rgPreampOffset and EQ preamp. |
| A-206 | low | §5 art thumbnail extraction, §18.2 Artist/Album headers, album grid, §18.4 Art zone / immersive, §18.6 Mini-player, §18.7 Notification, §13 art-derived palette, §19.8 grid columns | **No art size tiers, decode downsampling or pager/gapless art preloading** — The plan names one thumbnail size, but surfaces range from ~40 dp rows to full-screen immersive art; nothing covers decode downsampling or preloading for the pager and gapless transitions. | Cache tier S (~128 px) and tier M (~512 px); decode tier L on demand at view size (≤1500 px), keeping current and next only; use target-size decoding; prefetch next-track art with gapless preparation. |
| A-207 | low | §18.2 Artist page / Album page, §19.8 Per-tab grid columns, §4 songs.artSource, §5 Compilation rule | **No rule for which art represents album and artist tiles/headers** — Art is resolved per song only; album and artist views need one image, but nothing picks among differing track art, and artist art has no source. | Album art: folder image if present, else most common track artKey (ties to lowest disc/track). Artist art: artist-folder image, else earliest album or 2×2 mosaic (owner decides). Store chosen artKey on row. |
| A-208 | low | §4 songs / variants / stem_sets, §5 Cue support, §6 Non-matches, §10, §18.4, §5 Library Health 'songs with no art' | **Art identity for instrumental variants, stem sets and cue children unspecified** — Only songs carry artSource; variants and stem_sets have none. The plan doesn't say which art surfaces show in Inst/Stems mode, whether fallback occurs, or how cue children resolve art. | Always show the canonical song's art; variants and stem files never resolve art, stem-folder images ignored; owner decides instrumental fallback; cue children inherit source-file art; Library Health counts once per source. |
| A-209 | low | §18.8 Theming, §19.8 Material You dynamic color / Accent from album art, §13 palette (art-derived) | **Accent-from-art and art-derived palette lack precedence, scope, extraction and caching rules** — Wallpaper vs art precedence and theming scope are unstated; per-track whole-app re-theming flashes; extraction thread, size, caching, sharing with §13 and contrast guarantees are unspecified. | Art accent overrides dynamic color; owner sets scope (Now Playing/mini-player recommended). Extract seed off-thread from tier-S thumbnail, cache with art, reuse for §13; use M3 tonal palettes; animate and debounce changes. |
| A-210 | low | §2 Platform & stack, §21.1 cold start, §21.3 instrumentation smoke | **No R8, JNI keep-rule, Baseline Profile or minified-build testing policy** — The Compose-plus-JNI stack has no rule on R8 full mode, keep rules for C++ callbacks, Baseline/Startup Profiles, or running smoke tests and benchmarks on the minified release. | Use R8 with targeted keep rules (native methods, @Keep JNI callbacks); add a :baselineprofile module covering startup, browsing and Now Playing, regenerated per release; run macrobenchmarks and smoke on a minified benchmark variant. |
| A-211 | low | §12, §19.5, §4, §20, §0 | **Custom reverb preset semantics undefined; no user presets or interchange format** — The schema implies user reverb presets, but §19.5 offers no save, rename, delete, import or export, and Custom slot, built-in editing and bound-profile behavior are undefined. | Built-ins are read-only; edits create an unbindable Custom state; 'Save as' makes named, bindable user presets; deleting a bound preset sets reverb Off. Add a reverb presets editor row and decide interchange format. |
| A-212 | low | §8.6, §8.3, §8.4, §8.5, §8.8, §12, §19.4 | **No protocol for bus DSP state when engine sample rate changes** — Gapless reopens, route rebuilds, profile overrides and settings changes can change the engine rate, but reverb, stretch, limiter and resampler state are rate-specific and stretch reconfiguration allocates. | Add §8.6.1: build the new-rate bus off the audio thread (or preallocate at the cap); flush stretch, drain limiter and ramp out over 5 ms; decide the reverb tail policy. |
| A-213 | low | §8.6, §19.4, §8.3, §8.2 | **No maximum engine rate to size rate-dependent buffers against** — Match-source follows the file, so DXD 352.8/384 kHz sources could run the bus above 192 kHz, yet never-allocate callbacks need every rate-dependent buffer sized for a known maximum. | Cap the engine rate at 192 kHz (decision); resample higher sources via lane soxr to the highest supported rate ≤ the cap; preallocate buffers for the cap; state it in §19.4; test 352.8 kHz FLAC. |
| A-214 | low | §8.1, §9, §19.3 | **Bus lifecycle undefined for skips, crossfades, reverb tails and bus reuse** — The plan doesn't say when the outgoing bus is torn down, whether its reverb tail is cut, whether it's cleared before reuse, or how seek/skip mid-fade behaves. | Release a bus at fade zero and clear it off-thread or swap in a pre-cleared spare; decide the tail policy; skip/seek mid-fade fades outgoing in 5 ms; hard skips ramp 3 ms and flush state. |
| A-215 | low | §9, §8.3, §17, §18.6, §21.2 | **Pause, resume and stop have no ramp or reverb-tail rule** — Only the sleep timer fades; pausing or stopping mid-waveform clicks, AAudio pause freezes stretch, limiter and reverb state for later resume, and the reverb tail's fate is undecided. | Ramp output to silence over 10 ms before pause or stop, and up over 10 ms on resume; decide the reverb-on-pause policy; stop clears bus state; test with a full-scale 1 kHz sine. |
| A-216 | low | §8.3, §12, §8.8, §19.4, §19.5 | **Stage toggles, preset swaps and EQ structure edits lack smoothing rules** — Smoothing covers continuous coefficient changes only; EQ on/off and A/B, band type changes or add/remove, reverb toggles and pre-delay changes can click or pass through unstable filters. | Crossfade old and new preallocated paths over 20 ms for structural changes; latency-match bypasses; reverb-off mutes input and runs until tail below -90 dBFS; reverb-on starts cleared; crossfade pre-delay changes. |
| A-217 | low | §8.5, §8.3, §19.4 | **signalsmith-stretch config unspecified; default preset concentrates FFT work in one callback** — No preset, block/interval size or splitComputation choice is made; presetDefault leaves splitComputation off, so each 30 ms interval's STFT lands in one callback, costing many times average. | Set stretch sizes in seconds per engine rate (presetDefault or presetCheaper values) with splitComputation on, or run it on a worker thread; configure off the audio thread; test worst-case callback at 192 kHz. |
| A-218 | low | §8.8, §8.1, §8.6, §19.4 | **Limiter detects sample peaks only; inter-sample peaks clip after downstream resampling** — The limiter has no true-peak detection and unspecified timing; Android mixer resampling or Bluetooth encoding can reconstruct inter-sample peaks above 0 dBFS from −0.5 dBFS sample-peak audio. | Decide: true-peak detection with ≥4× oversampling (BS.1770), ceiling −1.0 dBTP, 5 ms lookahead, release 50–200 ms, all in ms per engine rate and sized for the cap; test fs/4 sine at 45° phase. |
| A-219 | low | §8.3, §12, §21.1 | **No denormal or flush-to-zero rule for decaying recursive stages** — Reverb tanks, low-frequency high-Q biquads and limiter envelopes decay to subnormals during silence, which is much slower on x86 CI emulators without FTZ/DAZ; the plan never enables flush-to-zero. | Enable flush-to-zero on the audio thread at stream start (FPCR.FZ on AArch64, FTZ/DAZ on x86); optionally inject tiny DC/noise; test CPU during 30 s silence after reverb stays within 10% of music. |
| A-220 | low | §4 songs, §15 Tag editor, §18.1 Albums sort by year, §18.2 Album page disc groupings, §22.1 year field | **Track/disc numbering, date formats, discTotal and album track order undefined** — ID3, Vorbis and MP4 encode track/disc n/N and dates differently; §4 has one year, no discTotal or original date, and the editor drops totals and full dates. | Add discTotal, raw releaseDate, derived year and originalYear; parse number/total from 'n/N', total fields and MP4 pairs, null for non-numeric or 0; order albums by disc, track (nulls last), then natural-sort filename. |
| A-221 | low | §15 Providers, §15 Tag editor Fetch, §4 songs, §14 ListenBrainz, §0 build data model now | **CAA needs release MBIDs, but MusicBrainz/Discogs IDs are never read or stored** — The schema has no MusicBrainz or Discogs IDs, though Picard-tagged files carry them; the plan never says whether they're read, stored, used for Fetch, or written back. | Add nullable MusicBrainz recording/track/release/release-group/artist IDs and discogsReleaseId; read standard Picard keys; Fetch and CAA use mbReleaseId (release-group fallback); store applied IDs; send MBIDs to ListenBrainz; owner decides editor display and write-back. |
| A-222 | low | §15 Lyrics, §4 lyrics, §5 Cue support, §19.10 Save fetched lyrics as .lrc sidecar | **Lyrics sidecar naming, cue-child sidecars, LRC syntax and offsets undefined** — .lrc naming/matching, cue-child sidecars (one file, many tracks), multi-timestamp LRC syntax, [offset:] versus offsetMs, embedded synced formats and unsynced-text storage are all unspecified. | Add 'Lyrics files' to §15: '<basename>.lrc' matched case-insensitively, .txt as unsynced; cue children use '<image>.<NN>.lrc' or album .lrc sliced by cueStart/End; each timestamp its own entry, stable-sorted; [offset:] per LRC convention. |
| A-223 | low | §5 Scan pipeline, §6 normalize, §5 Compilation rule, §14 distinct artists/albums, §7 tier 1/4 | **Stored tag values never normalized (NFC, trimming, control characters, empties)** — Only relPath is normalized. Raw tags arrive NFD or NFC with NULs, padding, BOMs and empty-means-absent strings; no cleaning or comparison key is defined for grouping, compilation, counts, tier equality. | §5: on read, NFC-normalize, strip NUL/control/BOM, trim, collapse whitespace; empty becomes null. Equality keys = NFC plus casefold (diacritic fold for search only). Store/display normalized values; write-back keeps user text unchanged. |
| A-224 | low | §4 practice_state.bpm, §11 Metronome/Tap tempo, §22.1 bpm field | **BPM tag never read, so unpractised songs have no BPM** — BPM lives only in practice_state via tap tempo; existing BPM tags (TBPM, Vorbis BPM, MP4 tmpo) are ignored, and §22.1's smart-playlist 'bpm' field has no defined source. | §5: read the BPM tag into nullable songs.tagBpm. §11: practice_state.bpm seeds from tagBpm; tap tempo overrides. §22.1: 'bpm' = practice_state.bpm if set, else tagBpm. |
| A-225 | nit | §12, §8.6, §12 Parametric EQ | **EQ band range exceeds Nyquist; high-rate filter numerics unspecified** — 24 kHz bands exceed Nyquist at 44.1 kHz and hit it at 48 kHz with no clamp; bilinear cramping misshapes AutoEq treble; float32 TDF-II low-frequency/high-rate precision unaddressed. | Amend §12: clamp band centres to ≤0.45 × engine rate and flag clamped bands. Use Nyquist-matched or SVF/ZDF designs, float64 state for sub-40 Hz bands at ≥88.2 kHz; add ±0.1 dB response test. |
| A-226 | nit | §5 Cue support, §9, §19.3 | **Cue-child crossfade exemption: absolute in §5, toggle in §9/§19.3** — §5 always exempts cue children from crossfade, but §9 and §19.3 make it a toggle; with the toggle off, either §5 is violated or the toggle label is wrong. | Pick one: make the cue exemption unconditional and rename the toggle 'Skip crossfade on gapless album continuations', or amend §5 so the exemption depends on the toggle. |
| A-227 | nit | §4 daily_stats, §14 Dashboards, §19.11 | **daily_stats schema cannot serve the §14 dashboards** — daily_stats lacks hour of day, variantMode, skip position, first-play dates and practice minutes needed by §14; editing the count threshold leaves stored plays inconsistent without recomputation. | Add hour-of-week and variantMode dimensions (or an hourly rollup) and per-song firstPlayedAt; state that changing the threshold triggers a full rollup rebuild from play_events. |
| A-228 | nit | §9, §19.3, §18.6, §18.4 | **Queue and transport terms undefined (Play only, Play-Next, resume, Previous)** — 'Play only', Play-Next chain reset, auto-continue re-entry, persistent-queue toggle versus §9 and Resume on launch, long-track memory, Previous restart threshold and swipe-away stop are unstated. | Add a short definitions table to §9 covering each term and setting combination. |
| A-229 | nit | §13 Performance, §21.1, §1 Targets (minSdk 26) | **Visualizer assumes API 29 thermal status, float targets, untestable FPS goal** — Thermal status API is 29+ but minSdk is 26; float render targets need extensions, RGBA8 feedback bands; ES 3.0 lacks compute, particles uncapped; FPS acceptance names no device. | Use a frame-time governor below API 29; gate float targets on extensions with RGBA8 plus dither fallback; cap particles per GPU tier; tie FPS acceptance to the §21.1 reference device or adaptive resolution scale. |
| A-230 | nit | §17, §20, §14, §13, §1 | **Exported entry points and outgoing file shares lack input/exposure rules** — The unpermissioned exported SHORTCUT action lets any app start playback, a de facto command API; untrusted extras, private content and URIs are unaddressed, and outgoing shares lack FileProvider scoping. | §17/§20: accept only enumerated actions/IDs, validate extras, never accept media URIs or resolve PRIVATE content; build shortcuts with the app's own component, non-exported where possible; share via cache-scoped FileProvider with temporary read grants. |
| A-231 | nit | §4, §10, §20 | **Saved-mix per-stem key unspecified; mixes break on rescan or alias edits** — Mix JSON could key by stems.id (changes on rescan), canonicalName (collisions, re-keyed by alias edits) or rawName; unspecified, so mixes and .wsmix exports aren't stable or portable. | Key per-stem mix entries by normalized rawName (casefolded, NFC); use canonicalName only for profile rules. Document in §4 and the .wsmix payload schema. |
| A-232 | nit | §18.6, §18.7, §10 | **Notification, widget and mini-player behaviour gaps** — Unspecified: stop's effect on queue and notification, swiping paused notifications, widget tap targets, empty widget state, widget variant badge, and feedback when the variant-cycle slot changes mode. | Add a table: Stop pauses, dismisses notification, keeps queue; paused notification dismissable; widget art opens NP, queue rows jump; empty widget links 'Pick music folder'; widgets show badge; variant-slot icon reflects mode. |
| A-233 | nit | §5 Library Health, §6, §10 Stem registry, §15 Tag editor, §11 | **Opportunity: ranked Library Health suggestions for rebinds, suffixes, aliases, tags** — Opportunity: orphan instrumentals/stem sets, unknown stem names and inconsistent tags are fixed manually one at a time, weakening the variant-native pillar for irregularly named libraries. | Local first: rank candidate mains for orphans by normKey token similarity, duration (±1 s) and waveform-envelope correlation; propose suffix additions, stem aliases and tag fixes from repeated patterns; optional user-initiated LLM pass. |
| A-234 | nit | §12, §17, §19.4, §19.5, §15 | **Opportunity: suggest AutoEq headphone preset when a new output profile appears** — Opportunity: the parser and per-device binding already exist, but users must find and import the right AutoEq file for each headphone themselves. | On new BT/USB/wired profile, match device name against a bundled AutoEq index and offer the preset; check dataset license; LLM only for user-initiated fuzzy mapping; never auto-apply; re-ratify under §0. |
| A-235 | nit | §11, §19.6, §18.4, §18.7, §9 | **Jump-back undefined at boundaries, loops, under stretch and from remote surfaces** — Undefined: crossing into the previous item near track start (gapless/cue), loop interaction, source versus wall time under stretch, count-in re-arm, and paused remote/headset invocations. | Amend §11: subtract N s source time, clamp at current item start (cue region start), never cross items; clamp to A in loops; never trigger count-in; seek only when paused; expose as Media3 seekBack. |
| A-236 | nit | §19.4, §19.12, §18.4, §18.6, §18.7, §19.8 | **Volume shown only in profile/device editors; Now Playing shows no attenuation** — User-facing volume exists only in §19.4 and §19.12 editors, with no unit or range; Now Playing, mini-player, notification and tech readout never show duck, master or engine attenuation. | After ownership is ratified: engine volume gets a tech-readout token ('Vol -6 dB') and dB display; platform volume shows percent with 'use current volume' capture. Give type, unit and range in §19.4/§19.12. |
| A-237 | nit | §22.3, §0, §8.1, §8.6 | **Bit-perfect USB path has no volume design; M1 volume choice affects it** — Passthrough needs a unity chain: engine volume breaks bit-perfect below maximum, and mixer bypass leaves no platform volume; neither DAC hardware volume nor engine-gain fallback is designed. | Add to §22.3: passthrough uses the DAC's hardware volume control when present, otherwise offers a fixed output level and tells the user; IAudioSink exposes a volume capability (hardware, platform, none) for gain policy. |

## Plan drift (plan stale vs. later decisions)

Items found by the drift lens (plan text no longer matches what the repo decided later): A-010 (high) Undocumented MAIN-root matcher heuristics break §6; A-011 (medium) FTS remove_diacritics=2 unavailable in framework SQLite at minSdk 26-29; A-012 (medium) Private track metadata on system media surfaces: contradictory redaction policy; A-013 (medium) Four-destination nav in §18.1 contradicts six-tab model elsewhere; A-020 (medium) No DB schema migration policy or tests in plan; A-026 (medium) 'Listened', skip, completed counting definitions undefined; A-034 (medium) No build-notes or deviation log; A-070 (medium) Ratified plan edited in place without versioning; A-097 (low) 'Rename = one constants file' claim is false; A-098 (low) §4 data model omits entities and state features need; A-099 (low) Stem silence audit lacks milestone, trigger, and §19 settings; A-102 (low) Citations to nonexistent sections such as §31; A-104 (low) Plan §19 settings IA contradicts approved build changes; A-109 (low) Single instrumental/stems root pickers vs multiple typed roots; A-111 (low) targetSdk policy undefined; build pinned below current; A-177 (low) TagLib never vendored; interim extractor undocumented; A-178 (low) Play Next semantics redefined; option dead; A-179 (low) No IAudioSink output seam despite DEFERRED rule; A-180 (low) Engine maintenance thread polls every 1 ms; A-181 (low) MusicBrainz User-Agent contact is a placeholder; A-182 (low) Unbuilt settings render as live controls.

## Owner-rule alignment & optional opportunities

From the owner-alignment lens. Any new feature or setting here needs re-ratification under §0: A-001 (high) Performance budgets unmeasurable and gate no milestone; A-011 (medium) FTS remove_diacritics=2 unavailable in framework SQLite at minSdk 26-29; A-016 (medium) API secrets in plaintext settings leak to exports and backups; A-019 (medium) 'Match source' output ignores Android mixer resampling reality; A-121 (low) Room settings KV table-wide invalidation needs cache layer; A-183 (low) Crossfade duplicates linear DSP stages; A-184 (low) AAudio 'Auto' performance mode and buffer undefined; A-185 (low) Stem lanes process muted stems wastefully; A-186 (low) Opportunity: background loudness analysis for missing RG; A-187 (low) Opportunity: BPM, downbeat, key estimation; A-233 (nit) Opportunity: ranked Library Health suggestions; A-234 (nit) Opportunity: suggest headphone EQ for new output profile.

## Refuted claims (14)

- `audio-engine-rg-in-variant-modes` Which ReplayGain applies in Instrumental and Stems modes is undefined, so level jumps on variant switch — COVERAGE: The rule isn't stated in one sentence, but the plan's structure already fixes it to the finding's own option (a). (1) §8.1's lane chain is "demux → decode → planar float32 → soxr resample → lane gain". No lane 
- `audio-engine-dop-path-precluded` The M1 lane design (decode-to-float everywhere) does preclude the DoP/integer passthrough backend that §22.3 says must not be precluded — The plan already covers this. §0 defines DEFERRED as "build the data model and interfaces for it now, the feature later". §22.3 states the constraint outright and names DoP, so anyone building the M1 sink is told it must
- `audio-engine-duck-level-android` A user-set duck level requires opting out of system auto-ducking and adding an engine duck stage — COVERAGE: The finding is right that the plan says nothing about AudioFocusRequest flags or a dedicated duck stage. §9 gives "duck (default, level −12 dB)", §19.12 has the Duck level slider, and the §8.1 bus has no "duck"
- `licensing-online-deferred-deps` Licensing for deferred modules is incomplete: libusb, FluidSynth's dependencies and the 'default' soundfont — I read the whole plan. Licensing comes up in only two places: §2 line 41 and Appendix B. Each part of the finding fails one of the three checks.  (1) COVERAGE. §2 already has a blanket rule: "All LGPL components ship as 
- `security-privacy-bt-mac-pii-permissions` Bluetooth MAC addresses are stored and exported as stats keys, and the plan has no permissions inventory (BLUETOOTH_CONNECT on API 31+) — COVERAGE: The plan has no permissions inventory, and its only mention of device keys is §4 output_profiles "deviceKey {WIRED, SPEAKER, USB, bt:<mac>}". The finding's core claims don't hold, though.  (1) The impact claim 
- `testability-settings-search-inversion` Minor inversion: M1 settings search depends on M2 tokenizer/fuzzy layer — Coverage: §3 M1 does include "settings framework with registry-backed settings search" and M2 includes "search with full ranking spec". §7 line 206 says settings search "reuses the same tokenizer over the settings regist
- `ux-product-search-section-reorder` Results move under the user's finger during live search — COVERAGE: the finding is accurate that the plan says nothing about keeping results stable. I searched for stable, freeze, reorder and layout shift, and checked §7, §18 and §19.7. §7 Presentation only says results update 
- `ux-product-eq-simple-mode` Only a 16-band parametric curve editor is specified; there is no quick graphic or tone EQ — I read the whole plan. This finding is a request to add scope. It does not point to a defect.  (1) COVERAGE: The plan already gives a non-drag way to edit the EQ. §12 says "draggable curve editor + numeric entry", and §1
- `drift-milestone-model-abandoned` Sequential milestone gating has not been followed. The repo is labelled M1 (0.1.0-m1) while M1 MUSTs are open and much M2/M3 scope is built — 1) The plan has no gating rule to break. §3 says "Single continuous build, four internal milestones. Each milestone ends with its acceptance criteria (§21.4) green." It only defines when a milestone is finished. Nothing 
- `drift-stem-set-partial-failure` A ruling rejects an entire stem set if any lane fails to open; the plan is silent and allows variable or sparse stems — COVERAGE: §0 already covers this case. It says "Where this document is silent, choose the least surprising behavior and record the choice in build notes." The ruling was recorded in a checked-in deliverable: docs/audits/
- `owner-alignment-neutral-stage-bypass` Only stretch has a bypass; the always-on limiter also conflicts with the bit-exact null test — COVERAGE: The main premise is wrong. Stretch is not the only stage the plan lets you turn off. Its settings inventory gives explicit off states for EQ ("Equalizer \| toggle \| off", §19.5), Reverb (toggle, off), the Limi
- `owner-alignment-search-hotpath-structures` Search hot path has no data structures for recursive flag filtering or fuzzy matching — This is not a plan defect.  (1) Coverage. The plan sets the outcome and leaves the mechanism open, which is normal for a design plan. §21.1 gives a measurable budget ("search results <30 ms at 50k songs"). §4 says "add t
- `owner-alignment-ai-analysis-framework` Opportunity prerequisite: no background-analysis or AI-provider layer; §15/§16 limit adding one — This is a feature suggestion, not a defect in the plan. It would not cause a wrong build, rework, legal or policy exposure, a defect, or an untestable acceptance criterion, which are the bar the audit sets.  (1) COVERAGE
- `gap-volume-architecture-stem-master-collision` The stem mixer's master fader (masterDb) has no bus stage and is likely to be wired to the global 'master volume' — COVERAGE: The plan already scopes the mixer master to the per-song stem mix, so it cannot reasonably be read as global loudness. §10 places the master fader inside the Stems-mode mixer sheet. Its "Persistence layers" par

## Method

Lenses: consistency, ambiguity, audio-engine, platform, licensing-online, security-privacy, data-architecture, testability, ux-product, drift, owner-alignment, plus 6 critic-identified areas (playback-control-plane, native-toolchain-binary, volume-architecture, art-and-ui-performance, rate-dependent-dsp-state, tag-value-semantics). Each finding was attacked by skeptics told to refute it: medium and below got 1 skeptic checking coverage, correctness and materiality together; blocker/high got 3 skeptics with distinct angles (coverage elsewhere in the plan, factual/technical correctness with web checks, materiality) and survived only on a majority. Final severity is the median of the surviving votes. Duplicates across lenses were merged; the highest member severity sets the item's severity. Read-only: no files were changed.
