package dev.trackforge.buildlogic.nativegates

/**
 * What the native gates need from one shared library, parsed from
 * `llvm-readelf --file-header --program-headers --section-headers --dynamic --notes -W` (BN-193).
 */
data class ElfReport(
    val is64Bit: Boolean,
    /** p_align of every PT_LOAD program header, in file order. */
    val loadAlignments: List<Long>,
    val sectionNames: List<String>,
    val needed: List<String>,
    val soname: String?,
    val buildId: String?,
) {
    val hasDebugInfo: Boolean get() = sectionNames.any { it == ".debug_info" || it == ".zdebug_info" }

    companion object {
        /** The readelf arguments [parse] expects. */
        val READELF_ARGS = listOf(
            "--file-header", "--program-headers", "--section-headers", "--dynamic", "--notes", "--wide",
        )

        private val CLASS = Regex("""^\s*Class:\s+(ELF32|ELF64)\s*$""")
        private val LOAD = Regex("""^\s*LOAD\s+.*\s(0x[0-9a-fA-F]+)\s*$""")
        private val SECTION = Regex("""^\s*\[\s*\d+]\s+(\S+)\s+[A-Z_0-9]+\s""")
        private val NEEDED = Regex("""\(NEEDED\)\s+Shared library:\s+\[(.+)]""")
        private val SONAME = Regex("""\(SONAME\)\s+Library soname:\s+\[(.+)]""")
        private val BUILD_ID = Regex("""^\s*Build ID:\s+([0-9a-fA-F]+)\s*$""")

        fun parse(readelfOutput: String): ElfReport {
            var is64: Boolean? = null
            val aligns = mutableListOf<Long>()
            val sections = mutableListOf<String>()
            val needed = mutableListOf<String>()
            var soname: String? = null
            var buildId: String? = null
            var inSections = false
            for (line in readelfOutput.lineSequence()) {
                CLASS.find(line)?.let { is64 = it.groupValues[1] == "ELF64" }
                if (line.trimStart().startsWith("Section Headers:")) inSections = true
                if (inSections && line.trimStart().startsWith("Key to Flags:")) inSections = false
                if (inSections) SECTION.find(line)?.let { sections += it.groupValues[1] }
                LOAD.find(line)?.let { aligns += java.lang.Long.decode(it.groupValues[1]) }
                NEEDED.find(line)?.let { needed += it.groupValues[1] }
                SONAME.find(line)?.let { soname = it.groupValues[1] }
                BUILD_ID.find(line)?.let { buildId = it.groupValues[1].lowercase() }
            }
            val elfClass = requireNotNull(is64) { "not llvm-readelf --file-header output (no Class: line)" }
            return ElfReport(elfClass, aligns, sections, needed, soname, buildId)
        }
    }
}

/** One `lib/<abi>/<name>.so` entry of an APK, with its ELF report and raw bytes for string scans. */
data class PackagedLib(
    val abi: String,
    val name: String,
    val elf: ElfReport,
    val uncompressedSize: Long,
    /** Defined dynamic symbols (`llvm-nm -D --defined-only`), or empty when not collected. */
    val definedDynamicSymbols: Set<String> = emptySet(),
    val strings: Set<String> = emptySet(),
)

/** NUL- or control-terminated printable ASCII runs of at least [minLength] bytes, like `strings -a`. */
fun printableStrings(bytes: ByteArray, minLength: Int = 4): Set<String> {
    val out = HashSet<String>()
    val sb = StringBuilder()
    for (b in bytes) {
        val c = b.toInt() and 0xff
        if (c in 0x20..0x7e || c == 0x09) {
            sb.append(c.toChar())
        } else {
            if (sb.length >= minLength) out += sb.toString()
            sb.setLength(0)
        }
    }
    if (sb.length >= minLength) out += sb.toString()
    return out
}

/**
 * Parses `llvm-nm -D --defined-only` output into the names of STRONG definitions (types T, D, B,
 * R). Weak definitions (W, V) are skipped: those are inline functions and template members
 * instantiated from a library's public headers (for example `TagLib::Map<String, StringList>::end`),
 * which LGPL-2.1 §5 allows and which any header-only use produces. A statically linked archive
 * shows up as strong definitions of its non-inline functions.
 */
fun parseDefinedSymbols(nmOutput: String): Set<String> =
    nmOutput.lineSequence().mapNotNull { line ->
        val parts = line.trim().split(Regex("\\s+"))
        if (parts.size >= 3 && parts[1] in STRONG_SYMBOL_TYPES) parts[2] else null
    }.toSet()

private val STRONG_SYMBOL_TYPES = setOf("T", "D", "B", "R")
