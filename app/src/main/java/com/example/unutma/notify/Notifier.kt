package com.example.unutma.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.unutma.MainActivity
import com.example.unutma.Note
import com.example.unutma.R
import com.example.unutma.data.CheckBlock
import com.example.unutma.data.Prefs
import com.example.unutma.data.Repo
import com.example.unutma.data.TextBlock
import com.example.unutma.data.noteDisplayTitle
import com.example.unutma.data.parseBlocks
import com.example.unutma.data.plainText
import com.example.unutma.data.previewLine
import com.example.unutma.data.stripMarkdown
import com.example.unutma.ui.theme.LABEL_COLOURS
import com.example.unutma.util.Lang
import com.example.unutma.util.logWarn
import com.example.unutma.widget.checkItemText
import com.example.unutma.widget.checkRowDescription
import com.example.unutma.widget.struck
import com.example.unutma.widget.text

object Notifier {
    const val CH_PIN = "pinned_notes"
    private const val CH_PIN_TOP = "pinned_notes_top"
    const val EXTRA_CHECK_INDEX = "check_index"
    private const val PIN_ROWS = 6   // rows in notif_pin_big.xml
    private const val TAG_REMINDER = "reminder"
    private const val TAG_PIN = "pin"
    const val EXTRA_NOTE_ID = "note_id"

    private fun nm(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)

    fun canPost(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(ctx).areNotificationsEnabled()
    }

