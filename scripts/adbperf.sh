#!/data/data/com.termux/files/usr/bin/bash
# SecMon performance tool over ADB (no root).
#   bash adbperf.sh            measure, tune, measure again, then show before/after   (same as "all")
#   bash adbperf.sh measure    take one measurement   [label optional: adbperf.sh measure before]
#   bash adbperf.sh tune       compile ahead of time, exempt from Doze, allow background, active standby bucket
#   bash adbperf.sh undo       put back what tune changed
#   bash adbperf.sh report     compare the two newest measurements
#   bash adbperf.sh crashes    crash buffer and "skipped frames" lines for the app
#   bash adbperf.sh heavy      the biggest memory users on the phone
# Options: --pkg <package>  --secs <seconds of use during the frame test, default 20>  --mode <speed-profile|speed>
# Needs exactly one adb device (set ANDROID_SERIAL otherwise).
PKG=com.example.secmon; SECS=20; MODE=speed-profile; CMD=""; LABEL=""
while [ $# -gt 0 ]; do
  case "$1" in
    --pkg) PKG="$2"; shift 2;;
    --secs) SECS="$2"; shift 2;;
    --mode) MODE="$2"; shift 2;;
    measure|tune|undo|report|all|crashes|heavy) CMD="$1"; shift;;
    -h|--help) sed -n 2,12p "$0"; exit 0;;
    *) [ -z "$LABEL" ] && LABEL="$1"; shift;;
  esac
done
[ -z "$CMD" ] && CMD=all
case "$SECS" in ''|*[!0-9]*) SECS=20;; esac

command -v adb >/dev/null || { echo "adb not installed (pkg install android-tools)"; exit 1; }
adb get-state >/dev/null 2>&1 || { echo "No device. Run: bash ~/secmon/scripts/adbhook.sh"; exit 1; }
D="$HOME/adb-perf"; mkdir -p "$D"
TS=$(date +%Y%m%d-%H%M%S)
sh() { adb shell "$@" 2>/dev/null | tr -d '\r'; }
say() { printf '%s\n' "$*"; }
adb shell pm path "$PKG" >/dev/null 2>&1 && [ -n "$(sh pm path "$PKG")" ] || { echo "$PKG is not installed on the device"; exit 1; }
SDK=$(sh getprop ro.build.version.sdk)

num() { grep -m1 "$1" | grep -o '[0-9][0-9.]*' | head -1; }

