package com.example.secmon.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.math.BigInteger
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import android.util.Base64

/**
 * Minimal ADB client that knocks on this phone's own adbd so Android shows its
 * "Allow USB debugging? RSA key fingerprint" approval dialog for SecMon's key.
 *
 * Only works when adbd listens in classic TCP mode (port 5555, enabled once by "adb tcpip 5555").
 * Wireless debugging uses TLS and a pairing code instead; that port answers with STLS and the dialog
 * there is the pairing-code dialog, which Android only opens from Settings.
 */
object AdbAuth {
    val status = MutableStateFlow("")
    val busy = MutableStateFlow(false)

    private const val A_CNXN = 0x4e584e43
    private const val A_AUTH = 0x48545541
    private const val A_STLS = 0x534c5453
    private val SHA1_PREFIX = byteArrayOf(
        0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
    )

    private class Msg(val cmd: Int, val a0: Int, val data: ByteArray)

    private class R(val code: String, val text: String)

    /** Starts a background attempt. Safe to call repeatedly; a running attempt is not duplicated. */
    fun prompt(ctx: Context, hostHint: String?, connectPort: Int? = null) {
        if (!busy.compareAndSet(false, true)) return
        val app = ctx.applicationContext
        Thread {
            try {
                status.value = "Knocking on adbd..."
                val targets = ArrayList<Pair<String, Int>>()
                targets.add("127.0.0.1" to 5555)
                if (!hostHint.isNullOrBlank() && hostHint != "127.0.0.1") targets.add(hostHint to 5555)
                var last: R? = null
                for ((h, p) in targets) {
                    val r = ask(app, h, p)
                    DebugLog.d("adb", "prompt $h:$p -> ${r.code}")
                    last = r
                    if (r.code != "refused") break
                }
                if (last != null && last.code == "refused") {
                    val tls = if (!hostHint.isNullOrBlank() && connectPort != null) probeTls(hostHint, connectPort) else null
                    status.value = tls ?: ("Port 5555 is closed, so Android has no approval dialog to show. " +
                        "Use [open dev settings] > Wireless debugging > Pair device with pairing code. " +
                        "To enable the classic dialog once: adb tcpip 5555")
                } else {
                    status.value = last?.text ?: "No result"
                }
            } catch (e: Throwable) {
                status.value = "Failed: ${e.message}"
            } finally {
                busy.value = false
            }
        }.also { it.isDaemon = true }.start()
    }

    private fun probeTls(host: String, port: Int): String? = try {
        Socket().use { s ->
            s.connect(InetSocketAddress(host, port), 1500)
            s.soTimeout = 2000
            val o = s.getOutputStream()
            send(o, A_CNXN, 0x01000000, 4096, "host::\u0000".toByteArray())
            val m = read(DataInputStream(s.getInputStream()))
            if (m.cmd == A_STLS) "Wireless debugging port $port needs pairing (TLS). Android shows its pairing-code dialog from Settings only: tap Pair device with pairing code." else null
        }
    } catch (e: Exception) {
        null
    }

