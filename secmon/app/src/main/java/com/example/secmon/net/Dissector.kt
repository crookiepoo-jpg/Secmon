package com.example.secmon.net

/** Turns raw packets into Wireshark-style protocol names and info lines. */
object Dissector {
    data class Summary(val l4: String, val proto: String, val info: String, val flag: String?, val host: String?)

    private val methods = listOf("GET ", "POST ", "HEAD ", "PUT ", "DELETE ", "OPTIONS ", "PATCH ")

    fun summarize(p: Parsed, dns: MutableMap<String, String>): Summary = when (p.proto) {
        6 -> tcp(p)
        17 -> udp(p, dns)
        1 -> Summary("ICMP", "ICMP", "type ${if (p.len > p.ihl) p.b.u8(p.ihl) else 0} (dropped by SecMon)", null, null)
        else -> Summary("IP", "IP", "protocol ${p.proto}", null, null)
    }

    private fun flagStr(f: Int): String {
        val l = mutableListOf<String>()
        if ((f and 0x02) != 0) l += "SYN"
        if ((f and 0x10) != 0) l += "ACK"
        if ((f and 0x08) != 0) l += "PSH"
        if ((f and 0x01) != 0) l += "FIN"
        if ((f and 0x04) != 0) l += "RST"
        return l.joinToString(", ")
    }

    private fun tlsRecord(t: Int) = when (t) {
        0x14 -> "Change Cipher Spec"
        0x15 -> "Alert"
        0x16 -> "Handshake"
        else -> "Application Data"
    }

    private fun tcp(p: Parsed): Summary {
        var proto = "TCP"
        var info = "${p.sport} → ${p.dport} [${flagStr(p.flags)}] Seq=${p.seq} Ack=${p.ack} Win=${p.win} Len=${p.payLen}"
        var flag: String? = null
        var host: String? = null
        val b = p.b
        val o = p.payOff
        val n = p.payLen
        if (n > 0) {
            val sni = sniOf(b, o, n)
            if (sni != null) {
                proto = "TLS"; host = sni; info = "Client Hello  SNI=$sni"
            } else if (n > 5 && b.u8(o) == 0x16 && b.u8(o + 5) == 0x01) {
                proto = "TLS"; info = "Client Hello (no SNI)"; flag = "TLS without SNI"
            } else if (n > 5 && b.u8(o) in 0x14..0x17 && b.u8(o + 1) == 3) {
                proto = "TLS"; info = "${tlsRecord(b.u8(o))}  Len=$n"
            } else {
                val line = httpLine(b, o, n)
                if (line != null) {
                    proto = "HTTP"
                    info = line
                    flag = if (creds(b, o, n)) "credentials in cleartext HTTP" else "cleartext HTTP"
                }
            }
        }
        return Summary("TCP", proto, info, flag, host)
    }

    private fun udp(p: Parsed, dns: MutableMap<String, String>): Summary {
        val plain = "${p.sport} → ${p.dport} Len=${p.payLen}"
        if ((p.dport == 53 || p.sport == 53) && p.payLen >= 12) {
            dnsSummary(p, dns)?.let { return it }
        }
        if ((p.dport == 443 || p.sport == 443) && p.payLen > 0 && (p.b.u8(p.payOff) and 0x40) != 0) {
            return Summary("UDP", "QUIC", plain, null, null)
        }
        return Summary("UDP", "UDP", plain, null, null)
    }

    // ---- DNS ----
    private fun readName(b: ByteArray, msgStart: Int, start: Int, end: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var p = start
        var next = -1
        var hops = 0
        while (p < end && hops < 20) {
            val l = b.u8(p)
            if (l == 0) { p++; break }
            if ((l and 0xC0) == 0xC0) {
                if (next < 0) next = p + 2
                p = msgStart + (((l and 0x3F) shl 8) or b.u8(p + 1))
                hops++
                continue
            }
            p++
            if (p + l > end) break
            if (sb.isNotEmpty()) sb.append('.')
            sb.append(String(b, p, l, Charsets.US_ASCII))
            p += l
        }
        return Pair(sb.toString(), if (next >= 0) next else p)
    }

