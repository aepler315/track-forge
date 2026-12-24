package dev.trackforge.player.core.data.plex

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.folders.MusicRoots
import dev.trackforge.player.core.data.scan.WatchPolicy
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootKeys
import dev.trackforge.player.core.model.RootType
import org.junit.jupiter.api.Test

/** BN-460: Plex URIs keep the SAF shape that §4 root keys and relPaths rely on. */
class PlexUrisTest {
    private val tree = FakePlex.tree("D:\\Music\\100% + more #1\\")

    @Test
    fun `tree and document URIs round-trip any file name`() {
        assertThat(PlexUris.parse(tree)).isEqualTo(PlexRef(FakePlex.ID, "3", "D:/Music/100% + more #1", isTree = true))
        val path = "D:/Music/100% + more #1/Sigur Rós/( )/01 a?b.flac"
        val doc = PlexUris.documentUri(tree, path)
        assertThat(PlexUris.parse("$doc#cue=2")).isEqualTo(PlexRef(FakePlex.ID, "3", path, isTree = false))
        // Same result from a document of the tree, as the walk builds grandchildren.
        assertThat(PlexUris.documentUri(doc, path)).isEqualTo(doc)
        assertThat(RootKeys.relPathUnderTree(tree, doc)).isEqualTo("Sigur Rós/( )/01 a?b.flac")
        assertThat(RootKeys.derive(tree)!!.volumeUuid).isNull()
        assertThat(RootKeys.derive(tree)!!.rootKey).endsWith("${FakePlex.ID}.3:D:/Music/100% + more #1")
    }

    @Test
    fun `other URIs are not Plex`() {
        val saf = "content://com.android.externalstorage.documents/tree/primary%3AMusic"
        assertThat(PlexUris.isPlex(saf)).isFalse()
        assertThat(PlexUris.parse(saf)).isNull()
        assertThat(PlexUris.isPlex("content://evil/x.plexmusic/tree/a")).isFalse()
    }

    @Test
    fun `paths of every server OS normalise`() {
        assertThat(PlexUris.normalizePath("\\\\nas\\music\\")).isEqualTo("//nas/music")
        assertThat(PlexUris.normalizePath("/srv/music/")).isEqualTo("/srv/music")
        assertThat(PlexUris.normalizePath("/srv/AC\\DC")).isEqualTo("/srv/AC\\DC")
    }

    @Test
    fun `a Plex root is labelled by folder and not watched`() {
        val uri = FakePlex.tree("D:\\Music\\Stems")
        assertThat(MusicRoots.displayLabel(uri)).isEqualTo("Stems")
        assertThat(MusicRoots.displayLocation(uri)).isEqualTo("Plex server: D:/Music/Stems")
        assertThat(WatchPolicy.shouldWatch(true, Root(type = RootType.STEMS, treeUri = uri, watch = true))).isFalse()
    }
}
