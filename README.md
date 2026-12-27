# Afterfall

Afterfall is a Minecraft zombie-apocalypse survival project. **Current development target: Minecraft 1.21.1, NeoForge, Java 21.** The repository began as a Minecraft 1.20.1 Forge scaffold. The 1.21.1 migration builds, and its dedicated server and Windows client have launched. The Alpha 1 branch has opt-in district broadcasts, first aid and scavenging. See `docs/PHASE0.md` for the baseline.

The intended delivery is a curated modpack plus a custom Afterfall integration mod. Reuse compatible existing mods where practical; do not assume DeceasedCraft 1.20.1 mods can run on 1.21.1.

## Try the Alpha 1 preview

1. Run `.\gradlew runClient` on Windows once, close the game, then set `alpha1Outbreak = true` in `run/client/config/afterfall-common.toml`. Restart the client. On a dedicated server, use its config folder and restart the server.
2. Start a fresh Overworld for Day 1. Read the daily bulletin or type `/afterfall status` to check your district. Treatment kits and take-home hospital supplies run out separately. The report keeps the local collapse stage visible when either runs out. If you're bleeding or infected, it points you to remaining supplies or a field recipe when needed.
3. When injured, empty both hands, crouch and right-click an adult cleric villager. A successful visit restores up to two hearts. Normal right-click trading is unchanged. Clerics draw from a shared, limited district supply. They pause care when alerted or in danger.
4. A direct zombie hit dealing at least one heart of damage can start a bleeding wound. Check `/afterfall status` for the remaining time. A cleric can stop the bleeding even at full health.
5. Find field bandages in village house, abandoned mineshaft and shipwreck supply chests. You can also combine one wool carpet of any color and shears in the crafting grid. Hold Use for two seconds to stop bleeding and restore up to one heart. Watch the progress above the hotbar. Release early to keep the bandage and restart later. A soft cloth sound confirms treatment and starts a five-second cooldown.
6. Watch for gold distress calls in chat. An injured villager can warn you and nearby villagers of a zombie attack. First aid resumes once the cleric feels safe, provided the district still has supplies.
7. Use `/afterfall status` in any dimension to check food, fatigue and active bleeding. Only the Overworld has district reception. By default you get tired after 20 minutes of vanilla time since rest. After 40 minutes, sprinting costs extra food. Sleep to recover. Set `fatigueMinutes` to change the time per stage, or 0 to disable fatigue. The value is measured in game ticks at 20 TPS.
8. Water appears only if the server already has compatible, enabled hydration data for your player. The base preview does not install a thirst mod.

### Noise and pursuit

In the Overworld, sprinting attracts nearby idle zombies within 10 blocks. Closing a container or breaking a block can draw them from 18 blocks. Explosions reach 24. A group investigates the last sound position. Vanilla vision and combat take over when it finds a target. Walking lets you move quietly. Separate sounds can alert different groups at the same time. For five ticks, the local listener ignores repeats within four blocks unless the new sound carries farther. It handles up to eight searches in that window. The listener skips Creative, Spectator and profiles with Zombie Awareness.

### Infection preview

Enable both `alpha1Outbreak` and `infection` in the common config. Leave Contagion out of this profile. A grab slows you briefly. Break contact or knock the zombie back to avoid a follow-up bite in the next three seconds. Other zombies can still scratch you, but only the original attacker can complete that bite. Bleeding while making a close melee kill also risks exposure. Inspect your condition with `/afterfall status`.

Combine one paper, one charcoal and one sugar in the crafting grid for a field suppressant. Use it on yourself or crouch and use it on a villager. Crouch and interact with paper to examine a villager for free. An infected villager steps away from clinic and supply duties until suppressed. A dose pauses the one-hour clock for 30 minutes of loaded play. Healthy or already suppressed patients keep the dose. When the dose wears off, a message shows how long you have left. Renew after expiry. At the deadline the player takes recurring critical damage and an untreated villager turns. These times are provisional. Wound care is still needed separately.

### Meet the emergency team

In a test world, set both `alpha1Outbreak = true` and `emergencyPersonnel = true` on the server, then restart. Both settings default to false. Look for an inhabited village early in the outbreak. An adult villager needs to remember a nearby meeting bell with room for a team. Discovery checks loaded residents about every ten seconds. A bell by itself cannot summon help.

The first suitable bell in an open or strained 512×512 district receives one team. The district records this assignment even if the team later dies or the bell breaks. There are no replacement spawns. Right-click a responder with an empty hand for instructions. Use the assigned bell for supply and police calls.

| Uniform | Duty |
| --- | --- |
| Navy, gold shield | The police officer defends at close range and takes dispatch calls for visible zombies. |
| Teal, white vest and mask | Crouch and interact with both hands empty for care from the field medic. The medic also runs hospital dispatch. |
| Olive camouflage | The relief soldier guards the post and issues rations when safe. |
| Orange reflective jacket | The rescue worker alerts nearby villagers and players to visible zombies. |

Medics and rescue workers try to evade zombies. Danger can interrupt service. When infection is enabled, active infection takes a responder off duty. Suppression can return them to service. Losing the bell or reaching district closure stops service. The uniform and held gear identify a role and do not refill supplies. Police and soldiers use temporary melee equipment. Leave `emergencyPersonnel` off to use the original cleric, villager and golem preview.

### Request district support

In Survival or Adventure, point at an Overworld bell within four blocks and run `/afterfall status`. The report and service menu use the bell's district, even across a boundary. Daily broadcasts still use your location. Open chat again without looking away and click a blue service. You can also type the command below. No operator permissions are required.

| Request | What happens | Calls available before any use, open / strained / isolated |
| --- | --- | --- |
| `/afterfall request police` | An idle officer targets a visible zombie. With personnel off, an idle village golem responds. | 2 / 1 / 0 |
| `/afterfall request hospital` | A free medic or fallback cleric issues a field bandage. This reserve is separate from direct treatment. | 2 / 1 / 0 |
| `/afterfall request military` | A relief soldier or fallback non-cleric adult issues one cooked beef ration. | 2 / 2 / 1 |

With infection enabled, use `/afterfall request suppressant` at the same bell to request a dose from medical staff. This spends one hospital call from the bandage reserve.

A blue option has a responder available now. A gray option can still show supply remaining while its responder is unavailable. The server checks again when you click. Opening the menu never directs a patrol.

Responders must be within 16 blocks of the bell. Sleeping, trading or frightened villagers cannot help. A visible active zombie within eight blocks can interrupt direct aid and deliveries even before the next AI update. At eight nearby zombies the desk suspends service regardless of cover. Each call uses one unit from the bell's district only on success. Earlier calls count against later limits. Every service closes when the district goes offline. With personnel enabled, a missing team member cannot be replaced by a vanilla villager or golem.

Existing worlds use their current day and vanilla rest statistics. Service closures survive time rewinds. Use a test world. Dedicated buildings are still pending. See [the test plan](docs/TESTING.md) for repeatable checks.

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

## License

Afterfall is licensed under the [GNU General Public License version 3 only](LICENSE) (SPDX `GPL-3.0-only`). Third-party dependencies retain their own licenses. When distributing a build, include the license and applicable notices and provide the corresponding source for that build under GPLv3 section 6.
