# Cross-project reuse audit

**Status:** first inspection, 2026-12-25.  
**Rule:** a row is not reusable until the source was opened and the license allows the intended use. Public pages and metadata are not code reuse approval. No time-saved number below is a build estimate for copying code.

Afterfall uses GPL-3.0-only under LICENSE and declares it in NeoForge metadata. Check each dependency separately.

## What this session could open

| Source | Access | Used for |
| --- | --- | --- |
| `anjo7778/Afterfall` | Yes. Public, push access. | Scaffold, pull requests, and `phase0/foundation`. |
| `feature/neoforge-1.21.1` | Yes. Commit `4ac9dcc` on GitHub. | Pushed migration. Do not recreate it. |
| `anjo7778/ColonyAutopilot-main` | Yes. Private. Root and `phase6/` listing. | Autopilot identity and license. |
| `anjo7778/ColonyOverhaul` | Yes. Private. `gradle.properties` and `AUTOPILOT_INTEGRATION.md`. | How Overhaul talks to Autopilot. |
| `anjo7778/Hunters-and-Gates` | Yes. Public README and `manifest.json`. | Pack target and combat/society scope. Not a line audit. |
| `anjo7778/Hunters-and-Gates-Testing` | Yes. Private. README only. | Separate testing checkout. Not a design source. |
| `anjo7778/sao-mod` | Yes. Public `gradle.properties`. | Proof this account already builds a 1.21.1 NeoForge mod. Gameplay was not reviewed. |
| `Back-wards/ColonyAutopilot` | Public README only. | Upstream identity and GPL-3.0 statement. |
| Kingdoms & Crowns | No repository under `anjo7778`. | Not inspected. |
| CurseForge or Modrinth binaries | Pages only, where named. | Not source, not an Afterfall test. |

## Planned external integrations

Afterfall will connect to four separately installed mods through supported APIs, events, configuration or data packs. These choices set the integration priorities. All four remain unpinned. This decision grants no permission to copy source, assets or JARs.

