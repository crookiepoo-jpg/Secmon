package com.example.secmon.detect

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.example.secmon.core.DebugLog
import com.example.secmon.core.SessionManager
import com.example.secmon.model.Source
import kotlinx.coroutines.flow.MutableStateFlow
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.TreeSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max

/**
 * Finds the other devices on the Wi-Fi network and says what each probably is.
 * Accuracy comes from combining independent evidence: a TCP port that is open or actively refused proves a host
 * is alive, SSDP and mDNS replies identify it, a slower retry catches sleeping phones, and reverse DNS adds a name.
 * All sockets are bound to the Wi-Fi network itself so the sniffer VPN cannot hide or distort anything.
 */
object LanScanner {
    class Device(val ip: String) {
        val via = TreeSet<String>()
        var rtt = Int.MAX_VALUE
        var name = ""
        val ports = TreeSet<Int>()
        val services = TreeSet<String>()
        var server = ""
        var title = ""
        var role = ""
        var risk = ""
        var gateway = false
        var self = false
        var isNew = false

        @Synchronized fun see(v: String, ms: Int = Int.MAX_VALUE) { via.add(v); if (ms < rtt) rtt = ms }
        @Synchronized fun open(p: Int, ms: Int) { ports.add(p); via.add("tcp-open"); if (ms < rtt) rtt = ms }
        @Synchronized fun alive() = via.any { it != "rdns" }

        /** 0 to 100: how many independent kinds of evidence agree this device exists. */
        @Synchronized fun confidence(): Int {
            var c = 0
            if (via.any { it.startsWith("tcp") || it == "retry" }) c += 45
            if ("ssdp" in via) c += 25
            if ("mdns" in via) c += 25
            if ("rdns" in via) c += 5
            return c.coerceAtMost(100)
        }
    }

    val progress = MutableStateFlow("")
    val running = MutableStateFlow(false)
    @Volatile var last: List<Device> = emptyList()
    @Volatile var lastSummary = "no scan yet"

    private enum class R { OPEN, REFUSED, NONE }

    private val QUICK = intArrayOf(1, 443, 80, 22, 445, 53, 62078)
    private val DEEP = intArrayOf(139, 23, 554, 5555, 8060, 6466, 6467, 8008, 8009, 8080, 9100, 631, 7547, 3389, 5900, 32400)
    private val MDNS_TYPES = listOf(
        "_services._dns-sd._udp", "_http._tcp", "_ipp._tcp", "_airplay._tcp", "_raop._tcp", "_googlecast._tcp",
        "_hap._tcp", "_smb._tcp", "_workstation._tcp", "_spotify-connect._tcp", "_printer._tcp"
    )

    fun scan(ctx: Context, sessions: SessionManager): List<Device> {
        if (!running.compareAndSet(false, true)) return last
        return try {
            doScan(ctx.applicationContext, sessions)
        } catch (e: Exception) {
            progress.value = "LAN scan failed: ${e.message}"
            DebugLog.e("lan", "scan failed", e)
            last
        } finally {
            running.value = false
        }
    }

    private fun toInt(b: ByteArray) = ((b[0].toInt() and 0xff) shl 24) or ((b[1].toInt() and 0xff) shl 16) or
        ((b[2].toInt() and 0xff) shl 8) or (b[3].toInt() and 0xff)

    private fun ipOf(v: Int) = "${(v ushr 24) and 0xff}.${(v ushr 16) and 0xff}.${(v ushr 8) and 0xff}.${v and 0xff}"

