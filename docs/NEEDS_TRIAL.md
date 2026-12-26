# Isolated survival needs comparison

This branch is a test fixture. Keep its extra Gradle dependencies and GameTest classes out of normal builds. Do not merge it as a pack change.

Run `./gradlew runGameTestServer -PthirstProfile=taken --no-daemon` or `./gradlew runGameTestServer -PthirstProfile=reclaimed --no-daemon` on Java 21. Use separate profiles because both candidates are expected to own the thirst data. Each test directory lives under build/needsTrial. No mod files are checked in.

The fixture records the mod id, version and SHA-256. It sets an isolated mock player's hydration to 8, finishes a normal water bottle, checks the empty bottle, saves the player and loads it into a fresh player. Compare AF_THIRST log lines with the original values. This does not establish HUD, real world rejoin or Create compatibility.

The Reclaimed trial disables remote item settings so updates to external defaults cannot change the comparison. Keep the profile isolated from real saves. For client validation, check the same seed and mod versions with clean and untreated water, sprinting, death, dimension changes and a full rejoin.

- [Thirst Was Taken 2.1.5](https://www.curseforge.com/minecraft/mc-mods/thirst-was-taken/files/7017923)
- [Thirst Was Reclaimed 3.1.0](https://www.curseforge.com/minecraft/mc-mods/thirst-was-reclaimed/files/10273214)

The first two profiles at 9fa7289 and b881f71 logged successful drinking and NBT checks, then stalled while switching batches. See docs/REUSE_AUDIT.md. The follow-up incorporates PR #6 at d57794c, uses the one-batch harness and checks Afterfall's read-only hydration integration before drinking, after drinking and after loading into another player. Require all 16 tests to finish. Read the final AF_THIRST line to distinguish this check from the earlier provider-only runs.

Reclaimed at 3aefd25b reported 8 → 14 → 14, but the separate fatigue test failed during mock login. The provider sent a client payload to the vanilla GameTest connection before the first fatigue assertion. Use a fresh NeoForge FakePlayer only in the trial's sprint test. This keeps the server-side stats and exhaustion assertions and does not exercise network negotiation. Keep the original connection test in #6 and require an actual modded client login before selecting a provider.
