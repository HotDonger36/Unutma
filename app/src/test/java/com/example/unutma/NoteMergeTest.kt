package com.example.unutma

import com.example.unutma.data.mergeEdits
import org.junit.Assert.assertEquals
import org.junit.Test

/** An open editor saves only what it changed, so changes made elsewhere meanwhile are kept. */
class NoteMergeTest {
    private val base = Note(id = 7, title = "Dentist", description = "body", reminderAt = 1_000L, nagMinutes = 10, labelId = 1)

    @Test fun aNagThatReArmedMeanwhileIsKept() {
        // The reminder fired while the note was open and moved itself 10 minutes on;
        // you only changed the text.
        val latest = base.copy(reminderAt = 601_000L)
        val mine = base.copy(description = "new body")
        val merged = mergeEdits(base, mine, latest)
        assertEquals(601_000L, merged.reminderAt)
        assertEquals("new body", merged.description)
    }

    @Test fun bothSidesChangingDifferentFieldsKeepsBoth() {
        val latest = base.copy(pinnedToBar = false, isPinned = true)
        val mine = base.copy(labelId = 2)
        val merged = mergeEdits(base, mine, latest)
        assertEquals(2, merged.labelId)
        assertEquals(true, merged.isPinned)
    }

    @Test fun aFieldYouChangedWins() {
        val latest = base.copy(reminderAt = 601_000L)
        val mine = base.copy(reminderAt = null)
        assertEquals(null, mergeEdits(base, mine, latest).reminderAt)
    }

    @Test fun aBodyTickedElsewhereIsKeptWhenYouOnlyChangedDetails() {
        val latest = base.copy(description = "ticked from a widget")
        val mine = base.copy(countdownAt = 5L)
        val merged = mergeEdits(base, mine, latest)
        assertEquals("ticked from a widget", merged.description)
        assertEquals(5L, merged.countdownAt)
    }

    @Test fun archivedStateAndDatesComeFromTheDatabase() {
        val latest = base.copy(isArchived = true, deletedAt = 9L, updatedAt = 99L)
        val merged = mergeEdits(base, base.copy(title = "Dentist at 10"), latest)
        assertEquals(true, merged.isArchived)
        assertEquals(9L, merged.deletedAt)
        assertEquals(99L, merged.updatedAt)
        assertEquals("Dentist at 10", merged.title)
    }
}
