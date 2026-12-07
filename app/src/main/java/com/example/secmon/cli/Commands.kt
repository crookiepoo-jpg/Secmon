package com.example.secmon.cli

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.secmon.core.SessionManager
import com.example.secmon.detect.IntegrityChecker
import com.example.secmon.model.Tier
import org.json.JSONObject

class IntegrityCheckCmd(private val ctx: Context) : Command {
    override val name = "integrity check"; override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val f = IntegrityChecker(ctx).run()
        val j = JSONObject(); f.forEach { j.put(it.key, it.value) }
        return CommandResult(f.entries.joinToString("\n") { "${if (it.value) "WARN" else "ok  "}  ${it.key}" }, j)
    }
}

class NetStatusCmd(private val ctx: Context) : Command {
    override val name = "net status"; override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val t = when {
            caps == null -> "offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            else -> "other"
        }
        return CommandResult("transport: $t", JSONObject().put("transport", t))
    }
}

class ConnListCmd(private val s: SessionManager) : Command {
    override val name = "conn list"; override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val list = s.connections.value
        return CommandResult(list.joinToString("\n") { "${it.id}  ${it.state.name.lowercase()}  ${it.source}  ${it.peer}" }.ifEmpty { "none" })
    }
}

class ConnApproveCmd(private val s: SessionManager) : Command {
    override val name = "conn approve"; override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val id = a.positional.firstOrNull() ?: return CommandResult("Usage: conn approve <id>")
        if (s.connections.value.none { it.id == id }) return CommandResult("No connection $id")
        s.approve(id); return CommandResult("Approved $id")
    }
}
