package com.example.secmon.core

import android.content.Context
import com.example.secmon.AppGraph
import com.example.secmon.detect.LanScanner
import kotlinx.coroutines.flow.MutableStateFlow

/** One number for "how safe is this phone right now", with the reasons that cost points. */
object Score {
    data class Item(val text: String, val points: Int)
    data class Result(val score: Int, val label: String, val level: Int, val items: List<Item>, val at: Long)

    val state = MutableStateFlow<Result?>(null)
    val busy = MutableStateFlow(false)

    /** Recomputes in the background; safe to call often. */
    fun refresh(ctx: Context) {
        if (!busy.compareAndSet(false, true)) return
        val app = ctx.applicationContext
        Thread {
            try {
                state.value = compute(app)
            } catch (e: Throwable) {
                Guard.record("score", e)
            } finally {
                busy.value = false
            }
        }.also { it.isDaemon = true }.start()
    }

    fun compute(ctx: Context): Result {
        val items = ArrayList<Item>()
        val used = HashMap<String, Int>()
        // each category has a cap so one noisy area cannot zero the score
        fun cost(cat: String, cap: Int, text: String, pts: Int) {
            val so = used[cat] ?: 0
            val take = minOf(pts, cap - so)
            if (take <= 0) return
            used[cat] = so + take
            items.add(Item(text, -take))
        }
        val patchAccepted = AppGraph.sessions.connections.value.any {
            it.peer == "patch_older_than_180d" && it.approved
        }
        for (c in SelfTest.run(ctx, false)) {
            if (patchAccepted && c.area == "system" && c.name == "security patch") continue
            when (c.s) {
                SelfTest.S.FAIL -> cost("fail", 36, "${c.area}: ${c.name} failed", 12)
                SelfTest.S.WARN -> cost("warn", 16, "${c.area}: ${c.name}", 4)
                else -> {}
            }
        }
        for (c in AppGraph.sessions.connections.value) {
            if (c.endedAt != null || c.source == com.example.secmon.model.Source.LAN) continue
            if (c.approved) continue
            if (c.flagged) cost("threat", 30, "Flagged: ${c.peer.take(32)}", 10)
            else if (!c.approved) cost("review", 10, "Unreviewed ${c.source.name.lowercase()}: ${c.peer.take(28)}", 2)
        }
        for (d in LanScanner.last) {
            if (d.self) continue
            if (AppGraph.sessions.connections.value.any { it.approved && it.source == com.example.secmon.model.Source.LAN && it.details["ip"] == d.ip }) continue
            if (d.risk.isNotEmpty()) cost("lan", 18, "Risky device ${d.ip}", 6)
            else if (d.isNew) cost("new", 9, "New device ${d.ip}", 3)
        }
        val n = AppGraph.netWatch.state.value
        if (n.verdict.contains("NEW gateway")) cost("net", 15, "Unknown router on this Wi-Fi", 10)
        if (n.kind != "NONE" && !n.validated) cost("net", 15, "Network has no verified internet", 5)
        val total = (100 + items.sumOf { it.points }).coerceIn(0, 100)
        val (label, level) = when {
            total >= 90 -> "Secure" to 0
            total >= 75 -> "Good" to 1
            total >= 55 -> "Needs attention" to 2
            else -> "At risk" to 3
        }
        return Result(total, label, level, items.sortedBy { it.points }, System.currentTimeMillis())
    }
}
