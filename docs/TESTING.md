# Test plan

## Current checks: Minecraft 1.21.1, NeoForge 21.1.235, Java 21

| Check | Command | Pass |
| --- | --- | --- |
| Build and unit tests | `./gradlew build` | `BUILD SUCCESSFUL`. GitHub Actions runs this on every push. |
| Server GameTests | `./gradlew runGameTestServer` | `All 34 required tests passed :)`. GitHub Actions runs this on every push. |
| Dedicated server | `./gradlew runServer` | `Done` in the log, with Afterfall in the mod list |
| Windows client | `.\gradlew runClient` | A world opens, and `run/client/logs/latest.log` lists Afterfall |

For performance readings, use F3 with VSync off, an unlimited frame limit, and a full-size window, and record the scene and settings. Results so far are in [PHASE0.md](PHASE0.md). Do not commit mod JARs.

### Target hardware and frame times

1. Launch `.\gradlew runClient -Palpha1Profile` in PowerShell. Start with a copy of a populated Overworld save. Keep the seed, time, weather, resolution, render and simulation distances, JVM memory, camera route and mob population comparable. Record hardware, shader name and preset, resource pack and GUI scale.
2. Warm up the scene. Run `/afterfallprofile` and walk a repeatable 60-second route past a bell, occupied shelter and nearby zombies. Avoid pausing and changing dimensions, which discard a sample. Use `/afterfallprofile cancel` if the scene changes. Repeat three times on fresh copies with the preview off, then with it enabled. Repeat on the intended shader and 64× profile.
3. Record the complete `AF_PROFILE seconds=` line from `run/client/logs/latest.log`. Compare mean FPS with the 60 FPS target and 40 FPS fallback. Check p95, p99 and worst frame intervals in milliseconds. `over25ms` counts intervals slower than 40 FPS and `below30FPS` counts those above 1/30 second. `over50ms` is a subset of both. These are frame counts and can overlap. Divide by the total frame count for comparable percentages.
4. Peak sampled heap covers Java memory sampled every quarter second. Integrated TPS uses server ticks over the same period. On a remote connection it is unavailable, and flags describe the local config. Measure the regular server separately. The eight-second software client sample in CI exercises the recorder without satisfying hardware acceptance.

### Simultaneous sounds and melee defense

With Zombie Awareness absent, `NoiseGameTest.investigateBehindCover` uses two detached Survival players closing containers 16 blocks apart on the same tick. Require `AF_HEARING simultaneous sources=2 paths=4`. Three zombies must begin investigating the first source and a husk next to that source must investigate the second. Neither group should receive a combat target. Remove the husk and require at least two of the original zombies to round the wall. `NoiseWindowTest` covers nearby repeats across chunk boundaries, increasing sound ranges and the sliding limit of eight searches in five ticks. The limit of eight listeners per search and 60 ticks between route requests per mob still applies.

After integrated respawn the fixture equips an iron sword and shield. Two husks approach one at a time on open ground. Each shield impact permits one fully charged client attack on a crosshair hit. Require `AF_COMBAT wins=2`, four or more blocks per fight, two server-credited husk kills, at least eight points of sword wear and no injury or infection. The server tracks shield impacts via the shield item usage stat. The damage-blocked stat stayed at zero on the pinned build. Random spawns remain disabled. Repeat in populated terrain with naturally acquired equipment before drawing balance conclusions.

### GameTest batch placement

To reproduce the CI test server run, use `./gradlew runGameTestServer -Palpha1GameTestCheck --no-daemon`. This development build includes TestBatchChunks in the loose mod classes. Record the random test origin and AF_TEST_CHUNKS counts. It adds one chunk around the initial test tickets and removes the added tickets at shutdown. A 4,000-tick limit from the first server tick fails a stalled batch even if no tickets appear. A line with blank slots in the progress display means tests still await startup. Never treat a partial batch as successful. Repeat without the property to compare the standard runner.

### Packaged JAR on the GameTest server

Run `./gradlew runGameTestServer -Palpha1PackagedCheck --no-daemon --no-configuration-cache` by itself. The Alpha 1 outbreak PR runs it after the ordinary server suite. It builds the gameplay JAR without the client, dedicated, profiling or chunk guard sources and rejects mixed profiles. The task removes loose project output from the launch classpath, clears MOD_CLASSES and puts the JAR in a fresh `build/alpha1-packaged-*/mods` directory. A separate `afterfall-test-guard.jar` supplies the same test-only chunk margin and deadline. Keep this helper out of packs.

