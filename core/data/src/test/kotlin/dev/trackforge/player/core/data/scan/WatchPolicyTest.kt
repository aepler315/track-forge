package dev.trackforge.player.core.data.scan

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import org.junit.jupiter.api.Test

class WatchPolicyTest {

    private val primary = "/storage/emulated/0"

    @Test
    fun `global off yields no watchable roots`() {
        val roots = listOf(
            Root(id = 1, type = RootType.MAIN, treeUri = "content://x", enabled = true, watch = true),
        )
        assertThat(WatchPolicy.watchableRoots(roots, globalEnabled = false)).isEmpty()
        assertThat(WatchPolicy.isGlobalWatchEnabled("false")).isFalse()
        assertThat(WatchPolicy.isGlobalWatchEnabled("true")).isTrue()
        assertThat(WatchPolicy.isGlobalWatchEnabled("")).isTrue()
    }

    @Test
    fun `disabled or unwatched roots are skipped`() {
        val watched = Root(id = 1, type = RootType.MAIN, treeUri = "a", enabled = true, watch = true)
        val disabled = Root(id = 2, type = RootType.MAIN, treeUri = "b", enabled = false, watch = true)
        val quiet = Root(id = 3, type = RootType.STEMS, treeUri = "c", enabled = true, watch = false)
        assertThat(WatchPolicy.watchableRoots(listOf(watched, disabled, quiet), globalEnabled = true))
            .containsExactly(watched)
    }

    @Test
    fun `primary SAF tree maps to a real path`() {
        val uri = "content://com.android.externalstorage.documents/tree/primary%3AMusic"
        assertThat(WatchPolicy.resolvePrimaryPath(uri, primary)).isEqualTo("/storage/emulated/0/Music")
        assertThat(WatchPolicy.observerKind(uri, primary)).isEqualTo(WatchPolicy.Kind.FILE_TREE)
    }

    @Test
    fun `primary SAF nested path and storage root`() {
        val nested = "content://com.android.externalstorage.documents/tree/primary%3AMusic%2FAlbums"
        assertThat(WatchPolicy.resolvePrimaryPath(nested, primary))
            .isEqualTo("/storage/emulated/0/Music/Albums")
        val root = "content://com.android.externalstorage.documents/tree/primary%3A"
        assertThat(WatchPolicy.resolvePrimaryPath(root, primary)).isEqualTo(primary)
    }

    @Test
    fun `file URI on primary is a file tree`() {
        val uri = "file:///storage/emulated/0/Music"
        assertThat(WatchPolicy.resolvePrimaryPath(uri, primary)).isEqualTo("/storage/emulated/0/Music")
        assertThat(WatchPolicy.observerKind(uri, primary)).isEqualTo(WatchPolicy.Kind.FILE_TREE)
        assertThat(WatchPolicy.resolvePrimaryPath("/storage/emulated/0/Music", primary))
            .isEqualTo("/storage/emulated/0/Music")
    }

    @Test
    fun `sd-card and opaque SAF trees fall back to MediaStore`() {
        val sd = "content://com.android.externalstorage.documents/tree/ABCD-1234%3AMusic"
        assertThat(WatchPolicy.resolvePrimaryPath(sd, primary)).isNull()
        assertThat(WatchPolicy.observerKind(sd, primary)).isEqualTo(WatchPolicy.Kind.MEDIASTORE)
        val media = "content://com.android.providers.media.documents/tree/audio:"
        assertThat(WatchPolicy.observerKind(media, primary)).isEqualTo(WatchPolicy.Kind.MEDIASTORE)
        assertThat(WatchPolicy.observerKind("main", primary)).isEqualTo(WatchPolicy.Kind.MEDIASTORE)
    }

    @Test
    fun `file URI outside primary is MediaStore`() {
        val uri = "file:///storage/ABCD-1234/Music"
        assertThat(WatchPolicy.resolvePrimaryPath(uri, primary)).isNull()
        assertThat(WatchPolicy.observerKind(uri, primary)).isEqualTo(WatchPolicy.Kind.MEDIASTORE)
    }
}
