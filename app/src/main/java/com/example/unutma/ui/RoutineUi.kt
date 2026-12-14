package com.example.unutma.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.unutma.Label
import com.example.unutma.Note
import com.example.unutma.R
import com.example.unutma.RESET_DAILY
import com.example.unutma.RESET_NONE
import com.example.unutma.RESET_WEEKLY
import com.example.unutma.data.CheckBlock
import com.example.unutma.data.Routines
import com.example.unutma.data.noteDisplayTitle
import com.example.unutma.data.parseBlocks
import com.example.unutma.data.stripMarkdown
import com.example.unutma.ui.theme.C
import com.example.unutma.ui.theme.Ty
import com.example.unutma.ui.theme.labelColor
import com.example.unutma.util.Fmt
import com.example.unutma.util.Lang
import com.example.unutma.widget.Widgets
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date

/** Everything a routine row needs, worked out once per note change. */
data class RoutineInfo(
    val note: Note,
    val title: String,
    val color: Color,
    val nextIndex: Int,        // index of the next box to tick (among boxes with text), -1 = none
    val nextText: String?,
    val done: Int,
    val total: Int,
    val dueToday: Boolean,
    val streak: Int,
    val best: Int,
    val week: List<Routines.DaySquare>,
)

@Composable
fun rememberRoutines(notes: List<Note>, labels: List<Label>): List<RoutineInfo> {
    val ctx = LocalContext.current
    val accent = C.accent
    val labelColors = labels.associate { it.id to labelColor(it.color) }
    return remember(notes, labels, accent) {
        val today = Routines.today()
        notes.filter { Routines.isRoutine(it) && parseBlocks(it).any { b -> b is CheckBlock } }
            .sortedBy { noteDisplayTitle(it).lowercase() }
            .map { n ->
                val checks = parseBlocks(n).filterIsInstance<CheckBlock>().filter { it.text.isNotBlank() }
                val next = checks.indexOfFirst { !it.checked }
                val hist = Routines.history(ctx, n.id)
                RoutineInfo(
                    note = n,
                    title = noteDisplayTitle(n),
                    color = n.labelId?.let { labelColors[it] } ?: accent,
                    nextIndex = if (n.isLocked) -1 else next,
                    nextText = if (n.isLocked || next < 0) null else stripMarkdown(checks[next].text).trim(),
                    done = checks.count { it.checked },
                    total = checks.size,
                    dueToday = n.resetMode == RESET_WEEKLY || Routines.isScheduled(n.resetMode, today),
                    streak = Routines.streak(n.resetMode, hist, today),
                    best = Routines.best(ctx, n),
                    week = Routines.week(n.resetMode, hist, today),
                )
            }
    }
}

/**
 * A row of day squares (a week, Monday first). Each square fills from the bottom to the share of boxes
 * ticked that day: see-through while unfinished, solid once finished. Today has a coloured border;
 * days the routine isn't due show a small dot. Under each square: the weekday letter and the date.
 * With [onDay], tapping a day opens its details.
 */
@Composable
fun WeekStrip(
    week: List<Routines.DaySquare>,
    color: Color,
    modifier: Modifier = Modifier,
    square: Dp = 18.dp,
    onDay: ((Routines.DaySquare) -> Unit)? = null,
) {
    Row(modifier, horizontalArrangement = Arrangement.SpaceBetween) {
        week.forEach { sq ->
            Column(
                Modifier.clip(RoundedCornerShape(6.dp))
                    .then(if (onDay != null) Modifier.clickable(role = Role.Button) { onDay(sq) } else Modifier)
                    .semantics { contentDescription = daySummary(sq) }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                DaySquareBox(sq, color, square)
                Text(
                    Routines.dayLetter(Routines.weekday(sq.day)),
                    style = Ty.mono.copy(fontSize = 9.sp),
                    color = if (sq.isToday) C.fg else C.faint,
                )
                Text(dateOf(sq.day), style = Ty.mono.copy(fontSize = 10.sp), color = if (sq.isToday) C.fg else C.muted)
            }
        }
    }
}

private fun dateOf(day: Long) = SimpleDateFormat("d", Lang.locale).format(Date(Routines.startOf(day)))

private fun daySummary(sq: Routines.DaySquare): String =
    SimpleDateFormat("EEEE d MMMM", Lang.locale).format(Date(Routines.startOf(sq.day))) + ": " + when {
        !sq.scheduled -> Lang.str(R.string.not_due)
        sq.future -> Lang.str(R.string.to_come)
        else -> Lang.str(R.string.percent_done, sq.percent)
    }

