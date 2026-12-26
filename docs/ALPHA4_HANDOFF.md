# Alpha 4 settlement persistence

2026-12-26 · Independent foundation on codex/alpha4-survivors from draft #6 at ebf4c2d.
Earlier phases and every roadmap exit gate remain open. No integration into main.

## Scope

- Server callers use SettlementData.get(server) for each operation on the server thread. The existing alpha4Settlements switch defaults off and skips even opening storage. Do not retain a handle across configuration changes. No automatic registration, commands, spawns or world ticks yet.
- Supply a stable survivor UUID once, including on entity reattachment. Register first, then recruit by ID after the caller checks authority and consent. One optional home per survivor prevents duplicate membership across player and faction sites. Profiles store independent skills (0–10), unmet needs (0–100), role and personality. Starting skills are provisional.
- Overworld data/afterfall_settlements.dat uses Version 1 and stable enum names. Existing saves and district data are untouched. Unknown versions, duplicate IDs, dangling membership and invalid profiles disable access to the decoded ledger. Keep a backup before any experiments.
- Each site has an owner kind and UUID, Overworld X/Z and an optional active project. Supply one project on founding. Checkpoints use absolute completed units tied to that site and project. Duplicate, stale and excessive updates fail. There is no executor, material accounting, queue or simulation yet.
- Reviewed ROADMAP, HANDOFF, Alpha 2 utility handoff, PR #6 and REUSE_AUDIT. Original code only. No MineColonies dependency. Before adapting Colony Autopilot, verify revision, files, dependencies and GPL compatibility, record provenance and dated changes, preserve notices and distribute corresponding source as required by the audit.

## Evidence and next steps

Java 21, Minecraft 1.21.1, NeoForge 21.1.235. Three direct roster checks passed first. Offline Gradle build with --max-workers=1 --no-parallel --no-daemon --no-configuration-cache passed 25/25 JUnit tests including five settlement tests. Compressed NBT reopened two sites 5,000 blocks apart at 4/12 and 8/12. Both resumed to 5/12 and 9/12 through a second codec round trip. Tests also cover duplicate registration, cross-site recruitment, unsupported versions and orphan records.

Local evidence in B:\Dev\Evidence\af4-npc and logs in B:\Dev\Logs\af4-npc.

## First live identity and dedicated restart baseline (1a678b4)

