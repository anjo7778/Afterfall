#!/usr/bin/env bash
# Hosted runners only, in a separate job and new checkout, right after alpha3-candidate-jar.sh has passed there.
# Needs build-inputs/tacz.jar and build-inputs/lrtactical.jar, see docs/ALPHA3_TACZ_SETUP.md. Both are verified here.
# Repeats the three visits of the smart chute run, but the player travels one chunk at a time. It also records engine fuel.
# It fixes no mod, and a crash stays a failure. Nothing is uploaded, installed or retried.
# Exit 0 all visits and checks passed, 1 preparation, game or travel failed, 2 travel evidence missing, 3 the unchanged blood
# pack or strict check did not pass, 5 or 6 JAR or NeoForge version not proven.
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

python3 -B tools/alpha3/safe_travel_jar.py prepare
diff src/guncity/java/dev/afterfall/GunCityCheck.java build/alpha3-safe-travel/java/dev/afterfall/GunCityCheck.java || true
export ORG_GRADLE_PROJECT_neo_version=$neoforge
profile=(-I tools/alpha3-gun.init.gradle -I tools/alpha3-stack-limit.init.gradle -I tools/alpha3-blood-pack.init.gradle
    -I tools/alpha3-chute-watch.init.gradle -I tools/alpha3-fuel-record.init.gradle -I tools/alpha3-safe-travel.init.gradle)
./gradlew "${profile[@]}" compileJava --no-daemon --no-configuration-cache
mkdir build/alpha3-candidate
python3 -B tools/alpha3/safe_travel_jar.py trial "${jars[0]}" build/classes/java/main \
    build/alpha3-candidate/afterfall-candidate-trial.jar

# Gradle may have created the empty run folder. A folder with content stays and is refused below.
rmdir "$root" 2>/dev/null || true
python3 tools/alpha3/vehicle_profile.py build/no-jars "$root" --download --simulated
cp build-inputs/tacz.jar build-inputs/lrtactical.jar "$root/mods/"
client=0
xvfb-run -a ./gradlew "${profile[@]}" runClient --no-daemon --no-configuration-cache \
    > build/alpha3-safe-travel.log 2>&1 || client=$?

# All of these are always reported, also after a crash.
python3 -B tools/alpha3/session_phase.py build/alpha3-safe-travel.log 2>&1 | tee build/alpha3-safe-travel-phase.txt || true
# The chute report exits 2 if no chute was out of reach, which is the goal here. safe_travel_check.py judges its records.
python3 -B tools/alpha3/chute_fault_report.py build/alpha3-safe-travel.log --root "$root" 2>&1 \
    | tee build/alpha3-safe-travel-chute.txt || true
travel=0
python3 -B tools/alpha3/safe_travel_check.py build/alpha3-safe-travel.log 2>&1 | tee build/alpha3-safe-travel-report.txt || travel=$?
blood=0
python3 -B tools/alpha3/blood_pack_check.py "$root/logs/latest.log" 2>&1 | tee build/alpha3-safe-travel-blood.txt || blood=$?
strict=0
python3 -B tools/alpha3/gun_city_check.py "$root" --exit "$client" 2>&1 | tee build/alpha3-safe-travel-strict.txt || strict=$?
origin=0
python3 -B tools/alpha3/candidate_jar.py origin "$root/logs/latest.log" 2>&1 | tee build/alpha3-safe-travel-origin.txt || origin=$?
loader=0
python3 -B tools/alpha3/loader_check.py "$root" --neoforge "$neoforge" 2>&1 | tee build/alpha3-safe-travel-loader.txt || loader=$?
echo "Client exit $client, travel exit $travel, blood pack exit $blood, strict gun check exit $strict, origin exit $origin, loader exit $loader"
if [[ $client != 0 || $travel == 1 ]]; then exit 1; fi
for code in "$origin" "$loader" "$travel"; do
    if [[ $code != 0 ]]; then exit "$code"; fi
done
if [[ $blood != 0 || $strict != 0 ]]; then echo 'An unchanged check did not pass. This is not a pass'; exit 3; fi
