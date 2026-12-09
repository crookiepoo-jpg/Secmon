package com.example.secmon.net

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress

/** One UDP exchange (mostly DNS), relayed through a protected socket. */
class UdpFlow(
    private val host: FlowHost,
    val key: String,
    private val sport: Int,
    private val dstIp: String,
    private val dport: Int,
    val app: String
) {
    private val appIp = byteArrayOf(10, 8, 0, 2)
    private val remote: ByteArray = InetAddress.getByName(dstIp).address
    private val sock = DatagramSocket()
    @Volatile private var closed = false

    init {
        host.protectUdp(sock)
        sock.connect(InetSocketAddress(dstIp, dport))
        sock.soTimeout = if (dport == 53) 6000 else 30000
        host.pool.execute { receiveLoop() }
    }

    fun send(b: ByteArray, off: Int, len: Int) {
        try {
            sock.send(DatagramPacket(b.copyOfRange(off, off + len), len))
        } catch (e: Exception) {
            close()
        }
    }

    private fun receiveLoop() {
        val buf = ByteArray(1472)
        val dp = DatagramPacket(buf, buf.size)
        try {
            while (!closed) {
                sock.receive(dp)
                host.inject(PacketBuilder.udp(remote, appIp, dport, sport, buf, 0, dp.length), app)
                dp.length = buf.size
                if (dport == 53) break
            }
        } catch (e: Exception) {
        } finally {
            close()
        }
    }

    fun close() {
        if (closed) return
        closed = true
        host.removeUdp(key)
        runCatching { sock.close() }
    }
}
