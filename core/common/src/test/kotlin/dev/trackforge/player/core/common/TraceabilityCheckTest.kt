package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.io.File

/**
 * §21.4 [R21.4-02] / §0.1 [R0.1-04]: every requirement ID cited in `docs/traceability.md` must be
 * defined (as a bracketed `[R…]` ID) in `trackforge-design-plan.md`. Mirrors
 * `tools/traceability/traceability.py check`, so `testDebugUnitTest` (and CI) enforces it.
 */
class TraceabilityCheckTest {

    @Test
    fun `every R-id cited in the traceability table exists in the plan`() {
        val root = repoRoot()
        val plan = File(root, "trackforge-design-plan.md").readText()
        val table = File(root, "docs/traceability.md").readText()
        val defined = definedIds(plan)
        assertThat(defined.size).isGreaterThan(500)  // the parser found the plan's IDs
        assertThat(undefinedCitations(table, defined)).isEmpty()
        // The table actually maps requirements (not an empty or placeholder file).
        assertThat(citedIds(table).size).isGreaterThan(300)
    }

    @Test
    fun `a bogus or mistyped R-id is reported`() {
        val defined = definedIds("[R8.3a-01] clock. [R8.6.1-01] rate. [R18.0b-04] back. [R21.3-04] dsp.")
        assertThat(defined).containsExactly("R8.3a-01", "R8.6.1-01", "R18.0b-04", "R21.3-04")
        val table = "| R8.3a-01 | ok | R8.6.1-01 | R18.0b-04 | R21.3-04 | R21.3-99 | R8.3-01 |"
        assertThat(undefinedCitations(table, defined)).containsExactly("R21.3-99", "R8.3-01").inOrder()
    }

    private companion object {
        val ID = Regex("""R\d+(?:\.\d+[a-z]?)*[a-z]?-\d+""")
        val DEFINITION = Regex("""\[(R\d+(?:\.\d+[a-z]?)*[a-z]?-\d+)]""")

        fun definedIds(plan: String): Set<String> = DEFINITION.findAll(plan).map { it.groupValues[1] }.toSet()

        fun citedIds(text: String): Set<String> = ID.findAll(text).map { it.value }.toSet()

        fun undefinedCitations(text: String, defined: Set<String>): List<String> =
            ID.findAll(text).map { it.value }.distinct().filter { it !in defined }.toList()

        /** Gradle runs unit tests in the module directory; walk up to the repository root. */
        fun repoRoot(): File {
            var dir: File? = File("").absoluteFile
            while (dir != null) {
                if (File(dir, "trackforge-design-plan.md").isFile && File(dir, "settings.gradle.kts").isFile) return dir
                dir = dir.parentFile
            }
            error("repository root (trackforge-design-plan.md) not found above ${File("").absolutePath}")
        }
    }
}
