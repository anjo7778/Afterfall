#!/usr/bin/env bash
# Hosted runners only, from the root of a new checkout with Java 21.
#   arrival-edge.sh check   RoadShapeCheck and RoadEdgesCheck with plain Java. No game, no mods.
#   arrival-edge.sh SEED    The same checks, then one new world with this seed. The supervisor chooses a fresh one.
# The strict preflight and the shapes of RoadShape run unchanged. More lines tell materials and edges of the road-shaped pieces.
# Exit 0 measured, 1 failure, 2 a record is missing. No exit approves a street, a candidate or a release.
# Allow 40 minutes for a seed. Gradle and the game together stop after 25. Then the markers tell how far it came. Nothing is uploaded.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
if (( $# != 1 )); then echo 'Give the word check, or one seed'; exit 1; fi
seed=$1
if [[ $seed != check ]]; then
    if [[ ! $seed =~ ^[1-9][0-9]{0,8}$ ]]; then echo "Not a seed: $seed"; exit 1; fi
    if [[ $seed == 3770 ]] || (( seed >= 1001 && seed <= 1014 )); then echo "Seed $seed belongs to an earlier run"; exit 1; fi
fi
root=build/arrivalSeed
out=build/arrival-edge
if [[ -e $root || -e $out-check || -e build/arrivalEdge ]]; then echo 'Start from a new checkout'; exit 1; fi
mkdir -p "$out-check"
python3 -B tools/alpha3/arrival_edge.py prepare
timeout --kill-after=10 120 javac --release 21 -Xlint:all -d "$out-check" src/arrivalcity/java/dev/afreach/ResidentStreet.java \
    build/arrivalEdge/java/dev/afreach/RoadShape.java src/arrivaledge/java/dev/afreach/RoadEdges.java \
    src/arrivalroad/check/dev/afreach/RoadShapeCheck.java src/arrivaledge/check/dev/afreach/RoadEdgesCheck.java
timeout --kill-after=10 120 java -Xmx256m -cp "$out-check" dev.afreach.RoadShapeCheck
timeout --kill-after=10 120 java -Xmx256m -cp "$out-check" dev.afreach.RoadEdgesCheck
if [[ $seed == check ]]; then exit 0; fi
export ORG_GRADLE_PROJECT_neo_version=21.1.262 # gradle.properties stays at 21.1.235. The log must prove the version.
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
python3 tools/alpha3/vehicle_profile.py build/no-jars "$root" --download --zct-only
curl --fail --location --proto '=https' --output "$root/mods/tacz.jar" \
    https://cdn.modrinth.com/data/SzzJttH8/versions/ynVt8gti/tacz-neoforge-1.21.1-1.2.0-hotfix2.jar
curl --fail --location --proto '=https' --output "$root/mods/lrtactical.jar" \
    https://cdn.modrinth.com/data/AiwNM9O0/versions/8PKufdk5/lrtactical-neoforge-1.21.1-0.4.4.jar
sha256sum -c - <<< "b7e1ce718ae38d62fa20d50708038265128350c1f9b363c21ca084613c8d6ce1  $root/mods/tacz.jar"
sha512sum -c - <<< "f37b58057b8041d7531587b3868f835e188b9c91fdf389f35c873fdc8884ed92ccde87970070af1162305c9352c2717d8d1f57263a92d5ed99976261b411cd9a  $root/mods/lrtactical.jar"
code=0 result=0
timeout --kill-after=30 1500 xvfb-run -a ./gradlew -I src/arrivalseed/arrival-seed.init.gradle -I src/arrivaledge/arrival-edge.init.gradle runClient \
    "-ParrivalSeed=$seed" --no-daemon --no-configuration-cache > "$out-$seed.log" 2>&1 || code=$?
echo "Gradle exit $code. Markers, without positions:"
grep -ohE 'AF_SEED (start|arrival|result=[a-z_]+|done|timed out at [A-Z]+)|AF_ROAD (sums|edges|done|unloaded)' "$out-$seed.log" || true
mv "$root/logs/latest.log" "$root/logs/seed-$seed.log" || true
python3 -B tools/alpha3/arrival_edge.py report "$root" "$seed:$code" 2>&1 | tee "$out-report.txt" || result=$?
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then # The report only, no world data or files.
    { echo '```text'; head -c 900000 "$out-report.txt"; echo '```'; } >> "$GITHUB_STEP_SUMMARY" || true
fi
exit "$result"
