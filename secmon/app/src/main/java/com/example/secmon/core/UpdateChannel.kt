package com.example.secmon.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Checks the project's GitHub Releases feed for a newer build. Installing always needs your tap. */
object UpdateChannel {
    data class Info(val tag: String, val url: String, val notes: String)

    private const val FEED = "https://api.github.com/repos/crookiepoo-jpg/Secmon/releases/latest"
    val available = MutableStateFlow<Info?>(null)
    val lastResult = MutableStateFlow("not checked yet")

    fun current(ctx: Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "0"

    private fun parts(v: String) = v.removePrefix("v").split('.', '-').map { it.toIntOrNull() ?: 0 }

    fun isNewer(a: String, b: String): Boolean {
        val x = parts(a)
        val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val p = x.getOrElse(i) { 0 }
            val q = y.getOrElse(i) { 0 }
            if (p != q) return p > q
        }
        return false
    }

    fun check(ctx: Context) {
        val cur = current(ctx)
        thread(isDaemon = true) {
            try {
                val c = URL(FEED).openConnection() as HttpURLConnection
                c.connectTimeout = 10_000
                c.readTimeout = 10_000
                c.setRequestProperty("Accept", "application/vnd.github+json")
                c.setRequestProperty("User-Agent", "SecMon-update-check")
                val code = c.responseCode
                if (code != 200) {
                    c.disconnect()
                    lastResult.value = if (code == 404) "no releases published yet (or the repository is private)" else "release feed answered $code"
                    DebugLog.d("update", lastResult.value)
                    return@thread
                }
                val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                c.disconnect()
                val tag = j.optString("tag_name", "")
                val url = j.optString("html_url", "")
                if (tag.isNotEmpty() && isNewer(tag, cur)) {
                    available.value = Info(tag, url, j.optString("body", "").take(400))
                    lastResult.value = "update available: $tag (you have $cur)"
                } else {
                    available.value = null
                    lastResult.value = "up to date ($cur)"
                }
                DebugLog.d("update", lastResult.value)
            } catch (e: Exception) {
                lastResult.value = "update check failed: ${e.message}"
                DebugLog.w("update", lastResult.value)
            }
        }
    }
}
