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
    override fun run(a: Args) = CommandResult(
        com.example.secmon.core.AdbHelper.info() +
            com.example.secmon.core.AdbAuth.status.value.let { if (it.isEmpty()) "" else "\n# prompt: $it" } +
            com.example.secmon.core.AdbPair.status.value.let { if (it.isEmpty()) "" else "\n# pair: $it" }
    )
}

/** `sec adb run [@host[:port]] <command>` runs one ADB shell command on this phone or another device. */
class AdbRunCmd(private val ctx: Context) : Command {
    override val name = "adb run"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val parts = a.positional.toMutableList()
        var t: com.example.secmon.core.AdbPair.Target? = null
        if (parts.isNotEmpty() && parts[0].startsWith("@")) t = com.example.secmon.core.AdbPair.parseTarget(parts.removeAt(0).drop(1))
        val cmd = parts.joinToString(" ").trim()
        if (cmd.isEmpty()) return CommandResult("Usage: adb run [@host[:port]] <shell command>   e.g. adb run @192.168.4.50 getprop ro.product.model")
        val latch = java.util.concurrent.CountDownLatch(1)
        var out = ""
        com.example.secmon.core.AdbPair.execOn(ctx, t, cmd) { out = it; latch.countDown() }
        if (!latch.await(75, java.util.concurrent.TimeUnit.SECONDS)) return CommandResult("Timed out after 75 s")
        return CommandResult(out)
    }
}

/** `sec adb scan` lists devices on this Wi-Fi with classic ADB open (TCP 5555) and Wireless debugging services. */
class AdbScanCmd(private val ctx: Context) : Command {
    override val name = "adb scan"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val latch = java.util.concurrent.CountDownLatch(1)
        com.example.secmon.core.AdbPair.sweep(ctx) { latch.countDown() }
        latch.await(30, java.util.concurrent.TimeUnit.SECONDS)
        val l = com.example.secmon.core.AdbPair.found.value
        return CommandResult(if (l.isEmpty()) "No devices with ADB open found." else l.joinToString("\n"))
    }
}

/** `sec adb locate [@host]` prints model, Bluetooth and Wi-Fi addresses and signal of a device, to find it in the room. */
class AdbLocateCmd(private val ctx: Context) : Command {
    override val name = "adb locate"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val t = a.positional.firstOrNull()?.let { if (it.startsWith("@")) com.example.secmon.core.AdbPair.parseTarget(it.drop(1)) else null }
        val latch = java.util.concurrent.CountDownLatch(1)
        var out = ""
        com.example.secmon.core.AdbPair.locate(ctx, t) { out = it; latch.countDown() }
        if (!latch.await(75, java.util.concurrent.TimeUnit.SECONDS)) return CommandResult("Timed out after 75 s")
        val bt = com.example.secmon.core.AdbPair.btAddr.value
        return CommandResult(out + if (bt != null) "\n\nTrack it by Bluetooth: ble track $bt" else "\n\nNo Bluetooth address found.")
    }
}

/** `sec adb pair <code>` pairs this app with the open Wireless debugging pairing dialog, then opens TCP 5555. */
class AdbPairCmd(private val ctx: Context) : Command {
    override val name = "adb pair"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val code = a.positional.firstOrNull()?.filter { it.isDigit() }
        if (code.isNullOrEmpty()) return CommandResult("Usage: adb pair <6-digit code>   (open Pair device with pairing code first)")
        val p = com.example.secmon.core.AdbHelper.pairing.value
            ?: return CommandResult("No pairing dialog found. Open Wireless debugging > Pair device with pairing code, then retry.")
        com.example.secmon.core.AdbPair.pair(ctx, p.host, p.port, code, null)
        return CommandResult("Pairing started. Check progress with: adb info")
    }
}

/** `sec adb prompt` makes the phone show Android's approve dialog for SecMon's own ADB key. */
class AdbPromptCmd(private val ctx: Context) : Command {
    override val name = "adb prompt"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val c = com.example.secmon.core.AdbHelper.connect.value
        com.example.secmon.core.AdbAuth.prompt(ctx, c?.host, c?.port)
        return CommandResult("Asking the phone to show the approve dialog. Look at the phone, then run: adb info")
    }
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

