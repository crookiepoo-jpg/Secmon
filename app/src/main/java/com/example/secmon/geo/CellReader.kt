package com.example.secmon.geo

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.CellInfo
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoWcdma
import android.telephony.CellIdentityNr
import android.telephony.TelephonyManager

/** Logs the cell towers the phone can see, tagged with where you were standing. */
@SuppressLint("MissingPermission")
object CellReader {
    fun read(ctx: Context) {
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val tm = ctx.getSystemService(TelephonyManager::class.java) ?: return
        val cells: List<CellInfo> = runCatching { tm.allCellInfo }.getOrNull() ?: return
        for (c in cells) runCatching {
            val serving = if (c.isRegistered) " (serving)" else ""
            when {
                c is CellInfoLte -> {
                    val i = c.cellIdentity
                    if (i.ci != Int.MAX_VALUE) {
                        Sightings.record("CELL", "LTE-${i.ci}-${i.pci}", "LTE cell ${i.ci}$serving", c.cellSignalStrength.dbm, false)
                    }
                }
                c is CellInfoGsm -> {
                    val i = c.cellIdentity
                    if (i.cid != Int.MAX_VALUE) {
                        Sightings.record("CELL", "GSM-${i.cid}-${i.lac}", "GSM cell ${i.cid}$serving", c.cellSignalStrength.dbm, false)
                    }
                }
                c is CellInfoWcdma -> {
                    val i = c.cellIdentity
                    if (i.cid != Int.MAX_VALUE) {
                        Sightings.record("CELL", "WCDMA-${i.cid}-${i.lac}", "3G cell ${i.cid}$serving", c.cellSignalStrength.dbm, false)
                    }
                }
                Build.VERSION.SDK_INT >= 29 && c is CellInfoNr -> {
                    val i = c.cellIdentity as? CellIdentityNr
                    if (i != null && i.nci != Long.MAX_VALUE) {
                        Sightings.record("CELL", "NR-${i.nci}-${i.pci}", "5G cell ${i.nci}$serving", c.cellSignalStrength.dbm, false)
                    }
                }
            }
        }
    }
}
