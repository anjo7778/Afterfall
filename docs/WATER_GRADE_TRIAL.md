# Thirst Was Taken 2 trial

Disposable branch only. Do not merge the build files, the required API link or the tests as a pack change. PR #8 used different mods.

- [Upstream 1.13.0](https://github.com/whoisnighter/ThirstWasTaken2/tree/e9b710c11f59a43496e296cf4ac618eaf19b94ea) lists Java 21 and NeoForge 21.1.262 for Minecraft 1.21.1. The normal preview remains on 21.1.235. No Create or alternate hydration provider is included. The mod is GPL-3.0. No provider source or JAR is bundled.
- Run `./gradlew build --no-daemon`, then `./gradlew runGameTestServer --no-daemon`. Check AF_WATER for version, SHA-256, API, hydration and buffer per grade. The test sets initial state through the provider, finishes a bottle and reloads player NBT. The report only reads the public API. The legacy parser remains for its regression tests.
- Before selecting a pack version, verify a clean and existing world with the loader alone, then with this exact mod on client and dedicated server. Compare the report with one live thirst HUD, grade tooltips, depletion, untreated water effects, death, dimension travel and real rejoin. Confirm absent-provider startup separately with an optional API boundary. This trial's hard link is unsuitable for that check.