/** `sec map base <off|esri|usgs|edark|estreet|gsat|groad>` picks the map underlay. */
class MapBaseCmd : Command {
    override val name = "map base"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val id = a.positional.firstOrNull() ?: return CommandResult(com.example.secmon.geo.TileLayer.status())
        com.example.secmon.geo.TileLayer.setBase(if (id == "off") "none" else id)
        return CommandResult(com.example.secmon.geo.TileLayer.status())
    }
}

/** `sec lan scan` scans the Wi-Fi network (15 to 30 s). */
class LanScanCmd(private val ctx: Context, private val sessions: com.example.secmon.core.SessionManager) : Command {
    override val name = "lan scan"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val r = com.example.secmon.detect.LanScanner.scan(ctx, sessions)
        return CommandResult(com.example.secmon.detect.LanScanner.render(r))
    }
}

/** `sec lan list` shows the last scan without scanning again. */
class LanListCmd : Command {
    override val name = "lan list"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val s = com.example.secmon.detect.LanScanner
        return CommandResult(if (s.last.isEmpty()) "No scan yet. Run: lan scan" else s.render(s.last))
    }
}

/** `sec help` lists topics; `sec help <id>` explains one, including its command-line version. */
class HelpCmd : Command {
    override val name = "help"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val id = a.positional.firstOrNull() ?: return CommandResult(com.example.secmon.core.Help.index())
        val t = com.example.secmon.core.Help.topic(id)
            ?: com.example.secmon.core.Help.topics.firstOrNull { it.title.contains(id, true) || it.id.contains(id, true) }
            ?: return CommandResult("No topic '$id'. Run: help")
        return CommandResult(com.example.secmon.core.Help.render(t))
    }
}

/** `sec ble track <address>` starts close-in tracking, `ble status` shows guidance, `ble stop` ends it. */
class BleTrackCmd(private val ctx: Context) : Command {
    override val name = "ble track"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val addr = a.positional.firstOrNull()?.uppercase() ?: return CommandResult("Usage: ble track <address>   (see: lan list / scan status / map [list])")
        com.example.secmon.geo.BleTracker.start(ctx, addr, addr, null, null)
        return CommandResult("Tracking $addr. Walk slowly with the map open, then run: ble status")
    }
}

class BleStatusCmd : Command {
    override val name = "ble status"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val s = com.example.secmon.geo.BleTracker.state.value ?: return CommandResult("Not tracking. Run: ble track <address>")
        val f = com.example.secmon.geo.LocationTracker.fix.value
        val lines = com.example.secmon.geo.BleTracker.guidance(s, f?.lat, f?.lon, System.currentTimeMillis())
        val fix = if (s.estLat != null && s.estLon != null) "fix %.6f,%.6f +/- %.0f m".format(s.estLat, s.estLon, s.errM) else "no fix yet"
        return CommandResult("tracking ${s.label}  ${s.smooth.toInt()} dBm  ${s.samples.size} points  $fix\n" + lines.joinToString("\n") { "- $it" })
    }
}

class BleStopCmd(private val ctx: Context) : Command {
    override val name = "ble stop"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        com.example.secmon.geo.BleTracker.stop(ctx)
        return CommandResult("Tracking stopped.")
    }
}

/** `sec selftest [deep]` checks every feature and prints the fix for anything wrong. `sec crash [clear]` shows recorded crashes. */
class SelfTestCmd(private val ctx: Context) : Command {
    override val name = "selftest"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val first = a.positional.firstOrNull()
        if (first == "dive") {
            val q = a.positional.drop(1).joinToString(" ").lowercase().trim()
            val all = com.example.secmon.core.SelfTest.run(ctx, false)
            if (q.isEmpty()) return CommandResult("Usage: selftest dive <part of a name>, for example: selftest dive bluetooth\n" + all.joinToString("\n") { "  ${it.area}/${it.name}" })
            val hit = all.firstOrNull { "${it.area}/${it.name}".lowercase().contains(q) } ?: return CommandResult("No check matches '$q'")
            return CommandResult("[${hit.s.name}] ${hit.area}/${hit.name}\n\n" + com.example.secmon.core.SelfTest.dive(ctx, hit))
        }
        val deep = first == "deep"
        return CommandResult(com.example.secmon.core.SelfTest.render(com.example.secmon.core.SelfTest.run(ctx, deep)))
    }
}

class CrashCmd : Command {
    override val name = "crash"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        if (a.positional.firstOrNull() == "clear") { com.example.secmon.core.Guard.clear(); return CommandResult("crash log cleared") }
        return CommandResult(com.example.secmon.core.Guard.readLog())
    }
}
