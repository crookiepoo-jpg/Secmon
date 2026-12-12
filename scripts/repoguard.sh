#!/data/data/com.termux/files/usr/bin/bash
# Keeps secrets and phone data out of the GitHub repository.
#   repoguard.sh fix        make .gitignore safe, untrack anything sensitive, stage, and refuse to continue if a secret is found (ship.sh runs this)
#   repoguard.sh scan       scan every tracked file for secrets
#   repoguard.sh history    scan all past commits for secrets and sensitive files
#   repoguard.sh hook       install a pre-commit and pre-push hook that run the check
#   repoguard.sh status     show repo visibility, secret scanning, push protection and branch protection (needs gh)
#   repoguard.sh lock       turn on private, secret scanning and push protection (needs gh and admin rights)
#   repoguard.sh purge <path>   erase a file from ALL history (rewrites history; asks you to type PURGE)
cd "${REPO:-$HOME/secmon}" 2>/dev/null || { echo "no repo at ~/secmon"; exit 1; }
git rev-parse --git-dir >/dev/null 2>&1 || { echo "not a git repo"; exit 1; }
MODE=${1:-fix}

# Files and folders that must never be committed
IGNORE='# --- SecMon repoguard: never commit secrets or phone data ---
secmon_token
.secmon_token
*.token
*token.txt
*.pk8
*.p12
*.pfx
*.jks
*.keystore
*.pem
id_rsa*
id_ed25519*
adbkey*
local.properties
.env
.env.*
*.pcap
*.pcapng
*.db
*.db-journal
*.sqlite
crash.log
devicebook*
secmon-errors.txt
.secmon-fail.log
cases/
evidence/
bundle-*/
adb-audit/
adb-baseline/
adb-shield/
adb-perf/
secmon-*.zip
*.zip.sha256
# --- end repoguard ---'

# Path patterns (egrep) that are sensitive when tracked or staged
PATHRE='(^|/)(secmon_token|\.secmon_token|adbkey[^/]*|local\.properties|\.env(\..*)?|crash\.log|devicebook[^/]*|id_rsa[^/]*|id_ed25519[^/]*)$|\.(pk8|p12|pfx|jks|keystore|pcap|pcapng|db|sqlite)$|(^|/)(cases|evidence|adb-audit|adb-baseline|adb-shield|adb-perf)/'
# Content patterns (egrep) that look like real secrets
SECRE='-----BEGIN ([A-Z]+ )?PRIVATE KEY-----|ghp_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{30,}|gho_[A-Za-z0-9]{30,}|ghs_[A-Za-z0-9]{30,}|AKIA[0-9A-Z]{16}|AIza[0-9A-Za-z_-]{35}|xox[baprs]-[A-Za-z0-9-]{10,}|(token|secret|password|passwd|apikey|api_key)[ "'"'"']*[:=][ "'"'"']*[A-Fa-f0-9]{32,}'

red() { printf '\033[1;31m%s\033[0m\n' "$*"; }
grn() { printf '\033[1;32m%s\033[0m\n' "$*"; }

ensure_ignore() {
  touch .gitignore
  if ! grep -q 'SecMon repoguard' .gitignore; then
    printf '\n%s\n' "$IGNORE" >> .gitignore
    echo "  .gitignore: added protection rules"
  fi
}

untrack_sensitive() {
  local n=0 f
  while IFS= read -r f; do
    [ -z "$f" ] && continue
    git rm -q --cached -- "$f" 2>/dev/null && { echo "  untracked (kept on disk): $f"; n=$((n+1)); }
  done < <(git ls-files | grep -E "$PATHRE")
  return 0
}

scan_staged() {
  local bad=0 f hits
  while IFS= read -r f; do
    [ -z "$f" ] && continue
    red "  BLOCKED sensitive file staged: $f"; git reset -q HEAD -- "$f"; bad=1
  done < <(git diff --cached --name-only --diff-filter=ACMR | grep -E "$PATHRE")
  hits=$(git diff --cached -U0 --no-color | grep -E '^\+' | grep -vE '^\+\+\+' | grep -E -e "$SECRE" | cut -c1-110)
  if [ -n "$hits" ]; then
    red "  BLOCKED: staged lines look like secrets:"; echo "$hits" | sed 's/^/    /'
    git reset -q; bad=1
  fi
  return $bad
}

