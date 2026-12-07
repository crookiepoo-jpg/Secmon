package com.example.secmon.cli

import com.example.secmon.core.SessionManager
import com.example.secmon.model.Tier
import org.json.JSONObject

class Args(val positional: List<String>, val flags: Set<String>)
data class CommandResult(val text: String, val json: JSONObject = JSONObject().put("output", text))
interface Command { val name: String; val tier: Tier; fun run(a: Args): CommandResult }

class AuditEntry(val time: Long, val sessionId: String, val line: String, val outcome: String)

/** The one command layer. UI console, Termux socket and Shizuku/root all call execute(). */
class CommandRegistry(private val sessions: SessionManager, var currentTier: Tier = Tier.NORMAL) {
    private val commands = mutableListOf<Command>()
    val audit = mutableListOf<AuditEntry>()

    fun register(c: Command) = commands.add(c)

    fun execute(line: String, sessionId: String): String {
        val tokens = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.dropWhile { it == "sec" }
        val cmd = commands.filter { c -> c.name.split(" ").let { n -> tokens.take(n.size) == n } }
            .maxByOrNull { it.name.length }
        val outcome: String
        val out = when {
            cmd == null -> { outcome = "unknown"; "Unknown command. Try: " + commands.joinToString { it.name } }
            currentTier < cmd.tier -> { outcome = "denied"; "Needs ${cmd.tier} access. Current: $currentTier." }
            else -> {
                val rest = tokens.drop(cmd.name.split(" ").size)
                val args = Args(rest.filterNot { it.startsWith("--") }, rest.filter { it.startsWith("--") }.toSet())
                val r = cmd.run(args); outcome = "ok"
                if ("--json" in args.flags) r.json.toString(2) else r.text
            }
        }
        audit.add(AuditEntry(System.currentTimeMillis(), sessionId, line, outcome))
        sessions.recordAccess(sessionId)
        return out
    }
}
