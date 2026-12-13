package com.example.secmon.forensic

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.example.secmon.AppGraph
import com.example.secmon.core.DeviceBook
import com.example.secmon.core.Score
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The vault: one private folder the app creates for everything it saves.
 *  - Stored once: files are named by their SHA-256, so the same content is never stored twice
 *  - Compressed: text-like files are gzipped before storing
 *  - Encrypted: AES-256-GCM in 1 MB records, with a key held in the Android Keystore (not exportable)
 *  - Catalogued: a database lists every item (kind, name, case, date, size, hash) so it can be browsed, searched, verified and exported
 * Layout:  filesDir/vault/objects/<aa>/<sha256>.smv   and   databases/vault.db
 */
object Vault {
    data class Item(val id: Long, val kind: String, val name: String, val caseId: String, val created: Long, val size: Long, val stored: Long, val sha: String, val note: String)
    data class Stats(val items: Int, val objects: Int, val raw: Long, val stored: Long, val byKind: Map<String, Int>)

    val version = MutableStateFlow(0)
    private const val ALIAS = "secmon_vault_v1"
    private const val CHUNK = 1 shl 20
    private val MAGIC = byteArrayOf('S'.code.toByte(), 'M'.code.toByte(), 'V'.code.toByte(), '1'.code.toByte())
    private var helper: Helper? = null
    private var root: File? = null
    private var appCtx: Context? = null

