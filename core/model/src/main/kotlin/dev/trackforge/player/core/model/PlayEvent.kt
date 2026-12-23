package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

/**
 * One listening event (§4/§14): one row per song load. `completed` is computed when the row is
 * closed from the §14 counting rule (≥50% listened OR ≥4 min, both user-editable). Private and
 * incognito sessions write no rows at all — that exclusion happens in the repository. A row does
 * NOT imply a countable play: songs in effective-`EXCL_STATS` folders are excluded at query time
 * (§14 [R14-17]), and only `completed` rows count.
 *
 * v11 fields (§4, Decision #13): [eventUuid] is the stable restore/dedupe key; legacy rows got a
 * generated one. Legacy rows have a null [msListenedSource] (read as [msListened], see
 * [effectiveMsListenedSource]) and a null [endReason] (derived from [skippedAtMs], see
 * [effectiveEndReason]).
 */
@Entity(
    tableName = "play_events",
    indices = [
        Index(value = ["songId", "startedAt"]),
        Index("startedAt"),
        Index(value = ["eventUuid"], unique = true),
    ],
)
data class PlayEvent(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: Long,
    val startedAt: Long,
    /** Wall-clock active playback time (§14 [R14-06]). */
    val msListened: Long,
    val completed: Boolean,
    /** Playback position when the user skipped away; null = no skip (natural end or pause-out). */
    val skippedAtMs: Long? = null,
    val variantMode: VariantMode = VariantMode.MAIN,
    val stemsAltered: Boolean = false,
    val tempoAtPlay: Float = 1f,
    val pitchAtPlay: Float = 0f,
    val outputDeviceKey: String? = null,
    val contextType: String? = null,
    val contextId: String? = null,
    val sessionId: String? = null,
    val eventUuid: String = UUID.randomUUID().toString(),
    /** Local UTC offset at [startedAt], minutes (§14 [R14-11] event date). */
    val tzOffsetMin: Int = 0,
    /** Source time advanced, seeks excluded (§14 [R14-06]); null on legacy rows. */
    val msListenedSource: Long? = null,
    /** Wall-clock ms in INST / STEMS mode; MAIN = msListened − msInst − msStems (§14 [R14-10]). */
    val msInst: Long = 0,
    val msStems: Long = 0,
    /** Null while open (and on legacy rows). */
    val endReason: PlayEndReason? = null,
    /** = practiceMs > 0, stored for indexing (§14 [R14-14]). */
    val practice: Boolean = false,
    val practiceMs: Long = 0,
    /** Tempo time-weighted over practice time; null when practiceMs = 0. */
    val practiceTempoAvg: Float? = null,
) {
    /** §4.1 [R4.1-08]: legacy rows read their null source time as the wall-clock time. */
    val effectiveMsListenedSource: Long get() = msListenedSource ?: msListened

    /** §4.1 [R4.1-08]: a legacy row's null end reason derives from `skippedAtMs`. */
    val effectiveEndReason: PlayEndReason
        get() = endReason ?: if (skippedAtMs != null) PlayEndReason.SKIP else PlayEndReason.NATURAL

    /** §4 [R4-09]: the dashboard skip. */
    val isSkip: Boolean get() = !completed && effectiveEndReason == PlayEndReason.SKIP
}