/** One day's square, filled to its %. */
@Composable
private fun DaySquareBox(sq: Routines.DaySquare, color: Color, size: Dp) {
    val track = C.track
    Canvas(Modifier.size(size)) {
        val r = CornerRadius(4.dp.toPx())
        if (!sq.scheduled) {
            drawCircle(track, radius = 1.6.dp.toPx(), center = center)
            return@Canvas
        }
        if (sq.percent > 0 && !sq.future) {
            val top = this.size.height * (1 - sq.percent / 100f)
            clipRect(top = top) {
                drawRoundRect(color.copy(alpha = if (sq.percent >= 100) 1f else 0.4f), cornerRadius = r)
            }
        }
        val sw = (if (sq.isToday) 1.6.dp else 1.dp).toPx()
        drawRoundRect(
            if (sq.isToday || sq.percent >= 100) color else track,
            topLeft = Offset(sw / 2, sw / 2), size = Size(this.size.width - sw, this.size.height - sw),
            cornerRadius = r, style = Stroke(sw),
        )
    }
}

/** A small tickable box for "the next task". */
@Composable
private fun TickBox(color: Color, description: String, onTick: () -> Unit) {
    Box(
        Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Checkbox, onClick = onTick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Box(Modifier.size(16.dp).border(1.dp, color, RoundedCornerShape(4.dp))) }
}

private fun streakText(mode: String, streak: Int, best: Int): String {
    val unit = when {
        mode == RESET_WEEKLY -> R.plurals.weeks
        mode.startsWith("MONTHLY:") -> R.plurals.months
        else -> R.plurals.days
    }
    val s = Lang.plural(unit, streak)
    return if (best > streak) Lang.str(R.string.streak_best, s, best) else s
}

/**
 * What happened on a day: its %, and which items were ticked. On a past day the routine was due, you can tap
 * the items to change what you did (for when you forgot to tick them at the time).
 */
@Composable
private fun DayDetailsDialog(r: RoutineInfo, sq: Routines.DaySquare, onChanged: () -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val names = remember(r.note) {
        parseBlocks(r.note).filterIsInstance<CheckBlock>().filter { it.text.isNotBlank() }.map { stripMarkdown(it.text).trim() }
    }
    val canEdit = !sq.future && sq.day < Routines.today() && sq.scheduled && !r.note.isLocked && names.isNotEmpty()
    val recorded = remember(r.note.id, sq.day) { Routines.ticked(ctx, r.note.id, sq.day) }
    val ticked = remember(r.note.id, sq.day) {
        mutableStateListOf<String>().apply { addAll(recorded ?: if (sq.percent >= 100) names else emptyList()) }
    }
    var percent by remember(r.note.id, sq.day) { mutableIntStateOf(sq.percent) }
    UDialog(onDismiss, SimpleDateFormat("EEEE d MMMM", Lang.locale).format(Date(Routines.startOf(sq.day)))) {
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DaySquareBox(sq.copy(percent = percent), r.color, 28.dp)
                Text(
                    when {
                        !sq.scheduled -> Lang.str(R.string.not_due_this_day)
                        sq.future -> Lang.str(R.string.still_to_come)
                        else -> Lang.str(R.string.percent_done, percent)
                    },
                    style = Ty.rowTitle, color = C.fg,
                )
            }
            when {
                sq.future -> Unit
                canEdit -> {
                    Text(Lang.str(R.string.tap_an_item_to_change_what_you_did_that_day), style = Ty.rowSub, color = C.muted)
                    // The items now in the checklist, then any ticked back then that have since been renamed or removed.
                    (names + ticked.filter { it !in names }).forEach { t ->
                        val on = t in ticked
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                                .clickable(role = Role.Checkbox) {
                                    if (on) ticked.remove(t) else ticked.add(t)
                                    Routines.setTicked(ctx, r.note, sq.day, ticked.toList())
                                    percent = if (names.isEmpty()) 0 else ticked.size.coerceAtMost(names.size) * 100 / names.size
                                    onChanged()
                                }
                                .semantics { contentDescription = (if (on) Lang.str(R.string.done_prefix) else Lang.str(R.string.not_done_prefix)) + t }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                Modifier.size(16.dp).clip(RoundedCornerShape(4.dp))
                                    .then(if (on) Modifier.background(r.color) else Modifier.border(1.dp, r.color, RoundedCornerShape(4.dp))),
                            )
                            Text(t, style = Ty.row, color = if (on) C.body else C.muted)
                        }
                    }
                }
                ticked.isEmpty() && recorded == null -> Text(Lang.str(R.string.which_items_were_ticked_is_only_kept_from), style = Ty.rowSub, color = C.muted)
                ticked.isEmpty() -> Text(Lang.str(R.string.nothing_was_ticked), style = Ty.rowSub, color = C.muted)
                else -> ticked.forEach { t ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.size(14.dp).clip(RoundedCornerShape(3.dp)).background(r.color))
                        Text(t, style = Ty.row, color = C.body)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            Spacer(Modifier.weight(1f))
            TextButtonU(Lang.str(R.string.close), onDismiss)
        }
    }
}

