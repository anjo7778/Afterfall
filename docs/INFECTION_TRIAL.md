# Contagion compatibility trial

Run `./gradlew runGameTestServer --no-daemon` with Java 21 on this disposable branch. Do not merge the dependency, configs or test into the pack. No third-party code or JAR is included.

The [candidate](https://www.curseforge.com/minecraft/mc-mods/contagion/files/5997223) targets 1.21.1 NeoForge. [Upstream source at bc5d728](https://github.com/MC-Mods-Pete/Contagion/tree/bc5d72888aa2613cfff2090760f217dad4122a20) declares 1.4.3. Its LICENSE and CurseForge indicate MIT, while its gradle.properties says All Rights Reserved. Resolve before redistribution.

The test config in build/infectionTrial forces the hit chance to 100%, shortens the timer to three seconds and disables random symptoms for reproducibility. A real zombie attack on a mock Survival player should produce both a wound and infection. Save after five manual player ticks. Restore two players from the same data, give one a bandage followed by a cure potion and leave one untreated. Compare effect duration and survival. Check AF_INFECTION in the logs. This is not a normal difficulty, balance or real client reconnect test.
