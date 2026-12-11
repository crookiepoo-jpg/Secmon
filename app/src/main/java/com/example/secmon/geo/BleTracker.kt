package com.example.secmon.geo

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import com.example.secmon.AppGraph
import com.example.secmon.core.DebugLog
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.Executors
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Close-in tracking of one Bluetooth LE device once it is roughly located.
 * A dedicated fast scan filtered to that address feeds a smoothed signal, a dense walk trail, and a finer position
 * fit (grid search over path-loss models around the rough spot). It also says which way to walk and which side
 * of the device has not been measured yet. Random rotating addresses cannot be followed: the filter stops matching.
 */
object BleTracker {
    class Sample(val lat: Double, val lon: Double, val rssi: Float, val t: Long)

    class State(
        val addr: String,
        val label: String,
        val raw: Int,
        val smooth: Float,
        val trend: Int,
        val heardAt: Long,
        val info: String,
        val samples: List<Sample>,
        val estLat: Double?,
        val estLon: Double?,
        val errM: Double,
        val model: String,
        val sectors: Int,
        val wayLat: Double?,
        val wayLon: Double?,
        val note: String
    )

    val state = MutableStateFlow<State?>(null)
    val buzz = MutableStateFlow(false)

    private val lock = Any()
    private val samples = ArrayList<Sample>()
    private val trail = ArrayList<Pair<Long, Float>>()
    private var addr: String? = null
    private var label = ""
    private var roughLat = Double.NaN
    private var roughLon = Double.NaN
    private var kx = 0f
    private var kp = 0f
    private var haveK = false
    private var raw = 0
    private var heardAt = 0L
    private var info = ""
    private var estLat: Double? = null
    private var estLon: Double? = null
    private var errM = 0.0
    private var model = ""
    private var sectors = 0
    private var wayLat: Double? = null
    private var wayLon: Double? = null
    private var note = "Walk slowly. The first fit needs about 6 readings spread over 6 m or more."
    private var lastRefine = 0L
    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var vib: Vibrator? = null

    val active: Boolean get() = addr != null

    fun start(ctx: Context, address: String, name: String, roughLat0: Double?, roughLon0: Double?) {
        synchronized(lock) {
            samples.clear(); trail.clear()
            addr = address; label = name
            roughLat = roughLat0 ?: Double.NaN
            roughLon = roughLon0 ?: Double.NaN
            haveK = false; raw = 0; heardAt = 0L; info = ""
            estLat = null; estLon = null; errM = 0.0; model = ""; sectors = 0; wayLat = null; wayLon = null
            note = "Walk slowly. The first fit needs about 6 readings spread over 6 m or more."
            lastRefine = 0L
        }
        vib = ctx.applicationContext.getSystemService(Vibrator::class.java)
        LocationTracker.hold(ctx.applicationContext, "track", true)
        AppGraph.scanner.trackBle(address)
        DebugLog.d("ble", "tracking started")
        publish()
    }

    fun stop(ctx: Context) {
        synchronized(lock) { addr = null }
        AppGraph.scanner.trackBle(null)
        LocationTracker.hold(ctx.applicationContext, "track", false)
        buzz.value = false
        state.value = null
        DebugLog.d("ble", "tracking stopped")
    }

    /** Called when the scan cannot run or fails, so the panel says why instead of staying silent. */
    fun problem(msg: String) {
        synchronized(lock) { note = msg }
        if (addr != null) publish()
    }

    fun setBuzz(on: Boolean) {
        buzz.value = on
        if (on) main.post(buzzLoop)
    }

    private val buzzLoop = object : Runnable {
        override fun run() {
            val s = state.value
            if (!buzz.value || s == null) return
            val strength = ((s.smooth + 95f) / 55f).coerceIn(0f, 1f)
            val silent = System.currentTimeMillis() - s.heardAt > 6000
            if (!silent) runCatching { vib?.vibrate(VibrationEffect.createOneShot(25, VibrationEffect.DEFAULT_AMPLITUDE)) }
            main.postDelayed(this, (1600 - 1400 * strength).toLong())
        }
    }

