#!/usr/bin/env bash
# Hosted runners only, from the root of a new checkout. One argument, the group from 1 to 4. Each group has ten fixed seeds, for example
# 1001 to 1010, and each seed gets one new world in its own game process, see SeedPreflight.java. No seed is repeated or replaced.
# Exit 0 at least one seed has a street near a possible arrival, 3 none has, 2 none found but incomplete, 1 failure. No exit is a release.
# At most about two hours. All three mod files come from their pinned links and are verified first. Nothing is uploaded.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
if [[ ! ${1:-} =~ ^[1-4]$ ]]; then echo 'Give the group, 1 to 4'; exit 1; fi
export ORG_GRADLE_PROJECT_neo_version=21.1.262 # gradle.properties stays at 21.1.235. Each log must prove the version.
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/arrivalSeed
out=build/arrival-seed
mkdir -p build
python3 tools/alpha3/vehicle_profile.py build/no-jars "$root" --download --zct-only
curl --fail --location --proto '=https' --output "$root/mods/tacz.jar" \
    https://cdn.modrinth.com/data/SzzJttH8/versions/ynVt8gti/tacz-neoforge-1.21.1-1.2.0-hotfix2.jar
curl --fail --location --proto '=https' --output "$root/mods/lrtactical.jar" \
    https://cdn.modrinth.com/data/AiwNM9O0/versions/8PKufdk5/lrtactical-neoforge-1.21.1-0.4.4.jar
sha256sum -c - <<< "b7e1ce718ae38d62fa20d50708038265128350c1f9b363c21ca084613c8d6ce1  $root/mods/tacz.jar"
sha512sum -c - <<< "f37b58057b8041d7531587b3868f835e188b9c91fdf389f35c873fdc8884ed92ccde87970070af1162305c9352c2717d8d1f57263a92d5ed99976261b411cd9a  $root/mods/lrtactical.jar"
runs=() result=0
for number in {1..10}; do
    seed=$(($1 * 1000 + number)) code=0
    xvfb-run -a ./gradlew -I src/arrivalseed/arrival-seed.init.gradle runClient "-ParrivalSeed=$seed" \
        --no-daemon --no-configuration-cache > "$out-$seed.log" 2>&1 || code=$?
    mv "$root/logs/latest.log" "$root/logs/seed-$seed.log" || true # The next process starts a new one.
    grep -a 'AF_SEED ' "$root/logs/seed-$seed.log" || true
    if [[ $code != 0 ]]; then tail -n 40 "$out-$seed.log" | cut -c 1-1000; fi
    runs+=("$seed:$code")
done
python3 -B tools/alpha3/arrival_seed_check.py "$root" "${runs[@]}" 2>&1 | tee "$out-report.txt" || result=$?
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then # The report only, no world data or files.
    { echo '```text'; head -c 900000 "$out-report.txt"; echo '```'; } >> "$GITHUB_STEP_SUMMARY" || true
fi
exit "$result"
