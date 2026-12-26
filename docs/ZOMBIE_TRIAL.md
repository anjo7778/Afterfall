# Isolated Zombie Awareness trial

This branch is a test fixture based on 6f75693. Do not merge its Gradle dependencies into the pack. Use a fresh checkout and a disposable world.

- Run `./gradlew build --no-daemon`, then `./gradlew runGameTestServer --no-daemon` on Java 21.
- Check AF_TRIAL for loaded file hashes and the zombie and skeleton goal lists. This verifies loading and observes installed goals after 20 ticks. Neither proves gameplay behavior.
- For client comparison, use the same seed, difficulty, distance and time of day on this branch and 6f75693. Compare idle, line of sight, noise behind cover, loss of contact and nearby group convergence. Record how skeletons react too. Log FPS, TPS and memory.
- The two unpinned artifacts come from CurseMaven. Both projects list All Rights Reserved. Do not redistribute them. [Zombie Awareness 1.13.2](https://www.curseforge.com/minecraft/mc-mods/zombie-awareness/files/5731744) requires [CoroUtil](https://www.curseforge.com/minecraft/mc-mods/coroutil/files/7796187). The trial uses 1.3.9.

## Controlled chest sound

Run `./gradlew runGameTestServer --no-daemon`. The dedicated GameTest profile uses `build/afterfallTrial` with the trial mob list. This does not modify client or ordinary server config. For a manual comparison, apply only the enhancedMobs setting to a disposable profile. Do not overwrite a player's config.

At [40d1372 with upstream defaults](https://github.com/anjo7778/Afterfall/actions/runs/51868606958), all 12 required tests passed. Four zombies and a skeleton started about 16 blocks from a hidden sound source. Random stroll was removed, ambient mob sounds were silenced and a creative observer was present. No mob crossed the 12-block approach threshold during 100 quiet ticks. Six chest-close sounds followed, spaced 120 ticks apart. A single sound marker was present at every pulse. All four zombies and the skeleton reached within five blocks by tick 850. None acquired a combat target during sampling. This tests repeated sound convergence, not a single noise, actual combat or live horde performance. The dedicated-side IntegratedServer class warning remained.

Next comparison uses the same arena and excludes the skeleton in `trial/zombieawareness/MobLists.toml`. Require two or more zombie arrivals and no skeleton approach. This uses public configuration only. Zombie Awareness and CoroUtil remain test dependencies.

At [60630ef with the narrower profile](https://github.com/anjo7778/Afterfall/actions/runs/51869209481), 14/14 required tests passed. All four zombies reached the sound. The skeleton remained outside the approach threshold. NeoForge logged a config correction on load. The follow-up directly checks the effective enhanced mob list and per-entity decisions via the candidate's public API in addition to observing movement. The compile-time dependency exists only on this trial branch.
