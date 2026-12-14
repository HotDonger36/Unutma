package com.example.unutma.data

import android.content.Context
import androidx.annotation.StringRes
import com.example.unutma.R
import com.example.unutma.util.Lang
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// Settings choices keep their name as a string resource ([label]), so they show in the chosen language.

enum class ThemeMode(@StringRes val label: Int) {
    DARK(R.string.dark), LIGHT(R.string.light), SYSTEM(R.string.system);
    val text: String get() = Lang.str(label)
}

/** The language of the app's own texts. Each is named in its own language, whichever is chosen. */
enum class AppLanguage(val text: String) { ENGLISH("English"), PORTUGUESE("Português (Portugal)") }

enum class SortOrder(@StringRes val label: Int) {
    NEWEST(R.string.newest_first),
    OLDEST(R.string.oldest_first),
    TITLE_AZ(R.string.title_a_z),
    TITLE_ZA(R.string.title_z_a),
    UPCOMING(R.string.coming_up_first),
    CUSTOM(R.string.my_order_drag_notes);
    val text: String get() = Lang.str(label)
}

enum class TextSize(@StringRes val label: Int, val scale: Float) {
    SMALL(R.string.small, 0.9f), MEDIUM(R.string.medium, 1f), LARGE(R.string.large, 1.15f);
    val text: String get() = Lang.str(label)
}

/** archiveDays value meaning "never remove deleted notes". */
const val ARCHIVE_FOREVER = 0

/** How long a deleted note waits in Recently deleted before it is removed for good, in days. */
val ARCHIVE_OPTIONS: List<Int> = listOf(1, 3, 7, 14, 30, ARCHIVE_FOREVER)

/** "1 day", "2 weeks", "1 month", "Forever". */
fun archiveLabel(days: Int): String = when {
    days == ARCHIVE_FOREVER -> Lang.str(R.string.forever)
    days % 30 == 0 -> Lang.plural(R.plurals.months, days / 30)
    days % 7 == 0 -> Lang.plural(R.plurals.weeks, days / 7)
    else -> Lang.plural(R.plurals.days, days)
}

data class Settings(
    val themeMode: ThemeMode = ThemeMode.DARK,   // the app starts in dark mode
    val accentKey: String = "PURPLE",
    val textSize: TextSize = TextSize.MEDIUM,
    val sortOrder: SortOrder = SortOrder.NEWEST,
    val archiveDays: Int = 7,
    val sound: Boolean = true,
    val vibration: Boolean = true,
    /** The reminder sound chosen from the phone's sounds (a content:// uri); empty = the phone's default notification sound. */
    val soundUri: String = "",
    /** Play the reminder sound on the alarm volume, so it is heard even on silent. */
    val soundAlarm: Boolean = false,
    val widgetTextSize: TextSize = TextSize.MEDIUM,
    val language: AppLanguage = AppLanguage.ENGLISH,
    /** Pinned notes go in the main notification list (not "Silent"), where Android shows the top one opened up. */
    val pinExpanded: Boolean = true,
)

/**
 * App settings, saved in SharedPreferences and exposed as a StateFlow so every screen
 * updates the moment something changes. Also readable from notification receivers and widgets.
 */
