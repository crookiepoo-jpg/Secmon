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

/** `sec adb info` prints the live pairing and connect addresses found on this phone (used by adbhook.sh). */
class AdbInfoCmd : Command {
    override val name = "adb info"
    override val tier = Tier.NORMAL
    override fun run(a: Args) = CommandResult(com.example.secmon.core.AdbHelper.info())
}

/** `sec map key paste` saves a Google Map Tiles API key from the clipboard. `sec map key clear` removes it. */
class MapKeyCmd(private val ctx: Context) : Command {
    override val name = "map key"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val arg = a.positional.firstOrNull()
            ?: return CommandResult("Usage: map key paste | map key clear | map key <KEY>\n" + com.example.secmon.geo.TileLayer.status())
        val key = when (arg) {
            "clear" -> ""
            "paste" -> ctx.getSystemService(android.content.ClipboardManager::class.java)
                ?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
            else -> arg
        }
        if (arg == "paste" && key.isEmpty()) return CommandResult("Clipboard is empty. Copy your key first.")
        com.example.secmon.geo.TileLayer.setKey(key)
        return CommandResult(if (key.isEmpty()) "Google key removed." else "Google key saved (${key.length} chars).\n" + com.example.secmon.geo.TileLayer.status())
    }
}

/** `sec map base <off|esri|usgs|carto|gsat|groad>` picks the map underlay. */
class MapBaseCmd : Command {
    override val name = "map base"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val id = a.positional.firstOrNull() ?: return CommandResult(com.example.secmon.geo.TileLayer.status())
        com.example.secmon.geo.TileLayer.setBase(if (id == "off") "none" else id)
        return CommandResult(com.example.secmon.geo.TileLayer.status())
    }
}
