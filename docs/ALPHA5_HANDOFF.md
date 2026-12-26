# Alpha 5 · local logistics trials

Resumed on `codex/alpha5-logistics` after [the initial handoff](https://github.com/anjo7778/Afterfall/commit/bb54484). Base [PR #6](https://github.com/anjo7778/Afterfall/pull/6) at `ebf4c2d1`. Its two checks and [the handoff build](https://github.com/anjo7778/Afterfall/actions/runs/51933358930) passed before resumption. Alpha 5 remains experimental. The normal build excludes all trial classes, magazine registration and provider dependencies. No pack or save version changes.

## Reproduce locally

Use Java 21, Minecraft 1.21.1, NeoForge 21.1.235 and disposable worlds. From the checkout on this machine, dot-source `. 'B:\Dev\Migration\Use-DevDrive.ps1' -Worker af5-logi` only while this worker is free. Checkout `B:\Dev\Workers\af5-logi\repo`, external files in sibling `mods`, logs under `B:\Dev\Logs\af5-logi`. Use these exact file names. Obtain files separately from their authors. Local downloads matched the release SHA-512 values. Gradle selects by filename only.

| Profile | Modrinth release | File and requirements |
| --- | --- | --- |
| gun | [Vic's Point Blank 2.2.0](https://modrinth.com/mod/vics-point-blank/version/7jPye7PA) | `pointblank-neoforge-1.21-2.2.0.jar`, project og4KPYmA, mod pointblank. Distinct from Jelly. Minecraft [1.21,1.21.2), NeoForge [21.0,21.3), GeckoLib >=4.9.2 per JAR despite empty release dependencies. |
| gun | [GeckoLib 4.9.6](https://modrinth.com/mod/geckolib/version/k7D9pAsm) | `geckolib-neoforge-1.21.1-4.9.6.jar`, NeoForge >=21.1.150, Minecraft >=1.21. |
| vehicle | [Immersive Vehicles 25.0.0](https://modrinth.com/mod/immersive-vehicles/version/pape86EI) | `Immersive-Vehicles-1.21.1-25.0.0.jar`, mod mts, NeoForge >=21.1. |
| vehicle | [Official Content Pack 30](https://modrinth.com/mod/immersive-vehicles-official-content-pack/version/oICV4F34) | `MTS Official Pack-1.21.1-V30.jar`, mod mtsofficialpack, mts >=22.6.0, NeoForge >=21.1. |

Vic's, IV and OCP declare all rights reserved. No redistribution permission established. GeckoLib declares MIT. Keep binaries out of Git and published artifacts.

Choose one profile at a time. Use a new run ID for a new pair. The loopback server uses an ephemeral port, a flat world and both alpha1Outbreak and alpha5Logistics enabled only under `build/alpha5/<profile>-<id>`. A clean build can remove these disposable saves. Preserve logs separately.

```powershell
$env:JAVA_TOOL_OPTIONS = '-XX:ActiveProcessorCount=2'
$profile = 'storage'  # or gun or vehicle
$id = [guid]::NewGuid().ToString('N')
foreach ($pass in 1,2) {
    .\gradlew.bat --max-workers=2 --no-configuration-cache --console=plain "-Palpha5Trial=$profile" "-Palpha5Run=$id" "-Palpha5Pass=$pass" '-Palpha5Dir=../mods' runServer
    if ($LASTEXITCODE) { throw "Failed $profile pass $pass" }
}
```

Check both AF5 PASS markers and clean shutdown. Gradle checks a new completion file per pass because an early server assertion once crashed Minecraft while Gradle reported success. Pass 1 observes the chunk absent before requesting it again. Pass 2 runs a new JVM against the saved world.

## Results · 2026-12-26

All six server logs contain the pass marker, dimension save and build success. Local summary in B:\Dev\Evidence\af5-logi\phase5-trials-20261226.txt. The ordinary Gradle build passed with cache reuse (finalBuild.txt). Inspection of afterfall-0.1.0-SNAPSHOT.jar found no trial classes.

- **Storage** (`storagef1.txt`, `storagef2.txt`). The server barrel retained a helmet with 17 damage, five named arrows in a single trial magazine and ten in reserve after block entity serialization, chunk reload and restart. After restart a request for 20 moved seven, leaving twelve loaded and three loose. Full, incompatible, mixed-lot and occupied-equipment requests preserved stock. Arrows are provider-free test rounds.
- **Gun** (`gune1.txt`, `gune2.txt`). A FakePlayer's Glock 17 started empty. An Afterfall trial magazine accepted eleven of fifteen Point Blank 9 mm rounds. The test unpacked eight into inventory for the provider's server reload handler. Its hitscan handler spent one. The chunk reload and restart preserved seven in the gun, three in the magazine and four loose. Count the inventory slot after reload because the provider can replace the original stack. The trial magazine is a separate item with a vanilla container component. No native detachable magazine swap was established.
- **Hearing**. With only Alpha 1 listening, the observed Glock sound left the husk idle (`gB.txt`). The opt-in NeoForge PlayLevelSoundEvent adapter filters the exact server sound `pointblank:glock17`. Reload produced zero matches. One shot produced one match and one navigation path, without a combat target. The listener was a stationary husk with roaming goals removed. The test checks the Zombie Awareness exclusion in code only. A matching sound played by another source can also trigger the adapter.
- **Vehicle** (`vehiclef1.txt`, `vehiclef2.txt`). IV and OCP loaded together without the gun profile. A script spawned a blue Scout (f972b104-bed5-4571-aba3-64b8d7e9ef12), filled its tank with 2,500 units of lava and put seven iron ingots in its default cargo inventory. Earlier untouched active Scouts kept their chunks loaded for up to 400 ticks after releasing the ticket, including away from spawn. The fixture now calls IV's `remove()` on the live simulation instance immediately before dropping the chunk ticket. It requires exactly one valid, distinct instance with the original UUID, fluid, amount and cargo on reload and the same state on restart. There is no replacement spawn or manual restore. This is a forced lifecycle check. Ordinary player travel still needs testing. An earlier restart with the original Scout left active passed independently (`v1.txt`, `v2.txt`).

## Connected gun check · 2026-12-26

From the same checkout with only the two gun dependencies in the selected profile, run this separately from the isolated checks. The task launches a Minecraft client twice. It creates a new loopback-only offline server on an ephemeral port in a fresh `build/af5-link-*` directory and checks both JVM exits, pass markers and dimension saves. Run one pair at a time.

```powershell
$env:JAVA_TOOL_OPTIONS = '-XX:ActiveProcessorCount=2'
.\gradlew.bat --max-workers=2 --no-configuration-cache --console=plain -Palpha5Connected '-Palpha5Dir=../mods' alpha5ConnectedCheck
```

The fixture supplies a Glock 17, a trial magazine filled from eleven Point Blank 9 mm rounds and one nearby husk. It disables random spawns and removes the husk's roaming and targeting goals. The non-operator Survival client selects the magazine and invokes Minecraft item use. A fixture-only right-click handler unpacks eight rounds into the empty supply slot. The client reselects the gun and calls Point Blank's client methods `tryReload` and `tryFire` once each. The server requires a quiet reload, a single matched sound, one investigation path without a target and 40 stable ticks. This tests client requests over the network. Physical keyboard and mouse input, animations, HUD accuracy and native detachable magazine swaps remain open.

On the first connection both sides saw seven rounds in the gun, three in the magazine and none loose. Fresh client and dedicated server JVMs rejoined with the same counts. The server matched player UUID and Point Blank stack ID with zero repeated sounds or paths. Local evidence in `B:\Dev\Logs\af5-logi\link2.txt` and `B:\Dev\Evidence\af5-logi\connected-gun-20261226.txt`. An earlier loose-ammo control also passed both connections (`link1.txt`). That control logged an out-of-range client simulation distance, corrected to five in the magazine run.


## Connected Scout check · 2026-12-26

Use the connected task with `vehicle` to load only Immersive Vehicles 25 and Official Content Pack 30. Leaving the value empty selects the existing gun check. The two profiles use separate source directories and fresh server and client folders.

```powershell
$env:JAVA_TOOL_OPTIONS = '-XX:ActiveProcessorCount=2'
.\gradlew.bat --max-workers=2 --no-configuration-cache --console=plain '-Palpha5Connected=vehicle' '-Palpha5Dir=../mods' alpha5ConnectedCheck
```

The server provides a blue Scout with four large wheels, a black driver seat, 2,500 units of lava and seven iron ingots in the glovebox. After the non-operator Survival client reports seeing the vehicle, the fixture flattens one tire, checks it, repairs it through IV's part API and seats the player. The client uses IV's driver controls for ignition, shifting, throttle and braking. It sends control requests only while the local player occupies the controller seat. No position or velocity changes are applied to the moving vehicle by the test.

The server checks a powered drive, parking brake and low ground speed before dismounting the player and stopping the engine. After settling, it records the player and vehicle UUIDs, fuel and parked X/Z. On a fresh server and client it requires matching IDs, less than 0.1 block horizontal drift, less than 0.01 unit fuel change, four intact wheels and the original seven ingots. The client independently sees the same Scout ID on each connection. The server checks cargo and fuel.

The first attempt burned fuel in neutral. The second traveled 14.34 blocks but the client saw zero RPM after a server-only engine start. The revised check waits for the client, uses IV's client ignition path and requires a running engine on both sides while moving. In the revised run the Scout traveled 11.17 blocks from Z 6 to Z 17.1724. Fuel declined to 2,491.9746 units. The restart retained exactly that fuel amount, vehicle `3a258608-ab5c-4b8d-8e7a-5075564c2e09`, the player, all four repaired or intact tires, parked position and cargo. See `B:\Dev\Logs\af5-logi\drive3.txt` and `B:\Dev\Evidence\af5-logi\connected-drive-20261226.txt`.

The default connected gun profile passed both connections again after adding the vehicle selector (`linkDriveRegression.txt`). The normal build passed with cache reuse (`driveBuild.txt`), and the gameplay JAR excluded the trial classes.

This is a scripted straight drive in a flat world. Mounting, damage, tire repair, fueling and cargo placement are supplied by the fixture. Test manual interaction, repair costs, refueling from settlement stock, cargo menus, steering, longer travel and military vehicles separately. The legacy engine conversion error remains. The client also ignored old uppercase bullet asset paths and logged IV audio resets. No pack files were changed.


## Known issues and next checks

IV logged a model conversion error on `mtsofficialpack:engineamci4`. The V30 OBJ uses names such as `roller2` without underscores. [Upstream legacy conversion](https://github.com/DonBruce64/MinecraftTransportSimulator/blob/86ffc8b8283179e58a3ade3a9d962079a7239f1a/mccore/src/main/java/minecrafttransportsimulator/packloading/LegacyCompatSystem.java#L2865-L2880) matches names containing roller and parses the suffix after the last underscore as an integer. This explains the reported input. Check with the pack author and inspect rendering before selection. No asset edits. A missing TaCZ HitboxHelper mixin warning also appeared. TaCZ was absent.

These are NeoGradle dedicated server fixtures. Public provider methods used here may change. Verify supported contracts before shipping. No IV-only control, military vehicle, performance, combined profile, Zombie Awareness comparison or packaged-server claim. Repeat the single-shot control with the selected hearing provider before combining. Keep dependent squad, settlement and Create work deferred. No NPC drivers or autonomous convoys. The [roadmap](ROADMAP.md) exit criteria remain open.
