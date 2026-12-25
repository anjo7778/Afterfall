# Isolated Zombie Awareness trial

This branch is a test fixture based on 6f75693. Do not merge its Gradle dependencies into the pack. Use a fresh checkout and a disposable world.

- Run `./gradlew build --no-daemon`, then `./gradlew runGameTestServer --no-daemon` on Java 21.
- Check AF_TRIAL for loaded file hashes and the zombie and skeleton goal lists. This verifies loading and observes installed goals after 20 ticks. Neither proves gameplay behavior.
- For client comparison, use the same seed, difficulty, distance and time of day on this branch and 6f75693. Compare idle, line of sight, noise behind cover, loss of contact and nearby group convergence. Record how skeletons react too. Log FPS, TPS and memory.
- The two unpinned artifacts come from CurseMaven. Both projects list All Rights Reserved. Do not redistribute them. [Zombie Awareness 1.13.2](https://www.curseforge.com/minecraft/mc-mods/zombie-awareness/files/5731744) requires [CoroUtil](https://www.curseforge.com/minecraft/mc-mods/coroutil/files/7796187). The trial uses 1.3.9.
