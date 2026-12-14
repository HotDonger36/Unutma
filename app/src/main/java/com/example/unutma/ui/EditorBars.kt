package com.example.unutma.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.unutma.media.VoiceRecorder
import com.example.unutma.ui.theme.C
import com.example.unutma.ui.theme.Ty
import kotlinx.coroutines.delay

/** Back, Undo, Redo and the ⋯ menu (Share, Archive, Delete). Everything else about the note is in Details. */
@Composable
internal fun EditorTopBar(s: EditorState, onBack: () -> Unit, onShare: () -> Unit, onArchive: () -> Unit, onDelete: () -> Unit) {
    var moreMenu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(UI.Back, "Back to notes", onBack, tint = C.fg)
        Spacer(Modifier.weight(1f))
        IconBtn(UI.Undo, "Undo", { s.undo() }, tint = C.fg, enabled = s.canUndo, iconSize = 18.dp)
        IconBtn(UI.Redo, "Redo", { s.redo() }, tint = C.fg, enabled = s.canRedo, iconSize = 18.dp)
        Box {
            IconBtn(UI.More, "More options", { moreMenu = true }, tint = C.fg, iconSize = 18.dp)
            UMenu(moreMenu, { moreMenu = false }, DpOffset((-4).dp, 4.dp)) {
                UMenuItem("Share", { moreMenu = false; onShare() }, UI.Share)
                UMenuItem("Archive", { moreMenu = false; onArchive() }, UI.Archive)
                UMenuItem("Delete", { moreMenu = false; onDelete() }, UI.Trash, iconTint = C.danger, color = C.danger)
            }
        }
    }
}

/** The editor's Insert tools, handed down from the editor. */
internal class InsertActions(val addImage: () -> Unit, val recordVoice: () -> Unit, val linkNote: () -> Unit)

/**
 * The bar at the bottom: Text · Insert · Remind · Details, with the open tab's tools in a row just
 * above it (and the keyboard). While a voice note is recording, a recording bar takes its place.
 */
@Composable
internal fun EditorBottomBar(
    s: EditorState,
    tint: Color,
    recorder: EditorRecording,
    insert: InsertActions,
    detailsOpen: Boolean,
    onRemind: () -> Unit,
    onDetails: () -> Unit,
) {
    var toolTab by remember { mutableStateOf<ToolTab?>(null) }
    HDivider()
    if (recorder.recording) {
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(Unit) { while (true) { delay(250); now = System.currentTimeMillis() } }
        val secs = ((now - recorder.startedAt) / 1000).toInt()
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Dot(C.danger, 8.dp)
            Spacer(Modifier.width(10.dp))
            Text("Recording  %d:%02d".format(secs / 60, secs % 60), style = Ty.monoValue, color = C.fg, modifier = Modifier.weight(1f))
            TextButtonU("Cancel", { recorder.cancel() }, color = C.muted)
            TextButtonU("Done", { recorder.finish() })
        }
        return
    }
    // Second row: the tools of the open tab (Text or Insert), just above the keyboard.
    when (toolTab) {
        ToolTab.TEXT -> TextTools(s, tint)
        ToolTab.INSERT -> Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBtn(UI.Image, "Add image", insert.addImage, tint = C.muted, iconSize = 18.dp)
            IconBtn(UI.Mic, "Voice note", insert.recordVoice, tint = C.muted, iconSize = 18.dp)
            IconBtn(UI.Link, "Link a note", insert.linkNote, tint = C.muted, iconSize = 18.dp)
            IconBtn(UI.Checkbox, "Checklist", { s.toggleChecklistAtFocus() }, tint = C.muted, iconSize = 18.dp)
        }
        null -> Unit
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        ToolTabButton("Text", UI.Text, toolTab == ToolTab.TEXT, tint, Modifier.weight(1f)) {
            toolTab = if (toolTab == ToolTab.TEXT) null else ToolTab.TEXT
        }
        ToolTabButton("Insert", UI.Plus, toolTab == ToolTab.INSERT, tint, Modifier.weight(1f)) {
            toolTab = if (toolTab == ToolTab.INSERT) null else ToolTab.INSERT
        }
        ToolTabButton("Remind", UI.Bell, false, tint, Modifier.weight(1f), dot = s.note.reminderAt != null, onClick = onRemind)
        ToolTabButton("Details", UI.Sliders, detailsOpen, tint, Modifier.weight(1f), onClick = onDetails)
    }
}

/** Bold, italic, heading size, numbered list and checklist for the line you're on. */
@Composable
private fun TextTools(s: EditorState, tint: Color) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToolText("B", "Bold", TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp)) { s.wrap("**") }
        ToolText("I", "Italic", TextStyle(fontStyle = FontStyle.Italic, fontSize = 16.sp)) { s.wrap("*") }
        val level = s.headingLevelAtFocus()
        var headingMenu by remember { mutableStateOf(false) }
        Box {
            ToolText(if (level == 0) "H" else "H$level", "Heading: " + (if (level == 0) "off" else "size $level") + ". Tap to change, hold to choose",
                TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp), active = level > 0, activeColor = tint,
                onLongClick = { headingMenu = true }) { s.cycleHeading() }
            UMenu(headingMenu, { headingMenu = false }) {
                listOf(0 to "Normal text", 1 to "H1  Large heading", 2 to "H2  Medium heading", 3 to "H3  Small heading").forEach { (lv, name) ->
                    UMenuItem(name, { headingMenu = false; s.setHeading(lv) },
                        color = if (lv == level) tint else C.fg, trailing = if (lv == level) "✓" else null)
                }
            }
        }
        IconBtn(UI.Numbered, "Numbered list", { s.toggleNumbered() }, tint = C.muted, iconSize = 18.dp)
        IconBtn(UI.Checkbox, "Checklist", { s.toggleChecklistAtFocus() }, tint = C.muted, iconSize = 18.dp)
    }
}

/** Recording a voice note from the editor: the mic permission, the recorder, and adding the clip. */
@Stable
internal class EditorRecording(private val recorder: VoiceRecorder, private val onClip: (path: String, durationMs: Long) -> Unit, private val onFailed: () -> Unit) {
    var recording by mutableStateOf(false)
        private set
    var startedAt by mutableLongStateOf(0L)
        private set

    fun start() {
        if (recorder.start()) { recording = true; startedAt = System.currentTimeMillis() } else onFailed()
    }

    fun cancel() { recorder.cancel(); recording = false }

    fun finish() {
        val r = recorder.stop(); recording = false
        if (r != null) onClip(r.first, r.second)
    }

    /** Leaving the editor while recording throws the clip away. */
    fun release() { if (recorder.isRecording) recorder.cancel() }
}
