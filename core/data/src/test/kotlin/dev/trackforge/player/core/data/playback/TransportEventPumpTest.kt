package dev.trackforge.player.core.data.playback

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * §8.3b [R8.3b-01] consumer side (BN-232): the JNI drain buffer decodes to typed events, which
 * are delivered in order, one each, never merged, across batch boundaries.
 */
class TransportEventPumpTest {

    /** A fake engine ring holding [events] as (type wire, seq) pairs, drained in batches. */
    private class FakeRing(events: List<Pair<Int, Long>>) {
        private val pending = ArrayDeque(events)
        var drains = 0
        fun drain(buf: LongArray): Int {
            drains += 1
            var n = 0
            while (pending.isNotEmpty() && (n + 1) * TransportEvent.FIELDS <= buf.size) {
                val (type, seq) = pending.removeFirst()
                val o = n * TransportEvent.FIELDS
                buf[o] = seq
                buf[o + 1] = type.toLong()
                buf[o + 2] = seq * 256 // frame
                buf[o + 3] = seq * 1_000 // presentationNs
                buf[o + 4] = 7L // token
                buf[o + 5] = 2L
                buf[o + 6] = 1234L
                buf[o + 7] = 1L
                n += 1
            }
            return n
        }
    }

    @Test
    fun `events arrive in order, one each, across batches`() = runTest {
        val wires = TransportEvent.Type.entries.map { it.wire }
        val ring = FakeRing((1..150).map { wires[it % wires.size] to it.toLong() })
        val got = mutableListOf<TransportEvent>()
        val pump = TransportEventPump(ring::drain) { got += it }
        assertThat(pump.pumpOnce()).isEqualTo(150)
        assertThat(got.map { it.seq }).isEqualTo((1L..150L).toList())
        assertThat(ring.drains).isEqualTo(3) // 64 + 64 + 22
        assertThat(pump.pumpOnce()).isEqualTo(0)
    }

    @Test
    fun `fields decode to the typed event`() = runTest {
        val ring = FakeRing(listOf(TransportEvent.Type.DecodeError.wire to 9L))
        val got = mutableListOf<TransportEvent>()
        TransportEventPump(ring::drain) { got += it }.pumpOnce()
        val e = got.single()
        assertThat(e.type).isEqualTo(TransportEvent.Type.DecodeError)
        assertThat(e.frame).isEqualTo(9L * 256)
        assertThat(e.presentationNanos).isEqualTo(9_000L)
        assertThat(e.itemToken).isEqualTo(7L)
        assertThat(e.decodeErrorCode).isEqualTo(2L)
        assertThat(e.decodeErrorPositionMs).isEqualTo(1234L)
        assertThat(e.decodeErrorAdvanced).isTrue()
    }

    @Test
    fun `unknown types from a newer engine are skipped, a failing drain is empty`() = runTest {
        val ring = FakeRing(listOf(99 to 1L, TransportEvent.Type.LoopWrap.wire to 2L))
        val got = mutableListOf<TransportEvent>()
        assertThat(TransportEventPump(ring::drain) { got += it }.pumpOnce()).isEqualTo(1)
        assertThat(got.single().type).isEqualTo(TransportEvent.Type.LoopWrap)

        val broken = TransportEventPump({ throw UnsatisfiedLinkError("no engine") }) { error("not called") }
        assertThat(broken.pumpOnce()).isEqualTo(0)
    }

    @Test
    fun `wire values match transport_events_h`() {
        val expected = mapOf(
            TransportEvent.Type.TrackBoundary to 1, TransportEvent.Type.EndOfStream to 2,
            TransportEvent.Type.LoopWrap to 3, TransportEvent.Type.CountInDone to 4,
            TransportEvent.Type.DecodeError to 5, TransportEvent.Type.Underrun to 6,
            TransportEvent.Type.StreamDisconnected to 7, TransportEvent.Type.StreamReopened to 8,
            TransportEvent.Type.Discontinuity to 9,
        )
        for ((type, wire) in expected) assertThat(type.wire).isEqualTo(wire)
        assertThat(TransportEvent.FIELDS).isEqualTo(dev.trackforge.player.engine.audio.NativeEngine.EVENT_FIELDS)
    }
}