measure() {
  local label="${1:-run}"
  local F="$D/$label-$TS.txt" KV="$D/$label-$TS.kv"
  : > "$F"; : > "$KV"
  say "== measuring ($label) =="
  {
    echo "SecMon performance  $(date -u +%FT%TZ)  label=$label"
    echo "device: $(sh getprop ro.product.manufacturer) $(sh getprop ro.product.model)  android $(sh getprop ro.build.version.release)  abi $(sh getprop ro.product.cpu.abi)"
    echo "app: $PKG  version $(sh dumpsys package "$PKG" | grep -m1 versionName | tr -d ' ')"
  } >> "$F"

  # cold start: stop the app, then launch it and read the system's own timing
  sh am force-stop "$PKG" >/dev/null
  sleep 1
  local act; act=$(sh cmd package resolve-activity --brief "$PKG" | tail -1)
  [ -z "$act" ] && act="$PKG/.ui.MainActivity"
  local st; st=$(adb shell am start -W -n "$act" 2>/dev/null | tr -d '\r')
  local total wait; total=$(echo "$st" | grep -m1 TotalTime | grep -o '[0-9]*'); wait=$(echo "$st" | grep -m1 WaitTime | grep -o '[0-9]*')
  { echo; echo "== cold start =="; echo "$st"; } >> "$F"
  echo "start_ms=${total:-0}" >> "$KV"
  say "cold start: ${total:-?} ms (wait ${wait:-?} ms)"
  sleep 4

  # frames: reset counters, ask the person to use the app, read them back
  sh dumpsys gfxinfo "$PKG" reset >/dev/null
  say "Use the app now for $SECS seconds: scroll the Home tab, open Radar, switch tabs."
  local i; for i in $(seq "$SECS" -1 1); do printf '\r%2ds ' "$i"; sleep 1; done; printf '\r     \r'
  local g; g=$(sh dumpsys gfxinfo "$PKG")
  { echo; echo "== frames =="; echo "$g" | sed -n '/Total frames/,/Number Frame deadline/p'; } >> "$F"
  local frames janky jp p50 p90 p95 p99
  frames=$(echo "$g" | grep -m1 'Total frames rendered' | grep -o '[0-9]*' | head -1)
  janky=$(echo "$g" | grep -m1 'Janky frames:' | grep -o '[0-9]*' | head -1)
  jp=$(echo "$g" | grep -m1 'Janky frames:' | grep -o '([0-9.]*%' | tr -d '(%')
  p50=$(echo "$g" | grep -m1 '50th percentile' | sed 's/.*: *//' | grep -o '^[0-9]*')
  p90=$(echo "$g" | grep -m1 '90th percentile' | sed 's/.*: *//' | grep -o '^[0-9]*')
  p95=$(echo "$g" | grep -m1 '95th percentile' | sed 's/.*: *//' | grep -o '^[0-9]*')
  p99=$(echo "$g" | grep -m1 '99th percentile' | sed 's/.*: *//' | grep -o '^[0-9]*')
  { echo "frames=${frames:-0}"; echo "janky_pct=${jp:-0}"; echo "p50_ms=${p50:-0}"; echo "p90_ms=${p90:-0}"; echo "p95_ms=${p95:-0}"; echo "p99_ms=${p99:-0}"; } >> "$KV"
  say "frames: ${frames:-0}, janky ${jp:-0}%, 90th ${p90:-?} ms, 99th ${p99:-?} ms"
  [ "${frames:-0}" -lt 20 ] 2>/dev/null && say "  (very few frames: the app was idle or not on screen, so frame numbers are weak)"

  # memory
  local m; m=$(sh dumpsys meminfo "$PKG")
  { echo; echo "== memory =="; echo "$m" | sed -n '1,40p'; } >> "$F"
  local pss jheap nheap
  pss=$(echo "$m" | grep -m1 'TOTAL PSS' | grep -o 'TOTAL PSS: *[0-9]*' | grep -o '[0-9]*')
  [ -z "$pss" ] && pss=$(echo "$m" | grep -m1 '^ *TOTAL ' | awk '{print $2}')
  jheap=$(echo "$m" | grep -m1 'Java Heap:' | awk '{print $3}')
  nheap=$(echo "$m" | grep -m1 'Native Heap:' | awk '{print $3}')
  { echo "pss_kb=${pss:-0}"; echo "java_heap_kb=${jheap:-0}"; echo "native_heap_kb=${nheap:-0}"; } >> "$KV"
  say "memory: total ${pss:-?} KB, java heap ${jheap:-?} KB, native ${nheap:-?} KB"

  # cpu: threads using the most time right now
  { echo; echo "== busiest threads =="; sh top -H -b -n 1 -m 12 | grep -i -E "PID|secmon|$PKG" | head -14; } >> "$F"
  local cpu; cpu=$(sh top -b -n 1 | grep -m1 "$PKG" | awk '{for(i=1;i<=NF;i++) if($i ~ /^[0-9.]+$/ && $(i+1)!="") {last=$i}; print $9}')
  echo "cpu_pct=${cpu:-0}" >> "$KV"

  # compile state and restrictions
  local cs; cs=$(sh dumpsys package dexopt | grep -A2 "\[$PKG\]" | grep -m1 -o 'status=[a-z-]*' | cut -d= -f2)
  [ -z "$cs" ] && cs=$(sh dumpsys package "$PKG" | grep -m1 -o 'status=[a-z-]*' | cut -d= -f2)
  echo "compile=${cs:-unknown}" >> "$KV"
  local bucket idle bg
  bucket=$(sh am get-standby-bucket "$PKG")
  idle=$(sh dumpsys deviceidle whitelist | grep -c "$PKG")
  bg=$(sh cmd appops get "$PKG" RUN_ANY_IN_BACKGROUND | head -1)
  { echo; echo "== system limits =="; echo "compile status: ${cs:-unknown}"; echo "standby bucket: $bucket"; echo "doze whitelist entries: $idle"; echo "run in background: $bg"; } >> "$F"
  { echo "bucket=${bucket:-?}"; echo "doze_exempt=$([ "$idle" -gt 0 ] && echo yes || echo no)"; } >> "$KV"
  say "compile: ${cs:-unknown}, standby bucket: ${bucket:-?}, doze exempt: $([ "$idle" -gt 0 ] && echo yes || echo no)"

  # battery since reset
  { echo; echo "== battery use (since last batterystats reset) =="; sh dumpsys batterystats "$PKG" | grep -i -E "Estimated power|wake|Bluetooth|Wifi|Scan|Foreground|Uid " | head -25; } >> "$F"

  # problems in the log
  { echo; echo "== crash buffer =="; sh logcat -d -b crash | grep -i -B1 -A12 "$PKG" | tail -40
    echo; echo "== skipped frames =="; sh logcat -d | grep -i "Choreographer" | tail -10; } >> "$F"
  ( cd "$D" && sha256sum "$(basename "$F")" "$(basename "$KV")" > "$label-$TS.sha256" ) 2>/dev/null
  say "saved $F"
  LASTKV="$KV"
}

