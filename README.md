# SecMon

Offline-first security monitor and network-forensics tool for Android. SecMon watches the
phone and the network around it — LAN devices, Wi-Fi, Bluetooth LE, NFC, app permissions,
per-app traffic — scores what it finds, and keeps the evidence in an encrypted vault on the
phone. Nothing is uploaded and nothing is backed up to the cloud; data leaves only when you
export or share it yourself.

Current version: see [`version.txt`](version.txt) · history: [`CHANGELOG.md`](CHANGELOG.md) ·
data handling: [`PRIVACY.md`](PRIVACY.md) and [`SECURITY.md`](SECURITY.md)

## What it does

- **Home** — security score (0–100) with the reasons it lost points, live threat/LAN/active
  counts, current-network card, quick actions and recent activity. First run explains the
  score and why Wireless needs location permission.
- **Safe Mode** — big visible Home button (plus Quick Settings tile and `safemode` CLI): one-tap
  lockdown for a threatening environment. Snapshots the Vault, logs a case note, stops the Bridge,
  closes ADB 5555, stops the sniffer, pauses scanning, Do Not Disturb if allowed, and walks a live
  checklist for airplane mode/Wi-Fi/Bluetooth/NFC/location. Persists across restarts; exit is
  hold-to-confirm with optional restore. Not Android's diagnostic Safe Mode.
- **Radar / Network map** — animated radar of LAN, Wi-Fi and Bluetooth sources; approved
  devices on the inner ring, review/flagged outside. Approvals persist and approved items
  stop costing score, even when they later look risky (the flag stays visible). The network
  map is an abstract GEOINT-style display (position = trust/grouping, never physical
  location) with a persisted layer stack — topology, threat pulse, approval rings, activity
  heat, historical trails, segment clusters, radar sweep — plus a tabular HUD readout and
  relative grid references. No location data is used on that screen; the real street map
  is the Map tab below.
- **Map** — tactical street/building map: hybrid satellite + street labels by default (Esri, no key;
  Google types with your own key), building footprints and road/place names from OpenStreetMap,
  100 ft to 2-block focus (larger ranges available), pinch and button zoom, heading-up or north-up,
  coordinate grid with bearing sectors, MGRS grid reference, and every heard signal positioned —
  Wi-Fi, BLE, cell and LAN devices plus cameras — with bearing/range, uncertainty and
  flagged/approved state. Layer presets (All / Threats / Infrastructure) and a status readout that
  explains tile/OpenStreetMap/GPS health instead of showing a blank grid.
- **Timeline** — every connection by day, approve/end/block, and hash-chained evidence export.
- **Console** — the same command layer Termux uses (`sec integrity check`, `sec lan scan`,
  `sec vault list`, …), with tier gating and an audit log.
- **Sniffer** — local-VPN packet capture with per-app flows, DNS and PCAP export. Traffic is
  inspected on the phone; it is not sent anywhere.
- **Case file** — open a case, collect device/apps/network/self-test (optionally over ADB),
  full-text search, hash-chained chain of custody, signed export bundle (Keystore ECDSA
  P-256, with `verify.sh`) and a printable HTML report.
- **Vault** — everything the app saves in one private folder: catalogued (kind, case, size,
  SHA-256, date), stored once per unique content, gzipped when text-like, encrypted with
  AES-256-GCM under a non-exportable Keystore key. Browse, search, verify, export to
  `Download/SecMon`, import files back (including exports from another phone), prune, and
  daily snapshots. The vault key cannot leave the phone, so exports are how data moves.
- **Self test** — every feature checked (permissions, radios, GPS, bridge, LAN, ADB, patch
  age), each failure with a fix and a deep-dive. An old security patch on an end-of-life
  phone gets mitigations and an accept-the-risk approval instead of a dead end.
- **ADB** — in-app Wireless-debugging pairing and shell, remote targets, locate/track, and
  Termux-side audit/baseline/shield scripts in [`scripts/`](scripts/).
- **Bridge** — a token-protected loopback socket (`127.0.0.1:47821`) so Termux can drive the
  same commands. Treat the token like a password.

Long-press almost any control for built-in help: what it does, how it works, the CLI
equivalent and its history (`sec help <topic>` in Termux).

## Install

Releases are built by GitHub Actions on every push; tags (`v*`) publish a signed APK + AAB
with `SHA256SUMS.txt`. Download the APK from the
[Releases page](https://github.com/crookiepoo-jpg/Secmon/releases), verify the checksum, and
install it. SecMon checks that same feed for updates and tells you in-app; it never updates
itself silently.

Requirements: Android 8.0 (API 26) or newer. Bluetooth LE and NFC hardware are optional.

## Permissions, and why

| Permission | Why |
|---|---|
| Location (fine) | Android hides Wi-Fi names and Bluetooth scan results without it; also GPS for the map/tracker. Not uploaded. |
| Nearby Wi-Fi devices, Bluetooth scan/connect | Wireless listening: access points, BLE devices and trackers. |
| Notifications | Pairing prompts, intruder alert, build/bridge notices. |
| Query all packages | App audit: signer, risky permissions, installer for every installed app. |
| Internet / network state | LAN scan, map tiles, place context and the update check. See PRIVACY.md for every outbound call. |
| NFC, Vibrate | NFC watcher; intruder-screen and tracker feedback. |

## Build and ship (Termux flow)

The repo is developed on the phone and shipped from Termux:

```bash
cp ~/secmon/scripts/ship.sh ~/ship.sh   # once; run the copy so unzipping can't overwrite it
# drop a secmon-vX.Y.zip of changed files into ~/storage/downloads, then:
bash ~/ship.sh
```

`ship.sh` unpacks the zip into `~/secmon`, runs `scripts/repoguard.sh fix` (refuses to
commit tokens, keys, case files or captures), commits as the zip name, pushes, watches the
GitHub Actions build (lint + unit tests + signed release), and tags `v<version.txt>` for the
in-app update channel. With no zip present it rebuilds the current code.

In Android Studio: open the folder and sync Gradle (AGP 8.5.2, Kotlin 2.0.20, compileSdk 35,
JDK 17). Signing is optional locally; CI signs from repository secrets created once by
`scripts/setup-ci.sh`.

## Layout

```
app/src/main/java/com/example/secmon/
  ui/        Compose screens (Home, Radar, Map, Timeline, Console, panels)
  core/      score, self test, help, sessions, device book, update channel
  detect/    LAN scanner, network/app auditors, integrity checks
  net/       local-VPN sniffer, packet parsing, PCAP writer
  forensic/  case store, custody chain, bundler, signer, vault
  geo/       BLE tracker, sightings, tiles, place context
  cli/       command registry, bridge server, commands
scripts/     Termux-side ship/repoguard/ADB audit, baseline, shield and perf tools
```

Unit tests for the pure logic live in `app/src/test/` and run in CI
(`testReleaseUnitTest`) alongside lint on every build.
