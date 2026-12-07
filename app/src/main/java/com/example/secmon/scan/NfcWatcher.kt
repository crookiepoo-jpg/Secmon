package com.example.secmon.scan

import android.app.Activity
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Handler
import android.os.Looper
import com.example.secmon.core.SessionManager
import com.example.secmon.model.Source

/** Logs NFC tags that come close while the app is in the foreground. Reader mode pauses card emulation meanwhile. */
class NfcWatcher(private val sessions: SessionManager) : NfcAdapter.ReaderCallback {
    private val main = Handler(Looper.getMainLooper())

    fun enable(activity: Activity) {
        val a = NfcAdapter.getDefaultAdapter(activity) ?: return
        if (!a.isEnabled) return
        a.enableReaderMode(
            activity, this,
            NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
                NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V or
                NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS,
            null
        )
    }

    fun disable(activity: Activity) {
        try {
            NfcAdapter.getDefaultAdapter(activity)?.disableReaderMode(activity)
        } catch (e: Exception) {
        }
    }

    override fun onTagDiscovered(tag: Tag) {
        val bytes = tag.id
        val uid = bytes.joinToString(":") { "%02X".format(it) }
        val randomUid = bytes.size == 4 && (bytes[0].toInt() and 0xFF) == 0x08
        val id = sessions.open(
            Source.NFC, "tag $uid", null,
            mapOf(
                "uid" to uid,
                "technologies" to tag.techList.joinToString { it.substringAfterLast('.') },
                "random uid" to if (randomUid) "yes (phone or card with privacy ID)" else "no"
            )
        )
        main.postDelayed({ sessions.end(id) }, 5_000)
    }
}