class Prefs private constructor(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<Settings> = _state
    val current: Settings get() = _state.value

    private fun load(): Settings = Settings(
        themeMode = enumOr(sp.getString("theme_mode", null), ThemeMode.DARK),
        accentKey = migrateAccent(sp.getString("accent_key", "PURPLE") ?: "PURPLE"),
        textSize = enumOr(sp.getString("text_size", null), TextSize.MEDIUM),
        sortOrder = when (val s = sp.getString("sort_order", null)) {
            null, "DEFAULT", "COLOR" -> SortOrder.NEWEST
            else -> enumOr(s, SortOrder.NEWEST)
        },
        archiveDays = sp.getInt("archive_days", 7),
        sound = sp.getBoolean("notif_sound", true),
        vibration = sp.getBoolean("notif_vibration", true),
        soundUri = sp.getString("notif_sound_uri", "") ?: "",
        soundAlarm = sp.getBoolean("notif_sound_alarm", false),
        widgetTextSize = enumOr(sp.getString("widget_text_size", null), TextSize.MEDIUM),
        language = enumOr(sp.getString("app_language", null), AppLanguage.ENGLISH),
        // On by default: pinned notes then sit with your main notifications, above the "Silent" group.
        pinExpanded = sp.getBoolean("pin_expanded", true),
    )

    fun update(change: (Settings) -> Settings) {
        val before = _state.value.language
        val s = change(_state.value)
        sp.edit()
            .putString("theme_mode", s.themeMode.name)
            .putString("accent_key", s.accentKey)
            .putString("text_size", s.textSize.name)
            .putString("sort_order", s.sortOrder.name)
            .putInt("archive_days", s.archiveDays)
            .putBoolean("notif_sound", s.sound)
            .putBoolean("notif_vibration", s.vibration)
            .putString("notif_sound_uri", s.soundUri)
            .putBoolean("notif_sound_alarm", s.soundAlarm)
            .putString("widget_text_size", s.widgetTextSize.name)
            .putString("app_language", s.language.name)
            .putBoolean("pin_expanded", s.pinExpanded)
            .apply()
        // Switch the language first, so whatever reacts to the new settings already reads the new texts.
        if (s.language != before) Lang.set(s.language)
        _state.value = s
    }

    fun flag(key: String): Boolean = sp.getBoolean(key, false)
    fun setFlag(key: String, value: Boolean) = sp.edit().putBoolean(key, value).apply()

    // Small key/value store for widgets ("which note does widget 12 show?").
    fun widgetNote(widgetId: Int): Int = sp.getInt("widget_$widgetId", -1)
    fun setWidgetNote(widgetId: Int, noteId: Int) = sp.edit().putInt("widget_$widgetId", noteId).apply()
    fun clearWidget(widgetId: Int) = sp.edit()
        .remove("widget_$widgetId").remove("widget_size_$widgetId").remove("widget_label_$widgetId").apply()

    /** A widget's own text size (set in its Widget settings), or the default from Settings. */
    fun widgetTextSize(widgetId: Int): TextSize =
        sp.getString("widget_size_$widgetId", null)?.let { n -> TextSize.entries.firstOrNull { it.name == n } } ?: current.widgetTextSize
    fun setWidgetTextSize(widgetId: Int, size: TextSize) = sp.edit().putString("widget_size_$widgetId", size.name).apply()

    /** Sections folded away on the notes screen ("none" = no label, "l<id>" = a label). */
    fun collapsedSections(): Set<String> = sp.getStringSet("collapsed_sections", null)?.toSet() ?: emptySet()
    fun setCollapsedSections(keys: Set<String>) = sp.edit().putStringSet("collapsed_sections", keys).apply()

    /** Which label the notes widget shows (-1 = all notes). */
    fun widgetLabel(widgetId: Int): Int = sp.getInt("widget_label_$widgetId", -1)
    fun setWidgetLabel(widgetId: Int, labelId: Int) = sp.edit().putInt("widget_label_$widgetId", labelId).apply()

    // Days (local epoch days) on which a checklist had every item ticked, for the streak widget.
    fun doneDays(noteId: Int): Set<Long> =
        sp.getStringSet("done_days_$noteId", null)?.mapNotNull { it.toLongOrNull() }?.toSet() ?: emptySet()
    fun setDoneDays(noteId: Int, days: Set<Long>) =
        sp.edit().putStringSet("done_days_$noteId", days.map { it.toString() }.toSet()).apply()

    /** Your own order of notes in a section ("none" or "l<labelId>"), as note ids. */
    fun noteOrder(section: String): List<Int> =
        sp.getString("note_order_$section", null)?.split(',')?.mapNotNull { it.toIntOrNull() } ?: emptyList()
    fun setNoteOrder(section: String, ids: List<Int>) = sp.edit().putString("note_order_$section", ids.joinToString(",")).apply()

    /** A routine's record for today, written at once. [doneDays] / [bestStreak] null = unchanged. */
    fun saveDay(noteId: Int, progress: String, ticks: String, doneDays: Set<Long>?, bestStreak: Int?) {
        val e = sp.edit()
            .putString("progress_$noteId", progress)
            .putString("ticks_$noteId", ticks)
        if (doneDays != null) e.putStringSet("done_days_$noteId", doneDays.map { it.toString() }.toSet())
        if (bestStreak != null) e.putInt("best_streak_$noteId", bestStreak)
        e.apply()
    }

    /** Removes a deleted note's routine history and streaks. */
    fun forgetRoutine(noteId: Int) = sp.edit()
        .remove("progress_$noteId").remove("ticks_$noteId").remove("done_days_$noteId").remove("best_streak_$noteId")
        .apply()

    fun bestStreak(noteId: Int): Int = sp.getInt("best_streak_$noteId", 0)
    fun setBestStreak(noteId: Int, n: Int) = sp.edit().putInt("best_streak_$noteId", n).apply()

    /** Every stored value (for backups). */
    fun all(): Map<String, *> = sp.all

    /** Writes values from a backup and reloads the settings, so every screen picks them up. */
    fun putAll(values: Map<String, Any>) {
        val e = sp.edit()
        for ((k, v) in values) when (v) {
            is Boolean -> e.putBoolean(k, v)
            is Int -> e.putInt(k, v)
            is Long -> e.putLong(k, v)
            is Float -> e.putFloat(k, v)
            is Set<*> -> e.putStringSet(k, v.map { it.toString() }.toSet())
            else -> e.putString(k, v.toString())
        }
        e.commit()
        val loaded = load()
        Lang.set(loaded.language)
        _state.value = loaded
    }

    /** Plain string values (routine progress is kept as a small JSON object). null removes it. */
    fun raw(key: String): String? = sp.getString(key, null)
    fun setRaw(key: String, value: String?) = sp.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()

    companion object {
        private const val PREFS = "unutma_prefs"
        @Volatile private var instance: Prefs? = null
        fun get(context: Context): Prefs =
            instance ?: synchronized(this) { instance ?: Prefs(context).also { instance = it } }

        private inline fun <reified T : Enum<T>> enumOr(name: String?, fallback: T): T =
            try { if (name == null) fallback else enumValueOf<T>(name) } catch (_: Exception) { fallback }

        /** Old accent keys from the previous settings screen map onto the new palette. */
        private fun migrateAccent(key: String): String = when (key) {
            "YELLOW" -> "AMBER"
            "ORANGE", "RED" -> "CORAL"
            "TEAL" -> "BLUE"
            else -> key
        }
    }
}
