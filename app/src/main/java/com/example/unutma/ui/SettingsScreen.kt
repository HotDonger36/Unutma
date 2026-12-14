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
        ScreenHeader("Settings", onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Spacer(Modifier.height(0.dp))

            SettingsSection("Appearance") {
                Column(Modifier.padding(top = 12.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Theme", style = Ty.row, color = C.fg)
                    Segmented(ThemeMode.entries.map { it to it.label }, settings.themeMode) { m -> onChange { it.copy(themeMode = m) } }
                }
                HDivider()
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Accent colour", style = Ty.row, color = C.fg, modifier = Modifier.weight(1f))
                    Box(Modifier.offset(x = 6.dp)) {
                        SwatchRow(ACCENTS.map { it.key }, settings.accentKey, { k -> onChange { it.copy(accentKey = k) } })
                    }
                }
                HDivider()
                ValueRow("Text size", settings.textSize.label) { sizeDialog = true }
                ValueRow("Language", settings.language.label) { languageDialog = true }
            }

            SettingsSection("Notes") {
                ValueRow("Default sort order", settings.sortOrder.label) { sortDialog = true }
                ValueRow("Keep recently deleted notes", archiveLabel(settings.archiveDays)) { archiveDialog = true }
            }

            SettingsSection("Widgets") {
                ValueRow("Default widget text size", settings.widgetTextSize.label) { widgetSizeDialog = true }
            }

            SettingsSection("Notifications") {
                SwitchRow("Sound", settings.sound) { v -> onChange { it.copy(sound = v) }; Notifier.reminderChannel(ctx) }
                if (settings.sound) {
                    ValueRow("Reminder sound", soundName(ctx, settings.soundUri)) {
                        val i = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION or RingtoneManager.TYPE_ALARM)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Reminder sound")
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                        settings.soundUri.takeIf { it.isNotBlank() }?.let { i.putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(it)) }
                        soundPicker.launch(i)
                    }
                    SwitchRow("Play as an alarm (loud, even on silent)", settings.soundAlarm) { v ->
                        onChange { it.copy(soundAlarm = v) }; Notifier.reminderChannel(ctx)
                    }
                }
                SwitchRow("Vibration", settings.vibration) { v -> onChange { it.copy(vibration = v) }; Notifier.reminderChannel(ctx) }
                SwitchRow("Show pinned notes opened", settings.pinExpanded) { v ->
                    onChange { it.copy(pinExpanded = v) }
                    Repo.scope.launch { Notifier.resyncPins(ctx.applicationContext) }
                }
                LinkRow("Android notification settings", UI.External) {
                    val i = if (Build.VERSION.SDK_INT >= 26) Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, ctx.packageName)
                    else Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))
                    ctx.startActivity(i)
                }
            }

            BackupSection(unlock)

            SettingsSection("Help and about") {
                LinkRow("Help", UI.Chevron, onClick = onHelp)
                LinkRow("Add the guide notes", UI.PlusBold) {
                    Repo.scope.launch {
                        Guide.add(ctx.applicationContext)
                        withContext(Dispatchers.Main) {
                            Toast.makeText(ctx, Lang.tr("Guide notes added to the Guide label"), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                LinkRow("Send feedback", UI.Chevron, onClick = onFeedback)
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

    if (sortDialog) OptionDialog("Default sort order", SortOrder.entries.map { it to it.label }, settings.sortOrder,
        { v -> onChange { it.copy(sortOrder = v) } }, { sortDialog = false })
    if (archiveDialog) OptionDialog("Keep recently deleted notes for", ARCHIVE_OPTIONS, settings.archiveDays,
        { v -> onChange { it.copy(archiveDays = v) } }, { archiveDialog = false })
    if (sizeDialog) OptionDialog("Text size", TextSize.entries.map { it to it.label }, settings.textSize,
        { v -> onChange { it.copy(textSize = v) } }, { sizeDialog = false })
    if (languageDialog) OptionDialog("Language", AppLanguage.entries.map { it to it.label }, settings.language,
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
    if (widgetSizeDialog) OptionDialog("Widget text size", TextSize.entries.map { it to it.label }, settings.widgetTextSize,
        { v -> onChange { it.copy(widgetTextSize = v) }; Widgets.refreshAll(ctx) }, { widgetSizeDialog = false })
}

/** The name of the chosen reminder sound ("Default" when you haven't picked one). */
private fun soundName(ctx: Context, uri: String): String {
    if (uri.isBlank()) return "Default"
    return try { RingtoneManager.getRingtone(ctx, Uri.parse(uri))?.getTitle(ctx) ?: "Custom" } catch (_: Exception) { "Custom" }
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
        ScreenHeader("Help", onBack)
        LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 40.dp)) {
            itemsIndexed(topics) { i, (title, text) ->
                val expanded = open == i
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { open = if (expanded) null else i }
                            .semantics { stateDescription = if (expanded) "Open" else "Closed" },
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
