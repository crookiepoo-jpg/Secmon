package com.example.secmon.net

import com.example.secmon.model.Source
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.TimeUnit

/**
 * One app connection, proxied through a real socket. The app's TCP stack talks to us
 * as if we were the server; we relay the bytes to the real server and back.
 */
class TcpFlow(
    private val host: FlowHost,
    val key: String,
    private val sport: Int,
    private val dstIp: String,
    private val dport: Int,
    clientIsn: Long,
    val app: String
) {
    private companion object {
        const val FIN = 0x01
        const val RST = 0x04
        const val PSH = 0x08
        const val ACK = 0x10
        const val SYN = 0x02
        const val MASK = 0xFFFFFFFFL
        val EMPTY = ByteArray(0)
    }

    private val appIp = byteArrayOf(10, 8, 0, 2)
    private val remote: ByteArray = InetAddress.getByName(dstIp).address

    @Volatile private var state = 0 // 0 connecting, 1 open, 3 closed
    private var rcvNext = (clientIsn + 1) and MASK
    @Volatile private var sndNext = ThreadLocalRandom.current().nextLong() and MASK
    @Volatile private var sndUna = sndNext
    @Volatile private var appWin = 65535
    private var socket: Socket? = null
    private val outQ = LinkedBlockingQueue<ByteArray>()
    private var bytesUp = 0L
    private var bytesDown = 0L
    private var finSent = false
    private var finRecv = false
    private var inspected = false
    private var connId: String? = null

    @Volatile
    var lastActive = System.currentTimeMillis()

    private fun add(a: Long, n: Int) = (a + n) and MASK
    private fun leq(a: Long, b: Long) = ((b - a) and MASK) < 0x80000000L
    private fun inflight() = (sndNext - sndUna) and MASK

    private fun send(flags: Int, data: ByteArray, off: Int, len: Int, mss: Boolean = false) {
        host.inject(PacketBuilder.tcp(remote, appIp, dport, sport, sndNext, rcvNext, flags, 65535, data, off, len, mss), app)
    }

    fun start() {
        val h = host.hostFor(dstIp)
        val base = mapOf("app" to app, "protocol" to "TCP", "destination" to "$dstIp:$dport")
        connId = host.sessions.open(Source.VPN_FLOW, "$app → $dstIp:$dport", null, if (h != null) base + ("host" to h) else base)
        host.pool.execute {
            try {
                val s = Socket()
                host.protectSocket(s)
                s.connect(InetSocketAddress(dstIp, dport), 8000)
                s.tcpNoDelay = true
                socket = s
                synchronized(this) {
                    send(SYN or ACK, EMPTY, 0, 0, true)
                    sndNext = add(sndNext, 1)
                    state = 1
                }
                host.pool.execute { writer(s) }
                reader(s)
            } catch (e: Exception) {
                reset()
            }
        }
    }

    private fun reset() {
        synchronized(this) {
            if (state != 3) runCatching { send(RST or ACK, EMPTY, 0, 0) }
        }
        close("connection failed or reset")
    }

    fun close(reason: String) {
        if (state == 3) return
        state = 3
        runCatching { socket?.close() }
        outQ.offer(EMPTY)
        host.removeTcp(key)
        connId?.let {
            host.sessions.touch(it, mapOf("closed" to reason, "sent" to fmtBytes(bytesUp), "received" to fmtBytes(bytesDown)))
            host.sessions.end(it)
        }
    }

    fun publish() {
        connId?.let { host.sessions.touch(it, mapOf("sent" to fmtBytes(bytesUp), "received" to fmtBytes(bytesDown))) }
    }

    private fun inspect(d: ByteArray) {
        if (inspected) return
        inspected = true
        val id = connId ?: return
        val sni = Dissector.sniOf(d, 0, d.size)
        if (sni != null) {
            host.sessions.touch(id, mapOf("host" to sni))
        } else if (Dissector.httpLine(d, 0, d.size) != null) {
            host.sessions.flag(id, "cleartext HTTP to $dstIp:$dport")
        } else if (d.size > 5 && d.u8(0) == 0x16 && d.u8(5) == 0x01) {
            host.sessions.flag(id, "TLS without SNI to $dstIp:$dport")
        }
    }

    fun onAppPacket(p: Parsed) {
        lastActive = System.currentTimeMillis()
        if ((p.flags and RST) != 0) {
            close("reset by app")
            return
        }
        if (state == 0) return
        synchronized(this) {
            if ((p.flags and ACK) != 0) {
                if (leq(sndUna, p.ack) && leq(p.ack, sndNext)) sndUna = p.ack
                appWin = p.win
            }
            val len = p.payLen
            val fin = (p.flags and FIN) != 0
            if (len > 0 || fin) {
                if (p.seq == rcvNext) {
                    if (len > 0) {
                        val data = p.b.copyOfRange(p.payOff, p.payOff + len)
                        rcvNext = add(rcvNext, len)
                        bytesUp += len
                        inspect(data)
                        outQ.add(data)
                    }
                    if (fin) {
                        rcvNext = add(rcvNext, 1)
                        finRecv = true
                        outQ.add(EMPTY)
                    }
                }
                send(ACK, EMPTY, 0, 0)
            }
            if (finSent && finRecv && sndUna == sndNext) close("closed normally")
        }
    }

    private fun writer(s: Socket) {
        try {
            val o = s.getOutputStream()
            while (state != 3) {
                val d = outQ.poll(1, TimeUnit.SECONDS) ?: continue
                if (d.isEmpty()) {
                    if (state == 3) break
                    runCatching { s.shutdownOutput() }
                    continue
                }
                o.write(d)
                o.flush()
            }
        } catch (e: Exception) {
            close("write error")
        }
    }

    private fun reader(s: Socket) {
        try {
            val inp = s.getInputStream()
            val buf = ByteArray(1360)
            while (state != 3) {
                while (state != 3 && inflight() > 0 && inflight() + 1360 > appWin) Thread.sleep(5)
                val n = inp.read(buf)
                if (n < 0) break
                if (n == 0) continue
                synchronized(this) {
                    if (state == 3) return
                    send(PSH or ACK, buf, 0, n)
                    sndNext = add(sndNext, n)
                    bytesDown += n
                }
                lastActive = System.currentTimeMillis()
            }
            synchronized(this) {
                if (state != 3 && !finSent) {
                    send(FIN or ACK, EMPTY, 0, 0)
                    sndNext = add(sndNext, 1)
                    finSent = true
                }
            }
        } catch (e: Exception) {
            if (state != 3) reset()
        }
    }
}
