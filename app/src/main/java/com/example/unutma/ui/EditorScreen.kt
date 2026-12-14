package com.example.unutma.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.example.unutma.Label
import com.example.unutma.NOTE_TYPE_LIST
import com.example.unutma.Note
import com.example.unutma.R
import com.example.unutma.data.AudioBlock
import com.example.unutma.data.CheckBlock
import com.example.unutma.data.ImageBlock
import com.example.unutma.data.Repo
import com.example.unutma.data.TextBlock
import com.example.unutma.data.Vault
import com.example.unutma.data.parseBlocks
import com.example.unutma.media.Images
import com.example.unutma.media.Ocr
import com.example.unutma.media.VoicePlayer
import com.example.unutma.media.VoiceRecorder
import com.example.unutma.ui.theme.C
import com.example.unutma.ui.theme.GeistMono
import com.example.unutma.ui.theme.Ty
import com.example.unutma.ui.theme.swatch
import com.example.unutma.util.DateDetector
import com.example.unutma.util.DetectedDate
import com.example.unutma.util.Fmt
import com.example.unutma.util.Lang
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** What to open: an existing note (id > 0) or a new one. */
data class EditorTarget(
    val noteId: Int,
    val type: String = "TEXT",
    val labelId: Int? = null,
    val title: String? = null,
    val photo: Boolean = false,   // new note that opens the camera straight away (notes widget)
)

@Composable
fun EditorScreen(
    target: EditorTarget,
    labels: List<Label>,
    allNotes: List<Note>,
    onBack: () -> Unit,
    onOpenLink: (String) -> Unit,
    onManageLabels: () -> Unit,
    unlock: (onSuccess: () -> Unit) -> Unit,
) {
    val ctx = LocalContext.current
    var state by remember(target) { mutableStateOf<EditorState?>(null) }

    LaunchedEffect(target) {
        // A routine whose period has rolled over is reset before it's shown.
        val existing = if (target.noteId > 0) withContext(Dispatchers.IO) {
            Repo.edit(ctx, target.noteId, touch = false) { Repo.resetIfDue(it) }
        } else null
        if (target.noteId > 0 && existing == null) { onBack(); return@LaunchedEffect }
        var base = existing ?: Note(type = target.type, labelId = target.labelId, title = target.title.orEmpty())
        // A locked note is encrypted: open it with the key the fingerprint check just made available.
        var key: ByteArray? = null
        if (existing != null && Vault.isSealed(base.description)) {
            when (val opened = withContext(Dispatchers.IO) { Vault.openResult(base.description) }) {
                is Vault.Opened.Ok -> { base = base.copy(description = opened.plain); key = opened.key }
                Vault.Opened.NeedsUnlock -> {
                    Toast.makeText(ctx, Lang.str(R.string.couldnt_open_this_locked_note_unlock_it_and), Toast.LENGTH_LONG).show()
                    onBack(); return@LaunchedEffect
                }
                Vault.Opened.KeyGone -> {
                    Toast.makeText(ctx, Lang.str(R.string.locked_key_gone), Toast.LENGTH_LONG).show()
                    onBack(); return@LaunchedEffect
                }
            }
        }
        val blocks = if (existing == null) {
            if (target.type == NOTE_TYPE_LIST) listOf(CheckBlock()) else listOf(TextBlock())
        } else parseBlocks(base)
        state = EditorState(base, blocks).also { s ->
            s.vaultKey = key
            if (existing == null) {
                // New note: start typing straight away (in the title if it came from a link, else the body).
                s.focus(s.items.first().id, 0)
            }
        }
    }

    val s = state
    Box(Modifier.fillMaxSize().background(C.bg)) {
        if (s != null) Editor(s, labels, allNotes, onBack, onOpenLink, onManageLabels, unlock, startCamera = target.photo)
    }
}

