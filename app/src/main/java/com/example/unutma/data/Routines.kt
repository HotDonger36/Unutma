package com.example.unutma.data

import android.content.Context
import com.example.unutma.Note
import com.example.unutma.RESET_DAILY
import com.example.unutma.RESET_NONE
import com.example.unutma.RESET_WEEKLY
import com.example.unutma.util.Lang
import com.example.unutma.util.tryOrLog
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone

/**
 * Routines: checklists that untick themselves on a schedule, with a streak.
 *
 * The schedule is kept in [Note.resetMode] (so the database didn't change):
 *  • ""                 not a routine
 *  • "DAILY"            every day
 *  • "WEEKLY"           once a week (unticks on Monday)
 *  • "DAYS:1,3,5"       on chosen weekdays (1 = Monday … 7 = Sunday); unticks each morning
 *  • "EVERY:3:20400"    every 3 days, counted from day 20400 (a local epoch day, the start date)
 *  • "MONTHLY:20400"    once a month, on the same date as day 20400 (the start date); a short month uses its last day
 *
 * How much was ticked each day is kept in Prefs (`progress_<noteId>`, day → percent), which is
 * what the streak, the best streak and the week squares are worked out from.
 */
object Routines {
    private const val DAY = 24L * 60 * 60 * 1000

    // ─── Days ────────────────────────────────────────────────────────────────

    /** A time as a whole number of days, in the phone's time zone. */
    fun dayOf(ms: Long): Long = (ms + TimeZone.getDefault().getOffset(ms)) / DAY
    fun today(): Long = dayOf(System.currentTimeMillis())

    /** Local midnight at the start of [day]. */
    fun startOf(day: Long): Long {
        val guess = day * DAY
        return guess - TimeZone.getDefault().getOffset(guess)
    }

    /** 1 = Monday … 7 = Sunday. Day 0 (1 Jan 1970) was a Thursday. */
    fun weekday(day: Long): Int = (((day + 3) % 7 + 7) % 7 + 1).toInt()
    fun mondayOf(day: Long): Long = day - (weekday(day) - 1)

    // ─── Schedules ───────────────────────────────────────────────────────────

    fun isRoutine(note: Note) = note.resetMode != RESET_NONE

    fun weekdaysMode(days: Set<Int>) = "DAYS:" + days.sorted().joinToString(",")
    fun everyMode(n: Int, from: Long = today()) = "EVERY:$n:$from"
    fun monthlyMode(from: Long = today()) = "MONTHLY:$from"

    /** The start date (a local epoch day) of a "MONTHLY" schedule. */
    fun monthlyFrom(mode: String): Long? =
        if (mode.startsWith("MONTHLY:")) mode.removePrefix("MONTHLY:").toLongOrNull() ?: 0L else null

    /** The start date of an "EVERY" or "MONTHLY" schedule, if it has one. */
    fun startDay(mode: String): Long? = every(mode)?.second ?: monthlyFrom(mode)

    private fun calOf(day: Long): Calendar = Calendar.getInstance().apply { timeInMillis = startOf(day) + 12 * 60 * 60 * 1000L }
    fun dayOfMonth(day: Long): Int = calOf(day).get(Calendar.DAY_OF_MONTH)

    /** Is [day] the day of the month a monthly routine falls on? (31st in a 30-day month → the 30th.) */
    private fun monthlyOn(dom: Int, day: Long): Boolean {
        val c = calOf(day)
        return c.get(Calendar.DAY_OF_MONTH) == minOf(dom, c.getActualMaximum(Calendar.DAY_OF_MONTH))
    }

    fun weekdays(mode: String): Set<Int> =
        if (mode.startsWith("DAYS:")) mode.removePrefix("DAYS:").split(',').mapNotNull { it.toIntOrNull() }.filter { it in 1..7 }.toSet() else emptySet()

    /** (every N days, counted from day) for an "EVERY" schedule. */
    fun every(mode: String): Pair<Int, Long>? {
        if (!mode.startsWith("EVERY:")) return null
        val p = mode.split(':')
        val n = p.getOrNull(1)?.toIntOrNull()?.coerceAtLeast(1) ?: return null
        return n to (p.getOrNull(2)?.toLongOrNull() ?: 0L)
    }

    /** Is the routine due on [day]? (Plain checklists count as every day.) */
    fun isScheduled(mode: String, day: Long): Boolean = when {
        mode.startsWith("DAYS:") -> weekday(day) in weekdays(mode)
        mode.startsWith("EVERY:") -> every(mode)?.let { (n, from) -> day >= from && ((day - from) % n + n) % n == 0L } ?: false
        mode.startsWith("MONTHLY:") -> monthlyFrom(mode)?.let { from -> day >= from && monthlyOn(dayOfMonth(from), day) } ?: false
        else -> true
    }

