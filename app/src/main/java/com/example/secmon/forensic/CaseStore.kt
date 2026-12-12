package com.example.secmon.forensic

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Persistent case database (plain SQLite, survives restarts).
 *  - events: what was seen (connections, notes, findings), searchable with full-text search
 *  - custody: append-only chain of custody. Each row's hash covers the previous row's hash, so editing, deleting or
 *    reordering any earlier row is detected by [verifyChain]
 *  - artifacts: files collected during acquisition, each with its SHA-256
 */
object CaseStore {
    data class Case(val id: String, val name: String, val examiner: String, val org: String, val opened: Long, val closed: Long?, val notes: String)
    data class Event(val id: Long, val ts: Long, val kind: String, val subject: String, val detail: String)
    data class Custody(val id: Long, val ts: Long, val actor: String, val action: String, val detail: String, val prev: String, val hash: String)
    data class Artifact(val id: Long, val ts: Long, val name: String, val path: String, val sha256: String, val size: Long, val cmd: String)

    val activeId = MutableStateFlow<String?>(null)
    /** Bumped on every write so screens can refresh. */
    val version = MutableStateFlow(0)

    private const val ZERO = "0000000000000000000000000000000000000000000000000000000000000000"
    private var helper: Helper? = null
    private var appCtx: Context? = null

