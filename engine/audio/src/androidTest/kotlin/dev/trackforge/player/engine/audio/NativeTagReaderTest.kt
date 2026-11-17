package dev.trackforge.player.engine.audio

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.After
import org.junit.Test

/**
 * On-device check of libtrackforge_tags.so → libtag.so (§5 R5-11): a synthesized FLAC with a
 * Vorbis comment block (multi-values, RG, R128, rating) and a CUESHEET block, read through a
 * borrowed fd. Runs with `:engine:audio:connectedDebugAndroidTest`.
 */
class NativeTagReaderTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val fixtures = mutableListOf<File>()

    @After fun cleanup() { fixtures.forEach { it.delete() } }

    private fun be(out: ByteArrayOutputStream, value: Long, bytes: Int) {
        for (i in bytes - 1 downTo 0) out.write(((value shr (i * 8)) and 0xff).toInt())
    }

    private fun block(out: ByteArrayOutputStream, type: Int, last: Boolean, body: ByteArray) {
        out.write((if (last) 0x80 else 0) or type)
        be(out, body.size.toLong(), 3)
        out.write(body)
    }

    private fun streamInfo(rate: Int, totalSamples: Long): ByteArray {
        val b = ByteArray(34)
        b[0] = 0x10; b[1] = 0x00; b[2] = 0x10; b[3] = 0x00  // block size 4096
        b[10] = (rate shr 12).toByte()
        b[11] = (rate shr 4).toByte()
        b[12] = (((rate and 0x0f) shl 4) or (1 shl 1) or 0).toByte()  // stereo
        b[13] = ((15 shl 4) or ((totalSamples shr 32) and 0x0f).toInt()).toByte()  // 16-bit
        b[14] = (totalSamples shr 24).toByte()
        b[15] = (totalSamples shr 16).toByte()
        b[16] = (totalSamples shr 8).toByte()
        b[17] = totalSamples.toByte()
        return b
    }

    private fun vorbisComment(vararg fields: String): ByteArray {
        val vendor = "TrackForge test".toByteArray()
        val encoded = fields.map { it.toByteArray(Charsets.UTF_8) }
        val buf = ByteBuffer.allocate(8 + vendor.size + encoded.sumOf { 4 + it.size }).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(vendor.size).put(vendor).putInt(encoded.size)
        encoded.forEach { buf.putInt(it.size).put(it) }
        return buf.array()
    }

    private fun cueSheet(rate: Int, starts: List<Pair<Int, Long>>, leadOut: Long): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(ByteArray(128))
        be(out, 0, 8)
        out.write(ByteArray(259))  // not CD
        out.write(starts.size + 1)
        for ((number, startMs) in starts + (255 to leadOut)) {
            be(out, startMs * rate / 1000, 8)
            out.write(number)
            out.write(ByteArray(12))
            out.write(ByteArray(14))
            if (number == 255) {
                out.write(0)
            } else {
                out.write(1)
                be(out, 0, 8); out.write(1); out.write(ByteArray(3))
            }
        }
        return out.toByteArray()
    }

    private fun flacFixture(): File {
        val rate = 48_000
        val out = ByteArrayOutputStream()
        out.write("fLaC".toByteArray())
        block(out, 0, false, streamInfo(rate, rate * 300L))
        block(
            out, 4, false,
            vorbisComment(
                "TITLE=Image",
                "ARTIST=First",
                "ARTIST=Second 🎸",
                "GENRE=Jazz",
                "REPLAYGAIN_TRACK_GAIN=-6.54 dB",
                "REPLAYGAIN_TRACK_PEAK=0.988547",
                "R128_TRACK_GAIN=-1792",
                "RATING=80",
                "CUESHEET=TRACK 01 AUDIO",
            ),
        )
        block(out, 5, true, cueSheet(rate, listOf(1 to 0L, 2 to 61_000L), 300_000L))
        out.write(ByteArray(4096))
        return File(context.cacheDir, "tags-fixture.flac").also { it.writeBytes(out.toByteArray()); fixtures += it }
    }

    private fun read(file: File): Map<String, List<String>> {
        val pairs = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use {
            NativeTagReader.read(it.fd, file.name)
        }
        assertThat(pairs).isNotNull()
        return pairs!!.toList().chunked(2).groupBy({ it[0] }, { it[1] })
    }

    @Test
    fun libraryLoads() {
        assertThat(NativeTagReader.isAvailable).isTrue()
    }

    @Test
    fun readsVorbisCommentsMultiValuesAndTechnicalProperties() {
        val tags = read(flacFixture())
        assertThat(tags["TITLE"]).containsExactly("Image")
        assertThat(tags["ARTIST"]).containsExactly("First", "Second 🎸").inOrder()
        assertThat(tags["REPLAYGAIN_TRACK_GAIN"]).containsExactly("-6.54 dB")
        assertThat(tags["R128_TRACK_GAIN"]).containsExactly("-1792")
        assertThat(tags["RATING"]).containsExactly("80")
        assertThat(tags["CUESHEET"]).containsExactly("TRACK 01 AUDIO")
        assertThat(tags[NativeTagReader.TagKeys.CODEC]).containsExactly("FLAC")
        assertThat(tags[NativeTagReader.TagKeys.SAMPLE_RATE]).containsExactly("48000")
        assertThat(tags[NativeTagReader.TagKeys.BITS_PER_SAMPLE]).containsExactly("16")
        assertThat(tags[NativeTagReader.TagKeys.CHANNELS]).containsExactly("2")
        assertThat(tags[NativeTagReader.TagKeys.DURATION_MS]).containsExactly("300000")
    }

    @Test
    fun readsTheFlacCueSheetBlock() {
        val tags = read(flacFixture())
        assertThat(tags[NativeTagReader.TagKeys.CUE_BLOCK_TRACK]).containsExactly("1:0", "2:61000").inOrder()
    }

    @Test
    fun theBorrowedFdStaysOpenAndUnmoved() {
        val file = flacFixture()
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            assertThat(NativeTagReader.read(pfd.fd, file.name)).isNotNull()
            // The reader uses pread/fstat only: the fd's own offset never moves.
            assertThat(android.system.Os.lseek(pfd.fileDescriptor, 0, android.system.OsConstants.SEEK_CUR)).isEqualTo(0L)
            // Still open: a second read sees the same file.
            assertThat(NativeTagReader.read(pfd.fd, file.name)).isNotNull()
            assertThat(android.system.Os.lseek(pfd.fileDescriptor, 0, android.system.OsConstants.SEEK_CUR)).isEqualTo(0L)
        }
    }

    @Test
    fun garbageIsNullNotACrash() {
        val junk = File(context.cacheDir, "junk.flac").also { it.writeBytes(ByteArray(2048) { 0x41 }); fixtures += it }
        ParcelFileDescriptor.open(junk, ParcelFileDescriptor.MODE_READ_ONLY).use {
            assertThat(NativeTagReader.read(it.fd, junk.name)).isNull()
        }
    }
}
