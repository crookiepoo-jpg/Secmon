# Data handling

SecMon keeps everything on the phone. Nothing is uploaded and nothing is backed up to the cloud (`allowBackup=false` and
extraction rules exclude every domain).

Never committed to this repository (enforced by `scripts/repoguard.sh`, which `ship.sh` runs before every commit):
- the bridge token (`~/.secmon_token`, `secmon_token`) and any `*.token`
- private keys and keystores (`*.pk8`, `*.pem`, `*.jks`, `*.keystore`, `adbkey*`)
- case files, evidence bundles, packet captures, audits, baselines and shield logs
- local databases, crash logs, `local.properties`, `.env` files, built zips

Evidence signing keys live in the Android Keystore and cannot be exported.

Check the repo: `bash ~/secmon/scripts/repoguard.sh scan` (files) and `... history` (all commits).
Lock the GitHub side: `bash ~/secmon/scripts/repoguard.sh status` then `... lock`.
