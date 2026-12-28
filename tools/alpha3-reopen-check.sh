#!/usr/bin/env bash
# Hosted runners only. Usage: alpha3-reopen-check.sh zct|full|full-fix [folder with JARs already downloaded]
# zct is the baseline with ZCT Cities 0.58.0 alone. full adds Create and the vehicle mods.
# full-fix is full with the opt-in engine fuel fix. It is judged by the same checks.
# Missing JARs come from pinned official links, and every hash is checked before anything starts.
# Exit 0 pass, 1 failure, 2 incomplete evidence, 3 stable saves but no pass of the separate fuel continuity gate.
# 4 both passed, but full-fix has no proof that the fix acted as intended. A failed launch is never retried.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
scope=${1:-}
fix=false
case $scope in
    zct) profile=--zct-only ;;
    full) profile=--simulated ;;
    full-fix) profile=--simulated scope=full fix=true ;;
    *) echo 'Choose zct, full or full-fix'; exit 1 ;;
esac
options=("-Palpha3ReopenCheck=$scope")
if [[ $fix == true ]]; then options+=(-Palpha3EngineFuelFix); fi
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3ReopenCheck
mkdir -p build
# An earlier Gradle step may have created the empty run folder. A folder with content stays and is refused below.
rmdir "$root" 2>/dev/null || true
python3 tools/alpha3/vehicle_profile.py "${2:-build/no-jars}" "$root" --download "$profile"
client=0
xvfb-run -a ./gradlew runClient "${options[@]}" --no-daemon --max-workers=1 --no-parallel --no-configuration-cache \
    > build/alpha3-reopen.log 2>&1 || client=$?
grep -a -F 'AF_ZCT_SAVE' build/alpha3-reopen.log || true
stability=0
python3 -B tools/alpha3/reopen_check.py "$root" --scope "$scope" --exit "$client" 2>&1 \
    | tee build/alpha3-reopen-report.txt || stability=$?
if [[ $scope == full ]]; then
    # A separate strict gate with its own report. It never changes the result above, and it is never ignored.
    continuity=0
    python3 -B tools/alpha3/fuel_continuity.py "$root" 2>&1 | tee build/alpha3-continuity-report.txt || continuity=$?
    echo "Stability exit $stability, fuel continuity exit $continuity"
    acted=0
    if [[ $fix == true ]]; then
        python3 -B tools/alpha3/engine_fix_check.py "$root" 2>&1 | tee build/alpha3-engine-fix-report.txt || acted=$?
        echo "Engine fuel fix check exit $acted"
    fi
    if [[ $stability == 0 && $continuity != 0 ]]; then exit 3; fi
    if [[ $stability == 0 && $acted != 0 ]]; then exit 4; fi
fi
exit "$stability"