/**
 * The note editor itself. Saving is in [EditorSaver], dragging in [EditorDrag], the bars in
 * EditorBars.kt, the rows in EditorRows.kt and the sheets and dialogs in EditorDialogs.kt.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Editor(
    s: EditorState,
    labels: List<Label>,
    allNotes: List<Note>,
    onBack: () -> Unit,
    onOpenLink: (String) -> Unit,
    onManageLabels: () -> Unit,
    unlock: (onSuccess: () -> Unit) -> Unit,
    startCamera: Boolean = false,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val label = labels.firstOrNull { it.id == s.note.labelId }
    val tint = if (label != null) swatch(label.color).on(C.isDark) else C.accent

    val saver = rememberEditorSaver(s, allNotes)
    BackHandler { onBack() }
    fun toast(text: String, long: Boolean = false) =
        Toast.makeText(ctx, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()

    // ─── Permissions, pictures, camera and voice notes ───
    var afterNotifPermission by remember { mutableStateOf<(() -> Unit)?>(null) }
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) toast(Lang.str(R.string.notifications_are_off_for_unutma_so), long = true)
        afterNotifPermission?.invoke(); afterNotifPermission = null
    }
    fun withNotifications(block: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) { afterNotifPermission = block; notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS) } else block()
    }

    fun addPicture(uri: Uri, failed: String) = scope.launch {
        val path = Images.import(ctx, uri)
        if (path != null) s.insertMedia(ImageBlock(path = path)) else toast(failed)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) addPicture(uri, Lang.str(R.string.couldnt_add_that_picture))
    }
    // Camera (the Notes widget's photo button): the picture is taken into the cache, then copied into the note.
    val shotUri = remember {
        val shot = File(File(ctx.cacheDir, "camera").apply { mkdirs() }, "shot.jpg")
        FileProvider.getUriForFile(ctx, ctx.packageName + ".files", shot)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) addPicture(shotUri, Lang.str(R.string.couldnt_add_that_photo))
    }
    LaunchedEffect(Unit) {
        if (startCamera) try { camera.launch(shotUri) } catch (_: ActivityNotFoundException) { toast(Lang.str(R.string.no_camera_app_found)) }
    }

    val recording = remember {
        EditorRecording(VoiceRecorder(ctx), onClip = { path, ms -> s.insertMedia(AudioBlock(path = path, durationMs = ms)) }, onFailed = { toast(Lang.str(R.string.couldnt_start_recording)) })
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) recording.start() else toast(Lang.str(R.string.unutma_needs_the_microphone_to_record_voice), long = true)
    }
    DisposableEffect(Unit) { onDispose { recording.release(); VoicePlayer.stop() } }

    val dialogs = remember { EditorDialogState() }
    fun updateNote(change: (Note) -> Note) { s.note = change(s.note); s.metaChanged() }

    // ─── Date detection: "Dentist on Monday 09:30" offers a reminder ───
    var suggestion by remember { mutableStateOf<DetectedDate?>(null) }
    var dismissed by remember { mutableStateOf(setOf<Long>()) }
    LaunchedEffect(s.version) {
        delay(700)
        val text = s.title.text + "\n" + s.items.joinToString("\n") { it.tfv.text }
        suggestion = withContext(Dispatchers.Default) { DateDetector.detect(text) }
    }

    val focusRequesters = remember { HashMap<Long, FocusRequester>() }
    val titleFocus = remember { FocusRequester() }
    LaunchedEffect(s.pendingFocus) {
        val id = s.pendingFocus ?: return@LaunchedEffect
        s.placeCursor(id, s.focusCursor)
        // The new row may not be laid out yet: try for a moment.
        repeat(5) {
            try { focusRequesters[id]?.requestFocus(); s.pendingFocus = null; return@LaunchedEffect } catch (_: IllegalStateException) {}
            delay(40)
        }
        s.pendingFocus = null
    }

    val faint = C.faint
    val transformation = remember(faint, tint) { NoteTransformation(faint, tint, tint, math = true) }
    val checkTransformation = remember(faint, tint) { NoteTransformation(faint, tint, tint, math = false) }
    val drag = rememberEditorDrag(s, transformation)

    Column(Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))) {
        EditorTopBar(
            s, onBack,
            onShare = { dialogs.share = true },
            onArchive = { scope.launch { saver.persist(); if (s.note.id != 0) Repo.archive(ctx, listOf(s.note.id), deleted = false); onBack() } },
            onDelete = { dialogs.deleteConfirm = true },
        )

        // ─── Content ───
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)
                .onSizeChanged { drag.contentWidth = it.width.coerceAtLeast(1) }
                // Where a dragged picture will land.
                .drawWithContent {
                    drawContent()
                    val d = drag.drop
                    if (drag.imageId != null && d != null) drawLine(tint, Offset(0f, d.lineY), Offset(size.width, d.lineY), strokeWidth = 2.dp.toPx())
                },
        ) {
            Spacer(Modifier.height(4.dp))
            if (label != null) Pill(label.name, tint, { dialogs.label = true })
            else Pill(Lang.str(R.string.add_label), C.muted, { dialogs.label = true }, dashed = true)
            Spacer(Modifier.height(10.dp))

            // Title
            Box {
                if (s.title.text.isEmpty()) Text(Lang.str(R.string.title), style = Ty.editorTitle, color = C.faint)
                BasicTextField(
                    value = s.title,
                    onValueChange = { s.updateTitle(it.copy(text = it.text.replace("\n", " "))) },
                    textStyle = Ty.editorTitle.copy(color = C.fg),
                    cursorBrush = SolidColor(C.accent),
                    visualTransformation = checkTransformation, // hides **bold** / *italic* markers here too
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                    keyboardActions = KeyboardActions(onNext = { s.items.firstOrNull { it.block is TextBlock || it.block is CheckBlock }?.let { s.focus(it.id, it.tfv.text.length) } }),
                    modifier = Modifier.fillMaxWidth().focusRequester(titleFocus).onFocusChanged { if (it.isFocused) s.focusedId = -1L },
                )
            }
            Spacer(Modifier.height(10.dp))
            MetaLine(
                s, tint,
                onReminder = { dialogs.reminderTime = true },
                onNag = { dialogs.reminder = true },
                onCountdown = { dialogs.datePickDirect = true; dialogs.countdown = true },
                onExpiry = { dialogs.datePickDirect = true; dialogs.expiry = true },
            )
            Spacer(Modifier.height(20.dp))

            // Blocks
            s.items.forEachIndexed { index, item ->
                key(item.id) {
                    val dragging = drag.rowId == item.id
                    val movingImage = drag.imageId == item.id
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .onSizeChanged { drag.heights[item.id] = it.height }
                            .onGloballyPositioned { drag.tops[item.id] = it.positionInParent().y }
                            .zIndex(if (dragging || movingImage) 1f else 0f)
                            .graphicsLayer {
                                translationY = if (dragging) drag.rowOffset else if (movingImage) drag.imageDy else 0f
                                translationX = if (movingImage) drag.imageDx else 0f
                                alpha = if (dragging || movingImage) 0.85f else 1f
                            }
                            .padding(bottom = if (index < s.items.lastIndex) 12.dp else 0.dp)
                    ) {
                        when (val b = item.block) {
                            is TextBlock -> TextRow(
                                s, item, focusRequesters, transformation,
                                placeholder = if (s.items.size == 1) Lang.str(R.string.note) else null,
                                onLayout = { drag.textLayouts[item.id] = it },
                            )
                            is CheckBlock -> CheckRow(
                                s, item, b, tint, focusRequesters, checkTransformation,
                                dragModifier = drag.reorderDrag(item.id, afterLongPress = false),
                            )
                            is ImageBlock -> ImageRow(
                                b, drag.imageDrag(b),
                                onResize = { w -> s.setImageWidth(b.id, w) },
                                onAlign = { a -> s.setImageAlign(b.id, a) },
                                onRemove = { s.remove(b.id) },
                                onExtract = {
                                    toast(Lang.str(R.string.reading_the_text))
                                    Ocr.extract(ctx, b.path) { text ->
                                        if (text.isNullOrBlank()) toast(Lang.str(R.string.no_text_found_in_this_picture)) else s.insertTextAfter(b.id, text.trim())
                                    }
                                },
                            )
                            is AudioBlock -> AudioRow(b, tint, onRemove = { s.remove(b.id) })
                        }
                    }
                }
            }
            // Tap the empty space below the note to keep writing.
            Box(
                Modifier.fillMaxWidth().heightIn(min = 160.dp).clickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null,
                ) {
                    val last = s.items.lastOrNull { it.block is TextBlock || it.block is CheckBlock }
                    if (last != null) s.focus(last.id, last.tfv.text.length)
                }
            )
        }

        // ─── Suggestions above the toolbar: open a [[link]], or a reminder for a date in the note ───
        val focusedItem = s.focusedId?.let { id -> s.items.firstOrNull { it.id == id } }
        val linkTitle = focusedItem?.let { if (it.tfv.selection.collapsed) linkAt(it.tfv.text, it.tfv.selection.start) else null }
        val sug = suggestion
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (linkTitle != null) {
                SuggestionChip(UI.External, buildAnnotatedString { append(Lang.str(R.string.open_prefix)); withStyle(SpanStyle(color = C.fg)) { append(linkTitle) } }, tint, {
                    scope.launch { saver.persist(); onOpenLink(linkTitle) }
                })
            } else if (sug != null && s.note.reminderAt == null && sug.at !in dismissed) {
                SuggestionChip(UI.Bell, buildAnnotatedString {
                    append(Lang.str(R.string.remind_me_prefix))
                    withStyle(SpanStyle(color = C.fg, fontFamily = GeistMono)) { append(Fmt.dateTime(sug.at)) }
                    append("?")
                }, tint, { withNotifications { updateNote { it.copy(reminderAt = sug.at) } } }, onDismiss = { dismissed = dismissed + sug.at })
            }
        }

        EditorBottomBar(
            s, tint, recording,
            insert = InsertActions(
                addImage = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                recordVoice = {
                    if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) recording.start()
                    else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                },
                linkNote = { dialogs.link = true },
            ),
            detailsOpen = dialogs.details,
            onRemind = { dialogs.reminder = true },
            onDetails = { dialogs.details = true },
        )
    }

    EditorDialogs(
        s, dialogs, labels, allNotes,
        EditorActions(
            updateNote = ::updateNote,
            withNotifications = ::withNotifications,
            unlock = unlock,
            manageLabels = onManageLabels,
            delete = { scope.launch { saver.persist(); if (s.note.id != 0) Repo.delete(ctx, listOf(s.note.id)); s.note = s.note.copy(id = 0); onBack() } },
        ),
    )
}
