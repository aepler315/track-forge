package dev.trackforge.player.core.data.stats

import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PrivacyFilter
import dev.trackforge.player.core.data.playback.ApplicationScope
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.model.PlayEndReason
import dev.trackforge.player.core.model.VariantMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID
import android.os.SystemClock
import javax.inject.Inject
import javax.inject.Singleton

/** How a listen closed. Skip logs [PlayEventRequest.skippedAtMs]; natural end and stop do not. */
enum class ListenEndReason { NATURAL, SKIP, STOP }

/**
 * In-flight listen for the current song. [begin] is idempotent for the same [songId] so variant
 * switches and gapless adopt do not restart the event. [finish] is idempotent when nothing is open,
 * so natural-end paths that also call [dev.trackforge.player.core.data.playback.PlaybackController.skipToNext]
 * still record NATURAL rather than SKIP.
 *
 * Privacy / incognito / unrevealed-PRIVATE drop happens here (§14 / §16); EXCL_STATS is applied
 * in [StatsRepository.recordPlayEvent]. Dashboards and scrobbling are M4.
 */
open class ListeningClock @Inject constructor() { open fun nowMs(): Long = SystemClock.elapsedRealtime() }

@Singleton
class ListenRecorder @Inject constructor(
    private val stats: StatsRepository,
    private val privacy: PrivacyController,
    private val library: LibraryRepository,
    @ApplicationScope private val scope: CoroutineScope,
    private val clock: ListeningClock = ListeningClock(),
) {
    private val sessionId: String = UUID.randomUUID().toString()

    @Volatile
    private var open: OpenListen? = null

    @Synchronized
    fun begin(
        songId: Long,
        folderId: Long,
        durationMs: Long,
        startedAt: Long = System.currentTimeMillis(),
    ) {
        if (open?.songId == songId) return
        open = OpenListen(
            songId = songId,
            folderId = folderId,
            startedAt = startedAt,
            durationMs = durationMs.coerceAtLeast(0L),
            tickMs = clock.nowMs(),
            suppressionGeneration = privacy.suppressionGeneration,
            suppressed = privacy.state.value.incognito,
        )
    }

    /** Wall-clock listening is independent of source position, tempo and loops. */
    @Synchronized
    fun onTransport(active: Boolean) {
        val current = open ?: return
        accrue(current)
        current.active = active
        current.suppressed = current.suppressed || privacy.state.value.incognito ||
            current.suppressionGeneration != privacy.suppressionGeneration
    }

    private fun accrue(current: OpenListen) {
        val now = clock.nowMs()
        if (current.active) current.listenedMs += (now - current.tickMs).coerceAtLeast(0)
        current.tickMs = now
    }

    @Synchronized
    fun finish(
        reason: ListenEndReason,
        positionMs: Long,
        variantMode: VariantMode = VariantMode.MAIN,
        stemsAltered: Boolean = false,
        tempoAtPlay: Float = 1f,
        pitchAtPlay: Float = 0f,
        outputDeviceKey: String? = null,
        contextType: String? = null,
        contextId: String? = null,
    ) {
        val snap = open ?: return
        open = null
        accrue(snap)
        val listened = snap.listenedMs
        if (listened <= 0L || snap.suppressed || snap.suppressionGeneration != privacy.suppressionGeneration) return
        val skippedAtMs = if (reason == ListenEndReason.SKIP) positionMs.coerceAtLeast(0).let {
            if (snap.durationMs > 0) it.coerceAtMost(snap.durationMs) else it
        } else null
        val privacyNow = privacy.state.value
        scope.launch {
            val folders = library.observeAllFolders().first()
            if (folders.none { it.id == snap.folderId }) return@launch
            val songIsPrivate = snap.folderId in PrivacyFilter.privateFolderIds(folders)
            val suppress = PrivacyFilter.suppressStats(
                incognito = privacyNow.incognito,
                revealed = privacyNow.revealed,
                songIsPrivate = songIsPrivate,
            )
            if (suppress) return@launch
            stats.recordPlayEvent(
                PlayEventRequest(
                    songId = snap.songId,
                    startedAt = snap.startedAt,
                    msListened = listened,
                    skippedAtMs = skippedAtMs,
                    variantMode = variantMode,
                    stemsAltered = stemsAltered,
                    tempoAtPlay = tempoAtPlay,
                    pitchAtPlay = pitchAtPlay,
                    outputDeviceKey = outputDeviceKey,
                    contextType = contextType,
                    contextId = contextId,
                    sessionId = sessionId,
                    endReason = when (reason) {
                        ListenEndReason.NATURAL -> PlayEndReason.NATURAL
                        ListenEndReason.SKIP -> PlayEndReason.SKIP
                        ListenEndReason.STOP -> PlayEndReason.STOP
                    },
                    incognito = privacyNow.incognito,
                ),
            )
        }
    }

    private data class OpenListen(
        val songId: Long,
        val folderId: Long,
        val startedAt: Long,
        val durationMs: Long,
        var tickMs: Long,
        val suppressionGeneration: Long,
        var suppressed: Boolean,
        var active: Boolean = false,
        var listenedMs: Long = 0,
    )
}
