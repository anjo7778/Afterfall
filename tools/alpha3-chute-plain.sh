#!/usr/bin/env bash
# Hosted runners only, in a separate job and new checkout. The two short games of alpha3-chute-guard.sh, with Create's plain chute
# instead of the smart one. The first has no guard and is expected to crash. The second has the prototype guard and must not.
# Create 6.0.10 alone, new flat worlds. Nothing is uploaded, installed or retried.
# Exit 0 pass, 1 failure, 2 the plain chute did not crash without the guard, or evidence is missing.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
export ORG_GRADLE_PROJECT_neo_version=21.1.262 # As in the accepted trial.
report=build/alpha3-chute-plain-report.txt
python3 -B tools/alpha3/chute_plain.py prepare
declare -A code
for mode in off on; do
    root=build/alpha3ChuteGuard-$mode # The run folder of alpha3-chute-guard.init.gradle.
    log=build/alpha3-chute-plain-$mode.log
    if [[ -e $root ]]; then echo 'Start from a new checkout'; exit 1; fi
    python3 -B tools/alpha3/chute_guard_check.py stage "$root"
    code[$mode]=0
    xvfb-run -a ./gradlew -I tools/alpha3-chute-guard.init.gradle -I tools/alpha3-chute-plain.init.gradle \
        -PchuteGuard=$mode runClient --no-daemon --no-configuration-cache > "$log" 2>&1 || code[$mode]=$?
    grep -a -E 'AF_CHUTE_(JUMP|GUARD)' "$log" || true
done
if ! grep -aq 'AF_CHUTE_JUMP placed' build/alpha3-chute-plain-on.log; then tail -n 70 build/alpha3-chute-plain-on.log; fi
result=0
python3 -B tools/alpha3/chute_plain.py judge build/alpha3-chute-plain-off.log "${code[off]}" \
    build/alpha3-chute-plain-on.log "${code[on]}" 2>&1 | tee "$report" || result=$?
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then # The report only, no world data or files.
    { echo '```text'; cat "$report"; echo '```'; } >> "$GITHUB_STEP_SUMMARY"
fi
exit "$result"
