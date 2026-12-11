package com.example.secmon.cli

import com.example.secmon.core.DebugLog
import com.example.secmon.core.Guard
import com.example.secmon.model.Tier

/** Wraps a command so an exception becomes an error message instead of killing the bridge connection. */
class Safe(private val c: Command) : Command {
    override val name = c.name
    override val tier: Tier = c.tier
    override fun run(a: Args): CommandResult = try {
        c.run(a)
    } catch (e: Throwable) {
        Guard.record("cmd:${c.name}", e)
        DebugLog.d("cli", "${c.name} failed: ${e.javaClass.simpleName} ${e.message}")
        CommandResult("error in '${c.name}': ${e.javaClass.simpleName} ${e.message ?: ""}".trim())
    }
}
