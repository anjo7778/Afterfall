# Alpha 1 handoff

Branch `codex/alpha1-outbreak-clock` in [draft PR #6](https://github.com/anjo7778/Afterfall/pull/6) builds on Claude's `alpha1/ci-gametest` at e3f0d44 and Phase 0 in #5. Keep Alpha 1 disabled by default. No third-party gameplay mods are pinned. See REUSE_AUDIT.md for candidate decisions.

## Current Alpha 1 work

- [4d29e57](https://github.com/anjo7778/Afterfall/actions/runs/51890489416) passed 29/29, the Day 9 crafting and rejoin sequence, respawn and the two-process dedicated restart. [Thirst trial 43c202f](https://github.com/anjo7778/Afterfall/actions/runs/51891229769) passed 31/31 on that base, including the forced waterborne illness check and the stowed bottle after crafting. [Loader control](https://github.com/anjo7778/Afterfall/actions/runs/51891229767) passed 29/29. Water, inventory and four reserve points survived the dedicated restart with the provider. It remains isolated.
- Personnel at 9f2a0e2 use a separate switch, `emergencyPersonnel`, together with `alpha1Outbreak`. One adult villager with meeting memory can bring a team to the first suitable bell in an open or strained district. Save v1 adds optional TeamPostedV1 to the district and AfterfallPostV1 to each responder. A missing marker in an earlier save means no team was assigned. Do not downgrade a test save into versions that drop the marker. No new external mods.
- [91fa379](https://github.com/anjo7778/Afterfall/actions/runs/51893526051) passed 30/30 GameTests, the integrated Day 9 save/rejoin and the dedicated restart on NeoForge 21.1.235. The flat test gave one adult meeting memory. All four roles rendered with equipment on both connections. Every staff UUID, the bell, remaining stock and player inventory matched after restart. Bleeding went from 58 to 48 seconds and suppression from 1,798 to 1,788. The scene is in the afterfall-responders Actions artifact. This run predates the third, natural-world process.
- [249f9ff](https://github.com/anjo7778/Afterfall/actions/runs/51894193529) passed 30/30, the integrated rejoin, both dedicated connections and the live alarm. After restart, a stationary husk drew the soldier's attention, a civilian received the rescue warning and the clinic suspended service. **The job failed at the generated village.** On seed 7211 at x=-944 z=-464, four adults had a meeting point and no team appeared in 1,200 ticks. Keep this seed for regression. The first run did not record the bell height, distance or surface.
- The follow-up searches all 48 surrounding columns in the loaded 7×7 square, accepts paths, clear grass and thin snow, checks below elevated bells and accepts an adult within 48 blocks. Never load a chunk to place a team. Keep checking for AF_VILLAGE PASS and AF_SHELTER occupied=true. The active alert and rescue cooldown now save absolute game-tick deadlines. A Java 21 harness exercising the actual save and read methods against a map stub passed 96,721 reload cases plus legacy and invalid future deadlines. The GameTest uses real entity NBT.
- Inspect both PNGs from the disposable client. The 91fa379 shot had a status particle across the rescue worker. The revised camera frames the post before injury and captures the status HUD after the restart at GUI scale 2. Compare #10 separately. Next verify more village layouts, unassisted Survival through collapse, water balance, packaged server, review and hardware performance.

### Earlier client and server checks

- [71abf53](https://github.com/anjo7778/Afterfall/actions/runs/51889452488) passed the pinned Java 21 build, 29/29 GameTests and the integrated Day 9 scenario. Two independent dedicated server processes and two fresh clients then used the same save on loopback. The Day 2 player and cleric UUIDs, bell, carried bandage and hospital debit survived shutdown. Bleeding fell from 58 to 48 seconds and suppression from 1,798 to 1,788. The returning client received one requested report, no automatic repeat and no water line. Save version 1.
- The follow-up uses a burning furnace and actual inventory clicks to craft one field dose after the hospital closes. Require AF_CRAFT and both AF_RESPAWN lines in the newest #6 run. The world supplies a log, fuel, sugar and paper. This does not measure natural scavenging or the time a player needs to find those materials.
- Check #10 on the exact tested base for water grade, illness, death and dedicated restart results. Keep dependency and loader changes isolated. Next priorities are natural gathering and a sustained Survival route in a populated village, distinct emergency personnel, review and target performance with shaders and 64× textures.

## Earlier Alpha 1 results

- [4d4644c](https://github.com/anjo7778/Afterfall/actions/runs/51887320883) passed the Java 21 build, 29/29 server GameTests, shelter checks, eight simulated days of treatment and integrated rejoin on NeoForge 21.1.235. The [21.1.262 control](https://github.com/anjo7778/Afterfall/actions/runs/51887428199) passed 29/29 and [trial 78b7411](https://github.com/anjo7778/Afterfall/actions/runs/51887428134) passed 30/30. Water was 13/20 after rejoin. No provider is pinned.
- [9731b41](https://github.com/anjo7778/Afterfall/actions/runs/51888810371) passed 29/29 and drove the integrated client's Use key and chest menu. Early release kept the item and wound. Retrying healed 16 to 18, spent one bandage and started the cooldown. After verifying Day 9 on reload, medical time advanced to the final second. The real death screen and respawn cleared the player's illness without a repeated bulletin. The resident stayed treated, the district offline and the chest empty.

- [83100b3](https://github.com/anjo7778/Afterfall/actions/runs/51886770200) passed the Java 21 build, 27/27 GameTests and the pinned client rejoin. Its eight-second 854×480 software render sampled 563 frames, 70.3 mean FPS, a 25.24 ms p99, a 52.62 ms worst frame, three frames slower than 30 FPS, 20.10 integrated TPS and a 607 MiB sampled heap peak. This validates measurement only. Test the target machine separately.
- [571a0cf](https://github.com/anjo7778/Afterfall/actions/runs/51886792791) passed 28/28 with the optional thirst provider. With two pending costs, tick 261 spent reserve and held 14/20. Tick 262 reduced water to 13/20. The layer and report agreed at 13/20 before and after rejoin. Keep the dependency off the pinned branch pending the remaining checks.
- Follow-up on #6 tests a sealed shelter and the full eight-day medical timeline with four supplied recipe sets. See TESTING.md and look for AF_SHELTER and AF_COURSE. Do not count 9,600 simulated medical seconds as a continuous playthrough. Additional checks include a populated village, occupied shelters and player controls, a regular server restart, hardware performance and PR review.

- [f8b8f37](https://github.com/anjo7778/Afterfall/actions/runs/51886206386) passed the pinned Java 21 build, 27/27 server tests and the scripted Day 9 client rejoin. The cleric reached the bed in hide activity in 65 ticks and resumed supplying bandages after 300 ticks without forcing navigation. The offset entrance was open. Verify blocked entrances, raids and occupied homes in a generated village next.
- The optional profiling build adds `/afterfallprofile` to the client. It records 60 seconds of frame intervals, sampled heap and integrated ticks. See TESTING.md. The sample from CI is only eight seconds and uses software rendering. A local Java 21 comparison of 505 windows with 186,695 intervals verified mean FPS, both percentiles, the worst interval and all slow-frame boundaries. The upcoming #10 comparison also tests reserve-before-water depletion on real player ticks. Keep it isolated.

- Bell status now checks local responders and leaves unavailable actions gray. Verify an old link after a threat approaches. Clinics and ration desks need separate people. A cleric and relief worker pause when hiding, during a raid or near an immediate zombie threat. Direct treatment uses the same safety checks. These are on-demand checks of loaded actors. No custom NPC types or dependency changes. See ShelterGameTest and PR #6 for the shelter and recovery result.
- Prior baseline [2ce9c04](https://github.com/anjo7778/Afterfall/actions/runs/51884904509) passed the Java 21 build, 25/25 fixtures and the expanded integrated save/rejoin. The [loader control](https://github.com/anjo7778/Afterfall/actions/runs/51884946255) confirmed the same 2ce9c04 base on 21.1.262 without hydration. The [provider comparison](https://github.com/anjo7778/Afterfall/actions/runs/51884946258) passed 26/26 and read 14/20 at the HUD and on the server before and after rejoin. The earlier stall did not recur at these random positions. Keep #10 isolated and test a regular dedicated connection and restart separately.

- [21b2305](https://github.com/anjo7778/Afterfall/actions/runs/51884207880) loaded 18 initial chunk tickets, added a margin of 25 and passed 25/25 GameTests plus the integrated save/rejoin on NeoForge 21.1.235. This was a new random position. It does not establish the cause of the stalled trial. The follow-up starts the 4,000-tick deadline on the first tick even if no initial tickets arrive. A Java 21 stub harness checked adjacent negative and positive chunk coordinates, repeated calls, preservation of original tickets, cleanup and the no-ticket deadline. Check the current PR results before taking a loader decision.

- [2da188c](https://github.com/anjo7778/Afterfall/actions/runs/51883369686) passed all 25 server GameTests and the full scripted save/rejoin with the armor fix. The isolated [#10 provider job](https://github.com/anjo7778/Afterfall/actions/runs/51883253460) later stalled with 19 passing and seven unstarted fixtures at (-1380439, -59, -5468128). The hearing fixture finished. Treat placement at a chunk boundary as a hypothesis. That pair was excluded. See the later matched comparison above. A development-only check now adds a one-chunk margin to the initial tickets and stops an incomplete batch after 4,000 ticks. Keep all gameplay and normal builds free of forced chunks. See #6 and #10 for follow-up results.

- [759fa6f](https://github.com/anjo7778/Afterfall/actions/runs/51882439674) passed the build, 25/25 server GameTests and the expanded client check on NeoForge 21.1.235. The visible zombie closed in after 52 ticks. Both patients received treatment, the witness reacted, all nine daily bulletins were observed and the district closed. The field dose, both patients' paused timers, resident, district and cache survived an actual integrated rejoin. The accelerated flat scene recorded 74 FPS, 20.04 integrated TPS and 628 MiB used shared heap with software rendering. SaveVersion remains 1.
- [83372c8 on #10](https://github.com/anjo7778/Afterfall/actions/runs/51882558569) passed the same scenario and 26/26 tests with Thirst Was Taken 2 on 21.1.262. Both HUD sessions agreed with the server at 14/20. Exclude the [first loader control](https://github.com/anjo7778/Afterfall/actions/runs/51882558648) because the PR event pointed to e68a429. See #10 for the corrected comparison against the actual merge parent.
- Armor risk previously rounded some exact whole percentages up again. At 3/5 durability a bite could roll at 56% instead of 55%. The Java 21 regression sweep failed on the old calculation and passed all 2,103,296 exact risk and monotonicity combinations plus three integer limit cases with integer arithmetic. ExposureTest preserves the boundary checks. See PR #6 for the subsequent build.

- [da90089](https://github.com/anjo7778/Afterfall/actions/runs/51881857466) on Java 21 and NeoForge 21.1.235 passed `./gradlew build`, 25/25 server GameTests and the integrated Survival save/rejoin. Three routes started behind cover, two zombies reached the sound without a target, and a visible zombie selected and approached the connected player in 53 ticks. Day 9 sample with no provider, Xvfb software rendering, flat world, render distance 4 — 79 FPS, 19.95 integrated TPS and 569 MiB used JVM heap. Keep this separate from performance sign-off.

- The expanded client scenario uses a real Survival player with scripted actions. It exercises clinical stock, an injured civilian and witness, both patients' timers, all nine days of bulletins, a field recipe after closure and save v1 rejoin. See PR #6 for the current run. The grab test also checks escape and expiry. No recipe or provider has changed in the pack.

## Development and failure history

- [da707a1](https://github.com/anjo7778/Afterfall/actions/runs/51880947757) built and passed the integrated client step. A Survival player scavenged, treated a bite, advanced to Day 9, saved and reopened the world with the same resident, empty chest, inventory, infection and bulletin. The 24-test server suite still failed one test because the connected mock was outside Survival mode even after a mode change. The hearing fixture now uses a detached Survival source. The integrated client separately checks a real, visible player is acquired and approached. See #6 for rerun evidence.

- Clinic support now shares the hospital reserve between bandages and suppressants. Crouch with paper to check a villager. Active unsuppressed infection suspends clinic and supply duty. See InfectionGameTest and TESTING for disabled, depleted and treatment cases. The two config switches remain off by default.

- [ffd4257](https://github.com/anjo7778/Afterfall/actions/runs/51880549483) passed the new bite fixture and 23/24 tests. Hearing still failed before the landing wait, skipping the first client step. Look for AF_HEARING and AF_CLIENT in the next run.

- [c884bd9](https://github.com/anjo7778/Afterfall/actions/runs/51880343098) compiled with two failed server tests. The original grab check persisted and all three newly spawned zombies failed to start paths. The next fixture waits for them to land before the test noise. Client coverage is gated on compile success so a server fixture failure is visible alongside independent client results. The same client test is available to the separate #10 merge build.

- [be0bbce](https://github.com/anjo7778/Afterfall/actions/runs/51880073442) compiled. 22/23 server GameTests passed. The grab fixture placed both actors in the same position inside the tiny empty template. The follow-up uses the larger dispatch room and asserts sight and actual damage before the bite check. Check the next CI run for confirmation.

- ZombieHearing uses loaded entities, one lookup per five ticks at most, up to eight idle zombies, and one navigation request per mob per 60 ticks. NoiseGameTest uses our PR #7 arena with a wall and a detached Survival sound source. Verify investigation separately from visual targeting. The preview skips Zombie Awareness installs. Check PR #6 for build evidence and test path costs in a crowded world.
- The Java 21 exposure sweep passed 2,103,296 armor durability cases. The infection commit follows roadmap 61e9cef and keeps all wastewater updates.

- Continued from [39a75ff](https://github.com/anjo7778/Afterfall/actions/runs/51878227693), 20/20 server tests. [Contagion trial f2d7250](https://github.com/anjo7778/Afterfall/actions/runs/51877826655) passed 22/22. Its timer resets and generic hit roll do not provide the approved pause, grab or coverage rules. Infection, Exposure, SuppressantItem, SuppressantRecipe and their tests implement those features in Afterfall. Enable both alpha1Outbreak and infection on a disposable profile. Contagion disables this path. Both options default off.
- Check PR #6 for CI. The scratch/bite preview uses vanilla armor regions and a short slow effect with a warning. Custom animations, actual limb coverage, quarantine logistics, continuous play and target hardware performance are pending. Tune the 3,600-second clock and renewable 1,800-second doses after playtesting. Local Gradle distribution download was unreachable.

- Built on Jonatan's 688f885 roadmap update. The machine families, Create port contract and greywater design remain in their assigned alphas. In Alpha 1, cloth salvage now uses the vanilla wool-carpet tag. One carpet of any color and one shears durability produce one field bandage. Moss carpet is excluded.
- Added a combined Day 1 to Day 9 server fixture. It scavenges a bandage, sees the district close, takes a zombie wound, serializes and reloads the district, player and emptied cache, and uses the carried bandage while clinic treatment is unavailable. See #6 for CI. This scripted time skip and NBT round trip do not replace surviving a continuous client playthrough, actual reconnect or performance checks.
- Check #9 for the follow-up that tests the normal brewing and potion use hooks. Its temporary simulated lock covers ordinary and extended Contagion cures in a real brewing stand. The trial does not enable infection or commit to a research design.

- At [e68a429](https://github.com/anjo7778/Afterfall/actions/runs/51875862021) the build and 19/19 GameTests passed, including bell direction, wall and defender tests. [Contagion at 82aab2c](https://github.com/anjo7778/Afterfall/actions/runs/51875894717) passed 21/21 with the stabilized patient still infected and alive beyond the original deadline after reload. This is an accelerated fixture with a simulated unlock. Keep the research plan provisional and no cure available at the start.
- [PR #10](https://github.com/anjo7778/Afterfall/pull/10) isolates Thirst Was Taken 2 1.13.0 and NeoForge 21.1.262. [0f54d68](https://github.com/anjo7778/Afterfall/actions/runs/51876211159) passed 20/20, including all four grades and player NBT. The follow-up checks the same optional reader as #6 in the report. See the PR for current results. Do not merge the dependency or loader bump. #6 remains at 21.1.235. No new thirst bar, local water state or per-tick check.
- Hydration delegates to ThirstWasTaken2 only on explicit requests with that mod loaded. The bridge resolves the public player API once and skips disabled, incompatible or invalid data. A local Java 21 stub harness passed 28 cases including all values 0–20, missing class, old API, mismatched scale, exceptions and bad readings. Check #6 for the provider-free server suite. Next compare a regular client and dedicated server with/without the provider on 21.1.262, test a real rejoin, and check HUD agreement. Keep the original #8 profiles separate.

- Rechecked the current 1.21.1 roadmap at c798f06 (89efebbe) and the player's no-starting-cure direction. ROADMAP and TESTING now separate this restriction from the proposed research steps. Do not pin the trial mods. The independent Thirst Was Taken 2 trial is now #10. PR #8 exercised a different mod. Preserve the Create water distribution plan from c798f06. See REUSE_AUDIT for results.
- [Trial run 51875083088](https://github.com/anjo7778/Afterfall/actions/runs/51875083088) on #9 passed stabilization and simulated immunity gating, but failed the shared mock bell turn check. The follow-up in DispatchGameTest sets head and body yaw, verifies the view vector, and tests a wall. Both follow-ups passed as recorded above. A real cure gate must prevent wasted doses and premature brewing.

- [Actions 51874507684](https://github.com/anjo7778/Afterfall/actions/runs/51874507684) on b172d42 passed the build but failed the bell contact and golem assignment tests (17/19 passed). The initial one-block template placed actors together and the eye ray outside the room. The follow-up uses a 9×6×9 dispatch template with supported bell, separated actors and explicit sight and targeting checks. Keep checking the latest PR #6 run.

- 2026-12-25. Resumed PR #6 at 514b7a6, [build and 15/15 GameTests](https://github.com/anjo7778/Afterfall/actions/runs/51873160601). Reviewed roadmap blob 7228a2932320be54a9b578a1d1994c4a3d26b704 before adding the dispatch status note. Trials #7–9 remain separate. No release gate changed.
- DistrictService, EmergencyDispatch, RegionalOutbreak, OutbreakBroadcasts and en_us add finite Overworld bell requests behind alpha1Outbreak. DispatchV1 is an optional compound on v1 district records. Older entries start with zero calls spent. Invalid counts or incomplete compounds disable regional gameplay. Older builds would drop the counters on resave. Use disposable test worlds and do not downgrade them.
- README, TESTING and REUSE_AUDIT cover the limits and temporary reuse of vanilla staff. DispatchGameTest, DistrictServiceTest and the extended OutbreakGameTest cover stocks, failures, targeting and storage. A local Java 21 assertion sweep checked 729,000 combinations of district, service, prior usage, losses and day. Local Gradle distribution download was unreachable. See PR #6 for the current Java 21 build and server evidence.
- Next, verify the clickable menu and actual pursuit in a live village, and test natural zombie acquisition and pursuit around cover. Police, hospitals and military remain partial. The bell uses existing defenders and supplies without spawning dedicated personnel or buildings. No added per-tick scans.

- Continue from PR #6. The personal needs commit is ee006b9, following 6d8a47a. Reviewed roadmap blob `ca2bae38a0e7b189c54b7a284fcb5d68a6bb9ff0` before updating the Alpha 1 status line. No release gate changed. Keep trials #7, #8 and #9 isolated.
- Afterfall, AfterfallConfig, SurvivalNeeds, Wounds and Fatigue share a once-per-second server player check. The existing wound timer runs independently of fatigue. Vanilla time since rest drives a warning at 20 minutes, then +0.25 vanilla food exhaustion per sprinting second at 40 minutes. This tuning is provisional. `fatigueMinutes` changes the interval between stages or disables both at zero. Existing vanilla statistics count even when the preview was off. No new save fields.
- OutbreakBroadcasts, Hydration and en_us add food, optional water and fatigue to the personal report, before the district signal check. Read the existing `thirst:player_thirst` attachment only when asked. No shadow data, dependency, new HUD or custom water drain. README and TESTING cover settings and remaining client cases.
- [Actions 51869378574](https://github.com/anjo7778/Afterfall/actions/runs/51869378574) at 6d8a47a passed the build and all 13 GameTests including vanilla hiding. New checks are in SurvivalNeedsGameTest and FatigueTest. A local Java assertion sweep checked 3,656,400 ticks across 0, 1, 20, 60 and 1,440 minute intervals and all 20 sampling offsets. [Actions 51872162243](https://github.com/anjo7778/Afterfall/actions/runs/51872162243) at ee006b9 passed the Java 21 build and 15/15 required server GameTests. Sleep, save/rejoin and performance require real gameplay checks.
- PR #8 runs [51871445039](https://github.com/anjo7778/Afterfall/actions/runs/51871445039) and [51871512355](https://github.com/anjo7778/Afterfall/actions/runs/51871512355) completed the hydration round trip, then stopped advancing at different civilian test batch transitions with 13 and 11 passes respectively. No evidence identifies either mod as the cause. See REUSE_AUDIT.md for measured values, hashes and limitations. The follow-up moves OutbreakGameTest, SurvivalGameTest and SurvivalNeedsGameTest into one batch, discards the synchronous actors, then verifies there are no zombies near the shelter witness. [Actions 51872549503](https://github.com/anjo7778/Afterfall/actions/runs/51872549503) at d57794c passed the clean build and 15/15 tests in one batch.
- At 514b7a6 SurvivalGameTest passed mock-player reloads before and after bandaging for inventory, health, hunger and wound persistence. This exercises player NBT and does not replace quitting and reloading a real world.
- [Draft #9](https://github.com/anjo7778/Afterfall/pull/9) isolates the Contagion 1.4.3 candidate, using a short test-only timer and two copies of the same saved player. See that PR for CI results. Infection is not installed here.
- c164282 adds event-driven local warnings for surviving villagers hit directly by a zombie. In the Overworld, a caller can notify up to 12 idle, unthreatened neighbors within 16 blocks, using the vanilla bell memory for up to 300 ticks. Nearby players get a role-specific action-bar message. A caller and each player have separate 200-tick cooldowns. Clerics refuse emergency treatment while threatened before stock is touched. No world scan or recurring NPC tick was added.
- 595b637 adds Wounds, BandageItem, MedicalLoot, ClothSalvage, registration, cleric care integration, /afterfall status wound reporting, item resources and SurvivalGameTest. The feature is behind `alpha1Outbreak`. Registry ids stay present for saves even when disabled.
- Direct zombie hits of at least two post-mitigation points start one non-stacking 60-second wound. The in-game timer is per character, pauses while the flag is off and does not use the persistent-on-death tag. Every ten seconds it requests up to one point of damage while leaving at least one point before other mods' modifiers. No infection is simulated.
- A field bandage stops bleeding and heals up to two points after 40 ticks of uninterrupted use. A successful use incurs a 100-tick cooldown. The preview adds a 35% roll for one bandage in village house, shipwreck supply and abandoned mineshaft chest tables. Loot is generated once by vanilla. White carpet with shears is the renewable fallback. Shears cost one durability per craft, independent of Unbreaking.
- Verify in-game item presentation, client input, respawn, real chunk unloading and performance per TESTING.md. See the current Alpha 1 notes above for later work on needs, infection, civilian behavior and services.

## Implemented on this branch

- 157724c introduced the calendar and daily player tag. acde209 added regional reports, saved service decline, /afterfall status and limited aid. The follow-up adds storage, casualty and report checks plus clearer depleted-stock messaging.
- `District` assigns Overworld blocks to 512×512 areas using floor division. All start open on Day 1. The seed and coordinates give 0–3 days of additional service. Without casualties the earliest district strains on Day 2, becomes isolated on Day 4 and closes on Day 6. All close by Day 9. These are provisional values.
- `RegionalOutbreak` stores the highest observed day and only changed districts in `data/afterfall_outbreak.dat` (version 1). Each qualifying zombie kill of a villager adds one local day of pressure, capped at eight. Advancing time never iterates across the map. Unknown versions or malformed district entries disable the regional feature and log an error.
- `EmergencyCare` uses adult clerics as temporary providers. Sneak-interact with both hands empty. Successful healing restores up to four health points. A district begins with four treatments, loses one each day of isolation and loses access to all remaining aid on closure. The provider's position determines which district pays. Moving or creating a cleric cannot replenish that district.
- `OutbreakBroadcasts` reads the player's current district. Daily delivery checks once per second in the Overworld and preserves the v1 player tag. Outside the Overworld reports wait until return. A status query never consumes the daily bulletin.
- README, ROADMAP and TESTING cover setup and acceptance. Infection and bell dispatch are opt-in. Purpose-built hospitals and custom emergency personnel are still open. Numeric stock represents potential aid, not a guarantee that a cleric has spawned.

## Evidence and remaining checks

- GitHub Actions 51862100147 passed build and the initial mod-load GameTest for 157724c.
- [Actions 51863355214](https://github.com/anjo7778/Afterfall/actions/runs/51863355214) passed `./gradlew build --no-daemon` and `./gradlew runGameTestServer --no-daemon` at acde209 on Java 21. All three required tests passed (load, NBT round trip and finite cleric aid). The additional checks are in the follow-up.
- Local Java 21 source-mode simulation with assertions checked 100,000 seeded locations for boundaries, depletion, monotonic progression and closure. Districts closing on Days 6–9 without losses numbered 24,927 / 24,961 / 25,173 / 24,939. This measures behavior only, not game performance. All 15 English message keys and argument counts checked locally.
- [Actions 51863770737](https://github.com/anjo7778/Afterfall/actions/runs/51863770737) on 0d64d48 passed the build but failed the storage check. The test reopened and deleted its temporary directory before NeoForge's asynchronous write completed. The revised check waits for the final .dat across ticks, then reopens the directory and asserts the original day and district state. No gameplay save logic changed in this fix.
- [Actions 51864287715](https://github.com/anjo7778/Afterfall/actions/runs/51864287715) at 4145ebf passed the build and all six required GameTests. The IO worker still logged a missing temporary directory in cleanup after moving the completed file. The follow-up defers removal of the temporary test file and directory to JVM exit.
- [Actions 51864844422](https://github.com/anjo7778/Afterfall/actions/runs/51864844422) at 6f75693 passed all six district tests with no further district I/O errors.
- [Actions 51867495029](https://github.com/anjo7778/Afterfall/actions/runs/51867495029) at 595b637 passed the Java 21 build and all ten required GameTests, including four new survival checks. A follow-up tests real damage dispatch and disables the flag to recheck the same successful chest seed, crafting input, damage and treatment. The bandage model JSON passed local geometry and texture reference checks. The client has not rendered it here.
- [Actions 51867949951](https://github.com/anjo7778/Afterfall/actions/runs/51867949951) passed the live damage and flag checks on 64c13f9 (10/10). [Actions 51868833742](https://github.com/anjo7778/Afterfall/actions/runs/51868833742) passed the build and 12/12 tests on c164282 including warning memory, danger-based treatment refusal, cooldown and negative cases. The follow-up adds a witness activity test. See the latest PR run for its result.
- Local Gradle 9.2.1 distribution download is unreachable here. Check the latest PR run for build and GameTest results. See TESTING.md for outstanding client checks including live death/respawn and save reload, trading, dimension travel, actual zombie conversions and FPS/TPS/memory.
- Next, test the enabled client path and regular server with each candidate separately, including real sleep and rejoining. Check the trials in #8 and #9 before deciding on a provider. Test infection at default settings before proposing balance changes. Model further services separately from the preview's cleric supply.

# Phase 0 handoff

**Branch:** `phase0/close-20261225`, based on `phase0/foundation` at `02c326d` with `docs/phase0-audit-initial-20261225` at `628c83f` merged in.  
**Updated:** 2026-12-25, by Claude  
**Do not push to `main`.**

## Current fact

The Phase 0 exit criteria are met. Afterfall builds and runs on Minecraft 1.21.1, NeoForge 21.1.235, and Java 21, on a dedicated server and on a Windows client. No gameplay is implemented. Every alpha flag defaults to off.

## This session

- The developer ran `runClient` on Windows and supplied the F3 screenshot. Claude read the client log, config, and options from the same checkout.
- Changed files: `README.md` and `docs/` only. No Java, Gradle, or workflow file differs from `phase0/foundation`.
- The code, roadmap, and audit are now on one branch. The earlier handoff files are merged into this one.
- Stale lines were corrected: the "unpushed migration" text, two answered open questions, and a table in the audit that did not render.

## Evidence

Full results are in [PHASE0.md](PHASE0.md).

- Build: GitHub Actions run 51849069156. Later pushes to `phase0/foundation` also passed.
- Game test: `All 1 required tests passed :)`.
- Dedicated server: `Done (17.890s)!`, and 20.06 TPS idle.
- Windows client: Afterfall in the mod list, a new world created and saved, 117 FPS under a 120 FPS limit.

## Not tested

- Uncapped FPS, reloading a saved client world, and any gameplay scene.
- Any third-party mod on the client. Lost Cities `1.21-8.4.8` has run on the dedicated server only.

## Decisions that still hold

- Do not recreate the migration. It is commit `4ac9dcc`.
- Do not copy GPL-3.0 code from Colony Autopilot or ColonyOverhaul while Afterfall is All Rights Reserved.
- Do not pin a third-party mod until a dedicated server and a client have both launched with that exact file.
- SCP content stays out of the project.
- Do not commit a smaller Vineflower heap. GitHub's runner works with the default.

## Pull requests

This branch contains the commits from pull requests #2 and #3. It covers the metadata and Java 21 changes in #4. #1 edits the retired 1.20.1 roadmap. If this branch is merged, those four can be closed.

## Original next step

Alpha 1 is the next phase in the roadmap. Before gameplay code, audit existing 1.21.1 NeoForge mods for zombies, player needs, infection, and scavenging. The current audit has no candidates for them.

## Open decisions for the developer

- Whether Alpha 4 depends on MineColonies.
