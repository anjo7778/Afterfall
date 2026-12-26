# Alpha 3 · ZCT Cities trial

December 26, 2026 · Early compatibility work only. Keep Phase 0 and Alpha 1 review gates and the roadmap exit criteria open. No pack pin or changes to gameplay, structures, saves in use or default configuration. No fallback trial.

## Reproduce the environment

- Branch `codex/alpha3-zct-trial` from [PR #6 at ebf4c2d](https://github.com/anjo7778/Afterfall/commit/ebf4c2d1d9a05ea7b8c4abbb40195a5c6b3f3c58). At checkout main was 0ee9e79 and Alpha 2 was b8253b5. Reviewed ROADMAP, HANDOFF, REUSE_AUDIT and the Alpha 2 handoff. The Create version matches that trial. No Alpha 2 code or optional providers included.
- Windows, Oracle Java 21.0.12, Minecraft 1.21.1, NeoForge 21.1.235. Used the checkout’s NeoGradle development server and client launch arguments in isolated directories. One Gradle worker, idle-priority game processes, two active processors per JVM, 3 GiB heap limit per game JVM. Dedicated servers bound to ephemeral loopback ports with one slot, offline, RCON and query disabled, view 4 and simulation 5.
- [ZCT Cities 0.58.0](https://www.curseforge.com/minecraft/mc-mods/zct-cities/files/10564822), JamJoy, project 1864445, December 24. SHA-256 `3f48a94baa2aa31646a9ff4d3a13d172a3fbc976bb45ee324ee603dc3ae70245`. Both sides. JAR metadata requires Minecraft 1.21.1 and NeoForge ≥21.1.200. TaCZ Armoury Gun Displays ≥0.2.0 optional. The [listing](https://www.curseforge.com/minecraft/mc-mods/zct-cities) and JAR say All Rights Reserved. No redistribution permission verified. Reference the official file and keep binaries out of Git and pack archives.
- [Create 6.0.10](https://www.curseforge.com/minecraft/mc-mods/create/files/7963363) SHA-256 `ef87fe5709f1ba1f5b8bb20a2925b5afb4669e178fd6d8bf10c167759eefe37a` matches Alpha 2. Requires NeoForge ≥21.1.219. Flywheel, Ponder and Registrate bundled upstream. [Create license](https://github.com/Creators-of-Create/Create/blob/HEAD/LICENSE.md) distinguishes code and assets. Separate local downloads only.

## Dedicated checks

Use fresh normal worlds, seed 3770, default ZCT settings. ZCT sets spawnChunkRadius to zero. A startup alone can leave no region files. Discarded the first control because the development classpath still exposed Afterfall resources. The corrected control removes both main classes and resources and unsets MOD_CLASSES. Full trials enable alpha1Outbreak, infection and emergencyPersonnel locally.

### Risks reproduced

- ZCT alone and with Create + Afterfall both log three loot parsing errors for `zct:mods/zct_lights/{rare,epic,legendary}`. All reference missing `tacz:attachment`. This is a real data error without TaCZ. It does not establish that TaCZ is a mandatory startup dependency or that every container fails. Afterfall’s medical modifier only lists five vanilla village house tables, mineshaft and shipwreck supply. No automatic bandages should be assumed for ZCT tables.
- In control baseZ, run `zctcity locate metro`, `zctcity locate military` and `zctcity nearest` about one second apart. The military lookup took 50.6 s and nearest took 60.8 s. Calvale is at (3228, −1943), radius 970. The military site at (8457, −1178) is a Warzone. Its plan fit 68 placements. World generation skipped entities with id `simulated:honey_glue`.
- Issued `forceload add 8416 -1216 8495 -1137`, then queued `forceload add 3184 -1984 3279 -1889` about 11 seconds later. The first 25 chunks were marked, metro generation began and the default watchdog killed the process at 60 seconds in one tick. Stack included ForceLoadCommand, LevelChunk.postProcessGeneration and FlowingFluid. No valid persisted sample from this world. Heavy synchronous administrative loading with concurrent planner searches on a shared machine is a stress case. It does not isolate a cause or represent ordinary player travel.
- In fullC with Create and Afterfall the same three searches were followed immediately by just `forceload add 3228 -1943`. The watchdog terminated this server too at 60 seconds, waiting in ServerChunkCache.getChunk under ForceLoadCommand. Different workloads prevent a causal comparison. Both baseZ and fullC planned metro id −6732205080683488431 with 366 lots and 662 fitted placements. This is planner agreement only. No completed block or loot comparison.

### Initial evidence at d0c9dcc

- [PR #6 push CI](https://github.com/anjo7778/Afterfall/actions/runs/51931477784) passed. [PR CI](https://github.com/anjo7778/Afterfall/actions/runs/51931483690) subsequently passed. Neither includes this trial. Local development launch preparation succeeded. Earlier fullA and fullB both exited 0 after seed and save checks, with the same roadside spawn (504, 69, 1064). The locator rejects hospital, police and fire as settlement types.
- Local checkout `B:\Dev\Workers\af3-zct\repo`. The initial commit included only this document. Disposable build copy `lab`, downloads, launch arguments, local scripts and worlds sit outside Git under the worker root. Preserve crash worlds for evidence. No third-party files to redistribute. Console logs in `B:\Dev\Logs\af3-zct` include build.txt, baseZ-1798279779.log and fullC-1798279953.log. Commands, samples and crash reports ending 05.12.22 and 05.14.47 are in `B:\Dev\Evidence\af3-zct`.
- Other jobs were active. Host CPU samples averaged approximately 84% and 89% respectively including initial sampler warmup, both peaking at 100%. In jvm.csv the last observed JVM peak working sets for PIDs 61876 and 61536 were 1090 and 1460 MiB. Per-run CSV RSS tracks the Java launcher, so ignore that column. No representative TPS, FPS or memory budget established.

## Resumed trial from d0c9dcc

[Trial CI](https://github.com/anjo7778/Afterfall/actions/runs/51933415945) passed on the documentation commit. These new tests used the same PR #6 gameplay code. Nothing under tools/alpha3 is included by the default build.

### Optional no-TaCZ profile

For ZCT 0.58.0 with **both TaCZ and ZCT Lights absent**, copy [no-tacz](../tools/alpha3/no-tacz) as a directory into the fresh server world's datapacks folder before first boot. Confirm `file/no-tacz` with `datapack list enabled` (the local folder was named af3-no-tacz). Do not use this overlay with gun providers or other versions without rechecking the upstream data. Do not add it to default packs.

The upstream modifiers require both mods but three underlying attachment tables are still parsed on their own. The pack filter excludes only those three JSON paths. The first filter-only test (baseE) removed all three parse errors but retained six missing-table warnings. Empty pools for the absent TaCZ armoury_showpiece, epic_military and legendary_military tables resolve references without injecting substitutes. The complete overlay had zero loot parse or validation messages on basefullF, fullG and fullH. It supplies no items, models or building changes.

### Calvale sample procedure

1. Use disposable normal worlds with the same seed and flags as above. Keep max-tick-time at 60000. Do not overlap locator searches with generation. For the two controls only, run `forceload add 3228 -1943` once after server startup. Wait for completion, save and stop.
2. For the Afterfall trial, compile [CalvaleSample.java](../tools/alpha3/CalvaleSample.java) on the development classpath into the disposable main classes directory only. Alternatively copy it into src/main/java/dev/afterfall in a throwaway source copy before compiling. Pass `-Dafterfall.calvaleTrial=true` to the dedicated game JVM. It checks loopback, seed and ZCT. It places one temporary radius-2 region ticket, checks loaded chunks every ten ticks without requesting synchronous generation, then removes the ticket at completion or after 180 seconds. Stop on refusal or timeout. This changes how the test requests chunks. It does not fix synchronous loading inside Minecraft or ZCT.
3. After `CALVALE READY`, run `tick query`, `save-all flush` and `stop`. Preserve both unopened saves. Use Python 3.12, nbtlib 2.0.4 and NumPy. Run `python tools/alpha3/compare.py FIRST_WORLD SECOND_WORLD` on the stopped world directories. This checks zlib Anvil chunks, block IDs at Y 48–159 and unopened loot metadata. Exit 1 flags any differences, including natural terrain. Block properties and entities beyond loot metadata are outside this comparison.

### Results under shared load

| Fresh save | Mods above NeoForge | Request | Sampled peak JVM RSS | Mean host CPU |
| --- | --- | --- | ---: | ---: |
| baseE | ZCT | synchronous, 19.893 s behind | 1061 MiB | 84.4% |
| basefullF | ZCT + Create | synchronous, 15.906 s behind | 1366 MiB | 69.5% |
| fullG | ZCT + Create + Afterfall | ticket, 620 ticks in 30.876 s | 1264 MiB | 80.8% |
| fullH | ZCT + Create + Afterfall | ticket, 470 ticks in 23.446 s | 1205 MiB | 80.5% |

All four stopped normally. The ticket runs had no overload warning. Last 100 ticks at query averaged 6.1 and 5.3 ms, with p99 of 51.1 and 50.4 ms respectively. These are brief samples, not a performance budget. The synchronous figures measure backlog, not total work. Other jobs were running, configurations differ and the timing comparison cannot isolate mod overhead. New CSVs sample the Java process directly at two-second intervals, excluding the initial CPU warmup from the means.

All four saves contain the same 20 unopened container positions, loot tables and seeds. There are 11 common office, seven rare office and two common shop entries. The two Afterfall worlds match on all 360 sampled shop block IDs (birch, barrels, ladder, Create limestone) and all 196 office IDs (diorite, blackstone, stained glass, quartz pillar and rare barrel). Full comparison correctly returned 1 on 119 differences in two of 25 chunks, including stone, coal ore, moss and plants. The same-save control matched 25/25. See GH.txt and the matching CSV and JSON files in the evidence folder. This tests two room samples only.

The Create control changed 7,161 block IDs relative to ZCT alone, including cut andesite bricks, framed glass, zinc and track. This makes cross-profile terrain equality an inappropriate acceptance criterion. The Create control and fullG differed at 369 blocks in six chunks. Comparison reports are in baseE-basefullF.txt, basefullF-fullG.txt and fullG-fullH.txt. The tool rejected a startup-only save. The filter matched exactly the three intended resources in the downloaded JAR and all three upstream modifiers checked for both optional mods.

### Connected office check

Used fullVisit, a disposable copy of fullG, with the same overlay and preview flags. A fresh dedicated process restored 173,594 terrain samples. A local development client joined as Dev in Survival with Peaceful difficulty, 854×480, four-chunk render distance and a 30 FPS cap. The fixture moved spawn and used server teleport to stand at (3244.5, 88, −1916.5). It supplied neither loot nor building blocks. Afterfall status reported Day 1, open services, four treatments and two calls. No staffed bell was tested.

At (3244, 88, −1914), the server reported table `zct:tier/rare/office`, seed −1350798876857842030. A local test client used the barrel, opened the Rare Barrel menu and quick-moved one emerald and one ZCT map page. The screenshot and inventory log agree. The client and server both exited 0. A post-disconnect query found the chunk unloaded. Use the reconnect result to judge persistence. ZCT logged a 98 ms Create track walk on the first visit.

A second client and server process rejoined the same save as Dev. Before reopening, server block data had one prior opener, Items empty and no pending loot table. The client reopened the barrel, moved zero items and retained one map page and one emerald. Both processes exited 0. See visit1/frame300.png and visit2/frame200.png under the local evidence root, with client-1798281225.log, client-1798281353.log and corresponding fullVisit server logs in the log root. Only the first two visit-one client samples lacked the target chunk. FPS samples were 29, 29, 30, 29 on first join and 30, 2 on reconnect. The latter hitch needs investigation under quieter load. These were sparse client readings, not a sustained frame-time capture.

### Decision

Keep ZCT primary and opt-in. The two room samples, one real loot roll and one restart support continued trials. The synchronous watchdog failures remain reproducible risks. Avoid stacking broad searches and synchronous chunk loads. Do not disable the watchdog. Repeat with independent player travel, multiple seeds, additional building types including emergency facilities, shop loot rolls, representative performance captures and an installed production distribution. Verify building ID stability, blueprint metadata, old chunk behavior and distribution permissions before promotion. No fallback, structural edits, added furniture, power or fuel-station patches.