Require the mods-folder discovery line for the gameplay JAR, `AF_TEST_CHUNKS`, the two-source hearing regression, all 34 or more required tests passing and `AF_PACKAGE PASS`. The packaged test uses NeoGradle's GameTest runtime. A production NeoForge installation with a remote client and a retained save needs separate validation.

## Disposable client check

The #6 and #10 PR workflows run `bash tools/alpha1-client-check.sh` in a disposable Linux checkout with Xvfb and Java 21. This enables both flags only in the test directory. Regular builds exclude the acceptance sources. The client creates a flat Survival world with natural spawning disabled from creation, seed 7211, opens a prepared chest with Use and takes a single rolled bandage through the chest menu. With regeneration disabled, a controlled bite causes bleeding. The client holds Use for part of the two seconds and releases it. Check AF_FIRST_AID for the unchanged wound and supply. Retrying for the full duration must spend one bandage, restore two health points, apply a cooldown and leave infection active. Regeneration resumes. Two husks start eight blocks east, two blocks either side of the player. Both must independently target the player before the client holds Forward facing west. Require `AF_RETREAT targets=2` after at least 20 blocks without fresh bleeding. Each husk must still see and target the player and have followed at least six blocks west. The harness removes them at the checkpoint and releases Forward. This checks pursuit on open ground, not escape, fighting or route finding through a village. A separate zombie must then select and approach the visible player without a forced target. A cleric issues two doses via the hospital dispatch logic. The player takes one, a resident takes the other after a witnessed attack. No bandage can be issued from the exhausted reserve.

The test advances one dawn every 20 ticks and checks the automatic bulletin for each day. A log and plank smelt into charcoal during the scenario. On Day 9 the hospital must refuse further aid. The player picks up supplied sugar and paper, takes the charcoal from the furnace menu and uses the 2×2 inventory grid. Require AF_CRAFT showing exactly one suppressant, no remaining inputs and an empty furnace. Check the result again after reload. The reopened save must retain both patients' treatment, the precise paused player timer, resident UUID, crafted item, depleted cache and district day without repeating the bulletin. After verifying the restored save, advance the player's medical clock through the rest of the first dose and one active second. The client uses the crafted dose from the hotbar. Require `AF_RENEW day=9 crafted=1 left=0` after 40 normal ticks. The server checks that one item was spent, infection stayed paused and only the reserve decreased. A second bite then reopens bleeding. The test advances medical time to one second left. A normal server tick must cause death and the client must request a respawn from the death screen. Require both AF_RESPAWN messages and `AF_CLIENT PASS saved and rejoined`. A fresh life clears personal wounds and infection, preserves the bulletin marker before the next scheduled broadcast, and leaves the resident, district closure and empty chest intact. Check the trial HUD separately. Verify natural loot frequency, human control feedback, gathering ingredients, continuous survival and populated terrain separately. The logged FPS, integrated tick rate and shared heap describe software rendering. Repeat on target hardware with the intended shader and 64× profile.

## Dedicated development server restart

Run `xvfb-run -a ./gradlew alpha1DedicatedCheck -Palpha1DedicatedCheck --no-daemon --no-configuration-cache` on a disposable Linux checkout. The Actions client script runs this after the integrated check. This profile reuses NeoGradle's Java 21 launch settings and makes a new directory under build for every pair of passes. Only its temporary server binds an offline test player to loopback on a random port. Keep this separate from production worlds. Normal builds exclude the dedicated test sources.

For isolated comparisons, pass `-Palpha1TrialConfig=path/to/config` to the dedicated task. It copies only TOML files from that directory to the three fresh development configs once, excluding Afterfall's common settings. The second start uses each mod's saved settings. Omit the property for the standard profile. The path supplies no runtime dependencies. See PR #7 for the separate checkout and the integrated client setup.

The client waits until its loading screen clears. With #10 it also waits for the server to return and stow the glass after the remote Use action. Then it sends `afterfall_fixture_ready` once to start the timed scenario. This command only exists in the disposable dedicated profile on the first two passes. The normal server has no fixture commands. A missing acknowledgement must fail the run within 600 server ticks.

