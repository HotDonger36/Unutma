package com.example.unutma.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.example.unutma.R
import com.example.unutma.data.Backup
import com.example.unutma.data.KeepImport
import com.example.unutma.data.Repo
import com.example.unutma.ui.theme.C
import com.example.unutma.ui.theme.Ty
import com.example.unutma.util.Lang
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Settings › Backup: back up everything to a .zip (save it in Downloads, Google Drive… or share it),
 * restore from one, and import from a Google Keep export.
 */
@Composable
fun BackupSection(unlock: (onSuccess: () -> Unit) -> Unit) {
    val ctx = LocalContext.current
    var busy by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<Pair<String, String>?>(null) }
    var backupChoice by remember { mutableStateOf(false) }

    /** Locked notes can only go into a backup unlocked, so ask for the fingerprint first when there are any. */
    fun withUnlock(run: () -> Unit) {
        Repo.scope.launch {
            val anyLocked = Repo.notes(ctx).all().any { it.isLocked }
            withContext(Dispatchers.Main) { if (anyLocked) unlock(run) else run() }
        }
    }

    fun report(title: String, r: Backup.Result) {
        message = title to buildList {
            add(Lang.plural(R.plurals.backed_up, r.notes))
            if (r.lockedLeftOut > 0) add(Lang.plural(R.plurals.locked_left_out, r.lockedLeftOut))
        }.joinToString(" ")
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        if (uri != null) withUnlock {
            busy = Lang.str(R.string.backing_up)
            Repo.scope.launch {
                val r = runCatching { ctx.contentResolver.openOutputStream(uri)?.use { Backup.write(ctx, it) } }
                withContext(Dispatchers.Main) {
                    busy = null
                    r.getOrNull()?.let { report(Lang.str(R.string.backup_saved), it) } ?: run { message = Lang.str(R.string.backup_failed) to (r.exceptionOrNull()?.message ?: Lang.str(R.string.couldnt_write_the_file)) }
                }
            }
        }
    }

    fun share() = withUnlock {
        busy = Lang.str(R.string.backing_up)
        Repo.scope.launch {
            val r = runCatching {
                val f = File(File(ctx.cacheDir, "exports").apply { mkdirs() }, Backup.fileName())
                val res = f.outputStream().use { Backup.write(ctx, it) }
                f to res
            }
            withContext(Dispatchers.Main) {
                busy = null
                val (f, res) = r.getOrNull() ?: run { message = Lang.str(R.string.backup_failed) to (r.exceptionOrNull()?.message ?: ""); return@withContext }
                if (res.lockedLeftOut > 0) report(Lang.str(R.string.backup_ready), res)
                val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                val send = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                ctx.startActivity(Intent.createChooser(send, Lang.str(R.string.share_backup)))
            }
        }
    }

    val zipTypes = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = Lang.str(R.string.restoring)
        Repo.scope.launch {
            val r = runCatching { Backup.restore(ctx, uri) }
            withContext(Dispatchers.Main) {
                busy = null
                message = r.fold(
                    onSuccess = {
                        Lang.str(R.string.restored) to buildList {
                            add(Lang.plural(R.plurals.notes_added, it.notes) +
                                (if (it.labels > 0) ", " + Lang.plural(R.plurals.n_labels, it.labels) else "") + ".")
                            if (it.skipped > 0) add(Lang.str(R.string.restore_already_here, it.skipped))
                            add(Lang.str(R.string.reminders_and_pins_are_set_up_again_suffix).trim())
                        }.joinToString(" ")
                    },
                    onFailure = { Lang.str(R.string.couldnt_restore) to (it.message ?: Lang.str(R.string.that_file_couldnt_be_read)) },
                )
            }
        }
    }
    val keep = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = Lang.str(R.string.importing_from_google_keep)
        Repo.scope.launch {
            val r = runCatching { KeepImport.run(ctx, uri) }
            withContext(Dispatchers.Main) {
                busy = null
                message = r.fold(
                    onSuccess = { Lang.str(R.string.imported_from_google_keep) to KeepImport.summary(it) },
                    onFailure = { Lang.str(R.string.couldnt_import) to (it.message ?: Lang.str(R.string.that_file_couldnt_be_read)) },
                )
            }
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Text(Lang.str(R.string.backup_caps), style = Ty.settingsHeader, color = C.muted, modifier = Modifier.padding(bottom = 4.dp))
        BackupRow(Lang.str(R.string.back_up), UI.Share) { backupChoice = true }
        BackupRow(Lang.str(R.string.restore_from_a_backup), UI.Restore) { restore.launch(zipTypes) }
        BackupRow(Lang.str(R.string.import_from_google_keep), UI.Copy) { keep.launch(zipTypes) }
    }

    if (backupChoice) UDialog({ backupChoice = false }, Lang.str(R.string.back_up)) {
        Text(
            Lang.str(R.string.backup_everything_goes),
            style = Ty.rowSub, color = C.muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
        DialogRow(Lang.str(R.string.save_it_downloads_google_drive), { backupChoice = false; save.launch(Backup.fileName()) }, UI.Archive)
        DialogRow(Lang.str(R.string.share_it), { backupChoice = false; share() }, UI.Share)
    }
    busy?.let { text ->
        UDialog({}, null) { Text(text, style = Ty.row, color = C.fg, modifier = Modifier.padding(20.dp)) }
    }
    message?.let { (title, text) ->
        UDialog({ message = null }, title) {
            Text(text, style = Ty.row, color = C.body, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) { Spacer(Modifier.weight(1f)); TextButtonU("OK", { message = null }) }
        }
    }
}

@Composable
private fun BackupRow(title: String, icon: ImageVector, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = Ty.row, color = C.fg, modifier = Modifier.weight(1f))
            Icon(icon, null, tint = C.faint, modifier = Modifier.size(14.dp))
        }
        HDivider()
    }
}