tune() {
  say "== tuning $PKG =="
  local U="$D/undo.txt"
  { echo "# undo state saved $TS"; echo "bucket=$(sh am get-standby-bucket "$PKG")"; echo "idle=$(sh dumpsys deviceidle whitelist | grep -c "$PKG")"
    echo "bg=$(sh cmd appops get "$PKG" RUN_IN_BACKGROUND | head -1)"; echo "anybg=$(sh cmd appops get "$PKG" RUN_ANY_IN_BACKGROUND | head -1)"; } > "$U"

  say "1/4 compiling ahead of time ($MODE), this can take a minute..."
  local out ok=0
  out=$(adb shell cmd package compile -m "$MODE" -f "$PKG" 2>&1 | tr -d '\r')
  echo "$out" | grep -qi "success" && ok=1
  if [ $ok = 0 ] && [ "$MODE" != speed ]; then
    say "    $MODE did not apply ($(echo "$out" | head -1)); trying full 'speed'"
    out=$(adb shell cmd package compile -m speed -f "$PKG" 2>&1 | tr -d '\r'); echo "$out" | grep -qi "success" && ok=1
  fi
  [ $ok = 1 ] && say "    compiled" || say "    could not compile: $(echo "$out" | head -1)"

  say "2/4 exempting from Doze"
  if sh dumpsys deviceidle whitelist +"$PKG" | grep -qi "added\|already"; then say "    done"; else
    sh cmd deviceidle whitelist +"$PKG" | grep -qi "added\|already" && say "    done" || say "    not allowed on this build"; fi

  say "3/4 allowing background running"
  sh cmd appops set "$PKG" RUN_IN_BACKGROUND allow >/dev/null
  sh cmd appops set "$PKG" RUN_ANY_IN_BACKGROUND allow >/dev/null
  say "    done"

  say "4/4 standby bucket: active"
  sh am set-standby-bucket "$PKG" active >/dev/null
  say "    now $(sh am get-standby-bucket "$PKG")  (Android may lower it again after days unused)"
  say "Undo any time: bash $0 undo"
}

