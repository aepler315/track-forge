package dev.trackforge.player.core.database

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.RootKeys
import org.junit.jupiter.api.Test

/** Plan v1.1 §4 rootKey derivation and the document-ID → relPath fallback used by MIGRATION_9_10. */
class RootKeysTest {

    private val ext = "content://com.android.externalstorage.documents/tree"

    @Test
    fun `path-shaped external storage trees key by volume and path`() {
        assertThat(RootKeys.derive("$ext/primary%3AMusic%2FRock"))
            .isEqualTo(RootKeys.Identity("primary:Music/Rock", "primary"))
        assertThat(RootKeys.derive("$ext/1234-ABCD%3A"))
            .isEqualTo(RootKeys.Identity("1234-ABCD:", "1234-ABCD"))
        // A tree URI with a trailing document part keys the same as the bare tree.
        assertThat(RootKeys.derive("$ext/primary%3AMusic/document/primary%3AMusic%2Fx.flac")?.rootKey)
            .isEqualTo("primary:Music")
    }

    @Test
    fun `other providers key by authority and tree document id`() {
        assertThat(RootKeys.derive("content://com.example.cloud/tree/acc%3A42%2Froot"))
            .isEqualTo(RootKeys.Identity("com.example.cloud:acc:42/root", null))
    }

    @Test
    fun `plus is a literal, not a space`() {
        assertThat(RootKeys.derive("$ext/primary%3AA+B")?.rootKey).isEqualTo("primary:A+B")
    }

    @Test
    fun `non tree URIs have no key`() {
        assertThat(RootKeys.derive("main")).isNull()
        assertThat(RootKeys.derive("content://com.example/document/1")).isNull()
        assertThat(RootKeys.derive("")).isNull()
    }

    @Test
    fun `relPath under tree decodes path-shaped document ids`() {
        val tree = "$ext/primary%3AMusic"
        assertThat(RootKeys.relPathUnderTree(tree, "$tree/document/primary%3AMusic%2FA%2Fx.flac")).isEqualTo("A/x.flac")
        assertThat(RootKeys.relPathUnderTree(tree, "$tree/document/primary%3AMusic%2Fx.flac#cue=3")).isEqualTo("x.flac")
        assertThat(RootKeys.relPathUnderTree(tree, "$tree/document/primary%3AMusic")).isEqualTo("")
        // Sibling directory sharing the prefix is not "under" the tree.
        assertThat(RootKeys.relPathUnderTree(tree, "$tree/document/primary%3AMusicVideos%2Fx.mp4")).isNull()
        // Different tree.
        assertThat(RootKeys.relPathUnderTree(tree, "$ext/primary%3AOther/document/primary%3AOther%2Fx.flac")).isNull()
        // Volume-root tree.
        val volume = "$ext/primary%3A"
        assertThat(RootKeys.relPathUnderTree(volume, "$volume/document/primary%3AMusic%2Fx.flac")).isEqualTo("Music/x.flac")
    }

    @Test
    fun `opaque document ids cannot be resolved`() {
        val tree = "content://com.example.cloud/tree/root"
        assertThat(RootKeys.relPathUnderTree(tree, "$tree/document/abc123")).isNull()
    }
}
