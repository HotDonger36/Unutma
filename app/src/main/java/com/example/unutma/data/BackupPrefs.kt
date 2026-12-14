package com.example.unutma.data

import org.json.JSONObject

/**
 * Which settings a backup brings to this phone, and under which keys. Settings tied to a note or a
 * label follow it to its new id here. Plain Kotlin (no Android), so it is unit-tested (BackupPrefsTest).
 */
object BackupPrefs {
    /** Per-note keys: routine history and streaks. */
    private val PER_NOTE = listOf("progress_", "ticks_", "best_streak_", "done_days_")

    /** Settings that belong to one phone (which note each widget shows, the chosen ringtone) aren't moved. */
    fun movable(key: String): Boolean =
        (!key.startsWith("widget_") || key == "widget_text_size") && key != "notif_sound_uri"

    /**
     * [backup] holds the backup's settings, [current] this phone's. [noteMap] and [labelMap] turn the
     * backup's ids into the ids here; [added] are the notes this restore has just added.
     *
     * For an added note the backup's history is what counts, merged with the one day that saving it
     * here may already have recorded. For a note that was already here, only what's missing is filled in.
     */
    fun remap(
        backup: Map<String, Any>,
        current: Map<String, *>,
        noteMap: Map<Int, Int>,
        labelMap: Map<Int, Int>,
        added: Set<Int>,
    ): Map<String, Any> {
        fun section(k: String): String? = when {
            k == "none" -> k
            k.startsWith("l") -> k.drop(1).toIntOrNull()?.let { labelMap[it] }?.let { "l$it" }
            else -> null
        }
        val out = HashMap<String, Any>()
        for ((key, value) in backup) {
            if (!movable(key)) continue
            val perNote = PER_NOTE.firstOrNull { key.startsWith(it) }
            if (perNote != null) {
                val newId = key.removePrefix(perNote).toIntOrNull()?.let { noteMap[it] } ?: continue
                val k = perNote + newId
                val here = current[k]
                out[k] = when {
                    here == null -> value
                    newId !in added -> continue
                    perNote == "best_streak_" -> maxOf((here as? Int) ?: 0, (value as? Int) ?: 0)
                    perNote == "done_days_" -> ((here as? Set<*>).orEmpty() + (value as? Set<*>).orEmpty()).map { it.toString() }.toSet()
                    else -> mergeDays(here as? String, value.toString())
                }
                continue
            }
            when {
                key.startsWith("note_order_") -> {
                    val k = "note_order_" + (section(key.removePrefix("note_order_")) ?: continue)
                    out[k] = value.toString().split(',').mapNotNull { it.toIntOrNull()?.let { id -> noteMap[id] } }.joinToString(",")
                }
                key == "collapsed_sections" ->
                    out[key] = (value as? Set<*>)?.mapNotNull { section(it.toString()) }?.toSet() ?: continue
                key.startsWith("event_note_") ->
                    out[key] = value.toString().toIntOrNull()?.let { noteMap[it] }?.toString() ?: continue
                else -> out[key] = value
            }
        }
        return out
    }

    /** Two day → value JSON objects in one; where both have a day, [backup]'s value wins. */
    fun mergeDays(current: String?, backup: String): String {
        val merged = try { JSONObject(current ?: "{}") } catch (_: Exception) { JSONObject() }
        val b = try { JSONObject(backup) } catch (_: Exception) { return merged.toString() }
        for (k in b.keys()) merged.put(k, b.get(k))
        return merged.toString()
    }
}
