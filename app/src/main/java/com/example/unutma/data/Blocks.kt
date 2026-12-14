package com.example.unutma.data

import com.example.unutma.NOTE_TYPE_LIST
import com.example.unutma.Note
import com.example.unutma.R
import com.example.unutma.util.Lang
import com.example.unutma.util.logWarn
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/**
 * A note body is a list of blocks, so text, checkboxes, images and voice clips can sit
 * anywhere in the same note. Images are always their own block, so text goes above or
 * below an image and never on top of it.
 */
sealed interface Block {
    val id: Long
}

data class TextBlock(override val id: Long = newBlockId(), val text: String = "") : Block

data class CheckBlock(
    override val id: Long = newBlockId(),
    val text: String = "",
    val checked: Boolean = false,
    val indent: Int = 0,          // 0 = top level, 1 = sub-item
    val qty: Int? = null,         // quantity stepper; null = no stepper
) : Block

/**
 * A picture on its own line ("top and bottom" wrapping: never text beside it). [width] is the share of
 * the note's width it fills (0.3–1, drag its corner); [align] is where a narrower one sits on its line.
 */
data class ImageBlock(
    override val id: Long = newBlockId(),
    val path: String,
    val width: Float = 1f,
    val align: String = LEFT,
) : Block {
    companion object { const val LEFT = "L"; const val CENTER = "C"; const val RIGHT = "R" }
}

data class AudioBlock(override val id: Long = newBlockId(), val path: String, val durationMs: Long) : Block

/** The picture or voice file this block shows, or null for text and checkboxes. */
val Block.mediaPath: String?
    get() = when (this) {
        is ImageBlock -> path
        is AudioBlock -> path
        else -> null
    }

/** Every picture and voice file the blocks use. */
fun List<Block>.mediaPaths(): List<String> = mapNotNull { it.mediaPath }

/** Voice files: Unutma records .m4a; Google Keep imports bring .3gp / .amr and others. */
private val AUDIO_EXTENSIONS = setOf("m4a", "3gp", "amr", "aac", "mp3", "ogg", "opus", "wav")

private val idSeq = AtomicLong(System.nanoTime())
fun newBlockId(): Long = idSeq.incrementAndGet()

// ─── Reading and writing ─────────────────────────────────────────────────────

fun parseBlocks(note: Note?): List<Block> {
    if (note == null) return emptyList()
    return parseBlocks(note.description, note.type)
}

fun parseBlocks(raw: String, type: String): List<Block> {
    val trimmed = raw.trimStart()
    // An encrypted (locked) note: only its picture and voice files can be seen without unlocking.
    if (Vault.isSealed(trimmed)) {
        return Vault.mediaPaths(trimmed).map { p ->
            if (p.substringAfterLast('.').lowercase() in AUDIO_EXTENSIONS) AudioBlock(path = p, durationMs = 0) else ImageBlock(path = p)
        }
    }
    if (trimmed.startsWith("{\"v\"")) {
        try {
            val arr = JSONObject(trimmed).optJSONArray("blocks") ?: JSONArray()
            val out = ArrayList<Block>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                when (o.optString("t")) {
                    "text" -> out += TextBlock(text = o.optString("s"))
                    "check" -> out += CheckBlock(
                        text = o.optString("s"),
                        checked = o.optBoolean("c"),
                        indent = o.optInt("i", 0).coerceIn(0, 1),
                        qty = if (o.has("q")) o.optInt("q") else null,
                    )
                    "img" -> out += ImageBlock(
                        path = o.optString("p"),
                        width = o.optDouble("w", 1.0).toFloat().coerceIn(0.3f, 1f),
                        align = o.optString("a", ImageBlock.LEFT).takeIf { it in setOf(ImageBlock.LEFT, ImageBlock.CENTER, ImageBlock.RIGHT) } ?: ImageBlock.LEFT,
                    )
                    "audio" -> out += AudioBlock(path = o.optString("p"), durationMs = o.optLong("d"))
                }
            }
            return out
        } catch (e: Exception) {
            // Fall through and treat it as plain text rather than losing anything.
            logWarn("A note body couldn't be read as blocks; showing it as text", e)
        }
    }
    // Notes saved by the earlier version of the app.
    if (type == NOTE_TYPE_LIST) {
        val items = raw.split("\n").mapNotNull { line ->
            if (line.length < 2 || line[1] != '|') null
            else CheckBlock(text = line.drop(2), checked = line.startsWith("1|"))
        }
        return items.ifEmpty { listOf(CheckBlock()) }
    }
    return listOf(TextBlock(text = raw))
}

