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

## Single disturbance comparison after roadmap PR #13

The push workflow on this trial branch uses two clean copies of [Alpha 1 at 348cdba](https://github.com/anjo7778/Afterfall/commit/348cdba3ad8ea4c08c680750452ddc1a5e8d4f81). Both run the same development-only probe on Java 21. Neither changes the core branch. The fallback job uses only the standard pack. The awareness job adds the two external runtime dependencies and this branch's restricted mob list. The ordinary build and repeated-sound tests remain separate.

For local reproduction put the trial checkout in `trial-root` next to a disposable `core` checkout of the exact revision above. In that copy of `core`, append `apply from: '../trial-root/trial/single/compare.gradle'` on a new line in build.gradle. Run `bash ./gradlew runGameTestServer -Palpha1GameTestCheck -PsingleProfile=fallback --no-daemon --no-configuration-cache`. Repeat from a fresh copy with the profile set to `awareness`. Do not use a live world.

Four silent zombies and one skeleton start behind opaque cover. Random strolling is off. A Creative listener is present. The Survival source is detached, so combat is a test failure. After 100 quiet ticks the fixture emits the game event and sound associated with **one** chest closure at the same position. It counts immediate paths after the game event, then counts local scent markers after sound playback, before the next AI tick. Expect four paths and zero markers without the external mod and zero immediate paths and one marker with it. This distinguishes two hearing systems responding to one disturbance from several zombies responding to the same source.

Log approaches within 12 blocks, arrivals within five and skeleton exclusion for the next 500 ticks. A single external marker is not proof that any zombie followed it. Record observed movement separately. A successful probe does not certify compatibility. Timing is elapsed nanoseconds per GameTest tick on the runner, including unrelated work, and cannot establish the cost of a full horde.

[The earlier trial run](https://github.com/anjo7778/Afterfall/actions/runs/51869874070) reported a dedicated-side class error for the provider's MixinIntegratedServer. The [upstream 1.21 mixin configuration](https://github.com/Corosauce/ZombieAwareness/blob/d84d78b/src/main/resources/zombieawareness.mixins.json) lists that mixin in the common set. Keep any recurrence visible. Do not patch or redistribute the dependency. A clean dedicated launch, actual client pursuit, save and reload, and performance still need validation before pinning.
