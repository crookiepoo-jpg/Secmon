#!/data/data/com.termux/files/usr/bin/bash
# Hooks Termux adb to this phone. Reads the live addresses from the SecMon app (open [adb] in the app first).
S="$HOME/secmon/scripts/sec.sh"
[ -x "$S" ] || S="bash $S"
info=$($S adb info 2>&1) || { echo "bridge not reachable: turn [bridge:ON] in SecMon and save the token"; exit 1; }
echo "$info" | sed 's/^/  /'
pair=$(echo "$info" | sed -n 's/^pair=//p' | head -1)
conn=$(echo "$info" | sed -n 's/^connect=//p' | head -1)
pkill adb 2>/dev/null; sleep 1; adb start-server >/dev/null 2>&1
if [ -n "$pair" ]; then
  echo "Pairing with $pair (type the 6-digit code shown on the phone)"
  adb pair "$pair" || echo "pair failed: keep the pairing dialog open (use split screen) and retry"
else
  echo "No pairing dialog showing, skipping pair (fine if already paired)"
fi
if [ -n "$conn" ]; then
  adb connect "$conn"
else
  echo "Wireless debugging not found: turn it on in Developer options"
fi
adb devices
echo "Then approve in SecMon: [adb] > [approve ADB]"