    fun describe(mode: String): String = when {
        mode == RESET_NONE -> "Off"
        mode == RESET_DAILY -> "Every day"
        mode == RESET_WEEKLY -> "Every week"
        mode.startsWith("DAYS:") -> weekdays(mode).sorted().joinToString(", ") { DAY_NAMES[it - 1] }.ifEmpty { "No days" }
        mode.startsWith("EVERY:") -> "Every ${every(mode)?.first ?: 1} days" + startNote(mode)
        mode.startsWith("MONTHLY:") -> "Every month (day ${dayOfMonth(monthlyFrom(mode) ?: 0L)})" + startNote(mode)
        else -> "Off"
    }

    /** " (from 5 Dec)" while the start date is still ahead. */
    private fun startNote(mode: String): String {
        val from = startDay(mode) ?: return ""
        return if (from > today()) " (from ${com.example.unutma.util.Fmt.dayMonth(startOf(from))})" else ""
    }

    private val DAYS_EN = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    private val DAYS_PT = listOf("Seg", "Ter", "Qua", "Qui", "Sex", "Sáb", "Dom")
    val DAY_NAMES: List<String> get() = if (Lang.isPt) DAYS_PT else DAYS_EN

    /** One letter for a weekday square (1 = Monday). */
    fun dayLetter(day: Int): String =
        if (Lang.isPt) listOf("S", "T", "Q", "Q", "S", "S", "D")[day - 1] else DAYS_EN[day - 1].take(1)

    /** Two characters for the weekday picker (1 = Monday). */
    fun dayShort2(day: Int): String =
        if (Lang.isPt) listOf("2ª", "3ª", "4ª", "5ª", "6ª", "Sá", "Do")[day - 1] else DAYS_EN[day - 1].take(2)

    /** When the current period began (the boxes were last unticked), as epoch ms. */
    fun periodStart(mode: String, now: Long): Long {
        val today = dayOf(now)
        return when {
            mode == RESET_WEEKLY -> startOf(mondayOf(today))
            mode.startsWith("EVERY:") -> {
                val (n, from) = every(mode) ?: return startOf(today)
                startOf(today - ((today - from) % n + n) % n)
            }
            mode.startsWith("MONTHLY:") -> {
                val dom = dayOfMonth(monthlyFrom(mode) ?: 0L)
                startOf((0..31).map { today - it }.first { monthlyOn(dom, it) })
            }
            else -> startOf(today) // daily, and chosen weekdays (a fresh list each day)
        }
    }

    /** When the boxes will next be unticked. */
    fun nextPeriodStart(mode: String, now: Long): Long {
        val today = dayOf(now)
        return when {
            mode == RESET_WEEKLY -> startOf(mondayOf(today) + 7)
            mode.startsWith("EVERY:") -> startOf(dayOf(periodStart(mode, now)) + (every(mode)?.first ?: 1))
            mode.startsWith("MONTHLY:") -> {
                val dom = dayOfMonth(monthlyFrom(mode) ?: 0L)
                startOf((1..32).map { today + it }.first { monthlyOn(dom, it) })
            }
            mode.startsWith("DAYS:") -> {
                val days = weekdays(mode)
                val next = (1..7).firstOrNull { weekday(today + it) in days } ?: 1
                startOf(today + next)
            }
            else -> startOf(today + 1)
        }
    }

    // ─── Progress history ────────────────────────────────────────────────────

    /** Day → percent of boxes ticked that day (the best it got to). */
    fun history(ctx: Context, noteId: Int): Map<Long, Int> {
        val p = Prefs.get(ctx)
        val out = HashMap<Long, Int>()
        // Days recorded by the first streak widget count as complete.
        for (d in p.doneDays(noteId)) out[d] = 100
        val o = days(p, "progress_$noteId")
        for (k in o.keys()) k.toLongOrNull()?.let { out[it] = o.optInt(k) }
        return out
    }

    /** Remembers how much of [note] is ticked today. Unticking later the same day lowers it again. */
    fun record(ctx: Context, note: Note) {
        val blocks = parseBlocks(note)
        val (done, total) = blocks.checkProgress() ?: return
        val today = today()
        val pct = if (total == 0) 0 else done * 100 / total
        val p = Prefs.get(ctx)
        val progress = days(p, "progress_${note.id}")
        if (progress.optInt(today.toString(), -1) == pct) return
        progress.put(today.toString(), pct)
        // Which items were ticked today, for a past day's details.
        val ticked = blocks.filterIsInstance<CheckBlock>().filter { it.checked && it.text.isNotBlank() }.map { stripMarkdown(it.text).trim() }
        val ticks = days(p, "ticks_${note.id}").put(today.toString(), JSONArray(ticked))
        // Keep about a year.
        for (o in listOf(progress, ticks)) o.keys().asSequence().toList().filter { (it.toLongOrNull() ?: 0) < today - 400 }.forEach { o.remove(it) }
        // The first streak widget's record of completed days stays in step.
        val doneDays = p.doneDays(note.id)
        val updated = (if (pct == 100) doneDays + today else doneDays - today).filter { it > today - 400 }.toSet()
        val hist = HashMap<Long, Int>()
        for (d in updated) hist[d] = 100
        for (k in progress.keys()) k.toLongOrNull()?.let { hist[it] = progress.optInt(k) }
        val best = streak(note.resetMode, hist, today)
        // One write for all of it (each separate write rewrites the whole settings file).
        p.saveDay(
            note.id, progress.toString(), ticks.toString(),
            doneDays = updated.takeIf { it != doneDays },
            bestStreak = best.takeIf { it > p.bestStreak(note.id) },
        )
    }

