package com.example.secmon.forensic

import android.content.Context
import com.example.secmon.AppGraph
import com.example.secmon.core.Guard
import com.example.secmon.model.Connection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** While a case is open, every connection and every change to it (approved, flagged, ended) is written into the case. */
object Forensics {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var started = false
    private val seen = HashSet<String>()
    private var seenCase: String? = null

    @Synchronized fun start(ctx: Context) {
        if (started) return
        started = true
        CaseStore.init(ctx)
        scope.launch {
            AppGraph.sessions.connections.collect { list ->
                try { ingest(list) } catch (e: Throwable) { Guard.record("forensics", e) }
            }
        }
    }

    @Synchronized private fun ingest(list: List<Connection>) {
        val cid = CaseStore.activeId.value
        if (cid == null) { seen.clear(); seenCase = null; return }
        if (seenCase != cid) { seen.clear(); seenCase = cid }
        for (c in list) {
            val state = if (c.endedAt != null) "ended" else if (c.approved) "approved" else "open"
            val key = "${c.id}:$state:${c.flagged}"
            if (!seen.add(key)) continue
            val detail = buildString {
                append("state=$state")
                if (c.flagReason != null) append("; flag=${c.flagReason}")
                for ((k, v) in c.details.entries.sortedBy { it.key }) append("; $k=$v")
            }
            CaseStore.addEvent(c.source.name.lowercase(), c.peer, detail, key, cid)
        }
    }
}
