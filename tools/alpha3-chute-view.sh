#!/usr/bin/env bash
# Hosted runners only, in a separate job and new checkout. Two short games in new flat worlds with Create 6.0.10 alone.
# The render distance is lowered while a chute arrives. The player never moves, and nothing is teleported.
# The first game has no guard and is expected to crash. The second has the prototype guard and must not.
# Never add the guard to another check, where it would hide the crash. Nothing is uploaded, installed or retried.
# Exit 0 pass, 1 failure, 2 the fault was not met or evidence is missing.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
export ORG_GRADLE_PROJECT_neo_version=21.1.262 # As in the teleport trial.
mkdir -p build
declare -A code
for mode in off on; do
    root=build/alpha3ChuteView-$mode
    if [[ -e $root ]]; then echo 'Start from a new checkout'; exit 1; fi
    python3 -B tools/alpha3/chute_guard_check.py stage "$root"
    code[$mode]=0
    xvfb-run -a ./gradlew -I tools/alpha3-chute-view.init.gradle -PchuteGuard=$mode runClient \
        --no-daemon --no-configuration-cache > "build/alpha3-chute-view-$mode.log" 2>&1 || code[$mode]=$?
    grep -a -E 'AF_CHUTE_(VIEW|GUARD)|Changing view distance' "build/alpha3-chute-view-$mode.log" || true
done
if ! grep -aq 'AF_CHUTE_VIEW placed' build/alpha3-chute-view-on.log; then tail -n 70 build/alpha3-chute-view-on.log; fi
result=0
python3 -B tools/alpha3/chute_view_check.py build/alpha3-chute-view-off.log "${code[off]}" \
    build/alpha3-chute-view-on.log "${code[on]}" 2>&1 | tee build/alpha3-chute-view-report.txt || result=$?
# Shown on the page of the run, so the evidence stays without an artifact. The report only, no world data or files.
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then
    { echo '```text'; cat build/alpha3-chute-view-report.txt; echo '```'; } >> "$GITHUB_STEP_SUMMARY"
fi
exit "$result"
