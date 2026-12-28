#!/usr/bin/env bash
# Hosted runners only. Usage: alpha3-restart-check.sh [folder with JARs already downloaded]
# One fresh disposable world, the seven verified mods and the opt-in engine fuel fix, in two separate game processes.
# Every hash is checked before anything starts. Exit 0 pass, 1 failure, 2 incomplete evidence. Nothing is retried.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3ReopenCheck
mkdir -p build
# An earlier Gradle step may have created the empty run folder. A folder with content stays and is refused below.
rmdir "$root" 2>/dev/null || true
python3 tools/alpha3/vehicle_profile.py "${1:-build/no-jars}" "$root" --download --simulated
codes=(1 1)
for part in 1 2; do
    code=0
    xvfb-run -a ./gradlew runClient -Palpha3ReopenCheck=full -Palpha3EngineFuelFix "-Palpha3RestartPart=$part" \
        --no-daemon --no-configuration-cache > "build/alpha3-restart-$part.log" 2>&1 || code=$?
    codes[part - 1]=$code
    # The next process starts a new latest.log.
    mv "$root/logs/latest.log" "$root/logs/part$part.log" || true
    grep -a -E 'AF_ZCT_SAVE|AF_ENGINE_SAVE' "build/alpha3-restart-$part.log" || true
    if [[ $code != 0 ]]; then
        tail -n 70 "build/alpha3-restart-$part.log"
        break # The second process would not test a finished world.
    fi
done
python3 -B tools/alpha3/restart_check.py "$root" --exits "${codes[@]}" 2>&1 | tee build/alpha3-restart-report.txt
