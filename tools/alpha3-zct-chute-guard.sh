#!/usr/bin/env bash
# Hosted runners only, in a separate job and new checkout, right after alpha3-candidate-jar.sh has passed there.
# Call it through alpha3-fuel-accounting.sh, so that the fuel is judged as well.
# Needs build-inputs/tacz.jar and build-inputs/lrtactical.jar, see docs/ALPHA3_TACZ_SETUP.md. Both are verified here.
# The gun visits with their original long teleports, and with the PROTOTYPE chute guard. Its result says nothing about the
# profile without the guard. Nothing is uploaded, installed or retried.
# Exit 0 passed, 1 preparation, game or guard failed, 2 no exposure or missing evidence, 3 the unchanged blood pack or strict
# check did not pass, 5 or 6 JAR or NeoForge version not proven.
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

python3 -B tools/alpha3/zct_chute_guard_jar.py prepare
diff src/guncity/java/dev/afterfall/GunCityCheck.java build/alpha3-zct-chute-guard/java/dev/afterfall/GunCityCheck.java || true
export ORG_GRADLE_PROJECT_neo_version=$neoforge
profile=(-I tools/alpha3-gun.init.gradle -I tools/alpha3-stack-limit.init.gradle -I tools/alpha3-blood-pack.init.gradle
    -I tools/alpha3-chute-watch.init.gradle -I tools/alpha3-fuel-record.init.gradle -I tools/alpha3-zct-chute-guard.init.gradle)
./gradlew "${profile[@]}" compileJava --no-daemon --no-configuration-cache
mkdir build/alpha3-candidate
python3 -B tools/alpha3/zct_chute_guard_jar.py trial "${jars[0]}" build/classes/java/main \
    build/alpha3-candidate/afterfall-candidate-trial.jar

# Gradle may have created the empty run folder. A folder with content stays and is refused below.
rmdir "$root" 2>/dev/null || true
python3 tools/alpha3/vehicle_profile.py build/no-jars "$root" --download --simulated
cp build-inputs/tacz.jar build-inputs/lrtactical.jar "$root/mods/"
log=build/alpha3-zct-chute-guard.log
report=build/alpha3-zct-chute-guard
client=0
xvfb-run -a ./gradlew "${profile[@]}" runClient --no-daemon --no-configuration-cache > "$log" 2>&1 || client=$?

# All of these are always reported, also after a crash.
python3 -B tools/alpha3/session_phase.py "$log" 2>&1 | tee "$report-phase.txt" || true
python3 -B tools/alpha3/chute_fault_report.py "$log" --root "$root" 2>&1 | tee "$report-chute.txt" || true
guard=0
python3 -B tools/alpha3/zct_chute_guard_check.py "$log" --exit "$client" 2>&1 | tee "$report-report.txt" || guard=$?
blood=0
python3 -B tools/alpha3/blood_pack_check.py "$root/logs/latest.log" 2>&1 | tee "$report-blood.txt" || blood=$?
strict=0
python3 -B tools/alpha3/gun_city_check.py "$root" --exit "$client" 2>&1 | tee "$report-strict.txt" || strict=$?
origin=0
python3 -B tools/alpha3/candidate_jar.py origin "$root/logs/latest.log" 2>&1 | tee "$report-origin.txt" || origin=$?
loader=0
python3 -B tools/alpha3/loader_check.py "$root" --neoforge "$neoforge" 2>&1 | tee "$report-loader.txt" || loader=$?
echo "Client exit $client, guard exit $guard, blood pack exit $blood, strict gun check exit $strict, origin exit $origin, loader exit $loader"
if [[ $client != 0 || $guard == 1 ]]; then exit 1; fi
for code in "$origin" "$loader" "$guard"; do
    if [[ $code != 0 ]]; then exit "$code"; fi
done
if [[ $blood != 0 || $strict != 0 ]]; then echo 'An unchanged check did not pass. This is not a pass'; exit 3; fi
