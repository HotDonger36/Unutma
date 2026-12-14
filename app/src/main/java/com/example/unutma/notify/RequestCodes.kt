package com.example.unutma.notify


/**
 * Request codes for every PendingIntent the app hands to Android (notifications, alarms, widgets),
 * in one place so they never overlap. Widget intents also carry a unique data URI, so two widgets'
 * taps are never merged even if their numbers met.
 */
object RequestCodes {
    // ─── Notifications: noteId × 10 + one of these ──────────────────────────
    const val OPEN_FROM_REMINDER = 1
    const val REMINDER_DONE = 2
    const val REMINDER_SNOOZE = 3
    const val OPEN_FROM_PIN = 4
    const val PIN_DISMISSED = 5
    const val PIN_UNPIN = 6
    fun notification(noteId: Int, slot: Int) = noteId * 10 + slot

    // ─── Alarms: 1 000 000 + noteId × 10 + one of these ─────────────────────
    const val ALARM_REMIND = 1
    const val ALARM_EXPIRE = 2
    const val ALARM_MAINTENANCE = 9 // with note id 0
    fun alarm(noteId: Int, slot: Int) = 1_000_000 + noteId * 10 + slot

    // ─── Home screen widgets: one fixed code, or a base + the widget's id ───
    const val QUICK_OPEN_APP = 40_001
    const val QUICK_NEW_NOTE = 40_002
    const val QUICK_NEW_LIST = 40_003
    const val QUICK_VOICE = 40_004
    const val WIDGET_SETTINGS = 50_000
    const val COUNTDOWN_OPEN = 60_000
    const val LIST_OPEN = 62_000
    const val LIST_TICK = 63_000
    const val NOTE_OPEN = 64_000
    const val DAILY_OPEN = 65_000
    const val RING_OPEN = 66_000
    const val NEXT_UP_OPEN = 67_000
    const val NEXT_UP_CARD = 67_500
    const val STREAK_OPEN = 68_000
    const val NOTES_OPEN_NOTE = 70_000
    const val NOTES_NEW_NOTE = 71_000
    const val AGENDA_OPEN = 80_000
    const val AGENDA_NEW_EVENT = 81_000
    const val NEXT_EVENT_OPEN = 82_000
    const val WEEK_OPEN = 83_000
    const val AGENDA_OPEN_EVENT = 84_000
}