    private fun qtype(t: Int) = when (t) {
        1 -> "A"
        28 -> "AAAA"
        5 -> "CNAME"
        15 -> "MX"
        16 -> "TXT"
        65 -> "HTTPS"
        2 -> "NS"
        else -> "type$t"
    }

    fun isPrivate(ip: String): Boolean {
        val p = ip.split('.').mapNotNull { it.toIntOrNull() }
        if (p.size != 4) return false
        return p[0] == 10 || p[0] == 127 || (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31) || (p[0] == 169 && p[1] == 254)
    }

    private fun dnsSummary(p: Parsed, cache: MutableMap<String, String>): Summary? {
        try {
            val b = p.b
            val off = p.payOff
            val end = off + p.payLen
            val flags = b.u16(off + 2)
            val qd = b.u16(off + 4)
            val an = b.u16(off + 6)
            val isResp = (flags and 0x8000) != 0
            var pos = off + 12
            var qname = ""
            var qt = 0
            if (qd > 0) {
                val (n, np) = readName(b, off, pos, end)
                qname = n
                qt = b.u16(np)
                pos = np + 4
            }
            if (!isResp) return Summary("UDP", "DNS", "Query ${qtype(qt)} $qname", null, qname)
            val ips = mutableListOf<String>()
            var i = 0
            while (i < minOf(an, 12) && pos < end) {
                val (_, np) = readName(b, off, pos, end)
                val type = b.u16(np)
                val rdlen = b.u16(np + 8)
                if (type == 1 && rdlen == 4) {
                    val ip = ip4(b, np + 10)
                    ips += ip
                    if (qname.isNotEmpty()) cache[ip] = qname
                }
                pos = np + 10 + rdlen
                i++
            }
            val rcode = flags and 0x0F
            val answer = if (ips.isNotEmpty()) ips.joinToString(", ") else if (rcode == 3) "NXDOMAIN" else "no A records"
            val bad = ips.any { isPrivate(it) } && !qname.endsWith(".local") && !qname.endsWith(".lan") && qname.contains('.')
            return Summary(
                "UDP", "DNS", "Response ${qtype(qt)} $qname → $answer",
                if (bad) "DNS answer points to a private address" else null, qname
            )
        } catch (e: Exception) {
            return null
        }
    }

    // ---- TLS / HTTP ----
    fun sniOf(b: ByteArray, o: Int, n: Int): String? {
        try {
            if (n < 45 || b.u8(o) != 0x16 || b.u8(o + 5) != 0x01) return null
            val end = o + n
            var p = o + 5 + 4 + 2 + 32
            p += 1 + b.u8(p)
            p += 2 + b.u16(p)
            p += 1 + b.u8(p)
            if (p + 2 > end) return null
            val extEnd = minOf(end, p + 2 + b.u16(p))
            p += 2
            while (p + 4 <= extEnd) {
                val type = b.u16(p)
                val l = b.u16(p + 2)
                p += 4
                if (type == 0 && l >= 5) {
                    val nameLen = b.u16(p + 3)
                    return if (p + 5 + nameLen <= end) String(b, p + 5, nameLen, Charsets.US_ASCII) else null
                }
                p += l
            }
        } catch (e: Exception) {
        }
        return null
    }

    fun httpLine(b: ByteArray, o: Int, n: Int): String? {
        if (n < 5) return null
        val head = String(b, o, minOf(n, 90), Charsets.ISO_8859_1)
        val isReq = methods.any { head.startsWith(it) }
        if (!isReq && !head.startsWith("HTTP/1.")) return null
        return head.lineSequence().first().take(80)
    }

    private fun creds(b: ByteArray, o: Int, n: Int): Boolean {
        val s = String(b, o, minOf(n, 1024), Charsets.ISO_8859_1).lowercase()
        return "authorization: basic" in s || "password=" in s || "passwd=" in s
    }
}