    /** Called for every advertisement from the filtered scan. atEl is elapsed-realtime ms of the reading. */
    fun onResult(rssi: Int, atEl: Long, advInfo: String) {
        if (addr == null) return
        val now = System.currentTimeMillis()
        synchronized(lock) {
            raw = rssi
            heardAt = now
            info = advInfo
            if (!haveK) { kx = rssi.toFloat(); kp = 25f; haveK = true }
            else {
                kp += 0.6f
                val g = kp / (kp + 16f)
                kx += g * (rssi - kx)
                kp *= (1f - g)
            }
            trail.add(now to kx)
            while (trail.size > 1 && now - trail[0].first > 12_000) trail.removeAt(0)
            val f = LocationTracker.nearest(atEl)
            if (f != null && f.acc <= 15f) {
                val last = samples.lastOrNull()
                if (last == null || Geo.dist(last.lat, last.lon, f.lat, f.lon) >= 1.5 || now - last.t >= 3000) {
                    samples.add(Sample(f.lat, f.lon, kx, now))
                    if (samples.size > 400) samples.removeAt(0)
                }
            }
        }
        if (now - lastRefine > 1000) {
            lastRefine = now
            exec.execute { runCatching { refine() } }
        }
        publish()
    }

    private fun trend(): Int {
        if (trail.size < 4) return 0
        val d = trail.last().second - trail.first().second
        return if (d > 2.5f) 1 else if (d < -2.5f) -1 else 0
    }

    private fun publish() {
        val a = addr ?: return
        synchronized(lock) {
            state.value = State(
                a, label, raw, kx, trend(), heardAt, info, ArrayList(samples),
                estLat, estLon, errM, model, sectors, wayLat, wayLon, note
            )
        }
    }

