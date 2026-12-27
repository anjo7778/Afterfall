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
- Plan external integrations with Zombie Awareness (Alpha 1), Create (Alpha 2), and Point Blank and Immersive Vehicles (Alpha 5). Install each separately and use supported interfaces. See the [reuse audit](REUSE_AUDIT.md#planned-external-integrations) for test results and outstanding checks before selecting pack versions.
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

**State:** in progress on [PR #6](https://github.com/anjo7778/Afterfall/pull/6). The opt-in preview covers district decline, broadcasts, civilian alerts, bell dispatch, bleeding, food, fatigue, single-use loot, cloth salvage and group response to noise. The separate `emergencyPersonnel` switch adds one finite team at an inhabited village bell per district. Its four roles are police officer, field medic, relief soldier and rescue worker. The earlier villager and golem preview remains available with this switch off. A separate infection switch adds exposure, suppression, staff screening and villager conversion. See [HANDOFF.md](HANDOFF.md) for evidence and unresolved checks. All preview flags default to off.

[Thirst Was Taken 2](https://www.curseforge.com/minecraft/mc-mods/thirst-was-taken-2) is selected for hydration and water quality, pending validation. The report reads its API when present. [PR #10](https://github.com/anjo7778/Afterfall/pull/10) isolates this provider and the newer loader. PR #8 tested the original Thirst Was Taken version 2.1.5 and Thirst Was Reclaimed. Neither result validates this separate project.

- [ ] Day 1 of an outbreak, then a gradual regional collapse. Early areas still have functioning civilian institutions.
- [ ] Police, hospitals, and limited military remnants are present and finite. They are not an endless faction war.
- [ ] Integrate Zombie Awareness with CoroUtil for detection, hearing and pursuit. Keep Afterfall’s local noise listener disabled when Zombie Awareness loads. Test a single disturbance with and without the mod, then repeat with Point Blank gunfire in Alpha 5.
- [ ] Zombies use basic vision, hearing, pursuit, and horde behavior. No cliff-seeking and no explosion ragdoll recovery.
- [ ] Player needs: food, water, fatigue, infection, and injuries.
- [ ] Test Thirst Was Taken 2 alone as the thirst provider. Verify its API before adapting the read-only personal report. Check drinking by grade, HUD, rejoin and world reload on client and dedicated server. Keep one thirst bar and one drain. Without the mod, omit hydration cleanly.
- [ ] Scavenging, salvage, and resource depletion. Loot does not quietly respawn unless a flag says so.
- [ ] Emergency broadcasts and basic civilian reactions.

**Exit:** a new world can be survived through the first collapse using scavenging, injury care, and the broadcast/civilian layer, then saved and reloaded.

### Infection progression

**Approved exposure design.** Start with a 3% superficial scratch, 15% deep scratch, 100% exposed bite and 10% blood exposure through a bleeding wound. Fully blocked damage and ordinary proximity carry zero risk. A grab gives the victim time to break contact before a bite. Gear coverage and wear reduce penetration. Test players and civilians, suppressant renewal, quarantine and a villager turning. Use temporary vanilla equipment regions until animated hitboxes and dedicated gear are ready. These are provisional gameplay probabilities.

**Alpha 1 preview.** With infection enabled, renewable field suppressants pause progression and leave the infection in place. They work after emergency services close. No cure is craftable in this preview. A permanent cure remains an open design decision.

**Starting condition:** No cure is available at the start of an outbreak. A bandage treats bleeding. Infection needs a separate response. A working cure in a compatibility fixture is not a starting item or an approved recipe.

**Proposed for review:** Let players buy time with temporary treatment while a coordinated search for medical records unlocks a cure. For Alpha 1, test that early infection is survivable through the first collapse without requiring later settlement systems. Show the remaining time and distinguish suppression from a cure. Make temporary treatment obtainable again after local emergency stock runs out.

A later research path could use records recovered from several clinics, an operational medical facility and an assigned researcher. NPCs can continue the work while the player scavenges. Save the discovery in the world. Discovery would allow limited production. Individual patients would still need a dose. Do not require a specific hospital to survive or a single irreplaceable item to spawn. This proposal leaves the Alpha 1 release gates unchanged.

## Alpha 2 — Utilities and engineering

**State:** proposed. Use Create for machinery, manufacturing, pumps, fluid storage and automation. Connect Afterfall shelter controls to verified interfaces.

- [ ] Generators, solar panels, batteries, and electricity.
- [ ] Use Create for pumping and storage, Thirst Was Taken 2 for filtration and purity, and Create Pipes n Physics for gravity-fed distribution. Follow the shelter test below.
- [ ] Refrigeration and food preservation.
- [ ] Heating, air conditioning, and basic room temperature.
- [ ] Functional hygiene and sanitation.
- [ ] Salvage, recycling, mining, and basic manufacturing.
- [ ] Shortages fail gracefully. Machines stop. They do not delete inventories.

### Machine families and three scales

Plan all three scales for each family. Reuse audited equipment where it fits. Build one working shelter loop first, then expand capacity. These are design targets, not 21 separate implementations required for Alpha 2.

| Family | Field · portable, manual or fire | Workshop · powered, queued jobs | Settlement · fixed, bulk operation |
| --- | --- | --- | --- |
| Generation | Carry generator | Towable generator | Industrial generator bank |
| Freshwater filtration | Hand pump filter | Cartridge rack | Treatment plant |
| Distillation | Camp still | Electric distiller | Distillation plant with external tanks |
| Water reclamation | Hand-operated greywater kit | Powered recovery unit | Central reclamation plant |
| Recycling | Salvage bench | Powered recycler | Sorting and recovery line |
| Ammo crafting (Alpha 5) | Crafting case | Crafting workstation | Assembly line |
| Magazine filling (Alpha 5) | Loading kit | Multi-slot filling station | Armory refill cabinets |

- [ ] Keep field equipment usable without Create logistics. Workshop machines accept manual loading and external connections. Settlement machines expose bulk ports and maintenance access. Share processing rules across scales. Tune throughput, storage, noise, heat, energy and wear separately. Require safe shutdown before moving equipment.
- [ ] Use yellow for generators, blue for water, orange for salvage and olive for armory equipment. Show fill levels, activity, faults and wear through gauges, lights, moving parts and accessible text. Distinguish wastewater lines with explicit markings.
- [ ] Use one controller per multiblock. Other blocks provide structure and ports. Pause safely on lost power, missing supplies, full outputs, damage or unloaded parts. Preserve work and inventory through repairs, restart and reassembly. Benchmark idle and busy facilities.

### Create automation contract

- [ ] **Alpha 2 foundation.** Give every applicable workshop and settlement port a sided NeoForge item, fluid or energy interface. Use green/orange for item input/output, blue/cyan for fluid input/output, yellow for FE and red for controls. Label direction and accepted contents. Keep ports independent of the GUI. Use the same job and inventory rules for players, NPCs and automation.
- [ ] **Prove the interfaces early.** Test a hopper and Create belt with funnels feeding a recycler and extracting sorted outputs. Test pumps, pipes and tanks on a water machine. Verify mechanical arms directly or through a supported depot or chest. Test FE batteries and cables separately. Require a verified converter for rotational power. Record supported versions and any adapter needed.
- [ ] **Later automation.** Add manual, assigned-worker, automatic and redstone operation, comparator monitoring, stock targets and emergency priorities. Reserve output space before accepting a job. Test partial transfers, full buffers, conflicting pulls, power cuts and reloads without duplication or loss. Automation covers processing and delivery. Construction stays manual.

### Shared building services

Use the same networks in homes, hospitals, bases, factories and player-built bunkers. Advanced modular bunker generation remains deferred.

- [ ] Route mains through service corridors, covered ducts and vertical shafts with access panels. Branch by floor or department through manifolds, meters, isolation valves and breakers. A broken or closed branch affects downstream equipment only. Identify faults locally and let players isolate and repair a section.
- [ ] Feed a switchboard from generators, solar and batteries. Prioritize medical equipment, pumps and ventilation over general lighting and industrial loads. Test battery takeover, load shedding and restart. Route air from a ventilation room through ducts. Flag fan failures and defer detailed air simulation.
- [ ] Connect the central warehouse to department buffers. Start with manual delivery. Add NPC hauling, then Create sorting, belts and freight lifts where supported. Kitchens request food, clinics request supplies and workshops request materials. Report shortages without spawning stock.
- [ ] Provide a management terminal for population, generation and demand, battery charge, fuel, water by grade, estimated time remaining at recent consumption, ventilation, machine status and faults. Support rationing, department priorities and circuit shutdown. Show unknown estimates when data is insufficient.

### Water distribution

- [ ] Allow source adapters for wells, surface water, rain, municipal supply, stored reserves and later player-delivered tanks. Preserve source quality. Route seawater only to verified desalination. Use distribution pumps where gravity cannot supply a floor. Connect kitchens, sinks, showers, laundry, clinics, workshops, living quarters and emergency reserves. Meter use per draw, running interval or completed cycle.

Start with the [documented NeoForge 1.21.1 combination](https://whoisnighter.github.io/ThirstWasTaken2/docs/integrations/create) of Create 6.0.10 and Create Pipes n Physics 3.2.1. Record the exact Thirst Was Taken 2 build, dependencies, licenses and hashes before testing. These are integration targets, not pack pins.

- [ ] **Intake and treatment.** Pump freshwater through a Create intake into raw storage. Route each grade separately. Each Sand Filter raises freshwater by one grade. Send only Pure output to the drinking reservoir. Reject seawater and divert unexpected grades before they block a shared pipe. Isolate a failed treatment line while keeping stored clean water available.
- [ ] **Shelter supply.** Pump treated water into an elevated Fluid Tank. Feed lower taps by gravity through Create Pipes n Physics. Verify a Spout fills bottles with the stored grade before connecting custom taps. Withdraw real volumes for drinking, hygiene and later NPC use. Charge once per successful draw and refuse empty or unsafe drinking requests.
- [ ] **District supply.** Track service availability, quality and finite reserves per district. Transfer municipal water through a metered shelter inlet. Debit only the amount accepted. Simulate distant networks without force-loading city pipes. A district outage stops imports. Local treatment and existing reserves remain usable.
- [ ] **Acceptance test.** Compare Create with and without Pipes n Physics. Trace each grade from intake to bottle. Test mixed-grade rejection, blocked outlets and saltwater. Cut pump power and municipal supply. Verify lower taps drain only the elevated reserve, then stop. Restore power and confirm refill. Repeat across chunk unloads, restart and simultaneous player draws. Check volume, purity, server tick cost and client behavior before pinning.

### Water reclamation and reuse

- [ ] Give eligible sinks, showers and laundry a separate greywater return. Route it through a collection tank and recovery unit into a dedicated non-potable tank for compatible cleaning and industrial uses. Keep sewage, medical waste and industrial effluent out of this loop. Drinking and consumed recipe water produce no automatic return.
- [ ] Represent greywater and reclaimed water distinctly from drinking water. Reject them at taps, bottle fillers and medical inputs. Check alternate routes through Create tanks, drains, spouts and containers. If a transfer loses water identity, block it until an adapter is verified. Any future potable recovery must pass a separate validated treatment step.
- [ ] Require work or power, filter service and a place for residual waste. Recovered volume plus rejects and losses must equal collected input. Never return more than the fixture used. Keep makeup water necessary. Stop collection safely when return storage is full. Test repeated reuse, cross-connections, full tanks, outages and reloads.
- [ ] Allow one secondary pass on primary residual wastewater. Cap recovery at 50% of the residual volume. Charge extra energy, specialized filter wear and maintenance. Both passes produce non-potable reclaimed water. Concentrated waste is final and yields no further water.

| Equipment | Primary yield | Secondary yield from residual | Total yield |
| --- | ---: | ---: | ---: |
| Field | 50% | Unavailable | 50% |
| Workshop | 75% | 25% | 81.25% |
| Settlement | 90% | 50% | 95% |
| Endgame settlement upgrade | 98% | 50% | 99% |

- [ ] Treat these as initial balance targets. Keep the endgame upgrade outside the Alpha 2 exit criteria. Persist distinct fluid identities for greywater, residual and concentrate across tanks, pipes, containers and reloads. Block mixing, dilution and routing through other machines from resetting a stage. Round recovered mB down and keep the remainder in the waste stream.
- [ ] Test 1,000 mB at settlement scale. The first pass returns 900 mB and leaves 100 mB residual. The second returns 50 mB and leaves 50 mB concentrate. Verify the cap across split batches, blocked outputs, restarts and attempts to reprocess concentrate.
- [ ] Provide sealed collection and automated removal via Create. Keep a disposal option when byproduct storage is full so demand for recycled goods cannot permanently stall sanitation. Use Balanced by default for new controllers and saves without a mode. Preserve explicit settings on upgrade.

### Concentrate recycling and disposal

- [ ] Use the existing recycler and sealed Create inputs. Track the source through transfers and saves. Only eligible greywater concentrate can yield materials. Reject hazardous or unknown inputs. Define source-specific game recipes with bounded yields. A batch cannot be spent twice. Neither recycling nor disposal returns water. Prevent profitable loops through finished items.

| Recovered material | Optional recipe uses |
| --- | --- |
| Mineral filler | Concrete substitutes, paving, construction mixes and pipe repairs |
| Recovered salts | Industrial crafting and maintenance supplies |
| Stabilized sludge | Non-structural bricks and road foundations |
| Recovered fibers | Insulation and composite materials |
| Mineral compounds | Ceramic parts and industrial consumables |

- [ ] Expose stock targets, queued output, current mode, costs and pause reasons in the controller and settlement terminal. Count reserved deliveries toward targets. Keep disposal separate from ordinary inventory clearing. Only process incoming concentrate, never stored products.

| Mode | Behavior |
| --- | --- |
| **Balanced (default)** | Fill outstanding requests and stock deficits first. Send surplus concentrate to paid disposal when targets are met or no eligible output fits. |
| Maximum recovery | Recover all eligible materials. Wait for space instead of disposing. |
| Maintain stock | Produce only to configured targets, then hold concentrate until demand returns. |
| Disposal | Skip material recovery and run paid disposal directly. |
| Emergency | Prioritize clearing the return line to keep water treatment running. Defer optional recovery until the backlog clears, then restore the previous mode. |

- [ ] Charge energy, consumables and maintenance wear for disposal in every mode. If no valid job can run, retain the input, pause safely and alert the operator. Never silently delete waste.
- [ ] Test default selection, each mode, emergency restoration, full storage, renewed demand, concurrent Create transfers, loss of power or consumables, save/reload and source restrictions. Verify that Balanced resumes recovery when demand returns and charges exactly once per disposal job.

**Exit:** one shelter can lose and restore power and clean water without a custom simulation of every pipe on the server.

## Alpha 3 — World generation and buildings

**State:** planned, gated on Phase 0. The user selected **ZCT Cities** as the primary city generator. Use **The Lost Cities** only if ZCT Cities proves unsuitable. Keep generated buildings intact. Do not add custom furniture, power or fuel-station patches.

Compatibility is unverified. Before pinning a build, check the audit, dependencies and redistribution terms, then test Minecraft 1.21.1 with NeoForge on the client and dedicated server. The earlier dedicated-server check of The Lost Cities covers that build alone. All acceptance requirements below still apply.

- [ ] Modern cities and infrastructure, generated with a measured performance budget.
- [ ] Residential, commercial, industrial, and emergency buildings.
- [ ] Police stations, hospitals, fire stations, and military bases.
- [ ] Functional interiors and loot that depends on the building type.
- [ ] Reusable blueprints with building metadata.
- [ ] A building registry that can gain buildings later without a save migration for old ids.
- [ ] New chunks use the new generator. Old chunks are documented as not retro-generated.

**Exit:** one seeded world reproduces the same small building set, interiors, and loot categories.

## Alpha 4 — NPCs, autopilot, and settlements

**State:** proposed. Blocked on Phase 0. Colony Autopilot code can be adapted under [the reuse decision](REUSE_AUDIT.md). MineColonies integration remains open.

- [ ] Assign utility operators, maintenance workers and haulers. Use metered water and warehouse stock for NPC needs. Test department requests, rationing, failed deliveries and terminal alerts during a blackout.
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

**State:** proposed. Plan separate integrations for Point Blank and Immersive Vehicles. Verify each on its own before testing both together.

- [ ] Connect Point Blank firearms, attachments and weapon animations to Afterfall’s armory. Check physical magazines, ammunition, reload handling and NPC firing against the selected build’s supported interfaces.
- [ ] Modular uniforms, helmets, plate carriers, pouches, armor plates, and localized injuries.
- [ ] NPC loadouts, equipment storage, resupply, and an automated armory.
- [ ] Keep crafting and magazine filling separate across all three scales. Preserve manual inventory refills. Filling consumes compatible ammunition already in stock. Sort returned magazines by type and remaining contents, queue refills and return ready magazines to squad storage. Test quartermaster shortage alerts, NPC collection and Create transfers without losing item data.
- [ ] Connect player-driven civilian and military vehicles from Immersive Vehicles to settlement fuel, maintenance and cargo supplies. Test driving, repair and cargo persistence after a server restart.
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

- Which builds of Zombie Awareness, Create, Point Blank and Immersive Vehicles run together with the city generator on a 1.21.1 client and dedicated server?
- Which Colony Autopilot planner components can run without MineColonies?
- What FPS, TPS, and memory numbers are acceptable for one loaded settlement and one simulated distant settlement?

Answered: the migration pins NeoForge 21.1.235. Kingdoms & Crowns has not been coded, so there is no repository to find.
