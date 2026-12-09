package com.example.secmon.net

import android.content.Intent
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.ParcelFileDescriptor
import com.example.secmon.AppGraph
import com.example.secmon.core.SessionManager
import com.example.secmon.model.Source
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * Local VPN that sees every IPv4 packet from other apps, records it, and relays it to the real network.
 * Nothing leaves the phone except the relayed traffic itself. IPv6 is not routed through it.
 */
class SnifferVpnService : VpnService(), FlowHost {
    companion object {
        const val ACTION_START = "com.example.secmon.START_CAPTURE"
        const val ACTION_STOP = "com.example.secmon.STOP_CAPTURE"
    }

    override var pool: ExecutorService = Executors.newCachedThreadPool()
    override val sessions: SessionManager get() = AppGraph.sessions

    private var tun: ParcelFileDescriptor? = null
    private var out: FileOutputStream? = null
    @Volatile private var running = false
    private val writeLock = Any()
    private val tcp = ConcurrentHashMap<String, TcpFlow>()
    private val udp = ConcurrentHashMap<String, UdpFlow>()
    private val dns = ConcurrentHashMap<String, String>()
    private var resolver: AppResolver? = null
    private val appIp = byteArrayOf(10, 8, 0, 2)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCapture()
            stopSelf()
            return START_NOT_STICKY
        }
        startCapture()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }

    override fun onRevoke() {
        stopCapture()
        super.onRevoke()
    }

    // ---- FlowHost ----
    override fun inject(pkt: ByteArray, app: String) {
        record(pkt, pkt.size, false, app)
        synchronized(writeLock) {
            try {
                out?.write(pkt)
            } catch (e: Exception) {
            }
        }
    }

    override fun protectSocket(s: Socket) = protect(s)
    override fun protectUdp(s: DatagramSocket) = protect(s)
    override fun hostFor(ip: String): String? = dns[ip]
    override fun removeTcp(key: String) { tcp.remove(key) }
    override fun removeUdp(key: String) { udp.remove(key) }

    // ---- lifecycle ----
    private fun systemDns(): List<String> {
        val cm = getSystemService(ConnectivityManager::class.java)
        val l = cm.getLinkProperties(cm.activeNetwork)?.dnsServers.orEmpty()
            .filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }
        return l.ifEmpty { listOf("1.1.1.1") }
    }

    private fun startCapture() {
        if (running) return
        resolver = AppResolver(this)
        val b = Builder().setSession("SecMon capture").addAddress("10.8.0.2", 32).addRoute("0.0.0.0", 0).setMtu(1500)
        systemDns().forEach { b.addDnsServer(it) }
        runCatching { b.addDisallowedApplication(packageName) }
        val fd = try { b.establish() } catch (e: Exception) { null }
        if (fd == null) {
            SnifferState.error.value = "Could not start the VPN."
            return
        }
        tun = fd
        out = FileOutputStream(fd.fileDescriptor)
        pool = Executors.newCachedThreadPool()
        running = true
        SnifferState.running.value = true
        SnifferState.error.value = null
        val input = FileInputStream(fd.fileDescriptor)
        thread(isDaemon = true) { readLoop(input) }
        thread(isDaemon = true) { ticker() }
    }

    private fun stopCapture() {
        if (!running && tun == null) return
        running = false
        tcp.values.toList().forEach { it.close("capture stopped") }
        udp.values.toList().forEach { it.close() }
        runCatching { tun?.close() }
        tun = null
        out = null
        pool.shutdownNow()
        SnifferState.running.value = false
    }

    private fun ticker() {
        var n = 0
        while (running) {
            try { Thread.sleep(300) } catch (e: InterruptedException) { break }
            PacketStore.tick()
            n++
            if (n % 10 == 0) {
                val now = System.currentTimeMillis()
                tcp.values.toList().forEach {
                    it.publish()
                    if (now - it.lastActive > 120_000) it.close("idle")
                }
            }
        }
        PacketStore.tick()
    }

    // ---- packet loop ----
    private fun readLoop(input: FileInputStream) {
        val buf = ByteArray(32767)
        while (running) {
            val n = try { input.read(buf) } catch (e: Exception) { break }
            if (n <= 0) continue
            try { handleOutgoing(buf, n) } catch (e: Exception) { }
        }
    }

    private fun appFor(p: Parsed): String =
        if (p.proto == 6 || p.proto == 17) resolver?.lookup(p.proto, p.sport, p.dstIp, p.dport) ?: "unknown" else "-"

    private fun record(buf: ByteArray, n: Int, outgoing: Boolean, app: String) {
        val p = Parsed.parse(buf, n) ?: return
        val s = Dissector.summarize(p, dns)
        PacketStore.add(outgoing, s, p, app, buf.copyOf(minOf(n, 1500)))
        val flag = s.flag
        if (flag != null) {
            val peer = "$flag · ${s.host ?: if (outgoing) p.dstIp else p.srcIp}"
            if (sessions.findActive(Source.VPN_FLOW, peer) == null) {
                sessions.open(Source.VPN_FLOW, peer, flag, mapOf("app" to app, "info" to s.info))
            }
        }
    }

    private fun handleOutgoing(buf: ByteArray, n: Int) {
        val p = Parsed.parse(buf, n) ?: return
        val app = appFor(p)
        record(buf, n, true, app)
        when (p.proto) {
            6 -> handleTcp(p, app)
            17 -> handleUdp(p, app)
        }
    }

    private fun handleTcp(p: Parsed, app: String) {
        val key = "${p.sport}-${p.dstIp}-${p.dport}"
        val existing = tcp[key]
        if (existing != null) {
            existing.onAppPacket(p)
            return
        }
        val syn = (p.flags and 0x02) != 0 && (p.flags and 0x10) == 0
        if (!syn) {
            if ((p.flags and 0x04) == 0) sendRst(p, app)
            return
        }
        val f = TcpFlow(this, key, p.sport, p.dstIp, p.dport, p.seq, app)
        tcp[key] = f
        f.start()
    }

    private fun sendRst(p: Parsed, app: String) {
        val seq = if ((p.flags and 0x10) != 0) p.ack else 0L
        var ack = p.seq + p.payLen
        if ((p.flags and 0x03) != 0) ack += 1
        val dst = java.net.InetAddress.getByName(p.dstIp).address
        inject(PacketBuilder.tcp(dst, appIp, p.dport, p.sport, seq, ack and 0xFFFFFFFFL, 0x14, 0, ByteArray(0), 0, 0), app)
    }

    private fun handleUdp(p: Parsed, app: String) {
        if (p.dport == 443 && SnifferState.blockQuic.value) return
        val key = "${p.sport}-${p.dstIp}-${p.dport}"
        var f = udp[key]
        if (f == null) {
            f = try { UdpFlow(this, key, p.sport, p.dstIp, p.dport, app) } catch (e: Exception) { return }
            udp[key] = f
        }
        f.send(p.b, p.payOff, p.payLen)
    }
}
