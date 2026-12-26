# Alpha 2 shelter utilities · December 26, 2026

Branch `codex/alpha2-shelter-utilities` starts at [PR #6](https://github.com/anjo7778/Afterfall/pull/6) commit 85edcd4. Its [PR job](https://github.com/anjo7778/Afterfall/actions/runs/51922587498) passed. Its [push job](https://github.com/anjo7778/Afterfall/actions/runs/51922579741) failed in generated EntitySectionStorage during neoFormRecompile. The unchanged checkout built locally. Keep #5, #6 and trials #7–10 separate. No loader change, pack pin, save-version bump or release approval.

## First playable interface

In a disposable test world enable `alpha2Utilities=true` in afterfall-common.toml, restart and use `/give @s afterfall:shelter_inlet`. No survival recipe yet. Leave it off in existing worlds. With the flag off, stored contents remain and transfers stop. The item and block stay registered for existing saves.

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

## Verification and reproduction

Use separate build directories for each profile. Do not run the ordinary build with the development GameTest flag. That combination left TestBatchChunks in a local artifact and the packaging guard correctly rejected it. The fresh `runGameTestServer -Palpha1PackagedCheck --no-configuration-cache` run retained the guard and passed 35/35 on NeoForge 21.1.235. Local tested artifact SHA-256 `5ef598972d4e0373f583f42a96cde11246f9194639bf41af0c8a139f4d2c40e9`.

- Baseline 21.1.235, Java 21. Run `gradlew build`, then `gradlew runGameTestServer -Palpha1GameTestCheck`. All 20 unit tests and 35 required GameTests passed. With no provider this exercises disabled mode, sided ports, simulated energy, rejection of unmarked water and missing provider behavior only.
- Combined trial, 21.1.262. The inlet passed, then the full suite crashed in the Alpha 1 mock login path. Create's railway sync sent `create:sync_edge_group` during sprintcostfollowsvanillareststat and a later `create:clientbound_chain_conveyor` payload also failed. Keep the full compatibility gate open. Reproduce with a negotiated client connection before considering integration.
- For an isolated comparison, create a disposable checkout with just Create and Thirst in a fresh control world's mods directory. Add Pipes n Physics only in a second fresh world. Use the following external Gradle init script in the checkout's parent, with the worlds beside the checkout. Run `gradlew runGameTestServer -Palpha1GameTestCheck -I ../focus.gradle "-Pneo_version=21.1.262" -PafProfile=control --no-configuration-cache` and repeat with `-PafProfile=combined`. Require AF_INLET PASS and check both boolean fields. This excludes unrelated GameTests for diagnosis only. Do not publish this profile or replace CI with it.

```groovy
beforeProject { p ->
    p.layout.buildDirectory.set(p.file('../trial-build'))
    p.afterEvaluate {
        def profile = p.findProperty('afProfile')
        p.runs.gameTestServer.workingDirectory p.file("../${profile}-world")
        p.sourceSets.main.java.exclude { f ->
            f.name.endsWith('GameTest.java') && f.name != 'ShelterInletGameTest.java'
        }
    }
}
```

Both isolated runs passed 1/1 with Create present, first with physics=false and then physics=true. The test offers 1,500 mB against 500 FE, drains 250 mB after cutoff, saves and recreates the block entity, then draws the remaining 250 mB once. After restoration the buffer fills, refuses overflow, transfers 1,000 mB to a real Create tank, verifies grade 3 and takes back 100 mB against 100 FE. The tank retains 900 mB.

## Open gates

Next test a real pump, Sand Filter and elevated tank feeding a lower Spout with a real client. Confirm grade at the bottle and account for source depletion. Repeat with and without gravity, cut rotation and district imports independently, test simultaneous draws, chunk unload and dedicated restart. Add finite district metering and check FE supply, survival access and idle/busy performance. The redstone fixture models intake isolation only. Capability transfers do not demonstrate gravity, municipal service or a complete shelter. No Alpha 2 exit claim.
