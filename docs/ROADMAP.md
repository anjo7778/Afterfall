# Afterfall — implementation roadmap

**Status:** design and planning; features are NOT implemented merely because they appear here.  
**Primary target:** Minecraft 1.20.1, Forge 47.4.10, Java 17, DeceasedCraft 5.11.23.  
**Delivery model:** standalone Afterfall mod with optional compatibility modules; test against the full DeceasedCraft modpack.  
**Release goal:** a stable, playable apocalypse survival loop, not a complete civilization simulator.

## Non-negotiable design decisions
- **All SCP-related content is explicitly deferred until after 1.0.** No SCP Foundation, MTF, Chaos Insurgency, SCP entities, Sites, containment, clearance, anomaly research or SCP-specific structures in the 1.0 scope. Ordinary military bases and existing-world shelters remain in scope; custom underground bunker construction is deferred.
- Construction remains **manual**. Before 1.0, fortify existing shelters and build above-ground defenses using ordinary block placement. Underground modular bunker blueprints are post-1.0. NPCs do not automatically build; installed machines can route/process resources.
- Preserve existing DeceasedCraft systems unless a measured gap justifies replacement.
- Reuse existing mods for physics, machinery, weapons, decoration and infrastructure wherever legally and technically feasible. Never copy proprietary code or assets.
- Support a beginning-of-outbreak scenario with preexisting military facilities; large-scale autonomous military warfare is deferred.
- Keep save data versioned and feature flags/configs explicit. No silent world-breaking migrations.
- **Post-1.0:** visible limb dismemberment, prosthetics and specialized one-limb animations.
- Separate **verified installed mods** from **confirmed working integrations**. Nothing is confirmed compatible until tested.

## Release gates (apply to every milestone)
- [ ] Compile on Java 17 / Forge 47.4.10, run automated tests, publish build artifacts.
- [ ] No new fatal startup error in clean Forge, selected-mod profile, or full DeceasedCraft profile.
- [ ] Create and reload worlds; validate player/NPC/block entity data persistence and migrations.
- [ ] Dedicated server + Windows client smoke checks where relevant; client rendering cannot be inferred from server tests.
- [ ] Record TPS, startup time, memory and FPS for representative scenes; investigate regressions before release.
- [ ] Log test evidence and known limitations; do not claim tests passed without run IDs/results.

## Phase 0 — Buildable foundation and compatibility baseline
**Deliverables**
- [ ] Install official Forge MDK-compatible Gradle wrapper and pin its distribution/checksums; confirm `./gradlew build`.
- [ ] Repair/validate Gradle config, metadata, resource packaging and mod loading.
- [ ] Configure GitHub Actions: build, Java 17 tests, dependency caching, artifacts, PR checks, branch protection recommendation.
- [ ] Add structured logging, common/server/client boundaries, configs and feature flags.
- [ ] Add GameTests or deterministic tests for registries, persistence and utility calculations.
- [ ] Establish legal, reproducible installation of DeceasedCraft 5.11.23 including configs, KubeJS scripts, datapacks and resource packs. Do not commit third-party JARs.
- [ ] Baseline standalone, selected-mod and full-pack startup with exact manifests and failure triage.
- [ ] Investigate existing Superb Warfare 0.8.9.2 / GeckoLib 4.8.6 `GeoModelAccessor` missing `animTime` crash **in a duplicate instance**; do not attribute it to Afterfall.
- [ ] Compatibility matrix for Create, TaCZ, Immersive Vehicles, Lost Cities, Immersive Engineering, Extreme Reactors, CustomNPCs and furniture mods.
- [ ] Audit installed Physics Mod 3.0.20 configuration in a copied DeceasedCraft instance; benchmark debris, ragdolls and block effects independently and distinguish visual-only physics from server-authoritative destruction.
**Exit:** clean standalone build and startup; reproducible modpack baseline with known failures isolated.

## Phase 1 — World generation and outbreak foundation
**Deliverables**
- [ ] Audit Lost Cities structure registration and DeceasedCraft worldgen/config overrides.
- [ ] Prototype 3–5 verified structures (checkpoint, small base, depot, bunker entrance, survivor shelter) before expanding.
- [ ] Generate military bases with barracks, garages, vehicle staging, fuel stores, armory, command area and defenses.
- [ ] Respect terrain, roads, structure spacing, loot balance and spawn safety; avoid overlaps with other structures.
- [ ] Preexisting vehicles and equipment may spawn at bases; functional status and fuel vary by scenario.
- [ ] Scenario presets: existing apocalypse / early outbreak; early outbreak uses **bounded scripted** patrols, evacuation attempts and checkpoints.
- [ ] Ensure worldgen changes apply to new chunks without corrupting old saves; document retro-generation limits.
- [ ] Add data-driven structure pools and spawn probabilities so more cities/assets can be added later.
**Tests:** seeded worldgen snapshots, no excessive overlapping structures, save/reload, server TPS, client rendering.
**Exit:** repeatable playable world with a small curated military/civilian structure roster.

