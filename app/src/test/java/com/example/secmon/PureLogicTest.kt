package com.example.secmon

import com.example.secmon.core.Help
import com.example.secmon.core.PatchAge
import com.example.secmon.forensic.VaultKind
import com.example.secmon.geo.Geo
import com.example.secmon.geo.MapDefaults
import com.example.secmon.geo.MapLabels
import com.example.secmon.geo.Mgrs
import com.example.secmon.geo.TileMath
import com.example.secmon.core.SafeModeLogic
import com.example.secmon.ui.MapLayer
import com.example.secmon.ui.NetMapLayerPrefs
import com.example.secmon.ui.NetMapMath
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

    @Test fun plusCodeMatchesGoogleMaps() {
        assertEquals("8FVC9G8F+6X", Geo.plusCode(47.365590, 8.524997))
        assertEquals("6FG22222+22", Geo.plusCode(0.0, 0.0))
        assertEquals(11, Geo.plusCode(38.8977, -77.0365).length)
    }

    @Test fun compassAndCoordinatesFormat() {
        assertEquals("N", Geo.compass(0.0))
        assertEquals("NE", Geo.compass(45.0))
        assertEquals("S", Geo.compass(181.0))
        assertEquals("NNW", Geo.compass(337.5))
        assertEquals("38.897700, -77.036500", Geo.fmtCoord(38.8977, -77.0365))
        assertTrue(Geo.fmtDms(38.8977, -77.0365).endsWith("W"))
        assertEquals("85 m / 279 ft", Geo.fmtDist(85.0))
        assertTrue(Geo.bearing(0.0, 0.0, 1.0, 0.0) < 1.0)
        assertTrue(kotlin.math.abs(Geo.bearing(0.0, 0.0, 0.0, 1.0) - 90.0) < 1.0)
    }

    @Test fun labelThresholdsDeclutterWhenZoomedOut() {
        assertTrue(MapLabels.buildingNames(MapLabels.effRadius(30, 1f)))
        assertFalse(MapLabels.buildingNames(MapLabels.effRadius(600, 1f)))
        assertTrue(MapLabels.roadNames(MapLabels.effRadius(300, 1f)))
        assertFalse(MapLabels.minorRoadNames(MapLabels.effRadius(300, 1f)))
        assertTrue(MapLabels.minorRoadNames(MapLabels.effRadius(300, 4f)))
    }

    @Test fun helpTopicsCoverTheMap() {
        for (id in listOf("map.layers", "map.basemap", "map.labels", "map.compass", "map.zoom", "map.heading", "map.tactical")) {
            assertTrue("missing help topic $id", Help.topic(id) != null)
        }
    }

    @Test fun safeModePlansAndElapsed() {
        val prior = SafeModeLogic.Prior(bridgeOn = true, scanOn = true, snifferOn = false, dndFilter = 1)
        val on = SafeModeLogic.enablePlan(prior)
        assertTrue(on.any { it.contains("Stop the Termux Bridge") })
        assertTrue(on.any { it.contains("Pause wireless scanning") })
        assertTrue(on.any { it.contains("Sniffer already off") })
        val off = SafeModeLogic.restorePlan(prior)
        assertTrue(off.any { it.contains("Restart the Termux Bridge") })
        assertTrue(off.any { it.contains("Sniffer and ADB stay off") })
        assertEquals("45s", SafeModeLogic.fmtElapsed(45_000))
        assertEquals("2m 5s", SafeModeLogic.fmtElapsed(125_000))
        assertEquals("1h 2m", SafeModeLogic.fmtElapsed(3_720_000))
        assertTrue(SafeModeLogic.shouldSuggest("known network", 1))
        assertTrue(SafeModeLogic.shouldSuggest("NEW gateway", 0))
        assertFalse(SafeModeLogic.shouldSuggest("known network", 0))
        for (id in listOf("safe.mode", "safe.checklist", "safe.exit")) {
            assertTrue("missing help topic $id", Help.topic(id) != null)
        }
    }

    @Test fun mgrsMatchesKnownGridReferences() {
        // White House, Washington DC
        assertEquals("18S UJ 23394 07395", Mgrs.format(38.8977, -77.0365))
        // Equator / prime meridian area
        assertTrue(Mgrs.format(0.0, 0.0).startsWith("31N AA "))
        // Southern hemisphere carries the 10,000 km false northing
        assertTrue(Mgrs.format(-33.8688, 151.2093).startsWith("56H "))
        assertEquals("polar", Mgrs.format(86.0, 0.0))
    }

    @Test fun mapDefaultsMigrateStaleOffOnce() {
        assertEquals("hybrid", MapDefaults.resolveBase(null, false, false))
        assertEquals("hybrid", MapDefaults.resolveBase("none", false, false))
        assertEquals("none", MapDefaults.resolveBase("none", true, false))
        assertEquals("estreet", MapDefaults.resolveBase("estreet", false, false))
        assertEquals("hybrid", MapDefaults.resolveBase("gsat", true, false))
        assertEquals("gsat", MapDefaults.resolveBase("gsat", true, true))
        assertEquals("edark", MapDefaults.resolveBase("carto", false, false))
    }

    @Test fun layerAndRadiusPersistenceRoundTrips() {
        val layers = setOf("WIFI", "BLD", "ROAD", "GRID")
        assertEquals(layers, MapDefaults.decodeLayers(MapDefaults.encodeLayers(layers)))
        assertEquals(MapDefaults.ALL_LAYERS, MapDefaults.decodeLayers(null))
        assertEquals(setOf("WIFI"), MapDefaults.decodeLayers("WIFI,BOGUS"))
        assertEquals(200, MapDefaults.resolveRadius(0))
        assertEquals(30, MapDefaults.resolveRadius(30))
        assertEquals(200, MapDefaults.resolveRadius(200))
        assertTrue("BLD" in MapDefaults.PRESETS.getValue("ALL"))
        assertTrue("BLD" in MapDefaults.PRESETS.getValue("INFRA"))
    }

    @Test fun tileMathRoundTrips() {
        val z = 18
        val x = TileMath.tileX(-87.629, z)
        val y = TileMath.tileY(41.878, z)
        assertEquals(-87.629, TileMath.lonOf(x, z), 0.0001)
        assertEquals(41.878, TileMath.latOf(y, z), 0.0001)
        // USGS imagery 404s above z16 (verified live Dec 2026); provider must cap there.
        assertEquals(16, MapDefaults.USGS_MAX_ZOOM)
        assertEquals("hybrid", MapDefaults.DEFAULT_BASE)
    }

    @Test fun netMapRingLayoutConstants() {
        assertEquals(0.16f, NetMapMath.ringRadius(0), 0.0001f)
        assertEquals(0.265f, NetMapMath.ringRadius(1), 0.0001f)
        assertEquals(6, NetMapMath.ringCapacity(0))
        assertEquals(11, NetMapMath.ringCapacity(1))
        assertEquals(48, NetMapMath.MAX_NODES)
    }

    @Test fun netMapGridRefIsRelativeUnits() {
        assertEquals("E+00 N+00", NetMapMath.gridRef(0.5f, 0.5f))
        assertEquals("E+50 N+50", NetMapMath.gridRef(1f, 0f))
        assertEquals("E-50 N-50", NetMapMath.gridRef(0f, 1f))
        assertEquals("E+16 N-11", NetMapMath.gridRef(0.66f, 0.61f))
    }

    @Test fun netMapHeatDecaysWithHalfLife() {
        val now = 1_000_000_000L
        assertEquals(1f, NetMapMath.heat(now - 3_600_000L, now, online = true), 0.0001f)
        assertEquals(1f, NetMapMath.heat(now, now, online = false), 0.0001f)
        assertEquals(0.5f, NetMapMath.heat(now - 600_000L, now, online = false), 0.001f)
        assertEquals(0.25f, NetMapMath.heat(now - 1_200_000L, now, online = false), 0.001f)
        assertTrue(NetMapMath.heat(now - 86_400_000L, now, online = false) < 0.01f)
    }

    @Test fun netMapTrailMath() {
        val now = 1_000_000_000L
        assertEquals(1f, NetMapMath.trailAlpha(now, now), 0.001f)
        assertTrue(NetMapMath.trailAlpha(now - 86_400_000L, now) < NetMapMath.trailAlpha(now - 3_600_000L, now))
        assertEquals(1f, NetMapMath.trailFraction(now, now), 0.001f)
        assertTrue(NetMapMath.trailFraction(now - 86_400_000L, now) < 0.4f)
        assertTrue(NetMapMath.trailFraction(now - 30L * 86_400_000L, now) >= 0.25f)
    }

    @Test fun netMapSegmentKeys() {
        assertEquals("192.168.4.0/24", NetMapMath.segmentKey("LAN", "192.168.4.23", "Henson|192.168.4.1"))
        assertEquals("Henson", NetMapMath.segmentKey("LAN", "", "Henson|192.168.4.1"))
        assertEquals("BLE", NetMapMath.segmentKey("BLE", "", ""))
        assertEquals("now", NetMapMath.ageLabel(1000L, 30_000L))
        assertEquals("4m", NetMapMath.ageLabel(0L, 240_000L))
        assertEquals("3h", NetMapMath.ageLabel(0L, 3L * 3_600_000L))
        assertEquals("2d", NetMapMath.ageLabel(0L, 2L * 86_400_000L))
    }

    @Test fun netMapLayerPrefsRoundTrip() {
        val sel = setOf(MapLayer.THREAT, MapLayer.SWEEP)
        assertEquals(sel + MapLayer.TOPOLOGY, NetMapLayerPrefs.decode(NetMapLayerPrefs.encode(sel)))
        assertEquals(MapLayer.DEFAULTS, NetMapLayerPrefs.decode(null))
        assertEquals(MapLayer.DEFAULTS, NetMapLayerPrefs.decode("bogus"))
        assertEquals(setOf(MapLayer.TOPOLOGY, MapLayer.THREAT), NetMapLayerPrefs.decode("threat"))
        // Topology cannot be toggled off; others flip.
        assertTrue(MapLayer.TOPOLOGY in NetMapLayerPrefs.toggle(MapLayer.DEFAULTS, MapLayer.TOPOLOGY))
        assertFalse(MapLayer.THREAT in NetMapLayerPrefs.toggle(MapLayer.DEFAULTS, MapLayer.THREAT))
        assertTrue(MapLayer.SWEEP in NetMapLayerPrefs.toggle(MapLayer.DEFAULTS, MapLayer.SWEEP))
    }
}
