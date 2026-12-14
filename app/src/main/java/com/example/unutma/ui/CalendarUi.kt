package com.example.unutma.ui

import android.Manifest
import android.R
import android.app.DatePickerDialog
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.unutma.Note
import com.example.unutma.R
import com.example.unutma.data.Cal
import com.example.unutma.data.CalEvent
import com.example.unutma.data.CalInfo
import com.example.unutma.data.Repo
import com.example.unutma.data.Routines
import com.example.unutma.data.noteDisplayTitle
import com.example.unutma.notify.CalendarWatch
import com.example.unutma.ui.theme.C
import com.example.unutma.ui.theme.Ty
import com.example.unutma.util.Fmt
import com.example.unutma.util.Lang
import com.example.unutma.widget.Widgets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private fun dayName(day: Long, today: Long): String {
    val ms = Routines.startOf(day)
    val base = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(ms))
    return when (day) {
        today -> Lang.str(R.string.today_dot, base)
        today + 1 -> Lang.str(R.string.tomorrow_dot, base)
        else -> base
    }
}

/**
 * Events for [days] days from [fromDay], reloaded whenever [version] changes and when you come
 * back to the app (so events added in Google Calendar show up).
 */
@Composable
fun rememberEvents(fromDay: Long, days: Int, version: Int): List<CalEvent> {
    val ctx = LocalContext.current
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { resumed++; onPauseOrDispose { } }
    val events by produceState(emptyList<CalEvent>(), fromDay, days, version, resumed) {
        value = withContext(Dispatchers.IO) { Cal.events(ctx, Routines.startOf(fromDay), Routines.startOf(fromDay + days)) }
    }
    return events
}

/** The coloured ring used for calendar events (notes use a filled dot). */
@Composable
private fun EventRing(color: Color) {
    Box(Modifier.size(8.dp).border(2.dp, color, CircleShape))
}

