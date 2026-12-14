package com.example.unutma.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.unutma.R
import com.example.unutma.data.AudioBlock
import com.example.unutma.data.CheckBlock
import com.example.unutma.data.ImageBlock
import com.example.unutma.data.Routines
import com.example.unutma.media.Images
import com.example.unutma.media.VoicePlayer
import com.example.unutma.ui.theme.C
import com.example.unutma.ui.theme.Geist
import com.example.unutma.ui.theme.Ty
import com.example.unutma.util.Fmt
import com.example.unutma.util.Lang
import kotlinx.coroutines.delay

// The rows of the note editor (text, checkbox, picture, voice note) and the line of dates under the title.

/** Dates, times and status under the title. Tap a date or time to change it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MetaLine(
    s: EditorState,
    tint: Color,
    onReminder: () -> Unit,
    onNag: () -> Unit,
    onCountdown: () -> Unit,
    onExpiry: () -> Unit,
) {
    val n = s.note
    val parts = ArrayList<@Composable () -> Unit>()
    @Composable
    fun Seg(text: AnnotatedString, description: String?, onClick: (() -> Unit)?) {
        Text(
            text, style = Ty.mono, color = C.muted,
            modifier = if (onClick == null) Modifier else Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { if (description != null) contentDescription = description }
                .padding(vertical = 4.dp),
        )
    }
    n.reminderAt?.let { at ->
        parts += { Seg(buildAnnotatedString { withStyle(SpanStyle(color = tint)) { append(Fmt.dateTime(at)) } }, Lang.str(R.string.desc_reminder, Fmt.dateTime(at)), onReminder) }
        if (n.nagMinutes > 0) parts += { Seg(buildAnnotatedString { append(Lang.str(R.string.every_n_min, n.nagMinutes)) }, Lang.str(R.string.desc_nag, n.nagMinutes), onNag) }
    }
    n.countdownAt?.let { at ->
        parts += {
            Seg(buildAnnotatedString {
                append(Fmt.dateTime(at)); append(" · ")
                withStyle(SpanStyle(color = if (Fmt.isSoon(at)) tint else C.muted)) { append(Fmt.countdown(at, long = true)) }
            }, Lang.str(R.string.desc_countdown, Fmt.dateTime(at)), onCountdown)
        }
    }
    n.expiresAt?.let { at ->
        parts += { Seg(buildAnnotatedString { withStyle(SpanStyle(color = if (Fmt.isSoon(at, 3)) tint else C.muted)) { append(Lang.str(R.string.expires_prefix_2) + Fmt.dayMonth(at)) } }, Lang.str(R.string.desc_expires, Fmt.dayMonth(at)), onExpiry) }
    }
    // When the note was last changed (saved notes only; reminders and other system changes don't count).
    if (n.id != 0 && n.updatedAt > 0) parts += {
        Seg(buildAnnotatedString { append(Lang.str(R.string.edited_prefix) + Fmt.dateTime(n.updatedAt)) }, Lang.str(R.string.desc_last_edited, Fmt.dateTime(n.updatedAt)), null)
    }
    val plain = buildList {
        if (Routines.isRoutine(n)) add(Lang.str(R.string.repeats_prefix) + Routines.describe(n.resetMode).lowercase())
        if (n.isLocked) add(Lang.str(R.string.status_locked))
        add(if (s.saveStatus == "saved") Lang.str(if (n.id == 0) R.string.status_new else R.string.status_saved) else "…")
    }
    plain.forEach { t -> parts += { Seg(buildAnnotatedString { append(t) }, null, null) } }

    FlowRow(verticalArrangement = Arrangement.Center, itemVerticalAlignment = Alignment.CenterVertically) {
        parts.forEachIndexed { i, part ->
            if (i > 0) Text(" · ", style = Ty.mono, color = C.muted)
            part()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private class CursorKeeper {
    val requester = BringIntoViewRequester()
    var layout: TextLayoutResult? = null
    var focused by mutableStateOf(false)
}

/**
 * Keeps the cursor of the row being typed in on screen with some room below it, also once the
 * keyboard has finished opening (tapping low on the page used to leave the cursor behind the keyboard).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun rememberCursorKeeper(item: EItem, transformation: NoteTransformation): CursorKeeper {
    val keeper = remember { CursorKeeper() }
    val density = LocalDensity.current
    val ime = WindowInsets.ime.getBottom(density)
    LaunchedEffect(keeper.focused, item.tfv.selection, item.tfv.text, ime) {
        if (!keeper.focused) return@LaunchedEffect
        delay(80) // let the keyboard animation settle (each frame restarts this)
        val l = keeper.layout ?: return@LaunchedEffect
        val text = item.tfv.text
        val shown = transformation.filter(AnnotatedString(text)).offsetMapping
            .originalToTransformed(item.tfv.selection.end.coerceIn(0, text.length))
            .coerceIn(0, l.layoutInput.text.length)
        val r = l.getCursorRect(shown)
        val above = with(density) { 96.dp.toPx() }
        val below = with(density) { 160.dp.toPx() }
        keeper.requester.bringIntoView(Rect(r.left, r.top - above, r.right, r.bottom + below))
    }
    return keeper
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TextRow(
    s: EditorState,
    item: EItem,
    frs: HashMap<Long, FocusRequester>,
    transformation: NoteTransformation,
    placeholder: String?,
    onLayout: (TextLayoutResult) -> Unit = {},
) {
    val fr = frs.getOrPut(item.id) { FocusRequester() }
    val keeper = rememberCursorKeeper(item, transformation)
    Box(Modifier.fillMaxWidth()) {
        if (placeholder != null && item.tfv.text.isEmpty()) Text(placeholder, style = Ty.body, color = C.faint)
        BasicTextField(
            value = item.tfv,
            onValueChange = { s.edit(item.id, it) },
            textStyle = Ty.body.copy(color = C.body),
            cursorBrush = SolidColor(C.accent),
            visualTransformation = transformation,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            onTextLayout = { keeper.layout = it; onLayout(it) },
            modifier = Modifier
                .fillMaxWidth()
                .bringIntoViewRequester(keeper.requester)
                .focusRequester(fr)
                .onFocusChanged { keeper.focused = it.isFocused; if (it.isFocused) s.focusedId = item.id }
                .onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && ev.key == Key.Backspace && item.tfv.selection.collapsed && item.tfv.selection.start == 0) {
                        s.backspaceAtStart(item.id); true
                    } else false
                },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CheckRow(
    s: EditorState,
    item: EItem,
    b: CheckBlock,
    tint: Color,
    frs: HashMap<Long, FocusRequester>,
    transformation: NoteTransformation,
    dragModifier: Modifier,
) {
    val fr = frs.getOrPut(item.id) { FocusRequester() }
    var menu by remember { mutableStateOf(false) }
    // Middle of the first line's letters, measured from the text, so the checkbox lines up
    // with the words at any text size (the letters sit above the middle of their line box).
    val density = LocalDensity.current
    var lineMid by remember { mutableStateOf(13.dp) }
    val keeper = rememberCursorKeeper(item, transformation)
    Row(
        Modifier.fillMaxWidth().offset(x = (-18).dp).padding(start = (b.indent * 24).dp),
        verticalAlignment = Alignment.Top,
    ) {
        // Drag handle
        Box(
            Modifier.offset(y = lineMid - 13.dp).size(width = 18.dp, height = 26.dp).then(dragModifier).semantics { contentDescription = Lang.str(R.string.drag_to_reorder) },
            contentAlignment = Alignment.CenterStart,
        ) { Icon(UI.Drag, null, tint = C.faint, modifier = Modifier.size(width = 10.dp, height = 16.dp)) }
        // Checkbox (long-press for sub-item, quantity…)
        Box {
            Box(
                Modifier
                    .size(26.dp)
                    .combinedClickable(role = Role.Checkbox, onClick = { s.toggle(b.id) }, onLongClick = { menu = true })
                    .semantics { contentDescription = if (b.checked) Lang.str(R.string.done) else Lang.str(R.string.not_done) },
                contentAlignment = Alignment.TopStart,
            ) {
                Box(
                    Modifier
                        .offset(y = lineMid - 7.dp)
                        .size(14.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .then(if (b.checked) Modifier.background(tint) else Modifier.border(1.dp, C.muted, RoundedCornerShape(3.dp)))
                )
            }
            UMenu(menu, { menu = false }) {
                if (b.indent == 0) UMenuItem(Lang.str(R.string.make_sub_item), { menu = false; s.setIndent(b.id, 1) }, UI.Indent)
                else UMenuItem(Lang.str(R.string.make_main_item), { menu = false; s.setIndent(b.id, 0) }, UI.Outdent)
                if (b.qty == null) UMenuItem(Lang.str(R.string.add_quantity), { menu = false; s.setQty(b.id, 1) }, UI.PlusBold)
                else UMenuItem(Lang.str(R.string.remove_quantity), { menu = false; s.setQty(b.id, null) }, UI.Minus)
                UMenuItem(Lang.str(R.string.turn_into_text), { menu = false; s.toText(b.id) }, UI.Text)
                UMenuItem(Lang.str(R.string.delete_item), { menu = false; s.remove(b.id) }, UI.Trash, iconTint = C.danger, color = C.danger)
            }
        }
        BasicTextField(
            value = item.tfv,
            onValueChange = { if (it.text.contains('\n')) s.enterInCheck(item.id, it) else s.edit(item.id, it) },
            textStyle = Ty.body.copy(
                color = if (b.checked) C.done else C.body,
                textDecoration = if (b.checked) TextDecoration.LineThrough else null,
            ),
            cursorBrush = SolidColor(C.accent),
            visualTransformation = transformation,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            onTextLayout = { layout ->
                keeper.layout = layout
                if (layout.lineCount > 0) {
                    val fontPx = with(layout.layoutInput.density) { layout.layoutInput.style.fontSize.toPx() }
                    // Baseline minus about half a capital letter's height.
                    val midPx = layout.getLineBaseline(0) - fontPx * 0.36f
                    lineMid = with(density) { midPx.toDp() }
                }
            },
            modifier = Modifier
                .weight(1f)
                .bringIntoViewRequester(keeper.requester)
                .focusRequester(fr)
                .onFocusChanged { keeper.focused = it.isFocused; if (it.isFocused) s.focusedId = item.id }
                .onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && ev.key == Key.Backspace && item.tfv.selection.collapsed && item.tfv.selection.start == 0) {
                        s.backspaceAtStart(item.id); true
                    } else false
                },
        )
        val q = b.qty
        if (q != null) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.offset(x = 18.dp)) {
                StepButton(UI.Minus, Lang.str(R.string.less)) { s.setQty(b.id, (q - 1).coerceAtLeast(0)) }
                Text(q.toString(), style = Ty.monoValue, color = if (b.checked) C.done else C.fg, modifier = Modifier.widthIn(min = 22.dp),
                    textAlign = TextAlign.Center)
                StepButton(UI.PlusBold, Lang.str(R.string.more)) { s.setQty(b.id, q + 1) }
            }
        }
    }
}

@Composable
internal fun StepButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    Box(
        Modifier.size(30.dp).clip(CircleShape).border(1.dp, C.menuBorder, CircleShape).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = C.muted, modifier = Modifier.size(14.dp)) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ImageRow(b: ImageBlock, dragModifier: Modifier, onResize: (Float) -> Unit, onAlign: (String) -> Unit, onRemove: () -> Unit, onExtract: () -> Unit) {
    var bmp by remember(b.path) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(b.path) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    LaunchedEffect(b.path) {
        val loaded = Images.load(b.path, 1440)
        if (loaded == null) failed = true else bmp = loaded.asImageBitmap()
    }
    // Resizing: drag the round handle at the bottom-right corner; the size is saved when you let go.
    var width by remember(b.id, b.width) { mutableFloatStateOf(b.width) }
    var full by remember { mutableIntStateOf(1) }
    // A narrower picture sits on the left, in the middle or on the right of its own line.
    val leftPx = when (b.align) { ImageBlock.CENTER -> full * (1 - width) / 2; ImageBlock.RIGHT -> full * (1 - width); else -> 0f }
    Box(Modifier.fillMaxWidth().onSizeChanged { full = it.width.coerceAtLeast(1) }) {
        Box(
            Modifier
                .align(when (b.align) { ImageBlock.CENTER -> Alignment.TopCenter; ImageBlock.RIGHT -> Alignment.TopEnd; else -> Alignment.TopStart })
                .fillMaxWidth(width)
                .border(1.dp, C.menuBorder)
                .then(dragModifier) // hold and drag to move the picture
                .clickable { menu = true }
                .semantics { contentDescription = Lang.str(R.string.picture_tap_for_options_hold_and_drag_to) },
        ) {
            val img = bmp
            if (img != null) Image(img, null, Modifier.fillMaxWidth().aspectRatio(img.width.toFloat() / img.height.coerceAtLeast(1)), contentScale = ContentScale.Fit)
            else Box(Modifier.fillMaxWidth().height(150.dp), contentAlignment = Alignment.Center) {
                Text(if (failed) Lang.str(R.string.picture_missing) else Lang.str(R.string.loading_picture), style = Ty.mono, color = C.muted)
            }
        }
        // The resize handle sits on the picture's bottom-right corner.
        Box(
            Modifier
                .offset(x = with(LocalDensity.current) { (leftPx + full * width).toDp() } - 22.dp, y = 0.dp)
                .align(Alignment.BottomStart)
                .size(32.dp)
                .pointerInput(b.id) {
                    detectDragGestures(
                        onDragEnd = { onResize(width) },
                        onDragCancel = { onResize(width) },
                    ) { change, amount ->
                        change.consume()
                        width = (width + amount.x / full).coerceIn(0.3f, 1f)
                    }
                }
                .semantics { contentDescription = Lang.str(R.string.resize_picture, (width * 100).toInt()) },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(14.dp).clip(CircleShape).background(C.bg).border(1.5.dp, C.fg, CircleShape))
        }
        UMenu(menu, { menu = false }) {
            UMenuItem(Lang.str(R.string.extract_text), { menu = false; onExtract() }, UI.TextScan)
            // The same sizes from a menu, for anyone who'd rather not drag.
            UMenuItem(Lang.str(R.string.full_width), { menu = false; width = 1f; onResize(1f) }, UI.Image)
            UMenuItem(Lang.str(R.string.half_width), { menu = false; width = 0.5f; onResize(0.5f) }, UI.Image)
            if (width < 1f) {
                UMenuDivider()
                listOf(ImageBlock.LEFT to Lang.str(R.string.left), ImageBlock.CENTER to Lang.str(R.string.centre), ImageBlock.RIGHT to Lang.str(R.string.right)).forEach { (a, name) ->
                    UMenuItem(name, { menu = false; onAlign(a) }, null, trailing = if (b.align == a) "✓" else null)
                }
            }
            UMenuItem(Lang.str(R.string.remove_picture), { menu = false; onRemove() }, UI.Trash, iconTint = C.danger, color = C.danger)
        }
    }
}

@Composable
internal fun AudioRow(b: AudioBlock, tint: Color, onRemove: () -> Unit) {
    var playing by remember(b.path) { mutableStateOf(VoicePlayer.playingPath == b.path) }
    var pos by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    LaunchedEffect(playing) {
        while (playing) { pos = VoicePlayer.position(); delay(200); if (VoicePlayer.playingPath != b.path) playing = false }
        pos = 0
    }
    val total = b.durationMs.coerceAtLeast(1)
    Row(
        Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(12.dp)).border(1.dp, C.menuBorder, RoundedCornerShape(12.dp)).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBtn(if (playing) UI.Pause else UI.Play, if (playing) Lang.str(R.string.pause) else Lang.str(R.string.play_voice_note), {
            if (playing) { VoicePlayer.stop(); playing = false }
            else { VoicePlayer.play(b.path) { playing = false }; playing = true }
        }, tint = tint, iconSize = 18.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row {
                Text(Lang.str(R.string.voice_note), style = Ty.rowSub, color = C.fg, modifier = Modifier.weight(1f))
                val secs = ((if (playing) pos.toLong() else b.durationMs) / 1000).toInt()
                Text("%d:%02d".format(secs / 60, secs % 60), style = Ty.mono, color = C.muted)
            }
            Box(Modifier.fillMaxWidth().height(2.dp).background(C.track)) {
                Box(Modifier.fillMaxWidth((pos.toFloat() / total).coerceIn(0f, 1f)).height(2.dp).background(tint))
            }
        }
        Box {
            IconBtn(UI.More, Lang.str(R.string.voice_note_options), { menu = true }, iconSize = 16.dp)
            UMenu(menu, { menu = false }) {
                UMenuItem(Lang.str(R.string.remove_voice_note), { menu = false; VoicePlayer.stop(); onRemove() }, UI.Trash, iconTint = C.danger, color = C.danger)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ToolText(
    text: String,
    description: String,
    style: TextStyle,
    active: Boolean = false,
    activeColor: Color = C.accent,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    Box(
        Modifier.size(width = 42.dp, height = 44.dp).clip(CircleShape)
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Text(text, style = style.copy(fontFamily = Geist), color = if (active) activeColor else C.muted) }
}

@Composable
internal fun SuggestionChip(
    icon: ImageVector,
    text: AnnotatedString,
    tint: Color,
    onClick: () -> Unit,
    onDismiss: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(18.dp))
            .border(1.dp, tint.copy(alpha = 0.7f), RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = if (onDismiss != null) 2.dp else 14.dp)
            .heightIn(min = 36.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(14.dp))
        Text(text, style = Ty.rowSub, color = C.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (onDismiss != null) IconBtn(UI.Close, Lang.str(R.string.dismiss), onDismiss, iconSize = 14.dp, modifier = Modifier.size(36.dp))
    }
}