    private class Helper(c: Context) : SQLiteOpenHelper(c, "cases.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE cases(id TEXT PRIMARY KEY, name TEXT, examiner TEXT, org TEXT, opened INTEGER, closed INTEGER, notes TEXT)")
            db.execSQL("CREATE TABLE events(id INTEGER PRIMARY KEY AUTOINCREMENT, case_id TEXT, ts INTEGER, kind TEXT, subject TEXT, detail TEXT, k TEXT)")
            db.execSQL("CREATE UNIQUE INDEX ev_key ON events(case_id, k)")
            db.execSQL("CREATE INDEX ev_case ON events(case_id, ts)")
            db.execSQL("CREATE TABLE custody(id INTEGER PRIMARY KEY AUTOINCREMENT, case_id TEXT, ts INTEGER, actor TEXT, action TEXT, detail TEXT, prev TEXT, hash TEXT)")
            db.execSQL("CREATE INDEX cu_case ON custody(case_id, id)")
            db.execSQL("CREATE TABLE artifacts(id INTEGER PRIMARY KEY AUTOINCREMENT, case_id TEXT, ts INTEGER, name TEXT, path TEXT, sha256 TEXT, size INTEGER, cmd TEXT)")
            db.execSQL("CREATE VIRTUAL TABLE ef USING fts4(subject, detail)")
        }
        override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {}
    }

    @Synchronized fun init(ctx: Context) {
        if (helper != null) return
        appCtx = ctx.applicationContext
        helper = Helper(ctx.applicationContext)
        activeId.value = prefs().getString("active", null)
    }

    private fun prefs() = appCtx!!.getSharedPreferences("cases", Context.MODE_PRIVATE)
    private fun db(): SQLiteDatabase = helper!!.writableDatabase

    fun sha256(s: String): String = hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)))
    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    fun iso(ts: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ts))

    fun open(name: String, examiner: String, org: String = ""): Case {
        val now = System.currentTimeMillis()
        val id = "C-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(now)) + "-" + "%04x".format((now % 65536).toInt())
        val c = Case(id, name.ifBlank { "Untitled case" }.take(80), examiner.ifBlank { "unnamed examiner" }.take(60), org.take(60), now, null, "")
        db().insert("cases", null, ContentValues().apply {
            put("id", c.id); put("name", c.name); put("examiner", c.examiner); put("org", c.org); put("opened", c.opened); put("notes", "")
        })
        setActive(c.id)
        custody(c.examiner, "case opened", "name=${c.name}; org=${c.org}")
        return c
    }

    fun setActive(id: String?) {
        prefs().edit().putString("active", id).apply()
        activeId.value = id
        version.value++
    }

    fun get(id: String): Case? = db().rawQuery("SELECT id,name,examiner,org,opened,closed,notes FROM cases WHERE id=?", arrayOf(id)).use {
        if (it.moveToFirst()) Case(it.getString(0), it.getString(1), it.getString(2) ?: "", it.getString(3) ?: "", it.getLong(4), if (it.isNull(5)) null else it.getLong(5), it.getString(6) ?: "") else null
    }

    fun active(): Case? = activeId.value?.let { get(it) }

    fun all(): List<Case> = db().rawQuery("SELECT id,name,examiner,org,opened,closed,notes FROM cases ORDER BY opened DESC", null).use {
        val l = ArrayList<Case>()
        while (it.moveToNext()) l.add(Case(it.getString(0), it.getString(1), it.getString(2) ?: "", it.getString(3) ?: "", it.getLong(4), if (it.isNull(5)) null else it.getLong(5), it.getString(6) ?: ""))
        l
    }

    fun close(id: String, actor: String) {
        db().execSQL("UPDATE cases SET closed=? WHERE id=?", arrayOf<Any>(System.currentTimeMillis(), id))
        custody(actor, "case closed", "")
        if (activeId.value == id) setActive(null)
    }

    /** Adds an event once per key (re-adding the same key is ignored). Returns true when it was new. */
    @Synchronized fun addEvent(kind: String, subject: String, detail: String, key: String? = null, caseId: String? = activeId.value): Boolean {
        val cid = caseId ?: return false
        val d = db()
        val cv = ContentValues().apply {
            put("case_id", cid); put("ts", System.currentTimeMillis()); put("kind", kind); put("subject", subject.take(300)); put("detail", detail.take(4000))
            put("k", key ?: (kind + ":" + System.nanoTime()))
        }
        val id = d.insertWithOnConflict("events", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        if (id < 0) return false
        d.execSQL("INSERT INTO ef(docid, subject, detail) VALUES(?,?,?)", arrayOf<Any>(id, subject.take(300), detail.take(4000)))
        version.value++
        return true
    }

    fun note(text: String, actor: String) {
        addEvent("note", text.take(120), text)
        custody(actor, "note added", text.take(200))
    }

    @Synchronized fun custody(actor: String, action: String, detail: String, caseId: String? = activeId.value) {
        val cid = caseId ?: return
        val d = db()
        val prev = d.rawQuery("SELECT hash FROM custody WHERE case_id=? ORDER BY id DESC LIMIT 1", arrayOf(cid)).use { if (it.moveToFirst()) it.getString(0) else ZERO }
        val ts = System.currentTimeMillis()
        val h = chainHash(prev, cid, ts, actor, action, detail)
        d.insert("custody", null, ContentValues().apply {
            put("case_id", cid); put("ts", ts); put("actor", actor); put("action", action); put("detail", detail); put("prev", prev); put("hash", h)
        })
        version.value++
    }

    /** The exact formula the bundle's verify.sh uses too. */
    fun chainHash(prev: String, caseId: String, ts: Long, actor: String, action: String, detail: String) =
        sha256("$prev|$caseId|$ts|$actor|$action|$detail")

    fun addArtifact(name: String, path: String, sha: String, size: Long, cmd: String, caseId: String? = activeId.value) {
        val cid = caseId ?: return
        db().insert("artifacts", null, ContentValues().apply {
            put("case_id", cid); put("ts", System.currentTimeMillis()); put("name", name); put("path", path); put("sha256", sha); put("size", size); put("cmd", cmd)
        })
        version.value++
    }

    fun events(caseId: String, limit: Int = 500): List<Event> = db().rawQuery(
        "SELECT id,ts,kind,subject,detail FROM events WHERE case_id=? ORDER BY ts DESC, id DESC LIMIT ?", arrayOf(caseId, limit.toString())
    ).use { val l = ArrayList<Event>(); while (it.moveToNext()) l.add(Event(it.getLong(0), it.getLong(1), it.getString(2), it.getString(3) ?: "", it.getString(4) ?: "")); l }

    fun eventsAsc(caseId: String): List<Event> = events(caseId, 100000).reversed()

    fun custodyLog(caseId: String): List<Custody> = db().rawQuery(
        "SELECT id,ts,actor,action,detail,prev,hash FROM custody WHERE case_id=? ORDER BY id", arrayOf(caseId)
    ).use { val l = ArrayList<Custody>(); while (it.moveToNext()) l.add(Custody(it.getLong(0), it.getLong(1), it.getString(2), it.getString(3), it.getString(4) ?: "", it.getString(5), it.getString(6))); l }

    fun artifacts(caseId: String): List<Artifact> = db().rawQuery(
        "SELECT id,ts,name,path,sha256,size,cmd FROM artifacts WHERE case_id=? ORDER BY id", arrayOf(caseId)
    ).use { val l = ArrayList<Artifact>(); while (it.moveToNext()) l.add(Artifact(it.getLong(0), it.getLong(1), it.getString(2), it.getString(3), it.getString(4), it.getLong(5), it.getString(6) ?: "")); l }

    fun count(table: String, caseId: String): Int = db().rawQuery("SELECT COUNT(*) FROM $table WHERE case_id=?", arrayOf(caseId)).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun search(caseId: String, q: String): List<Event> {
        val clean = q.replace(Regex("[^\\p{L}\\p{N} ._:-]"), " ").trim()
        if (clean.isEmpty()) return emptyList()
        val match = clean.split(" ").filter { it.isNotEmpty() }.joinToString(" ") { "\"$it\"*" }
        return db().rawQuery(
            "SELECT e.id,e.ts,e.kind,e.subject,e.detail FROM events e JOIN ef ON ef.docid=e.id WHERE e.case_id=? AND ef MATCH ? ORDER BY e.ts DESC LIMIT 200",
            arrayOf(caseId, match)
        ).use { val l = ArrayList<Event>(); while (it.moveToNext()) l.add(Event(it.getLong(0), it.getLong(1), it.getString(2), it.getString(3) ?: "", it.getString(4) ?: "")); l }
    }

    /** Recomputes the whole custody chain. Returns (ok, message). */
    fun verifyChain(caseId: String): Pair<Boolean, String> {
        val rows = custodyLog(caseId)
        var prev = ZERO
        for ((i, r) in rows.withIndex()) {
            if (r.prev != prev) return false to "BROKEN at entry ${i + 1}: previous hash does not match (an earlier entry was changed or removed)"
            val h = chainHash(r.prev, caseId, r.ts, r.actor, r.action, r.detail)
            if (h != r.hash) return false to "BROKEN at entry ${i + 1}: contents do not match their hash (this entry was edited)"
            prev = r.hash
        }
        return true to "OK: ${rows.size} entries, head ${prev.take(16)}"
    }
}
