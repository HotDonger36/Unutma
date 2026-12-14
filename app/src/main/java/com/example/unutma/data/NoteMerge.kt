package com.example.unutma.data

import com.example.unutma.Note

/**
 * Three-way merge for a note that was open in the editor while something else changed it: a
 * reminder firing or re-arming its nag, a tick from a widget or the pinned notification, the
 * midnight reset, Unpin in the notification.
 *
 * [base] is the note as the editor last loaded or saved it, [mine] is the editor's version now and
 * [latest] is what the database holds now. Each field the editor changed comes from [mine]; every
 * other field comes from [latest], so changes made elsewhere aren't overwritten with old values.
 *
 * The same rule also brings outside changes into an open editor: merge with the editor's own note
 * as [mine] and the new database row as [latest].
 *
 * id, archived/deleted state and the created/updated times always come from [latest].
 * Plain Kotlin, so it is unit-tested (NoteMergeTest).
 */
fun mergeEdits(base: Note, mine: Note, latest: Note): Note {
    fun <T> pick(field: (Note) -> T): T = if (field(mine) != field(base)) field(mine) else field(latest)
    return latest.copy(
        title = pick { it.title },
        description = pick { it.description },
        type = pick { it.type },
        color = pick { it.color },
        isPinned = pick { it.isPinned },
        labelId = pick { it.labelId },
        reminderAt = pick { it.reminderAt },
        nagMinutes = pick { it.nagMinutes },
        countdownAt = pick { it.countdownAt },
        expiresAt = pick { it.expiresAt },
        resetMode = pick { it.resetMode },
        lastResetAt = pick { it.lastResetAt },
        pinnedToBar = pick { it.pinnedToBar },
        isLocked = pick { it.isLocked },
    )
}
