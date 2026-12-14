package com.example.unutma.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.example.unutma.R
import com.example.unutma.data.ARCHIVE_OPTIONS
import com.example.unutma.data.AppLanguage
import com.example.unutma.data.Guide
import com.example.unutma.data.Repo
import com.example.unutma.data.Settings
import com.example.unutma.data.SortOrder
import com.example.unutma.data.TextSize
import com.example.unutma.data.ThemeMode
import com.example.unutma.data.archiveLabel
import com.example.unutma.notify.Notifier
import com.example.unutma.ui.theme.ACCENTS
import com.example.unutma.ui.theme.C
import com.example.unutma.ui.theme.Ty
import com.example.unutma.util.Lang
import com.example.unutma.widget.Widgets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(
    settings: Settings, onChange: ((Settings) -> Settings) -> Unit, onBack: () -> Unit, onFeedback: () -> Unit, onHelp: () -> Unit,
    unlock: (onSuccess: () -> Unit) -> Unit,
) {
    val ctx = LocalContext.current
    val soundPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        @Suppress("DEPRECATION")
        val picked = r.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        val default = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        onChange { it.copy(soundUri = if (picked == null || picked == default) "" else picked.toString()) }
        Notifier.reminderChannel(ctx)
    }
    var sortDialog by remember { mutableStateOf(false) }
    var archiveDialog by remember { mutableStateOf(false) }
    var sizeDialog by remember { mutableStateOf(false) }
    var widgetSizeDialog by remember { mutableStateOf(false) }
    var languageDialog by remember { mutableStateOf(false) }
    val version = remember {
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "1.0" } catch (_: Exception) { "1.0" }
    }

    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenHeader(Lang.str(R.string.settings), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Spacer(Modifier.height(0.dp))

            SettingsSection(Lang.str(R.string.appearance)) {
                Column(Modifier.padding(top = 12.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(Lang.str(R.string.theme), style = Ty.row, color = C.fg)
                    Segmented(ThemeMode.entries.map { it to it.text }, settings.themeMode) { m -> onChange { it.copy(themeMode = m) } }
                }
                HDivider()
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(Lang.str(R.string.accent_colour), style = Ty.row, color = C.fg, modifier = Modifier.weight(1f))
                    Box(Modifier.offset(x = 6.dp)) {
                        SwatchRow(ACCENTS.map { it.key }, settings.accentKey, { k -> onChange { it.copy(accentKey = k) } })
                    }
                }
                HDivider()
                ValueRow(Lang.str(R.string.text_size), settings.textSize.text) { sizeDialog = true }
                ValueRow(Lang.str(R.string.language), settings.language.text) { languageDialog = true }
            }

            SettingsSection(Lang.str(R.string.notes)) {
                ValueRow(Lang.str(R.string.default_sort_order), settings.sortOrder.text) { sortDialog = true }
                ValueRow(Lang.str(R.string.keep_recently_deleted_notes), archiveLabel(settings.archiveDays)) { archiveDialog = true }
            }

            SettingsSection("Widgets") {
                ValueRow(Lang.str(R.string.default_widget_text_size), settings.widgetTextSize.text) { widgetSizeDialog = true }
            }

            SettingsSection(Lang.str(R.string.notifications)) {
                SwitchRow(Lang.str(R.string.sound), settings.sound) { v -> onChange { it.copy(sound = v) }; Notifier.reminderChannel(ctx) }
                if (settings.sound) {
                    ValueRow(Lang.str(R.string.reminder_sound), soundName(ctx, settings.soundUri)) {
                        val i = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION or RingtoneManager.TYPE_ALARM)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, Lang.str(R.string.reminder_sound))
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                        settings.soundUri.takeIf { it.isNotBlank() }?.let { i.putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(it)) }
                        soundPicker.launch(i)
                    }
                    SwitchRow(Lang.str(R.string.play_as_an_alarm_loud_even_on_silent), settings.soundAlarm) { v ->
                        onChange { it.copy(soundAlarm = v) }; Notifier.reminderChannel(ctx)
                    }
                }
                SwitchRow(Lang.str(R.string.vibration), settings.vibration) { v -> onChange { it.copy(vibration = v) }; Notifier.reminderChannel(ctx) }
                SwitchRow(Lang.str(R.string.show_pinned_notes_opened), settings.pinExpanded) { v ->
                    onChange { it.copy(pinExpanded = v) }
                    Repo.scope.launch { Notifier.resyncPins(ctx.applicationContext) }
                }
                LinkRow(Lang.str(R.string.android_notification_settings), UI.External) {
                    val i = if (Build.VERSION.SDK_INT >= 26) Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, ctx.packageName)
                    else Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))
                    ctx.startActivity(i)
                }
            }

            BackupSection(unlock)

            SettingsSection(Lang.str(R.string.help_and_about)) {
                LinkRow(Lang.str(R.string.help), UI.Chevron, onClick = onHelp)
                LinkRow(Lang.str(R.string.add_the_guide_notes), UI.PlusBold) {
                    Repo.scope.launch {
                        Guide.add(ctx.applicationContext)
                        withContext(Dispatchers.Main) {
                            Toast.makeText(ctx, Lang.str(R.string.guide_notes_added_to_the_guide_label), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                LinkRow(Lang.str(R.string.send_feedback), UI.Chevron, onClick = onFeedback)
                // About: the app's icon, name and version.
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(
                        Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF0E0E12)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            painterResource(R.drawable.ic_launcher_foreground), null,
                            modifier = Modifier.size(64.dp),
                        )
                    }
                    Text("Unutma", style = Ty.rowTitle, color = C.fg, modifier = Modifier.weight(1f))
                    Text(version, style = Ty.monoValue, color = C.muted)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (sortDialog) OptionDialog(Lang.str(R.string.default_sort_order), SortOrder.entries.map { it to it.text }, settings.sortOrder,
        { v -> onChange { it.copy(sortOrder = v) } }, { sortDialog = false })
    if (archiveDialog) OptionDialog(Lang.str(R.string.keep_recently_deleted_notes_for), ARCHIVE_OPTIONS.map { it to archiveLabel(it) }, settings.archiveDays,
        { v -> onChange { it.copy(archiveDays = v) } }, { archiveDialog = false })
    if (sizeDialog) OptionDialog(Lang.str(R.string.text_size), TextSize.entries.map { it to it.text }, settings.textSize,
        { v -> onChange { it.copy(textSize = v) } }, { sizeDialog = false })
    if (languageDialog) OptionDialog(Lang.str(R.string.language), AppLanguage.entries.map { it to it.text }, settings.language,
        { v ->
            if (v != settings.language) {
                onChange { it.copy(language = v) }
                // Widgets and pinned notes are redrawn in the new language, and the screens are rebuilt.
                Widgets.refreshAll(ctx)
                Repo.scope.launch { Notifier.resyncPins(ctx.applicationContext) }
                var c: Context = ctx
                while (c is ContextWrapper) { if (c is Activity) { c.recreate(); break }; c = c.baseContext }
            }
        }, { languageDialog = false })
    if (widgetSizeDialog) OptionDialog(Lang.str(R.string.widget_text_size), TextSize.entries.map { it to it.text }, settings.widgetTextSize,
        { v -> onChange { it.copy(widgetTextSize = v) }; Widgets.refreshAll(ctx) }, { widgetSizeDialog = false })
}

/** The name of the chosen reminder sound ("Default" when you haven't picked one). */
private fun soundName(ctx: Context, uri: String): String {
    if (uri.isBlank()) return Lang.str(R.string.default_choice)
    return try { RingtoneManager.getRingtone(ctx, Uri.parse(uri))?.getTitle(ctx) ?: Lang.str(R.string.custom) } catch (_: Exception) { Lang.str(R.string.custom) }
}

@Composable
private fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(title.uppercase(), style = Ty.settingsHeader, color = C.muted, modifier = Modifier.padding(bottom = 4.dp))
        content()
    }
}

