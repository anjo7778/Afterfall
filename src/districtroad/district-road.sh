#!/usr/bin/env bash
# Hosted runners only, from the root of a new checkout with Java 21, without arguments. No game, no mods, no world.
# First three checks with plain Java, then Gradle compiles the adapter against Minecraft and the stub of Phase 1's OpenDay.
# Exit 0 means that it compiles and the rows are right on painted land. It proves nothing about ZCT or about zombies.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
out=build/district-road-check
if [[ -e $out || -e build/districtRoad ]]; then echo 'Start from a new checkout'; exit 1; fi
mkdir -p "$out"
python3 -B tools/alpha3/district_road.py prepare
timeout --kill-after=10 120 javac --release 21 -Xlint:all -d "$out" src/arrivalcity/java/dev/afreach/ResidentStreet.java \
    build/districtRoad/java/dev/afreach/RoadShape.java build/districtRoad/java/dev/afreach/RoadEdges.java \
    src/districtroad/java/dev/afreach/RoadRows.java src/arrivalroad/check/dev/afreach/RoadShapeCheck.java \
    src/arrivaledge/check/dev/afreach/RoadEdgesCheck.java src/districtroad/check/dev/afreach/RoadRowsCheck.java
for check in RoadShapeCheck RoadEdgesCheck RoadRowsCheck; do
    timeout --kill-after=10 120 java -Xmx256m -cp "$out" "dev.afreach.$check"
done
export ORG_GRADLE_PROJECT_neo_version=21.1.262 # gradle.properties stays at 21.1.235.
timeout --kill-after=30 1200 ./gradlew -I src/districtroad/district-road.init.gradle -PopenDayStub=true compileJava --no-daemon --no-configuration-cache
echo 'DISTRICT ROAD: COMPILES WITH THE STUB'
