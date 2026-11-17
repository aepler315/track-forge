package dev.trackforge.player.feature.settings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The checked-in third-party inventory (`assets/licenses/inventory.json`, §2 [R2-10]) as the
 * About & licenses screen shows it (§19.16 [R19.16-02]). The same file is what
 * `:app:verify<Variant>Licences` checks against the APK (BN-195), so every packaged library and
 * every runtime dependency that the gate accepts is listed here.
 */
data class LicenseEntry(
    val id: String,
    val name: String,
    val version: String?,
    val kind: String,
    val license: String,
    /** Path under `assets/licenses/` of the full licence text. */
    val licenseText: String?,
    val url: String?,
)

object LicenseInventory {
    const val ASSET_DIR = "licenses"
    const val INVENTORY_ASSET = "$ASSET_DIR/inventory.json"

    fun parse(json: String): List<LicenseEntry> {
        val root = Json.parseToJsonElement(json).jsonObject
        require(root["schema"]?.jsonPrimitive?.int == 1) { "inventory schema must be 1" }
        val components = root["components"] as? JsonArray ?: error("inventory has no components")
        return components.map { element ->
            val c = element.jsonObject
            fun str(key: String): String? = (c[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            LicenseEntry(
                id = str("id") ?: error("inventory component without id"),
                name = str("name") ?: error("inventory component without name"),
                version = str("version"),
                kind = str("kind") ?: error("inventory component without kind"),
                license = str("license") ?: error("inventory component without license"),
                licenseText = str("licenseText"),
                url = str("url"),
            )
        }
    }

    /**
     * The rows the screen lists: every third-party entry (first-party code is not a notice),
     * native components first because they carry the LGPL obligations, then JVM libraries,
     * alphabetical within each group.
     */
    fun displayed(entries: List<LicenseEntry>): List<LicenseEntry> = entries
        .filter { it.kind != "first-party" }
        .sortedWith(compareBy<LicenseEntry>({ if (it.kind == "native") 0 else 1 }, { it.name.lowercase() }))

    /** Paths of every licence text the screen can open. */
    fun licenseTextPaths(entries: List<LicenseEntry>): Set<String> =
        displayed(entries).mapNotNull { it.licenseText }.map { "$ASSET_DIR/$it" }.toSet()
}

/**
 * The FFmpeg notice of §19.16 [R19.16-01]: the ffmpeg.org/legal LGPLv2.1 statement plus what the
 * loaded library reports about itself (licence and exact configure line). The link to the
 * per-release source bundle is added from the first public release ([R19.16-03], §22.5).
 */
object FfmpegNotice {
    const val STATEMENT =
        "This software uses code of FFmpeg (https://ffmpeg.org) licensed under the LGPLv2.1 " +
            "(https://www.gnu.org/licenses/old-licenses/lgpl-2.1.html)."

    const val SOURCE_NOTE =
        "The source bundle for this build (upstream tarball, patches and the build script) is " +
            "archived with each release; a download link is added from the first public release."

    fun text(license: String?, configuration: String?, version: String?): String = buildString {
        appendLine(STATEMENT)
        appendLine()
        appendLine("Licence reported by the loaded library: ${license ?: "not available (FFmpeg is not loaded on this device)"}")
        if (version != null) appendLine("Version: $version")
        appendLine()
        appendLine("Configure line of this build:")
        appendLine(configuration ?: "not available")
        appendLine()
        append(SOURCE_NOTE)
    }
}
