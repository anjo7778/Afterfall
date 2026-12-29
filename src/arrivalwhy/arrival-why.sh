#!/usr/bin/env bash
# Hosted runners only, from the root of a new checkout with Java 21, without arguments. First StreetReasonsCheck with plain Java, then three
# new worlds, seeds 2001 to 2003, one process each. The strict preflight runs unchanged. One more line per seed gives the sums of all reasons.
# These seeds count as used afterwards. No earlier seed is repeated.
# Exit 0 every seed is explained, whether or not a street fits, 1 failure, 2 a line is missing. No exit is a release or a candidate.
# At most about 45 minutes. All three mod files come from their pinned links and are verified first. Nothing is uploaded.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
export ORG_GRADLE_PROJECT_neo_version=21.1.262 # gradle.properties stays at 21.1.235. Each log must prove the version.
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/arrivalSeed
out=build/arrival-why
if [[ -e $root || -e $out-check || -e build/arrivalWhy ]]; then echo 'Start from a new checkout'; exit 1; fi
mkdir -p "$out-check"
timeout --kill-after=10 120 javac --release 21 -Xlint:all -d "$out-check" src/arrivalcity/java/dev/afreach/ResidentStreet.java \
    src/arrivalwhy/java/dev/afreach/StreetReasons.java src/arrivalwhy/check/dev/afreach/StreetReasonsCheck.java
timeout --kill-after=10 60 java -Xmx256m -cp "$out-check" dev.afreach.StreetReasonsCheck
python3 -B tools/alpha3/arrival_why.py prepare
python3 tools/alpha3/vehicle_profile.py build/no-jars "$root" --download --zct-only
curl --fail --location --proto '=https' --output "$root/mods/tacz.jar" \
    https://cdn.modrinth.com/data/SzzJttH8/versions/ynVt8gti/tacz-neoforge-1.21.1-1.2.0-hotfix2.jar
curl --fail --location --proto '=https' --output "$root/mods/lrtactical.jar" \
    https://cdn.modrinth.com/data/AiwNM9O0/versions/8PKufdk5/lrtactical-neoforge-1.21.1-0.4.4.jar
sha256sum -c - <<< "b7e1ce718ae38d62fa20d50708038265128350c1f9b363c21ca084613c8d6ce1  $root/mods/tacz.jar"
sha512sum -c - <<< "f37b58057b8041d7531587b3868f835e188b9c91fdf389f35c873fdc8884ed92ccde87970070af1162305c9352c2717d8d1f57263a92d5ed99976261b411cd9a  $root/mods/lrtactical.jar"
runs=() result=0
for seed in 2001 2002 2003; do
    code=0
    xvfb-run -a ./gradlew -I src/arrivalseed/arrival-seed.init.gradle -I src/arrivalwhy/arrival-why.init.gradle runClient "-ParrivalSeed=$seed" \
        --no-daemon --no-configuration-cache > "$out-$seed.log" 2>&1 || code=$?
    mv "$root/logs/latest.log" "$root/logs/seed-$seed.log" || true # The next process starts a new one.
    if [[ $code != 0 ]]; then tail -n 40 "$out-$seed.log" | cut -c 1-1000; fi
    runs+=("$seed:$code")
done
python3 -B tools/alpha3/arrival_why.py report "$root" "${runs[@]}" 2>&1 | tee "$out-report.txt" || result=$?
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then # The report only, no world data or files.
    { echo '```text'; head -c 900000 "$out-report.txt"; echo '```'; } >> "$GITHUB_STEP_SUMMARY" || true
fi
exit "$result"