// ─── Routines tab ────────────────────────────────────────────────────────────

@Composable
fun RoutinesScreen(routines: List<RoutineInfo>, onOpen: (Note) -> Unit, onTick: (Note, Int) -> Unit) {
    var dayFor by remember { mutableStateOf<Pair<RoutineInfo, Routines.DaySquare>?>(null) }
    var monthFor by remember { mutableStateOf<RoutineInfo?>(null) }
    // Bumped when a past day is edited, so the squares, streaks and month view are worked out again.
    var version by remember { mutableIntStateOf(0) }
    val screenCtx = LocalContext.current
    Column(Modifier.fillMaxSize().background(C.bg).statusBarsPadding()) {
        Text(Lang.str(R.string.routines), style = Ty.screenTitle, color = C.fg, modifier = Modifier.padding(start = 24.dp, top = 30.dp, bottom = 6.dp))
        Text(
            Lang.str(R.string.routines_intro),
            style = Ty.rowSub, color = C.muted, modifier = Modifier.padding(horizontal = 24.dp),
        )
        if (routines.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(40.dp), contentAlignment = Alignment.Center) {
                Text(
                    Lang.str(R.string.routines_none_yet),
                    style = Ty.rowSub, color = C.muted, textAlign = TextAlign.Center,
                )
            }
            return
        }
        LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 18.dp, bottom = 40.dp)) {
            items(routines, key = { it.note.id }) { r ->
                // Swipe the week back to earlier weeks (0 = this week).
                var weeksBack by remember(r.note.id) { mutableIntStateOf(0) }
                val ctx = LocalContext.current
                val hist = remember(r.note, version) { Routines.history(ctx, r.note.id) }
                val monday = Routines.mondayOf(Routines.today()) - 7L * weeksBack
                val week = remember(r.note, weeksBack, version) { Routines.days(r.note.resetMode, hist, monday, 7) }
                val streak = remember(r.note, version) { Routines.streak(r.note.resetMode, hist) }
                val best = remember(r.note, version) { Routines.best(ctx, r.note) }
                Column(Modifier.fillMaxWidth().clickable { onOpen(r.note) }.padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Dot(r.color, 8.dp)
                        Text(r.title, style = Ty.rowTitle, color = C.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(streakText(r.note.resetMode, streak, best), style = Ty.mono, color = r.color)
                        IconBtn(UI.Calendar, Lang.str(R.string.month_view), { monthFor = r }, tint = C.muted, iconSize = 16.dp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        when {
                            r.note.isLocked -> Text(Lang.str(R.string.locked), style = Ty.rowSub, color = C.muted)
                            r.nextText != null -> {
                                TickBox(r.color, Lang.str(R.string.tick_item, r.nextText)) { onTick(r.note, r.nextIndex) }
                                Text(r.nextText, style = Ty.row, color = C.body, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            }
                            else -> Text(if (r.dueToday) Lang.str(R.string.all_done) else Lang.str(R.string.not_due_today), style = Ty.rowSub, color = if (r.dueToday) r.color else C.muted)
                        }
                        Spacer(Modifier.weight(0.01f))
                        Text("${r.done}/${r.total}", style = Ty.mono, color = C.muted)
                    }
                    SwipeWeeks(
                        weeksBack,
                        onChange = { weeksBack = it.coerceAtLeast(0) },
                        label = if (weeksBack == 0) Lang.str(R.string.this_week) else Lang.str(R.string.week_of_prefix) + SimpleDateFormat("d MMM", Lang.locale).format(Date(Routines.startOf(monday))),
                    ) { WeekStrip(week, r.color, Modifier.fillMaxWidth(), onDay = { sq -> dayFor = r to sq }) }
                    Text(Routines.describe(r.note.resetMode), style = Ty.mono, color = C.faint)
                }
                HDivider()
            }
        }
    }
    dayFor?.let { (r, sq) ->
        DayDetailsDialog(r, sq, onChanged = { version++; Widgets.refreshAll(screenCtx) }) { dayFor = null }
    }
    monthFor?.let { r -> RoutineMonthSheet(r, version, onDay = { sq -> dayFor = r to sq }) { monthFor = null } }
}

