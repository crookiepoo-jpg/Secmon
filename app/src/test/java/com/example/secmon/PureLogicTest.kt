package com.example.secmon

import com.example.secmon.core.Help
import com.example.secmon.core.PatchAge
import com.example.secmon.forensic.VaultKind
import com.example.secmon.net.fmtBytes
import com.example.secmon.net.ip4
import com.example.secmon.net.putU16
import com.example.secmon.net.putU32
import com.example.secmon.net.u16
import com.example.secmon.net.u32
import com.example.secmon.net.u8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Pure-logic tests: no Android framework, so these run in CI's testReleaseUnitTest. */
class PureLogicTest {

    @Test fun byteHelpersAreBigEndianAndUnsigned() {
        val b = byteArrayOf(0xFF.toByte(), 0x00, 0x80.toByte(), 0x01)
        assertEquals(255, b.u8(0))
        assertEquals(0xFF00, b.u16(0))
        assertEquals(0xFF008001L, b.u32(0))
        val out = ByteArray(6)
        out.putU16(0, 0xBEEF)
        out.putU32(2, 0xDEADBEEFL)
        assertEquals(0xBEEF, out.u16(0))
        assertEquals(0xDEADBEEFL, out.u32(2))
    }

    @Test fun ip4FormatsDottedQuad() {
        assertEquals("192.168.4.23", ip4(byteArrayOf(192.toByte(), 168.toByte(), 4, 23), 0))
        assertEquals("10.0.0.1", ip4(byteArrayOf(9, 10, 0, 0, 1), 1))
    }

    @Test fun fmtBytesUsesHumanUnits() {
        assertEquals("512 B", fmtBytes(512))
        assertEquals("1.0 KB", fmtBytes(1024))
        assertEquals("1.5 MB", fmtBytes(1_572_864))
    }

    @Test fun vaultKindGuessesFromName() {
        assertEquals("bundle", VaultKind.infer("case-12-bundle.zip"))
        assertEquals("report", VaultKind.infer("CASE-12-REPORT.HTML"))
        assertEquals("evidence", VaultKind.infer("capture.pcap"))
        assertEquals("evidence", VaultKind.infer("timeline-evidence.txt"))
        assertEquals("snapshot", VaultKind.infer("devicebook-20261213.json"))
        assertEquals("snapshot", VaultKind.infer("score-20261213.txt"))
        assertEquals("crash", VaultKind.infer("crash-20261213.log"))
        assertEquals("artifact", VaultKind.infer("notes.txt"))
        assertEquals("artifact", VaultKind.infer("mystery"))
        for (k in VaultKind.ALL) assertTrue(VaultKind.isKnown(k))
        assertFalse(VaultKind.isKnown("all"))
        assertFalse(VaultKind.isKnown(""))
    }

    @Test fun patchAgeHandlesEndOfLifePhones() {
        val today = LocalDate.of(2026, 12, 13)
        // Galaxy A42 5G final patch: stale, and described in plain words.
        assertTrue(PatchAge.isStale("2024-06-01", today))
        assertEquals(925L, PatchAge.ageDays("2024-06-01", today))
        assertEquals("about 2 years 6 months old", PatchAge.describe(925))
        assertFalse(PatchAge.isStale("2026-11-01", today))
        assertFalse(PatchAge.isStale("2026-06-16", today)) // exactly 180 days: not yet stale
        assertTrue(PatchAge.isStale("2026-06-15", today))
        assertNull(PatchAge.ageDays("not-a-date", today))
        assertNull(PatchAge.ageDays(null, today))
        assertFalse(PatchAge.isStale(null, today))
        assertEquals("12 days old", PatchAge.describe(12))
        assertEquals("about 7 months old", PatchAge.describe(210))
    }

    @Test fun helpTopicsAreUniqueAndCoverTheVault() {
        val ids = Help.topics.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        for (id in listOf("vault.panel", "vault.import", "vault.export", "vault.verify", "vault.prune")) {
            assertTrue("missing help topic $id", Help.topic(id) != null)
        }
        assertTrue(Help.topic("vault.import")!!.cli.any { it.contains("vault import") })
    }
}
