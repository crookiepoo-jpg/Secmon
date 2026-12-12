package com.example.secmon.forensic

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Packs a case into a signed, verifiable zip:
 *   manifest.json (+ manifest.sig, signer.pub.pem, signer.chain.pem), SHA256SUMS, events/custody/artifact logs,
 *   the collected artifacts, report.html and verify.sh.
 * manifest.json carries the hash of SHA256SUMS, and the signature covers manifest.json, so one signature covers everything.
 */
object Bundler {
    data class Result(val zip: File, val zipSha: String, val files: Int, val chain: String, val hw: String, val download: String?)

    fun build(ctx: Context, caseId: String, toDownloads: Boolean = true): Result {
        val c = CaseStore.get(caseId) ?: error("no such case")
        val ver = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
        val signer = Signer.ensure()
        CaseStore.custody("SecMon", "bundle build started", "signer=${signer.hardware}", caseId)
        val (chainOk, chainMsg) = CaseStore.verifyChain(caseId)

        val stamp = CaseStore.iso(System.currentTimeMillis()).replace(":", "").replace("-", "")
        val base = File(ctx.filesDir, "cases/$caseId").also { it.mkdirs() }
        val dir = File(base, "bundle-$stamp").also { it.deleteRecursively(); it.mkdirs() }
        fun w(name: String, text: String) { File(dir, name).apply { parentFile?.mkdirs() }.writeText(text) }

        w("events.jsonl", CaseStore.eventsAsc(caseId).joinToString("\n") {
            JSONObject().put("id", it.id).put("ts", CaseStore.iso(it.ts)).put("kind", it.kind).put("subject", it.subject).put("detail", it.detail).toString()
        } + "\n")
        // custody.jsonl fields are exactly what the chain hash covers, so verify.sh can recompute it
        w("custody.jsonl", CaseStore.custodyLog(caseId).joinToString("\n") {
            JSONObject().put("case", caseId).put("ts", it.ts).put("actor", it.actor).put("action", it.action).put("detail", it.detail).put("prev", it.prev).put("hash", it.hash).toString()
        } + "\n")
        val arts = CaseStore.artifacts(caseId)
        w("artifacts.jsonl", arts.joinToString("\n") {
            JSONObject().put("name", it.name).put("sha256", it.sha256).put("size", it.size).put("how", it.cmd).put("ts", CaseStore.iso(it.ts)).toString()
        } + "\n")
        for (a in arts) {
            val dest = File(dir, "artifacts/${a.name}")
            if (a.path.startsWith("vault:")) Vault.copyTo(a.path.removePrefix("vault:"), dest)
            else { val f = File(a.path); if (f.exists()) f.copyTo(dest, overwrite = true) }
        }
        w("report.html", Report.html(c, signer.hardware, ver, chainOk, chainMsg))
        w("signer.pub.pem", signer.publicPem)
        w("signer.chain.pem", signer.chainPem)
        w("verify.sh", VERIFY_SH)

        // hashes of everything except the three files that sign it
        val skip = setOf("SHA256SUMS", "manifest.json", "manifest.sig")
        val files = dir.walkTopDown().filter { it.isFile && it.name !in skip }.sortedBy { rel(dir, it) }.toList()
        val sums = StringBuilder()
        val list = JSONArray()
        for (f in files) {
            val sha = Acquire.fileSha(f)
            sums.append("$sha  ${rel(dir, f)}\n")
            list.put(JSONObject().put("path", rel(dir, f)).put("sha256", sha).put("size", f.length()))
        }
        w("SHA256SUMS", sums.toString())
        val manifest = JSONObject()
            .put("format", "secmon-case-bundle/1")
            .put("case", JSONObject().put("id", c.id).put("name", c.name).put("examiner", c.examiner).put("org", c.org).put("opened", CaseStore.iso(c.opened)))
            .put("created", CaseStore.iso(System.currentTimeMillis()))
            .put("device", JSONObject().put("manufacturer", Build.MANUFACTURER).put("model", Build.MODEL).put("android", Build.VERSION.RELEASE).put("sdk", Build.VERSION.SDK_INT).put("patch", Build.VERSION.SECURITY_PATCH))
            .put("tool", "SecMon $ver")
            .put("signer", JSONObject().put("algorithm", "ECDSA-P256-SHA256").put("keyStore", signer.hardware).put("attestationChain", signer.attested))
            .put("custody", JSONObject().put("ok", chainOk).put("message", chainMsg))
            .put("sha256sumsSha256", Acquire.fileSha(File(dir, "SHA256SUMS")))
            .put("files", list)
        val mBytes = manifest.toString(2).toByteArray()
        File(dir, "manifest.json").writeBytes(mBytes)
        File(dir, "manifest.sig").writeBytes(Signer.sign(mBytes))

        val zip = File(base, "$caseId-$stamp.zip")
        ZipOutputStream(zip.outputStream().buffered()).use { z ->
            for (f in dir.walkTopDown().filter { it.isFile }.sortedBy { rel(dir, it) }) {
                z.putNextEntry(ZipEntry(rel(dir, f)))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
        val zipSha = Acquire.fileSha(zip)
        CaseStore.custody("SecMon", "bundle built", "${zip.name} sha256=$zipSha files=${files.size + 3}", caseId)
        File(base, "${zip.name}.sha256").writeText("$zipSha  ${zip.name}\n")
        var dl: String? = null
        if (toDownloads) {
            dl = try { Share.toDownloads(ctx, zip, "application/zip") } catch (e: Throwable) { null }
            runCatching { Share.toDownloads(ctx, File(base, "${zip.name}.sha256"), "text/plain") }
        }
        // keep the bundle in the encrypted vault, and leave no plaintext copy behind in the app folder
        runCatching { Vault.ingest(ctx, zip, "bundle", zip.name, caseId, "signed bundle sha256=$zipSha") }
        dir.deleteRecursively(); zip.delete(); File(base, "${zip.name}.sha256").delete()
        return Result(zip, zipSha, files.size + 3, chainMsg, signer.hardware, dl)
    }

    private fun rel(root: File, f: File) = f.relativeTo(root).path.replace(File.separatorChar, '/')

    /** Runs on any computer: sh verify.sh */
    private val VERIFY_SH = """#!/bin/sh
# SecMon evidence bundle check. Run inside the unpacked bundle:  sh verify.sh
cd "${'$'}(dirname "${'$'}0")" || exit 2
bad=0
echo "== 1. signature on manifest.json =="
if command -v openssl >/dev/null 2>&1; then
  if openssl dgst -sha256 -verify signer.pub.pem -signature manifest.sig manifest.json >/dev/null 2>&1; then echo "OK: signature is valid for the included public key"; else echo "FAIL: signature does not match manifest.json"; bad=1; fi
else echo "SKIPPED: openssl not found"; fi
echo "== 2. SHA256SUMS is the one the manifest names =="
want=${'$'}(grep -o '"sha256sumsSha256": *"[0-9a-f]*"' manifest.json | grep -o '[0-9a-f]\{64\}')
have=${'$'}(sha256sum SHA256SUMS | cut -d' ' -f1)
if [ -n "${'$'}want" ] && [ "${'$'}want" = "${'$'}have" ]; then echo "OK"; else echo "FAIL: SHA256SUMS was changed"; bad=1; fi
echo "== 3. every file matches its hash =="
if sha256sum -c SHA256SUMS 2>&1 | grep -v ': OK${'$'}'; then bad=1; else echo "OK: all files match"; fi
echo "== 4. chain of custody =="
if command -v python3 >/dev/null 2>&1; then
python3 - <<'PY' || bad=1
import json, hashlib, sys
prev = "0" * 64
n = 0
for line in open("custody.jsonl"):
    line = line.strip()
    if not line: continue
    r = json.loads(line); n += 1
    if r["prev"] != prev:
        print("FAIL: entry %d does not follow the previous one" % n); sys.exit(1)
    h = hashlib.sha256(("%s|%s|%s|%s|%s|%s" % (prev, r["case"], r["ts"], r["actor"], r["action"], r["detail"])).encode()).hexdigest()
    if h != r["hash"]:
        print("FAIL: entry %d was edited" % n); sys.exit(1)
    prev = r["hash"]
print("OK: %d entries, head %s" % (n, prev[:16]))
PY
else echo "SKIPPED: python3 not found"; fi
if [ "${'$'}bad" = 0 ]; then echo; echo "RESULT: bundle is intact"; else echo; echo "RESULT: PROBLEMS FOUND"; fi
exit ${'$'}bad
"""
}