/**
 * Wraps a strip you can swipe sideways: right for further back, left to come forward again. [page]
 * counts back from the current one. Screen readers get "Earlier" / "Later" actions.
 */
@Composable
private fun SwipeWeeks(page: Int, onChange: (Int) -> Unit, label: String, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val limit = with(density) { 56.dp.toPx() }
    var dx by remember { mutableFloatStateOf(0f) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = Ty.mono, color = C.muted, modifier = Modifier.weight(1f))
            if (page > 0) Text(Lang.str(R.string.back_to_now), style = Ty.mono, color = C.accent, modifier = Modifier.clickable { onChange(0) })
        }
        Box(
            Modifier
                .graphicsLayer { translationX = dx / 3 }
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { d -> dx += d },
                    onDragStopped = {
                        if (dx > limit) onChange(page + 1) else if (dx < -limit) onChange(page - 1)
                        dx = 0f
                    },
                )
                .semantics {
                    customActions = listOf(
                        CustomAccessibilityAction(Lang.str(R.string.earlier)) { onChange(page + 1); true },
                        CustomAccessibilityAction(Lang.str(R.string.later)) { onChange(page - 1); true },
                    )
                },
        ) { content() }
    }
}

/**
 * A month of the routine: every day a square filled to that day's %, Monday first. Swipe (or use
 * the arrows) for earlier months; tap a day for its details. Shows the best streak and the month's average.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RoutineMonthSheet(r: RoutineInfo, version: Int, onDay: (Routines.DaySquare) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var monthsBack by remember { mutableIntStateOf(0) }
    val hist = remember(r.note, version) { Routines.history(ctx, r.note.id) }
    val best = remember(r.note, version) { Routines.best(ctx, r.note) }
    val cal = remember(monthsBack) {
        Calendar.getInstance().apply { set(Calendar.DAY_OF_MONTH, 1); add(Calendar.MONTH, -monthsBack) }
    }
    val first = Routines.dayOf(cal.apply { set(Calendar.HOUR_OF_DAY, 12) }.timeInMillis)
    val length = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
    val days = Routines.days(r.note.resetMode, hist, first, length)
    val avg = Routines.average(r.note.resetMode, hist, first until first + length)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = C.menuBg, contentColor = C.fg,
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 24.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(r.color, 8.dp)
                Spacer(Modifier.width(10.dp))
                Text(r.title, style = Ty.rowTitle, color = C.fg, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBtn(UI.Back, Lang.str(R.string.earlier_month), { monthsBack++ }, tint = C.fg, iconSize = 16.dp)
                Text(
                    SimpleDateFormat("MMMM yyyy", Lang.locale).format(cal.time),
                    style = Ty.rowTitle, color = C.fg, textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                )
                IconBtn(UI.Chevron, Lang.str(R.string.later_month), { monthsBack = (monthsBack - 1).coerceAtLeast(0) }, tint = C.fg, enabled = monthsBack > 0, iconSize = 16.dp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column { Text(Lang.str(R.string.best_streak_caps), style = Ty.settingsHeader, color = C.muted); Text("$best", style = Ty.monoValue, color = r.color) }
                Column { Text(Lang.str(R.string.month_average_caps), style = Ty.settingsHeader, color = C.muted); Text(avg?.let { "$it%" } ?: "–", style = Ty.monoValue, color = r.color) }
            }
            SwipeWeeks(monthsBack, onChange = { monthsBack = it.coerceAtLeast(0) }, label = Lang.str(R.string.swipe_for_other_months)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth()) {
                        Routines.DAY_NAMES.forEach { n ->
                            Text(n.take(1), style = Ty.mono, color = C.faint, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                        }
                    }
                    // Blank cells before the 1st, so every column is one weekday.
                    val lead = Routines.weekday(first) - 1
                    val cells: List<Routines.DaySquare?> = List(lead) { null } + days
                    cells.chunked(7).forEach { row ->
                        Row(Modifier.fillMaxWidth()) {
                            for (i in 0 until 7) {
                                val sq = row.getOrNull(i)
                                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                    if (sq != null) Column(
                                        Modifier.clip(RoundedCornerShape(6.dp)).clickable { onDay(sq) }
                                            .semantics { contentDescription = daySummary(sq) }.padding(4.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        DaySquareBox(sq, r.color, 24.dp)
                                        Text(dateOf(sq.day), style = Ty.mono.copy(fontSize = 10.sp), color = if (sq.isToday) C.fg else C.muted)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ─── Picking a schedule ──────────────────────────────────────────────────────

/** Details › Repeat: off, every day, every week, on chosen weekdays, every N days, or every month (the last two from a start date). */
@Composable
fun RoutineDialog(mode: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var kind by remember { mutableStateOf(when {
        mode.startsWith("DAYS:") -> "DAYS"; mode.startsWith("EVERY:") -> "EVERY"; mode.startsWith("MONTHLY:") -> "MONTHLY"; else -> mode
    }) }
    // The date an "every few days" or monthly routine starts counting from.
    var start by remember { mutableLongStateOf(Routines.startDay(mode) ?: Routines.today()) }
    var startPicker by remember { mutableStateOf(false) }
    var days by remember { mutableStateOf(Routines.weekdays(mode).ifEmpty { setOf(1, 2, 3, 4, 5) }) }
    var every by remember { mutableIntStateOf(Routines.every(mode)?.first ?: 2) }
    UDialog(onDismiss, Lang.str(R.string.repeat)) {
        Text(
            Lang.str(R.string.routine_explained),
            style = Ty.rowSub, color = C.muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
        listOf(RESET_NONE to Lang.str(R.string.off), RESET_DAILY to Lang.str(R.string.every_day), RESET_WEEKLY to Lang.str(R.string.every_week_unticks_on_monday), "DAYS" to Lang.str(R.string.on_chosen_days), "EVERY" to Lang.str(R.string.every_few_days), "MONTHLY" to Lang.str(R.string.every_month))
            .forEach { (k, name) -> DialogRow(name, { kind = k }, if (kind == k) UI.Tick else null, iconTint = C.accent) }
        if (kind == "DAYS") Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            for (d in 1..7) {
                val on = d in days
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(if (on) C.accent else Color.Transparent)
                        .border(1.dp, if (on) C.accent else C.menuBorder, CircleShape)
                        .clickable(role = Role.Checkbox) { days = if (on) days - d else days + d }
                        .semantics { contentDescription = Routines.DAY_NAMES[d - 1] + Lang.str(if (on) R.string.state_on_suffix else R.string.state_off_suffix) },
                    contentAlignment = Alignment.Center,
                ) { Text(Routines.dayShort2(d), style = Ty.mono, color = if (on) C.bg else C.muted) }
            }
        }
        if (kind == "EVERY") Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(Lang.str(R.string.every), style = Ty.row, color = C.fg)
            IconBtn(UI.Minus, Lang.str(R.string.fewer_days), { every = (every - 1).coerceAtLeast(2) }, iconSize = 16.dp)
            Text("$every", style = Ty.monoValue, color = C.fg)
            IconBtn(UI.PlusBold, Lang.str(R.string.more_days), { every = (every + 1).coerceAtMost(30) }, iconSize = 16.dp)
            Text(Lang.str(R.string.days), style = Ty.row, color = C.fg)
        }
        if (kind == "EVERY" || kind == "MONTHLY") {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { startPicker = true }.padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(Lang.str(R.string.starts), style = Ty.row, color = C.fg, modifier = Modifier.weight(1f))
                Text(Fmt.date(Routines.startOf(start)), style = Ty.monoValue, color = C.accent)
            }
            if (kind == "MONTHLY") Text(
                Lang.str(R.string.monthly_comes_back, Routines.dayOfMonth(start)),
                style = Ty.rowSub, color = C.muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
            )
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            Spacer(Modifier.weight(1f))
            TextButtonU(Lang.str(R.string.cancel), onDismiss, color = C.muted)
            TextButtonU(Lang.str(R.string.save), {
                val picked = when (kind) {
                    "DAYS" -> if (days.isEmpty()) RESET_NONE else Routines.weekdaysMode(days)
                    "EVERY" -> Routines.everyMode(every, start)
                    "MONTHLY" -> Routines.monthlyMode(start)
                    else -> kind
                }
                onPick(picked); onDismiss()
            })
        }
    }
    if (startPicker) DateTimePicker(
        initial = Routines.startOf(start), withTime = false,
        onPicked = { start = Routines.dayOf(it); startPicker = false }, onDismiss = { startPicker = false },
    )
}
