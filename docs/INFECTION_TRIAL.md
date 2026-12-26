# Contagion compatibility trial

Run `./gradlew runGameTestServer --no-daemon` with Java 21 on this disposable branch. Do not merge the dependency, configs or test into the pack. No third-party code or JAR is included.

The [candidate](https://www.curseforge.com/minecraft/mc-mods/contagion/files/5997223) targets 1.21.1 NeoForge. [Upstream source at bc5d728](https://github.com/MC-Mods-Pete/Contagion/tree/bc5d72888aa2613cfff2090760f217dad4122a20) declares 1.4.3. Its LICENSE and CurseForge indicate MIT, while its gradle.properties says All Rights Reserved. Resolve before redistribution.

The test config in build/infectionTrial forces the hit chance to 100%, shortens the timer to three seconds and disables random symptoms for reproducibility. A real zombie attack on a mock Survival player should produce both a wound and infection. Save after five manual player ticks. Restore two players from the same data, give one a bandage followed by a cure potion and leave one untreated. Compare effect duration and survival. Check AF_INFECTION in the logs. This is not a normal difficulty, balance or real client reconnect test.

## Research feasibility check

CureAccessTrialGameTest checks milk, the provider's timer reset item, and the normal and extended potions mixed by the running server. A temporary NeoForge listener denies Contagion immunity only on one mock patient. Removing the listener simulates completion of research. This is an experiment, not a progression system. The effect check alone still consumes the potion. A playable version should prevent premature manufacture and use, show the reason before consumption, and check splash, lingering, thrown and imported items. Check the timer again under normal configuration and real reconnects.

[Run 51875083088](https://github.com/anjo7778/Afterfall/actions/runs/51875083088) at 65ddd8d observed milk leaving the infection active, a 40 to 59 tick timer change after temporary treatment and two denied immunity events. The dose worked after the simulated unlock. The full run failed the base branch bell turn assertion. The next check saves the temporarily treated patient, reloads and crosses the original fatal deadline before testing the lock. A second patient must remain unaffected by this mock player's lock.

## Brewing and dose use

A separate disposable test manually ticks a placed brewing stand and invokes the normal potion use entry point. During a simulated research lock, its listener cancels mixes resulting in Contagion immunity and refuses drinkable doses before the use starts. Compare ordinary brewing and drinking, both normal and extended cure refusals, and a successful cure batch after removing the listener. Refused batches should preserve bottles and catalyst. The completion hook runs after the brewing cycle starts, so fuel and time may already be spent. This candidate does not cover dispensers, splash and lingering delivery, or remove any recipe from the registry.
