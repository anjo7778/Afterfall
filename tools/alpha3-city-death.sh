#!/usr/bin/env bash
# Hosted runners only, in a new checkout, without arguments. One disposable save, three game processes:
# 1 the unchanged first process of the exploration check. It makes Calvale, opens loot and takes some.
# 2 a zombie kills the player on a street, the player respawns far away. 3 after a restart they return and pick everything up.
# See death_check.py. Exit 0 pass, 1 failure, 2 incomplete. No exit is a release.
# All three mod files come from their pinned links and are verified before any game starts. Nothing is retried or uploaded.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
export ORG_GRADLE_PROJECT_neo_version=21.1.262 # gradle.properties stays at 21.1.235. The saves must prove the version.
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3Explore
out=build/alpha3-city-death
python3 -B tools/alpha3/explore_places.py prepare
python3 tools/alpha3/vehicle_profile.py build/no-jars "$root" --download --zct-only
curl --fail --location --proto-redir '=https' --proto '=https' --output "$root/mods/tacz.jar" \
    https://cdn.modrinth.com/data/SzzJttH8/versions/ynVt8gti/tacz-neoforge-1.21.1-1.2.0-hotfix2.jar
curl --fail --location --proto-redir '=https' --proto '=https' --output "$root/mods/lrtactical.jar" \
    https://cdn.modrinth.com/data/AiwNM9O0/versions/8PKufdk5/lrtactical-neoforge-1.21.1-0.4.4.jar
sha256sum -c - <<< "b7e1ce718ae38d62fa20d50708038265128350c1f9b363c21ca084613c8d6ce1  $root/mods/tacz.jar"
sha512sum -c - <<< "f37b58057b8041d7531587b3868f835e188b9c91fdf389f35c873fdc8884ed92ccde87970070af1162305c9352c2717d8d1f57263a92d5ed99976261b411cd9a  $root/mods/lrtactical.jar"
codes=(1 1 1) # A process that did not run counts as failed.
result=0

play() { # The number of the process, then the arguments of Gradle.
    local part=$1 code=0
    shift
    xvfb-run -a ./gradlew "$@" --no-daemon --no-configuration-cache > "$out-$part.log" 2>&1 || code=$?
    codes[part - 1]=$code
    mv "$root/logs/latest.log" "$root/logs/part$part.log" || true # The next process starts a new one.
    grep -a -E 'AF_ZCT_(SAVE|GUNS|DEATH)' "$out-$part.log" || true
    if [[ $code != 0 ]]; then grep -E 'OutOfMemoryError|error:|^Caused by:|^FAILURE' "$out-$part.log" | tail -20 | cut -c 1-260 || true; fi
}

play 1 -I tools/alpha3-explore.init.gradle -I tools/alpha3-explore-change.init.gradle -I tools/alpha3-explore-limit.init.gradle \
    -I tools/alpha3-explore-places.init.gradle runClient -Palpha3ExplorePart=1
if [[ ${codes[0]} == 0 ]]; then play 2 -I tools/alpha3-city-death.init.gradle runClient -Palpha3DeathPart=2; fi
if [[ ${codes[1]} == 0 && -f $root/live/dropped.txt ]]; then play 3 -I tools/alpha3-city-death.init.gradle runClient -Palpha3DeathPart=3; fi
python3 -B tools/alpha3/death_check.py "$root" --exits "${codes[@]}" 2>&1 | tee "$out-report.txt" || result=$?
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then # The report only, no world data or files.
    { echo '```text'; head -c 900000 "$out-report.txt"; echo '```'; } >> "$GITHUB_STEP_SUMMARY" || true
fi
exit "$result"
