# Phase 0 status

**State:** not exited. `runClient` failed before a window opened (`glfwInit failed`). FPS is unverified. Idle dedicated-server TPS and memory are recorded.  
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
| Feature flags | The server wrote `config/afterfall-common.toml` with `alpha1Outbreak` through `alpha5Logistics` all `false`. |

The sandbox machine has 4GB of RAM. NeoGradle's default Vineflower heap is `-Xmx4g`, which does not fit here. A separate Vineflower run at `-Xmx3200m` produced sources that accepted the NeoForge patches, and the server above used those sources. That heap override is not committed. The GitHub-hosted runner used the committed default and decompiled successfully.

## Not verified

- A development client that stays open. `runClient` stopped with `glfwInit failed` because this machine has no display. That is not a Windows client launch.
- FPS for any scene.
- TPS and memory while a player is in a city, a fight, or any other representative scene. The numbers above are an idle dedicated server.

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

Create, Lost Cities, weapon mods, and vehicle mods stay unselected. A public page is not a compatibility result. The reuse audit lives on `docs/phase0-audit-initial-20261225` (pull request #3) and is not copied onto this branch.

Lost Cities `lostcities-1.21-8.4.8.jar` (CurseForge file 9730707) was loaded from the gitignored mods folder. Its SHA-256 matched `b7de5c873f1b78612c862a711a3ce19c44d057bf9da4b81b5506c84fbe627b5b`. With `selectedProfile = "default"`, spawn stayed ordinary terrain. Forceloading highway hub chunk `82, -74` wrote chunks that contain quartz, terracotta, stained glass, glass panes, and iron bars. That is dedicated-server generation, not a client test, and the jar is not part of the pack.

## Still blocked

- A Windows development client, and FPS from that client.
- A played-scene TPS and memory sample. The idle server sample is not that scene.
- A third-party mod in the pack. Lost Cities generated on the dedicated server and is still not pinned.
- `docs/roadmap-1.21.1-rewrite` is a separate branch and is not merged into this one.
- Pull request #4 changes the same metadata filename and workflow. This branch includes that fix. Do not merge both without checking the overlap.
