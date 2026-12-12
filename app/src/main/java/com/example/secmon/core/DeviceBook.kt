package com.example.secmon.core

import android.content.Context
import com.example.secmon.AppGraph
import com.example.secmon.model.Connection
import com.example.secmon.model.Source
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Remembers every LAN, Bluetooth and Wi-Fi device ever seen, with where it was seen and whether you approved it.
 * Approved devices stay approved across scans and restarts, and show on the network map even while offline.
 */
object DeviceBook {
    data class Entry(
        val key: String, val source: String, val label: String, val ip: String, val role: String, val ports: String,
        val gateway: Boolean, val net: String, val first: Long, val last: Long, val approved: Boolean, val flagged: Boolean, val flag: String
    )

    val entries = MutableStateFlow<List<Entry>>(emptyList())
    private var ctx: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var started = false

    @Synchronized fun start(c: Context) {
        if (started) return
        started = true
        ctx = c.applicationContext
        entries.value = load()
        scope.launch {
            AppGraph.sessions.connections.collect { list ->
                try { ingest(list) } catch (e: Throwable) { Guard.record("devicebook", e) }
            }
        }
    }

    private fun prefs() = ctx!!.getSharedPreferences("devicebook", Context.MODE_PRIVATE)

    private fun load(): List<Entry> = try {
        val a = JSONArray(prefs().getString("json", "[]"))
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Entry(o.getString("key"), o.getString("source"), o.optString("label"), o.optString("ip"), o.optString("role"), o.optString("ports"),
                o.optBoolean("gateway"), o.optString("net"), o.optLong("first"), o.optLong("last"), o.optBoolean("approved"), o.optBoolean("flagged"), o.optString("flag"))
        }
    } catch (_: Throwable) { emptyList() }

    private fun save(l: List<Entry>) {
        val a = JSONArray()
        for (e in l) a.put(JSONObject().apply {
            put("key", e.key); put("source", e.source); put("label", e.label); put("ip", e.ip); put("role", e.role); put("ports", e.ports)
            put("gateway", e.gateway); put("net", e.net); put("first", e.first); put("last", e.last); put("approved", e.approved)
            put("flagged", e.flagged); put("flag", e.flag)
        })
        prefs().edit().putString("json", a.toString()).apply()
    }

    /** Name of the network right now, so the map can show only this network's devices. */
    fun currentNet(): String {
        val n = AppGraph.netWatch.state.value
        return if (n.kind == "NONE") "" else "${n.name}|${n.gateway}"
    }

    @Synchronized private fun ingest(conns: List<Connection>) {
        val net = currentNet()
        val map = LinkedHashMap<String, Entry>()
        for (e in entries.value) map[e.key] = e
        var dirty = false
        for (c in conns) {
            val isLan = c.source == Source.LAN
            val isBle = c.source == Source.BLE
            val isAp = c.source == Source.WIFI && c.details.containsKey("bssid")
            if (!isLan && !isBle && !isAp) continue
            val key = AppGraph.sessions.keyFor(c)
            val old = map[key]
            val approved = c.approved || AppGraph.sessions.isTrusted(c)
            val ip = c.details["ip"] ?: old?.ip ?: ""
            val live = c.endedAt == null
            val flagged = c.flagged
            val changed = old == null || old.approved != approved || old.ip != ip || old.flagged != flagged ||
                (live && c.lastSeen - old.last > 60_000L)
            if (!changed) continue
            map[key] = Entry(
                key, c.source.name, c.peer.removePrefix("LAN "), ip, c.details["role"] ?: old?.role ?: "", c.details["open ports"] ?: old?.ports ?: "",
                c.details["gateway"] == "true" || (old?.gateway ?: false), if (isLan) net else (old?.net ?: ""),
                old?.first ?: c.startedAt, maxOf(c.lastSeen, old?.last ?: 0L), approved, flagged, c.flagReason ?: ""
            )
            dirty = true
        }
        if (!dirty) return
        var out = map.values.toList()
        if (out.size > 500) {
            val keep = out.sortedWith(compareByDescending<Entry> { it.approved }.thenByDescending { it.last }).take(500).map { it.key }.toSet()
            out = out.filter { it.key in keep }
        }
        entries.value = out
        save(out)
    }

    /** Mark an entry approved or not, used when a device is not live. */
    @Synchronized fun setApproved(key: String, v: Boolean) {
        val out = entries.value.map { if (it.key == key) it.copy(approved = v) else it }
        entries.value = out
        save(out)
    }
}
