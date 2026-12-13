package com.example.secmon.cli

import android.content.Context
import com.example.secmon.forensic.CaseStore
import com.example.secmon.forensic.Vault
import com.example.secmon.model.Tier

private fun kb(n: Long) = if (n >= 1_048_576) "%.1f MB".format(n / 1_048_576.0) else "%.0f KB".format(n / 1024.0)

class VaultStatusCmd(private val ctx: Context) : Command {
    override val name = "vault status"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        Vault.init(ctx)
        val s = Vault.stats()
        return CommandResult(
            "items ${s.items}  unique files ${s.objects}\nbefore ${kb(s.raw)}  on disk ${kb(s.stored)}\nencryption AES-256-GCM, ${Vault.keyHardware()}\n" +
                s.byKind.entries.joinToString("\n") { "  ${it.key}: ${it.value}" }
        )
    }
}

/** `vault list [kind]` lists catalogued items (artifact, bundle, report, evidence, snapshot, crash). */
class VaultListCmd(private val ctx: Context) : Command {
    override val name = "vault list"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        Vault.init(ctx)
        val l = Vault.list(a.positional.firstOrNull(), null, null, 60)
        return CommandResult(if (l.isEmpty()) "Nothing saved." else l.joinToString("\n") { "#${it.id}  ${CaseStore.iso(it.created)}  ${it.kind}  ${kb(it.size)}  ${it.name}" })
    }
}

class VaultSearchCmd(private val ctx: Context) : Command {
    override val name = "vault search"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        Vault.init(ctx)
        val q = a.positional.joinToString(" ")
        if (q.isBlank()) return CommandResult("Usage: vault search <text>")
        val l = Vault.list(null, null, q, 60)
        return CommandResult(if (l.isEmpty()) "No matches." else l.joinToString("\n") { "#${it.id}  ${it.kind}  ${it.name}  ${it.caseId}" })
    }
}

class VaultVerifyCmd(private val ctx: Context) : Command {
    override val name = "vault verify"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        Vault.init(ctx)
        val (n, bad) = Vault.verify()
        return CommandResult(if (bad.isEmpty()) "OK: $n stored files decrypt and match their hash." else "PROBLEMS in ${bad.size} of $n:\n" + bad.joinToString("\n"))
    }
}

/** `vault export <id>` writes a decrypted copy into Download/SecMon (read it from Termux at ~/storage/downloads/SecMon). */
class VaultExportCmd(private val ctx: Context) : Command {
    override val name = "vault export"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val id = a.positional.firstOrNull()?.removePrefix("#")?.toLongOrNull() ?: return CommandResult("Usage: vault export <id>   (ids from: vault list)")
        return CommandResult("Saved to " + Vault.export(ctx, id) + "\nIn Termux: ~/storage/downloads/SecMon/")
    }
}

/**
 * `vault import` brings plain files into the vault, re-encrypted under this phone's key.
 * With no argument it imports everything in Download/SecMon that is not already catalogued
 * (the phone-to-phone path: copy the old phone's exports there first). With a path it imports
 * that one file, if the app can read it. Importing the same file twice is harmless.
 */
class VaultImportCmd(private val ctx: Context) : Command {
    override val name = "vault import"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        Vault.init(ctx)
        val path = a.positional.joinToString(" ").trim()
        if (path.isEmpty()) {
            val (imported, skipped) = Vault.importFromDownloads(ctx)
            return CommandResult(
                if (imported == 0 && skipped == 0) "Nothing in Download/SecMon to import. Export from the old phone, copy the files to Download/SecMon here, then run: vault import"
                else "Imported $imported file(s) from Download/SecMon, skipped $skipped already in the vault."
            )
        }
        val f = java.io.File(path)
        if (!f.isFile) return CommandResult("No readable file at $path. Put it in Download/SecMon and run plain: vault import")
        val item = Vault.importFile(ctx, f, note = "imported from $path")
        return CommandResult(
            if (item == null) "Already in the vault: ${f.name}"
            else "Imported #${item.id}  ${item.kind}  ${kb(item.size)}  ${item.name}\nsha256 ${item.sha}"
        )
    }
}

class VaultSnapshotCmd(private val ctx: Context) : Command {
    override val name = "vault snapshot"
    override val tier = Tier.NORMAL
    override fun run(a: Args) = CommandResult("Saved ${Vault.snapshot(ctx)} items.")
}

/** `vault prune [days]` deletes snapshots and crash logs older than N days (default 90). Cases, bundles and reports are never pruned. */
class VaultPruneCmd(private val ctx: Context) : Command {
    override val name = "vault prune"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        Vault.init(ctx)
        val d = a.positional.firstOrNull()?.toIntOrNull() ?: 90
        return CommandResult("Removed ${Vault.prune(d, "snapshot") + Vault.prune(d, "crash")} items older than $d days.")
    }
}

/** `safemode on|off|status` - one-tap lockdown for a threatening environment. Turning it on stops the Bridge, so the reply may be the last one until it is turned off in the app. */
class SafeModeCmd(private val ctx: Context) : Command {
    override val name = "safemode"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val sm = com.example.secmon.core.SafeMode
        return when (a.positional.firstOrNull()?.lowercase()) {
            "on" -> {
                sm.enable(ctx)
                CommandResult("Safe Mode ON. Bridge stopping, ADB 5555 closing, scanning paused, snapshot taken. Turn it off in the app (hold-to-confirm).")
            }
            "off" -> {
                sm.disable(ctx, restore = "norestore" !in a.flags)
                CommandResult("Safe Mode off." + if ("norestore" in a.flags) " Prior state not restored." else " Prior Bridge/scanning/DND restored where they were on.")
            }
            else -> CommandResult(sm.statusText())
        }
    }
}
