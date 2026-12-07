package com.example.secmon.cli

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.example.secmon.core.SessionManager
import com.example.secmon.core.fmtTime
import com.example.secmon.defense.BundleVerifier
import com.example.secmon.detect.AppAuditor
import com.example.secmon.detect.NetAuditor
import com.example.secmon.model.Source
import com.example.secmon.model.Tier

class ConnShowCmd(private val s: SessionManager) : Command {
    override val name = "conn show"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val id = a.positional.firstOrNull() ?: return CommandResult("Usage: conn show <id>")
        val c = s.get(id) ?: return CommandResult("No connection $id")
        val lines = listOf(
            "id: ${c.id}", "source: ${c.source}", "peer: ${c.peer}", "state: ${c.state}",
            "started: ${fmtTime(c.startedAt)}", "last seen: ${fmtTime(c.lastSeen)}", "accesses: ${c.accessCount}"
        ) + listOfNotNull(c.flagReason?.let { "flag: $it" }) + c.details.map { "${it.key}: ${it.value}" }
        return CommandResult(lines.joinToString("\n"))
    }
}

class ConnEndCmd(private val s: SessionManager) : Command {
    override val name = "conn end"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val id = a.positional.firstOrNull() ?: return CommandResult("Usage: conn end <id>")
        if (s.get(id) == null) return CommandResult("No connection $id")
        s.end(id)
        return CommandResult("Ended $id")
    }
}

class ConnBlockCmd(private val s: SessionManager) : Command {
    override val name = "conn block"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val id = a.positional.firstOrNull() ?: return CommandResult("Usage: conn block <id>")
        if (s.get(id) == null) return CommandResult("No connection $id")
        s.block(id)
        return CommandResult("Blocked $id (its signal is now ignored)")
    }
}

class ScanStatusCmd(private val s: SessionManager) : Command {
    override val name = "scan status"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val live = s.connections.value.filter { it.endedAt == null }
        fun n(src: Source) = live.count { it.source == src }
        val flagged = live.count { it.flagged }
        return CommandResult(
            "BLE: ${n(Source.BLE)}\nWi-Fi: ${n(Source.WIFI)}\nNFC: ${n(Source.NFC)}\n" +
                "sensor events: ${n(Source.SENSOR)}\nflagged: $flagged"
        )
    }
}

class NetAuditCmd(private val auditor: NetAuditor) : Command {
    override val name = "net audit"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val f = auditor.run()
        return CommandResult(f.joinToString("\n") { "${if (it.suspicious) "WARN" else "ok  "}  ${it.key}: ${it.detail}" })
    }
}

class PermsAuditCmd(private val auditor: AppAuditor) : Command {
    override val name = "perms audit"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val all = auditor.run()
        val f = if ("--risky" in a.flags) all.filter { it.highRisk } else all
        return CommandResult(
            f.joinToString("\n") { "${if (it.highRisk) "HIGH" else "info"}  ${it.label} (${it.pkg}): ${it.issues.joinToString(", ")}" }
                .ifEmpty { "nothing found" }
        )
    }
}

class NfcServicesCmd(private val ctx: Context) : Command {
    override val name = "nfc services"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        @Suppress("DEPRECATION")
        val list = ctx.packageManager.queryIntentServices(
            Intent("android.nfc.cardemulation.action.HOST_APDU_SERVICE"), PackageManager.GET_META_DATA
        )
        return CommandResult(
            list.joinToString("\n") { "${it.serviceInfo.packageName}/${it.serviceInfo.name.substringAfterLast('.')}" }
                .ifEmpty { "no card emulation services" }
        )
    }
}

class BundleStatusCmd(private val ctx: Context) : Command {
    override val name = "bundle status"
    override val tier = Tier.NORMAL
    override fun run(a: Args) = CommandResult(BundleVerifier.status(ctx))
}

class CliTokenCmd(private val server: CliServer) : Command {
    override val name = "cli token"
    override val tier = Tier.NORMAL
    override fun run(a: Args) = CommandResult(
        "token: ${server.token()}\nbridge: 127.0.0.1:${CliServer.PORT} (${if (server.running) "on" else "off"})\n" +
            "in Termux: echo TOKEN > ~/.secmon_token"
    )
}