## Phase 2 — Survivors, factions and basic combat AI
**Deliverables**
- [ ] Audit DeceasedCraft bandit and CustomNPCs behavior before integrating.
- [ ] Recruit survivors, follow/stay, defend player, return to settlement, dismiss and recover after reload.
- [ ] Roles: guard, scavenger, medic, mechanic, farmer and logistics; each has explicit prerequisites and fallback behavior.
- [ ] NPC needs: food, rest, medical condition and safety at **coarse simulation intervals**, not expensive per-tick full simulation.
- [ ] Settlement ownership, membership, permissions, inventory and assignment UI.
- [ ] Basic bandit/hostile faction relations and settlement defense, with friendly-fire policy.
- [ ] AI behavior priorities: immediate threat > safety > assigned job > idle; recover from blocked paths and missing targets.
- [ ] NPCs use existing firearms only after verifying weapon API/animations/ammunition handling.
**Tests:** 10–20 survivors, 30+ minute gameplay, chunk unload/reload, death/recruitment persistence, pathfinding recovery, no inventory duplication.
**Exit:** recruit and command a small group, secure and defend a shelter.

## Phase 3 — Basic settlement fortification (1.0)
**Deliverables**
- [ ] Claim existing houses, warehouses and military buildings as shelters.
- [ ] Manually build barricades, gates, fences, lights, storage and defensive positions.
- [ ] Simple room/zone tagging for sleeping, medical, workshop and storage functions, without underground blueprint placement.
- [ ] Verify NPC access, permissions, repairs and defense against zombies.
- [ ] Use existing Create/Pipez/Refined Storage mechanics for optional automatic item routing; never automate construction.
**Tests:** save/reload, pathfinding, multiplayer permissions, block destruction, inventory preservation.
**Exit:** a playable fortified settlement without a custom underground placement system.

## Phase 4 — Survival infrastructure
**Deliverables**
- [ ] Audit installed Immersive Engineering, Create, Diesel Generators, Extreme Reactors, Pipez and furniture integrations.
- [ ] Audit Forge 1.20.1-compatible solar panel options, prioritize reuse, and verify energy compatibility with installed generators and batteries.
- [ ] Add solar to the 1.0 energy mix: simplified daylight/sky/weather dependence and nighttime battery use where supported; test before committing to behavior.
- [ ] Coarse power service: generation, demand, priority circuits, storage and outages; do not duplicate entire mod energy networks.
- [ ] Basic water service: pumps, storage, clean/dirty state, filtration and connection to rooms.
- [ ] Functional sinks/showers/toilets where supported by tested mods; otherwise minimal Afterfall interaction adapter.
- [ ] Room-level sanitation and ventilation status; no per-block fluid/air CFD simulation.
- [ ] Workshop/garage requirements, fuel storage, repair stations and refrigeration.
- [ ] Automated mining through installed excavator/deposit mechanics; no autonomous bunker construction.
- [ ] Maintenance and repair cost rules; machines fail gracefully when power, water or fuel is absent.
**Tests:** outages, water shortage, offline/unloaded behavior, chunk boundary connections, restart persistence and server load.
**Exit:** an existing shelter can maintain essential electricity, including solar where verified, and water with meaningful shortages and recovery.

## Phase 5 — Firearms, armor, injuries and clothing
**Deliverables**
- [ ] Verify TaCZ APIs, existing ammunition types and modpack balancing; avoid patching arbitrary internal classes without tests.
- [ ] Shared damage context: projectile, impact zone, penetration class, armor durability and resulting injury.
- [ ] Caliber is **not** a universal penetration value; ammunition characteristics and armor rating matter.
- [ ] Basic soft armor, hard plates, helmets, coverage zones and repair/replace behavior.
- [ ] NPC/player localized injuries: bleeding, fractures, impaired arm/leg use, stabilization and recovery.
- [ ] Bandages, first aid, medics and medical-room functionality.
- [ ] Clothing condition tracked separately from armor and health; optional small set of damaged textures.
- [ ] Add new ammunition definitions only through supported APIs/data packs or tested adapters.
**Tests:** deterministic damage matrix, armor degradation, saves, friendly fire, multiplayer sync, performance.
**Exit:** consistent and understandable protection/injury loop without graphic limb separation.