    private fun ask(ctx: Context, host: String, port: Int): R {
        try {
            val kp = key(ctx)
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), 2500)
                s.soTimeout = 70_000
                val o = s.getOutputStream()
                val i = DataInputStream(s.getInputStream())
                send(o, A_CNXN, 0x01000000, 4096, "host::\u0000".toByteArray())
                var signed = false
                var shown = false
                while (true) {
                    val m = read(i)
                    when (m.cmd) {
                        A_CNXN -> return R("ok", "Approved. SecMon's key is trusted by adbd at $host:$port.")
                        A_STLS -> return R("tls", "$host:$port is a TLS port: it needs pairing, not this dialog.")
                        A_AUTH -> if (m.a0 == 1) {
                            if (!signed) {
                                send(o, A_AUTH, 2, 0, sign(kp, m.data))
                                signed = true
                            } else if (!shown) {
                                send(o, A_AUTH, 3, 0, pubBlob(kp.public as RSAPublicKey))
                                shown = true
                                status.value = "Approve the dialog on the phone: Allow USB debugging? Tick Always allow, then tap Allow."
                            } else {
                                return R("denied", "Denied on the phone. Tap [show approve dialog] to ask again.")
                            }
                        }
                    }
                }
            }
            return R("closed", "adbd closed the connection.")
        } catch (e: ConnectException) {
            return R("refused", "refused")
        } catch (e: SocketTimeoutException) {
            return R("timeout", "No answer from the phone in 70 s. Tap [show approve dialog] to ask again.")
        } catch (e: EOFException) {
            return R("closed", "adbd closed the connection (dialog dismissed or denied). Tap [show approve dialog] to retry.")
        } catch (e: IOException) {
            return R("refused", "refused")
        }
    }

    private fun send(o: OutputStream, cmd: Int, a0: Int, a1: Int, data: ByteArray) {
        var sum = 0
        for (x in data) sum += x.toInt() and 0xff
        val b = ByteBuffer.allocate(24 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(cmd).putInt(a0).putInt(a1).putInt(data.size).putInt(sum).putInt(cmd.inv()).put(data)
        o.write(b.array())
        o.flush()
    }

    private fun read(i: DataInputStream): Msg {
        val h = ByteArray(24)
        i.readFully(h)
        val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = b.int
        val a0 = b.int
        b.int
        val len = b.int
        if (len < 0 || len > 1_000_000) throw IOException("bad length")
        val d = ByteArray(len)
        i.readFully(d)
        return Msg(cmd, a0, d)
    }

    private fun key(ctx: Context): KeyPair {
        val f = File(ctx.filesDir, "adbkey.pk8")
        val kf = KeyFactory.getInstance("RSA")
        if (f.exists()) {
            try {
                val priv = kf.generatePrivate(PKCS8EncodedKeySpec(f.readBytes())) as java.security.interfaces.RSAPrivateKey
                val pub = kf.generatePublic(RSAPublicKeySpec(priv.modulus, BigInteger.valueOf(65537)))
                return KeyPair(pub, priv)
            } catch (e: Exception) {
                f.delete()
            }
        }
        val g = KeyPairGenerator.getInstance("RSA")
        g.initialize(2048)
        val kp = g.generateKeyPair()
        f.writeBytes(kp.private.encoded)
        return kp
    }

    /** adbd signs-checks the 20-byte token as a SHA-1 digest, so the DigestInfo prefix is added by hand. */
    private fun sign(kp: KeyPair, token: ByteArray): ByteArray {
        val sg = Signature.getInstance("NONEwithRSA")
        sg.initSign(kp.private)
        sg.update(SHA1_PREFIX + token)
        return sg.sign()
    }

    /** Android's mincrypt RSAPublicKey blob, base64, with a comment and NUL, as adbd expects. */
    private fun pubBlob(pub: RSAPublicKey): ByteArray {
        val n = pub.modulus
        val b32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = b32.subtract(n.mod(b32).modInverse(b32)).toLong().toInt()
        val rr = BigInteger.ONE.shiftLeft(4096).mod(n)
        val bb = ByteBuffer.allocate(4 + 4 + 256 + 256 + 4).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(64).putInt(n0inv)
        bb.put(le(n, 256)).put(le(rr, 256))
        bb.putInt(pub.publicExponent.toInt())
        val b64 = Base64.encodeToString(bb.array(), Base64.NO_WRAP)
        return (b64 + " secmon@phone\u0000").toByteArray()
    }

    private fun le(v: BigInteger, len: Int): ByteArray {
        val be = v.toByteArray()
        val out = ByteArray(len)
        for (k in 0 until len) {
            val j = be.size - 1 - k
            out[k] = if (j >= 0) be[j] else 0
        }
        return out
    }
}
