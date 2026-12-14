package com.example.unutma

import com.example.unutma.data.AudioBlock
import com.example.unutma.data.CheckBlock
import com.example.unutma.data.ImageBlock
import com.example.unutma.data.TextBlock
import com.example.unutma.data.checkProgress
import com.example.unutma.data.mediaPaths
import com.example.unutma.data.parseBlocks
import com.example.unutma.data.previewLine
import com.example.unutma.data.serializeBlocks
import com.example.unutma.data.stripMarkdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The note body format: JSON blocks, plus the older formats that must still open. */
class BlocksTest {
    /** Ids are made fresh on every read, so compare without them. */
    private fun shape(raw: String, type: String = NOTE_TYPE_TEXT) = parseBlocks(raw, type).map {
        when (it) {
            is TextBlock -> "text:${it.text}"
            is CheckBlock -> "check:${it.text}:${it.checked}:${it.indent}:${it.qty}"
            is ImageBlock -> "img:${it.path}:${it.width}:${it.align}"
            is AudioBlock -> "audio:${it.path}:${it.durationMs}"
        }
    }

    @Test fun everyKindOfBlockSurvivesARoundTrip() {
        val raw = serializeBlocks(listOf(
            TextBlock(text = "# Shopping"),
            CheckBlock(text = "Milk", checked = true, indent = 1, qty = 2),
            ImageBlock(path = "/p/a.jpg", width = 0.5f, align = ImageBlock.CENTER),
            AudioBlock(path = "/p/b.m4a", durationMs = 4200),
        ))
        assertEquals(
            listOf("text:# Shopping", "check:Milk:true:1:2", "img:/p/a.jpg:0.5:C", "audio:/p/b.m4a:4200"),
            shape(raw),
        )
    }

    @Test fun oldChecklistsStillOpen() {
        assertEquals(listOf("check:Milk:true:0:null", "check:Eggs:false:0:null"), shape("1|Milk\n0|Eggs", NOTE_TYPE_LIST))
    }

    @Test fun oldTextNotesStillOpen() {
        assertEquals(listOf("text:Just text"), shape("Just text"))
    }

    @Test fun aDamagedBodyIsShownAsTextNotLost() {
        val broken = """{"v":1,"blocks":["""
        assertEquals(listOf("text:$broken"), shape(broken))
    }

    @Test fun outOfRangeValuesAreClamped() {
        val raw = """{"v":1,"blocks":[{"t":"check","s":"x","i":5},{"t":"img","p":"/a","w":3,"a":"Z"}]}"""
        assertEquals(listOf("check:x:false:1:null", "img:/a:1.0:L"), shape(raw))
    }

    @Test fun markdownIsRemovedForPreviews() {
        assertEquals("Hi there Note", stripMarkdown("# **Hi** *there* [[Note]]"))
    }

    @Test fun progressCountsOnlyItemsWithText() {
        val blocks = listOf(CheckBlock(text = "a", checked = true), CheckBlock(text = "b"), CheckBlock(text = " "))
        assertEquals(1 to 2, blocks.checkProgress())
        assertEquals("b", blocks.previewLine())
    }

    @Test fun mediaPathsListsPicturesAndVoiceNotes() {
        val blocks = listOf(TextBlock(text = "t"), ImageBlock(path = "/i"), AudioBlock(path = "/a", durationMs = 1))
        assertEquals(listOf("/i", "/a"), blocks.mediaPaths())
        assertTrue(listOf(TextBlock()).mediaPaths().isEmpty())
    }
}
