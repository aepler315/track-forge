package dev.trackforge.buildlogic.nativegates

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ZipLayoutTest {
    @TempDir
    lateinit var dir: File

    private fun stored(name: String, data: ByteArray, extra: ByteArray? = null) = ZipEntry(name).apply {
        method = ZipEntry.STORED
        size = data.size.toLong()
        compressedSize = data.size.toLong()
        crc = CRC32().apply { update(data) }.value
        if (extra != null) this.extra = extra
    }

    @Test
    fun `reports method, sizes and the exact data offset of each entry`() {
        val so = ByteArray(5000) { (it % 251).toByte() }
        val dex = ByteArray(3000) { 7 }
        val zip = File(dir, "t.apk")
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("classes.dex").apply { method = ZipEntry.DEFLATED })
            out.write(dex)
            out.closeEntry()
            out.putNextEntry(stored("lib/arm64-v8a/libx.so", so))
            out.write(so)
            out.closeEntry()
        }
        val entries = ZipLayout.read(zip)
        assertThat(entries.map { it.name }).containsExactly("classes.dex", "lib/arm64-v8a/libx.so").inOrder()
        val dexEntry = entries[0]
        assertThat(dexEntry.method).isEqualTo(8)
        assertThat(dexEntry.uncompressedSize).isEqualTo(3000)
        val soEntry = entries[1]
        assertThat(soEntry.method).isEqualTo(0)
        assertThat(soEntry.uncompressedSize).isEqualTo(5000)
        val read = ByteArray(5000)
        RandomAccessFile(zip, "r").use { it.seek(soEntry.dataOffset); it.readFully(read) }
        assertThat(read).isEqualTo(so)
    }

    @Test
    fun `padding in the local extra field moves the data to a 16 KB boundary`() {
        val so = ByteArray(100) { 1 }
        val zip = File(dir, "aligned.apk")
        // Local header = 30 bytes + name; pad the extra field (id 0xD935, as zipalign does) so the
        // data starts at 0x4000.
        val name = "lib/x86_64/liba.so"
        val padLen = 0x4000 - 30 - name.length
        val extra = ByteArray(padLen).also {
            it[0] = 0x35; it[1] = 0xD9.toByte()
            val body = padLen - 4
            it[2] = (body and 0xff).toByte(); it[3] = ((body shr 8) and 0xff).toByte()
        }
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(stored(name, so, extra))
            out.write(so)
            out.closeEntry()
        }
        val entry = ZipLayout.read(zip).single()
        assertThat(entry.dataOffset).isEqualTo(0x4000L)
        assertThat(Rules.zipAlignment("aligned.apk", listOf(entry))).isEmpty()
    }
}
