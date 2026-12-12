package com.example.secmon.core

import android.content.Context
import android.content.SharedPreferences
import com.example.secmon.model.Connection
import com.example.secmon.model.Source
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

fun fmtTime(t: Long): String =
    java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date(t))

/** Single source of truth for every connection: network, BLE, NFC, sensors, apps and shell sessions. */
class SessionManager {
    private val _connections = MutableStateFlow<List<Connection>>(emptyList())
    val connections: StateFlow<List<Connection>> = _connections

    private val blocked = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    val endListeners = java.util.concurrent.CopyOnWriteArrayList<(String) -> Unit>()

    private var prefs: SharedPreferences? = null
    private val trusted = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** Loads approvals saved by earlier sessions. Call once at startup, before anything is opened. */
    fun attach(ctx: Context) {
        prefs = ctx.getSharedPreferences("approved_peers", Context.MODE_PRIVATE)
        trusted.addAll(prefs?.getStringSet("keys", emptySet()).orEmpty())
    }

    private fun keyOf(c: Connection) = "${c.source.name}|${c.peer}"
    private fun saveTrusted() { prefs?.edit()?.putStringSet("keys", HashSet(trusted))?.apply() }
    fun isTrusted(c: Connection) = keyOf(c) in trusted
    /** The stable identity an approval is stored under: source and peer name. */
    fun keyFor(c: Connection) = keyOf(c)
    fun isTrustedKey(k: String) = k in trusted
    /** Takes back an approval for a device that is not currently live (used by the network map). */
    fun forgetKey(k: String) {
        trusted.remove(k); saveTrusted()
        _connections.update { l -> l.map { if (keyOf(it) == k) it.copy(approved = false, accessCount = 0) else it } }
    }
    fun trustedCount() = trusted.size

    /** Takes back an approval, here and in saved memory. */
    fun forget(id: String) {
        val c = get(id) ?: return
        trusted.remove(keyOf(c)); saveTrusted()
        update(id) { it.copy(approved = false, accessCount = 0) }
    }

    private fun update(id: String, f: (Connection) -> Connection) {
        _connections.update { list -> list.map { if (it.id == id) f(it) else it } }
    }

    fun get(id: String): Connection? = _connections.value.firstOrNull { it.id == id }

    fun findActive(source: Source, peer: String): Connection? =
        _connections.value.firstOrNull { it.source == source && it.peer == peer && it.endedAt == null }

    fun isBlocked(peer: String) = peer in blocked

    fun open(
        source: Source,
        peer: String,
        flagReason: String? = null,
        details: Map<String, String> = emptyMap()
    ): String {
        var c = Connection(UUID.randomUUID().toString().take(8), source, peer, flagReason = flagReason, details = details)
        // Previously approved: it comes back approved, even if something about it looks off now. The flag stays visible.
        if (keyOf(c) in trusted) {
            c = c.copy(approved = true, accessCount = 1, details = details + ("memory" to "approved in an earlier session"))
        }
        _connections.update { list ->
            val all = list + c
            if (all.size <= 600) all else {
                var drop = all.size - 600
                all.filter { if (drop > 0 && it.endedAt != null) { drop--; false } else true }
            }
        }
        return c.id
    }

    fun touch(id: String, extra: Map<String, String> = emptyMap()) = update(id) {
        it.copy(lastSeen = System.currentTimeMillis(), details = if (extra.isEmpty()) it.details else it.details + extra)
    }

    fun approve(id: String) {
        val c = get(id) ?: return
        trusted.add(keyOf(c)); saveTrusted()
        update(id) { it.copy(approved = true, accessCount = maxOf(it.accessCount, 1)) }
    }
    fun recordAccess(id: String) = update(id) { it.copy(accessCount = it.accessCount + 1) }
    fun flag(id: String, reason: String) = update(id) { if (it.flagReason == null) it.copy(flagReason = reason) else it }

    fun end(id: String) {
        val was = get(id) ?: return
        if (was.endedAt != null) return
        update(id) { it.copy(endedAt = System.currentTimeMillis()) }
        endListeners.forEach { it(id) }
    }

    /** Ignore this peer from now on and end its current connection. Observed signals can only be muted, not cut. */
    fun block(id: String) {
        val c = get(id) ?: return
        blocked.add(c.peer)
        end(id)
    }

    fun endStale(source: Source, olderThanMs: Long) {
        val cutoff = System.currentTimeMillis() - olderThanMs
        _connections.value.filter { it.source == source && it.endedAt == null && it.lastSeen < cutoff }
            .forEach { end(it.id) }
    }

    fun endMissing(source: Source, keepPeers: Set<String>) {
        _connections.value.filter { it.source == source && it.endedAt == null && it.peer !in keepPeers }
            .forEach { end(it.id) }
    }
}
