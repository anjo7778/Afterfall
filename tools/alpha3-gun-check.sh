#!/usr/bin/env bash
# Hosted runners only, in a separate job and new checkout, right after alpha3-candidate-jar.sh has passed there.
# Needs build-inputs/tacz.jar and build-inputs/lrtactical.jar, see docs/ALPHA3_TACZ_SETUP.md. Both are verified here.
# Three visits to one ZCT world with TaCZ and LesRaisins on NeoForge 21.1.262. The candidate was built on 21.1.235.
# No loot override and no data pack. Nothing is uploaded, installed or retried.
# Exit 0 pass, 1 preparation or containers failed, 2 incomplete, 5 no proof that the game used the JAR,
# 6 no proof of 21.1.262 or of the same candidate, 7 a loot file or the log shows a loot fault.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
neoforge=21.1.262
root=build/alpha3GunCheck
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
jars=(build/libs/*-zct-candidate.jar)
if [[ ${#jars[@]} != 1 || ! -f ${jars[0]} ]] || ! grep -q '^PASS ' build/alpha3-candidate-jar.txt; then
    echo 'Run alpha3-candidate-jar.sh first'; exit 1
fi
if [[ -e build/alpha3-candidate ]]; then echo 'Start from a new checkout'; exit 1; fi
# Modrinth project and version: TaCZ 1.2.0-hotfix2, SzzJttH8/ynVt8gti. LesRaisins lrtactical 0.4.4, AiwNM9O0/8PKufdk5.
sha256sum -c - <<< 'b7e1ce718ae38d62fa20d50708038265128350c1f9b363c21ca084613c8d6ce1  build-inputs/tacz.jar'
sha512sum -c - <<< 'f37b58057b8041d7531587b3868f835e188b9c91fdf389f35c873fdc8884ed92ccde87970070af1162305c9352c2717d8d1f57263a92d5ed99976261b411cd9a  build-inputs/lrtactical.jar'
before=$(sha256sum "${jars[0]}")

export ORG_GRADLE_PROJECT_neo_version=$neoforge
./gradlew -q properties --property neo_version --no-daemon --no-configuration-cache > build/alpha3-gun-version.txt
if ! grep -qx "neo_version: $neoforge" build/alpha3-gun-version.txt; then
    echo 'Gradle did not take the NeoForge version'; cat build/alpha3-gun-version.txt; exit 1
fi
profile=(-I tools/alpha3-gun.init.gradle)
./gradlew "${profile[@]}" compileJava --no-daemon --no-configuration-cache
mkdir build/alpha3-candidate
python3 -B tools/alpha3/gun_jar.py trial "${jars[0]}" build/classes/java/main \
    build/alpha3-candidate/afterfall-candidate-trial.jar

# Gradle may have created the empty run folder. A folder with content stays and is refused below.
rmdir "$root" 2>/dev/null || true
python3 tools/alpha3/vehicle_profile.py build/no-jars "$root" --download --simulated
cp build-inputs/tacz.jar build-inputs/lrtactical.jar "$root/mods/"
client=0
xvfb-run -a ./gradlew "${profile[@]}" runClient --no-daemon --no-configuration-cache \
    > build/alpha3-gun.log 2>&1 || client=$?
grep -a -E 'AF_(ZCT_(SAVE|GUNS)|ENGINE_SAVE|CANDIDATE)' build/alpha3-gun.log || true
if [[ $client != 0 ]]; then tail -n 70 build/alpha3-gun.log; fi

# All four are always reported, also after a failure.
city=0
python3 -B tools/alpha3/gun_city_check.py "$root" --exit "$client" 2>&1 | tee build/alpha3-gun-city-report.txt || city=$?
tables=0
if [[ -f $root/logs/latest.log ]]; then
    python3 -B tools/alpha3/loot_check.py "$root/mods" --neoforge "$neoforge" \
        --require zct_cities --require tacz --require lrtactical --require afterfall \
        --forbid zct_lights --forbid pointblank --forbid mts --forbid mtsofficialpack \
        --trace zct:mods/tacz/epic_police --log "$root/logs/latest.log" 2>&1 \
        | tee build/alpha3-gun-loot-report.txt || tables=7
else
    echo 'No client log, so the loot tables were not checked' | tee build/alpha3-gun-loot-report.txt; tables=7
fi
origin=0
python3 -B tools/alpha3/candidate_jar.py origin "$root/logs/latest.log" 2>&1 | tee build/alpha3-gun-origin.txt || origin=$?
loader=0
python3 -B tools/alpha3/loader_check.py "$root" --neoforge "$neoforge" 2>&1 | tee build/alpha3-gun-loader.txt || loader=$?
if [[ $(sha256sum "${jars[0]}") != "$before" ]]; then echo 'The candidate JAR changed during the trial'; loader=6; fi
echo "Containers exit $city, loot tables exit $tables, origin exit $origin, loader exit $loader"
# A fault comes before missing evidence.
if [[ $city == 1 ]]; then exit 1; fi
for code in "$tables" "$origin" "$loader"; do
    if [[ $code != 0 ]]; then exit "$code"; fi
done
exit "$city"
