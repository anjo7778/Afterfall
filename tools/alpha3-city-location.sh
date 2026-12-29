#!/usr/bin/env bash
# Hosted runners only, in a new checkout, without arguments. One new disposable world, one game process, see CityLocation.java.
# It looks at the start place and the lane in Calvale that Phase 1 proposed. Nothing is spawned, moved or changed.
# Exit 0 both fit, 1 the run failed or made another town, 2 incomplete, 3 the proposal does not fit. No exit is a release.
# All three mod files come from their pinned links and are verified before the game starts. Nothing is retried or uploaded.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
export ORG_GRADLE_PROJECT_neo_version=21.1.262 # gradle.properties stays at 21.1.235. The save must prove the version.
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3Location
out=build/alpha3-city-location
mkdir -p build
python3 tools/alpha3/vehicle_profile.py build/no-jars "$root" --download --zct-only
curl --fail --location --proto-redir '=https' --proto '=https' --output "$root/mods/tacz.jar" \
    https://cdn.modrinth.com/data/SzzJttH8/versions/ynVt8gti/tacz-neoforge-1.21.1-1.2.0-hotfix2.jar
curl --fail --location --proto-redir '=https' --proto '=https' --output "$root/mods/lrtactical.jar" \
    https://cdn.modrinth.com/data/AiwNM9O0/versions/8PKufdk5/lrtactical-neoforge-1.21.1-0.4.4.jar
sha256sum -c - <<< "b7e1ce718ae38d62fa20d50708038265128350c1f9b363c21ca084613c8d6ce1  $root/mods/tacz.jar"
sha512sum -c - <<< "f37b58057b8041d7531587b3868f835e188b9c91fdf389f35c873fdc8884ed92ccde87970070af1162305c9352c2717d8d1f57263a92d5ed99976261b411cd9a  $root/mods/lrtactical.jar"
code=0 result=0
xvfb-run -a ./gradlew -I tools/alpha3-city-location.init.gradle runClient --no-daemon --no-configuration-cache > "$out.log" 2>&1 || code=$?
mv "$root/logs/latest.log" "$root/logs/part1.log" || true
grep -a -E 'AF_ZCT_(SAVE|LOCATION)' "$out.log" || true
if [[ $code != 0 ]]; then grep -E 'OutOfMemoryError|error:|^Caused by:|^FAILURE' "$out.log" | tail -20 | cut -c 1-260 || true; fi
python3 -B tools/alpha3/city_location_check.py "$root" --exit "$code" 2>&1 | tee "$out-report.txt" || result=$?
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then # The report only, no world data or files.
    { echo '```text'; head -c 900000 "$out-report.txt"; echo '```'; } >> "$GITHUB_STEP_SUMMARY" || true
fi
exit "$result"