/** One event in the agenda: tap it to edit it; the linked note opens from its own line. */
@Composable
private fun EventRow(e: CalEvent, onOpenNote: (Int) -> Unit, onEdit: () -> Unit) {
    val ctx = LocalContext.current
    val color = Color(e.color or 0xFF000000.toInt())
    val linked = remember(e.eventId) { Cal.linkedNote(ctx, e.eventId) }
    val soon = Cal.soonText(e)
    Column(Modifier.fillMaxWidth().background(C.bg).clickable(onClickLabel = Lang.str(R.string.edit_event), onClick = onEdit)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.width(48.dp)) {
                Text(if (e.allDay) Lang.str(R.string.all_day_2) else Fmt.time(e.begin), style = Ty.monoValue, color = C.fg)
                if (!e.allDay) Text(Fmt.time(e.end), style = Ty.mono, color = C.faint)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EventRing(color)
                    Text(e.title, style = Ty.rowTitle, color = C.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val sub = listOfNotNull(e.calendarName.ifBlank { null }, e.location).joinToString(" · ")
                if (linked != null) Row(
                    Modifier.clickable(onClickLabel = Lang.str(R.string.open_the_linked_note)) { onOpenNote(linked) },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(UI.Text, null, tint = C.accent, modifier = Modifier.size(12.dp))
                    Text(Lang.str(R.string.linked_note), style = Ty.rowSub, color = C.accent)
                } else if (sub.isNotEmpty()) Text(sub, style = Ty.rowSub, color = C.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (soon != null) Text(soon, style = Ty.mono, color = color, modifier = Modifier.padding(top = 3.dp))
        }
        HDivider()
    }
}

// ─── Calendar tab ────────────────────────────────────────────────────────────

/** Weeks you can swipe through: about 10 years back and forward from today. */
private const val WEEK_PAGES = 1041
private const val WEEK_MID = WEEK_PAGES / 2

/** How far ahead the agenda looks when no day is picked. */
private const val UPCOMING_DAYS = 30

/**
 * Seven days to pick from (swipe the strip for earlier or later weeks, tap the month to jump to a
 * date), then the picked day's agenda. Tap the picked day again to unselect it and see the next
 * 30 days instead. Tap an event to edit or delete it, or swipe it to the left to delete it; + adds
 * one on the picked day.
 */
@Composable
fun CalendarScreen(notes: List<Note>, onOpenNote: (Int) -> Unit, openNewEvent: Boolean = false, onNewEventShown: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var granted by remember { mutableStateOf(Cal.canRead(ctx)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        granted = r[Manifest.permission.READ_CALENDAR] == true
        if (granted) { Widgets.refreshAll(ctx); CalendarWatch.schedule(ctx) } // calendar widgets can show events now
    }
    var version by remember { mutableIntStateOf(0) }
    val today = Routines.today()
    // The picked day, or null when you tap it again to unselect it: then the agenda shows the next 30 days.
    var picked by remember { mutableStateOf<Long?>(today) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<CalEvent?>(null) }
    var editing by remember { mutableStateOf<CalEvent?>(null) }
    LaunchedEffect(openNewEvent, granted) { if (openNewEvent && granted) { creating = true; onNewEventShown() } }

    // The week strip is a pager you swipe left/right: page MID is the seven days from today,
    // each page before or after it is seven days earlier or later.
    val pager = rememberPagerState(initialPage = WEEK_MID) { WEEK_PAGES }
    fun weekStart(page: Int): Long = today + (page - WEEK_MID) * 7L
    fun pageOf(day: Long): Int = (WEEK_MID + Math.floorDiv(day - today, 7L).toInt()).coerceIn(0, WEEK_PAGES - 1)
    // After a swipe, keep the picked day if it's in the new week; otherwise pick the week's first day (today on the start page).
    // With no day picked, it stays unselected.
    LaunchedEffect(pager.settledPage) {
        val p = picked ?: return@LaunchedEffect
        val start = weekStart(pager.settledPage)
        if (p !in start until start + 7) picked = start
    }
    fun jumpTo(day: Long) {
        picked = day
        scope.launch { pager.animateScrollToPage(pageOf(day)) }
    }

    Box(Modifier.fillMaxSize().background(C.bg)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 30.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(Lang.str(R.string.calendar), style = Ty.screenTitle, color = C.fg, modifier = Modifier.weight(1f))
                if (granted && (picked != today || pager.currentPage != WEEK_MID)) {
                    Text(
                        Lang.str(R.string.today_caps), style = Ty.mono, color = C.accent,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClickLabel = Lang.str(R.string.go_back_to_today)) { jumpTo(today) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                }
                // Tap the month to jump to any date.
                Text(
                    SimpleDateFormat("MMM yyyy", Locale.getDefault()).format(Date(Routines.startOf(picked ?: weekStart(pager.currentPage)))).uppercase(),
                    style = Ty.mono, color = C.muted,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = granted, onClickLabel = Lang.str(R.string.pick_a_date)) {
                        val cal = Calendar.getInstance().apply { timeInMillis = Routines.startOf(picked ?: weekStart(pager.currentPage)) }
                        DatePickerDialog(
                            ctx, R.style.Theme_DeviceDefault_Dialog_Alert,
                            { _, y, m, d ->
                                val ms = Calendar.getInstance().apply { clear(); set(y, m, d, 12, 0) }.timeInMillis
                                jumpTo(Routines.dayOf(ms))
                            },
                            cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH),
                        ).show()
                    }.padding(horizontal = 4.dp, vertical = 4.dp),
                )
            }
            if (!granted) {
                Column(Modifier.fillMaxSize().padding(40.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        Lang.str(R.string.calendar_intro),
                        style = Ty.rowSub, color = C.muted, textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(18.dp))
                    TextButtonU(Lang.str(R.string.connect_calendar), { ask.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)) })
                }
                return@Box
            }
            // Seven days per page; swipe for earlier or later weeks.
            HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth(), beyondViewportPageCount = 1) { page ->
                val start = weekStart(page)
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val dots = rememberEvents(start, 7, version).groupBy { Routines.dayOf(it.begin) }
                    for (i in 0..6) {
                        val d = start + i
                        val on = d == picked
                        Column(
                            Modifier.weight(1f).height(64.dp).clip(RoundedCornerShape(14.dp)).background(if (on) C.accent else Color.Transparent)
                                .then(if (d == today && !on) Modifier.border(1.dp, C.accent, RoundedCornerShape(14.dp)) else Modifier)
                                // Tap the picked day again to unselect it and see the next 30 days.
                                .clickable(role = Role.Tab, onClickLabel = if (on) Lang.str(R.string.show_the_next_30_days) else null) { picked = if (on) null else d }
                                .semantics { contentDescription = dayName(d, today) },
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                        ) {
                            Text(Routines.DAY_NAMES[Routines.weekday(d) - 1].uppercase(), style = Ty.mono, color = if (on) C.bg else C.muted)
                            Text(SimpleDateFormat("d", Locale.getDefault()).format(Date(Routines.startOf(d))), style = Ty.monoValue, color = if (on) C.bg else C.fg)
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.height(6.dp).padding(top = 2.dp)) {
                                dots[d].orEmpty().map { it.color }.distinct().take(3).forEach { col ->
                                    Box(Modifier.size(4.dp).clip(CircleShape).background(if (on) C.bg else Color(col or 0xFF000000.toInt())))
                                }
                            }
                        }
                    }
                }
            }
            val day = picked
            if (day != null) {
                // Just the picked day's events.
                val events = rememberEvents(day, 1, version)
                Text(dayName(day, today).uppercase(), style = Ty.section, color = C.fg, modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 6.dp))
                HDivider(C.faint, Modifier.padding(horizontal = 24.dp))
                if (events.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(40.dp), contentAlignment = Alignment.TopCenter) {
                        Text(Lang.str(R.string.nothing_on_this_day), style = Ty.rowSub, color = C.muted)
                    }
                } else LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 120.dp)) {
                    items(events, key = { "e${it.eventId}_${it.begin}" }) { e ->
                        SwipeToDelete(onDelete = { deleting = e }) { EventRow(e, onOpenNote = onOpenNote, onEdit = { editing = e }) }
                    }
                }
            } else {
                // No day picked: everything that hasn't ended yet in the next 30 days, under a heading per day.
                val now = System.currentTimeMillis()
                val byDay = rememberEvents(today, UPCOMING_DAYS, version).filter { it.end > now }
                    .groupBy { Routines.dayOf(it.begin).coerceAtLeast(today) }.toSortedMap()
                Text(Lang.str(R.string.next_days_caps, UPCOMING_DAYS), style = Ty.section, color = C.fg, modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 6.dp))
                HDivider(C.faint, Modifier.padding(horizontal = 24.dp))
                if (byDay.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(40.dp), contentAlignment = Alignment.TopCenter) {
                        Text(Lang.str(R.string.nothing_next_days_dot, UPCOMING_DAYS), style = Ty.rowSub, color = C.muted)
                    }
                } else LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 120.dp)) {
                    byDay.forEach { (d, events) ->
                        item(key = "d$d") {
                            Text(
                                dayName(d, today).uppercase(), style = Ty.mono, color = if (d == today) C.accent else C.muted,
                                modifier = Modifier.fillMaxWidth().clickable(onClickLabel = Lang.str(R.string.show_this_day)) { jumpTo(d) }.padding(top = 16.dp, bottom = 2.dp),
                            )
                        }
                        items(events, key = { "u${it.eventId}_${it.begin}" }) { e ->
                            SwipeToDelete(onDelete = { deleting = e }) { EventRow(e, onOpenNote = onOpenNote, onEdit = { editing = e }) }
                        }
                    }
                }
            }
        }
        if (granted) Box(
            Modifier.align(Alignment.BottomEnd).padding(end = 24.dp, bottom = 32.dp).size(56.dp).clip(CircleShape).background(C.bg)
                .border(1.dp, C.accent, CircleShape).clickable(role = Role.Button) { creating = true }
                .semantics { contentDescription = Lang.str(R.string.new_event) },
            contentAlignment = Alignment.Center,
        ) { Icon(UI.Plus, null, tint = C.accent, modifier = Modifier.size(22.dp)) }
    }

    val saved = { version++; Widgets.refreshAll(ctx) }
    if (creating) EventSheet(notes, picked ?: today, editing = null, onDismiss = { creating = false }, onSaved = saved)
    editing?.let { e ->
        EventSheet(notes, picked ?: Routines.dayOf(e.begin), editing = e, onDismiss = { editing = null }, onSaved = saved,
            onDelete = { editing = null; deleting = e })
    }
    deleting?.let { e ->
        ConfirmDialog(
            Lang.str(R.string.delete_quoted, e.title),
            Lang.str(if (e.repeats) R.string.event_delete_series else R.string.event_delete_one, e.calendarName.ifBlank { Lang.str(R.string.your_calendar) }),
            Lang.str(R.string.delete),
            {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { Cal.delete(ctx, e.eventId) }
                    if (!ok) Toast.makeText(ctx, Lang.str(R.string.couldnt_delete_that_event_the_calendar_may), Toast.LENGTH_LONG).show()
                    version++; Widgets.refreshAll(ctx)
                }
            },
            { deleting = null },
        )
    }
}