## Phase 6 — Vehicles and military encounters
**Deliverables**
- [ ] Prototype vehicle engine choice: evaluate installed Immersive Vehicles vs alternatives for legal content packs, collision, fuel, persistence and passengers.
- [ ] One player-drivable custom military 4x4, then cargo truck and light APC if prototype passes.
- [ ] Player-crafted vehicle parts: chassis, drivetrain, wheels/tracks, armor, electronics, fuel and spare parts.
- [ ] **Manual** vehicle workshop assembly with blueprint, tools, resource checks, placement/inspection and repair.
- [ ] Vehicle armor zones and component damage (engine, wheels, fuel, crew) using tested integration hooks.
- [ ] Worldgen bases may contain operational/damaged vehicles, fuel and spare parts.
- [ ] Limited military NPC deployments via scripted spawns and constrained movement; **do not promise general NPC driving**.
- [ ] Validate road/collision behavior in Lost Cities and DeceasedCraft environments.
**Tests:** spawn, driving, passengers, fuel, damage, save/reload, multiplayer and shader/render compatibility.
**Exit:** small reliable player-usable military vehicle roster and convincing bounded military events.

## Phase 7 — Gameplay loop and 1.0 hardening
**Playable loop:** scavenge a ruined city → recruit survivors → secure a shelter → fortify an existing shelter → supply utilities → repair/equip vehicles → defend against zombies/bandits → explore higher-risk sites.
- [ ] Integrate tutorial/quest cues, configuration defaults and progression pacing.
- [ ] Balance loot, resources, ammunition, fuel, food, construction costs and injury recovery.
- [ ] Test new world, existing-world upgrade, full restart, death/respawn and multiplayer.
- [ ] Test full DeceasedCraft 5.11.23 profile with reproducible manifest and explicit known baseline exceptions.
- [ ] Conduct human Windows client playtests for UI, vehicles, shader rendering and controls.
- [ ] Publish changelog, install/upgrade instructions, compatibility matrix and tested build artifact.
**1.0 exit:** no known critical regressions in the supported profile; core survival loop can be completed repeatedly; saved worlds remain playable.

## Post-1.0 expansions (not release blockers)
### Underground modular bunkers
Manual excavation, master blueprints, ghost previews, per-room resource gates, corridors, multi-floor construction, room validation and underground cutaway views. No automated NPC construction.

### Advanced society and simulation
NPC invention and advanced research, complex relationships, dynamic economies, dozens of jobs, adaptive zombie evolution, structural collapse and large-scale autonomous world reconstruction.

### SCP content — entire workstream deferred
Optional SCP Foundation faction, MTF units, Chaos Insurgency, containment Sites with surface and underground residential/engineering/research floors, SCP anomalies, classified access, containment events and research. No implementation or dependency integration before 1.0; revisit only after core apocalypse gameplay is stable.

### Military operations
Autonomous road navigation, coordinated convoys, tactical commanders, air support, regional campaigns, complex military logistics and larger vehicle fleets.
### Engineering and industry
Advanced nuclear reactor/grid operation, substations, pressure-based plumbing, wastewater propagation, detailed HVAC, refrigeration, tunnel-boring machines and extensive production chains.
### Medical and visual realism
Visible dismemberment, detachable limbs, prosthetics, animation adaptation, surgery, rehabilitation, location-specific clothing tears and richer trauma.
### Living world and reconstruction
NPC government, faction diplomacy, independent settlement expansion, construction automation **only if separately approved**, large-scale reconstruction, economic networks and hundreds of structure variants.
### Vehicle simulation
Advanced suspension, tracked physics, realistic component interactions, detailed deformation and optional custom vehicle engine only if existing frameworks prove insufficient.

## Dependencies and implementation order
0 → (1 + 2 small vertical slice) → 3 → 4 → 5 → 6 → 7. Some integration research can run in parallel, but never promote untested subsystems into the release profile.
**First vertical slice:** one military checkpoint + one recruitable survivor + one fortified existing shelter + one working generator or solar system + one drivable vehicle; save/reload all five in the full pack.

## Open technical decisions (must be measured, not guessed)
- Which vehicle framework supports custom packs and stable Forge 1.20.1 multiplayer under this modpack?
- Which existing NPC system is best suited for recruitment and jobs without conflicting with bandits?
- Which power/water APIs are safe to integrate, and what should remain simulated at room level?
- What legal method can provision the exact DeceasedCraft version for CI?
- What FPS/TPS and memory budget is acceptable for 10–20 NPCs, a small bunker and military checkpoint?
