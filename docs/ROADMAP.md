# Afterfall — development roadmap

**Status:** proposed. Nothing in this file is implemented because it is written here.  
**Authority:** this file replaces the Minecraft 1.20.1 Forge roadmap. That plan is obsolete. Do not implement it.  
**Target:** Minecraft 1.21.1, NeoForge, Java 21, developed in VS Code.  
**Delivery:** a curated modpack plus a custom Afterfall integration mod. Reuse compatible mods. Do not rebuild a system that an audited dependency already provides.  
**Release goal:** one stable zombie-apocalypse survival loop, not a complete civilization simulator.

This document is the shared plan for Grok, Claude, Codex and ChatGPT. If a chat, brainstorm, or older file disagrees with this document after it is merged, this document wins until a reviewed pull request changes it.

## Status words

Use these words exactly. Do not upgrade one to another without evidence.

| Word | Meaning |
| --- | --- |
| Implemented | Code is committed on GitHub on the branch being discussed. |
| Tested | A named command or playtest was run and its result was recorded. |
| Proposed | Decided direction. Not permission to start gameplay code. |
| Unverified | Claimed locally or by a public mod page, but not confirmed in this repository. |

Current repository state: the 1.21.1 NeoForge migration was pushed at `4ac9dcc` and its build, server, and client launch are recorded in [PHASE0.md](PHASE0.md). The Alpha 1 branch adds opt-in regional service decline, bulletins and finite first aid. Do not recreate the migration.

## Confirmed decisions

- Platform is Minecraft 1.21.1, NeoForge, and Java 21. Forge 1.20.1 and DeceasedCraft 5.11.23 are not the target.
- The project is a curated pack plus an integration mod. Prefer an existing 1.21.1 NeoForge mod over new Afterfall code when the audit says it fits.
- SCP content is out of the project. That includes SCP Foundation, MTF, Chaos Insurgency, DCP, IBCD, anomalies, and containment Sites, in 1.0 and after 1.0. Do not add them back as optional expansions.
- Ordinary military bases, police, hospitals, quarantine facilities, and outbreak-related medical research are in scope.
- Settlements are guided. NPCs follow development plans, building priorities, and construction stages. They adapt to shortages, threats, and supplies. They do not freely improvise a city, and they do not receive a fully automatic "place a town hall and walk away" design unless a later reviewed change says so.
- Construction of the player's settlement is delegated and staged, not instant. Blueprint placement, resource requirements, and construction queues are the 1.0 model. This replaces the old rule that all construction before 1.0 had to be ordinary manual block placement with no blueprints.
- Saves are versioned. Feature flags are explicit. No silent world-breaking migrations.
- New brainstormed features are not part of this plan unless they already appear below.
- Never push directly to `main`. Use a feature branch and a pull request.
- Do not copy proprietary code, assets, or mod JARs into git.

## Explicitly deferred until after 1.0

These are not Alpha or Beta tasks:

- Living zombies that ragdoll from explosions, get back up, and keep fighting.
- Deliberately unintelligent zombies that walk off cliffs and into hazards.
- NPC driving and autonomous convoys.
- Cooperative carrying of heavy objects.
- Advanced underground modular bunkers.
- Advanced military operations and large-scale reconstruction.
- Complex structural destruction and deeper simulation systems.

Player-driven vehicles, basic defensive turrets, radios, and squad communication stay in Alpha 5. NPC driving does not.

## Release gates

Every alpha and the beta must meet these before it is called done:

- [ ] The change is on a feature branch and reviewed in a pull request.
- [ ] `./gradlew build` succeeds on Java 21 against the pinned NeoForge version, and the command output is recorded.
- [ ] A development client launches. A dedicated server check is added when the feature is not client-only.
- [ ] New and reloaded worlds keep player, NPC, settlement, and block-entity data. The save version is recorded.
- [ ] FPS, TPS, and memory are recorded for a representative scene before the feature is enabled by default.
- [ ] Known failures stay in `docs/HANDOFF.md`. A compile is not a gameplay test.

