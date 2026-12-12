package com.example.secmon.core

import android.content.Context
import android.os.Build
import com.example.secmon.model.Connection
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Evidence export: every record on one line, chained (each line's hash includes the one before it), then a
 * SHA-256 of the whole file in a sidecar. Changing, removing or reordering any record changes every later hash.
 */
object Evidence {
    data class Out(val path: String, val sha: String, val text: String, val records: Int)

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun sha(s: String) = hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray()))

    fun build(ctx: Context, conns: List<Connection>): Out {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val ver = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Throwable) { "?" }
        val sb = StringBuilder()
        sb.append("SecMon evidence export\n")
        sb.append("created: ${fmt.format(Date())}\n")
        sb.append("device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, SecMon $ver\n")
        sb.append("records: ${conns.size}\n\n")
        var prev = "0".repeat(64)
        for (c in conns.sortedBy { it.startedAt }) {
            val det = c.details.entries.sortedBy { it.key }.joinToString(";") { "${it.key}=${it.value}" }
            val line = "${fmt.format(Date(c.startedAt))} | ${c.source} | ${c.peer} | ${c.state} approved=${c.approved} access=${c.accessCount} " +
                "ended=${c.endedAt?.let { fmt.format(Date(it)) } ?: "-"} flag=${c.flagReason ?: "-"} | $det"
            prev = sha(prev + line)
            sb.append(line).append("\n  chain ").append(prev).append('\n')
        }
        sb.append("\nfinal chain: $prev\n")
        val text = sb.toString()
        val whole = sha(text)
        val dir = File(ctx.filesDir, "evidence").also { it.mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val f = File(dir, "evidence-$stamp.txt")
        f.writeText(text)
        File(dir, "evidence-$stamp.txt.sha256").writeText("$whole  evidence-$stamp.txt\n")
        val cid = com.example.secmon.forensic.CaseStore.activeId.value ?: ""
        val where = try {
            val a = com.example.secmon.forensic.Vault.ingest(ctx, f, "evidence", f.name, cid, "timeline export sha256=$whole", deleteSource = true)
            val sc = File(dir, "evidence-$stamp.txt.sha256")
            com.example.secmon.forensic.Vault.ingest(ctx, sc, "evidence", sc.name, cid, "hash of ${f.name}", deleteSource = true)
            "vault item #${a.id}"
        } catch (_: Throwable) { f.absolutePath }
        return Out(where, whole, text, conns.size)
    }
}