    private fun doScan(ctx: Context, sessions: SessionManager): List<Device> {
        val t0 = System.currentTimeMillis()
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val net = cm.allNetworks.firstOrNull { n ->
            val c = cm.getNetworkCapabilities(n)
            c != null && !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        }
        if (net == null) {
            progress.value = "No Wi-Fi or Ethernet network to scan."
            return emptyList()
        }
        val lp = cm.getLinkProperties(net)
        val la = lp?.linkAddresses?.firstOrNull { it.address is Inet4Address }
        if (lp == null || la == null) {
            progress.value = "This network has no IPv4 address."
            return emptyList()
        }
        val selfInt = toInt(la.address.address)
        val prefix = max(la.prefixLength, 22)
        val mask = -1 shl (32 - prefix)
        val base = selfInt and mask
        val total = 1 shl (32 - prefix)
        val gw = lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
        val dnsIps = lp.dnsServers.mapNotNull { (it as? Inet4Address)?.hostAddress }

        val devs = ConcurrentHashMap<String, Device>()
        fun dev(ip: String) = devs.getOrPut(ip) { Device(ip) }
        val selfIp = ipOf(selfInt)
        val hosts = (1 until total - 1).map { ipOf(base + it) }.filter { it != selfIp }
        val pool = Executors.newFixedThreadPool(32)

        // 1. discovery runs alongside the sweep
        progress.value = "LAN 1/5: listening for SSDP and mDNS while sweeping ${hosts.size} hosts"
        val disc = Thread { runCatching { discover(net, ::dev) } }.also { it.start() }

        // 2. TCP sweep: open or refused both prove the host is alive
        val done = AtomicInteger(0)
        for (ip in hosts) pool.execute {
            val d = dev(ip)
            for (p in QUICK) {
                val (r, ms) = probe(net, ip, p, 250)
                when (r) {
                    R.OPEN -> d.open(p, ms)
                    R.REFUSED -> d.see("tcp-refused", ms)
                    R.NONE -> {}
                }
            }
            val n = done.incrementAndGet()
            if (n % 20 == 0) progress.value = "LAN 2/5: swept $n of ${hosts.size} hosts, ${devs.values.count { it.alive() }} alive"
        }
        pool.shutdown()
        pool.awaitTermination(90, TimeUnit.SECONDS)

        // 3. slower retry for silent hosts: phones asleep on Wi-Fi power save answer late
        val silent = hosts.filter { devs[it]?.alive() != true }
        progress.value = "LAN 3/5: retrying ${silent.size} silent hosts (sleeping phones answer slowly)"
        val pool2 = Executors.newFixedThreadPool(32)
        for (ip in silent) pool2.execute {
            val (r, ms) = probe(net, ip, 1, 800)
            if (r != R.NONE) dev(ip).see("retry", ms)
        }
        pool2.shutdown()
        pool2.awaitTermination(60, TimeUnit.SECONDS)
        disc.join(4000)

        // 4. fingerprint what is alive
        val alive = devs.values.filter { it.alive() }
        progress.value = "LAN 4/5: identifying ${alive.size} devices"
        val pool3 = Executors.newFixedThreadPool(16)
        for (d in alive) pool3.execute {
            for (p in DEEP) {
                val (r, ms) = probe(net, d.ip, p, 350)
                if (r == R.OPEN) d.open(p, ms) else if (r == R.REFUSED) d.see("tcp-refused", ms)
            }
            for (p in intArrayOf(80, 8080, 8008)) if (p in d.ports) httpBanner(net, d, p)
            reverseName(d)
        }
        pool3.shutdown()
        pool3.awaitTermination(60, TimeUnit.SECONDS)

        // 5. classify, compare with what was seen on this network before
        progress.value = "LAN 5/5: comparing with remembered devices"
        val me = dev(selfIp).also { it.self = true; it.see("self") }
        for (d in alive + me) {
            d.gateway = d.ip == gw
            classify(d)
        }
        dnsIps.forEach { ip -> devs[ip]?.let { if (it.role == "unidentified device") it.role = "DNS server" } }
        val result = (alive + me).distinctBy { it.ip }.sortedBy { toInt(InetAddress.getByName(it.ip).address).toLong() and 0xffffffffL }

        val prefs = ctx.getSharedPreferences("lan_baseline", Context.MODE_PRIVATE)
        val bkey = "gw_${gw ?: "none"}"
        val known = prefs.getStringSet(bkey, null)
        for (d in result) {
            val id = d.name.ifEmpty { d.ip }
            d.isNew = known != null && id !in known && !d.self && !d.gateway
        }
        prefs.edit().putStringSet(bkey, result.map { it.name.ifEmpty { it.ip } }.toSet() + (known ?: emptySet())).apply()

        // Every other device becomes a LAN connection, so it can be approved once and stay approved.
        // The peer name is the device's name when it has one, so approval survives a changed IP address.
        val livePeers = HashSet<String>()
        for (d in result) {
            if (d.self) continue
            val reason = when {
                d.risk.isNotEmpty() -> d.risk.trim()
                d.isNew -> "new device on this network"
                else -> null
            }
            val peer = "LAN ${d.name.ifEmpty { d.ip }}"
            livePeers.add(peer)
            val info = mapOf(
                "ip" to d.ip, "role" to d.role, "open ports" to d.ports.joinToString(),
                "evidence" to d.via.joinToString(), "confidence" to "${d.confidence()}%",
                "gateway" to d.gateway.toString(), "reply ms" to (if (d.rtt == Int.MAX_VALUE) "" else d.rtt.toString())
            )
            val existing = sessions.findActive(Source.LAN, peer)
            if (existing == null) sessions.open(Source.LAN, peer, flagReason = reason, details = info)
            else {
                sessions.touch(existing.id, info)
                if (reason != null) sessions.flag(existing.id, reason)
            }
        }
        if (result.size > 1) {
            sessions.connections.value
                .filter { it.source == Source.LAN && it.endedAt == null && it.peer !in livePeers }
                .forEach { sessions.end(it.id) }
        }

        last = result
        val secs = (System.currentTimeMillis() - t0) / 1000.0
        lastSummary = "${ipOf(base)}/$prefix: ${result.count { !it.self }} other devices alive, ${hosts.size} probed, %.1f s".format(secs)
        DebugLog.d("lan", lastSummary)
        progress.value = lastSummary
        return result
    }

