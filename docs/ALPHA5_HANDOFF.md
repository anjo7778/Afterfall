# Alpha 5 handoff · 2026-12-26

Work stopped for transfer to Claude Code after separate development server smoke tests. No gameplay changes, dependency pins, roadmap gates or defaults changed. Branch `codex/alpha5-logistics` starts at [PR #6](https://github.com/anjo7778/Afterfall/pull/6) commit `ebf4c2d1d9a05ea7b8c4abbb40195a5c6b3f3c58`. Both upstream [build](https://github.com/anjo7778/Afterfall/actions/runs/51931477784) and [PR](https://github.com/anjo7778/Afterfall/actions/runs/51931483690) checks showed success at transfer. Use the branch tip for the handoff commit.

## Local state

- Checkout `B:\Dev\Workers\af5-logi\repo`. Dot-source `. 'B:\Dev\Migration\Use-DevDrive.ps1' -Worker af5-logi` after taking ownership. Logs in `B:\Dev\Logs\af5-logi` are the evidence. Both servers halted cleanly and saved all dimensions. No active trial processes.
- Local draft only, outside this commit. Modified `build.gradle` applies untracked `tools/alpha5.gradle` on request. Untracked `src/alpha5/java/dev/afterfall/LogisticsTrial.java` prints a marker and stops at tick 50. Only startup was exercised. Review before reuse, especially the unconditional stop in the trial source set and disabled trial jar task. The storage profile and pass argument have no test logic. Keep this harness out of normal artifacts.
- Sibling directories `gun` and `vehicle` contain independent disposable saves, configs and mods. `storage` is unused. Local downloads in sibling `mods`. No binaries in Git. Do not point the harness at live worlds.

## Release checks

Downloaded each from Modrinth and matched the listed SHA-512. The following are trial selections only. Vic's, IV and OCP declare all rights reserved. No redistribution permission established. Obtain separately, keep out of Git and published artifacts. GeckoLib declares MIT.

| Release | JAR metadata and findings |
| --- | --- |
| [Vic's Point Blank 2.2.0](https://modrinth.com/mod/vics-point-blank/version/7jPye7PA) | Project og4KPYmA, file pointblank-neoforge-1.21-2.2.0.jar, mod pointblank, distinct from Jelly. Minecraft [1.21,1.21.2), NeoForge [21.0,21.3), GeckoLib >=4.9.2 despite empty release dependency list. |
| [GeckoLib 4.9.6](https://modrinth.com/mod/geckolib/version/k7D9pAsm) | NeoForge >=21.1.150, Minecraft >=1.21. |
| [Immersive Vehicles 25.0.0](https://modrinth.com/mod/immersive-vehicles/version/pape86EI) | Mod mts, NeoForge >=21.1. |
| [Official Content Pack 30](https://modrinth.com/mod/immersive-vehicles-official-content-pack/version/oICV4F34) | Mod mtsofficialpack, requires mts >=22.6.0 and NeoForge >=21.1. |

## Evidence and limits

Java 21.0.12, Minecraft 1.21.1, NeoForge 21.1.235. Baseline Gradle build succeeded with cached tasks (`base.txt`). Sequential NeoGradle runServer checks used two active processors, two Gradle workers, loopback port 0, flat worlds, alpha1Outbreak and alpha5Logistics enabled locally. PowerShell needs the relative directory argument quoted. An initial unquoted invocation failed during Gradle evaluation and the successful retry reused that log name.

```powershell
.\gradlew.bat --max-workers=2 --no-configuration-cache --console=plain -Palpha5Trial=gun '-Palpha5Dir=../gun' -Palpha5Pass=0 runServer
.\gradlew.bat --max-workers=2 --no-configuration-cache --console=plain -Palpha5Trial=vehicle '-Palpha5Dir=../vehicle' -Palpha5Pass=0 runServer
```

- `gun0.txt` reached AF5 ready gun at 05:14:07 with Vic's and GeckoLib. `vehicle0.txt` reached AF5 ready vehicle at 05:14:51 with IV and OCP. Each build succeeded in 33 seconds. Both reported missing flat generator layers. Supply explicit flat settings on fresh runs.
- IV logged a legacy model conversion failure for mtsofficialpack:engineamci4 parsing roller2, potentially missing lights and treads. Check visually before selection. Also saw first-run config creation and a missing TaCZ HitboxHelper mixin warning. No TaCZ installed.
- Only public signatures inspected. GunItem exposes getAmmo, setAmmo and getFireModeInstance. No supported physical magazine or authoritative shot event confirmed. IV exposes WrapperWorld, EntityVehicleF_Physics, fuelTank and PartInteractable.inventory. Scout has a default glovebox. Verify supported contracts before integrating. Public visibility alone gives no compatibility guarantee.

## Next work

1. Implement gated equipment and ammo storage, conserving stack components and counts through refusal, partial fills, reload and dedicated restart. Verify physical magazine support independently from a gun ammo counter.
2. Test actual reload and one shot with a connected player. Measure one hearing response, preserve Alpha 1 gates and suppress duplicate fallback with Zombie Awareness. No shot, reload, storage or hearing test ran here.
3. Test IV alone and with OCP on client and server. Verify driving, repair, fuel and cargo through reload and fresh JVM restart on civilian and military vehicles. No driving, persistence, client, packaged server or combined provider run yet.
4. Keep profiles separate until each passes. Defer dependent settlement and squad integrations. No NPC driving or autonomous convoys. See ROADMAP.md, REUSE_AUDIT.md and HANDOFF.md.
