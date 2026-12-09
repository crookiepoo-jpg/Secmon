package com.example.secmon.cli

import com.example.secmon.model.Tier
import com.example.secmon.net.PacketStore
import com.example.secmon.net.SnifferState
import com.example.secmon.net.fmtBytes

class SniffStatusCmd : Command {
    override val name = "sniff status"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val all = PacketStore.snapshot()
        return CommandResult(
            "capture: ${if (SnifferState.running.value) "ON" else "off"}\n" +
                "packets kept: ${all.size}\nbytes: ${fmtBytes(PacketStore.totalBytes)}\n" +
                "flagged: ${all.count { it.flag != null }}\nQUIC blocked: ${SnifferState.blockQuic.value}"
        )
    }
}

class SniffDnsCmd : Command {
    override val name = "sniff dns"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val q = PacketStore.snapshot().filter { it.proto == "DNS" && it.info.startsWith("Query") }
            .takeLast(60).distinctBy { it.host }.takeLast(25)
        return CommandResult(q.joinToString("\n") { "${it.host}  (${it.app})" }.ifEmpty { "no DNS seen yet" })
    }
}

class SniffAppsCmd : Command {
    override val name = "sniff apps"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val by = PacketStore.snapshot().groupBy { it.app }
            .map { (app, l) -> Triple(app, l.filter { it.out }.sumOf { it.length.toLong() }, l.filter { !it.out }.sumOf { it.length.toLong() }) }
            .sortedByDescending { it.second + it.third }.take(15)
        return CommandResult(by.joinToString("\n") { "${it.first}  up ${fmtBytes(it.second)}  down ${fmtBytes(it.third)}" }.ifEmpty { "no traffic captured" })
    }
}
