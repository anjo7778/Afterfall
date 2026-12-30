#!/usr/bin/env bash
# Hosted runners only, from the root of a new checkout with Java 21, without arguments. No game, no mods, no world.
# First OnceReadyCheck with plain Java, then Gradle compiles RoadReady with the unchanged adapter and the stub of Phase 1's OpenDay.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
out=build/district-ready-check
if [[ -e $out || -e build/districtRoad ]]; then echo 'Start from a new checkout'; exit 1; fi
mkdir -p "$out"
timeout --kill-after=10 120 javac --release 21 -Xlint:all -d "$out" src/districtready/java/dev/afreach/OnceReady.java \
    src/districtready/check/dev/afreach/OnceReadyCheck.java
timeout --kill-after=10 60 java -Xmx256m -cp "$out" dev.afreach.OnceReadyCheck
python3 -B tools/alpha3/district_road.py prepare
export ORG_GRADLE_PROJECT_neo_version=21.1.262 # gradle.properties stays at 21.1.235.
timeout --kill-after=30 1200 ./gradlew -I src/districtroad/district-road.init.gradle -I src/districtready/district-ready.init.gradle \
    -PopenDayStub=true compileJava --no-daemon --no-configuration-cache
echo 'DISTRICT READY: COMPILES WITH THE STUB'
