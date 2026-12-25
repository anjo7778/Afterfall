# Test plan

## Current checks: Minecraft 1.21.1, NeoForge 21.1.235, Java 21

| Check | Command | Pass |
| --- | --- | --- |
| Build and unit tests | `./gradlew build` | `BUILD SUCCESSFUL`. GitHub Actions runs this on every push. |
| Server GameTests | `./gradlew runGameTestServer` | `All 6 required tests passed :)`. GitHub Actions runs this on every push. |
| Dedicated server | `./gradlew runServer` | `Done` in the log, with Afterfall in the mod list |
| Windows client | `.\gradlew runClient` | A world opens, and `run/client/logs/latest.log` lists Afterfall |

For performance readings, use F3 with VSync off, an unlimited frame limit, and a full-size window, and record the scene and settings. Results so far are in [PHASE0.md](PHASE0.md). Do not commit mod JARs.

## Alpha 1 district acceptance

The automated suite covers district timing and boundaries, mod load, a saved-data round trip, reopening isolated Minecraft storage, copied player report tags, zombie casualty filtering and mock-player treatment. These are separate from the following live checks.

Use a disposable Overworld with commands enabled. Keep both hands empty for aid. Record client and server logs, world seed, day and district ids. Run the enabled checks on an integrated client first, then a dedicated server.

1. Leave `alpha1Outbreak` off. Confirm no broadcasts or status command, and no treatment when crouching. Enable it and restart with a fresh world.
2. Confirm the Day 1 bulletin arrives once. Check `/afterfall status` without operator privileges. Cross x = 0, 512 or -512 and repeat. A status query should not spend supplies or trigger another daily message.
3. Place an adult cleric well inside the district, for example with `/summon minecraft:villager ~ ~ ~ {VillagerData:{profession:"minecraft:cleric",level:2,type:"minecraft:plains"}}`. Check normal trading. Try an empty-handed crouch interaction at full health and again after taking damage. Confirm that only successful healing consumes a treatment and that another cleric in this district shares the balance.
4. Save, quit and reopen. Check the remaining balance and absence of duplicate messages. Die and respawn. Recheck the same district. Exhaust aid and verify that another district retains its own stock.
5. In a fresh district on Day 1, let zombies kill villagers on Easy to avoid conversions. Each recorded zombie kill advances local pressure by one day. After eight losses the district must be offline. Check that another district is unaffected. Observe conversions separately on Hard.
6. Sleep through a night, then use `/time add 48000`. Expect one latest report per change. No district should offer care by Day 9. Rewind with `/time set 0` and confirm closed districts stay closed. Travel to the Nether, advance a day, and verify local reports resume on return.
7. Record FPS, TPS, tick time and memory in the same scene with the flag off and on. Repeat with the intended shaders and 64× resources when available.

## Legacy: Minecraft 1.20.1 Forge

**Status: legacy.** This section describes the retired Minecraft 1.20.1 Forge / DeceasedCraft 5.11.23 gates. It is not the current test plan. Do not run it as an Afterfall 1.21.1 requirement. The checks above replace these gates. The historical text is kept so it is not silently deleted.

1. Standalone Forge 1.20.1 / Forge 47.4.10 compile and tests on each push.
2. Selected-mod integration with pinned legally obtained dependencies: Create, TaCZ, Immersive Vehicles, Lost Cities, Immersive Engineering and Extreme Reactors.
3. Full DeceasedCraft 5.11.23 baseline, including exact configs, scripts, datapacks, manifests and Java 17; test startup, new world, save/reload, construction, NPCs, firearms and vehicles.
4. Separate Windows client visual/input/performance tests; dedicated server alone cannot verify these.

Full pack provisioning and client automation are NOT configured yet. Do not commit modpack JARs. Record baseline failures separately from Afterfall regressions.

Known baseline crash (2026-12-24): Superb Warfare 0.8.9.2 GeoModelAccessor requests missing GeckoLib GeoModel.animTime field with GeckoLib 4.8.6. Investigate in a duplicate instance.