@Composable
private fun ValueRow(title: String, value: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = Ty.row, color = C.fg, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Text(value, style = Ty.monoValue, color = C.muted)
            Spacer(Modifier.width(6.dp))
            Icon(UI.Chevron, null, tint = C.faint, modifier = Modifier.size(14.dp))
        }
        HDivider()
    }
}

@Composable
private fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth().clickable { onChange(!checked) }) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = Ty.row, color = C.fg, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            MiniSwitch(checked, onChange, title)
        }
        HDivider()
    }
}

@Composable
private fun LinkRow(title: String, icon: ImageVector, divider: Boolean = true, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = Ty.row, color = C.fg, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Icon(icon, null, tint = C.faint, modifier = Modifier.size(14.dp))
        }
        if (divider) HDivider()
    }
}

// ─── Help ────────────────────────────────────────────────────────────────────

/** The guide, as a page: tap a topic to open it. */
@Composable
fun HelpScreen(onBack: () -> Unit) {
    val topics = remember { Guide.topics() }
    var open by remember { mutableStateOf<Int?>(0) }
    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenHeader(Lang.str(R.string.help), onBack)
        LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 40.dp)) {
            itemsIndexed(topics) { i, (title, text) ->
                val expanded = open == i
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { open = if (expanded) null else i }
                            .semantics { stateDescription = if (expanded) Lang.str(R.string.open) else Lang.str(R.string.closed) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(title, style = Ty.rowTitle, color = C.fg, modifier = Modifier.weight(1f))
                        Icon(UI.Chevron, null, tint = C.faint, modifier = Modifier.size(14.dp).rotate(if (expanded) 90f else 0f))
                    }
                    if (expanded) Text(text, style = Ty.body, color = C.body, modifier = Modifier.padding(bottom = 16.dp))
                    HDivider()
                }
            }
        }
    }
}
