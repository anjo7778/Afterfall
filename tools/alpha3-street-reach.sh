#!/usr/bin/env bash
# Hosted runners only, in a new checkout, without arguments. One disposable save, two game processes:
# 1 the unchanged first process of the exploration check. It makes Calvale and opens loot.
# 2 the unchanged night on two streets, with one more watcher, see street_reach_check.py. Then tile_owner.py reads both copies.
# Exit 1 one of the two verdicts is a failure or possible damage, 2 one is incomplete, else 0. No exit is a release or an adoption.
# All three mod files come from their pinned links and are verified before any game starts. Nothing is retried or uploaded.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
export ORG_GRADLE_PROJECT_neo_version=21.1.262 # gradle.properties stays at 21.1.235. The saves must prove the version.
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3Explore
out=build/alpha3-street-reach
python3 -B tools/alpha3/explore_places.py prepare
python3 -B tools/alpha3/city_street_check.py prepare
python3 tools/alpha3/vehicle_profile.py build/no-jars "$root" --download --zct-only
curl --fail --location --proto '=https' --output "$root/mods/tacz.jar" \
    https://cdn.modrinth.com/data/SzzJttH8/versions/ynVt8gti/tacz-neoforge-1.21.1-1.2.0-hotfix2.jar
curl --fail --location --proto '=https' --output "$root/mods/lrtactical.jar" \
    https://cdn.modrinth.com/data/AiwNM9O0/versions/8PKufdk5/lrtactical-neoforge-1.21.1-0.4.4.jar
sha256sum -c - <<< "b7e1ce718ae38d62fa20d50708038265128350c1f9b363c21ca084613c8d6ce1  $root/mods/tacz.jar"
sha512sum -c - <<< "f37b58057b8041d7531587b3868f835e188b9c91fdf389f35c873fdc8884ed92ccde87970070af1162305c9352c2717d8d1f57263a92d5ed99976261b411cd9a  $root/mods/lrtactical.jar"
first=0 second=1 reach=0 owners=0

play() { # The number of the process, then the arguments of Gradle.
    local part=$1 code=0
    shift
    xvfb-run -a ./gradlew "$@" --no-daemon --no-configuration-cache > "$out-$part.log" 2>&1 || code=$?
    mv "$root/logs/latest.log" "$root/logs/part$part.log" || true # The next process starts a new one.
    # The population lines and single ways are long. The report sums them up.
    grep -a -E 'AF_(ZCT_(SAVE|GUNS|NIGHT|TRACE|STREET count|REACH (begin|end))|BLOOD_PACK)' "$out-$part.log" || true
    if [[ $code != 0 ]]; then tail -n 70 "$out-$part.log" | cut -c 1-1000; fi
    return "$code"
}

play 1 -I tools/alpha3-explore.init.gradle -I tools/alpha3-explore-change.init.gradle -I tools/alpha3-explore-limit.init.gradle \
    -I tools/alpha3-explore-places.init.gradle runClient -Palpha3ExplorePart=1 || first=$?
if [[ $first == 0 ]]; then
    second=0
    play 2 -I tools/alpha3-city-street.init.gradle -I tools/alpha3-street-reach.init.gradle runClient || second=$?
fi
python3 -B tools/alpha3/street_reach_check.py judge "$root" --exits "$first" "$second" 2>&1 | tee "$out-report.txt" || reach=$?
python3 -B tools/alpha3/tile_owner.py saves "$root" 2>&1 | tee "$out-owners.txt" || owners=$?
echo "Processors: $(nproc). Exits: streets and reach $reach, owners $owners" | tee -a "$out-owners.txt"
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then # The reports only, no world data or files.
    { echo '```text'; cat "$out-report.txt" "$out-owners.txt" | head -c 900000; echo '```'; } >> "$GITHUB_STEP_SUMMARY" || true
fi
for code in 1 2; do
    if [[ $reach == "$code" || $owners == "$code" ]]; then exit "$code"; fi
done
exit $((reach + owners))
