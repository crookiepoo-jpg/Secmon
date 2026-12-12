package com.example.secmon.forensic

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/** Copies a file into the phone's Downloads folder so Termux (~/storage/downloads) and file managers can reach it. */
object Share {
    fun toDownloads(ctx: Context, f: File, mime: String): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, f.name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/SecMon")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: error("could not create the file in Downloads")
            ctx.contentResolver.openOutputStream(uri)?.use { o -> f.inputStream().use { it.copyTo(o) } }
            return "Download/SecMon/${f.name}"
        }
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "SecMon").also { it.mkdirs() }
        f.copyTo(File(dir, f.name), overwrite = true)
        return "Download/SecMon/${f.name}"
    }
}