Require the AF_DEDICATED client and server PASS lines for the first two process pairs. First, an adult villager with a controlled meeting memory triggers team discovery. The test moves a non-operator Survival character within reach. The client looks at the bell, sends `/afterfall status`, reads the hospital option and submits its exact click command. After receiving one bandage the client is moved out of reach and repeats the old command. Require `AF_DEDICATED menu PASS`, a contact refusal, one hospital call spent and exactly one bandage. This checks the network action and server validation. A physical mouse click on the chat link still needs manual verification. The character then takes a controlled bite and gets temporary treatment. The calendar advances to Day 2. The client sends `/afterfall status` and checks the actual replies. After disconnect the server stops normally. The second pair uses the same save without reseeding. Compare character and all four responder UUIDs, bell, remaining hospital calls, carried bandage, bleeding, suppression, original disease clock and absence of a duplicate automatic bulletin. Require the water line to be absent on the base profile. Compare the separate trial on #10. This is a development server check on loopback. Keep long sessions, latency, production packaging and manual HUD review separate.

On the second connection, after checking the roster, require `AF_DEDICATED alarm PASS`. A stationary husk is added in sight of the post. The soldier must target it, a villager must receive the rescue warning and medical service must pause. Require the client report to show warnings=0 before restart and warnings=1 after the husk appears. The gold rescue message must remain readable with the status report. The resident has no AI in this flat fixture, so the warning alone cannot prove shelter navigation.

The third launch uses a separate normal Overworld with structures on, seed 7211. Only this test locates a village and temporarily forces a five-by-five chunk square to simulate a visitor. No clock changes, artificial residents, placed bells, injected memories or direct deployment calls. Require `AF_VILLAGE PASS` with a Day 1 adult's actual meeting point and four different on-duty roles assigned there within 1,200 ticks. Set aside production performance and village coverage across seeds for separate checks.

### Connected village, treatment and loot check

The third pass starts a new non-operator Survival character with infection enabled and an empty inventory. The fixture positions the client at the generated bell. Request one bandage and one suppressant with the ordinary cooldown. Both hospital calls must be spent. At the house the client opens the unopened chest and transfers the contents through its normal menu. Require `AF_ROUTE hospital=0` with natural loot IDs and totals after subtracting the two orders. The server never fills the inventory, sets a loot seed or removes items.

Minecraft tick sprint skips waits between ticks. Check every calendar tick from team discovery. Verify health, food, wound state, loot counts, the chest, daily bulletins and the district ledger each dawn. The client must remain connected. The scenario returns to regular speed twice.

- Day 5 starts with a controlled husk placed in sight. The fixture sets its target and initial grip. The husk's own melee AI must land the damaging hit. Remove it on the first wound. Require a bite message, an active infection and a bandage consumed by holding Use. The dose and natural loot must remain in the inventory.
- On Day 7 use the saved dose from the hotbar. Require a frozen infection clock with a positive reserve on Day 8, one expiry notification and a decreasing clock on Day 9. The combined seconds must equal the onset time plus one dose minus elapsed loaded seconds, within one second. Check `AF_COURSE` throughout.

Require all four regional stages, the original four staff off duty, zero stock, `AF_COLLAPSE PASS` and `AF_ROUTE client PASS 3 bulletins=9`. On pass four a fresh server and client reopen the same world. The properties file holds expectations only. Require `AF_REOPEN PASS`, the same player, health, hunger, natural loot and roster, the empty chest, closed district and `AF_ROUTE client PASS 4 bulletins=0`. Verify the resumed infection has counted down by the loaded seconds after rejoining, allowing two seconds for disconnect and tick alignment.

Random spawns are disabled. Neither the guided starting positions nor this one encounter establish unassisted travel, sustained fighting or water balance. Measure ordinary TPS outside tick sprint.

## Alpha 1 district acceptance

The automated suite covers district timing and boundaries, mod load, a saved-data round trip, reopening isolated Minecraft storage, copied player report tags, zombie casualty filtering and mock-player treatment. A combined fixture scavenges from a village table on Day 1, jumps the calendar to Day 9, takes a real zombie hit, reloads district and player data, confirms the emptied cache stays empty and treats the wound from carried stock. This uses a mock player and an accelerated calendar. These checks supplement the following live checks.

Use a disposable Overworld with commands enabled. Keep both hands empty for aid. Record client and server logs, world seed, day and district ids. Run the enabled checks on an integrated client first, then a dedicated server.

