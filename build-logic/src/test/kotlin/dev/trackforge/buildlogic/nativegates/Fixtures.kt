package dev.trackforge.buildlogic.nativegates

/** Trimmed real `llvm-readelf` output (NDK 28.2.13676358) used by the parser and rule tests. */
object Fixtures {
    val SOXR_ARM64_READELF = """
        ELF Header:
          Magic:   7f 45 4c 46 02 01 01 00 00 00 00 00 00 00 00 00
          Class:                             ELF64
          Data:                              2's complement, little endian
          Machine:                           AArch64
        There are 25 section headers, starting at offset 0x227f8:

        Section Headers:
          [Nr] Name              Type            Address          Off    Size   ES Flg Lk Inf Al
          [ 0]                   NULL            0000000000000000 000000 000000 00      0   0  0
          [ 1] .note.android.ident NOTE          0000000000000238 000238 000098 00   A  0   0  4
          [ 2] .note.gnu.build-id NOTE           00000000000002d0 0002d0 000024 00   A  0   0  4
          [ 3] .dynsym           DYNSYM          00000000000002f8 0002f8 000480 18   A  7   1  8
          [13] .text             PROGBITS        000000000000541c 00541c 01c010 00  AX  0   0  4
          [23] .comment          PROGBITS        0000000000000000 022598 00016a 01  MS  0   0  1
        Key to Flags:
          W (write), A (alloc), X (execute), M (merge), S (strings), I (info),

        Program Headers:
          Type           Offset   VirtAddr           PhysAddr           FileSiz  MemSiz   Flg Align
          PHDR           0x000040 0x0000000000000040 0x0000000000000040 0x0001f8 0x0001f8 R   0x8
          LOAD           0x000000 0x0000000000000000 0x0000000000000000 0x021650 0x021650 R E 0x4000
          LOAD           0x021650 0x0000000000025650 0x0000000000025650 0x000d60 0x0019b0 RW  0x4000
          LOAD           0x0223b0 0x000000000002a3b0 0x000000000002a3b0 0x0001e8 0x035204 RW  0x4000
          DYNAMIC        0x0220c0 0x00000000000260c0 0x00000000000260c0 0x000190 0x000190 RW  0x8
          GNU_RELRO      0x021650 0x0000000000025650 0x0000000000025650 0x000d60 0x0019b0 R   0x1
        Dynamic section at offset 0x220c0 contains 25 entries:
          Tag                Type           Name/Value
          0x0000000000000001 (NEEDED)       Shared library: [libm.so]
          0x0000000000000001 (NEEDED)       Shared library: [libdl.so]
          0x0000000000000001 (NEEDED)       Shared library: [libc.so]
          0x000000000000000e (SONAME)       Library soname: [libsoxr.so]
        Displaying notes found in: .note.gnu.build-id
          Owner                Data size 	Description
          GNU                  0x00000014	NT_GNU_BUILD_ID (unique build ID bitstring)
            Build ID: 180f20fbaf0141a2d78274ba6aeab316a0b4f56f
    """.trimIndent()

    val UNSTRIPPED_ARM32_READELF = """
        ELF Header:
          Class:                             ELF32
        Section Headers:
          [Nr] Name              Type            Addr     Off    Size   ES Flg Lk Inf Al
          [ 0]                   NULL            00000000 000000 000000 00      0   0  0
          [ 9] .text             PROGBITS        00010000 010000 001000 00  AX  0   0  4
          [27] .debug_info       PROGBITS        00000000 0a0000 012345 00      0   0  1
          [28] .debug_line       PROGBITS        00000000 0b2345 004000 00      0   0  1
        Key to Flags:
        Program Headers:
          Type           Offset   VirtAddr   PhysAddr   FileSiz MemSiz  Flg Align
          LOAD           0x000000 0x00000000 0x00000000 0x70fb8 0x70fb8 R   0x1000
          LOAD           0x070fc0 0x00071fc0 0x00071fc0 0x17b740 0x17b740 R E 0x1000
        Dynamic section at offset 0x1000 contains 3 entries:
          0x00000001 (NEEDED)       Shared library: [libc++_shared.so]
          0x00000001 (NEEDED)       Shared library: [libc.so]
    """.trimIndent()

    fun elf(
        is64: Boolean = true,
        aligns: List<Long> = listOf(0x4000L, 0x4000L),
        sections: List<String> = listOf(".text"),
        needed: List<String> = emptyList(),
        buildId: String? = "abc123",
    ) = ElfReport(is64, aligns, sections, needed, null, buildId)

    fun lib(
        abi: String,
        name: String,
        elf: ElfReport = elf(is64 = abi in Rules.ABIS_64_BIT),
        size: Long = 1000,
        defined: Set<String> = emptySet(),
        strings: Set<String> = emptySet(),
    ) = PackagedLib(abi, name, elf, size, defined, strings)

    /** A clean set of the libraries one ABI ships. */
    fun goodAbi(abi: String): List<PackagedLib> = listOf(
        lib(abi, Rules.ENGINE, elf(is64 = abi in Rules.ABIS_64_BIT, needed = listOf(Rules.FFMPEG, Rules.SOXR, "liboboe.so", Rules.LIBCXX))),
        lib(abi, Rules.TAGS, elf(is64 = abi in Rules.ABIS_64_BIT, needed = listOf(Rules.TAGLIB, Rules.LIBCXX))),
        lib(abi, Rules.TAGLIB),
        lib(abi, Rules.FFMPEG, strings = setOf("libavutil license: ${Rules.FFMPEG_LGPL}", GOOD_CONFIGURE)),
        lib(abi, Rules.SOXR, strings = setOf("cr32s", "cr64", "vr32")),
        lib(abi, "liboboe.so"),
        lib(abi, Rules.LIBCXX),
    )

    const val GOOD_CONFIGURE =
        "--target-os=android --cc=aarch64-linux-android26-clang --extra-cflags='-O3 -fPIC' --extra-libs=-lm --arch=aarch64 --enable-cross-compile --disable-gpl --disable-nonfree --disable-everything --enable-decoder=flac"
}