    /**
     * Android does not let an app change a channel's sound or vibration after creating it,
     * so each Sound/Vibration combination from Settings gets its own channel.
     */
    fun reminderChannel(ctx: Context): String {
        val s = Prefs.get(ctx).current
        val id = "reminders_s${if (s.sound) 1 else 0}_v${if (s.vibration) 1 else 0}" +
            "_a${if (s.soundAlarm) 1 else 0}_u${s.soundUri.hashCode().toUInt().toString(16)}"
        if (Build.VERSION.SDK_INT >= 26) {
            val m = nm(ctx)
            if (m.getNotificationChannel(id) == null) {
                val ch = NotificationChannel(id, Lang.str(R.string.reminders), NotificationManager.IMPORTANCE_HIGH).apply {
                    description = Lang.str(R.string.reminders_you_set_on_notes)
                    if (!s.sound) setSound(null, null)
                    else {
                        // The sound you picked in Settings (or the phone's default), optionally played as an alarm
                        // so it is loud even when the phone is on silent.
                        val uri = s.soundUri.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
                            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                        val usage = if (s.soundAlarm) AudioAttributes.USAGE_ALARM
                        else AudioAttributes.USAGE_NOTIFICATION
                        setSound(uri, AudioAttributes.Builder().setUsage(usage)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    }
                    enableVibration(s.vibration)
                    if (s.vibration) vibrationPattern = longArrayOf(0, 250, 120, 250)
                }
                m.createNotificationChannel(ch)
            }
            m.notificationChannels.filter { it.id.startsWith("reminders_") && it.id != id }
                .forEach { m.deleteNotificationChannel(it.id) }
        }
        return id
    }

    /**
     * Normally pinned notes sit quietly in Android's "Silent" group, where they start collapsed.
     * With "Show pinned notes opened" on, they use a channel of normal importance (still no sound),
     * so they sit in the main list where Android opens up the top notification.
     */
    private fun pinChannel(ctx: Context): String {
        val top = Prefs.get(ctx).current.pinExpanded
        val id = if (top) CH_PIN_TOP else CH_PIN
        if (Build.VERSION.SDK_INT >= 26 && nm(ctx).getNotificationChannel(id) == null) {
            val ch = if (top) NotificationChannel(id, Lang.str(R.string.pinned_notes_shown_opened), NotificationManager.IMPORTANCE_DEFAULT)
            else NotificationChannel(id, Lang.str(R.string.notes_pinned_to_the_notification_bar), NotificationManager.IMPORTANCE_LOW)
            ch.setSound(null, null)
            ch.enableVibration(false)
            ch.setShowBadge(false)
            nm(ctx).createNotificationChannel(ch)
        }
        return id
    }

    fun openNoteIntent(ctx: Context, noteId: Int, requestOffset: Int): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_NOTE
            putExtra(EXTRA_NOTE_ID, noteId)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            ctx, RequestCodes.notification(noteId, requestOffset), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun broadcast(ctx: Context, cls: Class<*>, action: String, noteId: Int, requestOffset: Int): PendingIntent {
        val i = Intent(ctx, cls).apply { this.action = action; putExtra(EXTRA_NOTE_ID, noteId) }
        return PendingIntent.getBroadcast(
            ctx, RequestCodes.notification(noteId, requestOffset), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun labelColorInt(ctx: Context, labelKey: String?): Int =
        (LABEL_COLOURS.firstOrNull { it.key == (labelKey ?: Prefs.get(ctx).current.accentKey) } ?: LABEL_COLOURS[0])
            .dark.toArgb()

    // ─── Reminders ───────────────────────────────────────────────────────────

    fun showReminder(ctx: Context, note: Note, labelKey: String?) {
        if (!canPost(ctx)) return
        val blocks = parseBlocks(note)
        val title = noteDisplayTitle(note, blocks)
        val text = when {
            note.isLocked -> Lang.str(R.string.locked_note)
            note.nagMinutes > 0 -> Lang.str(R.string.nagging_every, note.nagMinutes)
            else -> blocks.previewLine().ifBlank { Lang.str(R.string.reminder) }
        }
        val b = NotificationCompat.Builder(ctx, reminderChannel(ctx))
            .setSmallIcon(R.drawable.ic_stat_logo)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(if (note.isLocked) text else blocks.plainText().ifBlank { text }))
            .setColor(labelColorInt(ctx, labelKey))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openNoteIntent(ctx, note.id, RequestCodes.OPEN_FROM_REMINDER))
            .addAction(0, Lang.str(R.string.done), broadcast(ctx, AlarmReceiver::class.java, AlarmReceiver.ACTION_DONE, note.id, RequestCodes.REMINDER_DONE))
            .addAction(0, Lang.str(R.string.snooze_10_min), broadcast(ctx, AlarmReceiver::class.java, AlarmReceiver.ACTION_SNOOZE, note.id, RequestCodes.REMINDER_SNOOZE))
        if (Build.VERSION.SDK_INT < 26) {
            val s = Prefs.get(ctx).current
            var defaults = 0
            if (s.sound) {
                if (s.soundUri.isNotBlank()) b.setSound(Uri.parse(s.soundUri)) else defaults = defaults or NotificationCompat.DEFAULT_SOUND
            }
            if (s.vibration) defaults = defaults or NotificationCompat.DEFAULT_VIBRATE
            b.setDefaults(defaults)
        }
        post(ctx, TAG_REMINDER, note.id, b)
    }

    /** Shows a notification; if notifications were switched off a moment ago, logs it instead of crashing. */
    private fun post(ctx: Context, tag: String, id: Int, b: NotificationCompat.Builder) {
        try {
            NotificationManagerCompat.from(ctx).notify(tag, id, b.build())
        } catch (e: SecurityException) {
            logWarn("Not allowed to show a notification", e)
        }
    }

    fun cancelReminder(ctx: Context, noteId: Int) {
        NotificationManagerCompat.from(ctx).cancel(TAG_REMINDER, noteId)
    }

    // ─── Pinned to the notification bar ──────────────────────────────────────

    /** Ticks/unticks the [index]-th checkbox of a pinned note (handled by [PinReceiver]). */
    private fun togglePi(ctx: Context, noteId: Int, index: Int): PendingIntent {
        val i = Intent(ctx, PinReceiver::class.java).apply {
            action = PinReceiver.ACTION_TOGGLE
            data = Uri.parse("unutma://pin/$noteId/$index") // keeps each row's intent separate
            putExtra(EXTRA_NOTE_ID, noteId)
            putExtra(EXTRA_CHECK_INDEX, index)
        }
        return PendingIntent.getBroadcast(ctx, 0, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    /** One checkbox row: the box in the label colour when ticked, the text struck through. Tapping it ticks/unticks. */
    private fun RemoteViews.checkRow(ctx: Context, row: Int, box: Int, text: Int, c: CheckBlock, index: Int, noteId: Int, color: Int) {
        setViewVisibility(row, View.VISIBLE)
        if (c.checked) {
            setImageViewResource(box, R.drawable.w_check_on)
            setInt(box, "setColorFilter", color)
            setTextViewText(text, struck(checkItemText(c)))
            setTextColor(text, DONE_GREY)
        } else {
            setImageViewResource(box, R.drawable.w_check_off)
            setInt(box, "setColorFilter", DONE_GREY)
            setTextViewText(text, checkItemText(c))
        }
        setViewPadding(row, if (c.indent > 0) (20 * ctx.resources.displayMetrics.density).toInt() else 0, 0, 0, 0)
        setContentDescription(row, checkRowDescription(c))
        setOnClickPendingIntent(row, togglePi(ctx, noteId, index))
    }

    private const val DONE_GREY = 0xFF8A8A8A.toInt()

    /** Posts or removes the ongoing notification for a note, depending on its pinnedToBar flag. */
    fun syncPin(ctx: Context, note: Note, labelKey: String? = null) {
        if (!note.pinnedToBar || note.isArchived) { cancelPin(ctx, note.id); return }
        if (!canPost(ctx)) return
        val blocks = parseBlocks(note)
        val title = noteDisplayTitle(note, blocks)
        val color = labelColorInt(ctx, labelKey)
        // Same numbering as Repo.toggleCheck: checkboxes that have text.
        val checks = blocks.filterIsInstance<CheckBlock>().filter { it.text.isNotBlank() }
        // Everything ticked: the note leaves the notification bar. It is still pinned, so when a daily/weekly
        // checklist resets (or an item is unticked) it comes back.
        if (!note.isLocked && checks.isNotEmpty() && checks.all { it.checked }) { cancelPin(ctx, note.id); return }
        val text = blocks.filterIsInstance<TextBlock>().flatMap { it.text.lines() }
            .map { stripMarkdown(it).trim() }.filter { it.isNotEmpty() }.joinToString("\n")

        val small = RemoteViews(ctx.packageName, R.layout.notif_pin_small)
        val big = RemoteViews(ctx.packageName, R.layout.notif_pin_big)
        for (v in listOf(small, big)) v.text(R.id.pin_title, title)
        var summary: String

        if (note.isLocked) {
            summary = Lang.str(R.string.locked_note)
            small.setViewVisibility(R.id.pin_line, View.VISIBLE); small.text(R.id.pin_line, summary)
            big.setViewVisibility(R.id.pin_body, View.VISIBLE); big.text(R.id.pin_body, Lang.str(R.string.locked_note_open_unutma_to_see_it))
        } else if (checks.isNotEmpty()) {
            val done = checks.count { it.checked }
            for (v in listOf(small, big)) {
                v.setViewVisibility(R.id.pin_count, View.VISIBLE)
                v.text(R.id.pin_count, "$done/${checks.size}")
                v.setTextColor(R.id.pin_count, color)
            }
            // Collapsed: the next item to tick, or (all ticked) the items struck through.
            val next = checks.indexOfFirst { !it.checked }
            if (next >= 0) {
                small.checkRow(ctx, R.id.pin_next_row, R.id.pin_next_box, R.id.pin_next_text, checks[next], next, note.id, color)
                summary = checks.filter { !it.checked }.joinToString(" · ") { checkItemText(it) }
            } else {
                summary = checks.joinToString(" · ") { checkItemText(it) }
                small.setViewVisibility(R.id.pin_line, View.VISIBLE)
                small.text(R.id.pin_line, struck(summary))
                small.setTextColor(R.id.pin_line, DONE_GREY)
            }
            // Expanded: any text (two lines), then the items.
            if (text.isNotEmpty()) {
                big.setViewVisibility(R.id.pin_body, View.VISIBLE)
                big.text(R.id.pin_body, text)
                big.setInt(R.id.pin_body, "setMaxLines", 2)
            }
            val rows = listOf(
                Triple(R.id.pin_row_0, R.id.pin_box_0, R.id.pin_text_0), Triple(R.id.pin_row_1, R.id.pin_box_1, R.id.pin_text_1),
                Triple(R.id.pin_row_2, R.id.pin_box_2, R.id.pin_text_2), Triple(R.id.pin_row_3, R.id.pin_box_3, R.id.pin_text_3),
                Triple(R.id.pin_row_4, R.id.pin_box_4, R.id.pin_text_4), Triple(R.id.pin_row_5, R.id.pin_box_5, R.id.pin_text_5),
            )
            checks.take(PIN_ROWS).forEachIndexed { i, c ->
                val (row, box, t) = rows[i]
                big.checkRow(ctx, row, box, t, c, i, note.id, color)
            }
            if (checks.size > PIN_ROWS) {
                big.setViewVisibility(R.id.pin_more, View.VISIBLE)
                big.text(R.id.pin_more, Lang.str(R.string.more_tap_to_open, checks.size - PIN_ROWS))
            }
        } else {
            summary = text.lineSequence().firstOrNull().orEmpty().ifEmpty { blocks.previewLine() }
            small.setViewVisibility(R.id.pin_line, View.VISIBLE); small.text(R.id.pin_line, summary)
            big.setViewVisibility(R.id.pin_body, View.VISIBLE); big.text(R.id.pin_body, text.ifEmpty { summary })
        }

        val top = Prefs.get(ctx).current.pinExpanded
        val b = NotificationCompat.Builder(ctx, pinChannel(ctx))
            .setSmallIcon(R.drawable.ic_stat_logo)
            .setContentTitle(title)
            .setContentText(summary)  // used where custom views aren't shown (watches, some lock screens)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(small)
            .setCustomBigContentView(big)
            .setColor(color)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(if (top) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openNoteIntent(ctx, note.id, RequestCodes.OPEN_FROM_PIN))
            // Android 14+ lets people swipe even ongoing notifications away; we put it straight back.
            .setDeleteIntent(broadcast(ctx, PinReceiver::class.java, PinReceiver.ACTION_DISMISSED, note.id, RequestCodes.PIN_DISMISSED))
            .addAction(0, Lang.str(R.string.unpin), broadcast(ctx, PinReceiver::class.java, PinReceiver.ACTION_UNPIN, note.id, RequestCodes.PIN_UNPIN))
        post(ctx, TAG_PIN, note.id, b)
    }

    fun cancelPin(ctx: Context, noteId: Int) {
        NotificationManagerCompat.from(ctx).cancel(TAG_PIN, noteId)
    }

    /** Re-posts every pinned note (after the "shown opened" setting changes). */
    suspend fun resyncPins(ctx: Context) {
        val labels = Repo.labels(ctx).all()
        for (n in Repo.notes(ctx).activeNow()) if (n.pinnedToBar) {
            cancelPin(ctx, n.id)  // moving to another channel needs a fresh post
            syncPin(ctx, n, labels.firstOrNull { it.id == n.labelId }?.color)
        }
    }
}
