# Afterfall

Afterfall is a Minecraft zombie-apocalypse survival project. **Current development target: Minecraft 1.21.1, NeoForge, Java 21.** The repository began as a Minecraft 1.20.1 Forge scaffold. The 1.21.1 migration builds, and its dedicated server and Windows client have launched. The Alpha 1 branch has opt-in district broadcasts, first aid and scavenging. See `docs/PHASE0.md` for the baseline.

The intended delivery is a curated modpack plus a custom Afterfall integration mod. Reuse compatible existing mods where practical; do not assume DeceasedCraft 1.20.1 mods can run on 1.21.1.

See [Field kit](docs/FIELD.md) for the terminal recipe, squad orders and optional first-person camera.

For parkour and sound, use **NeoForge 21.1.248** and the [field operations profile](docs/OPERATIONS.md). It also covers surveillance, lighting, reconnaissance and squad tactics.

## Outbreak population

**Use a fresh world or a backup copy.** Enabling alpha1Outbreak filters every dimension, including mobs loaded from disk. Existing animals, pets, bosses and other mobs can disappear permanently on save. Turning the option off does not restore them. Keep this profile separate from ordinary worlds.

Only Afterfall infected and human survivors appear as mobs. Players, armor stands, dropped items and vehicles that are not mobs remain available. Infected use custom strain models and hunt survivors and players. Villages keep their buildings. Their resident spawns become relief workers or medics, and iron golem spawns become guards. Survivors use the Afterfall squad models and have no villager trades. Patrol, treatment, alarms, shelter and infection use these NPCs.

See [Field rescue](docs/FIELD_RESCUE.md) for dragging and reviving survivors and players with field bandages.

See [Infected and armor](docs/INFECTED.md) for the roster and progression. The [native injury and ragdoll preview](docs/ANATOMY.md) covers activation, affected models and test scenarios.

## Try the Alpha 1 preview

1. Run `.\gradlew runClient` on Windows once, close the game, then set `alpha1Outbreak = true` in `run/client/config/afterfall-common.toml`. Restart the client. On a dedicated server, use its config folder and restart the server.
2. Start a fresh Overworld for Day 1. Read the daily bulletin or type `/afterfall status` at any time to check the local district.
3. When injured, empty both hands, crouch and right-click a medic. A successful visit restores up to two hearts. Medics draw from a shared, limited district supply. They pause care when alerted or in danger.
4. A direct zombie hit dealing at least one heart of damage can start a bleeding wound. Check `/afterfall status` for the remaining time. A medic can stop the bleeding even at full health.
5. Find field bandages in village house, abandoned mineshaft and shipwreck supply chests. You can also combine one wool carpet of any color and shears in the crafting grid. Hold Use for two seconds to stop bleeding and restore up to one heart. A successful bandage has a five-second cooldown.
6. Listen for local distress calls. An injured survivor can warn you and nearby survivors of a zombie attack. First aid resumes once the medic feels safe, provided the district still has supplies.
7. Use `/afterfall status` in any dimension to check food, fatigue and active bleeding. Only the Overworld has district reception. By default you get tired after 20 minutes of vanilla time since rest. After 40 minutes, sprinting costs extra food. Sleep to recover. Set `fatigueMinutes` to change the time per stage, or 0 to disable fatigue. The value is measured in game ticks at 20 TPS.
8. Water appears only if the server already has compatible, enabled hydration data for your player. The base preview does not install a thirst mod.

### Noise and pursuit

In the Overworld, sprinting attracts nearby idle zombies within 10 blocks. Closing a container or breaking a block can draw them from 18 blocks. Explosions reach 24. A group investigates the last sound position. Vanilla vision and combat take over when it finds a target. Listeners can hear walking up to 26 blocks away. Crouch to avoid footstep noise. The listener skips Creative, Spectator and profiles with Zombie Awareness.

### Infection preview

Enable both `alpha1Outbreak` and `infection` in the common config. Leave Contagion out of this profile. A grab slows you briefly. Break away or knock the zombie back to avoid a follow-up bite in the next three seconds. Bleeding while making a close melee kill also risks exposure. Inspect your condition with `/afterfall status`.

Combine one paper, one charcoal and one sugar in the crafting grid for a field suppressant. Use it on yourself or crouch and use it on a survivor. Crouch and interact with paper to examine a survivor for free. An infected survivor steps away from clinic and supply duties until suppressed. A dose pauses the one-hour clock for 30 minutes of loaded play. Healthy or already suppressed patients keep the dose. Renew after expiry. At the deadline the player takes recurring critical damage and an untreated survivor turns. These times are provisional. Wound care is still needed separately.

### Request district support

In Survival or Adventure, point at an Overworld bell within four blocks and run `/afterfall status`. Open chat again without looking away and click a blue service. You can also type the command below. No operator permissions are required.

| Request | What happens | Calls available before any use, open / strained / isolated |
| --- | --- | --- |
| `/afterfall request police` | An idle guard targets a visible infected. | 2 / 1 / 0 |
| `/afterfall request hospital` | A free adult medic issues a field bandage. This reserve is separate from direct treatment. | 2 / 1 / 0 |
| `/afterfall request military` | An available relief worker issues one cooked beef ration. | 2 / 2 / 1 |

