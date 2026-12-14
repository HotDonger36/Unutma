package com.example.unutma

import com.example.unutma.data.BackupPrefs
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Restoring a backup moves settings to the notes' and labels' new ids, and keeps routine history. */
class BackupPrefsTest {
    private val noteMap = mapOf(1 to 10, 2 to 20)
    private val labelMap = mapOf(3 to 7)

    @Test fun anAddedNoteKeepsItsHistoryFromTheBackup() {
        // Saving the restored note already recorded today (day 100) here; the backup has earlier days.
        val current = mapOf("progress_10" to """{"100":50}""")
        val backup = mapOf<String, Any>("progress_1" to """{"90":100,"95":40}""")
        val out = BackupPrefs.remap(backup, current, noteMap, labelMap, added = setOf(10))
        val days = JSONObject(out["progress_10"] as String)
        assertEquals(100, days.getInt("90"))
        assertEquals(40, days.getInt("95"))
        assertEquals(50, days.getInt("100"))
    }

    @Test fun theBackupWinsForTheSameDay() {
        assertEquals(80, JSONObject(BackupPrefs.mergeDays("""{"100":50}""", """{"100":80}""")).getInt("100"))
    }

    @Test fun aNoteThatWasAlreadyHereOnlyGetsWhatsMissing() {
        val current = mapOf("progress_20" to """{"100":50}""")
        val backup = mapOf<String, Any>("progress_2" to """{"90":100}""", "ticks_2" to """{"90":["Milk"]}""")
        val out = BackupPrefs.remap(backup, current, noteMap, labelMap, added = emptySet())
        assertFalse(out.containsKey("progress_20"))
        assertEquals("""{"90":["Milk"]}""", out["ticks_20"])
    }

    @Test fun streaksAndDoneDaysAreCombined() {
        val current = mapOf("best_streak_10" to 1, "done_days_10" to setOf("100"))
        val backup = mapOf<String, Any>("best_streak_1" to 12, "done_days_1" to setOf("90", "91"))
        val out = BackupPrefs.remap(backup, current, noteMap, labelMap, added = setOf(10))
        assertEquals(12, out["best_streak_10"])
        assertEquals(setOf("90", "91", "100"), out["done_days_10"])
    }

    @Test fun keysForUnknownNotesAreDropped() {
        val out = BackupPrefs.remap(mapOf("progress_99" to "{}"), emptyMap<String, Any>(), noteMap, labelMap, emptySet())
        assertTrue(out.isEmpty())
    }

    @Test fun orderSectionsAndEventLinksFollowTheNewIds() {
        val backup = mapOf<String, Any>(
            "note_order_l3" to "1,2,99",
            "note_order_none" to "2",
            "collapsed_sections" to setOf("none", "l3", "l9"),
            "event_note_55" to "1",
            "theme_mode" to "LIGHT",
        )
        val out = BackupPrefs.remap(backup, emptyMap<String, Any>(), noteMap, labelMap, emptySet())
        assertEquals("10,20", out["note_order_l7"])
        assertEquals("20", out["note_order_none"])
        assertEquals(setOf("none", "l7"), out["collapsed_sections"])
        assertEquals("10", out["event_note_55"])
        assertEquals("LIGHT", out["theme_mode"])
    }

    @Test fun settingsThatBelongToOnePhoneStay() {
        val backup = mapOf<String, Any>("widget_5" to 3, "widget_size_5" to "LARGE", "widget_text_size" to "SMALL", "notif_sound_uri" to "x")
        val out = BackupPrefs.remap(backup, emptyMap<String, Any>(), noteMap, labelMap, emptySet())
        assertEquals(mapOf("widget_text_size" to "SMALL"), out)
    }
}
