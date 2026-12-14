package com.example.unutma

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.example.unutma.data.Prefs
import com.example.unutma.data.Repo
import com.example.unutma.data.parseBlocks
import com.example.unutma.ui.EditorTarget
import com.example.unutma.ui.HomeTab
import com.example.unutma.ui.NoteRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The screens of the app. */
sealed interface Route {
    data object Notes : Route
    data class Edit(val target: EditorTarget) : Route
    data object Settings : Route
    data object Archive : Route
    data object Deleted : Route
    data object Help : Route
    data class Labels(val create: Boolean = false) : Route
}

/**
 * The app's data and actions for its screens, and where you are in it (the screens open and the home
 * tab). It outlives screen rotation, and the open screens come back if Android closes the app in the
 * background.
 *
 * Every change goes to [Repo] in its own app-lifetime scope, so it finishes even if the screen closes.
 */
class AppViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    private val ctx get() = getApplication<Application>()

    // ─── Data ────────────────────────────────────────────────────────────────

    val notes: StateFlow<List<Note>> = Repo.notes(app).observeActive()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val archived: StateFlow<List<Note>> = Repo.notes(app).observeArchived()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val labels: StateFlow<List<Label>> = Repo.labels(app).observeAll()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /**
     * The notes list's rows: each note's body is read once, off the main thread, when it changes.
     * Also worked out again when the language changes, since previews can hold app texts ("All done").
     */
    val rows: StateFlow<List<NoteRow>> = combine(notes, Prefs.get(app).state.map { it.language }.distinctUntilChanged()) { list, _ ->
        list.map { NoteRow(it, parseBlocks(it)) }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // ─── Where you are ───────────────────────────────────────────────────────

    /** The open screens, the notes list first. Only ever changed through [push], [pop] and friends. */
    val stack = mutableStateListOf<Route>().apply { addAll(decode(saved.get<ArrayList<String>>(KEY_STACK))) }

    var homeTab by mutableStateOf(saved.get<String>(KEY_TAB)?.let { name -> HomeTab.entries.firstOrNull { it.name == name } } ?: HomeTab.NOTES)
        private set

    fun showTab(tab: HomeTab) {
        homeTab = tab
        saved[KEY_TAB] = tab.name
    }

    fun push(r: Route) { stack.add(r); saveStack() }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex); saveStack() }
    /** Back to the notes list (from a widget or a notification). */
    fun home() { stack.retainAll { it == Route.Notes }; saveStack() }

    /** Opening a note from another note replaces the editor instead of stacking many. */
    fun openEditor(t: EditorTarget) {
        if (stack.last() is Route.Edit) stack[stack.lastIndex] = Route.Edit(t) else stack.add(Route.Edit(t))
        saveStack()
    }

    private fun saveStack() { saved[KEY_STACK] = ArrayList(stack.mapNotNull { encode(it) }) }

    // ─── Actions ─────────────────────────────────────────────────────────────

    private fun launch(block: suspend () -> Unit) { Repo.scope.launch { block() } }

    fun toggleCheck(n: Note, index: Int) = launch { Repo.toggleCheck(ctx, n.id, index) }
    fun setLabel(ids: Collection<Int>, labelId: Int?) = launch { Repo.setLabel(ctx, ids, labelId) }
    fun togglePinTop(ids: Collection<Int>) = launch { Repo.togglePinTop(ctx, ids) }
    fun lock(ids: Collection<Int>) = launch { Repo.lock(ctx, ids) }
    /** Unlocks (call right after the fingerprint check); [onDone] gets false if some couldn't be decrypted. */
    fun unlock(ids: Collection<Int>, onDone: (Boolean) -> Unit) = viewModelScope.launch {
        val ok = Repo.unlockNotes(ctx, ids)
        onDone(ok)
    }
    fun archive(ids: Collection<Int>) = launch { Repo.archive(ctx, ids, deleted = false) }
    fun delete(ids: Collection<Int>) = launch { Repo.delete(ctx, ids) }
    fun restore(id: Int) = launch { Repo.restore(ctx, listOf(id)) }
    fun deleteForever(ids: Collection<Int>) = launch { Repo.deleteForever(ctx, ids) }
    fun createLabelFor(ids: Collection<Int>, name: String, color: String) = launch { Repo.setLabel(ctx, ids, Repo.addLabel(ctx, name, color)) }
    fun addLabel(name: String, color: String) = launch { Repo.addLabel(ctx, name, color) }
    fun updateLabel(l: Label) = launch { Repo.updateLabel(ctx, l) }
    fun deleteLabel(l: Label) = launch { Repo.deleteLabel(ctx, l) }
    fun reorderLabels(list: List<Label>) = launch { Repo.reorderLabels(ctx, list) }

    /** Talk-to-create: turns what was said into a note, then opens it. */
    fun createFromSpeech(text: String) = viewModelScope.launch {
        val n = Repo.createFromSpeech(ctx, text, preferList = false)
        openEditor(EditorTarget(n.id))
    }

    private companion object {
        const val KEY_STACK = "stack"
        const val KEY_TAB = "home_tab"

        /**
         * A screen as a short string, for saving. A new note being written is left out: it has been
         * saved already, so after a restart it's at the top of the notes list.
         */
        fun encode(r: Route): String? = when (r) {
            Route.Notes -> "notes"
            is Route.Edit -> if (r.target.noteId > 0) "edit:${r.target.noteId}" else null
            Route.Settings -> "settings"
            Route.Archive -> "archive"
            Route.Deleted -> "deleted"
            Route.Help -> "help"
            is Route.Labels -> "labels"
        }

        fun decode(saved: List<String>?): List<Route> {
            val routes = saved.orEmpty().mapNotNull { s ->
                when {
                    s == "notes" -> Route.Notes
                    s.startsWith("edit:") -> s.removePrefix("edit:").toIntOrNull()?.let { Route.Edit(EditorTarget(it)) }
                    s == "settings" -> Route.Settings
                    s == "archive" -> Route.Archive
                    s == "deleted" -> Route.Deleted
                    s == "help" -> Route.Help
                    s == "labels" -> Route.Labels()
                    else -> null
                }
            }
            return if (routes.firstOrNull() == Route.Notes) routes else listOf(Route.Notes) + routes
        }
    }
}