| Phase and mod | Evidence so far | Next integration check |
| --- | --- | --- |
| Alpha 1 · Zombie Awareness | [Both installed server versions](#installed-server-comparison-on-december-26) rejected a client class with Zombie Awareness present. Keep [PR #7](https://github.com/anjo7778/Afterfall/pull/7) isolated. | The single-noise comparison below passed. Resolve the dedicated error, then compare live client pursuit, larger hordes and tick cost. |
| Alpha 2 · Create | The roadmap targets Create 6.0.10 for testing. The shelter pipeline still needs validation. | Test a pump, tank and production line. Interrupt power, block an output and reload. Verify stock, fluid volume and purity across transfers. |
| Alpha 5 · Point Blank | The audit lists Vic’s Point Blank and the Jelly continuation. The exact project and build remain open. | Confirm the provider and supported hooks. Test attachments, animations, magazine state, NPC resupply and a single gunshot near zombies. Check that only one hearing system responds. |
| Alpha 5 · Immersive Vehicles | The vehicle mod and official content pack have separate listings. Neither has passed an Afterfall driving test. | Verify the loader and content pack separately. Drive a civilian and a military vehicle, refuel and repair them, then check fuel and cargo after a dedicated restart. |

Before adding a version to the pack, record the exact project, file, hash, dependencies and distribution terms for each mod and content pack. Test each integration alone and then together on the target NeoForge client and dedicated server. Record startup, save and reload behavior, performance and any unsupported features. Keep the [roadmap](ROADMAP.md) and pack manifest aligned with the results.

## Colony Autopilot reuse decision

Afterfall adopts [GPL-3.0-only](../LICENSE). Direct reuse and adaptation of GPLv3-compatible Colony Autopilot code is approved. Before each import, verify the exact revision, file licenses and dependencies. Record upstream URL, commit and file paths, preserve copyright and license notices, and mark modifications with dates. Include required notices and corresponding source with distributed builds. This decision covers Colony Autopilot only. It adds no runtime dependency and imports no code.

**Attribution:** The original Autopilot headers credit Backwards. Preserve those headers when adapting code. ColonyOverhaul remains a separate review.

## Candidate record

### Original Colony Autopilot

- **Source:** upstream [Back-wards/ColonyAutopilot](https://github.com/Back-wards/ColonyAutopilot), GPL-3.0. Public pages describe a MineColonies addon for Minecraft 1.21.1 NeoForge: it places and upgrades huts, hires and equips citizens, runs research, and handles repairs and defense. Dependencies named upstream include MineColonies, Structurize, BlockUI, and Domum Ornamentum.
- **Local copy:** private `anjo7778/ColonyAutopilot-main`, default-branch commit `9ff0b340bd921ec7cdbb71cd3f084e4f4d01d20c`. Root `gradle.properties` says `mod_id=colonyautopilot`, `mod_group_id=com.backwards.colonyautopilot`, `mod_version=1.3.3`, Minecraft 1.21.1, NeoForge 21.1.235, MineColonies `1.1.1368-1.21.1`. `LICENSE` and `NOTICE.md` say GPL-3.0.
- **Later local snapshot:** `phase6/` in that same repository. ColonyOverhaul points at `../phase6` and at runtime `colonyautopilot-1.3.22-handoff-a5.jar`. The Java package cited there is still `com.backwards.colonyautopilot`. `phase6/` contains planning docs (`CONSTRUCTION.md`, `PHASE_6_ROADMAP.md`, `GROWTH_PROFILES.md`) and the same GPL `LICENSE` blob as the root.
- **Not claimed:** this was not diffed against upstream 1.3.3, 1.4.1, or public `main`. It is not a separate original mod. Do not describe it as the user's custom Autopilot.
- **Function worth studying:** guided placement, build order, staffing, and builder limits. Afterfall's Alpha 4 is guided, not the upstream "place a town hall and leave" design.
- **Integration difficulty:** high. It requires MineColonies's citizen, blueprint, and research model.
- **Reuse decision:** Apply the Colony Autopilot reuse decision above.

### ColonyOverhaul

- **Source:** private `anjo7778/ColonyOverhaul`, commit `765615ca707b3061bcb308608048742c54cb9336`.
- **Version:** `mod_id=colonyoverhaul`, `mod_version=0.5.34-neoforge-compat-dev`, Minecraft 1.21.1, NeoForge 21.1.259, MineColonies `1.1.1403-1.21.1`.
- **Autopilot dependency:** `autopilot_version=1.3.22-handoff-a5`, `autopilot_sdk_version=1.5.0`. `AUTOPILOT_INTEGRATION.md` says Autopilot stays read-only and Overhaul registers an `AddonApi` provider.
- **License:** root `LICENSE` is the GPL-3.0 text (same blob as Colony Autopilot).
- **Inspected:** the integration document, not the worker AI or construction implementation.
- **Reuse decision:** useful as a record of API boundaries and known planner bugs (the Residence block-id mismatch and builder-cap behavior described in that file). Not approved to copy. A generic per-citizen availability hook is documented there as still missing.

### Hunters & Gates

- **Source:** public `anjo7778/Hunters-and-Gates`, README at commit `65fd35aeec8200cf58aff5d9ad180e502e28e757`.
- **Platform:** Minecraft 1.21.1, NeoForge 21.1.259, Java 21. The repository is a pack manifest, overrides, and a first-party addon. Third-party JARs are not committed.
- **What the README actually describes:** hunter society, careers, organizations, native combat, tournaments, and a large supernatural power catalogue. `manifest.json` on that commit says pack `0.6.0-alpha.4` and lists CurseForge project ids, including 269024 and others. Those ids were not resolved to names in this pass.
- **Reuse decision:** not a settlement planner. Combat and organization ideas need a separate pass that excludes supernatural systems. No code was marked reusable. Difficulty and time saved are unknown.

### Kingdoms & Crowns

- **Source:** user confirmed C&K has **not been coded yet**. A roadmap document may be used for design reference only.
- **Reuse decision:** exclude from code-reuse and development-time-savings estimates; do not search for a nonexistent implementation.

### sao-mod

- **Source:** public `anjo7778/sao-mod`. `gradle.properties` pins Minecraft 1.21.1, NeoForge 21.1.268, Java-capable ModDevGradle settings, `mod_license=All Rights Reserved`, `mod_id=sao`.
- **Reuse decision:** a build-setup reference only if the Afterfall migration has not already chosen a NeoForge version. Do not import SAO gameplay. The Afterfall migration has pinned 21.1.235, and that wins over this pin.

### Third-party mods named as candidates

None of these were installed or launched for Afterfall. A public file for 1.21.1 NeoForge only means "worth a Phase 0 pin," not "compatible."

| Candidate | What was checked | License and fit | Decision |
| --- | --- | --- | --- |
| Create | Public pack reports place Create 6 on NeoForge 1.21.1. Source not opened. | License not re-read this session. Possible manufacturing and power layer for Alpha 2. | Planned for Alpha 2. Validate the shelter pipeline before pinning. |
| Immersive Vehicles / MTS official pack | A public 1.21.1 NeoForge content-pack file exists (pack page dated 2026). | Content-pack license not inspected. Possible Alpha 5 vehicles. | Planned for Alpha 5. Verify the content pack separately. |
| The Lost Cities | Project page lists Minecraft 1.21.1. | License not re-read. Possible Alpha 3 city base. | Not selected. Must be tested with the chosen weapon and vehicle mods. |
| Vic's Point Blank | Named by public 1.21.1 NeoForge weapon packs. | License and API not inspected. Possible Alpha 5 firearms. | Point Blank is planned for Alpha 5. The exact distribution remains open. TaCZ was a 1.20.1 assumption and is not carried forward. |
| MineColonies | Required by both Autopilot snapshots above, on 1.21.1. | GPL-3.0 ecosystem. Medieval colony model, not a modern outbreak. | Do not take as a hard dependency unless Alpha 4 is redesigned around it. |

## Checklist for the next audit pass

Copy one block per mod that Phase 0 actually pins.

- [ ] Repository or CurseForge/Modrinth id, file id, and hash.
- [ ] Minecraft version, NeoForge build, and Java version match the pushed Afterfall migration.
- [ ] License name and whether Afterfall may depend on it, wrap it, or copy nothing.
- [ ] Required dependencies, with the same version check.
- [ ] Dedicated server launch and development-client launch, with the log path.
- [ ] Which Afterfall alpha it is supposed to cover, and which Afterfall code it makes unnecessary.
- [ ] Save/reload result, or "not gameplay-tested."
- [ ] FPS, TPS, and memory note, or "not measured."

## Access gaps

- Kingdoms & Crowns. The user said it has not been coded. No repository exists under `anjo7778`.
- Full source review of Hunters & Gates combat, ColonyOverhaul workers, and `phase6` Autopilot planning classes.
- Any closed-source mod whose source is not in one of the repositories above.

## Follow-up source inspection (2026-12-25)

This extends the initial metadata/documentation review; **no code has been integrated or tested**.

| Inspected source file | Verified finding | Afterfall implication |
| --- | --- | --- |
| [Autopilot GrowthPlanLoader](https://github.com/anjo7778/ColonyAutopilot-main/blob/main/src/main/java/com/backwards/colonyautopilot/GrowthPlanLoader.java) | Reads/writes a JSON sequence of growth steps; resolves MineColonies huts | Adopt a data-driven settlement guide contract; class itself remains MineColonies-coupled |
| [Autopilot GrowthDirector](https://github.com/anjo7778/ColonyAutopilot-main/blob/main/src/main/java/com/backwards/colonyautopilot/GrowthDirector.java) | Imports MineColonies/Structurize APIs and coordinates colony construction | Not a safe drop-in for a custom Afterfall NPC system |
| [Autopilot SiteSelector](https://github.com/anjo7778/ColonyAutopilot-main/blob/main/src/main/java/com/backwards/colonyautopilot/SiteSelector.java) | Uses colony building state and terrain constraints for placement | Translate placement requirements into a standalone prototype rather than copying the large class |
| [ColonyOverhaul CitizenNeeds](https://github.com/anjo7778/ColonyOverhaul/blob/main/src/main/java/dev/colonyoverhaul/civilian/CitizenNeeds.java) | Reads MineColonies citizen happiness, beds and job data | Not a standalone survivor-needs engine; useful behavioral reference |
| [Hunters & Gates FormationCombatBudget](https://github.com/anjo7778/Hunters-and-Gates/blob/main/addon/src/main/java/com/huntersandgates/formation/FormationCombatBudget.java) | Per-entity time-based reaction/hit throttling | Small candidate for an independent combat scheduling prototype; verify lifecycle cleanup and multiplayer behavior |
| [Hunters & Gates LostCitiesIntegration](https://github.com/anjo7778/Hunters-and-Gates/blob/main/addon/src/main/java/com/huntersandgates/worldgen/lostcities/LostCitiesIntegration.java) | Guards optional native integration with supported-runtime and readiness checks | Reuse the integration pattern, not the specific profile implementation |

**Architecture recommendation:** Separate `SettlementNeeds`, `DevelopmentGuide`, `BlueprintPlacement`, `ConstructionExecutor` and `SettlementPersistence` interfaces. Prototype one data-driven shelter plan first. Decide whether MineColonies is a runtime dependency **before** porting any worker/construction code.

**License gate:** The original Autopilot source headers identify Backwards as author and GPL-3.0 as the license. ColonyOverhaul also carries GPL-3.0. The scaffold originally used All Rights Reserved. The project now uses GPL-3.0-only. Verify provenance and retain applicable notices before reuse. Studying their documented behavior and independently implementing functionality remains a separate option.

**Completion statement:** The source review and the candidate decisions are written. None of those candidates is pinned. The migration is commit `4ac9dcc`. `phase0/foundation` has a clean GitHub Actions build, a passing game test, and an idle dedicated-server sample of 20.06 TPS and 692732 kB RSS. The Windows development client has since launched with Afterfall alone. See [PHASE0.md](PHASE0.md).

## Phase 6 Autopilot deeper audit (2026-12-25)

The `phase6/` snapshot has **more relevant functionality than the root 1.3.3 snapshot**. Its [growth profiles specification](https://github.com/anjo7778/ColonyAutopilot-main/blob/main/phase6/GROWTH_PROFILES.md), [construction specification](https://github.com/anjo7778/ColonyAutopilot-main/blob/main/phase6/CONSTRUCTION.md), and selected Java/test files were inspected. These are **source/document claims and test definitions**, not tests executed for Afterfall.

- **Configurable planning:** growth profiles support `default`, `extend`, `combine`, `customize` and `replace`; objectives have priorities, limits, exclusions and style preferences. Afterfall should use an independent versioned JSON schema for its building guide, not native hut identifiers.
- **Compatibility and fallback:** the loader preserves intentionally empty plans and falls back to legacy plans if selected replacements become unavailable. Preserve these semantics to avoid unwanted building after reload or removing a datapack.
- **Dependencies:** `phase6/DependencyResolver.java` uses generic node/action types, AND-of-OR requirement groups, explicit DONE/IN_PROGRESS/ACTION/WAIT/BLOCKED outcomes, and bounded traversal (depth 48, visits 512). This is a candidate for a small, isolated port under the reuse decision above.
- **Construction safety:** the Phase 6 construction design retains MineColonies as authoritative for work orders, builder assignments, materials, and completion. It describes exclusive site claims, overlapping footprint checks, stale claim cleanup after reload, and builder recovery. Afterfall would need its own construction executor if MineColonies is not selected.
- **Tests exist:** `phase6/src/test/java/com/backwards/colonyautopilot/GrowthProfilesTest.java` tests plan precedence, preservation of empty plans, merge behavior and profile fallbacks. Test existence does not prove a passing run here.

### Narrow Phase 0 prototype proposal (not implemented)

1. Specify Afterfall-native JSON growth profiles: `id`, `stage`, `priority`, `requirements`, `blueprint`, `targetCount`, `resourceBudget`.
2. Write a small independent dependency evaluator with bounded traversal, cycle detection, and explicit waiting/blocking reasons; add pure Java unit tests for cycles, missing resources, duplicate goals and fallback behavior.
3. Implement a dry-run placement validator that checks claimed land, bounding boxes, entrances and terrain without placing blocks.
4. Only after choosing a construction backend, implement a single shelter blueprint with real material consumption, worker reservation and save/reload recovery.

**Decision:** Recommend a *data-driven guide + small independent planner* as the first Afterfall-native architecture. Keep the option to use MineColonies as a separately evaluated integration. Measure the first port before estimating time saved.

## Candidate lock evidence from Hunters & Gates (2026-12-25)

The [Hunters & Gates `pack.lock.json`](https://github.com/anjo7778/Hunters-and-Gates/blob/main/pack.lock.json) is a concrete **reference manifest**, not an Afterfall modpack or compatibility test. It declares Minecraft 1.21.1 / NeoForge 21.1.259 and provides these historical exact file records:

| Candidate | CurseForge project/file ID | File | SHA-256 in source lock | Interpretation |
| --- | --- | --- | --- | --- |
| The Lost Cities | 269024 / 9730707 | `lostcities-1.21-8.4.8.jar` | `b7de5c873f1b78612c862a711a3ce19c44d057bf9da4b81b5506c84fbe627b5b` | **Reference candidate** for city generation; needs dependency and Afterfall integration testing |
| GeckoLib | 388172 / 9843659 | `geckolib-neoforge-1.21.1-4.9.5.jar` | `a2d5340c5977a5fbfc74df12f6b43f9ed8f13960310b38863b87836775e3a6ca` | **Reference candidate** for animated entities/equipment; include only if actually needed |

These hashes are **copied from a source-controlled manifest, not recomputed from downloaded JARs**. Neither entry is approved or pinned for Afterfall yet. The manifest also includes supernatural and food mods that should **not** be imported merely because they share the Minecraft version. Afterfall's pushed migration pins NeoForge **21.1.235**. This lock pins **21.1.259**. A file that loads on 21.1.259 is not evidence that it loads on 21.1.235.

### Practical next test sequence

1. Afterfall alone is done. `phase0/foundation` at `13e95b0` builds on GitHub Actions run 51849069156 (`BUILD SUCCESSFUL in 3m 3s`, Java 21) and a headless dedicated server reached `Done (17.890s)!`. The Windows development client launched on 2026-12-25 with Afterfall alone.
2. Do not install Lost Cities until one file is chosen and launched with Afterfall. The only Lost Cities file with a hash in a repository opened here is the Hunters lock's 8.4.8 file, and that lock uses a newer NeoForge build.
3. Add GeckoLib only if an approved Afterfall animation or entity dependency needs it.
4. Add further mods **one at a time**. Do not import the Hunters & Gates lock.
5. Produce an Afterfall lock file only after each selected binary's file ID, hash, license, and test status are confirmed.

**No candidate mod was pinned in this step.**

## Public candidate check (2026-12-25)

These rows are public listings opened on 2026-12-25. No JAR was downloaded. No hash was recomputed. None was launched with Afterfall. A listing is not a pin.

| Candidate | What was opened | License actually seen | Afterfall alpha | Decision |
| --- | --- | --- | --- | --- |
| Afterfall | `phase0/foundation` `13e95b0`. Actions run 51849069156. Headless server `Done (17.890s)!`. | All Rights Reserved at that commit. Now GPL-3.0-only. | The integration mod | Required. Already in the tree. |
| NeoForge | 21.1.235, the version that built and served. | LGPL 2.1, from the published POM, recorded on `phase0/foundation`. Not re-read this pass. | Loader | Required. Depend only. |
| Create | Modrinth NeoForge 1.21.1 list: newest entry `6.0.10+mc1.21.1`, shown as 8 months old. CurseForge file `create-1.21.1-6.0.10.jar`, file 7963363, project 328085, uploaded 2026-04-21, release, NeoForge, Minecraft 1.21.1. | Modrinth says "Create Mod License". The license text was not opened. No NeoForge build number was stated on the versions page. | Alpha 2, if it covers power and manufacturing | Not pinned. |
| The Lost Cities | CurseForge all-files list shows release `LostCities - 1.21-8.4.12`, 1.47 MB, Minecraft 1.21.1, dated "5 days ago" on that page. File id and hash were not on the listing. Upstream [LICENSE](https://github.com/McJtyMods/LostCities/blob/master/LICENSE) on `master` is MIT, copyright 2017. | MIT was read from the repository license page, not from a 1.21.1 jar. | Alpha 3 city generation | Not pinned. The hashed reference remains Hunters file 9730707 (`lostcities-1.21-8.4.8.jar`), which was locked for NeoForge 21.1.259. |
| Point Blank: Jelly | CurseForge file `pointblank-neoforge-1.21.1-2.1.0.jar`, file 6949290, project 1239440, uploaded 2025-08-31, release, NeoForge, Minecraft 1.21.1. The page describes it as a continuation of Vic's Point Blank. | License text was not opened. A forum file list mentions 2.2.0, but that page was not a CurseForge file id, so it is not a candidate. | Alpha 5 firearms | Not pinned. TaCZ stays a retired 1.20.1 assumption. |
| Immersive Vehicles | Modrinth `immersive-vehicles`: newest 1.21.1 NeoForge release shown as version `25.0.0`, "9d ago". Older CurseForge file `Immersive Vehicles-1.21.1-24.0.0.jar`, file 7926606, project 286703, uploaded 2026-04-14. Official content pack on Modrinth: version `30`, 1.21.1 NeoForge, "8d ago". CurseForge also has `MTS Official Pack-1.21.1-V29.jar`, file 7933734, uploaded 2026-04-16. | Modrinth says ARR for both the loader mod and the content pack. | Alpha 5 player-driven vehicles | Not pinned. Do not copy the content pack. |
| GeckoLib | No new page. The Hunters lock row above is unchanged. | Not re-read. | Only if an approved model needs it | Not pinned. |

Create, Lost Cities, Point Blank, and Immersive Vehicles did not publish a minimum NeoForge build on the pages opened here. Matching "1.21.1" and "NeoForge" is not the same as matching 21.1.235.

## Lost Cities server load (2026-12-25)

The Hunters lock file was downloaded and checked. It was not committed.

| Check | Result |
| --- | --- |
| File | `lostcities-1.21-8.4.8.jar`, CurseForge file 9730707 |
| SHA-256 | `b7de5c873f1b78612c862a711a3ce19c44d057bf9da4b81b5506c84fbe627b5b`, matches the Hunters lock |
| Dependency in that jar | NeoForge `[21.0,)`. That range includes 21.1.235. |
| License string in that jar | `MIT License https://github.com/McJtyMods/LostCities/blob/1.21_neo/LICENSE` |
| Placed in | `run/server/mods`, which is gitignored |

Two headless `runServer` launches on `phase0/foundation`:

1. Empty `selectedProfile`. Existing world. Mod list included `LostCities 1.21-8.4.8 (lostcities)` and `Afterfall 0.1.0-SNAPSHOT`. Server logged `Done (14.511s)!`. This only proves the mod loaded.
2. `selectedProfile = "default"`, new level `lostcities-smoke`, sapling growth turned off for this run. Server logged `Preparing level "lostcities-smoke"` and `Done (33.433s)!`. The spawn area, 841 chunks, contained ordinary terrain. The default profile's `cityChance` is `0.01`, so that was not a city test.
3. The save's `LostCityHighwayData.dat` listed 117 overworld highway hubs. The nearest was chunk `82, -74`. Forceloading the blocks `1280 -1216` through `1359 -1137` wrote `region/r.2.-3.mca` (81 chunks). Those chunks contain building blocks that are not a mineshaft or stronghold: `minecraft:iron_bars` in 342 palette entries, `minecraft:glass_pane` in 51, `minecraft:quartz_block`, `minecraft:smooth_quartz`, `minecraft:cyan_terracotta`, stained glass, and `minecraft:bookshelf`.

City generation on the dedicated server is verified for that hub. It is still not pinned. The client was not launched with Lost Cities, spawn was not a city, and FPS, TPS, and memory were not measured with it. The JAR stays out of git.

## Alpha 1 screening — 2026-12-25

These are candidates for NeoForge 1.21.1. All remain unpinned. The isolated server trial below supersedes the initial public listing for Zombie Awareness. No third-party JARs were added to git.

| Area | Candidate and file | Decision and next test |
| --- | --- | --- |
| Zombies | [Zombie Awareness 1.13.2](https://www.curseforge.com/minecraft/mc-mods/zombie-awareness/files/5731744) | Isolated load trial passed with a distribution warning. Verify actual sound and tracking before writing AI. Compare noise pursuit and idle TPS with baseline. Check skeleton behavior and required libraries. |
| Player needs | [Thirst Was Taken 2.1.5](https://www.curseforge.com/minecraft/mc-mods/thirst-was-taken/files/7017923) | Keep vanilla hunger. Compare thirst with its successor Thirst Was Reclaimed before choosing. Check drinking, HUD, saves and Create water. See the later comparison for the vanilla fatigue preview and optional hydration reporting. |
| Infection | [Contagion 1.4.3](https://www.curseforge.com/minecraft/mc-mods/contagion/files/5997223) | Evaluate infection, treatment options, death and reload behavior before implementing an alternative. |
| Scavenging | [Lootr 1.11.38.126](https://www.curseforge.com/minecraft/mc-mods/lootr/files/8927571) | Skip per-player loot for shared finite supplies. Start with vanilla loot tables and test depleted containers after chunk unload and reload. The preview covers cloth salvage only. |

Before pinning, verify licenses, dependencies and hashes, then test each exact file on the client and dedicated server separately and together. None of these listings establishes support for Afterfall's outbreak calendar or scripted bulletins. Keep those in Afterfall and leave the other systems undecided.

## Alpha 1 isolated Zombie Awareness trial

[Draft PR #7](https://github.com/anjo7778/Afterfall/pull/7) tests the 6f75693 district baseline, separate from the wound and loot changes. [Actions 51867195649](https://github.com/anjo7778/Afterfall/actions/runs/51867195649) at ae00daa on NeoForge 21.1.235 and Java 21 passed the build and all seven required server GameTests. The first run 51867058335 failed during Gradle configuration. Limiting the CurseMaven repository to its own group avoided changing NeoGradle's already active repository.

| Candidate | CurseForge project / file | SHA-256 of the loaded runtime file |
| --- | --- | --- |
| [Zombie Awareness 1.21.0-1.13.2](https://www.curseforge.com/minecraft/mc-mods/zombie-awareness/files/5731744) | 237754 / 5731744 | `8152f9fa4c0c3cdb6541ac46d852902617e80ccd121cfa43412c0b56045b40ae` |
| [CoroUtil 1.21.0-1.3.9](https://www.curseforge.com/minecraft/mc-mods/coroutil/files/7796187) | 237749 / 7796187 | `097434e256a428335cc4e9b718ad7bb9c6804c2c775aa3dd7149a6904adca2bc` |

Both projects list All Rights Reserved. [Zombie Awareness](https://www.curseforge.com/minecraft/mc-mods/zombie-awareness) requires CoroUtil. Use as external dependencies only. Do not copy code or bundle files.

**Hold for gameplay validation.** Both mod ids loaded and a zombie and skeleton survived 20 ticks. Only vanilla classes appeared in their sampled goal lists. That does not determine whether other hooks modify pursuit. Zombie Awareness attempted to target the client class IntegratedServer on the dedicated server. The process continued after the error. Check an enabled client, regular dedicated server, block-breaking sound behind cover, group convergence, skeleton effects and save/reload before any pack decision. FPS, TPS and memory were not measured.

**Scavenging decision.** Use vanilla chest generation and its persisted inventory for shared finite supplies. Afterfall adds a table-filtered loot modifier, a field dressing item and a cloth salvage recipe. These link to the district's existing care system. They do not take ownership of third-party infection or thirst mechanics.

## Zombie Awareness hearing follow-up

The upstream [1.13.2 source snapshot](https://github.com/Corosauce/ZombieAwareness/tree/d84d78b) processes senses during entity ticks. A goal list alone cannot establish hearing support. The trial uses public game events. No third-party source was ported.

[Default mob list, 40d1372](https://github.com/anjo7778/Afterfall/actions/runs/51868606958) passed 12/12 required tests on the PR #7 merge build. Four zombies and a skeleton began about 16 blocks from the sound behind an opaque wall. Random stroll was disabled, the mobs were silent, a creative observer was present, and any sampled combat target would invalidate the test. No mob came within 12 blocks in the first 100 quiet ticks. After six chest-close sound pulses, all four zombies and the skeleton came within five blocks by tick 850. One marker was recorded at each pulse. This supports group investigation of repeated noise under controlled conditions. It does not establish single-noise reliability or horde performance.

[Trial branch profile](https://github.com/anjo7778/Afterfall/pull/7) restricts enhanced mobs to zombies, husks and zombie villagers, and adds a skeleton exclusion check. Check PR #7 for the latest comparison. Keep this dependency unpinned pending client, dedicated-server, natural pursuit and performance checks. The dedicated-side IntegratedServer class error still appears with upstream defaults.

### Installed server comparison on December 26

[PR #7 at f3c0640](https://github.com/anjo7778/Afterfall/blob/f3c064060f46d5aa020afdba9dd12ffa1447cf1d/docs/ZOMBIE_TRIAL.md#dedicated-startup-without-afterfall) tested official Minecraft 1.21.1 server installations with Java 21, stock mod settings and separate run directories. No Afterfall, NeoGradle, client, mob list override or world was involved. The [first attempt](https://github.com/anjo7778/Afterfall/actions/runs/51947768980) incorrectly required a settings confirmation before EULA acceptance. The corrected check requires the actual refusal, unchanged loopback settings, `eula=false`, no listener, no world and the expected mod list. It never accepts the agreement. Six local diagnostic tests exercise log classification and failure handling.

| Installed loader | Loader alone | With CoroUtil 1.3.9 | With CoroUtil and Zombie Awareness 1.13.2 |
| --- | --- | --- | --- |
| [21.1.235](https://github.com/anjo7778/Afterfall/actions/runs/51948052983/job/160613405044) | No signature | No signature | Invalid distribution |
| [21.1.262](https://github.com/anjo7778/Afterfall/actions/runs/51948052983/job/160613404993) | No signature | No signature | Invalid distribution |

Both pairs logged a rejection of `net/minecraft/client/server/IntegratedServer` on DEDICATED_SERVER and an unavailable target for `zombieawareness.mixins.json:MixinIntegratedServer` **before** the EULA stop. The SHA-256 checked [release 5731744](https://www.curseforge.com/minecraft/mc-mods/zombie-awareness/files/5731744) registers that mixin in the common list without a selection plugin. The diagnostic records the known pair failure separately from test execution. It cannot demonstrate world startup. The fault reproduces without our code and survives the loader upgrade.

The [1.21.1 files](https://www.curseforge.com/minecraft/mc-mods/zombie-awareness/files/all?page=1&pageSize=20&version=1.21.1) yielded no verified fixed NeoForge release. Recheck an upstream build that scopes the target to the [physical client](https://docs.neoforged.net/docs/1.21.1/concepts/sides/) using [Mixin's client group](https://github.com/SpongePowered/Mixin/wiki/Introduction-to-Mixins---The-Mixin-Environment) or equivalent. Keep both All Rights Reserved downloads out of the pack. A rewritten jar, suppressed errors or a client-only installation would leave the dedicated hearing requirement unverified.

On core 9dc460f the [standalone listener](https://github.com/anjo7778/Afterfall/actions/runs/51948052983/job/160613404580) produced four immediate paths and zero markers. The [restricted trial](https://github.com/anjo7778/Afterfall/actions/runs/51948052983/job/160613404869) produced zero immediate paths and one marker. Both had 4/4 arrivals and excluded the skeleton after one sound. The provider development run also passed two client fights, reached Day 9 with nine broadcasts and reopened with an empty chest, services closed and zero repeated broadcasts. The class error persisted. Keep the fallback active only when Zombie Awareness is absent. Recheck clean startup, full dedicated play, natural pursuit and horde load before proposing a pin.

## Alpha 1 personal needs comparison

Use vanilla hunger and the vanilla time-since-rest statistic. The preview checks rest on the existing one-second wound cadence. [Sleepy Peepy 1.0.1](https://www.curseforge.com/minecraft/mc-mods/sleepy-peepy/files/8934267) is a listing-only candidate (All Rights Reserved). Its broader tiredness system would overlap these penalties. Keep it out of the base build. Disable `fatigueMinutes` for any separate comparison.

[Isolated PR #8](https://github.com/anjo7778/Afterfall/pull/8) uses Java 21, NeoForge 21.1.235 and one thirst mod per clean GameTest profile. Both projects list MIT on CurseForge. Neither is pinned or bundled. Both register `thirst:player_thirst`, so never combine the profiles. The [Reclaimed source reviewed](https://github.com/mlus-asuka/Thirst-Was-Reclaimed/tree/86d44ff0a6f6e61cddfb497858a8d12931442b88) was used to identify the data format. No third-party code was ported.

| 1.21.1 NeoForge artifact | SHA-256 observed on loader path | Starting water → drink → player NBT reload | Quenched after drink |
| --- | --- | --- | --- |
| [Thirst Was Taken 2.1.5](https://www.curseforge.com/minecraft/mc-mods/thirst-was-taken/files/7017923) | `f9442733b66b112ea5503caba31e321e8ca8767e2c5a9a4aea8976eea0eba87e` | 8 → 16 → 16 | 13 |
| [Thirst Was Reclaimed 3.1.0](https://www.curseforge.com/minecraft/mc-mods/thirst-was-reclaimed/files/10273214) | `3a13e50d939a35b6fac12428e1d0483ecb5906a8d6c126b039738e3d7175ed19` | 8 → 14 → 14 | 8 |

Each mock Survival player started with zero quenched. The test finishes a plain vanilla water potion, receives a glass bottle and loads the saved player tag into another mock player. [Taken run](https://github.com/anjo7778/Afterfall/actions/runs/51871445039) and [Reclaimed run](https://github.com/anjo7778/Afterfall/actions/runs/51871512355) logged identical before-save and after-load data within each profile. Both then stalled at later GameTest batch transitions. These partial observations are not full-suite passes. Optional integration class warnings appeared with other mods absent.

Use read-only status reporting when a live provider supplies recognizable data. No water value is shown for an absent, disabled or unrecognized provider. Compare the HUD, real thirst decay, purity, rejoining, death, performance and Create compatibility on a client and regular server before picking one. Water gained from one drink alone does not establish suitability.

**Integration follow-up.** [Run 51872582222](https://github.com/anjo7778/Afterfall/actions/runs/51872582222) with Reclaimed completed the read-only comparison (8 → 14 → 14). Its separate sprint test failed before reaching fatigue logic. The mod sent `thirst:thirstsync` from its login handler to a vanilla mock client with no negotiated channel. The trial now also compares a server-only FakePlayer for the sprint test. That check cannot establish client networking compatibility. See [PR #8](https://github.com/anjo7778/Afterfall/pull/8) for individual results.

## Infection candidate

[PR #9](https://github.com/anjo7778/Afterfall/pull/9) is an isolated Contagion 1.4.3 trial on d57794c. Use only its disposable config for the short timer. The [source revision](https://github.com/MC-Mods-Pete/Contagion/tree/bc5d72888aa2613cfff2090760f217dad4122a20) has conflicting metadata. The license file and CurseForge indicate MIT, but gradle.properties declares All Rights Reserved. Keep it out of the manifest pending clarification and compatibility checks. Verify both separate wound treatment and infection cure, expiry after reloading, default balance and a real client session. No code or assets were copied.

## Alpha 1 emergency services

The initial fallback keeps the existing vanilla alert, home memory and bed pathfinding for the shelter check. Inspect loaded staff and immediate danger only on demand. Reuse vanilla bells as contact points, existing villagers as providers, vanilla inventory insertion for a single item, and local iron golems for defense. No added pathfinder, entity, building generator or dependency. Afterfall handles request limits and validates local responders on demand. This tests service behavior separately from Alpha 3 buildings and Alpha 4 NPC roles.

The comparison runs [Taken](https://github.com/anjo7778/Afterfall/actions/runs/51872646518), [Reclaimed](https://github.com/anjo7778/Afterfall/actions/runs/51873105052) and [Contagion](https://github.com/anjo7778/Afterfall/actions/runs/51872886798) each passed 16 tests on their own branches. Reclaimed used a FakePlayer in the fatigue check after a mock-login packet failure. Contagion used an accelerated timer and logged a config correction. None establishes real client compatibility. No dependency was added to the preview.

### Early treatment and research

The [Thirst Was Taken 2](https://www.curseforge.com/minecraft/mc-mods/thirst-was-taken-2) project selected at c798f06 is tested separately on #10. PR #8 used the original Thirst Was Taken release 2.1.5 and Reclaimed. Do not infer the new provider uses the same attachment, purity scale or HUD. Keep those dependencies separate.

[Contagion 1.4.3 configuration](https://github.com/MC-Mods-Pete/Contagion/blob/bc5d72888aa2613cfff2090760f217dad4122a20/src/main/java/net/petemc/contagion/Config.java) specifies an 80% base infection chance and a 600-second duration before pack tuning. Do not adopt those defaults untested with a research delay. In [trial 51875083088](https://github.com/anjo7778/Afterfall/actions/runs/51875083088) milk did not cure the mock patient, and the provider's temporary item increased the displayed timer from 40 to 59 ticks without immunity. Both ordinary and extended potions were obtainable through the running brewing registry. A temporary event listener blocked both immunity applications. After removing the listener, the normal dose restored immunity and removed infection. The full run failed an unrelated bell contact check. This test consumes the blocked potions and simulates the unlock. There is no live research implementation or pack dependency.


### Thirst Was Taken 2 and treatment trials

[PR #10](https://github.com/anjo7778/Afterfall/pull/10) uses the [upstream 1.13.0 baseline](https://github.com/whoisnighter/ThirstWasTaken2/tree/e9b710c11f59a43496e296cf4ac618eaf19b94ea), NeoForge 21.1.262, Java 21 and Minecraft 1.21.1. GPL-3.0. The mod is only resolved on the trial branch. No source or binaries copied. [Actions 51876211159](https://github.com/anjo7778/Afterfall/actions/runs/51876211159) passed all 20 GameTests using API 2 and JAR SHA-256 `ba7b4e0efb021a522ebdb3624e2f47b42fe58fbd063ca66e0fd95fa042c24e75`. Each grade from 0 to 3 increased thirst from 8 to 14 and left one glass bottle. Reserves were 0, 1, 2 and 4 respectively. Both readings persisted across mock player serialization. The preview can query this API optionally. The [integrated trial](https://github.com/anjo7778/Afterfall/actions/runs/51880972751) observed 14/20 in the provider HUD layer and Afterfall report on both client connections. The full job failed the independent hearing fixture. Check the current trial PR for reruns. [The controlled trial](https://github.com/anjo7778/Afterfall/actions/runs/51886792791) spent one point of reserve before one point of water on successive player ticks. Both the HUD layer and the server reported 13/20 after rejoin. Retain the existing loader pending a regular dedicated-server restart, HUD layout and performance review. Create compatibility remains open.

[PR #9 follow-up](https://github.com/anjo7778/Afterfall/actions/runs/51875894717) passed all 21 GameTests. Stabilization persisted through player serialization. After 42 more ticks the patient still had 17 ticks of infection, beyond the original 40-tick window. Keep brewing, loot and consumption restrictions open. Prove players can renew temporary treatment through collapse before enabling lethal infection.

## Alpha 1 exposure decision

[Contagion 1.4.3](https://github.com/anjo7778/Afterfall/actions/runs/51877826655) passed the separate accelerated trial. Its attack hook rolls against total armor, its stabilizer resets infection, and its brewing hook can charge fuel before a refusal. The approved design needs distinct wounds, regional protection, a grab window and a clock that resumes from the saved time. Use original Afterfall code with vanilla entity persistence, potion effects and villager conversion for these rules. Disable the integration when Contagion is present to avoid running two clocks.

## Opt-in emergency personnel

The original cleric, golem and villager preview remains available. A separate flag reuses the vanilla AbstractVillager class, humanoid renderer, movement and melee goals, held items, villager meeting memory and bell interaction. Afterfall owns the four entity registrations, original uniform sheets, limited dispatch policy and one-time district record. No third-party assets or dependencies. Check the actual client and server before promoting the switch. Alpha 3 facilities and Alpha 4 recruitable NPCs remain separate.

## Local noise preview

[PR #7](https://github.com/anjo7778/Afterfall/pull/7) remains a disposable trial. Its dedicated-side class error and broader changes leave the pack decision open. Use NeoForge game events and vanilla navigation for a limited fallback. Skip the listener whenever Zombie Awareness is loaded. Reuse only Afterfall's own test arena from the trial. No dependency or third-party behavior code is bundled.


### Single disturbance on the same Afterfall revision

[Trial 7e394fc on Alpha 1 at 348cdba](https://github.com/anjo7778/Afterfall/actions/runs/51903211208) used one chest-close event and its matching sound, 100 quiet ticks, the same covered arena, four zombies and one skeleton. Only the external profile loaded Zombie Awareness 1.13.2 and CoroUtil 1.3.9. The ordinary Afterfall profile still has neither dependency.

| Profile | Immediate paths | External scent markers | Arrivals within five blocks after 500 ticks | Skeleton approached |
| --- | ---: | ---: | ---: | --- |
| Afterfall | 4 | 0 | 4/4 | No |
| Restricted Zombie Awareness | 0 | 1 | 4/4 | No |

The provider took over without a duplicate immediate response. One small group per profile does not establish balance or horde cost. The external job logged a config correction and an invalid dedicated-side load of the client IntegratedServer mixin again. Retain the external-only decision. Check clean startup before pinning and repeat with Point Blank gunfire in Alpha 5.
