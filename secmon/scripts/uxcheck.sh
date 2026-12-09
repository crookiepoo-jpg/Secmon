#!/data/data/com.termux/files/usr/bin/bash
# Static UX checks on the source: tiny text, small touch targets, unlabeled controls.
cd "$(dirname "$0")/.." || exit 1
U=app/src/main/java/com/example/secmon/ui
bad=0
echo "== text under 11sp =="
grep -rnE 'fontSize = ([0-9]|10)(\.[0-9]+)?\.sp' $U && bad=1 || echo "none"
echo; echo "== clickable without a 40dp+ target (review) =="
grep -rn 'clickable' $U | grep -vE 'heightIn|height\(4[0-9]|height\([5-9][0-9]|minimumInteractiveComponentSize' | head -25
echo; echo "== Icon/Image with null contentDescription =="
grep -rnE 'contentDescription = null' $U && bad=1 || echo "none"
echo; echo "== infinite animations (check each is conditional) =="
grep -rn 'rememberInfiniteTransition' $U
echo; [ $bad = 0 ] && echo "UX static check: clean" || echo "UX static check: fix the items above"
echo "Runtime audit: bash ~/secmon/scripts/sec.sh perf"