    private fun probe(net: Network, ip: String, port: Int, timeoutMs: Int): Pair<R, Int> {
        val s = try { net.socketFactory.createSocket() } catch (e: Exception) { return R.NONE to 0 }
        val t0 = System.nanoTime()
        return try {
            s.connect(InetSocketAddress(ip, port), timeoutMs)
            R.OPEN to ((System.nanoTime() - t0) / 1_000_000).toInt()
        } catch (e: SocketTimeoutException) {
            R.NONE to 0
        } catch (e: java.net.ConnectException) {
            val ms = ((System.nanoTime() - t0) / 1_000_000).toInt()
            if (e.message.orEmpty().contains("refused", true)) R.REFUSED to ms else R.NONE to 0
        } catch (e: Exception) {
            R.NONE to 0
        } finally {
            runCatching { s.close() }
        }
    }

    private fun httpBanner(net: Network, d: Device, port: Int) {
        val s = try { net.socketFactory.createSocket() } catch (e: Exception) { return }
        try {
            s.connect(InetSocketAddress(d.ip, port), 600)
            s.soTimeout = 800
            s.getOutputStream().write("GET / HTTP/1.0\r\nHost: ${d.ip}\r\nUser-Agent: SecMon\r\n\r\n".toByteArray())
            val buf = ByteArray(2048)
            val n = s.getInputStream().read(buf)
            if (n > 0) {
                val text = String(buf, 0, n, Charsets.ISO_8859_1)
                Regex("(?im)^server:\\s*(.+)$").find(text)?.let { d.server = it.groupValues[1].trim().take(40) }
                Regex("(?is)<title>(.*?)</title>").find(text)?.let { d.title = it.groupValues[1].trim().replace(Regex("\\s+"), " ").take(40) }
            }
        } catch (e: Exception) {
        } finally {
            runCatching { s.close() }
        }
    }

