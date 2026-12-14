package com.example.unutma.ui

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.unutma.Label
import com.example.unutma.Note
import com.example.unutma.R
import com.example.unutma.data.CheckBlock
import com.example.unutma.data.Prefs
import com.example.unutma.data.Repo
import com.example.unutma.data.Routines
import com.example.unutma.data.noteDisplayTitle
import com.example.unutma.export.Exporter
import com.example.unutma.notify.Notifier
import com.example.unutma.ui.theme.C
import com.example.unutma.ui.theme.Ty
import com.example.unutma.ui.theme.swatch
import com.example.unutma.util.Fmt
import com.example.unutma.util.Lang
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

/** Which of the note editor's sheets and dialogs is open. */
@Stable
internal class EditorDialogState {
    var details by mutableStateOf(false)
    var label by mutableStateOf(false)
    var reminder by mutableStateOf(false)
    var reminderTime by mutableStateOf(false)   // tapped the reminder's date and time in the note
    var countdown by mutableStateOf(false)
    var expiry by mutableStateOf(false)
    var datePickDirect by mutableStateOf(false) // opened by tapping the date in the note: straight to the picker
    var routine by mutableStateOf(false)
    var link by mutableStateOf(false)
    var share by mutableStateOf(false)
    var deleteConfirm by mutableStateOf(false)
}

/** What the editor's sheets and dialogs can do, handed down from the editor. */
internal class EditorActions(
    /** Changes the note's details (label, dates, pins…); saved like any edit, but not undoable. */
    val updateNote: ((Note) -> Note) -> Unit,
    /** Runs [block] once notifications are allowed (asks first on Android 13+). */
    val withNotifications: (block: () -> Unit) -> Unit,
    val unlock: (onSuccess: () -> Unit) -> Unit,
    val manageLabels: () -> Unit,
    /** Deletes the note (to Recently deleted) and leaves the editor. */
    val delete: () -> Unit,
)

/** The Details sheet (everything about the note that isn't its text) and the editor's dialogs. */
@Composable
internal fun EditorDialogs(
    s: EditorState,
    d: EditorDialogState,
    labels: List<Label>,
    allNotes: List<Note>,
    actions: EditorActions,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val label = labels.firstOrNull { it.id == s.note.labelId }
    val updateNote = actions.updateNote
    val withNotifications = actions.withNotifications

    if (d.details) DetailsSheet(onDismiss = { d.details = false }) {
        val hasChecks = s.items.any { it.block is CheckBlock }
        SheetRow(Lang.str(R.string.label), UI.Tag, label?.name ?: Lang.str(R.string.none)) { d.details = false; d.label = true }
        SheetRow(Lang.str(R.string.countdown), UI.Calendar, s.note.countdownAt?.let { Fmt.countdown(it) } ?: Lang.str(R.string.off)) {
            d.details = false; d.datePickDirect = false; d.countdown = true
        }
        SheetRow(Lang.str(R.string.expires), UI.Hourglass, s.note.expiresAt?.let { Fmt.dayMonth(it) } ?: Lang.str(R.string.never)) {
            d.details = false; d.datePickDirect = false; d.expiry = true
        }
        if (hasChecks) SheetRow(Lang.str(R.string.repeat_routine), UI.Repeat, Routines.describe(s.note.resetMode)) { d.details = false; d.routine = true }
        SheetSwitch(Lang.str(R.string.pin_to_top), UI.PinTop, s.note.isPinned) { v -> updateNote { it.copy(isPinned = v) } }
        SheetSwitch(Lang.str(R.string.pin_to_notification_bar), UI.PinBar, s.note.pinnedToBar) { v ->
            if (v) withNotifications { updateNote { it.copy(pinnedToBar = true) } } else updateNote { it.copy(pinnedToBar = false) }
        }
        SheetSwitch(Lang.str(R.string.lock), UI.Lock, s.note.isLocked) { v ->
            if (v) {
                updateNote { it.copy(isLocked = true) }
                val p = Prefs.get(ctx)
                if (!p.flag("lock_warned")) {
                    p.setFlag("lock_warned", true)
                    Toast.makeText(ctx, Lang.str(R.string.lock_warning), Toast.LENGTH_LONG).show()
                }
            } else actions.unlock { updateNote { it.copy(isLocked = false) } }
        }
        if (hasChecks) SheetRow(Lang.str(R.string.untick_all), UI.Restore, null) { d.details = false; s.uncheckAll() }
    }

    if (d.label) LabelPickerDialog(
        labels, s.note.labelId, { id -> updateNote { it.copy(labelId = id) } }, actions.manageLabels, { d.label = false },
        onCreate = { name, color ->
            scope.launch {
                val id = withContext(Dispatchers.IO) { Repo.addLabel(ctx, name, color) }
                updateNote { it.copy(labelId = id) }
            }
        },
    )
    if (d.reminder) ReminderDialog(s.note.reminderAt, s.note.nagMinutes, { at, nag ->
        if (at != null) withNotifications { updateNote { it.copy(reminderAt = at, nagMinutes = nag) } }
        else { updateNote { it.copy(reminderAt = null, nagMinutes = 0) }; Notifier.cancelReminder(ctx, s.note.id) }
    }, { d.reminder = false })
    if (d.countdown) DateOrRemove(
        Lang.str(R.string.count_down_to), s.note.countdownAt,
        onSet = { at -> updateNote { it.copy(countdownAt = at) } },
        onRemove = { updateNote { it.copy(countdownAt = null) } },
        onDismiss = { d.countdown = false }, hour = 9,
        withTime = true, openPicker = d.datePickDirect,
    )
    if (d.expiry) DateOrRemove(
        Lang.str(R.string.expires_on), s.note.expiresAt,
        onSet = { at -> updateNote { it.copy(expiresAt = at) } },
        onRemove = { updateNote { it.copy(expiresAt = null) } },
        onDismiss = { d.expiry = false }, hour = 23, minute = 59,
        note = Lang.str(R.string.on_that_day_the_note_moves_to_recently),
        openPicker = d.datePickDirect,
    )
    // Tapping the reminder's date and time in the note opens the date and time picker straight away.
    if (d.reminderTime) s.note.reminderAt?.let { current ->
        DateTimePicker(current, withTime = true, onPicked = { at ->
            withNotifications { updateNote { it.copy(reminderAt = at) } }
            d.reminderTime = false
        }, onDismiss = { d.reminderTime = false })
    }
    if (d.routine) RoutineDialog(
        s.note.resetMode,
        { mode -> updateNote { it.copy(resetMode = mode, lastResetAt = System.currentTimeMillis()) } }, { d.routine = false },
    )
    if (d.link) LinkPicker(allNotes.filter { it.id != s.note.id }, { title -> s.insertAtCursor("[[$title]]") }, { d.link = false })
    if (d.share) UDialog({ d.share = false }, Lang.str(R.string.share)) {
        val n = s.toNote(); val blocks = s.blocks()
        val colorInt = swatch(label?.color ?: Prefs.get(ctx).current.accentKey).dark.toArgb()
        val dark = C.isDark
        DialogRow(Lang.str(R.string.as_text), { d.share = false; Exporter.shareText(ctx, n, blocks) }, UI.Text)
        DialogRow(Lang.str(R.string.as_pdf), { d.share = false; scope.launch { Exporter.sharePdf(ctx, n, blocks, label?.name, colorInt) } }, UI.Copy)
        DialogRow(Lang.str(R.string.as_image), { d.share = false; scope.launch { Exporter.shareImage(ctx, n, blocks, label?.name, colorInt, dark) } }, UI.Image)
    }
    if (d.deleteConfirm) ConfirmDialog(
        Lang.str(R.string.delete_note), Lang.str(R.string.it_stays_in_recently_deleted_for_a_while_so), Lang.str(R.string.delete),
        actions.delete,
        { d.deleteConfirm = false },
    )
}

