package com.example.secmon.model

enum class Source { VPN_FLOW, BLE, NFC, WIFI, ADB, TERMUX, SHIZUKU, ROOT, IN_APP, SENSOR, APP, NET, LAN }
enum class ConnState { ACTIVE_UNASSESSED, APPROVED_ACCESSED, ENDED }
enum class Tier { NORMAL, SPECIAL, SHIZUKU, ROOT }

data class Connection(
    val id: String,
    val source: Source,
    val peer: String,
    val startedAt: Long = System.currentTimeMillis(),
    val endedAt: Long? = null,
    val approved: Boolean = false,
    val accessCount: Int = 0,
    val flagReason: String? = null,
    val lastSeen: Long = startedAt,
    val details: Map<String, String> = emptyMap()
) {
    val flagged get() = flagReason != null
    val state: ConnState
        get() = when {
            endedAt != null -> ConnState.ENDED
            approved && accessCount > 0 -> ConnState.APPROVED_ACCESSED
            else -> ConnState.ACTIVE_UNASSESSED
        }
}
