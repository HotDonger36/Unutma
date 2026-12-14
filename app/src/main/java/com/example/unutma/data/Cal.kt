package com.example.unutma.data

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.example.unutma.R
import com.example.unutma.util.Fmt
import com.example.unutma.util.Lang
import com.example.unutma.util.logWarn
import java.util.Calendar
import java.util.TimeZone

/** One occurrence of a calendar event (repeating events give one per day they happen). */
data class CalEvent(
    val eventId: Long,
    val begin: Long,
    val end: Long,
    val title: String,
    val allDay: Boolean,
    val calendarId: Long,
    val calendarName: String,
    val color: Int,
    val location: String?,
    val repeats: Boolean,
)

/** A calendar on the phone (Google accounts, or local ones). */
data class CalInfo(val id: Long, val name: String, val account: String, val color: Int, val writable: Boolean)

/**
 * Google Calendar, through Android's calendar storage (the events your Google account syncs to the
 * phone). Reading needs READ_CALENDAR, adding and deleting WRITE_CALENDAR. Every call reads or
 * writes on the calling thread, so call these off the main thread.
 */
object Cal {
    private const val DAY_MS = 24L * 60 * 60 * 1000

    fun canRead(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
    fun canWrite(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun calendars(ctx: Context): List<CalInfo> {
        if (!canRead(ctx)) return emptyList()
        val out = ArrayList<CalInfo>()
        val proj = arrayOf(
            CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME, CalendarContract.Calendars.CALENDAR_COLOR,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
        )
        try {
            ctx.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, proj, "${CalendarContract.Calendars.VISIBLE} = 1", null, null)?.use { c ->
                while (c.moveToNext()) out += CalInfo(
                    id = c.getLong(0), name = c.getString(1) ?: Lang.str(R.string.calendar), account = c.getString(2) ?: "",
                    color = c.getInt(3), writable = c.getInt(4) >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR,
                )
            }
        } catch (e: Exception) {
            logWarn("Couldn't list the phone's calendars", e)
        }
        return out
    }

    /** Every occurrence between [from] and [to] (epoch ms), earliest first. */
    fun events(ctx: Context, from: Long, to: Long): List<CalEvent> {
        if (!canRead(ctx)) return emptyList()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from); ContentUris.appendId(it, to)
        }.build()
        val proj = arrayOf(
            CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
            CalendarContract.Instances.TITLE, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.CALENDAR_ID,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME, CalendarContract.Instances.DISPLAY_COLOR,
            CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.RRULE,
        )
        val out = ArrayList<CalEvent>()
        try {
            ctx.contentResolver.query(uri, proj, "${CalendarContract.Instances.VISIBLE} = 1", null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
                while (c.moveToNext()) {
                    val allDay = c.getInt(4) == 1
                    // All-day events are stored at midnight UTC; move them to local midnight so they land on the right day.
                    val begin = if (allDay) utcDayToLocal(c.getLong(1)) else c.getLong(1)
                    val end = if (allDay) utcDayToLocal(c.getLong(2)) else c.getLong(2)
                    out += CalEvent(
                        eventId = c.getLong(0), begin = begin, end = end, title = c.getString(3)?.ifBlank { null } ?: Lang.str(R.string.no_title),
                        allDay = allDay, calendarId = c.getLong(5), calendarName = c.getString(6) ?: "",
                        color = c.getInt(7), location = c.getString(8)?.ifBlank { null }, repeats = !c.getString(9).isNullOrBlank(),
                    )
                }
            }
        } catch (e: Exception) {
            logWarn("Couldn't read the calendar's events", e)
        }
        // Day by day; all-day events first within a day, then by start time.
        return out.sortedWith(compareBy<CalEvent>({ Routines.dayOf(it.begin) }, { !it.allDay }, { it.begin }))
    }

    private fun utcDayToLocal(utcMs: Long): Long = Routines.startOf(utcMs / DAY_MS)

    /**
     * Adds an event. [repeat] is NONE / DAILY / WEEKLY / MONTHLY / YEARLY. It always alerts at its start;
     * [reminderMinutes] adds one more reminder that long before (null for none).
     * Returns the new event's id, or null if the calendar refused it.
     */
    fun insert(
        ctx: Context, calendarId: Long, title: String, start: Long, end: Long, allDay: Boolean,
        reminderMinutes: Int?, repeat: String,
    ): Long? {
        if (!canWrite(ctx)) return null
        val v = ContentValues()
        v.put(CalendarContract.Events.CALENDAR_ID, calendarId)
        v.put(CalendarContract.Events.TITLE, title)
        val (s, e) = if (allDay) localDayToUtc(start) to localDayToUtc(end).coerceAtLeast(localDayToUtc(start) + DAY_MS)
        else start to end.coerceAtLeast(start)
        v.put(CalendarContract.Events.DTSTART, s)
        v.put(CalendarContract.Events.ALL_DAY, if (allDay) 1 else 0)
        v.put(CalendarContract.Events.EVENT_TIMEZONE, if (allDay) "UTC" else TimeZone.getDefault().id)
        if (repeat == "NONE") v.put(CalendarContract.Events.DTEND, e)
        else {
            // Repeating events have a length instead of an end time.
            v.put(CalendarContract.Events.RRULE, "FREQ=$repeat")
            v.put(CalendarContract.Events.DURATION, duration(s, e, allDay))
        }
        return try {
            val uri = ctx.contentResolver.insert(CalendarContract.Events.CONTENT_URI, v) ?: return null
            val id = ContentUris.parseId(uri)
            setReminders(ctx, id, reminderMinutes)
            id
        } catch (ex: Exception) {
            logWarn("Couldn't add the event", ex)
            null
        }
    }

    private fun localDayToUtc(localMs: Long): Long = Routines.dayOf(localMs) * DAY_MS

    /** The repeat choices the event sheet offers itself; anything else is [REPEAT_CUSTOM]. */
    val SIMPLE_REPEATS = setOf("DAILY", "WEEKLY", "MONTHLY", "YEARLY")

    /** A repeat rule made in Google Calendar that the sheet can't show (every 2 weeks, on Mon and Wed, until June…). */
    const val REPEAT_CUSTOM = "CUSTOM"

    /**
     * What the event sheet needs to edit an event: its whole-series start, its calendar, its repeat
     * (NONE, one of [SIMPLE_REPEATS], or [REPEAT_CUSTOM]) and the extra reminder the sheet shows.
     */
    data class Details(val seriesStart: Long, val calendarId: Long, val rrule: String?, val repeat: String, val extraReminder: Int?)

    fun details(ctx: Context, eventId: Long): Details? {
        if (!canRead(ctx)) return null
        return try {
            val proj = arrayOf(CalendarContract.Events.DTSTART, CalendarContract.Events.RRULE, CalendarContract.Events.CALENDAR_ID)
            val (start, rrule, calId) = ctx.contentResolver.query(
                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId), proj, null, null, null,
            )?.use { c -> if (c.moveToFirst()) Triple(c.getLong(0), c.getString(1)?.ifBlank { null }, c.getLong(2)) else null } ?: return null
            val minutes = ArrayList<Int>()
            ctx.contentResolver.query(
                CalendarContract.Reminders.CONTENT_URI, arrayOf(CalendarContract.Reminders.MINUTES),
                "${CalendarContract.Reminders.EVENT_ID} = ?", arrayOf(eventId.toString()), null,
            )?.use { c -> while (c.moveToNext()) minutes += c.getInt(0) }
            Details(start, calId, rrule, repeatOf(rrule), minutes.filter { it > 0 }.minOrNull())
        } catch (e: Exception) {
            logWarn("Couldn't read the event's details", e)
            null
        }
    }

    /** "FREQ=WEEKLY" → WEEKLY; a rule with anything more (INTERVAL, BYDAY, UNTIL, COUNT…) → [REPEAT_CUSTOM]. */
    fun repeatOf(rrule: String?): String {
        if (rrule.isNullOrBlank()) return "NONE"
        // WKST (which day weeks start on) doesn't change when a plain repeat happens.
        val parts = rrule.trim().split(';').filter { it.isNotBlank() && !it.startsWith("WKST=") }
        val freq = parts.singleOrNull()?.takeIf { it.startsWith("FREQ=") }?.removePrefix("FREQ=")
        return if (freq != null && freq in SIMPLE_REPEATS) freq else REPEAT_CUSTOM
    }

    /**
     * Saves changes to an event. For a repeating one, [instanceBegin] is the occurrence you opened:
     * moving its time moves every repeat by the same amount, rather than restarting the series there.
     *
     * [repeat] and [reminderMinutes] are only written when the sheet changed them ([repeatChanged],
     * [remindersChanged]); otherwise the event keeps its own repeat rule and reminders exactly as they
     * are, including ones the sheet can't show (every 2 weeks, two reminders…).
     */
    fun update(
        ctx: Context, eventId: Long, instanceBegin: Long, calendarId: Long, title: String, start: Long, end: Long, allDay: Boolean,
        reminderMinutes: Int?, repeat: String, repeatChanged: Boolean, remindersChanged: Boolean,
    ): Boolean {
        if (!canWrite(ctx)) return false
        val d = details(ctx, eventId) ?: return false
        val v = ContentValues()
        if (calendarId != d.calendarId) v.put(CalendarContract.Events.CALENDAR_ID, calendarId)
        v.put(CalendarContract.Events.TITLE, title)
        v.put(CalendarContract.Events.ALL_DAY, if (allDay) 1 else 0)
        v.put(CalendarContract.Events.EVENT_TIMEZONE, if (allDay) "UTC" else TimeZone.getDefault().id)
        val repeating = if (repeatChanged) repeat != "NONE" else d.rrule != null
        // For a series, keep its first day and shift it by however much this occurrence moved.
        val newStart = if (repeating && d.rrule != null) d.seriesStart + (start - instanceBegin) else start
        val (s, e) = if (allDay) localDayToUtc(newStart) to localDayToUtc(newStart) + maxOf(DAY_MS, localDayToUtc(end) - localDayToUtc(start))
        else newStart to newStart + (end - start).coerceAtLeast(0)
        v.put(CalendarContract.Events.DTSTART, s)
        if (!repeating) {
            v.put(CalendarContract.Events.DTEND, e)
            v.putNull(CalendarContract.Events.RRULE); v.putNull(CalendarContract.Events.DURATION)
        } else {
            if (repeatChanged) v.put(CalendarContract.Events.RRULE, "FREQ=$repeat")
            v.putNull(CalendarContract.Events.DTEND)
            v.put(CalendarContract.Events.DURATION, duration(s, e, allDay))
        }
        return try {
            val rows = ctx.contentResolver.update(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId), v, null, null)
            if (rows > 0 && remindersChanged) setReminders(ctx, eventId, reminderMinutes)
            rows > 0
        } catch (ex: Exception) {
            logWarn("Couldn't save the event", ex)
            false
        }
    }

    /** A repeating event's length, as the calendar stores it ("P1D", "PT60M"). */
    private fun duration(s: Long, e: Long, allDay: Boolean): String =
        if (allDay) "P${((e - s) / DAY_MS).coerceAtLeast(1)}D" else "PT${((e - s) / 60_000).coerceAtLeast(1)}M"

    /** Every event alerts when it starts; [extraMinutes] adds one more reminder that long before. */
    private fun setReminders(ctx: Context, eventId: Long, extraMinutes: Int?) {
        ctx.contentResolver.delete(CalendarContract.Reminders.CONTENT_URI, "${CalendarContract.Reminders.EVENT_ID} = ?", arrayOf(eventId.toString()))
        for (m in listOfNotNull(0, extraMinutes?.takeIf { it > 0 })) {
            val r = ContentValues()
            r.put(CalendarContract.Reminders.EVENT_ID, eventId)
            r.put(CalendarContract.Reminders.MINUTES, m)
            r.put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
            ctx.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, r)
        }
    }

    /** Deletes the event (every repeat of it). */
    fun delete(ctx: Context, eventId: Long): Boolean {
        if (!canWrite(ctx)) return false
        return try {
            ctx.contentResolver.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId), null, null) > 0
        } catch (e: Exception) {
            logWarn("Couldn't delete the event", e)
            false
        }.also { if (it) Prefs.get(ctx).setRaw("event_note_$eventId", null) }
    }

    // ─── Notes linked to events ──────────────────────────────────────────────

    fun linkedNote(ctx: Context, eventId: Long): Int? = Prefs.get(ctx).raw("event_note_$eventId")?.toIntOrNull()
    fun setLinkedNote(ctx: Context, eventId: Long, noteId: Int?) = Prefs.get(ctx).setRaw("event_note_$eventId", noteId?.toString())

    /** "11:00–12:00", "All day", or "from 19:30" for one that runs past midnight. */
    fun timeText(e: CalEvent): String {
        if (e.allDay) return Lang.str(R.string.all_day)
        val sameDay = Routines.dayOf(e.begin) == Routines.dayOf(e.end - 1)
        return if (sameDay) "${Fmt.time(e.begin)}–${Fmt.time(e.end)}"
        else Lang.str(R.string.from_time, Fmt.time(e.begin))
    }

    /** "in 4 h", "in 20 min", "now" for events today; null otherwise. */
    fun soonText(e: CalEvent, now: Long = System.currentTimeMillis()): String? {
        if (e.allDay || Routines.dayOf(e.begin) != Routines.dayOf(now)) return null
        val diff = e.begin - now
        return when {
            now in e.begin until e.end -> Lang.str(R.string.now)
            diff <= 0 -> null
            diff < 60 * 60_000L -> Lang.str(R.string.in_min_long, (diff / 60_000).coerceAtLeast(1))
            else -> Lang.str(R.string.in_h_long, diff / 3_600_000)
        }
    }

    /** A sensible start for a new event: the next full hour. */
    fun nextHour(): Long = Calendar.getInstance().apply {
        add(Calendar.HOUR_OF_DAY, 1); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