    /** Position fit: for each candidate cell, solve the free offset in closed form and score the residual. */
    private fun refine() {
        val snap: List<Sample> = synchronized(lock) { ArrayList(samples) }
        val f0 = LocationTracker.fix.value
        val cLat = if (!roughLat.isNaN()) roughLat else (f0?.lat ?: return)
        val cLon = if (!roughLon.isNaN()) roughLon else (f0?.lon ?: return)
        val mLon = 111320.0 * cos(Math.toRadians(cLat))
        val n = snap.size
        if (n < 6) { setNote("Collecting readings ($n of 6). Walk slowly."); return }
        val xs = DoubleArray(n) { (snap[it].lon - cLon) * mLon }
        val ys = DoubleArray(n) { (snap[it].lat - cLat) * 110540.0 }
        val rs = DoubleArray(n) { snap[it].rssi.toDouble() }
        val extent = hypot(xs.max() - xs.min(), ys.max() - ys.min())
        if (extent < 6.0) { setNote("Walk at least 6 m (you have moved ${extent.toInt()} m) so the angles differ."); return }

        val exps = doubleArrayOf(2.0, 2.5, 3.0)
        val half = 40
        val step = 2.0
        val cells = (2 * half / step.toInt() + 1)
        val cost = Array(exps.size) { DoubleArray(cells * cells) }
        val lg = DoubleArray(n)
        var best = Double.MAX_VALUE
        var bi = 0; var bx = 0; var by = 0
        for (iy in 0 until cells) for (ix in 0 until cells) {
            val cx = -half + ix * step
            val cy = -half + iy * step
            for (i in 0 until n) lg[i] = log10(max(1.0, hypot(xs[i] - cx, ys[i] - cy)))
            for (k in exps.indices) {
                var sum = 0.0
                for (i in 0 until n) sum += rs[i] + 10 * exps[k] * lg[i]
                val p0 = sum / n
                var c = 0.0
                for (i in 0 until n) { val e = rs[i] + 10 * exps[k] * lg[i] - p0; c += e * e }
                cost[k][iy * cells + ix] = c
                if (c < best) { best = c; bi = k; bx = ix; by = iy }
            }
        }
        // fine pass around the coarse best
        var fx = -half + bx * step
        var fy = -half + by * step
        var fbest = best
        var d = -3.0
        while (d <= 3.0) {
            var e = -3.0
            while (e <= 3.0) {
                val cx = -half + bx * step + d
                val cy = -half + by * step + e
                var sum = 0.0
                for (i in 0 until n) { lg[i] = log10(max(1.0, hypot(xs[i] - cx, ys[i] - cy))); sum += rs[i] + 10 * exps[bi] * lg[i] }
                val p0 = sum / n
                var c = 0.0
                for (i in 0 until n) { val q = rs[i] + 10 * exps[bi] * lg[i] - p0; c += q * q }
                if (c < fbest) { fbest = c; fx = cx; fy = cy }
                e += 0.5
            }
            d += 0.5
        }
        // 1-sigma region: cells whose cost is within 2.3 sigma^2 of the best
        val sigma2 = max(fbest / max(1, n - 3), 9.0)
        val thr = fbest + 2.3 * sigma2
        var inside = 0
        for (c in cost[bi]) if (c <= thr) inside++
        val err = max(1.5, sqrt(inside * step * step / Math.PI))

        // which sides of the device have been measured
        val seen = BooleanArray(8)
        val cnt = IntArray(8)
        for (i in 0 until n) {
            val dx = xs[i] - fx
            val dy = ys[i] - fy
            if (hypot(dx, dy) > 45.0) continue
            val a = (Math.toDegrees(atan2(dx, dy)) + 360.0) % 360.0
            cnt[(((a + 22.5) / 45.0).toInt()) % 8]++
        }
        for (s in 0 until 8) seen[s] = cnt[s] >= 2
        val covered = seen.count { it }
        var wLat: Double? = null
        var wLon: Double? = null
        if (covered < 8) {
            // suggest the uncovered side nearest to where the user is now
            val me = snap.last()
            val meX = (me.lon - cLon) * mLon - fx
            val meY = (me.lat - cLat) * 110540.0 - fy
            var bestS = -1
            var bestD = Double.MAX_VALUE
            for (s in 0 until 8) if (!seen[s]) {
                val ang = Math.toRadians(s * 45.0)
                val tx = 7.0 * Math.sin(ang)
                val ty = 7.0 * Math.cos(ang)
                val dd = hypot(tx - meX, ty - meY)
                if (dd < bestD) { bestD = dd; bestS = s }
            }
            if (bestS >= 0) {
                val ang = Math.toRadians(bestS * 45.0)
                wLat = cLat + (fy + 7.0 * Math.cos(ang)) / 110540.0
                wLon = cLon + (fx + 7.0 * Math.sin(ang)) / mLon
            }
        }
        synchronized(lock) {
            estLat = cLat + fy / 110540.0
            estLon = cLon + fx / mLon
            errM = err
            model = "path-loss n=${exps[bi]}"
            sectors = covered
            wayLat = wLat
            wayLon = wLon
            note = if (covered >= 6) "Good coverage from $covered of 8 sides." else "Measured from $covered of 8 sides. Walk to the flag to tighten the fix."
        }
        publish()
    }

    private fun setNote(s: String) {
        synchronized(lock) { note = s }
        publish()
    }

    /** Plain-language steps for the panel. */
    fun guidance(s: State, myLat: Double?, myLon: Double?, now: Long): List<String> {
        val out = ArrayList<String>()
        val quiet = (now - s.heardAt) / 1000
        if (s.heardAt == 0L || quiet > 10) {
            out += "Not heard for ${if (s.heardAt == 0L) "a while" else "$quiet s"}. It may be asleep, out of range, or using a rotating address."
        }
        if (s.smooth >= -48f && quiet <= 10) out += "Very close, about 1 m. Check within arm's reach: pockets, under and behind items."
        else out += when (s.trend) {
            1 -> "Warmer: the signal is rising. Keep going this way."
            -1 -> "Colder: the signal is falling. Turn around or try another direction."
            else -> "Steady. Try a few steps to the side to see which way it rises."
        }
        if (s.estLat != null && s.estLon != null && myLat != null && myLon != null) {
            val dst = Geo.dist(myLat, myLon, s.estLat, s.estLon)
            out += "Best fix: ${dst.toInt()} m ${Geo.dir(myLat, myLon, s.estLat, s.estLon)} of you, plus or minus ${s.errM.toInt()} m (${s.model})."
        }
        out += s.note
        return out
    }
}
