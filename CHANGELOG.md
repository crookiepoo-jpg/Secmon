# SecMon changelog

## 0.48
Network map modernized into a GEOINT-style layer display. The tactical street map is unchanged.
- Layer stack on one canvas, toggles persisted with live counts: Topology (always on, the existing ring layout), Threat (flagged devices pulse red, review amber), Approval (solid ring = approved, dashed = unapproved), Activity (halo brightness decays with last-seen age, 10-minute half-life), Trails (fading history ticks along each link, from the Timeline connection log), Segments (dashed bounds grouping devices by subnet/network), Sweep (radar scan mode over the same layout; the Radar view remains one chip away).
- Intelligence-console chrome, restrained: fine relative grid with E/N coordinate ticks (abstract units from the ring math, centre E+00 N+00 — position means trust and grouping, never physical location), tabular HUD bar (nodes / online / approved / review / flagged / selected grid ref), selected-device readout with segment, heat %, last-seen age and event count, strict legend. Red is threat only, amber is warning only.
- No new data sources, stores or permissions: DeviceBook, SessionManager/Timeline and LanScanner only. Filters (LAN/Bluetooth/Wi-Fi, approved-only), approve/un-approve/copy-IP actions and the device list are unchanged. Layer/heat/trail/grid math is pure Kotlin with unit tests.

## 0.47
Navigation fix: the bottom bar (and with it the Map tab) is back.
- Root cause: the bar was hidden whenever the keyboard was up, judged by WindowInsets.isImeVisible. On 3-button-nav phones like the Galaxy A42 the IME inset includes the navigation-bar height even with the keyboard closed, so it read "keyboard up" permanently and the bar never appeared. The bar is now always shown except on full-screen pages (map/sniffer/log); the keyboard overlays it.
- Proper edge-to-edge: screens pad for the status bar, the bottom bar pads for the navigation bar, and the bar is taller with a brighter divider so it cannot be missed or clipped.
- Street map no longer depends on one button: a prominent Street map card on Home (under Safe Mode) and a Street map chip beside Network map / Radar both open the tactical street map, in addition to the Map tab.

## 0.46
Tactical map: street + building overlay fixed and made the centre of the map.
- Root causes fixed: a pre-0.45 saved base-map "Off" no longer silently defeats the Hybrid street default (migrated once, explicit Off still respected after); OpenStreetMap downloads now try the main Overpass server first (the fast mirrors were returning error pages), use a leaner buildings/roads-first query with places merged separately, longer timeouts, and multipolygon building relations; building footprints are filled and outlined to read over satellite/streets instead of a faint tint; approximate location permission now places the map; USGS imagery capped at its real max zoom.
- A blank map explains itself: status readout shows base map, tiles loaded/failed with the last error, OpenStreetMap source and building/road/camera/place counts, GPS state, and a warning when the base map is Off.
- Tactical focus 100 ft to 2 blocks (default 2, remembered; larger ranges remain), pinch zoom plus explicit + / - buttons, pan, recenter, heading-up/north-up toggle.
- Every signal on the map: Wi-Fi, BLE, cell and LAN devices plus cameras/towers/places. Placed sources show bearing/range labels, uncertainty rings, flagged/approved state and NEW markers; unplaced sources sit as tappable markers on their range ring (direction unknown, honestly labelled) and LAN devices on the outer ring. Tap anything for its detail sheet.
- Intelligence-grade readout, restrained by design: position, MGRS grid reference, plus code, heading, accuracy, nearest street, signal summary with flagged/new counts, data-source health. Subtle coordinate grid with lat/lon ticks and bearing sectors; muted symbology with a strict legend; layer presets All / Threats / Infrastructure; layers and radius persist across restarts.

