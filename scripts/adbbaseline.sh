#!/data/data/com.termux/files/usr/bin/bash
# Approved-and-normal baseline over ADB (no root).
#   adbbaseline.sh create [--force]  record the current state as approved/normal
#   adbbaseline.sh check             compare now against the baseline, rank what changed
#   adbbaseline.sh approve           accept the current state as the new baseline (old one is archived)
#   adbbaseline.sh status            show what the baseline holds
# Needs one adb device (set ANDROID_SERIAL if more). Files live in ~/adb-baseline/.
B="$HOME/adb-baseline"; CUR="$B/current"; ARC="$B/archive"; REP="$B/reports"
mode="${1:-status}"
command -v adb >/dev/null || { echo "adb not installed"; exit 1; }
adb get-state >/dev/null 2>&1 || { echo "No device. Run: bash ~/secmon/scripts/adbhook.sh"; exit 1; }
mkdir -p "$B" "$ARC" "$REP"
sh() { adb shell "$@" 2>/dev/null | tr -d '\r'; }

# collect <dir>: one sorted file per category, no timestamps, so identical states give identical files
collect() {
  d="$1"; mkdir -p "$d"
  sh pm list packages -3 -i | sed 's/^package://' | sed 's/ *installer=/ /' | sort -u > "$d/apps.txt"
  sh cmd package list packages -3 --show-versioncode | sed 's/^package://' | sed 's/ versionCode:/ /' | sort -u > "$d/versions.txt"
  adb shell 'for p in $(pm list packages -3 | cut -d: -f2); do dumpsys package $p | grep "granted=true" | sed "s/^ *//;s/:.*//;s/^/$p /"; done' 2>/dev/null | tr -d '\r' | sort -u > "$d/permissions.txt"
  { for op in SYSTEM_ALERT_WINDOW REQUEST_INSTALL_PACKAGES GET_USAGE_STATS; do sh cmd appops query-op $op allow | sed "s/^/$op /"; done; } | sort -u > "$d/powers.txt"
  { sh settings get secure enabled_accessibility_services | tr ':' '\n' | sed 's/^/accessibility /'
    sh settings get secure enabled_notification_listeners | tr ':' '\n' | sed 's/^/listener /'
    sh dumpsys device_policy | grep -E "ComponentInfo|admin=" | sed 's/^ *//;s/^/admin /'; } | grep -v ' null$' | sort -u > "$d/access.txt"
  { for k in "global http_proxy" "global private_dns_mode" "global private_dns_specifier" "global adb_enabled" "global adb_wifi_enabled" "global development_settings_enabled" "secure install_non_market_apps" "secure always_on_vpn_app" "secure default_input_method"; do
      echo "$k = $(sh settings get $k)"; done; } | sort > "$d/settings.txt"
  sh cat /proc/net/tcp /proc/net/tcp6 | awk '$4=="0A"{print $2, "uid="$8}' | sort -u > "$d/sockets.txt"
  { echo "patch $(sh getprop ro.build.version.security_patch)"; echo "verifiedboot $(sh getprop ro.boot.verifiedbootstate)"
    echo "bootloader_locked $(sh getprop ro.boot.flash.locked)"; echo "selinux $(sh getenforce)"; echo "crypto $(sh getprop ro.crypto.state)"
    echo "build $(sh getprop ro.build.fingerprint)"; } > "$d/platform.txt"
  ( cd "$d" && sha256sum *.txt > SHA256SUMS )
}

sev() { # category -> severity of a NEW line
  case "$1" in access|settings|platform) echo HIGH;; apps|powers|permissions|sockets) echo MED;; *) echo INFO;; esac; }

case "$mode" in
  create)
    if [ -d "$CUR" ] && [ "$2" != "--force" ]; then echo "A baseline exists. Use: check, approve, or create --force"; exit 1; fi
    [ -d "$CUR" ] && mv "$CUR" "$ARC/baseline-$(date +%Y%m%d-%H%M%S)"
    echo "Collecting (about a minute)..."; collect "$CUR"
    echo "$(date -u +%FT%TZ) $(sh getprop ro.product.model)" > "$CUR/created.txt"
    echo "Baseline saved in $CUR"; wc -l "$CUR"/*.txt | sed 's/^/  /'
    sha256sum "$CUR/SHA256SUMS" | tee "$B/baseline.sha256";;
  approve)
    [ -d "$CUR" ] && mv "$CUR" "$ARC/baseline-$(date +%Y%m%d-%H%M%S)"
    echo "Collecting..."; collect "$CUR"; echo "$(date -u +%FT%TZ) approved" > "$CUR/created.txt"
    sha256sum "$CUR/SHA256SUMS" | tee "$B/baseline.sha256"; echo "Current state is now the approved baseline.";;
  check)
    [ -d "$CUR" ] || { echo "No baseline. Run: bash $0 create"; exit 1; }
    OUT="$REP/check-$(date +%Y%m%d-%H%M%S).txt"; NOW=$(mktemp -d)
    echo "Collecting..."; collect "$NOW"
    {
      echo "SecMon baseline check $(date -u +%FT%TZ)"; echo "baseline: $(cat "$CUR/created.txt")"
      ( cd "$CUR" && sha256sum -c SHA256SUMS >/dev/null 2>&1 ) || echo "[HIGH] Baseline files changed since they were saved. They may have been edited."
      if [ -f "$B/baseline.sha256" ]; then
        want=$(cut -d' ' -f1 "$B/baseline.sha256"); have=$(sha256sum "$CUR/SHA256SUMS" | cut -d' ' -f1)
        [ "$want" = "$have" ] || echo "[HIGH] Baseline checksum list does not match the hash recorded at creation."
      fi
      for f in apps permissions powers access settings sockets platform; do
        s=$(sev $f)
        comm -13 "$CUR/$f.txt" "$NOW/$f.txt" | while IFS= read -r l; do echo "[$s] NEW $f: $l"; done
        comm -23 "$CUR/$f.txt" "$NOW/$f.txt" | while IFS= read -r l; do echo "[INFO] GONE $f: $l"; done
      done
      ver=$(comm -13 "$CUR/versions.txt" "$NOW/versions.txt" | wc -l)
      [ "$ver" -gt 0 ] && echo "[INFO] $ver app version(s) changed (updates are normal)"
    } > "$OUT"
    rm -f "$NOW"/*.txt "$NOW"/SHA256SUMS; rmdir "$NOW" 2>/dev/null
    cat "$OUT"
    [ "$(grep -c '^\[' "$OUT")" = 0 ] && echo "No changes from the approved baseline."
    echo; sha256sum "$OUT" | tee "$OUT.sha256"
    echo "If the changes are fine, accept them with: bash $0 approve";;
  status)
    if [ -d "$CUR" ]; then echo "Baseline: $(cat "$CUR/created.txt")"; wc -l "$CUR"/*.txt | sed 's/^/  /'; else echo "No baseline yet. Run: bash $0 create"; fi;;
  *) echo "Usage: $0 create [--force] | check | approve | status";;
esac
