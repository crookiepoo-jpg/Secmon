#!/data/data/com.termux/files/usr/bin/bash
# Talks to the SecMon bridge. Turn [bridge] ON in the app, run `cli token` in its console,
# then save the token:  echo THE_TOKEN > ~/.secmon_token
# Usage: bash ~/secmon/scripts/sec.sh conn list
TOKEN="${SECMON_TOKEN:-$(cat ~/.secmon_token 2>/dev/null)}"
if [ -z "$TOKEN" ]; then
  echo "No token. Put it in ~/.secmon_token or set SECMON_TOKEN."
  exit 1
fi
exec 3<>/dev/tcp/127.0.0.1/47821 || { echo "Bridge is off. Turn [bridge] ON in the app."; exit 1; }
printf '%s %s\n' "$TOKEN" "$*" >&3
cat <&3
