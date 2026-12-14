package com.example.unutma

import com.example.unutma.util.DateDetector
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** Dates written in a note ("Dentist on Monday 09:30") become reminder suggestions. */
class DateDetectorTest {
    private lateinit var savedZone: TimeZone
    private var now = 0L

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long =
        Calendar.getInstance().apply { clear(); set(year, month - 1, day, hour, minute) }.timeInMillis

    @Before fun fixTheClock() {
        savedZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Lisbon"))
        now = at(2026, 12, 14, 10) // a Monday, 10:00
    }

    @After fun restoreTheZone() = TimeZone.setDefault(savedZone)

    @Test fun tomorrowWithATwelveHourTime() {
        val d = DateDetector.detect("call mum tomorrow at 5pm", now)!!
        assertEquals(at(2026, 12, 15, 17), d.at)
        assertTrue(d.hasTime)
    }

    @Test fun aWeekdayWhoseTimeHasPassedMeansNextWeek() {
        assertEquals(at(2026, 12, 21, 9, 30), DateDetector.detect("Dentist on Monday 09:30", now)!!.at)
    }

    @Test fun aDateThatHasPassedThisYearMeansNextYear() {
        assertEquals(at(2027, 10, 27, 8), DateDetector.detect("train 27 Oct at 08:00", now)!!.at)
    }

    @Test fun aDayWithoutATimeIsNineInTheMorning() {
        val d = DateDetector.detect("party 27/12", now)!!
        assertEquals(at(2026, 12, 27, 9), d.at)
        assertFalse(d.hasTime)
    }

    @Test fun aTimeOnItsOwnIsTheNextOne() {
        assertEquals(at(2026, 12, 14, 18, 30), DateDetector.detect("at 18h30", now)!!.at)
        assertEquals(at(2026, 12, 15, 7), DateDetector.detect("gym at 7", now)!!.at)
    }

    @Test fun theMatchedWordsAreReported() {
        val text = "Dentist on Monday 09:30"
        val d = DateDetector.detect(text, now)!!
        assertEquals("on monday 09:30", text.lowercase().substring(d.range))
    }

    @Test fun noDateNoSuggestion() {
        assertNull(DateDetector.detect("buy milk", now))
        assertNull(DateDetector.detect("31/02", now))
    }
}