The [f766c50 branch run](https://github.com/anjo7778/Afterfall/actions/runs/51933170570) passed all 35 required GameTests, including DimensionDataStorage reopening. PRs #5 and #6 remain open. This branch stays independent of the Phase 2, 3 and 5 trials.

Use SettlementData.register(villager, ...), recruit(villager, home) and resolve(villager) for live villagers. These server-thread entry points check the currently indexed instance and config on every call. The saved vanilla UUID is the survivor ID. Resolution performs one map lookup, never spawns an entity and never retains the old object. Losing a loaded reference leaves the membership intact. A caller still has to check authority and consent. No save format change.

Run the dedicated fixture separately from the normal build with Java 21 and NeoForge 21.1.235.

```sh
./gradlew alpha4RestartCheck -Palpha4RestartCheck --no-daemon --no-parallel --max-workers=1 --no-configuration-cache
```

Only that profile includes src/alpha4Check. It creates a fresh build/alpha4-world-* directory, selects loopback ports, and runs three sequential server JVMs against one disposable flat world. The normal push workflow runs the ordinary build and GameTests. It does not launch this profile.

| Server | Phase 4 | Observed result |
| --- | --- | --- |
| 1 | On | Registered two villagers and recruited one per site. Projects resumed from 4/12 and 5/12 to 5/12 and 6/12. |
| 2 | Off | Both entities survived. Registration, recruitment and profile access were unavailable. The ledger matched the first save byte for byte. |
| 3 | On | Restored both owners, memberships, profiles and projects at 5/12 and 6/12. Work advanced to 6/12 and 7/12. |

Every pass removed both chunk tickets, observed both chunks absent and both entities removed with UNLOADED_TO_CHUNK, then reloaded distinct objects with the same UUIDs. Each site had one villager in the test area. The enabled ledger held exactly two citizens and two sites. Duplicate registration, cross-recruitment, stale references and repeated checkpoints failed.

These are scripted, stationary vanilla villagers at X 4008 and 12008, Z 4008. Player and faction owners are fixture IDs. No client joined. Work units are scripted and no blueprint blocks were placed. This verifies the persistence path on a development server. Keep phase gates open pending death and conversion rules, guided construction with material debits, distant simulation and production-server checks. Wait for stable responder identity, utility, warehouse and placement contracts before linking other phases.

The original baseline used loopback ports 56066, 51206 and 51246. Unload ticks were 61, 62 and 62. Reload checks passed at ticks 101, 105 and 102. Logs are in B:\Dev\Evidence\af4-npc\restart-8044751668696045333. The initial script failed before launch on Groovy filename interpolation. The first complete run used the default flat preset fallback. The verified rerun supplies explicit terrain layers and logged no server errors.

## Civilian recruitment baseline (7968f4a)

The [1a678b4 workflow](https://github.com/anjo7778/Afterfall/actions/runs/51934749048) passed 35/35 server GameTests before this change. PR #6 remains open. This slice uses existing Afterfall safety checks and vanilla villagers without importing Colony Autopilot or adding dependencies.

1. In a disposable world enable only `alpha4Settlements=true` in config/afterfall-common.toml. Restart. Leave the switch off to preserve ordinary interaction.
2. In the Overworld, find an awake, unemployed adult vanilla villager. Approach within normal interaction range with a clear view. Wait for trading, panic, nearby threats and active unsuppressed infection to clear.
3. Crouch with emeralds in the main hand and an empty offhand, then Use on the villager. Success costs one emerald in Survival. Creative keeps its stack. Ordinary trading, paper inspection, suppressant use and empty-hand medical care keep their gestures.
4. The first hire founds a player settlement at the villager's X/Z with no active project. Further hires join the owner's single player settlement. Repeated offers and poaching attempts fail without charging. If several player sites already exist, the offer fails until destination selection is implemented.

A new hire starts as a civilian with civilian skills, zero unmet needs and a personality derived from the entity UUID. Existing unassigned profiles keep their saved role, skills, needs and personality. The civilian baseline excluded responders. See the finite personnel update below. This establishes membership only. Villagers retain vanilla movement and jobs. No forced following, blocks, supply sim or automatic staffing.

### Scripted dedicated regression

The restart profile now uses three villagers across the original two chunks. FakePlayer.interactOn enters the registered NeoForge listener. A pre-registered police survivor joined an existing project and a fresh civilian founded another player's site. A military survivor remained with the faction. Baby, employed, distant and occupied-offhand checks preceded the first civilian hire. Successful offers charged one emerald each. Repeats cost zero. Profile, role, settlement ownership, membership and project checks passed before and after unload in each enabled JVM. The disabled pass returned vanilla PASS and preserved the file byte for byte. All three JVMs restored three separate villagers at tick 102 on loopback ports 65525, 58985 and 57070. This is simulated player evidence only.

### Integrated Survival client evidence

Run `./gradlew runClient -Palpha4ClientCheck --no-daemon --no-parallel --max-workers=1 --no-configuration-cache` separately. Only this profile adds src/alpha4Client. Each run creates a new build/alpha4-client-* directory. Avoid mixing test profiles.

On seed 7211, the client aimed at a naturally generated unemployed adult at (-948, 63, -463) and used the crouch and Use controls twice. The client received “Civilian joined you. Your settlement starts here.” followed by “I already belong to a settlement.” The integrated server checked one survivor matching the targeted UUID, one player-owned site and the membership link. Both sides saw two of three emeralds remaining.

This automated check supplied three emeralds and teleported the player to the village and then beside an eligible adult. It did not spawn, freeze or edit villagers, assign membership directly or change the terrain. Timing depends on natural movement, safety and job acquisition. The client run covered the real gameplay interaction. The separate dedicated fixture covered unload and restart. No manual playthrough, unaided emerald acquisition or remote multiplayer client is claimed. Generation produced a server lag warning under concurrent load. This is not a performance measurement.

Evidence is under B:\Dev\Evidence\af4-npc\recruit-2749981330284593152. Next check two connected players racing to recruit one survivor, repeat with Alpha 1 medical and danger conditions, then settle death, conversion and job rules before adding commands or autonomous work. Earlier phase gates stay open.

Normal local build passed 27/27 unit tests. The gameplay JAR includes Recruitment and excludes both Alpha 4 acceptance fixtures.

## Finite police and military recruitment

Based on the [7968f4a civilian milestone](https://github.com/anjo7778/Afterfall/actions/runs/51936579099). No changes to PR #6 or its base. This branch reuses Afterfall's own ResponseTeam, Responder, LocalResponders and district history. No external code or new dependency.

Enable `alpha4Settlements`, `alpha1Outbreak` and `emergencyPersonnel` in a disposable world. All default off. Find a staffed village bell while services are operating. Use an empty hand to check the post, then crouch and Use with an emerald in the main hand and an empty offhand. A successful Survival offer costs one emerald. **Taking an officer or soldier permanently vacates that post.** There is no dismissal or replacement mechanism yet. The bell loses the corresponding officer dispatch or relief ration service.

| Existing personnel | Settlement role | Construction | Policing | Combat | Retained equipment |
| --- | --- | ---: | ---: | ---: | --- |
| Police officer | Police | 2 | 7 | 4 | Wooden sword |
| Relief soldier | Military | 2 | 3 | 8 | Iron sword |

The original custom entity stays in the world with its UUID, uniform and gear. It stops navigating to the post. The existing post tag is absent on the next save, so the vacancy persists even with settlements subsequently disabled. The district deployment stays spent. Saved matching specialist profiles retain their training, needs and personality. Incompatible profiles are rejected without payment. Ordinary unemployed villagers still enter as civilians. Their temporary recruitment path does not create police or soldiers.

The server checks live identity, range and sight, the role, enabled services, posted district, loaded bell, duty status, target, alerts and nearby threats. Sleeping, disabled AI, riding, passengers and unsuppressed infection also block transfers. Medic and rescue roles remain reserved. Duplicate and rival offers cannot move the survivor or charge again. Commit and payment happen on the server thread. No save schema change.

### Scripted dedicated server

The one-worker `alpha4RestartCheck -Palpha4RestartCheck` profile now enables personnel, outbreak and infection. On a flat world it placed a bell and called the production one-time team deployment. FakePlayer interactions tested refusal with AI disabled, a live target or unsuppressed infection. After suppression, two successful transfers cost exactly two emeralds. The same owner and a competing simulated player retried without paying. Medic and rescue offers failed. The existing civilian fixture also ran, for five total survivors and three sites.

Three sequential JVMs used loopback ports 55299, 58467 and 58046. All three observed chunk unload and restored the four custom entities at tick 102. The same officer (c75b744d-db9b-4251-9425-ff731e6fc7e9) and soldier (8509986a-ff73-4c8a-84bc-2e27755a3fd9) kept their gear, lost their post restrictions and stayed off duty. Their matching roles, skills and player settlement were checked on both enabled passes. The middle disabled pass left the ledger byte-identical. No replacement team spawned and the medic and rescue worker kept their posts. The two existing construction checkpoints resumed.

### Integrated Survival client

Run `./gradlew runClient -Palpha4ClientCheck -Palpha4StaffCheck --no-daemon --no-parallel --max-workers=1 --no-configuration-cache` separately from other profiles. Omit the second property for the civilian scenario.

The first personnel client attempt timed out. An empty offhand interaction after the emerald offer sent an extra membership reply. The responder now ignores that follow-up. The client fails on excess replies. The dedicated fixture also checks the offhand result directly.

On seed 7211 the rerun used the generated police officer at (-938, 64, -459) and relief soldier at (-934, 62, -460). Four Use inputs produced exactly four replies. The officer founded a settlement, the next offer was refused, the soldier joined that settlement and the fourth offer was refused. Both sides ended with one of three emeralds. Server checks matched both targeted IDs, expected skills and roles, one player owner and no continuing duty or post restriction.

This was an automated integrated Survival client. It supplied three emeralds and teleported the player to the village and beside each target. The normal personnel system deployed the team. The test did not spawn or immobilize guards or write membership. The restart fixture above used different entities and simulated players. World generation logged a lag warning under concurrent load. No performance claim.

### Remaining work

At the finite recruitment milestone, transfers granted membership and released duty. The next section adds player-issued orders. The existing responder class still depends on the Alpha 1 and personnel flags for AI. New civilian recruitment still uses the temporary vanilla path. The fee, availability criteria and permanent vacancies are preview choices. Next test real multiplayer contention and decide death, conversion, officer reassignment, service loss and save recovery rules. Separate entity, settlement and player saves have no cross-file crash transaction. Earlier roadmap gates remain open.

Final dedicated logs and integrated client evidence are in B:\Dev\Evidence\af4-npc\personnel-14016848670432897791.

Normal build passed 28/28 JUnit tests. The gameplay JAR excludes both restart fixtures and the client check.

## Squad commands for recruited police and relief soldiers

Starting point [f125fc5](https://github.com/anjo7778/Afterfall/actions/runs/51939023100). The three preview switches remain off by default. Enable `alpha1Outbreak`, `emergencyPersonnel` and `alpha4Settlements`, then recruit an available officer or relief soldier. Use an empty hand on your recruit or type `/afterfall squad` for help. No operator permission required.

Each command applies to your available recruited guards within 16 blocks of you in the Overworld. The response gives the number who accepted. Orders do not propagate to unloaded or distant guards. Reissue the order when they are back in range.

| Command | Behavior |
| --- | --- |
| `/afterfall squad follow` | Cancel combat and walk to the owner, stopping within two blocks. Pause if the owner is absent, dead, spectating, in another dimension or beyond 24 blocks. Resume when close again. |
| `/afterfall squad hold` | Cancel pursuit, stand at the current block and walk back after displacement. Ignore threats. |
| `/afterfall squad defend` | Guard the current block, engage visible zombie threats within the role's radius (police 4, soldier 9), then return. |

Orders use vanilla movement and the existing melee goal. Follow refreshes paths at most twice a second. Threat acquisition is staggered once a second using the existing capped zombie search. Return paths require a loaded anchor within 24 blocks. There is no teleport, chunk ticket or offline simulation. Obstacles and collisions can separate guards. Defend is a stationary order, without player targeting or general hostile-mob targeting.

The server checks each entity against the matching survivor role and player-owned settlement. Faction membership, another owner, civilian roles, bell personnel and unavailable responders fail closed. The optional AfterfallSquadV1 entity tag stores mode, issuer and anchor. A missing or invalid order leaves the guard idle. The settlement ledger remains the permission source during execution. The saved order survives temporary gate changes. No changes to the ledger format.

### Dedicated restart and ownership checks

Run `./gradlew alpha4RestartCheck -Palpha4RestartCheck --max-workers=1 --no-parallel --no-daemon --no-configuration-cache` in a disposable checkout. This uses scripted players, a stationary husk and two transferred responders from the real deployment system. The fixture places its leader in the level and moves that player between two destinations. It never teleports guards.

The initial run caught a conflict with the rescue alarm. The recruitment safety hold blocked Defend even for transferred guards. Recruitment still respects alerts. Recruited guards now accept orders during a warning while unsuppressed infection and other duty restrictions still pause action. The regression requires both guards to be alerted before issuing Defend.

- Port 58546. A rival and an owner outside command range both received zero. Police and soldier held for 45 ticks without moving or attacking. A rival could not override Defend. A real melee hit reduced the husk to 13.112 health at fixture tick 73. Both guards reached within three blocks of the simulated owner at two successive destinations in 55 ticks total. The owner then disconnected from the level. Follow survived unload.
- Port 50208. Both entities retained Follow while Alpha 4 was disabled. A new order was rejected and the ledger stayed byte-identical.
- Port 50262. Both guards reopened with Follow. The owner switched to Defend and both retained that order across chunk unload and reload. Original identity, membership, gear, finite staffing and existing checkpoint assertions passed throughout. No order was given to the medic or rescue worker.

Unit tests additionally check each role, rival and faction ownership, unassigned and unknown IDs, all mode/issuer/anchor round trips and missing or malformed data. This does not cover two real network clients racing to issue orders.

### Integrated client check

Run the staff client command above with both client and staff properties. The automated Survival client on seed 7211 hired the generated officer and relief soldier. It sent all three squad commands through the player connection. Each reply confirmed two guards. The integrated server verified both Defend orders and the issuer. The fixture supplied the emeralds and positioned the player. Movement and melee were verified separately on the dedicated server. Concurrent load caused a lag warning during world generation. This is functional evidence only.

Local evidence is in B:\Dev\Evidence\af4-npc\squad-11424422903337004432. Next test remote multiplayer, obstacles, active combat across dimension changes and long-running pathfinding cost before expanding behaviors. No roadmap gate changed.

Normal build passed 31/31 unit tests. The gameplay JAR includes SquadOrder and excludes the client and restart fixtures.

## Guided construction preview

Starting point [dcb6c60](https://github.com/anjo7778/Afterfall/actions/runs/51942257790). Reviewed the roadmap, existing Alpha 4 work, PRs, feature heads and REUSE_AUDIT. This uses an original small planner with versioned layer patterns and vanilla materials. No MineColonies dependency or Colony Autopilot source import. The preview deliberately keeps placements under player control.

### Play in a disposable Overworld

Enable `alpha4Settlements` and recruit a civilian. No Alpha 1 switches or operator privileges required. Each command addresses your single player-owned settlement. Aim at the top face of the center ground block within 32 horizontal blocks of the settlement origin. Choose a level, clear site.

| Command | Effect |
| --- | --- |
| `/afterfall build queue barricade` | Reserve a three-block east-west line centered above the selection. Costs three cobblestone. |
| `/afterfall build queue shelter` | Reserve a 3×3 footprint, three blocks high. Four two-block oak posts use eight oak logs. The roof uses nine oak planks. |
| `/afterfall build status` | List each site's center, progress, outstanding materials and next block coordinates. |
| `/afterfall build work` | In Survival, hold the requested plain block in the main hand. Authorize one placement in slot 1. Move to see each cell within reach, including around the roof edges. |
| `/afterfall build cancel <slot>` | Remove a 1-based slot. Placed blocks remain, with no refund. The next project moves up. |

Each settlement has up to four sites, in placement order. Queueing spends nothing. The full footprint is checked for overlap with queued sites across settlements, including the shelter interior. Completion or cancellation frees that claim. These are planning reservations only. They do not protect terrain against other players. A missing previous block or foundation pauses work until manually repaired. The planner never clears a blocked cell.

An awake, available recruited civilian from the same settlement with positive construction skill must be within eight blocks of the next placement. Threats, panic, trade and illness can pause work. The worker swings and the server applies the owner's held block through ItemStack.useOn with placement events, permissions, reach and visibility checks. The worker is a local prerequisite. It does not yet walk to the site, fetch stock or build while the player is away. Each work command requests one additional block, including repeated commands.

### Save and test evidence

The optional Queue field contains immutable project IDs, plan versions and coordinates. The existing Project field is the single active checkpoint. The first order must match it. Do not alter a shipped pattern in place. Add a new version instead. Existing sites with no queued data still load. Legacy progress without coordinates is preserved and cannot be silently replaced. Older builds do not understand Queue and could discard it on rewrite. Back up before downgrading. Block, ledger and inventory saves do not provide a cross-file crash transaction.

The direct Java checks exercised both owner kinds, exact bills, promotion, cancellation, stale steps, queue limits, overlapping claims and legacy progress. JUnit also tested failed and nested placement callbacks, saved queues and an unknown plan. Faction support here covers model and persistence only.

The scripted dedicated profile ran successively on loopback ports 56933, 61019 and 59181. It used a simulated player, a previously recruited test civilian, supplied materials and controlled positioning. It tested a rival cancellation, duplicate site, wrong material, unavailable builder and occupied cell. The first paid cobblestone and queued shelter survived chunk reload and the disabled middle pass with byte-identical settlement data. On the third launch, both projects completed, using exactly 3 cobblestone, 8 oak logs and 9 oak planks across the runs. An earlier attempt stopped at the eleventh shelter block because the player's view crossed a placed plank. The fixture now approaches each roof edge without weakening visibility checks.

### Construction client check

Run `./gradlew runClient -Palpha4ClientCheck -Palpha4BuildCheck --max-workers=1 --no-parallel --no-daemon --no-configuration-cache` separately. This profile enables Alpha 4 alone. The automated integrated Survival client used seed 7211, hired a naturally generated adult and selected a clear patch centered at (-942, 63, -447). It queued a barricade, placed one cobblestone and canceled slot 1 over the player connection. Both sides saw the block remain and two of three cobblestone left. The server confirmed an empty queue. The fixture supplied emeralds and materials and positioned the player. It did not edit the villager or prepare terrain. Generation logged a lag warning. This is functional evidence only.

Two initial client attempts stopped on eligibility changes before construction. The construction scenario now checks that a refused initial offer had no side effects and retries selection. It proceeds after one successful hire. Duplicate offers remain in the recruitment scenarios. Natural movement and job acquisition can affect repeatability.

Local logs and results are in B:\Dev\Evidence\af4-npc\queue-15430839897064614123. Next check multiplayer contention and third-party placement protection, then design delegated material delivery, priority changes, autonomous pathing and distant construction. No roadmap gate changed. Remote multiplayer contention remains open.

Normal build passed 36/36 unit tests. The gameplay JAR includes Construction and ConstructionCommands and excludes all client and restart checks.

## Delegated construction and delivery

This extends the manual preview at [c5dd7e3](https://github.com/anjo7778/Afterfall/actions/runs/51945398446). Reviewed the roadmap, reuse audit, branch heads, open PRs and prior CI. Uses the original planner, vanilla villager walk targets and NeoForge placement hooks. No external colony code or dependency was added. The existing guard orders from [dcb6c60](https://github.com/anjo7778/Afterfall/commit/dcb6c60) remain separate from civilian work.

### Owner controls

Enable `alpha4Settlements` in a disposable world. Recruit a civilian and queue one or more sites as above. The owner decides the plan, site, order and funding. Delegation is optional and only applies to the approved queue.

| Command | Effect |
| --- | --- |
| `/afterfall build supply` | Stand at a clear, reachable spot within 32 horizontal blocks of home. Transfer plain main-hand blocks in Survival up to the outstanding bill across all slots. First deposit sets the depot at your feet. Repeat for other materials. |
| `/afterfall build delegate` | Within three blocks of the depot, assign one available recruited civilian with construction skill within eight blocks of it. Keep the depot outside the footprint. |
| `/afterfall build status` | Read the depot coordinates, counts including the reserved item, and pickup or delivery state. Plan bills include all unfinished cells, even funded ones. |
| `/afterfall build pause` | Release the worker and reservation. Use before manual work, queue additions or reassignment. Canceling any slot also pauses delivery. |
| `/afterfall build withdraw` | When paused, stand within three blocks of the depot with an empty main hand in Survival. Take back one remaining material type per call. Emptying the depot clears its location. |

The depot is a saved location and stock count. There is no physical container, nearby inventory scan or item on the entity. A worker walks to collect one reservation per trip. The next approved cell determines the material. A successful placement debits one unit and advances the checkpoint together under the ledger's placement guard. Pausing releases the reservation without a refund of placed blocks. The last completed slot ends the assignment. The optional v1 Depots field stores the location, counts, worker UUID and reservation flag. Earlier saves without it remain readable. Avoid opening funded worlds in older builds that do not preserve this field.

The owner must remain alive in Overworld Survival within 48 blocks of both depot and next cell. Placement uses the owner's permissions with a separate one-item stack and the worker's range and sight. Missing supplies, unloaded participants, unsafe workers, missing supports, damaged previous cells and occupied targets can stall delivery. Remove the obstruction, repair the site, resupply or pause and reassign to recover. The scheduler checks up to eight depot entries every ten server ticks. It never adds chunk tickets or replaces missing workers. Vanilla movement can finish a walk already requested after pausing.

### Verification and remaining work

- Four direct Java checks passed first. Normal build passed 38/38 unit tests with no skips. The ledger test serializes and reopens each of 20 reservations. It checks stale and nested calls, cancellation, failed placements, duplicate charges, assignment validation, promotion and exact costs. Gameplay JAR inspection found CivilianDelivery, Depot and SquadOrder and no client or restart checks.
- Run `./gradlew alpha4RestartCheck -Palpha4RestartCheck --max-workers=1 --no-parallel --no-daemon --no-configuration-cache`. The profile now uses four sequential dedicated JVMs. The successful run used loopback ports 54407, 59746, 59132 and 63089. Original ownership, squad orders, unload and reload, byte-identical disabled ledger and manual construction checks passed.
- The third launch used a scripted owner and a previously recruited civilian. It checked deposit caps, withdrawal and redeposit, pause and reassignment, rival rejection and blocked manual work. A glass obstruction stopped the second delivery with one block placed, one item reserved and totals of 2 cobblestone, 8 logs and 9 planks intact. The fourth launch verified the saved worker, reservation and progress. After removal of the obstruction the worker stayed idle with AI disabled, then resumed on reactivation. Production movement and placement completed both approved projects by tick 2040. The fixture checked all 20 blocks, empty queue and depot, and seven unchanged sticks in the owner's hand. Net cost was 3 cobblestone, 8 oak logs and 9 oak planks.
- Evidence is in B:\Dev\Evidence\af4-npc\delivery-5535571436679881755. This is a controlled flat-world test with simulated players, supplied materials and scripted interruptions. Earlier client evidence covers manual building and squad orders. The follow-up below covers integrated client delivery. Outstanding checks include remote multiplayer contention, third-party protection checks, irregular terrain and longer load tests. Normal restarts do not establish atomic recovery across separate player, chunk and ledger files after a hard crash. Independent faction delivery, distant work and final civilian entities remain open. No roadmap gate changed.

## Survival delivery and competing owner checks

Reviewed the Alpha 4 roadmap, open PRs, feature heads and [green CI for 215f804](https://github.com/anjo7778/Afterfall/actions/runs/51948544827). This change adds verification only. The opt-in gate, gameplay and ledger format are unchanged.

### Dedicated owner contention

Run the four-launch restart profile above. Ports 52686, 57437, 56988 and 55388 were loopback-only. The third launch added two server-side FakePlayers to the same level and dispatched their commands in the same tick. The fixture gave the second owner a separate settlement. The first claimant won a partial overlap in both command orders, and cancellation released the claim. An overlapping second-slot shelter failed. An adjacent barricade succeeded. Both owners supplied the same coordinates. The rival could neither pause the original assignment nor take its worker or stock. Canceling the rival site left the original plan and reservation unchanged.

On launch four the rival withdrew their own three cobblestone once. A second withdrawal and cancellation failed, and the original in-flight reservation survived. The original civilian completed the barricade and shelter at tick 2050 for 3 cobblestone, 8 logs and 9 planks. The new unit test also reopens two active deliveries at identical depot coordinates, rejects swapped cargo and workers, and checks independent progress and cancellation.

### Integrated Survival delivery

Run `./gradlew runClient -Palpha4ClientCheck -Palpha4DeliveryCheck --max-workers=1 --no-daemon --no-parallel --no-configuration-cache` separately from manual and staff checks. The automated client creates a fresh normal Survival world on seed 7211. It supplies emeralds and cobblestone and positions the player. It uses the normal recruitment interaction and sends queue, supply and delegate through the player's connection. It never edits the terrain, worker or ledger.

The first run received a ground rejection. Site selection now checks for empty space along the aiming lane and waits for the server to confirm the exact top face under the crosshair. The next run recruited a generated civilian with one emerald and built a barricade at (-946, 63, -472) from a depot at (-946, 63, -465). The server observed pickups at stock counts 3, 2 and 1. Client and server confirmed all three blocks and two remaining cobblestone from five. The server verified an empty queue and depot.

The run logged a startup delay of about six seconds and two other villager suffocation deaths near (-919, 69, -451) and (-920, 69, -442), away from the build. Both deaths recurred in a manual trial before any construction. Their cause is unverified. These checks establish functional behavior under controlled conditions. Real remote clients competing over the network, protection mods, irregular terrain and profiling remain open. No phase gate changed.

The initial manual regression timed out without finding a south-facing approach. The fixture now looks in all four directions, keeping the first manual cell within worker range. The manual rerun placed one block and canceled at (-942, 63, -445). The final delegated rerun verified another three trips from (-943, 63, -439) to (-943, 63, -446) with the same costs and no remaining assignment. Selection and timing depend on natural villager movement.

Normal build passed 39/39 tests with no skips. Gameplay JAR inspection found CivilianDelivery and Depot and no client or restart fixtures. Evidence including unsuccessful attempts is in B:\Dev\Evidence\af4-npc\contention-11148230362438264319.

## Snow roof investigation and distant food simulation

Starting point [34a4b7e](https://github.com/anjo7778/Afterfall/actions/runs/51951958645). Rechecked roadmap, handoff, active heads, open PRs, prior CI and reuse terms. Original code only. No colony dependency or imported assets. Trials remain opt-in. No phase gate changed.

### Seed 7211 suffocations

Read-only inspection of the disposable Recruitment saves found solid snow roof blocks at (-919, 70, -452) and (-921, 70, -442). Earlier saves contained adult villagers with reduced health at the two later death positions. Their standing eye height of 1.62 puts their eyes in those roof blocks. The collision also occurred in a fresh normal seed-7211 dedicated world with both Alpha 4 and the outbreak disabled. No one recruited a villager or placed a barricade there. The test observed both villagers inside walls with eye Y values of 70.54 and 70.62 and falling health while the same UUIDs occupied those positions.

Reproduce with `./gradlew alpha4RestartCheck -Palpha4RestartCheck -Palpha4SnowCheck --max-workers=1 --no-parallel --no-daemon --no-configuration-cache`. Loopback port 51386 passed. The fixture forces the two chunks in its own disposable world and stops after observing damage. This establishes the immediate collision cause independent of settlement play. Why the adults first occupy those heights remains open. The control still runs NeoForge with Afterfall installed. No world repair, villager relocation or invulnerability was added.

### Try independent sponsorship

Enable `alpha4Settlements` in a disposable Overworld and play in Survival. Look directly at an adult villager within interaction range. For gifts hold plain bread and choose a safe available civilian.

| Command | Result |
| --- | --- |
| `/afterfall camp sponsor` | Spend one loaf to help an unregistered unemployed adult found a one-person faction camp at least 32 horizontal blocks from all settlement centers. The civilian leads it. The sponsor gets no ownership, recruitment or building rights. |
| `/afterfall camp supply` | Give one loaf to an independent civilian or your own civilian, up to 16 per person. The first gift enrolls an existing recruit in the food simulation. Other players cannot enroll your recruits. |
| `/afterfall camp status` | Check the targeted participant's settlement center, hunger and remaining bread. No item required. |

Each accepted loaf leaves the player's hand and is tracked only as personal stock in the optional v1 Rations map keyed by survivor UUID. Keep backups. Older writers can drop this field. No automatic registration or inventory scan occurs. The server checks enrolled IDs once a second. Each interval of at least 200 game ticks adds four hunger points up to 100. At 20 or more, an eligible civilian eats one loaf to reduce hunger by 20. These are accelerated trial values. No starvation damage, thirst or fatigue effects. A long gap can make one interval due on return. Missed intervals never run in bulk.

Loaded workers use current safety and availability checks. When a living villager leaves tracking for chunk unload, the simplified model assumes it can eat. A missing entity alone is insufficient. Observed death, removal and dimension transfer do not authorize distant meals. The simulation never forces chunks, spawns entities, changes blocks or advances building checkpoints. It does not simulate distant danger. Changes made while the gate is off cannot be observed until a later load.

### Evidence and follow-up

- Five lightweight checks passed first. The normal build passed 42/42 tests with no skips. JAR inspection found CampLife and Ration and no client, snow or restart fixtures.
- Run `./gradlew alpha4RestartCheck -Palpha4RestartCheck -Palpha4CampCheck --max-workers=1 --no-parallel --no-daemon --no-configuration-cache` separately. Three sequential dedicated launches used ports 55191, 58439 and 62397. Simulated players used the recruitment interaction and the camp commands. The fixture supplied two real villager entities 8,000 blocks apart and seeded a one-step barricade checkpoint per site in the ledger only.
- Both sites progressed while unloaded to hunger 8 and one loaf. The disabled middle launch preserved the ledger byte for byte. After restart both consumed exactly one loaf without loading either site. Reacquiring tickets restored one citizen per site, unchanged membership, owner kind and identity, the same project IDs and both checkpoints at 1. This tests continuity of saved work. Actual placements were tested separately in the delivery profiles.
- Local evidence is in B:\Dev\Evidence\af4-npc\camps-2109607080135615785. Next test Survival client sponsorship, loss of a founder, extended load and remote multiplayer. Unsponsored founding, faction expansion, shared warehouses, autonomous faction construction and distant building work remain open.

## Distant construction and return to a loaded site

Baseline [73fcf63](https://github.com/anjo7778/Afterfall/actions/runs/51954989561). Rechecked the roadmap, reuse decision, handoff, active heads, PRs and baseline CI. The existing planner and depot handle both owner kinds. No upstream code imported. Keep `alpha4Settlements` opt-in and use disposable worlds.

### Play

- Player settlements use the existing queue, supply and delegate commands. Use `/afterfall camp supply` on the assigned civilian to enroll them in food simulation. A delegated worker without a ration record continues to work locally only.
- For an independent camp, first sponsor the founder. In Survival stand within 12 horizontal blocks of the camp center and eight blocks of the safe founder. Hold three plain cobblestone, aim at the top of level ground and run `/afterfall camp barricade`. The contributor approves that one site. The camp keeps its leader and the contributor receives no squad, membership or general queue rights. Only one funded barricade can be active there.
- Use `/afterfall camp status` while looking at the founder to see the depot, stock including prepared materials and preparation count. For your own settlement use `/afterfall build status`. The original contributor can cancel their camp project with `/afterfall camp reclaim` while near the original depot and camp center with an empty main hand. Placed blocks remain. Unspent cobblestone returns once. Player settlements retain their separate pause, cancel and withdraw controls.

### Simulation rules

A living worker must leave tracking for unload. The home, depot and active footprint must all be unloaded. After a ration update, hunger below 20 permits preparation of one upcoming block on the current plan. An existing carried item counts toward the first prepared block. The simulation stops at a missing material, a hungry worker or the end of the current plan. It never borrows from a later step, acquires a chunk ticket or writes to an unloaded world.

Prepared work reserves an ordered sequence of materials already present in the depot. The optional v1 depot fields Prepared and Sponsor default to zero and absent. Older writers may drop these fields or reject faction depots. After loading, the worker goes to the site without collecting the prepared materials again. The approving Survival player must be nearby. Loaded safety, permission, support, occupancy, sight and prior-block checks still apply. Each successful placement advances the actual block count and spends its reserved material together. An obstruction keeps the reservation. Pausing player work releases it back to the same stock.

### Checks and limits

- Five direct Java checks passed before game launches. Normal build passed 45/45 unit tests with no skips. Tests include a mixed shelter bill, shortages, conversion of in-flight cargo, replayed ticks, hunger, partial refunds, ownership, invalid saved preparation counts and stale or nested placement callbacks. The gameplay JAR contains the delivery code and excludes restart and client fixtures.
- Run `./gradlew alpha4RestartCheck -Palpha4RestartCheck -Palpha4CampCheck --max-workers=1 --no-parallel --no-daemon --no-configuration-cache`. This replaces the earlier seeded checkpoint with actual placements and extends the profile to four launches. Simulated Survival players use normal commands at sites 8,000 blocks apart. Only the fixture creates the initial villagers, supplies inventories, controls tickets and inserts or removes the glass obstacles.
- Port 65196 verified both sites had two of three blocks prepared while unloaded, zero placed and all three cobblestone retained. The test also denied a rival reclaim and exercised cancellation, full return and funding again. Port 50017 preserved the ledger byte for byte while disabled. On port 61921 both workers finished preparation, consumed a loaf each and returned to place one block. Glass blocked the next cell. Each depot retained two prepared blocks. Port 49805 restored those checkpoints, workers, obstacles and reservations. After removing the glass, both walls finished. The fixture checked one citizen per site, unchanged contributors' hands, no repeated pickup, zero remaining stock and exactly six paid blocks.
- Evidence is in B:\Dev\Evidence\af4-npc\distant-9714656620368974765. Real client sponsorship, camp funding and reclaim, remote multiplayer contention, crash recovery between separate world and ledger saves, irregular terrain and long-run profiling remain open. Faction expansion and independent site selection are separate future work. No phase gate changed.

## Integrated Survival camp verification

Baseline [cd18acc](https://github.com/anjo7778/Afterfall/actions/runs/51957340960). The earlier dedicated checks used simulated contributors. This profile uses a local Minecraft client connected to its own integrated server. It changes only development fixtures, leaving gameplay, the settlement gate and the save format intact.

Run `./gradlew runClient -Palpha4ClientCheck -Palpha4CampClientCheck --max-workers=1 --no-parallel --no-daemon --no-configuration-cache` alone. The profile creates a fresh normal Survival world on seed 7211, enables only Alpha 4, supplies two bread and three cobblestone and positions the player. It selects a generated eligible adult near suitable ground. The test does not spawn or move the founder, edit terrain or mutate settlement records. Client commands travel through the player connection.

| Action | Required observation |
| --- | --- |
| `/afterfall camp sponsor` | One bread leaves the player and one enters the civilian's reserve. There is one civilian and one independent settlement led by that UUID. |
| `/afterfall build status` | The sponsor has no player settlement and receives the owner requirement. |
| `/afterfall camp barricade` | The server confirms the aimed ground. Three cobblestone leave the selected slot and fund the founder's construction order. |
| `/afterfall camp reclaim` | Once the first placement reaches the client, cancel with an empty hand. One block remains and two cobblestone return. The server has no queue, project or depot. |
| Repeat reclaim | Switch to a separate empty slot and wait for server confirmation of that selection. The request fails. Client and server still show two refunded blocks and one placement. |

The first build exposed a private test helper. Only the shared viewpoint method now has package access. An initial client attempt funded a site but the founder did not reach the depot before eating the first ration. The saved job had zero placements and three cobblestone intact. The fixture had incorrectly expected bread to remain forever. It now checks the initial debit and deposit at sponsorship, and chooses a nearby depot visible to the founder. Natural movement, job selection and obstructed approaches can still stall work. This test does not establish pathfinding reliability.

The corrected profile passed at (-936, 64, -474). After the client disconnected, a separate read-only check of the saved settlement data, player inventory and region confirmed a single faction led by the same civilian, no remaining project, queue or depot, one bread in reserve, one bread and two cobblestone in inventory, and cobblestone only in the west cell. Startup logged a 4.5-second delay. Both previously diagnosed snow-roof deaths recurred elsewhere. This is a functional test only.

Normal build passed with the 45 unit results up to date. JAR inspection found CampLife and Depot and excluded client and restart fixtures. Local evidence including the earlier attempts is in B:\Dev\Evidence\af4-npc\camp-client-05ce5301. This closes integrated Survival sponsorship, funding and partial reclaim for this case. Separate remote clients, contention across a network, irregular routes, longer play and crash recovery remain open. No phase gate changed.

## Delivery detours and temporary workstation reservations

Run `gradlew alpha4RestartCheck -Palpha4RestartCheck -Palpha4RouteCheck --no-configuration-cache --max-workers=1` in an isolated checkout. Pass 10 runs on a fresh loopback dedicated server with only the settlement trial enabled. It uses scripted Survival FakePlayers. The fixture sets a real workstation reservation and potential job memory to simulate a route becoming inaccessible after selection.

* On ba5f194, the scripted founder used the offset exit opened at tick 160 and then pursued a buried barrel instead of the depot. The walk target was still the barrel at tick 607. No placement by tick 650. Vanilla job search rewrites the destination every tick while delivery requests movement every ten ticks.
* During authorized local delivery walking, release the prospective workstation ticket and clear that candidate only if its chunk is loaded in the worker's dimension. Established jobs, home, navigation collision, visibility, threats, payment, contributor checks and save format are unchanged. This can postpone taking a new job while assigned.
* After the fix, the reservation was available again and all three cobblestone remained uncollected behind a sealed route for 120 ticks. Opening the offset exit allowed one placement by tick 200. The glass obstruction remained intact. Rival reclaim failed both before and after placement. The founder retained ownership, the contributor reclaimed exactly two and an empty-hand repeat failed with no queue or stock left.

Separate local replay used disposable copies of the failed snowy Survival save with a scripted sponsor on a dedicated server. The original three cobblestone funded exactly three placements and the depot cleared without charging the held sticks. Restart already recovered on the baseline (tick 180) and also passed with the change (tick 190). This isolates a reproducible competing task in pass 10, but cannot prove why the original uninterrupted client stalled. The one-off replay harness and save are excluded from the branch.

Five lightweight checks and the normal build passed (45 unit tests, zero failures or skips). The JAR includes CivilianDelivery and excludes restart fixtures. Evidence is in B:\Dev\Evidence\af4-npc\route-ba5f194. Next, test uninterrupted irregular terrain with real clients and concurrent claims. Fully blocked routes still require player intervention or reclaim. No phase gate changed.

## Two connected players competing for one independent camp

Use `gradlew alpha4NetworkCheck -Palpha4NetworkCheck --no-configuration-cache --no-parallel --max-workers=1` in the isolated checkout with a graphical desktop. This creates a fresh directory with a dedicated server, two separate client JVMs and individual logs. The disposable development server uses offline identities on a random 127.0.0.1 port with only two player slots. Only the settlement preview is enabled. Keep this test separate from normal builds, saves and benchmark runs.

These are scripted, connected Survival clients without operator rights. The fixture positions the players, supplies two loaves and three cobblestone each, and holds an adult founder still outside pickup distance. The clients aim and send the existing camp commands over their game connections. Each waits for the expected response and inventory counts before signaling via a hotbar change. The server checks the ledger, inventories, faction ownership and survivor count.

* Both request sponsorship. Exactly one loaf moves from a player to the founder. The civilian remains the sole faction owner.
* The other player funds a barricade first. The bread donor's competing order fails without a charge. The donor's empty-hand reclaim is denied while all three blocks are still in stock. The payer recovers three once. Both retry from fresh empty slots and fail.
* Both offer their own three blocks again without a prescribed arrival order. The server accepts one order. Both request reclaim. Only the recorded payer receives the refund.

The first controlled run passed but the clients rejected a simulation distance of three. The expanded run used five and passed both rounds on port 51936 with no logged errors. CampA donated bread and CampB funded both orders. After both disconnected, a read-only check of the saved ledger and both player files confirmed one linked civilian and faction, one loaf in reserve, no remaining queue, project or depot, and three cobblestone per player. CampA retained one loaf and CampB retained two. Local evidence is in B:\Dev\Evidence\af4-npc\network-c566948, including both sets of logs and decoded save summaries.

Five lightweight checks passed. Normal build passed with 45 unit results up to date and no network fixture in the JAR. This covers two connected clients on one machine. It does not establish same-tick arrival, WAN behavior, authentication, or recovery from a mid-order disconnect. Next, disconnect a payer during a partly built order and verify rejoin and refund after restart with a competing player present. No gameplay, save format or phase gate changed.

## Connected payer disconnect and clean restart during construction

Run `gradlew alpha4NetworkCheck -Palpha4NetworkCheck -Palpha4RecoveryCheck --no-configuration-cache --no-parallel --max-workers=1` from the isolated checkout. The base two-client check remains available without the recovery flag. Both use scripted, non-operator Survival clients on loopback. Each pass has its own server JVM, random port, client processes, directories and logs. Only a copy of the cleanly closed world crosses passes.

1. Both players compete for sponsorship and funding. Release the founder to walk and place the west block. The fixture obstructs the middle cell with glass after that placement and waits for the next pickup. Stock includes carried material.
2. Disconnect the payer. Leave the other player connected and clear the obstruction for 100 server ticks. Confirm the wall stays at one block with two in stock. Replace the glass to keep the next placement blocked across login. Require a rejected empty-hand reclaim by the bread donor.
3. Stop the server cleanly. Start a fresh one and reconnect the donor first. Compare settlement, founder, order, position, worker, payer, stock and carrying state across the restart. Require a second denial before launching the payer.
4. Rejoin with the original payer, reclaim the two unplaced blocks and retry from another empty slot. Check the repeat fails, the placed block remains and the project, queue and depot clear. Remove only the fixture glass.

Both recovery passes succeeded (ports 52816 and 56316). The server checkpoints matched, including the active cargo flag. CampA donated bread and its reclaim failed on each side of the restart. CampB funded the order and received only the two unplaced blocks. A separate read-only audit of both stopped worlds checked settlement data, player inventories, entity regions and the three wall cells. Each save contained one founder entity linked to the same faction.

| Cobblestone location | Before restart | After reclaim |
| --- | ---: | ---: |
| CampA | 3 | 3 |
| CampB | 0 | 2 |
| Depot including cargo | 2 | 0 |
| Placed | 1 | 1 |
| Total | 6 | 6 |

CampA retained one loaf and CampB retained two. The founder's reserve fell from one to zero as the separate hunger simulation ran. The final save had no queue, project, depot or fixture glass. Evidence including the two sets of logs and the local save audit is under B:\Dev\Evidence\af4-npc\recovery-ded4d9e.

The original two-client check passed again on port 56770. CampA won the unordered second round this time. Five lightweight checks passed and the normal build passed with 45 unit results up to date. The normal JAR contains no network fixture. This establishes clean disconnect, restart and cancellation on loopback. Abrupt process loss, WAN latency and completion after payer rejoin without reclaim remain open. No gameplay, save format or phase gate changed.
