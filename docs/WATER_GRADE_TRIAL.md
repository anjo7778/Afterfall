# Thirst Was Taken 2 trial

Disposable branch only. Do not merge the build files, the trial dependency or the tests as a pack change. PR #8 used different mods.

- [Upstream 1.13.0](https://github.com/whoisnighter/ThirstWasTaken2/tree/e9b710c11f59a43496e296cf4ac618eaf19b94ea) lists Java 21 and NeoForge 21.1.262 for Minecraft 1.21.1. The normal preview remains on 21.1.235. No Create or alternate hydration provider is included. The mod is GPL-3.0. No provider source or JAR is bundled.
- Run `./gradlew build --no-daemon`, then `./gradlew runGameTestServer --no-daemon`. Check AF_WATER for version, SHA-256, API, hydration and buffer per grade. The test sets initial state through the provider, finishes a bottle and reloads player NBT. The report only reads the public API. The legacy parser remains for its regression tests.
- Before selecting a pack version, verify a clean and existing world with the loader alone, then with this exact mod on client and dedicated server. Compare the report with one live thirst HUD, grade tooltips, depletion, untreated water effects, death, dimension travel and real rejoin. Confirm absent-provider startup separately with an optional API boundary. Only the trial fixture links directly to the provider. The report uses the same optional bridge as the preview. Verify absent startup on PR #6.

[Actions 51876211159](https://github.com/anjo7778/Afterfall/actions/runs/51876211159) passed the initial direct API experiment at 0f54d68. All 20 server tests passed. Version 1.13.0+1.21.1-neoforge, API 2, SHA-256 `ba7b4e0efb021a522ebdb3624e2f47b42fe58fbd063ca66e0fd95fa042c24e75`. Grades 0–3 each restored 8 to 14, with reserves of 0, 1, 2 and 4 respectively. Each returned one glass bottle. Both values survived a mock player NBT round trip. Follow-up checks the optional API path and the personal report itself at empty, partial, full and disabled thirst.

## Integrated client

The disposable client check runs on the PR merge build against #6. WaterClientCheck visits the four bottle grades before the Day 1 scenario, then compares the Afterfall reading with the client API reading observed after rendering the provider's thirst bar. It repeats the comparison on a new connection to the reopened world. Check for three AF_WATER connection messages, two on the initial connection and one on rejoin. Require matching HUD sessions and the final AF_CLIENT PASS. This checks the layer callback and synchronized values. Pixel layout, real hardware timing and a standalone dedicated-server connection require separate checks.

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