/** Swipe the row to the left past the red "Delete" to delete it (it asks first). Screen readers get a Delete action. */
@Composable
private fun SwipeToDelete(onDelete: () -> Unit, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val limit = with(density) { 92.dp.toPx() }
    var offset by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val shown by animateFloatAsState(if (dragging) offset else 0f, label = "swipe")
    Box(
        Modifier.fillMaxWidth().semantics {
            customActions = listOf(CustomAccessibilityAction(Lang.str(R.string.delete)) { onDelete(); true })
        },
    ) {
        Row(Modifier.matchParentSize().background(C.danger), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(92.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(UI.Trash, null, tint = Color.White, modifier = Modifier.size(18.dp))
                Text(Lang.str(R.string.delete), style = Ty.rowSub, color = Color.White)
            }
        }
        Box(
            Modifier.graphicsLayer { translationX = shown }.draggable(
                orientation = Orientation.Horizontal,
                state = rememberDraggableState { d -> offset = (offset + d).coerceIn(-limit * 1.5f, 0f) },
                onDragStarted = { dragging = true },
                onDragStopped = { if (offset < -limit) onDelete(); offset = 0f; dragging = false },
            ),
        ) { content() }
    }
}

// ─── New / edit event ────────────────────────────────────────────────────────

/** Extra reminders on top of the one every event gets when it starts. -1 = choose your own. */
private val EXTRA_REMINDERS: List<Pair<Int?, String>> get() = listOf(
    null to Lang.str(R.string.none), 10 to Lang.str(R.string.n_10_min_before), 60 to Lang.str(R.string.n_1_hour_before),
    1440 to Lang.str(R.string.n_1_day_before), -1 to Lang.str(R.string.custom_2),
)
private val REPEATS: List<Pair<String, String>> get() = listOf(
    "NONE" to Lang.str(R.string.never), "DAILY" to Lang.str(R.string.every_day), "WEEKLY" to Lang.str(R.string.every_week),
    "MONTHLY" to Lang.str(R.string.every_month), "YEARLY" to Lang.str(R.string.every_year),
)
/** Shown for a repeat made in Google Calendar that the sheet can't show; it's kept as it is unless you pick another. */
private val CUSTOM_REPEAT: Pair<String, String> get() = Cal.REPEAT_CUSTOM to Lang.str(R.string.custom_repeat_google)