    private fun reverseName(d: Device) {
        val ex = Executors.newSingleThreadExecutor()
        try {
            val f = ex.submit<String> { InetAddress.getByName(d.ip).canonicalHostName }
            val n = f.get(1200, TimeUnit.MILLISECONDS)
            if (n != null && n != d.ip) {
                if (d.name.isEmpty()) d.name = n.substringBefore('.')
                d.see("rdns")
            }
        } catch (e: Exception) {
        } finally {
            ex.shutdownNow()
        }
    }

    private fun classify(d: Device) {
        val p = d.ports
        val sv = d.services.joinToString(" ").lowercase()
        d.role = when {
            d.self -> "this phone"
            d.gateway -> "router / gateway"
            9100 in p || 631 in p || "ipp" in sv || "printer" in sv -> "printer"
            554 in p -> "camera or recorder (RTSP)"
            8060 in p -> "Roku or Roku TV"
            6466 in p || 6467 in p || "androidtvremote" in sv -> "Android TV / Google TV"
            8008 in p || 8009 in p || "googlecast" in sv -> "Chromecast / Google TV"
            62078 in p -> "Apple iPhone or iPad"
            "airplay" in sv || "raop" in sv -> "Apple TV / AirPlay device"
            3389 in p -> "Windows PC (remote desktop)"
            445 in p || 139 in p -> "file-sharing host (SMB)"
            22 in p -> "SSH host (Linux, Mac or NAS)"
            d.server.isNotEmpty() -> "web device (${d.server.take(24)})"
            else -> "unidentified device"
        }
        val r = StringBuilder()
        if (5555 in p) r.append("ADB over the network is open: anyone on this Wi-Fi can control it. ")
        if (23 in p) r.append("Telnet is open (unencrypted login). ")
        if (7547 in p && !d.gateway) r.append("Router-management port 7547 is open on a non-router. ")
        if (3389 in p || 5900 in p) r.append("Remote desktop port is open. ")
        d.risk = r.toString()
    }

    // ---------------- SSDP and mDNS (replies come back unicast, so no multicast lock is needed) ----------------
    private fun discover(net: Network, dev: (String) -> Device) {
        val ds = DatagramSocket()
        try {
            runCatching { net.bindSocket(ds) }
            ds.soTimeout = 300
            val ssdp = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: ssdp:all\r\n\r\n").toByteArray()
            val mdns = mdnsQuery()
            fun sendBoth() {
                runCatching { ds.send(DatagramPacket(ssdp, ssdp.size, InetAddress.getByName("239.255.255.250"), 1900)) }
                runCatching { ds.send(DatagramPacket(mdns, mdns.size, InetAddress.getByName("224.0.0.251"), 5353)) }
            }
            sendBoth()
            val end = System.currentTimeMillis() + 4500
            var resent = false
            val buf = ByteArray(4096)
            while (System.currentTimeMillis() < end) {
                if (!resent && System.currentTimeMillis() > end - 3200) { sendBoth(); resent = true }
                try {
                    val pk = DatagramPacket(buf, buf.size)
                    ds.receive(pk)
                    val src = pk.address.hostAddress ?: continue
                    if (pk.port == 1900) {
                        val text = String(pk.data, 0, pk.length, Charsets.ISO_8859_1)
                        val d = dev(src)
                        d.see("ssdp")
                        Regex("(?im)^server:\\s*(.+)$").find(text)?.let { if (d.server.isEmpty()) d.server = it.groupValues[1].trim().take(40) }
                    } else if (pk.port == 5353) {
                        parseMdns(pk.data, pk.length, dev(src))
                    }
                } catch (e: SocketTimeoutException) {
                }
            }
        } finally {
            ds.close()
        }
    }

