package com.example.unutma.ui

import androidx.annotation.StringRes
import com.example.unutma.Label
import com.example.unutma.Note
import com.example.unutma.R
import com.example.unutma.data.Block
import com.example.unutma.data.SortOrder
import com.example.unutma.data.checkProgress
import com.example.unutma.data.hasAudio
import com.example.unutma.data.hasChecks
import com.example.unutma.data.hasImage
import com.example.unutma.data.hasText
import com.example.unutma.data.noteDisplayTitle
import com.example.unutma.data.plainText
import com.example.unutma.data.previewLine

// What the notes list shows and in which order: plain Kotlin, unit-tested (NoteSectionsTest).

/** A note with its parsed body, so the list doesn't re-read it on every frame (made off the main thread). */
class NoteRow(val note: Note, val blocks: List<Block>) {
    val title = noteDisplayTitle(note, blocks)
    val preview = blocks.previewLine()
    val progress = blocks.checkProgress()
    val search: String by lazy { (note.title + "\n" + blocks.plainText()).lowercase() }
    /** The next date this note cares about, for "Coming up first". */
    val nextDate: Long? = listOfNotNull(note.reminderAt, note.countdownAt, note.expiresAt).minOrNull()
}

/** The search filter chips. */
enum class NoteFilter(@StringRes val label: Int, val test: (NoteRow) -> Boolean) {
    LISTS(R.string.checklists, { it.blocks.hasChecks() }),
    TEXT(R.string.text, { it.blocks.hasText() }),
    REMINDERS(R.string.reminders, { it.note.reminderAt != null }),
    DATES(R.string.dates, { it.note.countdownAt != null || it.note.expiresAt != null }),
    IMAGES(R.string.images, { it.blocks.hasImage() }),
    VOICE(R.string.voice, { it.blocks.hasAudio() }),
    BAR(R.string.in_notification_bar, { it.note.pinnedToBar }),
    LOCKED(R.string.locked, { it.note.isLocked }),
}

/** One section of the list: the notes without a label ([label] null, key "none"), or one label's ("l<id>"). */
data class NoteSection(val key: String, val label: Label?, val rows: List<NoteRow>) {
    companion object {
        const val NO_LABEL = "none"
        fun keyOf(labelId: Int) = "l$labelId"
    }
}

/**
 * The notes to show: in the label [tab] (null = all), matching every word of [query] (in the title,
 * the text, or the label's name; locked notes only by title) and every filter.
 */
fun visibleRows(rows: List<NoteRow>, labels: List<Label>, tab: Int?, query: String, filters: Set<NoteFilter>): List<NoteRow> {
    val q = query.trim().lowercase()
    val labelNames = labels.associate { it.id to it.name.lowercase() }
    return rows.filter { r ->
        (tab == null || r.note.labelId == tab) &&
            (q.isEmpty() || (if (r.note.isLocked) r.note.title.lowercase().contains(q) else r.search.contains(q)) ||
                r.note.labelId?.let { labelNames[it] }?.contains(q) == true) &&
            filters.all { f -> f.test(r) }
    }
}

/**
 * Sorts one section. With [customOrder] (your own order, from dragging) notes keep that order and new
 * ones go on top, newest first. Pinned notes always stay above the others.
 */
fun sortRows(list: List<NoteRow>, sortOrder: SortOrder, customOrder: List<Int>?): List<NoteRow> {
    val ordered = if (customOrder != null) {
        val idx = customOrder.withIndex().associate { it.value to it.index }
        list.sortedWith(compareBy<NoteRow> { idx[it.note.id] ?: -1 }.thenByDescending { it.note.updatedAt })
    } else when (sortOrder) {
        SortOrder.NEWEST, SortOrder.CUSTOM -> list.sortedWith(compareByDescending<NoteRow> { it.note.updatedAt }.thenByDescending { it.note.id })
        SortOrder.OLDEST -> list.sortedWith(compareBy<NoteRow> { it.note.updatedAt }.thenBy { it.note.id })
        SortOrder.TITLE_AZ -> list.sortedBy { it.title.lowercase() }
        SortOrder.TITLE_ZA -> list.sortedByDescending { it.title.lowercase() }
        SortOrder.UPCOMING -> list.sortedWith(compareBy<NoteRow> { it.nextDate ?: Long.MAX_VALUE }.thenByDescending { it.note.updatedAt })
    }
    return ordered.sortedByDescending { it.note.isPinned } // stable: pinned first, order kept
}

/**
 * Notes without a label first (only on the All tab), then a section per label in the labels' order.
 * Empty sections are left out. [sort] orders one section, given its key.
 */
fun noteSections(visible: List<NoteRow>, labels: List<Label>, tab: Int?, sort: (rows: List<NoteRow>, key: String) -> List<NoteRow>): List<NoteSection> {
    val labelIds = labels.map { it.id }.toSet()
    val out = ArrayList<NoteSection>()
    if (tab == null) {
        val r = visible.filter { it.note.labelId == null || it.note.labelId !in labelIds }
        if (r.isNotEmpty()) out += NoteSection(NoteSection.NO_LABEL, null, sort(r, NoteSection.NO_LABEL))
    }
    for (l in labels) {
        if (tab != null && tab != l.id) continue
        val key = NoteSection.keyOf(l.id)
        val r = visible.filter { it.note.labelId == l.id }
        if (r.isNotEmpty()) out += NoteSection(key, l, sort(r, key))
    }
    return out
}