1. Leave `alpha1Outbreak` off. Confirm no broadcasts or status command, and no treatment when crouching. Enable it and restart with a fresh world.
2. Confirm the Day 1 bulletin arrives once. Exhaust treatment before hospital calls, then exhaust both. The stage should remain visible throughout. When bleeding with no treatments, check the bell hint while calls remain and the carpet recipe when none remain. Active infection with no calls should show the field suppressant recipe. Check that disabled infection produces no advice. Check `/afterfall status` without operator privileges. Cross x = 0, 512 or -512 and repeat. A status query should not spend supplies or trigger another daily message.
3. Place an adult cleric well inside the district, for example with `/summon minecraft:villager ~ ~ ~ {VillagerData:{profession:"minecraft:cleric",level:2,type:"minecraft:plains"}}`. Check normal trading. Try an empty-handed crouch interaction at full health and again after taking damage. Confirm that only successful healing consumes a treatment and that another cleric in this district shares the balance.
4. Save, quit and reopen. Check the remaining balance and absence of duplicate messages. Die and respawn. Recheck the same district. Exhaust aid and verify that another district retains its own stock.
5. In a fresh district on Day 1, let zombies kill villagers on Easy to avoid conversions. Each recorded zombie kill advances local pressure by one day. After eight losses the district must be offline. Check that another district is unaffected. Observe conversions separately on Hard.
6. Sleep through a night, then use `/time add 48000`. Expect one latest report per change. No district should offer care by Day 9. Rewind with `/time set 0` and confirm closed districts stay closed. Travel to the Nether, advance a day, and verify local reports resume on return.
7. Record FPS, TPS, tick time and memory in the same scene with the flag off and on. Repeat with the intended shaders and 64× resources when available.

## Alpha 1 emergency personnel

The integrated scenario leaves `emergencyPersonnel` off to cover compatibility with the earlier preview. The dedicated server and remote client enable it. Require a server roster of four with their original UUIDs, uniforms, equipment and assigned bell after a full restart. Require the client to render all four roles on both launches. Inspect the first connection’s `afterfall-responders.png` artifact on #6 for misaligned faces or kit. The restart pair uses a controlled flat-world meeting memory. Check the separate village result for naturally acquired memory. GameTests also obstruct and then clear the post, checking that lack of headroom spends no team and a village path can support the team. The screenshot uses a short 48-degree view before the scripted injury. Use the second connection’s `afterfall-hud.png` for the status report and alert on a 1280×720 client at GUI scale 2. Compare #6 to the isolated #10 provider run for overlapping elements, missing text or a second water bar.

1. Try an inhabited village with both flags enabled during the open stage. Check that an empty player-placed bell does nothing. Block space around the meeting bell, then clear it. No new chunks or blocks should be required. Watch for the four distinct roles.
2. Use the original bell for patrol, ration and medical calls. Check that a second bell, a nearby cleric and a player-built golem cannot replace missing personnel. Check a direct medic visit near a district border against the assigned district's stock. Compare danger, infection, suppression and disabled flags.
3. Compare a zombie in sight and behind a solid wall. Observe the officer's short-range defense and dispatched pursuit, the soldier's longer defense range, the rescue alarm and the civilians' ability to reach real occupied shelter. Check cooldown and frame times. Remove a responder, break and replace the bell and reload. A district must never generate another team. Check a different district and late-stage refusal.

## Alpha 1 emergency dispatch

Run the checks below with `emergencyPersonnel` off to cover the original providers.

GameTests cover district history, bell targeting with the preview off and on, inventory and staffing refusals, and assigning an existing golem. The file reopen test also checks a ration debit. The invalid counter case deliberately sends a malformed in-memory tag to the loader. Expect one logged invalid outbreak data error in the test process.

1. In a fresh Survival village, point at a bell and use `/afterfall status`. Test the clickable entries as a non-operator. Compare looking away, an obstructed bell, five blocks away, Creative, Spectator, Nether and the preview off. A call should require fresh sight of a bell. Normal ringing should still work. From x = −0.5 face a bell at x = 0 with different reserves across the boundary. Confirm the district label, stage and both counts match the bell and menu. Turn away and check that status and the next daily bulletin use the player's district. A stale link must still fail without a visible bell.
2. Check missing or frightened staff and a full inventory. Confirm no stock spent. With an idle awake cleric nearby, collect a bandage, then a ration from a separate available adult who is not a cleric. Confirm a lone cleric cannot staff the ration desk. Check that the menu shows unavailable options in gray and never makes a guard target a zombie on its own. Introduce a zombie within eight blocks before clicking an old link and confirm stock stays unchanged. Each successful request should give one item. Check the separate cleric treatment balance. Wait at least one second between calls.
3. Check a player-built golem, no zombies, a zombie behind a wall, and an idle village golem with a visible zombie. Only a confirmed target assignment should cost a call. Observe whether the guard can reach it and how vanilla AI retargets.
4. Move the bell or use another in the same district. Save and reopen. Confirm charges persist. Compare another district and test each stage against the README. Record tick time in a crowded village.

