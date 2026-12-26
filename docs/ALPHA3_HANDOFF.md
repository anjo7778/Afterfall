# Alpha 3 · ZCT Cities trial

December 26, 2026 · Early compatibility work only. Keep Phase 0 and Alpha 1 review gates and the roadmap exit criteria open. No pack pin or changes to gameplay, structures, saves in use or default configuration. No fallback trial.

For the latest controlled timing comparison and client hitch investigation see [Controlled arrival profiling](#controlled-arrival-profiling). For the extended vehicle dependencies and measured performance options see [Arrival performance trial](#arrival-performance-trial). For the original vehicle fix and fresh trial setup see [Vehicle dependency trial](#vehicle-dependency-trial). Earlier results below document the missing-provider controls.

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

## Follow-up to 3465478

[Push CI](https://github.com/anjo7778/Afterfall/actions/runs/51935779338) passed on 3465478. The following are separate opt-in development tests. The standard build does not include the trial classes or the world overlay.

### Block properties and second site

The comparison accepts `--states` to check sorted palette properties as well as IDs. In fullG versus fullH, the same 119 differences occurred across 25 chunks at Y 48–159. The two room samples remained equal including north-facing ladders, bottom slabs, upward-facing barrels and vertical quartz pillars. This checks saved blocks, not building IDs, container contents or entities. The report is fullG-fullH-states.txt.

A separate fresh seed 7211 world with the no-TaCZ overlay ran just `zctcity locate military`. It returned five candidates in 17.8 seconds. The closest was plan 5584186254640908544 at (1829, 6892), 6805 m from spawn, radius 331 with 24 lots. No chunk request ran during this search. For independent generation use two new worlds on 7211, no searches and the same loopback setup, flags and overlay as fullG. Compile the updated CalvaleSample in a disposable copy. Set only `-Dafterfall.militaryTrial=true` for the dedicated JVM. The fixture refuses simultaneous site switches and mismatched seeds. Wait for MILITARY READY, query ticks, save and stop. Run `python tools/alpha3/compare.py FIRST_WORLD SECOND_WORLD --site military --states`. The 5×5 sample is centered on chunk (114, 430). The Calvale switches and coordinates are unchanged.

### Connected shop check

Use a disposable copy of unopened fullG with matching client mods. The local copy was fullShop, separate from fullVisit. Compile [ShopVisit.java](../tools/alpha3/ShopVisit.java) into the disposable main classes with Afterfall. Do not include the earlier local office observer. Use loopback only, the development player Dev, Survival, Peaceful, spawn radius zero and world spawn (3187, 67, −1934). On each join run `tp @a 3187.5 67 -1933.5 90 0` on this one-player trial server. The same scripted position both times isolates the menu interaction. This does not test unaided travel.

Launch the development client using `--quickPlayMultiplayer 127.0.0.1:PORT` and JVM property `-Dafterfall.shopPass=1`. On first visit the client measures two consecutive 20-second render windows, uses the barrel at (3186, 68, −1934) from the east, takes a screenshot after the measurements, then quick-moves the stacks. Wait for the SHOP inventory log, stop both processes cleanly and restart the same world and client with pass 2. The observer reports unexpected items instead of taking them on rejoin. Check the inventory and server block data as well as process exits. The observer only runs with that switch, Dev, and a loopback connection. Use a new working directory to preserve screenshots when repeating.

The server confirmed `zct:tier/common/shop` and seed −2484913436634269944 before opening. The first inventory menu held one bread. The client moved it to the hotbar. First-visit logs reported server backlogs of 2084 and 2950 ms and two Create track walks of 77 and 188 ms. These timings are observations from the same visit, not an attribution of all delays to rail processing.

Pass 2 restored an empty barrel with no pending table and zero inventory moves. Both clients and both servers exited 0. In the stopped saves, the player held exactly one bread on fullShop and one emerald plus one map page on fullVisit. In each save the opened barrel had no remaining items or loot table. The other two sampled barrels retained their original unopened tables and seeds. Evidence includes shop-1.png, shop-2.png, shop-server-1.log, shop-server-2.log and reloaded-loot.txt. The initial pass-2 observer repeated its inventory log during shutdown. Its completion check now fires only on the 40th post-close tick and was recompiled.

| Visit and window | Frames | Mean FPS | p95 ms | p99 ms | Worst ms | Frames over 50 ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Join, first 20 s | 435 | 21.3 | 102.3 | 255.6 | 669.1 | 101 |
| Join, next 20 s | 398 | 19.7 | 126.6 | 462.2 | 785.7 | 65 |
| Restart, first 20 s | 498 | 24.9 | 72.5 | 229.8 | 377.8 | 53 |
| Restart, next 20 s | 523 | 26.1 | 76.0 | 115.4 | 332.6 | 68 |

Windows start on in-world frames and end before the inventory interaction and screenshot. Same 854×480 client, four chunks, VSync off and a 30 FPS cap. The first server's late 100-tick sample reached p99 1118.1 ms. The restart's late sample reached 145.8 ms. Host CPU averaged 97.6% and 91.1% across these two complete runs, sampled server RSS peaked at 1210 and 1244 MiB. The 2 FPS office reading did not establish a reconnect-only issue. Here first join was slower, both visits hitched and the idle-priority JVMs competed with other jobs. Repeat on quiet hardware before assigning cause or approving performance. See fullShop-1798281834 and fullShop-1798282068 CSVs and corresponding logs.

### Verify the stopped inventories

Run `python tools/alpha3/compare.py UNOPENED_WORLD SHOP_RESTARTED_WORLD --visit shop` and repeat with the separate office copy and `--visit office`. These checks use the exact seed-3770 fixture expectations, including a single saved player, not general loot probabilities. Both visits passed with all 19 other container tables and seeds unchanged. The checker rejected an unopened copy, a shop check against the office visit and a seed-3770 world supplied as the military site.

### Quarantine military site

The independently generated fullBaseI and fullBaseJ both logged Quarantine, 52 fitted placements across the plan and 25 ready chunks in the sample. The first took 48.992 s over 980 ticks at 98.0% mean host CPU with 1656 MiB peak sampled server RSS. The second took 21.387 s over 430 ticks at 90.1% with 1237 MiB. The first reported a 2908 ms backlog during saving. Both exited 0. Results are in militaryIJ.txt and the per-run CSVs, JSON scans and logs.

All 29 unopened positions, table IDs and seeds matched, comprising 14 vehicle, eight industrial and seven medical entries. No military-tier loot table was observed in the sampled center. The west sample matched all 3861 block states including stained glass, white carpet and vertical Create metal girders. The vehicle area matched all 13248 sampled states including Create casings and copycat panels. Across Y 48–159, 104 granite/andesite differences remained in two chunks. These are metadata and layout checks, not actual loot rolls at this base.

Both fresh worlds logged three failed item loads each for `railways:plated_locometal` and `createbigcannons:big_cartridge`. The cartridge also referenced a missing power component. These world generation errors are separate from the no-TaCZ loot data. Read-only inspection found plated locometal in pickup and halftrack templates, including halftrack copycats and links. Artillery truck templates include cartridges in Create depot and smart chute data. This identifies plausible sources without establishing which individual vehicle produced each error.

For diagnosis only, fullBaseK repeated the same seed and ticket with ZCT’s stock `generateVehicles = false`. Comparing the resolved ZCT settings showed no other change. The 25 chunks were ready in 52.349 s over 1050 ticks under 93.4% average host CPU, with peak sampled server RSS of 1864 MiB. It exited 0 without the six item errors. All 14 vehicle loot locations disappeared. The remaining 15 medical and industrial assignments retained their positions, tables and seeds. The west sample stayed identical, while the broad comparison changed 2304 block states in 17 chunks. See militaryIK.txt. This implicates vehicle placement in this profile. Disabling vehicles would remove scavenging opportunities, so the setting remains unchanged outside this disposable control.

### Remaining gates

At ec86c1c the vehicle errors were unresolved. See the vehicle dependency trial below for the subsequent fix. Retain ZCT as primary. No custom patches or fallback trial. The fixed client positions and quiet-mob setting leave independent Survival travel open. Also verify more facility types, actual medical and industrial rolls, longer performance on quiet hardware, production packaging, stable building metadata, old chunk behavior and redistribution rights.

## Vehicle dependency trial

[ec86c1c CI](https://github.com/anjo7778/Afterfall/actions/runs/51937847880) passed on the preceding trial code. The opt-in profile below resolves the six missing item errors during seed 7211 generation. It leaves `generateVehicles = true` and uses ZCT’s original structures and templates. No block edits, missing-item stand-ins, log filtering or default pack changes.

### Install in a new trial directory

Use the exact ZCT and Create files above, Java 21, Minecraft 1.21.1 and NeoForge 21.1.235. The additional releases are for both sides. [vehicle-mods.json](../tools/alpha3/vehicle-mods.json) records Modrinth release IDs, URLs and published SHA-512 values. No binaries are in Git.

| Additional release | Reason | License information |
| --- | --- | --- |
| [Steam ’n’ Rails 1.8.1](https://modrinth.com/mod/create-steam-n-rails/version/qOQc5cqn) | Registers `railways:plated_locometal`. Requires Create ≥6.0.10 and <6.1.0 and NeoForge ≥21.1.228. | LGPL-3.0-only on Modrinth |
| [Create Big Cannons 5.11.7](https://modrinth.com/mod/create-big-cannons/version/bOiDu0LS) | Registers `createbigcannons:big_cartridge` and `createbigcannons:power`. Requires Create ≥6.0.7 and <6.1.0 and RPL ≥2.1.2. | [Upstream terms](https://github.com/Cannoneers-of-Create/CreateBigCannons/blob/0b3e23456f38bac359112d82d6aad1b5430c04d1/LICENSE.md). JAR lists MIT and CC BY-NC-SA. |
| [Ritchie's Projectile Library 2.1.2](https://modrinth.com/mod/rpl/version/hZ6B2Z0x) | Required by Create Big Cannons. NeoForge ≥21.1.206. | MIT |

Run from the repository root with Python 3.12. SOURCE contains `zct_cities-0.58.0.jar` and `create-1.21.1-6.0.10.jar`. Use new server and client roots under an existing private work directory.

```text
python tools/alpha3/vehicle_profile.py SOURCE NEW_SERVER --download
python tools/alpha3/vehicle_profile.py NEW_SERVER/mods NEW_CLIENT
```

The first invocation obtains only missing add-ons from Modrinth. Omit `--download` when all five files are present locally. The second reuses the verified downloads. The script checks every digest before creating a directory and refuses an existing destination. It stages only the five third-party mods. Supply Afterfall via the isolated development classpath as above. Keep the separate no-TaCZ overlay on the trial server when both gun providers are absent. These are full gameplay mods with additional content and performance implications. No redistribution approval or general pack pin is implied.

### Regression test

Run the military trial above on a new seed 7211 save with the staged dependencies. After stopping the server run the checks below with nbtlib 2.0.4. REFERENCE_WORLD is the unopened, vehicles-enabled fullBaseI control or an equivalent reference. Use a second independent trial for the state comparison.

```text
python tools/alpha3/verify_vehicles.py REFERENCE_WORLD NEW_SERVER
python tools/alpha3/compare.py NEW_SERVER/world REPEAT_SERVER/world --site military --states
```

Both fullVehiclesL and fullVehiclesM passed. All 29 table positions, IDs and seeds matched the original, including all 14 vehicle entries. Each save had plated material and item data on 68 copycats, two loaded depot stacks and a smart chute filter with the cartridge component, plus six cannon mounts. Both servers saved and exited 0 with zero ERROR or FATAL entries. The validator rejected the uncorrected control, the vehicles-off control and a reloaded old sample lacking the original items. Staging rejected an existing directory, missing files and an incorrect hash.

The two fresh runs agreed on all 25 chunks at Y 48–159, including block properties. Compared with fullBaseI, only 30 air positions differed, all occupied by native Create Big Cannons parts on fresh generation. The west building sample was identical. No template was edited. Loading a disposable copy of fullBaseI with the dependencies (fullVehiclesOld) preserved every sampled block state and all 29 assignments. Already absent components were not regenerated. Do not expect this profile to repair missing content in old chunks.

Local evidence includes militaryIL.txt, militaryLM.txt and militaryIOld.txt plus fullVehiclesL, fullVehiclesM and fullVehiclesOld logs, scans and CSVs. Fresh samples completed in 16.394 and 18.922 seconds at 61.2% and 81.7% mean shared CPU with peak sampled JVM RSS of 1775 and 1622 MiB. Other jobs were active, so these timings do not establish a speedup.

A matching loopback spectator client (fullVClient) connected to a restart of a disposable fullVehiclesL copy (fullVView). At (1835.5, 77, 6912.5) the first two 100-tick samples still lacked the target chunk. Samples 300–600 saw the Create depot at (1836, 70, 6923). The server reported the cartridge stack with its power component. Vehicle rendering was visible in view-400.png. The client and server both exited 0 with no ERROR or FATAL entries. Optional mixin warnings remain. The join logged a 2077 ms server backlog under 93.8% mean shared CPU. The post-visit comparison retained all 29 loot assignments and both sampled areas, with 54 water-to-bubble-column changes elsewhere. See militaryLView.txt. This was a render and persistence test, not a driving, balance or production performance test.

## Arrival performance trial

Based on [f4f1caf](https://github.com/anjo7778/Afterfall/commit/f4f1cafd1e62689943bcbcc8e2c6e3e96ef5cbd1). This is an opt-in dedicated server experiment for a known arrival point. Keep it out of the default pack and use a disposable save. Preparation generates and saves terrain around the target. It leaves all city, vehicle and building settings in place. The original 25 full military chunks come from the unopened fullVehiclesL fixture. The surrounding area still needs generation. This tests a cold server restart and a new player arriving near a known base.

### Operator procedure

1. Build with `gradlew.bat -Palpha3Arrival jar` and use the classified `arrival-trial` JAR in place of the ordinary Afterfall JAR on the isolated server, or add `src/alpha3/java` to the trial development sources. Stage the seven mods from the extended profile below on both sides and keep the no-TaCZ overlay on the server. Do not install two Afterfall JARs.
2. For this fixture pass `-Dafterfall.prepareArrival=7211,1835,6912` to the **game JVM** before launch. Bind the trial to 127.0.0.1. The fields are numeric world seed, block X and block Z. An optional fourth field sets a radius from 1 through 7 chunks. The default of 4 matches the tested server view. The server must detect ZCT and the same seed. Without this property preparation is dormant. The normal build excludes it entirely.
3. Wait for `STAGE READY chunks=81` before connecting. The vanilla Done message is too early. The trial uses 9×9 non-forced, full-chunk region tickets ordered from the center outward. Each server tick checks resident chunks without waiting, allows up to two new requests and caps outstanding requests at eight. It skips dispatch after a gap over 100 ms. There is no synchronous forceload, player movement hook, chunk rewrite or change to the watchdog.
4. An early login or a 240-second preparation timeout releases requested tickets on the next available tick. Once ready, the server holds them for up to 300 seconds or until five seconds after the first login. Confirm `STAGE released 81 tickets (player handoff)`. It runs once per dedicated process. Remove the property and restart to opt out. This moves some work before login. It cannot bound a single tick already blocked by the engine, accelerate arbitrary travel or make admin searches safe under load.

Use [arrival-jvm.args](../tools/alpha3/arrival-jvm.args) only to repeat the generational ZGC runs on Java 21. Pass `@PATH/arrival-jvm.args` to each game JVM before its main class, without another collector selection. Allow memory headroom for both processes and compare against G1 on the same host. The file sets no heap, priority or global JVM defaults.

### Benchmark procedure

- Make separate copies of the unopened fixture for each run. Keep the server and client on loopback. Use the same heap, CPU allocation and priority across each pair. The measured runs used the development classpath, two active processors per game JVM, 3 GiB heap maximum each, Java Flight Recorder profile settings on both sides, server view 4 and simulation 5. Keep ZCT warmupRadius 2500 and generateVehicles true.
- In a throwaway source copy include [ArrivalFrames.java](../tools/alpha3/ArrivalFrames.java) beside FrameWindow for the development client only. Set `-Dafterfall.arrivalFrames=true` on that client. The observer stops this loopback client after three 15-second windows. Use a fresh client directory, 854×480, 30 FPS cap, VSync off, view 4 and simulation 5.
- In the server console use `gamerule spawnRadius 0`, `setworldspawn 1835 79 6912` and `defaultgamemode spectator` on the disposable copy. Launch the control client without server preparation, or launch after READY on the prepared server. On login use `tp @a 1835.5 77 6912.5 0 29`. After ten seconds run `data get block 1836 70 6923` and `tick query`, then repeat the tick query twenty seconds later. After the client exits, save, flush and stop.
- Run the commands below against stopped directories. Specify the tested radius after `--prepared`. Omit that pair for the control. Arrival time runs from the first connected client frame with a player and level to the first observed depot block. It excludes client startup and does not measure completion of all meshes. Over 50 ms counts individual frame intervals. The comparison reports **all** state changes, including normal water simulation.

```text
python tools/alpha3/arrival_report.py SERVER CLIENT --prepared 4 --simulated --reference fullVehiclesL/world
python tools/alpha3/compare.py fullVehiclesL/world SERVER/world --site military --states
```

### Wider vehicle coverage

The original five-mod profile covers the first base sample. Expanding preparation to radius 7 exposed seven missing item errors in fullPerfD. Four white symmetric sails, two throttle levers and a directional gearshift referenced the `simulated` namespace. Honey glue entities were also skipped. The smaller radius can still encounter that warning. Do not use radius as a workaround for missing content.

For the extended profile add `--simulated` to **both** vehicle_profile.py commands above. The first can use `--download` and the second can reuse the first directory's mods. This stages the five original files plus two SHA-512 checked releases from [simulated-mods.json](../tools/alpha3/simulated-mods.json). Install them consistently on server and client before generating the area.

- [Create Aeronautics 1.3.2](https://modrinth.com/mod/create-aeronautics/version/44pLdPGg) includes Create Simulated. The bundled component requires NeoForge ≥21.1.228, Create ≥6.0.10, Flywheel ≥1.0.6 and Sable 2.x. Flywheel 1.0.6 comes from the existing Create file. The 1.3.3 archive requires NeoForge ≥21.1.247, above this project's 21.1.235.
- [Sable 2.0.7](https://modrinth.com/mod/sable/version/vmXpTRHT) requires NeoForge ≥21.1.228. The two projects add gameplay and physics systems. Respect the Simulated Project License and Sable's PolyForm Shield 1.0.0 license. No binaries or redistribution clearance included.

Radius 7 in fullPerfG generated the same two outer chunks (106,431) and (116,424) as D. These were saved at initialize_light, one chunk beyond the full area. The `--prepared 7` check verifies seven specific redstone link positions, frequency slots, item IDs and counts. D failed all seven. G preserved all seven, had four saved honey glue entities in the regional scan and no skipped Simulated entities. Two Create andesite door block-entity warnings at the edge occurred in both D and G. No door patch or old-save repair attempted. The original 25-chunk comparison still requires full chunks.

### Measurements

These were sequential 45-second visits with shared host CPU sampled about every two seconds during the visit. Peak server RSS in MiB covers the entire run. The letter is the suffix of the local fullPerf directory. A and B used idle priority. D through I used below-normal priority with the same two-processor JVM limit. Client and server used the same collector per row.

| Run | Mods | GC | Prepared chunks / seconds | Host CPU | Depot seconds | FPS | Frames >50 ms | Worst ms | Server RSS |
| --- | ---: | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| A | 5 | G1 | none | 99.0% | 26.636 | 17.4 | 178/786 | 3588.8 | 1808 |
| E | 5 | G1 | none | 89.6% | 7.939 | 29.1 | 27/1312 | 324.3 | 1760 |
| F | 5 | ZGC | 81 / 11.179 | 62.5% | 1.049 | 29.6 | 4/1331 | 295.4 | 3045 |
| G | 7 | G1 | 225 / 21.217 | 78.8% | 0.959 | 26.9 | 66/1212 | 1215.7 | 1902 |
| H | 7 | G1 | none | 61.5% | 9.050 | 29.2 | 20/1315 | 241.3 | 1977 |
| I | 7 | ZGC | 81 / 9.404 | 67.2% | 0.489 | 29.4 | 7/1326 | 489.5 | 3226 |
| J | 7 | G1 | 81 / 9.708 | 47.9% | 0.547 | 29.4 | 5/1323 | 547.3 | 1957 |

B timed out at 240 seconds after issuing 54 of 225 tickets. All 54 were released. The host was repeatedly saturated, the idle-priority JVM received little CPU time and a 44.4-second backlog was logged. A thread snapshot after the backlog showed a worker waiting on a storage check. It cannot establish what blocked the earlier tick. D took 57.856 seconds to prepare 225 chunks but failed the item checks and is excluded. The timeout and watchdog remain enabled.

A had two backlog warnings. Its flight recording showed active generation workers, the ZCT sampler and concurrent warmup. Server GC pauses during the visit totaled 2.79 seconds with a 1.57-second maximum. The client had only one 106 ms GC pause. The 3.59-second frame therefore remains unexplained by client GC alone. Likewise G had a 2.27-second login backlog despite fast depot delivery. Its longest client GC pause was 147 ms. The worst frame reached 1.22 seconds. Client execution samples include biome lookups and texture work. They do not identify the cause of a long wait.

In the extended profile H and I both had zero backlog warnings. I's longest gap between preparation ticks was 897 ms. H's three frame p99 measurements were 155.7, 47.4 and 42.8 ms. I's were 54.0, 39.8 and 40.3 ms. All seven intervals over 50 ms in I occurred in the first window. The worst one coincided with initial depot delivery and was longer than H's worst. Server and client peak GC pauses fell from 139.7 and 129.5 ms in H to under 0.02 ms each in I, with no logged allocation stall. I used 1249 MiB more peak server RSS.

J repeated the same 81-chunk preparation with the default G1 collector. Its longest preparation tick gap was 998 ms. There were no backlog warnings, and its three client frame p99s were 58.3, 38.5 and 39.0 ms. All five slow frames occurred in the first window. The worst coincided with first depot receipt, while the largest recorded client GC pause was 19.7 ms. Server tick p99 in the three 100-tick queries during and just after the visit was 41.2, 11.4 and 93.9 ms. This is partial mitigation. There is still a visible initial hitch and occasional long server ticks.

For a known arrival point, start further testing with the extended profile, radius 4 and G1. It had comparable arrival time to ZGC with lower memory use. H to J moved about ten seconds of work before login, reduced the wait for the target block and improved frame p99. Preparation adds startup work and does not demonstrate a shorter total start-to-play time. J ran under lighter load. These single visits cannot establish a production speedup or a universal collector choice.

Across all seven measured visits, the post-stop scan preserved all 29 loot positions, IDs and seeds, both sampled areas including all 13,248 vehicle-area states, 68 plated copycats, two loaded depots, one chute filter and six mounts. The only changed states in the original 25 chunks were 54 water blocks becoming bubble columns in every run. All seven visits saved, shut down and exited normally on both sides. E and F still skipped four glue entities each. G through J used the extended profile with zero skipped Simulated entities or game errors.

### Verification and remaining work

- Classified and default JARs built offline in sequence. Only the classified JAR contains ArrivalPreparation. Neither includes ArrivalFrames. The ordinary test task reran with all 20 tests passing. These test results cover the default code. The game visits used the development classpath. The previous [branch CI](https://github.com/anjo7778/Afterfall/actions/runs/51939316046) passed at f4f1caf. PR #6 remains open at ebf4c2d.
- The report rejected a missing or expired handoff, the wrong radius, missing cartridge, missing depot, partial frame windows, wrong observer mode, missing save and game errors. The extended profile rejected missing add-ons and an existing destination. The earlier fullVehiclesL and fullVehiclesM state comparison still matched 25/25.
- Local evidence includes the fullPerf server and matching Client directories with perf.jfr, perf-gc.log and game logs, the per-run sampler CSVs, arrival-comparison.txt, linksG.txt and militaryfullPerf reports. Build logs are arrival-trial.txt, arrival-regular.txt and arrival-tests.txt. No running trial processes are needed.
- Keep release gates open. Repeat the H, I and J cases under controlled load and trace the initial client frame, including first chunk rendering and upload. Test ordinary traversal into fresh terrain, a larger city and multiplayer separately. This experiment leaves the global generation cost, extreme shared-load stalls and admin command watchdog cases unresolved.

## Controlled arrival profiling

Continued from [371d8f2](https://github.com/anjo7778/Afterfall/commit/371d8f2925f6ee11c3741e8ecae30aeff1b840f5). [CI 51944357967](https://github.com/anjo7778/Afterfall/actions/runs/51944357967) passed. At review main was 0ee9e79, PR #6 was open at 9dc460f, and the Phase 2, 4 and 5 heads were f5ba883, dcb6c60 and 120fd46. The trial remains on its own original baseline. No other phase code was imported.

### Reproduce a pair

1. Follow the seven-mod procedure above. Use the same Java 21.0.12 development classpath for both, including [ArrivalTraffic.java](../tools/alpha3/ArrivalTraffic.java) in the throwaway server main classes alongside ArrivalPreparation, and [ArrivalFrames.java](../tools/alpha3/ArrivalFrames.java) on the client beside FrameWindow. Keep the tools out of shipped JARs. Use two fresh copies of fullVehiclesL, separate loopback ports and fresh client directories named by appending Client to each server directory. Do not change the dependencies of a world in use.
2. Set `-Dafterfall.arrivalFrames=true` on **both** JVMs and use the same `-XX:ActiveProcessorCount=2 -Xmx3G -XX:+UseG1GC -Xlog:gc:file=perf-gc.log:time,uptime -XX:StartFlightRecording=filename=perf.jfr,settings=profile,maxsize=100m,dumponexit=true` arguments, below-normal process priority and separate working directories. Give only the prepared server `-Dafterfall.prepareArrival=7211,1835,6912`. Use identical flags, game settings and console actions otherwise. Wait 18 seconds from detecting Done before starting each client and require READY in the prepared case. Keep the observer's spectator position and 45-second duration unchanged.
3. Run in sequence with no other active game at launch. The worker checked eight one-second host CPU samples before each launch, requiring mean ≤30% and peak ≤50%. It fingerprinted the starting world excluding session.lock and recorded the planned JVM profile, artifact hash and seven JAR digests in arrival.json. A one-second psutil sampler wrote epoch,cpu rows to load.csv. [arrival_record.py](../tools/alpha3/arrival_record.py) reproduces these files for manual runs. Start it before the server in a separate shell with Python 3.12, psutil, nbtlib and NumPy. It writes only to a fresh trial root and stops after the save marker or 900 samples. Check the game processes separately.
4. After stopping both sides run the remaining checks below. Use the same machine time zone and English game timestamps. Replace SERVER and TRIAL_JAR for each recording, PREP and COLD with the prepared and unprepared server directories. Run the state comparison above for each world too.

```text
python tools/alpha3/arrival_record.py SERVER TRIAL_JAR
python -m unittest discover -s tools/alpha3 -p test_arrival_pair.py
python tools/alpha3/arrival_pair.py fullVehiclesL/world PREP COLD
java tools/alpha3/ArrivalSamples.java PREP PREPClient COLD COLDClient
```

The pair check requires matching manifests, G1, two advertised processors, 3 GiB heap cap per game, seven matching JAR digests, original vehicle data and seed, matching display and distance settings, full frame and traffic records and successful handoff only in the prepared case. Check the actual JVM flags in the flight recordings with ArrivalSamples. During the first 15 seconds and whole visit, mean CPU must be ≤65% and the two runs within eight percentage points in each window. Preparation also requires ≤65% mean CPU. This is an experimental acceptance rule chosen before running the comparisons. Host CPU includes the games and other work. Matching means cannot rule out momentary contention.

The client records post-to-post intervals for 60 frames and writes the trace after timing the last window. Pre, sky, solid and end are microseconds from the previous frame's end to the corresponding NeoForge event. A missing stage is −1. The loads field counts client chunk load events on the game thread. The server records sends per tick and peak elapsed gap for 100 ticks from login. The first gap includes the partial tick from login. These events measure different stages and cannot be paired one for one. JFR uses the logged start timestamp to approximate the first, busiest by loads and longest traced intervals. Execution samples are sparse and do not measure GPU time.

### Matched comparison

The unprepared fullPerfM and prepared fullPerfN cases passed the same-fixture and load checks. Both had seven verified mods and identical manifests. The preflight means were 24.8% and 25.0%. Ports 53753 and 62808 were ephemeral and not shared. Both games on each run exited 0. No backlog warnings, missing Simulated entities, ERROR or FATAL entries were observed.

| Metric | M, no preparation | N, radius 4 |
| --- | ---: | ---: |
| Host CPU first 15 seconds / whole visit | 56.8% / 48.9% | 61.6% / 47.2% |
| Preparation before login | none | 8.781 s, peak gap 818 ms at 48.4% CPU |
| First 100 ticks after login, peak gap | 1,137.3 ms | 145.7 ms |
| Sends in first 100 ticks | 6 | 65 |
| Depot observed | 7.294 s | 0.534 s |
| First frame interval | 144.1 ms | 196.3 ms |
| Three frame p99s in ms | 49.2 / 41.5 / 38.0 | 99.8 / 38.4 / 37.5 |
| Frames over 50 ms | 6 of 1,337 | 8 of 1,324 |
| Worst frame | 170.7 ms | 338.3 ms |

N moved work before login and delivered terrain earlier. Its worst client interval was frame 2 with 30 client chunk load events. Of 338 ms, 267 ms elapsed before the pre-render event and another 44 ms by the solid marker. JFR samples included chunk packet handling and light updates. M's worst interval was frame 46 with no new load events. No recorded client GC pause overlapped either worst interval. The earlier H/J suggestion of improved first-window frame p99 did not repeat. Treat preparation as a server-side tradeoff. It does not solve the client hitch or prove lower total wait.

All four K–N trials preserved the original 29 loot locations, IDs and seeds and both structure samples including the 13,248 vehicle-area states. The same 54 water-to-bubble-column differences remained elsewhere. Actual CPU, heap and G1 flags were checked from the M and N flight recordings. Local worker evidence includes matchedNM.txt, arrivalFlightNM.txt, statesKLM.txt, statesN.txt and the rejected matchedKM.txt. Server and client recordings, logs, arrival.json and load.csv remain outside Git.

### Rejected experiments and limitations

- The ordinary prepared fullPerfK trial delivered the depot in 521 ms. Its first two intervals were 218 and 304 ms with zero and 19 client load events respectively. Frame 14 took 460 ms with zero loads, including 366 ms between the solid and end markers. There was no recorded GC pause overlapping those three intervals. JFR samples in frame 14 were in rendering. Samples in frame 2 included packet and lighting work. This does not identify a slow model or prove a GPU stall. K reached 69.7% mean host CPU over the initial window. The comparison rejected it as busy.
- The default chunk sender starts with a quota of nine, but K's first nonzero server tick sent only one chunk. The local fullPerfL experiment reduced the initial quota to one. It still sent one. The first client frame included 35 chunk load events and took 340 ms. The two counters describe different stages. No evidence justifies that change. The temporary access transformer and quota code are excluded from this branch. The measured server development classpath in K through N contained that experiment, activated only in L. The pair check rejects a changed quota.
- A separate test pair used the same temporary build on each side, with a 32-tick pacing experiment active in fullPerfO and inactive in fullPerfP. It met the load rule. O and P averaged 39.5% and 41.1% CPU overall, 53.9% and 49.1% in the first window and 41.0% and 47.3% during preparation. O sent at most one chunk per tick through tick 32 and nine immediately afterwards. P peaked at six in that initial span. O's busiest traced frame had 18 load events versus P's 30. Nevertheless O's worst interval was 306.2 ms versus 279.0 ms in P, first-window p99 was 78.7 versus 60.0 ms and there were nine versus six intervals over 50 ms. P's worst frame overlapped 108.7 ms of GC. The timing does not support a pacing change. Both runs preserved the same state and loot checks as K�N. See paceOP.txt and statesOP.txt. This experiment remains local and the general comparison rejects both kinds of quota intervention.
- The 60-frame trace covers only the initial part of the visit. Use the three complete frame windows for longer stalls. Server timing covers post-tick gaps, not specific method durations. These measurements do not establish a budget for moving clients, larger cities or a live server.

Four offline regression tests passed, covering trace consistency, CPU sample gaps, busy and mismatched comparisons, and fresh recording safeguards. All six trials shut down. No probes, quota changes or third-party files were added to the released mod. Keep release gates open. Next isolate first-use lighting and rendering with finer render-stage markers and repeated cold clients. Retain the ordinary generator and compare traversal separately.
