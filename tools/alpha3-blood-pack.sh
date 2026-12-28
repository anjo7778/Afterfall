#!/usr/bin/env bash
# Hosted runners only, in a separate job and new checkout, right after alpha3-candidate-jar.sh has passed there.
# Needs build-inputs/tacz.jar and build-inputs/lrtactical.jar, see docs/ALPHA3_TACZ_SETUP.md. Both are verified here.
# Opt-in trial: a fresh LesRaisins blood pack is written and read once in memory, so that it stacks with older ones.
# The visits, the observer and the strict gun check are unchanged. Nothing is uploaded, installed or retried.
# Exit 0 trial and strict check passed, 1 preparation, game or trial failed, 2 trial incomplete, 3 trial passed but the
# strict check did not, 5 or 6 JAR or NeoForge version not proven.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
neoforge=21.1.262
root=build/alpha3GunCheck # The run folder of alpha3-gun.init.gradle. Never use the checkout of another gun run.
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
jars=(build/libs/*-zct-candidate.jar)
if [[ ${#jars[@]} != 1 || ! -f ${jars[0]} ]] || ! grep -q '^PASS ' build/alpha3-candidate-jar.txt; then
    echo 'Run alpha3-candidate-jar.sh first'; exit 1
fi
if [[ -e build/alpha3-candidate ]]; then echo 'Start from a new checkout'; exit 1; fi
sha256sum -c - <<< 'b7e1ce718ae38d62fa20d50708038265128350c1f9b363c21ca084613c8d6ce1  build-inputs/tacz.jar'
sha512sum -c - <<< 'f37b58057b8041d7531587b3868f835e188b9c91fdf389f35c873fdc8884ed92ccde87970070af1162305c9352c2717d8d1f57263a92d5ed99976261b411cd9a  build-inputs/lrtactical.jar'

export ORG_GRADLE_PROJECT_neo_version=$neoforge
profile=(-I tools/alpha3-gun.init.gradle -I tools/alpha3-stack-limit.init.gradle -I tools/alpha3-blood-pack.init.gradle)
./gradlew "${profile[@]}" compileJava --no-daemon --no-configuration-cache
mkdir build/alpha3-candidate
python3 -B tools/alpha3/blood_pack_jar.py trial "${jars[0]}" build/classes/java/main \
    build/alpha3-candidate/afterfall-candidate-trial.jar

# Gradle may have created the empty run folder. A folder with content stays and is refused below.
rmdir "$root" 2>/dev/null || true
python3 tools/alpha3/vehicle_profile.py build/no-jars "$root" --download --simulated
cp build-inputs/tacz.jar build-inputs/lrtactical.jar "$root/mods/"
client=0
xvfb-run -a ./gradlew "${profile[@]}" runClient --no-daemon --no-configuration-cache \
    > build/alpha3-blood-pack.log 2>&1 || client=$?

# All of these are always reported, also after a failure.
python3 -B tools/alpha3/session_phase.py build/alpha3-blood-pack.log 2>&1 | tee build/alpha3-blood-pack-phase.txt || true
trial=0
python3 -B tools/alpha3/blood_pack_check.py "$root/logs/latest.log" 2>&1 | tee build/alpha3-blood-pack-report.txt || trial=$?
strict=0
python3 -B tools/alpha3/gun_city_check.py "$root" --exit "$client" 2>&1 | tee build/alpha3-blood-pack-strict.txt || strict=$?
origin=0
python3 -B tools/alpha3/candidate_jar.py origin "$root/logs/latest.log" 2>&1 | tee build/alpha3-blood-pack-origin.txt || origin=$?
loader=0
python3 -B tools/alpha3/loader_check.py "$root" --neoforge "$neoforge" 2>&1 | tee build/alpha3-blood-pack-loader.txt || loader=$?
echo "Client exit $client, trial exit $trial, strict gun check exit $strict, origin exit $origin, loader exit $loader"
if [[ $client != 0 || $trial == 1 ]]; then exit 1; fi
for code in "$origin" "$loader" "$trial"; do
    if [[ $code != 0 ]]; then exit "$code"; fi
done
if [[ $strict != 0 ]]; then echo 'The trial passed, but the unchanged strict check did not. This is not a pass'; exit 3; fi
