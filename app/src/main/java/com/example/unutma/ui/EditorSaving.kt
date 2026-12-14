package com.example.unutma.ui

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import com.example.unutma.Note
import com.example.unutma.data.Repo
import com.example.unutma.data.Vault
import com.example.unutma.data.mediaPaths
import com.example.unutma.data.mergeEdits
import com.example.unutma.data.parseBlocks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Saving for the note editor. Only what you changed in the editor is written: everything else is
 * taken from the newest saved version, so a reminder firing or a widget tick while the note is open
 * isn't undone (see [mergeEdits]). Changes made elsewhere also show up in the open editor.
 */
internal class EditorSaver(private val ctx: Context, private val s: EditorState) {
    private val lock = Mutex()

    /** Encrypts the body of a locked note (when the phone has a screen lock to protect the key). */
    private fun sealIfLocked(n: Note): Note =
        if (!n.isLocked || Vault.isSealed(n.description) || !Vault.available(ctx)) n
        else n.copy(description = Vault.seal(n.description, parseBlocks(n).mediaPaths(), s.vaultKey ?: Vault.newKey().also { s.vaultKey = it }))

    /**
     * Saves your changes, if there are any. An emptied note isn't saved while you type (you may be
     * about to write something new); when you leave it ([closing]), it goes to Recently deleted, where
     * it can still be brought back.
     */
    suspend fun persist(closing: Boolean = false) = lock.withLock {
        withContext(NonCancellable + Dispatchers.IO) {
            val v = s.version
            if (v == s.savedVersion) return@withContext // nothing changed since the last save
            if (s.isEmpty()) {
                if (!closing) return@withContext
                s.savedVersion = v
                if (s.note.id != 0 && s.mediaPaths().isEmpty()) {
                    Repo.delete(ctx, listOf(s.note.id))
                    withContext(Dispatchers.Main) { s.note = s.note.copy(id = 0) }
                }
                return@withContext
            }
            s.savedVersion = v
            val mine = s.toNote() // the body unencrypted
            val base = s.base
            var written = mine
            val saved = if (mine.id == 0) Repo.save(ctx, sealIfLocked(mine))
            else Repo.edit(ctx, mine.id) { latest ->
                val merged = mergeEdits(base, mine, latest)
                // Only this editor changes a locked note's body, and it holds it unencrypted.
                val locked = base.isLocked || mine.isLocked || merged.isLocked
                written = if (locked) merged.copy(description = mine.description) else merged
                sealIfLocked(written)
            } ?: Repo.save(ctx, sealIfLocked(mine.copy(id = 0))) // deleted elsewhere meanwhile: keep what you wrote
            withContext(Dispatchers.Main) {
                val now = written.copy(
                    id = saved.id, createdAt = saved.createdAt, updatedAt = saved.updatedAt,
                    isArchived = saved.isArchived, deletedAt = saved.deletedAt,
                )
                // Fields you changed while this was saving keep your new values.
                s.note = mergeEdits(base = mine, mine = s.note, latest = now)
                // The body came from elsewhere (a widget tick, say): show it, unless you've typed since.
                var body = now.description
                if (body != mine.description && !s.hasUnsavedEdits) {
                    s.applyOutside(parseBlocks(body, now.type))
                    body = s.toNote().description
                }
                s.base = now.copy(description = body)
                s.saveStatus = "saved"
            }
        }
    }

    /**
     * A change made elsewhere while the note is open (a reminder going off, Unpin in the notification,
     * a tick from a widget, the midnight reset): it shows here and isn't saved over. The body is only
     * swapped while there are no unsaved edits; otherwise your edits win when they're saved.
     */
    fun showOutsideChange(latest: Note) {
        s.note = mergeEdits(base = s.base, mine = s.note, latest = latest)
        val locked = latest.isLocked || s.base.isLocked || s.note.isLocked
        var body = s.base.description
        if (!locked && !s.hasUnsavedEdits && latest.description != s.base.description) {
            s.applyOutside(parseBlocks(latest))
            body = s.toNote().description
        }
        s.base = latest.copy(title = s.base.title, description = body)
    }
}

/** Saves [s] a moment after every change and when the editor closes, and follows outside changes. */
@Composable
internal fun rememberEditorSaver(s: EditorState, allNotes: List<Note>): EditorSaver {
    val ctx = LocalContext.current.applicationContext
    val saver = remember(s) { EditorSaver(ctx, s) }
    LaunchedEffect(s) {
        snapshotFlow { s.version }.drop(1).collectLatest {
            s.saveStatus = "editing"
            delay(450)
            saver.persist()
        }
    }
    // Leaving the editor: the last save runs in the app's own scope, so it finishes after the screen closes.
    DisposableEffect(s) { onDispose { Repo.scope.launch { saver.persist(closing = true) } } }
    val latestRow = allNotes.firstOrNull { it.id == s.note.id && it.id != 0 }
    LaunchedEffect(latestRow) { latestRow?.let(saver::showOutsideChange) }
    return saver
}
