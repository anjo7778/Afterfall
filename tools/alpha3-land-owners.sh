#!/usr/bin/env bash
# Hosted runners only, in a new checkout, without arguments. A diagnosis, not a release check. See land_owners.py.
# The first two game processes of alpha3-city-home.sh, unchanged, then the owner reports for the site and the explored land.
# Exit 1 a process failed or a report shows possible damage, 2 something is open, 0 neither. The strict report is printed and counts.
# All three mod files come from their pinned links and are verified before any game starts. Nothing is retried or uploaded.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
export ORG_GRADLE_PROJECT_neo_version=21.1.262 # gradle.properties stays at 21.1.235.
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3Explore
out=build/alpha3-land-owners
python3 -B tools/alpha3/explore_places.py prepare
python3 tools/alpha3/vehicle_profile.py build/no-jars "$root" --download --zct-only
curl --fail --location --proto '=https' --output "$root/mods/tacz.jar" \
    https://cdn.modrinth.com/data/SzzJttH8/versions/ynVt8gti/tacz-neoforge-1.21.1-1.2.0-hotfix2.jar
curl --fail --location --proto '=https' --output "$root/mods/lrtactical.jar" \
    https://cdn.modrinth.com/data/AiwNM9O0/versions/8PKufdk5/lrtactical-neoforge-1.21.1-0.4.4.jar
sha256sum -c - <<< "b7e1ce718ae38d62fa20d50708038265128350c1f9b363c21ca084613c8d6ce1  $root/mods/tacz.jar"
sha512sum -c - <<< "f37b58057b8041d7531587b3868f835e188b9c91fdf389f35c873fdc8884ed92ccde87970070af1162305c9352c2717d8d1f57263a92d5ed99976261b411cd9a  $root/mods/lrtactical.jar"
codes=(1 1) # A process that did not run counts as failed.
result=0

play() { # The number of the process, then the arguments of Gradle.
    local part=$1 code=0
    shift
    xvfb-run -a ./gradlew "$@" --no-daemon --no-configuration-cache > "$out-$part.log" 2>&1 || code=$?
    codes[part - 1]=$code
    mv "$root/logs/latest.log" "$root/logs/part$part.log" || true # The next process starts a new one.
    grep -a -E 'AF_(ZCT_(SAVE|GUNS|HOME|TRACE|GRASS)|BLOOD_PACK)' "$out-$part.log" || true
    if [[ $code != 0 ]]; then tail -n 70 "$out-$part.log" | cut -c 1-1000; fi
}

play 1 -I tools/alpha3-explore.init.gradle -I tools/alpha3-explore-change.init.gradle -I tools/alpha3-explore-limit.init.gradle \
    -I tools/alpha3-explore-places.init.gradle runClient -Palpha3ExplorePart=1
if [[ ${codes[0]} == 0 ]]; then play 2 -I tools/alpha3-city-home.init.gradle runClient -Palpha3HomePart=2; fi
python3 -B tools/alpha3/land_owners.py judge "$root" --exits "${codes[@]}" 2>&1 | tee "$out-report.txt" || result=$?
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then # The report only, no world data or files.
    { echo '```text'; head -c 900000 "$out-report.txt"; echo '```'; } >> "$GITHUB_STEP_SUMMARY" || true
fi
exit "$result"
