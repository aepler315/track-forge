package dev.trackforge.player.feature.folders

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.folders.MusicRoots
import dev.trackforge.player.core.data.plex.PlexClient
import dev.trackforge.player.core.data.plex.PlexException
import dev.trackforge.player.core.data.plex.PlexLibrary
import dev.trackforge.player.core.data.plex.PlexPin
import dev.trackforge.player.core.data.plex.PlexServer
import dev.trackforge.player.core.data.plex.PlexSessionStore
import dev.trackforge.player.core.data.plex.PlexUris
import dev.trackforge.player.core.data.scan.ScanMode
import dev.trackforge.player.core.data.scan.ScanScheduler
import dev.trackforge.player.core.data.scan.ScanTrigger
import dev.trackforge.player.core.model.RootType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

/** One folder of a Plex music library that can become a music root. */
data class PlexFolderChoice(
    val treeUri: String,
    val sectionId: String,
    val library: String,
    val path: String,
    /** Null = not used. */
    val type: RootType?,
    val added: Boolean = false,
)

data class PlexUiState(
    val signedIn: Boolean = false,
    /** What is running, for the progress line; null when idle. */
    val busy: String? = null,
    val error: String? = null,
    /** Set while the user has to approve the sign-in in the browser. */
    val approveUrl: String? = null,
    val servers: List<PlexServer> = emptyList(),
    val serverId: String? = null,
    val folders: List<PlexFolderChoice> = emptyList(),
) {
    val toSave: List<PlexFolderChoice> get() = folders.filter { it.type != null }
}

