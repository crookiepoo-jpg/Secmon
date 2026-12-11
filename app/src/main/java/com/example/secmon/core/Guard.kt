package com.example.secmon.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps one failing feature from taking the app down. A crash on a background thread is written to crash.log and
 * that thread ends; the app keeps running. A crash on the main thread is written first, then passed on as usual.
 */
object Guard {
    val crashes = MutableStateFlow(0)
    private var file: File? = null
    private var prev: Thread.UncaughtExceptionHandler? = null

    fun install(ctx: Context) {
        if (file != null) return
        val f = File(ctx.applicationContext.filesDir, "crash.log")
        file = f
        crashes.value = recent().size
        prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            record(t.name, e)
            if (t.name == "main") prev?.uncaughtException(t, e)
        }
    }

    private fun stamp() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

    fun record(where: String, e: Throwable) {
        try {
            val sw = StringWriter()
            e.printStackTrace(PrintWriter(sw))
            val f = file ?: return
            val keep = if (f.exists() && f.length() > 48_000) f.readText().takeLast(24_000) else if (f.exists()) f.readText() else ""
            f.writeText(keep + "\n=== ${stamp()} thread=$where ${e.javaClass.simpleName}: ${e.message}\n" + sw.toString().take(3000))
            crashes.value = crashes.value + 1
            DebugLog.d("guard", "$where: ${e.javaClass.simpleName} ${e.message}")
        } catch (_: Throwable) {
        }
    }

    /** Headers of crashes in the log, newest last. */
    fun recent(): List<String> = try {
        file?.takeIf { it.exists() }?.readLines()?.filter { it.startsWith("=== ") } ?: emptyList()
    } catch (_: Throwable) {
        emptyList()
    }

    fun readLog(): String = try {
        file?.takeIf { it.exists() }?.readText()?.takeLast(6000) ?: "no crashes recorded"
    } catch (_: Throwable) {
        "crash log unreadable"
    }

    fun clear() {
        runCatching { file?.delete() }
        crashes.value = 0
    }

    /** Runs a block; a failure is logged and the default is returned. */
    fun <T> safe(tag: String, default: T, block: () -> T): T = try {
        block()
    } catch (e: Throwable) {
        record(tag, e)
        default
    }
}
