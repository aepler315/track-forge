package dev.trackforge.buildlogic.nativegates

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Minimal ZIP central-directory reader that reports where each entry's data starts in the file,
 * which `java.util.zip` does not expose. Used for the `zipalign -c -P 16` equivalent: every `.so`
 * must be STORED and start on a 16 KB boundary so it can be mapped straight from the APK (BN-193).
 * ZIP64 archives are not supported (an APK of that size would fail the size budget first).
 */
object ZipLayout {
    data class Entry(
        val name: String,
        /** 0 = STORED, 8 = DEFLATED. */
        val method: Int,
        val compressedSize: Long,
        val uncompressedSize: Long,
        val dataOffset: Long,
    )

    private const val EOCD_SIG = 0x06054b50
    private const val CEN_SIG = 0x02014b50
    private const val LOC_SIG = 0x04034b50

    fun read(file: File): List<Entry> = RandomAccessFile(file, "r").use { raf ->
        val len = raf.length()
        val tailLen = minOf(len, 0xFFFFL + 22).toInt()
        val tail = ByteArray(tailLen)
        raf.seek(len - tailLen)
        raf.readFully(tail)
        val tb = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
        var eocd = -1
        for (i in tailLen - 22 downTo 0) {
            if (tb.getInt(i) == EOCD_SIG) { eocd = i; break }
        }
        require(eocd >= 0) { "${file.name}: no end-of-central-directory record" }
        val count = tb.getShort(eocd + 10).toInt() and 0xffff
        val cdSize = tb.getInt(eocd + 12).toLong() and 0xffffffffL
        val cdOffset = tb.getInt(eocd + 16).toLong() and 0xffffffffL
        val cd = ByteArray(cdSize.toInt())
        raf.seek(cdOffset)
        raf.readFully(cd)
        val cb = ByteBuffer.wrap(cd).order(ByteOrder.LITTLE_ENDIAN)
        val out = ArrayList<Entry>(count)
        var p = 0
        val loc = ByteArray(30)
        repeat(count) {
            require(cb.getInt(p) == CEN_SIG) { "${file.name}: bad central directory entry at $p" }
            val method = cb.getShort(p + 10).toInt() and 0xffff
            val csize = cb.getInt(p + 20).toLong() and 0xffffffffL
            val usize = cb.getInt(p + 24).toLong() and 0xffffffffL
            val nameLen = cb.getShort(p + 28).toInt() and 0xffff
            val extraLen = cb.getShort(p + 30).toInt() and 0xffff
            val commentLen = cb.getShort(p + 32).toInt() and 0xffff
            val locOffset = cb.getInt(p + 42).toLong() and 0xffffffffL
            val name = String(cd, p + 46, nameLen, Charsets.UTF_8)
            raf.seek(locOffset)
            raf.readFully(loc)
            val lb = ByteBuffer.wrap(loc).order(ByteOrder.LITTLE_ENDIAN)
            require(lb.getInt(0) == LOC_SIG) { "${file.name}: bad local header for $name" }
            val locNameLen = lb.getShort(26).toInt() and 0xffff
            val locExtraLen = lb.getShort(28).toInt() and 0xffff
            out += Entry(name, method, csize, usize, locOffset + 30 + locNameLen + locExtraLen)
            p += 46 + nameLen + extraLen + commentLen
        }
        out
    }
}
