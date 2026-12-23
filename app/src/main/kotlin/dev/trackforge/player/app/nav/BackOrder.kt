package dev.trackforge.player.app.nav

/**
 * The shell's rows of the Back order (§18.0b [R18.0b-04]). Back dismisses the top-most layer:
 *
 * open dialog/menu → expanded practice panel → Practice → mixer/side sheet → immersive → lyrics
 * overlay → Now Playing → **Queue / Settings screen → detail pane (to its list) → non-start
 * Library view or destination (to Library's first view) → exit.**
 *
 * The rows up to Now Playing belong to the screens that own those layers (dialogs, sheets and the
 * Now Playing screen register their own `BackHandler`s, composed deeper and so dispatched first).
 * This resolver decides the bold rows, which the shell owns. All Back handling goes through
 * `OnBackPressedDispatcher` (Compose `BackHandler` / NavHost), with
 * `android:enableOnBackInvokedCallback="true"` for predictive back; nothing overrides
 * `onBackPressed`.
 */
object BackOrder {

    data class State(
        /** The current NavHost route. */
        val route: String?,
        /** A list-detail screen shows a detail (its selection is non-null). */
        val detailOpen: Boolean,
        /** Route of Library's first visible view (Artists, Albums or Songs per §19.8). */
        val libraryFirstView: String,
    )

    enum class Action {
        /** Pop the covering route (Now Playing, Queue, Settings, Setup, Music folders). */
        POP_OVERLAY,

        /** Clear the list-detail selection; the detail pane returns to its list. */
        CLOSE_DETAIL,

        /** Navigate to Library's first view, popping everything above it. */
        GO_TO_LIBRARY_FIRST_VIEW,

        /** Nothing left to dismiss: the system finishes the activity (predictive back-to-home). */
        EXIT,
    }

    fun resolve(state: State): Action = when {
        isOverlayRoute(state.route) -> Action.POP_OVERLAY
        state.detailOpen -> Action.CLOSE_DETAIL
        state.route != null && state.route != state.libraryFirstView -> Action.GO_TO_LIBRARY_FIRST_VIEW
        else -> Action.EXIT
    }
}