    private fun mdnsQuery(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(byteArrayOf(0, 0, 0, 0, 0, MDNS_TYPES.size.toByte(), 0, 0, 0, 0, 0, 0))
        for (t in MDNS_TYPES) {
            for (label in (t + ".local").split('.')) {
                out.write(label.length)
                out.write(label.toByteArray())
            }
            out.write(0)
            out.write(byteArrayOf(0, 12, 0, 1))
        }
        return out.toByteArray()
    }

    private fun parseMdns(b: ByteArray, len: Int, d: Device) {
        fun u16(i: Int) = ((b[i].toInt() and 0xff) shl 8) or (b[i + 1].toInt() and 0xff)
        fun name(start: Int): Pair<String, Int> {
            val sb = StringBuilder()
            var i = start
            var next = -1
            var jumps = 0
            while (i < len) {
                val l = b[i].toInt() and 0xff
                if (l == 0) { i++; break }
                if ((l and 0xC0) == 0xC0) {
                    if (i + 1 >= len) break
                    if (next < 0) next = i + 2
                    i = ((l and 0x3F) shl 8) or (b[i + 1].toInt() and 0xff)
                    if (++jumps > 10) break
                    continue
                }
                if (i + 1 + l > len) break
                sb.append(String(b, i + 1, l, Charsets.UTF_8)).append('.')
                i += 1 + l
            }
            return sb.toString().trimEnd('.') to (if (next >= 0) next else i)
        }
        if (len < 12) return
        val qd = u16(4)
        val an = u16(6) + u16(8) + u16(10)
        var o = 12
        repeat(qd) { o = name(o).second + 4 }
        d.see("mdns")
        repeat(an) {
            if (o >= len) return
            val (nm, n) = name(o)
            o = n
            if (o + 10 > len) return
            val type = u16(o)
            val rdlen = u16(o + 8)
            val rd = o + 10
            o = rd + rdlen
            if (o > len) return
            if (type == 12) {
                val target = name(rd).first
                val svc = nm.removeSuffix(".local")
                if (svc.startsWith("_services")) {
                    d.services.add(target.removeSuffix(".local").removePrefix("_").substringBefore("."))
                } else {
                    val inst = target.removeSuffix(".local").substringBefore("._")
                    val kind = svc.removePrefix("_").substringBefore(".")
                    if (inst.isNotEmpty()) {
                        d.services.add("$inst [$kind]")
                        if (d.name.isEmpty()) d.name = inst
                    }
                }
            } else if (type == 1 && d.name.isEmpty() && nm.endsWith(".local")) {
                d.name = nm.removeSuffix(".local")
            }
        }
    }

    fun render(list: List<Device>): String {
        if (list.isEmpty()) return progress.value.ifEmpty { "No devices found." }
        val sb = StringBuilder("LAN: $lastSummary\n")
        for (d in list) {
            sb.append("\n${d.ip}  ${d.role}")
            if (d.name.isNotEmpty()) sb.append("  \"${d.name}\"")
            if (d.isNew) sb.append("  [NEW]")
            sb.append("\n  ")
            if (d.self) sb.append("this phone")
            else sb.append("confidence ${d.confidence()}%")
            if (d.rtt != Int.MAX_VALUE && !d.self) sb.append("  rtt ${d.rtt} ms")
            if (d.ports.isNotEmpty()) sb.append("  ports ${d.ports.joinToString(",")}")
            sb.append("\n")
            if (!d.self) sb.append("  seen by: ${d.via.joinToString(", ")}\n")
            if (d.server.isNotEmpty() || d.title.isNotEmpty()) sb.append("  web: ${listOf(d.server, d.title).filter { it.isNotEmpty() }.joinToString(" | ")}\n")
            if (d.services.isNotEmpty()) sb.append("  services: ${d.services.take(4).joinToString("; ")}\n")
            if (d.risk.isNotEmpty()) sb.append("  ! ${d.risk.trim()}\n")
        }
        return sb.toString().trimEnd()
    }
}