## Phase 0 — Technical foundation and reuse audit

**State:** exit criteria met on 2026-12-25. Evidence and its limits are in [PHASE0.md](PHASE0.md).

**Audit progress (2026-12-25):** cross-project source review is in [REUSE_AUDIT.md](REUSE_AUDIT.md). The pack manifest in `docs/PHASE0.md` pins Minecraft 1.21.1, NeoForge 21.1.235, and Afterfall 0.1.0-SNAPSHOT only. Create, Lost Cities, Point Blank, and Immersive Vehicles are not pinned. Lost Cities `1.21-8.4.8` generated buildings on the dedicated server and has not been launched on a client.

- [x] The developer pushes `feature/neoforge-1.21.1` (or an equivalent branch). Nobody else recreates that migration from scratch while it is unpublished. Pushed at `4ac9dcc`.
- [x] Verify the pushed NeoForge MDK: Gradle wrapper present, Java 21 toolchain, `./gradlew build`, and a development-client launch. Record the NeoForge build number. NeoForge 21.1.235. Build, server, and Windows client are verified.
- [x] Replace the obsolete Forge workflow in `.github/workflows/build.yml` only after that local build is confirmed. Do not claim CI is green without a run. Actions run 51849069156 passed.
- [x] Add versioned config and feature flags. Default unfinished alphas to off.
- [x] Add the first automated test that does not require gameplay: the mod id loads, and the save-version constant is stable. JUnit covers that, and `runGameTestServer` passed the same check inside the game.
- [x] Finish the reuse audit in `docs/REUSE_AUDIT.md` for every dependency the pack will actually pin. A public CurseForge page is not a compatibility result. The current pack pins no third-party gameplay mod. Each reviewed candidate is explicitly not pinned.
- [x] Publish a pack manifest with exact mod names, versions, loaders, and licenses. Do not commit third-party JARs. The manifest is in `docs/PHASE0.md`.
- [x] Record a baseline FPS, TPS, and memory scene with the pack and no Afterfall gameplay systems. Client: 117 FPS under a 120 FPS limit with VSync on, 15.9 ms server tick. Idle dedicated server: 20.06 TPS. Uncapped FPS is not recorded.
- [x] Keep common, server, and client code separated. There is no client-only or server-only class yet.

**Exit:** a verified 1.21.1 NeoForge development client, a pinned pack list, and a written reuse decision for each pinned mod. No outbreak gameplay yet. All three exist. The pinned pack list holds only Minecraft, NeoForge, and Afterfall, so no third-party mod has a compatibility result.

## Alpha 1 — Outbreak and survival