## 0.45
Street map is back, modernized:
- Hybrid by default: fresh installs (and new phones) open on satellite imagery with street and place labels over it, Esri tiles, no key needed. A saved base-map choice is still respected, including Off.
- Map-type picker in the Google Maps style: floating info card, round layer/list/compass/recenter buttons on the right edge, bottom sheet for tapped places and sources, pill range chips (100 ft, 1-6 blocks). Picker lists Hybrid, Streets, Satellite, Dark gray, USGS, Google hybrid/roads (your key, memory-only tiles) and Off, with what each is and whether it needs a key.
- Names on the map: street, building (and address), park, water, rail and place names from the OpenStreetMap data already downloaded, decluttered and zoom-gated so they stay readable over imagery. Traffic signals and bus stops get their own markers.
- Geospatial readout: coordinates, plus code, degrees/minutes/seconds, GPS accuracy and provider, heading with a compass rose and facing cone at your dot, speed and altitude when available, nearest street and named places, current range and zoom.
- No-location states explain themselves: permission needed, location services off, or waiting for a fix, each with the next tap.
- Tests: plus-code, compass, coordinate and label-threshold logic covered.
- Safe Mode: a big always-visible button on Home (plus Quick Settings tile and `safemode on|off|status` CLI) for entering a threatening environment. One tap snapshots the Vault, logs a case note with time/place, stops the Bridge, closes ADB 5555, stops the sniffer, pauses scanning and enables Do Not Disturb if allowed; a live checklist guides airplane mode/Wi-Fi/Bluetooth/NFC/location, which Android will not let apps flip silently. State persists across restarts with an ongoing notification; exit is hold-to-confirm with optional restore of prior Bridge/scanning/DND. Suggested automatically on new/open networks or live flagged sources.

## 0.44
Polish pass: the finish competing security apps have, without changing how SecMon works.
- Vault import: the missing half of export. Home > Vault > Import file (system picker) or Import Download/SecMon brings plain files back in, re-encrypted under this phone's key, kind guessed from the name, duplicates skipped. CLI: `vault import` / `vault import <path>`. This is the phone-to-phone path: export on the old phone, copy to Download/SecMon on the new one, import.
- First run: a welcome card on Home explains the score, why Wireless needs location permission, and the approve-to-baseline flow, with Turn on Wireless / Run Self test shortcuts. Dismiss with Got it; bring it back from the footer.
- Security patch: Self test now reports patch age in plain words. On end-of-life phones (no update exists) the dive gives mitigations instead of a dead end, and approving the patch_older_than_180d finding accepts the risk: flag stays visible, score cost stops.
- Accessibility: buttons and bottom-nav tabs announce their role and selected state, the score ring reads as "Security score N of 100", decorative icons are hidden from screen readers, and the Vault search and kind chips are labelled.
- Empty states: Console and Timeline say what to do next instead of showing a blank list; Vault distinguishes "nothing saved" from "no matches".
- About footer on Home: version, offline-first promise, help index and welcome-card shortcuts.
- Docs: README rewritten to match the real app (it still said "v0.1 scaffold"), new PRIVACY.md data-safety page listing every outbound call, app name/description moved to string resources.
- Tests: first unit tests (byte helpers, vault kind guessing, patch age, help-topic integrity) run in CI's existing test step; lint/test reports upload on CI failure.

## 0.43
- Vault: one private folder the app creates for everything it saves. Items are catalogued (kind, case, size, hash, date), stored once by SHA-256, gzipped when text-like and encrypted with AES-256-GCM under a non-exportable Keystore key. Case artifacts, bundles, reports, evidence exports, daily snapshots (device book, score, connections, self test, crash log) all go there; no plaintext copies are left in the app folder. Home > Vault: browse, search, verify, export to Download/SecMon, delete, prune. CLI: `vault status|list|search|verify|export|snapshot|prune`.

