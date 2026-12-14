package com.example.unutma.util

import android.util.Log
import kotlinx.coroutines.CancellationException

/** The tag every Unutma log line uses. Read them with `adb logcat -s Unutma`. */
const val LOG_TAG = "Unutma"

/** Writes a problem to the phone's log instead of hiding it, so a failure can be traced later. */
fun logWarn(what: String, e: Throwable? = null) {
    Log.w(LOG_TAG, what, e)
}

/** Runs [block]; if it throws, logs [what] with the error and returns null. Cancelling a coroutine still works. */
inline fun <T> tryOrLog(what: String, block: () -> T): T? =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logWarn(what, e)
        null
    }
