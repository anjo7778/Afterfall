# Phase 0 status

**State:** not exited. The development client, FPS, TPS, and memory baseline are unverified.  
**Branch base:** `feature/neoforge-1.21.1` at `4ac9dcc`.  
**Recorded:** 2026-12-25.

## Verified

| Check | Result |
| --- | --- |
| Minecraft | 1.21.1 |
| NeoForge | 21.1.235 |
| NeoGradle userdev | 7.1.38 |
| Gradle wrapper | 9.2.1 |
| Java toolchain | Temurin 21.0.13.1+2 |
| `./gradlew compileJava` | Passed, 2m 4s, after the decompile note below |
| `./gradlew test` | Passed, 20s. `AfterfallMetadataTest` 3 tests, 0 failures |
| `./gradlew build` | Passed, 16s, on the already compiled tree |
| Packaged mod id | `build/libs/afterfall-0.1.0-SNAPSHOT.jar` contains `modId="afterfall"` with placeholders expanded |

The sandbox machine has 4GB of RAM. NeoGradle's default Vineflower heap is `-Xmx4g`, and the kernel killed that process (exit 137). A separate Vineflower run with `-Xmx3300m` produced sources that accepted the NeoForge patches. `./gradlew` was then run with decompile skipped so it would not replace that jar. This memory override is not committed. A GitHub-hosted runner has more RAM and should use the committed default.

## Not verified

- Development client launch. This environment has no Minecraft window.
- Dedicated server launch and `gameTestServer`.
- FPS, TPS, and memory for any scene.
- A clean `./gradlew build` on a machine that can give Vineflower 4GB, including GitHub Actions. The workflow is updated to Java 21, but that run is not recorded here.

## What landed

- `META-INF/neoforge.mods.toml` replaces `META-INF/mods.toml`. The build script only expands the NeoForge filename. All current code is common. There is no client-only or server-only class yet.
- `SaveVersion.CURRENT` is `1`. It is code, not a config value.
- Common config flags `alpha1Outbreak` through `alpha5Logistics` default to false.
- JUnit checks the mod id, the save-version constant, the packaged metadata, and those defaults. It does not start the game.

## Pack manifest

No third-party gameplay mod is pinned. No mod JAR is committed.

| Mod | Version | Loader | License | Decision |
| --- | --- | --- | --- | --- |
| Minecraft | 1.21.1 | — | Mojang, not redistributed | Required |
| NeoForge | 21.1.235 | NeoForge | LGPL 2.1, from the published POM | Required. Depend only. Do not copy. |
| Afterfall | 0.1.0-SNAPSHOT | NeoForge | All Rights Reserved | This mod |

Create, Lost Cities, weapon mods, and vehicle mods stay unselected. A public page is not a compatibility result.

## Still blocked

- Client and performance exit criteria above.
- Reuse decisions for any mod that is not in the table.
- `docs/roadmap-1.21.1-rewrite` is a separate branch and is not merged into this one.
