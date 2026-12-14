package com.example.unutma.widget

import android.text.SpannableString
import android.text.Spanned
import android.text.style.StrikethroughSpan
import android.widget.RemoteViews
import com.example.unutma.R
import com.example.unutma.data.CheckBlock
import com.example.unutma.data.stripMarkdown
import com.example.unutma.util.Lang

/** Sets a TextView's text (shorter to read in the widget builders). */
fun RemoteViews.text(viewId: Int, s: CharSequence) = setTextViewText(viewId, s)

// Shared by the checklist widgets and the pinned notification, which draw the same rows.

/** A checklist item on one line: its text without markdown, and "×2" when it has a quantity. */
fun checkItemText(c: CheckBlock): String = stripMarkdown(c.text).trim() + (c.qty?.let { "  ×$it" } ?: "")

/** [s] struck through, for ticked items. */
fun struck(s: String): CharSequence =
    SpannableString(s).apply { setSpan(StrikethroughSpan(), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }

/** What a screen reader says for a checklist row. */
fun checkRowDescription(c: CheckBlock): String = Lang.str(if (c.checked) R.string.done_prefix else R.string.not_done_prefix) + checkItemText(c)
