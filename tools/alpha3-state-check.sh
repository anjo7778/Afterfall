#!/usr/bin/env bash
# Hosted runners only. Usage: alpha3-state-check.sh [folder with JARs already downloaded]
# One fresh disposable world with the seven verified mods and Afterfall's outbreak and infection switches on.
# Every hash is checked before anything starts. Exit 0 pass, 1 failure, 2 incomplete evidence. Nothing is retried.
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
xvfb-run -a ./gradlew -I tools/alpha3-state.init.gradle runClient --no-daemon --no-configuration-cache \
    > build/alpha3-state.log 2>&1 || client=$?
grep -a -E 'AF_ZCT_(SAVE|STATE)' build/alpha3-state.log || true
if [[ $client != 0 ]]; then tail -n 70 build/alpha3-state.log; fi
python3 -B tools/alpha3/state_check.py "$root" --exit "$client" 2>&1 | tee build/alpha3-state-report.txt
