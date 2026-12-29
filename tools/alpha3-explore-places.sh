#!/usr/bin/env bash
# Hosted runners only, in a new checkout, without arguments. A diagnosis, not a release check.
# As alpha3-explore-limit.sh, plus the whole history of each changed block. Every place that is not proven natural is listed.
# Exit 1 the strict check or the trial failed or a place may be damage, 2 something is incomplete or open, 0 or 3 as in the strict check.
# No exit is a release or an adoption.
# All three mod files come from their pinned links and are verified before any game starts. Nothing is retried or uploaded.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
export ORG_GRADLE_PROJECT_neo_version=21.1.262 # gradle.properties stays at 21.1.235. The saves must prove the version.
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3Explore
out=build/alpha3-explore-places
python3 -B tools/alpha3/explore_places.py prepare
python3 tools/alpha3/vehicle_profile.py build/no-jars "$root" --download --zct-only
curl --fail --location --proto '=https' --output "$root/mods/tacz.jar" \
    https://cdn.modrinth.com/data/SzzJttH8/versions/ynVt8gti/tacz-neoforge-1.21.1-1.2.0-hotfix2.jar
curl --fail --location --proto '=https' --output "$root/mods/lrtactical.jar" \
    https://cdn.modrinth.com/data/AiwNM9O0/versions/8PKufdk5/lrtactical-neoforge-1.21.1-0.4.4.jar
sha256sum -c - <<< "b7e1ce718ae38d62fa20d50708038265128350c1f9b363c21ca084613c8d6ce1  $root/mods/tacz.jar"
sha512sum -c - <<< "f37b58057b8041d7531587b3868f835e188b9c91fdf389f35c873fdc8884ed92ccde87970070af1162305c9352c2717d8d1f57263a92d5ed99976261b411cd9a  $root/mods/lrtactical.jar"
codes=(1 1 1)
for part in 1 2 3; do
    code=0
    xvfb-run -a ./gradlew -I tools/alpha3-explore.init.gradle -I tools/alpha3-explore-change.init.gradle -I tools/alpha3-explore-limit.init.gradle -I tools/alpha3-explore-places.init.gradle runClient "-Palpha3ExplorePart=$part" \
        --no-daemon --no-configuration-cache > "$out-$part.log" 2>&1 || code=$?
    codes[part - 1]=$code
    # The next process starts a new latest.log.
    mv "$root/logs/latest.log" "$root/logs/part$part.log" || true
    grep -a -E 'AF_(ZCT_(SAVE|GUNS|TRIP|PROGRESS|BLOCKS|TRACE)|BLOOD_PACK|STACK_LIMIT)' "$out-$part.log" || true
    if [[ $code != 0 ]]; then
        tail -n 70 "$out-$part.log" | cut -c 1-1000
        break # The later parts need this one's save.
    fi
done
result=0
python3 -B tools/alpha3/explore_places.py judge "$root" --exits "${codes[@]}" 2>&1 | tee "$out-report.txt" || result=$?
echo "Exploration check exit $result" | tee -a "$out-report.txt"
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then # The report only, no world data or files.
    { echo '```text'; head -c 900000 "$out-report.txt"; echo '```'; } >> "$GITHUB_STEP_SUMMARY"
fi
exit "$result"
