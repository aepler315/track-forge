package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index

/** A matched non-stem variant of a song (§4/§6), e.g. its instrumental. */
@Entity(tableName = "variants", primaryKeys = ["songId", "type"], indices = [Index("docUri")])
data class Variant(
    val songId: Long,
    val type: VariantType,
    val docUri: String,
    val codec: String? = null,
    val sampleRate: Int? = null,
    val bitDepth: Int? = null,
    val durationMs: Long? = null,
    val status: VariantStatus = VariantStatus.OK,
    /** §4 [R4-01] portable identity: owning (INSTRUMENTAL) root; [docUri] is a cache. Null = not resolved yet. */
    val rootId: Long? = null,
    /** Root-relative path (original case, NFC, `/`-separated). Null = not resolved yet. */
    val relPath: String? = null,
    /** §5 [R5-10] quick-diff identity at the last tag read; null = not recorded (pre-v11 row). */
    val fileSize: Long? = null,
    val fileMtime: Long? = null,
    /** §6 [R6-16] cue-sourced variant: the cue TRACK within the source at [relPath]; 0 = whole file (v13). */
    val cueTrackNo: Int = 0,
    /** §8.8 the variant's own ReplayGain track values, null = untagged (v13). */
    val rgTrackGain: Float? = null,
    val rgTrackPeak: Float? = null,
    /** §5 [R5-53]/[R5-54] alignment offset in source-rate samples; null = 0 (v13, populated in M3). */
    val offsetSamples: Long? = null,
    val offsetSource: OffsetSource? = null,
    val offsetConfidence: Float? = null,
)
