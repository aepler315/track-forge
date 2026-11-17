package dev.trackforge.buildlogic.nativegates

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ElfReportTest {
    @Test
    fun `parses class, LOAD alignment, sections, NEEDED, SONAME and build ID`() {
        val elf = ElfReport.parse(Fixtures.SOXR_ARM64_READELF)
        assertThat(elf.is64Bit).isTrue()
        assertThat(elf.loadAlignments).containsExactly(0x4000L, 0x4000L, 0x4000L).inOrder()
        assertThat(elf.sectionNames).containsAtLeast(".note.gnu.build-id", ".dynsym", ".text", ".comment")
        assertThat(elf.needed).containsExactly("libm.so", "libdl.so", "libc.so").inOrder()
        assertThat(elf.soname).isEqualTo("libsoxr.so")
        assertThat(elf.buildId).isEqualTo("180f20fbaf0141a2d78274ba6aeab316a0b4f56f")
        assertThat(elf.hasDebugInfo).isFalse()
    }

    @Test
    fun `32-bit library with debug info and no build ID`() {
        val elf = ElfReport.parse(Fixtures.UNSTRIPPED_ARM32_READELF)
        assertThat(elf.is64Bit).isFalse()
        assertThat(elf.loadAlignments).containsExactly(0x1000L, 0x1000L)
        assertThat(elf.hasDebugInfo).isTrue()
        assertThat(elf.buildId).isNull()
        assertThat(elf.needed).contains("libc++_shared.so")
    }

    @Test
    fun `rejects output without a file header`() {
        assertThrows(IllegalArgumentException::class.java) { ElfReport.parse("Program Headers:\n") }
    }

    @Test
    fun `only strong dynamic definitions count as defined symbols`() {
        val nm = """
            0000000000005f30 T soxr_clear
            0000000000012345 W _ZNK6TagLib3MapINS_6StringENS_10StringListEE3endEv
            0000000000012000 V _ZTVN6TagLib4FileE
            0000000000020000 D some_table
            0000000000030000 B some_bss
            0000000000040000 R some_rodata
        """.trimIndent()
        assertThat(parseDefinedSymbols(nm)).containsExactly("soxr_clear", "some_table", "some_bss", "some_rodata")
    }

    @Test
    fun `printable strings split on control bytes and honour the minimum length`() {
        val bytes = "cr32s\u0000cr32\u0000ab\u0000libavutil license: LGPL version 2.1 or later\u0001".toByteArray()
        assertThat(printableStrings(bytes)).containsExactly("cr32s", "cr32", "libavutil license: LGPL version 2.1 or later")
    }
}
