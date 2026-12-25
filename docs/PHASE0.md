# Phase 0 status

**State:** exit criteria met on 2026-12-25. The Windows development client launched, loaded Afterfall, and created and saved a world. FPS, server tick time, and client memory are recorded below, with their limits.  
**Branch base:** `feature/neoforge-1.21.1` at `4ac9dcc`.  
**Recorded:** 2026-12-25.

## Verified

| Check | Result |
| --- | --- |
| Minecraft | 1.21.1 |
| NeoForge | 21.1.235 |
| NeoGradle userdev | 7.1.38 |
| Gradle wrapper | 9.2.1 |
| Java toolchain | Temurin 21, on the GitHub-hosted runner and in the local toolchain |
| Clean `./gradlew build` | Passed on GitHub Actions. Run [51849069156](https://github.com/anjo7778/Afterfall/actions/runs/51849069156), `ubuntu-latest`, Java 21, `BUILD SUCCESSFUL in 3m 3s`, 31 tasks, including `neoFormDecompile`, `compileJava`, `test`, and `build`. |
| `./gradlew test` | Passed in that same run, and locally: `AfterfallMetadataTest`, 3 tests, 0 failures. |
| Packaged mod id | `afterfall-0.1.0-SNAPSHOT.jar` contains `modId="afterfall"` with placeholders expanded. |
| Dedicated server | Headless `runServer` reached `Done (17.890s)! For help, type "help"` on a new world. The mod list contained `Afterfall 0.1.0-SNAPSHOT (afterfall)`, `Minecraft 1.21.1`, and `NeoForge 21.1.235`. |
| Idle TPS | On the existing level `lostcities-smoke`, with Lost Cities not loaded, RCON `debug start` / `debug stop` reported `Stopped tick profiling after 9.97 seconds and 200 ticks (20.06 ticks per second)`. The server had reached `Done (6.987s)!` on that restart. |
| Idle memory | During that sample the Java 21 process RSS was 692732 kB. The sandbox init script capped the game heap at 1280m. That cap is not committed. |
| Game test | `runGameTestServer` logged `All 1 required tests passed :)`. The test is `afterfall:empty`, and it checks that `afterfall` is loaded and `SaveVersion.CURRENT` is 1. |
| Windows development client | `.\gradlew runClient` on Windows 11, Oracle JDK 21.0.12, from the developer's checkout of this branch. `run/client/logs/latest.log` lists `Afterfall 0.1.0-SNAPSHOT (afterfall)`, `Minecraft 1.21.1`, and `NeoForge 21.1.235`, with no `ERROR` or `FATAL` line. A new world was created, joined, and saved on pause. |
| Feature flags | The server wrote `config/afterfall-common.toml` with `alpha1Outbreak` through `alpha5Logistics` all `false`. |

The sandbox machine has 4GB of RAM. NeoGradle's default Vineflower heap is `-Xmx4g`, which does not fit here. A separate Vineflower run at `-Xmx3200m` produced sources that accepted the NeoForge patches, and the server above used those sources. That heap override is not committed. The GitHub-hosted runner used the committed default and decompiled successfully.

## Client baseline

One F3 reading, taken within about 13 seconds of joining a new world, with no third-party mod and every alpha flag off.

| Measure | Value |
| --- | --- |
| FPS | 117. VSync was on and the frame limit was 120. |
| Integrated server tick | 15.9 ms of the 50 ms budget |
| Allocated client memory | About 1.6 GB, shown as 9%. That F3 line was partly covered by a tutorial popup, and the used-memory line was fully covered. |
| Scene | Overworld spawn with trees in view, at the spawn point, 9 of 182 entities rendered |
| Settings | 854x480 window, Fancy graphics, render distance 12, simulation distance 12 |
| Hardware | Ryzen 7 5800X, GeForce RTX 3070, driver 617.14 |

The FPS is held near the frame limit, so it shows the client keeps up at these settings. It does not show how much headroom there is. To compare later features, repeat the reading with VSync off, an unlimited frame limit, and a full-size window.

## Not verified

- Uncapped FPS, and FPS at a normal window size.
- Reloading a saved client world. The new world was saved, but no reload was recorded.
- FPS, TPS, and memory in a city, a fight, or any other representative gameplay scene.
- Any third-party mod on the client.

## What landed

- `META-INF/neoforge.mods.toml` replaces `META-INF/mods.toml`. The build script only expands the NeoForge filename. All current code is common. There is no client-only or server-only class yet. The dedicated server loaded that common jar.
- `SaveVersion.CURRENT` is `1`. It is code, not a config value.
- Common config flags `alpha1Outbreak` through `alpha5Logistics` default to false.
- JUnit checks the mod id, the save-version constant, the packaged metadata, and those defaults. It does not start the game.
- `AfterfallLoadGameTest` is the game test that `runGameTestServer` ran. Its structure is one stone block at `data/afterfall/structure/empty.nbt`.

## Pack manifest

No third-party gameplay mod is pinned. No mod JAR is committed.

| Mod | Version | Loader | License | Decision |
| --- | --- | --- | --- | --- |
| Minecraft | 1.21.1 | — | Mojang, not redistributed | Required |
| NeoForge | 21.1.235 | NeoForge | LGPL 2.1, from the published POM | Required. Depend only. Do not copy. |
| Afterfall | 0.1.0-SNAPSHOT | NeoForge | All Rights Reserved | This mod |

Create, Lost Cities, weapon mods, and vehicle mods stay unselected. A public page is not a compatibility result. The reuse audit is in [REUSE_AUDIT.md](REUSE_AUDIT.md).

Lost Cities `lostcities-1.21-8.4.8.jar` (CurseForge file 9730707) was loaded from the gitignored mods folder. Its SHA-256 matched `b7de5c873f1b78612c862a711a3ce19c44d057bf9da4b81b5506c84fbe627b5b`. With `selectedProfile = "default"`, spawn stayed ordinary terrain. Forceloading highway hub chunk `82, -74` wrote chunks that contain quartz, terracotta, stained glass, glass panes, and iron bars. That is dedicated-server generation, not a client test, and the jar is not part of the pack.

## Carried into later phases

- Lost Cities generated on the dedicated server and is still not pinned. It needs a client launch with that exact file.
- No weapon, vehicle, or engineering mod has been launched with Afterfall, alone or together.
