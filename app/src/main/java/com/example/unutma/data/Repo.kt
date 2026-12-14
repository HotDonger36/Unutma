package com.example.unutma.data

import android.content.Context
import androidx.room.withTransaction
import com.example.unutma.Label
import com.example.unutma.NOTE_TYPE_LIST
import com.example.unutma.NOTE_TYPE_TEXT
import com.example.unutma.Note
import com.example.unutma.NoteDatabase
import com.example.unutma.R
import com.example.unutma.RESET_NONE
import com.example.unutma.notify.Alarms
import com.example.unutma.notify.Notifier
import com.example.unutma.util.DateDetector
import com.example.unutma.util.Lang
import com.example.unutma.util.logWarn
import com.example.unutma.widget.Widgets
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/**
 * Every change to a note or label goes through here, so reminders, the notification-bar pin and
 * home screen widgets always match what is in the database.
 *
 * Changes to a note that already exists use [edit] / [editAll]: they read the newest row and apply
 * the change to it inside one database transaction, so two changes at the same moment (a widget
 * tick and a reminder, say) never undo each other.
 */
object Repo {
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /**
     * Outlives screens: a save started when you press back still finishes. A failure in here is
     * logged instead of crashing the app.
     */
    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> logWarn("Background work failed", e) },
    )

    private fun db(ctx: Context) = NoteDatabase.getInstance(ctx)
    fun notes(ctx: Context) = db(ctx).noteDao()
    fun labels(ctx: Context) = db(ctx).labelDao()

    // ─── Writing notes ───────────────────────────────────────────────────────

    /** Inserts a new note (id 0) or writes [note] over the saved one. Returns the saved note (with its id). */
    suspend fun save(ctx: Context, note: Note, touch: Boolean = true): Note {
        val now = System.currentTimeMillis()
        val saved = if (note.id == 0) {
            val n = note.copy(createdAt = now, updatedAt = now)
            n.copy(id = notes(ctx).insert(n).toInt())
        } else {
            val n = if (touch) note.copy(updatedAt = now) else note
            notes(ctx).update(n)
            n
        }
        afterChange(ctx, saved)
        return saved
    }

    /**
     * Adds a note brought in from a backup or Google Keep, keeping its own created/edited dates
     * (0 means "now"). Widgets are redrawn once by the caller when the whole import is done.
     */
    suspend fun importNote(ctx: Context, note: Note): Note {
        val now = System.currentTimeMillis()
        val created = note.createdAt.takeIf { it > 0 } ?: now
        val n = note.copy(id = 0, createdAt = created, updatedAt = note.updatedAt.takeIf { it > 0 } ?: created)
        val saved = n.copy(id = notes(ctx).insert(n).toInt())
        afterChange(ctx, saved, refreshWidgets = false)
        return saved
    }

    /**
     * Changes one saved note: [change] gets the newest version from the database and returns the new
     * one, or null to leave it as it is. Returns the note as it is now saved (changed or not), or null
     * if it doesn't exist (any more). [touch] = false for changes the app makes by itself (a reminder
     * firing, snooze, unpin), so "edited" and "Newest first" aren't affected.
     */
    suspend fun edit(ctx: Context, id: Int, touch: Boolean = true, change: (Note) -> Note?): Note? {
        val now = System.currentTimeMillis()
        var changed = false
        val result = db(ctx).withTransaction {
            val current = notes(ctx).get(id) ?: return@withTransaction null
            val next = change(current)
            if (next == null || next == current) current
            else {
                val n = if (touch) next.copy(updatedAt = now) else next
                notes(ctx).update(n)
                changed = true
                n
            }
        } ?: return null
        if (changed) afterChange(ctx, result)
        return result
    }

    /** [edit] for several notes at once (without touching "edited"); widgets are redrawn once at the end. */
    suspend fun editAll(ctx: Context, ids: Collection<Int>, change: (Note) -> Note?): List<Note> {
        if (ids.isEmpty()) return emptyList()
        val saved = db(ctx).withTransaction {
            ids.mapNotNull { id ->
                val current = notes(ctx).get(id) ?: return@mapNotNull null
                val next = change(current)?.takeIf { it != current } ?: return@mapNotNull null
                notes(ctx).update(next)
                next
            }
        }
        for (n in saved) afterChange(ctx, n, refreshWidgets = false)
        Widgets.refreshAll(ctx)
        return saved
    }

    private suspend fun afterChange(ctx: Context, note: Note, refreshWidgets: Boolean = true) {
        // How much is ticked today, for routine streaks and week squares. (The reset after midnight
        // happens on the new day, so it never lowers yesterday.)
        if (!note.isArchived && !note.isLocked) Routines.record(ctx, note)
        Alarms.syncNote(ctx, note)
        val labelKey = note.labelId?.let { id -> labels(ctx).all().firstOrNull { it.id == id }?.color }
        Notifier.syncPin(ctx, note, labelKey)
        if (refreshWidgets) Widgets.refreshForNote(ctx, note.id)
    }

    /** Delete = move to Recently deleted; it is purged after the time set in Settings. */
    suspend fun delete(ctx: Context, ids: Collection<Int>) = archive(ctx, ids, deleted = true)

    suspend fun archive(ctx: Context, ids: Collection<Int>, deleted: Boolean) {
        val now = System.currentTimeMillis()
        editAll(ctx, ids) { it.copy(isArchived = true, deletedAt = if (deleted) now else null, pinnedToBar = false) }
    }

    suspend fun restore(ctx: Context, ids: Collection<Int>) {
        val now = System.currentTimeMillis()
        editAll(ctx, ids) { it.copy(isArchived = false, deletedAt = null, expiresAt = it.expiresAt?.takeIf { e -> e > now }) }
    }

    suspend fun deleteForever(ctx: Context, ids: Collection<Int>) {
        val list = ids.mapNotNull { notes(ctx).get(it) }
        for (n in list) {
            Alarms.cancelNote(ctx, n.id)
            Notifier.cancelPin(ctx, n.id)
            Notifier.cancelReminder(ctx, n.id)
            Routines.forget(ctx, n.id)
            deleteFiles(parseBlocks(n).mediaPaths())
        }
        notes(ctx).deleteByIds(list.map { it.id })
        Widgets.refreshAll(ctx)
    }

    private fun deleteFiles(paths: List<String>) {
        for (p in paths) {
            val f = File(p)
            if (f.exists() && !f.delete()) logWarn("Couldn't delete $p")
        }
    }

    // ─── Changes from the notes list ─────────────────────────────────────────

    suspend fun setLabel(ctx: Context, ids: Collection<Int>, labelId: Int?) =
        editAll(ctx, ids) { it.copy(labelId = labelId) }

    /** Pins the notes to the top of their section, or unpins them when they all are pinned already. */
    suspend fun togglePinTop(ctx: Context, ids: Collection<Int>) {
        val pin = !ids.mapNotNull { notes(ctx).get(it) }.all { it.isPinned }
        editAll(ctx, ids) { it.copy(isPinned = pin) }
    }

    /** Locks the notes and encrypts them straight away. */
    suspend fun lock(ctx: Context, ids: Collection<Int>) {
        editAll(ctx, ids) { it.copy(isLocked = true) }
        sealLockedNotes(ctx)
    }

    // ─── Labels ──────────────────────────────────────────────────────────────

    /** Adds a label at the end of the list. Returns its id. */
    suspend fun addLabel(ctx: Context, name: String, color: String): Int {
        val pos = (labels(ctx).all().maxOfOrNull { it.position } ?: -1) + 1
        return labels(ctx).insert(Label(name = name, color = color, position = pos)).toInt()
    }

    /** Renames or recolours a label; pinned notes in it are redrawn in the new colour. */
    suspend fun updateLabel(ctx: Context, label: Label) {
        labels(ctx).update(label)
        for (n in notes(ctx).activeNow()) if (n.labelId == label.id && n.pinnedToBar) Notifier.syncPin(ctx, n, label.color)
        Widgets.refreshAll(ctx)
    }

    /** Deletes a label; its notes stay, without a label. */
    suspend fun deleteLabel(ctx: Context, label: Label) {
        setLabel(ctx, notes(ctx).all().filter { it.labelId == label.id }.map { it.id }, null)
        labels(ctx).delete(label)
        Widgets.refreshAll(ctx)
    }

    /** Saves the order of the labels (their tabs and sections). */
    suspend fun reorderLabels(ctx: Context, ordered: List<Label>) {
        db(ctx).withTransaction {
            ordered.forEachIndexed { i, l -> if (l.position != i) labels(ctx).update(l.copy(position = i)) }
        }
        Widgets.refreshAll(ctx)
    }

    // ─── Housekeeping ────────────────────────────────────────────────────────

    /**
     * Runs on app start, on boot and once a day: purges old deleted notes, archives expired notes,
     * resets routines whose period has rolled over and tidies up unused files.
     */
    suspend fun maintenance(ctx: Context) {
        val now = System.currentTimeMillis()
        val days = Prefs.get(ctx).current.archiveDays
        val all = notes(ctx).all()
        if (days != ARCHIVE_FOREVER) {
            val purge = all.filter { it.isArchived && it.deletedAt != null && now - it.deletedAt >= days * DAY_MS }
            if (purge.isNotEmpty()) deleteForever(ctx, purge.map { it.id })
        }

        val due = all.filter { !it.isArchived && (isExpired(it, now) || resetIfDue(it, now) != null) }.map { it.id }
        // Worked out again on the newest version of each note, in case it changed meanwhile.
        val changed = editAll(ctx, due) { n ->
            when {
                n.isArchived -> null
                isExpired(n, now) -> n.copy(isArchived = true, deletedAt = now, pinnedToBar = false)
                else -> resetIfDue(n, now)
            }
        }
        if (changed.isEmpty()) Widgets.refreshAll(ctx) // countdowns change every day
        sealLockedNotes(ctx)
        cleanOrphanMedia(ctx)
        cleanTempFiles(ctx)
        Alarms.scheduleMaintenance(ctx)
    }

    private fun isExpired(n: Note, now: Long) = n.expiresAt != null && n.expiresAt <= now

    /**
     * Encrypts locked notes that aren't encrypted yet (notes locked before encryption existed, or
     * locked from the notes list). Needs no fingerprint; does nothing without a phone screen lock.
     */
    suspend fun sealLockedNotes(ctx: Context) {
        val todo = notes(ctx).all().filter { it.isLocked && !Vault.isSealed(it.description) }
        if (todo.isEmpty() || !Vault.available(ctx)) return
        editAll(ctx, todo.map { it.id }) { n ->
            if (!n.isLocked || Vault.isSealed(n.description)) null
            else n.copy(description = Vault.seal(n.description, parseBlocks(n).mediaPaths(), Vault.newKey()))
        }
    }

    /** Unlocking from the notes list (right after the fingerprint check): decrypts and saves as normal notes. */
    suspend fun unlockNotes(ctx: Context, ids: Collection<Int>): Boolean {
        var ok = true
        editAll(ctx, ids) { n ->
            if (!Vault.isSealed(n.description)) n.copy(isLocked = false)
            else Vault.open(n.description)?.let { (plain, _) -> n.copy(description = plain, isLocked = false) }
                ?: run { ok = false; null }
        }
        return ok
    }

    /** Pictures/voice clips removed from a note in the editor stay until here, so Undo can bring them back. */
    private suspend fun cleanOrphanMedia(ctx: Context) {
        val used = notes(ctx).all().flatMap { parseBlocks(it).mediaPaths() }.toHashSet()
        val dayAgo = System.currentTimeMillis() - DAY_MS
        for (dir in listOf("images", "audio")) {
            File(ctx.filesDir, dir).listFiles()?.forEach { f ->
                if (f.absolutePath !in used && f.lastModified() < dayAgo) f.delete()
            }
        }
    }

    /**
     * Shared PDFs, pictures and backups wait in the cache only until the app they were shared to has
     * read them: after an hour they go. That matters most for a shared backup, which holds locked
     * notes unencrypted.
     */
    private fun cleanTempFiles(ctx: Context) {
        val hourAgo = System.currentTimeMillis() - 60 * 60 * 1000L
        File(ctx.cacheDir, "exports").listFiles()?.forEach { f -> if (f.lastModified() < hourAgo) f.delete() }
    }

    // ─── Routines and checkboxes ─────────────────────────────────────────────

    /** Returns the note with every box unticked if its reset period has rolled over, else null. */
    fun resetIfDue(n: Note, now: Long = System.currentTimeMillis()): Note? {
        if (n.resetMode == RESET_NONE) return null
        if (n.lastResetAt >= Routines.periodStart(n.resetMode, now)) return null
        val blocks = parseBlocks(n)
        val hadTicks = blocks.any { it is CheckBlock && it.checked }
        val newBlocks = blocks.map { if (it is CheckBlock) it.copy(checked = false) else it }
        return n.copy(
            description = if (hadTicks) serializeBlocks(newBlocks) else n.description,
            lastResetAt = now,
        )
    }

    /** Ticks/unticks the [checkIndex]-th checkbox that has text (from a widget or the pinned notification). */
    suspend fun toggleCheck(ctx: Context, noteId: Int, checkIndex: Int) {
        edit(ctx, noteId) { n ->
            // A locked note's body is encrypted: parsing it gives only its pictures, and writing that
            // back would wipe the text. Widgets don't offer ticks for locked notes; this is the backstop.
            if (n.isLocked || Vault.isSealed(n.description)) return@edit null
            var i = -1
            val blocks = parseBlocks(n).map {
                if (it is CheckBlock && it.text.isNotBlank()) {
                    i++
                    if (i == checkIndex) it.copy(checked = !it.checked) else it
                } else it
            }
            if (i < checkIndex) null else n.copy(description = serializeBlocks(blocks))
        }
    }

    // ─── Reminders and the notification bar ──────────────────────────────────

    /** A reminder went off: clears it, or for a nagging reminder sets the next one. */
    suspend fun reminderFired(ctx: Context, id: Int, now: Long = System.currentTimeMillis()) {
        edit(ctx, id, touch = false) { n -> n.copy(reminderAt = if (n.nagMinutes > 0) now + n.nagMinutes * 60_000L else null) }
    }

    suspend fun reminderDone(ctx: Context, id: Int) {
        Notifier.cancelReminder(ctx, id)
        edit(ctx, id, touch = false) { it.copy(reminderAt = null) }
    }

    suspend fun snooze(ctx: Context, id: Int, minutes: Int) {
        Notifier.cancelReminder(ctx, id)
        edit(ctx, id, touch = false) { it.copy(reminderAt = System.currentTimeMillis() + minutes * 60_000L) }
    }

    suspend fun unpinFromBar(ctx: Context, id: Int) {
        edit(ctx, id, touch = false) { it.copy(pinnedToBar = false) }
    }

    // ─── Talk to create ──────────────────────────────────────────────────────

    private val LIST_SPEECH = Regex("^(?:(.{1,30}?)\\s+)?(?:list|checklist)\\b[:,]?\\s*(.*)$", RegexOption.IGNORE_CASE)
    private val ITEM_SEPARATOR = Regex(",|\\s+and\\s+|\\s+e\\s+", RegexOption.IGNORE_CASE)
    private val REMIND_ME = Regex("^remind me (?:to )?", RegexOption.IGNORE_CASE)

    /**
     * Talk-to-create. "Shopping list eggs, milk and bread" becomes a checklist;
     * "Remind me to call the bank tomorrow at 10" becomes a note with a reminder;
     * anything else becomes a text note.
     */
    suspend fun createFromSpeech(ctx: Context, spoken: String, preferList: Boolean): Note {
        val text = spoken.trim()
        val listMatch = LIST_SPEECH.find(text)
        val note: Note = if (preferList || listMatch != null) {
            val prefix = listMatch?.groupValues?.get(1)?.trim().orEmpty()
            val rest = listMatch?.groupValues?.get(2) ?: text
            val items = rest.split(ITEM_SEPARATOR)
                .map { it.trim().trimEnd('.') }
                .filter { it.isNotEmpty() }
                .map { CheckBlock(text = it.replaceFirstChar { c -> c.uppercase() }) }
            val title = when {
                listMatch == null -> ""
                prefix.isNotEmpty() -> "${prefix.replaceFirstChar { it.uppercase() }} list"
                else -> Lang.str(R.string.list)
            }
            Note(title = title, type = NOTE_TYPE_LIST, description = serializeBlocks(items.ifEmpty { listOf(CheckBlock()) }))
        } else {
            val found = DateDetector.detect(text, System.currentTimeMillis())
            Note(
                title = "",
                type = NOTE_TYPE_TEXT,
                description = serializeBlocks(listOf(TextBlock(text = text.replace(REMIND_ME, "").replaceFirstChar { it.uppercase() }))),
                reminderAt = if (REMIND_ME.containsMatchIn(text) && found != null) found.at else null,
            )
        }
        return save(ctx, note)
    }
}
