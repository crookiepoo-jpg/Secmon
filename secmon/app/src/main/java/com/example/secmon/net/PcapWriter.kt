package com.example.secmon.net

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Writes a standard .pcap (raw IPv4) that Wireshark opens directly. */
object PcapWriter {
    fun build(pkts: List<Pkt>): ByteArray {
        val size = 24 + pkts.sumOf { 16 + it.raw.size }
        val bb = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(0xa1b2c3d4L.toInt())
        bb.putShort(2)
        bb.putShort(4)
        bb.putInt(0)
        bb.putInt(0)
        bb.putInt(65535)
        bb.putInt(101)
        for (p in pkts) {
            bb.putInt((p.time / 1000).toInt())
            bb.putInt(((p.time % 1000) * 1000).toInt())
            bb.putInt(p.raw.size)
            bb.putInt(p.length)
            bb.put(p.raw)
        }
        return bb.array()
    }

    fun save(ctx: Context, pkts: List<Pkt>): String {
        if (pkts.isEmpty()) return "Nothing to export yet."
        return try {
            val name = "secmon-${System.currentTimeMillis() / 1000}.pcap"
            val data = build(pkts)
            if (Build.VERSION.SDK_INT >= 29) {
                val cv = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "application/vnd.tcpdump.pcap")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                    ?: return "Export failed."
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(data) }
                "Saved ${pkts.size} packets to Downloads/$name"
            } else {
                val f = File(ctx.getExternalFilesDir(null), name)
                f.writeBytes(data)
                "Saved ${pkts.size} packets to ${f.absolutePath}"
            }
        } catch (e: Exception) {
            "Export failed: ${e.message}"
        }
    }
}
