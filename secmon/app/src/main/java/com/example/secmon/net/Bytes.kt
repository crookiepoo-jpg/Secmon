package com.example.secmon.net

import com.example.secmon.core.SessionManager
import java.net.DatagramSocket
import java.net.Socket
import java.util.concurrent.ExecutorService

fun ByteArray.u8(i: Int): Int = this[i].toInt() and 0xFF
fun ByteArray.u16(i: Int): Int = (u8(i) shl 8) or u8(i + 1)
fun ByteArray.u32(i: Int): Long =
    (u8(i).toLong() shl 24) or (u8(i + 1).toLong() shl 16) or (u8(i + 2).toLong() shl 8) or u8(i + 3).toLong()

fun ByteArray.putU16(i: Int, v: Int) {
    this[i] = (v shr 8).toByte()
    this[i + 1] = v.toByte()
}

fun ByteArray.putU32(i: Int, v: Long) {
    this[i] = (v shr 24).toByte()
    this[i + 1] = (v shr 16).toByte()
    this[i + 2] = (v shr 8).toByte()
    this[i + 3] = v.toByte()
}

fun ip4(b: ByteArray, i: Int) = "${b.u8(i)}.${b.u8(i + 1)}.${b.u8(i + 2)}.${b.u8(i + 3)}"

fun fmtBytes(n: Long): String = when {
    n < 1024 -> "$n B"
    n < 1024 * 1024 -> "%.1f KB".format(n / 1024.0)
    else -> "%.1f MB".format(n / 1048576.0)
}

/** What a flow needs from the VPN service. */
interface FlowHost {
    val pool: ExecutorService
    val sessions: SessionManager
    fun inject(pkt: ByteArray, app: String)
    fun protectSocket(s: Socket): Boolean
    fun protectUdp(s: DatagramSocket): Boolean
    fun hostFor(ip: String): String?
    fun removeTcp(key: String)
    fun removeUdp(key: String)
}
