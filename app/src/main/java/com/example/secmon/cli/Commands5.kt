package com.example.secmon.cli

import android.content.Context
import com.example.secmon.forensic.Acquire
import com.example.secmon.forensic.Bundler
import com.example.secmon.forensic.CaseStore
import com.example.secmon.model.Tier

private fun need(): CaseStore.Case? = CaseStore.active()
private const val NONE = "No open case. Run: case new <name> [examiner]"

/** `case new <name> [examiner]` opens a case and starts recording into it. */
class CaseNewCmd : Command {
    override val name = "case new"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val p = a.positional
        if (p.isEmpty()) return CommandResult("Usage: case new <name> [examiner]")
        val c = CaseStore.open(p[0], p.drop(1).joinToString(" "))
        return CommandResult("Case ${c.id} opened: ${c.name}")
    }
}

class CaseStatusCmd : Command {
    override val name = "case status"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val c = need() ?: return CommandResult(NONE)
        val (ok, m) = CaseStore.verifyChain(c.id)
        return CommandResult(
            "${c.id}  ${c.name}\nexaminer ${c.examiner}  opened ${CaseStore.iso(c.opened)}\n" +
                "events ${CaseStore.count("events", c.id)}  artifacts ${CaseStore.count("artifacts", c.id)}  custody ${CaseStore.count("custody", c.id)}\n" +
                "chain ${if (ok) "ok" else "BROKEN"}: $m"
        )
    }
}

class CaseListCmd : Command {
    override val name = "case list"
    override val tier = Tier.NORMAL
    override fun run(a: Args) = CommandResult(CaseStore.all().joinToString("\n") { "${it.id}  ${if (it.closed != null) "closed" else "open  "}  ${it.name}" }.ifEmpty { "No cases." })
}

class CaseNoteCmd : Command {
    override val name = "case note"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val c = need() ?: return CommandResult(NONE)
        val t = a.positional.joinToString(" ").trim()
        if (t.isEmpty()) return CommandResult("Usage: case note <text>")
        CaseStore.note(t, c.examiner)
        return CommandResult("Note added.")
    }
}

/** `case acquire [adb]` collects device, apps, network and self-test state; with `adb` it also runs the shell collection. */
class CaseAcquireCmd(private val ctx: Context) : Command {
    override val name = "case acquire"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        need() ?: return CommandResult(NONE)
        val latch = java.util.concurrent.CountDownLatch(1)
        var out = ""
        Acquire.start(ctx, a.positional.firstOrNull() == "adb") { out = it; latch.countDown() }
        if (!latch.await(600, java.util.concurrent.TimeUnit.SECONDS)) return CommandResult("Still running. Check: case status")
        return CommandResult(out)
    }
}

class CaseVerifyCmd : Command {
    override val name = "case verify"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val c = need() ?: return CommandResult(NONE)
        val (ok, m) = CaseStore.verifyChain(c.id)
        CaseStore.custody(c.examiner, "chain verified", m)
        return CommandResult((if (ok) "OK " else "FAIL ") + m)
    }
}

/** `case bundle` builds the signed zip and copies it to Download/SecMon. */
class CaseBundleCmd(private val ctx: Context) : Command {
    override val name = "case bundle"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val c = need() ?: return CommandResult(NONE)
        val r = Bundler.build(ctx, c.id)
        return CommandResult("${r.zip.name}\nsha256 ${r.zipSha}\nsigned by ${r.hw}\nchain ${r.chain}\n${r.download ?: "not copied to Downloads"}")
    }
}

class CaseSearchCmd : Command {
    override val name = "case search"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val c = need() ?: return CommandResult(NONE)
        val q = a.positional.joinToString(" ")
        if (q.isBlank()) return CommandResult("Usage: case search <words>")
        val r = CaseStore.search(c.id, q)
        return CommandResult(if (r.isEmpty()) "No matches." else r.joinToString("\n") { "${CaseStore.iso(it.ts)}  ${it.kind}  ${it.subject}" })
    }
}

class CaseCloseCmd : Command {
    override val name = "case close"
    override val tier = Tier.NORMAL
    override fun run(a: Args): CommandResult {
        val c = need() ?: return CommandResult(NONE)
        CaseStore.close(c.id, c.examiner)
        return CommandResult("Case ${c.id} closed.")
    }
}
