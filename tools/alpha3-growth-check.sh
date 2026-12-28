#!/usr/bin/env bash
# Hosted runners only. Usage: alpha3-growth-check.sh [folder with the ZCT JAR already downloaded]
# Asks whether chunks generated after a restart fit the older ones. Three game processes with ZCT Cities 0.58.0 alone:
# 1 the west of a site in a new world, 2 the same world reopened and the rest generated, 3 all at once in a second world.
# Exit 0 pass, 1 failure, 2 incomplete evidence. Nothing is retried.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3GrowthCheck
mkdir -p build
# An earlier Gradle step may have created the empty run folder. A folder with content stays and is refused below.
rmdir "$root" 2>/dev/null || true
python3 tools/alpha3/vehicle_profile.py "${1:-build/no-jars}" "$root" --download --zct-only
codes=(1 1 1)
for part in 1 2 3; do
    code=0
    xvfb-run -a ./gradlew -I tools/alpha3-growth.init.gradle runClient "-Palpha3GrowthPart=$part" \
        --no-daemon --no-configuration-cache > "build/alpha3-growth-$part.log" 2>&1 || code=$?
    codes[part - 1]=$code
    # The next process starts a new latest.log.
    mv "$root/logs/latest.log" "$root/logs/part$part.log" || true
    grep -a -E 'AF_ZCT_(SAVE|GROWTH)' "build/alpha3-growth-$part.log" || true
    if [[ $code != 0 ]]; then
        tail -n 70 "build/alpha3-growth-$part.log"
        break # The later parts would not test a finished world.
    fi
    if [[ $part == 1 ]]; then # The game has exited, so the save is complete.
        mkdir "$root/copies"
        cp -r "$root/saves/zct-grown" "$root/copies/1"
    fi
done
python3 -B tools/alpha3/growth_check.py "$root" --exits "${codes[@]}" 2>&1 | tee build/alpha3-growth-report.txt