case "$MODE" in
  fix)
    echo "repoguard: checking"
    ensure_ignore
    untrack_sensitive
    git add -A
    if scan_staged; then grn "repoguard: clean"; exit 0; fi
    red "repoguard: stopped. Remove the secret, or move it out of the repo, then run again."
    exit 1;;
  staged)
    scan_staged && exit 0 || exit 1;;
  scan)
    bad=0
    while IFS= read -r f; do red "sensitive file tracked: $f"; bad=1; done < <(git ls-files | grep -E "$PATHRE")
    h=$(git grep -nIE -e "$SECRE" -- . ':!scripts/repoguard.sh' 2>/dev/null | cut -c1-120)
    [ -n "$h" ] && { red "possible secrets in files:"; echo "$h"; bad=1; }
    [ $bad = 0 ] && grn "no sensitive files or secrets are tracked"
    exit $bad;;
  history)
    echo "checking every commit..."
    bad=0
    p=$(git log --all --name-only --pretty=format: | sort -u | grep -E "$PATHRE")
    [ -n "$p" ] && { red "sensitive files that existed in history:"; echo "$p" | sed 's/^/  /'; bad=1; }
    h=$(git log --all -p --no-color 2>/dev/null | grep -E '^\+' | grep -E -e "$SECRE" | cut -c1-110 | head -20)
    [ -n "$h" ] && { red "possible secrets in history:"; echo "$h" | sed 's/^/  /'; bad=1; }
    if [ $bad = 1 ]; then echo; echo "Anything real that was ever pushed must be treated as leaked: change it. To erase a file from history: bash $0 purge <path>"; else grn "history is clean"; fi
    exit $bad;;
  hook)
    for h in pre-commit pre-push; do
      printf '#!/bin/sh\nbash "%s" staged || { echo "repoguard blocked this. Fix it or run: git commit --no-verify"; exit 1; }\n' "$HOME/secmon/scripts/repoguard.sh" > ".git/hooks/$h"
      chmod +x ".git/hooks/$h"
    done
    grn "hooks installed (pre-commit, pre-push)"; exit 0;;
  status)
    command -v gh >/dev/null || { echo "gh not installed"; exit 1; }
    R=$(gh repo view --json nameWithOwner,visibility,defaultBranchRef -q '.nameWithOwner + " " + .visibility + " " + .defaultBranchRef.name' 2>/dev/null)
    [ -z "$R" ] && { echo "gh cannot see the repo. Run: gh auth status"; exit 1; }
    set -- $R; NAME=$1; VIS=$2; BR=$3
    echo "repo: $NAME"
    [ "$VIS" = "PUBLIC" ] && red "visibility: PUBLIC (anyone can read it, including old commits)" || grn "visibility: $VIS"
    gh api "repos/$NAME" -q '.security_and_analysis | "secret scanning: \(.secret_scanning.status // "n/a")\npush protection: \(.secret_scanning_push_protection.status // "n/a")"' 2>/dev/null || echo "secret scanning: could not read (needs admin)"
    if gh api "repos/$NAME/branches/$BR/protection" >/dev/null 2>&1; then grn "branch protection on $BR: on"; else echo "branch protection on $BR: off or not available on this plan"; fi
    echo; echo "Fix with: bash $0 lock"
    exit 0;;
  lock)
    command -v gh >/dev/null || { echo "gh not installed"; exit 1; }
    NAME=$(gh repo view --json nameWithOwner -q .nameWithOwner 2>/dev/null) || { echo "gh cannot see the repo"; exit 1; }
    echo "Applying to $NAME: private, secret scanning, push protection, no force-push or deletion of $(git rev-parse --abbrev-ref HEAD)"
    gh repo edit "$NAME" --visibility private --accept-visibility-change-consequences 2>&1 | tail -2
    gh api -X PATCH "repos/$NAME" -F 'security_and_analysis[secret_scanning][status]=enabled' -F 'security_and_analysis[secret_scanning_push_protection][status]=enabled' >/dev/null 2>&1 && grn "secret scanning and push protection: on" || echo "could not set secret scanning (needs admin, and a plan that has it)"
    BR=$(git rev-parse --abbrev-ref HEAD)
    gh api -X PUT "repos/$NAME/branches/$BR/protection" --input - >/dev/null 2>&1 <<JSON && grn "branch protection on $BR: no force-push, no deletion" || echo "branch protection not available on this plan"
{"required_status_checks":null,"enforce_admins":false,"required_pull_request_reviews":null,"restrictions":null,"allow_force_pushes":false,"allow_deletions":false}
JSON
    exit 0;;
  purge)
    P=$2; [ -z "$P" ] && { echo "usage: repoguard.sh purge <path>"; exit 1; }
    red "This rewrites history for ALL branches and force-pushes. Anyone else's clone will need re-cloning."
    printf 'Type PURGE to continue: '; read -r a; [ "$a" = PURGE ] || { echo cancelled; exit 1; }
    git filter-branch -f --index-filter "git rm -rf --cached --ignore-unmatch -- '$P'" --prune-empty -- --all >/dev/null 2>&1 || { echo "filter-branch failed"; exit 1; }
    rm -rf .git/refs/original; git reflog expire --expire=now --all; git gc -q --prune=now --aggressive
    git push --force --all && git push --force --tags
    grn "purged $P. If it was a real secret, still change it: it may have been copied already."
    exit 0;;
  *) sed -n 2,11p "$0";;
esac