**State:** in progress. The `alpha1Outbreak` preview models Overworld district decline, finite cleric treatment, limited bell requests for a local guard, bandages or rations, daily local broadcasts, bleeding, field bandages, cloth salvage, one-time chest supplies, local civilian alerts, vanilla hunger reporting and configurable fatigue. Hydration is read-only when compatible data exists. [Thirst Was Taken 2](https://www.curseforge.com/minecraft/mc-mods/thirst-was-taken-2) is selected for hydration and water quality, pending validation. PR #8 tested the original Thirst Was Taken version 2.1.5 and Thirst Was Reclaimed. Neither result validates this separate project. Dedicated institutions, wider civilian behavior and the complete survival loop remain open. Preview tuning is documented in [HANDOFF.md](HANDOFF.md).

- [ ] Day 1 of an outbreak, then a gradual regional collapse. Early areas still have functioning civilian institutions.
- [ ] Police, hospitals, and limited military remnants are present and finite. They are not an endless faction war.
- [ ] Zombies use basic vision, hearing, pursuit, and horde behavior. No cliff-seeking and no explosion ragdoll recovery.
- [ ] Player needs: food, water, fatigue, infection, and injuries.
- [ ] Test Thirst Was Taken 2 alone as the thirst provider. Verify its API before adapting the read-only personal report. Check drinking by grade, HUD, rejoin and world reload on client and dedicated server. Keep one thirst bar and one drain. Without the mod, omit hydration cleanly.
- [ ] Scavenging, salvage, and resource depletion. Loot does not quietly respawn unless a flag says so.
- [ ] Emergency broadcasts and basic civilian reactions.

**Exit:** a new world can be survived through the first collapse using scavenging, injury care, and the broadcast/civilian layer, then saved and reloaded.

### Infection progression

**Starting condition:** No cure is available at the start of an outbreak. A bandage treats bleeding. Infection needs a separate response. A working cure in a compatibility fixture is not a starting item or an approved recipe.

**Proposed for review:** Let players buy time with temporary treatment while a coordinated search for medical records unlocks a cure. For Alpha 1, test that early infection is survivable through the first collapse without requiring later settlement systems. Show the remaining time and distinguish suppression from a cure. Make temporary treatment obtainable again after local emergency stock runs out.

A later research path could use records recovered from several clinics, an operational medical facility and an assigned researcher. NPCs can continue the work while the player scavenges. Save the discovery in the world. Discovery would allow limited production. Individual patients would still need a dose. Do not require a specific hospital to survive or a single irreplaceable item to spawn. This proposal leaves the Alpha 1 release gates unchanged.

## Alpha 2 — Utilities and engineering

**State:** proposed. Blocked on Phase 0. Prefer Create or another audited 1.21.1 mod over a second power grid.

- [ ] Generators, solar panels, batteries, and electricity.
- [ ] Use Create for pumping and storage, Thirst Was Taken 2 for filtration and purity, and Create Pipes n Physics for gravity-fed distribution. Follow the shelter test below.
- [ ] Refrigeration and food preservation.
- [ ] Heating, air conditioning, and basic room temperature.
- [ ] Functional hygiene and sanitation.
- [ ] Salvage, recycling, mining, and basic manufacturing.
- [ ] Shortages fail gracefully. Machines stop. They do not delete inventories.

### Water distribution

Start with the [documented NeoForge 1.21.1 combination](https://whoisnighter.github.io/ThirstWasTaken2/docs/integrations/create) of Create 6.0.10 and Create Pipes n Physics 3.2.1. Record the exact Thirst Was Taken 2 build, dependencies, licenses and hashes before testing. These are integration targets, not pack pins.

- [ ] **Intake and treatment.** Pump freshwater through a Create intake into raw storage. Route each grade separately. Each Sand Filter raises freshwater by one grade. Send only Pure output to the drinking reservoir. Reject seawater and divert unexpected grades before they block a shared pipe. Isolate a failed treatment line while keeping stored clean water available.
- [ ] **Shelter supply.** Pump treated water into an elevated Fluid Tank. Feed lower taps by gravity through Create Pipes n Physics. Verify a Spout fills bottles with the stored grade before connecting custom taps. Withdraw real volumes for drinking, hygiene and later NPC use. Charge once per successful draw and refuse empty or unsafe drinking requests.
- [ ] **District supply.** Track service availability, quality and finite reserves per district. Transfer municipal water through a metered shelter inlet. Debit only the amount accepted. Simulate distant networks without force-loading city pipes. A district outage stops imports. Local treatment and existing reserves remain usable.
- [ ] **Acceptance test.** Compare Create with and without Pipes n Physics. Trace each grade from intake to bottle. Test mixed-grade rejection, blocked outlets and saltwater. Cut pump power and municipal supply. Verify lower taps drain only the elevated reserve, then stop. Restore power and confirm refill. Repeat across chunk unloads, restart and simultaneous player draws. Check volume, purity, server tick cost and client behavior before pinning.

**Exit:** one shelter can lose and restore power and clean water without a custom simulation of every pipe on the server.

## Alpha 3 — World generation and buildings

**State:** proposed. Blocked on Phase 0. Lost Cities or another generator is a candidate only after the audit pins a 1.21.1 NeoForge build.

- [ ] Modern cities and infrastructure, generated with a measured performance budget.
- [ ] Residential, commercial, industrial, and emergency buildings.
- [ ] Police stations, hospitals, fire stations, and military bases.
- [ ] Functional interiors and loot that depends on the building type.
- [ ] Reusable blueprints with building metadata.
- [ ] A building registry that can gain buildings later without a save migration for old ids.
- [ ] New chunks use the new generator. Old chunks are documented as not retro-generated.

**Exit:** one seeded world reproduces the same small building set, interiors, and loot categories.

## Alpha 4 — NPCs, autopilot, and settlements

**State:** proposed. Blocked on Phase 0 and on the reuse audit. Do not port MineColonies or Colony Autopilot code until the license decision in `docs/REUSE_AUDIT.md` is explicit.

- [ ] Recruit survivors. Roles, needs, and personalities are saved.
- [ ] Civilian, police, and military NPCs have different skills. They are not one mob with a renamed texture.
- [ ] Squad commands and basic combat intelligence.
- [ ] The player can own a settlement. Independent NPC factions can found and develop their own.
- [ ] Guided development: building priorities, construction stages, blueprint placement, resource requirements, and a construction queue.
- [ ] Delegated officers manage jobs, construction, and supplies inside that plan.
- [ ] Distant settlements use a simplified simulation. Loaded settlements use the full one.
- [ ] Player settlements and NPC settlements follow the same rules.
- [ ] The planner adapts to shortages, threats, and available resources. It does not ignore the plan and invent buildings.

**Exit:** one player settlement and one distant NPC settlement can be saved, unloaded, and reloaded without duplicated citizens or lost construction progress.

## Alpha 5 — Military equipment, vehicles, and logistics

**State:** proposed. Blocked on Phase 0. Weapons and vehicles stay on audited mods unless a measured gap remains.

- [ ] Detailed firearms and attachments, physical magazines, ammunition, and reload handling, through a supported API or data pack.
- [ ] Modular uniforms, helmets, plate carriers, pouches, armor plates, and localized injuries.
- [ ] NPC loadouts, equipment storage, resupply, and an automated armory.
- [ ] Player-driven civilian and military vehicles, with fuel, repair, and cargo.
- [ ] Basic defensive turrets.
- [ ] Radios and squad communication.
- [ ] No NPC drivers and no autonomous convoys.

**Exit:** the player can fuel and drive one vehicle, reload one firearm with a physical magazine, and resupply one squad from storage. All three survive a save and reload.

## Beta — Integration and stability

**State:** proposed. Not a feature phase.

Playable loop: outbreak day → scavenge and treat injuries → restore power and water → use a generated city → recruit a squad → run a guided settlement → equip and drive → defend.

- [ ] That loop can be finished more than once on a new world.
- [ ] Long-running settlement and faction tests have a written time box and a result.
- [ ] Save and load tests cover an upgrade from the previous alpha's save version.
- [ ] Every pinned dependency has a pass, fail, or "not included" row.
- [ ] Performance work targets measured regressions, not guessed ones.
- [ ] Shader and physics-mod checks are client playtests. They are not inferred from a server log.
- [ ] Windows client playtests cover UI, vehicles, and controls.
- [ ] Release notes, install steps, and the compatibility matrix match the commit that was tested.

**Exit:** no known critical failure in the pinned profile, and an existing save from the supported version still loads.

## Implementation order

Phase 0, then Alpha 1, then Alpha 2 and Alpha 3 in either order, then Alpha 4, then Alpha 5, then Beta. A vertical slice may combine one building, one survivor, and one utility only after Phase 0 is tested. It does not skip the migration.

## Open questions

These are unanswered. Do not invent an answer in code.

- Which 1.21.1 weapon mod, vehicle mod, and city generator survive a clean client and dedicated server launch together?
- Can settlement planning reuse behavior from Colony Autopilot without copying GPL-3.0 code into an All Rights Reserved mod?
- What FPS, TPS, and memory numbers are acceptable for one loaded settlement and one simulated distant settlement?

Answered: the migration pins NeoForge 21.1.235. Kingdoms & Crowns has not been coded, so there is no repository to find.