    /**
     * Changes which items were ticked on a past [day] (for when you forgot to tick them then), and works the
     * day's %, the streak and the best streak out again. Today is changed by ticking the checklist itself.
     */
    fun setTicked(ctx: Context, note: Note, day: Long, items: List<String>) {
        val total = parseBlocks(note).filterIsInstance<CheckBlock>().count { it.text.isNotBlank() }
        val pct = if (total == 0) 0 else items.size.coerceAtMost(total) * 100 / total
        val p = Prefs.get(ctx)
        val o = days(p, "progress_${note.id}")
        o.put(day.toString(), pct)
        p.setRaw("progress_${note.id}", o.toString())
        val t = days(p, "ticks_${note.id}")
        t.put(day.toString(), JSONArray(items))
        p.setRaw("ticks_${note.id}", t.toString())
        val days = p.doneDays(note.id)
        val updated = if (pct == 100) days + day else days - day
        if (updated != days) p.setDoneDays(note.id, updated)
        val best = streak(note.resetMode, history(ctx, note.id), today())
        if (best > p.bestStreak(note.id)) p.setBestStreak(note.id, best)
    }

    fun forget(ctx: Context, noteId: Int) = Prefs.get(ctx).forgetRoutine(noteId)

    /**
     * The current streak: scheduled days (or weeks, for a weekly routine) in a row with every box
     * ticked. Days it isn't due don't break it, and today only counts once it's finished.
     */
    fun streak(mode: String, hist: Map<Long, Int>, today: Long = today()): Int {
        if (mode == RESET_WEEKLY) {
            fun weekDone(monday: Long) = (0..6).any { (hist[monday + it] ?: 0) >= 100 }
            var m = mondayOf(today)
            if (!weekDone(m)) m -= 7
            var n = 0
            while (n < 60 && weekDone(m)) { n++; m -= 7 }
            return n
        }
        var n = 0
        var d = today
        for (i in 0 until 400) {
            if (isScheduled(mode, d)) {
                val done = (hist[d] ?: 0) >= 100
                if (done) n++ else if (d != today) break
            }
            d--
        }
        return n
    }

    fun best(ctx: Context, note: Note): Int =
        maxOf(Prefs.get(ctx).bestStreak(note.id), streak(note.resetMode, history(ctx, note.id)))

    /** The items that were ticked on [day] (null if that day was before this was recorded). */
    fun ticked(ctx: Context, noteId: Int, day: Long): List<String>? =
        days(Prefs.get(ctx), "ticks_$noteId").optJSONArray(day.toString())?.let { arr -> (0 until arr.length()).map { arr.optString(it) } }

    /** A day → value JSON object kept in Prefs (empty if missing or damaged). */
    private fun days(p: Prefs, key: String): JSONObject {
        val raw = p.raw(key) ?: return JSONObject()
        return tryOrLog("Routine history $key couldn't be read") { JSONObject(raw) } ?: JSONObject()
    }

    /** Average % done over the days in [days] the routine was due, up to today; null if none. */
    fun average(mode: String, hist: Map<Long, Int>, days: LongRange, today: Long = today()): Int? {
        val due = days.filter { it <= today && (mode == RESET_WEEKLY || isScheduled(mode, it)) }
        if (due.isEmpty()) return null
        return due.sumOf { hist[it] ?: 0 } / due.size
    }

    /** One square of a week strip. */
    data class DaySquare(val day: Long, val percent: Int, val scheduled: Boolean, val isToday: Boolean, val future: Boolean)

    /** Monday to Sunday of this week. */
    fun week(mode: String, hist: Map<Long, Int>, today: Long = today()): List<DaySquare> = days(mode, hist, mondayOf(today), 7, today)

    /** [count] squares from [first]. */
    fun days(mode: String, hist: Map<Long, Int>, first: Long, count: Int, today: Long = today()): List<DaySquare> =
        (0 until count).map { i ->
            val d = first + i
            DaySquare(d, hist[d] ?: 0, mode == RESET_WEEKLY || isScheduled(mode, d), d == today, d > today)
        }
}
