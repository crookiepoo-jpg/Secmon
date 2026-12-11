package com.example.secmon.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.net.InetSocketAddress
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Security
import java.security.Signature
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.interfaces.RSAPrivateCrtKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Wireless debugging pairing client. Uses libadb-android (SPAKE2 + TLS 1.3 keying-material export, the
 * same protocol as `adb pair`) with SecMon's own ADB key, so the phone trusts this app without any computer.
 *
 * After pairing, SecMon connects and asks adbd to listen on TCP 5555 ("tcpip:5555"). Termux's adb then
 * needs no pairing of its own: `adb connect 127.0.0.1:5555`, tick Always allow in Android's dialog.
 */
object AdbPair {
    val status = MutableStateFlow("")
    val busy = MutableStateFlow(false)

    private const val ACTION = "com.example.secmon.ADB_PAIR_CODE"
    private const val CHANNEL = "adb_pair"
    private const val NOTE_ID = 4711
    private var mgr: Mgr? = null
    private var rcv: BroadcastReceiver? = null

    /** Connection manager: our key, a self-signed certificate made from it, and a name shown on the phone. */
    class Mgr(ctx: Context) : AbsAdbConnectionManager() {
        private val priv: PrivateKey
        private val cert: Certificate

        init {
            setApi(Build.VERSION.SDK_INT)
            val k = loadKey(ctx)
            priv = k.first
            cert = selfSigned(k.first, k.second)
        }

        override fun getPrivateKey(): PrivateKey = priv
        override fun getCertificate(): Certificate = cert
        override fun getDeviceName(): String = "SecMon"
    }

    private fun manager(ctx: Context): Mgr {
        mgr?.let { return it }
        // Android's built-in TLS cannot export keying material; the bundled Conscrypt can.
        if (Security.getProvider("Conscrypt") == null) {
            Security.insertProviderAt(org.conscrypt.Conscrypt.newProvider(), 1)
        }
        val m = Mgr(ctx.applicationContext)
        mgr = m
        return m
    }

    /** Pairs with host:port using the 6-digit code, then connects and opens classic ADB on 5555. */
    fun pair(ctx: Context, host: String, port: Int, code: String, connectHit: AdbHelper.Hit?) {
        if (!busy.compareAndSet(false, true)) return
        val app = ctx.applicationContext
        Thread {
            try {
                status.value = "Pairing with $host:$port ..."
                val m = manager(app)
                val ok = m.pair(host, port, code.trim())
                if (!ok) {
                    status.value = "Pairing refused. Wrong code, or the pairing dialog closed. Reopen Pair device with pairing code and try again."
                    return@Thread
                }
                DebugLog.d("adb", "paired with $host:$port")
                status.value = "Paired. SecMon is now a trusted ADB client on this phone."
                val c = connectHit ?: AdbHelper.connect.value
                if (c == null) {
                    status.value += " Wireless debugging connect port not found, so TCP 5555 was not opened."
                    return@Thread
                }
                if (!m.connect(c.host, c.port)) {
                    status.value += " Connect to ${c.host}:${c.port} failed."
                    return@Thread
                }
                m.openStream("tcpip:5555").close()
                status.value = "Paired and connected. Classic ADB is opening on 5555. In Termux run: adb connect 127.0.0.1:5555 and tick Always allow."
            } catch (e: Throwable) {
                DebugLog.d("adb", "pair failed ${e.javaClass.simpleName}: ${e.message}")
                status.value = "Pairing failed: ${e.javaClass.simpleName} ${e.message ?: ""}".trim()
            } finally {
                busy.value = false
                cancelNote(app)
            }
        }.also { it.isDaemon = true }.start()
    }

    val shellOut = MutableStateFlow("")
    val shellBusy = MutableStateFlow(false)

    /** Where the shell runs. Null means this phone. Port defaults to 5555 for other devices. */
    data class Target(val host: String, val port: Int = 5555) { override fun toString() = "$host:$port" }
    val target = MutableStateFlow<Target?>(null)
    val found = MutableStateFlow<List<String>>(emptyList())
    val scanning = MutableStateFlow(false)
    val btAddr = MutableStateFlow<String?>(null)
    private val remote = HashMap<String, Mgr>()

