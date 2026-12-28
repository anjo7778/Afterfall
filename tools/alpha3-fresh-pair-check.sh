#!/usr/bin/env bash
# Hosted runners only. Usage: alpha3-fresh-pair-check.sh [folder with JARs already downloaded]
# Generates two disposable single-player worlds from seed 7211 with the seven verified mods, each in its own game
# process and run folder, then compares their first saves. No container is opened and neither world is reopened.
# Exit 0 pass, 1 failure, 2 incomplete evidence. Nothing is retried.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3ReopenCheck
pair=build/alpha3FreshPair
source=${1:-build/no-jars}
mkdir -p build
mkdir "$pair" # Fails if an earlier pair is still there.
# An earlier Gradle step may have created the empty run folder. A folder with content stays and is refused below.
rmdir "$root" 2>/dev/null || true
codes=()
for number in 1 2; do
    python3 tools/alpha3/vehicle_profile.py "$source" "$root" --download --simulated
    code=0
    # Part 1 of the restart check is one fresh visit, one save and a normal exit. The engine fuel fix stays off.
    xvfb-run -a ./gradlew runClient -Palpha3ReopenCheck=full -Palpha3RestartPart=1 \
        --no-daemon --no-configuration-cache > "build/alpha3-fresh-$number.log" 2>&1 || code=$?
    codes+=("$code")
    mv "$root" "$pair/$number" # The second world starts from a new folder, not from anything the first game wrote.
    source=$pair/1/mods # Downloaded once. The hashes are checked again.
    grep -a -F 'AF_ZCT_SAVE' "build/alpha3-fresh-$number.log" || true
    if [[ $code != 0 ]]; then
        tail -n 70 "build/alpha3-fresh-$number.log"
        break # One world alone cannot be compared.
    fi
done
result=0
python3 -B tools/alpha3/fresh_pair_run.py "$pair" --exits "${codes[@]}" --summary build/alpha3-fresh-summary.md 2>&1 \
    | tee build/alpha3-fresh-report.txt || result=$?
# Shown on the page of the run. It holds the report only, no world data or files.
if [[ -n ${GITHUB_STEP_SUMMARY:-} && -f build/alpha3-fresh-summary.md ]]; then
    cat build/alpha3-fresh-summary.md >> "$GITHUB_STEP_SUMMARY"
fi
exit "$result"
