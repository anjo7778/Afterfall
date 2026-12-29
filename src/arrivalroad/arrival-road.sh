#!/usr/bin/env bash
# Hosted runners only, from the root of a new checkout with Java 21.
#   arrival-road.sh check               RoadShapeCheck with plain Java. No game, no mods.
#   arrival-road.sh SEED [SEED [SEED]]  The same check, then one new world and process per seed. The supervisor chooses fresh seeds.
# The strict preflight runs unchanged. More lines per seed tell materials, shapes and cross sections around the real arrival, no positions.
# Exit 0 every seed is measured, 1 failure, 2 a record is missing. No exit approves a street, a candidate or a release.
# At most about 15 minutes, plus 11 per seed. All mod files come from their pinned links and are verified first. Nothing is uploaded.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
if (( $# < 1 || $# > 3 )); then echo 'Give the word check, or one to three seeds'; exit 1; fi
if [[ $* != check ]]; then
    for seed in "$@"; do
        if [[ ! $seed =~ ^[1-9][0-9]{0,8}$ ]]; then echo "Not a seed: $seed"; exit 1; fi
        if [[ $seed == 3770 ]] || (( seed >= 1001 && seed <= 1011 )); then echo "Seed $seed belongs to an earlier run"; exit 1; fi
    done
    if [[ -n $(printf '%s\n' "$@" | sort | uniq -d) ]]; then echo 'A seed is given twice'; exit 1; fi
fi
root=build/arrivalSeed
out=build/arrival-road
if [[ -e $root || -e $out-check || -e build/arrivalRoad ]]; then echo 'Start from a new checkout'; exit 1; fi
mkdir -p "$out-check"
timeout --kill-after=10 120 javac --release 21 -Xlint:all -d "$out-check" src/arrivalcity/java/dev/afreach/ResidentStreet.java \
    src/arrivalroad/java/dev/afreach/RoadShape.java src/arrivalroad/check/dev/afreach/RoadShapeCheck.java
timeout --kill-after=10 120 java -Xmx256m -cp "$out-check" dev.afreach.RoadShapeCheck
if [[ $* == check ]]; then exit 0; fi
export ORG_GRADLE_PROJECT_neo_version=21.1.262 # gradle.properties stays at 21.1.235. Each log must prove the version.
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
python3 -B tools/alpha3/arrival_road.py prepare
python3 tools/alpha3/vehicle_profile.py build/no-jars "$root" --download --zct-only
curl --fail --location --proto '=https' --output "$root/mods/tacz.jar" \
    https://cdn.modrinth.com/data/SzzJttH8/versions/ynVt8gti/tacz-neoforge-1.21.1-1.2.0-hotfix2.jar
curl --fail --location --proto '=https' --output "$root/mods/lrtactical.jar" \
    https://cdn.modrinth.com/data/AiwNM9O0/versions/8PKufdk5/lrtactical-neoforge-1.21.1-0.4.4.jar
sha256sum -c - <<< "b7e1ce718ae38d62fa20d50708038265128350c1f9b363c21ca084613c8d6ce1  $root/mods/tacz.jar"
sha512sum -c - <<< "f37b58057b8041d7531587b3868f835e188b9c91fdf389f35c873fdc8884ed92ccde87970070af1162305c9352c2717d8d1f57263a92d5ed99976261b411cd9a  $root/mods/lrtactical.jar"
runs=() result=0
for seed in "$@"; do
    code=0
    xvfb-run -a ./gradlew -I src/arrivalseed/arrival-seed.init.gradle -I src/arrivalroad/arrival-road.init.gradle runClient "-ParrivalSeed=$seed" \
        --no-daemon --no-configuration-cache > "$out-$seed.log" 2>&1 || code=$?
    mv "$root/logs/latest.log" "$root/logs/seed-$seed.log" || true # The next process starts a new one.
    if [[ $code != 0 ]]; then tail -n 40 "$out-$seed.log" | cut -c 1-1000; fi
    runs+=("$seed:$code")
done
python3 -B tools/alpha3/arrival_road.py report "$root" "${runs[@]}" 2>&1 | tee "$out-report.txt" || result=$?
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then # The report only, no world data or files.
    { echo '```text'; head -c 900000 "$out-report.txt"; echo '```'; } >> "$GITHUB_STEP_SUMMARY" || true
fi
exit "$result"
