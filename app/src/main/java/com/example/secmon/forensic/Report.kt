package com.example.secmon.forensic

import android.os.Build

/** Builds a self-contained HTML report of a case: scope, method, findings, timeline, artifacts with hashes, custody log, limits. */
object Report {
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun html(c: CaseStore.Case, signerHw: String, appVersion: String, chainOk: Boolean, chainMsg: String): String {
        val ev = CaseStore.eventsAsc(c.id)
        val cu = CaseStore.custodyLog(c.id)
        val ar = CaseStore.artifacts(c.id)
        val findings = ev.filter { it.detail.contains("flag=") }
        val notes = ev.filter { it.kind == "note" }
        val sb = StringBuilder()
        sb.append("""<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${esc(c.name)} - ${esc(c.id)}</title>
<style>
body{font:14px/1.5 -apple-system,Segoe UI,Roboto,sans-serif;color:#111;max-width:900px;margin:0 auto;padding:24px}
h1{font-size:26px;margin:0}h2{font-size:17px;border-bottom:2px solid #111;padding-bottom:4px;margin-top:30px}
table{border-collapse:collapse;width:100%;font-size:12px}td,th{border:1px solid #ccc;padding:4px 6px;text-align:left;vertical-align:top}
th{background:#f0f0f0}.m{font-family:ui-monospace,Menlo,monospace;font-size:11px;word-break:break-all}
.ok{color:#087f46;font-weight:600}.bad{color:#b00020;font-weight:600}.meta td:first-child{width:170px;font-weight:600}
@media print{body{padding:0}h2{page-break-after:avoid}tr{page-break-inside:avoid}}
</style></head><body>
<h1>Digital evidence report</h1>
<p>${esc(c.name)}</p>
<table class="meta">
<tr><td>Case ID</td><td class="m">${esc(c.id)}</td></tr>
<tr><td>Examiner</td><td>${esc(c.examiner)}${if (c.org.isNotEmpty()) ", " + esc(c.org) else ""}</td></tr>
<tr><td>Case opened (UTC)</td><td>${CaseStore.iso(c.opened)}</td></tr>
<tr><td>Report generated (UTC)</td><td>${CaseStore.iso(System.currentTimeMillis())}</td></tr>
<tr><td>Device</td><td>${esc(Build.MANUFACTURER)} ${esc(Build.MODEL)}, Android ${esc(Build.VERSION.RELEASE)} (SDK ${Build.VERSION.SDK_INT}), patch ${esc(Build.VERSION.SECURITY_PATCH)}</td></tr>
<tr><td>Tool</td><td>SecMon $appVersion</td></tr>
<tr><td>Signing key</td><td>EC P-256 in Android Keystore: ${esc(signerHw)}</td></tr>
<tr><td>Custody chain</td><td class="${if (chainOk) "ok" else "bad"}">${esc(chainMsg)}</td></tr>
</table>
<h2>1. Summary</h2>
<p>${ev.size} recorded events, ${findings.size} with a finding flag, ${notes.size} examiner notes, ${ar.size} collected artifacts, ${cu.size} custody entries.</p>
<h2>2. Method</h2>
<p>SecMon observed this device's network, Wi-Fi, Bluetooth, NFC and app activity and recorded each connection and each change to it
(opened, approved, flagged, ended) as an event with a UTC timestamp. Artifacts were collected read-only through Android's public APIs and, where an
ADB link was available, through standard shell commands. Each artifact was hashed with SHA-256 when collected. Every action was written to a custody log in which each entry's
hash covers the previous entry, so a later change to any earlier entry is detectable. The evidence bundle's manifest is signed with a key held in the device's Keystore.</p>
<h2>3. Findings</h2>""")
        if (findings.isEmpty()) sb.append("<p>No flagged activity was recorded.</p>") else {
            sb.append("<table><tr><th>Time (UTC)</th><th>Type</th><th>Subject</th><th>Detail</th></tr>")
            for (e in findings) sb.append("<tr><td>${CaseStore.iso(e.ts)}</td><td>${esc(e.kind)}</td><td>${esc(e.subject)}</td><td>${esc(e.detail)}</td></tr>")
            sb.append("</table>")
        }
        sb.append("<h2>4. Examiner notes</h2>")
        if (notes.isEmpty()) sb.append("<p>None.</p>") else {
            sb.append("<table><tr><th>Time (UTC)</th><th>Note</th></tr>")
            for (e in notes) sb.append("<tr><td>${CaseStore.iso(e.ts)}</td><td>${esc(e.detail)}</td></tr>")
            sb.append("</table>")
        }
        sb.append("<h2>5. Artifacts</h2><table><tr><th>File</th><th>Collected by</th><th>Size</th><th>SHA-256</th></tr>")
        for (a in ar) sb.append("<tr><td>${esc(a.name)}</td><td class=\"m\">${esc(a.cmd)}</td><td>${a.size}</td><td class=\"m\">${a.sha256}</td></tr>")
        sb.append("</table><h2>6. Timeline</h2><table><tr><th>Time (UTC)</th><th>Type</th><th>Subject</th><th>Detail</th></tr>")
        for (e in ev.take(2000)) sb.append("<tr><td>${CaseStore.iso(e.ts)}</td><td>${esc(e.kind)}</td><td>${esc(e.subject)}</td><td>${esc(e.detail.take(400))}</td></tr>")
        if (ev.size > 2000) sb.append("<tr><td colspan=4>${ev.size - 2000} more events are in events.jsonl</td></tr>")
        sb.append("</table><h2>7. Chain of custody</h2><table><tr><th>#</th><th>Time (UTC)</th><th>Actor</th><th>Action</th><th>Detail</th><th>Hash</th></tr>")
        for ((i, r) in cu.withIndex()) sb.append("<tr><td>${i + 1}</td><td>${CaseStore.iso(r.ts)}</td><td>${esc(r.actor)}</td><td>${esc(r.action)}</td><td>${esc(r.detail.take(300))}</td><td class=\"m\">${r.hash.take(16)}</td></tr>")
        sb.append("""</table>
<h2>8. Verifying this evidence</h2>
<p>Unpack the bundle on any computer and run <span class="m">sh verify.sh</span>. It checks every file against SHA256SUMS, checks the signature on manifest.json with the included public key,
and recomputes the custody chain when python3 is present.</p>
<h2>9. Limitations</h2>
<p>This is a logical, user-level collection. It does not image storage, recover deleted data or read other apps' private files, and it cannot see activity that an app
with higher privileges hides. Signal-based distances are estimates. A phone that is already compromised at system level could feed false data to any app. The
signature proves the bundle was not changed after export and came from this phone's key; it does not prove the phone was clean. Results should be reviewed by a qualified examiner.</p>
</body></html>""")
        return sb.toString()
    }
}
