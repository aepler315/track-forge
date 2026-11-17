package dev.trackforge.buildlogic.nativegates

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/** BN-250: build-ID matching for the prebuilt symbols archive, and the NDK-free ELF note reader. */
class PrebuiltSymbolsTest {

    private fun entry(stripped: String?, unstripped: String?, present: Boolean = true) =
        PrebuiltSymbols.Entry("arm64-v8a", "libffmpeg.so", stripped, unstripped, present)

    @Test
    fun `matching build IDs pass`() {
        assertThat(PrebuiltSymbols.verify(listOf(entry("abc", "abc")))).isEmpty()
    }

    @Test
    fun `a missing, ID-less or different unstripped copy fails`() {
        assertThat(PrebuiltSymbols.verify(listOf(entry("abc", null, present = false))))
            .containsExactly("arm64-v8a/libffmpeg.so: no unstripped copy under symbols/; rebuild with build_android_lgpl.sh (BN-250)")
        assertThat(PrebuiltSymbols.verify(listOf(entry("abc", null))))
            .containsExactly("arm64-v8a/libffmpeg.so: the unstripped copy has no GNU build ID")
        assertThat(PrebuiltSymbols.verify(listOf(entry("abc", "def"))))
            .containsExactly("arm64-v8a/libffmpeg.so: unstripped build ID def != vendored abc; the copies are from different builds")
    }

    @Test
    fun `a vendored prebuilt without a build ID fails`() {
        assertThat(PrebuiltSymbols.verify(listOf(entry(null, "abc"))))
            .containsExactly("arm64-v8a/libffmpeg.so: the vendored prebuilt has no GNU build ID (RB-06)")
    }

    @Test
    fun `manifest line names the library and its build ID`() {
        assertThat(PrebuiltSymbols.manifestLine(entry("abc", "abc"))).isEqualTo("arm64-v8a/libffmpeg.so abc")
    }

    @Test
    fun `archive holds abi-slash-so entries and a build-ID manifest`(@TempDir dir: File) {
        val a = File(dir, "a.so").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val b = File(dir, "b.so").apply { writeBytes(byteArrayOf(4, 5)) }
        val out = File(dir, "out/prebuilt-native-symbols.zip")
        PrebuiltSymbols.writeArchive(
            out,
            listOf(
                PrebuiltSymbols.Entry("arm64-v8a", "libffmpeg.so", "aa", "aa", true) to a,
                PrebuiltSymbols.Entry("x86_64", "libtag.so", "bb", "bb", true) to b,
            ),
        )
        ZipFile(out).use { zip ->
            assertThat(zip.entries().toList().map { it.name }).containsExactly("arm64-v8a/libffmpeg.so", "x86_64/libtag.so", "BUILD_IDS.txt").inOrder()
            assertThat(zip.getInputStream(zip.getEntry("arm64-v8a/libffmpeg.so")).readBytes()).isEqualTo(byteArrayOf(1, 2, 3))
            assertThat(zip.getInputStream(zip.getEntry("BUILD_IDS.txt")).readBytes().decodeToString())
                .isEqualTo("arm64-v8a/libffmpeg.so aa\nx86_64/libtag.so bb\n")
        }
    }

    @Test
    fun `archive is not written when a build ID does not match`(@TempDir dir: File) {
        val a = File(dir, "a.so").apply { writeBytes(byteArrayOf(1)) }
        val out = File(dir, "out.zip")
        val e = assertThrows(IllegalArgumentException::class.java) {
            PrebuiltSymbols.writeArchive(out, listOf(PrebuiltSymbols.Entry("arm64-v8a", "libtag.so", "aa", "bb", true) to a))
        }
        assertThat(e.message).contains("unstripped build ID bb != vendored aa")
        assertThat(out.exists()).isFalse()
    }

    // ---- ElfBuildId -------------------------------------------------------------------------

    /** A minimal ELF image: header, one or two program headers, and the notes they point at. */
    private fun elf(is64: Boolean, notes: List<Triple<String, Int, ByteArray>>, extraLoad: Boolean = true): ByteArray {
        val ehsize = if (is64) 64 else 52
        val phentsize = if (is64) 56 else 32
        val phnum = if (extraLoad) 2 else 1
        val noteBytes = notes.flatMap { (name, type, desc) ->
            val n = name.toByteArray() + 0
            val b = ByteBuffer.allocate(12 + pad(n.size) + pad(desc.size)).order(ByteOrder.LITTLE_ENDIAN)
            b.putInt(n.size).putInt(desc.size).putInt(type)
            b.put(n); b.position(12 + pad(n.size)); b.put(desc)
            b.array().toList()
        }.toByteArray()
        val noteOff = ehsize + phnum * phentsize
        val buf = ByteBuffer.allocate(noteOff + noteBytes.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), if (is64) 2 else 1, 1, 1))
        if (is64) {
            buf.putLong(0x20, ehsize.toLong()); buf.putShort(0x36, phentsize.toShort()); buf.putShort(0x38, phnum.toShort())
        } else {
            buf.putInt(0x1C, ehsize); buf.putShort(0x2A, phentsize.toShort()); buf.putShort(0x2C, phnum.toShort())
        }
        var ph = ehsize
        if (extraLoad) {
            buf.putInt(ph, 1) // PT_LOAD first, so the reader must skip it
            ph += phentsize
        }
        buf.putInt(ph, 4) // PT_NOTE
        if (is64) {
            buf.putLong(ph + 8, noteOff.toLong()); buf.putLong(ph + 32, noteBytes.size.toLong())
        } else {
            buf.putInt(ph + 4, noteOff); buf.putInt(ph + 16, noteBytes.size)
        }
        buf.position(noteOff); buf.put(noteBytes)
        return buf.array()
    }

    private fun pad(n: Int) = (n + 3) and 3.inv()

    private val id = byteArrayOf(0xcd.toByte(), 0x7d, 0xfe.toByte(), 0xbf.toByte(), 0x30, 0x6b, 0xab.toByte(), 0x3c)

    @Test
    fun `reads the GNU build ID from 64-bit and 32-bit images`() {
        val notes = listOf(Triple("Android", 1, ByteArray(4)), Triple("GNU", 3, id))
        assertThat(ElfBuildId.read(elf(is64 = true, notes = notes))).isEqualTo("cd7dfebf306bab3c")
        assertThat(ElfBuildId.read(elf(is64 = false, notes = notes))).isEqualTo("cd7dfebf306bab3c")
    }

    @Test
    fun `no GNU build ID note, or not ELF, reads null`() {
        assertThat(ElfBuildId.read(elf(is64 = true, notes = listOf(Triple("Android", 1, ByteArray(4)))))).isNull()
        assertThat(ElfBuildId.read(elf(is64 = true, notes = listOf(Triple("XYZ", 3, id))))).isNull()
        assertThat(ElfBuildId.read(ByteArray(100))).isNull()
        assertThat(ElfBuildId.read(byteArrayOf(0x7f, 'E'.code.toByte()))).isNull()
    }

    @Test
    fun `truncated note segment reads null instead of throwing`() {
        val image = elf(is64 = true, notes = listOf(Triple("GNU", 3, id)))
        assertThat(ElfBuildId.read(image.copyOf(image.size - 4))).isNull()
    }
}
