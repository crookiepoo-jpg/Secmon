package com.example.secmon.cli

import android.content.Context
import com.example.secmon.core.PerfAudit
import com.example.secmon.model.Tier

/** `sec perf` prints the efficiency and UX audit. `sec perf reset` starts a fresh measurement window. */
class PerfCmd(private val ctx: Context) : Command {
    override val name = "perf"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        if (a.positional.firstOrNull() == "reset") {
            PerfAudit.reset()
            return CommandResult("perf window reset. Use the app, then run: sec perf")
        }
        val r = PerfAudit.report(ctx)
        return CommandResult(r.text, r.json)
    }
}