## 0.42
Forensic case files, a network map, and repo protection:
- Approved stays approved: every LAN device is now a connection you can approve, approvals survive scans and restarts, and an approved device that later looks risky stays approved with its flag shown. Approved items no longer cost security score.
- Network map (Radar tab > Network map): router in the middle, approved devices on the inner ring, review and flagged devices outside, offline approved devices dimmed with dashed links. LAN, Bluetooth and Wi-Fi views. Tap a device to approve or un-approve. Remembered in a persistent device book.
- Case files (Home > Case file): open a case, notes, collect (device, every app with signer and risky permissions, network, self test; optional ADB: settings, sockets, accessibility, device admin, logs), full-text search, hash-chained chain of custody with Verify, signed bundle (Keystore ECDSA P-256) with verify.sh, HTML court-style report. Saved to Download/SecMon. CLI: `case new|status|list|note|acquire [adb]|verify|bundle|search|close`.
- Repo protection: scripts/repoguard.sh (fix, scan, history, hook, status, lock, purge) blocks tokens, keys, databases, captures and case files from being committed; ship.sh runs it before every commit. App backup is switched off. SECURITY.md.

## 0.41
- scripts/adbperf.sh: measure (cold start, frames, memory, CPU, battery, crashes), tune (compile ahead of time, Doze exemption, background allow, active standby bucket), undo, before/after report, crashes, heavy. Saves to ~/adb-perf/ with SHA-256.
Whole-app look revamp, modern pro dark:
- New theme: graphite surfaces, one mint accent, status colours, sans-serif text (monospace kept for command output and logs). Matrix rain is off.
- Home tab: security score ring (0-100) with the reasons it lost points, live threat count, network card, quick actions, recent activity.
- Radar tab: animated radar of LAN devices (by reply time) and Wi-Fi/Bluetooth (by signal). Tap a dot for details; Track starts the BLE tracker.
- Timeline tab: all connections by day, filters, approve/end/block, and Export evidence (hash-chained text file plus SHA-256, also copied).
- Bottom navigation (Home, Radar, Map, Timeline, Console). The old control panel is the Console tab. ADB and Self test open as sheets from Home.

## 0.40
- Self test deep dive: tap any finding for why it matters, live readings taken now, numbered fix steps and the CLI equivalent. `sec selftest dive <name>` prints the same.

## 0.39
Hardening pass, no new feature areas:
- Guard: a crash on a background thread is saved to crash.log and the app keeps running; main-thread crashes are saved first. `sec crash`, `sec crash clear`.
- Self test: new [test] button and `sec selftest [deep]` check permissions, Location/Bluetooth/Wi-Fi switches, GPS, map, bridge, LAN, ADB ports and a real shell command, each with its fix; [grant missing] asks for every permission at once.
- Bridge: at most 8 clients, 8 KB line limit, pause after 8 wrong tokens a minute, closes live clients on stop, reports why it could not start, errors in commands no longer drop the connection.
- Every command is wrapped so an exception returns an error message.
- ADB shell: a stale connection is dropped and the command retried once.
- BLE tracker: says why when Bluetooth is off, scan permission is missing, or the scan fails; restarts the scan after 12 s of silence.
- LAN button: scan errors are shown instead of crashing.

## 0.38
- ADB shell: the end of a command (the library reports "Stream closed") is no longer treated as a failure, so output is kept. Commands that do not exist now print the shell error.

## 0.37
- ADB shell works on any device: set a target ip[:port] (blank = this phone), `[find devices]` sweeps the Wi-Fi for open ADB, `adb run @host cmd`, `adb scan`.
- Remote devices can be paired too (pairRemote), and each target keeps its own connection and key trust.
- Locate: `[locate]` / `adb locate @host` reads model, Bluetooth and Wi-Fi address and signal; `[track <address>]` hands it to the BLE tracker. `[notify it]` and `[volume blip]` make a device show itself.
- LAN scan names Roku and Android TV devices.

## 0.36
- Intruder screen: full-screen skull and crossbones warning over the lock screen (AlertActivity), with vibration, the source address and [lock down 5555].
- scripts/adbshield.sh start|test|allow|log: watches adbd ports over your ADB link and raises the screen for any address that is not you. Alerts are logged.

## 0.35
- scripts/adbbaseline.sh: create, check, approve and status for an approved/normal baseline (apps, permissions, powers, accessibility and admins, settings, listening sockets, platform), tamper-checked and hashed.

