package com.example.secmon.core

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Built-in help and learning. Long-press almost any control to see what it does, how it works,
 * the equivalent command line, and its history. The same text is available in Termux: `sec help <topic>`.
 */
object Help {
    class Topic(
        val id: String, val area: String, val title: String, val what: String, val tech: String,
        val cli: List<String>, val since: String, val history: List<String> = emptyList()
    )

    val current = MutableStateFlow<String?>(null)
    val indexOpen = MutableStateFlow(false)
    private var prefs: SharedPreferences? = null

    fun attach(ctx: Context) {
        prefs = ctx.applicationContext.getSharedPreferences("help_use", Context.MODE_PRIVATE)
    }

    fun show(id: String) {
        if (topic(id) != null) current.value = id
    }

    fun used(id: String) {
        val p = prefs ?: return
        val n = p.getInt("n_$id", 0) + 1
        p.edit().putInt("n_$id", n).putLong("t_$id", System.currentTimeMillis()).apply()
    }

    fun usage(id: String): String {
        val p = prefs ?: return "no usage recorded"
        val n = p.getInt("n_$id", 0)
        if (n == 0) return "not used yet on this phone"
        val t = p.getLong("t_$id", 0L)
        return "used $n time${if (n == 1) "" else "s"}, last " + SimpleDateFormat("MMM d HH:mm", Locale.US).format(Date(t))
    }

    fun topic(id: String): Topic? = topics.firstOrNull { it.id == id }

    fun areas(): List<String> = topics.map { it.area }.distinct()

    /** Maps a chip label on the map to its help topic. */
    fun keyFor(label: String): String = when {
        label.startsWith("Wi-Fi") -> "layer.wifi"
        label.startsWith("BLE") -> "layer.ble"
        label.startsWith("Cell") -> "layer.cell"
        label.startsWith("Cameras") -> "layer.cam"
        label.startsWith("Buildings") -> "layer.bld"
        label.startsWith("Roads") -> "layer.road"
        label == "Heat" -> "layer.heat"
        label == "Dots" || label == "Icons" -> "layer.dots"
        label == "Places" -> "layer.poi"
        label.startsWith("Base") -> "layer.base"
        label == "Center" -> "map.center"
        else -> "map.range"
    }

    fun render(t: Topic): String = buildString {
        append(t.title.uppercase()).append("\n")
        append("${t.area} | since ${if (t.since.startsWith("before")) t.since else "v" + t.since}\n\n")
        append(t.what).append("\n\n")
        append("HOW IT WORKS\n").append(t.tech).append("\n\n")
        append("COMMAND LINE (Termux: bash ~/secmon/scripts/sec.sh ...)\n")
        for (c in t.cli) append("  $ ").append(c).append("\n")
        if (t.history.isNotEmpty()) {
            append("\nHISTORY\n")
            for (h in t.history) append("  - ").append(h).append("\n")
        }
        append("\n").append(usage(t.id))
    }.trimEnd()

    fun index(): String = buildString {
        for (a in areas()) {
            append(a.uppercase()).append("\n")
            for (t in topics.filter { it.area == a }) append("  ${t.id}  ${t.title}\n")
        }
        append("\nUse: help <id>   e.g. help map.list")
    }.trimEnd()

    /** Features older than 0.18 predate version tracking, so they are marked as such rather than guessed. */
    private fun early(v: String) = v.removePrefix("0.").toIntOrNull()?.let { it < 18 } == true

    private fun t(
        id: String, area: String, title: String, what: String, tech: String, cli: List<String>,
        since: String, vararg history: String
    ) = Topic(id, area, title, what, tech, cli, if (early(since)) "before 0.18" else since, history.filter { !early(it.substringBefore(':')) })

