package com.example.secmon.core

import com.example.secmon.model.Connection
import com.example.secmon.model.Source
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/** Single source of truth for every connection: network, BLE, NFC and shell sessions. */
class SessionManager {
    private val _connections = MutableStateFlow<List<Connection>>(emptyList())
    val connections: StateFlow<List<Connection>> = _connections

    private fun update(id: String, f: (Connection) -> Connection) =
        _connections.value.let { list -> _connections.value = list.map { if (it.id == id) f(it) else it } }

    fun open(source: Source, peer: String, flagReason: String? = null): String {
        val c = Connection(UUID.randomUUID().toString().take(8), source, peer, flagReason = flagReason)
        _connections.value = _connections.value + c
        return c.id
    }
    fun approve(id: String) = update(id) { it.copy(approved = true) }
    fun recordAccess(id: String) = update(id) { it.copy(accessCount = it.accessCount + 1) }
    fun flag(id: String, reason: String) = update(id) { it.copy(flagReason = reason) }
    fun end(id: String) = update(id) { if (it.endedAt == null) it.copy(endedAt = System.currentTimeMillis()) else it }
}