With infection enabled, use `/afterfall request suppressant` at the same bell to request a dose from a medic. This spends one hospital call from the bandage reserve.

A blue option has a responder available now. A gray option can still show supply remaining while its responder is unavailable. The server checks again when you click. Opening the menu never directs a patrol.

Responders must be within 16 blocks of the bell. Frightened survivors cannot help. A visible active zombie within eight blocks can interrupt direct aid and deliveries even before the next AI update. At eight nearby zombies the desk suspends service regardless of cover. Each call uses one unit from the bell's district only on success. Earlier calls count against later limits. Every service closes when the district goes offline. Bells serve as dispatch points.

Existing worlds use their current day and vanilla rest statistics. Service closures survive time rewinds. Use a test world. Dedicated facilities and staff are still pending. See [the test plan](docs/TESTING.md) for repeatable checks.

### Measure performance on your PC

Launch `.\gradlew runClient -Palpha1Profile` from PowerShell. Load a test save and enter `/afterfallprofile`. Play for 60 seconds without pausing. The result appears in chat and in `run/client/logs/latest.log` under `AF_PROFILE`. Use `/afterfallprofile cancel` to discard a sample. This client-only command is available in the profiling build. The normal client launch and distributed mod do not run the recorder.

Compare the same route before and after enabling the preview. See [TESTING.md](docs/TESTING.md) for the settings to record and how to interpret slow frames.

## Development scope

Core goals for 1.0: an early-outbreak survival loop, zombies, scavenging and injuries, military/civilian presence, functional utilities, vehicles, survivor squads, and guided NPC settlement planning/construction using reusable building blueprints and delegated officers. The full scope and technical feasibility require validation through prototypes. No new brainstormed features should be treated as approved commitments without an explicit roadmap decision.

**Excluded from the active roadmap:** SCP/anomaly/containment factions and related features, including optional post-1.0 work. Ordinary military, hospitals, quarantine and outbreak-related research are still eligible.

Post-1.0 candidates include more advanced physics-driven living knockdowns, intentionally poor zombie hazard awareness, NPC driving and cooperative heavy-object carrying. They are not 1.0 release blockers.

## AI development and handoff rules

These rules apply equally when work is done with Grok, Claude, Codex, ChatGPT, or by hand.

1. **GitHub is the source of truth for committed work.** Verify branch, commit and file contents before claiming a feature exists. Distinguish proposed designs, uncommitted local work, committed code, and tested behavior.
2. **Work on feature branches, not `main`.** Use focused commits and pull requests. Never overwrite another contributor's uncommitted changes.
3. **Finish and verify the NeoForge 1.21.1 / Java 21 migration first.** Require a successful Gradle build and development-client launch before implementing substantial gameplay features. Do not silently revert to Forge 1.20.1.
4. **Audit before rebuilding.** Examine the developer's custom Autopilot, the original MineColonies Autopilot for documented behavior/licensing, MineColonies Overhaul, Kingdoms & Crowns, Hunters & Gates, and relevant third-party mods. Record compatibility, dependencies, licenses, tested functionality, adaptation effort, and build-vs-reuse recommendation.
5. **Test and document evidence.** Record exact commands, environment, test outcomes, crash logs and limitations. A compiling mod is not proof of working gameplay. Verify save/reload, client/server boundaries and performance as appropriate.
6. **Keep a handoff file** at `docs/HANDOFF.md` whenever meaningful work is completed. Include current branch/commit, changed files, implemented vs unimplemented features, tests actually run and results, known bugs, decisions, next steps and blockers. Update it before switching AI assistants.
7. **Respect scope and licenses.** Do not add speculative features, reintroduce excluded content, copy proprietary assets/code, or bundle third-party mod JARs without appropriate permission.
8. **Avoid performance regressions.** Profile zombie AI, NPC simulation, rendering, physics and world generation on representative scenes; track FPS, TPS and memory when feasible.

## Roadmap status

`docs/ROADMAP.md` on this branch is the proposed **Minecraft 1.21.1 / NeoForge / Java 21** plan. It becomes the shared checklist for Grok, Claude, Codex and ChatGPT only after this pull request is reviewed and merged. The owner authorized Alpha 1 prototyping on the feature branch while review is pending. Keep previews off by default.

The 1.20.1 Forge roadmap on `main` is obsolete. Pull request #1 only removes SCP text from that obsolete plan; this rewrite replaces that file and keeps SCP out of 1.0 and post-1.0. Do not merge #1 after this roadmap lands.

`docs/REUSE_AUDIT.md` records what was actually inspected. `docs/PHASE0.md` holds the Phase 0 evidence and pack manifest. `docs/TESTING.md` has the current checks, with the legacy 1.20.1 note kept below them. `docs/HANDOFF.md` is the latest assistant handoff.

## Testing

Use the Gradle wrapper. Confirm the selected NeoForge mod profile and Windows client actually launch; then add targeted tests and compatibility checks for each feature. Do not report successful builds or game tests without execution evidence.

See `docs/ROADMAP.md` (proposed 1.21.1 plan, pending review), `docs/REUSE_AUDIT.md`, `docs/PHASE0.md`, `docs/HANDOFF.md`, and `docs/TESTING.md`.
