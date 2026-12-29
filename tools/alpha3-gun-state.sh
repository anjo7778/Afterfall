#!/usr/bin/env bash
# Hosted runners only, in a new checkout, without arguments. One disposable world at Calvale with ZCT Cities, TaCZ and LesRaisins.
# Afterfall's outbreak and infection are on. Judged by the unchanged rules of state_check.py, see gun_state_check.py.
# Exit 0 pass, 1 failure, 2 incomplete. No exit is a release or an adoption.
# All three mod files come from their pinned links and are verified before the game starts. Nothing is retried or uploaded.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
export ORG_GRADLE_PROJECT_neo_version=21.1.262 # gradle.properties stays at 21.1.235. The saves must prove the version.
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3GunState
out=build/alpha3-gun-state
python3 -B tools/alpha3/gun_state_check.py prepare
python3 tools/alpha3/vehicle_profile.py build/no-jars "$root" --download --zct-only
curl --fail --location --proto '=https' --output "$root/mods/tacz.jar" \
    https://cdn.modrinth.com/data/SzzJttH8/versions/ynVt8gti/tacz-neoforge-1.21.1-1.2.0-hotfix2.jar
curl --fail --location --proto '=https' --output "$root/mods/lrtactical.jar" \
    https://cdn.modrinth.com/data/AiwNM9O0/versions/8PKufdk5/lrtactical-neoforge-1.21.1-0.4.4.jar
sha256sum -c - <<< "b7e1ce718ae38d62fa20d50708038265128350c1f9b363c21ca084613c8d6ce1  $root/mods/tacz.jar"
sha512sum -c - <<< "f37b58057b8041d7531587b3868f835e188b9c91fdf389f35c873fdc8884ed92ccde87970070af1162305c9352c2717d8d1f57263a92d5ed99976261b411cd9a  $root/mods/lrtactical.jar"
client=0 result=0
xvfb-run -a ./gradlew -I tools/alpha3-gun-state.init.gradle runClient --no-daemon --no-configuration-cache > "$out.log" 2>&1 || client=$?
grep -a -E 'AF_(ZCT_(SAVE|STATE)|BLOOD_PACK)' "$out.log" || true
if [[ $client != 0 ]]; then tail -n 70 "$out.log" | cut -c 1-1000; fi
python3 -B tools/alpha3/gun_state_check.py judge "$root" --exit "$client" 2>&1 | tee "$out-report.txt" || result=$?
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then # The report only, no world data or files.
    { echo '```text'; head -c 900000 "$out-report.txt"; echo '```'; } >> "$GITHUB_STEP_SUMMARY" || true
fi
exit "$result"
