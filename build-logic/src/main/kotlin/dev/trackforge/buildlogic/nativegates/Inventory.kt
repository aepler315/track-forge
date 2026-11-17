package dev.trackforge.buildlogic.nativegates

import groovy.json.JsonSlurper

/**
 * The checked-in third-party inventory (§2 [R2-10], Appendix B.3 [RB-12]) that also feeds the
 * in-app About & licenses screen (§19.16). Schema 1:
 *
 * ```
 * { "schema": 1, "components": [ {
 *     "id": "ffmpeg", "name": "FFmpeg", "version": "7.1.1",
 *     "kind": "native" | "jvm" | "first-party",
 *     "license": "LGPL-2.1-or-later", "licenseText": "texts/LGPL-2.1.txt", "url": "...",
 *     "soFiles": ["libffmpeg.so"],          // packaged libraries this entry covers
 *     "maven": ["androidx.*", "org.jetbrains.kotlin:*"],   // group[:name] globs
 *     "vendoredDir": "ffmpeg",              // engine/audio/src/main/cpp/third_party/<dir>
 *     "notice": "optional extra text shown above the licence" } ] }
 * ```
 */
data class InventoryComponent(
    val id: String,
    val name: String,
    val version: String?,
    val kind: String,
    val license: String,
    val licenseText: String?,
    val soFiles: List<String>,
    val maven: List<String>,
    val vendoredDir: String?,
) {
    fun coversMaven(group: String, module: String): Boolean = maven.any { pattern ->
        val (g, m) = if (':' in pattern) pattern.substringBefore(':') to pattern.substringAfter(':') else pattern to "*"
        glob(g).matches(group) && glob(m).matches(module)
    }

    private fun glob(p: String): Regex =
        Regex(p.split('*').joinToString(".*") { Regex.escape(it) })
}

data class Inventory(val components: List<InventoryComponent>) {
    fun forSo(name: String): InventoryComponent? = components.firstOrNull { name in it.soFiles }
    fun forMaven(group: String, module: String): InventoryComponent? =
        components.firstOrNull { it.coversMaven(group, module) }

    companion object {
        val KINDS = setOf("native", "jvm", "first-party")

        @Suppress("UNCHECKED_CAST")
        fun parse(json: String): Inventory {
            val root = JsonSlurper().parseText(json) as? Map<String, Any?>
                ?: throw IllegalArgumentException("inventory: top level must be an object")
            require(root["schema"] == 1) { "inventory: schema must be 1, was ${root["schema"]}" }
            val list = root["components"] as? List<Map<String, Any?>>
                ?: throw IllegalArgumentException("inventory: components must be a list")
            val components = list.mapIndexed { i, c ->
                fun str(key: String): String? = (c[key] as? String)?.takeIf { it.isNotBlank() }
                fun strs(key: String): List<String> = (c[key] as? List<*>)?.map { it.toString() }.orEmpty()
                val id = str("id") ?: throw IllegalArgumentException("inventory: component #$i has no id")
                InventoryComponent(
                    id = id,
                    name = str("name") ?: throw IllegalArgumentException("inventory: $id has no name"),
                    version = str("version"),
                    kind = str("kind") ?: throw IllegalArgumentException("inventory: $id has no kind"),
                    license = str("license") ?: throw IllegalArgumentException("inventory: $id has no license"),
                    licenseText = str("licenseText"),
                    soFiles = strs("soFiles"),
                    maven = strs("maven"),
                    vendoredDir = str("vendoredDir"),
                )
            }
            return Inventory(components)
        }
    }
}
