package com.example.unutma

import com.example.unutma.data.Cal
import com.example.unutma.data.Routines
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.util.TimeZone

/** Routine schedules, resets and streaks (days are local epoch days; 1 = Monday). */
class RoutinesTest {
    private lateinit var savedZone: TimeZone

    @Before fun utc() {
        savedZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After fun restoreTheZone() = TimeZone.setDefault(savedZone)

    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()

    @Test fun weekdaysCountFromMonday() {
        assertEquals(4, Routines.weekday(0)) // 1 Jan 1970 was a Thursday
        assertEquals(1, Routines.weekday(day(2026, 12, 14)))
        assertEquals(day(2026, 12, 14), Routines.mondayOf(day(2026, 12, 20)))
    }

    @Test fun chosenWeekdays() {
        val mode = Routines.weekdaysMode(setOf(5, 1, 3))
        assertEquals("DAYS:1,3,5", mode)
        assertTrue(Routines.isScheduled(mode, day(2026, 12, 14)))  // Monday
        assertFalse(Routines.isScheduled(mode, day(2026, 12, 15))) // Tuesday
    }

    @Test fun everyFewDaysStartsOnItsStartDate() {
        val from = day(2026, 12, 10)
        val mode = Routines.everyMode(3, from)
        assertFalse(Routines.isScheduled(mode, from - 3))
        assertTrue(Routines.isScheduled(mode, from))
        assertFalse(Routines.isScheduled(mode, from + 1))
        assertTrue(Routines.isScheduled(mode, from + 6))
    }

    @Test fun monthlyOnThe31stUsesTheLastDayOfShortMonths() {
        val mode = Routines.monthlyMode(day(2026, 1, 31))
        assertTrue(Routines.isScheduled(mode, day(2026, 2, 28)))
        assertFalse(Routines.isScheduled(mode, day(2026, 2, 27)))
        assertTrue(Routines.isScheduled(mode, day(2026, 4, 30)))
        assertFalse(Routines.isScheduled(mode, day(2025, 12, 31))) // before it started
    }

    @Test fun aDamagedScheduleDoesntCrash() {
        assertFalse(Routines.isScheduled("EVERY:x:y", 100))
        Routines.periodStart("EVERY:x:y", 0)
    }

    @Test fun weeklyResetsOnMonday() {
        val wed = day(2026, 12, 16)
        assertEquals(Routines.startOf(day(2026, 12, 14)), Routines.periodStart(RESET_WEEKLY, Routines.startOf(wed) + 3_600_000))
        assertEquals(Routines.startOf(day(2026, 12, 21)), Routines.nextPeriodStart(RESET_WEEKLY, Routines.startOf(wed)))
    }

    @Test fun streaksSkipDaysThatArentDueAndWaitForToday() {
        val today = day(2026, 12, 16)
        // Done yesterday and the day before; today not finished yet: still a streak of 2.
        val hist = mapOf(today to 40, today - 1 to 100, today - 2 to 100, today - 3 to 50)
        assertEquals(2, Routines.streak(RESET_DAILY, hist, today))
        assertEquals(3, Routines.streak(RESET_DAILY, hist + (today to 100), today))
        // Monday-only routine: Mondays 14 and 7 Dec done, the days between don't count against it.
        val mondays = mapOf(day(2026, 12, 14) to 100, day(2026, 12, 7) to 100)
        assertEquals(2, Routines.streak("DAYS:1", mondays, today))
    }

    @Test fun weeklyStreakCountsWeeks() {
        val today = day(2026, 12, 16)
        val hist = mapOf(day(2026, 12, 15) to 100, day(2026, 12, 9) to 100)
        assertEquals(2, Routines.streak(RESET_WEEKLY, hist, today))
    }

    @Test fun calendarRepeatRulesTheSheetCanShow() {
        assertEquals("NONE", Cal.repeatOf(null))
        assertEquals("WEEKLY", Cal.repeatOf("FREQ=WEEKLY"))
        assertEquals("WEEKLY", Cal.repeatOf("FREQ=WEEKLY;WKST=MO"))
        assertEquals(Cal.REPEAT_CUSTOM, Cal.repeatOf("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,WE"))
        assertEquals(Cal.REPEAT_CUSTOM, Cal.repeatOf("FREQ=MONTHLY;UNTIL=20270601T000000Z"))
        assertEquals(Cal.REPEAT_CUSTOM, Cal.repeatOf("FREQ=HOURLY"))
    }
}
