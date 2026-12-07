#!/usr/bin/env bash
# One-time setup: creates a signing key and stores it as GitHub secrets.
# Needs: keytool (comes with the JDK), openssl, and the GitHub CLI (gh) logged in.
set -euo pipefail
ALIAS=secmon
PASS=$(openssl rand -base64 24 | tr -d '/+=')
OUT="$HOME/secmon-release.jks"
[ -e "$OUT" ] && { echo "$OUT already exists. Move it first."; exit 1; }

keytool -genkeypair -v -keystore "$OUT" -alias "$ALIAS" -keyalg RSA -keysize 4096 \
  -validity 10000 -storepass "$PASS" -keypass "$PASS" -dname "CN=SecMon"

B64=$(base64 < "$OUT" | tr -d '\n')
if command -v gh >/dev/null; then
  gh secret set KEYSTORE_BASE64 --body "$B64"
  gh secret set KEYSTORE_PASSWORD --body "$PASS"
  gh secret set KEY_ALIAS --body "$ALIAS"
  gh secret set KEY_PASSWORD --body "$PASS"
  echo "Secrets saved to GitHub."
else
  echo "gh not found. Add these as repo secrets manually:"
  echo "KEYSTORE_PASSWORD=$PASS  KEY_PASSWORD=$PASS  KEY_ALIAS=$ALIAS"
  echo "KEYSTORE_BASE64 is the contents of: base64 -w0 $OUT"
fi
echo
echo "BACK UP $OUT and this password offline now. Losing them means you can't update the app."
