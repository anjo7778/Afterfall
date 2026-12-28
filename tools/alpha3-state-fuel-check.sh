#!/usr/bin/env bash
# Hosted runners only. Usage: alpha3-state-fuel-check.sh [folder with JARs already downloaded]
# The visits and rules of alpha3-state-check.sh, together with the opt-in engine fuel fix and the strict fuel gate.
# Every hash is checked before anything starts. Nothing is retried.
# Exit 0 pass, 1 or 2 from the unchanged city state check, 3 fuel not continuous or not proven,
# 4 both passed, but there is no proof that the fix acted in every reopened visit and only within its scope.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3StateCheck
mkdir -p build
# An earlier Gradle step may have created the empty run folder. A folder with content stays and is refused below.
rmdir "$root" 2>/dev/null || true
python3 tools/alpha3/vehicle_profile.py "${1:-build/no-jars}" "$root" --download --simulated
client=0
xvfb-run -a ./gradlew -I tools/alpha3-state.init.gradle -I tools/alpha3-state-fuel.init.gradle runClient \
    --no-daemon --no-configuration-cache > build/alpha3-state-fuel.log 2>&1 || client=$?
grep -a -E 'AF_(ZCT_(SAVE|STATE)|ENGINE_SAVE)' build/alpha3-state-fuel.log || true
if [[ $client != 0 ]]; then tail -n 70 build/alpha3-state-fuel.log; fi
state=0
python3 -B tools/alpha3/state_check.py "$root" --exit "$client" 2>&1 \
    | tee build/alpha3-state-fuel-city-report.txt || state=$?
# Always reported, also after a failure above.
fuel=0
python3 -B tools/alpha3/city_fuel_check.py "$root" 2>&1 | tee build/alpha3-state-fuel-report.txt || fuel=$?
echo "City state exit $state, fuel exit $fuel"
if [[ $state != 0 ]]; then exit "$state"; fi
exit "$fuel"
