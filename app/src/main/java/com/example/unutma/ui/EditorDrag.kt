package com.example.unutma.ui

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.example.unutma.data.ImageBlock
import com.example.unutma.data.TextBlock
import kotlin.math.abs

/** Where a dragged picture will be dropped: next to [anchorId], or splitting that paragraph at [splitAt]. */
internal data class ImageDrop(val anchorId: Long, val before: Boolean, val splitAt: Int?, val lineY: Float)

/**
 * Dragging inside the note editor: checklist rows up and down by their handle, and pictures anywhere
 * ("top and bottom" wrapping: a line shows where it will land, between rows or splitting a paragraph
 * at a line, and it never sits beside text; dragging it sideways sets Left / Centre / Right).
 * The rows report their size and position here as they're laid out.
 */
@Stable
internal class EditorDrag(private val s: EditorState, private val transformation: NoteTransformation, private val haptic: HapticFeedback) {
    /** The checklist row being moved, and how far. */
    var rowId by mutableStateOf<Long?>(null)
    var rowOffset by mutableFloatStateOf(0f)
    /** The picture being moved, how far, and where it would land. */
    var imageId by mutableStateOf<Long?>(null)
    var imageDx by mutableFloatStateOf(0f)
    var imageDy by mutableFloatStateOf(0f)
    var drop by mutableStateOf<ImageDrop?>(null)

    val heights = HashMap<Long, Int>()
    val tops = HashMap<Long, Float>()          // each row's top, within the note
    val textLayouts = HashMap<Long, TextLayoutResult>()
    var contentWidth = 1

    private fun findDrop(id: Long): ImageDrop? {
        val y = (tops[id] ?: return null) + (heights[id] ?: 0) / 2f + imageDy
        val others = s.items.filter { it.id != id }
        if (others.isEmpty()) return null
        for (it in others) {
            val t = tops[it.id] ?: continue
            val h = (heights[it.id] ?: 0).toFloat()
            if (y < t) return ImageDrop(it.id, before = true, splitAt = null, lineY = t)
            if (y >= t + h) continue
            val layout = textLayouts[it.id]
            if (it.block is TextBlock && layout != null && it.tfv.text.isNotEmpty()) {
                // Inside a paragraph: split it at the nearest line boundary.
                val local = y - t
                val line = layout.getLineForVerticalPosition(local)
                val upper = local < (layout.getLineTop(line) + layout.getLineBottom(line)) / 2
                val shown = if (upper) layout.getLineStart(line) else layout.getLineEnd(line)
                val lineY = t + if (upper) layout.getLineTop(line) else layout.getLineBottom(line)
                val text = it.tfv.text
                val orig = transformation.filter(AnnotatedString(text)).offsetMapping
                    .transformedToOriginal(shown.coerceIn(0, layout.layoutInput.text.length)).coerceIn(0, text.length)
                return when {
                    orig <= 0 -> ImageDrop(it.id, before = true, splitAt = null, lineY = t)
                    orig >= text.length -> ImageDrop(it.id, before = false, splitAt = null, lineY = lineY)
                    else -> ImageDrop(it.id, before = false, splitAt = orig, lineY = lineY)
                }
            }
            val before = y < t + h / 2
            return ImageDrop(it.id, before, null, if (before) t else t + h)
        }
        val last = others.last()
        return ImageDrop(last.id, before = false, splitAt = null, lineY = (tops[last.id] ?: 0f) + (heights[last.id] ?: 0))
    }

    private fun endImageDrag() { imageId = null; imageDx = 0f; imageDy = 0f; drop = null }

    /** Hold a picture and drag it. */
    fun imageDrag(b: ImageBlock): Modifier = Modifier.pointerInput(b.id) {
        detectDragGesturesAfterLongPress(
            onDragStart = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                imageId = b.id; imageDx = 0f; imageDy = 0f; drop = null
            },
            onDragEnd = {
                val cur = s.items.firstOrNull { it.id == b.id }?.block as? ImageBlock ?: b
                // Sideways: where its middle ends up picks Left / Centre / Right (resized pictures only).
                if (cur.width < 1f && abs(imageDx) > 24.dp.toPx()) {
                    val w = contentWidth * cur.width
                    val left = when (cur.align) { ImageBlock.CENTER -> (contentWidth - w) / 2; ImageBlock.RIGHT -> contentWidth - w; else -> 0f }
                    val mid = left + imageDx + w / 2
                    s.setImageAlign(b.id, when { mid < contentWidth / 3f -> ImageBlock.LEFT; mid > contentWidth * 2 / 3f -> ImageBlock.RIGHT; else -> ImageBlock.CENTER })
                }
                drop?.let { d -> if (abs(imageDy) > 12.dp.toPx()) s.placeImage(b.id, d.anchorId, d.before, d.splitAt) }
                endImageDrag()
            },
            onDragCancel = { endImageDrag() },
        ) { change, amount ->
            change.consume()
            imageDx += amount.x; imageDy += amount.y
            drop = if (abs(imageDy) > 12.dp.toPx()) findDrop(b.id) else null
        }
    }

    /**
     * Moves a checklist row up or down as it's dragged by its handle (pictures use [imageDrag]).
     * It swaps with the neighbour once dragged past half of the neighbour's height.
     */
    fun reorderDrag(id: Long, afterLongPress: Boolean): Modifier = Modifier.pointerInput(id, afterLongPress) {
        val start = { _: Offset -> rowId = id; rowOffset = 0f }
        val end = { rowId = null; rowOffset = 0f; s.moveDone() }
        val drag = { change: PointerInputChange, amount: Offset ->
            change.consume()
            rowOffset += amount.y
            val i = s.indexOf(id)
            // The first row can't be pulled up over the title, nor the last one past the end.
            if (i == 0) rowOffset = rowOffset.coerceAtLeast(0f)
            if (i == s.items.lastIndex) rowOffset = rowOffset.coerceAtMost(0f)
            if (rowOffset > 0 && i in 0 until s.items.lastIndex) {
                val h = heights[s.items[i + 1].id] ?: 0
                if (h > 0 && rowOffset > h / 2f) { s.move(i, i + 1); rowOffset -= h }
            } else if (rowOffset < 0 && i > 0) {
                val h = heights[s.items[i - 1].id] ?: 0
                if (h > 0 && -rowOffset > h / 2f) { s.move(i, i - 1); rowOffset += h }
            }
        }
        if (afterLongPress) detectDragGesturesAfterLongPress(start, end, end, drag)
        else detectDragGestures(start, end, end, drag)
    }
}

@Composable
internal fun rememberEditorDrag(s: EditorState, transformation: NoteTransformation): EditorDrag {
    val haptic = LocalHapticFeedback.current
    return remember(s, transformation) { EditorDrag(s, transformation, haptic) }
}