undo() {
  say "== undoing =="
  local U="$D/undo.txt"
  sh cmd package compile --reset "$PKG" >/dev/null && say "compiled code reset to the system default"
  if [ -f "$U" ] && grep -q '^idle=0' "$U"; then sh cmd deviceidle whitelist -"$PKG" >/dev/null; say "Doze exemption removed"; fi
  if [ -f "$U" ]; then
    grep -q 'RUN_IN_BACKGROUND: *allow' "$U" || sh cmd appops set "$PKG" RUN_IN_BACKGROUND default >/dev/null
    grep -q 'RUN_ANY_IN_BACKGROUND: *allow' "$U" || sh cmd appops set "$PKG" RUN_ANY_IN_BACKGROUND default >/dev/null
    say "background permissions restored"
  else
    sh cmd appops set "$PKG" RUN_IN_BACKGROUND default >/dev/null; sh cmd appops set "$PKG" RUN_ANY_IN_BACKGROUND default >/dev/null
    say "background permissions set to default (no saved state found)"
  fi
  sh am set-standby-bucket "$PKG" rare >/dev/null 2>&1; sh am set-standby-bucket "$PKG" working_set >/dev/null 2>&1
  say "standby bucket now $(sh am get-standby-bucket "$PKG")"
}

val() { grep -m1 "^$2=" "$1" | cut -d= -f2; }
cmpline() { # label key unit lower_is_better
  local a b; a=$(val "$A" "$2"); b=$(val "$B" "$2"); a=${a:-0}; b=${b:-0}
  local arrow="same"
  awk "BEGIN{exit !($b < $a)}" && arrow=$([ "$4" = 1 ] && echo better || echo worse)
  awk "BEGIN{exit !($b > $a)}" && arrow=$([ "$4" = 1 ] && echo worse || echo better)
  printf '%-18s %10s -> %-10s %s  (%s)\n' "$1" "$a$3" "$b$3" "" "$arrow"
}
report() {
  local files; files=$(ls -t "$D"/*.kv 2>/dev/null | head -2)
  [ "$(echo "$files" | wc -l)" -lt 2 ] && { say "Need two measurements. Run: bash $0 measure before   then tune, then   bash $0 measure after"; return 1; }
  B=$(echo "$files" | sed -n 1p); A=$(echo "$files" | sed -n 2p)
  say "== before: $(basename "$A")"; say "== after:  $(basename "$B")"
  cmpline "cold start" start_ms " ms" 1
  cmpline "janky frames" janky_pct " %" 1
  cmpline "90th percentile" p90_ms " ms" 1
  cmpline "99th percentile" p99_ms " ms" 1
  cmpline "memory (PSS)" pss_kb " KB" 1
  cmpline "java heap" java_heap_kb " KB" 1
  say "compile: $(val "$A" compile) -> $(val "$B" compile)    bucket: $(val "$A" bucket) -> $(val "$B" bucket)    doze exempt: $(val "$A" doze_exempt) -> $(val "$B" doze_exempt)"
  say "Frame numbers only compare fairly if you used the app the same way both times."
}

crashes() {
  say "== crash buffer =="; sh logcat -d -b crash | grep -i -B1 -A15 "$PKG" | tail -60
  say; say "== skipped frames =="; sh logcat -d | grep -i "Skipped .* frames" | tail -10
  say; say "== app's own crash log (bridge) =="; say "run:  sec crash"
}

heavy() {
  say "== biggest memory users =="
  sh dumpsys meminfo | sed -n '/Total PSS by process/,/Total PSS by OOM/p' | head -22
  say; say "Force-stop one you do not need:  adb shell am force-stop <package>"
}

case "$CMD" in
  measure) measure "${LABEL:-run}";;
  tune) tune;;
  undo) undo;;
  report) report;;
  crashes) crashes;;
  heavy) heavy;;
  all)
    measure before; tune; say; say "Waiting 5 s for the new code to settle..."; sleep 5
    measure after; say; report
    ;;
esac
