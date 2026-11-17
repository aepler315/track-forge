package dev.trackforge.player.core.data.playback

/**
 * §8.3b [R8.3b-01]–[R8.3b-03] engine → transport event (BN-232). Mirrors `TransportEvent` in
 * `engine/audio/src/main/cpp/engine/transport_events.h`; [Type.wire] values are the JNI format.
 *
 * [frame] is the engine output frame at which the event becomes audible; [presentationNanos]
 * is that moment on the CLOCK_MONOTONIC timeline ([System.nanoTime] on Android), from the
 * output stream's timestamp (§8.3a). [itemToken] is the engine's item token: the item a
 * TrackBoundary starts, or the item an EndOfStream / DecodeError belongs to.
 */
data class TransportEvent(
    val type: Type,
    val seq: Long = 0L,
    val frame: Long = 0L,
    val presentationNanos: Long = 0L,
    val itemToken: Long = 0L,
    val arg0: Long = 0L,
    val arg1: Long = 0L,
    val arg2: Long = 0L,
) {
    enum class Type(val wire: Int) {
        TrackBoundary(1),
        EndOfStream(2),
        LoopWrap(3),
        CountInDone(4),
        DecodeError(5),
        Underrun(6),
        StreamDisconnected(7),
        StreamReopened(8),
        Discontinuity(9),
        ;

        companion object {
            fun fromWire(wire: Int): Type? = entries.firstOrNull { it.wire == wire }
        }
    }

    /** DecodeError: engine failure code (2 = decode). */
    val decodeErrorCode: Long get() = arg0

    /** DecodeError: source position (ms) the failing item had reached. */
    val decodeErrorPositionMs: Long get() = arg1

    /** DecodeError: the engine already cut to the pre-opened next item (a TrackBoundary follows). */
    val decodeErrorAdvanced: Boolean get() = type == Type.DecodeError && arg2 == 1L

    companion object {
        /** Longs per event in the JNI drain buffer (`NativeEngine.EVENT_FIELDS`). */
        const val FIELDS = 8

        /** Decodes event [index] of a drain buffer; null for an unknown type (newer engine). */
        fun decode(buf: LongArray, index: Int): TransportEvent? {
            val o = index * FIELDS
            if (o + FIELDS > buf.size) return null
            val type = Type.fromWire(buf[o + 1].toInt()) ?: return null
            return TransportEvent(
                type = type,
                seq = buf[o],
                frame = buf[o + 2],
                presentationNanos = buf[o + 3],
                itemToken = buf[o + 4],
                arg0 = buf[o + 5],
                arg1 = buf[o + 6],
                arg2 = buf[o + 7],
            )
        }
    }
}
