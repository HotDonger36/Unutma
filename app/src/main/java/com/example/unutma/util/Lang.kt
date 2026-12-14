package com.example.unutma.util

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.ArrayRes
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.unutma.data.AppLanguage
import com.example.unutma.data.Prefs
import java.util.Locale

/**
 * The language of the app's own texts, chosen in Settings (English or Portuguese), whatever the
 * phone's language is.
 *
 * Every text the app shows lives in res/values/strings.xml (English) and
 * res/values-pt-rPT/strings.xml (Portuguese). [str] and [plural] read them in the chosen language,
 * from anywhere (screens, widgets, notifications), without needing a Context. Reading them while a
 * screen is drawn makes it redraw when the language changes. Your own notes are never translated.
 */
object Lang {
    /** Compose state, so every screen redraws the moment the language changes. */
    var isPt by mutableStateOf(false)
        private set

    /** The chosen language's texts (Compose state too). Null only before [init], e.g. in unit tests. */
    private var res by mutableStateOf<Resources?>(null)
    private var app: Context? = null

    private val pt = Locale("pt", "PT")

    /** The phone's own locale, remembered before we ever change the default. */
    private val systemLocale: Locale = Locale.getDefault()

    /** The locale dates, months and weekdays use. */
    val locale: Locale get() = if (isPt) pt else Locale.UK

    /** Called once when the app process starts (also for widgets and reminders, which run without a screen). */
    fun init(ctx: Context) {
        app = ctx.applicationContext
        set(Prefs.get(ctx).current.language)
    }

    fun set(language: AppLanguage) {
        isPt = language == AppLanguage.PORTUGUESE
        Locale.setDefault(if (isPt) pt else systemLocale)
        res = app?.let { localized(it, if (isPt) pt else Locale.UK) }
    }

    /** [ctx]'s resources as they are in [locale] (English uses the default strings.xml). */
    private fun localized(ctx: Context, locale: Locale): Resources {
        val config = Configuration(ctx.resources.configuration).apply { setLocale(locale) }
        return ctx.createConfigurationContext(config).resources
    }

    /** A text in the chosen language; [args] fill in its %1$s, %2$d… */
    fun str(@StringRes id: Int, vararg args: Any): String {
        val r = res ?: return ""
        return if (args.isEmpty()) r.getString(id) else r.getString(id, *args)
    }

    /** A text that changes with a number ("1 note", "2 notes"); [n] also fills in its %1$d. */
    fun plural(@PluralsRes id: Int, n: Int, vararg args: Any): String {
        val r = res ?: return ""
        return if (args.isEmpty()) r.getQuantityString(id, n, n) else r.getQuantityString(id, n, *args)
    }

    /** A list of texts (weekday names…). */
    fun array(@ArrayRes id: Int): List<String> = res?.getStringArray(id)?.toList().orEmpty()
}
