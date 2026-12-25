# Cross-project reuse audit

**Status:** first inspection, 2026-12-25.  
**Rule:** a row is not reusable until the source was opened and the license allows the intended use. Public pages and metadata are not code reuse approval. No time-saved number below is a build estimate for copying code.

Afterfall's committed `mods.toml` is still the 1.20.1 scaffold and says `All Rights Reserved`. GPL-3.0 code cannot be copied into that mod until the license choice is changed on purpose and recorded.

## What this session could open

| Source | Access | Used for |
| --- | --- |
| `anjo7778/Afterfall` | Yes. Public, push access. | Current scaffold, pull requests #1 and #2. |
| `anjo7778/ColonyAutopilot-main` | Yes. Private. Root and `phase6/` listing. | Autopilot identity and license. |
| `anjo7778/ColonyOverhaul` | Yes. Private. `gradle.properties` and `AUTOPILOT_INTEGRATION.md`. | How Overhaul talks to Autopilot. |
| `anjo7778/Hunters-and-Gates` | Yes. Public README and `manifest.json`. | Pack target and combat/society scope. Not a line audit. |
| `anjo7778/Hunters-and-Gates-Testing` | Yes. Private. README only. | Separate testing checkout. Not a design source. |
| `anjo7778/sao-mod` | Yes. Public `gradle.properties`. | Proof this account already builds a 1.21.1 NeoForge mod. Gameplay was not reviewed. |
| `Back-wards/ColonyAutopilot` | Public README only. | Upstream identity and GPL-3.0 statement. |
| Local `feature/neoforge-1.21.1` | No. Not on GitHub. | Do not recreate it. |
| Kingdoms & Crowns | No repository under `anjo7778`. | Not inspected. |
| CurseForge or Modrinth binaries | Pages only, where named. | Not source, not an Afterfall test. |

## Candidate record

### Original Colony Autopilot