## Alpha 1 personal needs

The isolated GameTest server sets the vanilla time-since-rest stat on a mock server player. It checks sprint cost before and after each switch, at the exhaustion threshold, after resetting rest, and in Creative. The hydration format test checks missing, disabled, invalid and valid readings. The pure Java tests cover the timing of both warnings. None of these simulates a real night of sleep.

- Set `alpha1Outbreak = true` and `fatigueMinutes = 1` in a disposable profile. In Survival, sleep and check `/afterfall status` at wake, after 60 seconds and after 120 seconds at 20 TPS. Expect Rested, Tired and Exhausted, with one warning at each transition. Compare food cost while sprinting and walking. Test Creative, Spectator, riding and standing still.
- Rejoin while exhausted, change dimensions and rewind world time. Check the vanilla time-since-rest statistic and the personal report. Only the district report should require Overworld reception. Compare a full sleep, an interrupted bed visit and a death. The vanilla stat determines the result.
- Set `fatigueMinutes = 0` and restart. Recheck food, wounds and normal sprint cost. Disable the preview separately to verify the command and all additional costs are gone.
- With no thirst provider, check the report omits water. Repeat without a provider on NeoForge 21.1.262 before adding Thirst Was Taken 2 from isolated PR #10. Check exactly one water reading at 0, 14 and 20, and none when disabled. PR #8 is for the two older alternatives only. Verify drinking, untreated water, HUD agreement, rejoin, death and server restart before selecting a dependency.

## Alpha 1 exposure and suppression

With both preview switches on, check a shield block, a single swipe, escaping a grab and a follow-up hit from the same zombie. During a grab, let a second zombie strike. Its hit must leave the original grip in place. Verify that a dead or separated attacker loses its grip and that only one follow-up bite is possible. Compare armor at full and low durability. Test bleeding during close and ranged kills. Check `/afterfall status` after a bandage, a dose, a repeat dose, a real quit and rejoin, and suppression expiry. Crouch and interact with paper to check a villager. Verify the paper stays in hand. A clinician with an active unsuppressed infection should refuse aid and resume when treated and safe. At a fresh Day 1 bell collect one suppressant and one bandage, then confirm both options are exhausted. Test villager treatment and conversion, a fresh life after death, and obtaining supplies after district closure. Verify both switches separately and test the Contagion trial in its own profile.

The field treatment test steps the infection clock through all 9,600 seconds of eight vanilla days, consuming four ingredient sets. At ten minutes left, start treatment and renew on expiry. Save and reload the player and district tags at the Day 6 closure. Check that the last two doses still work and the patient reaches Day 9 with ten minutes of suppression and ten minutes left on the original infection clock. This fixture supplies materials, debits the crafting inputs explicitly and steps the medical clock. It cannot measure practical scavenging time or replace a continuous Survival session.

## Infection candidate checks before integration

- Use PR #9 separately. Before discovery, test ordinary and extended brewing, loot, trading, direct drinking, splash and lingering effects, carried-in items, milk and death prevention. Refuse a premature use before consuming a dose. A blocked effect alone is insufficient.
- Compare a bandage, temporary treatment and a cure on the same saved infection. Check remaining time after a full quit and rejoin. Check repeated treatments and whether a hidden timer still kills the player after the visible timer was extended.
- Survive a first-day infection with no cure and no functioning clinic. Check access to temporary treatment after local stock is exhausted. Measure this against the actual day length.
- If research is adopted, verify discovery survives a restart, a lost facility and character death. Test that it unlocks access without silently treating anyone or allowing infinite stock.

## Alpha 1 wounds and scavenging

