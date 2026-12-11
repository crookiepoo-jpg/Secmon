#!/data/data/com.termux/files/usr/bin/bash
# Security audit over ADB (no root). Saves ~/adb-audit/<time>.txt plus a SHA-256 for evidence.
# Needs: adb devices shows exactly one device (set ANDROID_SERIAL if more).
command -v adb >/dev/null || { echo "adb not installed"; exit 1; }
adb get-state >/dev/null 2>&1 || { echo "No device. Run: bash ~/secmon/scripts/adbhook.sh"; exit 1; }
D="$HOME/adb-audit"; mkdir -p "$D"
OUT="$D/audit-$(date +%Y%m%d-%H%M%S).txt"
sh() { adb shell "$@" 2>/dev/null | tr -d '\r'; }
sec() { printf '\n===== %s =====\n' "$1" | tee -a "$OUT" >/dev/null; }
run() { sec "$1"; shift; "$@" >> "$OUT" 2>&1; }
flag() { printf '[%s] %s\n' "$1" "$2" | tee -a "$SUM" ; }
SUM=$(mktemp)

{
echo "SecMon ADB audit  $(date -u +%FT%TZ)"
echo "device: $(sh getprop ro.product.manufacturer) $(sh getprop ro.product.model)  android $(sh getprop ro.build.version.release)"
echo "serial: $(sh getprop ro.serialno)"
} > "$OUT"

# --- platform integrity ---
patch=$(sh getprop ro.build.version.security_patch)
vb=$(sh getprop ro.boot.verifiedbootstate)
lock=$(sh getprop ro.boot.flash.locked)
se=$(sh getenforce)
enc=$(sh getprop ro.crypto.state)
dbg=$(sh getprop ro.debuggable)
sec "Platform"; printf 'security patch: %s\nverified boot: %s\nbootloader locked: %s\nselinux: %s\nencryption: %s\nro.debuggable: %s\n' "$patch" "$vb" "$lock" "$se" "$enc" "$dbg" >> "$OUT"
[ "$se" != "Enforcing" ] && flag HIGH "SELinux is $se"
[ -n "$vb" ] && [ "$vb" != "green" ] && flag HIGH "Verified boot state is $vb"
[ "$lock" = "0" ] && flag MED "Bootloader unlocked"
[ "$dbg" = "1" ] && flag MED "ro.debuggable=1 (debug build)"
[ "$enc" != "encrypted" ] && [ -n "$enc" ] && flag HIGH "Storage not encrypted ($enc)"
y=$(echo "$patch" | cut -d- -f1); [ -n "$y" ] && [ "$y" -lt "$(( $(date +%Y) - 1 ))" ] && flag MED "Security patch is old: $patch"

# --- settings that widen attack surface ---
sec "Settings"
{
echo "adb enabled: $(sh settings get global adb_enabled)"
echo "adb wifi enabled: $(sh settings get global adb_wifi_enabled)"
echo "dev options: $(sh settings get global development_settings_enabled)"
echo "private dns: $(sh settings get global private_dns_mode) $(sh settings get global private_dns_specifier)"
echo "http proxy: $(sh settings get global http_proxy)"
echo "install non-market: $(sh settings get secure install_non_market_apps)"
echo "accessibility enabled: $(sh settings get secure accessibility_enabled)"
echo "accessibility services: $(sh settings get secure enabled_accessibility_services)"
echo "notification listeners: $(sh settings get secure enabled_notification_listeners)"
echo "default input method: $(sh settings get secure default_input_method)"
echo "always-on vpn: $(sh settings get secure always_on_vpn_app)"
} >> "$OUT"
p=$(sh settings get global http_proxy); [ -n "$p" ] && [ "$p" != "null" ] && [ "$p" != ":0" ] && flag HIGH "Global HTTP proxy set: $p"
a=$(sh settings get secure enabled_accessibility_services); [ -n "$a" ] && [ "$a" != "null" ] && flag MED "Accessibility services enabled: $a"
n=$(sh settings get secure enabled_notification_listeners); [ -n "$n" ] && [ "$n" != "null" ] && flag LOW "Notification listeners: $n"

# --- admin and overlay power ---
run "Device admin apps" adb shell dumpsys device_policy
sec "Draw-over-other-apps (allowed)"; adb shell cmd appops query-op SYSTEM_ALERT_WINDOW allow >> "$OUT" 2>&1
sec "Install-unknown-apps (allowed)"; adb shell cmd appops query-op REQUEST_INSTALL_PACKAGES allow >> "$OUT" 2>&1
sec "Usage-access (allowed)"; adb shell cmd appops query-op GET_USAGE_STATS allow >> "$OUT" 2>&1

# --- apps ---
sec "Third-party apps with installer"; adb shell pm list packages -3 -i >> "$OUT" 2>&1
side=$(sh pm list packages -3 -i | grep -v "installer=com.android.vending" | grep -v "installer=com.android.shell" | sed 's/package://' )
[ -n "$side" ] && flag LOW "$(echo "$side" | wc -l) third-party apps not from Play Store (see report)"
sec "Disabled apps"; adb shell pm list packages -d >> "$OUT" 2>&1

# --- network exposure ---
sec "Listening TCP sockets (state 0A)"
{ sh cat /proc/net/tcp /proc/net/tcp6 | awk '$4=="0A"{print $2, "uid="$8}'; } >> "$OUT"
lp=$(sh cat /proc/net/tcp /proc/net/tcp6 | awk '$4=="0A"{print $2}' | grep -v "^0*100007F:\|^0*0100007F\|^00000000000000000000000001000000" | head -20)
[ -n "$lp" ] && flag LOW "Sockets listening on non-loopback addresses (see report)"
run "Connectivity (VPN, networks)" adb shell dumpsys connectivity
run "Wi-Fi state" adb shell dumpsys wifi

# --- logs and snapshot ---
sec "Recent security-relevant log lines"
adb logcat -d -b main,system 2>/dev/null | grep -iE "avc: denied|SecurityException|permission denied|su:|magisk|frida" | tail -80 >> "$OUT"

sec "Summary"; cat "$SUM" >> "$OUT"; rm -f "$SUM"
echo
echo "Report: $OUT"
sha256sum "$OUT" | tee "$OUT.sha256"
echo; echo "== Flags =="; sed -n '/===== Summary/,$p' "$OUT" | tail -n +2
