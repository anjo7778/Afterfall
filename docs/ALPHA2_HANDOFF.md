# Alpha 2 shelter utilities · December 26, 2026

Branch `codex/alpha2-shelter-utilities` starts at [PR #6](https://github.com/anjo7778/Afterfall/pull/6) commit 85edcd4. Its [PR job](https://github.com/anjo7778/Afterfall/actions/runs/51922587498) passed. Its [push job](https://github.com/anjo7778/Afterfall/actions/runs/51922579741) failed in generated EntitySectionStorage during neoFormRecompile. The unchanged checkout built locally. Keep #5, #6 and trials #7–10 separate. No loader change, pack pin, save-version bump or release approval.

## First playable interface

In a disposable test world enable `alpha2Utilities=true` in afterfall-common.toml, restart and follow the [inlet crafting grid](#survival-crafting-checks) or use `/give @s afterfall:shelter_inlet` for diagnostics. Leave it off in existing worlds. With the flag off, stored contents remain and transfers stop. The item and block stay registered for existing saves.

- Supply NeoForge FE on a yellow side. Capacity is 1,000 FE. A redstone signal closes the inlet even with charge remaining. This models an independent service cutoff. Removing the signal reopens it. Disconnecting FE allows remaining charge to run down.
- Push explicitly Pure freshwater into blue (top). Each accepted mB costs 1 FE. A full 1,000 mB buffer stalls the upstream sender. Simulations are free. Unmarked water, salt, lower grades and extra components fail closed. Without the Thirst component there is no fluid transfer.
- Pull from cyan (bottom) into separate storage. The outlet drains without power until empty. The block has no ticker or pipe search. It stores only FE and canonical Pure volume. Drain and discharge before dismantling. Breaking the test block discards its contents.
- This is a pressure buffer. Create owns bulk storage and pumping. Rotation needs a tested converter to supply FE. No generated municipal water, automatic purification, custom taps or virtual hydration.

## Isolated dependency review

Java 21 and Minecraft 1.21.1. Modrinth downloads were checked against each published SHA-512 before loading. SHA-256 values below identify the exact local files. Separate local installs only. No purchase or paid API was required. The three files total 20,961,172 bytes. Client frame cost and server tick cost remain unmeasured.

| Trial file and project update date | Requirements and redistribution | SHA-256 |
| --- | --- | --- |
| [Create 6.0.10](https://modrinth.com/mod/create/version/UjX6dr61) · April 21 | NeoForge ≥21.1.219. Includes Flywheel 1.0.6, Ponder 1.0.82 and Registrate 1.3.0+67. [Upstream license](https://github.com/Creators-of-Create/Create/blob/HEAD/LICENSE.md) reserves assets and licenses code under MIT. Do not bundle. | `ef87fe5709f1ba1f5b8bb20a2925b5afb4669e178fd6d8bf10c167759eefe37a` |
| [Pipes n Physics 3.2.1](https://modrinth.com/mod/create-pipes-n-physics/version/kH90vhqN) · December 17 | NeoForge ≥21 and Create ≥6.0.9, <6.1.0. Sable optional. Modrinth reports MIT but this JAR declares All Rights Reserved. Resolve before redistribution. | `931daa5e3a1defd1fa8ade2e42f081fc84c01d3f2378d9e835ea6667443255df` |
| [Thirst Was Taken 2 1.13.0](https://modrinth.com/mod/thirst-was-taken-2/version/a8f0wgN9) · December 22 | GPL-3.0-only, preserve notices and meet source obligations if distributed. Requires NeoForge ≥21.1.262. Matches #10. Create optional. | `ba7b4e0efb021a522ebdb3624e2f47b42fe58fbd063ca66e0fd95fa042c24e75` |

Follow the [provider integration guide](https://whoisnighter.github.io/ThirstWasTaken2/docs/integrations/create). The [1.13.0 NeoForge bridge](https://github.com/whoisnighter/ThirstWasTaken2/blob/e9b710c11f59a43496e296cf4ac618eaf19b94ea/src/main/neoforge/java/com/thirstwastaken2/neoforge/WaterFluids.java) uses fluid data components. Revalidate the component schema before changing versions. Use NeoForge sided IFluidHandler and IEnergyStorage. No third-party code or assets copied.

## Initial inlet checks on b8253b5

Use separate build directories for each profile. Do not run the ordinary build with the development GameTest flag. That combination left TestBatchChunks in a local artifact and the packaging guard correctly rejected it. The fresh `runGameTestServer -Palpha1PackagedCheck --no-configuration-cache` run retained the guard and passed 35/35 on NeoForge 21.1.235. Local tested artifact SHA-256 `5ef598972d4e0373f583f42a96cde11246f9194639bf41af0c8a139f4d2c40e9`.

- Baseline 21.1.235, Java 21. Run `gradlew build`, then `gradlew runGameTestServer -Palpha1GameTestCheck`. All 20 unit tests and 35 required GameTests passed. With no provider this exercises disabled mode, sided ports, simulated energy, rejection of unmarked water and missing provider behavior only.
- Combined trial, 21.1.262. The inlet passed, then the full suite crashed in the Alpha 1 mock login path. Create's railway sync sent `create:sync_edge_group` during sprintcostfollowsvanillareststat and a later `create:clientbound_chain_conveyor` payload also failed. See the follow-up below for the mock fix and remote trial.

The original inlet-only tests with and without gravity passed 1/1 with Create present, first with physics=false and then physics=true. The test offers 1,500 mB against 500 FE, drains 250 mB after cutoff, saves and recreates the block entity, then draws the remaining 250 mB once. After restoration the buffer fills, refuses overflow, transfers 1,000 mB to a real Create tank, verifies grade 3 and takes back 100 mB against 100 FE. The tank retains 900 mB.

## Physical water line and login investigation

[Push CI for b8253b5](https://github.com/anjo7778/Afterfall/actions/runs/51930330179) passed compilation and development GameTests. Packaging and client steps were skipped by the existing workflow conditions. Alpha 1 moved to ebf4c2d during this work with a documentation-only change. Keep the utilities branch separate.

The earlier combined failure was a mock connection problem. The only vanilla mock server login was in the rest-stat test. Create's train login hook attempted to send `create:sync_edge_group` to an unnegotiated client. The server later failed on `create:clientbound_chain_conveyor`. With Create installed, the stat test now uses a NeoForge FakePlayer with a real server stat counter and no login. It still exercises every original assertion and explicitly checks both game modes. Without Create, the original mock login remains. All 35 tests passed together with all three mods before adding the physical test. The independent remote trial below tests actual login.

### Reproduce in an isolated checkout

Use Java 21 on a separate disposable profile. Put the exact JARs above in an external directory such as `../trial`. The script verifies file hashes before local installation. Pipes n Physics is optional and only loaded with `-Palpha2Physics`. Do not redistribute the files. Run these commands sequentially. Do not switch profiles while a server or client is still running. During the first client launch a concurrent Gradle profile removed the compiled classes, causing ClothSalvage and MedicalLoot class loading failures.

```powershell
$trial = @('-Palpha1GameTestCheck', '-Pneo_version=21.1.262', '-Palpha2Trial=../trial', '--no-configuration-cache', '--no-daemon', '--max-workers=2')
.\gradlew.bat runGameTestServer waterRestart @trial
.\gradlew.bat runGameTestServer -Palpha2Physics -Palpha2ZeroPipeVolume @trial
.\gradlew.bat waterRestart -Palpha2Physics -Palpha2StationaryTanks @trial
```

This profile adds only disposable tests, uses fresh worlds below `build/alpha2-trial/water-trials` and prevents JAR packaging. The restart task launches a loopback-only dedicated server and a real client twice, sharing the trial save across passes. It requires a graphical session. No trial files are resolved on standard builds.

### Measurements

The vertical rig seeds 500 mB of grade 2 freshwater in a Create Fluid Tank above a Mechanical Pump, a Thirst Sand Filter, a second Mechanical Pump and the inlet. Creative motors drive the pumps via cogwheels. The only FE input is a one-time 800 FE charge. Filter and pump ticks move all water. The fixture samples the source, both filter chambers, the inlet and charge. It requires the sum to stay at 500 mB and exactly one FE per accepted mB.

The first open-line test with Pipes n Physics failed the expectation of zero transfer with the lower motor absent. Gravity moved 237 mB. Motor shutdown alone cannot serve as isolation. The revised test closes the inlet with redstone while the upper pump runs, opens it at tick 160, then starts the lower motor at tick 240. It checks for opposite behaviors with and without gravity before requiring complete delivery.

| Checkpoint | Create + Thirst | Same with Pipes n Physics |
| --- | --- | --- |
| Tick 160, service closed | 500 mB filtered, 0 stored, 800 FE | 500 mB filtered, 0 stored, 800 FE |
| Tick 240, open with lower motor off | 500 mB filtered, 0 stored, 800 FE | 263 mB filtered, 237 stored, 563 FE |
| Tick 400, lower motor running | 0 mB filtered, 500 Pure stored, 300 FE | 0 mB filtered, 500 Pure stored, 300 FE |

These measurements describe one short vertical fixture. The two runs each include the complete baseline suite plus the water rig. The motor is a creative test supply. It does not establish the feasibility of a survival generator or a rotational-to-FE converter. There is no water source block or custom pipe simulation.

The dedicated control used Create and Thirst without Pipes n Physics. Both real client connections verified the inlet, two pumps, filter and tank in the remote world. After full delivery the server removed both motors, saved and exited. A fresh server process reopened the same save with 500 mB of grade 3 water and 300 FE, verified the missing motors, drained two 250 mB Pure portions through the outlet API and refused another mB. Both clients and servers exited successfully. The client checks synchronized block identities. Volume, grade and draws are server assertions. No player drank a bottle.

### Packaging regression check

The initial added assertion used isCreative(), which the vanilla mock overrides to always return true. The final test checks the server game mode and invulnerability together in both modes. All 20 unit tests and 35 packaged GameTests passed on 21.1.235. The local JAR SHA-256 was `76e8037123afcf0edaed8f3d0dced2cbf76d839ed98fa60c4e6639baddcfa6a7`. Inspection found no water trial classes, guard classes or nested JARs. The control client and restart ran before this assertion-only correction. Their fixture and gameplay code are unchanged.

## Metered imports and Spout verification

[CI for 374576f](https://github.com/anjo7778/Afterfall/actions/runs/51932563403) passed the push build and development tests. The packaged and client steps did not run on that push.

### Using the municipal inlet

Enable both `alpha1Outbreak` and `alpha2Utilities` in a disposable Overworld trial. With build permission and an empty main hand, use the inlet to request up to one bucket. The server uses the inlet's 512×512 district, not the player's position. The action bar reports the transfer and remaining district reserve or explains a refusal. No passive refill, background network or chunk loading.

These are provisional balance choices. Each district starts with 8,000 mB for its lifetime. Open service supplies Pure water. Strained service cannot certify purity, so the inlet rejects it. Isolated and offline districts stop imports. Quality is derived from stage. There is no separate quality simulation. Local treatment through the top port and stored draws from below do not depend on district service. The same FE, capacity and redstone checks apply to both inputs.

The separate Overworld file `afterfall_municipal_water.dat` records cumulative accepted mB only for districts that imported water. No change to the Alpha 1 ledger. Unsupported versions, duplicate districts and invalid counters fail closed on decode. The code cannot guarantee atomic recovery of two different Minecraft save files after a crash.

### Tests

- Two inlets accepted 375, 625 and 750 mB from one district. The ledger reopened from disk at 6,250 mB. Six full draws and a final 250 mB exhausted it. The last inlet retained 750 FE. The adjacent district still had 8,000 mB. Unpowered, full, closed, uncertified and disconnected attempts did not spend water. Stored draws and a 375 mB local refill worked during import loss. Deliberately malformed and future-version fixtures produce expected error logs.
- The physical test now moves the actual 500 mB from the treatment rig into a separate elevated Create tank using one NeoForge capability transfer. A third powered Mechanical Pump feeds a Spout above a Depot. Two glass bottles became water potions with grade 3 and no salt. Spout volume went from 500 to 250 to 0 mB. A third glass bottle stayed empty. This checks filling only. The link between the inlet and elevated tank is a test transfer, and the final Spout leg uses a motor even in the gravity profile.

### Remote gravity trial

Pipes n Physics 3.2.1 with the default client settings failed without Sable Companion despite its optional metadata. The first login reported a successful 375 mB transfer but uncaught Flywheel worker exceptions. The second login crashed in the render thread. Both traces reached `TiltedTankFluid.resolve` line 183 with a missing `dev.ryanhcode.sable.companion.SableCompanion`. The launcher now checks for uncaught thread exceptions and missing classes even if both processes exit normally. Retain this default-client blocker. The isolated stationary-tank comparison sets only `fluidTiltEnabled=false` and `flywheelTankVisual=false` in the trial client's `[sable.fluidPhysics]` section. No server setting changed and Sable is not installed.

Both connections passed in the stationary-tank comparison with no uncaught worker or missing-class errors. A real client sent an empty-hand use packet to the second inlet on each pass. The server recorded 375 mB in the municipal inlet and 7,625 mB in the district. After restart it verified those starting values, supplied another 625 FE, and recorded 1,000 mB stored and 7,000 mB remaining. The independent local rig still admitted 237 mB by gravity at tick 240, preserved its 500 mB and 300 FE across the restart with both motors absent and delivered exactly two Pure outlet draws. This test does not establish the behavior of moving tanks or which individual visual option is necessary.

Both 21.1.262 integration suites passed 37/37. The 21.1.235 baseline passed 20/20 unit tests and 35/35 packaged GameTests. The standard JAR contained the municipal ledger and no trial classes, guards or nested JARs. Local SHA-256 1b055e5c3630184bf62fe53e24a7f9e1903bf43451b31a9feca34d7d3714b73a.

## Bottle tap, grades and gravity

[CI for f49e3f8](https://github.com/anjo7778/Afterfall/actions/runs/51934624939) passed. These checks extend the opt-in profile. The thirst JAR is hash checked before it is added to the test compile classpath. It is still installed as a separate mod at runtime. The normal build has no new dependency.

### Drawing water

Use a glass bottle on a charged or unpowered shelter inlet with at least 250 mB in storage. A successful draw takes 250 mB and returns one Pure bottle using the optional Thirst Was Taken 2 API. There is no extra FE charge or district debit. A single bottle is replaced in hand. A stack requires a free inventory slot. An unavailable provider, insufficient water or a full inventory with stacked bottles leaves the water and glass untouched. The service shutoff still allows local draws. Empty-hand use continues to request municipal imports.

Two Survival test players used the same block in one tick. The full-inventory attempt preserved both bottles and all 600 mB. After freeing a slot, one stacked draw and one single draw succeeded. A further attempt preserved 100 mB, which remained available to the outlet.

### Water quality

The filter fixture now sends a 250 mB grade-0 sample through three real Sand Filter passes. Lower grades remain upstream without spending power. A separate 250 mB salt sample could not mix into an occupied input. It waited behind grade 1 at a blocked output, stayed salty after filtration and was rejected by the inlet. The test routes it to a separate tank and transfers the freshwater through grades 1 and 2 to Pure. The final Spout produced one Pure bottle for 250 FE. Transfers between machines in this fixture use NeoForge capabilities. It does not implement an automatic sorting valve.

In the original powered test, a simulated Survival player now consumes the first filled Spout bottle. With initial hydration at 8/20 the provider reached 14/20 with four reserve points and returned one glass bottle. The values survived player serialization. The test seeds the deficit only in its disposable world.

### Gravity comparison

Use the commands above. For the default-volume failure, omit `-Palpha2ZeroPipeVolume` from the second command. The flag changes only `engine.flowScaling.pipeVolumePerCell` in a fresh trial config. The normal 250 mB setting remains an open compatibility failure. Keep the strict conservation assertion when reproducing it.

The new fixture connects one elevated tank to a Spout above a Depot through a single vertical Create Fluid Pipe. There is no pump, motor, FE or automatic refill. Measurements use the trial version's pipe store for read-only diagnostics, outside gameplay code.

- With the default Pipes n Physics 3.2.1 storage setting, tick 20 held 184 mB in the tank, 198 in the pipe and 618 in the Spout. At tick 50 only 927 mB remained visible in the Spout and both other readings were zero. This was before offering any bottles. Three draws left 177 mB, and a fourth bottle remained empty. The 73 mB discrepancy is unresolved. Do not infer a cause from these readings.
- With zero in-pipe storage, 1,000 mB yielded four Pure bottles, then the next glass bottle stayed empty. Replenishing 250 mB yielded exactly one more Pure bottle. This is a diagnostic configuration, not a pack recommendation.
- Without Pipes n Physics the unpowered comparison retained 1,000 mB in the tank, kept the Spout empty and returned six glass bottles unchanged. All 40 GameTests passed in that control and in the zero-volume gravity trial. The control ran with the updated remote test classes, added after the zero-volume run. Those classes are inactive on the GameTest server.

### Dedicated draw and drink after restart

With Create and Thirst only, the remote trial repeated both municipal imports across a process restart. After confirming 1,000 mB in the municipal inlet and 7,000 mB in the district, the fixture set the Survival player's hydration to 8 and supplied one empty glass bottle. The client used the inlet, checked a Pure non-salty water potion, then held Use to drink it. Client and server agreed on hydration 14 and reserve 4. One glass bottle remained, the inlet held 750 mB, and the district still held 7,000 mB. This checks a single real connection. The two-user draw above is a server fixture.

The standard NeoForge 21.1.235 build passed 20/20 unit tests and 35/35 packaged GameTests. The JAR contained no trial classes, guards or nested JARs. SHA-256 6d1bdeb4146a44bf41535f8af2cec0fbd391a3bacb0e1508a5b06ca135b71cd8.

## Bounded gravity and restart reproduction

The [10e991c CI run](https://github.com/anjo7778/Afterfall/actions/runs/51937439905) passed build and development GameTests. The following trials are separate from CI.

With the same verified external jars, run the default case first. Append `-Palpha2ZeroPipeVolume` for the diagnostic control. Each run uses a fresh world, two dedicated server processes and no player or dispensing. Each process stops at tick 160 and has a 240-second timeout.

```powershell
.\gradlew.bat waterBalance -Palpha2Balance -Palpha2Physics -Palpha1GameTestCheck '-Pneo_version=21.1.262' '-Palpha2Trial=../trial' --no-configuration-cache --max-workers=1
```

Read `balance-1.log` and `balance-2.log` under the printed trial profile. The three lines each get 1,000 mB of Pure water once. Columns below are measured after the physics update with default pipe storage.

| Destination | Pass / tick | Source | Pipe | Destination mB | Total mB |
| --- | --- | ---: | ---: | ---: | ---: |
| Spout | 1 / 26 | 0 | 197 | 803 | 1,000 |
| Spout | 1 / 27 | 0 | 131 | 865 | 996 |
| Spout | 1 / 28 | 0 | 0 | 927 | 927 |
| Tank | 1 / 22 | 0 | 188 | 812 | 1,000 |
| Tank | 1 / 23 | 0 | 122 | 874 | 996 |
| Tank | 1 / 24 | 0 | 0 | 936 | 936 |
| Late Spout | 1 / 160 | 526 | 198 | 276 | 1,000 |
| Late Spout | 2 / 1 | 484 | 198 | 318 | 1,000 |
| Late Spout | 2 / 17 | 0 | 0 | 927 | 927 |

At reload before the first update, the late line still held 526 + 198 + 276 mB. Its urgent check cleared on tick 1. Both settled lines retained their deficits. All three stayed short through the second tick 160 with no urgent check pending. Two fresh default runs matched on all 536 trace rows after stripping log prefixes (230 before restart and 306 after). The control delivered 1,000 mB to each destination. Default `waterBalance` fails on conservation and the four-bottle test remains strict.

The [engine scheduler](https://github.com/StaticFX/create-pipes-n-physics/blob/v3.2.1/src/main/java/de/devin/pipesnphysics/engine/EngineTickHandler.java) exposes urgent work only. The trace samples before and after the server post-tick handler. It counts actual stored fluid once and reports proposed transfers and per-edge movement separately. A value of -1 means no current cached solve. On Spout ticks 27 and 28, proposed transfer totals were zero and edge movement was 66 and 131 mB while the Spout gained 62 each tick. The same pattern occurs with the tank. This isolates a discrepancy during pipe emptying without any Afterfall inlet, municipal debit or bottle interaction. Exact upstream cause remains open. Check the [settling path](https://github.com/StaticFX/create-pipes-n-physics/blob/v3.2.1/src/main/java/de/devin/pipesnphysics/engine/flow/SettlingRun.java) and destination acceptance before considering adoption.

### Same-tick municipal draws

The trial now requires `AF_DISTRICT_RACE PASS` and all 41 GameTests. Both Create + Thirst alone and the zero-volume physics control passed 41/41. Two Survival mock players used two powered inlets through the empty-hand block interaction on a disposable GameTest server. With 1,250 mB left in one real district ledger, serialized requests in the same tick delivered 1,000 and 250 mB. The second inlet kept 750 FE. Retrying before and after draining could neither refill it nor charge it again. The outbreak preview flag was restored. This covers server ordering only. Two remote clients remain untested.

## Finite surface intake

[CI for 7969683](https://github.com/anjo7778/Afterfall/actions/runs/51940353987) passed. The separate trial now requires `AF_INTAKE PASS` and 42 GameTests.

A glass-lined cell holds a single Minecraft water source, with no adjacent source to regenerate it. A Create open pipe, upward Mechanical Pump and Fluid Tank sit above it. Only the water block is placed. A Creative Motor drives the pump through a cogwheel. The test compares Thirst's sample at the source with the explicit purity component on tank water. Missing purity fails even if the configured fallback would match.

| Tick | Source | Raw tank | Action after reading |
| ---: | --- | ---: | --- |
| 40 | Full | 0 | Start motor |
| 280 | Dry | 1,000 mB | Leave pump running |
| 420 | Dry | 1,000 mB | Stop motor, withdraw 1,000 mB and replace source |
| 580 | Full | 0 | Restart motor |
| 860 | Dry | 1,000 mB | Leave pump running |
| 940 | Dry | 1,000 mB | End test |

Create and Thirst alone and the zero-volume physics control each passed 42/42 on NeoForge 21.1.262. Both runs delivered two 1,000 mB batches of grade 1 freshwater. This checks a placed source block and raw storage only. The grade 2 filter fixture remains separate. Default pipe conservation is still blocked.

## Connected intake, filtration and bottle draws

[CI for aa37fc3](https://github.com/anjo7778/Afterfall/actions/runs/51942897578) passed. The opt-in server suite adds `TreatmentGameTest.sourceToBottle` and requires `AF_CHAIN PASS` plus all 43 GameTests.

A single water source sits over an open pipe. Four motor-driven Create pumps connect the intake, raw Fluid Tank, two Sand Filters and shelter inlet in one vertical line. Only water blocks and FE are supplied. No test code moves water between machines. Both batches must show explicit grade 1 at the raw tank or first input and grade 2 between filters. Every tick checks the grade of every nonempty chamber, including grade 3 at the final output and inlet. Exact volume accounting applies at settled checkpoints because a partial bucket can still be moving through the open end.

| Tick | Pure in last filter | Inlet | Charge | Already drawn | Action after sample |
| ---: | ---: | ---: | ---: | ---: | --- |
| 360 | 1,000 | 0 | 1,000 | 0 | Release redstone shutoff |
| 600 | 0 | 1,000 | 0 | 0 | Refill dry source once |
| 1,000 | 1,000 | 1,000 | 0 | 0 | Keep pumps running |
| 1,040 | 1,000 | 1,000 | 0 | 0 | Draw four Pure bottles and try a fifth |
| 1,100 | 1,000 | 0 | 0 | 1,000 | Restore 1,000 FE |
| 1,340 | 0 | 1,000 | 0 | 1,000 | Repeat bottle draws |

Volumes are mB and charge is FE. The source was dry at every checkpoint. The Survival mock player received eight Pure bottles at 250 mB each. Both fifth requests left the glass bottle empty. The inlet consumed 2,000 FE in total. Creative Motors supply rotation separately. This checks an isolated freshwater source and a fixed two-filter route.

Both the Create + Thirst control and the zero-volume physics control passed 43/43. Default Pipes n Physics 3.2.1 passed the connected downhill test but failed two required tests. The separate uphill intake still had a source and 0 mB in the tank at tick 280 after starting its motor at tick 40. Check pump pressure, pipe contents and priming in that geometry before inferring a cause. The gravity Spout retained 677 mB after one 250 mB bottle, reproducing the 73 mB deficit. Neither check is waived. No physics redistribution or config change.

## Inlet chunk unload and recovery

[CI for f5ba883](https://github.com/anjo7778/Afterfall/actions/runs/51944526639) passed. The opt-in GameTest suite now requires `AF_UNLOAD PASS` and all 44 tests.

`InletUnloadGameTest.unloadedReserve` uses a fresh remote chunk 64 chunks from the disposable test area, outside the runner's forced margin. Ordinary block access loads it. No forced ticket or manual block entity serialization is used. Every 10 ticks the test checks for an absent chunk and a detached inlet. It requires five such observations spanning 40 ticks before each explicit reload. A transient reload resets that interval. Old FE, input and output handles must refuse mutations while detached and leave the chunk absent. Each reload must produce a different live block entity.

| Reload | Pure reserve | Charge | District spent | Shutoff |
| --- | ---: | ---: | ---: | --- |
| First | 625 mB | 300 FE | 625 mB | Closed |
| Second | 675 mB | 0 FE | 925 mB | Open |

While closed, another import was refused and a 250 mB draw succeeded. Reopening service admitted exactly 300 mB. After the second reload the outlet supplied the remaining 675 mB once and refused another mB. Total imports, withdrawals and energy charges reconciled. This checks a single inlet and an in-memory district ledger with the service stage fixed to OPEN. The existing restart fixture separately covers district persistence.

An initial single delayed check encountered an unexpected reload. The final probe schedules all observations up front and restarts its wait on any intervening load. Both controls passed 44/44. Create + Thirst observed absence over ticks 10–50 and 60–100. With zero-volume physics the intervals were 20–60 and 70–110. Default physics failures remain open.

## Active treatment unload and limited FE supply

[CI for 5b5b3cf](https://github.com/anjo7778/Afterfall/actions/runs/51945905475) passed. The opt-in server trial now requires `AF_TREATMENT_UNLOAD PASS` and 45 GameTests. Both Create + Thirst and the zero-volume physics control passed 45/45.

`TreatmentUnloadGameTest.treatmentRecovery` places the 500 mB grade 2 rig in one remote chunk. A finite NeoForge EnergyStorage outside the chunk starts at 800 FE and can send at most 4 FE per tick to the inlet's west port. The test stops sending and releases its ticket during treatment with untreated water upstream and Pure water already in the inlet. It waits for the old inlet to detach and the chunk to remain absent for 40 ticks. Before supplying more FE it requires a new inlet and exact agreement with the detached machines' final contents, including explicit fluid grades.

| Control | Detached → restored ticks | Raw tank | Filter input | Pure output | Inlet | Inlet FE | External FE |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Create + Thirst | 80 → 120 | 356 | 8 | 112 | 24 | 208 | 568 |
| Zero-volume physics | 37 → 77 | 412 | 58 | 0 | 30 | 30 | 740 |

Water quantities are mB. On the second run, the inlet took another 10 mB between ticket release and actual unload, consuming 10 FE. The checkpoint uses the final detached state. After 350 more ticks both runs had 500 mB of Pure water, 300 FE in the inlet and an empty supply. One 500 mB draw succeeded and the next 1 mB failed.

The external store lives in the test harness. This covers a limited FE feed under load. Creative Motors still drive the pumps. Survival generation, cables, battery persistence, machines split across chunk boundaries and default physics remain unverified by this test.

## Survival power trial

[CI for fbaccae](https://github.com/anjo7778/Afterfall/actions/runs/51947469633) passed. The reuse audit had no verified FE generator. [Create Crafts & Additions 1.7.2](https://modrinth.com/mod/createaddition/version/hsjVajlP) supplies an alternator for the existing Create machinery and uses NeoForge energy capabilities. [Generator Galore](https://modrinth.com/mod/generatorgalore) also offers FE but is all rights reserved and adds a separate fuel system. The alternator tests the roadmap's rotational conversion directly.

The October 1, 2026 release and JAR metadata identify MIT. Keep the [upstream project](https://github.com/mrh0/createaddition) external. Preserve copyright and license notices if redistribution is considered later. The release requires Minecraft 1.21.1, NeoForge 21.1.248 or newer and Create 6.0.7 through versions below 6.1.0. JEI, ComputerCraft and Simulated are optional. Tested with NeoForge 21.1.262 and Create 6.0.10. The ordinary 21.1.235 loader is below the minimum. No baseline dependency or loader change.

Put the separate 1,772,844-byte `createaddition-1.7.2.jar` alongside the other trial mods. Download verified against Modrinth SHA-512. The trial checks SHA-256 `71e9c3ac39089e72c1e47a129a44e41eb55efc9534eecfdead8da8fb64313414` before installing in a fresh run. No third-party binary is committed.

```powershell
.\gradlew.bat runGameTestServer -Palpha2Power -Palpha1GameTestCheck '-Pneo_version=21.1.262' '-Palpha2Trial=../trial' --no-configuration-cache --max-workers=1
```

Three coaxial Create Water Wheels sit below a shallow channel flowing west to east. Connect the north end to the alternator with one shaft. Place the inlet west of the alternator so its east FE port receives power directly. The server checks that wheel, shaft and mechanical alternator recipes are loaded. The alternator recipe uses andesite alloy, iron plates, an iron rod and copper spools. The test places the blocks. See [survival crafting checks](#survival-crafting-checks) for the recipe path.

The test uses an isolated municipal ledger with open service. No FE is injected. In each of two cycles, 20 ticks after connecting the shaft, 209 FE paid for 209 mB. The following 20 ticks supplied 220 FE (11 FE/t). Removing the shaft left the charge unchanged for 20 ticks. The stored charge then paid for another 220 mB. Empty retries failed. Reconnecting repeated the cycle with the prior water intact. The inlet delivered exactly 858 mB of Pure water and refused an extra mB. The alternator buffer read zero at each checkpoint.

Both the power-only and power plus zero-volume physics trials passed 46/46 with `AF_HYDRO PASS`. With the power flag absent the original 45/45 passed and the add-on was absent. This checks direct adjacency only. Cables, generator and battery persistence, whole-shelter loads, client behavior and tick cost remain open. Neither default physics failure is cleared.

## Survival crafting checks

[CI for c93036f](https://github.com/anjo7778/Afterfall/actions/runs/51949394942) passed. The inlet now has a provisional crafting table recipe. Enable `alpha2Utilities` and install the supported water-purity provider. The recipe uses vanilla materials and requires neither Create nor the power add-on. It follows the mod's special recipe pattern, so enter this grid manually.

| Left | Middle | Right |
| --- | --- | --- |
| Iron ingot | Copper ingot | Iron ingot |
| Redstone dust | Glass block | Redstone dust |
| Iron ingot | Copper ingot | Iron ingot |

The result is one empty inlet with no charge. The server checks output count, no returned ingredients, each missing slot, disabled crafting, a cached recipe after disable and absent purity support.

### Alternator resource path

The separate `-Palpha2Power` trial checks the actual loaded recipes for the pinned provider. Start with **9 iron ingots, 8 copper ingots, 4 iron nuggets and 4 andesite blocks** for one alternator, excluding the machines themselves.

1. Press eight iron and eight copper ingots into sheets. Roll the last iron ingot into two rods and roll the copper sheets into 16 wires.
2. Use two iron sheets and one rod for 24 blank spools. Wrap four blanks with four wires apiece. Keep 20 blank spools.
3. Craft two andesite alloys using the nuggets and andesite. Arrange the two alloys, six remaining iron sheets, four copper spools and final rod in the provider's 5×5 mechanical recipe.
4. Feed the assembled alternator into the hydro trial. Both an ordinary grid and a mechanical grid missing the center rod must fail.

The initial recipe test used direct match and assembly calls. The [physical test](#physical-assembly-and-shelter-power) now runs the presses, rolling mill and mechanical array in the world.

NeoForge 21.1.262 passed 46/46 with the power trial and 45/45 without it. The alternator generated 858 FE for 858 mB across two cycles. The first baseline packaging attempt correctly rejected a stale TestBatchChunks class from an earlier development build. A fresh build directory with the unchanged guard passed 20/20 unit tests and 35/35 packaged tests on 21.1.235. The checked JAR contains the inlet recipe and excludes trial classes, the guard and nested JARs. SHA-256 `4e930f66769ffc2ac7ee303bf688006e075fbaf8ff4209beacbba76bdb92c3d2`.

## Physical assembly and shelter power

[CI for 56ab384](https://github.com/anjo7778/Afterfall/actions/runs/51951573741) passed. Use the same opt-in `-Palpha2Power` server command above. The extended hydro test requires `AF_METAL`, `AF_CRAFT`, `AF_ASSEMBLY` and `AF_HYDRO` pass markers. It places five independent three-wheel drives for two presses, the mill, the assembly array and the shelter alternator. The hydro fixture uses no Creative Motor or direct FE injection.

| Stage | Inputs and observed results |
| --- | --- |
| Press and roll | Two Mechanical Presses process eight iron and eight copper ingots from depots. The Rolling Mill converts the ninth iron ingot into two rods and eight copper sheets into 16 wires. The fixture empties each output and verifies the item and count. |
| Prepare parts | Loaded workbench recipes turn those materials plus nuggets and andesite into 13 parts with 20 spare blank spools. The ordinary-grid and missing-rod rejection checks remain. |
| Assemble | Place 13 Mechanical Crafters in rows of 1, 3, 5, 3 and 1. Aim each side toward the middle. Aim the middle column down into a barrel. Connect a cogwheel above the top crafter to the shaft. A separate redstone pulse triggers the nine-input vanilla Crafter for the inlet. |
| Collect and place | Both barrels start empty. At tick 3,300 every input slot must be empty. Extract one alternator and one inlet, check both barrels are empty, then use the actual stacks with a Survival mock player. Both placement stacks must be consumed. |
| Power | The earlier hydro tick readings are relative to placement. Both 40-tick shaft connections, outages and the final Pure draw must reconcile to 858 FE and 858 mB. |

The fixture supplies raw materials and prebuilt machines, transfers items through inventory ports and uses recipe calls for the intermediate workbench steps. It does not test mining, player-built machinery, belt routing or a live client. The direct recipe lookup is a cross-check. Only the barrel outputs are placed.

The power trial and its zero-volume physics control each passed 46/46. With the power provider disabled, 45/45 passed. Default gravity conservation and uphill priming remain blocked. No dependencies are bundled.

## Empty-inventory inlet route

[CI for 20a26f7](https://github.com/anjo7778/Afterfall/actions/runs/51953018960) passed. Run this optional dedicated-server check with the verified Create and Thirst trial files only. It uses a fresh world, an ephemeral loopback port, a 300-second process limit and no client. The alternator and physics options are excluded.

```powershell
.\gradlew.bat waterSurvival -Palpha2Survival -Palpha1GameTestCheck '-Pneo_version=21.1.262' '-Palpha2Trial=../trial' --no-configuration-cache --max-workers=1
```

Seed 7211, normal terrain, structures disabled. A Survival FakePlayer starts empty. The fixture locates four dry, supported work positions in the spawn chunk. A first attempt requiring four flat positions in a row failed on this terrain. The revised route accepts separate sites. The table was placed at (-62, 81, 258).

- The player harvested six logs, crafted planks, a crafting table, sticks and a wooden pickaxe. Nineteen cobblestone supplied a stone pickaxe and two furnaces.
- A stone pickaxe obtained two coal, seven raw iron and enough raw copper for two ingots. Sand came from an adjacent chunk. All other resources in the successful run came from the spawn chunk.
- One furnace smelted the iron. The other smelted copper and then glass using the same fuel. Three iron ingots made the pickaxe used to obtain four redstone dust. The table consumed four iron ingots, two copper ingots, one glass and two dust. The player placed one inlet with zero charge and had two dust left.

No inventory, machines or resource blocks are supplied. The check searches up to three chunks from spawn in each direction, moves the simulated player directly to resources and skips mining delays. It uses Survival block destruction, correct-tool checks, dropped items, menu result clicks and normal furnace ticks. The harness moves items between inventories. This is a resource and crafting check on one surveyed seed. It does not establish walking time, cave access, hazard survival or an empty-start power network.

The dedicated trial logged `AF_SURVIVAL_INLET PASS` and stopped normally. The separate control with the route disabled passed 45/45 GameTests. The physics failures remain open.

## District closure with local treatment

[CI for 5442ccc](https://github.com/anjo7778/Afterfall/actions/runs/51954618003) passed. The trial now requires `AF_OUTAGE PASS`. Two inlets sit five blocks apart on opposite sides of a 512-block district boundary. In a fresh GameTest world the fixture posts synthetic villager death events with zombie damage to the registered outbreak listener. No mobs are spawned. It checks the live regional report after each loss and uses the municipal request path without supplying a stage override. The loss thresholds vary with the seed and district.

| Home stage | Home request | Home reserve left | Neighbor imported so far |
| --- | --- | ---: | ---: |
| Open | 500 mB Pure | 7,500 mB | 100 mB |
| Strained | Unsafe, refused | 7,500 mB | 200 mB |
| Isolated | Offline, refused | 7,500 mB | 300 mB |
| Offline | Offline, refused | 7,500 mB | 400 mB |

The closed inlet retained its 500 mB and 500 FE through all three refusals. A Survival mock player drew one 250 mB Pure bottle while the main was offline. The nearby Create pumps and Sand Filter supplied another 500 mB from grade 2 raw water. With 750 mB now stored, the test offered 250 FE and retried the municipal request. It still reported offline, kept all 250 FE and left the district ledger unchanged. Three more Pure bottles drained the inlet. The next request returned empty glass.

This tests the district response to reported losses. Natural combat, calendar-driven closure and networked clients are separate checks. The local treatment leg uses Creative Motors. The outbreak flag is enabled during the service checks and restored immediately after them.

Create and Thirst passed 46/46. The combined power and zero-volume physics control passed 47/47. The default physics gates remain open.

## Calendar closure and local treatment across two restarts

[Baseline CI](https://github.com/anjo7778/Afterfall/actions/runs/51955440551) passed on 68a61af. Run the separate dedicated trial with verified Create and Thirst jars in `../trial`.

```powershell
.\gradlew.bat waterDistrict -Palpha2District -Palpha1GameTestCheck '-Pneo_version=21.1.262' '-Palpha2Trial=../trial' --no-configuration-cache --offline --max-workers=1
```

The trial starts three consecutive server processes in one fresh flat world on seed 7211. The home pump and filter at x=15 use Create cogs and Creative Motors at x=16. Both chunks stay loaded during operation. The test advances the clock and calls the municipal service directly. It seeds FE and raw water and uses no client.

| Boot | Clock / outbreak day at exit | Home / west reserves (mB) | Verified behavior |
| --- | --- | --- | --- |
| 1 | 2 / 2 | 7500 / 7800 | Home drew 500 then became unsafe. West drew 100 twice. Home retained 250 Pure and 500 FE behind a shutoff with 500 Pure in the filter. |
| 2 | 1 / 9 | 7500 / 7700 | Reload preserved the shutoff and contents. On day 4 home was isolated while west drew 100 more. Day 6 left west unsafe. Both were offline by day 9. Rewinding to day 1 kept both closed. Local pumping added 500 Pure to 250 stored for 500 FE. |
| 3 | 1 / 9 | 7500 / 7700 | Both refused service with spare capacity and charge. Final draws emptied both inlets, leaving 250 and 100 FE. |

Home delivered 1000 mB across three draws from 500 municipal and 500 filtered. West delivered all 300 municipal mB. This covers a mechanical drive across a chunk boundary. Independent unloading on either side and fluid transport through a boundary still need checks.

All three server processes passed in 2m 26s. The separate Create and Thirst control passed 46/46 in 47s. Default physics still loses 73 mB in the gravity trial and stalls uphill. Pipes n Physics remains unbundled.

## Flow across a chunk boundary and recovery

[CI on ce979ee](https://github.com/anjo7778/Afterfall/actions/runs/51957021461) passed. Reproduce the additional GameTest with the verified Create and Thirst trial jars. Power and physics providers stay out of this profile.

```powershell
.\gradlew.bat runGameTestServer -Palpha2Boundary -Palpha1GameTestCheck '-Pneo_version=21.1.262' '-Palpha2Trial=../trial' --no-configuration-cache --offline --max-workers=1
```

A Creative Motor drives a mechanical pump from a Fluid Tank through two elbows into the top of the inlet in the next chunk. The fixture initially left the east outlet open. The trace located 1 mB of the first 8 mB in its OpenEnd buffer with 7 mB at the inlet. Closing the unused connection corrected the fixture. This is separate from the unresolved 73 mB default physics discrepancy.

A neighboring ticket kept an endpoint in memory at ticket level 34 even when the server could no longer access its chunk. The old inlet accepted a cached transfer in that state. Inlet operations now also check `getChunkNow` without requesting a load. Test tickets temporarily keep the opposite endpoint loaded. Each outage lasts at least 40 ticks. The FE supply pauses at exact checkpoints, then resumes without rebuilding the line.

| Checkpoint | Tank mB | Inlet mB | Inlet FE |
| --- | ---: | ---: | ---: |
| Inlet inaccessible, cached transfers refused | 460 | 40 | 0 |
| Source inaccessible, loaded inlet charged by 40 FE | 280 | 220 | 40 |
| Both chunks evicted, both block entities recreated | 140 | 360 | 0 |
| Before one exact 500 mB draw | 0 | 500 | 300 |

The checks reconcile the full 500 mB at grade 3 and the full 800 FE supply. A second draw of 1 mB failed. The partial cases check inaccessible chunks with retained entities. Full removal happens in the third case. Test-only tickets and a seeded source do not establish player progression, simultaneous clients or compatibility with gravity physics.

Two fresh worlds passed all 47 required GameTests in 52s and 45s. Look for `AF_BOUNDARY PASS` in each log.

## Default physics follow-up on the vertical lines

[CI on c1488e1](https://github.com/anjo7778/Afterfall/actions/runs/51964200365) passed. These checks use the audited external jars with default Pipes n Physics 3.2.1 settings. They supersede the earlier interpretation of the gravity deficit.

```powershell
.\gradlew.bat runGameTestServer -Palpha2Balance -Palpha2Physics -Palpha1GameTestCheck '-Pneo_version=21.1.262' '-Palpha2Trial=../trial' --no-configuration-cache --offline --max-workers=1
```

The former gravity fixture inherited four open horizontal connections. The provider graph showed two handlers, a junction and four open ends. On consecutive settling ticks those side edges carried 4 and 69 mB in total. At age 380 the Spout held 927 mB and the open-end handlers held the other 73 mB. This accounts for the live volume. The earlier restart trace omitted those handlers, so it cannot establish whether that buffered water persisted.

The corrected fixture sets all six faces explicitly. The straight pipe delivered 1000 mB to the Spout with no side inventory. Four 250 mB bottles, an empty attempt and a final 250 mB refill and draw passed. The comparison deliberately retains the old junction next to the straight run. The test counts each existing open-end handler once. The intake buffer reading overlaps that inventory.

With one dry suction pipe between a finite source and an upward pump, the generated server config specifies 0.25 blocks of head per RPM and a dry suction fraction of 0.1. The pump starts at age 40. At age 380 the pipe store was empty on every line.

| RPM | Source mB | Tank mB | Open end mB |
| --- | ---: | ---: | ---: |
| 16 and 32 | 1000 | 0 | 0 |
| 48 and 64 | 0 | 937 | 63 |
| 128 | 0 | 984 | 16 |
| 256 | 0 | 999 | 1 |

The two low speeds reported `CREST`. At 64 RPM the provider reported 16 blocks of supplied head. Higher speeds primed the line but did not deliver a full bucket. Open-end persistence, recoverability and repeated fills remain open. The 16 RPM finite intake still requires two complete 1000 mB draws with source grade. Keep that gate red until it passes.

The default run passed the geometry check and 46/47 required tests overall. Only `finiteSurfaceIntake` failed. The same suite with the isolated `-Palpha2ZeroPipeVolume` control passed 47/47. The separate default `waterBalance` command above passed both server processes. At shutdown the moving line held 319 mB in the source, 250 in the pipe and 431 in the destination. At the end of the second process all three destinations held exactly 1000 mB each. No provider default, loader pin, packaging or release gate changed.

## Three-block uphill intake at the water surface

[CI on 4a0b5bb](https://github.com/anjo7778/Afterfall/actions/runs/51966802090) passed. The previous section describes the original dry suction geometry. This follow-up changes only the test rig and strengthens the two draw checks.

```powershell
.\gradlew.bat runGameTestServer -Palpha2Balance -Palpha2Physics -Palpha1GameTestCheck '-Pneo_version=21.1.262' '-Palpha2Trial=../trial' --no-configuration-cache --offline --max-workers=1
```

Keep the tank three blocks above the finite source. Place upward Mechanical Pumps one and two blocks above the source. Drive both using a vertical stack of two cogwheels beside them, with a downward-facing Creative Motor above the top cog. Both pumps run at 16 RPM. The lower pump reaches the surface directly and there is no intervening storage pipe. This costs an additional pump and cogwheel. The wheel trial below checks stress capacity and recipe cost.

An isolated layout comparison at 16, 32, 64 and 128 RPM found that the tandem pumps and the shorter two-block direct lift delivered two complete draws at every speed. Putting a vertical pipe above a single surface pump left 250 mB in that pipe and 750 mB in the tank. A four-block layout with an intermediate tank retained all 1000 mB in the lower tank. Only the three-block tandem design is used in the acceptance run.

The Create and Thirst control passed 46/46. Default Pipes n Physics plus the geometry check passed 47/47. At ticks 40 and 580 the unpowered tank was empty and the source intact. At ticks 280, 420, 860 and 940 the source was empty and the tank held exactly 1000 mB at the sampled freshwater grade 1. At ticks 420 and 940 each actual 1000 mB draw also carried the explicit grade. An additional 1 mB draw failed both times.

Add `-Palpha2DryIntake` to reproduce the original one-pump setup with the same acceptance criteria. This comparison still failed only `finiteSurfaceIntake` at tick 280 with the source present and 0 mB in the tank. The geometry check also retains the dry line in the normal balance profile. The alternate build solves this shelter lift without changing the upstream dry suction behavior, provider defaults or deployment gates.

## Survival wheel drive for the tandem lift

[Baseline CI](https://github.com/anjo7778/Afterfall/actions/runs/51969948626) passed on c3d4f7c. The wheel test runs alongside the motor reference and shares its grade, depletion, outage and exact draw assertions.

```powershell
.\gradlew.bat runGameTestServer -Palpha2Wheel -Palpha1GameTestCheck '-Pneo_version=21.1.262' '-Palpha2Trial=../trial' --no-configuration-cache --offline --max-workers=1
```

Add `-Palpha2Physics -Palpha2Balance` for default physics with the separate dry-suction diagnostics. Create's nested Ponder jar is a compile-only dependency of the wheel test. No FE generator, external power mod or Creative Motor drives the wheel rig.

- Use the two upward pumps and small cogs from the previous layout. Put a vertical-axis large cog one block east and one block south of the upper small cog at the same height. Place a horizontal Water Wheel two blocks above the large cog. A separate glass trough carries water east along the south edge of the wheel. Connect the wheel to the large cog with a vertical shaft.
- The loaded recipes consume four andesite, four iron nuggets, fourteen oak planks, four copper sheets, one copper ingot and a barrel. Eight shafts supply the wheel, four small cogs, one large cog and two drive connections. Two small cogs and two of the four pipes make the pumps. Two pipes remain.
- The GameTest supplies those ingredients, glass, water and the terrain. It assembles the recipes and places the fixed machinery. A mock Survival player places each connecting shaft from the crafted supply. The test breaks the first shaft at tick 420 and uses the spare at tick 580. Mining, sheet production, real-player placement of the whole build and recovery of the broken shaft are outside this check.

Create and Thirst passed 47/47 in 41s. Default physics with the geometry diagnostic passed 48/48 in 55s. Both runs recorded one source at 8 RPM and 256 SU capacity. At ticks 80, 400, 620 and 900 both pumps ran at 16 RPM with 128 SU total load. At ticks 35 and 520 both stopped with zero load while the wheel kept running. The fresh source remained intact until reconnection. Each cycle emptied its source, delivered exactly 1000 mB at the sampled grade 1 and rejected one more mB. The earlier dry suction layout still fails at 16 RPM.

## Open gates

Resolve the default-client missing-class failure before considering Pipes n Physics. The stationary-tank and zero-volume experiments are separate. Neither clears the licensing issue. Test renewable pools, other biomes, dry suction and open-end persistence, fresh-world construction of the wheel drive, automatic grade sorting, concurrent remote players, cross-chunk gravity flow, unsurveyed player progression and distributed FE supply. Balance reserves and measure idle and busy cost. No pack pin, release approval or Alpha 2 exit claim.
