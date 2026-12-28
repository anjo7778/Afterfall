#!/usr/bin/env bash
# Hosted runners only. Usage: alpha3-reopen-check.sh zct|full [folder with JARs already downloaded]
# zct is the baseline with ZCT Cities 0.58.0 alone. full adds Create and the vehicle mods.
# Missing JARs come from pinned official links, and every hash is checked before anything starts.
# Exit 0 pass, 1 failure, 2 incomplete evidence. A failed launch is never retried.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
scope=${1:-}
case $scope in
    zct) profile=--zct-only ;;
    full) profile=--simulated ;;
    *) echo 'Choose zct or full'; exit 1 ;;
esac
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3ReopenCheck
mkdir -p build
# An earlier Gradle step may have created the empty run folder. A folder with content stays and is refused below.
rmdir "$root" 2>/dev/null || true
python3 tools/alpha3/vehicle_profile.py "${2:-build/no-jars}" "$root" --download "$profile"
client=0
xvfb-run -a ./gradlew runClient "-Palpha3ReopenCheck=$scope" --no-daemon --max-workers=1 --no-parallel --no-configuration-cache \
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
    if [[ $stability == 0 && $continuity != 0 ]]; then exit 3; fi
fi
exit "$stability"
