#!/data/data/com.termux/files/usr/bin/bash
# Intruder watch. Needs your own adb link to the phone (adbhook.sh first).
# Polls the phone's sockets; any connection to adbd's ports from an address that is not you is logged
# in ~/adb-shield/alerts.log and the skull screen is started on the phone.
#   adbshield.sh start [--lock]   watch (Ctrl+C to stop). --lock also closes port 5555 after an alert.
#   adbshield.sh test             show the skull screen now
#   adbshield.sh allow <ip>       never alert for this address (your laptop, for instance)
#   adbshield.sh log              show the alert log
D="$HOME/adb-shield"; mkdir -p "$D"; ALLOW="$D/allow.txt"; LOG="$D/alerts.log"; touch "$ALLOW"
AL="com.example.secmon/.ui.AlertActivity"
command -v adb >/dev/null || { echo "adb not installed"; exit 1; }

ip_of() { h="$1"  # 8 hex digits, little-endian IPv4
  printf '%d.%d.%d.%d' "0x${h:6:2}" "0x${h:4:2}" "0x${h:2:2}" "0x${h:0:2}"; }
show() { adb shell am start -n "$AL" --es ip "$1" --ei port "$2" --es state "$3" >/dev/null 2>&1; }

case "$1" in
  test) show "203.0.113.9" 5555 "TEST"; echo "Skull screen sent to the phone."; exit 0;;
  allow) [ -n "$2" ] && echo "$2" >> "$ALLOW" && echo "allowed $2"; exit 0;;
  log) cat "$LOG" 2>/dev/null || echo "no alerts yet"; exit 0;;
  start) ;;
  *) echo "Usage: $0 start [--lock] | test | allow <ip> | log"; exit 1;;
esac
LOCK=0; [ "$2" = "--lock" ] && LOCK=1
adb get-state >/dev/null 2>&1 || { echo "No device. Run: bash ~/secmon/scripts/adbhook.sh"; exit 1; }
SELF=$(adb shell ip -4 -o addr show wlan0 2>/dev/null | tr -d '\r' | awk '{print $4}' | cut -d/ -f1 | head -1)
echo "Watching adbd ports. Allowed: 127.0.0.1 ${SELF:-(own IP unknown)} $(tr '\n' ' ' < "$ALLOW")"
echo "Ctrl+C to stop."
declare -A last
while true; do
  T=$(adb shell cat /proc/net/tcp /proc/net/tcp6 2>/dev/null | tr -d '\r') || { echo "adb link lost"; exit 1; }
  # adbd runs as uid 2000 (shell): its listening ports are the ones to protect
  ports=$(echo "$T" | awk '$4=="0A" && $8==2000 {n=split($2,a,":"); print a[n]}' | sort -u)
  ports="$ports 15B3"
  echo "$T" | awk '$4=="01" || $4=="03" {print $2, $3, $4}' | while read -r l r st; do
    lp=${l##*:}
    case " $ports " in *" $lp "*) ;; *) continue;; esac
    rh=${r%%:*}
    case "$rh" in 0000000000000000FFFF0000????????) rh=${rh: -8};; esac
    [ ${#rh} -eq 8 ] || continue
    rip=$(ip_of "$rh")
    [ "$rip" = "127.0.0.1" ] && continue
    [ -n "$SELF" ] && [ "$rip" = "$SELF" ] && continue
    grep -qx "$rip" "$ALLOW" && continue
    echo "$rip $((16#$lp)) $st"
  done | sort -u > "$D/now.txt"
  while read -r rip port st; do
    [ -z "$rip" ] && continue
    n=$(date +%s); p=${last[$rip]:-0}
    if [ $((n - p)) -gt 60 ]; then
      last[$rip]=$n
      state=ESTABLISHED; [ "$st" = "03" ] && state=CONNECTING
      echo "$(date -u +%FT%TZ) ALERT from $rip port $port $state" | tee -a "$LOG"
      show "$rip" "$port" "$state"
      [ "$LOCK" = 1 ] && { echo "locking: closing classic ADB"; adb usb >/dev/null 2>&1; exit 0; }
    fi
  done < "$D/now.txt"
  sleep 2
done
