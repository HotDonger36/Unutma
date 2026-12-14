package com.example.unutma.util

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Whole calendar days in the phone's time zone, as "epoch days" (days since 1 Jan 1970), the form
 * routines, streaks and the calendar keep them in. Built on java.time, so days that start or end at
 * a daylight-saving change still come out right.
 */
object Days {
    private val zone: ZoneId get() = ZoneId.systemDefault()

    /** The day [ms] falls on. */
    fun of(ms: Long): Long = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toEpochDay()

    fun today(): Long = of(System.currentTimeMillis())

    /** Local midnight at the start of [day], as epoch ms. */
    fun startOf(day: Long): Long = LocalDate.ofEpochDay(day).atStartOfDay(zone).toInstant().toEpochMilli()

    fun date(day: Long): LocalDate = LocalDate.ofEpochDay(day)
}
