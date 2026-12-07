package com.example.secmon.cli

import android.content.Context
import com.example.secmon.core.SessionManager
import com.example.secmon.model.Source
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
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
    }

    @Volatile
    var running = false
        private set
    private var server: ServerSocket? = null
    private val sockets = ConcurrentHashMap<String, Socket>()
    private val denied = setOf("conn approve", "conn block", "conn end", "cli token")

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
            val ss = ServerSocket(PORT, 5, InetAddress.getByName("127.0.0.1"))
            server = ss
            running = true
            thread(isDaemon = true) {
                while (running) {
                    val s = try { ss.accept() } catch (e: Exception) { break }
                    thread(isDaemon = true) { handle(s) }
                }
            }
        } catch (e: Exception) {
            running = false
        }
    }

    fun stop() {
        running = false
        runCatching { server?.close() }
        server = null
    }

    private fun handle(s: Socket) {
        var id: String? = null
        try {
            s.soTimeout = 15_000
            val line = s.getInputStream().bufferedReader().readLine() ?: return
            val w = s.getOutputStream().bufferedWriter()
            val sp = line.indexOf(' ')
            val tok = if (sp < 0) line else line.substring(0, sp)
            val cmd = if (sp < 0) "" else line.substring(sp + 1).trim()
            if (!MessageDigest.isEqual(tok.toByteArray(), token().toByteArray())) {
                sessions.end(sessions.open(Source.TERMUX, "rejected client :${s.port}", "wrong token"))
                Thread.sleep(1500)
                w.write("denied\n"); w.flush()
                return
            }
            val sid = sessions.open(
                Source.TERMUX, "loopback client :${s.port}", null,
                mapOf("remote port" to "${s.port}", "command" to cmd)
            )
            id = sid
            sockets[sid] = s
            val head = cmd.split(Regex("\\s+")).filter { it.isNotEmpty() }.dropWhile { it == "sec" }.take(2).joinToString(" ")
            val out = if (head in denied) "refused: not allowed from a remote shell" else registry.execute(cmd, sid)
            w.write(out + "\n"); w.flush()
        } catch (e: Exception) {
        } finally {
            id?.let { sessions.end(it) }
            runCatching { s.close() }
        }
    }
}
