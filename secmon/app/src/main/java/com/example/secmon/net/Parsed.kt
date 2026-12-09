package com.example.secmon.net

/** A parsed IPv4 packet (TCP and UDP fields are filled in when present). */
class Parsed private constructor(val b: ByteArray, val len: Int) {
    val ihl = (b.u8(0) and 0x0F) * 4
    val proto = b.u8(9)
    val ttl = b.u8(8)
    val srcIp = ip4(b, 12)
    val dstIp = ip4(b, 16)
    val totalLen = minOf(b.u16(2), len)
    var sport = 0
    var dport = 0
    var flags = 0
    var seq = 0L
    var ack = 0L
    var win = 0
    var payOff = 0
    var payLen = 0

    init {
        if (proto == 6 && totalLen >= ihl + 20) {
            sport = b.u16(ihl)
            dport = b.u16(ihl + 2)
            seq = b.u32(ihl + 4)
            ack = b.u32(ihl + 8)
            val thl = (b.u8(ihl + 12) shr 4) * 4
            flags = b.u8(ihl + 13)
            win = b.u16(ihl + 14)
            payOff = ihl + maxOf(thl, 20)
            payLen = maxOf(0, totalLen - payOff)
        } else if (proto == 17 && totalLen >= ihl + 8) {
            sport = b.u16(ihl)
            dport = b.u16(ihl + 2)
            payOff = ihl + 8
            payLen = maxOf(0, totalLen - payOff)
        }
    }

    companion object {
        fun parse(b: ByteArray, len: Int): Parsed? {
            if (len < 20 || (b.u8(0) shr 4) != 4) return null
            val ihl = (b.u8(0) and 0x0F) * 4
            if (ihl < 20 || len < ihl) return null
            return Parsed(b, len)
        }
    }
}

object PacketBuilder {
    private var ipId = 0

    @Synchronized
    private fun nextId(): Int {
        ipId = (ipId + 1) and 0xFFFF
        return ipId
    }

    private fun sum16(b: ByteArray, off: Int, len: Int, initial: Long): Int {
        var sum = initial
        var i = off
        var l = len
        while (l > 1) {
            sum += b.u16(i)
            i += 2
            l -= 2
        }
        if (l > 0) sum += (b.u8(i) shl 8)
        while ((sum shr 16) != 0L) sum = (sum and 0xFFFFL) + (sum shr 16)
        return (sum.inv() and 0xFFFFL).toInt()
    }

    private fun ipHeader(p: ByteArray, total: Int, proto: Int, src: ByteArray, dst: ByteArray) {
        p[0] = 0x45
        p[1] = 0
        p.putU16(2, total)
        p.putU16(4, nextId())
        p.putU16(6, 0x4000)
        p[8] = 64
        p[9] = proto.toByte()
        System.arraycopy(src, 0, p, 12, 4)
        System.arraycopy(dst, 0, p, 16, 4)
        p.putU16(10, sum16(p, 0, 20, 0L))
    }

    private fun l4Checksum(p: ByteArray, proto: Int, l4Len: Int): Int {
        val pseudo = p.u16(12).toLong() + p.u16(14) + p.u16(16) + p.u16(18) + proto + l4Len
        return sum16(p, 20, l4Len, pseudo)
    }

    fun tcp(
        src: ByteArray, dst: ByteArray, sport: Int, dport: Int, seq: Long, ack: Long,
        flags: Int, win: Int, data: ByteArray, off: Int, len: Int, mss: Boolean = false
    ): ByteArray {
        val thl = if (mss) 24 else 20
        val total = 20 + thl + len
        val p = ByteArray(total)
        ipHeader(p, total, 6, src, dst)
        val t = 20
        p.putU16(t, sport)
        p.putU16(t + 2, dport)
        p.putU32(t + 4, seq)
        p.putU32(t + 8, ack)
        p[t + 12] = ((thl / 4) shl 4).toByte()
        p[t + 13] = flags.toByte()
        p.putU16(t + 14, win)
        if (mss) {
            p[t + 20] = 2
            p[t + 21] = 4
            p.putU16(t + 22, 1360)
        }
        if (len > 0) System.arraycopy(data, off, p, t + thl, len)
        p.putU16(t + 16, l4Checksum(p, 6, thl + len))
        return p
    }

    fun udp(
        src: ByteArray, dst: ByteArray, sport: Int, dport: Int, data: ByteArray, off: Int, len: Int
    ): ByteArray {
        val total = 28 + len
        val p = ByteArray(total)
        ipHeader(p, total, 17, src, dst)
        p.putU16(20, sport)
        p.putU16(22, dport)
        p.putU16(24, 8 + len)
        if (len > 0) System.arraycopy(data, off, p, 28, len)
        return p
    }
}
