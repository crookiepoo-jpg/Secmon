# SecMon privacy and data safety

SecMon is offline-first. There is no account, no analytics, no advertising and no cloud
backup. This page lists what the app can see, where it is stored, and every case where
anything leaves the phone, in the same spirit as a Play Store data-safety section.

## What SecMon can see on the phone

- Wi-Fi networks and the current connection (name, BSSID, signal, gateway, DNS)
- Bluetooth LE devices and NFC tags nearby
- Devices on the local network (LAN scan replies, open services, names)
- Installed apps: package, signer, installer, granted permissions
- Per-app network flows and DNS lookups, while the sniffer's local VPN is on
- GPS position, while the map or tracker is in use
- Device facts used by audits: model, Android version, security-patch date, settings such
  as debugging switches, accessibility and device-admin apps

## Where it is stored

Everything stays in the app's private storage:

- The **vault**: case artifacts, bundles, reports, evidence exports, snapshots and crash
  logs, encrypted with AES-256-GCM under a key in the Android Keystore that cannot be
  exported. Copying the raw vault files to another phone does not make them readable there;
  use Export/Import to move data.
- Small local databases/preferences: case files with their chain of custody, the approved
  device book, network baselines, tile and packet caches.
- Android auto-backup is disabled (`allowBackup=false`) and data-extraction rules exclude
  every domain, so none of this is copied to Google backup or a new phone automatically.

Exports you trigger (vault export, case bundle, evidence, PCAP, reports) are written
**unencrypted** to `Download/SecMon` so Termux and file managers can reach them. Treat that
folder like the evidence it contains, and delete exports you no longer need.

## What leaves the phone, and when

Only these, and only for the feature named:

| Destination | When | What is sent |
|---|---|---|
| `api.github.com` (this repo's releases) | App start / manual refresh | A plain "latest release" request. No identifiers beyond the network request itself. |
| Map tile servers (ArcGIS, USGS; Google only if you add your own key) | Map screen open | Tile coordinates for the area on screen, which reveals roughly where you are looking. Hybrid also fetches Esri reference label tiles (street/place names) for the same area. Tiles are cached on the phone; Google tiles are memory-only. |
| OpenStreetMap Overpass mirrors | Place context on the map | A query for features near the current position. |
| GitHub issue page | Only when you tap "send report" after a crash | Opens a prefilled issue in your browser; nothing is sent until you submit it. Review the log text first. |
| Your LAN | LAN scan, ADB tools | Probes to devices on your own network, and ADB sessions you pair yourself. |
| Termux on the same phone | Bridge on | Commands over loopback (`127.0.0.1:47821`), authenticated with a token you copy. Treat the token like a password. |

The sniffer's VPN is local: packets are inspected and re-injected on the phone. SecMon does
not route your traffic through any server.

## Permissions

Location is required by Android before Wi-Fi names and Bluetooth results are revealed; it
is also used for the map and tracker. It is never uploaded by SecMon itself (map tiles and
place context are the exceptions above, and only while those screens are used). The full
permission list with reasons is in the README.

## Deleting your data

- Vault items: delete or prune them in Home > Vault (cases, bundles, reports and evidence
  are never auto-pruned).
- Exports: delete the files in `Download/SecMon`.
- Everything: uninstalling SecMon removes its private storage, including the vault and its
  Keystore key. Exports in Downloads survive uninstall, by design, until you delete them.

## Repository hygiene

Secrets and phone data are never committed: `scripts/repoguard.sh` blocks tokens, keys,
keystores, case files, captures and databases, and `ship.sh` runs it before every commit.
See `SECURITY.md`.
