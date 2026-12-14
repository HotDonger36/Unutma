package com.example.unutma.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.util.LruCache
import com.example.unutma.util.logWarn
import com.example.unutma.util.tryOrLog
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID

/** The app's own folders for note pictures and voice notes (under filesDir), and copying files into them. */
object AppFiles {
    const val IMAGES = "images"
    const val AUDIO = "audio"

    fun dir(ctx: Context, name: String): File = File(ctx.filesDir, name).apply { mkdirs() }

    /** A new, unused file in [dirName] with the extension [ext]. */
    fun newFile(ctx: Context, dirName: String, ext: String): File = File(dir(ctx, dirName), UUID.randomUUID().toString() + "." + ext)

    /** Copies [src] (from a backup or a Google Keep export) into [dirName] under a new name; returns the copy. */
    fun copyIn(ctx: Context, src: File, dirName: String): File {
        val ext = src.extension.ifBlank { if (dirName == AUDIO) "m4a" else "jpg" }
        return newFile(ctx, dirName, ext).also { src.copyTo(it, overwrite = true) }
    }

    /** How long a voice file plays, in ms (0 if it can't be read). */
    fun audioDuration(f: File): Long {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(f.absolutePath)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: Exception) {
            logWarn("Couldn't read the length of ${f.name}", e)
            0L
        } finally {
            r.release()
        }
    }
}

/** Pictures in notes are copied into the app's own storage, so they survive the original being deleted. */
object Images {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** How far a photo has to be turned to stand the right way up (from its EXIF data). */
    private fun rotationOf(open: () -> InputStream?): Float = tryOrLog("Couldn't read a photo's orientation") {
        open()?.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }
    } ?: 0f

    private fun rotated(bmp: Bitmap, degrees: Float): Bitmap =
        if (degrees == 0f) bmp
        else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(degrees) }, true)

    /** The smallest power-of-two step that keeps the picture at least [maxSide] wide/high. */
    private fun sampleFor(width: Int, height: Int, maxSide: Int): Int {
        var sample = 1
        while (width / (sample * 2) >= maxSide || height / (sample * 2) >= maxSide) sample *= 2
        return sample
    }

    /** Copies a picture the user picked into the app (at most 2048 px, upright, as JPEG). Returns its path. */
    suspend fun import(ctx: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        tryOrLog("Couldn't add a picture") {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0) return@tryOrLog null
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleFor(bounds.outWidth, bounds.outHeight, 2048) }
            val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return@tryOrLog null
            val upright = rotated(bmp, rotationOf { ctx.contentResolver.openInputStream(uri) })
            val f = AppFiles.newFile(ctx, AppFiles.IMAGES, "jpg")
            FileOutputStream(f).use { upright.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            f.absolutePath
        }
    }

    /**
     * Loads a note's picture about [maxWidth] px wide, upright. Pictures added in Unutma are already
     * upright; ones brought in from Google Keep may still need turning.
     */
    suspend fun load(path: String, maxWidth: Int): Bitmap? = withContext(Dispatchers.IO) {
        val width = maxWidth.coerceAtLeast(64)
        val key = "$path@$width"
        cache.get(key)?.let { return@withContext it }
        tryOrLog("Couldn't load a picture") {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0) return@tryOrLog null
            val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sampleOnWidth(bounds.outWidth, width) })
                ?: return@tryOrLog null
            rotated(bmp, rotationOf { File(path).inputStream() }).also { cache.put(key, it) }
        }
    }

    private fun sampleOnWidth(width: Int, maxWidth: Int): Int {
        var sample = 1
        while (width / (sample * 2) >= maxWidth) sample *= 2
        return sample
    }
}

/** Reads the words in a photo (receipts, tickets, whiteboards) with on-device ML Kit. */
object Ocr {
    fun extract(ctx: Context, path: String, done: (String?) -> Unit) {
        val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            client.process(InputImage.fromFilePath(ctx, Uri.fromFile(File(path))))
                .addOnSuccessListener { done(it.text) }
                .addOnFailureListener { e -> logWarn("Text recognition failed", e); done(null) }
                .addOnCompleteListener { client.close() }
        } catch (e: Exception) {
            logWarn("Text recognition couldn't start", e)
            client.close()
            done(null)
        }
    }
}

/** Records voice notes as small AAC files. */
class VoiceRecorder(private val ctx: Context) {
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L

    val isRecording get() = recorder != null

    fun start(): Boolean {
        val f = AppFiles.newFile(ctx, AppFiles.AUDIO, "m4a")
        return try {
            @Suppress("DEPRECATION")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(64_000)
            r.setAudioSamplingRate(44_100)
            r.setOutputFile(f.absolutePath)
            r.prepare()
            r.start()
            recorder = r; file = f; startedAt = System.currentTimeMillis()
            true
        } catch (e: Exception) {
            logWarn("Couldn't start recording", e)
            f.delete(); recorder = null; false
        }
    }

    /** Returns (path, duration) or null if nothing usable was recorded. */
    fun stop(): Pair<String, Long>? {
        val r = recorder ?: return null
        val f = file
        recorder = null
        val duration = System.currentTimeMillis() - startedAt
        return try {
            r.stop()
            if (f != null && duration > 400) f.absolutePath to duration else { f?.delete(); null }
        } catch (e: Exception) {
            // stop() throws when almost nothing was recorded.
            logWarn("Recording stopped without a usable clip", e)
            f?.delete(); null
        } finally {
            r.release()
        }
    }

    fun cancel() {
        val r = recorder ?: return
        recorder = null
        tryOrLog("Couldn't stop the recorder") { r.stop() }
        r.release()
        file?.delete()
    }
}

/** One shared player, so starting a clip stops any other. */
object VoicePlayer {
    private var player: MediaPlayer? = null
    var playingPath: String? = null
        private set

    fun play(path: String, onDone: () -> Unit) {
        stop()
        val p = MediaPlayer()
        try {
            p.setDataSource(path)
            p.setOnCompletionListener { stop(); onDone() }
            p.prepare()
            p.start()
            player = p; playingPath = path
        } catch (e: Exception) {
            logWarn("Couldn't play a voice note", e)
            p.release()
            onDone()
        }
    }

    fun position(): Int = tryOrLog("Couldn't read the playing position") { player?.currentPosition } ?: 0

    fun stop() {
        val p = player ?: return
        player = null; playingPath = null
        tryOrLog("Couldn't stop the player") { p.stop() }
        p.release()
    }
}