    /** "192.168.4.50", "192.168.4.50:5555" or blank (this phone). */
    fun parseTarget(s: String): Target? {
        val t = s.trim()
        if (t.isEmpty()) return null
        val i = t.lastIndexOf(':')
        return if (i > 0 && t.substring(i + 1).all { it.isDigit() } && i < t.length - 1) Target(t.substring(0, i), t.substring(i + 1).toInt()) else Target(t)
    }

    fun exec(ctx: Context, cmd: String, done: ((String) -> Unit)? = null) = execOn(ctx, target.value, cmd, done)

    /** Runs one shell command on this phone (t == null) or any other device with ADB reachable. Capped at 64 KB and 25 s.
     *  A stale connection is dropped and the command is retried once on a fresh one. */
    fun execOn(ctx: Context, t: Target?, cmd: String, done: ((String) -> Unit)? = null) {
        if (!shellBusy.compareAndSet(false, true)) { done?.invoke("busy: another command is running"); return }
        val app = ctx.applicationContext
        Thread {
            val where = t?.toString() ?: "this phone"
            shellOut.value = "[$where] $ $cmd\n..."
            fun attempt(): String {
                val local = manager(app)
                val m = if (t == null) local else synchronized(remote) { remote.getOrPut(t.host) { Mgr(app) } }
                var ok = runCatching { m.isConnected }.getOrDefault(false)
                if (!ok) {
                    val host: String
                    val port: Int
                    if (t == null) {
                        val c = AdbHelper.connect.value
                            ?: return "Wireless debugging is off or not found. Turn it on in Developer options."
                        host = c.host
                        port = c.port
                    } else {
                        host = t.host
                        port = t.port
                        shellOut.value = "[$where] waiting for the approve dialog on that device (up to a minute)..."
                    }
                    ok = m.connect(host, port)
                }
                if (!ok) {
                    return if (t == null) "Not connected. Pair first: [open dev settings] > Pair device with pairing code, then [pair now]."
                    else "Could not connect to $t. On that device turn on USB/Network/Wireless debugging, accept Allow USB debugging (tick Always allow), or pair it first if it uses Wireless debugging."
                }
                val st = m.openStream("shell:$cmd")
                var finished = false
                Thread {
                    Thread.sleep(25_000)
                    if (!finished) runCatching { st.close() }
                }.also { it.isDaemon = true }.start()
                val sb = StringBuilder()
                try {
                    st.openInputStream().use { i ->
                        val buf = ByteArray(4096)
                        try {
                            while (true) {
                                val n = i.read(buf)
                                if (n < 0) break
                                sb.append(String(buf, 0, n))
                                if (sb.length > 65_536) { sb.append("\n[output truncated at 64 KB]"); break }
                            }
                        } catch (e: java.io.IOException) {
                            // The library reports "Stream closed" when the command ends. Keep what was read.
                        }
                    }
                } finally {
                    finished = true
                    runCatching { st.close() }
                }
                return sb.toString().trimEnd().ifEmpty { "(no output)" }
            }
            fun drop() {
                if (t == null) mgr = null else synchronized(remote) { remote.remove(t.host) }
            }
            fun stale(e: Throwable): Boolean {
                val m = (e.message ?: "").lowercase()
                return e is java.io.IOException || e is java.net.SocketException || "closed" in m || "reset" in m || "broken" in m || "not connected" in m
            }
            var res: String
            try {
                res = try {
                    attempt()
                } catch (e: Throwable) {
                    if (stale(e)) {
                        DebugLog.d("adb", "stale connection (${e.javaClass.simpleName}), retrying once")
                        drop()
                        attempt()
                    } else throw e
                }
            } catch (e: Throwable) {
                Guard.record("adb-exec", e)
                res = "Failed: ${e.javaClass.simpleName} ${e.message ?: ""}".trim()
            } finally {
                shellBusy.value = false
            }
            shellOut.value = "[$where] $ $cmd\n$res"
            done?.invoke(res)
        }.also { it.isDaemon = true }.start()
    }

