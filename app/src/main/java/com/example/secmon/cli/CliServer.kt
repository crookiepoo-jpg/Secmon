package com.example.secmon.cli

import android.content.Context
import com.example.secmon.core.SessionManager
import com.example.secmon.model.Source
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Loopback-only bridge so Termux (or adb forward) can run commands: "TOKEN command" per connection.
 * Off by default. Every client shows up as a Connection and every command is audit logged.
 */
class CliServer(
    private val ctx: Context,
    private val sessions: SessionManager,
    private val registry: CommandRegistry
) {
    companion object {
        const val PORT = 47821
        const val MAX_CLIENTS = 8
    }

    @Volatile
    var running = false
        private set

    /** Why the last start failed, or empty. */
    @Volatile
    var lastError = ""
        private set
    private var server: ServerSocket? = null
    private val sockets = ConcurrentHashMap<String, Socket>()
    private val denied = setOf("conn approve", "conn block", "conn end", "cli token")
    private val active = AtomicInteger(0)
    private val failures = ConcurrentLinkedDeque<Long>()

    init {
        sessions.endListeners.add { id -> runCatching { sockets.remove(id)?.close() } }
    }

    fun token(): String {
        val p = ctx.getSharedPreferences("cli", Context.MODE_PRIVATE)
        p.getString("token", null)?.let { return it }
        val t = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        p.edit().putString("token", t).apply()
        return t
    }

    fun start() {
        if (running) return
        try {
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT), 8)
            server = ss
            running = true
            lastError = ""
            thread(isDaemon = true, name = "cli-accept") {
                while (running) {
                    val s = try { ss.accept() } catch (e: Exception) { break }
                    // At most 8 clients at once; extra connections are dropped instead of piling up threads.
                    if (active.incrementAndGet() > MAX_CLIENTS) {
                        active.decrementAndGet()
                        runCatching { s.close() }
                        continue
                    }
                    thread(isDaemon = true, name = "cli-client") {
                        try { handle(s) } finally { active.decrementAndGet() }
                    }
                }
                running = false
            }
        } catch (e: Exception) {
            running = false
            lastError = "${e.javaClass.simpleName}: ${e.message}"
        }
    }

    fun stop() {
        running = false
        runCatching { server?.close() }
        server = null
        sockets.values.forEach { runCatching { it.close() } }
        sockets.clear()
    }

    /** One line of at most [max] bytes, or null if the client sent nothing or too much. */
    private fun readLine(s: Socket, max: Int): String? {
        val ins = s.getInputStream()
        val buf = ByteArrayOutputStream()
        while (buf.size() <= max) {
            val c = ins.read()
            if (c < 0) return if (buf.size() == 0) null else buf.toString("UTF-8")
            if (c == '\n'.code) return buf.toString("UTF-8").trimEnd('\r')
            buf.write(c)
        }
        return null
    }

    /** More than 8 wrong tokens in a minute pauses all clients for the rest of that minute. */
    private fun locked(): Boolean {
        val now = System.currentTimeMillis()
        while (true) {
            val f = failures.peekFirst() ?: break
            if (now - f > 60_000L) failures.pollFirst() else break
        }
        return failures.size >= 8
    }

    private fun handle(s: Socket) {
        var id: String? = null
        try {
            s.soTimeout = 15_000
            val line = readLine(s, 8192) ?: return
            val w = s.getOutputStream().bufferedWriter()
            if (locked()) {
                w.write("locked: too many wrong tokens, wait a minute\n"); w.flush()
                return
            }
            val sp = line.indexOf(' ')
            val tok = if (sp < 0) line else line.substring(0, sp)
            val cmd = if (sp < 0) "" else line.substring(sp + 1).trim()
            if (!MessageDigest.isEqual(tok.toByteArray(), token().toByteArray())) {
                failures.addLast(System.currentTimeMillis())
                sessions.end(sessions.open(Source.TERMUX, "rejected client :${s.port}", "wrong token"))
                Thread.sleep(1500)
                w.write("denied\n"); w.flush()
                return
            }
            val sid = sessions.open(
                Source.TERMUX, "loopback client :${s.port}", null,
                mapOf("remote port" to "${s.port}", "command" to cmd.take(200))
            )
            id = sid
            sockets[sid] = s
            val head = cmd.split(Regex("\\s+")).filter { it.isNotEmpty() }.dropWhile { it == "sec" }.take(2).joinToString(" ")
            val out = if (head in denied) "refused: not allowed from a remote shell"
            else try { registry.execute(cmd, sid) } catch (e: Throwable) { "error: ${e.javaClass.simpleName} ${e.message ?: ""}".trim() }
            w.write(out + "\n"); w.flush()
        } catch (e: Exception) {
        } finally {
            id?.let { sessions.end(it) }
            runCatching { s.close() }
        }
    }
}
