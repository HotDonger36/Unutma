package com.example.unutma

import com.example.unutma.data.CheckBlock
import com.example.unutma.data.SortOrder
import com.example.unutma.data.TextBlock
import com.example.unutma.ui.NoteFilter
import com.example.unutma.ui.NoteRow
import com.example.unutma.ui.NoteSection
import com.example.unutma.ui.noteSections
import com.example.unutma.ui.sortRows
import com.example.unutma.ui.visibleRows
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which notes the list shows, in which sections and order. */
class NoteSectionsTest {
    private val work = Label(id = 1, name = "Work")
    private val home = Label(id = 2, name = "Home")
    private val labels = listOf(work, home)

    private fun row(id: Int, title: String, labelId: Int? = null, updated: Long = id.toLong(), pinned: Boolean = false,
                    locked: Boolean = false, body: String = "", check: Boolean = false, reminder: Long? = null) =
        NoteRow(
            Note(id = id, title = title, labelId = labelId, updatedAt = updated, isPinned = pinned, isLocked = locked, reminderAt = reminder),
            if (check) listOf(CheckBlock(text = body)) else listOf(TextBlock(text = body)),
        )

    private fun ids(rows: List<NoteRow>) = rows.map { it.note.id }

    @Test fun searchLooksInTitlesTextAndLabelNames() {
        val rows = listOf(row(1, "Dentist", body = "bring card"), row(2, "Milk", labelId = 2), row(3, "Secret", locked = true, body = "card pin"))
        assertEquals(listOf(1), ids(visibleRows(rows, labels, null, "CARD", emptySet())))   // the locked note's text isn't searched
        assertEquals(listOf(2), ids(visibleRows(rows, labels, null, "home", emptySet())))   // by label name
        assertEquals(listOf(3), ids(visibleRows(rows, labels, null, "secret", emptySet())))
    }

    @Test fun tabsAndFilters() {
        val rows = listOf(row(1, "a", labelId = 1, check = true, body = "x"), row(2, "b", labelId = 1), row(3, "c", reminder = 5L))
        assertEquals(listOf(1, 2), ids(visibleRows(rows, labels, 1, "", emptySet())))
        assertEquals(listOf(1), ids(visibleRows(rows, labels, null, "", setOf(NoteFilter.LISTS))))
        assertEquals(listOf(3), ids(visibleRows(rows, labels, null, "", setOf(NoteFilter.REMINDERS))))
    }

    @Test fun pinnedNotesStayOnTop() {
        val rows = listOf(row(1, "old pinned", updated = 1, pinned = true), row(2, "new", updated = 9), row(3, "mid", updated = 5))
        assertEquals(listOf(1, 2, 3), ids(sortRows(rows, SortOrder.NEWEST, null)))
        assertEquals(listOf(1, 3, 2), ids(sortRows(rows, SortOrder.OLDEST, null)))
        assertEquals(listOf(1, 3, 2), ids(sortRows(rows, SortOrder.TITLE_AZ, null)))
    }

    @Test fun yourOwnOrderPutsNewNotesFirst() {
        val rows = listOf(row(1, "a"), row(2, "b"), row(3, "c", updated = 99))
        // You dragged 2 above 1; note 3 is new since.
        assertEquals(listOf(3, 2, 1), ids(sortRows(rows, SortOrder.CUSTOM, listOf(2, 1))))
    }

    @Test fun comingUpFirstSortsByTheNearestDate() {
        val rows = listOf(row(1, "none"), row(2, "later", reminder = 200), row(3, "sooner", reminder = 100))
        assertEquals(listOf(3, 2, 1), ids(sortRows(rows, SortOrder.UPCOMING, null)))
    }

    @Test fun sectionsFollowTheLabelsOrder() {
        val rows = listOf(row(1, "a", labelId = 2), row(2, "b"), row(3, "c", labelId = 1), row(4, "d", labelId = 77))
        val all = noteSections(rows, labels, null) { r, _ -> r }
        // Notes whose label is gone count as having none.
        assertEquals(listOf(NoteSection.NO_LABEL, "l1", "l2"), all.map { it.key })
        assertEquals(listOf(2, 4), ids(all[0].rows))
        val workOnly = noteSections(rows, labels, 1) { r, _ -> r }
        assertEquals(listOf("l1"), workOnly.map { it.key })
    }
}
