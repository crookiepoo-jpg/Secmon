package com.example.secmon.net

import kotlinx.coroutines.flow.MutableStateFlow

class Pkt(
    val no: Int,
    val time: Long,
    val out: Boolean,
    val l4: String,
    val proto: String,
    val src: String,
    val dst: String,
    val sport: Int,
    val dport: Int,
    val length: Int,
    val info: String,
    val app: String,
    val host: String?,
    val flag: String?,
    val raw: ByteArray
)

object SnifferState {
    val running = MutableStateFlow(false)
    val blockQuic = MutableStateFlow(true)
    val error = MutableStateFlow<String?>(null)
}

/** Ring buffer of the most recent packets. The UI polls `version`, which ticks at most a few times a second. */
object PacketStore {
    const val MAX = 5000
    private val lock = Any()
    private val buf = ArrayDeque<Pkt>()
    private var counter = 0

    @Volatile
    private var dirty = false
    var totalBytes = 0L
        private set
    val version = MutableStateFlow(0)

    fun add(out: Boolean, s: Dissector.Summary, p: Parsed, app: String, raw: ByteArray) {
        synchronized(lock) {
            counter++
            buf.addLast(
                Pkt(counter, System.currentTimeMillis(), out, s.l4, s.proto, p.srcIp, p.dstIp, p.sport, p.dport,
                    raw.size, s.info, app, s.host, s.flag, raw)
            )
            if (buf.size > MAX) buf.removeFirst()
            totalBytes += raw.size
            dirty = true
        }
    }

    fun snapshot(): List<Pkt> = synchronized(lock) { buf.toList() }

    fun clear() {
        synchronized(lock) {
            buf.clear()
            counter = 0
            totalBytes = 0
            dirty = true
        }
        tick()
    }

    fun tick() {
        if (dirty) {
            dirty = false
            version.value = version.value + 1
        }
    }
}

object PacketFilter {
    fun matches(p: Pkt, q: String): Boolean {
        val terms = q.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return terms.all { t ->
            val neg = t.startsWith("!")
            val r = one(p, if (neg) t.substring(1) else t)
            if (neg) !r else r
        }
    }

    private fun one(p: Pkt, t: String): Boolean = when {
        t == "tcp" || t == "udp" || t == "icmp" -> p.l4.equals(t, true)
        t == "dns" || t == "tls" || t == "http" || t == "quic" -> p.proto.equals(t, true)
        t == "flagged" -> p.flag != null
        t == "out" -> p.out
        t == "in" -> !p.out
        t.startsWith("app:") -> p.app.lowercase().contains(t.substring(4))
        t.startsWith("ip:") -> p.src == t.substring(3) || p.dst == t.substring(3)
        t.startsWith("port:") -> t.substring(5).toIntOrNull()?.let { it == p.sport || it == p.dport } == true
        t.startsWith("host:") -> p.host?.lowercase()?.contains(t.substring(5)) == true
        else -> listOf(p.info, p.app, p.src, p.dst, p.host.orEmpty()).any { it.lowercase().contains(t) }
    }
}
