#!/usr/bin/env bash
# Hosted runners only, in a new checkout, without arguments. Loot of seven building types in Calvale across a full restart, with ZCT
# Cities 0.58.0, TaCZ 1.2.0-hotfix2 and LesRaisins 0.4.4 on NeoForge 21.1.262 and with alpha3Worldgen on.
# Exit 0 passed, 1 failure, 2 incomplete. The three mod files are verified before any game starts. Nothing is uploaded.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
export ORG_GRADLE_PROJECT_neo_version=21.1.262
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3Service
out=build/alpha3-service-loot
mkdir -p build
python3 tools/alpha3/vehicle_profile.py build/no-jars "$root" --download --zct-only
curl --fail --location --proto '=https' --proto-redir '=https' --output "$root/mods/tacz.jar" \
    https://cdn.modrinth.com/data/SzzJttH8/versions/ynVt8gti/tacz-neoforge-1.21.1-1.2.0-hotfix2.jar
curl --fail --location --proto '=https' --proto-redir '=https' --output "$root/mods/lrtactical.jar" \
    https://cdn.modrinth.com/data/AiwNM9O0/versions/8PKufdk5/lrtactical-neoforge-1.21.1-0.4.4.jar
sha256sum -c - <<< "b7e1ce718ae38d62fa20d50708038265128350c1f9b363c21ca084613c8d6ce1  $root/mods/tacz.jar"
sha512sum -c - <<< "f37b58057b8041d7531587b3868f835e188b9c91fdf389f35c873fdc8884ed92ccde87970070af1162305c9352c2717d8d1f57263a92d5ed99976261b411cd9a  $root/mods/lrtactical.jar"
for part in 1 2; do
    code=0
    xvfb-run -a ./gradlew -I tools/alpha3-service-loot.init.gradle runClient "-Palpha3ServicePart=$part" \
        --no-daemon --no-configuration-cache > "$out-$part.log" 2>&1 || code=$?
    grep -a -E 'AF_SERVICE (site|DONE|failed|unlimited)|AF_STACK_LIMIT' "$out-$part.log" | cut -c 1-900 || true
    if [[ $code != 0 ]]; then tail -n 60 "$out-$part.log" | cut -c 1-600; exit 1; fi
    mkdir -p "$root/copies" # The game has exited, so the save is complete.
    cp -r "$root/saves/zct-service" "$root/copies/$part"
done
echo "Fresh stacks that got their stored limit: $(grep -a -c 'AF_STACK_LIMIT stored' "$out-1.log" || true)"
python3 -B tools/alpha3/service_loot_check.py "$root/copies/1" "$root/copies/2" "$out-1.log"