private fun reminderText(m: Int?): String = when {
    m == null -> Lang.str(R.string.at_the_start)
    m == 1440 -> Lang.str(R.string.reminder_start_plus_day)
    m % 1440 == 0 -> Lang.str(R.string.reminder_start_plus_days, m / 1440)
    m % 60 == 0 -> Lang.str(R.string.reminder_start_plus_h, m / 60)
    else -> Lang.str(R.string.reminder_start_plus_min, m)
}

/** The event sheet: a new event ([editing] null), or changes to one you tapped (with a Delete button at the bottom). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventSheet(notes: List<Note>, day: Long, editing: CalEvent?, onDismiss: () -> Unit, onSaved: () -> Unit, onDelete: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val calendars by produceState(emptyList<CalInfo>()) { value = withContext(Dispatchers.IO) { Cal.calendars(ctx).filter { it.writable } } }
    var title by remember { mutableStateOf(editing?.title?.takeIf { it != Lang.str(R.string.no_title) } ?: "") }
    var allDay by remember { mutableStateOf(editing?.allDay ?: false) }
    val firstStart = remember {
        editing?.begin ?: if (day == Routines.today()) Cal.nextHour() else Routines.startOf(day) + 9 * 60 * 60_000L
    }
    var start by remember { mutableLongStateOf(firstStart) }
    var end by remember { mutableLongStateOf(editing?.end ?: (firstStart + 60 * 60_000L)) }
    var calId by remember { mutableStateOf(editing?.calendarId) }
    var reminder by remember { mutableStateOf<Int?>(null) }
    var repeat by remember { mutableStateOf("NONE") }
    // What the event had when the sheet opened: only what you change is written back.
    var loadedReminder by remember { mutableStateOf<Int?>(null) }
    var loadedRepeat by remember { mutableStateOf("NONE") }
    var noteId by remember { mutableStateOf(editing?.let { Cal.linkedNote(ctx, it.eventId) }) }
    var picker by remember { mutableStateOf("") } // which sub-dialog is open
    // Editing: fill in the repeat and extra reminder from the calendar.
    LaunchedEffect(editing) {
        val e = editing ?: return@LaunchedEffect
        val d = withContext(Dispatchers.IO) { Cal.details(ctx, e.eventId) } ?: return@LaunchedEffect
        repeat = d.repeat; reminder = d.extraReminder
        loadedRepeat = d.repeat; loadedReminder = d.extraReminder
    }
    val repeatOptions = if (loadedRepeat == Cal.REPEAT_CUSTOM) REPEATS + CUSTOM_REPEAT else REPEATS
    val cal = calendars.firstOrNull { it.id == calId } ?: calendars.firstOrNull()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = C.menuBg, contentColor = C.fg,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp).navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButtonU(Lang.str(R.string.cancel), onDismiss, color = C.muted)
                Text(if (editing == null) Lang.str(R.string.new_event) else Lang.str(R.string.edit_event), style = Ty.rowTitle, color = C.fg, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                TextButtonU(Lang.str(R.string.save), {
                    val c = cal ?: return@TextButtonU
                    val name = title.trim().ifEmpty { Lang.str(R.string.new_event) }
                    Repo.scope.launch {
                        val id = if (editing == null) Cal.insert(ctx, c.id, name, start, end, allDay, reminder, repeat)
                        else editing.eventId.takeIf {
                            Cal.update(
                                ctx, it, editing.begin, c.id, name, start, end, allDay, reminder, repeat,
                                repeatChanged = repeat != loadedRepeat, remindersChanged = reminder != loadedReminder,
                            )
                        }
                        if (id != null) Cal.setLinkedNote(ctx, id, noteId)
                        withContext(Dispatchers.Main) {
                            if (id == null) Toast.makeText(ctx, Lang.str(R.string.couldnt_save_the_event), Toast.LENGTH_LONG).show()
                            onSaved(); onDismiss()
                        }
                    }
                }, enabled = cal != null)
            }
            UField(
                title, { title = it }, Lang.str(R.string.event_title), Modifier.fillMaxWidth().padding(vertical = 8.dp), style = Ty.editorTitle,
                fieldModifier = if (editing == null) Modifier.focusRequester(rememberAutoFocus()) else Modifier,
                // Titles start with a capital letter, like note titles.
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            HDivider(C.accent)
            SheetSwitchRow(Lang.str(R.string.all_day), allDay) { allDay = it }
            SheetValueRow(Lang.str(R.string.starts), if (allDay) Fmt.date(start) else Fmt.dateTime(start)) { picker = "start" }
            SheetValueRow(Lang.str(R.string.ends), if (allDay) Fmt.date(end) else Fmt.dateTime(end)) { picker = "end" }
            SheetValueRow(Lang.str(R.string.google_calendar), cal?.name ?: Lang.str(R.string.no_calendar_you_can_add_to)) { if (calendars.size > 1) picker = "cal" }
            SheetValueRow(Lang.str(R.string.reminder), reminderText(reminder)) { picker = "reminder" }
            SheetValueRow(Lang.str(R.string.repeat), repeatOptions.firstOrNull { it.first == repeat }?.second ?: CUSTOM_REPEAT.second) { picker = "repeat" }
            SheetValueRow(Lang.str(R.string.linked_note), noteId?.let { id -> notes.firstOrNull { it.id == id }?.let { noteDisplayTitle(it) } } ?: Lang.str(R.string.none)) { picker = "note" }
            // Editing: delete the event from the bottom of the sheet (it asks first).
            if (editing != null && onDelete != null) {
                Spacer(Modifier.height(20.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, C.danger, RoundedCornerShape(14.dp))
                        .clickable(role = Role.Button, onClickLabel = Lang.str(R.string.delete_event), onClick = onDelete).heightIn(min = 52.dp),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(UI.Trash, null, tint = C.danger, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(Lang.str(R.string.delete_event), style = Ty.row, color = C.danger)
                }
            }
        }
    }

    when (picker) {
        "start" -> DateTimePicker(start, withTime = !allDay, onPicked = { at ->
            val len = end - start
            start = at; end = at + len.coerceAtLeast(if (allDay) 0 else 15 * 60_000L); picker = ""
        }, onDismiss = { picker = "" })
        "end" -> DateTimePicker(end, withTime = !allDay, onPicked = { at -> end = at.coerceAtLeast(start); picker = "" }, onDismiss = { picker = "" })
        "cal" -> OptionDialog(Lang.str(R.string.calendar), calendars.map { it.id to (it.name + if (it.account.isNotBlank() && it.account != it.name) " · ${it.account}" else "") },
            cal?.id, { calId = it }, { picker = "" })
        "reminder" -> OptionDialog(Lang.str(R.string.also_remind_me), EXTRA_REMINDERS, if (reminder != null && EXTRA_REMINDERS.none { it.first == reminder }) -1 else reminder,
            { m -> if (m == -1) picker = "custom" else { reminder = m; picker = "" } }, { if (picker == "reminder") picker = "" })
        "custom" -> CustomReminderDialog(reminder, { reminder = it }, { picker = "" })
        "repeat" -> OptionDialog(Lang.str(R.string.repeat), repeatOptions, repeat, { repeat = it }, { picker = "" })
        "note" -> OptionDialog(Lang.str(R.string.linked_note), listOf<Pair<Int?, String>>(null to Lang.str(R.string.none)) + notes.sortedByDescending { it.updatedAt }.take(40).map { it.id to noteDisplayTitle(it) },
            noteId, { noteId = it }, { picker = "" })
    }
}

/** "Custom…" extra reminder: a number of minutes, hours or days before the event. */
@Composable
private fun CustomReminderDialog(current: Int?, onSet: (Int?) -> Unit, onDismiss: () -> Unit) {
    val units = listOf(1 to "minutes", 60 to "hours", 1440 to "days")
    val startUnit = when { current == null -> 60; current % 1440 == 0 -> 1440; current % 60 == 0 -> 60; else -> 1 }
    var unit by remember { mutableIntStateOf(startUnit) }
    var amount by remember { mutableStateOf(((current ?: 120) / startUnit).toString()) }
    UDialog(onDismiss, Lang.str(R.string.remind_me_before)) {
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            UField(amount, { amount = it.filter(Char::isDigit).take(4) }, Lang.str(R.string.how_many), Modifier.fillMaxWidth(),
                fieldModifier = Modifier.focusRequester(rememberAutoFocus()),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            Segmented(units, unit) { unit = it }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            Spacer(Modifier.weight(1f))
            TextButtonU(Lang.str(R.string.cancel), onDismiss, color = C.muted)
            TextButtonU(Lang.str(R.string.set), {
                val n = amount.toIntOrNull() ?: 0
                onSet(if (n <= 0) null else n * unit); onDismiss()
            })
        }
    }
}

@Composable
private fun SheetValueRow(title: String, value: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = Ty.row, color = C.fg, modifier = Modifier.weight(1f))
            Text(value, style = Ty.monoValue, color = C.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
            Spacer(Modifier.width(6.dp))
            Icon(UI.Chevron, null, tint = C.faint, modifier = Modifier.size(14.dp))
        }
        HDivider()
    }
}

@Composable
private fun SheetSwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth().clickable { onChange(!checked) }) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = Ty.row, color = C.fg, modifier = Modifier.weight(1f))
            MiniSwitch(checked, onChange, title)
        }
        HDivider()
    }
}
