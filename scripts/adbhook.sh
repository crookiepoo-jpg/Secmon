#!/data/data/com.termux/files/usr/bin/bash
# Hooks Termux adb to this phone. Reads the live addresses from the SecMon app (open [adb] in the app first).
S="$HOME/secmon/scripts/sec.sh"
[ -x "$S" ] || S="bash $S"
info=$($S adb info 2>&1) || { echo "bridge not reachable: turn [bridge:ON] in SecMon and save the token"; exit 1; }
echo "$info" | sed 's/^/  /'
pair=$(echo "$info" | sed -n 's/^pair=//p' | head -1)
conn=$(echo "$info" | sed -n 's/^connect=//p' | head -1)
pkill adb 2>/dev/null; sleep 1; adb start-server >/dev/null 2>&1
# Fast path: if SecMon already opened classic ADB (after [pair now]), no pairing is needed here.
H="${conn%%:*}"; [ -n "$H" ] || H=127.0.0.1
if adb connect "$H:5555" 2>&1 | grep -q "connected to"; then
  echo "Connected through $H:5555"
  adb devices
  if adb devices | grep -q unauthorized; then
    echo "Approve the dialog on the phone (tick Always allow); waiting up to 60 s..."
    for i in $(seq 1 30); do sleep 2; adb devices | grep -q unauthorized || break; done
    adb devices
  fi
  exit 0
fi
if [ -n "$pair" ]; then
  echo "Pairing with $pair (type the 6-digit code shown on the phone)"
  adb pair "$pair" || echo "pair failed: keep the pairing dialog open (use split screen) and retry"
else
  echo "No pairing dialog showing, skipping pair (fine if already paired)"
fi
$S adb prompt >/dev/null 2>&1   # phone shows the app's approve dialog if classic ADB is on
if [ -n "$conn" ]; then
  adb connect "$conn"
else
  echo "Wireless debugging not found: turn it on in Developer options"
fi
adb devices
if adb devices | grep -q unauthorized; then
  echo "Approve the dialog on the phone (tick Always allow); waiting up to 60 s..."
  for i in $(seq 1 30); do
    sleep 2
    adb devices | grep -q unauthorized || break
  done
  adb devices
fi
echo "Then approve in SecMon: [adb] > [approve ADB]"