fun serializeBlocks(blocks: List<Block>): String {
    val arr = JSONArray()
    for (b in blocks) {
        val o = JSONObject()
        when (b) {
            is TextBlock -> { o.put("t", "text"); o.put("s", b.text) }
            is CheckBlock -> {
                o.put("t", "check"); o.put("s", b.text); o.put("c", b.checked)
                if (b.indent > 0) o.put("i", b.indent)
                if (b.qty != null) o.put("q", b.qty)
            }
            is ImageBlock -> {
                o.put("t", "img"); o.put("p", b.path)
                if (b.width < 1f) o.put("w", b.width.toDouble())
                if (b.align != ImageBlock.LEFT) o.put("a", b.align)
            }
            is AudioBlock -> { o.put("t", "audio"); o.put("p", b.path); o.put("d", b.durationMs) }
        }
        arr.put(o)
    }
    return JSONObject().put("v", 1).put("blocks", arr).toString()
}

// ─── Helpers used by the list, widgets, search, notifications and export ─────

fun List<Block>.isBlank(): Boolean = all {
    when (it) {
        is TextBlock -> it.text.isBlank()
        is CheckBlock -> it.text.isBlank()
        else -> false
    }
}

/** (done, total) for the checkboxes in a note, or null when it has none. */
fun List<Block>.checkProgress(): Pair<Int, Int>? {
    val checks = filterIsInstance<CheckBlock>().filter { it.text.isNotBlank() }
    if (checks.isEmpty()) return null
    return checks.count { it.checked } to checks.size
}

fun List<Block>.hasImage(): Boolean = any { it is ImageBlock }
fun List<Block>.hasAudio(): Boolean = any { it is AudioBlock }
fun List<Block>.hasChecks(): Boolean = any { it is CheckBlock }
fun List<Block>.hasText(): Boolean = any { it is TextBlock && it.text.isNotBlank() }

fun List<Block>.firstUnchecked(): CheckBlock? =
    filterIsInstance<CheckBlock>().firstOrNull { !it.checked && it.text.isNotBlank() }

/** Everything readable in the note, for search and sharing. */
fun List<Block>.plainText(): String = buildString {
    for (b in this@plainText) {
        when (b) {
            is TextBlock -> if (b.text.isNotBlank()) appendLine(stripMarkdown(b.text))
            is CheckBlock -> if (b.text.isNotBlank()) {
                append("  ".repeat(b.indent))
                append(if (b.checked) "☑ " else "☐ ")
                append(stripMarkdown(b.text))
                if (b.qty != null) append(" ×").append(b.qty)
                appendLine()
            }
            else -> Unit
        }
    }
}.trimEnd()

/** The one-line preview shown under a note's title. */
fun List<Block>.previewLine(): String {
    val text = filterIsInstance<TextBlock>()
        .flatMap { it.text.lines() }
        .map { stripMarkdown(it).trim() }
        .firstOrNull { it.isNotEmpty() }
    if (text != null) return text
    val open = filterIsInstance<CheckBlock>().filter { !it.checked && it.text.isNotBlank() }
    if (open.isNotEmpty()) return open.joinToString(" · ") {
        stripMarkdown(it.text).trim() + (if (it.qty != null) " ×${it.qty}" else "")
    }
    if (any { it is CheckBlock }) return Lang.str(R.string.all_done)
    if (hasImage()) return Lang.str(R.string.image)
    if (hasAudio()) return Lang.str(R.string.voice_note)
    return ""
}

private val HEADING_MARK = Regex("(?m)^#{1,3} ")
private val LINK_MARK = Regex("\\[\\[(.+?)]]")

/** Removes heading, bold/italic (however combined) and [[link]] markers for previews, widgets and exports. */
fun stripMarkdown(s: String): String =
    s.replace(HEADING_MARK, "")
        .let { Emphasis.strip(it) } // bold/italic stars, however they're combined
        .replace(LINK_MARK, "$1")

fun noteDisplayTitle(note: Note, blocks: List<Block> = parseBlocks(note)): String =
    stripMarkdown(note.title).trim().ifBlank { blocks.previewLine().take(40).ifBlank { Lang.str(R.string.untitled) } }