    val topics: List<Topic> = listOf(
        // ---------------- Learn ----------------
        t("learn.1", "Learn", "1. What SecMon does",
            "SecMon watches what is connecting to your phone and what your phone is connecting to, then asks you to approve what you recognise.",
            "Sources: Wi-Fi/Ethernet network, BLE and Wi-Fi scans, NFC, a local VPN packet capture, adb/developer-option checks and app permissions. Each becomes a card with a state. Nothing is sent off the phone except map downloads and the optional update check.",
            listOf("integrity check", "net status", "conn list"), "0.1"),
        t("learn.2", "Learn", "2. The colours",
            "Green = ACTIVE and not yet reviewed. Blue = APPROVED by you. Red = ENDED or blocked. Amber text = a finding worth a look.",
            "State is computed in Connection.state: ended if it has an end time, approved if you approved it and it was accessed, otherwise active. Approvals are remembered between sessions by a key made from the source and peer.",
            listOf("conn list", "conn show <id>", "conn approve <id>"), "0.5"),
        t("learn.3", "Learn", "3. Approving and remembering",
            "Approve things you recognise. SecMon remembers them, so next time they appear already blue. Flagged items never auto-approve.",
            "Approvals are stored in the approved_peers preference. open() checks the key and skips flagged items. [forget] removes the memory.",
            listOf("conn approve <id>"), "0.8", "0.8: approved items persist between sessions"),
        t("learn.4", "Learn", "4. Using Termux",
            "The bridge lets Termux run SecMon commands without adb. Turn it on in the app, copy the token, paste it into Termux once.",
            "A loopback TCP server on 127.0.0.1:47821. scripts/sec.sh sends TOKEN + command through bash /dev/tcp. Commands that approve, block, end or reveal the token are refused over the bridge.",
            listOf("echo TOKEN > ~/.secmon_token", "bash ~/secmon/scripts/sec.sh net status"), "0.4"),
        t("learn.5", "Learn", "5. Reading the map",
            "Dots are Wi-Fi (cyan), BLE (purple), cell (amber). The faint circle around a dot is how far off the estimate could be. Red ring = flagged, blue ring = approved.",
            "Each reading is stamped with the GPS fix closest in time. A source is placed after it is heard from 3 spots at least 10 m apart. Strong signals are kept near where they were heard. Weak or unplaced sources still show in [list].",
            listOf("scan status", "perf"), "0.13", "0.18: GPS-time pairing and the located rule", "0.21: [list] works without placement", "0.26: strong sources stay near where heard"),
        t("learn.6", "Learn", "6. Reading packets",
            "The sniffer shows every packet that leaves or enters the phone while capture is on: who, where, what protocol, how big.",
            "A local VPN (address 10.8.0.2) hands the app every IP packet. They are parsed into TCP/UDP/DNS/TLS/QUIC rows and grouped into flows and apps. QUIC can be blocked so traffic falls back to visible TLS.",
            listOf("sniff status", "sniff dns", "sniff apps"), "0.7"),

        // ---------------- Home ----------------
        t("home.title", "Home", "Title (hidden diagnostics)",
            "Tap the > SECMON_ title five times quickly to open the hidden Diagnostics page.",
            "A tap counter resets after 1.5 s. Diagnostics holds the debug log, perf audit, update check and map test.",
            listOf("perf", "perf reset"), "0.14"),
        t("home.netcard", "Home", "Network card",
            "Shows the network you are on, whether it is known, and its address, gateway and DNS. Tap it for details. Blue means you approved it.",
            "NetWatcher picks the real (non-VPN) network, reads LinkProperties, and compares gateway and access point with a saved baseline. Verdicts: known network, NEW gateway, first time seen.",
            listOf("net status", "net audit"), "0.12", "0.16: remembers approved networks"),
        t("home.state", "Home", "ACTIVE / APPROVED / ENDED tiles",
            "Counts of connections in each state. Tap one to filter the list to it; tap again to clear.",
            "A filter on Connection.state applied on top of the source tabs.",
            listOf("conn list"), "0.5"),
        t("home.filter", "Home", "Source tabs",
            "ALL, SHELL, NET, MY NETS, BLE/NFC, OTHER narrow the list by where an item came from.",
            "SHELL = adb, Termux, Shizuku, root, in-app console. NET = packet flows, Wi-Fi, network checks and LAN devices. MY NETS = networks you have a verdict for. BLE/NFC = nearby radios. OTHER = sensors and app findings.",
            listOf("conn list"), "0.5", "0.23: tabs scroll instead of wrapping"),
        t("home.scan", "Home", "[scan]",
            "Starts or stops scanning for nearby Bluetooth LE devices, Wi-Fi networks and NFC. The map needs it to place sources.",
            "BLE scan in balanced mode, Wi-Fi poll every 12 s (Android allows about 4 foreground scans per 2 min), NFC watcher. GPS switches to 1 Hz while scan is on, otherwise 8 s / 5 m.",
            listOf("scan status"), "0.6", "0.19: BLE balanced mode, slower idle GPS"),
        t("home.bridge", "Home", "[bridge]",
            "Turns the Termux command bridge on or off.",
            "Starts or stops CliServer on 127.0.0.1:47821. It only accepts connections from this phone and needs the token.",
            listOf("cli token  (in-app console only)"), "0.4"),
        t("home.token", "Home", "[copy token]",
            "Copies the bridge token to the clipboard so you can paste it into Termux.",
            "Same value as the in-app command 'cli token'. In Termux: echo TOKEN > ~/.secmon_token. Treat it like a password.",
            listOf("echo TOKEN > ~/.secmon_token"), "0.20"),
        t("home.adb", "Home", "[adb]",
            "Opens the ADB hookup panel that finds your Wireless debugging ports and gives one-tap copy and approve.",
            "Uses mDNS (_adb-tls-pairing._tcp and _adb-tls-connect._tcp) to find the ports. The pairing port exists only while the pairing dialog is open.",
            listOf("adb info", "bash ~/secmon/scripts/adbhook.sh"), "0.20"),
        t("home.audit", "Home", "[audit]",
            "Re-runs the security checks: integrity (developer options, adb), network (VPN, proxy, user CAs, private DNS) and app permissions.",
            "IntegrityChecker, NetAuditor and AppAuditor. Findings that look suspicious open flagged cards.",
            listOf("integrity check", "net audit", "perms audit --risky"), "0.3"),
        t("home.lan", "Home", "[lan]",
            "Scans your Wi-Fi network for other devices and tells you what each one probably is, with a confidence score. New or risky devices open flagged cards.",
            "Phases: (1) SSDP and mDNS discovery, (2) TCP sweep where an open OR refused port proves a host is alive, (3) a slower retry for silent hosts that may be asleep, (4) port and web-banner fingerprinting plus reverse DNS, (5) comparison with the devices remembered for this gateway. Sockets are bound to the Wi-Fi network so the sniffer VPN cannot distort it. Android 11+ hides MAC addresses, so identity is name or IP.",
            listOf("lan scan", "lan list"), "0.28"),
        t("nav.dash", "Navigation", "Home tab", "Your security score, live threats, network and quick actions in one place.", "DashboardScreen reads Score, SessionManager, NetWatcher and LanScanner.", listOf("selftest", "lan list"), "0.41"),
        t("nav.radar", "Navigation", "Radar tab", "A live radar of every device heard: LAN devices by reply time, Wi-Fi and Bluetooth by signal strength. Tap a dot for details.", "RadarScreen places each blip at a radius from RTT or RSSI and a stable angle from a hash of its id. Distance is relative, not metres.", listOf("lan list", "scan status"), "0.41"),
        t("nav.timeline", "Navigation", "Timeline tab", "Every connection and event, newest first, with filters, approve and block, and a hashed evidence export.", "TimelineScreen lists SessionManager.connections. Export writes a hash-chained text file plus a SHA-256 sidecar to the app files folder.", listOf("conn list"), "0.41"),
        t("nav.console", "Navigation", "Console tab", "The original control panel with every command button, ADB, self test and bridge.", "HomeScreen, unchanged apart from the new colours.", listOf("help"), "0.41"),
        t("nav.home", "Navigation", "Console tab", "The original control panel.", "HomeScreen.", listOf("help"), "0.41"),
        t("home.score", "Home", "Security score", "A 0 to 100 score. Failed self-test checks, flagged connections, risky or new LAN devices and an unknown router each cost points, with a cap per category.", "core/Score.kt. It runs off the main thread every 45 seconds and after scans. Secure 90 and up, Good 75, Needs attention 55, otherwise At risk.", listOf("selftest"), "0.41"),
        t("home.tile", "Home", "Status tile", "Tap to jump to the matching screen.", "Navigation shortcut.", emptyList(), "0.41"),
        t("radar.blip", "Radar", "Radar dot", "One device or signal. Tap it for its address, role and risk. Red means a risky service, amber means new.", "Selected key is kind:id.", listOf("lan list"), "0.41"),
        t("netmap.layers", "Network map", "Layer stack", "Toggle overlays on the network map: Topology (always on), Threat (flagged pulse red, review amber), Approval (solid ring approved, dashed unapproved), Activity (halo fades as a device goes quiet), Trails (history ticks along each link), Segments (dashed bounds grouping a subnet), Sweep (radar scan over the same layout). Choices are remembered. Position here means trust and grouping, never physical location; grid references are relative units. The real street map is the Map tab.", "MapLayer enum; layers composite over the ring layout (radius 0.16+0.105/ring, cap 48). Heat decays with a 10-minute half-life from last-seen; trails come from the Timeline connection log. No location data is used on this screen.", listOf("lan list", "conn list"), "0.48"),
        t("netmap.hud", "Network map", "HUD readout", "Tabular counts above the map: nodes, online, approved, to review, flagged, and the selected device's relative grid reference. Tap a device for its segment, activity heat, last-seen age and event count.", "Counts read DeviceBook plus live SessionManager connections; grid ref is E/N relative units from ring position, centre E+00 N+00.", listOf("scan status"), "0.48"),
        t("timeline.export", "Timeline", "Export evidence", "Saves the visible records as a text file where every line is chained to the one before by SHA-256, plus a separate hash of the whole file, and copies the text.", "core/Evidence.kt. Changing, removing or reordering any record breaks every later hash. Files are in the app's evidence folder.", emptyList(), "0.41"),
        t("case.panel", "Case file", "Case file", "Open a case and SecMon records every connection, approval and flag into it, with a chain of custody you can verify.", "forensic/CaseStore.kt: SQLite with full-text search. Custody rows are hash-chained: each hash covers the previous row.", listOf("case new", "case status", "case note", "case search"), "0.42"),
        t("case.acquire", "Case file", "Collect", "Takes a read-only snapshot: device and patch level, every app with its signer and risky permissions, network and LAN devices, self-test. With ADB it also pulls settings, sockets, accessibility, device admin, logs. Each file gets a SHA-256 and a custody entry.", "forensic/Acquire.kt. Nothing is changed on the phone.", listOf("case acquire", "case acquire adb"), "0.42"),
        t("case.verify", "Case file", "Verify chain", "Recomputes the whole custody chain and tells you if any entry was edited or removed.", "CaseStore.verifyChain recomputes sha256(prev|case|ts|actor|action|detail) for every row.", listOf("case verify"), "0.42"),
        t("case.bundle", "Case file", "Signed bundle", "Packs the case into a zip, signs it with a key held in the Android Keystore, and saves it to Download/SecMon. On any computer, sh verify.sh checks hashes, the signature and the custody chain.", "forensic/Bundler.kt. ECDSA P-256; the private key cannot leave the phone. manifest.json names the hash of SHA256SUMS and is what is signed.", listOf("case bundle"), "0.42"),
        t("case.report", "Case file", "Report", "A printable HTML report: scope, method, findings, timeline, artifact hashes, custody log and limitations.", "forensic/Report.kt. Open it in a browser and print to PDF.", listOf("case bundle"), "0.42"),
        t("vault.panel", "Vault", "Vault", "The one private folder the app creates for everything it saves: case artifacts, bundles, reports, evidence exports, daily snapshots and crash logs. Each item is listed here with its kind, case, size and hash.", "forensic/Vault.kt. Objects are named by SHA-256 so duplicates are stored once, gzipped when text-like, and encrypted with AES-256-GCM in 1 MB records under a Keystore key. The catalog is vault.db.", listOf("vault status", "vault list", "vault search", "vault import"), "0.43"),
        t("vault.import", "Vault", "Import", "Brings a plain file into the vault, re-encrypted under this phone's key. Use it to move exports from an old phone: copy them into Download/SecMon here, then Import, or pick any file. Importing the same file twice is harmless.", "Vault.importFile/importUri/importFromDownloads. Kind is guessed from the name (bundle, report, evidence, snapshot, crash, else artifact) and duplicates are skipped by SHA-256 plus name.", listOf("vault import", "vault import <path>"), "0.44"),
        t("vault.verify", "Vault", "Verify all", "Decrypts every stored file and checks its hash against the catalog, so you know nothing was damaged or changed.", "Vault.verify.", listOf("vault verify"), "0.43"),
        t("vault.prune", "Vault", "Prune old", "Deletes snapshots and crash logs older than 90 days. Cases, bundles, reports and evidence are never pruned automatically.", "Vault.prune.", listOf("vault prune 90"), "0.43"),
        t("vault.export", "Vault", "Export", "Decrypts one item into Download/SecMon so you can open it, or read it in Termux at ~/storage/downloads/SecMon. That copy is not encrypted.", "Vault.export uses MediaStore, so no storage permission is needed.", listOf("vault export <id>"), "0.43"),
        t("home.help", "Home", "[?] help",
            "Opens the help index. Long-press any button, chip or card to get help for just that item.",
            "Topics live in core/Help.kt and are also served by the CLI.",
            listOf("help", "help <topic>"), "0.28"),
        t("nav.sniffer", "Home", "[sniffer]", "Opens the packet capture screen.", "SnifferScreen reads PacketStore, filled by the local VPN service.", listOf("sniff status"), "0.7"),
        t("nav.map", "Home", "[map]", "Opens the tactical street map: hybrid satellite/street view, 100 ft to 2 blocks (up to 6), buildings, and every signal positioned. Reach it from the Map tab, the Street map card on Home, or the Street map chip beside Network map / Radar.", "MapScreen draws OpenStreetMap data and Esri/USGS/Google tiles on one metre grid, with heading, coordinates and place context.", listOf("scan status", "map base <id>"), "0.13", "0.47: three entry points, bottom-bar fix"),
        t("conn.row", "Home", "Connection card",
            "One item SecMon noticed. Tap for details and actions.",
            "Backed by SessionManager. The id is a short random string.",
            listOf("conn list", "conn show <id>"), "0.1"),
        t("conn.approve", "Home", "[approve]",
            "Marks it as something you recognise and remembers that between sessions.",
            "SessionManager.approve stores the peer key in approved_peers. Not available over the Termux bridge.",
            listOf("conn approve <id>  (in-app console)"), "0.5"),
        t("conn.forget", "Home", "[forget]", "Removes the saved approval so it needs review again.", "Deletes the key from approved_peers.", listOf("(in-app only)"), "0.8"),
        t("conn.end", "Home", "[end]", "Closes the card (marks it ENDED).", "Sets endedAt. It is kept in history up to 600 items.", listOf("conn end <id>  (in-app console)"), "0.1"),
        t("conn.block", "Home", "[block]", "Ends it and ignores that peer from now on.", "Adds the peer to the blocked set; scanners skip it.", listOf("conn block <id>  (in-app console)"), "0.1"),
        t("banner.action", "Home", "Banner buttons", "Crash and update notices. [send report] opens a pre-filled GitHub issue; [view] opens the new release.", "UpdateChannel reads GitHub releases/latest; you install manually.", listOf("(Diagnostics) [updates]"), "0.17"),

        // ---------------- Sniffer ----------------
        t("sniff.toggle", "Sniffer", "[start] / [stop]", "Starts or stops packet capture.",
            "Starts SnifferVpnService, a local VPN. Android asks permission the first time. Packets never leave the phone.",
            listOf("sniff status"), "0.7"),
        t("sniff.pcap", "Sniffer", "[pcap]", "Saves the capture as a .pcap file you can open in Wireshark.", "PcapWriter writes raw IPv4 frames with a standard pcap header to your Downloads folder.", listOf("sniff status"), "0.9"),
        t("sniff.clear", "Sniffer", "[clear]", "Empties the packet list and flows.", "PacketStore.clear().", listOf("(in-app only)"), "0.7"),
        t("sniff.quic", "Sniffer", "[quic]", "When blocked, QUIC (HTTP/3) is dropped so apps fall back to TCP+TLS, which you can see.", "QUIC packets are dropped inside the VPN so the app retries over TCP.", listOf("sniff status"), "0.9"),
        t("sniff.filter", "Sniffer", "Filter and protocol chips",
            "Filter packets. Type words: tcp, udp, icmp, dns, tls, http, quic, in, out, flagged, ip:1.1.1.1, port:853, app:chrome, host:example.com, or any text. Put ! straight in front of a word to exclude it, like !flagged.",
            "Every word must match (AND). Plain text searches the info, app, addresses and host. The protocol chips fill the filter box.",
            listOf("sniff dns", "sniff apps"), "0.10"),
        t("sniff.tabs", "Sniffer", "PACKETS / FLOWS / APPS", "Three views of the same capture: each packet, each conversation, and traffic per app.", "Flows group by remote address and port; apps group by uid.", listOf("sniff apps"), "0.10"),
        t("sniff.flowfilter", "Sniffer", "[filter flow]", "Shows only the packets of this conversation.", "Fills the filter with ip: and port: for the flow.", listOf("(filter box) ip:x port:y"), "0.10"),
        t("sniff.flow", "Sniffer", "Flow row", "One conversation with a remote address. Tap to see its packets.", "Key = remote ip + port.", listOf("sniff status"), "0.10"),
        t("sniff.app", "Sniffer", "App row", "Traffic for one app. Tap to filter the packets to it.", "App name comes from the uid owner of each connection.", listOf("sniff apps"), "0.10"),
        t("sniff.packet", "Sniffer", "Packet row", "One packet. Tap to see the decoded headers and a hex dump.", "Parsed from the raw IPv4 frame: IP, TCP/UDP, then DNS/TLS/HTTP summaries.", listOf("(pcap export to inspect in Wireshark)"), "0.7"),

        // ---------------- Safe Mode ----------------
        t("safe.mode", "Home", "Safe Mode button", "One-tap lockdown for entering a potentially threatening environment. Takes a Vault snapshot and case note first, then stops the Termux Bridge, closes classic ADB 5555, stops the sniffer, pauses wireless scanning and turns on Do Not Disturb if allowed. Not Android's diagnostic Safe Mode.", "SafeMode state persists across restarts; a notification and Quick Settings tile show it is on. Exit is hold-to-confirm in the sheet.", listOf("safemode on", "safemode status", "safemode off"), "0.45"),
        t("safe.checklist", "Home", "Safe Mode checklist", "Radios Android will not let an app flip silently: airplane mode, Wi-Fi, Bluetooth, NFC, location and Do Not Disturb access. Each row shows the live state and jumps to the right settings screen.", "Settings panels/intents; state read from WifiManager, Bluetooth/NFC adapters, Settings.Global and NotificationManager.", listOf("safemode status"), "0.45"),
        t("safe.exit", "Home", "Exit Safe Mode", "Hold the red button for about 1.5 seconds so it cannot be tapped off by accident or by someone grabbing the phone. Restore-prior puts back the Bridge, scanning and Do Not Disturb settings that were on before; sniffer and ADB stay off until you restart them.", "SafeMode.disable with the remembered prior state.", listOf("safemode off", "safemode off --norestore"), "0.45"),

        // ---------------- Map ----------------
        t("map.key", "Map", "[key]", "Shows what the colours and rings mean.", "Static legend.", listOf("(none)"), "0.13"),
        t("map.sync", "Map", "[sync]",
            "Refreshes everything: location, scans, network and the map download.",
            "Forces a new OpenStreetMap download and clears estimate caches. Retries automatically with growing pauses if it fails.",
            listOf("perf  (see map.downloads)"), "0.17", "0.21: renamed from [refresh]"),
        t("map.list", "Map", "[list]",
            "Lists every source heard in the last 10 minutes with signal, distance and age, even when it cannot be placed yet. Tap one to see details and centre it.",
            "Sightings.live() keeps the latest reading per source regardless of GPS quality. Distance for unplaced sources is only a range from signal strength.",
            listOf("scan status"), "0.21"),
        t("map.layers", "Map", "Layers button", "Opens the map-type picker and overlay switches: Hybrid, Streets, Satellite, Dark, USGS, Google (with your key) or Off, plus Wi-Fi, BLE, cell, cameras, places, labels, buildings, roads and heat.", "TileLayer providers; choice is remembered. Fresh installs start on Hybrid.", listOf("map base <id>", "map base hybrid"), "0.21", "0.45: Google-style picker sheet, hybrid default"),
        t("map.basemap", "Map", "Map type", "The picture under everything. Hybrid is satellite photos with street and place labels drawn over them, no key needed. Google types need your own Google API key and their tiles are kept in memory only.", "Esri/USGS tiles cached on the phone; Google via Map Tiles API session.", listOf("map base <id>", "map key <KEY>"), "0.45"),
        t("map.labels", "Map", "Labels", "Street, building, park, water and place names from OpenStreetMap, decluttered so they do not overlap. More names appear as you zoom in or pick a smaller range.", "Names already in the Overpass download; drawn with a halo over imagery.", listOf("(none)"), "0.45"),
        t("map.compass", "Map", "Compass and heading cone", "The mint cone at your dot points where the phone is facing; the rose at top right shows north (map is always north-up) and a mint needle for your heading. Coordinates, plus code and nearest street are in the card at the bottom.", "Rotation-vector sensor, falling back to GPS course while moving.", listOf("(none)"), "0.45"),
        t("map.geojson", "Map", "[geojson]", "Saves every estimated source as a GeoJSON file in Downloads (opens in QGIS or geojson.io).", "Sightings.exportGeoJson writes a FeatureCollection with kind, id, dBm, error and method.", listOf("(in-app only)"), "0.13"),
        t("map.allow", "Map", "[allow location]", "Asks Android for location permission, which the map and scans need.", "ACCESS_FINE_LOCATION.", listOf("(Android permission dialog)"), "0.13"),
        t("map.sourcerow", "Map", "Source row", "One signal source. Tap for details; placed sources also centre and zoom the map.", "Joins Sightings.live() with the placement estimate.", listOf("scan status"), "0.21"),
        t("map.center", "Map", "Center", "Appears after you pan or zoom. Returns the map to you.", "Resets pan and zoom (double-tap does the same).", listOf("(none)"), "0.21"),
        t("map.zoom", "Map", "Zoom buttons", "Plus and minus buttons zoom the map in and out; pinch and double-tap still work. Range chips set the overall radius: 100 ft to 2 blocks is the tactical focus, larger ranges remain available.", "Zoom is remembered only for the session; radius and layers persist.", listOf("(none)"), "0.46"),
        t("map.heading", "Map", "Heading-up", "Rotates the map so the direction the phone faces is up; tap again for north-up. The compass rose always shows true north.", "Rotation-vector sensor, falling back to GPS course.", listOf("(none)"), "0.46"),
        t("map.tactical", "Map", "Tactical readout", "Structured status under the map: position, MGRS grid reference, heading, accuracy, signal counts with flagged/new totals, base-map tile health and OpenStreetMap feature counts. A blank map now says why.", "TileLayer stats + OsmFetcher counts; MGRS computed on-device.", listOf("map status"), "0.46"),
        t("map.range", "Map", "Range chips", "How far around you the map covers: 100 ft, 1 or 2 blocks for tactical focus, up to 6 blocks (100 m each). Default 2 blocks, remembered.", "Sets the radius for the map download and the view scale.", listOf("(none)"), "0.13"),
        t("layer.wifi", "Map", "Wi-Fi layer", "Cyan dots: Wi-Fi access points. One router can show several dots (2.4 and 5 GHz are different BSSIDs).", "Each BSSID is its own source. Position is a signal-strength estimate.", listOf("scan status"), "0.13"),
        t("layer.ble", "Map", "BLE layer", "Purple dots: Bluetooth LE devices (trackers, headphones, watches...).", "Addresses rotate on many devices, so one device can appear as several.", listOf("scan status"), "0.13"),
        t("layer.cell", "Map", "Cell layer", "Amber: cell signals. Tower positions cannot be measured from signal strength, so they show a wide uncertain circle.", "CellReader reads the cell info Android exposes; the glow radius is capped when drawn.", listOf("scan status"), "0.15", "0.23: glow capped"),
        t("layer.cam", "Map", "Cameras", "Red squares: surveillance cameras mapped in OpenStreetMap near you.", "node[man_made=surveillance] from Overpass.", listOf("(none)"), "0.13"),
        t("layer.bld", "Map", "Buildings", "Outlines of buildings from OpenStreetMap. If it says 0, OpenStreetMap may not have them mapped on your block.", "way[building] with a separate retry query.", listOf("(none)"), "0.13", "0.23: cache bumped so buildings re-download"),
        t("layer.road", "Map", "Roads", "Streets, paths, rails from OpenStreetMap.", "way[highway] and railway, drawn in metre space.", listOf("(none)"), "0.13"),
        t("layer.heat", "Map", "Heat", "Soft glow behind each placed source, sized by its uncertainty.", "Layered translucent discs, scaled so crowds do not saturate.", listOf("(none)"), "0.18", "0.21: cheaper drawing"),
        t("layer.dots", "Map", "Dots / Icons", "Switches between plain dots and shape icons for sources.", "Dots fade as the error grows.", listOf("(none)"), "0.13"),
        t("layer.poi", "Map", "Places", "Shops, amenities and other named places from OpenStreetMap.", "node[amenity|shop|emergency].", listOf("(none)"), "0.13"),
        t("layer.base", "Map", "Base map", "Cycles the picture under the map: Off, Satellite, USGS imagery, Dark gray, Streets, and Google if you added a key.",
            "Web-mercator tiles aligned to the same metre grid. Esri and USGS need no key. Google tiles need your Map Tiles API key and are kept in memory only.",
            listOf("map base <off|esri|usgs|edark|estreet|gsat|groad>", "map key paste", "map key clear"), "0.25", "0.27: CARTO replaced by Esri dark gray and streets"),

        // ---------------- ADB ----------------
        t("adb.devsettings", "ADB", "[open dev settings]", "Opens Android Developer options so you can turn on Wireless debugging.", "Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS.", listOf("(none)"), "0.20"),
        t("adb.pair", "ADB", "[copy pair cmd]", "Copies adb pair with the live pairing address. Paste it in Termux, then type the 6-digit code.", "Address found by mDNS while the pairing dialog is open.", listOf("adb pair <ip:port>", "adb info"), "0.20"),
        t("adb.connect", "ADB", "[copy connect cmd]", "Copies adb connect with the live connect address.", "The connect port is different from the pairing port.", listOf("adb connect <ip:port>"), "0.20"),
        t("adb.script", "ADB", "[copy script cmd]", "Copies the one command that does the whole hookup in Termux.", "scripts/adbhook.sh restarts the adb server, pairs, connects and lists devices.", listOf("bash ~/secmon/scripts/adbhook.sh"), "0.20"),
        t("adb.prompt", "ADB", "[show approve dialog]",
            "Makes Android pop up its own approve dialog on this phone for SecMon's ADB key. Tick Always allow and tap Allow.",
            "A small ADB client connects to adbd on 127.0.0.1:5555 and the Wi-Fi address, answers the AUTH challenge, then offers the public key, which is what makes adbd show Allow USB debugging. It only works while classic TCP mode is on (adb tcpip 5555). Wireless debugging is TLS: it needs the pairing-code dialog from Settings instead, and the app tells you when it finds that.",
            listOf("adb prompt", "adb info"), "0.30"),
        t("adb.shield", "ADB", "Intruder screen",
            "Full-screen warning with a skull and crossbones, shown over the lock screen when a device that is not you connects to ADB. [lock down 5555] closes classic ADB.",
            "scripts/adbshield.sh polls the phone's sockets over your own ADB link, finds connections to adbd's ports from any address not on your allow list, logs them, and starts this screen. The intruder only sees an unauthorized device; nothing can be shown on their screen.",
            listOf("bash ~/secmon/scripts/adbshield.sh start", "bash ~/secmon/scripts/adbshield.sh test"), "0.36"),
        t("home.test", "Home", "[test]",
            "Checks every feature in one go: permissions, Location, Bluetooth and Wi-Fi switches, GPS, map, bridge, LAN, ADB. Each problem comes with the fix.",
            "Reads the permission and system state, tests the bridge port and the ADB ports, and with [deep test] runs a real shell command. [grant missing] asks for every missing permission at once.",
            listOf("selftest", "selftest deep", "selftest dive <name>", "crash", "crash clear"), "0.39"),
        t("adb.find", "ADB", "[find devices]",
            "Finds other devices on this Wi-Fi that accept ADB (TV, tablet, phone, box). Tap one to make it the shell target.",
            "Tries TCP 5555 on every address of your /24 through the Wi-Fi network (never the VPN), and lists Wireless debugging services seen by mDNS. A device that answers has classic ADB open to the whole network.",
            listOf("adb scan"), "0.37"),
        t("adb.locate", "ADB", "[locate]",
            "Reads a device's model, Bluetooth address, Wi-Fi address and the Wi-Fi signal it sees, so you can find it in the room.",
            "Runs getprop, settings, dumpsys bluetooth_manager and dumpsys wifi on the target. If a Bluetooth address shows up, [track ...] hands it to the BLE tracker. Many devices advertise with a random address, so tracking may not hear them.",
            listOf("adb locate @<ip>"), "0.37"),
        t("adb.ping", "ADB", "[notify it] / [volume blip]",
            "Makes a device show itself: a notification on phones and tablets, a volume bar on TVs and boxes. Use it to tell which of several devices is the one you are talking to.",
            "cmd notification post, or input keyevent for volume up then down (no net volume change).",
            listOf("adb run @<ip> input keyevent KEYCODE_VOLUME_UP"), "0.37"),
        t("adb.trackbt", "ADB", "[track <address>]",
            "Starts the Bluetooth tracker on the address read from the device, then follow it on the map.",
            "Calls the same fine tracker as [track this device].", listOf("ble track <address>"), "0.37"),
        t("adb.run", "ADB", "[run] (ADB shell)",
            "Runs one shell command on this phone with ADB-level access, no computer needed. The quick buttons run common security checks.",
            "Uses the paired ADB connection to open a shell: service with the command, reads up to 64 KB for 25 s, then closes. You must pair once first. ADB shell access is stronger than a normal app but is not root: other apps' private files stay unreadable.",
            listOf("adb run <command>", "adb run pm list packages -3"), "0.34"),
        t("adb.pairnow", "ADB", "[pair now]",
            "Pairs this app with Wireless debugging using the 6-digit code, with no computer. Afterwards it opens classic ADB on port 5555 so Termux can connect.",
            "Full pairing client: TLS 1.3 to the pairing port, the code plus the TLS exported key feed SPAKE2, then the app's RSA public key is sent encrypted with AES-128-GCM. This is the same exchange as adb pair. SecMon then connects and sends tcpip:5555.",
            listOf("adb pair <code>", "adb info"), "0.31"),
        t("adb.closetcp", "ADB", "[close 5555]", "Closes classic ADB on port 5555 again.", "Connects with the paired key and sends the usb: service, which restarts adbd in USB mode.", listOf("(in-app only)"), "0.31"),
        t("adb.approve", "ADB", "[approve ADB]", "Approves every unapproved ADB item in one tap.", "SessionManager.approve for each Source.ADB card that is still active.", listOf("conn approve <id>"), "0.20"),

        // ---------------- Diagnostics ----------------
        t("diag.copy", "Diagnostics", "[copy]", "Copies the log with addresses and coordinates removed, ready to paste to support.", "DebugLog.report(redact = true): MACs, IPv4 and coordinates are scrubbed.", listOf("(in-app only)"), "0.15"),
        t("diag.report", "Diagnostics", "[report]", "Opens a pre-filled GitHub issue with the redacted log.", "DebugLog.issueUrl.", listOf("(in-app only)"), "0.17"),
        t("diag.share", "Diagnostics", "[share]", "Shares the redacted log with another app.", "Android share sheet.", listOf("(in-app only)"), "0.15"),
        t("diag.save", "Diagnostics", "[save]", "Saves the log file to Downloads.", "DebugLog.save.", listOf("(in-app only)"), "0.15"),
        t("diag.perf", "Diagnostics", "[perf]", "Shows the efficiency and UX audit: frame timing, memory, CPU, battery, storage and findings.", "PerfAudit samples Choreographer frames while the app is in front and reads memory, CPU and battery.", listOf("perf", "perf --json", "perf reset"), "0.19"),
        t("diag.perfreset", "Diagnostics", "[reset]", "Starts a fresh measurement window for the audit.", "Clears frame stats and counters.", listOf("perf reset"), "0.19"),
        t("diag.testmap", "Diagnostics", "[test map]", "Checks that the OpenStreetMap server answers.", "GET overpass-api.de/api/status.", listOf("(in-app only)"), "0.15"),
        t("diag.updates", "Diagnostics", "[updates]", "Checks GitHub for a newer release.", "UpdateChannel.check reads releases/latest.", listOf("(in-app only)"), "0.17"),
        t("diag.clear", "Diagnostics", "[clear]", "Empties the debug log.", "DebugLog.clear.", listOf("(in-app only)"), "0.15"),
        t("diag.level", "Diagnostics", "Log level tabs", "ALL, THIS RUN, WARN, ERR filter the log lines.", "Level letters: D debug, W warn, E error, F fatal, H history.", listOf("(in-app only)"), "0.15"),

        // ---------------- General / CLI ----------------
        t("back", "General", "Back", "Returns to the previous screen.", "Also works with the Android back gesture.", listOf("(none)"), "0.1"),
        t("close", "General", "Close", "Closes this card or panel.", "UI only.", listOf("(none)"), "0.1"),
        t("cli.cheatsheet", "CLI", "Command cheat sheet",
            "Every SecMon command. In the app use the console at the bottom of Home. In Termux put bash ~/secmon/scripts/sec.sh in front.",
            "Commands are the same code the buttons call. Add --json for machine-readable output.",
            listOf(
                "integrity check", "net status", "net audit", "perms audit --risky", "nfc services", "bundle status",
                "conn list", "conn show <id>", "conn approve <id>", "conn end <id>", "conn block <id>",
                "sniff status", "sniff dns", "sniff apps", "scan status",
                "lan scan", "lan list", "ble track <address>", "ble status", "ble stop", "adb info", "map base <id>", "map key paste",
                "perf", "perf reset", "help", "help <topic>", "cli token"
            ), "0.4", "0.19: perf", "0.20: adb info", "0.25: map base, map key", "0.28: lan scan, lan list, help"),
        t("ble.track", "Map", "[track this device]",
            "Close-in tracking for one Bluetooth LE device once it is roughly located. Gives a live signal meter, which way is warmer, a finer position with an error circle, and where to walk next.",
            "Starts a fast scan filtered to that device's address. The signal is smoothed with a Kalman filter, your GPS trail is kept every 1.5 m, and a grid search fits three path-loss models around the rough spot to find the best position and a 1-sigma error. The flag shows the unmeasured side nearest you. Devices that rotate their address cannot be followed.",
            listOf("ble track <address>", "ble status", "ble stop"), "0.29"),
        t("ble.stop", "Map", "[stop] (tracking)", "Ends tracking and returns the scanner and GPS to normal power use.", "Stops the filtered scan and releases the fast-GPS hold.", listOf("ble stop"), "0.29"),
        t("ble.focus", "Map", "[show fix]", "Zooms the map onto the best position estimate for the tracked device.", "Pans to the fit and zooms to at least 2x.", listOf("ble status"), "0.29"),
        t("ble.buzz", "Map", "[buzz]", "Vibrates faster as the signal gets stronger, so you can search without watching the screen.", "A pulse every 1.6 s when weak down to every 0.2 s when strong. It stops if the device is not heard for 6 s.", listOf("(in-app only)"), "0.29"),
        t("ble.copy", "Map", "[copy fix]", "Copies the best position as latitude,longitude.", "Pasteable into any maps app.", listOf("ble status"), "0.29"),
        t("learn.7", "Learn", "7. Finding a Bluetooth device",
            "Open the map, tap the BLE dot or its row in [list], then [track this device]. Walk slowly in a line, turn 90 degrees, walk again. Follow warmer. Stop when you are about 1 m away.",
            "Signal strength falls with distance but is noisy indoors, so the app combines many readings from many spots. Walking around the device from different sides gives the best fix.",
            listOf("ble track <address>", "ble status"), "0.29"),
        t("lan.scan", "CLI", "lan scan / lan list", "Scan the local network, or show the last result.", "See home.lan for how the scan works. Takes 15 to 30 s.", listOf("lan scan", "lan list", "lan scan --json"), "0.28")
    )
}