    private class Helper(c: Context) : SQLiteOpenHelper(c, "vault.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE items(id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT, name TEXT, case_id TEXT, created INTEGER, size INTEGER, stored INTEGER, sha TEXT, note TEXT)")
            db.execSQL("CREATE INDEX it_kind ON items(kind, created)")
            db.execSQL("CREATE INDEX it_sha ON items(sha)")
            db.execSQL("CREATE INDEX it_case ON items(case_id)")
        }
        override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {}
    }

    @Synchronized fun init(ctx: Context) {
        if (helper != null) return
        appCtx = ctx.applicationContext
        helper = Helper(appCtx!!)
        root = File(appCtx!!.filesDir, "vault").also { File(it, "objects").mkdirs(); File(it, ".nomedia").writeText("") }
    }

    private fun db() = helper!!.writableDatabase
    private fun objFile(sha: String) = File(root, "objects/${sha.substring(0, 2)}/$sha.smv")

    // ---- key ----
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        for (sb in listOf(true, false)) {
            try {
                val b = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256)
                if (sb && android.os.Build.VERSION.SDK_INT >= 28) b.setIsStrongBoxBacked(true)
                val g = javax.crypto.KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                g.init(b.build())
                return g.generateKey()
            } catch (_: Throwable) { runCatching { ks.deleteEntry(ALIAS) } }
        }
        throw IllegalStateException("this phone would not create a Keystore key for the vault")
    }

    // ---- encrypted chunk streams ----
    private class EncOut(private val out: OutputStream, private val key: SecretKey) : OutputStream() {
        private val buf = ByteArray(CHUNK)
        private var n = 0
        private var idx = 0
        override fun write(b: Int) { if (n == CHUNK) flushChunk(); buf[n++] = b.toByte() }
        override fun write(b: ByteArray, off: Int, len: Int) {
            var o = off; var l = len
            while (l > 0) {
                if (n == CHUNK) flushChunk()
                val c = minOf(l, CHUNK - n)
                System.arraycopy(b, o, buf, n, c); n += c; o += c; l -= c
            }
        }
        private fun flushChunk() {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key)
            c.updateAAD(ByteBuffer.allocate(4).putInt(idx).array())
            val ct = c.doFinal(buf, 0, n)
            out.write(ByteBuffer.allocate(4).putInt(ct.size).array()); out.write(c.iv); out.write(ct)
            idx++; n = 0
        }
        override fun close() { if (n > 0 || idx == 0) flushChunk(); out.close() }
    }

    private class DecIn(private val inp: InputStream, private val key: SecretKey) : InputStream() {
        private var cur = ByteArray(0)
        private var pos = 0
        private var idx = 0
        private var eof = false
        private fun fill(): Boolean {
            if (eof) return false
            val h = ByteArray(4)
            if (readFull(h) < 4) { eof = true; return false }
            val len = ByteBuffer.wrap(h).int
            if (len < 16 || len > CHUNK + 64) throw java.io.IOException("damaged vault record")
            val iv = ByteArray(12); if (readFull(iv) < 12) throw java.io.IOException("truncated")
            val ct = ByteArray(len); if (readFull(ct) < len) throw java.io.IOException("truncated")
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            c.updateAAD(ByteBuffer.allocate(4).putInt(idx).array())
            cur = c.doFinal(ct); pos = 0; idx++
            return true
        }
        private fun readFull(b: ByteArray): Int { var t = 0; while (t < b.size) { val r = inp.read(b, t, b.size - t); if (r < 0) break; t += r }; return t }
        override fun read(): Int { while (pos >= cur.size) { if (!fill()) return -1 }; return cur[pos++].toInt() and 0xff }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            while (pos >= cur.size) { if (!fill()) return -1 }
            val c = minOf(len, cur.size - pos); System.arraycopy(cur, pos, b, off, c); pos += c; return c
        }
        override fun close() = inp.close()
    }

    private val NO_GZIP = setOf("zip", "gz", "apk", "png", "jpg", "jpeg", "mp4", "pcap")
    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(65536); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return CaseStore.hex(md.digest())
    }

    /** Stores a file (once per unique content) and lists it in the catalog. */
    @Synchronized fun ingest(ctx: Context, src: File, kind: String, name: String = src.name, caseId: String = "", note: String = "", deleteSource: Boolean = false): Item {
        init(ctx)
        val sha = sha256(src)
        val of = objFile(sha)
        if (!of.exists()) {
            of.parentFile?.mkdirs()
            val tmp = File(of.parentFile, "$sha.tmp")
            val gz = src.extension.lowercase() !in NO_GZIP
            tmp.outputStream().buffered().use { fo ->
                fo.write(MAGIC); fo.write(if (gz) 1 else 0)
                val enc = EncOut(fo, key())
                val sink: OutputStream = if (gz) GZIPOutputStream(enc) else enc
                src.inputStream().use { it.copyTo(sink, 65536) }
                sink.close()
            }
            if (!tmp.renameTo(of)) { tmp.delete(); throw java.io.IOException("could not store ${src.name}") }
        }
        val now = System.currentTimeMillis()
        val id = db().insert("items", null, ContentValues().apply {
            put("kind", kind); put("name", name.take(120)); put("case_id", caseId); put("created", now)
            put("size", src.length()); put("stored", of.length()); put("sha", sha); put("note", note.take(300))
        })
        if (deleteSource) src.delete()
        version.value++
        return Item(id, kind, name, caseId, now, src.length(), of.length(), sha, note)
    }

    fun putText(ctx: Context, kind: String, name: String, text: String, caseId: String = "", note: String = ""): Item {
        init(ctx)
        val tmp = File(root, "tmp-${System.nanoTime()}-${name.replace(Regex("[^A-Za-z0-9._-]"), "_")}")
        tmp.writeText(text)
        return try { ingest(ctx, tmp, kind, name, caseId, note) } finally { tmp.delete() }
    }

    /** Decrypts an object into [dest]. */
    fun copyTo(sha: String, dest: File) {
        val of = objFile(sha)
        if (!of.exists()) throw java.io.FileNotFoundException("object ${sha.take(12)} is missing from the vault")
        of.inputStream().buffered().use { fi ->
            val head = ByteArray(5)
            if (fi.read(head) != 5 || !head.copyOfRange(0, 4).contentEquals(MAGIC)) throw java.io.IOException("not a vault file")
            val dec: InputStream = DecIn(fi, key())
            val src: InputStream = if (head[4].toInt() == 1) GZIPInputStream(dec) else dec
            dest.parentFile?.mkdirs()
            dest.outputStream().buffered().use { o -> src.copyTo(o, 65536) }
        }
    }

    fun readBytes(sha: String): ByteArray {
        val tmp = File(root, "read-${System.nanoTime()}")
        return try { copyTo(sha, tmp); tmp.readBytes() } finally { tmp.delete() }
    }

    private fun row(c: android.database.Cursor) = Item(c.getLong(0), c.getString(1), c.getString(2), c.getString(3) ?: "", c.getLong(4), c.getLong(5), c.getLong(6), c.getString(7), c.getString(8) ?: "")

    fun list(kind: String? = null, caseId: String? = null, q: String? = null, limit: Int = 200): List<Item> {
        val where = ArrayList<String>(); val args = ArrayList<String>()
        if (!kind.isNullOrEmpty() && kind != "all") { where.add("kind=?"); args.add(kind) }
        if (!caseId.isNullOrEmpty()) { where.add("case_id=?"); args.add(caseId) }
        if (!q.isNullOrBlank()) { where.add("(name LIKE ? OR note LIKE ? OR case_id LIKE ? OR sha LIKE ?)"); val l = "%${q.trim()}%"; repeat(4) { args.add(l) } }
        val sql = "SELECT id,kind,name,case_id,created,size,stored,sha,note FROM items" + (if (where.isEmpty()) "" else " WHERE " + where.joinToString(" AND ")) + " ORDER BY created DESC LIMIT $limit"
        return db().rawQuery(sql, args.toTypedArray()).use { val l = ArrayList<Item>(); while (it.moveToNext()) l.add(row(it)); l }
    }

    fun get(id: Long): Item? = db().rawQuery("SELECT id,kind,name,case_id,created,size,stored,sha,note FROM items WHERE id=?", arrayOf(id.toString())).use { if (it.moveToFirst()) row(it) else null }

    fun stats(): Stats {
        var items = 0; var raw = 0L
        val by = LinkedHashMap<String, Int>()
        db().rawQuery("SELECT kind, COUNT(*), SUM(size) FROM items GROUP BY kind", null).use { while (it.moveToNext()) { by[it.getString(0)] = it.getInt(1); items += it.getInt(1); raw += it.getLong(2) } }
        var objs = 0; var stored = 0L
        File(root, "objects").walkTopDown().filter { it.isFile && it.name.endsWith(".smv") }.forEach { objs++; stored += it.length() }
        return Stats(items, objs, raw, stored, by)
    }

    /** Decrypts and re-hashes every object. Returns (checked, problems). */
    fun verify(): Pair<Int, List<String>> {
        var n = 0; val bad = ArrayList<String>()
        val shas = db().rawQuery("SELECT DISTINCT sha FROM items", null).use { val l = ArrayList<String>(); while (it.moveToNext()) l.add(it.getString(0)); l }
        for (sha in shas) {
            n++
            try {
                val tmp = File(root, "verify-${System.nanoTime()}")
                try { copyTo(sha, tmp); if (sha256(tmp) != sha) bad.add("${sha.take(12)}: contents changed") } finally { tmp.delete() }
            } catch (e: Throwable) { bad.add("${sha.take(12)}: ${e.javaClass.simpleName} ${e.message ?: ""}".trim()) }
        }
        return n to bad
    }

    /** Writes a decrypted copy into Download/SecMon. */
    fun export(ctx: Context, id: Long): String {
        init(ctx)
        val it = get(id) ?: throw IllegalArgumentException("no item #$id")
        val safe = it.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val tmp = File(ctx.cacheDir, safe)
        try {
            copyTo(it.sha, tmp)
            val mime = when (tmp.extension.lowercase()) { "html" -> "text/html"; "zip" -> "application/zip"; "csv" -> "text/csv"; "json", "jsonl" -> "application/json"; else -> "text/plain" }
            return Share.toDownloads(ctx, tmp, mime)
        } finally { tmp.delete() }
    }

    /** True when this exact content is already catalogued under this name. */
    fun alreadyHave(sha: String, name: String): Boolean =
        db().rawQuery("SELECT COUNT(*) FROM items WHERE sha=? AND name=?", arrayOf(sha, name.take(120)))
            .use { it.moveToFirst(); it.getInt(0) > 0 }

    /**
     * Imports a plain (decrypted) file into the vault: the other half of [export], and how
     * exports from another phone come home. The file is re-encrypted under this phone's key;
     * the source is left untouched. Returns null when the same content is already catalogued
     * under the same name, so importing twice is harmless.
     */
    @Synchronized fun importFile(ctx: Context, src: File, name: String = src.name, kind: String? = null, note: String = "imported"): Item? {
        init(ctx)
        if (!src.isFile) throw java.io.FileNotFoundException("no file at ${src.path}")
        if (src.length() == 0L) throw java.io.IOException("${src.name} is empty, nothing to import")
        val k = kind?.takeIf { VaultKind.isKnown(it) } ?: VaultKind.infer(name)
        if (alreadyHave(sha256(src), name)) return null
        return ingest(ctx, src, k, name, note = note)
    }

    /** Imports whatever the system file picker handed us (a content:// Uri). */
    fun importUri(ctx: Context, uri: android.net.Uri, note: String = "imported from file picker"): Item? {
        init(ctx)
        var name = "imported-file"
        ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) name = it.getString(0) ?: name
        }
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val tmp = File(ctx.cacheDir, "vault-import-$safe")
        try {
            val inp = ctx.contentResolver.openInputStream(uri) ?: throw java.io.IOException("could not open $name")
            inp.use { i -> tmp.outputStream().buffered().use { o -> i.copyTo(o, 65536) } }
            return importFile(ctx, tmp, name, note = note)
        } finally { tmp.delete() }
    }

    /**
     * Imports every file sitting in Download/SecMon (where [export] writes) that is not
     * already catalogued. This is the phone-to-phone path: copy the old phone's exports into
     * Download/SecMon on the new phone, then import. Returns (imported, skipped).
     */
    fun importFromDownloads(ctx: Context): Pair<Int, Int> {
        init(ctx)
        var imported = 0; var skipped = 0
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val cols = arrayOf(
                android.provider.MediaStore.Downloads._ID,
                android.provider.MediaStore.Downloads.DISPLAY_NAME
            )
            val sel = "${android.provider.MediaStore.Downloads.RELATIVE_PATH} LIKE ?"
            val args = arrayOf("%Download/SecMon%")
            ctx.contentResolver.query(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cols, sel, args, null)?.use { c ->
                while (c.moveToNext()) {
                    val uri = android.content.ContentUris.withAppendedId(
                        android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)
                    )
                    try {
                        if (importUri(ctx, uri, "imported from Download/SecMon") != null) imported++ else skipped++
                    } catch (_: Throwable) { skipped++ }
                }
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "SecMon")
            dir.listFiles()?.filter { it.isFile }?.forEach { f ->
                try {
                    if (importFile(ctx, f, note = "imported from Download/SecMon") != null) imported++ else skipped++
                } catch (_: Throwable) { skipped++ }
            }
        }
        return imported to skipped
    }

    /** Removes a catalog entry; the stored object goes too when no other entry uses it. */
    @Synchronized fun delete(id: Long): Boolean {
        val it = get(id) ?: return false
        db().delete("items", "id=?", arrayOf(id.toString()))
        val left = db().rawQuery("SELECT COUNT(*) FROM items WHERE sha=?", arrayOf(it.sha)).use { c -> c.moveToFirst(); c.getInt(0) }
        if (left == 0) objFile(it.sha).delete()
        if (it.caseId.isNotEmpty()) CaseStore.custody("SecMon", "vault item deleted", "#${it.id} ${it.name} sha256=${it.sha}", it.caseId)
        version.value++
        return true
    }

    /** Deletes items of a kind older than [days] days. Cases, bundles and reports are never pruned this way. */
    fun prune(days: Int, kind: String): Int {
        if (kind in setOf("artifact", "bundle", "report", "evidence")) return 0
        val cut = System.currentTimeMillis() - days * 86_400_000L
        val ids = db().rawQuery("SELECT id FROM items WHERE kind=? AND created<?", arrayOf(kind, cut.toString())).use { val l = ArrayList<Long>(); while (it.moveToNext()) l.add(it.getLong(0)); l }
        ids.forEach { delete(it) }
        return ids.size
    }

    /** Saves the app's current state (device book, score, connections, self test, crash log) as catalogued items. */
    fun snapshot(ctx: Context): Int {
        init(ctx)
        var n = 0
        val stamp = CaseStore.iso(System.currentTimeMillis()).replace(":", "")
        runCatching {
            putText(ctx, "snapshot", "devicebook-$stamp.json", org.json.JSONArray(DeviceBook.entries.value.map {
                org.json.JSONObject().put("key", it.key).put("label", it.label).put("ip", it.ip).put("role", it.role).put("approved", it.approved).put("flagged", it.flagged).put("first", it.first).put("last", it.last)
            }).toString(1), note = "approved and remembered devices"); n++
        }
        runCatching {
            val s = Score.compute(ctx)
            putText(ctx, "snapshot", "score-$stamp.txt", "score ${s.score} ${s.label}\n" + s.items.joinToString("\n") { "${it.points} ${it.text}" }, note = "security score"); n++
        }
        runCatching {
            putText(ctx, "snapshot", "connections-$stamp.txt", AppGraph.sessions.connections.value.sortedBy { it.startedAt }.joinToString("\n") {
                "${CaseStore.iso(it.startedAt)} ${it.source} ${it.peer} approved=${it.approved} ended=${it.endedAt != null} flag=${it.flagReason ?: "-"}"
            }, note = "all connections"); n++
        }
        runCatching {
            putText(ctx, "snapshot", "selftest-$stamp.txt", com.example.secmon.core.SelfTest.render(com.example.secmon.core.SelfTest.run(ctx, false)), note = "self test"); n++
        }
        runCatching {
            val f = File(ctx.filesDir, "crash.log")
            if (f.exists() && f.length() > 0) { ingest(ctx, f, "crash", "crash-$stamp.log", note = "crash log copy"); n++ }
        }
        return n
    }

    /** One snapshot per day, taken when the app opens. */
    fun autoSnapshot(ctx: Context) {
        init(ctx)
        val p = ctx.getSharedPreferences("vault", Context.MODE_PRIVATE)
        val last = p.getLong("last_snapshot", 0L)
        if (System.currentTimeMillis() - last < 86_400_000L) return
        Thread {
            try { snapshot(ctx); p.edit().putLong("last_snapshot", System.currentTimeMillis()).apply() } catch (e: Throwable) { com.example.secmon.core.Guard.record("vault-snapshot", e) }
        }.also { it.isDaemon = true }.start()
    }

    fun keyHardware(): String = try {
        val k = key()
        val info = javax.crypto.SecretKeyFactory.getInstance(k.algorithm, "AndroidKeyStore").getKeySpec(k, android.security.keystore.KeyInfo::class.java) as android.security.keystore.KeyInfo
        if (info.isInsideSecureHardware) "hardware-backed" else "software-backed"
    } catch (_: Throwable) { "Keystore" }
}