/** Date-only picker with a "Remove" option when a date is already set. */
@Composable
internal fun DateOrRemove(
    title: String, current: Long?, onSet: (Long) -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit,
    hour: Int, minute: Int = 0, note: String? = null,
    withTime: Boolean = false,      // pick a time too (countdowns)
    openPicker: Boolean = false,    // go straight to the date picker (tapped the date in the note)
) {
    var picking by remember { mutableStateOf(current == null || openPicker) }
    if (picking) {
        DateTimePicker(current ?: System.currentTimeMillis() + 24L * 60 * 60 * 1000, withTime = withTime, onPicked = { at ->
            if (withTime) onSet(at) else {
                val c = Calendar.getInstance().apply { timeInMillis = at; set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute) }
                onSet(c.timeInMillis)
            }
            onDismiss()
        }, onDismiss = { if (current == null || openPicker) onDismiss() else picking = false }, defaultHour = hour)
        return
    }
    UDialog(onDismiss, title) {
        if (current != null) Text(
            (if (withTime) Fmt.dateTime(current) + " · " + Fmt.countdown(current, long = true) else Fmt.date(current) + " · " + Fmt.relative(current, long = true)),
            style = Ty.mono, color = C.muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        if (note != null) Text(note, style = Ty.rowSub, color = C.muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        DialogRow(if (withTime) Lang.str(R.string.change_date_and_time) else Lang.str(R.string.change_date), { picking = true }, UI.Calendar)
        DialogRow(Lang.str(R.string.remove), { onRemove(); onDismiss() }, UI.Close, color = C.danger, iconTint = C.danger)
    }
}

/** Pick a note to link to; inserts [[Title]]. */
@Composable
internal fun LinkPicker(notes: List<Note>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var q by remember { mutableStateOf("") }
    val titled = remember(notes) { notes.map { it to noteDisplayTitle(it) }.sortedBy { it.second.lowercase() } }
    val shown = titled.filter { q.isBlank() || it.second.contains(q.trim(), ignoreCase = true) }.take(40)
    UDialog(onDismiss, Lang.str(R.string.link_a_note)) {
        UField(q, { q = it }, Lang.str(R.string.search_or_type_a_new_title), Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp))
        HDivider(modifier = Modifier.padding(horizontal = 20.dp))
        Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
            if (q.isNotBlank() && titled.none { it.second.equals(q.trim(), ignoreCase = true) }) {
                DialogRow(Lang.str(R.string.link_to_new_note, q.trim()), { onPick(q.trim()); onDismiss() }, UI.PlusBold)
            }
            shown.forEach { (_, title) -> DialogRow(title, { onPick(title); onDismiss() }, UI.Link) }
        }
    }
}
