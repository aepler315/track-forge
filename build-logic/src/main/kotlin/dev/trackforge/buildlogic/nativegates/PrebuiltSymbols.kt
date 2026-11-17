package dev.trackforge.buildlogic.nativegates

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Unstripped copies of the vendored third-party prebuilts (BN-250, closing BN-194).
 *
 * `build_android_lgpl.sh` for FFmpeg and TagLib ships `third_party/<lib>/prebuilts/<abi>/<so>`
 * stripped and keeps the unstripped link output, with the same GNU build ID, under
 * `third_party/<lib>/symbols/<abi>/<so>` (git-ignored: TagLib's NDK build carries DWARF and the
 * copies total ~43 MB). `:app:packagePrebuiltNativeSymbols` zips them for crash symbolication.
 */
object PrebuiltSymbols {

    /** One vendored library on one ABI. Null build IDs mean the file is missing or has none. */
    data class Entry(val abi: String, val name: String, val strippedId: String?, val unstrippedId: String?, val unstrippedPresent: Boolean)

    /**
     * Every entry needs a stripped build ID, an unstripped copy and the same build ID in both;
     * otherwise a tombstone's build ID would not find its symbols.
     */
    fun verify(entries: List<Entry>): List<String> = entries.flatMap { p ->
        val where = "${p.abi}/${p.name}"
        buildList {
            when {
                p.strippedId == null -> add("$where: the vendored prebuilt has no GNU build ID (RB-06)")
                !p.unstrippedPresent -> add("$where: no unstripped copy under symbols/; rebuild with build_android_lgpl.sh (BN-250)")
                p.unstrippedId == null -> add("$where: the unstripped copy has no GNU build ID")
                p.unstrippedId != p.strippedId ->
                    add("$where: unstripped build ID ${p.unstrippedId} != vendored ${p.strippedId}; the copies are from different builds")
            }
        }
    }

    /** Manifest line written next to the libraries in the archive. */
    fun manifestLine(p: Entry): String = "${p.abi}/${p.name} ${p.strippedId}"

    /**
     * Writes [out] as `<abi>/<so>` for each unstripped file (AGP's `native-debug-symbols.zip`
     * layout) plus `BUILD_IDS.txt`. Fails with the [verify] violations instead of writing a zip
     * whose symbols do not match the vendored libraries.
     */
    fun writeArchive(out: File, entries: List<kotlin.Pair<Entry, File>>) {
        val violations = verify(entries.map { it.first })
        require(violations.isEmpty()) {
            "Prebuilt native symbols cannot be archived (${violations.size}):\n" + violations.joinToString("\n") { " - $it" }
        }
        out.parentFile?.mkdirs()
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            for ((entry, file) in entries) {
                zip.putNextEntry(ZipEntry("${entry.abi}/${entry.name}"))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry("BUILD_IDS.txt"))
            zip.write(entries.joinToString("\n", postfix = "\n") { manifestLine(it.first) }.toByteArray())
            zip.closeEntry()
        }
    }
}

/** Minimal ELF reader for the GNU build ID note (NT_GNU_BUILD_ID), without the NDK. */
object ElfBuildId {
    private const val PT_NOTE = 4
    private const val NT_GNU_BUILD_ID = 3

    /** Lower-case hex build ID, or null when [bytes] is not ELF or carries no GNU build ID note. */
    fun read(bytes: ByteArray): String? {
        if (bytes.size < 52 || bytes[0] != 0x7f.toByte() || bytes[1] != 'E'.code.toByte() || bytes[2] != 'L'.code.toByte() || bytes[3] != 'F'.code.toByte()) {
            return null
        }
        val is64 = when (bytes[4].toInt()) {
            1 -> false
            2 -> true
            else -> return null
        }
        val order = when (bytes[5].toInt()) {
            1 -> ByteOrder.LITTLE_ENDIAN
            2 -> ByteOrder.BIG_ENDIAN
            else -> return null
        }
        val buf = ByteBuffer.wrap(bytes).order(order)
        val phoff = if (is64) buf.getLong(0x20) else buf.getInt(0x1C).toLong() and 0xffffffffL
        val phentsize = buf.getShort(if (is64) 0x36 else 0x2A).toInt() and 0xffff
        val phnum = buf.getShort(if (is64) 0x38 else 0x2C).toInt() and 0xffff
        for (i in 0 until phnum) {
            val ph = phoff + i.toLong() * phentsize
            if (ph < 0 || ph + phentsize > bytes.size) return null
            val base = ph.toInt()
            if (buf.getInt(base) != PT_NOTE) continue
            val offset = if (is64) buf.getLong(base + 8) else buf.getInt(base + 4).toLong() and 0xffffffffL
            val size = if (is64) buf.getLong(base + 32) else buf.getInt(base + 16).toLong() and 0xffffffffL
            noteBuildId(buf, offset, size)?.let { return it }
        }
        return null
    }

    private fun align4(n: Long) = (n + 3) and 3L.inv()

    private fun noteBuildId(buf: ByteBuffer, offset: Long, size: Long): String? {
        var p = offset
        val end = offset + size
        if (offset < 0 || end > buf.capacity()) return null
        while (p + 12 <= end) {
            val namesz = buf.getInt(p.toInt()).toLong() and 0xffffffffL
            val descsz = buf.getInt(p.toInt() + 4).toLong() and 0xffffffffL
            val type = buf.getInt(p.toInt() + 8)
            val nameStart = p + 12
            val descStart = nameStart + align4(namesz)
            val next = descStart + align4(descsz)
            if (next > end) return null
            val name = ByteArray(namesz.toInt()).also { arr -> for (k in arr.indices) arr[k] = buf.get((nameStart + k).toInt()) }
            if (type == NT_GNU_BUILD_ID && name.decodeToString().trimEnd('\u0000') == "GNU") {
                return (0 until descsz.toInt()).joinToString("") { k -> "%02x".format(buf.get((descStart + k).toInt())) }
            }
            p = next
        }
        return null
    }
}