    /** Pairs with another device's Wireless debugging pairing port, using its code. */
    fun pairRemote(ctx: Context, host: String, port: Int, code: String) {
        if (!busy.compareAndSet(false, true)) return
        val app = ctx.applicationContext
        Thread {
            try {
                manager(app)
                val m = synchronized(remote) { remote.getOrPut(host) { Mgr(app) } }
                status.value = if (m.pair(host, port, code.trim())) "Paired with $host. Now set its connect address as the target and run a command."
                else "Pairing with $host:$port refused. Check the code and that its pairing dialog is open."
            } catch (e: Throwable) {
                status.value = "Pairing failed: ${e.javaClass.simpleName} ${e.message ?: ""}".trim()
            } finally {
                busy.value = false
            }
        }.also { it.isDaemon = true }.start()
    }

    /** Looks for devices with classic ADB (TCP 5555) open on this Wi-Fi network's /24. Results go to [found]. */
    fun sweep(ctx: Context, done: (() -> Unit)? = null) {
        if (!scanning.compareAndSet(false, true)) return
        val app = ctx.applicationContext
        Thread {
            val hits = java.util.concurrent.ConcurrentLinkedQueue<String>()
            try {
                val cm = app.getSystemService(android.net.ConnectivityManager::class.java)
                var net: android.net.Network? = null
                for (n in cm.allNetworks) {
                    val c = cm.getNetworkCapabilities(n) ?: continue
                    if (c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) && !c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) net = n
                }
                val me = cm.getLinkProperties(net)?.linkAddresses?.map { it.address }?.firstOrNull { it is java.net.Inet4Address }?.hostAddress
                if (net == null || me == null) {
                    found.value = emptyList()
                } else {
                    val wn: android.net.Network = net
                    val base = me.substringBeforeLast('.')
                    val pool = java.util.concurrent.Executors.newFixedThreadPool(48)
                    for (i in 1..254) {
                        val ip = "$base.$i"
                        if (ip == me) continue
                        pool.execute {
                            try {
                                wn.socketFactory.createSocket().use { s ->
                                    s.connect(InetSocketAddress(ip, 5555), 450)
                                    hits.add("$ip:5555")
                                }
                            } catch (_: Exception) {
                            }
                        }
                    }
                    pool.shutdown()
                    pool.awaitTermination(20, java.util.concurrent.TimeUnit.SECONDS)
                    val extra = AdbHelper.seen.value.filter { it.host != me }.map { "${it.host}:${it.port}" }
                    found.value = (hits.toList() + extra).distinct().sorted()
                }
            } catch (e: Throwable) {
                DebugLog.d("adb", "sweep failed ${e.message}")
            } finally {
                scanning.value = false
                done?.invoke()
            }
        }.also { it.isDaemon = true }.start()
    }

    private val MAC = Regex("([0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5})")

    /** Collects what helps find a device in the room: model, Bluetooth address, Wi-Fi address and the signal it sees. */
    fun locate(ctx: Context, t: Target?, done: ((String) -> Unit)? = null) {
        btAddr.value = null
        val cmd = "echo '--model'; getprop ro.product.manufacturer; getprop ro.product.model; getprop ro.build.version.release; " +
            "echo '--bluetooth'; settings get secure bluetooth_address; dumpsys bluetooth_manager 2>/dev/null | grep -i -m3 'address'; " +
            "echo '--wifi'; cat /sys/class/net/wlan0/address 2>/dev/null; ip -o -4 addr show wlan0 2>/dev/null; dumpsys wifi 2>/dev/null | grep -i -m2 -E 'RSSI|BSSID'"
        execOn(ctx, t, cmd) { out ->
            val bt = out.substringAfter("--bluetooth", "").substringBefore("--wifi")
            btAddr.value = MAC.find(bt)?.value?.uppercase()
            done?.invoke(out)
        }
    }

    /** Back to USB-only ADB: closes port 5555 again. */
    fun closeTcp(ctx: Context) {
        if (!busy.compareAndSet(false, true)) return
        val app = ctx.applicationContext
        Thread {
            try {
                val c = AdbHelper.connect.value
                if (c == null) {
                    status.value = "Wireless debugging not found."
                } else {
                    val m = manager(app)
                    if (m.connect(c.host, c.port)) {
                        m.openStream("usb:").close()
                        status.value = "Port 5555 closed."
                    } else status.value = "Could not connect (pair first)."
                }
            } catch (e: Throwable) {
                status.value = "Failed: ${e.message}"
            } finally {
                busy.value = false
            }
        }.also { it.isDaemon = true }.start()
    }

    // ---- notification with a text field, so the code can be typed while the pairing dialog stays open ----

    fun showNote(ctx: Context, hit: AdbHelper.Hit) {
        val app = ctx.applicationContext
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "ADB pairing", NotificationManager.IMPORTANCE_HIGH))
        }
        if (rcv == null) {
            rcv = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    val code = RemoteInput.getResultsFromIntent(i)?.getCharSequence("code")?.toString()?.filter { it.isDigit() }
                    val h = AdbHelper.pairing.value
                    if (code.isNullOrEmpty() || h == null) {
                        status.value = "No pairing dialog open, or no code typed."
                        cancelNote(c)
                        return
                    }
                    pair(c, h.host, h.port, code, null)
                }
            }
            ContextCompat.registerReceiver(app, rcv, IntentFilter(ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        val pi = PendingIntent.getBroadcast(
            app, 1, Intent(ACTION).setPackage(app.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        )
        val act = NotificationCompat.Action.Builder(
            android.R.drawable.ic_dialog_info, "Enter pairing code",
            pi
        ).addRemoteInput(RemoteInput.Builder("code").setLabel("6-digit pairing code").build()).build()
        val n = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("SecMon: ADB pairing is open")
            .setContentText("Pull down, tap Enter pairing code, type the 6 digits (${hit.host}:${hit.port})")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOnlyAlertOnce(true)
            .addAction(act)
            .build()
        runCatching { nm.notify(NOTE_ID, n) }
    }

    fun cancelNote(ctx: Context) {
        runCatching { ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTE_ID) }
    }

    // ---- key and certificate ----

    /** Shares the key file with AdbAuth so both paths present the same identity. */
    private fun loadKey(ctx: Context): Pair<PrivateKey, PublicKey> {
        val f = File(ctx.filesDir, "adbkey.pk8")
        val kf = KeyFactory.getInstance("RSA")
        if (!f.exists()) {
            val g = java.security.KeyPairGenerator.getInstance("RSA")
            g.initialize(2048)
            f.writeBytes(g.generateKeyPair().private.encoded)
        }
        val priv = kf.generatePrivate(PKCS8EncodedKeySpec(f.readBytes())) as java.security.interfaces.RSAPrivateKey
        // Generated keys always use the standard public exponent 65537.
        val pub = kf.generatePublic(RSAPublicKeySpec(priv.modulus, BigInteger.valueOf(65537)))
        return priv to pub
    }

    private fun der(tag: Int, body: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(tag)
        val n = body.size
        when {
            n < 128 -> o.write(n)
            n < 256 -> { o.write(0x81); o.write(n) }
            else -> { o.write(0x82); o.write(n shr 8); o.write(n and 0xff) }
        }
        o.write(body)
        return o.toByteArray()
    }

    private fun cat(vararg parts: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        for (p in parts) o.write(p)
        return o.toByteArray()
    }

    /** Hand-built X.509 v3 self-signed certificate (SHA256withRSA), so no extra crypto library is needed. */
    private fun selfSigned(priv: PrivateKey, pub: PublicKey): Certificate {
        val sigAlg = der(0x30, cat(der(0x06, byteArrayOf(0x2a, 0x86.toByte(), 0x48, 0x86.toByte(), 0xf7.toByte(), 0x0d, 0x01, 0x01, 0x0b)), der(0x05, ByteArray(0))))
        val name = der(0x30, der(0x31, der(0x30, cat(der(0x06, byteArrayOf(0x55, 0x04, 0x03)), der(0x0c, "SecMon".toByteArray())))))
        val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val now = System.currentTimeMillis()
        val validity = der(0x30, cat(
            der(0x17, fmt.format(Date(now - 86_400_000L)).toByteArray()),
            der(0x17, fmt.format(Date(now + 3650L * 86_400_000L)).toByteArray())
        ))
        val serial = der(0x02, BigInteger.valueOf(now and 0x7fffffffL).toByteArray())
        val tbs = der(0x30, cat(der(0xa0, der(0x02, byteArrayOf(2))), serial, sigAlg, name, validity, name, pub.encoded))
        val sg = Signature.getInstance("SHA256withRSA")
        sg.initSign(priv)
        sg.update(tbs)
        val sig = sg.sign()
        val cert = der(0x30, cat(tbs, sigAlg, der(0x03, cat(byteArrayOf(0), sig))))
        return CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(cert))
    }
}