The survival GameTests temporarily toggle the preview inside the dedicated GameTest process, restoring the previous flag before returning. The bandage test saves after interrupted use, loads the player, advances the wound, applies one bandage and loads again. It checks health, timer, food and remaining supplies. The disabled case reuses a chest seed that produced a bandage while enabled. For in-world GameTests, enable it manually on a disposable world.

- With the flag off, check an unopened village chest, the wool carpet + shears recipe and zombie damage. No Afterfall supplies, crafted bandage or new wound should appear.
- Enable the preview. Let a zombie inflict at least two points of damage. Check the warning and `/afterfall status`. Relog during the wound and verify the remaining seconds. Confirm the wound ends on respawn.
- With natural regeneration off, observe the ten-second damage cadence and the one-minute expiry. Check near half a heart. Try a shield, armor, more hits, a cleric, and an interrupted bandage. Record actual health and stack counts.
- On a fresh stack, hold Use for 40 ticks. Verify the cooldown, item display, sound/visual feedback, offhand use and no charge at full health without bleeding. Try both Survival and Creative.
- Combine shears and one wool carpet of any color. Confirm one bandage and one point of tool wear. Test nearly broken shears and shift crafting.
- Check village house, mineshaft and shipwreck supply chests. Empty a chest, unload its chunk, return, then save, quit and reopen. Verify that the inventory remains empty. The automated test exercises chest serialization separately from this live chunk lifecycle.

## Alpha 1 pursuit

In Survival, compare walking and sprinting past a wall. Close a chest behind it, then leave the area. Check that an idle group heads for the sound and can acquire a visible player after clearing cover. Test blocked and unreachable paths, busy zombies, explosions, and the disabled preview. Compare tick cost near a horde and repeated activity in loaded chunks. Keep PR #7 in a separate instance.

## Alpha 1 local civilian response

The server tests check that direct damage signals nearby villagers, pauses cleric care, and respects cooldown, distance and silence. A separate test checks that a witness enters the vanilla hide activity with no zombie in sight. The shelter fixture checks an AI-enabled cleric in a roofed room with a real bed, a wall and an offset opening. Listen for AF_SHELTER arrival and recovery. The fixture assigns the vanilla home memory but leaves navigation to the villager. The sealed variation closes the opening and requires the cleric to stay on the original side, leave the wall intact and resume duty after the alarm. The occupied variation uses a second, stationary villager sleeping in the bed during the alarm. Require the cleric to reach shelter in the hide activity without evicting the sleeper, then resume service. Verify generated shelter layouts, crowds and raids separately.

- In a disposable Overworld village with the preview enabled, stand within 16 blocks of a villager attacked by a zombie. Verify a gold warning in the local message list and distinguish a child, an adult and a cleric. Confirm a second attack within 10 seconds does not spam warnings.
- Verify idle witnesses with a reachable shelter react. Compare a blocked path, a village without a bed, a trading cleric and an active raid. A warning should not interrupt an existing trade or overwrite panic.
- While the cleric is alerted, request treatment with empty hands while crouching. Check health and district stock. Both should remain unchanged. Remove the threat and repeat once the cleric has calmed down. Expect exactly one charge when treatment succeeds.
- Try a silent victim and a listener outside the 16-block radius. Repeat with the preview disabled. Observe vanilla responses separately from Afterfall's calls.

## Legacy: Minecraft 1.20.1 Forge

**Status: legacy.** This section describes the retired Minecraft 1.20.1 Forge / DeceasedCraft 5.11.23 gates. It is not the current test plan. Do not run it as an Afterfall 1.21.1 requirement. The checks above replace these gates. The historical text is kept so it is not silently deleted.

1. Standalone Forge 1.20.1 / Forge 47.4.10 compile and tests on each push.
2. Selected-mod integration with pinned legally obtained dependencies: Create, TaCZ, Immersive Vehicles, Lost Cities, Immersive Engineering and Extreme Reactors.
3. Full DeceasedCraft 5.11.23 baseline, including exact configs, scripts, datapacks, manifests and Java 17; test startup, new world, save/reload, construction, NPCs, firearms and vehicles.
4. Separate Windows client visual/input/performance tests; dedicated server alone cannot verify these.

Full pack provisioning and client automation are NOT configured yet. Do not commit modpack JARs. Record baseline failures separately from Afterfall regressions.

Known baseline crash (2026-12-24): Superb Warfare 0.8.9.2 GeoModelAccessor requests missing GeckoLib GeoModel.animTime field with GeckoLib 4.8.6. Investigate in a duplicate instance.
