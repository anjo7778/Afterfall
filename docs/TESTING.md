# Test plan

## Current checks: Minecraft 1.21.1, NeoForge 21.1.235, Java 21

| Check | Command | Pass |
| --- | --- | --- |
| Build and unit tests | `./gradlew build` | `BUILD SUCCESSFUL`. GitHub Actions runs this on every push. |
| In-game load test | `./gradlew runGameTestServer` | `All 1 required tests passed :)`. GitHub Actions runs this on every push. |
| Dedicated server | `./gradlew runServer` | `Done` in the log, with Afterfall in the mod list |
| Windows client | `.\gradlew runClient` | A world opens, and `run/client/logs/latest.log` lists Afterfall |

For performance readings, use F3 with VSync off, an unlimited frame limit, and a full-size window, and record the scene and settings. Results so far are in [PHASE0.md](PHASE0.md). Do not commit mod JARs.

## Legacy: Minecraft 1.20.1 Forge

**Status: legacy.** This section describes the retired Minecraft 1.20.1 Forge / DeceasedCraft 5.11.23 gates. It is not the current test plan. Do not run it as an Afterfall 1.21.1 requirement. The checks above replace these gates. The historical text is kept so it is not silently deleted.

1. Standalone Forge 1.20.1 / Forge 47.4.10 compile and tests on each push.
2. Selected-mod integration with pinned legally obtained dependencies: Create, TaCZ, Immersive Vehicles, Lost Cities, Immersive Engineering and Extreme Reactors.
3. Full DeceasedCraft 5.11.23 baseline, including exact configs, scripts, datapacks, manifests and Java 17; test startup, new world, save/reload, construction, NPCs, firearms and vehicles.
4. Separate Windows client visual/input/performance tests; dedicated server alone cannot verify these.

Full pack provisioning and client automation are NOT configured yet. Do not commit modpack JARs. Record baseline failures separately from Afterfall regressions.

Known baseline crash (2026-12-24): Superb Warfare 0.8.9.2 GeoModelAccessor requests missing GeckoLib GeoModel.animTime field with GeckoLib 4.8.6. Investigate in a duplicate instance.
