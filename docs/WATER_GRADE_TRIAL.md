# Thirst Was Taken 2 trial

Disposable branch only. Do not merge the build files, the trial dependency or the tests as a pack change. PR #8 used different mods.

- [Upstream 1.13.0](https://github.com/whoisnighter/ThirstWasTaken2/tree/e9b710c11f59a43496e296cf4ac618eaf19b94ea) lists Java 21 and NeoForge 21.1.262 for Minecraft 1.21.1. The normal preview remains on 21.1.235. No Create or alternate hydration provider is included. The mod is GPL-3.0. No provider source or JAR is bundled.
- Run `./gradlew build --no-daemon`, then `./gradlew runGameTestServer --no-daemon`. Check AF_WATER for version, SHA-256, API, hydration and buffer per grade. The test sets initial state through the provider, finishes a bottle and reloads player NBT. The report only reads the public API. The legacy parser remains for its regression tests.
- Before selecting a pack version, verify a clean and existing world with the loader alone, then with this exact mod on client and dedicated server. Compare the report with one live thirst HUD, grade tooltips, depletion, untreated water effects, death, dimension travel and real rejoin. Confirm absent-provider startup separately with an optional API boundary. Only the trial fixture links directly to the provider. The report uses the same optional bridge as the preview. Verify absent startup on PR #6.

[Actions 51876211159](https://github.com/anjo7778/Afterfall/actions/runs/51876211159) passed the initial direct API experiment at 0f54d68. All 20 server tests passed. Version 1.13.0+1.21.1-neoforge, API 2, SHA-256 `ba7b4e0efb021a522ebdb3624e2f47b42fe58fbd063ca66e0fd95fa042c24e75`. Grades 0–3 each restored 8 to 14, with reserves of 0, 1, 2 and 4 respectively. Each returned one glass bottle. Both values survived a mock player NBT round trip. Follow-up checks the optional API path and the personal report itself at empty, partial, full and disabled thirst.

## Integrated client

The disposable client check runs on the PR merge build against #6. WaterClientCheck visits the four bottle grades before the Day 1 scenario, then compares the Afterfall reading with the client API reading observed after rendering the provider's thirst bar. It repeats the comparison on a new connection to the reopened world. Check for four AF_WATER connection messages, two on the initial connection, one on rejoin and one after death on that second connection. Require matching HUD sessions and the final AF_CLIENT PASS. This checks the layer callback and synchronized values. Pixel layout, real hardware timing and a standalone dedicated-server connection require separate checks.

[78baac5](https://github.com/anjo7778/Afterfall/actions/runs/51880972751) passed the client step with synchronized 14/20 values after drinking and again after rejoining. The Day 9 medical and inventory checks also passed. The full job failed at the base hearing fixture because the simulated server player did not enter Survival. Repeat against the split investigation and pursuit checks on #6. Keep the loader and dependency changes here.

## Loader control

For this PR only, the separate "Thirst trial loader control" workflow uses the first parent of the tested PR merge after verifying the second parent is the trial head with `-Pneo_version=21.1.262` and no thirst mod. Compare the base GameTests and integrated rejoin against the PR merge job. Check for `water=OptionalInt.empty` in the control and the two synchronized HUD values with the provider. The main preview stays on 21.1.235. This leaves a normal dedicated connection, restart, save upgrades, manual HUD and depletion checks open.

[7c99040](https://github.com/anjo7778/Afterfall/actions/runs/51881877623) against da90089 passed all 26 GameTests and the real integrated client check. The provider layer and server both reported 14 on each connection. The visible pursuer reached the player in 52 ticks. Day 9 in this scripted flat scene recorded 64 FPS, 19.90 integrated TPS and 535 MiB used shared heap under software rendering. Compare [base run 51881857466](https://github.com/anjo7778/Afterfall/actions/runs/51881857466). These separate runners do not measure the cost of the provider.

[Control 51882558648](https://github.com/anjo7778/Afterfall/actions/runs/51882558648) used the event base SHA. That field still referred to e68a429, which predates the new client script. Its 19 passing GameTests are excluded from the comparison. Check AF_CONTROL for the actual base in the replacement job and compare the same 25 shared tests.

[Trial 51882558569](https://github.com/anjo7778/Afterfall/actions/runs/51882558569) on 83372c8 passed all 26 tests with the provider, the nine-bulletin check, the clinic and civilian episode, the field recipe, and the rejoin. Both connections reported 14/20 at the HUD event and server. The [pinned preview](https://github.com/anjo7778/Afterfall/actions/runs/51882439674) without a provider passed all 25 tests and the expanded client check on 21.1.235.

[Trial 51883253460](https://github.com/anjo7778/Afterfall/actions/runs/51883253460) reached the hearing test and recorded two arrivals. Seven server fixtures remained unstarted with the runner at (-1380439, -59, -5468128). The loader control also stopped advancing in its combined Gradle step. Keep both results out of the comparison. The next run isolates build, server and client stages and uses the identical development-only batch margin and deadline on both profiles. Inspect AF_TEST_CHUNKS and require full server counts plus saved rejoin on both sides.

## Controlled depletion on a connected client

The [previous matched comparison](https://github.com/anjo7778/Afterfall/actions/runs/51884946258) passed all 26 server tests and confirmed 14/20 on both connections. The [loader control](https://github.com/anjo7778/Afterfall/actions/runs/51884946255) used the same 2ce9c04 base with hydration absent and passed 25/25. The batch margin kept both jobs progressing at new positions. The original stall remains unexplained.

The new check first verifies the four grades and 14/20. At tick 260 it seeds one point of reserve and two pending exhaustion costs. Only normal provider ticks should spend those costs. Expect 14/20 with no reserve at tick 261 and 13/20 at tick 262. The report must leave provider state unchanged. Confirm 13/20 in the rendered layer and server report before and after reconnect. Duplicate provider layer callbacks in one frame fail the trial. This exercises the tick and HUD hooks. It cannot identify overlapping artwork or validate the long-term drain rate, dirty water effects or dedicated-server restart.

[571a0cf](https://github.com/anjo7778/Afterfall/actions/runs/51886792791) passed 28/28 server tests with the provider. The connected player spent the reserve on tick 261 and lost exactly one water point on tick 262. The layer and report agreed at 14 before depletion, 13 after and 13 on rejoin. The [control](https://github.com/anjo7778/Afterfall/actions/runs/51886792736) checked out 83100b3, passed 27/27 without the provider and omitted water. The follow-up also checks each grade's reserve on the real player, exactly one returned bottle, and that the post-drain HUD reading actually occurred before disconnect.

## Death on the second connection

[78b7411](https://github.com/anjo7778/Afterfall/actions/runs/51887428134) passed all 30 GameTests and the connected grade, drain and reload checks on 4d4644c. The follow-up keeps the last glass bottle in the inventory and leaves the hand free for the shared chest and first aid controls. After the rejoin at 13/20, let the infection expire. Check the provider's default state on the new player and require a fresh HUD reading at 20/20 with five reserve points on the server. The second connection stays open during respawn. This test never writes thirst after the initial drain setup.

## Dedicated restart

On the first dedicated connection the test finishes grades 0–2 on the server. A remote player uses the pure bottle via the Use key. Expect 14 water, four reserve points and one glass bottle before and after a full shutdown and reconnect. On both passes compare the rendered HUD callback and the actual server reply to the non-operator status command. Require AF_DEDICATED server water PASS and AF_DEDICATED HUD PASS for each process pair. The second pair never sets hydration. To isolate the independent first aid scenario the test removes randomized illness effects between the initial controlled samples. The separate illness fixture below checks the interaction with wound treatment.

## Separating first aid from water illness

The dedicated GameTest process supplies a forced zero roll to the provider's sickness handler at Normal difficulty. Grades 0 and 1 should apply both stomach illness and poison and block food healing. Grades 2 and 3 should do none of these. Verify the field bandage restores two health points and stops bleeding without removing either water effect. This deterministic check is separate from the real bottle hooks. It does not measure natural illness frequency or the duration of cramps.

[Base 71abf53](https://github.com/anjo7778/Afterfall/actions/runs/51889452488) passed all 29 GameTests on 21.1.235 and the dedicated two-launch control without a provider. The same player and cleric reloaded on Day 2, the healing reserve stayed spent, the bleeding and suppression timers continued, and the command omitted water on both connections.

## Restart evidence and crafting follow-up

[6a1528c on 71abf53](https://github.com/anjo7778/Afterfall/actions/runs/51890187984) passed the Java 21 build, 31/31 server tests and all four forced illness cases. The integrated player rejoined at 13/20 and respawned at 20/20 with five reserve points. The remote player's glass bottle, 14/20 water and four reserve points survived a full restart. The client layer and real server command agreed on both connections. The [matched loader control](https://github.com/anjo7778/Afterfall/actions/runs/51890188044) passed 29/29 with no water in either reply.

[4d29e57](https://github.com/anjo7778/Afterfall/actions/runs/51890489416) passed 29/29 on the pinned loader with the added furnace and inventory sequence. For this comparison require one empty glass bottle on both sides after crafting and reopening the world. Check AF_WATER rejoined after crafting and AF_CRAFT. These test supplies are provided. Natural gathering, long-term drain, visible HUD layout, upgrades and performance remain open.

## Staffed village comparison

[43c202f](https://github.com/anjo7778/Afterfall/actions/runs/51891229769) on 4d29e57 passed 31/31 with the provider. Its [loader control](https://github.com/anjo7778/Afterfall/actions/runs/51891229767) passed 29/29. Both profiles crafted, rejoined and restarted. The first test of a remote player drinking from the bottle preceded the personnel preview.

For the next paired run require the same bottle and medical inventory on the server and client after the staffed clinic issues a bandage, and again after restart. Check the whole inventory for duplicates, slot 9 for the returned glass, and the main hand for one bandage. Require both AF_DEDICATED inventory PASS and HUD PASS on each connection with water 14 and reserve 4. Inspect the second connection's afterfall-hud.png at scale 2 against the base run with no provider. This comparison covers a short session only. Natural water balance remains open. Keep the dependency and loader isolated.

[8a2dcd4 against 2eb7b2d](https://github.com/anjo7778/Afterfall/actions/runs/51895244182) passed 33/33 and integrated rejoin, but the first dedicated connection failed with a potion still in hand when the fixed tick 90 check ran. [Loader control](https://github.com/anjo7778/Afterfall/actions/runs/51895244167) passed 31/31, remote restart and the new village check. The failed run did not log the start of remote input. Do not count it as a water or HUD pass.

In the follow-up the remote client logs the Use key press. The server observes the returned glass, fails if a potion remains at tick 500, and stows exactly one glass in slot 9. The client waits for replication before starting the medical sequence. Compare the player tick of AF_DEDICATED server water PASS to the ready message. Require both connections to pass all inventory and HUD checks. Run this development profile on the trial PR test merge, which supplies the shared #6 check classes.

## Controlled furnace and bottle check

On December 26 the standalone #10 checkout based on 2866260 passed `./gradlew build runGameTestServer --no-daemon --no-configuration-cache` on Java 21 and NeoForge 21.1.262. All 22 required tests passed. The resolved Thirst Was Taken 2 1.13.0 JAR matched the SHA-256 and API 2 above.

- WaterBoilingGameTest supplies three ordinary furnaces and uses the provider's own fresh water bottles and recipes. Two furnaces get one oak plank each. Neither has output after 100 ticks. At tick 190 the grade 0 and grade 1 inputs have each become one grade 2 bottle. Removing it leaves the furnace inventory empty. A grade 0 bottle in a third furnace without fuel remains untreated.
- Separate mock Survival players finish each boiled bottle. Require both `AF_BOIL` lines, hydration from 8 to 14, two reserve points, no poison or stomach illness, and one returned glass bottle. The hydration, reserve and glass count must survive a player NBT round trip.
- The same test file and verified JAR passed 35/35 server tests on a separate [85edcd4](https://github.com/anjo7778/Afterfall/commit/85edcd4f809e044e34177dfe37222bcac075b9fc) checkout with the trial loader. A local Gradle init script supplied only that file and the JAR alongside `-Palpha1GameTestCheck`. This covers the latest core with the furnace probe. GitHub later completed the combined test run and the matching loader control below.

The [normal-terrain test](https://github.com/anjo7778/Afterfall/blob/85edcd4f809e044e34177dfe37222bcac075b9fc/docs/HANDOFF.md) found dehydration without drinking and illness at the village fountain. Next collect materials and fuel, fill a bottle from a world source, boil it in the furnace menu, carry it and drink through the client. The furnace fixture supplies ingredients and finishes the drink directly. No change to pack pins or gameplay.

## Guided village without drinks

[9030ce5 against 85edcd4](https://github.com/anjo7778/Afterfall/actions/runs/51923430121) passed 37/37 GameTests including both furnace inputs. The [loader-only run](https://github.com/anjo7778/Afterfall/actions/runs/51923430132) confirmed that base and passed 34/34. Both short clinic connections retained 14 water, four reserve points and a glass bottle with the provider. The separate 191,000-tick guided village route finished at 9.5 health with the provider and 20 on the control.

To identify the cause, the dedicated trial now records daily water, reserve, difficulty and damage sources during the third connection. It checks the same character on the fourth connection against a read-only expectation file. Allow a loss of one point over the brief disconnect interval. No added water, bottles or health adjustments. The first two connections retain the original controlled drinking checks.

December 26, Java 21, NeoForge 21.1.262, verified 1.13.0 provider. Locally ran `alpha1DedicatedCheck -Palpha1DedicatedCheck -Pneo_version=21.1.262` on a disposable 85edcd4 checkout with a Gradle init script adding the provider and #10 dedicated sources. All four loopback connections passed. On Easy, the guided player began at water 20 and reserve 5, then reached 10 and 0 by the second morning. At ticks 37,573 through 37,933 ten one-point hits from `dehydrate` lowered health to 10. The scripted Day 5 husk hit dealt 2.5 and the bandage recovered 2. At closure and restart the player had 9.5 health, 20 food, zero water and zero reserve. Require `AF_ROUTE water restart PASS`. Infection continued from 600 to 595 seconds after 100 loaded ticks.

This verifies persistence of a depleted character on Easy. The [Normal-difficulty field test](https://github.com/anjo7778/Afterfall/blob/85edcd4f809e044e34177dfe37222bcac075b9fc/docs/HANDOFF.md) died without drinking. Neither verifies a sustainable clean-water supply. Keep the loader change and provider trial-only.
