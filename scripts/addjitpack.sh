#!/usr/bin/env bash
# Adds the JitPack repository to settings.gradle(.kts) once, so libadb-android can be downloaded.
cd "$(dirname "$0")/.." || exit 1
f=settings.gradle.kts; [ -f "$f" ] || f=settings.gradle
[ -f "$f" ] || { echo "no settings.gradle found"; exit 0; }
if grep -q "jitpack.io" "$f"; then echo "jitpack already in $f"; exit 0; fi
if [ "${f##*.}" = kts ]; then line='        maven("https://jitpack.io")'; else line="        maven { url 'https://jitpack.io' }"; fi
if grep -q "dependencyResolutionManagement" "$f"; then
  awk -v L="$line" 'BEGIN{d=0} /dependencyResolutionManagement/{d=1} {print} d==1 && /repositories *\{/ {print L; d=2}' "$f" > "$f.new" && mv "$f.new" "$f"
else
  printf '\ndependencyResolutionManagement {\n    repositories {\n        google()\n        mavenCentral()\n%s\n    }\n}\n' "$line" >> "$f"
fi
grep -q "jitpack.io" "$f" && echo "added jitpack to $f" || echo "could not patch $f: add maven(\"https://jitpack.io\") to its repositories by hand"