- **Source:** upstream [Back-wards/ColonyAutopilot](https://github.com/Back-wards/ColonyAutopilot), GPL-3.0. Public pages describe a MineColonies addon for Minecraft 1.21.1 NeoForge: it places and upgrades huts, hires and equips citizens, runs research, and handles repairs and defense. Dependencies named upstream include MineColonies, Structurize, BlockUI, and Domum Ornamentum.
- **Local copy:** private `anjo7778/ColonyAutopilot-main`, default-branch commit `9ff0b340bd921ec7cdbb71cd3f084e4f4d01d20c`. Root `gradle.properties` says `mod_id=colonyautopilot`, `mod_group_id=com.backwards.colonyautopilot`, `mod_version=1.3.3`, Minecraft 1.21.1, NeoForge 21.1.235, MineColonies `1.1.1368-1.21.1`. `LICENSE` and `NOTICE.md` say GPL-3.0.
- **Later local snapshot:** `phase6/` in that same repository. ColonyOverhaul points at `../phase6` and at runtime `colonyautopilot-1.3.22-handoff-a5.jar`. The Java package cited there is still `com.backwards.colonyautopilot`. `phase6/` contains planning docs (`CONSTRUCTION.md`, `PHASE_6_ROADMAP.md`, `GROWTH_PROFILES.md`) and the same GPL `LICENSE` blob as the root.
- **Not claimed:** this was not diffed against upstream 1.3.3, 1.4.1, or public `main`. It is not a separate original mod. Do not describe it as the user's custom Autopilot.
- **Function worth studying:** guided placement, build order, staffing, and builder limits. Afterfall's Alpha 4 is guided, not the upstream "place a town hall and leave" design.
- **Integration difficulty:** high. It requires MineColonies's citizen, blueprint, and research model.
- **Reuse decision:** study the behavior. Do not copy code. Time saved by a code port is not estimated because the license blocks it.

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
- **Reuse decision:** a build-setup reference only if the Afterfall migration has not already chosen a NeoForge version. Do not import SAO gameplay. The unpushed Afterfall migration wins over this pin when it arrives.

### Third-party mods named as candidates

None of these were installed or launched for Afterfall. A public file for 1.21.1 NeoForge only means "worth a Phase 0 pin," not "compatible."

| Candidate | What was checked | License and fit | Decision |
| --- | --- | --- | --- |
| Create | Public pack reports place Create 6 on NeoForge 1.21.1. Source not opened. | License not re-read this session. Possible manufacturing and power layer for Alpha 2. | Pin and launch in Phase 0 before writing a second engineering mod. |
| Immersive Vehicles / MTS official pack | A public 1.21.1 NeoForge content-pack file exists (pack page dated 2026). | Content-pack license not inspected. Possible Alpha 5 vehicles. | Not selected. Player-driven vehicles still need a pinned, launched build. |
| The Lost Cities | Project page lists Minecraft 1.21.1. | License not re-read. Possible Alpha 3 city base. | Not selected. Must be tested with the chosen weapon and vehicle mods. |
| Vic's Point Blank | Named by public 1.21.1 NeoForge weapon packs. | License and API not inspected. Possible Alpha 5 firearms. | Not selected. TaCZ was a 1.20.1 assumption and is not carried forward. |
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

- Unpushed `feature/neoforge-1.21.1`.
- Kingdoms & Crowns.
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

**License gate:** The original Autopilot source headers identify Backwards as author and GPL-3.0 as the license. ColonyOverhaul also carries GPL-3.0. The Afterfall scaffold is marked All Rights Reserved. No copying of these GPL implementations is approved pending an explicit license/architecture decision. Studying their documented behavior and independently implementing functionality remains a separate option.

**Completion statement:** Source review advanced, but Phase 0 remains **incomplete**. Missing: pushed local NeoForge migration, actual Java 21 build, client launch, pinned modpack manifest, integration smoke tests, and FPS/TPS/memory baseline.

## Phase 6 Autopilot deeper audit (2026-12-25)

The `phase6/` snapshot has **more relevant functionality than the root 1.3.3 snapshot**. Its [growth profiles specification](https://github.com/anjo7778/ColonyAutopilot-main/blob/main/phase6/GROWTH_PROFILES.md), [construction specification](https://github.com/anjo7778/ColonyAutopilot-main/blob/main/phase6/CONSTRUCTION.md), and selected Java/test files were inspected. These are **source/document claims and test definitions**, not tests executed for Afterfall.

- **Configurable planning:** growth profiles support `default`, `extend`, `combine`, `customize` and `replace`; objectives have priorities, limits, exclusions and style preferences. Afterfall should use an independent versioned JSON schema for its building guide, not native hut identifiers.
- **Compatibility and fallback:** the loader preserves intentionally empty plans and falls back to legacy plans if selected replacements become unavailable. Preserve these semantics to avoid unwanted building after reload or removing a datapack.
- **Dependencies:** `phase6/DependencyResolver.java` uses generic node/action types, AND-of-OR requirement groups, explicit DONE/IN_PROGRESS/ACTION/WAIT/BLOCKED outcomes, and bounded traversal (depth 48, visits 512). This is the most promising *small algorithmic design* for Afterfall's planner, but the GPL-3.0 implementation is not approved for direct copying.
- **Construction safety:** the Phase 6 construction design retains MineColonies as authoritative for work orders, builder assignments, materials, and completion. It describes exclusive site claims, overlapping footprint checks, stale claim cleanup after reload, and builder recovery. Afterfall would need its own construction executor if MineColonies is not selected.
- **Tests exist:** `phase6/src/test/java/com/backwards/colonyautopilot/GrowthProfilesTest.java` tests plan precedence, preservation of empty plans, merge behavior and profile fallbacks. Test existence does not prove a passing run here.

### Narrow Phase 0 prototype proposal (not implemented)

1. Specify Afterfall-native JSON growth profiles: `id`, `stage`, `priority`, `requirements`, `blueprint`, `targetCount`, `resourceBudget`.
2. Write a small independent dependency evaluator with bounded traversal, cycle detection, and explicit waiting/blocking reasons; add pure Java unit tests for cycles, missing resources, duplicate goals and fallback behavior.
3. Implement a dry-run placement validator that checks claimed land, bounding boxes, entrances and terrain without placing blocks.
4. Only after choosing a construction backend, implement a single shelter blueprint with real material consumption, worker reservation and save/reload recovery.

**Decision:** Recommend a *data-driven guide + small independent planner* as the first Afterfall-native architecture. Keep the option to use MineColonies as a separately evaluated integration. **No direct code port approved; no estimate of time saved is justified yet.**

## Candidate lock evidence from Hunters & Gates (2026-12-25)

The [Hunters & Gates `pack.lock.json`](https://github.com/anjo7778/Hunters-and-Gates/blob/main/pack.lock.json) is a concrete **reference manifest**, not an Afterfall modpack or compatibility test. It declares Minecraft 1.21.1 / NeoForge 21.1.259 and provides these historical exact file records:

| Candidate | CurseForge project/file ID | File | SHA-256 in source lock | Interpretation |
| --- | --- | --- | --- | --- |
| The Lost Cities | 269024 / 9730707 | `lostcities-1.21-8.4.8.jar` | `b7de5c873f1b78612c862a711a3ce19c44d057bf9da4b81b5506c84fbe627b5b` | **Reference candidate** for city generation; needs dependency and Afterfall integration testing |
| GeckoLib | 388172 / 9843659 | `geckolib-neoforge-1.21.1-4.9.5.jar` | `a2d5340c5977a5fbfc74df12f6b43f9ed8f13960310b38863b87836775e3a6ca` | **Reference candidate** for animated entities/equipment; include only if actually needed |

These hashes are **copied from a source-controlled manifest, not recomputed from downloaded JARs**. Neither entry is approved or pinned for Afterfall yet. The manifest also includes supernatural/gameplay mods that should **not** be imported merely because they share the Minecraft version. The Hunters & Gates lock targets NeoForge 21.1.259 while the user's local Afterfall migration was initially prepared with a 21.1.235 MDK; verify actual API compatibility and the final Afterfall NeoForge version before any pin.

### Practical next test sequence

1. Once the user's migration is pushed, build and launch **Afterfall alone**; record exact NeoForge version and Java 21 environment.
2. Test Lost Cities with its required dependencies in a disposable world. Record world creation, generated chunks, server launch, save/reload and log warnings.
3. Add GeckoLib only if an approved Afterfall animation/entity dependency needs it; verify a minimal entity render and dedicated server behavior.
4. Add further mods **one at a time**, recording the added dependency graph and failures. Do not import the full Hunters & Gates lock.
5. Produce the first Afterfall-specific lock file **only after** each selected binary's file ID, hash, license and test status are confirmed.

**No new Phase 0 exit gate passed in this step.**
