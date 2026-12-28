#!/usr/bin/env bash
# Hosted runners only, in the same job and checkout after alpha3-candidate-jar.sh has passed.
# Usage: alpha3-candidate-trial.sh [folder with mod JARs already downloaded]
# The visits and rules of alpha3-state-fuel-check.sh, with Afterfall and the fix loaded from a JAR in the mods folder.
# Nothing is uploaded, installed or retried. Exit 0 pass, 1 or 2 city state or preparation, 3 or 4 fuel as before,
# 5 no proof that the game used the JAR.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3StateCheck
jars=(build/libs/*-zct-candidate.jar)
if [[ ${#jars[@]} != 1 || ! -f ${jars[0]} ]]; then echo 'Run alpha3-candidate-jar.sh first'; exit 1; fi
if [[ -e build/alpha3-candidate ]]; then echo 'Start from a new checkout'; exit 1; fi

# The order matters, see alpha3-candidate-trial.init.gradle.
profile=(-I tools/alpha3-candidate-trial.init.gradle -I tools/alpha3-state.init.gradle -I tools/alpha3-state-fuel.init.gradle)
./gradlew "${profile[@]}" compileJava --no-daemon --no-configuration-cache
mkdir build/alpha3-candidate
# Checks the candidate again before anything is added to its copy.
python3 -B tools/alpha3/candidate_jar.py trial "${jars[0]}" build/classes/java/main \
    build/alpha3-candidate/afterfall-candidate-trial.jar

# Gradle may have created the empty run folder. A folder with content stays and is refused below.
rmdir "$root" 2>/dev/null || true
python3 tools/alpha3/vehicle_profile.py "${1:-build/no-jars}" "$root" --download --simulated
client=0
xvfb-run -a ./gradlew "${profile[@]}" runClient --no-daemon --no-configuration-cache \
    > build/alpha3-candidate-trial.log 2>&1 || client=$?
grep -a -E 'AF_(ZCT_(SAVE|STATE)|ENGINE_SAVE|CANDIDATE)' build/alpha3-candidate-trial.log || true
if [[ $client != 0 ]]; then tail -n 70 build/alpha3-candidate-trial.log; fi
# All three are always reported, also after a failure.
state=0
python3 -B tools/alpha3/state_check.py "$root" --exit "$client" 2>&1 \
    | tee build/alpha3-candidate-city-report.txt || state=$?
origin=0
python3 -B tools/alpha3/candidate_jar.py origin "$root/logs/latest.log" 2>&1 \
    | tee build/alpha3-candidate-origin.txt || origin=$?
fuel=0
python3 -B tools/alpha3/city_fuel_check.py "$root" 2>&1 | tee build/alpha3-candidate-fuel-report.txt || fuel=$?
echo "City state exit $state, origin exit $origin, fuel exit $fuel"
if [[ $state != 0 ]]; then exit "$state"; fi
if [[ $origin != 0 ]]; then exit "$origin"; fi
exit "$fuel"