/** Sign-in to Plex and picking which server folders are Main, Instrumentals and Stems (BN-460). */
@HiltViewModel
class PlexViewModel internal constructor(
    private val sessions: PlexSessionStore,
    private val client: PlexClient,
    private val plexLibrary: PlexLibrary,
    private val library: LibraryRepository,
    private val scanScheduler: ScanScheduler,
    private val authority: String,
) : ViewModel() {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        sessions: PlexSessionStore,
        client: PlexClient,
        plexLibrary: PlexLibrary,
        library: LibraryRepository,
        scanScheduler: ScanScheduler,
    ) : this(sessions, client, plexLibrary, library, scanScheduler, PlexUris.authority(context.packageName))

    private val _state = MutableStateFlow(PlexUiState())
    val state: StateFlow<PlexUiState> = _state.asStateFlow()
    private var job: Job? = null

    init {
        run("Checking sign-in…") { showServers(sessions.get()?.servers) }
    }

    fun signIn() = run("Contacting Plex…") {
        val pin = client.startSignIn()
        _state.update { it.copy(approveUrl = pin.approveUrl, busy = "Waiting for you to approve the sign-in in the browser…") }
        if (awaitApproval(pin)) showServers(sessions.get()?.servers) else fail("The sign-in request expired. Try again.")
    }

    private suspend fun awaitApproval(pin: PlexPin): Boolean {
        repeat(pin.expiresInSec * 1_000 / POLL_MS) {
            delay(POLL_MS.toLong())
            try {
                if (client.completeSignIn(pin)) return true
            } catch (e: PlexException) {
                // The browser is in front, so a dropped request is normal; an expired PIN is not.
                if (e.kind == PlexException.Kind.NOT_FOUND) return false
                if (e.kind == PlexException.Kind.UNAUTHORIZED) throw e
            }
        }
        return false
    }

    fun cancelSignIn() {
        job?.cancel()
        _state.update { it.copy(approveUrl = null, busy = null) }
    }

    fun signOut() = run("Signing out…") {
        client.signOut()
        _state.value = PlexUiState()
    }

    fun openServer(id: String) = run("Reading music libraries…") { loadFolders(id) }

    /** Re-reads the server list, e.g. after switching the PC on. */
    fun retry() = run("Looking for servers…") { showServers(client.refreshServers()) }

    private suspend fun showServers(servers: List<PlexServer>?) {
        if (servers == null) {
            _state.value = PlexUiState()
            return
        }
        _state.update { it.copy(signedIn = true, approveUrl = null, servers = servers, serverId = null, folders = emptyList()) }
        servers.singleOrNull()?.let { loadFolders(it.id) }
    }

    private suspend fun loadFolders(serverId: String) {
        _state.update { it.copy(serverId = serverId, folders = emptyList(), busy = "Reading music libraries…") }
        val folders = client.musicLibraries(serverId).flatMap { lib ->
            lib.folders.map { choice(serverId, lib.sectionId, lib.title, it) }
        }
        _state.update { it.copy(folders = markAdded(folders)) }
    }

    /** Replaces one folder by the folders inside it (one library over `Music/Artists`, `Music/Stems` …). */
    fun expand(folder: PlexFolderChoice) = run("Reading the folders in ${folder.path}…") {
        val serverId = _state.value.serverId ?: return@run
        val inside = plexLibrary.subfolders(serverId, folder.sectionId, folder.path)
        if (inside.isEmpty()) {
            fail("Plex lists no music folders inside ${folder.path}.")
            return@run
        }
        val children = markAdded(inside.map { choice(serverId, folder.sectionId, folder.library, it) })
        _state.update { s -> s.copy(folders = s.folders.flatMap { if (it.treeUri == folder.treeUri) children else listOf(it) }) }
    }

    fun setType(treeUri: String, type: RootType?) = _state.update { s ->
        s.copy(folders = s.folders.map { if (it.treeUri == treeUri) it.copy(type = type) else it })
    }

    /** Adds the chosen folders as music roots and scans; an already added one only changes type. */
    fun save(onSaved: () -> Unit) = run("Adding folders…") {
        for (folder in _state.value.toSave) {
            val type = folder.type ?: continue
            val roots = library.observeRoots().first()
            val live = roots.filterNot { it.removed }
            // An added root keeps its row as it is (it may be disabled); only the type can change.
            val added = live.firstOrNull { it.treeUri == folder.treeUri }
            if (added != null) {
                if (added.type != type) library.addRoot(added.copy(type = type))
                continue
            }
            val id = library.addRoot(MusicRoots.append(live, folder.treeUri, type))
            // A folder that was removed earlier comes back with its old type; here a type was chosen.
            roots.firstOrNull { it.id == id && it.type != type }?.let {
                val restored = library.observeRoots().first().first { root -> root.id == id }
                library.addRoot(restored.copy(type = type))
            }
        }
        scanScheduler.scan(ScanMode.QUICK, ScanTrigger.USER, foreground = true)
        onSaved()
    }

    private fun choice(serverId: String, sectionId: String, title: String, path: String) = PlexFolderChoice(
        treeUri = PlexUris.treeUri(authority, serverId, sectionId, path),
        sectionId = sectionId,
        library = title,
        path = path,
        type = suggestedType(path),
    )

    private suspend fun markAdded(folders: List<PlexFolderChoice>): List<PlexFolderChoice> {
        val roots = library.observeRoots().first().filterNot { it.removed }.associateBy { it.treeUri }
        return folders.map { folder ->
            roots[folder.treeUri]?.let { folder.copy(type = it.type, added = true) } ?: folder
        }
    }

    private fun fail(message: String) = _state.update { it.copy(error = message, approveUrl = null) }

    private fun run(label: String, block: suspend () -> Unit) {
        job?.cancel()
        _state.update { it.copy(busy = label, error = null) }
        job = viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                fail(messageFor(e))
            }
            _state.update { it.copy(busy = null) }
        }
    }

    companion object {
        private const val POLL_MS = 2_000

        /** Main / Instrumentals / Stems from the folder's own name; null when it does not say. */
        fun suggestedType(path: String): RootType? {
            val name = PlexUris.normalizePath(path).substringAfterLast('/').lowercase()
            return when {
                "instrumental" in name -> RootType.INSTRUMENTAL
                name == "stems" || name == "stem" || name.endsWith(" stems") -> RootType.STEMS
                name == "artists" || name == "artist" -> RootType.MAIN
                else -> null
            }
        }

        fun messageFor(e: IOException): String = when ((e as? PlexException)?.kind) {
            PlexException.Kind.UNAUTHORIZED -> "Plex did not accept the sign-in. Sign out and sign in again."
            PlexException.Kind.UNREACHABLE ->
                "The Plex server does not answer. Check that the PC is on, Plex Media Server is running and the phone is on the same network."
            PlexException.Kind.NO_SECURE_CONNECTION ->
                "The Plex server offers no secure connection. In Plex, set Settings, Network, Secure connections to Preferred, then try again."
            PlexException.Kind.INTERRUPTED -> "The connection to Plex was interrupted. Check the network and try again."
            else -> e.message ?: "Plex request failed."
        }
    }
}