## 0.34
- In-app ADB shell: command box, quick checks ([apps] [sockets] [access] [patch] [who]) and `sec adb run <command>` using the paired connection.

## 0.33
- scripts/adbaudit.sh: no-root security audit over ADB (patch level, verified boot, SELinux, proxy, accessibility/notification access, overlay and install rights, sideloaded apps, listening sockets, VPN) saved with a SHA-256.
- adbhook.sh uses the Wi-Fi address for port 5555 (avoids the emulator-5554 duplicate).

## 0.32
- Fix pairing: the ADB key is read as a plain RSA key (Conscrypt returns a non-CRT key object).

## 0.31
- Full Wireless debugging pairing client inside the app (libadb-android: SPAKE2, TLS 1.3, AES-GCM). `[pair now]` or `adb pair <code>`.
- A notification with a text field appears while the pairing dialog is open, so the code can be typed without leaving it.
- After pairing the app connects and opens classic ADB on 5555, so Termux just runs `adb connect 127.0.0.1:5555` and approves Android's dialog. `[close 5555]` undoes it.
- scripts/addjitpack.sh adds the JitPack repository to settings.gradle once.

## 0.30
- ADB hookup now pops Android's approve dialog: opening the [adb] panel (or `adb prompt`, or adbhook.sh) makes SecMon's built-in ADB client
  knock on adbd so "Allow USB debugging?" appears for its key. `[show approve dialog]` retries. Needs classic TCP ADB (port 5555);
  Wireless debugging still uses the pairing-code dialog from Settings, and the panel says so when it detects it.
- adbhook.sh waits up to 60 s for you to approve an "unauthorized" device.

## 0.29
- BLE close-in tracking: `[track this device]` on a BLE source starts a fast scan filtered to its address, with a live signal meter,
  warmer/colder trend, walk trail coloured by signal, finer position fit with an error ring, a "walk here" flag for the unmeasured side,
  optional vibration that speeds up as you get closer, and `ble track|status|stop` in the CLI.
- LAN scan results scroll in a taller panel.

## 0.28
- Help and learning for the whole app: long-press any button, chip or card for what it does, how it works, the CLI equivalent and its history.
  `[?]` opens the help index with six short lessons. `sec help` and `sec help <topic>` give the same text in Termux.
- LAN scanner: `[lan]` / `sec lan scan` / `sec lan list`. Sweeps the Wi-Fi network with TCP (open or refused), SSDP, mDNS, a slow retry for
  sleeping devices, web banners and reverse DNS; sockets bound to the Wi-Fi network; confidence per device; new or risky devices open flagged cards.

## 0.27
- Replaced CARTO tiles (now key-only, watermarked) with Esri Dark gray and Esri Streets; old cached CARTO tiles are deleted.

## 0.26
- Sources heard strongly are kept close to where they were heard (fixes a strong network drifting across the street).

## 0.25
- Map underlays: Satellite (Esri), USGS imagery, Dark gray and Streets (Esri) with no key; Google hybrid/roads with your own Map Tiles API key.
  Layers > Base chip cycles them. `sec map base <id>`, `sec map key paste`.

## 0.24
- Packaging fix: zip now unpacks straight into the project (0.19 to 0.23 were nested in a secmon/ folder).


## 0.23
- Map: cell glow capped, title no longer wraps, map cache bumped so buildings re-download, hint when no buildings.
- Home: filter tabs scroll instead of wrapping ("OTHER" no longer splits).

## 0.22
- Map details card is compact and scrolls; bottom status is one line.

## 0.21
- Map: `[list]` of everything heard (works without GPS placement), tap to focus; `[layers]` toggle; `Center` chip;
  cheaper glow drawing; weak-GPS warning.

## 0.20
- `[copy token]` button, `[adb]` hookup panel (auto-finds pairing and connect ports), `sec adb info`, `scripts/adbhook.sh`.

## 0.19
- In-app perf and UX audit: `sec perf`, Diagnostics `[perf]`, `scripts/uxcheck.sh`.
- 11 sp minimum text, 40 dp chips, battery-friendly BLE/GPS/animations.
