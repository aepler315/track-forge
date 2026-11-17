package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.common.TransitionPolicy
import dev.trackforge.player.core.data.browse.LibraryBrowse
import dev.trackforge.player.core.model.ShuffleMode
import dev.trackforge.player.core.model.Song

/**
 * Song-aware transition decisions (§9 R9-15…R9-17) layered over [TransitionPolicy].
 */
object TransitionRules {

    /**
     * R9-17 *gapless album continuation*: unshuffled, the next item has the same §5 album key and
     * trackNo + 1 on the same disc (or disc + 1 starting at track 1). Without track numbers, it is
     * the next file in folder order. Cue siblings (same cue source) always qualify — they are
     * handled through the cue-child flags by [TransitionPolicy] as well.
     */
    fun sameAlbumContinuation(current: Song, next: Song, shuffled: Boolean): Boolean {
        if (current.isCueChild && next.isCueChild &&
            current.cueSourceSongId != null && current.cueSourceSongId == next.cueSourceSongId
        ) {
            return true
        }
        if (shuffled) return false
        val currentKey = LibraryBrowse.albumKey(current) ?: return false
        if (currentKey != LibraryBrowse.albumKey(next)) return false
        val curTrack = current.trackNo
        val nextTrack = next.trackNo
        if (curTrack != null && nextTrack != null) {
            val curDisc = current.discNo ?: 1
            val nextDisc = next.discNo ?: 1
            return (nextDisc == curDisc && nextTrack == curTrack + 1) ||
                (nextDisc == curDisc + 1 && nextTrack == 1)
        }
        if (curTrack == null && nextTrack == null) {
            return current.folderId == next.folderId && next.fileName > current.fileName
        }
        return false
    }

    /** R9-15: automatic advance while shuffled uses the shuffle-advance duration. */
    fun automaticKind(shuffleMode: ShuffleMode): TransitionPolicy.Kind =
        if (shuffleMode == ShuffleMode.OFF) TransitionPolicy.Kind.NaturalEnd else TransitionPolicy.Kind.ShuffleAdvance

    fun crossfadeMs(
        kind: TransitionPolicy.Kind,
        settings: TransitionPolicy.Settings,
        current: Song,
        next: Song,
        shuffled: Boolean,
    ): Long = TransitionPolicy.crossfadeMs(
        kind = kind,
        settings = settings,
        currentIsCueChild = current.isCueChild,
        nextIsCueChild = next.isCueChild,
        sameAlbumContinuation = sameAlbumContinuation(current, next, shuffled),
    )
}
