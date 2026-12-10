# SecMon changelog

## 0.26
- Sources heard strongly are kept close to where they were heard (fixes a strong network drifting across the street).

## 0.25
- Map underlays: Satellite (Esri), USGS imagery, Dark streets (CARTO) with no key; Google hybrid/roads with your own Map Tiles API key.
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
