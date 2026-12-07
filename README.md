# SecMon (v0.1 scaffold)
Open the folder in Android Studio and sync Gradle.

Built so far: Connection model + state colors, SessionManager, CommandRegistry (tier gating, audit log, --json),
commands (integrity check, net status, conn list, conn approve), IntegrityChecker, Compose home screen + console.

Next: Room store, VpnService flows, BLE scanner, Termux socket (SO_PEERCRED), Shizuku tier detection,
signed-bundle verifier for pushed defenses.

## Release (free, automatic)
1. Push this folder to a GitHub repo.
2. Run `./scripts/setup-ci.sh` once (creates the signing key and saves GitHub secrets).
3. Every push builds and uploads signed APK + AAB. Tag `v0.1.0` to publish a GitHub Release.
